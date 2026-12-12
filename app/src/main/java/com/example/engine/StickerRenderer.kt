package com.example.engine

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import android.util.LruCache
import com.example.model.ShapeEmbossMode
import com.example.model.StickerOverlayLayer
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

object StickerRenderer {

    private val stickerRenderCache = object : LruCache<String, Bitmap>(10 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }

    fun clearCache() {
        stickerRenderCache.evictAll()
    }

    fun drawStickerLayer(
        context: Context,
        canvas: Canvas,
        imageRect: RectF,
        layer: StickerOverlayLayer,
        usePreviewCache: Boolean = true
    ): RectF {
        val shortSide = min(imageRect.width(), imageRect.height())
        val cx = imageRect.left + layer.x * imageRect.width()
        val cy = imageRect.top + layer.y * imageRect.height()
        val drawW = ((if (layer.widthRatio > 0.01f) layer.widthRatio else layer.scale) * shortSide).coerceAtLeast(16f)
        val drawH = ((if (layer.heightRatio > 0.01f) layer.heightRatio else layer.scale) * shortSide).coerceAtLeast(16f)

        val reqW = drawW.roundToInt().coerceIn(24, if (usePreviewCache) 1280 else 2048)
        val reqH = drawH.roundToInt().coerceIn(24, if (usePreviewCache) 1280 else 2048)

        val baseBitmap = StickerAssetDecoder.decodeStickerBitmap(
            context = context,
            assetPath = layer.assetPath,
            drawableRes = layer.drawableRes,
            format = layer.assetFormat,
            targetWidth = reqW,
            targetHeight = reqH,
            allowCache = usePreviewCache
        ) ?: return RectF()

        val unitScale = (min(drawW, drawH) / 180f).coerceIn(0.45f, 8f)
        val alphaPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
            alpha = (layer.opacity.coerceIn(0f, 1f) * 255f).roundToInt()
        }

        val hasComplexEffects = hasEffects(layer)
        val composite = if (hasComplexEffects) {
            renderWithEffects(baseBitmap, drawW, drawH, unitScale, layer, usePreviewCache)
        } else {
            null
        }

        canvas.save()
        canvas.translate(cx, cy)
        canvas.rotate(layer.rotationDegrees)
        canvas.scale(
            if (layer.flipHorizontal) -1f else 1f,
            if (layer.flipVertical) -1f else 1f
        )

        if (composite != null) {
            val padRatioX = (composite.bitmap.width - drawW) * 0.5f
            val padRatioY = (composite.bitmap.height - drawH) * 0.5f
            val dst = RectF(
                -drawW * 0.5f - padRatioX,
                -drawH * 0.5f - padRatioY,
                drawW * 0.5f + padRatioX,
                drawH * 0.5f + padRatioY
            )
            canvas.drawBitmap(composite.bitmap, null, dst, alphaPaint)
            if (!usePreviewCache && !composite.fromCache && !composite.bitmap.isRecycled) {
                composite.bitmap.recycle()
            }
        } else {
            val dst = RectF(-drawW * 0.5f, -drawH * 0.5f, drawW * 0.5f, drawH * 0.5f)
            canvas.drawBitmap(baseBitmap, null, dst, alphaPaint)
        }

        canvas.restore()
        return RectF(cx - drawW * 0.5f, cy - drawH * 0.5f, cx + drawW * 0.5f, cy + drawH * 0.5f)
    }

    private data class RenderedComposite(
        val bitmap: Bitmap,
        val fromCache: Boolean
    )

    private fun hasEffects(layer: StickerOverlayLayer): Boolean {
        return layer.shadow.enabled ||
            layer.glow.outerEnabled ||
            layer.glow.innerEnabled ||
            (layer.outline.enabled && layer.outline.width > 0.2f) ||
            layer.emboss.mode != ShapeEmbossMode.NONE ||
            (layer.extrusion3d.enabled && layer.extrusion3d.depth > 0.5f) ||
            layer.blurRadius > 0.2f
    }

    private fun renderWithEffects(
        base: Bitmap,
        drawW: Float,
        drawH: Float,
        unitScale: Float,
        layer: StickerOverlayLayer,
        usePreviewCache: Boolean
    ): RenderedComposite {
        val pad = computeEffectPadding(unitScale, layer)
        val contentW = drawW.roundToInt().coerceIn(24, 1536)
        val contentH = drawH.roundToInt().coerceIn(24, 1536)
        val outW = (contentW + pad * 2).coerceIn(32, 2048)
        val outH = (contentH + pad * 2).coerceIn(32, 2048)

        val cacheKey = if (usePreviewCache) {
            buildString {
                append(layer.assetId ?: layer.assetPath ?: layer.drawableRes.toString())
                append('|').append(outW).append('x').append(outH)
                append('|').append(layer.shadow)
                append('|').append(layer.glow)
                append('|').append(layer.outline)
                append('|').append(layer.emboss)
                append('|').append(layer.extrusion3d)
                append('|').append(layer.blurRadius)
            }
        } else ""

        if (usePreviewCache) {
            stickerRenderCache.get(cacheKey)?.takeIf { !it.isRecycled }?.let {
                return RenderedComposite(it, fromCache = true)
            }
        }

        val outBmp = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(outBmp)
        val dst = RectF(
            pad.toFloat(),
            pad.toFloat(),
            (pad + contentW).toFloat(),
            (pad + contentH).toFloat()
        )
        val basePaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

        // Extract alpha silhouette once when needed for glowing/shadow/outline/3D/emboss
        val alphaMask = runCatching { base.extractAlpha() }.getOrNull()

        // 1. Shadow
        if (layer.shadow.enabled && alphaMask != null) {
            val s = layer.shadow
            val rad = s.angleDegrees * (PI / 180.0)
            val distPx = s.distance * unitScale
            val sx = cos(rad).toFloat() * distPx
            val sy = sin(rad).toFloat() * distPx
            val blurPx = max(s.blurRadius * unitScale, 0.8f)
            val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
                color = s.colorInt
                alpha = 215
                maskFilter = BlurMaskFilter(blurPx, BlurMaskFilter.Blur.NORMAL)
            }
            val sDst = RectF(dst).apply { offset(sx, sy) }
            canvas.drawBitmap(alphaMask, null, sDst, shadowPaint)
        }

        // 2. Outer Glow
        if (layer.glow.outerEnabled && layer.glow.outerOpacity > 0.01f && alphaMask != null) {
            val g = layer.glow
            val radiusPx = (g.outerRadius * unitScale).coerceAtLeast(1.2f)
            val glowAlpha = (g.outerOpacity * g.outerIntensity * 255f).roundToInt().coerceIn(8, 255)
            val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
                color = g.outerColor
                alpha = glowAlpha
                maskFilter = BlurMaskFilter(radiusPx, BlurMaskFilter.Blur.OUTER)
            }
            canvas.drawBitmap(alphaMask, null, dst, glowPaint)
            val haloPaint = Paint(glowPaint).apply {
                alpha = (glowAlpha * 0.6f).roundToInt().coerceIn(4, 255)
                maskFilter = BlurMaskFilter((radiusPx * 0.55f).coerceAtLeast(1f), BlurMaskFilter.Blur.NORMAL)
            }
            canvas.drawBitmap(alphaMask, null, dst, haloPaint)
        }

        // 3. Emboss OUTER_SHADOW
        if (layer.emboss.mode == ShapeEmbossMode.OUTER_SHADOW && alphaMask != null) {
            val e = layer.emboss
            val rad = e.lightDirectionDegrees * (PI / 180.0)
            val stepPx = (e.depth * unitScale * 0.7f).coerceAtLeast(1f)
            val eDst = RectF(dst).apply {
                offset(-cos(rad).toFloat() * stepPx, -sin(rad).toFloat() * stepPx)
            }
            val ePaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
                color = e.shadowColor
                alpha = (e.lightIntensity * 230f).roundToInt().coerceIn(16, 255)
                maskFilter = BlurMaskFilter((stepPx * 1.1f).coerceAtLeast(1f), BlurMaskFilter.Blur.OUTER)
            }
            canvas.drawBitmap(alphaMask, null, eDst, ePaint)
        }

        // 4. 3D Extrusion
        if (layer.extrusion3d.enabled && layer.extrusion3d.depth > 0.5f && alphaMask != null) {
            val ext = layer.extrusion3d
            val rad = ext.angleDegrees * (PI / 180.0)
            val dx = cos(rad).toFloat()
            val dy = sin(rad).toFloat()
            val depthPx = (ext.depth * unitScale).coerceIn(1f, 64f)
            val steps = depthPx.roundToInt().coerceIn(3, 24)

            if (ext.shadowEnabled && ext.shadowDepth > 0.5f) {
                val sd = ext.shadowDepth * unitScale
                val fPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
                    color = 0xFF000000.toInt()
                    alpha = 165
                    maskFilter = BlurMaskFilter((sd * 0.65f).coerceAtLeast(1f), BlurMaskFilter.Blur.NORMAL)
                }
                val fDst = RectF(dst).apply { offset(dx * (depthPx + sd * 0.55f), dy * (depthPx + sd * 0.55f)) }
                canvas.drawBitmap(alphaMask, null, fDst, fPaint)
            }

            val extPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
            for (i in steps downTo 1) {
                val t = i.toFloat() / steps.toFloat()
                extPaint.color = ext.colorInt
                extPaint.alpha = (255f * (0.72f + 0.28f * (1f - t))).roundToInt().coerceIn(10, 255)
                val sDst = RectF(dst).apply { offset(dx * depthPx * t, dy * depthPx * t) }
                canvas.drawBitmap(alphaMask, null, sDst, extPaint)
            }
        }

        // 5. Outline (16-angle radial silhouette dilation around transparent edge)
        if (layer.outline.enabled && layer.outline.width > 0.2f) {
            val strokePx = (layer.outline.width * unitScale).coerceIn(1f, 28f)
            val ringSteps = 12
            val tintPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
                colorFilter = PorterDuffColorFilter(layer.outline.colorInt, PorterDuff.Mode.SRC_IN)
            }
            for (k in 0 until ringSteps) {
                val theta = (2.0 * PI * k) / ringSteps
                val ox = (cos(theta) * strokePx).toFloat()
                val oy = (sin(theta) * strokePx).toFloat()
                val rDst = RectF(dst).apply { offset(ox, oy) }
                canvas.drawBitmap(base, null, rDst, tintPaint)
            }
        }

        // 6. Primary Sticker Artwork (alpha & color intact)
        canvas.drawBitmap(base, null, dst, basePaint)

        // 7. Interior Relief (Emboss / Engrave / Bevel / Inner Shadow) & Inner Glow clipped to alpha
        drawInteriorMaskEffects(canvas, base, dst, unitScale, layer)

        alphaMask?.recycle()

        val finalBmp = if (layer.blurRadius > 0.2f) {
            val normBlur = (layer.blurRadius / 32f).coerceIn(0.02f, 1f)
            BlurEngine.gaussianApproxBitmap(outBmp, normBlur).also { blurred ->
                if (blurred !== outBmp && !outBmp.isRecycled) {
                    outBmp.recycle()
                }
            }
        } else {
            outBmp
        }

        if (usePreviewCache) {
            stickerRenderCache.put(cacheKey, finalBmp)
        }
        return RenderedComposite(finalBmp, fromCache = usePreviewCache)
    }

    private fun drawInteriorMaskEffects(
        canvas: Canvas,
        base: Bitmap,
        dst: RectF,
        unitScale: Float,
        layer: StickerOverlayLayer
    ) {
        val hasEmboss = layer.emboss.mode != ShapeEmbossMode.NONE &&
            layer.emboss.mode != ShapeEmbossMode.OUTER_SHADOW
        val hasInnerGlow = layer.glow.innerEnabled && layer.glow.innerOpacity > 0.01f
        if (!hasEmboss && !hasInnerGlow) return

        val saveLayer = canvas.saveLayer(dst, null)
        val maskClipPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
            xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN)
        }

        if (hasEmboss) {
            val e = layer.emboss
            val rad = e.lightDirectionDegrees * (PI / 180.0)
            val lx = cos(rad).toFloat()
            val ly = sin(rad).toFloat()
            val depthPx = (e.depth * unitScale * 0.65f).coerceIn(1f, 20f)
            val blurPx = max(depthPx * 0.55f, 0.8f)

            val tintPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
            val punchPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
                xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_OUT)
            }

            // Highlight pass
            if (e.mode != ShapeEmbossMode.INNER_SHADOW) {
                val hSign = if (e.mode == ShapeEmbossMode.ENGRAVE) -1f else 1f
                val hLayer = canvas.saveLayer(dst, null)
                tintPaint.colorFilter = PorterDuffColorFilter(e.highlightColor, PorterDuff.Mode.SRC_IN)
                tintPaint.alpha = (e.lightIntensity * e.reliefStrength * 210f).roundToInt().coerceIn(10, 235)
                tintPaint.maskFilter = BlurMaskFilter(blurPx, BlurMaskFilter.Blur.NORMAL)
                canvas.drawBitmap(base, null, dst, tintPaint)
                val punchDst = RectF(dst).apply { offset(lx * depthPx * hSign, ly * depthPx * hSign) }
                canvas.drawBitmap(base, null, punchDst, punchPaint)
                canvas.restoreToCount(hLayer)
            }

            // Shadow pass
            val sSign = if (e.mode == ShapeEmbossMode.ENGRAVE) 1f else -1f
            val sLayer = canvas.saveLayer(dst, null)
            tintPaint.colorFilter = PorterDuffColorFilter(e.shadowColor, PorterDuff.Mode.SRC_IN)
            tintPaint.alpha = (e.lightIntensity * e.surfaceContrast * 220f).roundToInt().coerceIn(10, 240)
            tintPaint.maskFilter = BlurMaskFilter(blurPx, BlurMaskFilter.Blur.NORMAL)
            canvas.drawBitmap(base, null, dst, tintPaint)
            val punchDst = RectF(dst).apply { offset(lx * depthPx * sSign, ly * depthPx * sSign) }
            canvas.drawBitmap(base, null, punchDst, punchPaint)
            canvas.restoreToCount(sLayer)
        }

        if (hasInnerGlow) {
            val g = layer.glow
            val gLayer = canvas.saveLayer(dst, null)
            val radPx = (g.innerRadius * unitScale).coerceAtLeast(1.2f)
            val gPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
                colorFilter = PorterDuffColorFilter(g.innerColor, PorterDuff.Mode.SRC_IN)
                alpha = (g.innerOpacity * g.innerIntensity * 220f).roundToInt().coerceIn(8, 255)
                maskFilter = BlurMaskFilter(radPx, BlurMaskFilter.Blur.INNER)
            }
            canvas.drawBitmap(base, null, dst, gPaint)
            canvas.restoreToCount(gLayer)
        }

        canvas.drawBitmap(base, null, dst, maskClipPaint)
        canvas.restoreToCount(saveLayer)
    }

    private fun computeEffectPadding(unitScale: Float, layer: StickerOverlayLayer): Int {
        var maxPad = 6f
        if (layer.shadow.enabled) {
            maxPad = max(maxPad, (layer.shadow.distance + layer.shadow.blurRadius * 1.6f) * unitScale)
        }
        if (layer.glow.outerEnabled) {
            maxPad = max(maxPad, layer.glow.outerRadius * 1.8f * unitScale)
        }
        if (layer.outline.enabled) {
            maxPad = max(maxPad, layer.outline.width * 1.5f * unitScale)
        }
        if (layer.emboss.mode == ShapeEmbossMode.OUTER_SHADOW) {
            maxPad = max(maxPad, layer.emboss.depth * 1.8f * unitScale)
        }
        if (layer.extrusion3d.enabled) {
            val sd = if (layer.extrusion3d.shadowEnabled) layer.extrusion3d.shadowDepth else 0f
            maxPad = max(maxPad, (layer.extrusion3d.depth + sd) * 1.3f * unitScale)
        }
        if (layer.blurRadius > 0.2f) {
            maxPad = max(maxPad, layer.blurRadius * 1.4f * unitScale)
        }
        return maxPad.roundToInt().coerceIn(6, 160)
    }
}
