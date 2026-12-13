package com.pixora.studio.editors.effects

import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RadialGradient
import android.graphics.Shader
import com.pixora.studio.models.EffectMaskConfig
import com.pixora.studio.models.MaskGradientMode
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

object MaskRenderer {

    /**
     * Generates a per-pixel alpha mask array (0..255) of size [width]*[height] from [mask],
     * or returns `null` if no active mask is configured (full effect across entire target).
     */
    fun renderMaskAlpha(width: Int, height: Int, mask: EffectMaskConfig): IntArray? {
        if (!mask.hasActiveMask() || width <= 0 || height <= 0) return null

        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val shortSide = min(width, height).toFloat().coerceAtLeast(8f)

        // Start filled if inverted-only or eraser-first without brush strokes
        val hasGradient = mask.gradientMode != MaskGradientMode.NONE
        val hasPositiveBrush = mask.strokes.any { !it.isEraser && it.points.isNotEmpty() }
        if (!hasGradient && !hasPositiveBrush) {
            // If only eraser strokes exist or only invert is active, base starts fully revealed (white)
            canvas.drawColor(Color.WHITE)
        }

        // 1. Optional Linear / Radial Gradient mask layer
        when (mask.gradientMode) {
            MaskGradientMode.NONE -> Unit
            MaskGradientMode.LINEAR -> {
                val x1 = mask.gradStartX * width
                val y1 = mask.gradStartY * height
                val x2 = mask.gradEndX * width
                val y2 = mask.gradEndY * height
                val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    shader = LinearGradient(
                        x1, y1, x2, y2,
                        Color.WHITE,
                        0x00FFFFFF,
                        Shader.TileMode.CLAMP
                    )
                }
                canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), p)
            }
            MaskGradientMode.RADIAL -> {
                val cx = mask.gradStartX * width
                val cy = mask.gradStartY * height
                val ex = mask.gradEndX * width
                val ey = mask.gradEndY * height
                val r = hypot((ex - cx).toDouble(), (ey - cy).toDouble()).toFloat().coerceAtLeast(shortSide * 0.1f)
                val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    shader = RadialGradient(
                        cx, cy, r,
                        intArrayOf(Color.WHITE, 0xCCFFFFFF.toInt(), 0x00FFFFFF),
                        floatArrayOf(0f, 0.55f, 1f),
                        Shader.TileMode.CLAMP
                    )
                }
                canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), p)
            }
        }

        // 2. Brush / Eraser strokes in normalized coordinates so resolution independence holds at export
        mask.strokes.forEach { stroke ->
            if (stroke.points.isEmpty()) return@forEach
            val radiusPx = max(2f, stroke.brushSizeRatio * shortSide)
            val flowAlpha = (stroke.flow.coerceIn(0.05f, 1f) * 255f).roundToInt()
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = radiusPx * 2f
                strokeCap = Paint.Cap.ROUND
                strokeJoin = Paint.Join.ROUND
                color = Color.argb(flowAlpha, 255, 255, 255)
                if (stroke.isEraser) {
                    xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_OUT)
                }
                val softness = (1f - stroke.hardness.coerceIn(0f, 1f)) * radiusPx * 0.65f
                if (softness > 1f) {
                    maskFilter = BlurMaskFilter(softness, BlurMaskFilter.Blur.NORMAL)
                }
            }

            if (stroke.points.size == 1) {
                val pt = stroke.points[0]
                paint.style = Paint.Style.FILL
                canvas.drawCircle(pt.x * width, pt.y * height, radiusPx, paint)
            } else {
                val path = Path().apply {
                    val first = stroke.points.first()
                    moveTo(first.x * width, first.y * height)
                    for (idx in 1 until stroke.points.size) {
                        val pt = stroke.points[idx]
                        lineTo(pt.x * width, pt.y * height)
                    }
                }
                canvas.drawPath(path, paint)
            }
        }

        // 3. Optional mask feather blur across the whole mask surface
        val featherNorm = (mask.feather / 100f).coerceIn(0f, 1f)
        val workingBmp = if (featherNorm > 0.04f) {
            val blurred = BlurEngine.gaussianApproxBitmap(bmp, featherNorm * 0.35f)
            bmp.recycle()
            blurred
        } else {
            bmp
        }

        val pixels = IntArray(width * height)
        workingBmp.getPixels(pixels, 0, width, 0, 0, width, height)
        if (!workingBmp.isRecycled) workingBmp.recycle()

        val opacityScale = (mask.opacity / 100f).coerceIn(0f, 1f)
        for (i in pixels.indices) {
            val rawA = (pixels[i] ushr 24) and 0xFF
            val oriented = if (mask.inverted) 255 - rawA else rawA
            pixels[i] = (oriented * opacityScale).roundToInt().coerceIn(0, 255)
        }
        return pixels
    }

    /**
     * Generates a semi-transparent rubylith visualization overlay bitmap matching preview bounds
     * so users clearly see masked/protected vs revealed areas while painting in the Mask Editor.
     */
    fun renderMaskOverlayPreview(width: Int, height: Int, mask: EffectMaskConfig): Bitmap? {
        val pixels = renderMaskAlpha(width, height, mask) ?: return null
        for (i in pixels.indices) {
            val a = pixels[i]
            pixels[i] = if (a > 4) {
                val visAlpha = (a * 0.45f).roundToInt().coerceIn(0, 145)
                (visAlpha shl 24) or 0xFF525A
            } else {
                0
            }
        }
        return Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).apply {
            setPixels(pixels, 0, width, 0, 0, width, height)
        }
    }
}
