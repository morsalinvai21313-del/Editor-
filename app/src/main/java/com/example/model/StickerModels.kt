package com.example.model

import androidx.annotation.DrawableRes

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
