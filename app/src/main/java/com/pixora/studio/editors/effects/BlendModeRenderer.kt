package com.pixora.studio.editors.effects

import android.graphics.Bitmap
import android.graphics.BlendMode
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.os.Build
import com.pixora.studio.models.LayerBlendMode
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

object BlendModeRenderer {

    /**
     * Composites [source] onto [backdrop] at (0,0) with authentic W3C / Photoshop compositing math
     * respecting both source alpha, backdrop alpha, and [opacity] (0..1).
     * Optional [maskAlpha] (size = w*h, values 0..255) modulates source contribution per pixel.
     */
    fun compositeOnto(
        backdrop: Bitmap,
        source: Bitmap,
        blendMode: LayerBlendMode,
        opacity: Float = 1f,
        maskAlpha: IntArray? = null
    ): Bitmap {
        if (backdrop.isRecycled || backdrop.width <= 0 || backdrop.height <= 0) {
            return Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)
        }
        val w = backdrop.width
        val h = backdrop.height
        val out = if (backdrop.isMutable && backdrop.config == Bitmap.Config.ARGB_8888) {
            backdrop
        } else {
            backdrop.copy(Bitmap.Config.ARGB_8888, true)
        }
        if (source.isRecycled || source.width <= 0 || source.height <= 0) return out

        val normOpacity = opacity.coerceIn(0f, 1f)
        if (normOpacity <= 0.001f) return out

        val scaledSrc = if (source.width != w || source.height != h) {
            Bitmap.createScaledBitmap(source, w, h, true)
        } else {
            source
        }

        val stripRows = (262_144 / w).coerceIn(1, h)
        val dstStrip = IntArray(w * stripRows)
        val srcStrip = IntArray(w * stripRows)
        val validMask = maskAlpha?.takeIf { it.size >= w * h }

        var startY = 0
        while (startY < h) {
            val rows = min(stripRows, h - startY)
            val count = rows * w
            val maskOffset = startY * w

            out.getPixels(dstStrip, 0, w, 0, startY, w, rows)
            scaledSrc.getPixels(srcStrip, 0, w, 0, startY, w, rows)

            for (i in 0 until count) {
                val sp = srcStrip[i]
                val maskMult = if (validMask != null) {
                    validMask[maskOffset + i].coerceIn(0, 255) / 255f
                } else {
                    1f
                }
                val saRaw = ((sp ushr 24) and 0xFF) / 255f
                val sa = (saRaw * normOpacity * maskMult).coerceIn(0f, 1f)
                if (sa <= 0.002f) continue

                val dp = dstStrip[i]
                val da = ((dp ushr 24) and 0xFF) / 255f

                val sr = ((sp ushr 16) and 0xFF) / 255f
                val sg = ((sp ushr 8) and 0xFF) / 255f
                val sb = (sp and 0xFF) / 255f

                val dr = ((dp ushr 16) and 0xFF) / 255f
                val dg = ((dp ushr 8) and 0xFF) / 255f
                val db = (dp and 0xFF) / 255f

                val br = blendChannel(dr, sr, blendMode)
                val bg = blendChannel(dg, sg, blendMode)
                val bb = blendChannel(db, sb, blendMode)

                val outA = (sa + da * (1f - sa)).coerceIn(0f, 1f)
                if (outA <= 0.001f) {
                    dstStrip[i] = 0
                    continue
                }

                val compR = sa * ((1f - da) * sr + da * br) + (1f - sa) * da * dr
                val compG = sa * ((1f - da) * sg + da * bg) + (1f - sa) * da * dg
                val compB = sa * ((1f - da) * sb + da * bb) + (1f - sa) * da * db

                val rOut = ((compR / outA).coerceIn(0f, 1f) * 255f).roundToInt().coerceIn(0, 255)
                val gOut = ((compG / outA).coerceIn(0f, 1f) * 255f).roundToInt().coerceIn(0, 255)
                val bOut = ((compB / outA).coerceIn(0f, 1f) * 255f).roundToInt().coerceIn(0, 255)
                val aOut = (outA * 255f).roundToInt().coerceIn(0, 255)

                dstStrip[i] = (aOut shl 24) or (rOut shl 16) or (gOut shl 8) or bOut
            }
            out.setPixels(dstStrip, 0, w, 0, startY, w, rows)
            startY += rows
        }

        if (scaledSrc !== source && !scaledSrc.isRecycled) scaledSrc.recycle()
        return out
    }

    /**
     * Blends two full-frame opaque/alpha bitmaps where [effected] is a transformed/filtered version
     * of [base], mixed cleanly according to [blendMode], [opacity] (0..1), and optional [maskAlpha].
     */
    fun blendEffectedLayer(
        base: Bitmap,
        effected: Bitmap,
        blendMode: LayerBlendMode,
        opacity: Float,
        maskAlpha: IntArray?
    ): Bitmap {
        val out = base.copy(Bitmap.Config.ARGB_8888, true)
        return compositeOnto(
            backdrop = out,
            source = effected,
            blendMode = blendMode,
            opacity = opacity,
            maskAlpha = maskAlpha
        )
    }

    /**
     * Configures an Android [Paint] with the closest native hardware [BlendMode] / [PorterDuff.Mode]
     * for live Canvas `saveLayer` drawing when appropriate.
     */
    fun applyPaintBlendMode(paint: Paint, mode: LayerBlendMode) {
        if (mode == LayerBlendMode.NORMAL) {
            paint.xfermode = null
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                paint.blendMode = null
            }
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            paint.blendMode = when (mode) {
                LayerBlendMode.NORMAL -> BlendMode.SRC_OVER
                LayerBlendMode.MULTIPLY -> BlendMode.MULTIPLY
                LayerBlendMode.SCREEN -> BlendMode.SCREEN
                LayerBlendMode.OVERLAY -> BlendMode.OVERLAY
                LayerBlendMode.SOFT_LIGHT -> BlendMode.SOFT_LIGHT
                LayerBlendMode.HARD_LIGHT -> BlendMode.HARD_LIGHT
                LayerBlendMode.DARKEN -> BlendMode.DARKEN
                LayerBlendMode.LIGHTEN -> BlendMode.LIGHTEN
                LayerBlendMode.COLOR_DODGE -> BlendMode.COLOR_DODGE
                LayerBlendMode.COLOR_BURN -> BlendMode.COLOR_BURN
                LayerBlendMode.DIFFERENCE -> BlendMode.DIFFERENCE
                LayerBlendMode.EXCLUSION -> BlendMode.EXCLUSION
            }
        } else {
            val pd = when (mode) {
                LayerBlendMode.MULTIPLY -> PorterDuff.Mode.MULTIPLY
                LayerBlendMode.SCREEN -> PorterDuff.Mode.SCREEN
                LayerBlendMode.OVERLAY -> PorterDuff.Mode.OVERLAY
                LayerBlendMode.DARKEN -> PorterDuff.Mode.DARKEN
                LayerBlendMode.LIGHTEN -> PorterDuff.Mode.LIGHTEN
                else -> PorterDuff.Mode.SRC_OVER
            }
            paint.xfermode = PorterDuffXfermode(pd)
        }
    }

    /**
     * Renders an overlay drawing block offscreen and composites it onto [targetCanvas] with exact [blendMode].
     */
    fun drawWithLayerBlend(
        targetCanvas: Canvas,
        boundsWidth: Int,
        boundsHeight: Int,
        blendMode: LayerBlendMode,
        drawBlock: (Canvas) -> Unit
    ) {
        drawWithLayerBlend(
            targetCanvas = targetCanvas,
            boundsRect = android.graphics.RectF(0f, 0f, boundsWidth.toFloat(), boundsHeight.toFloat()),
            blendMode = blendMode,
            drawBlock = drawBlock
        )
    }

    /**
     * Renders an overlay drawing block offscreen within [boundsRect] and composites it onto [targetCanvas]
     * with exact [blendMode], preserving zoomed/panned screen offsets.
     */
    fun drawWithLayerBlend(
        targetCanvas: Canvas,
        boundsRect: android.graphics.RectF,
        blendMode: LayerBlendMode,
        drawBlock: (Canvas) -> Unit
    ) {
        if (blendMode == LayerBlendMode.NORMAL) {
            drawBlock(targetCanvas)
            return
        }
        if (boundsRect.width() <= 1f || boundsRect.height() <= 1f) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val savePaint = Paint().also { applyPaintBlendMode(it, blendMode) }
            val count = targetCanvas.saveLayer(boundsRect, savePaint)
            drawBlock(targetCanvas)
            targetCanvas.restoreToCount(count)
            return
        }
        // Fallback for API < 29 for modes unsupported by PorterDuff (SoftLight, ColorDodge, Exclusion, etc.)
        val w = boundsRect.width().roundToInt().coerceIn(16, 2048)
        val h = boundsRect.height().roundToInt().coerceIn(16, 2048)
        val offscreen = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val offCanvas = Canvas(offscreen)
        offCanvas.save()
        offCanvas.translate(-boundsRect.left, -boundsRect.top)
        drawBlock(offCanvas)
        offCanvas.restore()
        val backingPaint = Paint().also { applyPaintBlendMode(it, blendMode) }
        targetCanvas.drawBitmap(offscreen, boundsRect.left, boundsRect.top, backingPaint)
        if (!offscreen.isRecycled) offscreen.recycle()
    }

    fun blendChannel(b: Float, s: Float, mode: LayerBlendMode): Float {
        return when (mode) {
            LayerBlendMode.NORMAL -> s
            LayerBlendMode.MULTIPLY -> b * s
            LayerBlendMode.SCREEN -> 1f - (1f - b) * (1f - s)
            LayerBlendMode.OVERLAY -> if (b < 0.5f) 2f * b * s else 1f - 2f * (1f - b) * (1f - s)
            LayerBlendMode.SOFT_LIGHT -> {
                if (s <= 0.5f) {
                    b - (1f - 2f * s) * b * (1f - b)
                } else {
                    val d = if (b <= 0.25f) ((16f * b - 12f) * b + 4f) * b else sqrt(b.coerceAtLeast(0f))
                    b + (2f * s - 1f) * (d - b)
                }
            }
            LayerBlendMode.HARD_LIGHT -> if (s < 0.5f) 2f * b * s else 1f - 2f * (1f - b) * (1f - s)
            LayerBlendMode.DARKEN -> min(b, s)
            LayerBlendMode.LIGHTEN -> if (b > s) b else s
            LayerBlendMode.COLOR_DODGE -> {
                if (b <= 0f) 0f
                else if (s >= 1f) 1f
                else min(1f, b / (1f - s).coerceAtLeast(0.004f))
            }
            LayerBlendMode.COLOR_BURN -> {
                if (b >= 1f) 1f
                else if (s <= 0f) 0f
                else 1f - min(1f, (1f - b) / s.coerceAtLeast(0.004f))
            }
            LayerBlendMode.DIFFERENCE -> kotlin.math.abs(b - s)
            LayerBlendMode.EXCLUSION -> b + s - 2f * b * s
        }.coerceIn(0f, 1f)
    }
}
