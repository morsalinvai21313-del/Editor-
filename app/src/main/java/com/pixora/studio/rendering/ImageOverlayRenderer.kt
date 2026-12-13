package com.pixora.studio.rendering

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.util.LruCache
import com.pixora.studio.models.AdjustmentState
import com.pixora.studio.models.EditorSnapshot
import com.pixora.studio.models.FilterState
import com.pixora.studio.models.ImageOverlayLayer
import com.pixora.studio.models.LayerLockMode
import com.pixora.studio.models.MergedOverlayLayer
import com.pixora.studio.models.NormalizedRect
import com.pixora.studio.models.TextShadowStyle
import com.pixora.studio.models.TransformState
import java.io.File
import java.io.FileOutputStream
import java.util.UUID
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import com.pixora.studio.editors.effects.BlendModeRenderer
import com.pixora.studio.editors.effects.EffectRenderer
import com.pixora.studio.editors.shapes.ShapeRenderer
import com.pixora.studio.editors.stickers.StickerRenderer
import com.pixora.studio.editors.typography.TextEffectRenderer
import com.pixora.studio.managers.ImageAdjustmentManager
import com.pixora.studio.managers.ImageFilterManager
import com.pixora.studio.managers.ImageTransformManager

data class OverlayHitBox(
    val layerId: String,
    val bounds: RectF,
    val centerX: Float = bounds.centerX(),
    val centerY: Float = bounds.centerY(),
    val halfWidth: Float = bounds.width() * 0.5f,
    val halfHeight: Float = bounds.height() * 0.5f,
    val rotationDegrees: Float = 0f
)

object ImageOverlayRenderer {

    private data class CachedFxOverlay(
        val bitmap: Bitmap,
        val normBox: RectF,
        val contentNormW: Float = 0f,
        val contentNormH: Float = 0f,
        val bitmapNormW: Float = 1f,
        val bitmapNormH: Float = 1f,
        val isLocalContentOnly: Boolean = false
    )

    private val heapCacheBudgetBytes: Int = run {
        val maxMem = Runtime.getRuntime().maxMemory().coerceAtLeast(128L * 1024L * 1024L)
        (maxMem / 12L).toInt().coerceIn(16 * 1024 * 1024, 36 * 1024 * 1024)
    }

    private val maxCachedEntryBytes: Int = (heapCacheBudgetBytes / 2).coerceAtLeast(12 * 1024 * 1024)

    private val bitmapLayerCache = object : LruCache<String, Bitmap>(heapCacheBudgetBytes) {
        override fun sizeOf(key: String, value: Bitmap): Int = if (value.isRecycled) 0 else value.byteCount
    }

    private val processedBitmapCache = object : LruCache<String, Bitmap>(heapCacheBudgetBytes) {
        override fun sizeOf(key: String, value: Bitmap): Int = if (value.isRecycled) 0 else value.byteCount
    }

    private val overlayFxCache = object : LruCache<String, CachedFxOverlay>(heapCacheBudgetBytes) {
        override fun sizeOf(key: String, value: CachedFxOverlay): Int =
            if (value.bitmap.isRecycled) 0 else value.bitmap.byteCount
    }

    private val alphaMaskCache = object : LruCache<String, Bitmap>(4 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = if (value.isRecycled) 0 else value.byteCount
    }

    fun peekCachedRawBitmap(path: String): Bitmap? =
        if (path.isBlank()) null else bitmapLayerCache.get(path)?.takeIf { !it.isRecycled }

    fun evictPathCache(path: String) {
        if (path.isBlank()) return
        bitmapLayerCache.remove(path)
        processedBitmapCache.snapshot().keys
            .filter { it.startsWith("$path|") }
            .forEach { processedBitmapCache.remove(it) }
        overlayFxCache.evictAll()
    }

    fun clearCache() {
        bitmapLayerCache.evictAll()
        processedBitmapCache.evictAll()
        overlayFxCache.evictAll()
        alphaMaskCache.evictAll()
        StickerRenderer.clearCache()
    }

    fun drawOverlays(
        context: Context,
        canvas: Canvas,
        imageRect: RectF,
        snapshot: EditorSnapshot,
        usePreviewCache: Boolean = true
    ): List<OverlayHitBox> {
        if (imageRect.width() <= 1f || imageRect.height() <= 1f) return emptyList()

        val textMap = snapshot.textLayers.associateBy { it.id }
        val shapeMap = snapshot.shapeLayers.associateBy { it.id }
        val stickerMap = snapshot.stickerLayers.associateBy { it.id }
        val imageMap = snapshot.imageOverlays.associateBy { it.id }
        val mergedMap = snapshot.mergedLayers.associateBy { it.id }
        val orderedIds = snapshot.effectiveOverlayOrder()

        val hitBoxes = mutableListOf<OverlayHitBox>()
        orderedIds.forEach { layerId ->
            if (!snapshot.isOverlayVisibleInHierarchy(layerId)) return@forEach
            val groupOpacity = snapshot.getHierarchyGroupOpacity(layerId)

            val blendMode = snapshot.getLayerBlendMode(layerId)
            val layerEffects = snapshot.effectsForTarget(layerId)

            val drawDirect: (Canvas, RectF) -> RectF = { targetCanvas, targetRect ->
                var outBox = RectF()
                mergedMap[layerId]?.let { merged ->
                    val eff = if (groupOpacity < 0.999f) merged.copy(opacity = merged.opacity * groupOpacity) else merged
                    outBox = drawMergedLayer(targetCanvas, targetRect, eff, usePreviewCache)
                }
                imageMap[layerId]?.let { imgLayer ->
                    val eff = if (groupOpacity < 0.999f) imgLayer.copy(opacity = imgLayer.opacity * groupOpacity) else imgLayer
                    outBox = drawImageOverlayLayer(targetCanvas, targetRect, eff, usePreviewCache)
                }
                shapeMap[layerId]?.let { shape ->
                    val eff = if (groupOpacity < 0.999f) shape.copy(opacity = shape.opacity * groupOpacity) else shape
                    outBox = ShapeRenderer.drawShapeLayer(targetCanvas, targetRect, eff, usePreviewCache)
                }
                stickerMap[layerId]?.let { sticker ->
                    val eff = if (groupOpacity < 0.999f) sticker.copy(opacity = sticker.opacity * groupOpacity) else sticker
                    outBox = StickerRenderer.drawStickerLayer(context, targetCanvas, targetRect, eff, usePreviewCache)
                }
                textMap[layerId]?.let { text ->
                    if (text.text.isNotBlank()) {
                        val eff = if (groupOpacity < 0.999f) text.copy(opacity = text.opacity * groupOpacity) else text
                        outBox = TextEffectRenderer.drawTextLayer(context, targetCanvas, targetRect, eff, usePreviewCache)
                    }
                }
                outBox
            }

            val layerRotation = textMap[layerId]?.rotationDegrees
                ?: shapeMap[layerId]?.rotationDegrees
                ?: stickerMap[layerId]?.rotationDegrees
                ?: imageMap[layerId]?.rotationDegrees
                ?: mergedMap[layerId]?.rotationDegrees
                ?: 0f

            fun toHitBox(box: RectF): OverlayHitBox = OverlayHitBox(
                layerId = layerId,
                bounds = box,
                centerX = box.centerX(),
                centerY = box.centerY(),
                halfWidth = box.width() * 0.5f,
                halfHeight = box.height() * 0.5f,
                rotationDegrees = layerRotation
            )

            if (layerEffects.isEmpty() && blendMode == com.pixora.studio.models.LayerBlendMode.NORMAL) {
                val box = drawDirect(canvas, imageRect)
                if (!box.isEmpty) hitBoxes.add(toHitBox(box))
            } else if (layerEffects.isEmpty()) {
                var box = RectF()
                BlendModeRenderer.drawWithLayerBlend(
                    targetCanvas = canvas,
                    boundsRect = imageRect,
                    blendMode = blendMode
                ) { offCanvas ->
                    box = drawDirect(offCanvas, imageRect)
                }
                if (!box.isEmpty) hitBoxes.add(toHitBox(box))
            } else {
                val usesCanvasCoordsFx = layerEffects.any {
                    it.mask.hasActiveMask() || it.type.supportsPositioning
                }
                val drawPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
                    BlendModeRenderer.applyPaintBlendMode(this, blendMode)
                }

                if (usePreviewCache && !usesCanvasCoordsFx) {
                    val maxSideCap = 2048f
                    val fxScale = min(1f, maxSideCap / max(imageRect.width(), imageRect.height()).coerceAtLeast(1f))
                    val offW = (imageRect.width() * fxScale).roundToInt().coerceIn(32, 2048)
                    val offH = (imageRect.height() * fxScale).roundToInt().coerceIn(32, 2048)

                    var layerNormX = 0.5f
                    var layerNormY = 0.5f
                    var contentHash = 0
                    val drawContentOnly: (Canvas, RectF) -> RectF = { targetCanvas, targetRect ->
                        var outBox = RectF()
                        mergedMap[layerId]?.let { m ->
                            layerNormX = m.x
                            layerNormY = m.y
                            val contentLayer = m.copy(
                                x = 0.5f,
                                y = 0.5f,
                                rotationDegrees = 0f,
                                opacity = m.opacity * groupOpacity,
                                lockMode = LayerLockMode.NONE,
                                parentGroupId = null
                            )
                            contentHash = contentLayer.hashCode()
                            outBox = drawMergedLayer(targetCanvas, targetRect, contentLayer, usePreviewCache = true)
                        }
                        imageMap[layerId]?.let { img ->
                            layerNormX = img.x
                            layerNormY = img.y
                            val contentLayer = img.copy(
                                x = 0.5f,
                                y = 0.5f,
                                rotationDegrees = 0f,
                                opacity = img.opacity * groupOpacity,
                                lockMode = LayerLockMode.NONE,
                                parentGroupId = null
                            )
                            contentHash = contentLayer.hashCode()
                            outBox = drawImageOverlayLayer(targetCanvas, targetRect, contentLayer, usePreviewCache = true)
                        }
                        shapeMap[layerId]?.let { shape ->
                            layerNormX = shape.x
                            layerNormY = shape.y
                            val contentLayer = shape.copy(
                                x = 0.5f,
                                y = 0.5f,
                                rotationDegrees = 0f,
                                opacity = shape.opacity * groupOpacity,
                                isLocked = false,
                                lockMode = LayerLockMode.NONE,
                                parentGroupId = null
                            )
                            contentHash = contentLayer.hashCode()
                            outBox = ShapeRenderer.drawShapeLayer(targetCanvas, targetRect, contentLayer, usePreviewCache = true)
                        }
                        stickerMap[layerId]?.let { sticker ->
                            layerNormX = sticker.x
                            layerNormY = sticker.y
                            val contentLayer = sticker.copy(
                                x = 0.5f,
                                y = 0.5f,
                                rotationDegrees = 0f,
                                opacity = sticker.opacity * groupOpacity,
                                isLocked = false,
                                lockMode = LayerLockMode.NONE,
                                parentGroupId = null
                            )
                            contentHash = contentLayer.hashCode()
                            outBox = StickerRenderer.drawStickerLayer(context, targetCanvas, targetRect, contentLayer, usePreviewCache = true)
                        }
                        textMap[layerId]?.let { text ->
                            if (text.text.isNotBlank()) {
                                layerNormX = text.x
                                layerNormY = text.y
                                val contentLayer = text.copy(
                                    x = 0.5f,
                                    y = 0.5f,
                                    rotationDegrees = 0f,
                                    opacity = text.opacity * groupOpacity,
                                    isLocked = false,
                                    lockMode = LayerLockMode.NONE,
                                    parentGroupId = null
                                )
                                contentHash = contentLayer.hashCode()
                                outBox = TextEffectRenderer.drawTextLayer(context, targetCanvas, targetRect, contentLayer, usePreviewCache = true)
                            }
                        }
                        outBox
                    }

                    // Resolve hash + position without mutating if cache already holds it
                    mergedMap[layerId]?.let { m ->
                        layerNormX = m.x
                        layerNormY = m.y
                        contentHash = m.copy(x = 0.5f, y = 0.5f, rotationDegrees = 0f, opacity = m.opacity * groupOpacity, lockMode = LayerLockMode.NONE, parentGroupId = null).hashCode()
                    } ?: imageMap[layerId]?.let { img ->
                        layerNormX = img.x
                        layerNormY = img.y
                        contentHash = img.copy(x = 0.5f, y = 0.5f, rotationDegrees = 0f, opacity = img.opacity * groupOpacity, lockMode = LayerLockMode.NONE, parentGroupId = null).hashCode()
                    } ?: shapeMap[layerId]?.let { s ->
                        layerNormX = s.x
                        layerNormY = s.y
                        contentHash = s.copy(x = 0.5f, y = 0.5f, rotationDegrees = 0f, opacity = s.opacity * groupOpacity, isLocked = false, lockMode = LayerLockMode.NONE, parentGroupId = null).hashCode()
                    } ?: stickerMap[layerId]?.let { st ->
                        layerNormX = st.x
                        layerNormY = st.y
                        contentHash = st.copy(x = 0.5f, y = 0.5f, rotationDegrees = 0f, opacity = st.opacity * groupOpacity, isLocked = false, lockMode = LayerLockMode.NONE, parentGroupId = null).hashCode()
                    } ?: textMap[layerId]?.let { t ->
                        layerNormX = t.x
                        layerNormY = t.y
                        contentHash = t.copy(x = 0.5f, y = 0.5f, rotationDegrees = 0f, opacity = t.opacity * groupOpacity, isLocked = false, lockMode = LayerLockMode.NONE, parentGroupId = null).hashCode()
                    }

                    val fxKey = "${layerId}_local_${offW}x${offH}_${contentHash}_${layerEffects.hashCode()}"
                    val cachedFx = overlayFxCache.get(fxKey)?.takeIf { entry -> !entry.bitmap.isRecycled && entry.isLocalContentOnly }
                    if (cachedFx != null) {
                        val actualCx = imageRect.left + layerNormX * imageRect.width()
                        val actualCy = imageRect.top + layerNormY * imageRect.height()
                        val dstW = cachedFx.bitmapNormW * imageRect.width()
                        val dstH = cachedFx.bitmapNormH * imageRect.height()
                        val dst = RectF(actualCx - dstW * 0.5f, actualCy - dstH * 0.5f, actualCx + dstW * 0.5f, actualCy + dstH * 0.5f)
                        canvas.save()
                        canvas.rotate(layerRotation, actualCx, actualCy)
                        canvas.drawBitmap(cachedFx.bitmap, null, dst, drawPaint)
                        canvas.restore()

                        if (cachedFx.contentNormW > 0f && cachedFx.contentNormH > 0f) {
                            val bw = cachedFx.contentNormW * imageRect.width()
                            val bh = cachedFx.contentNormH * imageRect.height()
                            hitBoxes.add(
                                toHitBox(RectF(actualCx - bw * 0.5f, actualCy - bh * 0.5f, actualCx + bw * 0.5f, actualCy + bh * 0.5f))
                            )
                        }
                    } else {
                        val padPx = (max(offW, offH) * 0.14f).roundToInt().coerceIn(24, 96)
                        val workW = (offW + padPx * 2).coerceIn(32, 2400)
                        val workH = (offH + padPx * 2).coerceIn(32, 2400)
                        val workBmp = runCatching { Bitmap.createBitmap(workW, workH, Bitmap.Config.ARGB_8888) }.getOrNull()
                        if (workBmp == null) {
                            val box = drawDirect(canvas, imageRect)
                            if (!box.isEmpty) hitBoxes.add(toHitBox(box))
                        } else {
                            val workCanvas = Canvas(workBmp)
                            val cx0 = workW * 0.5f
                            val cy0 = workH * 0.5f
                            val shiftedOffRect = RectF(cx0 - offW * 0.5f, cy0 - offH * 0.5f, cx0 + offW * 0.5f, cy0 + offH * 0.5f)
                            val localBox = drawContentOnly(workCanvas, shiftedOffRect)
                            if (localBox.isEmpty) {
                                workBmp.recycle()
                            } else {
                                val halfCropW = min(
                                    cx0,
                                    max(kotlin.math.abs(localBox.left - cx0), kotlin.math.abs(localBox.right - cx0)) + padPx
                                ).roundToInt().coerceAtLeast(16)
                                val halfCropH = min(
                                    cy0,
                                    max(kotlin.math.abs(localBox.top - cy0), kotlin.math.abs(localBox.bottom - cy0)) + padPx
                                ).roundToInt().coerceAtLeast(16)
                                val cropX = (cx0 - halfCropW).roundToInt().coerceIn(0, workW - 2)
                                val cropY = (cy0 - halfCropH).roundToInt().coerceIn(0, workH - 2)
                                val cropW = (halfCropW * 2).coerceIn(2, workW - cropX)
                                val cropH = (halfCropH * 2).coerceIn(2, workH - cropY)
                                val tightBmp = if (cropX == 0 && cropY == 0 && cropW == workW && cropH == workH) {
                                    workBmp
                                } else {
                                    Bitmap.createBitmap(workBmp, cropX, cropY, cropW, cropH).also {
                                        if (it !== workBmp) workBmp.recycle()
                                    }
                                }
                                val effected = EffectRenderer.renderEffectStack(
                                    source = tightBmp,
                                    stack = layerEffects,
                                    useCache = true,
                                    preserveSourceAlpha = true
                                )
                                if (effected !== tightBmp && !tightBmp.isRecycled) {
                                    tightBmp.recycle()
                                }
                                val entry = CachedFxOverlay(
                                    bitmap = effected,
                                    normBox = RectF(),
                                    contentNormW = localBox.width() / offW.toFloat(),
                                    contentNormH = localBox.height() / offH.toFloat(),
                                    bitmapNormW = effected.width / offW.toFloat(),
                                    bitmapNormH = effected.height / offH.toFloat(),
                                    isLocalContentOnly = true
                                )
                                if (!effected.isRecycled && effected.byteCount <= maxCachedEntryBytes) {
                                    overlayFxCache.put(fxKey, entry)
                                }
                                val actualCx = imageRect.left + layerNormX * imageRect.width()
                                val actualCy = imageRect.top + layerNormY * imageRect.height()
                                val dstW = entry.bitmapNormW * imageRect.width()
                                val dstH = entry.bitmapNormH * imageRect.height()
                                val dst = RectF(actualCx - dstW * 0.5f, actualCy - dstH * 0.5f, actualCx + dstW * 0.5f, actualCy + dstH * 0.5f)
                                canvas.save()
                                canvas.rotate(layerRotation, actualCx, actualCy)
                                canvas.drawBitmap(effected, null, dst, drawPaint)
                                canvas.restore()

                                val bw = entry.contentNormW * imageRect.width()
                                val bh = entry.contentNormH * imageRect.height()
                                hitBoxes.add(
                                    toHitBox(RectF(actualCx - bw * 0.5f, actualCy - bh * 0.5f, actualCx + bw * 0.5f, actualCy + bh * 0.5f))
                                )
                            }
                        }
                    }
                } else {
                    val maxSideCap = if (usePreviewCache) 2048f else 4096f
                    val fxScale = min(1f, maxSideCap / max(imageRect.width(), imageRect.height()).coerceAtLeast(1f))
                    val offW = (imageRect.width() * fxScale).roundToInt().coerceIn(32, 4096)
                    val offH = (imageRect.height() * fxScale).roundToInt().coerceIn(32, 4096)
                    val layerHash = textMap[layerId]?.hashCode()
                        ?: shapeMap[layerId]?.hashCode()
                        ?: stickerMap[layerId]?.hashCode()
                        ?: imageMap[layerId]?.hashCode()
                        ?: mergedMap[layerId]?.hashCode()
                        ?: 0
                    val fxKey = if (usePreviewCache) {
                        "${layerId}_${offW}x${offH}_${groupOpacity}_${layerHash}_${layerEffects.hashCode()}"
                    } else null

                    val cachedFx = fxKey?.let { overlayFxCache.get(it)?.takeIf { entry -> !entry.bitmap.isRecycled } }
                    if (cachedFx != null) {
                        canvas.drawBitmap(cachedFx.bitmap, null, imageRect, drawPaint)
                        if (!cachedFx.normBox.isEmpty) {
                            val mapped = RectF(
                                imageRect.left + cachedFx.normBox.left * imageRect.width(),
                                imageRect.top + cachedFx.normBox.top * imageRect.height(),
                                imageRect.left + cachedFx.normBox.right * imageRect.width(),
                                imageRect.top + cachedFx.normBox.bottom * imageRect.height()
                            )
                            hitBoxes.add(toHitBox(mapped))
                        }
                    } else {
                        val localBmp = runCatching { Bitmap.createBitmap(offW, offH, Bitmap.Config.ARGB_8888) }.getOrNull()
                        if (localBmp == null) {
                            val box = drawDirect(canvas, imageRect)
                            if (!box.isEmpty) hitBoxes.add(toHitBox(box))
                        } else {
                            val offCanvas = Canvas(localBmp)
                            val offRect = RectF(0f, 0f, offW.toFloat(), offH.toFloat())
                            val localBox = drawDirect(offCanvas, offRect)
                            val effected = EffectRenderer.renderEffectStack(
                                source = localBmp,
                                stack = layerEffects,
                                useCache = usePreviewCache,
                                preserveSourceAlpha = true
                            )
                            if (!localBmp.isRecycled && effected !== localBmp) localBmp.recycle()

                            canvas.drawBitmap(effected, null, imageRect, drawPaint)
                            val normBox = if (!localBox.isEmpty) {
                                RectF(
                                    localBox.left / offW.toFloat(),
                                    localBox.top / offH.toFloat(),
                                    localBox.right / offW.toFloat(),
                                    localBox.bottom / offH.toFloat()
                                )
                            } else RectF()

                            if (fxKey != null && !effected.isRecycled && effected.byteCount <= maxCachedEntryBytes) {
                                overlayFxCache.put(fxKey, CachedFxOverlay(effected, normBox))
                            } else if (!usePreviewCache && !effected.isRecycled) {
                                effected.recycle()
                            }

                            if (!normBox.isEmpty) {
                                val mapped = RectF(
                                    imageRect.left + normBox.left * imageRect.width(),
                                    imageRect.top + normBox.top * imageRect.height(),
                                    imageRect.left + normBox.right * imageRect.width(),
                                    imageRect.top + normBox.bottom * imageRect.height()
                                )
                                hitBoxes.add(toHitBox(mapped))
                            }
                        }
                    }
                }
            }
        }
        return hitBoxes
    }

    fun computeGroupUnionBox(snapshot: EditorSnapshot, groupId: String, hitBoxes: List<OverlayHitBox>): RectF? {
        val childIds = snapshot.getGroupChildIds(groupId).toSet()
        if (childIds.isEmpty()) return null
        val union = RectF()
        hitBoxes.forEach { box ->
            if (box.layerId in childIds && !box.bounds.isEmpty) {
                union.union(box.bounds)
            }
        }
        return if (union.isEmpty) null else union
    }

    fun computeGroupOrientedHitBox(
        snapshot: EditorSnapshot,
        groupId: String,
        hitBoxes: List<OverlayHitBox>
    ): OverlayHitBox? {
        val group = snapshot.findGroup(groupId) ?: return null
        val childIds = snapshot.getGroupChildIds(groupId).toSet()
        if (childIds.isEmpty()) return null
        val childBoxes = hitBoxes.filter { it.layerId in childIds && !it.bounds.isEmpty }
        if (childBoxes.isEmpty()) return null

        val rotDeg = group.rotationDegrees
        if (kotlin.math.abs(rotDeg) < 0.01f) {
            val union = RectF()
            childBoxes.forEach { union.union(it.bounds) }
            return if (union.isEmpty) null else OverlayHitBox(layerId = groupId, bounds = union)
        }

        val negRad = -rotDeg * (PI / 180.0)
        val cNeg = cos(negRad).toFloat()
        val sNeg = sin(negRad).toFloat()
        var minX = Float.POSITIVE_INFINITY
        var maxX = Float.NEGATIVE_INFINITY
        var minY = Float.POSITIVE_INFINITY
        var maxY = Float.NEGATIVE_INFINITY

        childBoxes.forEach { box ->
            val corners = floatArrayOf(
                box.centerX - box.halfWidth, box.centerY - box.halfHeight,
                box.centerX + box.halfWidth, box.centerY - box.halfHeight,
                box.centerX + box.halfWidth, box.centerY + box.halfHeight,
                box.centerX - box.halfWidth, box.centerY + box.halfHeight
            )
            val childRad = box.rotationDegrees * (PI / 180.0)
            val cc = cos(childRad).toFloat()
            val sc = sin(childRad).toFloat()
            for (i in 0 until 4) {
                val dx = corners[i * 2] - box.centerX
                val dy = corners[i * 2 + 1] - box.centerY
                val sx = box.centerX + dx * cc - dy * sc
                val sy = box.centerY + dx * sc + dy * cc
                val lx = sx * cNeg - sy * sNeg
                val ly = sx * sNeg + sy * cNeg
                if (lx < minX) minX = lx
                if (lx > maxX) maxX = lx
                if (ly < minY) minY = ly
                if (ly > maxY) maxY = ly
            }
        }
        if (!minX.isFinite() || !maxX.isFinite()) return null
        val localCx = (minX + maxX) * 0.5f
        val localCy = (minY + maxY) * 0.5f
        val posRad = rotDeg * (PI / 180.0)
        val cPos = cos(posRad).toFloat()
        val sPos = sin(posRad).toFloat()
        val screenCx = localCx * cPos - localCy * sPos
        val screenCy = localCx * sPos + localCy * cPos
        val halfW = ((maxX - minX) * 0.5f).coerceAtLeast(1f)
        val halfH = ((maxY - minY) * 0.5f).coerceAtLeast(1f)
        return OverlayHitBox(
            layerId = groupId,
            bounds = RectF(screenCx - halfW, screenCy - halfH, screenCx + halfW, screenCy + halfH),
            centerX = screenCx,
            centerY = screenCy,
            halfWidth = halfW,
            halfHeight = halfH,
            rotationDegrees = rotDeg
        )
    }

    fun renderSingleLayerToBitmap(
        context: Context,
        snapshot: EditorSnapshot,
        layerId: String,
        canvasShortSide: Int = 1080
    ): Bitmap? {
        val targetIds = if (snapshot.findGroup(layerId) != null) {
            snapshot.getGroupChildIds(layerId).toSet()
        } else {
            setOf(layerId)
        }
        if (targetIds.isEmpty()) return null

        val isolatedSnapshot = snapshot.copy(
            textLayers = snapshot.textLayers.filter { it.id in targetIds }.map { it.copy(isVisible = true, parentGroupId = null) },
            shapeLayers = snapshot.shapeLayers.filter { it.id in targetIds }.map { it.copy(isVisible = true, parentGroupId = null) },
            stickerLayers = snapshot.stickerLayers.filter { it.id in targetIds }.map { it.copy(isVisible = true, parentGroupId = null) },
            imageOverlays = snapshot.imageOverlays.filter { it.id in targetIds }.map { it.copy(isVisible = true, parentGroupId = null) },
            mergedLayers = snapshot.mergedLayers.filter { it.id in targetIds }.map { it.copy(isVisible = true, parentGroupId = null) },
            groups = emptyList(),
            overlayOrder = snapshot.effectiveOverlayOrder().filter { it in targetIds }
        )

        val side = canvasShortSide.coerceIn(512, 4096)
        val bmp = runCatching { Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888) }.getOrNull() ?: return null
        val canvas = Canvas(bmp)
        val boxes = drawOverlays(
            context = context,
            canvas = canvas,
            imageRect = RectF(0f, 0f, side.toFloat(), side.toFloat()),
            snapshot = isolatedSnapshot,
            usePreviewCache = false
        )

        val union = RectF()
        boxes.forEach { if (!it.bounds.isEmpty) union.union(it.bounds) }
        if (union.isEmpty) {
            bmp.recycle()
            return null
        }

        val pad = side * 0.06f
        union.inset(-pad, -pad)
        union.intersect(0f, 0f, side.toFloat(), side.toFloat())
        val cx = union.left.roundToInt().coerceIn(0, side - 2)
        val cy = union.top.roundToInt().coerceIn(0, side - 2)
        val cw = union.width().roundToInt().coerceIn(2, side - cx)
        val ch = union.height().roundToInt().coerceIn(2, side - cy)

        val cropped = Bitmap.createBitmap(bmp, cx, cy, cw, ch)
        if (cropped !== bmp) bmp.recycle()
        return cropped
    }

    fun bakeVisibleOverlaysToFile(
        context: Context,
        snapshot: EditorSnapshot,
        outputWidth: Int,
        outputHeight: Int
    ): MergedOverlayLayer? {
        val visibleIds = snapshot.effectiveOverlayOrder()
            .filter { snapshot.isOverlayVisibleInHierarchy(it) }
            .toSet()
        if (visibleIds.isEmpty()) return null

        val w = outputWidth.coerceIn(128, 4096)
        val h = outputHeight.coerceIn(128, 4096)
        val bmp = runCatching { Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888) }.getOrNull() ?: return null
        val canvas = Canvas(bmp)
        val boxes = drawOverlays(
            context = context,
            canvas = canvas,
            imageRect = RectF(0f, 0f, w.toFloat(), h.toFloat()),
            snapshot = snapshot,
            usePreviewCache = false
        )
        val pad = max(w, h) * 0.05f
        val union = RectF()
        boxes.forEach { if (!it.bounds.isEmpty) union.union(it.bounds) }
        if (union.isEmpty) {
            union.set(0f, 0f, w.toFloat(), h.toFloat())
        } else {
            union.inset(-pad, -pad)
            union.intersect(0f, 0f, w.toFloat(), h.toFloat())
        }
        val cropX = union.left.roundToInt().coerceIn(0, w - 2)
        val cropY = union.top.roundToInt().coerceIn(0, h - 2)
        val cropW = union.width().roundToInt().coerceIn(2, w - cropX)
        val cropH = union.height().roundToInt().coerceIn(2, h - cropY)
        val cropped = Bitmap.createBitmap(bmp, cropX, cropY, cropW, cropH)
        bmp.recycle()

        val dir = File(context.cacheDir, "merged_layers").apply { if (!exists()) mkdirs() }
        val outFile = File(dir, "merged_${UUID.randomUUID()}.png")
        FileOutputStream(outFile).use { out ->
            cropped.compress(Bitmap.CompressFormat.PNG, 100, out)
        }
        cropped.recycle()

        val shortSide = min(w, h).toFloat().coerceAtLeast(1f)
        return MergedOverlayLayer(
            id = "merged_${UUID.randomUUID()}",
            customName = "Merged Overlay",
            bakedPngPath = outFile.absolutePath,
            x = ((cropX + cropW * 0.5f) / w.toFloat()).coerceIn(0.001f, 0.999f),
            y = ((cropY + cropH * 0.5f) / h.toFloat()).coerceIn(0.001f, 0.999f),
            widthRatio = (cropW / shortSide).coerceIn(0.005f, 4.0f),
            heightRatio = (cropH / shortSide).coerceIn(0.005f, 4.0f)
        )
    }

    private fun drawMergedLayer(
        canvas: Canvas,
        imageRect: RectF,
        layer: MergedOverlayLayer,
        usePreviewCache: Boolean
    ): RectF {
        val processed = resolveProcessedLayerBitmap(
            path = layer.bakedPngPath,
            cropRect = layer.cropRect,
            straightenDegrees = layer.straightenDegrees,
            flipHorizontal = layer.flipHorizontal,
            flipVertical = layer.flipVertical,
            adjustments = layer.adjustments,
            filter = layer.filter,
            usePreviewCache = usePreviewCache
        ) ?: return RectF()
        val shortSide = min(imageRect.width(), imageRect.height())
        val cx = imageRect.left + layer.x * imageRect.width()
        val cy = imageRect.top + layer.y * imageRect.height()
        val drawW = (layer.widthRatio * shortSide).coerceAtLeast(8f)
        val drawH = (layer.heightRatio * shortSide).coerceAtLeast(8f)
        val dst = RectF(cx - drawW * 0.5f, cy - drawH * 0.5f, cx + drawW * 0.5f, cy + drawH * 0.5f)

        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
            alpha = (layer.opacity.coerceIn(0f, 1f) * 255f).roundToInt()
        }
        canvas.save()
        canvas.rotate(layer.rotationDegrees, cx, cy)
        drawBitmapShadowIfEnabled(canvas, processed, dst, layer.shadow, layer.opacity)
        canvas.drawBitmap(processed, null, dst, paint)
        canvas.restore()
        return dst
    }

    private fun drawImageOverlayLayer(
        canvas: Canvas,
        imageRect: RectF,
        layer: ImageOverlayLayer,
        usePreviewCache: Boolean
    ): RectF {
        val processed = resolveProcessedLayerBitmap(
            path = layer.cachedImagePath,
            cropRect = layer.cropRect,
            straightenDegrees = layer.straightenDegrees,
            flipHorizontal = layer.flipHorizontal,
            flipVertical = layer.flipVertical,
            adjustments = layer.adjustments,
            filter = layer.filter,
            usePreviewCache = usePreviewCache
        ) ?: return RectF()
        val shortSide = min(imageRect.width(), imageRect.height())
        val cx = imageRect.left + layer.x * imageRect.width()
        val cy = imageRect.top + layer.y * imageRect.height()
        val drawW = (layer.widthRatio * shortSide).coerceAtLeast(8f)
        val drawH = (layer.heightRatio * shortSide).coerceAtLeast(8f)
        val dst = RectF(cx - drawW * 0.5f, cy - drawH * 0.5f, cx + drawW * 0.5f, cy + drawH * 0.5f)

        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
            alpha = (layer.opacity.coerceIn(0f, 1f) * 255f).roundToInt()
        }
        canvas.save()
        canvas.rotate(layer.rotationDegrees, cx, cy)
        drawBitmapShadowIfEnabled(canvas, processed, dst, layer.shadow, layer.opacity)
        canvas.drawBitmap(processed, null, dst, paint)
        canvas.restore()
        return dst
    }

    private fun drawBitmapShadowIfEnabled(
        canvas: Canvas,
        bitmap: Bitmap,
        dst: RectF,
        shadow: TextShadowStyle,
        layerOpacity: Float
    ) {
        if (!shadow.enabled || bitmap.isRecycled) return
        val unitScale = (min(dst.width(), dst.height()) / 240f).coerceIn(0.45f, 3.2f)
        val rad = shadow.angleDegrees * (PI / 180.0)
        val distPx = shadow.distance * unitScale
        val sx = cos(rad).toFloat() * distPx
        val sy = sin(rad).toFloat() * distPx
        val blurPx = max(shadow.blurRadius * unitScale, 0.8f)
        val sDst = RectF(dst).apply { offset(sx, sy) }
        val shadowAlpha = (215f * layerOpacity.coerceIn(0f, 1f)).roundToInt().coerceIn(0, 255)
        val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
            color = shadow.colorInt
            alpha = shadowAlpha
            maskFilter = BlurMaskFilter(blurPx, BlurMaskFilter.Blur.NORMAL)
        }
        val maskKey = "${System.identityHashCode(bitmap)}_${bitmap.width}x${bitmap.height}_${bitmap.generationId}"
        val alphaMask = alphaMaskCache.get(maskKey)?.takeIf { !it.isRecycled }
            ?: runCatching { bitmap.extractAlpha() }.getOrNull()?.also { mask ->
                if (!mask.isRecycled && mask.byteCount <= 2 * 1024 * 1024) {
                    alphaMaskCache.put(maskKey, mask)
                }
            }
        if (alphaMask != null && !alphaMask.isRecycled) {
            canvas.drawBitmap(alphaMask, null, sDst, shadowPaint)
        } else {
            canvas.drawRect(sDst, shadowPaint)
        }
    }

    private fun resolveProcessedLayerBitmap(
        path: String,
        cropRect: NormalizedRect,
        straightenDegrees: Float,
        flipHorizontal: Boolean,
        flipVertical: Boolean,
        adjustments: AdjustmentState,
        filter: FilterState,
        usePreviewCache: Boolean
    ): Bitmap? {
        val raw = decodeCachedBitmap(path, usePreviewCache) ?: return null
        val transform = TransformState(
            straightenDegrees = straightenDegrees,
            flipHorizontal = flipHorizontal,
            flipVertical = flipVertical,
            cropRect = cropRect
        )
        val filterMatrix = ImageFilterManager.buildFilterColorMatrix(filter)
        val needsTransform = !transform.isDefault()
        val needsColor = !adjustments.isDefault() || filterMatrix != null || adjustments.vignette > 0.5f
        if (!needsTransform && !needsColor) {
            return raw
        }

        val cacheKey = if (usePreviewCache) {
            "$path|${cropRect.hashCode()}|$straightenDegrees|$flipHorizontal|$flipVertical|${adjustments.hashCode()}|${filter.hashCode()}"
        } else null
        cacheKey?.let { key ->
            processedBitmapCache.get(key)?.takeIf { !it.isRecycled }?.let { return it }
        }

        val transformed = if (needsTransform) {
            ImageTransformManager.applyTransform(raw, transform)
        } else {
            raw
        }
        val finalBmp = if (needsColor) {
            val adjOut = ImageAdjustmentManager.applyAdjustments(
                source = transformed,
                adj = adjustments,
                extraColorMatrix = filterMatrix,
                totalVignette = adjustments.vignette
            )
            if (transformed !== raw && transformed !== adjOut && !transformed.isRecycled) {
                transformed.recycle()
            }
            adjOut
        } else {
            transformed
        }

        if (cacheKey != null && !finalBmp.isRecycled && finalBmp !== raw && finalBmp.byteCount <= maxCachedEntryBytes) {
            processedBitmapCache.put(cacheKey, finalBmp)
        }
        return finalBmp
    }

    private fun decodeCachedBitmap(path: String, usePreviewCache: Boolean): Bitmap? {
        if (path.isBlank()) return null
        if (usePreviewCache) {
            bitmapLayerCache.get(path)?.takeIf { !it.isRecycled }?.let { return it }
        }
        val file = File(path)
        if (!file.exists()) return null

        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

        val maxRawSide = max(bounds.outWidth, bounds.outHeight)
        val previewMaxSide = 2560
        var sample = 1
        if (usePreviewCache && maxRawSide > previewMaxSide) {
            while (maxRawSide / (sample * 2) >= previewMaxSide) {
                sample *= 2
            }
        }
        var decoded: Bitmap? = null
        repeat(4) { attempt ->
            try {
                val opts = BitmapFactory.Options().apply {
                    inSampleSize = sample
                    inPreferredConfig = Bitmap.Config.ARGB_8888
                }
                decoded = BitmapFactory.decodeFile(path, opts)
                if (decoded != null) return@repeat
            } catch (_: OutOfMemoryError) {
                if (attempt == 0 && !usePreviewCache) {
                    bitmapLayerCache.evictAll()
                    processedBitmapCache.evictAll()
                    overlayFxCache.evictAll()
                } else {
                    sample *= 2
                }
            }
        }
        val base = decoded ?: return null
        val finalBitmap = if (usePreviewCache && max(base.width, base.height) > 2880) {
            val scale = previewMaxSide.toFloat() / max(base.width, base.height).toFloat()
            val targetW = (base.width * scale).roundToInt().coerceAtLeast(1)
            val targetH = (base.height * scale).roundToInt().coerceAtLeast(1)
            val scaled = runCatching { Bitmap.createScaledBitmap(base, targetW, targetH, true) }.getOrNull()
            if (scaled != null && scaled !== base) {
                if (!base.isRecycled) base.recycle()
                scaled
            } else {
                base
            }
        } else {
            base
        }
        if (usePreviewCache && !finalBitmap.isRecycled && finalBitmap.byteCount <= maxCachedEntryBytes) {
            bitmapLayerCache.put(path, finalBitmap)
        }
        return finalBitmap
    }
}
