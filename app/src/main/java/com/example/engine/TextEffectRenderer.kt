package com.example.engine

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.Camera
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.util.LruCache
import com.example.model.Text3DStyle
import com.example.model.TextAlignOption
import com.example.model.TextBackgroundShape
import com.example.model.TextBackgroundStyle
import com.example.model.TextCurveMode
import com.example.model.TextEmbossMode
import com.example.model.TextEmbossStyle
import com.example.model.TextOverlayLayer
import com.example.model.TextShadowStyle
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

object TextEffectRenderer {

    private data class CachedTextBitmap(
        val bitmap: Bitmap,
        val halfWidth: Float,
        val halfHeight: Float
    )

    private val previewCache = object : LruCache<String, CachedTextBitmap>(12 * 1024 * 1024) {
        override fun sizeOf(key: String, value: CachedTextBitmap): Int {
            return value.bitmap.byteCount
        }
    }

    fun clearCache() {
        previewCache.evictAll()
    }

    fun drawTextLayer(
        context: Context?,
        canvas: Canvas,
        imageRect: RectF,
        layer: TextOverlayLayer,
        usePreviewCache: Boolean
    ): RectF {
        if (layer.text.isBlank()) return RectF()

        val shortSide = min(imageRect.width(), imageRect.height())
        val cx = imageRect.left + layer.x * imageRect.width()
        val cy = imageRect.top + layer.y * imageRect.height()

        if (usePreviewCache) {
            val cacheKey = buildCacheKey(layer, shortSide.roundToInt())
            val cached = previewCache.get(cacheKey)?.takeIf { !it.bitmap.isRecycled }
                ?: renderToLocalBitmap(context, layer, shortSide, imageRect.width())?.also {
                    previewCache.put(cacheKey, it)
                }

            if (cached != null) {
                val drawPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
                canvas.save()
                canvas.translate(cx, cy)
                canvas.rotate(layer.rotationDegrees)
                canvas.drawBitmap(
                    cached.bitmap,
                    -cached.bitmap.width / 2f,
                    -cached.bitmap.height / 2f,
                    drawPaint
                )
                canvas.restore()

                return RectF(
                    cx - cached.halfWidth,
                    cy - cached.halfHeight,
                    cx + cached.halfWidth,
                    cy + cached.halfHeight
                )
            }
        }

        // Direct full-res draw (software export canvas or uncached fallback)
        return drawDirect(context, canvas, cx, cy, shortSide, imageRect.width(), layer)
    }

    fun estimateDocumentShortRatios(
        context: Context?,
        layer: TextOverlayLayer,
        canvasWidth: Int,
        canvasHeight: Int
    ): Pair<Float, Float> {
        if (layer.text.isBlank()) return 0.12f to 0.08f
        val cw = canvasWidth.coerceAtLeast(1).toFloat()
        val ch = canvasHeight.coerceAtLeast(1).toFloat()
        val shortSide = min(cw, ch)
        val measured = runCatching {
            measureTextMetrics(context, layer, shortSide, cw)
        }.getOrNull()
        if (measured != null && measured.contentWidth > 0f && measured.contentHeight > 0f) {
            val padPx = measured.pixelSize * 0.36f
            val wRatio = ((measured.contentWidth + padPx) / shortSide).coerceIn(0.05f, 3.8f)
            val hRatio = ((measured.contentHeight + padPx) / shortSide).coerceIn(0.04f, 3.8f)
            return wRatio to hRatio
        }
        val lines = layer.text.split("\n").ifEmpty { listOf(layer.text) }
        val maxChars = lines.maxOfOrNull { it.length }?.coerceAtLeast(1) ?: 1
        val basePx = ((layer.fontSizeSp / 360f) * shortSide * layer.scale).coerceAtLeast(10f)
        val estW = (maxChars * basePx * 0.58f * layer.curve.scaleX + basePx * 0.8f) / shortSide
        val estH = (lines.size * basePx * 1.25f * layer.curve.scaleY + basePx * 0.5f) / shortSide
        return estW.coerceIn(0.06f, 3.8f) to estH.coerceIn(0.04f, 3.8f)
    }

    private fun buildCacheKey(layer: TextOverlayLayer, shortSidePx: Int): String {
        val styleWithoutPosition = layer.copy(x = 0f, y = 0f, rotationDegrees = 0f, isLocked = false)
        return "${styleWithoutPosition.hashCode()}_$shortSidePx"
    }

    private fun renderToLocalBitmap(
        context: Context?,
        layer: TextOverlayLayer,
        shortSide: Float,
        imageWidth: Float
    ): CachedTextBitmap? {
        val metrics = measureTextMetrics(context, layer, shortSide, imageWidth)
        val margin = computeExtraMargin(metrics.pixelSize, layer)
        val rawW = (metrics.contentWidth + margin * 2f).roundToInt().coerceIn(32, 1600)
        val rawH = (metrics.contentHeight + margin * 2f).roundToInt().coerceIn(32, 1600)

        val bmp = runCatching { Bitmap.createBitmap(rawW, rawH, Bitmap.Config.ARGB_8888) }.getOrNull()
            ?: return null
        val c = Canvas(bmp)
        val unrotated = layer.copy(rotationDegrees = 0f)
        drawDirect(context, c, rawW / 2f, rawH / 2f, shortSide, imageWidth, unrotated)
        return CachedTextBitmap(
            bitmap = bmp,
            halfWidth = metrics.contentWidth / 2f + metrics.pixelSize * 0.18f,
            halfHeight = metrics.contentHeight / 2f + metrics.pixelSize * 0.18f
        )
    }

    private data class MeasuredText(
        val pixelSize: Float,
        val textPaint: TextPaint,
        val staticLayout: StaticLayout?,
        val curvePath: Path?,
        val contentWidth: Float,
        val contentHeight: Float,
        val bgRect: RectF
    )

    private fun measureTextMetrics(
        context: Context?,
        layer: TextOverlayLayer,
        shortSide: Float,
        imageWidth: Float
    ): MeasuredText {
        val basePixelSize = ((layer.fontSizeSp / 360f) * shortSide * layer.scale).coerceAtLeast(10f)
        val textPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = basePixelSize
            typeface = FontManager.resolveTypeface(context, layer.fontId, layer.isBold, layer.isItalic)
            isUnderlineText = layer.isUnderline
            letterSpacing = layer.letterSpacing.coerceIn(-0.15f, 0.8f)
            textScaleX = layer.curve.scaleX.coerceIn(0.5f, 2.0f)
        }

        val isCurved = layer.curve.mode != TextCurveMode.NONE
        val singleLineText = layer.text.replace("\n", " ")

        val contentW: Float
        val contentH: Float
        var staticLayout: StaticLayout? = null
        var curvePath: Path? = null

        if (isCurved) {
            val rawW = textPaint.measureText(singleLineText).coerceAtLeast(basePixelSize * 1.5f)
            val stretchY = layer.curve.scaleY.coerceIn(0.5f, 2.0f)
            val curv = (layer.curve.curvature / 100f).coerceIn(0.05f, 1.0f)
            val path = Path()
            when (layer.curve.mode) {
                TextCurveMode.ARC_UP -> {
                    val archH = rawW * 0.45f * curv * stretchY
                    path.moveTo(-rawW / 2f, archH * 0.4f)
                    path.quadTo(0f, -archH * 1.3f, rawW / 2f, archH * 0.4f)
                    contentW = rawW * 1.08f
                    contentH = (archH + basePixelSize * 1.6f * stretchY).coerceAtLeast(basePixelSize * 2f)
                }
                TextCurveMode.ARC_DOWN -> {
                    val archH = rawW * 0.45f * curv * stretchY
                    path.moveTo(-rawW / 2f, -archH * 0.4f)
                    path.quadTo(0f, archH * 1.3f, rawW / 2f, -archH * 0.4f)
                    contentW = rawW * 1.08f
                    contentH = (archH + basePixelSize * 1.6f * stretchY).coerceAtLeast(basePixelSize * 2f)
                }
                TextCurveMode.CIRCLE -> {
                    val circumference = max(rawW * (1.55f - 0.35f * curv), basePixelSize * 5f)
                    val radius = (circumference / (2f * PI.toFloat())).coerceAtLeast(basePixelSize * 1.2f)
                    path.addCircle(0f, 0f, radius, Path.Direction.CW)
                    contentW = radius * 2f + basePixelSize * 2f
                    contentH = radius * 2f + basePixelSize * 2f
                }
                TextCurveMode.WAVE -> {
                    val amp = basePixelSize * (0.4f + 1.2f * curv) * stretchY
                    val halfW = rawW / 2f
                    path.moveTo(-halfW, 0f)
                    path.cubicTo(-halfW * 0.5f, -amp, 0f, amp, halfW * 0.5f, -amp * 0.6f)
                    path.quadTo(halfW * 0.8f, amp * 0.35f, halfW, 0f)
                    contentW = rawW * 1.08f
                    contentH = (amp * 2.2f + basePixelSize * 1.6f).coerceAtLeast(basePixelSize * 2f)
                }
                TextCurveMode.NONE -> {
                    contentW = rawW
                    contentH = basePixelSize * 1.4f
                }
            }
            curvePath = path
        } else {
            val maxTextWidth = (imageWidth * 0.90f).roundToInt().coerceAtLeast(64)
            val lines = layer.text.split("\n")
            val measuredMaxLine = lines.maxOfOrNull { textPaint.measureText(it) } ?: basePixelSize
            val layoutWidth = (measuredMaxLine + basePixelSize * 0.6f).roundToInt().coerceIn(48, maxTextWidth)
            val layoutAlign = when (layer.alignment) {
                TextAlignOption.LEFT -> Layout.Alignment.ALIGN_NORMAL
                TextAlignOption.CENTER -> Layout.Alignment.ALIGN_CENTER
                TextAlignOption.RIGHT -> Layout.Alignment.ALIGN_OPPOSITE
            }
            staticLayout = StaticLayout.Builder
                .obtain(layer.text, 0, layer.text.length, textPaint, layoutWidth)
                .setAlignment(layoutAlign)
                .setLineSpacing(0f, layer.lineSpacingMult.coerceIn(0.75f, 2.2f))
                .setIncludePad(false)
                .build()
            contentW = staticLayout.width.toFloat() * layer.curve.scaleX.coerceIn(0.5f, 2.0f).let { 1f } // scaleX already in paint
            contentH = staticLayout.height.toFloat() * layer.curve.scaleY.coerceIn(0.5f, 2.0f)
        }

        val bgPad = if (layer.background.shape != TextBackgroundShape.NONE) {
            (layer.background.paddingDp / 360f) * shortSide
        } else {
            0f
        }
        val bgRect = RectF(
            -contentW / 2f - bgPad,
            -contentH / 2f - bgPad * 0.8f,
            contentW / 2f + bgPad,
            contentH / 2f + bgPad * 0.8f
        )
        return MeasuredText(
            pixelSize = basePixelSize,
            textPaint = textPaint,
            staticLayout = staticLayout,
            curvePath = curvePath,
            contentWidth = max(contentW, bgRect.width()),
            contentHeight = max(contentH, bgRect.height()),
            bgRect = bgRect
        )
    }

    private fun computeExtraMargin(pixelSize: Float, layer: TextOverlayLayer): Float {
        var extra = pixelSize * 0.6f
        if (layer.shadow.enabled) {
            extra += (layer.shadow.blurRadius + layer.shadow.distance + abs(layer.shadow.offsetX) + abs(layer.shadow.offsetY) + layer.shadow.spread) * (pixelSize / 32f)
        }
        if (layer.glow.enabled) {
            extra += layer.glow.radius * (pixelSize / 26f)
        }
        if (layer.extrusion3d.enabled) {
            extra += (layer.extrusion3d.depth + layer.extrusion3d.shadowDepth) * (pixelSize / 24f)
        }
        if (layer.outline.enabled) {
            extra += layer.outline.width * (pixelSize / 22f)
        }
        if (layer.background.shape != TextBackgroundShape.NONE) {
            extra += pixelSize * 0.5f + layer.background.borderWidth * 2f + layer.background.shadowBlur
        }
        return extra.coerceIn(24f, pixelSize * 3.5f + 48f)
    }

    private fun drawDirect(
        context: Context?,
        canvas: Canvas,
        cx: Float,
        cy: Float,
        shortSide: Float,
        imageWidth: Float,
        layer: TextOverlayLayer
    ): RectF {
        val m = measureTextMetrics(context, layer, shortSide, imageWidth)
        val unitScale = (m.pixelSize / 36f).coerceAtLeast(0.45f)

        canvas.save()
        canvas.translate(cx, cy)
        canvas.rotate(layer.rotationDegrees)

        // 1. Background Behind Text
        if (layer.background.shape != TextBackgroundShape.NONE) {
            drawTextBackground(canvas, m.bgRect, layer.background, shortSide, unitScale)
        }

        // Apply 3D Perspective Tilt via android.graphics.Camera around text center
        val perspX = layer.extrusion3d.perspectiveX
        val perspY = layer.extrusion3d.perspectiveY
        if (layer.extrusion3d.enabled && (abs(perspX) > 0.2f || abs(perspY) > 0.2f)) {
            val cam = Camera()
            val matrix = Matrix()
            cam.save()
            cam.rotateX(perspY.coerceIn(-45f, 45f))
            cam.rotateY(perspX.coerceIn(-45f, 45f))
            cam.getMatrix(matrix)
            cam.restore()
            canvas.concat(matrix)
        }

        val textBounds = RectF(-m.contentWidth / 2f, -m.contentHeight / 2f, m.contentWidth / 2f, m.contentHeight / 2f)
        val stretchY = if (layer.curve.mode == TextCurveMode.NONE) layer.curve.scaleY.coerceIn(0.5f, 2.0f) else 1f

        val drawTextBlock: (Canvas, TextPaint) -> Unit = { targetCanvas, paint ->
            targetCanvas.save()
            if (stretchY != 1f) {
                targetCanvas.scale(1f, stretchY)
            }
            val layout = m.staticLayout
            val cPath = m.curvePath
            if (cPath != null) {
                val single = layer.text.replace("\n", " ")
                val alignOffset = when (layer.alignment) {
                    TextAlignOption.LEFT -> -m.contentWidth * 0.1f
                    TextAlignOption.CENTER -> 0f
                    TextAlignOption.RIGHT -> m.contentWidth * 0.1f
                }
                paint.textAlign = Paint.Align.CENTER
                targetCanvas.drawTextOnPath(single, cPath, alignOffset, m.pixelSize * 0.35f, paint)
                paint.textAlign = Paint.Align.LEFT
            } else if (layout != null) {
                targetCanvas.translate(-layout.width / 2f, -layout.height / 2f)
                val updatedLayout = StaticLayout.Builder
                    .obtain(layer.text, 0, layer.text.length, paint, layout.width)
                    .setAlignment(layout.alignment)
                    .setLineSpacing(0f, layer.lineSpacingMult.coerceIn(0.75f, 2.2f))
                    .setIncludePad(false)
                    .build()
                updatedLayout.draw(targetCanvas)
            }
            targetCanvas.restore()
        }

        // 2. Drop Shadow Pass (Custom Color, Opacity, Blur, Distance, Angle, Offset X/Y, Spread)
        if (layer.shadow.enabled) {
            drawShadowPass(m, unitScale, layer.shadow, drawTextBlock, canvas)
        }

        // 3. Glow Pass (Outer / Soft Glow)
        if (layer.glow.enabled) {
            drawGlowPass(m, unitScale, layer, drawTextBlock, canvas)
        }

        // 4. 3D Extrusion Pass (Directional stepped geometry + 3D shadow + specular highlight rim)
        if (layer.extrusion3d.enabled) {
            draw3DExtrusionPass(m, unitScale, layer.extrusion3d, layer.opacity, drawTextBlock, canvas)
        }

        // 5. Outline / Stroke Pass (Solid or Gradient)
        if (layer.outline.enabled && layer.outline.width > 0.2f) {
            val outlinePaint = TextPaint(m.textPaint).apply {
                style = Paint.Style.STROKE
                strokeWidth = layer.outline.width * unitScale
                strokeJoin = Paint.Join.ROUND
                strokeCap = Paint.Cap.ROUND
                if (layer.outline.useGradient) {
                    shader = GradientShaderBuilder.buildShader(layer.outline.gradient, textBounds, layer.opacity)
                } else {
                    color = ColorStudioManager.withAlpha(layer.outline.colorInt, layer.opacity)
                }
            }
            drawTextBlock(canvas, outlinePaint)
        }

        // 6. Main Fill Pass (Solid or Gradient) + Optional Emboss / Bevel / Inner-Shadow Relief
        val fillPaint = TextPaint(m.textPaint).apply {
            style = Paint.Style.FILL
            if (layer.gradient.enabled) {
                shader = GradientShaderBuilder.buildShader(layer.gradient, textBounds, layer.opacity)
            } else {
                color = ColorStudioManager.withAlpha(layer.colorInt, layer.opacity)
            }
        }
        drawTextBlock(canvas, fillPaint)

        if (layer.emboss.mode != TextEmbossMode.NONE) {
            drawEmbossReliefPass(canvas, m, unitScale, layer, textBounds, fillPaint, drawTextBlock)
        }

        canvas.restore()

        val pad = m.pixelSize * 0.22f
        return RectF(
            cx - m.contentWidth / 2f - pad,
            cy - m.contentHeight / 2f - pad,
            cx + m.contentWidth / 2f + pad,
            cy + m.contentHeight / 2f + pad
        )
    }

    private fun drawTextBackground(
        canvas: Canvas,
        rect: RectF,
        bg: TextBackgroundStyle,
        shortSide: Float,
        unitScale: Float
    ) {
        val cornerPx = (bg.cornerRadiusDp / 360f) * shortSide
        val path = ShapePathBuilder.buildTextBackgroundPath(bg.shape, rect, cornerPx)

        canvas.save()
        canvas.rotate(bg.rotationOffsetDegrees, rect.centerX(), rect.centerY())

        if (bg.shadowEnabled) {
            val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.FILL
                color = bg.shadowColor
                val blurPx = (bg.shadowBlur * unitScale).coerceAtLeast(1f)
                maskFilter = BlurMaskFilter(blurPx, BlurMaskFilter.Blur.NORMAL)
            }
            canvas.save()
            canvas.translate(0f, 3f * unitScale)
            canvas.drawPath(path, shadowPaint)
            canvas.restore()
        }

        val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            if (bg.useGradient) {
                shader = GradientShaderBuilder.buildShader(bg.gradient, rect, bg.opacity)
            } else {
                color = ColorStudioManager.withAlpha(bg.solidColor, bg.opacity)
            }
        }
        canvas.drawPath(path, fillPaint)

        if (bg.borderWidth > 0.2f) {
            val strokePx = bg.borderWidth * unitScale
            val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = strokePx
                color = ColorStudioManager.withAlpha(bg.borderColor, bg.opacity)
            }
            GradientShaderBuilder.applyStrokeStyle(borderPaint, bg.borderStyle, strokePx)
            canvas.drawPath(path, borderPaint)
        }

        canvas.restore()
    }

    private fun drawShadowPass(
        m: MeasuredText,
        unitScale: Float,
        shadow: TextShadowStyle,
        drawBlock: (Canvas, TextPaint) -> Unit,
        canvas: Canvas
    ) {
        val rad = shadow.angleDegrees * (PI / 180.0)
        val dx = (cos(rad).toFloat() * shadow.distance + shadow.offsetX) * unitScale
        val dy = (sin(rad).toFloat() * shadow.distance + shadow.offsetY) * unitScale
        val blurPx = (shadow.blurRadius * unitScale).coerceAtLeast(0.5f)
        val spreadPx = (shadow.spread * unitScale).coerceAtLeast(0f)

        val sPaint = TextPaint(m.textPaint).apply {
            color = ColorStudioManager.withAlpha(shadow.colorInt, shadow.opacity)
            style = if (spreadPx > 0.5f) Paint.Style.FILL_AND_STROKE else Paint.Style.FILL
            strokeWidth = spreadPx * 2f
            strokeJoin = Paint.Join.ROUND
            maskFilter = BlurMaskFilter(blurPx, BlurMaskFilter.Blur.NORMAL)
        }
        canvas.save()
        canvas.translate(dx, dy)
        drawBlock(canvas, sPaint)
        canvas.restore()
    }

    private fun drawGlowPass(
        m: MeasuredText,
        unitScale: Float,
        layer: TextOverlayLayer,
        drawBlock: (Canvas, TextPaint) -> Unit,
        canvas: Canvas
    ) {
        val glow = layer.glow
        val radiusPx = (glow.radius * unitScale).coerceAtLeast(1f)
        val alpha = (glow.opacity * glow.intensity).coerceIn(0.05f, 1f) * layer.opacity
        val blurMode = if (glow.isOuterGlow) BlurMaskFilter.Blur.OUTER else BlurMaskFilter.Blur.NORMAL

        val gPaint = TextPaint(m.textPaint).apply {
            color = ColorStudioManager.withAlpha(glow.colorInt, alpha)
            style = Paint.Style.FILL_AND_STROKE
            strokeWidth = if (glow.isSoftGlow) radiusPx * 0.45f else radiusPx * 0.2f
            strokeJoin = Paint.Join.ROUND
            maskFilter = BlurMaskFilter(radiusPx, blurMode)
        }
        drawBlock(canvas, gPaint)
        if (glow.isSoftGlow && glow.intensity > 0.4f) {
            val innerHalo = TextPaint(m.textPaint).apply {
                color = ColorStudioManager.withAlpha(glow.colorInt, (alpha * 0.65f).coerceIn(0f, 1f))
                style = Paint.Style.FILL
                maskFilter = BlurMaskFilter((radiusPx * 0.45f).coerceAtLeast(1f), BlurMaskFilter.Blur.NORMAL)
            }
            drawBlock(canvas, innerHalo)
        }
    }

    private fun draw3DExtrusionPass(
        m: MeasuredText,
        unitScale: Float,
        ext: Text3DStyle,
        textOpacity: Float,
        drawBlock: (Canvas, TextPaint) -> Unit,
        canvas: Canvas
    ) {
        val rad = ext.angleDegrees * (PI / 180.0)
        val dirX = cos(rad).toFloat()
        val dirY = sin(rad).toFloat()
        val totalDepthPx = (ext.depth * unitScale).coerceIn(1f, 80f)
        val steps = totalDepthPx.roundToInt().coerceIn(3, 28)

        if (ext.shadowEnabled && ext.shadowDepth > 0.5f) {
            val sdPx = ext.shadowDepth * unitScale
            val sPaint = TextPaint(m.textPaint).apply {
                color = ColorStudioManager.withAlpha(0xAA000000.toInt(), textOpacity * 0.7f)
                maskFilter = BlurMaskFilter((sdPx * 0.65f).coerceAtLeast(1f), BlurMaskFilter.Blur.NORMAL)
            }
            canvas.save()
            canvas.translate(dirX * (totalDepthPx + sdPx * 0.65f), dirY * (totalDepthPx + sdPx * 0.65f))
            drawBlock(canvas, sPaint)
            canvas.restore()
        }

        val extrudePaint = TextPaint(m.textPaint).apply {
            style = Paint.Style.FILL
            color = ColorStudioManager.withAlpha(ext.colorInt, textOpacity)
        }
        for (i in steps downTo 1) {
            val t = i.toFloat() / steps.toFloat()
            val stepShade = darkenOrMix(ext.colorInt, 0.72f + 0.28f * (1f - t))
            extrudePaint.color = ColorStudioManager.withAlpha(stepShade, textOpacity)
            canvas.save()
            canvas.translate(dirX * totalDepthPx * t, dirY * totalDepthPx * t)
            drawBlock(canvas, extrudePaint)
            canvas.restore()
        }

        if (ext.highlightIntensity > 0.02f) {
            val hiPaint = TextPaint(m.textPaint).apply {
                style = Paint.Style.FILL
                color = ColorStudioManager.withAlpha(ext.highlightColor, (ext.highlightIntensity * textOpacity).coerceIn(0f, 1f))
            }
            canvas.save()
            canvas.translate(-dirX * unitScale * 1.4f, -dirY * unitScale * 1.4f)
            drawBlock(canvas, hiPaint)
            canvas.restore()
        }
    }

    private fun drawEmbossReliefPass(
        canvas: Canvas,
        m: MeasuredText,
        unitScale: Float,
        layer: TextOverlayLayer,
        textBounds: RectF,
        @Suppress("UNUSED_PARAMETER") fillPaint: TextPaint,
        drawBlock: (Canvas, TextPaint) -> Unit
    ) {
        val emboss: TextEmbossStyle = layer.emboss
        val rad = emboss.directionDegrees * (PI / 180.0)
        val sign = if (emboss.mode == TextEmbossMode.ENGRAVE || emboss.mode == TextEmbossMode.INNER_SHADOW) -1f else 1f
        val stepPx = (emboss.depth * unitScale * 0.65f).coerceAtLeast(1f)
        val lx = cos(rad).toFloat() * stepPx * sign
        val ly = sin(rad).toFloat() * stepPx * sign

        val w = (textBounds.width() + stepPx * 6f + 24f).roundToInt().coerceIn(32, 1600)
        val h = (textBounds.height() + stepPx * 6f + 24f).roundToInt().coerceIn(32, 1600)
        val scratch = runCatching { Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888) }.getOrNull() ?: return
        val sCanvas = Canvas(scratch)
        val maskPaint = TextPaint(m.textPaint).apply { color = Color.WHITE; style = Paint.Style.FILL }

        // Draw alpha mask centered in scratch
        sCanvas.save()
        sCanvas.translate(w / 2f, h / 2f)
        drawBlock(sCanvas, maskPaint)
        sCanvas.restore()

        val reliefAlpha = (emboss.intensity * emboss.reliefStrength * layer.opacity).coerceIn(0.05f, 1f)
        val shadowAlpha = (reliefAlpha * (0.65f + emboss.surfaceContrast * 0.35f)).coerceIn(0.05f, 1f)
        val blurPx = (stepPx * (1.25f - emboss.surfaceContrast * 0.6f)).coerceAtLeast(0.8f)

        if (emboss.mode == TextEmbossMode.OUTER_SHADOW) {
            val outPaint = TextPaint(m.textPaint).apply {
                color = ColorStudioManager.withAlpha(emboss.shadowColor, shadowAlpha)
                maskFilter = BlurMaskFilter(blurPx, BlurMaskFilter.Blur.OUTER)
            }
            canvas.save()
            canvas.translate(-lx, -ly)
            drawBlock(canvas, outPaint)
            canvas.restore()
            scratch.recycle()
            return
        }

        // Build inner highlight & inner shadow clipped cleanly to text silhouette
        val reliefBmp = runCatching { Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888) }.getOrNull()
        if (reliefBmp == null) {
            scratch.recycle()
            return
        }
        val rCanvas = Canvas(reliefBmp)

        val hiPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = ColorStudioManager.withAlpha(emboss.highlightColor, reliefAlpha)
            maskFilter = BlurMaskFilter(blurPx, BlurMaskFilter.Blur.NORMAL)
        }
        val shPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = ColorStudioManager.withAlpha(emboss.shadowColor, shadowAlpha)
            maskFilter = BlurMaskFilter(blurPx, BlurMaskFilter.Blur.NORMAL)
        }

        // Inner highlight (shifted opposite light so exposed rim inside mask gleams)
        if (emboss.mode != TextEmbossMode.INNER_SHADOW) {
            val hiLayer = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val hlC = Canvas(hiLayer)
            hlC.drawBitmap(scratch, 0f, 0f, null)
            val cutPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_OUT)
            }
            hlC.drawBitmap(scratch, -lx, -ly, cutPaint)
            val tintPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = ColorStudioManager.withAlpha(emboss.highlightColor, reliefAlpha)
                xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_IN)
            }
            hlC.drawRect(0f, 0f, w.toFloat(), h.toFloat(), tintPaint)
            rCanvas.drawBitmap(hiLayer, 0f, 0f, hiPaint)
            hiLayer.recycle()
        }

        // Inner dark edge (shifted along light so recessed edge inside mask darkens)
        val shLayer = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val slC = Canvas(shLayer)
        slC.drawBitmap(scratch, 0f, 0f, null)
        val cutPaint2 = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_OUT)
        }
        slC.drawBitmap(scratch, lx, ly, cutPaint2)
        val tintPaint2 = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = ColorStudioManager.withAlpha(emboss.shadowColor, shadowAlpha)
            xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_IN)
        }
        slC.drawRect(0f, 0f, w.toFloat(), h.toFloat(), tintPaint2)
        rCanvas.drawBitmap(shLayer, 0f, 0f, shPaint)
        shLayer.recycle()

        // Clip relief strictly to original glyph silhouette
        val clipMask = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN)
        }
        rCanvas.drawBitmap(scratch, 0f, 0f, clipMask)
        canvas.drawBitmap(reliefBmp, -w / 2f, -h / 2f, Paint(Paint.ANTI_ALIAS_FLAG))

        reliefBmp.recycle()
        scratch.recycle()
    }

    private fun darkenOrMix(color: Int, factor: Float): Int {
        val r = (ColorStudioManager.red(color) * factor).roundToInt().coerceIn(0, 255)
        val g = (ColorStudioManager.green(color) * factor).roundToInt().coerceIn(0, 255)
        val b = (ColorStudioManager.blue(color) * factor).roundToInt().coerceIn(0, 255)
        return ColorStudioManager.argb(ColorStudioManager.alpha(color), r, g, b)
    }
}
