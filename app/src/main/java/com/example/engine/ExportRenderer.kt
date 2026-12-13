package com.example.engine

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorSpace
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.net.Uri
import android.os.Build
import androidx.annotation.DrawableRes
import com.example.model.EditorSnapshot
import com.example.model.ExportAspectPolicy
import com.example.model.ExportColorSpaceOption
import com.example.model.ExportFormat
import com.example.model.ExportResolutionPreset
import com.example.model.ExportScope
import com.example.model.ExportSettings
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

data class RenderedExportFrame(
    val bitmap: Bitmap,
    val targetWidth: Int,
    val targetHeight: Int
)

object ExportRenderer {

    fun renderFromSourceBitmap(
        context: Context,
        sourceBitmap: Bitmap,
        snapshot: EditorSnapshot,
        settings: ExportSettings,
        fullCanvasW: Int,
        fullCanvasH: Int,
        isPreviewOnly: Boolean
    ): RenderedExportFrame {
        val selectedId = settings.selectedLayerId
        val composed = if (settings.scope == ExportScope.SELECTED_OBJECT && !selectedId.isNullOrBlank()) {
            ImageOverlayRenderer.renderSingleLayerToBitmap(
                context = context,
                snapshot = snapshot,
                layerId = selectedId,
                canvasShortSide = if (isPreviewOnly) 1280 else max(fullCanvasW, fullCanvasH).coerceIn(720, 4096)
            ) ?: Bitmap.createBitmap(
                fullCanvasW.coerceAtLeast(64),
                fullCanvasH.coerceAtLeast(64),
                Bitmap.Config.ARGB_8888
            )
        } else {
            ImageRenderPipeline.render(
                source = sourceBitmap,
                snapshot = snapshot,
                includeCrop = true,
                context = context,
                includeOverlays = true
            )
        }

        val actualFullW = if (settings.scope == ExportScope.SELECTED_OBJECT) {
            composed.width
        } else if (fullCanvasW > 0) {
            fullCanvasW
        } else {
            composed.width
        }
        val actualFullH = if (settings.scope == ExportScope.SELECTED_OBJECT) {
            composed.height
        } else if (fullCanvasH > 0) {
            fullCanvasH
        } else {
            composed.height
        }

        val (targetW, targetH) = ExportPresetManager.resolveOutputDimensions(
            canvasW = actualFullW,
            canvasH = actualFullH,
            settings = settings
        )

        val (renderW, renderH) = if (isPreviewOnly) {
            val maxPrev = 1440f
            val scale = min(1f, min(maxPrev / targetW.toFloat(), maxPrev / targetH.toFloat()))
            (targetW * scale).roundToInt().coerceAtLeast(64) to
                (targetH * scale).roundToInt().coerceAtLeast(64)
        } else {
            targetW to targetH
        }

        val allowAlpha = settings.format != ExportFormat.JPG && settings.preserveTransparency

        val outBitmap = try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
                settings.colorSpace == ExportColorSpaceOption.DISPLAY_P3
            ) {
                Bitmap.createBitmap(
                    renderW,
                    renderH,
                    Bitmap.Config.ARGB_8888,
                    true,
                    ColorSpace.get(ColorSpace.Named.DISPLAY_P3)
                )
            } else {
                Bitmap.createBitmap(renderW, renderH, Bitmap.Config.ARGB_8888)
            }
        } catch (oom: OutOfMemoryError) {
            if (composed !== sourceBitmap && !composed.isRecycled) {
                composed.recycle()
            }
            throw IllegalStateException("Export resolution (${renderW}×${renderH}) exceeds available memory.", oom)
        }

        val canvas = Canvas(outBitmap)
        if (!allowAlpha) {
            val fallbackOpaque = Color.rgb(
                Color.red(settings.solidBackgroundFallbackColor),
                Color.green(settings.solidBackgroundFallbackColor),
                Color.blue(settings.solidBackgroundFallbackColor)
            )
            canvas.drawColor(fallbackOpaque)
        }

        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        val srcW = composed.width.toFloat().coerceAtLeast(1f)
        val srcH = composed.height.toFloat().coerceAtLeast(1f)

        val dstRect = when (settings.aspectPolicy) {
            ExportAspectPolicy.PRESERVE_ASPECT -> {
                RectF(0f, 0f, renderW.toFloat(), renderH.toFloat())
            }
            ExportAspectPolicy.FIT_CANVAS -> {
                val scale = min(renderW / srcW, renderH / srcH)
                val dw = srcW * scale
                val dh = srcH * scale
                val left = (renderW - dw) * 0.5f
                val top = (renderH - dh) * 0.5f
                RectF(left, top, left + dw, top + dh)
            }
            ExportAspectPolicy.CROP_TO_FILL -> {
                val scale = max(renderW / srcW, renderH / srcH)
                val dw = srcW * scale
                val dh = srcH * scale
                val left = (renderW - dw) * 0.5f
                val top = (renderH - dh) * 0.5f
                RectF(left, top, left + dw, top + dh)
            }
        }

        canvas.save()
        canvas.clipRect(0f, 0f, renderW.toFloat(), renderH.toFloat())
        canvas.drawBitmap(
            composed,
            Rect(0, 0, composed.width, composed.height),
            dstRect,
            paint
        )
        canvas.restore()

        if (composed !== sourceBitmap && !composed.isRecycled) {
            composed.recycle()
        }

        return RenderedExportFrame(
            bitmap = outBitmap,
            targetWidth = targetW,
            targetHeight = targetH
        )
    }

    suspend fun renderFullForExport(
        context: Context,
        sourceUri: Uri?,
        @DrawableRes sourceDrawableRes: Int?,
        cachedSourceFilePath: String?,
        snapshot: EditorSnapshot,
        settings: ExportSettings,
        isBlankProject: Boolean = false,
        blankWidth: Int = 1080,
        blankHeight: Int = 1080,
        blankBackgroundColor: Int = Color.TRANSPARENT
    ): Result<RenderedExportFrame> = runCatching {
        if (settings.scope == ExportScope.SELECTED_OBJECT && !settings.selectedLayerId.isNullOrBlank()) {
            val dummy = Bitmap.createBitmap(
                blankWidth.coerceIn(64, 4096),
                blankHeight.coerceIn(64, 4096),
                Bitmap.Config.ARGB_8888
            )
            return@runCatching try {
                renderFromSourceBitmap(
                    context = context,
                    sourceBitmap = dummy,
                    snapshot = snapshot,
                    settings = settings,
                    fullCanvasW = blankWidth,
                    fullCanvasH = blankHeight,
                    isPreviewOnly = false
                )
            } finally {
                if (!dummy.isRecycled) dummy.recycle()
            }
        }

        val fullSource = if (sourceUri == null && (sourceDrawableRes == null || sourceDrawableRes == 0) && cachedSourceFilePath.isNullOrBlank()) {
            if (!isBlankProject && !snapshot.hasOverlays() && snapshot.background.isTransparent()) {
                throw ImageDecodeException("No image source specified")
            }
            ImageLoaderHelper.createBlankCanvasBitmap(
                targetWidth = blankWidth.coerceIn(64, 8192),
                targetHeight = blankHeight.coerceIn(64, 8192),
                backgroundColor = Color.TRANSPARENT,
                maxDimCap = 8192
            )
        } else {
            ImageLoaderHelper.loadFullResolution(
                context = context,
                uri = sourceUri,
                drawableRes = sourceDrawableRes,
                cachedFilePath = cachedSourceFilePath
            ).getOrThrow()
        }

        try {
            val flattenedPath = snapshot.flattenedImagePath
            val (flatW, flatH) = if (!flattenedPath.isNullOrBlank()) {
                val opts = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
                android.graphics.BitmapFactory.decodeFile(flattenedPath, opts)
                if (opts.outWidth > 0 && opts.outHeight > 0) {
                    opts.outWidth to opts.outHeight
                } else if (blankWidth > 0 && blankHeight > 0) {
                    blankWidth to blankHeight
                } else {
                    fullSource.width to fullSource.height
                }
            } else if ((isBlankProject || (sourceUri == null && cachedSourceFilePath.isNullOrBlank() && (sourceDrawableRes == null || sourceDrawableRes == 0))) && blankWidth > 0 && blankHeight > 0) {
                blankWidth to blankHeight
            } else {
                fullSource.width to fullSource.height
            }
            val baseDims = ImageTransformManager.computeOutputDimensions(
                originalWidth = flatW,
                originalHeight = flatH,
                transform = snapshot.transform
            )
            renderFromSourceBitmap(
                context = context,
                sourceBitmap = fullSource,
                snapshot = snapshot,
                settings = settings,
                fullCanvasW = baseDims.first,
                fullCanvasH = baseDims.second,
                isPreviewOnly = false
            )
        } finally {
            if (!fullSource.isRecycled) {
                fullSource.recycle()
            }
        }
    }
}
