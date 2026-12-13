package com.pixora.studio.models

import android.graphics.Color
import androidx.annotation.StringRes
import com.pixora.studio.R
import java.util.UUID

object PixoraProjectConstants {
    const val CURRENT_PROJECT_VERSION = 2
    const val MIN_SUPPORTED_PROJECT_VERSION = 1
    const val PROJECT_FILE_EXTENSION = "pxproj"
    const val PIXPRJ_FILE_EXTENSION = "pixprj"
    const val LEGACY_FILE_EXTENSION = "pixora"
    val SUPPORTED_PROJECT_EXTENSIONS = setOf(
        PROJECT_FILE_EXTENSION,
        PIXPRJ_FILE_EXTENSION,
        LEGACY_FILE_EXTENSION
    )
    const val MIN_CANVAS_DIMENSION = 16
    const val MAX_CANVAS_DIMENSION = 16384
    const val PROJECT_MIME_TYPE = "application/octet-stream"
    const val PROJECT_ZIP_MIME_TYPE = "application/zip"
    const val SCHEMA_ID = "pixora.project.v2"
    const val LEGACY_SCHEMA_ID = "pixora.project.v1"
}

enum class PixoraCanvasPreset(
    @StringRes val labelRes: Int,
    val ratioLabel: String,
    val defaultWidth: Int,
    val defaultHeight: Int
) {
    SQUARE_1_1(R.string.canvas_preset_1_1, "1:1", 1080, 1080),
    PORTRAIT_4_5(R.string.canvas_preset_4_5, "4:5", 1080, 1350),
    PORTRAIT_3_4(R.string.canvas_preset_3_4, "3:4", 1200, 1600),
    STORY_9_16(R.string.canvas_preset_9_16, "9:16", 1080, 1920),
    WIDE_16_9(R.string.canvas_preset_16_9, "16:9", 1920, 1080),
    CUSTOM(R.string.canvas_preset_custom, "Custom", 1080, 1080)
}

enum class PixoraCanvasBgOption(
    @StringRes val labelRes: Int,
    val colorInt: Int,
    val isTransparent: Boolean
) {
    TRANSPARENT(R.string.canvas_bg_transparent, Color.TRANSPARENT, true),
    DARK_OBSIDIAN(R.string.canvas_bg_dark, 0xFF0A0A0C.toInt(), false),
    PURE_WHITE(R.string.canvas_bg_white, Color.WHITE, false),
    WARM_CREAM(R.string.canvas_bg_cream, 0xFFF5EFE6.toInt(), false),
    CUSTOM(R.string.canvas_bg_custom, 0xFF18181C.toInt(), false)
}

data class PixoraProjectConfig(
    val projectId: String = "proj_${UUID.randomUUID()}",
    val projectName: String = "Untitled Project",
    val canvasWidth: Int = 1080,
    val canvasHeight: Int = 1080,
    val preset: PixoraCanvasPreset = PixoraCanvasPreset.SQUARE_1_1,
    val backgroundColor: Int = Color.TRANSPARENT,
    val isTransparentBackground: Boolean = true
)

data class PixoraFontRecord(
    val fontId: String,
    val displayName: String,
    val sourceType: String,
    val filePath: String? = null
)

data class PixoraProjectDocument(
    val projectId: String = "proj_${UUID.randomUUID()}",
    val projectName: String = "Untitled Project",
    val projectVersion: Int = PixoraProjectConstants.CURRENT_PROJECT_VERSION,
    val isBlankCanvas: Boolean = true,
    val canvasWidth: Int = 1080,
    val canvasHeight: Int = 1080,
    val canvasBackgroundColor: Int = Color.TRANSPARENT,
    val isTransparentCanvas: Boolean = true,
    val sourceUriString: String? = null,
    val sourceDrawableRes: Int? = null,
    val cachedSourceFilePath: String? = null,
    val snapshot: EditorSnapshot = EditorSnapshot(),
    val fontsUsed: List<PixoraFontRecord> = emptyList(),
    val createdAtMillis: Long = System.currentTimeMillis(),
    val updatedAtMillis: Long = System.currentTimeMillis(),
    val extraMetadataJson: String? = null
)

data class PixoraProjectSummary(
    val projectId: String,
    val projectName: String,
    val filePath: String,
    val canvasWidth: Int,
    val canvasHeight: Int,
    val layerCount: Int,
    val isBlankCanvas: Boolean,
    val updatedAtMillis: Long,
    val createdAtMillis: Long = updatedAtMillis,
    val thumbnailPath: String? = null,
    val fileType: String = ".${PixoraProjectConstants.PROJECT_FILE_EXTENSION}",
    val fileSizeBytes: Long = 0L
)

data class PixoraProjectLoadResult(
    val document: PixoraProjectDocument,
    val warnings: List<String> = emptyList()
)
