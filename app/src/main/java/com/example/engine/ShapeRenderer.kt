package com.example.engine

import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.Camera
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.util.LruCache
import com.example.model.ShapeEmbossMode
import com.example.model.ShapeOverlayLayer
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

object ShapeRenderer {

    private val shapePreviewCache = object : LruCache<String, Bitmap>(10 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }

    fun clearCache() {
        shapePreviewCache.evictAll()
    }

    fun drawShapeLayer(
        canvas: Canvas,
        imageRect: RectF,
        layer: ShapeOverlayLayer,
        usePreviewCache: Boolean
    ): RectF {
        val shortSide = min(imageRect.width(), imageRect.height())
        val cx = imageRect.left + layer.x * imageRect.width()
        val cy = imageRect.top + layer.y * imageRect.height()
        val w = (layer.widthRatio * shortSide).coerceAtLeast(16f)
        val h = (layer.heightRatio * shortSide).coerceAtLeast(12f)
        val halfW = w / 2f
        val halfH = h / 2f

        val hasComplexEffects = layer.shadow.enabled ||
            layer.extrusion3d.enabled ||
            layer.emboss.mode != ShapeEmbossMode.NONE ||
            layer.bevel.enabled ||
            layer.glow.outerEnabled ||
            layer.glow.innerEnabled ||
            layer.surface.metallicIntensity > 0.02f ||
            layer.surface.glassIntensity > 0.02f ||
            layer.surface.softLightingIntensity > 0.02f ||
            layer.surface.gradientDepthIntensity > 0.02f ||
            layer.surface.highlightIntensity > 0.02f

        if (usePreviewCache && hasComplexEffects) {
            val cacheKey = "${layer.copy(x = 0f, y = 0f, rotationDegrees = 0f, isLocked = false, lockMode = com.example.model.LayerLockMode.NONE, parentGroupId = null).hashCode()}_${shortSide.roundToInt()}"
            val cached = shapePreviewCache.get(cacheKey)?.takeIf { !it.isRecycled }
                ?: renderShapeBitmap(w, h, shortSide, layer)?.also {
                    shapePreviewCache.put(cacheKey, it)
                }

            if (cached != null) {
                canvas.save()
                canvas.translate(cx, cy)
                canvas.rotate(layer.rotationDegrees)
                canvas.drawBitmap(
                    cached,
                    -cached.width / 2f,
                    -cached.height / 2f,
                    Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
                )
                canvas.restore()
                return RectF(cx - halfW, cy - halfH, cx + halfW, cy + halfH)
            }
        }

        canvas.save()
        canvas.translate(cx, cy)
        canvas.rotate(layer.rotationDegrees)
        val localBounds = RectF(-halfW, -halfH, halfW, halfH)
        drawDirectShape(canvas, localBounds, shortSide, layer)
        canvas.restore()

        return RectF(cx - halfW, cy - halfH, cx + halfW, cy + halfH)
    }

    private fun renderShapeBitmap(
        w: Float,
        h: Float,
        shortSide: Float,
        layer: ShapeOverlayLayer
    ): Bitmap? {
        val unitScale = (shortSide / 420f).coerceAtLeast(0.5f)
        val extraBlur = max(layer.shadow.blurRadius + layer.shadow.distance, layer.glow.outerRadius)
        val extraBevel = if (layer.bevel.enabled && !layer.bevel.isInnerBevel) layer.bevel.bevelSize + layer.bevel.bevelDepth else 0f
        val margin = ((extraBlur + extraBevel + layer.extrusion3d.depth + layer.extrusion3d.shadowDepth + layer.strokeWidth) * unitScale + 36f)
            .coerceIn(28f, 260f)
        val bmpW = (w + margin * 2f).roundToInt().coerceIn(32, 1500)
        val bmpH = (h + margin * 2f).roundToInt().coerceIn(32, 1500)
        val bmp = runCatching { Bitmap.createBitmap(bmpW, bmpH, Bitmap.Config.ARGB_8888) }.getOrNull()
            ?: return null
        val c = Canvas(bmp)
        c.translate(bmpW / 2f, bmpH / 2f)
        drawDirectShape(c, RectF(-w / 2f, -h / 2f, w / 2f, h / 2f), shortSide, layer)
        return bmp
    }

    private fun drawDirectShape(
        canvas: Canvas,
        bounds: RectF,
        shortSide: Float,
        layer: ShapeOverlayLayer
    ) {
        val unitScale = (shortSide / 420f).coerceAtLeast(0.5f)
        val path = ShapePathBuilder.buildShapePath(layer.type, bounds, layer.cornerRadiusRatio)
        val isLine = layer.type.isLine

        canvas.save()
        // Optional 3D Camera Perspective Tilt
        if (layer.extrusion3d.enabled && (abs(layer.extrusion3d.perspectiveX) > 0.2f || abs(layer.extrusion3d.perspectiveY) > 0.2f)) {
            val cam = Camera()
            val matrix = Matrix()
            cam.save()
            cam.rotateX(layer.extrusion3d.perspectiveY.coerceIn(-45f, 45f))
            cam.rotateY(layer.extrusion3d.perspectiveX.coerceIn(-45f, 45f))
            cam.getMatrix(matrix)
            cam.restore()
            canvas.concat(matrix)
        }

        // 1. Drop Shadow
        if (layer.shadow.enabled) {
            val rad = layer.shadow.angleDegrees * (PI / 180.0)
            val dx = (cos(rad).toFloat() * layer.shadow.distance + layer.shadow.offsetX) * unitScale
            val dy = (sin(rad).toFloat() * layer.shadow.distance + layer.shadow.offsetY) * unitScale
            val blurPx = (layer.shadow.blurRadius * unitScale).coerceAtLeast(0.8f)

            val sPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = ColorStudioManager.withAlpha(layer.shadow.colorInt, layer.shadow.opacity * layer.opacity)
                style = if (isLine) Paint.Style.STROKE else Paint.Style.FILL
                strokeWidth = max(layer.strokeWidth * unitScale, 4f)
                maskFilter = BlurMaskFilter(blurPx, BlurMaskFilter.Blur.NORMAL)
            }
            if (isLine) {
                GradientShaderBuilder.applyStrokeStyle(sPaint, layer.strokeStyle, sPaint.strokeWidth)
            }
            canvas.save()
            canvas.translate(dx, dy)
            canvas.drawPath(path, sPaint)
            canvas.restore()
        }

        // 2. Outer Glow
        ShapeEffectRenderer.drawOuterGlow(canvas, path, unitScale, layer)

        // 3. Outer Bevel & Outer Shadow mode
        ShapeEffectRenderer.drawOuterBevelAndShadow(canvas, path, unitScale, layer)

        // 4. 3D Extrusion
        ShapeEffectRenderer.draw3DExtrusion(canvas, path, unitScale, layer)

        // 5. Main Fill (closed shapes only)
        if (!isLine) {
            val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.FILL
                if (layer.useGradient) {
                    shader = GradientShaderBuilder.buildShader(layer.gradient, bounds, layer.opacity)
                } else {
                    color = ColorStudioManager.withAlpha(layer.fillColor, layer.opacity)
                }
            }
            canvas.drawPath(path, fillPaint)
        }

        // 6. Interior Surface Finishes (Metallic, Glass, Soft Lighting, Gradient Depth, Highlight, Inner Glow, Inner Bevel, Emboss, Engrave, Inner Shadow)
        ShapeEffectRenderer.drawInteriorSurfaceAndReliefEffects(canvas, path, bounds, unitScale, layer)

        // 7. Stroke (always drawn for lines, or when strokeWidth > 0 for closed shapes)
        val strokePx = if (isLine) max(layer.strokeWidth * unitScale, 4f) else layer.strokeWidth * unitScale
        if (strokePx > 0.3f) {
            val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = strokePx
                if (isLine && layer.useGradient) {
                    shader = GradientShaderBuilder.buildShader(layer.gradient, bounds, layer.opacity)
                } else if (isLine) {
                    color = ColorStudioManager.withAlpha(layer.fillColor, layer.opacity)
                } else {
                    color = ColorStudioManager.withAlpha(layer.strokeColor, layer.opacity)
                }
            }
            GradientShaderBuilder.applyStrokeStyle(strokePaint, layer.strokeStyle, strokePx)
            canvas.drawPath(path, strokePaint)
        }

        canvas.restore()
    }
}
