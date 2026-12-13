package com.pixora.studio.rendering

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.SweepGradient
import android.util.LruCache
import com.pixora.studio.models.BackgroundGradientType
import com.pixora.studio.models.BackgroundMode
import com.pixora.studio.models.BackgroundScaleMode
import com.pixora.studio.models.BackgroundState
import com.pixora.studio.models.EditorSnapshot
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import com.pixora.studio.editors.background.BackgroundAssetRenderer
import com.pixora.studio.editors.effects.BlendModeRenderer
import com.pixora.studio.editors.effects.BlurEngine
import com.pixora.studio.editors.effects.EffectRenderer
import com.pixora.studio.importing.ImageLoaderHelper
import com.pixora.studio.managers.ColorStudioManager
import com.pixora.studio.managers.ImageAdjustmentManager
import com.pixora.studio.managers.ImageEffectsManager
import com.pixora.studio.managers.ImageFilterManager
import com.pixora.studio.managers.ImageTransformManager

object ImageRenderPipeline {

    private val blurredBgCache = object : LruCache<String, Bitmap>(24 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }

    fun render(
        source: Bitmap,
        snapshot: EditorSnapshot,
        includeCrop: Boolean = true,
        context: Context? = null,
        includeOverlays: Boolean = false
    ): Bitmap {
        val flattenedBase = snapshot.flattenedImagePath?.let { path ->
            decodeFlattenedBase(path, maxTargetSide = max(source.width, source.height).coerceAtLeast(1080))
        }
        val activeSource = flattenedBase ?: source

        val transformed = if (includeCrop) {
            ImageTransformManager.applyTransform(activeSource, snapshot.transform)
        } else {
            ImageTransformManager.applyOrientation(activeSource, snapshot.transform)
        }
        if (flattenedBase != null && transformed !== flattenedBase && !flattenedBase.isRecycled) {
            flattenedBase.recycle()
        }

        val filterMatrix = ImageFilterManager.buildFilterColorMatrix(snapshot.filter)
        val combinedVignette = maxOf(snapshot.adjustments.vignette, snapshot.effects.vignette)

        val needsColorOrAdjPass = !snapshot.adjustments.isDefault() ||
            filterMatrix != null ||
            combinedVignette > 0.5f

        val adjusted = if (needsColorOrAdjPass) {
            val out = ImageAdjustmentManager.applyAdjustments(
                source = transformed,
                adj = snapshot.adjustments,
                extraColorMatrix = filterMatrix,
                totalVignette = combinedVignette
            )
            if (transformed !== source && transformed !== out) transformed.recycle()
            out
        } else {
            transformed
        }

        val legacyEffected = if (snapshot.effects.blur > 0.5f ||
            snapshot.effects.softGlow > 0.5f ||
            snapshot.effects.grain > 0.5f
        ) {
            val out = ImageEffectsManager.applyEffects(adjusted, snapshot.effects)
            if (adjusted !== source && adjusted !== out) adjusted.recycle()
            out
        } else {
            adjusted
        }

        val mainFxStack = snapshot.effectsForTarget(com.pixora.studio.models.EditorLayerItem.LAYER_MAIN_IMAGE_ID)
        val effected = if (mainFxStack.isNotEmpty()) {
            val out = EffectRenderer.renderEffectStack(
                source = legacyEffected,
                stack = mainFxStack,
                useCache = !includeOverlays,
                preserveSourceAlpha = false
            )
            if (legacyEffected !== source && legacyEffected !== out && !legacyEffected.isRecycled) {
                legacyEffected.recycle()
            }
            out
        } else {
            legacyEffected
        }

        val hasMainLegacyFx = snapshot.effectsForTarget(com.pixora.studio.models.EditorLayerItem.LAYER_MAIN_IMAGE_ID).isNotEmpty()
        val needsBackgroundPass =
            !snapshot.background.isTransparent() ||
                snapshot.background.paddingPercent > 0.1f ||
                !snapshot.imageLayerVisible

        val composited = if (needsBackgroundPass) {
            val out = compositeBackgroundAndImage(
                context = context,
                foreground = effected,
                background = snapshot.background,
                imageVisible = snapshot.imageLayerVisible,
                imageBlendMode = snapshot.imageLayerBlendMode
            )
            if (effected !== source && effected !== out) effected.recycle()
            out
        } else if (!hasMainLegacyFx && snapshot.background.isTransparent() && flattenedBase == null && !snapshot.imageLayerVisible) {
            Bitmap.createBitmap(effected.width, effected.height, Bitmap.Config.ARGB_8888)
        } else {
            effected
        }

        val finalBitmap = if (composited === source) {
            source.copy(Bitmap.Config.ARGB_8888, true)
        } else if (!composited.isMutable) {
            val mutable = composited.copy(Bitmap.Config.ARGB_8888, true)
            if (mutable !== composited) composited.recycle()
            mutable
        } else {
            composited
        }

        if (includeOverlays && context != null && snapshot.hasOverlays()) {
            val canvas = Canvas(finalBitmap)
            val rect = RectF(0f, 0f, finalBitmap.width.toFloat(), finalBitmap.height.toFloat())
            canvas.save()
            canvas.clipRect(rect)
            ImageOverlayRenderer.drawOverlays(
                context = context,
                canvas = canvas,
                imageRect = rect,
                snapshot = snapshot,
                usePreviewCache = false
            )
            canvas.restore()
        }

        return finalBitmap
    }

    private fun compositeBackgroundAndImage(
        context: Context?,
        foreground: Bitmap,
        background: BackgroundState,
        imageVisible: Boolean,
        imageBlendMode: com.pixora.studio.models.LayerBlendMode = com.pixora.studio.models.LayerBlendMode.NORMAL
    ): Bitmap {
        val w = foreground.width
        val h = foreground.height
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)

        drawBackground(context, canvas, background, w, h)

        if (imageVisible) {
            val padRatio = (background.paddingPercent / 100f).coerceIn(0f, 0.35f)
            val padPx = (min(w, h) * padRatio * 0.5f)
            val dst = RectF(padPx, padPx, w - padPx, h - padPx)
            if (imageBlendMode == com.pixora.studio.models.LayerBlendMode.NORMAL ||
                !background.isVisible ||
                background.isTransparent()
            ) {
                val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
                canvas.drawBitmap(foreground, null, dst, paint)
            } else {
                val fgPositioned = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                val fgCanvas = Canvas(fgPositioned)
                fgCanvas.drawBitmap(foreground, null, dst, Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG))
                BlendModeRenderer.compositeOnto(out, fgPositioned, imageBlendMode, 1f)
                if (!fgPositioned.isRecycled) fgPositioned.recycle()
            }
        }

        return out
    }

    fun drawBackground(
        context: Context?,
        canvas: Canvas,
        background: BackgroundState,
        targetW: Int,
        targetH: Int
    ) {
        if (!background.isVisible || background.opacity <= 0.01f || targetW <= 0 || targetH <= 0) return
        val w = targetW.toFloat()
        val h = targetH.toFloat()
        val bgAlpha = background.opacity.coerceIn(0f, 1f)

        canvas.save()
        canvas.clipRect(0f, 0f, w, h)

        when (background.mode) {
            BackgroundMode.TRANSPARENT, BackgroundMode.NONE -> Unit
            BackgroundMode.SOLID, BackgroundMode.CUSTOM_COLOR -> {
                val drawCol = ColorStudioManager.withAlpha(background.solidColor, bgAlpha)
                canvas.drawColor(drawCol)
            }
            BackgroundMode.GRADIENT -> {
                drawGradientBackground(canvas, background, w, h, bgAlpha)
            }
            BackgroundMode.IMAGE -> {
                var ownedBmp: Bitmap? = null
                val rawBmp: Bitmap? = when {
                    !background.cachedImagePath.isNullOrBlank() -> {
                        ownedBmp = ImageLoaderHelper.decodeCachedBackgroundSync(
                            background.cachedImagePath,
                            targetW,
                            targetH
                        )
                        ownedBmp
                    }
                    !background.builtinAssetId.isNullOrBlank() -> {
                        BackgroundAssetRenderer.getOrRenderAssetBitmap(
                            context = context,
                            assetId = background.builtinAssetId,
                            targetWidth = targetW,
                            targetHeight = targetH
                        )
                    }
                    else -> null
                }

                if (rawBmp != null && !rawBmp.isRecycled) {
                    val preparedBmp = if (background.blurRadius > 0.5f) {
                        getOrRenderBlurredBitmap(
                            sourceId = background.cachedImagePath ?: background.builtinAssetId ?: "img",
                            source = rawBmp,
                            blurStrength = background.blurRadius
                        )
                    } else {
                        rawBmp
                    }
                    drawTransformedBackgroundBitmap(
                        canvas = canvas,
                        bmp = preparedBmp,
                        background = background,
                        targetW = targetW,
                        targetH = targetH,
                        alphaFraction = bgAlpha
                    )
                }
                if (ownedBmp != null && !ownedBmp.isRecycled) {
                    ownedBmp.recycle()
                }
            }
        }

        val tex = background.textureConfig
        if (tex != null && tex.textureId.isNotBlank() && tex.opacity > 0.01f) {
            val texBmp = BackgroundAssetRenderer.getOrRenderAssetBitmap(
                context = context,
                assetId = tex.textureId,
                targetWidth = targetW,
                targetHeight = targetH
            )
            if (texBmp != null && !texBmp.isRecycled) {
                val preparedTex = if (background.blurRadius > 0.5f && background.mode != BackgroundMode.IMAGE) {
                    getOrRenderBlurredBitmap(tex.textureId, texBmp, background.blurRadius)
                } else {
                    texBmp
                }
                drawTextureOverlay(canvas, preparedTex, tex, w, h, bgAlpha)
            }
        }

        canvas.restore()
    }

    private fun drawGradientBackground(
        canvas: Canvas,
        background: BackgroundState,
        w: Float,
        h: Float,
        alphaFraction: Float
    ) {
        val stops = background.effectiveGradientStops()
        val colors = IntArray(stops.size) { i -> ColorStudioManager.withAlpha(stops[i].colorInt, alphaFraction) }
        val positions = FloatArray(stops.size) { i -> stops[i].position.coerceIn(0f, 1f) }
        for (i in 1 until positions.size) {
            if (positions[i] <= positions[i - 1]) {
                positions[i] = (positions[i - 1] + 0.001f).coerceAtMost(1f)
            }
        }
        val cx = w * background.gradientCenterX.coerceIn(0f, 1f)
        val cy = h * background.gradientCenterY.coerceIn(0f, 1f)
        val angleDeg = if (background.useCustomGradient) background.customGradientAngle else background.customGradientAngle
        val scale = background.gradientScale.coerceIn(0.2f, 3f)

        val shader: Shader = when (background.gradientType) {
            BackgroundGradientType.LINEAR -> {
                val rad = Math.toRadians(angleDeg.toDouble())
                val dx = kotlin.math.cos(rad).toFloat() * w * 0.5f * scale
                val dy = kotlin.math.sin(rad).toFloat() * h * 0.5f * scale
                LinearGradient(cx - dx, cy - dy, cx + dx, cy + dy, colors, positions, Shader.TileMode.CLAMP)
            }
            BackgroundGradientType.RADIAL -> {
                val radius = (max(w, h) * 0.65f * scale).coerceAtLeast(8f)
                RadialGradient(cx, cy, radius, colors, positions, Shader.TileMode.CLAMP)
            }
            BackgroundGradientType.ANGULAR -> {
                val sweep = SweepGradient(cx, cy, colors, positions)
                if (abs(angleDeg) > 0.1f) {
                    val m = Matrix().apply { setRotate(angleDeg, cx, cy) }
                    sweep.setLocalMatrix(m)
                }
                sweep
            }
        }
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.shader = shader }
        canvas.drawRect(0f, 0f, w, h, paint)
    }

    private fun drawTransformedBackgroundBitmap(
        canvas: Canvas,
        bmp: Bitmap,
        background: BackgroundState,
        targetW: Int,
        targetH: Int,
        alphaFraction: Float
    ) {
        val tw = targetW.toFloat()
        val th = targetH.toFloat()
        val bw = bmp.width.toFloat().coerceAtLeast(1f)
        val bh = bmp.height.toFloat().coerceAtLeast(1f)

        val (baseScaleX, baseScaleY) = when (background.scaleMode) {
            BackgroundScaleMode.FIT -> {
                val s = min(tw / bw, th / bh)
                s to s
            }
            BackgroundScaleMode.FILL -> {
                val s = max(tw / bw, th / bh)
                s to s
            }
            BackgroundScaleMode.STRETCH -> {
                (tw / bw) to (th / bh)
            }
            BackgroundScaleMode.CENTER -> {
                1f to 1f
            }
        }

        val zoom = background.imageZoom.coerceIn(0.25f, 5f)
        val flipX = if (background.imageFlipH) -1f else 1f
        val flipY = if (background.imageFlipV) -1f else 1f

        val matrix = Matrix().apply {
            postTranslate(-bw * 0.5f, -bh * 0.5f)
            postScale(baseScaleX * zoom * flipX, baseScaleY * zoom * flipY)
            if (abs(background.imageRotation) > 0.05f) {
                postRotate(background.imageRotation)
            }
            postTranslate(
                tw * 0.5f + background.imageOffsetX * tw * 0.5f,
                th * 0.5f + background.imageOffsetY * th * 0.5f
            )
        }

        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
            alpha = (alphaFraction * 255f).roundToInt().coerceIn(0, 255)
            colorFilter = buildBgAdjustmentFilter(
                brightness = background.imageBrightness,
                contrast = background.imageContrast,
                saturation = background.imageSaturation
            )
        }
        canvas.drawBitmap(bmp, matrix, paint)
    }

    private fun drawTextureOverlay(
        canvas: Canvas,
        bmp: Bitmap,
        tex: com.pixora.studio.models.BackgroundTextureConfig,
        w: Float,
        h: Float,
        bgAlpha: Float
    ) {
        val bw = bmp.width.toFloat().coerceAtLeast(1f)
        val bh = bmp.height.toFloat().coerceAtLeast(1f)
        val fillScale = max(w / bw, h / bh) * tex.scale.coerceIn(0.25f, 4f)

        val matrix = Matrix().apply {
            postTranslate(-bw * 0.5f, -bh * 0.5f)
            postScale(fillScale, fillScale)
            if (abs(tex.rotationDegrees) > 0.05f) {
                postRotate(tex.rotationDegrees)
            }
            postTranslate(
                w * 0.5f + tex.offsetX * w * 0.5f,
                h * 0.5f + tex.offsetY * h * 0.5f
            )
        }
        val effectiveAlpha = (tex.opacity.coerceIn(0f, 1f) * bgAlpha * 255f).roundToInt().coerceIn(0, 255)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
            alpha = effectiveAlpha
            if (Color.alpha(tex.tintColor) > 0) {
                colorFilter = PorterDuffColorFilter(tex.tintColor, PorterDuff.Mode.SRC_ATOP)
            }
        }
        canvas.drawBitmap(bmp, matrix, paint)
    }

    private fun buildBgAdjustmentFilter(
        brightness: Float,
        contrast: Float,
        saturation: Float
    ): ColorMatrixColorFilter? {
        if (abs(brightness) < 0.5f && abs(contrast) < 0.5f && abs(saturation) < 0.5f) return null
        val matrix = ColorMatrix()
        if (abs(saturation) >= 0.5f) {
            val sat = (1f + saturation / 100f).coerceIn(0f, 2f)
            matrix.postConcat(ColorMatrix().apply { setSaturation(sat) })
        }
        val scale = (1f + contrast / 100f).coerceIn(0.15f, 2.4f)
        val trans = brightness * 1.6f + 128f * (1f - scale)
        matrix.postConcat(
            ColorMatrix(
                floatArrayOf(
                    scale, 0f, 0f, 0f, trans,
                    0f, scale, 0f, 0f, trans,
                    0f, 0f, scale, 0f, trans,
                    0f, 0f, 0f, 1f, 0f
                )
            )
        )
        return ColorMatrixColorFilter(matrix)
    }

    private fun getOrRenderBlurredBitmap(sourceId: String, source: Bitmap, blurStrength: Float): Bitmap {
        val radius = ((blurStrength / 100f) * 38f).roundToInt().coerceIn(1, 38)
        val key = "$sourceId:${source.width}x${source.height}:r$radius"
        blurredBgCache.get(key)?.takeIf { !it.isRecycled }?.let { return it }

        // Downscale gently for super fast real-time blur on large backgrounds
        val maxSide = max(source.width, source.height)
        val work = if (maxSide > 480) {
            val ratio = 480f / maxSide.toFloat()
            Bitmap.createScaledBitmap(
                source,
                (source.width * ratio).roundToInt().coerceAtLeast(32),
                (source.height * ratio).roundToInt().coerceAtLeast(32),
                true
            )
        } else {
            source.copy(Bitmap.Config.ARGB_8888, true)
        }
        val normStrength = (radius / 25f).coerceIn(0.01f, 1f)
        val blurred = BlurEngine.gaussianApproxBitmap(work, normStrength)
        if (work !== blurred && !work.isRecycled) work.recycle()
        blurredBgCache.put(key, blurred)
        return blurred
    }

    private fun drawCenterCropBitmap(canvas: Canvas, bmp: Bitmap, targetW: Int, targetH: Int) {
        val scale = max(targetW.toFloat() / bmp.width, targetH.toFloat() / bmp.height)
        val scaledW = bmp.width * scale
        val scaledH = bmp.height * scale
        val left = (targetW - scaledW) / 2f
        val top = (targetH - scaledH) / 2f
        val src = Rect(0, 0, bmp.width, bmp.height)
        val dst = RectF(left, top, left + scaledW, top + scaledH)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        canvas.drawBitmap(bmp, src, dst, paint)
    }

    private fun decodeFlattenedBase(path: String, maxTargetSide: Int): Bitmap? {
        val file = java.io.File(path)
        if (!file.exists()) return null
        val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
        android.graphics.BitmapFactory.decodeFile(path, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        val cap = maxTargetSide.coerceIn(720, 8192)
        while (max(bounds.outWidth, bounds.outHeight) / (sample * 2) >= cap) {
            sample *= 2
        }
        val opts = android.graphics.BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        return runCatching { android.graphics.BitmapFactory.decodeFile(path, opts) }.getOrNull()
    }
}
