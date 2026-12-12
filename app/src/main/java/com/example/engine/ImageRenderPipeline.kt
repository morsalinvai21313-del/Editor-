package com.example.engine

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import com.example.model.BackgroundMode
import com.example.model.BackgroundState
import com.example.model.EditorSnapshot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

object ImageRenderPipeline {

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

        val mainFxStack = snapshot.effectsForTarget(com.example.model.EditorLayerItem.LAYER_MAIN_IMAGE_ID)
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

        val hasMainLegacyFx = snapshot.effectsForTarget(com.example.model.EditorLayerItem.LAYER_MAIN_IMAGE_ID).isNotEmpty()
        val needsBackgroundPass =
            !snapshot.background.isTransparent() ||
                snapshot.background.paddingPercent > 0.1f ||
                !snapshot.imageLayerVisible

        val composited = if (needsBackgroundPass) {
            val out = compositeBackgroundAndImage(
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
        foreground: Bitmap,
        background: BackgroundState,
        imageVisible: Boolean,
        imageBlendMode: com.example.model.LayerBlendMode = com.example.model.LayerBlendMode.NORMAL
    ): Bitmap {
        val w = foreground.width
        val h = foreground.height
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)

        if (background.isVisible) {
            when (background.mode) {
                BackgroundMode.TRANSPARENT, BackgroundMode.NONE -> Unit
                BackgroundMode.SOLID, BackgroundMode.CUSTOM_COLOR -> canvas.drawColor(background.solidColor)
                BackgroundMode.GRADIENT -> {
                    val startC = if (background.useCustomGradient) background.customGradientStartColor else background.gradientPreset.startColor
                    val endC = if (background.useCustomGradient) background.customGradientEndColor else background.gradientPreset.endColor
                    val angleRad = Math.toRadians(
                        (if (background.useCustomGradient) background.customGradientAngle else 45f).toDouble()
                    )
                    val dx = kotlin.math.cos(angleRad).toFloat() * w * 0.5f
                    val dy = kotlin.math.sin(angleRad).toFloat() * h * 0.5f
                    val cx = w * 0.5f
                    val cy = h * 0.5f
                    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        shader = LinearGradient(
                            cx - dx,
                            cy - dy,
                            cx + dx,
                            cy + dy,
                            startC,
                            endC,
                            Shader.TileMode.CLAMP
                        )
                    }
                    canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), paint)
                }
                BackgroundMode.IMAGE -> {
                    val bgBmp = ImageLoaderHelper.decodeCachedBackgroundSync(
                        background.cachedImagePath,
                        w,
                        h
                    )
                    if (bgBmp != null) {
                        drawCenterCropBitmap(canvas, bgBmp, w, h)
                        if (!bgBmp.isRecycled) bgBmp.recycle()
                    }
                }
            }
        }

        if (imageVisible) {
            val padRatio = (background.paddingPercent / 100f).coerceIn(0f, 0.35f)
            val padPx = (min(w, h) * padRatio * 0.5f)
            val dst = RectF(padPx, padPx, w - padPx, h - padPx)
            if (imageBlendMode == com.example.model.LayerBlendMode.NORMAL ||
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
        val cap = maxTargetSide.coerceIn(720, 4096)
        while (max(bounds.outWidth, bounds.outHeight) / sample > cap) {
            sample *= 2
        }
        val opts = android.graphics.BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        return runCatching { android.graphics.BitmapFactory.decodeFile(path, opts) }.getOrNull()
    }
}
