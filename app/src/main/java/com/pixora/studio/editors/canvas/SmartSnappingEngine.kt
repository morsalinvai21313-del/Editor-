package com.pixora.studio.editors.canvas

import com.pixora.studio.models.DistanceIndicator
import com.pixora.studio.models.EditorSnapshot
import com.pixora.studio.models.GuideOrientation
import com.pixora.studio.models.SmartGuideKind
import com.pixora.studio.models.SmartGuideLine
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

data class NormBounds(
    val id: String,
    val centerX: Float,
    val centerY: Float,
    val halfW: Float,
    val halfH: Float
) {
    val left: Float get() = centerX - halfW
    val right: Float get() = centerX + halfW
    val top: Float get() = centerY - halfH
    val bottom: Float get() = centerY + halfH
    val width: Float get() = halfW * 2f
    val height: Float get() = halfH * 2f
}

data class SmartSnapResult(
    val x: Float,
    val y: Float,
    val guideLines: List<SmartGuideLine> = emptyList(),
    val distanceBadges: List<DistanceIndicator> = emptyList()
)

object SmartSnappingEngine {

    private const val EDGE_MARGIN = 0.08f

    fun computeObjectBoundsNorm(
        snapshot: EditorSnapshot,
        targetId: String,
        canvasWidth: Int = 1080,
        canvasHeight: Int = 1080
    ): NormBounds? {
        val info = ObjectTransformManager.getTransformInfo(snapshot, targetId, canvasWidth, canvasHeight)
            ?: return null
        val (halfW, halfH) = CanvasCoordinateMapper.computeRotatedAabbHalfNorm(
            widthRatio = info.widthRatio,
            heightRatio = info.heightRatio,
            rotationDegrees = if (info.isGroup) 0f else info.rotationDegrees,
            canvasWidth = canvasWidth,
            canvasHeight = canvasHeight
        )
        return NormBounds(
            id = targetId,
            centerX = info.x,
            centerY = info.y,
            halfW = halfW.coerceAtLeast(0.002f),
            halfH = halfH.coerceAtLeast(0.002f)
        )
    }

    fun computeSelectionBoundsNorm(
        snapshot: EditorSnapshot,
        targetIds: Set<String>,
        canvasWidth: Int = 1080,
        canvasHeight: Int = 1080
    ): NormBounds? {
        if (targetIds.isEmpty()) return null
        var minX = Float.POSITIVE_INFINITY
        var maxX = Float.NEGATIVE_INFINITY
        var minY = Float.POSITIVE_INFINITY
        var maxY = Float.NEGATIVE_INFINITY
        targetIds.forEach { id ->
            val b = computeObjectBoundsNorm(snapshot, id, canvasWidth, canvasHeight) ?: return@forEach
            minX = min(minX, b.left)
            maxX = max(maxX, b.right)
            minY = min(minY, b.top)
            maxY = max(maxY, b.bottom)
        }
        if (!minX.isFinite() || !maxX.isFinite()) return null
        return NormBounds(
            id = targetIds.joinToString(","),
            centerX = (minX + maxX) * 0.5f,
            centerY = (minY + maxY) * 0.5f,
            halfW = ((maxX - minX) * 0.5f).coerceAtLeast(0.002f),
            halfH = ((maxY - minY) * 0.5f).coerceAtLeast(0.002f)
        )
    }

    fun collectVisibleComparisonBounds(
        snapshot: EditorSnapshot,
        excludedLeafIds: Set<String>,
        canvasWidth: Int = 1080,
        canvasHeight: Int = 1080
    ): List<NormBounds> {
        val result = mutableListOf<NormBounds>()
        snapshot.effectiveOverlayOrder().forEach { id ->
            if (id in excludedLeafIds) return@forEach
            if (!snapshot.isOverlayVisibleInHierarchy(id)) return@forEach
            computeObjectBoundsNorm(snapshot, id, canvasWidth, canvasHeight)?.let { result.add(it) }
        }
        return result
    }

    fun snapBounds(
        snapshot: EditorSnapshot,
        movingHalfW: Float,
        movingHalfH: Float,
        rawCenterX: Float,
        rawCenterY: Float,
        excludedLeafIds: Set<String>,
        canvasWidth: Int = 1080,
        canvasHeight: Int = 1080,
        overrideThresholdNorm: Float? = null,
        zoomScale: Float = 1f
    ): SmartSnapResult {
        val snapCfg = snapshot.snapSettings
        val enabled = snapshot.snappingEnabled && snapCfg.snapEnabled
        if (!enabled) {
            return SmartSnapResult(rawCenterX, rawCenterY)
        }

        val cw = canvasWidth.coerceAtLeast(1)
        val ch = canvasHeight.coerceAtLeast(1)
        val baseSide = min(cw, ch).coerceIn(360, 1200).toFloat()
        val effZoom = zoomScale.coerceIn(0.25f, 8.0f)
        val minThresh = if (effZoom > 1.05f) 0.002f else 0.004f
        val thresholdX = overrideThresholdNorm ?: (snapCfg.sensitivityPx / (baseSide * effZoom)).coerceIn(minThresh, 0.06f)
        val thresholdY = overrideThresholdNorm ?: (snapCfg.sensitivityPx / (baseSide * effZoom)).coerceIn(minThresh, 0.06f)

        val others = collectVisibleComparisonBounds(snapshot, excludedLeafIds, cw, ch)

        data class XCandidate(
            val targetCenterX: Float,
            val dist: Float,
            val guide: SmartGuideLine,
            val extraBadges: List<DistanceIndicator> = emptyList(),
            val extraGuides: List<SmartGuideLine> = emptyList()
        )

        data class YCandidate(
            val targetCenterY: Float,
            val dist: Float,
            val guide: SmartGuideLine,
            val extraBadges: List<DistanceIndicator> = emptyList(),
            val extraGuides: List<SmartGuideLine> = emptyList()
        )

        val xCandidates = mutableListOf<XCandidate>()
        val yCandidates = mutableListOf<YCandidate>()

        val rawLeft = rawCenterX - movingHalfW
        val rawRight = rawCenterX + movingHalfW
        val rawTop = rawCenterY - movingHalfH
        val rawBottom = rawCenterY + movingHalfH

        // 1. Canvas center & margins
        if (snapCfg.snapToCanvasCenter) {
            xCandidates.add(
                XCandidate(
                    targetCenterX = 0.5f,
                    dist = abs(rawCenterX - 0.5f),
                    guide = SmartGuideLine(GuideOrientation.VERTICAL, 0.5f, 0f, 1f, SmartGuideKind.CANVAS_CENTER)
                )
            )
            yCandidates.add(
                YCandidate(
                    targetCenterY = 0.5f,
                    dist = abs(rawCenterY - 0.5f),
                    guide = SmartGuideLine(GuideOrientation.HORIZONTAL, 0.5f, 0f, 1f, SmartGuideKind.CANVAS_CENTER)
                )
            )
            listOf(0f, EDGE_MARGIN, 1f - EDGE_MARGIN, 1f).forEach { edgeX ->
                val targetLeftCx = edgeX + movingHalfW
                xCandidates.add(
                    XCandidate(
                        targetCenterX = targetLeftCx,
                        dist = abs(rawLeft - edgeX),
                        guide = SmartGuideLine(GuideOrientation.VERTICAL, edgeX, 0f, 1f, SmartGuideKind.OBJECT_EDGE)
                    )
                )
                val targetRightCx = edgeX - movingHalfW
                xCandidates.add(
                    XCandidate(
                        targetCenterX = targetRightCx,
                        dist = abs(rawRight - edgeX),
                        guide = SmartGuideLine(GuideOrientation.VERTICAL, edgeX, 0f, 1f, SmartGuideKind.OBJECT_EDGE)
                    )
                )
            }
            listOf(0f, EDGE_MARGIN, 1f - EDGE_MARGIN, 1f).forEach { edgeY ->
                val targetTopCy = edgeY + movingHalfH
                yCandidates.add(
                    YCandidate(
                        targetCenterY = targetTopCy,
                        dist = abs(rawTop - edgeY),
                        guide = SmartGuideLine(GuideOrientation.HORIZONTAL, edgeY, 0f, 1f, SmartGuideKind.OBJECT_EDGE)
                    )
                )
                val targetBotCy = edgeY - movingHalfH
                yCandidates.add(
                    YCandidate(
                        targetCenterY = targetBotCy,
                        dist = abs(rawBottom - edgeY),
                        guide = SmartGuideLine(GuideOrientation.HORIZONTAL, edgeY, 0f, 1f, SmartGuideKind.OBJECT_EDGE)
                    )
                )
            }
        }

        // 2. Custom User Guides
        if (snapCfg.snapToGuides && snapshot.rulerSettings.snapToGuides) {
            snapshot.guides.forEach { g ->
                val pos = g.clampedPosition
                if (g.orientation == GuideOrientation.VERTICAL) {
                    xCandidates.add(
                        XCandidate(pos, abs(rawCenterX - pos), SmartGuideLine(GuideOrientation.VERTICAL, pos, 0f, 1f, SmartGuideKind.USER_GUIDE))
                    )
                    xCandidates.add(
                        XCandidate(pos + movingHalfW, abs(rawLeft - pos), SmartGuideLine(GuideOrientation.VERTICAL, pos, 0f, 1f, SmartGuideKind.USER_GUIDE))
                    )
                    xCandidates.add(
                        XCandidate(pos - movingHalfW, abs(rawRight - pos), SmartGuideLine(GuideOrientation.VERTICAL, pos, 0f, 1f, SmartGuideKind.USER_GUIDE))
                    )
                } else {
                    yCandidates.add(
                        YCandidate(pos, abs(rawCenterY - pos), SmartGuideLine(GuideOrientation.HORIZONTAL, pos, 0f, 1f, SmartGuideKind.USER_GUIDE))
                    )
                    yCandidates.add(
                        YCandidate(pos + movingHalfH, abs(rawTop - pos), SmartGuideLine(GuideOrientation.HORIZONTAL, pos, 0f, 1f, SmartGuideKind.USER_GUIDE))
                    )
                    yCandidates.add(
                        YCandidate(pos - movingHalfH, abs(rawBottom - pos), SmartGuideLine(GuideOrientation.HORIZONTAL, pos, 0f, 1f, SmartGuideKind.USER_GUIDE))
                    )
                }
            }
        }

        // 3. Snap to Grid (center, left, right, top, bottom edges)
        if (snapCfg.snapToGrid || snapshot.gridSettings.snapToGrid) {
            val spacingPx = snapshot.gridSettings.gridSpacingPx.coerceIn(8f, 512f)
            val stepX = (spacingPx / cw.toFloat()).coerceIn(0.005f, 0.5f)
            val stepY = (spacingPx / ch.toFloat()).coerceIn(0.005f, 0.5f)
            val nearestGridX = (rawCenterX / stepX).roundToInt() * stepX
            val nearestGridLeft = (rawLeft / stepX).roundToInt() * stepX
            val nearestGridRight = (rawRight / stepX).roundToInt() * stepX
            val nearestGridY = (rawCenterY / stepY).roundToInt() * stepY
            val nearestGridTop = (rawTop / stepY).roundToInt() * stepY
            val nearestGridBottom = (rawBottom / stepY).roundToInt() * stepY

            xCandidates.add(
                XCandidate(
                    targetCenterX = nearestGridX,
                    dist = abs(rawCenterX - nearestGridX),
                    guide = SmartGuideLine(GuideOrientation.VERTICAL, nearestGridX, 0f, 1f, SmartGuideKind.GRID_LINE)
                )
            )
            xCandidates.add(
                XCandidate(
                    targetCenterX = nearestGridLeft + movingHalfW,
                    dist = abs(rawLeft - nearestGridLeft),
                    guide = SmartGuideLine(GuideOrientation.VERTICAL, nearestGridLeft, 0f, 1f, SmartGuideKind.GRID_LINE)
                )
            )
            xCandidates.add(
                XCandidate(
                    targetCenterX = nearestGridRight - movingHalfW,
                    dist = abs(rawRight - nearestGridRight),
                    guide = SmartGuideLine(GuideOrientation.VERTICAL, nearestGridRight, 0f, 1f, SmartGuideKind.GRID_LINE)
                )
            )
            yCandidates.add(
                YCandidate(
                    targetCenterY = nearestGridY,
                    dist = abs(rawCenterY - nearestGridY),
                    guide = SmartGuideLine(GuideOrientation.HORIZONTAL, nearestGridY, 0f, 1f, SmartGuideKind.GRID_LINE)
                )
            )
            yCandidates.add(
                YCandidate(
                    targetCenterY = nearestGridTop + movingHalfH,
                    dist = abs(rawTop - nearestGridTop),
                    guide = SmartGuideLine(GuideOrientation.HORIZONTAL, nearestGridTop, 0f, 1f, SmartGuideKind.GRID_LINE)
                )
            )
            yCandidates.add(
                YCandidate(
                    targetCenterY = nearestGridBottom - movingHalfH,
                    dist = abs(rawBottom - nearestGridBottom),
                    guide = SmartGuideLine(GuideOrientation.HORIZONTAL, nearestGridBottom, 0f, 1f, SmartGuideKind.GRID_LINE)
                )
            )
        }

        // 4. Object-to-Object Alignment (Centers + All 4 Edges)
        if (snapCfg.snapToObjects) {
            others.forEach { other ->
                val minCrossY = min(rawTop, other.top)
                val maxCrossY = max(rawBottom, other.bottom)
                val minCrossX = min(rawLeft, other.left)
                val maxCrossX = max(rawRight, other.right)

                // X alignments: center->center, left->left, right->right, left->right, right->left
                val xTargets = listOf(
                    Triple(other.centerX, rawCenterX - other.centerX, SmartGuideKind.OBJECT_CENTER),
                    Triple(other.left, rawLeft - other.left, SmartGuideKind.OBJECT_EDGE),
                    Triple(other.right, rawRight - other.right, SmartGuideKind.OBJECT_EDGE),
                    Triple(other.right, rawLeft - other.right, SmartGuideKind.OBJECT_EDGE),
                    Triple(other.left, rawRight - other.left, SmartGuideKind.OBJECT_EDGE)
                )
                xTargets.forEachIndexed { idx, (linePos, diff, kind) ->
                    val targetCx = when (idx) {
                        0 -> linePos
                        1 -> linePos + movingHalfW
                        2 -> linePos - movingHalfW
                        3 -> linePos + movingHalfW
                        else -> linePos - movingHalfW
                    }
                    xCandidates.add(
                        XCandidate(
                            targetCenterX = targetCx,
                            dist = abs(diff),
                            guide = SmartGuideLine(GuideOrientation.VERTICAL, linePos, minCrossY, maxCrossY, kind)
                        )
                    )
                }

                // Y alignments: center->center, top->top, bottom->bottom, top->bottom, bottom->top
                val yTargets = listOf(
                    Triple(other.centerY, rawCenterY - other.centerY, SmartGuideKind.OBJECT_CENTER),
                    Triple(other.top, rawTop - other.top, SmartGuideKind.OBJECT_EDGE),
                    Triple(other.bottom, rawBottom - other.bottom, SmartGuideKind.OBJECT_EDGE),
                    Triple(other.bottom, rawTop - other.bottom, SmartGuideKind.OBJECT_EDGE),
                    Triple(other.top, rawBottom - other.top, SmartGuideKind.OBJECT_EDGE)
                )
                yTargets.forEachIndexed { idx, (linePos, diff, kind) ->
                    val targetCy = when (idx) {
                        0 -> linePos
                        1 -> linePos + movingHalfH
                        2 -> linePos - movingHalfH
                        3 -> linePos + movingHalfH
                        else -> linePos - movingHalfH
                    }
                    yCandidates.add(
                        YCandidate(
                            targetCenterY = targetCy,
                            dist = abs(diff),
                            guide = SmartGuideLine(GuideOrientation.HORIZONTAL, linePos, minCrossX, maxCrossX, kind)
                        )
                    )
                }
            }

            // 5. Equal Spacing Detection (Horizontal & Vertical)
            if (others.size >= 2) {
                val sortedX = others.sortedBy { it.left }
                for (i in 0 until sortedX.size - 1) {
                    val a = sortedX[i]
                    val b = sortedX[i + 1]
                    val gapAB = b.left - a.right
                    val spanGapCenter = b.left - a.right - movingHalfW * 2f

                    // Case A: Moving object centered in gap between A and B
                    if (spanGapCenter > 0.002f && rawCenterX > a.right && rawCenterX < b.left) {
                        val equalCenter = (a.right + b.left) * 0.5f
                        val gapPx = ((equalCenter - movingHalfW - a.right) * cw).roundToInt().coerceAtLeast(0)
                        val crossY = (a.centerY + b.centerY) * 0.5f
                        xCandidates.add(
                            XCandidate(
                                targetCenterX = equalCenter,
                                dist = abs(rawCenterX - equalCenter),
                                guide = SmartGuideLine(GuideOrientation.VERTICAL, equalCenter, min(a.top, b.top), max(a.bottom, b.bottom), SmartGuideKind.EQUAL_SPACING),
                                extraBadges = listOf(
                                    DistanceIndicator(GuideOrientation.HORIZONTAL, a.right, equalCenter - movingHalfW, crossY, gapPx, isEqualSpacing = true),
                                    DistanceIndicator(GuideOrientation.HORIZONTAL, equalCenter + movingHalfW, b.left, crossY, gapPx, isEqualSpacing = true)
                                )
                            )
                        )
                    }

                    // Case B: Triplet [A, B, Moving] to the right of B
                    if (gapAB > 0.002f) {
                        val targetCxRight = b.right + gapAB + movingHalfW
                        val gapPx = (gapAB * cw).roundToInt().coerceAtLeast(0)
                        val crossY = b.centerY
                        xCandidates.add(
                            XCandidate(
                                targetCenterX = targetCxRight,
                                dist = abs(rawCenterX - targetCxRight),
                                guide = SmartGuideLine(GuideOrientation.VERTICAL, targetCxRight - movingHalfW, min(b.top, rawTop), max(b.bottom, rawBottom), SmartGuideKind.EQUAL_SPACING),
                                extraBadges = listOf(
                                    DistanceIndicator(GuideOrientation.HORIZONTAL, a.right, b.left, (a.centerY + b.centerY) * 0.5f, gapPx, isEqualSpacing = true),
                                    DistanceIndicator(GuideOrientation.HORIZONTAL, b.right, targetCxRight - movingHalfW, crossY, gapPx, isEqualSpacing = true)
                                )
                            )
                        )

                        // Case C: Triplet [Moving, A, B] to the left of A
                        val targetCxLeft = a.left - gapAB - movingHalfW
                        xCandidates.add(
                            XCandidate(
                                targetCenterX = targetCxLeft,
                                dist = abs(rawCenterX - targetCxLeft),
                                guide = SmartGuideLine(GuideOrientation.VERTICAL, targetCxLeft + movingHalfW, min(a.top, rawTop), max(a.bottom, rawBottom), SmartGuideKind.EQUAL_SPACING),
                                extraBadges = listOf(
                                    DistanceIndicator(GuideOrientation.HORIZONTAL, targetCxLeft + movingHalfW, a.left, a.centerY, gapPx, isEqualSpacing = true),
                                    DistanceIndicator(GuideOrientation.HORIZONTAL, a.right, b.left, (a.centerY + b.centerY) * 0.5f, gapPx, isEqualSpacing = true)
                                )
                            )
                        )
                    }
                }

                val sortedY = others.sortedBy { it.top }
                for (i in 0 until sortedY.size - 1) {
                    val a = sortedY[i]
                    val b = sortedY[i + 1]
                    val gapAB = b.top - a.bottom
                    val spanGapCenter = b.top - a.bottom - movingHalfH * 2f

                    if (spanGapCenter > 0.002f && rawCenterY > a.bottom && rawCenterY < b.top) {
                        val equalCenter = (a.bottom + b.top) * 0.5f
                        val gapPx = ((equalCenter - movingHalfH - a.bottom) * ch).roundToInt().coerceAtLeast(0)
                        val crossX = (a.centerX + b.centerX) * 0.5f
                        yCandidates.add(
                            YCandidate(
                                targetCenterY = equalCenter,
                                dist = abs(rawCenterY - equalCenter),
                                guide = SmartGuideLine(GuideOrientation.HORIZONTAL, equalCenter, min(a.left, b.left), max(a.right, b.right), SmartGuideKind.EQUAL_SPACING),
                                extraBadges = listOf(
                                    DistanceIndicator(GuideOrientation.VERTICAL, a.bottom, equalCenter - movingHalfH, crossX, gapPx, isEqualSpacing = true),
                                    DistanceIndicator(GuideOrientation.VERTICAL, equalCenter + movingHalfH, b.top, crossX, gapPx, isEqualSpacing = true)
                                )
                            )
                        )
                    }

                    if (gapAB > 0.002f) {
                        val targetCyBelow = b.bottom + gapAB + movingHalfH
                        val gapPx = (gapAB * ch).roundToInt().coerceAtLeast(0)
                        yCandidates.add(
                            YCandidate(
                                targetCenterY = targetCyBelow,
                                dist = abs(rawCenterY - targetCyBelow),
                                guide = SmartGuideLine(GuideOrientation.HORIZONTAL, targetCyBelow - movingHalfH, min(b.left, rawLeft), max(b.right, rawRight), SmartGuideKind.EQUAL_SPACING),
                                extraBadges = listOf(
                                    DistanceIndicator(GuideOrientation.VERTICAL, a.bottom, b.top, (a.centerX + b.centerX) * 0.5f, gapPx, isEqualSpacing = true),
                                    DistanceIndicator(GuideOrientation.VERTICAL, b.bottom, targetCyBelow - movingHalfH, b.centerX, gapPx, isEqualSpacing = true)
                                )
                            )
                        )

                        val targetCyAbove = a.top - gapAB - movingHalfH
                        yCandidates.add(
                            YCandidate(
                                targetCenterY = targetCyAbove,
                                dist = abs(rawCenterY - targetCyAbove),
                                guide = SmartGuideLine(GuideOrientation.HORIZONTAL, targetCyAbove + movingHalfH, min(a.left, rawLeft), max(a.right, rawRight), SmartGuideKind.EQUAL_SPACING),
                                extraBadges = listOf(
                                    DistanceIndicator(GuideOrientation.VERTICAL, targetCyAbove + movingHalfH, a.top, a.centerX, gapPx, isEqualSpacing = true),
                                    DistanceIndicator(GuideOrientation.VERTICAL, a.bottom, b.top, (a.centerX + b.centerX) * 0.5f, gapPx, isEqualSpacing = true)
                                )
                            )
                        )
                    }
                }
            }
        }

        val bestX = xCandidates.filter { it.dist <= thresholdX }.minByOrNull { it.dist }
        val bestY = yCandidates.filter { it.dist <= thresholdY }.minByOrNull { it.dist }

        val snappedX = bestX?.targetCenterX ?: rawCenterX
        val snappedY = bestY?.targetCenterY ?: rawCenterY

        val guides = mutableListOf<SmartGuideLine>()
        val badges = mutableListOf<DistanceIndicator>()
        bestX?.let {
            guides.add(it.guide)
            guides.addAll(it.extraGuides)
            if (snapCfg.showDistanceIndicators) badges.addAll(it.extraBadges)
        }
        bestY?.let {
            guides.add(it.guide)
            guides.addAll(it.extraGuides)
            if (snapCfg.showDistanceIndicators) badges.addAll(it.extraBadges)
        }

        // Nearest neighbor distance badges (when enabled and not already duplicated by equal-spacing badges)
        if (snapCfg.showDistanceIndicators && others.isNotEmpty()) {
            val sLeft = snappedX - movingHalfW
            val sRight = snappedX + movingHalfW
            val sTop = snappedY - movingHalfH
            val sBottom = snappedY + movingHalfH

            val nearestLeft = others.filter { it.right <= sLeft && it.bottom >= sTop - 0.15f && it.top <= sBottom + 0.15f }
                .maxByOrNull { it.right }
            if (nearestLeft != null && (sLeft - nearestLeft.right) <= 0.45f) {
                val gapPx = ((sLeft - nearestLeft.right) * cw).roundToInt().coerceAtLeast(0)
                if (badges.none { it.orientation == GuideOrientation.HORIZONTAL && abs(it.startNorm - nearestLeft.right) < 0.005f }) {
                    badges.add(DistanceIndicator(GuideOrientation.HORIZONTAL, nearestLeft.right, sLeft, snappedY, gapPx))
                }
            }

            val nearestRight = others.filter { it.left >= sRight && it.bottom >= sTop - 0.15f && it.top <= sBottom + 0.15f }
                .minByOrNull { it.left }
            if (nearestRight != null && (nearestRight.left - sRight) <= 0.45f) {
                val gapPx = ((nearestRight.left - sRight) * cw).roundToInt().coerceAtLeast(0)
                if (badges.none { it.orientation == GuideOrientation.HORIZONTAL && abs(it.endNorm - nearestRight.left) < 0.005f }) {
                    badges.add(DistanceIndicator(GuideOrientation.HORIZONTAL, sRight, nearestRight.left, snappedY, gapPx))
                }
            }

            val nearestAbove = others.filter { it.bottom <= sTop && it.right >= sLeft - 0.15f && it.left <= sRight + 0.15f }
                .maxByOrNull { it.bottom }
            if (nearestAbove != null && (sTop - nearestAbove.bottom) <= 0.45f) {
                val gapPx = ((sTop - nearestAbove.bottom) * ch).roundToInt().coerceAtLeast(0)
                if (badges.none { it.orientation == GuideOrientation.VERTICAL && abs(it.startNorm - nearestAbove.bottom) < 0.005f }) {
                    badges.add(DistanceIndicator(GuideOrientation.VERTICAL, nearestAbove.bottom, sTop, snappedX, gapPx))
                }
            }

            val nearestBelow = others.filter { it.top >= sBottom && it.right >= sLeft - 0.15f && it.left <= sRight + 0.15f }
                .minByOrNull { it.top }
            if (nearestBelow != null && (nearestBelow.top - sBottom) <= 0.45f) {
                val gapPx = ((nearestBelow.top - sBottom) * ch).roundToInt().coerceAtLeast(0)
                if (badges.none { it.orientation == GuideOrientation.VERTICAL && abs(it.endNorm - nearestBelow.top) < 0.005f }) {
                    badges.add(DistanceIndicator(GuideOrientation.VERTICAL, sBottom, nearestBelow.top, snappedX, gapPx))
                }
            }
        }

        return SmartSnapResult(
            x = snappedX,
            y = snappedY,
            guideLines = guides,
            distanceBadges = badges
        )
    }
}
