package com.pixora.studio.models

import java.util.UUID

enum class GuideOrientation {
    HORIZONTAL,
    VERTICAL
}

data class CanvasGuide(
    val id: String = "guide_${UUID.randomUUID()}",
    val orientation: GuideOrientation,
    val normPosition: Float,
    val isLocked: Boolean = false,
    val isCenterGuide: Boolean = false
) {
    val clampedPosition: Float
        get() = normPosition.coerceIn(0f, 1f)
}

data class RulerGuideSettings(
    val showRulers: Boolean = true,
    val showGuides: Boolean = true,
    val lockGuides: Boolean = false,
    val snapToGuides: Boolean = true
)

data class GridSettings(
    val showGrid: Boolean = false,
    val gridSpacingPx: Float = 64f,
    val snapToGrid: Boolean = false
)

data class SnapSettings(
    val snapEnabled: Boolean = true,
    val snapToObjects: Boolean = true,
    val snapToGrid: Boolean = false,
    val snapToCanvasCenter: Boolean = true,
    val snapToGuides: Boolean = true,
    val sensitivityPx: Float = 18f,
    val showDistanceIndicators: Boolean = true
)

enum class SmartGuideKind {
    CANVAS_CENTER,
    OBJECT_EDGE,
    OBJECT_CENTER,
    USER_GUIDE,
    GRID_LINE,
    EQUAL_SPACING
}

data class SmartGuideLine(
    val orientation: GuideOrientation,
    val normPosition: Float,
    val startCrossNorm: Float = 0f,
    val endCrossNorm: Float = 1f,
    val kind: SmartGuideKind = SmartGuideKind.OBJECT_CENTER
)

data class DistanceIndicator(
    val orientation: GuideOrientation,
    val startNorm: Float,
    val endNorm: Float,
    val crossNorm: Float,
    val distancePx: Int,
    val isEqualSpacing: Boolean = false
)
