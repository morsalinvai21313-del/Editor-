package com.pixora.studio.models

import android.graphics.Color
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import com.pixora.studio.R

enum class StickerFormat(val extension: String, val label: String) {
    VECTOR_DRAWABLE("xml", "VECTOR"),
    PNG("png", "PNG"),
    WEBP("webp", "WEBP"),
    JPEG("jpg", "JPEG"),
    SVG("svg", "SVG")
}

enum class StickerSourceType {
    BUNDLED_DRAWABLE,
    ASSET_FILE,
    IMPORTED_FILE
}

enum class StickerFilterTab {
    ALL,
    POPULAR,
    RECENTLY_ADDED,
    RECENT,
    FAVORITES,
    MY_STICKERS,
    IMPORTED,
    PACKS
}

data class StickerCategory(
    val id: String,
    val name: String,
    val tags: List<String> = emptyList(),
    val sortOrder: Int = 0
)

data class StickerLibraryAsset(
    val id: String,
    val name: String,
    val categoryId: String,
    val filePath: String? = null,
    val drawableName: String? = null,
    @DrawableRes val drawableRes: Int = 0,
    val format: StickerFormat = StickerFormat.VECTOR_DRAWABLE,
    val sourceType: StickerSourceType = StickerSourceType.BUNDLED_DRAWABLE,
    val tags: List<String> = emptyList(),
    val thumbnailPath: String? = null,
    val isFavorite: Boolean = false,
    val importDateMillis: Long = 0L,
    val hasTransparency: Boolean = true,
    val widthPx: Int = 512,
    val heightPx: Int = 512,
    val sizeBytes: Long = 0L
) {
    val isImported: Boolean get() = sourceType == StickerSourceType.IMPORTED_FILE
}

data class StickerPack(
    val id: String,
    val name: String,
    val stickerIds: List<String> = emptyList(),
    val createdAtMillis: Long = System.currentTimeMillis(),
    val updatedAtMillis: Long = System.currentTimeMillis()
)

data class StickerUsageEntry(
    val stickerId: String,
    val lastUsedMillis: Long,
    val useCount: Int = 1
)

data class StickerColorAdjustment(
    val tintColor: Int = 0xFFFF525A.toInt(),
    val tintIntensity: Float = 0f,      // 0f..1f
    val brightness: Float = 0f,         // -100f..100f
    val contrast: Float = 0f,           // -100f..100f
    val saturation: Float = 0f          // -100f..100f
) {
    fun isDefault(): Boolean =
        tintIntensity <= 0.01f &&
            kotlin.math.abs(brightness) <= 0.5f &&
            kotlin.math.abs(contrast) <= 0.5f &&
            kotlin.math.abs(saturation) <= 0.5f
}

enum class FrameCategory(@StringRes val labelRes: Int) {
    DECORATIVE(R.string.frames_cat_decorative),
    FLORAL(R.string.frames_cat_floral),
    GAMING(R.string.frames_cat_gaming),
    NEON(R.string.frames_cat_neon),
    MINIMAL(R.string.frames_cat_minimal),
    ROUNDED(R.string.frames_cat_rounded),
    ARTISTIC(R.string.frames_cat_artistic),
    CUSTOM(R.string.frames_cat_custom)
}

data class FramePresetDefinition(
    val id: String,
    val name: String,
    val category: FrameCategory,
    val defaultPrimaryColor: Int = Color.WHITE,
    val defaultSecondaryColor: Int = 0xFFFF525A.toInt(),
    val defaultThicknessPx: Float = 12f,
    val defaultCornerRadiusDp: Float = 18f
)

data class StickerFrameStyle(
    val category: FrameCategory = FrameCategory.MINIMAL,
    val presetId: String = "frame_minimal_clean",
    val primaryColor: Int = Color.WHITE,
    val secondaryColor: Int = 0xFFFF525A.toInt(),
    val thicknessPx: Float = 12f,
    val cornerRadiusDp: Float = 18f
)

data class StudioCategoryCollection(
    val id: String,
    val name: String,
    val categoryIds: List<String>,
    val keywords: List<String> = emptyList()
)

fun interface StickerSemanticSearchProvider {
    fun scoreMatch(
        query: String,
        sticker: StickerLibraryAsset,
        categoryName: String
    ): Float
}

