package com.pixora.studio.exporting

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
import com.pixora.studio.importing.ImageDecodeException
import com.pixora.studio.importing.ImageLoaderHelper
import com.pixora.studio.managers.ImageTransformManager
import com.pixora.studio.models.EditorSnapshot
import com.pixora.studio.models.ExportAspectPolicy
import com.pixora.studio.models.ExportColorSpaceOption
import com.pixora.studio.models.ExportFormat
import com.pixora.studio.models.ExportProgress
import com.pixora.studio.models.ExportScope
import com.pixora.studio.models.ExportSettings
import com.pixora.studio.models.ExportStage
import com.pixora.studio.rendering.ImageOverlayRenderer
import com.pixora.studio.rendering.ImageRenderPipeline
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ensureActive
import kotlin.coroutines.coroutineContext
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

data class RenderedExportFrame(
    val bitmap: Bitmap,
    val targetWidth: Int,
    val targetHeight: Int
)

object ExportRenderer {

    private const val TILE_STRIP_HEIGHT = 512

    fun renderFromSourceBitmap(
        context: Context,
        sourceBitmap: Bitmap,
        snapshot: EditorSnapshot,
        settings: ExportSettings,
        fullCanvasW: Int,
        fullCanvasH: Int,
        isPreviewOnly: Boolean,
        checkCancelled: (() -> Unit)? = null,
        onRenderProgress: ((Int) -> Unit)? = null
    ): RenderedExportFrame {
        checkCancelled?.invoke()
        onRenderProgress?.invoke(22)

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

        try {
            checkCancelled?.invoke()
            onRenderProgress?.invoke(38)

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

            if (!isPreviewOnly) {
                val mem = ExportPresetManager.assessMemoryBudget(renderW, renderH)
                if (mem.isBlocked) {
                    throw IllegalStateException(
                        "Export resolution (${renderW}×${renderH}) exceeds safe device memory (~${mem.estimatedPeakMb} MB needed)."
                    )
                }
            }

            // Fast-path: reuse composed bitmap directly with zero duplicate full-frame copy
            val canReuseComposedDirect = !isPreviewOnly &&
                composed !== sourceBitmap &&
                !composed.isRecycled &&
                composed.width == renderW &&
                composed.height == renderH &&
                allowAlpha &&
                settings.colorSpace == ExportColorSpaceOption.SRGB &&
                settings.aspectPolicy == ExportAspectPolicy.PRESERVE_ASPECT &&
                composed.config == Bitmap.Config.ARGB_8888

            if (canReuseComposedDirect) {
                onRenderProgress?.invoke(64)
                return RenderedExportFrame(
                    bitmap = composed,
                    targetWidth = targetW,
                    targetHeight = targetH
                )
            }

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
                throw IllegalStateException(
                    "Export resolution (${renderW}×${renderH}) exceeds available memory.",
                    oom
                )
            }

            try {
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

                val totalPixels = renderW.toLong() * renderH.toLong()
                val fullSrcRect = Rect(0, 0, composed.width, composed.height)
                if (totalPixels >= ExportPresetManager.TILED_COMPOSITING_THRESHOLD_PIXELS) {
                    var y = 0
                    while (y < renderH) {
                        checkCancelled?.invoke()
                        val stripBottom = min(renderH, y + TILE_STRIP_HEIGHT)
                        canvas.save()
                        canvas.clipRect(0f, y.toFloat(), renderW.toFloat(), stripBottom.toFloat())
                        canvas.drawBitmap(composed, fullSrcRect, dstRect, paint)
                        canvas.restore()
                        y = stripBottom
                        val frac = y.toFloat() / renderH.toFloat().coerceAtLeast(1f)
                        onRenderProgress?.invoke((40 + (frac * 24f)).roundToInt().coerceIn(40, 64))
                    }
                } else {
                    checkCancelled?.invoke()
                    canvas.save()
                    canvas.clipRect(0f, 0f, renderW.toFloat(), renderH.toFloat())
                    canvas.drawBitmap(composed, fullSrcRect, dstRect, paint)
                    canvas.restore()
                    onRenderProgress?.invoke(64)
                }

                return RenderedExportFrame(
                    bitmap = outBitmap,
                    targetWidth = targetW,
                    targetHeight = targetH
                )
            } catch (t: Throwable) {
                if (!outBitmap.isRecycled) outBitmap.recycle()
                throw t
            } finally {
                if (composed !== sourceBitmap && !composed.isRecycled) {
                    composed.recycle()
                }
            }
        } catch (t: Throwable) {
            if (composed !== sourceBitmap && !composed.isRecycled) {
                composed.recycle()
            }
            throw t
        }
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
        blankBackgroundColor: Int = Color.TRANSPARENT,
        onProgress: ((ExportProgress) -> Unit)? = null
    ): Result<RenderedExportFrame> {
        val ctx = coroutineContext
        return try {
            ctx.ensureActive()
            onProgress?.invoke(ExportProgress(ExportStage.PREPARING, 8))

            val frame = if (settings.scope == ExportScope.SELECTED_OBJECT && !settings.selectedLayerId.isNullOrBlank()) {
                val dummy = Bitmap.createBitmap(
                    blankWidth.coerceIn(64, 4096),
                    blankHeight.coerceIn(64, 4096),
                    Bitmap.Config.ARGB_8888
                )
                try {
                    onProgress?.invoke(ExportProgress(ExportStage.RENDERING, 22))
                    renderFromSourceBitmap(
                        context = context,
                        sourceBitmap = dummy,
                        snapshot = snapshot,
                        settings = settings,
                        fullCanvasW = blankWidth,
                        fullCanvasH = blankHeight,
                        isPreviewOnly = false,
                        checkCancelled = { ctx.ensureActive() },
                        onRenderProgress = { p -> onProgress?.invoke(ExportProgress(ExportStage.RENDERING, p)) }
                    )
                } finally {
                    if (!dummy.isRecycled) dummy.recycle()
                }
            } else {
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
                    ctx.ensureActive()
                    onProgress?.invoke(ExportProgress(ExportStage.PREPARING, 18))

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
                        isPreviewOnly = false,
                        checkCancelled = { ctx.ensureActive() },
                        onRenderProgress = { p -> onProgress?.invoke(ExportProgress(ExportStage.RENDERING, p)) }
                    )
                } finally {
                    if (!fullSource.isRecycled) {
                        fullSource.recycle()
                    }
                }
            }
            Result.success(frame)
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }
}
