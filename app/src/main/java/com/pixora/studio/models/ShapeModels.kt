package com.pixora.studio.models

import android.graphics.Color
import androidx.annotation.StringRes
import com.pixora.studio.R

enum class ShapeCategory(@StringRes val labelRes: Int) {
    BASIC(R.string.shape_cat_basic),
    GEOMETRIC(R.string.shape_cat_geometric),
    DECORATIVE(R.string.shape_cat_decorative),
    LINES(R.string.shape_cat_lines)
}

enum class ShapeType(
    val category: ShapeCategory,
    @StringRes val labelRes: Int,
    val isLine: Boolean = false,
    val defaultWidthRatio: Float = 0.28f,
    val defaultHeightRatio: Float = 0.28f
) {
    // Basic
    RECTANGLE(ShapeCategory.BASIC, R.string.shape_rect, defaultWidthRatio = 0.34f, defaultHeightRatio = 0.22f),
    ROUNDED_RECT(ShapeCategory.BASIC, R.string.shape_rounded_rect, defaultWidthRatio = 0.34f, defaultHeightRatio = 0.22f),
    SQUARE(ShapeCategory.BASIC, R.string.shape_square),
    CIRCLE(ShapeCategory.BASIC, R.string.shape_circle),
    ELLIPSE(ShapeCategory.BASIC, R.string.shape_ellipse, defaultWidthRatio = 0.34f, defaultHeightRatio = 0.22f),
    TRIANGLE(ShapeCategory.BASIC, R.string.shape_triangle),

    // Geometric
    PENTAGON(ShapeCategory.GEOMETRIC, R.string.shape_pentagon),
    HEXAGON(ShapeCategory.GEOMETRIC, R.string.shape_hexagon),
    OCTAGON(ShapeCategory.GEOMETRIC, R.string.shape_octagon),
    DIAMOND(ShapeCategory.GEOMETRIC, R.string.shape_diamond),
    PARALLELOGRAM(ShapeCategory.GEOMETRIC, R.string.shape_parallelogram, defaultWidthRatio = 0.34f, defaultHeightRatio = 0.22f),
    TRAPEZOID(ShapeCategory.GEOMETRIC, R.string.shape_trapezoid, defaultWidthRatio = 0.34f, defaultHeightRatio = 0.22f),

    // Decorative
    STAR(ShapeCategory.DECORATIVE, R.string.shape_star),
    HEART(ShapeCategory.DECORATIVE, R.string.shape_heart),
    CLOUD(ShapeCategory.DECORATIVE, R.string.shape_cloud, defaultWidthRatio = 0.36f, defaultHeightRatio = 0.24f),
    FLOWER(ShapeCategory.DECORATIVE, R.string.shape_flower),
    SPEECH_BUBBLE(ShapeCategory.DECORATIVE, R.string.shape_speech_bubble, defaultWidthRatio = 0.34f, defaultHeightRatio = 0.26f),
    LIGHTNING(ShapeCategory.DECORATIVE, R.string.shape_lightning, defaultWidthRatio = 0.22f, defaultHeightRatio = 0.34f),
    ARROW(ShapeCategory.DECORATIVE, R.string.shape_arrow, defaultWidthRatio = 0.34f, defaultHeightRatio = 0.20f),
    RIBBON(ShapeCategory.DECORATIVE, R.string.shape_ribbon, defaultWidthRatio = 0.38f, defaultHeightRatio = 0.20f),
    BADGE(ShapeCategory.DECORATIVE, R.string.shape_badge),
    SHIELD(ShapeCategory.DECORATIVE, R.string.shape_shield),

    // Lines
    LINE_STRAIGHT(ShapeCategory.LINES, R.string.shape_line_straight, isLine = true, defaultWidthRatio = 0.42f, defaultHeightRatio = 0.10f),
    LINE_DASHED(ShapeCategory.LINES, R.string.shape_line_dashed, isLine = true, defaultWidthRatio = 0.42f, defaultHeightRatio = 0.10f),
    LINE_DOTTED(ShapeCategory.LINES, R.string.shape_line_dotted, isLine = true, defaultWidthRatio = 0.42f, defaultHeightRatio = 0.10f),
    LINE_DOUBLE(ShapeCategory.LINES, R.string.shape_line_double, isLine = true, defaultWidthRatio = 0.42f, defaultHeightRatio = 0.12f),
    LINE_CURVED(ShapeCategory.LINES, R.string.shape_line_curved, isLine = true, defaultWidthRatio = 0.42f, defaultHeightRatio = 0.18f)
}

enum class ShapeEmbossMode(@StringRes val labelRes: Int) {
    NONE(R.string.emboss_none),
    EMBOSS(R.string.emboss_mode_emboss),
    ENGRAVE(R.string.emboss_mode_engrave),
    INNER_SHADOW(R.string.emboss_mode_inner),
    OUTER_SHADOW(R.string.emboss_mode_outer),
    BEVEL(R.string.emboss_mode_bevel)
}

data class ShapeEmbossStyle(
    val mode: ShapeEmbossMode = ShapeEmbossMode.NONE,
    val depth: Float = 6f,
    val highlightColor: Int = Color.WHITE,
    val shadowColor: Int = Color.BLACK,
    val lightDirectionDegrees: Float = 315f,
    val lightIntensity: Float = 0.75f,
    val surfaceContrast: Float = 0.65f,
    val reliefStrength: Float = 0.80f
)

data class ShapeBevelStyle(
    val enabled: Boolean = false,
    val isInnerBevel: Boolean = true,
    val bevelSize: Float = 8f,
    val bevelDepth: Float = 6f,
    val highlightIntensity: Float = 0.80f,
    val shadowIntensity: Float = 0.75f
)

data class ShapeGlowStyle(
    val outerEnabled: Boolean = false,
    val outerColor: Int = 0xFFFF525A.toInt(),
    val outerRadius: Float = 14f,
    val outerIntensity: Float = 0.80f,
    val outerOpacity: Float = 0.85f,
    val innerEnabled: Boolean = false,
    val innerColor: Int = 0xFFFFFFFF.toInt(),
    val innerRadius: Float = 10f,
    val innerIntensity: Float = 0.70f,
    val innerOpacity: Float = 0.80f,
    val secondaryOuterEnabled: Boolean = false,
    val secondaryOuterColor: Int = 0xFF38BDF8.toInt()
)

data class ShapeSurfaceStyle(
    val metallicIntensity: Float = 0f,
    val glassIntensity: Float = 0f,
    val softLightingIntensity: Float = 0f,
    val gradientDepthIntensity: Float = 0f,
    val highlightIntensity: Float = 0f,
    val highlightColor: Int = Color.WHITE,
    val directionalLightDegrees: Float = 315f
)

enum class StrokeAlignment(@StringRes val labelRes: Int) {
    CENTER(R.string.stroke_align_center),
    INSIDE(R.string.stroke_align_inside),
    OUTSIDE(R.string.stroke_align_outside)
}

enum class VectorPointMode {
    CORNER, SMOOTH, SYMMETRIC
}

data class VectorPoint(
    val x: Float,
    val y: Float,
    val inDx: Float = 0f,
    val inDy: Float = 0f,
    val outDx: Float = 0f,
    val outDy: Float = 0f,
    val mode: VectorPointMode = VectorPointMode.CORNER
)

data class VectorSubpath(
    val points: List<VectorPoint> = emptyList(),
    val closed: Boolean = true
)

data class VectorPathData(
    val subpaths: List<VectorSubpath> = emptyList(),
    val fillRuleEvenOdd: Boolean = false
) {
    fun isValid(): Boolean = subpaths.any { it.points.size >= 2 }
}

enum class VectorToolMode(@StringRes val labelRes: Int) {
    NONE(R.string.vector_mode_select),
    PEN(R.string.vector_mode_pen),
    BEZIER(R.string.vector_mode_bezier),
    FREEHAND(R.string.vector_mode_freehand),
    NODE_EDIT(R.string.vector_mode_node_edit)
}

enum class ShapeBooleanOp(@StringRes val labelRes: Int) {
    UNION(R.string.shape_op_union),
    SUBTRACT(R.string.shape_op_subtract),
    INTERSECT(R.string.shape_op_intersect),
    EXCLUDE(R.string.shape_op_exclude),
    COMBINE(R.string.shape_op_combine),
    SPLIT(R.string.shape_op_split)
}

data class ShapeOverlayLayer(
    val id: String,
    val customName: String? = null,
    val type: ShapeType,
    val x: Float = 0.5f,
    val y: Float = 0.5f,
    val widthRatio: Float = type.defaultWidthRatio,
    val heightRatio: Float = type.defaultHeightRatio,
    val rotationDegrees: Float = 0f,
    val flipHorizontal: Boolean = false,
    val flipVertical: Boolean = false,
    val opacity: Float = 1f,
    val aspectLocked: Boolean = true,
    val fillColor: Int = 0xFFFF525A.toInt(),
    val useGradient: Boolean = false,
    val gradient: TextGradientConfig = TextGradientConfig(
        enabled = false,
        colors = listOf(0xFFFF5E4D.toInt(), 0xFFEC3874.toInt())
    ),
    val strokeColor: Int = Color.WHITE,
    val strokeWidth: Float = if (type.isLine) 6f else 0f,
    val strokeStyle: StrokeStyleMode = when (type) {
        ShapeType.LINE_DASHED -> StrokeStyleMode.DASHED
        ShapeType.LINE_DOTTED -> StrokeStyleMode.DOTTED
        else -> StrokeStyleMode.SOLID
    },
    val cornerRadiusRatio: Float = 0.18f,
    val shadow: TextShadowStyle = TextShadowStyle(enabled = false),
    val extrusion3d: Text3DStyle = Text3DStyle(enabled = false),
    val emboss: ShapeEmbossStyle = ShapeEmbossStyle(),
    val bevel: ShapeBevelStyle = ShapeBevelStyle(),
    val glow: ShapeGlowStyle = ShapeGlowStyle(),
    val surface: ShapeSurfaceStyle = ShapeSurfaceStyle(),
    val blendMode: LayerBlendMode = LayerBlendMode.NORMAL,
    val isVisible: Boolean = true,
    val lockMode: LayerLockMode = LayerLockMode.NONE,
    val isLocked: Boolean = false,
    val parentGroupId: String? = null,
    val polygonSides: Int = 6,
    val starPoints: Int = 5,
    val starInnerRadiusRatio: Float = 0.44f,
    val fillOpacity: Float = 1f,
    val strokeOpacity: Float = 1f,
    val strokeAlignment: StrokeAlignment = StrokeAlignment.CENTER,
    val strokeUseGradient: Boolean = false,
    val strokeGradient: TextGradientConfig = TextGradientConfig(
        enabled = false,
        colors = listOf(Color.WHITE, 0xFFFF525A.toInt())
    ),
    val blurRadius: Float = 0f,
    val innerShadow: TextShadowStyle = TextShadowStyle(
        enabled = false,
        mode = TextShadowMode.INNER
    ),
    val vectorPath: VectorPathData? = null,
    val useCustomVectorPath: Boolean = false,
    val svgSourceTag: String? = null
) {
    val effectiveLockMode: LayerLockMode
        get() = if (lockMode != LayerLockMode.NONE) lockMode else if (isLocked) LayerLockMode.ALL else LayerLockMode.NONE
}
