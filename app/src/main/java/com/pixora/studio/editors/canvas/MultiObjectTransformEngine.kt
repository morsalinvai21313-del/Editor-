package com.pixora.studio.editors.canvas

import com.pixora.studio.models.EditorSnapshot
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

object MultiObjectTransformEngine {

    private const val FREE_MIN = -1.5f
    private const val FREE_MAX = 2.5f

    fun expandToLeafOverlayIds(snapshot: EditorSnapshot, selectedIds: Set<String>): Set<String> {
        val result = linkedSetOf<String>()
        selectedIds.forEach { id ->
            if (snapshot.findGroup(id) != null) {
                result.addAll(snapshot.getGroupChildIds(id))
            } else if (snapshot.hasOverlayOrGroupId(id)) {
                result.add(id)
            }
        }
        return result
    }

    fun resolveTopLevelUnits(snapshot: EditorSnapshot, selectedIds: Set<String>): List<String> {
        val cleaned = selectedIds.filter { snapshot.hasOverlayOrGroupId(it) }.distinct()
        if (cleaned.isEmpty()) return emptyList()
        val groupDescendantsCache = cleaned.filter { snapshot.findGroup(it) != null }
            .associateWith { snapshot.getGroupChildIds(it).toSet() + collectDescendantGroupIds(snapshot, it) }
        return cleaned.filter { candidate ->
            groupDescendantsCache.none { (gid, desc) -> gid != candidate && candidate in desc }
        }
    }

    fun collectDescendantGroupIds(snapshot: EditorSnapshot, groupId: String): Set<String> {
        val result = linkedSetOf<String>()
        val visited = hashSetOf(groupId)
        val queue = ArrayDeque<String>()
        snapshot.getGroupDirectChildGroupIds(groupId).forEach { queue.addLast(it) }
        while (queue.isNotEmpty()) {
            val gid = queue.removeFirst()
            if (visited.add(gid)) {
                result.add(gid)
                snapshot.getGroupDirectChildGroupIds(gid).forEach { queue.addLast(it) }
            }
        }
        return result
    }

    fun getSelectionTransformInfo(
        snapshot: EditorSnapshot,
        selectedIds: Set<String>,
        canvasWidth: Int = 1080,
        canvasHeight: Int = 1080
    ): ObjectTransformInfo? {
        val leaves = expandToLeafOverlayIds(snapshot, selectedIds)
        if (leaves.isEmpty()) return null
        if (leaves.size == 1 && selectedIds.size == 1) {
            return ObjectTransformManager.getTransformInfo(snapshot, selectedIds.first(), canvasWidth, canvasHeight)
        }
        val cw = canvasWidth.coerceAtLeast(1)
        val ch = canvasHeight.coerceAtLeast(1)
        val bounds = SmartSnappingEngine.computeSelectionBoundsNorm(snapshot, leaves, cw, ch) ?: return null
        val shortSide = min(cw, ch).toFloat()
        val widthRatio = ((bounds.width * cw) / shortSide).coerceIn(0.04f, 4.0f)
        val heightRatio = ((bounds.height * ch) / shortSide).coerceIn(0.04f, 4.0f)
        val moveBlocked = leaves.all { snapshot.getOverlayLockMode(it).blocksMove() }
        val transformBlocked = leaves.all { snapshot.getOverlayLockMode(it).blocksTransform() }
        return ObjectTransformInfo(
            targetId = selectedIds.joinToString(","),
            isGroup = true,
            x = bounds.centerX.coerceIn(FREE_MIN, FREE_MAX),
            y = bounds.centerY.coerceIn(FREE_MIN, FREE_MAX),
            widthRatio = widthRatio,
            heightRatio = heightRatio,
            scale = 1f,
            rotationDegrees = 0f,
            aspectLocked = true,
            moveBlocked = moveBlocked,
            transformBlocked = transformBlocked
        )
    }

    fun moveSelectionByDelta(
        snapshot: EditorSnapshot,
        selectedIds: Set<String>,
        rawDx: Float,
        rawDy: Float,
        canvasWidth: Int = 1080,
        canvasHeight: Int = 1080
    ): EditorSnapshot {
        val leaves = expandToLeafOverlayIds(snapshot, selectedIds)
            .filter { !snapshot.getOverlayLockMode(it).blocksMove() }
            .toSet()
        if (leaves.isEmpty()) return snapshot

        var dx = rawDx
        var dy = rawDy
        if (snapshot.constrainToCanvas) {
            val bounds = SmartSnappingEngine.computeSelectionBoundsNorm(snapshot, leaves, canvasWidth, canvasHeight)
            if (bounds != null) {
                val minDx = min(0f, -bounds.left)
                val maxDx = max(0f, 1f - bounds.right)
                val minDy = min(0f, -bounds.top)
                val maxDy = max(0f, 1f - bounds.bottom)
                dx = dx.coerceIn(minDx, maxDx)
                dy = dy.coerceIn(minDy, maxDy)
            }
        }
        if (kotlin.math.abs(dx) < 1e-6f && kotlin.math.abs(dy) < 1e-6f) return snapshot
        return shiftLeaves(snapshot, leaves, dx, dy)
    }

    fun moveSelectionToCenter(
        snapshot: EditorSnapshot,
        selectedIds: Set<String>,
        targetCenterX: Float,
        targetCenterY: Float,
        canvasWidth: Int = 1080,
        canvasHeight: Int = 1080
    ): EditorSnapshot {
        val info = getSelectionTransformInfo(snapshot, selectedIds, canvasWidth, canvasHeight) ?: return snapshot
        return moveSelectionByDelta(
            snapshot = snapshot,
            selectedIds = selectedIds,
            rawDx = targetCenterX - info.x,
            rawDy = targetCenterY - info.y,
            canvasWidth = canvasWidth,
            canvasHeight = canvasHeight
        )
    }

    fun resizeSelectionAroundPivot(
        snapshot: EditorSnapshot,
        selectedIds: Set<String>,
        factorX: Float,
        factorY: Float,
        pivotX: Float? = null,
        pivotY: Float? = null,
        canvasWidth: Int = 1080,
        canvasHeight: Int = 1080
    ): EditorSnapshot {
        val leaves = expandToLeafOverlayIds(snapshot, selectedIds)
            .filter { !snapshot.getOverlayLockMode(it).blocksTransform() }
            .toSet()
        if (leaves.isEmpty()) return snapshot

        val bounds = SmartSnappingEngine.computeSelectionBoundsNorm(snapshot, leaves, canvasWidth, canvasHeight)
            ?: return snapshot
        val px = pivotX ?: bounds.centerX
        val py = pivotY ?: bounds.centerY
        val fx = factorX.coerceIn(0.15f, 4.0f)
        val fy = factorY.coerceIn(0.15f, 4.0f)
        val avgFactor = ((fx + fy) * 0.5f).coerceIn(0.15f, 4.0f)
        val affectedGroupIds = (selectedIds.filter { snapshot.findGroup(it) != null } +
            selectedIds.flatMap { collectDescendantGroupIds(snapshot, it) }).toSet()

        val updated = snapshot.copy(
            groups = snapshot.groups.map { g ->
                if (g.id in affectedGroupIds && !snapshot.getOverlayLockMode(g.id).blocksTransform()) {
                    g.copy(scale = (g.scale * avgFactor).coerceIn(0.25f, 4.0f))
                } else g
            },
            textLayers = snapshot.textLayers.map { t ->
                if (t.id in leaves) {
                    val nx = (px + (t.x - px) * fx).coerceIn(FREE_MIN, FREE_MAX)
                    val ny = (py + (t.y - py) * fy).coerceIn(FREE_MIN, FREE_MAX)
                    ObjectTransformManager.scaleLayerText(t, fx, fy, t.aspectLocked).copy(x = nx, y = ny)
                } else t
            },
            shapeLayers = snapshot.shapeLayers.map { s ->
                if (s.id in leaves) {
                    val nx = (px + (s.x - px) * fx).coerceIn(FREE_MIN, FREE_MAX)
                    val ny = (py + (s.y - py) * fy).coerceIn(FREE_MIN, FREE_MAX)
                    s.copy(
                        x = nx,
                        y = ny,
                        widthRatio = (s.widthRatio * fx).coerceIn(0.02f, 3.5f),
                        heightRatio = (s.heightRatio * fy).coerceIn(0.02f, 3.5f)
                    )
                } else s
            },
            stickerLayers = snapshot.stickerLayers.map { st ->
                if (st.id in leaves) {
                    val nx = (px + (st.x - px) * fx).coerceIn(FREE_MIN, FREE_MAX)
                    val ny = (py + (st.y - py) * fy).coerceIn(FREE_MIN, FREE_MAX)
                    ObjectTransformManager.scaleLayerSticker(st, fx, fy, st.aspectLocked).copy(x = nx, y = ny)
                } else st
            },
            imageOverlays = snapshot.imageOverlays.map { im ->
                if (im.id in leaves) {
                    val nx = (px + (im.x - px) * fx).coerceIn(FREE_MIN, FREE_MAX)
                    val ny = (py + (im.y - py) * fy).coerceIn(FREE_MIN, FREE_MAX)
                    im.copy(
                        x = nx,
                        y = ny,
                        widthRatio = (im.widthRatio * fx).coerceIn(0.03f, 4.0f),
                        heightRatio = (im.heightRatio * fy).coerceIn(0.03f, 4.0f)
                    )
                } else im
            },
            mergedLayers = snapshot.mergedLayers.map { mg ->
                if (mg.id in leaves) {
                    val nx = (px + (mg.x - px) * fx).coerceIn(FREE_MIN, FREE_MAX)
                    val ny = (py + (mg.y - py) * fy).coerceIn(FREE_MIN, FREE_MAX)
                    mg.copy(
                        x = nx,
                        y = ny,
                        widthRatio = (mg.widthRatio * fx).coerceIn(0.01f, 4.0f),
                        heightRatio = (mg.heightRatio * fy).coerceIn(0.01f, 4.0f)
                    )
                } else mg
            }
        )
        return if (!snapshot.constrainToCanvas) updated else clampLeavesTogether(updated, leaves, canvasWidth, canvasHeight)
    }

    fun rotateSelectionAroundPivot(
        snapshot: EditorSnapshot,
        selectedIds: Set<String>,
        deltaDegrees: Float,
        pivotX: Float? = null,
        pivotY: Float? = null,
        canvasWidth: Int = 1080,
        canvasHeight: Int = 1080
    ): EditorSnapshot {
        val leaves = expandToLeafOverlayIds(snapshot, selectedIds)
            .filter { !snapshot.getOverlayLockMode(it).blocksTransform() }
            .toSet()
        if (leaves.isEmpty()) return snapshot

        val cw = canvasWidth.coerceAtLeast(1)
        val ch = canvasHeight.coerceAtLeast(1)
        val bounds = SmartSnappingEngine.computeSelectionBoundsNorm(snapshot, leaves, cw, ch)
            ?: return snapshot
        val px = pivotX ?: bounds.centerX
        val py = pivotY ?: bounds.centerY
        val rad = deltaDegrees * (PI / 180.0)
        val c = cos(rad).toFloat()
        val s = sin(rad).toFloat()

        fun rotatePt(x: Float, y: Float): Pair<Float, Float> {
            val dx = (x - px) * cw
            val dy = (y - py) * ch
            val rx = dx * c - dy * s
            val ry = dx * s + dy * c
            val nx = (px + rx / cw).coerceIn(FREE_MIN, FREE_MAX)
            val ny = (py + ry / ch).coerceIn(FREE_MIN, FREE_MAX)
            return nx to ny
        }

        val affectedGroupIds = (selectedIds.filter { snapshot.findGroup(it) != null } +
            selectedIds.flatMap { collectDescendantGroupIds(snapshot, it) }).toSet()

        val updated = snapshot.copy(
            groups = snapshot.groups.map { g ->
                if (g.id in affectedGroupIds && !snapshot.getOverlayLockMode(g.id).blocksTransform()) {
                    g.copy(rotationDegrees = ObjectTransformManager.wrapDegrees(g.rotationDegrees + deltaDegrees))
                } else g
            },
            textLayers = snapshot.textLayers.map { t ->
                if (t.id in leaves) {
                    val (nx, ny) = rotatePt(t.x, t.y)
                    t.copy(x = nx, y = ny, rotationDegrees = ObjectTransformManager.wrapDegrees(t.rotationDegrees + deltaDegrees))
                } else t
            },
            shapeLayers = snapshot.shapeLayers.map { sh ->
                if (sh.id in leaves) {
                    val (nx, ny) = rotatePt(sh.x, sh.y)
                    sh.copy(x = nx, y = ny, rotationDegrees = ObjectTransformManager.wrapDegrees(sh.rotationDegrees + deltaDegrees))
                } else sh
            },
            stickerLayers = snapshot.stickerLayers.map { st ->
                if (st.id in leaves) {
                    val (nx, ny) = rotatePt(st.x, st.y)
                    st.copy(x = nx, y = ny, rotationDegrees = ObjectTransformManager.wrapDegrees(st.rotationDegrees + deltaDegrees))
                } else st
            },
            imageOverlays = snapshot.imageOverlays.map { im ->
                if (im.id in leaves) {
                    val (nx, ny) = rotatePt(im.x, im.y)
                    im.copy(x = nx, y = ny, rotationDegrees = ObjectTransformManager.wrapDegrees(im.rotationDegrees + deltaDegrees))
                } else im
            },
            mergedLayers = snapshot.mergedLayers.map { mg ->
                if (mg.id in leaves) {
                    val (nx, ny) = rotatePt(mg.x, mg.y)
                    mg.copy(x = nx, y = ny, rotationDegrees = ObjectTransformManager.wrapDegrees(mg.rotationDegrees + deltaDegrees))
                } else mg
            }
        )
        return if (!snapshot.constrainToCanvas) updated else clampLeavesTogether(updated, leaves, cw, ch)
    }

    fun flipSelection(
        snapshot: EditorSnapshot,
        selectedIds: Set<String>,
        horizontal: Boolean,
        vertical: Boolean,
        canvasWidth: Int = 1080,
        canvasHeight: Int = 1080
    ): EditorSnapshot {
        if (!horizontal && !vertical) return snapshot
        val leaves = expandToLeafOverlayIds(snapshot, selectedIds)
            .filter { !snapshot.getOverlayLockMode(it).blocksTransform() }
            .toSet()
        if (leaves.isEmpty()) return snapshot

        val bounds = if (leaves.size > 1) {
            SmartSnappingEngine.computeSelectionBoundsNorm(snapshot, leaves, canvasWidth, canvasHeight)
        } else null
        val px = bounds?.centerX ?: 0f
        val py = bounds?.centerY ?: 0f
        val mirrorAcrossSingleAxis = horizontal xor vertical

        fun mirrorPos(x: Float, y: Float): Pair<Float, Float> {
            if (bounds == null) return x to y
            val nx = if (horizontal) (2f * px - x).coerceIn(FREE_MIN, FREE_MAX) else x
            val ny = if (vertical) (2f * py - y).coerceIn(FREE_MIN, FREE_MAX) else y
            return nx to ny
        }

        fun mirroredRot(r: Float): Float = if (bounds != null && mirrorAcrossSingleAxis) {
            ObjectTransformManager.wrapDegrees(-r)
        } else r

        return snapshot.copy(
            textLayers = snapshot.textLayers.map { t ->
                if (t.id in leaves) {
                    val (nx, ny) = mirrorPos(t.x, t.y)
                    t.copy(
                        x = nx,
                        y = ny,
                        rotationDegrees = mirroredRot(t.rotationDegrees),
                        flipHorizontal = if (horizontal) !t.flipHorizontal else t.flipHorizontal,
                        flipVertical = if (vertical) !t.flipVertical else t.flipVertical
                    )
                } else t
            },
            shapeLayers = snapshot.shapeLayers.map { s ->
                if (s.id in leaves) {
                    val (nx, ny) = mirrorPos(s.x, s.y)
                    s.copy(
                        x = nx,
                        y = ny,
                        rotationDegrees = mirroredRot(s.rotationDegrees),
                        flipHorizontal = if (horizontal) !s.flipHorizontal else s.flipHorizontal,
                        flipVertical = if (vertical) !s.flipVertical else s.flipVertical
                    )
                } else s
            },
            stickerLayers = snapshot.stickerLayers.map { st ->
                if (st.id in leaves) {
                    val (nx, ny) = mirrorPos(st.x, st.y)
                    st.copy(
                        x = nx,
                        y = ny,
                        rotationDegrees = mirroredRot(st.rotationDegrees),
                        flipHorizontal = if (horizontal) !st.flipHorizontal else st.flipHorizontal,
                        flipVertical = if (vertical) !st.flipVertical else st.flipVertical
                    )
                } else st
            },
            imageOverlays = snapshot.imageOverlays.map { im ->
                if (im.id in leaves) {
                    val (nx, ny) = mirrorPos(im.x, im.y)
                    im.copy(
                        x = nx,
                        y = ny,
                        rotationDegrees = mirroredRot(im.rotationDegrees),
                        flipHorizontal = if (horizontal) !im.flipHorizontal else im.flipHorizontal,
                        flipVertical = if (vertical) !im.flipVertical else im.flipVertical
                    )
                } else im
            },
            mergedLayers = snapshot.mergedLayers.map { mg ->
                if (mg.id in leaves) {
                    val (nx, ny) = mirrorPos(mg.x, mg.y)
                    mg.copy(
                        x = nx,
                        y = ny,
                        rotationDegrees = mirroredRot(mg.rotationDegrees),
                        flipHorizontal = if (horizontal) !mg.flipHorizontal else mg.flipHorizontal,
                        flipVertical = if (vertical) !mg.flipVertical else mg.flipVertical
                    )
                } else mg
            }
        )
    }

    fun resetTransform(
        snapshot: EditorSnapshot,
        selectedIds: Set<String>
    ): EditorSnapshot {
        val leaves = expandToLeafOverlayIds(snapshot, selectedIds)
            .filter { !snapshot.getOverlayLockMode(it).blocksTransform() }
            .toSet()
        val groupIds = selectedIds.filter { snapshot.findGroup(it) != null }.toSet() +
            selectedIds.flatMap { collectDescendantGroupIds(snapshot, it) }
        if (leaves.isEmpty() && groupIds.isEmpty()) return snapshot

        return snapshot.copy(
            groups = snapshot.groups.map { g ->
                if (g.id in groupIds) g.copy(scale = 1f, rotationDegrees = 0f) else g
            },
            textLayers = snapshot.textLayers.map { t ->
                if (t.id in leaves) {
                    t.copy(
                        x = if (leaves.size == 1) 0.5f else t.x,
                        y = if (leaves.size == 1) 0.5f else t.y,
                        scale = 1f,
                        rotationDegrees = 0f,
                        flipHorizontal = false,
                        flipVertical = false,
                        curve = t.curve.copy(scaleX = 1f, scaleY = 1f)
                    )
                } else t
            },
            shapeLayers = snapshot.shapeLayers.map { s ->
                if (s.id in leaves) {
                    s.copy(
                        x = if (leaves.size == 1) 0.5f else s.x,
                        y = if (leaves.size == 1) 0.5f else s.y,
                        widthRatio = s.type.defaultWidthRatio,
                        heightRatio = s.type.defaultHeightRatio,
                        rotationDegrees = 0f,
                        flipHorizontal = false,
                        flipVertical = false
                    )
                } else s
            },
            stickerLayers = snapshot.stickerLayers.map { st ->
                if (st.id in leaves) {
                    st.copy(
                        x = if (leaves.size == 1) 0.5f else st.x,
                        y = if (leaves.size == 1) 0.5f else st.y,
                        scale = 0.22f,
                        widthRatio = 0.22f,
                        heightRatio = 0.22f,
                        rotationDegrees = 0f,
                        flipHorizontal = false,
                        flipVertical = false
                    )
                } else st
            },
            imageOverlays = snapshot.imageOverlays.map { im ->
                if (im.id in leaves) {
                    val ratio = (im.heightRatio / im.widthRatio.coerceAtLeast(0.05f)).coerceIn(0.2f, 5f)
                    im.copy(
                        x = if (leaves.size == 1) 0.5f else im.x,
                        y = if (leaves.size == 1) 0.5f else im.y,
                        widthRatio = 0.42f,
                        heightRatio = (0.42f * ratio).coerceIn(0.08f, 1.5f),
                        rotationDegrees = 0f,
                        flipHorizontal = false,
                        flipVertical = false
                    )
                } else im
            },
            mergedLayers = snapshot.mergedLayers.map { mg ->
                if (mg.id in leaves) {
                    val ratio = (mg.heightRatio / mg.widthRatio.coerceAtLeast(0.05f)).coerceIn(0.2f, 5f)
                    mg.copy(
                        x = if (leaves.size == 1) 0.5f else mg.x,
                        y = if (leaves.size == 1) 0.5f else mg.y,
                        widthRatio = 0.5f,
                        heightRatio = (0.5f * ratio).coerceIn(0.08f, 1.5f),
                        rotationDegrees = 0f,
                        flipHorizontal = false,
                        flipVertical = false
                    )
                } else mg
            }
        )
    }

    private fun shiftLeaves(
        snapshot: EditorSnapshot,
        leaves: Set<String>,
        dx: Float,
        dy: Float
    ): EditorSnapshot = snapshot.copy(
        textLayers = snapshot.textLayers.map {
            if (it.id in leaves) it.copy(x = (it.x + dx).coerceIn(FREE_MIN, FREE_MAX), y = (it.y + dy).coerceIn(FREE_MIN, FREE_MAX)) else it
        },
        shapeLayers = snapshot.shapeLayers.map {
            if (it.id in leaves) it.copy(x = (it.x + dx).coerceIn(FREE_MIN, FREE_MAX), y = (it.y + dy).coerceIn(FREE_MIN, FREE_MAX)) else it
        },
        stickerLayers = snapshot.stickerLayers.map {
            if (it.id in leaves) it.copy(x = (it.x + dx).coerceIn(FREE_MIN, FREE_MAX), y = (it.y + dy).coerceIn(FREE_MIN, FREE_MAX)) else it
        },
        imageOverlays = snapshot.imageOverlays.map {
            if (it.id in leaves) it.copy(x = (it.x + dx).coerceIn(FREE_MIN, FREE_MAX), y = (it.y + dy).coerceIn(FREE_MIN, FREE_MAX)) else it
        },
        mergedLayers = snapshot.mergedLayers.map {
            if (it.id in leaves) it.copy(x = (it.x + dx).coerceIn(FREE_MIN, FREE_MAX), y = (it.y + dy).coerceIn(FREE_MIN, FREE_MAX)) else it
        }
    )

    private fun clampLeavesTogether(
        snapshot: EditorSnapshot,
        leaves: Set<String>,
        canvasWidth: Int,
        canvasHeight: Int
    ): EditorSnapshot {
        val bounds = SmartSnappingEngine.computeSelectionBoundsNorm(snapshot, leaves, canvasWidth, canvasHeight)
            ?: return snapshot
        var dx = 0f
        var dy = 0f
        if (bounds.left < 0f) dx = -bounds.left
        else if (bounds.right > 1f) dx = 1f - bounds.right
        if (bounds.top < 0f) dy = -bounds.top
        else if (bounds.bottom > 1f) dy = 1f - bounds.bottom
        return if (kotlin.math.abs(dx) > 1e-4f || kotlin.math.abs(dy) > 1e-4f) {
            shiftLeaves(snapshot, leaves, dx, dy)
        } else snapshot
    }
}
