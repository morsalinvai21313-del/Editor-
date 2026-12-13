package com.pixora.studio.rendering

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.util.LruCache
import com.pixora.studio.models.BackgroundState
import com.pixora.studio.models.EditorLayerItem
import com.pixora.studio.models.EditorSnapshot
import com.pixora.studio.models.ImageOverlayLayer
import com.pixora.studio.models.LayerLockMode
import com.pixora.studio.models.MergedOverlayLayer
import com.pixora.studio.models.ShapeOverlayLayer
import com.pixora.studio.models.StickerOverlayLayer
import com.pixora.studio.models.TextOverlayLayer
import java.io.File
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import com.pixora.studio.editors.shapes.ShapeRenderer
import com.pixora.studio.editors.stickers.StickerRenderer
import com.pixora.studio.editors.typography.TextEffectRenderer
import com.pixora.studio.managers.ImageAdjustmentManager
import com.pixora.studio.managers.ImageFilterManager

object LayerThumbnailRenderer {

    private const val THUMB_SIZE = 96

    private val thumbCache = object : LruCache<String, Bitmap>(10 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }

    fun clearCache() {
        thumbCache.evictAll()
    }

    fun buildCacheKey(item: EditorLayerItem, snapshot: EditorSnapshot): String {
        return when (item) {
            is EditorLayerItem.ImageOverlayItem -> {
                val contentKey = item.layer.copy(
                    x = 0.5f,
                    y = 0.5f,
                    lockMode = LayerLockMode.NONE,
                    parentGroupId = null,
                    customName = null
                ).hashCode()
                "img_${item.id}_$contentKey"
            }
            is EditorLayerItem.TextLayer -> {
                val contentKey = item.layer.copy(
                    x = 0.5f,
                    y = 0.5f,
                    isLocked = false,
                    lockMode = LayerLockMode.NONE,
                    parentGroupId = null,
                    customName = null
                ).hashCode()
                "txt_${item.id}_$contentKey"
            }
            is EditorLayerItem.ShapeLayer -> {
                val contentKey = item.layer.copy(
                    x = 0.5f,
                    y = 0.5f,
                    isLocked = false,
                    lockMode = LayerLockMode.NONE,
                    parentGroupId = null,
                    customName = null
                ).hashCode()
                "shp_${item.id}_$contentKey"
            }
            is EditorLayerItem.StickerLayer -> {
                val contentKey = item.layer.copy(
                    x = 0.5f,
                    y = 0.5f,
                    isLocked = false,
                    lockMode = LayerLockMode.NONE,
                    parentGroupId = null,
                    customName = null
                ).hashCode()
                "stk_${item.id}_$contentKey"
            }
            is EditorLayerItem.MergedLayer -> {
                val contentKey = item.layer.copy(
                    x = 0.5f,
                    y = 0.5f,
                    isLocked = false,
                    lockMode = LayerLockMode.NONE,
                    parentGroupId = null,
                    customName = ""
                ).hashCode()
                "mrg_${item.id}_$contentKey"
            }
            is EditorLayerItem.GroupLayer -> {
                val childHashes = snapshot.getGroupChildIds(item.id).take(4).joinToString(",") { cid ->
                    val hash = snapshot.findTextLayer(cid)?.copy(customName = null)?.hashCode()
                        ?: snapshot.findShapeLayer(cid)?.copy(customName = null)?.hashCode()
                        ?: snapshot.findStickerLayer(cid)?.copy(customName = null)?.hashCode()
                        ?: snapshot.findImageOverlay(cid)?.copy(customName = null)?.hashCode()
                        ?: snapshot.findMergedLayer(cid)?.copy(customName = "")?.hashCode()
                        ?: 0
                    "$cid:$hash"
                }
                "grp_${item.id}_${childHashes.hashCode()}"
            }
            is EditorLayerItem.BackgroundLayer -> {
                "bg_${snapshot.background.hashCode()}"
            }
            is EditorLayerItem.ImageLayer -> {
                "main_${item.width}x${item.height}_${item.isFlattened}"
            }
        }
    }

    fun getOrRenderThumbnail(
        context: Context,
        item: EditorLayerItem,
        snapshot: EditorSnapshot,
        sizePx: Int = THUMB_SIZE
    ): Bitmap {
        val cacheKey = "${buildCacheKey(item, snapshot)}_$sizePx"
        thumbCache.get(cacheKey)?.takeIf { !it.isRecycled }?.let { return it }

        val contentBmp = renderContentBitmap(context, item, snapshot, sizePx)
        val out = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        if (item !is EditorLayerItem.BackgroundLayer) {
            drawCheckerboard(canvas, sizePx, sizePx)
        }
        if (contentBmp != null && !contentBmp.isRecycled) {
            drawAspectFitted(canvas, contentBmp, sizePx, sizePx, padRatio = if (item is EditorLayerItem.BackgroundLayer) 0f else 0.08f)
            if (contentBmp !== out) contentBmp.recycle()
        }
        thumbCache.put(cacheKey, out)
        return out
    }

    private fun renderContentBitmap(
        context: Context,
        item: EditorLayerItem,
        snapshot: EditorSnapshot,
        sizePx: Int
    ): Bitmap? {
        return when (item) {
            is EditorLayerItem.ImageOverlayItem -> renderImageLayerContent(item.layer, sizePx)
            is EditorLayerItem.MergedLayer -> renderMergedLayerContent(item.layer, sizePx)
            is EditorLayerItem.TextLayer -> renderTextLayerContent(context, item.layer)
            is EditorLayerItem.ShapeLayer -> renderShapeLayerContent(item.layer)
            is EditorLayerItem.StickerLayer -> renderStickerLayerContent(context, item.layer)
            is EditorLayerItem.GroupLayer -> renderGroupLayerContent(context, item.id, snapshot)
            is EditorLayerItem.BackgroundLayer -> renderBackgroundContent(context, snapshot.background, sizePx)
            is EditorLayerItem.ImageLayer -> renderPlaceholderCanvasContent(sizePx)
        }
    }

    private fun renderImageLayerContent(layer: ImageOverlayLayer, sizePx: Int): Bitmap? {
        val raw = decodeBitmapSampled(layer.cachedImagePath, maxSide = sizePx * 2) ?: return null
        val cropped = applyCropIfNeeded(raw, layer.cropRect)
        if (cropped !== raw && !raw.isRecycled) raw.recycle()

        val hasAdj = !layer.adjustments.isDefault() || !layer.filter.isDefault()
        val styled = if (hasAdj) {
            val fMatrix = ImageFilterManager.buildFilterColorMatrix(layer.filter)
            ImageAdjustmentManager.applyAdjustments(cropped, layer.adjustments, fMatrix, layer.adjustments.vignette).also {
                if (it !== cropped && !cropped.isRecycled) cropped.recycle()
            }
        } else {
            cropped
        }

        if (!layer.flipHorizontal && !layer.flipVertical && kotlin.math.abs(layer.rotationDegrees) < 0.5f) {
            return styled
        }
        val m = Matrix().apply {
            postScale(if (layer.flipHorizontal) -1f else 1f, if (layer.flipVertical) -1f else 1f)
            if (kotlin.math.abs(layer.rotationDegrees) >= 0.5f) {
                postRotate(layer.rotationDegrees)
            }
        }
        val transformed = Bitmap.createBitmap(styled, 0, 0, styled.width, styled.height, m, true)
        if (transformed !== styled && !styled.isRecycled) styled.recycle()
        return transformed
    }

    private fun renderMergedLayerContent(layer: MergedOverlayLayer, sizePx: Int): Bitmap? {
        val raw = decodeBitmapSampled(layer.bakedPngPath, maxSide = sizePx * 2) ?: return null
        val cropped = applyCropIfNeeded(raw, layer.cropRect)
        if (cropped !== raw && !raw.isRecycled) raw.recycle()
        return cropped
    }

    private fun renderTextLayerContent(context: Context, layer: TextOverlayLayer): Bitmap? {
        val workSize = 220
        val bmp = Bitmap.createBitmap(workSize, workSize, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val normalized = layer.copy(
            x = 0.5f,
            y = 0.5f,
            rotationDegrees = 0f,
            isVisible = true,
            fontSizeSp = layer.fontSizeSp.coerceIn(18f, 44f),
            opacity = 1f
        )
        TextEffectRenderer.drawTextLayer(
            context = context,
            canvas = canvas,
            imageRect = RectF(0f, 0f, workSize.toFloat(), workSize.toFloat()),
            layer = normalized,
            usePreviewCache = false
        )
        return trimToOpaqueBounds(bmp)
    }

    private fun renderShapeLayerContent(layer: ShapeOverlayLayer): Bitmap? {
        val workSize = 180
        val bmp = Bitmap.createBitmap(workSize, workSize, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val aspect = (layer.widthRatio / layer.heightRatio.coerceAtLeast(0.05f)).coerceIn(0.35f, 2.8f)
        val wRatio: Float
        val hRatio: Float
        if (aspect >= 1f) {
            wRatio = 0.66f
            hRatio = (0.66f / aspect).coerceIn(0.18f, 0.66f)
        } else {
            hRatio = 0.66f
            wRatio = (0.66f * aspect).coerceIn(0.18f, 0.66f)
        }
        val normalized = layer.copy(
            x = 0.5f,
            y = 0.5f,
            widthRatio = wRatio,
            heightRatio = hRatio,
            isVisible = true,
            opacity = 1f
        )
        ShapeRenderer.drawShapeLayer(
            canvas = canvas,
            imageRect = RectF(0f, 0f, workSize.toFloat(), workSize.toFloat()),
            layer = normalized,
            usePreviewCache = false
        )
        return trimToOpaqueBounds(bmp)
    }

    private fun renderStickerLayerContent(context: Context, layer: StickerOverlayLayer): Bitmap? {
        val workSize = 180
        val bmp = Bitmap.createBitmap(workSize, workSize, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val wBase = if (layer.widthRatio > 0.01f) layer.widthRatio else layer.scale
        val hBase = if (layer.heightRatio > 0.01f) layer.heightRatio else layer.scale
        val aspect = (wBase / hBase.coerceAtLeast(0.05f)).coerceIn(0.35f, 2.8f)
        val wRatio: Float
        val hRatio: Float
        if (aspect >= 1f) {
            wRatio = 0.72f
            hRatio = (0.72f / aspect).coerceIn(0.20f, 0.72f)
        } else {
            hRatio = 0.72f
            wRatio = (0.72f * aspect).coerceIn(0.20f, 0.72f)
        }
        val normalized = layer.copy(
            x = 0.5f,
            y = 0.5f,
            scale = max(wRatio, hRatio),
            widthRatio = wRatio,
            heightRatio = hRatio,
            isVisible = true,
            opacity = 1f
        )
        StickerRenderer.drawStickerLayer(
            context = context,
            canvas = canvas,
            imageRect = RectF(0f, 0f, workSize.toFloat(), workSize.toFloat()),
            layer = normalized,
            usePreviewCache = false
        )
        return trimToOpaqueBounds(bmp)
    }

    private fun renderGroupLayerContent(
        context: Context,
        groupId: String,
        snapshot: EditorSnapshot
    ): Bitmap? {
        val childIds = snapshot.getGroupChildIds(groupId).take(4)
        val workSize = 180
        val bmp = Bitmap.createBitmap(workSize, workSize, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        if (childIds.isEmpty()) {
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF8B5CF6.toInt() }
            canvas.drawRoundRect(RectF(28f, 40f, 152f, 144f), 16f, 16f, paint)
            return bmp
        }
        val subset = snapshot.copy(
            overlayOrder = childIds,
            groups = snapshot.groups.map { it.copy(isVisible = true, isCollapsed = false, opacity = 1f) }
        )
        ImageOverlayRenderer.drawOverlays(
            context = context,
            canvas = canvas,
            imageRect = RectF(0f, 0f, workSize.toFloat(), workSize.toFloat()),
            snapshot = subset,
            usePreviewCache = false
        )
        return trimToOpaqueBounds(bmp)
    }

    private fun renderBackgroundContent(context: Context, background: BackgroundState, sizePx: Int): Bitmap {
        val bmp = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        drawCheckerboard(canvas, sizePx, sizePx)
        ImageRenderPipeline.drawBackground(context, canvas, background, sizePx, sizePx)
        return bmp
    }

    private fun renderPlaceholderCanvasContent(sizePx: Int): Bitmap {
        val bmp = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF3A3F52.toInt() }
        canvas.drawRoundRect(RectF(12f, 16f, sizePx - 12f, sizePx - 16f), 10f, 10f, p)
        return bmp
    }

    private fun decodeBitmapSampled(path: String?, maxSide: Int): Bitmap? {
        if (path.isNullOrBlank()) return null
        val file = File(path)
        if (!file.exists()) return null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        val largest = max(bounds.outWidth, bounds.outHeight)
        while (largest / sample > maxSide * 2) {
            sample *= 2
        }
        val opts = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        return runCatching { BitmapFactory.decodeFile(path, opts) }.getOrNull()
    }

    private fun applyCropIfNeeded(bmp: Bitmap, cropRect: com.pixora.studio.models.NormalizedRect): Bitmap {
        if (cropRect.isFull()) return bmp
        val l = (cropRect.left * bmp.width).roundToInt().coerceIn(0, bmp.width - 2)
        val t = (cropRect.top * bmp.height).roundToInt().coerceIn(0, bmp.height - 2)
        val r = (cropRect.right * bmp.width).roundToInt().coerceIn(l + 2, bmp.width)
        val b = (cropRect.bottom * bmp.height).roundToInt().coerceIn(t + 2, bmp.height)
        return runCatching { Bitmap.createBitmap(bmp, l, t, r - l, b - t) }.getOrDefault(bmp)
    }

    private fun trimToOpaqueBounds(src: Bitmap): Bitmap {
        val w = src.width
        val h = src.height
        val pixels = IntArray(w * h)
        src.getPixels(pixels, 0, w, 0, 0, w, h)
        var minX = w
        var minY = h
        var maxX = -1
        var maxY = -1
        for (y in 0 until h) {
            val rowOff = y * w
            for (x in 0 until w) {
                if ((pixels[rowOff + x] ushr 24) > 10) {
                    if (x < minX) minX = x
                    if (x > maxX) maxX = x
                    if (y < minY) minY = y
                    if (y > maxY) maxY = y
                }
            }
        }
        if (maxX < minX || maxY < minY) return src
        val pad = 4
        val l = (minX - pad).coerceAtLeast(0)
        val t = (minY - pad).coerceAtLeast(0)
        val r = (maxX + 1 + pad).coerceAtMost(w)
        val b = (maxY + 1 + pad).coerceAtMost(h)
        val trimmed = runCatching { Bitmap.createBitmap(src, l, t, (r - l).coerceAtLeast(1), (b - t).coerceAtLeast(1)) }.getOrDefault(src)
        if (trimmed !== src && !src.isRecycled) src.recycle()
        return trimmed
    }

    fun drawCheckerboard(canvas: Canvas, width: Int, height: Int, cellSize: Int = 12) {
        val lightPaint = Paint().apply { color = 0xFF333642.toInt() }
        val darkPaint = Paint().apply { color = 0xFF252832.toInt() }
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), darkPaint)
        var y = 0
        var row = 0
        while (y < height) {
            var x = if (row % 2 == 0) 0 else cellSize
            while (x < width) {
                canvas.drawRect(
                    x.toFloat(),
                    y.toFloat(),
                    min(width, x + cellSize).toFloat(),
                    min(height, y + cellSize).toFloat(),
                    lightPaint
                )
                x += cellSize * 2
            }
            row++
            y += cellSize
        }
    }

    private fun drawAspectFitted(
        canvas: Canvas,
        src: Bitmap,
        targetW: Int,
        targetH: Int,
        padRatio: Float
    ) {
        val padX = targetW * padRatio
        val padY = targetH * padRatio
        val availW = (targetW - padX * 2f).coerceAtLeast(1f)
        val availH = (targetH - padY * 2f).coerceAtLeast(1f)
        val scale = min(availW / src.width.toFloat().coerceAtLeast(1f), availH / src.height.toFloat().coerceAtLeast(1f))
        val dw = src.width * scale
        val dh = src.height * scale
        val left = (targetW - dw) * 0.5f
        val top = (targetH - dh) * 0.5f
        val dst = RectF(left, top, left + dw, top + dh)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        canvas.drawBitmap(src, Rect(0, 0, src.width, src.height), dst, paint)
    }
}
