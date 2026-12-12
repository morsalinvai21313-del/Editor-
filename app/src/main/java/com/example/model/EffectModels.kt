package com.example.model

import android.graphics.Color
import androidx.annotation.StringRes
import com.example.R
import java.util.UUID

enum class LayerBlendMode(@StringRes val labelRes: Int) {
    NORMAL(R.string.blend_normal),
    MULTIPLY(R.string.blend_multiply),
    SCREEN(R.string.blend_screen),
    OVERLAY(R.string.blend_overlay),
    SOFT_LIGHT(R.string.blend_soft_light),
    HARD_LIGHT(R.string.blend_hard_light),
    DARKEN(R.string.blend_darken),
    LIGHTEN(R.string.blend_lighten),
    COLOR_DODGE(R.string.blend_color_dodge),
    COLOR_BURN(R.string.blend_color_burn),
    DIFFERENCE(R.string.blend_difference),
    EXCLUSION(R.string.blend_exclusion)
}

enum class VisualEffectCategory(@StringRes val labelRes: Int) {
    BLUR(R.string.fx_cat_blur),
    LIGHTING(R.string.fx_cat_lighting),
    CINEMATIC(R.string.fx_cat_cinematic)
}

enum class EffectParamKind {
    INTENSITY,
    OPACITY,
    RADIUS,
    DISTANCE,
    ANGLE,
    STRENGTH,
    FEATHER,
    THRESHOLD,
    MASK_REFINEMENT,
    CENTER_X,
    CENTER_Y,
    SIZE,
    BLUR,
    COLOR,
    BLEND_MODE,
    TEMPERATURE,
    TINT,
    EXPOSURE,
    CONTRAST,
    HIGHLIGHTS,
    SHADOWS,
    SATURATION,
    VIBRANCE,
    ROUNDNESS,
    RED_OFFSET,
    GREEN_OFFSET,
    BLUE_OFFSET,
    FADE
}

enum class VisualEffectType(
    val category: VisualEffectCategory,
    @StringRes val labelRes: Int,
    @StringRes val descriptionRes: Int,
    val defaultBlendMode: LayerBlendMode = LayerBlendMode.NORMAL,
    val supportsOverlayTargets: Boolean = true,
    val supportsPositioning: Boolean = false,
    val supportsColor: Boolean = false,
    val controls: List<EffectParamKind>
) {
    // --- PART 02: ADVANCED BLUR ENGINE (10) ---
    GAUSSIAN_BLUR(
        category = VisualEffectCategory.BLUR,
        labelRes = R.string.fx_gaussian_blur,
        descriptionRes = R.string.fx_desc_gaussian_blur,
        controls = listOf(EffectParamKind.RADIUS, EffectParamKind.INTENSITY, EffectParamKind.OPACITY)
    ),
    MOTION_BLUR(
        category = VisualEffectCategory.BLUR,
        labelRes = R.string.fx_motion_blur,
        descriptionRes = R.string.fx_desc_motion_blur,
        controls = listOf(EffectParamKind.DISTANCE, EffectParamKind.ANGLE, EffectParamKind.STRENGTH, EffectParamKind.OPACITY)
    ),
    RADIAL_BLUR(
        category = VisualEffectCategory.BLUR,
        labelRes = R.string.fx_radial_blur,
        descriptionRes = R.string.fx_desc_radial_blur,
        supportsPositioning = true,
        controls = listOf(EffectParamKind.RADIUS, EffectParamKind.STRENGTH, EffectParamKind.CENTER_X, EffectParamKind.CENTER_Y, EffectParamKind.OPACITY)
    ),
    ZOOM_BLUR(
        category = VisualEffectCategory.BLUR,
        labelRes = R.string.fx_zoom_blur,
        descriptionRes = R.string.fx_desc_zoom_blur,
        supportsPositioning = true,
        controls = listOf(EffectParamKind.INTENSITY, EffectParamKind.DISTANCE, EffectParamKind.CENTER_X, EffectParamKind.CENTER_Y, EffectParamKind.OPACITY)
    ),
    LENS_BLUR(
        category = VisualEffectCategory.BLUR,
        labelRes = R.string.fx_lens_blur,
        descriptionRes = R.string.fx_desc_lens_blur,
        controls = listOf(EffectParamKind.RADIUS, EffectParamKind.INTENSITY, EffectParamKind.THRESHOLD, EffectParamKind.OPACITY)
    ),
    BACKGROUND_BLUR(
        category = VisualEffectCategory.BLUR,
        labelRes = R.string.fx_background_blur,
        descriptionRes = R.string.fx_desc_background_blur,
        supportsOverlayTargets = false,
        supportsPositioning = true,
        controls = listOf(EffectParamKind.STRENGTH, EffectParamKind.FEATHER, EffectParamKind.MASK_REFINEMENT, EffectParamKind.RADIUS, EffectParamKind.OPACITY)
    ),
    TILT_SHIFT(
        category = VisualEffectCategory.BLUR,
        labelRes = R.string.fx_tilt_shift,
        descriptionRes = R.string.fx_desc_tilt_shift,
        supportsOverlayTargets = false,
        supportsPositioning = true,
        controls = listOf(EffectParamKind.STRENGTH, EffectParamKind.RADIUS, EffectParamKind.FEATHER, EffectParamKind.ANGLE, EffectParamKind.CENTER_Y, EffectParamKind.OPACITY)
    ),
    BOKEH_BLUR(
        category = VisualEffectCategory.BLUR,
        labelRes = R.string.fx_bokeh_blur,
        descriptionRes = R.string.fx_desc_bokeh_blur,
        controls = listOf(EffectParamKind.RADIUS, EffectParamKind.INTENSITY, EffectParamKind.THRESHOLD, EffectParamKind.OPACITY)
    ),
    DIRECTIONAL_BLUR(
        category = VisualEffectCategory.BLUR,
        labelRes = R.string.fx_directional_blur,
        descriptionRes = R.string.fx_desc_directional_blur,
        controls = listOf(EffectParamKind.DISTANCE, EffectParamKind.ANGLE, EffectParamKind.STRENGTH, EffectParamKind.OPACITY)
    ),
    SURFACE_BLUR(
        category = VisualEffectCategory.BLUR,
        labelRes = R.string.fx_surface_blur,
        descriptionRes = R.string.fx_desc_surface_blur,
        supportsOverlayTargets = false,
        controls = listOf(EffectParamKind.RADIUS, EffectParamKind.THRESHOLD, EffectParamKind.STRENGTH, EffectParamKind.OPACITY)
    ),

    // --- PART 03: PROFESSIONAL LIGHTING EFFECTS (10) ---
    LENS_FLARE(
        category = VisualEffectCategory.LIGHTING,
        labelRes = R.string.fx_lens_flare,
        descriptionRes = R.string.fx_desc_lens_flare,
        defaultBlendMode = LayerBlendMode.SCREEN,
        supportsPositioning = true,
        supportsColor = true,
        controls = listOf(EffectParamKind.COLOR, EffectParamKind.INTENSITY, EffectParamKind.OPACITY, EffectParamKind.SIZE, EffectParamKind.ANGLE, EffectParamKind.BLUR, EffectParamKind.CENTER_X, EffectParamKind.CENTER_Y, EffectParamKind.BLEND_MODE)
    ),
    LIGHT_RAYS(
        category = VisualEffectCategory.LIGHTING,
        labelRes = R.string.fx_light_rays,
        descriptionRes = R.string.fx_desc_light_rays,
        defaultBlendMode = LayerBlendMode.SCREEN,
        supportsPositioning = true,
        supportsColor = true,
        controls = listOf(EffectParamKind.COLOR, EffectParamKind.INTENSITY, EffectParamKind.OPACITY, EffectParamKind.SIZE, EffectParamKind.ANGLE, EffectParamKind.BLUR, EffectParamKind.CENTER_X, EffectParamKind.CENTER_Y, EffectParamKind.BLEND_MODE)
    ),
    NEON_GLOW(
        category = VisualEffectCategory.LIGHTING,
        labelRes = R.string.fx_neon_glow,
        descriptionRes = R.string.fx_desc_neon_glow,
        defaultBlendMode = LayerBlendMode.SCREEN,
        supportsColor = true,
        controls = listOf(EffectParamKind.COLOR, EffectParamKind.INTENSITY, EffectParamKind.OPACITY, EffectParamKind.RADIUS, EffectParamKind.BLUR, EffectParamKind.BLEND_MODE)
    ),
    LIGHT_LEAKS(
        category = VisualEffectCategory.LIGHTING,
        labelRes = R.string.fx_light_leaks,
        descriptionRes = R.string.fx_desc_light_leaks,
        defaultBlendMode = LayerBlendMode.SCREEN,
        supportsPositioning = true,
        supportsColor = true,
        controls = listOf(EffectParamKind.COLOR, EffectParamKind.INTENSITY, EffectParamKind.OPACITY, EffectParamKind.SIZE, EffectParamKind.ANGLE, EffectParamKind.BLUR, EffectParamKind.CENTER_X, EffectParamKind.CENTER_Y, EffectParamKind.BLEND_MODE)
    ),
    LIGHTNING_OVERLAY(
        category = VisualEffectCategory.LIGHTING,
        labelRes = R.string.fx_lightning_overlay,
        descriptionRes = R.string.fx_desc_lightning_overlay,
        defaultBlendMode = LayerBlendMode.SCREEN,
        supportsPositioning = true,
        supportsColor = true,
        controls = listOf(EffectParamKind.COLOR, EffectParamKind.INTENSITY, EffectParamKind.OPACITY, EffectParamKind.SIZE, EffectParamKind.ANGLE, EffectParamKind.BLUR, EffectParamKind.CENTER_X, EffectParamKind.CENTER_Y, EffectParamKind.BLEND_MODE)
    ),
    GLOW_LINES(
        category = VisualEffectCategory.LIGHTING,
        labelRes = R.string.fx_glow_lines,
        descriptionRes = R.string.fx_desc_glow_lines,
        defaultBlendMode = LayerBlendMode.SCREEN,
        supportsPositioning = true,
        supportsColor = true,
        controls = listOf(EffectParamKind.COLOR, EffectParamKind.INTENSITY, EffectParamKind.OPACITY, EffectParamKind.SIZE, EffectParamKind.ANGLE, EffectParamKind.BLUR, EffectParamKind.CENTER_X, EffectParamKind.CENTER_Y, EffectParamKind.BLEND_MODE)
    ),
    SOFT_LIGHT(
        category = VisualEffectCategory.LIGHTING,
        labelRes = R.string.fx_soft_light,
        descriptionRes = R.string.fx_desc_soft_light,
        defaultBlendMode = LayerBlendMode.SOFT_LIGHT,
        supportsPositioning = true,
        supportsColor = true,
        controls = listOf(EffectParamKind.COLOR, EffectParamKind.INTENSITY, EffectParamKind.OPACITY, EffectParamKind.SIZE, EffectParamKind.BLUR, EffectParamKind.CENTER_X, EffectParamKind.CENTER_Y, EffectParamKind.BLEND_MODE)
    ),
    SPOTLIGHT(
        category = VisualEffectCategory.LIGHTING,
        labelRes = R.string.fx_spotlight,
        descriptionRes = R.string.fx_desc_spotlight,
        defaultBlendMode = LayerBlendMode.OVERLAY,
        supportsPositioning = true,
        supportsColor = true,
        controls = listOf(EffectParamKind.COLOR, EffectParamKind.INTENSITY, EffectParamKind.OPACITY, EffectParamKind.SIZE, EffectParamKind.ANGLE, EffectParamKind.FEATHER, EffectParamKind.CENTER_X, EffectParamKind.CENTER_Y, EffectParamKind.BLEND_MODE)
    ),
    AMBIENT_LIGHTING(
        category = VisualEffectCategory.LIGHTING,
        labelRes = R.string.fx_ambient_lighting,
        descriptionRes = R.string.fx_desc_ambient_lighting,
        defaultBlendMode = LayerBlendMode.SOFT_LIGHT,
        supportsColor = true,
        controls = listOf(EffectParamKind.COLOR, EffectParamKind.INTENSITY, EffectParamKind.OPACITY, EffectParamKind.BLUR, EffectParamKind.BLEND_MODE)
    ),
    RGB_LIGHTING(
        category = VisualEffectCategory.LIGHTING,
        labelRes = R.string.fx_rgb_lighting,
        descriptionRes = R.string.fx_desc_rgb_lighting,
        defaultBlendMode = LayerBlendMode.SCREEN,
        supportsColor = true,
        controls = listOf(EffectParamKind.COLOR, EffectParamKind.INTENSITY, EffectParamKind.OPACITY, EffectParamKind.SIZE, EffectParamKind.ANGLE, EffectParamKind.BLUR, EffectParamKind.BLEND_MODE)
    ),

    // --- PART 04: CINEMATIC EFFECTS (12) ---
    CINEMATIC_COLOR_GRADING(
        category = VisualEffectCategory.CINEMATIC,
        labelRes = R.string.fx_color_grading,
        descriptionRes = R.string.fx_desc_color_grading,
        controls = listOf(
            EffectParamKind.INTENSITY,
            EffectParamKind.TEMPERATURE,
            EffectParamKind.TINT,
            EffectParamKind.EXPOSURE,
            EffectParamKind.CONTRAST,
            EffectParamKind.HIGHLIGHTS,
            EffectParamKind.SHADOWS,
            EffectParamKind.SATURATION,
            EffectParamKind.VIBRANCE,
            EffectParamKind.OPACITY
        )
    ),
    RGB_SPLIT(
        category = VisualEffectCategory.CINEMATIC,
        labelRes = R.string.fx_rgb_split,
        descriptionRes = R.string.fx_desc_rgb_split,
        controls = listOf(EffectParamKind.RED_OFFSET, EffectParamKind.GREEN_OFFSET, EffectParamKind.BLUE_OFFSET, EffectParamKind.ANGLE, EffectParamKind.INTENSITY, EffectParamKind.OPACITY)
    ),
    GLITCH(
        category = VisualEffectCategory.CINEMATIC,
        labelRes = R.string.fx_glitch,
        descriptionRes = R.string.fx_desc_glitch,
        controls = listOf(EffectParamKind.INTENSITY, EffectParamKind.DISTANCE, EffectParamKind.SIZE, EffectParamKind.OPACITY)
    ),
    DOUBLE_EXPOSURE(
        category = VisualEffectCategory.CINEMATIC,
        labelRes = R.string.fx_double_exposure,
        descriptionRes = R.string.fx_desc_double_exposure,
        defaultBlendMode = LayerBlendMode.SCREEN,
        supportsOverlayTargets = false,
        supportsPositioning = true,
        controls = listOf(EffectParamKind.INTENSITY, EffectParamKind.OPACITY, EffectParamKind.SIZE, EffectParamKind.ANGLE, EffectParamKind.CENTER_X, EffectParamKind.CENTER_Y, EffectParamKind.BLEND_MODE)
    ),
    FILM_GRAIN(
        category = VisualEffectCategory.CINEMATIC,
        labelRes = R.string.fx_film_grain,
        descriptionRes = R.string.fx_desc_film_grain,
        controls = listOf(EffectParamKind.INTENSITY, EffectParamKind.SIZE, EffectParamKind.CONTRAST, EffectParamKind.OPACITY)
    ),
    VINTAGE(
        category = VisualEffectCategory.CINEMATIC,
        labelRes = R.string.fx_vintage,
        descriptionRes = R.string.fx_desc_vintage,
        controls = listOf(EffectParamKind.INTENSITY, EffectParamKind.FADE, EffectParamKind.TEMPERATURE, EffectParamKind.STRENGTH, EffectParamKind.OPACITY)
    ),
    RETRO(
        category = VisualEffectCategory.CINEMATIC,
        labelRes = R.string.fx_retro,
        descriptionRes = R.string.fx_desc_retro,
        controls = listOf(EffectParamKind.INTENSITY, EffectParamKind.SATURATION, EffectParamKind.FADE, EffectParamKind.CONTRAST, EffectParamKind.OPACITY)
    ),
    VIGNETTE(
        category = VisualEffectCategory.CINEMATIC,
        labelRes = R.string.fx_vignette,
        descriptionRes = R.string.fx_desc_vignette,
        supportsColor = true,
        controls = listOf(EffectParamKind.STRENGTH, EffectParamKind.RADIUS, EffectParamKind.FEATHER, EffectParamKind.ROUNDNESS, EffectParamKind.COLOR, EffectParamKind.OPACITY)
    ),
    CHROMATIC_ABERRATION(
        category = VisualEffectCategory.CINEMATIC,
        labelRes = R.string.fx_chromatic_aberration,
        descriptionRes = R.string.fx_desc_chromatic_aberration,
        supportsOverlayTargets = false,
        controls = listOf(EffectParamKind.INTENSITY, EffectParamKind.RADIUS, EffectParamKind.RED_OFFSET, EffectParamKind.BLUE_OFFSET, EffectParamKind.OPACITY)
    ),
    NOISE(
        category = VisualEffectCategory.CINEMATIC,
        labelRes = R.string.fx_noise,
        descriptionRes = R.string.fx_desc_noise,
        controls = listOf(EffectParamKind.INTENSITY, EffectParamKind.SATURATION, EffectParamKind.OPACITY)
    ),
    COLOR_TINT(
        category = VisualEffectCategory.CINEMATIC,
        labelRes = R.string.fx_color_tint,
        descriptionRes = R.string.fx_desc_color_tint,
        defaultBlendMode = LayerBlendMode.OVERLAY,
        supportsColor = true,
        controls = listOf(EffectParamKind.COLOR, EffectParamKind.INTENSITY, EffectParamKind.OPACITY, EffectParamKind.BLEND_MODE)
    ),
    FADE(
        category = VisualEffectCategory.CINEMATIC,
        labelRes = R.string.fx_fade,
        descriptionRes = R.string.fx_desc_fade,
        controls = listOf(EffectParamKind.INTENSITY, EffectParamKind.FADE, EffectParamKind.CONTRAST, EffectParamKind.OPACITY)
    );

    fun defaultParams(): EffectParams {
        val defaultColor = when (this) {
            LENS_FLARE, LIGHT_RAYS, LIGHT_LEAKS -> 0xFFFFB74D.toInt()
            NEON_GLOW -> 0xFF00E5FF.toInt()
            LIGHTNING_OVERLAY -> 0xFF7DD3FC.toInt()
            GLOW_LINES -> 0xFFFF525A.toInt()
            SOFT_LIGHT -> 0xFFFFE0B2.toInt()
            SPOTLIGHT -> 0xFFFFFFFF.toInt()
            AMBIENT_LIGHTING -> 0xFF8B5CF6.toInt()
            RGB_LIGHTING -> 0xFFEC3874.toInt()
            VIGNETTE -> Color.BLACK
            COLOR_TINT -> 0xFFFF6E40.toInt()
            else -> 0xFFFF525A.toInt()
        }
        return when (this) {
            CINEMATIC_COLOR_GRADING -> EffectParams(
                intensity = 80f,
                temperature = 14f,
                tint = -4f,
                exposure = 6f,
                contrast = 18f,
                highlights = -12f,
                shadows = 16f,
                saturation = 12f,
                vibrance = 24f,
                colorInt = defaultColor
            )
            RGB_SPLIT -> EffectParams(
                intensity = 75f,
                redOffset = 18f,
                greenOffset = 0f,
                blueOffset = -18f,
                angle = 15f,
                colorInt = defaultColor
            )
            DOUBLE_EXPOSURE -> EffectParams(
                intensity = 65f,
                opacity = 72f,
                size = 62f,
                angle = 6f,
                centerX = 0.56f,
                centerY = 0.46f,
                colorInt = defaultColor
            )
            VIGNETTE -> EffectParams(
                intensity = 65f,
                strength = 68f,
                radius = 52f,
                feather = 45f,
                roundness = 75f,
                colorInt = defaultColor
            )
            TILT_SHIFT -> EffectParams(
                intensity = 75f,
                strength = 65f,
                radius = 28f,
                feather = 36f,
                angle = 0f,
                centerY = 0.5f,
                colorInt = defaultColor
            )
            BACKGROUND_BLUR -> EffectParams(
                intensity = 75f,
                strength = 72f,
                radius = 38f,
                feather = 35f,
                maskRefinement = 60f,
                centerX = 0.5f,
                centerY = 0.46f,
                colorInt = defaultColor
            )
            else -> EffectParams(
                intensity = 68f,
                colorInt = defaultColor
            )
        }
    }
}

data class EffectParams(
    val intensity: Float = 68f,
    val opacity: Float = 100f,
    val radius: Float = 36f,
    val distance: Float = 32f,
    val angle: Float = 25f,
    val strength: Float = 68f,
    val feather: Float = 35f,
    val threshold: Float = 45f,
    val maskRefinement: Float = 55f,
    val centerX: Float = 0.5f,
    val centerY: Float = 0.5f,
    val size: Float = 55f,
    val blur: Float = 30f,
    val colorInt: Int = 0xFFFF525A.toInt(),
    val temperature: Float = 0f,
    val tint: Float = 0f,
    val exposure: Float = 0f,
    val contrast: Float = 0f,
    val highlights: Float = 0f,
    val shadows: Float = 0f,
    val saturation: Float = 0f,
    val vibrance: Float = 0f,
    val roundness: Float = 75f,
    val redOffset: Float = 16f,
    val greenOffset: Float = 0f,
    val blueOffset: Float = -16f,
    val fade: Float = 28f
)

enum class MaskToolMode(@StringRes val labelRes: Int) {
    BRUSH(R.string.mask_tool_brush),
    ERASER(R.string.mask_tool_eraser),
    LINEAR_GRADIENT(R.string.mask_tool_linear),
    RADIAL_GRADIENT(R.string.mask_tool_radial)
}

enum class MaskGradientMode {
    NONE,
    LINEAR,
    RADIAL
}

data class MaskPoint(
    val x: Float,
    val y: Float
)

data class MaskStroke(
    val points: List<MaskPoint>,
    val isEraser: Boolean = false,
    val brushSizeRatio: Float = 0.08f,
    val hardness: Float = 0.65f,
    val flow: Float = 0.85f
)

data class EffectMaskConfig(
    val strokes: List<MaskStroke> = emptyList(),
    val gradientMode: MaskGradientMode = MaskGradientMode.NONE,
    val gradStartX: Float = 0.2f,
    val gradStartY: Float = 0.2f,
    val gradEndX: Float = 0.8f,
    val gradEndY: Float = 0.8f,
    val inverted: Boolean = false,
    val feather: Float = 20f,
    val opacity: Float = 100f
) {
    fun hasActiveMask(): Boolean =
        strokes.isNotEmpty() || gradientMode != MaskGradientMode.NONE || inverted
}

data class AppliedEffectNode(
    val id: String = "fx_${UUID.randomUUID()}",
    val type: VisualEffectType,
    val enabled: Boolean = true,
    val blendMode: LayerBlendMode = type.defaultBlendMode,
    val targetLayerId: String = EditorLayerItem.LAYER_MAIN_IMAGE_ID,
    val params: EffectParams = type.defaultParams(),
    val mask: EffectMaskConfig = EffectMaskConfig()
) {
    fun withReset(): AppliedEffectNode = copy(
        enabled = true,
        blendMode = type.defaultBlendMode,
        params = type.defaultParams(),
        mask = EffectMaskConfig()
    )
}
