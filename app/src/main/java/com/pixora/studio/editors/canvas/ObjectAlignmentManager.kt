package com.pixora.studio.editors.canvas

import com.pixora.studio.models.EditorSnapshot
import kotlin.math.abs

enum class ObjectAlignmentAction {
    CENTER_HORIZONTAL,
    CENTER_VERTICAL,
    CENTER_CANVAS,
    ALIGN_LEFT,
    ALIGN_RIGHT,
    ALIGN_TOP,
    ALIGN_BOTTOM,
    DISTRIBUTE_HORIZONTAL,
    DISTRIBUTE_VERTICAL,
    EQUAL_SPACE_HORIZONTAL,
    EQUAL_SPACE_VERTICAL
}

data class SnapResult(
    val x: Float,
    val y: Float,
    val verticalGuideNormX: Float? = null,
    val horizontalGuideNormY: Float? = null
)

object ObjectAlignmentManager {

    private const val EDGE_MARGIN = 0.08f

    fun alignObject(
        snapshot: EditorSnapshot,
        targetId: String,
        action: ObjectAlignmentAction,
        canvasWidth: Int = 1080,
        canvasHeight: Int = 1080
    ): EditorSnapshot {
        val info = ObjectTransformManager.getTransformInfo(snapshot, targetId, canvasWidth, canvasHeight)
            ?: return snapshot
        if (info.moveBlocked) return snapshot

        val (rotHalfW, rotHalfH) = CanvasCoordinateMapper.computeRotatedAabbHalfNorm(
            widthRatio = info.widthRatio,
            heightRatio = info.heightRatio,
            rotationDegrees = if (info.isGroup) 0f else info.rotationDegrees,
            canvasWidth = canvasWidth,
            canvasHeight = canvasHeight
        )
        val halfW = rotHalfW.coerceIn(0.02f, 0.49f)
        val halfH = rotHalfH.coerceIn(0.02f, 0.49f)

        val nextX = when (action) {
            ObjectAlignmentAction.CENTER_HORIZONTAL,
            ObjectAlignmentAction.CENTER_CANVAS -> 0.5f
            ObjectAlignmentAction.ALIGN_LEFT -> (halfW + 0.02f).coerceIn(0.02f, 0.90f)
            ObjectAlignmentAction.ALIGN_RIGHT -> (1f - halfW - 0.02f).coerceIn(0.10f, 0.98f)
            else -> info.x
        }

        val nextY = when (action) {
            ObjectAlignmentAction.CENTER_VERTICAL,
            ObjectAlignmentAction.CENTER_CANVAS -> 0.5f
            ObjectAlignmentAction.ALIGN_TOP -> (halfH + 0.02f).coerceIn(0.02f, 0.90f)
            ObjectAlignmentAction.ALIGN_BOTTOM -> (1f - halfH - 0.02f).coerceIn(0.10f, 0.98f)
            else -> info.y
        }

        return ObjectTransformManager.moveObject(
            snapshot = snapshot,
            targetId = targetId,
            newX = nextX,
            newY = nextY,
            canvasWidth = canvasWidth,
            canvasHeight = canvasHeight
        )
    }

    fun alignOrDistributeSelection(
        snapshot: EditorSnapshot,
        selectedIds: Set<String>,
        action: ObjectAlignmentAction,
        canvasWidth: Int = 1080,
        canvasHeight: Int = 1080
    ): EditorSnapshot {
        val units = MultiObjectTransformEngine.resolveTopLevelUnits(snapshot, selectedIds)
        if (units.isEmpty()) return snapshot

        if (units.size == 1) {
            return when (action) {
                ObjectAlignmentAction.DISTRIBUTE_HORIZONTAL,
                ObjectAlignmentAction.DISTRIBUTE_VERTICAL,
                ObjectAlignmentAction.EQUAL_SPACE_HORIZONTAL,
                ObjectAlignmentAction.EQUAL_SPACE_VERTICAL -> snapshot
                else -> alignObject(snapshot, units.first(), action, canvasWidth, canvasHeight)
            }
        }

        val cw = canvasWidth.coerceAtLeast(1)
        val ch = canvasHeight.coerceAtLeast(1)

        data class UnitBox(
            val id: String,
            val bounds: NormBounds,
            val moveBlocked: Boolean
        )

        val boxes = units.mapNotNull { id ->
            val b = SmartSnappingEngine.computeObjectBoundsNorm(snapshot, id, cw, ch) ?: return@mapNotNull null
            UnitBox(id = id, bounds = b, moveBlocked = snapshot.getOverlayLockMode(id).blocksMove())
        }
        if (boxes.size < 2) return snapshot

        val selLeft = boxes.minOf { it.bounds.left }
        val selRight = boxes.maxOf { it.bounds.right }
        val selTop = boxes.minOf { it.bounds.top }
        val selBottom = boxes.maxOf { it.bounds.bottom }
        val selCenterX = (selLeft + selRight) * 0.5f
        val selCenterY = (selTop + selBottom) * 0.5f

        var updated = snapshot

        when (action) {
            ObjectAlignmentAction.ALIGN_LEFT -> {
                boxes.forEach { u ->
                    if (!u.moveBlocked) {
                        val targetCx = selLeft + u.bounds.halfW
                        updated = ObjectTransformManager.moveObject(updated, u.id, targetCx, u.bounds.centerY, cw, ch)
                    }
                }
            }
            ObjectAlignmentAction.CENTER_HORIZONTAL -> {
                boxes.forEach { u ->
                    if (!u.moveBlocked) {
                        updated = ObjectTransformManager.moveObject(updated, u.id, selCenterX, u.bounds.centerY, cw, ch)
                    }
                }
            }
            ObjectAlignmentAction.ALIGN_RIGHT -> {
                boxes.forEach { u ->
                    if (!u.moveBlocked) {
                        val targetCx = selRight - u.bounds.halfW
                        updated = ObjectTransformManager.moveObject(updated, u.id, targetCx, u.bounds.centerY, cw, ch)
                    }
                }
            }
            ObjectAlignmentAction.ALIGN_TOP -> {
                boxes.forEach { u ->
                    if (!u.moveBlocked) {
                        val targetCy = selTop + u.bounds.halfH
                        updated = ObjectTransformManager.moveObject(updated, u.id, u.bounds.centerX, targetCy, cw, ch)
                    }
                }
            }
            ObjectAlignmentAction.CENTER_VERTICAL -> {
                boxes.forEach { u ->
                    if (!u.moveBlocked) {
                        updated = ObjectTransformManager.moveObject(updated, u.id, u.bounds.centerX, selCenterY, cw, ch)
                    }
                }
            }
            ObjectAlignmentAction.ALIGN_BOTTOM -> {
                boxes.forEach { u ->
                    if (!u.moveBlocked) {
                        val targetCy = selBottom - u.bounds.halfH
                        updated = ObjectTransformManager.moveObject(updated, u.id, u.bounds.centerX, targetCy, cw, ch)
                    }
                }
            }
            ObjectAlignmentAction.CENTER_CANVAS -> {
                updated = MultiObjectTransformEngine.moveSelectionToCenter(updated, units.toSet(), 0.5f, 0.5f, cw, ch)
            }
            ObjectAlignmentAction.DISTRIBUTE_HORIZONTAL -> {
                if (boxes.size < 3) return snapshot
                val sorted = boxes.sortedBy { it.bounds.centerX }
                val firstCx = sorted.first().bounds.centerX
                val lastCx = sorted.last().bounds.centerX
                val step = (lastCx - firstCx) / (sorted.size - 1).toFloat()
                sorted.forEachIndexed { idx, u ->
                    if (idx > 0 && idx < sorted.size - 1 && !u.moveBlocked) {
                        val targetCx = firstCx + step * idx
                        updated = ObjectTransformManager.moveObject(updated, u.id, targetCx, u.bounds.centerY, cw, ch)
                    }
                }
            }
            ObjectAlignmentAction.DISTRIBUTE_VERTICAL -> {
                if (boxes.size < 3) return snapshot
                val sorted = boxes.sortedBy { it.bounds.centerY }
                val firstCy = sorted.first().bounds.centerY
                val lastCy = sorted.last().bounds.centerY
                val step = (lastCy - firstCy) / (sorted.size - 1).toFloat()
                sorted.forEachIndexed { idx, u ->
                    if (idx > 0 && idx < sorted.size - 1 && !u.moveBlocked) {
                        val targetCy = firstCy + step * idx
                        updated = ObjectTransformManager.moveObject(updated, u.id, u.bounds.centerX, targetCy, cw, ch)
                    }
                }
            }
            ObjectAlignmentAction.EQUAL_SPACE_HORIZONTAL -> {
                if (boxes.size < 3) return snapshot
                val sorted = boxes.sortedBy { it.bounds.left }
                val totalSpan = sorted.last().bounds.right - sorted.first().bounds.left
                val sumWidths = sorted.sumOf { it.bounds.width.toDouble() }.toFloat()
                val gap = (totalSpan - sumWidths) / (sorted.size - 1).toFloat()
                var cursorRight = sorted.first().bounds.right
                for (idx in 1 until sorted.size - 1) {
                    val u = sorted[idx]
                    val targetLeft = cursorRight + gap
                    val targetCx = targetLeft + u.bounds.halfW
                    if (!u.moveBlocked) {
                        updated = ObjectTransformManager.moveObject(updated, u.id, targetCx, u.bounds.centerY, cw, ch)
                    }
                    cursorRight = targetLeft + u.bounds.width
                }
            }
            ObjectAlignmentAction.EQUAL_SPACE_VERTICAL -> {
                if (boxes.size < 3) return snapshot
                val sorted = boxes.sortedBy { it.bounds.top }
                val totalSpan = sorted.last().bounds.bottom - sorted.first().bounds.top
                val sumHeights = sorted.sumOf { it.bounds.height.toDouble() }.toFloat()
                val gap = (totalSpan - sumHeights) / (sorted.size - 1).toFloat()
                var cursorBottom = sorted.first().bounds.bottom
                for (idx in 1 until sorted.size - 1) {
                    val u = sorted[idx]
                    val targetTop = cursorBottom + gap
                    val targetCy = targetTop + u.bounds.halfH
                    if (!u.moveBlocked) {
                        updated = ObjectTransformManager.moveObject(updated, u.id, u.bounds.centerX, targetCy, cw, ch)
                    }
                    cursorBottom = targetTop + u.bounds.height
                }
            }
        }
        return updated
    }

    fun snapPosition(
        snapshot: EditorSnapshot,
        movingId: String,
        rawX: Float,
        rawY: Float,
        threshold: Float = 0.022f,
        canvasWidth: Int = 1080,
        canvasHeight: Int = 1080
    ): SnapResult {
        val (clampedX, clampedY) = ObjectTransformManager.clampPositionForCanvas(
            snapshot = snapshot,
            targetId = movingId,
            rawX = rawX,
            rawY = rawY,
            canvasWidth = canvasWidth,
            canvasHeight = canvasHeight
        )
        if (!snapshot.snappingEnabled || !snapshot.snapSettings.snapEnabled) {
            return SnapResult(clampedX, clampedY)
        }

        val movingBounds = SmartSnappingEngine.computeObjectBoundsNorm(snapshot, movingId, canvasWidth, canvasHeight)
        val halfW = movingBounds?.halfW ?: 0.05f
        val halfH = movingBounds?.halfH ?: 0.05f
        val excluded = if (snapshot.findGroup(movingId) != null) {
            snapshot.getGroupChildIds(movingId).toSet()
        } else {
            setOf(movingId)
        }

        val res = SmartSnappingEngine.snapBounds(
            snapshot = snapshot,
            movingHalfW = halfW,
            movingHalfH = halfH,
            rawCenterX = clampedX,
            rawCenterY = clampedY,
            excludedLeafIds = excluded,
            canvasWidth = canvasWidth,
            canvasHeight = canvasHeight,
            overrideThresholdNorm = threshold
        )

        val (finalX, finalY) = ObjectTransformManager.clampPositionForCanvas(
            snapshot = snapshot,
            targetId = movingId,
            rawX = res.x,
            rawY = res.y,
            canvasWidth = canvasWidth,
            canvasHeight = canvasHeight
        )
        var vGuide = res.guideLines.firstOrNull { it.orientation == com.pixora.studio.models.GuideOrientation.VERTICAL }?.normPosition
        var hGuide = res.guideLines.firstOrNull { it.orientation == com.pixora.studio.models.GuideOrientation.HORIZONTAL }?.normPosition
        if (abs(finalX - res.x) > 0.001f) vGuide = null
        if (abs(finalY - res.y) > 0.001f) hGuide = null

        return SnapResult(
            x = finalX,
            y = finalY,
            verticalGuideNormX = vGuide,
            horizontalGuideNormY = hGuide
        )
    }
}
