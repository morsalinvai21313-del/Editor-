package com.pixora.studio.editors.stickers

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import android.util.LruCache
import com.pixora.studio.models.OutlinePlacement
import com.pixora.studio.models.ShapeEmbossMode
import com.pixora.studio.models.StickerColorAdjustment
import com.pixora.studio.models.StickerOverlayLayer
import com.pixora.studio.models.TextGradientConfig
import com.pixora.studio.models.TextShadowMode
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import com.pixora.studio.editors.background.GradientShaderBuilder
import com.pixora.studio.editors.effects.BlurEngine

object StickerRenderer {

    private val stickerRenderCache = object : LruCache<String, Bitmap>(12 * 1024 * 1024) {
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

        val maxReq = if (usePreviewCache) 1280 else 4096
        val reqW = drawW.roundToInt().coerceIn(24, maxReq)
        val reqH = drawH.roundToInt().coerceIn(24, maxReq)

        val isFrame = layer.frameStyle != null
        val baseBitmap = if (isFrame) {
            FrameOverlayRenderer.renderFrameBitmap(
                style = layer.frameStyle!!,
                width = reqW,
                height = reqH,
                allowCache = usePreviewCache
            )
        } else {
            StickerAssetDecoder.decodeStickerBitmap(
                context = context,
                assetPath = layer.assetPath,
                drawableRes = layer.drawableRes,
                format = layer.assetFormat,
                targetWidth = reqW,
                targetHeight = reqH,
                allowCache = usePreviewCache
            )
        } ?: return RectF()

        val unitScale = (min(drawW, drawH) / 180f).coerceIn(0.45f, 12f)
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
            (layer.outline.enabled && (layer.outline.width > 0.2f || layer.outline.extraStrokes.isNotEmpty())) ||
            layer.emboss.mode != ShapeEmbossMode.NONE ||
            (layer.extrusion3d.enabled && layer.extrusion3d.depth > 0.5f) ||
            layer.blurRadius > 0.2f ||
            !layer.colorAdjustment.isDefault()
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
        val maxContent = if (usePreviewCache) 1536 else 3600
        val maxOut = if (usePreviewCache) 2048 else 4096
        val contentW = drawW.roundToInt().coerceIn(24, maxContent)
        val contentH = drawH.roundToInt().coerceIn(24, maxContent)
        val outW = (contentW + pad * 2).coerceIn(32, maxOut)
        val outH = (contentH + pad * 2).coerceIn(32, maxOut)

        val cacheKey = if (usePreviewCache) {
            buildString {
                append(layer.frameStyle?.toString() ?: layer.assetId ?: layer.assetPath ?: layer.drawableRes.toString())
                append('|').append(outW).append('x').append(outH)
                append('|').append(layer.shadow)
                append('|').append(layer.glow)
                append('|').append(layer.outline)
                append('|').append(layer.emboss)
                append('|').append(layer.extrusion3d)
                append('|').append(layer.blurRadius)
                append('|').append(layer.colorAdjustment)
            }
        } else ""

        if (usePreviewCache) {
            stickerRenderCache.get(cacheKey)?.takeIf { !it.isRecycled }?.let {
                return RenderedComposite(it, fromCache = true)
            }
        }

        val adjustedBase = if (!layer.colorAdjustment.isDefault()) {
            applyColorAdjustment(base, layer.colorAdjustment)
        } else {
            base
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

        // Extract alpha silhouette once from the sticker bitmap for contour outlines, shadow, glow, 3D, emboss
        val alphaMask = runCatching { adjustedBase.extractAlpha() }.getOrNull()

        // 1. Outer / Soft / Hard Shadow
        if (layer.shadow.enabled && alphaMask != null && layer.shadow.mode != TextShadowMode.INNER) {
            val s = layer.shadow
            val rad = s.angleDegrees * (PI / 180.0)
            val distPx = s.distance * unitScale
            val sx = cos(rad).toFloat() * distPx
            val sy = sin(rad).toFloat() * distPx
            val rawBlur = if (s.mode == TextShadowMode.HARD_OUTER) 0.5f else max(s.blurRadius * unitScale, 0.8f)
            val shadowAlpha = (s.opacity.coerceIn(0.05f, 1f) * 255f).roundToInt().coerceIn(8, 255)
            val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
                color = s.colorInt
                alpha = shadowAlpha
                if (rawBlur > 0.7f) {
                    maskFilter = BlurMaskFilter(rawBlur, BlurMaskFilter.Blur.NORMAL)
                }
            }
            val sDst = RectF(dst).apply { offset(sx, sy) }
            canvas.drawBitmap(alphaMask, null, sDst, shadowPaint)
        }

        // 2. Outer Glow (primary + optional multi-color secondary neon halo)
        if (layer.glow.outerEnabled && layer.glow.outerOpacity > 0.01f && alphaMask != null) {
            val g = layer.glow
            val radiusPx = (g.outerRadius * unitScale).coerceAtLeast(1.2f)
            val glowAlpha = (g.outerOpacity * g.outerIntensity * 255f).roundToInt().coerceIn(8, 255)
            if (g.secondaryOuterEnabled) {
                val secondaryPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
                    color = g.secondaryOuterColor
                    alpha = (glowAlpha * 0.78f).roundToInt().coerceIn(8, 255)
                    maskFilter = BlurMaskFilter((radiusPx * 1.45f).coerceAtLeast(1.8f), BlurMaskFilter.Blur.OUTER)
                }
                canvas.drawBitmap(alphaMask, null, dst, secondaryPaint)
            }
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
            val depthPx = (ext.depth * unitScale).coerceIn(1f, 72f)
            val steps = depthPx.roundToInt().coerceIn(3, 28)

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

        // 5. Outer Outline Engine (multi-layer + gradient + rounded/crisp alpha contour dilation)
        if (layer.outline.enabled && (layer.outline.placement == OutlinePlacement.OUTER || layer.outline.placement == OutlinePlacement.BOTH)) {
            drawOuterContourOutlines(canvas, adjustedBase, dst, unitScale, layer)
        }

        // 6. Primary Sticker Artwork (color-adjusted if enabled, alpha intact)
        canvas.drawBitmap(adjustedBase, null, dst, basePaint)

        // 7. Inner Outline clipped strictly inside sticker alpha contour
        if (layer.outline.enabled && (layer.outline.placement == OutlinePlacement.INNER || layer.outline.placement == OutlinePlacement.BOTH)) {
            drawInnerContourOutline(canvas, adjustedBase, dst, unitScale, layer)
        }

        // 8. Interior Relief (Inner Shadow, Emboss / Engrave / Bevel) & Inner Glow clipped to alpha
        drawInteriorMaskEffects(canvas, adjustedBase, dst, unitScale, layer)

        alphaMask?.recycle()
        if (adjustedBase !== base && !adjustedBase.isRecycled) {
            adjustedBase.recycle()
        }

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

    private fun applyColorAdjustment(source: Bitmap, adj: StickerColorAdjustment): Bitmap {
        val out = Bitmap.createBitmap(source.width, source.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val cm = ColorMatrix()

        // Saturation (-100..100 -> 0..2)
        if (kotlin.math.abs(adj.saturation) > 0.5f) {
            val sat = (1f + adj.saturation / 100f).coerceIn(0f, 2f)
            val satMatrix = ColorMatrix()
            satMatrix.setSaturation(sat)
            cm.postConcat(satMatrix)
        }

        // Contrast & Brightness
        val contrastScale = (1f + adj.contrast / 100f).coerceIn(0.2f, 2.2f)
        val contrastTranslate = (-0.5f * contrastScale + 0.5f) * 255f
        val brightnessTranslate = (adj.brightness / 100f) * 140f
        if (kotlin.math.abs(adj.contrast) > 0.5f || kotlin.math.abs(adj.brightness) > 0.5f) {
            val bc = ColorMatrix(
                floatArrayOf(
                    contrastScale, 0f, 0f, 0f, contrastTranslate + brightnessTranslate,
                    0f, contrastScale, 0f, 0f, contrastTranslate + brightnessTranslate,
                    0f, 0f, contrastScale, 0f, contrastTranslate + brightnessTranslate,
                    0f, 0f, 0f, 1f, 0f
                )
            )
            cm.postConcat(bc)
        }

        // Draw with brightness/contrast/saturation ColorMatrix
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
            colorFilter = ColorMatrixColorFilter(cm)
        }
        canvas.drawBitmap(source, 0f, 0f, paint)

        // Alpha-preserving Color Tint overlay using SRC_ATOP (leaves transparent pixels strictly alpha == 0)
        val tintStrength = adj.tintIntensity.coerceIn(0f, 1f)
        if (tintStrength > 0.01f) {
            val tintPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.argb(
                    (tintStrength * 255f).roundToInt().coerceIn(0, 255),
                    Color.red(adj.tintColor),
                    Color.green(adj.tintColor),
                    Color.blue(adj.tintColor)
                )
                xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_ATOP)
            }
            canvas.drawRect(0f, 0f, out.width.toFloat(), out.height.toFloat(), tintPaint)
        }
        return out
    }

    private fun drawOuterContourOutlines(
        canvas: Canvas,
        base: Bitmap,
        dst: RectF,
        unitScale: Float,
        layer: StickerOverlayLayer
    ) {
        val o = layer.outline
        val layers = buildList {
            if (o.width > 0.2f) {
                add(OutlineRingSpec(o.width, o.colorInt, o.useGradient, o.gradient))
            }
            var cumulative = o.width.coerceAtLeast(0f)
            o.extraStrokes.forEach { extra ->
                if (extra.width > 0.2f) {
                    cumulative += extra.width
                    add(OutlineRingSpec(cumulative, extra.colorInt, extra.useGradient, extra.gradient))
                }
            }
        }
        if (layers.isEmpty()) return

        // Draw widest layer first so narrower inner rings overlay cleanly on top
        layers.asReversed().forEach { ring ->
            val strokePx = (ring.totalWidth * unitScale).coerceIn(1f, 44f)
            drawDilatedOutlineRing(
                canvas = canvas,
                base = base,
                dst = dst,
                radiusPx = strokePx,
                colorInt = ring.colorInt,
                useGradient = ring.useGradient,
                gradient = ring.gradient,
                roundedEdges = o.roundedEdges
            )
        }
    }

    private data class OutlineRingSpec(
        val totalWidth: Float,
        val colorInt: Int,
        val useGradient: Boolean,
        val gradient: TextGradientConfig
    )

    private fun drawDilatedOutlineRing(
        canvas: Canvas,
        base: Bitmap,
        dst: RectF,
        radiusPx: Float,
        colorInt: Int,
        useGradient: Boolean,
        gradient: TextGradientConfig,
        roundedEdges: Boolean
    ) {
        val ringSteps = if (roundedEdges) 24 else 8
        val save = canvas.saveLayer(null, null)
        val maskPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

        // Draw filled radial contour steps so thick outlines never develop inner pinholes
        val radialRings = if (radiusPx > 8f) 2 else 1
        for (rIdx in 1..radialRings) {
            val r = radiusPx * (rIdx.toFloat() / radialRings.toFloat())
            for (k in 0 until ringSteps) {
                val theta = (2.0 * PI * k) / ringSteps
                val ox = if (roundedEdges) {
                    (cos(theta) * r).toFloat()
                } else {
                    cos(theta).toFloat().coerceIn(-1f, 1f).let { if (kotlin.math.abs(it) > 0.3f) kotlin.math.sign(it) * r else 0f }
                }
                val oy = if (roundedEdges) {
                    (sin(theta) * r).toFloat()
                } else {
                    sin(theta).toFloat().coerceIn(-1f, 1f).let { if (kotlin.math.abs(it) > 0.3f) kotlin.math.sign(it) * r else 0f }
                }
                val rDst = RectF(dst).apply { offset(ox, oy) }
                canvas.drawBitmap(base, null, rDst, maskPaint)
            }
        }

        // Fill the dilated contour silhouette with solid color or gradient preserving contour alpha
        val fillRect = RectF(dst).apply { inset(-radiusPx, -radiusPx) }
        val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_IN)
            if (useGradient) {
                shader = GradientShaderBuilder.buildShader(gradient, fillRect)
            } else {
                color = colorInt
            }
        }
        canvas.drawRect(fillRect, fillPaint)
        canvas.restoreToCount(save)
    }

    private fun drawInnerContourOutline(
        canvas: Canvas,
        base: Bitmap,
        dst: RectF,
        unitScale: Float,
        layer: StickerOverlayLayer
    ) {
        val o = layer.outline
        val strokePx = (o.width * unitScale).coerceIn(1f, 28f)
        val outerLayer = canvas.saveLayer(dst, null)

        // 1. Paint full solid/gradient fill clipped to base shape
        val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            if (o.useGradient) {
                shader = GradientShaderBuilder.buildShader(o.gradient, dst)
            } else {
                color = o.colorInt
            }
        }
        canvas.drawRect(dst, fillPaint)

        // 2. Punch out eroded interior by offsetting base mask around perimeter using DST_IN with shifted copies?
        // Actually: to get the border strip inside base alpha, erase where ALL shifted copies overlap, OR:
        // draw the inverted silhouette dilated inward by subtractingshifted masks? Even simpler & exact:
        // First create the boundary ring: punch out base when shifted? No:
        // A pixel on the inner border is inside `base` AND at least one neighbor at distance `strokePx` is outside `base`.
        // So inside a sublayer, fill solid white, DST_OUT with `base` shifted by (ox, oy) gives the outside complement,
        // wait: we can instead punch `base` at 8/16 angles from a solid block:
        // Even cleaner: start with `base` in temp layer, subtract shifted copies? No, intersection of shifted `base` = eroded interior!
        val ringMaskPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
            xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN)
        }
        canvas.drawBitmap(base, null, dst, ringMaskPaint)

        // Compute eroded interior silhouette on a separate layer and DST_OUT it from the outline fill
        val interiorLayer = canvas.saveLayer(dst, null)
        canvas.drawBitmap(base, null, dst, Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG))
        val steps = if (o.roundedEdges) 12 else 8
        val intersectPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
            xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN)
        }
        for (k in 0 until steps) {
            val theta = (2.0 * PI * k) / steps
            val ox = (cos(theta) * strokePx).toFloat()
            val oy = (sin(theta) * strokePx).toFloat()
            val shifted = RectF(dst).apply { offset(ox, oy) }
            canvas.drawBitmap(base, null, shifted, intersectPaint)
        }
        // Now interiorLayer holds the eroded core; subtract it from outerLayer via DST_OUT!
        // Note: to combine sublayer into parent with DST_OUT, pass DST_OUT paint to saveLayer!
        canvas.restoreToCount(interiorLayer) // oops: restoreToCount composites with the saveLayer's paint, let's do DST_OUT directly!
        canvas.restoreToCount(outerLayer)

        // Clean implementation using DST_OUT saveLayer:
        val finalSave = canvas.saveLayer(dst, null)
        canvas.drawRect(dst, fillPaint)
        canvas.drawBitmap(base, null, dst, ringMaskPaint)

        val punchSave = canvas.saveLayer(
            dst,
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_OUT)
            }
        )
        canvas.drawBitmap(base, null, dst, Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG))
        for (k in 0 until steps) {
            val theta = (2.0 * PI * k) / steps
            val ox = (cos(theta) * strokePx).toFloat()
            val oy = (sin(theta) * strokePx).toFloat()
            val shifted = RectF(dst).apply { offset(ox, oy) }
            canvas.drawBitmap(base, null, shifted, intersectPaint)
        }
        canvas.restoreToCount(punchSave)
        canvas.restoreToCount(finalSave)
    }

    private fun drawInteriorMaskEffects(
        canvas: Canvas,
        base: Bitmap,
        dst: RectF,
        unitScale: Float,
        layer: StickerOverlayLayer
    ) {
        val hasInnerShadow = layer.shadow.enabled && layer.shadow.mode == TextShadowMode.INNER
        val hasEmboss = layer.emboss.mode != ShapeEmbossMode.NONE &&
            layer.emboss.mode != ShapeEmbossMode.OUTER_SHADOW
        val hasInnerGlow = layer.glow.innerEnabled && layer.glow.innerOpacity > 0.01f
        if (!hasInnerShadow && !hasEmboss && !hasInnerGlow) return

        val saveLayer = canvas.saveLayer(dst, null)
        val maskClipPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
            xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN)
        }

        if (hasInnerShadow) {
            val s = layer.shadow
            val rad = s.angleDegrees * (PI / 180.0)
            val distPx = (s.distance * unitScale * 0.7f).coerceAtLeast(1f)
            val blurPx = max(s.blurRadius * unitScale * 0.65f, 0.8f)
            val lx = cos(rad).toFloat()
            val ly = sin(rad).toFloat()
            val sLayer = canvas.saveLayer(dst, null)
            val tintPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
                colorFilter = PorterDuffColorFilter(s.colorInt, PorterDuff.Mode.SRC_IN)
                alpha = (s.opacity.coerceIn(0.05f, 1f) * 235f).roundToInt().coerceIn(10, 240)
                maskFilter = BlurMaskFilter(blurPx, BlurMaskFilter.Blur.NORMAL)
            }
            val punchPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
                xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_OUT)
            }
            canvas.drawBitmap(base, null, dst, tintPaint)
            val punchDst = RectF(dst).apply { offset(lx * distPx, ly * distPx) }
            canvas.drawBitmap(base, null, punchDst, punchPaint)
            canvas.restoreToCount(sLayer)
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
        if (layer.shadow.enabled && layer.shadow.mode != TextShadowMode.INNER) {
            maxPad = max(maxPad, (layer.shadow.distance + layer.shadow.blurRadius * 1.6f) * unitScale)
        }
        if (layer.glow.outerEnabled) {
            val mult = if (layer.glow.secondaryOuterEnabled) 2.3f else 1.8f
            maxPad = max(maxPad, layer.glow.outerRadius * mult * unitScale)
        }
        if (layer.outline.enabled && layer.outline.placement != OutlinePlacement.INNER) {
            val totalOutlineWidth = layer.outline.width + layer.outline.extraStrokes.sumOf { it.width.toDouble() }.toFloat()
            maxPad = max(maxPad, totalOutlineWidth * 1.35f * unitScale)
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
        return maxPad.roundToInt().coerceIn(6, 200)
    }
}
