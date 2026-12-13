package com.pixora.studio.models

import android.graphics.Color
import androidx.annotation.StringRes
import com.pixora.studio.R

enum class TextAlignOption {
    LEFT, CENTER, RIGHT
}

enum class StrokeStyleMode(@StringRes val labelRes: Int) {
    SOLID(R.string.stroke_solid),
    DASHED(R.string.stroke_dashed),
    DOTTED(R.string.stroke_dotted)
}

enum class GradientType {
    LINEAR, RADIAL, SWEEP
}

enum class TextTransformMode(@StringRes val labelRes: Int) {
    NORMAL(R.string.text_transform_normal),
    CURVED(R.string.text_transform_curved),
    CIRCULAR(R.string.text_transform_circular),
    ARC_UP(R.string.curve_arc_up),
    ARC_DOWN(R.string.curve_arc_down),
    WAVE(R.string.curve_wave),
    VERTICAL(R.string.text_transform_vertical),
    ROTATED(R.string.text_transform_rotated),
    PERSPECTIVE(R.string.text_transform_perspective),
    PATH(R.string.text_transform_path)
}

enum class TextVerticalAlign(@StringRes val labelRes: Int) {
    TOP(R.string.text_valign_top),
    CENTER(R.string.text_valign_center),
    BOTTOM(R.string.text_valign_bottom)
}

enum class TextShadowMode(@StringRes val labelRes: Int) {
    SOFT_OUTER(R.string.shadow_mode_soft),
    HARD_OUTER(R.string.shadow_mode_hard),
    INNER(R.string.shadow_mode_inner)
}

data class TextStrokeLayer(
    val colorInt: Int = Color.BLACK,
    val width: Float = 3f,
    val useGradient: Boolean = false,
    val gradient: TextGradientConfig = TextGradientConfig()
)

data class TextPathPoint(
    val x: Float,
    val y: Float
)

data class TextGradientConfig(
    val enabled: Boolean = false,
    val isRadial: Boolean = false,
    val colors: List<Int> = listOf(0xFFFF5E4D.toInt(), 0xFFEC3874.toInt()),
    val stops: List<Float> = listOf(0f, 1f),
    val angleDegrees: Float = 0f,
    val centerX: Float = 0.5f,
    val centerY: Float = 0.5f,
    val gradientType: GradientType = if (isRadial) GradientType.RADIAL else GradientType.LINEAR
) {
    fun effectiveGradientType(): GradientType {
        return if (gradientType != GradientType.LINEAR) {
            gradientType
        } else if (isRadial) {
            GradientType.RADIAL
        } else {
            GradientType.LINEAR
        }
    }

    fun normalizedColors(): IntArray {
        return when {
            colors.size >= 2 -> colors.toIntArray()
            colors.size == 1 -> intArrayOf(colors[0], colors[0])
            else -> intArrayOf(Color.WHITE, 0xFFFF525A.toInt())
        }
    }

    fun normalizedStops(count: Int): FloatArray? {
        if (count < 2) return null
        if (stops.size == count) {
            return FloatArray(count) { idx -> stops[idx].coerceIn(0f, 1f) }
                .also { arr ->
                    for (i in 1 until arr.size) {
                        if (arr[i] < arr[i - 1]) arr[i] = arr[i - 1]
                    }
                }
        }
        return FloatArray(count) { idx -> idx.toFloat() / (count - 1).toFloat() }
    }
}

enum class TextBackgroundShape(@StringRes val labelRes: Int) {
    NONE(R.string.text_bg_none),
    RECTANGLE(R.string.text_bg_rect),
    ROUNDED_RECT(R.string.text_bg_rounded),
    CIRCLE(R.string.text_bg_circle),
    ELLIPSE(R.string.text_bg_ellipse),
    CAPSULE(R.string.text_bg_capsule),
    SPEECH_BUBBLE(R.string.text_bg_bubble),
    BANNER(R.string.text_bg_banner),
    RIBBON(R.string.text_bg_ribbon),
    LABEL(R.string.text_bg_label),
    CUSTOM_BADGE(R.string.text_bg_badge)
}

data class TextBackgroundStyle(
    val shape: TextBackgroundShape = TextBackgroundShape.NONE,
    val solidColor: Int = 0xCC121214.toInt(),
    val useGradient: Boolean = false,
    val gradient: TextGradientConfig = TextGradientConfig(
        enabled = false,
        colors = listOf(0xFFFF5E4D.toInt(), 0xFF8B5CF6.toInt())
    ),
    val opacity: Float = 1f,
    val cornerRadiusDp: Float = 14f,
    val paddingDp: Float = 14f,
    val rotationOffsetDegrees: Float = 0f,
    val borderColor: Int = Color.WHITE,
    val borderWidth: Float = 0f,
    val borderStyle: StrokeStyleMode = StrokeStyleMode.SOLID,
    val shadowEnabled: Boolean = false,
    val shadowColor: Int = 0xAA000000.toInt(),
    val shadowBlur: Float = 10f
)

data class TextShadowStyle(
    val enabled: Boolean = false,
    val colorInt: Int = 0xAA000000.toInt(),
    val opacity: Float = 0.72f,
    val blurRadius: Float = 8f,
    val distance: Float = 5f,
    val angleDegrees: Float = 45f,
    val offsetX: Float = 0f,
    val offsetY: Float = 0f,
    val spread: Float = 0f,
    val mode: TextShadowMode = TextShadowMode.SOFT_OUTER,
    val innerEnabled: Boolean = false,
    val innerColorInt: Int = 0xAA000000.toInt(),
    val innerBlurRadius: Float = 6f,
    val innerDistance: Float = 3f
)

data class Text3DStyle(
    val enabled: Boolean = false,
    val depth: Float = 12f,
    val colorInt: Int = 0xFF7A1C38.toInt(),
    val angleDegrees: Float = 45f,
    val shadowEnabled: Boolean = true,
    val shadowDepth: Float = 10f,
    val highlightColor: Int = Color.WHITE,
    val highlightIntensity: Float = 0.35f,
    val perspectiveX: Float = 0f,
    val perspectiveY: Float = 0f
)

enum class TextEmbossMode(@StringRes val labelRes: Int) {
    NONE(R.string.emboss_none),
    EMBOSS(R.string.emboss_mode_emboss),
    ENGRAVE(R.string.emboss_mode_engrave),
    INNER_SHADOW(R.string.emboss_mode_inner),
    OUTER_SHADOW(R.string.emboss_mode_outer),
    BEVEL(R.string.emboss_mode_bevel)
}

data class TextEmbossStyle(
    val mode: TextEmbossMode = TextEmbossMode.NONE,
    val highlightColor: Int = Color.WHITE,
    val shadowColor: Int = 0xFF000000.toInt(),
    val intensity: Float = 0.7f,
    val directionDegrees: Float = 315f,
    val depth: Float = 5f,
    val reliefStrength: Float = 0.75f,
    val surfaceContrast: Float = 0.6f
)

enum class OutlinePlacement {
    OUTER, INNER, BOTH
}

data class TextOutlineStyle(
    val enabled: Boolean = false,
    val colorInt: Int = Color.BLACK,
    val width: Float = 4f,
    val useGradient: Boolean = false,
    val gradient: TextGradientConfig = TextGradientConfig(
        enabled = false,
        colors = listOf(0xFFFFD54F.toInt(), 0xFFFF525A.toInt())
    ),
    val extraStrokes: List<TextStrokeLayer> = emptyList(),
    val placement: OutlinePlacement = OutlinePlacement.OUTER,
    val roundedEdges: Boolean = true
)

data class TextGlowStyle(
    val enabled: Boolean = false,
    val colorInt: Int = 0xFFFF525A.toInt(),
    val intensity: Float = 0.8f,
    val radius: Float = 14f,
    val opacity: Float = 0.85f,
    val isOuterGlow: Boolean = true,
    val isSoftGlow: Boolean = true
)

enum class TextCurveMode(@StringRes val labelRes: Int) {
    NONE(R.string.curve_none),
    ARC_UP(R.string.curve_arc_up),
    ARC_DOWN(R.string.curve_arc_down),
    CIRCLE(R.string.curve_circle),
    WAVE(R.string.curve_wave)
}

data class TextCurveStyle(
    val mode: TextCurveMode = TextCurveMode.NONE,
    val curvature: Float = 45f,
    val scaleX: Float = 1f,
    val scaleY: Float = 1f
)

data class TextOverlayLayer(
    val id: String,
    val customName: String? = null,
    val text: String,
    val fontId: String = "bundled_plus_jakarta",
    val colorInt: Int = Color.WHITE,
    val opacity: Float = 1f,
    val gradient: TextGradientConfig = TextGradientConfig(),
    val fontSizeSp: Float = 32f,
    val isBold: Boolean = true,
    val isItalic: Boolean = false,
    val isUnderline: Boolean = false,
    val letterSpacing: Float = 0f,
    val lineSpacingMult: Float = 1.1f,
    val alignment: TextAlignOption = TextAlignOption.CENTER,
    val x: Float = 0.5f,
    val y: Float = 0.5f,
    val scale: Float = 1f,
    val rotationDegrees: Float = 0f,
    val flipHorizontal: Boolean = false,
    val flipVertical: Boolean = false,
    val background: TextBackgroundStyle = TextBackgroundStyle(),
    val shadow: TextShadowStyle = TextShadowStyle(),
    val extrusion3d: Text3DStyle = Text3DStyle(),
    val emboss: TextEmbossStyle = TextEmbossStyle(),
    val outline: TextOutlineStyle = TextOutlineStyle(),
    val glow: TextGlowStyle = TextGlowStyle(),
    val curve: TextCurveStyle = TextCurveStyle(),
    val blendMode: LayerBlendMode = LayerBlendMode.NORMAL,
    val isVisible: Boolean = true,
    val isLocked: Boolean = false,
    val lockMode: LayerLockMode = LayerLockMode.NONE,
    val aspectLocked: Boolean = true,
    val parentGroupId: String? = null,
    val transformMode: TextTransformMode = TextTransformMode.NORMAL,
    val verticalAlignment: TextVerticalAlign = TextVerticalAlign.CENTER,
    val paddingDp: Float = 0f,
    val boxWidthRatio: Float = 0f,
    val boxHeightRatio: Float = 0f,
    val perspectiveX: Float = 0f,
    val perspectiveY: Float = 0f,
    val customPathPoints: List<TextPathPoint> = emptyList()
) {
    val effectiveLockMode: LayerLockMode
        get() = if (lockMode != LayerLockMode.NONE) lockMode else if (isLocked) LayerLockMode.ALL else LayerLockMode.NONE

    val effectiveTransformMode: TextTransformMode
        get() = when {
            transformMode != TextTransformMode.NORMAL -> transformMode
            curve.mode == TextCurveMode.ARC_UP -> TextTransformMode.ARC_UP
            curve.mode == TextCurveMode.ARC_DOWN -> TextTransformMode.ARC_DOWN
            curve.mode == TextCurveMode.CIRCLE -> TextTransformMode.CIRCULAR
            curve.mode == TextCurveMode.WAVE -> TextTransformMode.WAVE
            kotlin.math.abs(perspectiveX) > 0.01f ||
                kotlin.math.abs(perspectiveY) > 0.01f ||
                kotlin.math.abs(extrusion3d.perspectiveX) > 0.01f ||
                kotlin.math.abs(extrusion3d.perspectiveY) > 0.01f -> TextTransformMode.PERSPECTIVE
            else -> TextTransformMode.NORMAL
        }
}
