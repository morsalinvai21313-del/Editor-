package com.example.engine

import com.example.model.EditorSnapshot
import kotlin.math.abs

enum class ObjectAlignmentAction {
    CENTER_HORIZONTAL,
    CENTER_VERTICAL,
    CENTER_CANVAS,
    ALIGN_LEFT,
    ALIGN_RIGHT,
    ALIGN_TOP,
    ALIGN_BOTTOM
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
            rotationDegrees = info.rotationDegrees,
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
        if (!snapshot.snappingEnabled) {
            return SnapResult(clampedX, clampedY)
        }

        val xCandidates = mutableListOf(0.5f, EDGE_MARGIN, 1f - EDGE_MARGIN)
        val yCandidates = mutableListOf(0.5f, EDGE_MARGIN, 1f - EDGE_MARGIN)

        val movingGroupChildren = snapshot.findGroup(movingId)?.let {
            snapshot.getGroupChildIds(it.id).toSet()
        } ?: emptySet()

        snapshot.textLayers.forEach {
            if (it.id != movingId && it.id !in movingGroupChildren && it.isVisible) {
                xCandidates.add(it.x)
                yCandidates.add(it.y)
            }
        }
        snapshot.shapeLayers.forEach {
            if (it.id != movingId && it.id !in movingGroupChildren && it.isVisible) {
                xCandidates.add(it.x)
                yCandidates.add(it.y)
            }
        }
        snapshot.stickerLayers.forEach {
            if (it.id != movingId && it.id !in movingGroupChildren && it.isVisible) {
                xCandidates.add(it.x)
                yCandidates.add(it.y)
            }
        }
        snapshot.imageOverlays.forEach {
            if (it.id != movingId && it.id !in movingGroupChildren && it.isVisible) {
                xCandidates.add(it.x)
                yCandidates.add(it.y)
            }
        }
        snapshot.mergedLayers.forEach {
            if (it.id != movingId && it.id !in movingGroupChildren && it.isVisible) {
                xCandidates.add(it.x)
                yCandidates.add(it.y)
            }
        }

        var snappedX = clampedX
        var vGuide: Float? = null
        var bestDx = threshold
        xCandidates.forEach { target ->
            val d = abs(clampedX - target)
            if (d < bestDx) {
                bestDx = d
                snappedX = target
                vGuide = target
            }
        }

        var snappedY = clampedY
        var hGuide: Float? = null
        var bestDy = threshold
        yCandidates.forEach { target ->
            val d = abs(clampedY - target)
            if (d < bestDy) {
                bestDy = d
                snappedY = target
                hGuide = target
            }
        }

        val (finalX, finalY) = ObjectTransformManager.clampPositionForCanvas(
            snapshot = snapshot,
            targetId = movingId,
            rawX = snappedX,
            rawY = snappedY,
            canvasWidth = canvasWidth,
            canvasHeight = canvasHeight
        )
        if (abs(finalX - snappedX) > 0.001f) vGuide = null
        if (abs(finalY - snappedY) > 0.001f) hGuide = null

        return SnapResult(
            x = finalX,
            y = finalY,
            verticalGuideNormX = vGuide,
            horizontalGuideNormY = hGuide
        )
    }
}
