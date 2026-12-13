package com.pixora.studio.models

import androidx.annotation.StringRes
import com.pixora.studio.R

enum class ExportResolutionPreset(
    @StringRes val labelRes: Int,
    val baseWidth: Int,
    val baseHeight: Int
) {
    ORIGINAL(R.string.export_preset_original, 0, 0),
    SD(R.string.export_preset_sd, 700, 1800),
    HD(R.string.export_preset_hd, 1280, 1920),
    FULL_HD(R.string.export_preset_fhd, 1920, 1080),
    QHD_2K(R.string.export_preset_2k, 2560, 1440),
    ULTRA_HD(R.string.export_preset_uhd, 3840, 2160),
    CUSTOM(R.string.export_preset_custom, 1080, 1080)
}

enum class ExportAspectPolicy(@StringRes val labelRes: Int) {
    PRESERVE_ASPECT(R.string.export_aspect_preserve),
    FIT_CANVAS(R.string.export_aspect_fit),
    CROP_TO_FILL(R.string.export_aspect_crop)
}

enum class ExportQualityPreset(
    @StringRes val labelRes: Int,
    val qualityValue: Int
) {
    LOW(R.string.export_quality_low, 45),
    MEDIUM(R.string.export_quality_medium, 70),
    HIGH(R.string.export_quality_high, 88),
    MAXIMUM(R.string.export_quality_max, 100),
    CUSTOM(R.string.export_quality_custom, 92)
}

enum class ExportColorSpaceOption(@StringRes val labelRes: Int) {
    SRGB(R.string.export_cs_srgb),
    DISPLAY_P3(R.string.export_cs_p3)
}

enum class ExportScope {
    CANVAS,
    SELECTED_OBJECT
}

enum class ExportStage {
    PREPARING,
    RENDERING,
    ENCODING,
    SAVING
}

data class ExportProgress(
    val stage: ExportStage,
    val percent: Int
)

data class ExportMemoryAssessment(
    val width: Int,
    val height: Int,
    val estimatedPeakMb: Long,
    val isBlocked: Boolean,
    val isHighResolutionWarning: Boolean
)

data class ExportSettings(
    val format: ExportFormat = ExportFormat.PNG,
    val resolutionPreset: ExportResolutionPreset = ExportResolutionPreset.ORIGINAL,
    val isLandscapeVariant: Boolean = false,
    val customWidth: Int = 1080,
    val customHeight: Int = 1080,
    val lockAspectRatio: Boolean = true,
    val aspectPolicy: ExportAspectPolicy = ExportAspectPolicy.PRESERVE_ASPECT,
    val qualityPreset: ExportQualityPreset = ExportQualityPreset.HIGH,
    val quality: Int = 92,
    val preserveTransparency: Boolean = true,
    val dpi: Int = 300,
    val colorSpace: ExportColorSpaceOption = ExportColorSpaceOption.SRGB,
    val fileName: String = "",
    val scope: ExportScope = ExportScope.CANVAS,
    val selectedLayerId: String? = null,
    val solidBackgroundFallbackColor: Int = android.graphics.Color.WHITE
)

