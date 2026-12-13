package com.pixora.studio.editors.canvas

import com.pixora.studio.models.EditorSnapshot
import com.pixora.studio.models.ImageOverlayLayer
import com.pixora.studio.models.MergedOverlayLayer
import com.pixora.studio.models.ShapeOverlayLayer
import com.pixora.studio.models.StickerOverlayLayer
import com.pixora.studio.models.TextOverlayLayer
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import com.pixora.studio.editors.typography.TextEffectRenderer

data class ObjectTransformInfo(
    val targetId: String,
    val isGroup: Boolean,
    val x: Float,
    val y: Float,
    val widthRatio: Float,
    val heightRatio: Float,
    val scale: Float,
    val rotationDegrees: Float,
    val aspectLocked: Boolean,
    val moveBlocked: Boolean,
    val transformBlocked: Boolean
)

object ObjectTransformManager {

    private const val FREE_CENTER_MIN = -1.5f
    private const val FREE_CENTER_MAX = 2.5f

    fun clampPositionForCanvas(
        snapshot: EditorSnapshot,
        targetId: String?,
        rawX: Float,
        rawY: Float,
        canvasWidth: Int = 1080,
        canvasHeight: Int = 1080
    ): Pair<Float, Float> {
        if (!snapshot.constrainToCanvas || targetId == null) {
            return rawX.coerceIn(FREE_CENTER_MIN, FREE_CENTER_MAX) to
                rawY.coerceIn(FREE_CENTER_MIN, FREE_CENTER_MAX)
        }
        val cw = canvasWidth.coerceAtLeast(1)
        val ch = canvasHeight.coerceAtLeast(1)
        val info = getTransformInfo(snapshot, targetId, cw, ch)
        if (info == null) {
            return rawX.coerceIn(0.02f, 0.98f) to rawY.coerceIn(0.02f, 0.98f)
        }
        val (rotHalfW, rotHalfH) = CanvasCoordinateMapper.computeRotatedAabbHalfNorm(
            widthRatio = info.widthRatio,
            heightRatio = info.heightRatio,
            rotationDegrees = if (info.isGroup) 0f else info.rotationDegrees,
            canvasWidth = cw,
            canvasHeight = ch
        )
        val halfW = rotHalfW.coerceIn(0.002f, 0.5f)
        val halfH = rotHalfH.coerceIn(0.002f, 0.5f)
        val minX = min(halfW, 0.5f)
        val maxX = max(1f - halfW, 0.5f)
        val minY = min(halfH, 0.5f)
        val maxY = max(1f - halfH, 0.5f)
        return rawX.coerceIn(minX, maxX) to rawY.coerceIn(minY, maxY)
    }

    fun getTransformInfo(
        snapshot: EditorSnapshot,
        targetId: String?,
        canvasWidth: Int = 1080,
        canvasHeight: Int = 1080
    ): ObjectTransformInfo? {
        if (targetId == null) return null
        val cw = canvasWidth.coerceAtLeast(1)
        val ch = canvasHeight.coerceAtLeast(1)
        val lock = snapshot.getOverlayLockMode(targetId)
        val moveBlocked = lock.blocksMove()
        val transformBlocked = lock.blocksTransform()

        snapshot.findGroup(targetId)?.let { group ->
            val children = snapshot.getGroupChildIds(group.id)
            if (children.isEmpty()) {
                return ObjectTransformInfo(
                    targetId = group.id,
                    isGroup = true,
                    x = 0.5f,
                    y = 0.5f,
                    widthRatio = 0.4f,
                    heightRatio = 0.4f,
                    scale = 1f,
                    rotationDegrees = group.rotationDegrees,
                    aspectLocked = true,
                    moveBlocked = moveBlocked,
                    transformBlocked = transformBlocked
                )
            }
            var minX = Float.POSITIVE_INFINITY
            var maxX = Float.NEGATIVE_INFINITY
            var minY = Float.POSITIVE_INFINITY
            var maxY = Float.NEGATIVE_INFINITY
            children.forEach { cid ->
                getObjectCenterAndShortSpan(snapshot, cid, cw, ch)?.let { arr ->
                    val cx = arr[0]
                    val cy = arr[1]
                    val wr = arr[2]
                    val hr = arr[3]
                    val rot = arr[4]
                    val (halfW, halfH) = CanvasCoordinateMapper.computeRotatedAabbHalfNorm(
                        widthRatio = wr,
                        heightRatio = hr,
                        rotationDegrees = rot,
                        canvasWidth = cw,
                        canvasHeight = ch
                    )
                    minX = min(minX, cx - halfW)
                    maxX = max(maxX, cx + halfW)
                    minY = min(minY, cy - halfH)
                    maxY = max(maxY, cy + halfH)
                }
            }
            if (!minX.isFinite() || !maxX.isFinite()) return null
            val shortSide = min(cw, ch).toFloat()
            val spanShortW = ((maxX - minX) * cw.toFloat()) / shortSide
            val spanShortH = ((maxY - minY) * ch.toFloat()) / shortSide
            return ObjectTransformInfo(
                targetId = group.id,
                isGroup = true,
                x = ((minX + maxX) * 0.5f).coerceIn(FREE_CENTER_MIN, FREE_CENTER_MAX),
                y = ((minY + maxY) * 0.5f).coerceIn(FREE_CENTER_MIN, FREE_CENTER_MAX),
                widthRatio = spanShortW.coerceIn(0.08f, 4f),
                heightRatio = spanShortH.coerceIn(0.08f, 4f),
                scale = group.scale,
                rotationDegrees = group.rotationDegrees,
                aspectLocked = true,
                moveBlocked = moveBlocked,
                transformBlocked = transformBlocked
            )
        }

        snapshot.findTextLayer(targetId)?.let { t ->
            val (estW, estH) = TextEffectRenderer.estimateDocumentShortRatios(null, t, cw, ch)
            return ObjectTransformInfo(
                targetId = t.id,
                isGroup = false,
                x = t.x,
                y = t.y,
                widthRatio = estW,
                heightRatio = estH,
                scale = t.scale,
                rotationDegrees = t.rotationDegrees,
                aspectLocked = t.aspectLocked,
                moveBlocked = moveBlocked,
                transformBlocked = transformBlocked
            )
        }
        snapshot.findShapeLayer(targetId)?.let { s ->
            return ObjectTransformInfo(
                targetId = s.id,
                isGroup = false,
                x = s.x,
                y = s.y,
                widthRatio = s.widthRatio,
                heightRatio = s.heightRatio,
                scale = (s.widthRatio / s.type.defaultWidthRatio.coerceAtLeast(0.05f)).coerceIn(0.2f, 4f),
                rotationDegrees = s.rotationDegrees,
                aspectLocked = s.aspectLocked,
                moveBlocked = moveBlocked,
                transformBlocked = transformBlocked
            )
        }
        snapshot.findStickerLayer(targetId)?.let { st ->
            return ObjectTransformInfo(
                targetId = st.id,
                isGroup = false,
                x = st.x,
                y = st.y,
                widthRatio = st.widthRatio,
                heightRatio = st.heightRatio,
                scale = st.scale,
                rotationDegrees = st.rotationDegrees,
                aspectLocked = st.aspectLocked,
                moveBlocked = moveBlocked,
                transformBlocked = transformBlocked
            )
        }
        snapshot.findImageOverlay(targetId)?.let { im ->
            return ObjectTransformInfo(
                targetId = im.id,
                isGroup = false,
                x = im.x,
                y = im.y,
                widthRatio = im.widthRatio,
                heightRatio = im.heightRatio,
                scale = (im.widthRatio / 0.42f).coerceIn(0.15f, 4f),
                rotationDegrees = im.rotationDegrees,
                aspectLocked = im.aspectLocked,
                moveBlocked = moveBlocked,
                transformBlocked = transformBlocked
            )
        }
        snapshot.findMergedLayer(targetId)?.let { mg ->
            return ObjectTransformInfo(
                targetId = mg.id,
                isGroup = false,
                x = mg.x,
                y = mg.y,
                widthRatio = mg.widthRatio,
                heightRatio = mg.heightRatio,
                scale = (mg.widthRatio / 0.5f).coerceIn(0.15f, 4f),
                rotationDegrees = mg.rotationDegrees,
                aspectLocked = mg.aspectLocked,
                moveBlocked = moveBlocked,
                transformBlocked = transformBlocked
            )
        }
        return null
    }

    private fun getObjectCenterAndShortSpan(
        snapshot: EditorSnapshot,
        id: String,
        canvasWidth: Int = 1080,
        canvasHeight: Int = 1080
    ): FloatArray? {
        snapshot.findTextLayer(id)?.let {
            val (tw, th) = TextEffectRenderer.estimateDocumentShortRatios(null, it, canvasWidth, canvasHeight)
            return floatArrayOf(it.x, it.y, tw, th, it.rotationDegrees)
        }
        snapshot.findShapeLayer(id)?.let {
            return floatArrayOf(it.x, it.y, it.widthRatio, it.heightRatio, it.rotationDegrees)
        }
        snapshot.findStickerLayer(id)?.let {
            return floatArrayOf(it.x, it.y, it.widthRatio, it.heightRatio, it.rotationDegrees)
        }
        snapshot.findImageOverlay(id)?.let {
            return floatArrayOf(it.x, it.y, it.widthRatio, it.heightRatio, it.rotationDegrees)
        }
        snapshot.findMergedLayer(id)?.let {
            return floatArrayOf(it.x, it.y, it.widthRatio, it.heightRatio, it.rotationDegrees)
        }
        return null
    }

    fun enforceAllOverlayBoundaries(
        snapshot: EditorSnapshot,
        canvasWidth: Int = 1080,
        canvasHeight: Int = 1080
    ): EditorSnapshot {
        if (!snapshot.constrainToCanvas) return snapshot
        var current = snapshot
        val handledGroups = mutableSetOf<String>()
        snapshot.effectiveOverlayOrder().forEach { id ->
            val gid = current.getOverlayParentGroupId(id)
            if (gid != null) {
                if (handledGroups.add(gid)) {
                    current = enforceCanvasBoundary(current, gid, canvasWidth, canvasHeight)
                }
            } else {
                current = enforceCanvasBoundary(current, id, canvasWidth, canvasHeight)
            }
        }
        return current
    }

    fun enforceCanvasBoundary(
        snapshot: EditorSnapshot,
        targetId: String?,
        canvasWidth: Int = 1080,
        canvasHeight: Int = 1080
    ): EditorSnapshot {
        if (!snapshot.constrainToCanvas || targetId == null) return snapshot
        val cw = canvasWidth.coerceAtLeast(1)
        val ch = canvasHeight.coerceAtLeast(1)

        snapshot.findGroup(targetId)?.let { group ->
            val info = getTransformInfo(snapshot, group.id, cw, ch) ?: return snapshot
            val fitScale = CanvasCoordinateMapper.computeMaxFitScaleForCanvas(
                widthRatio = info.widthRatio,
                heightRatio = info.heightRatio,
                rotationDegrees = 0f,
                canvasWidth = cw,
                canvasHeight = ch,
                marginFraction = 0.996f
            )
            val scaledSnap = if (fitScale < 0.999f) {
                scaleGroupChildrenDirect(snapshot, group.id, fitScale, info.x, info.y)
            } else {
                snapshot
            }
            val updatedInfo = getTransformInfo(scaledSnap, group.id, cw, ch) ?: return scaledSnap
            val (clampedX, clampedY) = clampPositionForCanvas(scaledSnap, group.id, updatedInfo.x, updatedInfo.y, cw, ch)
            val dx = clampedX - updatedInfo.x
            val dy = clampedY - updatedInfo.y
            if (kotlin.math.abs(dx) < 1e-4f && kotlin.math.abs(dy) < 1e-4f) {
                return scaledSnap
            }
            return shiftChildrenDirect(scaledSnap, scaledSnap.getGroupChildIds(group.id).toSet(), dx, dy)
        }

        val info = getTransformInfo(snapshot, targetId, cw, ch) ?: return snapshot
        val fitScale = CanvasCoordinateMapper.computeMaxFitScaleForCanvas(
            widthRatio = info.widthRatio,
            heightRatio = info.heightRatio,
            rotationDegrees = info.rotationDegrees,
            canvasWidth = cw,
            canvasHeight = ch,
            marginFraction = 0.996f
        )

        var nextSnap = if (fitScale < 0.999f) {
            scaleSingleObjectDirect(snapshot, targetId, fitScale)
        } else {
            snapshot
        }

        val updatedInfo = getTransformInfo(nextSnap, targetId, cw, ch) ?: return nextSnap
        val (clampedX, clampedY) = clampPositionForCanvas(nextSnap, targetId, updatedInfo.x, updatedInfo.y, cw, ch)
        if (kotlin.math.abs(clampedX - updatedInfo.x) < 1e-4f && kotlin.math.abs(clampedY - updatedInfo.y) < 1e-4f) {
            return nextSnap
        }

        return nextSnap.copy(
            textLayers = nextSnap.textLayers.map {
                if (it.id == targetId) it.copy(x = clampedX, y = clampedY) else it
            },
            shapeLayers = nextSnap.shapeLayers.map {
                if (it.id == targetId) it.copy(x = clampedX, y = clampedY) else it
            },
            stickerLayers = nextSnap.stickerLayers.map {
                if (it.id == targetId) it.copy(x = clampedX, y = clampedY) else it
            },
            imageOverlays = nextSnap.imageOverlays.map {
                if (it.id == targetId) it.copy(x = clampedX, y = clampedY) else it
            },
            mergedLayers = nextSnap.mergedLayers.map {
                if (it.id == targetId) it.copy(x = clampedX, y = clampedY) else it
            }
        )
    }

    private fun scaleSingleObjectDirect(
        snapshot: EditorSnapshot,
        targetId: String,
        factor: Float
    ): EditorSnapshot {
        val f = factor.coerceIn(0.04f, 1.0f)
        return snapshot.copy(
            textLayers = snapshot.textLayers.map { t ->
                if (t.id == targetId) t.copy(scale = (t.scale * f).coerceIn(0.12f, 3.5f)) else t
            },
            shapeLayers = snapshot.shapeLayers.map { s ->
                if (s.id == targetId) {
                    s.copy(
                        widthRatio = (s.widthRatio * f).coerceIn(0.02f, 3.5f),
                        heightRatio = (s.heightRatio * f).coerceIn(0.02f, 3.5f)
                    )
                } else s
            },
            stickerLayers = snapshot.stickerLayers.map { st ->
                if (st.id == targetId) {
                    val nw = (st.widthRatio * f).coerceIn(0.03f, 3.5f)
                    val nh = (st.heightRatio * f).coerceIn(0.03f, 3.5f)
                    st.copy(
                        scale = (st.scale * f).coerceIn(0.03f, 3.2f),
                        widthRatio = nw,
                        heightRatio = nh
                    )
                } else st
            },
            imageOverlays = snapshot.imageOverlays.map { im ->
                if (im.id == targetId) {
                    im.copy(
                        widthRatio = (im.widthRatio * f).coerceIn(0.03f, 4.0f),
                        heightRatio = (im.heightRatio * f).coerceIn(0.03f, 4.0f)
                    )
                } else im
            },
            mergedLayers = snapshot.mergedLayers.map { mg ->
                if (mg.id == targetId) {
                    mg.copy(
                        widthRatio = (mg.widthRatio * f).coerceIn(0.01f, 4.0f),
                        heightRatio = (mg.heightRatio * f).coerceIn(0.01f, 4.0f)
                    )
                } else mg
            }
        )
    }

    fun moveObject(
        snapshot: EditorSnapshot,
        targetId: String,
        newX: Float,
        newY: Float,
        canvasWidth: Int = 1080,
        canvasHeight: Int = 1080
    ): EditorSnapshot {
        if (snapshot.getOverlayLockMode(targetId).blocksMove()) return snapshot
        val (clampedX, clampedY) = clampPositionForCanvas(
            snapshot = snapshot,
            targetId = targetId,
            rawX = newX,
            rawY = newY,
            canvasWidth = canvasWidth,
            canvasHeight = canvasHeight
        )

        snapshot.findGroup(targetId)?.let { group ->
            val info = getTransformInfo(snapshot, group.id, canvasWidth, canvasHeight) ?: return snapshot
            val clampedDx = clampedX - info.x
            val clampedDy = clampedY - info.y
            val shifted = shiftChildrenDirect(snapshot, snapshot.getGroupChildIds(group.id).toSet(), clampedDx, clampedDy)
            return enforceCanvasBoundary(shifted, group.id, canvasWidth, canvasHeight)
        }

        val moved = snapshot.copy(
            textLayers = snapshot.textLayers.map {
                if (it.id == targetId) it.copy(x = clampedX, y = clampedY) else it
            },
            shapeLayers = snapshot.shapeLayers.map {
                if (it.id == targetId) it.copy(x = clampedX, y = clampedY) else it
            },
            stickerLayers = snapshot.stickerLayers.map {
                if (it.id == targetId) it.copy(x = clampedX, y = clampedY) else it
            },
            imageOverlays = snapshot.imageOverlays.map {
                if (it.id == targetId) it.copy(x = clampedX, y = clampedY) else it
            },
            mergedLayers = snapshot.mergedLayers.map {
                if (it.id == targetId) it.copy(x = clampedX, y = clampedY) else it
            }
        )
        return enforceCanvasBoundary(moved, targetId, canvasWidth, canvasHeight)
    }

    fun resizeObjectByFactors(
        snapshot: EditorSnapshot,
        targetId: String,
        scaleFactorX: Float,
        scaleFactorY: Float,
        canvasWidth: Int = 1080,
        canvasHeight: Int = 1080
    ): EditorSnapshot {
        if (snapshot.getOverlayLockMode(targetId).blocksTransform()) return snapshot
        val aspectLocked = snapshot.isAspectLocked(targetId)
        val fx = scaleFactorX.coerceIn(0.05f, 20f)
        val fy = if (aspectLocked) fx else scaleFactorY.coerceIn(0.05f, 20f)

        snapshot.findGroup(targetId)?.let { group ->
            val info = getTransformInfo(snapshot, group.id, canvasWidth, canvasHeight) ?: return snapshot
            val childSet = snapshot.getGroupChildIds(group.id).toSet()
            val nestedGroupIds = MultiObjectTransformEngine.collectDescendantGroupIds(snapshot, group.id) + group.id
            val factor = ((fx + fy) * 0.5f).coerceIn(0.05f, 20f)
            val resizedGroup = snapshot.copy(
                groups = snapshot.groups.map {
                    if (it.id in nestedGroupIds) it.copy(scale = (it.scale * factor).coerceIn(0.25f, 4.0f)) else it
                },
                textLayers = snapshot.textLayers.map {
                    if (it.id in childSet && !snapshot.getOverlayLockMode(it.id).blocksTransform()) {
                        scaleText(it, factor, factor, aspectLocked = true).copy(
                            x = (info.x + (it.x - info.x) * factor).coerceIn(FREE_CENTER_MIN, FREE_CENTER_MAX),
                            y = (info.y + (it.y - info.y) * factor).coerceIn(FREE_CENTER_MIN, FREE_CENTER_MAX)
                        )
                    } else it
                },
                shapeLayers = snapshot.shapeLayers.map {
                    if (it.id in childSet && !snapshot.getOverlayLockMode(it.id).blocksTransform()) {
                        it.copy(
                            x = (info.x + (it.x - info.x) * factor).coerceIn(FREE_CENTER_MIN, FREE_CENTER_MAX),
                            y = (info.y + (it.y - info.y) * factor).coerceIn(FREE_CENTER_MIN, FREE_CENTER_MAX),
                            widthRatio = (it.widthRatio * factor).coerceIn(0.05f, 3.5f),
                            heightRatio = (it.heightRatio * factor).coerceIn(0.04f, 3.5f)
                        )
                    } else it
                },
                stickerLayers = snapshot.stickerLayers.map {
                    if (it.id in childSet && !snapshot.getOverlayLockMode(it.id).blocksTransform()) {
                        scaleSticker(it, factor, factor, aspectLocked = true).copy(
                            x = (info.x + (it.x - info.x) * factor).coerceIn(FREE_CENTER_MIN, FREE_CENTER_MAX),
                            y = (info.y + (it.y - info.y) * factor).coerceIn(FREE_CENTER_MIN, FREE_CENTER_MAX)
                        )
                    } else it
                },
                imageOverlays = snapshot.imageOverlays.map {
                    if (it.id in childSet && !snapshot.getOverlayLockMode(it.id).blocksTransform()) {
                        it.copy(
                            x = (info.x + (it.x - info.x) * factor).coerceIn(FREE_CENTER_MIN, FREE_CENTER_MAX),
                            y = (info.y + (it.y - info.y) * factor).coerceIn(FREE_CENTER_MIN, FREE_CENTER_MAX),
                            widthRatio = (it.widthRatio * factor).coerceIn(0.05f, 4.0f),
                            heightRatio = (it.heightRatio * factor).coerceIn(0.05f, 4.0f)
                        )
                    } else it
                },
                mergedLayers = snapshot.mergedLayers.map {
                    if (it.id in childSet && !snapshot.getOverlayLockMode(it.id).blocksTransform()) {
                        it.copy(
                            x = (info.x + (it.x - info.x) * factor).coerceIn(FREE_CENTER_MIN, FREE_CENTER_MAX),
                            y = (info.y + (it.y - info.y) * factor).coerceIn(FREE_CENTER_MIN, FREE_CENTER_MAX),
                            widthRatio = (it.widthRatio * factor).coerceIn(0.01f, 4.0f),
                            heightRatio = (it.heightRatio * factor).coerceIn(0.01f, 4.0f)
                        )
                    } else it
                }
            )
            return enforceCanvasBoundary(resizedGroup, group.id, canvasWidth, canvasHeight)
        }

        val updated = snapshot.copy(
            textLayers = snapshot.textLayers.map {
                if (it.id == targetId) scaleText(it, fx, fy, aspectLocked) else it
            },
            shapeLayers = snapshot.shapeLayers.map {
                if (it.id == targetId) {
                    it.copy(
                        widthRatio = (it.widthRatio * fx).coerceIn(0.05f, 3.5f),
                        heightRatio = (it.heightRatio * fy).coerceIn(0.04f, 3.5f)
                    )
                } else it
            },
            stickerLayers = snapshot.stickerLayers.map {
                if (it.id == targetId) scaleSticker(it, fx, fy, aspectLocked) else it
            },
            imageOverlays = snapshot.imageOverlays.map {
                if (it.id == targetId) {
                    it.copy(
                        widthRatio = (it.widthRatio * fx).coerceIn(0.05f, 4.0f),
                        heightRatio = (it.heightRatio * fy).coerceIn(0.05f, 4.0f)
                    )
                } else it
            },
            mergedLayers = snapshot.mergedLayers.map {
                if (it.id == targetId) {
                    it.copy(
                        widthRatio = (it.widthRatio * fx).coerceIn(0.01f, 4.0f),
                        heightRatio = (it.heightRatio * fy).coerceIn(0.01f, 4.0f)
                    )
                } else it
            }
        )
        return enforceCanvasBoundary(updated, targetId, canvasWidth, canvasHeight)
    }

    fun setObjectWidthHeight(
        snapshot: EditorSnapshot,
        targetId: String,
        newWidthRatio: Float?,
        newHeightRatio: Float?,
        canvasWidth: Int = 1080,
        canvasHeight: Int = 1080
    ): EditorSnapshot {
        if (snapshot.getOverlayLockMode(targetId).blocksTransform()) return snapshot
        val info = getTransformInfo(snapshot, targetId, canvasWidth, canvasHeight) ?: return snapshot
        val fx = newWidthRatio?.let { (it / info.widthRatio.coerceAtLeast(0.04f)).coerceIn(0.15f, 6f) }
        val fy = newHeightRatio?.let { (it / info.heightRatio.coerceAtLeast(0.04f)).coerceIn(0.15f, 6f) }

        val targetFx: Float
        val targetFy: Float
        if (info.aspectLocked) {
            val uniform = fx ?: fy ?: 1f
            targetFx = uniform
            targetFy = uniform
        } else {
            targetFx = fx ?: 1f
            targetFy = fy ?: 1f
        }

        if (info.isGroup) {
            return resizeObjectByFactors(snapshot, targetId, targetFx, targetFy, canvasWidth, canvasHeight)
        }

        val updated = snapshot.copy(
            textLayers = snapshot.textLayers.map {
                if (it.id == targetId) scaleText(it, targetFx, targetFy, info.aspectLocked) else it
            },
            shapeLayers = snapshot.shapeLayers.map {
                if (it.id == targetId) {
                    it.copy(
                        widthRatio = (it.widthRatio * targetFx).coerceIn(0.05f, 3.5f),
                        heightRatio = (it.heightRatio * targetFy).coerceIn(0.04f, 3.5f)
                    )
                } else it
            },
            stickerLayers = snapshot.stickerLayers.map {
                if (it.id == targetId) scaleSticker(it, targetFx, targetFy, info.aspectLocked) else it
            },
            imageOverlays = snapshot.imageOverlays.map {
                if (it.id == targetId) {
                    it.copy(
                        widthRatio = (it.widthRatio * targetFx).coerceIn(0.05f, 4.0f),
                        heightRatio = (it.heightRatio * targetFy).coerceIn(0.05f, 4.0f)
                    )
                } else it
            },
            mergedLayers = snapshot.mergedLayers.map {
                if (it.id == targetId) {
                    it.copy(
                        widthRatio = (it.widthRatio * targetFx).coerceIn(0.01f, 4.0f),
                        heightRatio = (it.heightRatio * targetFy).coerceIn(0.01f, 4.0f)
                    )
                } else it
            }
        )
        return enforceCanvasBoundary(updated, targetId, canvasWidth, canvasHeight)
    }

    fun setObjectScale(
        snapshot: EditorSnapshot,
        targetId: String,
        newScale: Float,
        canvasWidth: Int = 1080,
        canvasHeight: Int = 1080
    ): EditorSnapshot {
        val info = getTransformInfo(snapshot, targetId, canvasWidth, canvasHeight) ?: return snapshot
        val ratio = (newScale / info.scale.coerceAtLeast(0.05f)).coerceIn(0.2f, 4f)
        return resizeObjectByFactors(snapshot, targetId, ratio, ratio, canvasWidth, canvasHeight)
    }

    fun setObjectRotation(
        snapshot: EditorSnapshot,
        targetId: String,
        angleDegrees: Float,
        isDelta: Boolean = false,
        canvasWidth: Int = 1080,
        canvasHeight: Int = 1080
    ): EditorSnapshot {
        if (snapshot.getOverlayLockMode(targetId).blocksTransform()) return snapshot

        snapshot.findGroup(targetId)?.let { group ->
            val info = getTransformInfo(snapshot, group.id, canvasWidth, canvasHeight) ?: return snapshot
            val targetAngle = if (isDelta) wrapDegrees(group.rotationDegrees + angleDegrees) else wrapDegrees(angleDegrees)
            val delta = targetAngle - group.rotationDegrees
            val rad = delta * (PI / 180.0)
            val c = cos(rad).toFloat()
            val s = sin(rad).toFloat()
            val childSet = snapshot.getGroupChildIds(group.id).toSet()
            val nestedGroupIds = MultiObjectTransformEngine.collectDescendantGroupIds(snapshot, group.id) + group.id

            fun rotatePt(px: Float, py: Float): Pair<Float, Float> {
                val dx = (px - info.x) * canvasWidth.coerceAtLeast(1)
                val dy = (py - info.y) * canvasHeight.coerceAtLeast(1)
                val rx = dx * c - dy * s
                val ry = dx * s + dy * c
                val nx = info.x + rx / canvasWidth.coerceAtLeast(1)
                val ny = info.y + ry / canvasHeight.coerceAtLeast(1)
                return nx.coerceIn(FREE_CENTER_MIN, FREE_CENTER_MAX) to
                    ny.coerceIn(FREE_CENTER_MIN, FREE_CENTER_MAX)
            }

            val rotatedGroup = snapshot.copy(
                groups = snapshot.groups.map {
                    if (it.id == group.id) {
                        it.copy(rotationDegrees = targetAngle)
                    } else if (it.id in nestedGroupIds) {
                        it.copy(rotationDegrees = wrapDegrees(it.rotationDegrees + delta))
                    } else it
                },
                textLayers = snapshot.textLayers.map {
                    if (it.id in childSet && !snapshot.getOverlayLockMode(it.id).blocksTransform()) {
                        val (nx, ny) = rotatePt(it.x, it.y)
                        it.copy(x = nx, y = ny, rotationDegrees = wrapDegrees(it.rotationDegrees + delta))
                    } else it
                },
                shapeLayers = snapshot.shapeLayers.map {
                    if (it.id in childSet && !snapshot.getOverlayLockMode(it.id).blocksTransform()) {
                        val (nx, ny) = rotatePt(it.x, it.y)
                        it.copy(x = nx, y = ny, rotationDegrees = wrapDegrees(it.rotationDegrees + delta))
                    } else it
                },
                stickerLayers = snapshot.stickerLayers.map {
                    if (it.id in childSet && !snapshot.getOverlayLockMode(it.id).blocksTransform()) {
                        val (nx, ny) = rotatePt(it.x, it.y)
                        it.copy(x = nx, y = ny, rotationDegrees = wrapDegrees(it.rotationDegrees + delta))
                    } else it
                },
                imageOverlays = snapshot.imageOverlays.map {
                    if (it.id in childSet && !snapshot.getOverlayLockMode(it.id).blocksTransform()) {
                        val (nx, ny) = rotatePt(it.x, it.y)
                        it.copy(x = nx, y = ny, rotationDegrees = wrapDegrees(it.rotationDegrees + delta))
                    } else it
                },
                mergedLayers = snapshot.mergedLayers.map {
                    if (it.id in childSet && !snapshot.getOverlayLockMode(it.id).blocksTransform()) {
                        val (nx, ny) = rotatePt(it.x, it.y)
                        it.copy(x = nx, y = ny, rotationDegrees = wrapDegrees(it.rotationDegrees + delta))
                    } else it
                }
            )
            return enforceCanvasBoundary(rotatedGroup, group.id, canvasWidth, canvasHeight)
        }

        fun resolve(cur: Float): Float =
            if (isDelta) wrapDegrees(cur + angleDegrees) else wrapDegrees(angleDegrees)

        val rotated = snapshot.copy(
            textLayers = snapshot.textLayers.map {
                if (it.id == targetId) it.copy(rotationDegrees = resolve(it.rotationDegrees)) else it
            },
            shapeLayers = snapshot.shapeLayers.map {
                if (it.id == targetId) it.copy(rotationDegrees = resolve(it.rotationDegrees)) else it
            },
            stickerLayers = snapshot.stickerLayers.map {
                if (it.id == targetId) it.copy(rotationDegrees = resolve(it.rotationDegrees)) else it
            },
            imageOverlays = snapshot.imageOverlays.map {
                if (it.id == targetId) it.copy(rotationDegrees = resolve(it.rotationDegrees)) else it
            },
            mergedLayers = snapshot.mergedLayers.map {
                if (it.id == targetId) it.copy(rotationDegrees = resolve(it.rotationDegrees)) else it
            }
        )
        return enforceCanvasBoundary(rotated, targetId, canvasWidth, canvasHeight)
    }

    fun setAspectLocked(snapshot: EditorSnapshot, targetId: String, locked: Boolean): EditorSnapshot {
        return snapshot.copy(
            textLayers = snapshot.textLayers.map { if (it.id == targetId) it.copy(aspectLocked = locked) else it },
            shapeLayers = snapshot.shapeLayers.map { if (it.id == targetId) it.copy(aspectLocked = locked) else it },
            stickerLayers = snapshot.stickerLayers.map { if (it.id == targetId) it.copy(aspectLocked = locked) else it },
            imageOverlays = snapshot.imageOverlays.map { if (it.id == targetId) it.copy(aspectLocked = locked) else it },
            mergedLayers = snapshot.mergedLayers.map { if (it.id == targetId) it.copy(aspectLocked = locked) else it }
        )
    }

    fun getObjectOpacity(snapshot: EditorSnapshot, targetId: String?): Float {
        if (targetId == null) return 1f
        snapshot.findGroup(targetId)?.let { return it.opacity }
        return snapshot.findTextLayer(targetId)?.opacity
            ?: snapshot.findShapeLayer(targetId)?.opacity
            ?: snapshot.findStickerLayer(targetId)?.opacity
            ?: snapshot.findImageOverlay(targetId)?.opacity
            ?: snapshot.findMergedLayer(targetId)?.opacity
            ?: 1f
    }

    fun setObjectOpacity(snapshot: EditorSnapshot, targetId: String, opacity: Float): EditorSnapshot {
        if (snapshot.getOverlayLockMode(targetId).blocksEdit()) return snapshot
        val clamped = opacity.coerceIn(0f, 1f)
        snapshot.findGroup(targetId)?.let {
            return snapshot.copy(
                groups = snapshot.groups.map { g -> if (g.id == targetId) g.copy(opacity = clamped) else g }
            )
        }
        return snapshot.copy(
            textLayers = snapshot.textLayers.map { if (it.id == targetId) it.copy(opacity = clamped) else it },
            shapeLayers = snapshot.shapeLayers.map { if (it.id == targetId) it.copy(opacity = clamped) else it },
            stickerLayers = snapshot.stickerLayers.map { if (it.id == targetId) it.copy(opacity = clamped) else it },
            imageOverlays = snapshot.imageOverlays.map { if (it.id == targetId) it.copy(opacity = clamped) else it },
            mergedLayers = snapshot.mergedLayers.map { if (it.id == targetId) it.copy(opacity = clamped) else it }
        )
    }

    private fun scaleGroupChildrenDirect(
        snapshot: EditorSnapshot,
        groupId: String,
        factor: Float,
        pivotX: Float,
        pivotY: Float
    ): EditorSnapshot {
        val f = factor.coerceIn(0.05f, 1.0f)
        val childSet = snapshot.getGroupChildIds(groupId).toSet()
        return snapshot.copy(
            groups = snapshot.groups.map {
                if (it.id == groupId) it.copy(scale = (it.scale * f).coerceIn(0.25f, 4.0f)) else it
            },
            textLayers = snapshot.textLayers.map {
                if (it.id in childSet && !snapshot.getOverlayLockMode(it.id).blocksTransform()) {
                    scaleText(it, f, f, aspectLocked = true).copy(
                        x = (pivotX + (it.x - pivotX) * f).coerceIn(FREE_CENTER_MIN, FREE_CENTER_MAX),
                        y = (pivotY + (it.y - pivotY) * f).coerceIn(FREE_CENTER_MIN, FREE_CENTER_MAX)
                    )
                } else it
            },
            shapeLayers = snapshot.shapeLayers.map {
                if (it.id in childSet && !snapshot.getOverlayLockMode(it.id).blocksTransform()) {
                    it.copy(
                        x = (pivotX + (it.x - pivotX) * f).coerceIn(FREE_CENTER_MIN, FREE_CENTER_MAX),
                        y = (pivotY + (it.y - pivotY) * f).coerceIn(FREE_CENTER_MIN, FREE_CENTER_MAX),
                        widthRatio = (it.widthRatio * f).coerceIn(0.02f, 3.5f),
                        heightRatio = (it.heightRatio * f).coerceIn(0.02f, 3.5f)
                    )
                } else it
            },
            stickerLayers = snapshot.stickerLayers.map {
                if (it.id in childSet && !snapshot.getOverlayLockMode(it.id).blocksTransform()) {
                    scaleSticker(it, f, f, aspectLocked = true).copy(
                        x = (pivotX + (it.x - pivotX) * f).coerceIn(FREE_CENTER_MIN, FREE_CENTER_MAX),
                        y = (pivotY + (it.y - pivotY) * f).coerceIn(FREE_CENTER_MIN, FREE_CENTER_MAX)
                    )
                } else it
            },
            imageOverlays = snapshot.imageOverlays.map {
                if (it.id in childSet && !snapshot.getOverlayLockMode(it.id).blocksTransform()) {
                    it.copy(
                        x = (pivotX + (it.x - pivotX) * f).coerceIn(FREE_CENTER_MIN, FREE_CENTER_MAX),
                        y = (pivotY + (it.y - pivotY) * f).coerceIn(FREE_CENTER_MIN, FREE_CENTER_MAX),
                        widthRatio = (it.widthRatio * f).coerceIn(0.03f, 4.0f),
                        heightRatio = (it.heightRatio * f).coerceIn(0.03f, 4.0f)
                    )
                } else it
            },
            mergedLayers = snapshot.mergedLayers.map {
                if (it.id in childSet && !snapshot.getOverlayLockMode(it.id).blocksTransform()) {
                    it.copy(
                        x = (pivotX + (it.x - pivotX) * f).coerceIn(FREE_CENTER_MIN, FREE_CENTER_MAX),
                        y = (pivotY + (it.y - pivotY) * f).coerceIn(FREE_CENTER_MIN, FREE_CENTER_MAX),
                        widthRatio = (it.widthRatio * f).coerceIn(0.01f, 4.0f),
                        heightRatio = (it.heightRatio * f).coerceIn(0.01f, 4.0f)
                    )
                } else it
            }
        )
    }

    private fun shiftChildrenDirect(
        snapshot: EditorSnapshot,
        childSet: Set<String>,
        dx: Float,
        dy: Float
    ): EditorSnapshot {
        return snapshot.copy(
            textLayers = snapshot.textLayers.map {
                if (it.id in childSet && !snapshot.getOverlayLockMode(it.id).blocksMove()) {
                    it.copy(x = (it.x + dx).coerceIn(FREE_CENTER_MIN, FREE_CENTER_MAX), y = (it.y + dy).coerceIn(FREE_CENTER_MIN, FREE_CENTER_MAX))
                } else it
            },
            shapeLayers = snapshot.shapeLayers.map {
                if (it.id in childSet && !snapshot.getOverlayLockMode(it.id).blocksMove()) {
                    it.copy(x = (it.x + dx).coerceIn(FREE_CENTER_MIN, FREE_CENTER_MAX), y = (it.y + dy).coerceIn(FREE_CENTER_MIN, FREE_CENTER_MAX))
                } else it
            },
            stickerLayers = snapshot.stickerLayers.map {
                if (it.id in childSet && !snapshot.getOverlayLockMode(it.id).blocksMove()) {
                    it.copy(x = (it.x + dx).coerceIn(FREE_CENTER_MIN, FREE_CENTER_MAX), y = (it.y + dy).coerceIn(FREE_CENTER_MIN, FREE_CENTER_MAX))
                } else it
            },
            imageOverlays = snapshot.imageOverlays.map {
                if (it.id in childSet && !snapshot.getOverlayLockMode(it.id).blocksMove()) {
                    it.copy(x = (it.x + dx).coerceIn(FREE_CENTER_MIN, FREE_CENTER_MAX), y = (it.y + dy).coerceIn(FREE_CENTER_MIN, FREE_CENTER_MAX))
                } else it
            },
            mergedLayers = snapshot.mergedLayers.map {
                if (it.id in childSet && !snapshot.getOverlayLockMode(it.id).blocksMove()) {
                    it.copy(x = (it.x + dx).coerceIn(FREE_CENTER_MIN, FREE_CENTER_MAX), y = (it.y + dy).coerceIn(FREE_CENTER_MIN, FREE_CENTER_MAX))
                } else it
            }
        )
    }

    internal fun scaleLayerText(t: TextOverlayLayer, fx: Float, fy: Float, aspectLocked: Boolean): TextOverlayLayer =
        scaleText(t, fx, fy, aspectLocked)

    internal fun scaleLayerSticker(st: StickerOverlayLayer, fx: Float, fy: Float, aspectLocked: Boolean): StickerOverlayLayer =
        scaleSticker(st, fx, fy, aspectLocked)

    private fun scaleText(t: TextOverlayLayer, fx: Float, fy: Float, aspectLocked: Boolean): TextOverlayLayer {
        return if (aspectLocked) {
            t.copy(
                scale = (t.scale * fx).coerceIn(0.25f, 3.5f),
                boxWidthRatio = if (t.boxWidthRatio > 0.01f) (t.boxWidthRatio * fx).coerceIn(0.12f, 3.5f) else t.boxWidthRatio,
                boxHeightRatio = if (t.boxHeightRatio > 0.01f) (t.boxHeightRatio * fx).coerceIn(0.08f, 3.5f) else t.boxHeightRatio
            )
        } else {
            t.copy(
                curve = t.curve.copy(
                    scaleX = (t.curve.scaleX * fx).coerceIn(0.35f, 3.0f),
                    scaleY = (t.curve.scaleY * fy).coerceIn(0.35f, 3.0f)
                ),
                boxWidthRatio = if (t.boxWidthRatio > 0.01f) (t.boxWidthRatio * fx).coerceIn(0.12f, 3.5f) else t.boxWidthRatio,
                boxHeightRatio = if (t.boxHeightRatio > 0.01f) (t.boxHeightRatio * fy).coerceIn(0.08f, 3.5f) else t.boxHeightRatio
            )
        }
    }

    private fun scaleSticker(st: StickerOverlayLayer, fx: Float, fy: Float, aspectLocked: Boolean): StickerOverlayLayer {
        return if (aspectLocked) {
            val nextScale = (st.scale * fx).coerceIn(0.04f, 3.2f)
            val ratio = (nextScale / st.scale.coerceAtLeast(0.04f))
            st.copy(
                scale = nextScale,
                widthRatio = (st.widthRatio * ratio).coerceIn(0.04f, 3.5f),
                heightRatio = (st.heightRatio * ratio).coerceIn(0.04f, 3.5f)
            )
        } else {
            val nextW = (st.widthRatio * fx).coerceIn(0.04f, 3.5f)
            val nextH = (st.heightRatio * fy).coerceIn(0.04f, 3.5f)
            st.copy(
                widthRatio = nextW,
                heightRatio = nextH,
                scale = max(nextW, nextH)
            )
        }
    }

    fun wrapDegrees(deg: Float): Float {
        var r = deg % 360f
        if (r > 180f) r -= 360f
        if (r < -180f) r += 360f
        return r
    }
}
