package com.pixora.studio.editors.typography

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.Camera
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PathMeasure
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import android.graphics.text.TextRunShaper
import android.icu.text.BreakIterator
import android.os.Build
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.util.LruCache
import com.pixora.studio.models.LayerLockMode
import com.pixora.studio.models.Text3DStyle
import com.pixora.studio.models.TextAlignOption
import com.pixora.studio.models.TextBackgroundShape
import com.pixora.studio.models.TextBackgroundStyle
import com.pixora.studio.models.TextEmbossMode
import com.pixora.studio.models.TextEmbossStyle
import com.pixora.studio.models.TextOverlayLayer
import com.pixora.studio.models.TextShadowMode
import com.pixora.studio.models.TextShadowStyle
import com.pixora.studio.models.TextTransformMode
import com.pixora.studio.models.TextVerticalAlign
import java.text.Normalizer
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import com.pixora.studio.editors.background.GradientShaderBuilder
import com.pixora.studio.editors.shapes.ShapePathBuilder
import com.pixora.studio.managers.ColorStudioManager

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
                canvas.scale(
                    if (layer.flipHorizontal) -1f else 1f,
                    if (layer.flipVertical) -1f else 1f
                )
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
        val styleWithoutPosition = layer.copy(
            x = 0f,
            y = 0f,
            rotationDegrees = 0f,
            flipHorizontal = false,
            flipVertical = false,
            isLocked = false,
            lockMode = LayerLockMode.NONE,
            parentGroupId = null
        )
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
        val transformMode: TextTransformMode,
        val staticLayout: StaticLayout?,
        val curvePath: Path?,
        val verticalClusters: List<String>,
        val contentWidth: Float,
        val contentHeight: Float,
        val innerBoxWidth: Float,
        val innerBoxHeight: Float,
        val bgRect: RectF
    )

    internal fun splitGraphemeClusters(text: String): List<String> {
        val normalized = normalizeUnicode(text)
        if (normalized.isEmpty()) return emptyList()
        val result = mutableListOf<String>()
        try {
            val iterator = BreakIterator.getCharacterInstance()
            iterator.setText(normalized)
            var start = iterator.first()
            var end = iterator.next()
            while (end != BreakIterator.DONE) {
                val sub = normalized.substring(start, end)
                if (sub != "\r") {
                    result.add(sub)
                }
                start = end
                end = iterator.next()
            }
        } catch (_: Throwable) {
            normalized.forEach { result.add(it.toString()) }
        }
        return result
    }

    internal fun normalizeUnicode(text: String): String {
        return try {
            Normalizer.normalize(text, Normalizer.Form.NFC)
        } catch (_: Throwable) {
            text
        }
    }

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
            textScaleX = layer.curve.scaleX.coerceIn(0.35f, 3.0f)
        }

        val mode = layer.effectiveTransformMode
        val singleLineText = normalizeUnicode(layer.text.replace("\n", " "))
        val textPadPx = (layer.paddingDp.coerceAtLeast(0f) / 360f) * shortSide
        val stretchY = layer.curve.scaleY.coerceIn(0.35f, 3.0f)

        var contentW: Float
        var contentH: Float
        var staticLayout: StaticLayout? = null
        var curvePath: Path? = null
        var verticalClusters: List<String> = emptyList()

        when (mode) {
            TextTransformMode.ARC_UP,
            TextTransformMode.CURVED -> {
                val rawW = textPaint.measureText(singleLineText).coerceAtLeast(basePixelSize * 1.5f)
                val curv = (layer.curve.curvature / 100f).coerceIn(0.05f, 1.0f)
                val archH = rawW * 0.45f * curv * stretchY
                curvePath = Path().apply {
                    moveTo(-rawW / 2f, archH * 0.35f)
                    quadTo(0f, -archH * 1.25f, rawW / 2f, archH * 0.35f)
                }
                contentW = rawW * 1.10f
                contentH = (archH + basePixelSize * 1.7f * stretchY).coerceAtLeast(basePixelSize * 2f)
            }
            TextTransformMode.ARC_DOWN -> {
                val rawW = textPaint.measureText(singleLineText).coerceAtLeast(basePixelSize * 1.5f)
                val curv = (layer.curve.curvature / 100f).coerceIn(0.05f, 1.0f)
                val archH = rawW * 0.45f * curv * stretchY
                curvePath = Path().apply {
                    moveTo(-rawW / 2f, -archH * 0.35f)
                    quadTo(0f, archH * 1.25f, rawW / 2f, -archH * 0.35f)
                }
                contentW = rawW * 1.10f
                contentH = (archH + basePixelSize * 1.7f * stretchY).coerceAtLeast(basePixelSize * 2f)
            }
            TextTransformMode.CIRCULAR -> {
                val rawW = textPaint.measureText(singleLineText).coerceAtLeast(basePixelSize * 1.5f)
                val curv = (layer.curve.curvature / 100f).coerceIn(0.05f, 1.0f)
                val circumference = max(rawW * (1.45f - 0.30f * curv), basePixelSize * 5.2f)
                val radius = (circumference / (2f * PI.toFloat())).coerceAtLeast(basePixelSize * 1.3f)
                curvePath = Path().apply {
                    // Start near top (-90 deg) clockwise so short strings sit balanced on top arc
                    addArc(
                        RectF(-radius, -radius, radius, radius),
                        -90f - 179.5f,
                        359.5f
                    )
                }
                val diameter = radius * 2f + basePixelSize * 2.2f
                contentW = diameter
                contentH = diameter
            }
            TextTransformMode.WAVE -> {
                val rawW = textPaint.measureText(singleLineText).coerceAtLeast(basePixelSize * 1.5f)
                val curv = (layer.curve.curvature / 100f).coerceIn(0.05f, 1.0f)
                val amp = basePixelSize * (0.4f + 1.25f * curv) * stretchY
                val halfW = rawW / 2f
                curvePath = Path().apply {
                    moveTo(-halfW, 0f)
                    cubicTo(-halfW * 0.5f, -amp, 0f, amp, halfW * 0.5f, -amp * 0.65f)
                    quadTo(halfW * 0.8f, amp * 0.35f, halfW, 0f)
                }
                contentW = rawW * 1.10f
                contentH = (amp * 2.3f + basePixelSize * 1.7f).coerceAtLeast(basePixelSize * 2f)
            }
            TextTransformMode.PATH -> {
                val rawW = textPaint.measureText(singleLineText).coerceAtLeast(basePixelSize * 2.2f)
                val boxW = max(rawW * 1.15f, basePixelSize * 4f)
                val boxH = max(basePixelSize * 3.5f, rawW * 0.45f)
                val pts = layer.customPathPoints
                curvePath = Path().apply {
                    if (pts.size >= 2) {
                        val first = pts.first()
                        moveTo(first.x * boxW, first.y * boxH)
                        for (i in 1 until pts.size) {
                            val p0 = pts[i - 1]
                            val p1 = pts[i]
                            val midX = ((p0.x + p1.x) * 0.5f) * boxW
                            val midY = ((p0.y + p1.y) * 0.5f) * boxH
                            if (i == 1) {
                                lineTo(midX, midY)
                            } else {
                                quadTo(p0.x * boxW, p0.y * boxH, midX, midY)
                            }
                        }
                        val last = pts.last()
                        lineTo(last.x * boxW, last.y * boxH)
                    } else {
                        // Default S-curve path
                        val curv = (layer.curve.curvature / 100f).coerceIn(0.15f, 1.0f)
                        val amp = boxH * 0.42f * curv
                        moveTo(-boxW * 0.48f, amp * 0.45f)
                        cubicTo(-boxW * 0.16f, -amp, boxW * 0.16f, amp, boxW * 0.48f, -amp * 0.45f)
                    }
                }
                val bounds = RectF()
                curvePath.computeBounds(bounds, true)
                contentW = max(bounds.width() + basePixelSize * 1.4f, rawW * 0.9f)
                contentH = max(bounds.height() + basePixelSize * 1.8f, basePixelSize * 2.4f)
            }
            TextTransformMode.VERTICAL -> {
                val clusters = splitGraphemeClusters(layer.text).filter { it != "\n" && it != " " }
                    .ifEmpty { listOf(" ") }
                verticalClusters = clusters
                val maxClusterW = clusters.maxOfOrNull { textPaint.measureText(it) } ?: basePixelSize
                val stepY = basePixelSize * 1.15f * layer.lineSpacingMult.coerceIn(0.75f, 2.2f) * stretchY
                contentW = max(maxClusterW + basePixelSize * 0.5f, basePixelSize * 1.4f)
                contentH = max(clusters.size * stepY + basePixelSize * 0.4f, basePixelSize * 1.6f)
            }
            TextTransformMode.NORMAL,
            TextTransformMode.ROTATED,
            TextTransformMode.PERSPECTIVE -> {
                val normalizedText = normalizeUnicode(layer.text)
                val maxTextWidth = (imageWidth * 0.92f).roundToInt().coerceAtLeast(64)
                val explicitW = if (layer.boxWidthRatio > 0.01f) {
                    (layer.boxWidthRatio * shortSide - textPadPx * 2f).roundToInt().coerceIn(48, (shortSide * 3.5f).roundToInt())
                } else null
                val lines = normalizedText.split("\n")
                val measuredMaxLine = lines.maxOfOrNull { textPaint.measureText(it) } ?: basePixelSize
                val layoutWidth = explicitW ?: (measuredMaxLine + basePixelSize * 0.6f).roundToInt().coerceIn(48, maxTextWidth)
                val layoutAlign = when (layer.alignment) {
                    TextAlignOption.LEFT -> Layout.Alignment.ALIGN_NORMAL
                    TextAlignOption.CENTER -> Layout.Alignment.ALIGN_CENTER
                    TextAlignOption.RIGHT -> Layout.Alignment.ALIGN_OPPOSITE
                }
                staticLayout = StaticLayout.Builder
                    .obtain(normalizedText, 0, normalizedText.length, textPaint, layoutWidth)
                    .setAlignment(layoutAlign)
                    .setLineSpacing(0f, layer.lineSpacingMult.coerceIn(0.75f, 2.2f))
                    .setIncludePad(false)
                    .build()
                contentW = staticLayout.width.toFloat()
                contentH = staticLayout.height.toFloat() * stretchY
            }
        }

        val paddedContentW = contentW + textPadPx * 2f
        val paddedContentH = contentH + textPadPx * 2f
        val finalContentW = if (layer.boxWidthRatio > 0.01f) {
            max(paddedContentW, layer.boxWidthRatio * shortSide)
        } else {
            paddedContentW
        }
        val finalContentH = if (layer.boxHeightRatio > 0.01f) {
            max(paddedContentH, layer.boxHeightRatio * shortSide)
        } else {
            paddedContentH
        }

        val bgPad = if (layer.background.shape != TextBackgroundShape.NONE) {
            (layer.background.paddingDp / 360f) * shortSide
        } else {
            0f
        }
        val bgRect = RectF(
            -finalContentW / 2f - bgPad,
            -finalContentH / 2f - bgPad * 0.8f,
            finalContentW / 2f + bgPad,
            finalContentH / 2f + bgPad * 0.8f
        )
        return MeasuredText(
            pixelSize = basePixelSize,
            textPaint = textPaint,
            transformMode = mode,
            staticLayout = staticLayout,
            curvePath = curvePath,
            verticalClusters = verticalClusters,
            contentWidth = max(finalContentW, bgRect.width()),
            contentHeight = max(finalContentH, bgRect.height()),
            innerBoxWidth = finalContentW,
            innerBoxHeight = finalContentH,
            bgRect = bgRect
        )
    }

    private fun computeExtraMargin(pixelSize: Float, layer: TextOverlayLayer): Float {
        var extra = pixelSize * 0.65f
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
            val maxExtraStroke = layer.outline.extraStrokes.maxOfOrNull { it.width } ?: 0f
            extra += max(layer.outline.width, maxExtraStroke) * (pixelSize / 20f)
        }
        if (layer.background.shape != TextBackgroundShape.NONE) {
            extra += pixelSize * 0.5f + layer.background.borderWidth * 2f + layer.background.shadowBlur
        }
        val perspMag = max(
            abs(layer.perspectiveX) + abs(layer.extrusion3d.perspectiveX),
            abs(layer.perspectiveY) + abs(layer.extrusion3d.perspectiveY)
        )
        if (perspMag > 1f) {
            extra += pixelSize * 0.9f
        }
        return extra.coerceIn(24f, pixelSize * 3.8f + 56f)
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
        canvas.scale(
            if (layer.flipHorizontal) -1f else 1f,
            if (layer.flipVertical) -1f else 1f
        )

        // 1. Background Behind Text
        if (layer.background.shape != TextBackgroundShape.NONE) {
            drawTextBackground(canvas, m.bgRect, layer.background, shortSide, unitScale)
        }

        // Apply 3D Perspective Tilt via android.graphics.Camera around text center
        val perspX = (layer.perspectiveX + if (layer.extrusion3d.enabled) layer.extrusion3d.perspectiveX else 0f)
            .coerceIn(-55f, 55f)
        val perspY = (layer.perspectiveY + if (layer.extrusion3d.enabled) layer.extrusion3d.perspectiveY else 0f)
            .coerceIn(-55f, 55f)
        if (abs(perspX) > 0.2f || abs(perspY) > 0.2f) {
            val cam = Camera()
            val matrix = Matrix()
            cam.save()
            cam.rotateX(perspY)
            cam.rotateY(perspX)
            cam.getMatrix(matrix)
            cam.restore()
            canvas.concat(matrix)
        }

        val textBounds = RectF(-m.contentWidth / 2f, -m.contentHeight / 2f, m.contentWidth / 2f, m.contentHeight / 2f)
        val textPadPx = (layer.paddingDp.coerceAtLeast(0f) / 360f) * shortSide
        val isNormalStatic = m.staticLayout != null
        val stretchY = if (isNormalStatic) layer.curve.scaleY.coerceIn(0.35f, 3.0f) else 1f
        val singleNormalized = normalizeUnicode(layer.text.replace("\n", " "))

        val drawTextBlock: (Canvas, TextPaint) -> Unit = { targetCanvas, paint ->
            targetCanvas.save()
            val cPath = m.curvePath
            val layout = m.staticLayout
            if (m.transformMode == TextTransformMode.VERTICAL) {
                val clusters = m.verticalClusters
                val stepY = m.pixelSize * 1.15f * layer.lineSpacingMult.coerceIn(0.75f, 2.2f) * layer.curve.scaleY.coerceIn(0.35f, 3.0f)
                val totalH = clusters.size * stepY
                val startY = when (layer.verticalAlignment) {
                    TextVerticalAlign.TOP -> -m.innerBoxHeight / 2f + textPadPx + m.pixelSize * 0.9f
                    TextVerticalAlign.CENTER -> -totalH / 2f + m.pixelSize * 0.85f
                    TextVerticalAlign.BOTTOM -> m.innerBoxHeight / 2f - textPadPx - totalH + m.pixelSize * 0.85f
                }
                paint.textAlign = Paint.Align.CENTER
                clusters.forEachIndexed { idx, cluster ->
                    targetCanvas.drawText(cluster, 0f, startY + idx * stepY, paint)
                }
                paint.textAlign = Paint.Align.LEFT
            } else if (cPath != null) {
                drawShapedTextAlongPath(
                    canvas = targetCanvas,
                    text = singleNormalized,
                    path = cPath,
                    alignment = layer.alignment,
                    isCircular = m.transformMode == TextTransformMode.CIRCULAR,
                    paint = paint,
                    verticalOffset = m.pixelSize * 0.35f
                )
            } else if (layout != null) {
                val scaledLayoutH = layout.height * stretchY
                val startY = when (layer.verticalAlignment) {
                    TextVerticalAlign.TOP -> -m.innerBoxHeight / 2f + textPadPx
                    TextVerticalAlign.CENTER -> -scaledLayoutH / 2f
                    TextVerticalAlign.BOTTOM -> m.innerBoxHeight / 2f - textPadPx - scaledLayoutH
                }
                val startX = when (layer.alignment) {
                    TextAlignOption.LEFT -> -m.innerBoxWidth / 2f + textPadPx
                    TextAlignOption.CENTER -> -layout.width / 2f
                    TextAlignOption.RIGHT -> m.innerBoxWidth / 2f - textPadPx - layout.width
                }
                targetCanvas.translate(startX, startY)
                if (stretchY != 1f) {
                    targetCanvas.scale(1f, stretchY)
                }
                val updatedLayout = StaticLayout.Builder
                    .obtain(normalizeUnicode(layer.text), 0, normalizeUnicode(layer.text).length, paint, layout.width)
                    .setAlignment(layout.alignment)
                    .setLineSpacing(0f, layer.lineSpacingMult.coerceIn(0.75f, 2.2f))
                    .setIncludePad(false)
                    .build()
                updatedLayout.draw(targetCanvas)
            }
            targetCanvas.restore()
        }

        // 2. Outer Drop Shadow Pass (Soft or Hard)
        if (layer.shadow.enabled && layer.shadow.mode != TextShadowMode.INNER) {
            drawShadowPass(m, unitScale, layer.shadow, drawTextBlock, canvas)
        }

        // 3. Glow Pass (Neon / Outer / Soft Glow)
        if (layer.glow.enabled) {
            drawGlowPass(m, unitScale, layer, drawTextBlock, canvas)
        }

        // 4. 3D Extrusion Pass
        if (layer.extrusion3d.enabled) {
            draw3DExtrusionPass(m, unitScale, layer.extrusion3d, layer.opacity, drawTextBlock, canvas)
        }

        // 5. Multi-Stroke & Primary Outline Pass (widest extra strokes behind primary stroke)
        if (layer.outline.extraStrokes.isNotEmpty()) {
            layer.outline.extraStrokes
                .sortedByDescending { it.width }
                .forEach { extra ->
                    if (extra.width > 0.2f) {
                        val extraPaint = TextPaint(m.textPaint).apply {
                            style = Paint.Style.STROKE
                            strokeWidth = extra.width * unitScale
                            strokeJoin = Paint.Join.ROUND
                            strokeCap = Paint.Cap.ROUND
                            if (extra.useGradient) {
                                shader = GradientShaderBuilder.buildShader(extra.gradient, textBounds, layer.opacity)
                            } else {
                                color = ColorStudioManager.withAlpha(extra.colorInt, layer.opacity)
                            }
                        }
                        drawTextBlock(canvas, extraPaint)
                    }
                }
        }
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

        // 6. Main Fill Pass (Solid or Linear/Radial/Sweep Gradient)
        val fillPaint = TextPaint(m.textPaint).apply {
            style = Paint.Style.FILL
            if (layer.gradient.enabled) {
                shader = GradientShaderBuilder.buildShader(layer.gradient, textBounds, layer.opacity)
            } else {
                color = ColorStudioManager.withAlpha(layer.colorInt, layer.opacity)
            }
        }
        drawTextBlock(canvas, fillPaint)

        // 7. Dedicated Inner Shadow Pass (when enabled directly or mode == INNER)
        if (layer.shadow.enabled && (layer.shadow.innerEnabled || layer.shadow.mode == TextShadowMode.INNER)) {
            val innerStyle = TextEmbossStyle(
                mode = TextEmbossMode.INNER_SHADOW,
                shadowColor = if (layer.shadow.innerEnabled) layer.shadow.innerColorInt else layer.shadow.colorInt,
                intensity = 1f,
                directionDegrees = layer.shadow.angleDegrees,
                depth = if (layer.shadow.innerEnabled) layer.shadow.innerDistance else layer.shadow.distance,
                reliefStrength = layer.shadow.opacity,
                surfaceContrast = 0.8f
            )
            drawEmbossReliefPass(
                canvas = canvas,
                m = m,
                unitScale = unitScale,
                layer = layer.copy(emboss = innerStyle),
                textBounds = textBounds,
                fillPaint = fillPaint,
                drawBlock = drawTextBlock
            )
        }

        // 8. Emboss / Bevel Relief Pass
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

    /**
     * Shapes text cleanly for Bengali (যুক্তাক্ষর, কার, ফলা, রেফ) and multilingual Unicode scripts
     * and places glyphs along any Path using PathMeasure. Uses Android TextRunShaper (API 31+)
     * with ICU BreakIterator grapheme-cluster fallback for older APIs or software shadow hosts.
     */
    private fun drawShapedTextAlongPath(
        canvas: Canvas,
        text: String,
        path: Path,
        alignment: TextAlignOption,
        isCircular: Boolean,
        paint: TextPaint,
        verticalOffset: Float
    ) {
        if (text.isEmpty()) return
        val pm = PathMeasure(path, false)
        val pathLen = pm.length
        if (pathLen <= 1f) {
            canvas.drawText(text, 0f, verticalOffset, paint)
            return
        }

        val pos = FloatArray(2)
        val tan = FloatArray(2)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val drawnWithShaper = runCatching {
                val shaped = TextRunShaper.shapeTextRun(
                    text,
                    0,
                    text.length,
                    0,
                    text.length,
                    0f,
                    0f,
                    false,
                    paint
                )
                val count = shaped.glyphCount()
                if (count <= 0) return@runCatching false

                val totalAdv = shaped.advance.coerceAtLeast(1f)
                val startDist = when {
                    isCircular -> ((pathLen - totalAdv) * 0.5f).coerceAtLeast(0f)
                    alignment == TextAlignOption.LEFT -> 0f
                    alignment == TextAlignOption.RIGHT -> (pathLen - totalAdv).coerceAtLeast(0f)
                    else -> ((pathLen - totalAdv) * 0.5f).coerceAtLeast(0f)
                }

                val glyphIds = IntArray(1)
                val positions = FloatArray(2)
                for (i in 0 until count) {
                    val gx = shaped.getGlyphX(i)
                    val gy = shaped.getGlyphY(i)
                    val rawDist = startDist + gx
                    val dist = if (isCircular) {
                        ((rawDist % pathLen) + pathLen) % pathLen
                    } else {
                        rawDist.coerceIn(0f, pathLen)
                    }
                    pm.getPosTan(dist, pos, tan)
                    val angle = Math.toDegrees(atan2(tan[1].toDouble(), tan[0].toDouble())).toFloat()
                    glyphIds[0] = shaped.getGlyphId(i)
                    positions[0] = 0f
                    positions[1] = gy + verticalOffset

                    canvas.save()
                    canvas.translate(pos[0], pos[1])
                    canvas.rotate(angle)
                    canvas.drawGlyphs(glyphIds, 0, positions, 0, 1, shaped.getFont(i), paint)
                    canvas.restore()
                }
                true
            }.getOrDefault(false)
            if (drawnWithShaper) return
        }

        // Grapheme-cluster fallback (keeps Bengali conjuncts + combining vowel signs intact)
        val clusters = splitGraphemeClusters(text)
        if (clusters.isEmpty()) return
        val widths = FloatArray(clusters.size)
        var totalAdv = 0f
        for (i in clusters.indices) {
            widths[i] = paint.measureText(clusters[i])
            totalAdv += widths[i]
        }
        val startDist = when {
            isCircular -> ((pathLen - totalAdv) * 0.5f).coerceAtLeast(0f)
            alignment == TextAlignOption.LEFT -> 0f
            alignment == TextAlignOption.RIGHT -> (pathLen - totalAdv).coerceAtLeast(0f)
            else -> ((pathLen - totalAdv) * 0.5f).coerceAtLeast(0f)
        }

        var cursor = startDist
        val prevAlign = paint.textAlign
        paint.textAlign = Paint.Align.CENTER
        for (i in clusters.indices) {
            val w = widths[i]
            val mid = cursor + w * 0.5f
            val dist = if (isCircular) {
                ((mid % pathLen) + pathLen) % pathLen
            } else {
                mid.coerceIn(0f, pathLen)
            }
            pm.getPosTan(dist, pos, tan)
            val angle = Math.toDegrees(atan2(tan[1].toDouble(), tan[0].toDouble())).toFloat()
            canvas.save()
            canvas.translate(pos[0], pos[1])
            canvas.rotate(angle)
            canvas.drawText(clusters[i], 0f, verticalOffset, paint)
            canvas.restore()
            cursor += w
        }
        paint.textAlign = prevAlign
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
        val isHard = shadow.mode == TextShadowMode.HARD_OUTER
        val blurPx = if (isHard) 0f else (shadow.blurRadius * unitScale).coerceAtLeast(0.5f)
        val spreadPx = (shadow.spread * unitScale).coerceAtLeast(0f)

        val sPaint = TextPaint(m.textPaint).apply {
            color = ColorStudioManager.withAlpha(shadow.colorInt, shadow.opacity)
            style = if (spreadPx > 0.5f) Paint.Style.FILL_AND_STROKE else Paint.Style.FILL
            strokeWidth = spreadPx * 2f
            strokeJoin = Paint.Join.ROUND
            maskFilter = if (blurPx >= 0.5f) BlurMaskFilter(blurPx, BlurMaskFilter.Blur.NORMAL) else null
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
        val stepPx = (emboss.depth * unitScale * 0.9f).coerceAtLeast(1.8f)
        val lx = cos(rad).toFloat() * stepPx * sign
        val ly = sin(rad).toFloat() * stepPx * sign

        val w = (max(textBounds.width(), m.contentWidth) + stepPx * 8f + 36f).roundToInt().coerceIn(32, 1600)
        val h = (max(textBounds.height(), m.contentHeight) + stepPx * 8f + 36f).roundToInt().coerceIn(32, 1600)
        val scratch = runCatching { Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888) }.getOrNull() ?: return
        val sCanvas = Canvas(scratch)
        val maskPaint = TextPaint(m.textPaint).apply { color = Color.WHITE; style = Paint.Style.FILL }

        sCanvas.save()
        sCanvas.translate(w / 2f, h / 2f)
        drawBlock(sCanvas, maskPaint)
        sCanvas.restore()

        val reliefAlpha = (emboss.intensity * (0.45f + emboss.reliefStrength * 0.55f) * layer.opacity)
            .coerceIn(0.18f, 1f)
        val shadowAlpha = (emboss.intensity * (0.55f + emboss.surfaceContrast * 0.45f) * layer.opacity)
            .coerceIn(0.24f, 1f)
        val blurPx = (stepPx * (1.15f - emboss.surfaceContrast * 0.55f)).coerceAtLeast(1.2f)

        if (emboss.mode == TextEmbossMode.OUTER_SHADOW) {
            val alphaMask = runCatching { scratch.extractAlpha() }.getOrNull()
            if (alphaMask != null) {
                val outPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
                    color = ColorStudioManager.withAlpha(emboss.shadowColor, shadowAlpha)
                    maskFilter = BlurMaskFilter(blurPx, BlurMaskFilter.Blur.NORMAL)
                }
                canvas.save()
                canvas.translate(-lx * 1.15f, -ly * 1.15f)
                canvas.drawBitmap(alphaMask, -w / 2f, -h / 2f, outPaint)
                canvas.restore()
                alphaMask.recycle()
            } else {
                val outPaint = TextPaint(m.textPaint).apply {
                    color = ColorStudioManager.withAlpha(emboss.shadowColor, shadowAlpha)
                    maskFilter = BlurMaskFilter(blurPx, BlurMaskFilter.Blur.NORMAL)
                }
                canvas.save()
                canvas.translate(-lx * 1.15f, -ly * 1.15f)
                drawBlock(canvas, outPaint)
                canvas.restore()
            }
            scratch.recycle()
            return
        }

        val reliefBmp = runCatching { Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888) }.getOrNull()
        if (reliefBmp == null) {
            scratch.recycle()
            return
        }
        val rCanvas = Canvas(reliefBmp)

        // When base text is bright/white and highlight is also near-white, add subtle sculpted bevel tone
        // so Emboss / Bevel light side stays distinctly visible without requiring 3D extrusion.
        val fillLuminance = Color.luminance(layer.colorInt)
        val hiLuminance = Color.luminance(emboss.highlightColor)
        if (!layer.gradient.enabled && fillLuminance > 0.72f && hiLuminance > 0.85f &&
            emboss.mode != TextEmbossMode.INNER_SHADOW
        ) {
            val tintPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = darkenOrMix(emboss.shadowColor, 0.25f)
                alpha = (reliefAlpha * 42f).roundToInt().coerceIn(10, 56)
            }
            rCanvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), tintPaint)
        }

        val cutPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_OUT)
        }

        // 1. Dark recessed edge / inner shadow cutout (extracted to ALPHA_8 so BlurMaskFilter truly blurs!)
        val shEdge = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val slC = Canvas(shEdge)
        slC.drawBitmap(scratch, 0f, 0f, null)
        slC.drawBitmap(scratch, lx, ly, cutPaint)
        val shAlphaMask = runCatching { shEdge.extractAlpha() }.getOrNull()
        shEdge.recycle()
        if (shAlphaMask != null) {
            val shBlurPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
                color = ColorStudioManager.withAlpha(emboss.shadowColor, shadowAlpha)
                maskFilter = BlurMaskFilter(blurPx, BlurMaskFilter.Blur.NORMAL)
            }
            rCanvas.drawBitmap(shAlphaMask, 0f, 0f, shBlurPaint)
            // Add crisp bevel ridge for BEVEL / EMBOSS so depth feels razor-sharp at any contrast
            if (emboss.mode == TextEmbossMode.BEVEL || emboss.mode == TextEmbossMode.EMBOSS) {
                val crispPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
                    color = ColorStudioManager.withAlpha(emboss.shadowColor, (shadowAlpha * 0.55f).coerceIn(0.1f, 0.85f))
                }
                rCanvas.drawBitmap(shAlphaMask, 0f, 0f, crispPaint)
            }
            shAlphaMask.recycle()
        }

        // 2. Highlight sculpted bevel cutout
        if (emboss.mode != TextEmbossMode.INNER_SHADOW) {
            val hiEdge = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val hlC = Canvas(hiEdge)
            hlC.drawBitmap(scratch, 0f, 0f, null)
            hlC.drawBitmap(scratch, -lx, -ly, cutPaint)
            val hiAlphaMask = runCatching { hiEdge.extractAlpha() }.getOrNull()
            hiEdge.recycle()
            if (hiAlphaMask != null) {
                val hiBlurPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
                    color = ColorStudioManager.withAlpha(emboss.highlightColor, reliefAlpha)
                    maskFilter = BlurMaskFilter(blurPx, BlurMaskFilter.Blur.NORMAL)
                }
                rCanvas.drawBitmap(hiAlphaMask, 0f, 0f, hiBlurPaint)
                if (emboss.mode == TextEmbossMode.BEVEL) {
                    val crispHiPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
                        color = ColorStudioManager.withAlpha(emboss.highlightColor, (reliefAlpha * 0.65f).coerceIn(0.1f, 0.9f))
                    }
                    rCanvas.drawBitmap(hiAlphaMask, 0f, 0f, crispHiPaint)
                }
                hiAlphaMask.recycle()
            }
        }

        val clipMask = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN)
        }
        rCanvas.drawBitmap(scratch, 0f, 0f, clipMask)
        canvas.drawBitmap(reliefBmp, -w / 2f, -h / 2f, Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG))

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
