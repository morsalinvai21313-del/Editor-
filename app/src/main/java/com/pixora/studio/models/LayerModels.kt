package com.pixora.studio.models

import androidx.annotation.StringRes
import com.pixora.studio.R

enum class LayerLockMode(@StringRes val labelRes: Int) {
    NONE(R.string.lock_mode_none),
    POSITION(R.string.lock_mode_position),
    TRANSFORM(R.string.lock_mode_transform),
    EDIT(R.string.lock_mode_edit),
    ALL(R.string.lock_mode_all);

    fun isLocked(): Boolean = this != NONE
    fun blocksMove(): Boolean = this == POSITION || this == TRANSFORM || this == ALL
    fun blocksTransform(): Boolean = this == TRANSFORM || this == ALL
    fun blocksEdit(): Boolean = this == EDIT || this == ALL
}

data class LayerGroup(
    val id: String,
    val name: String,
    val isVisible: Boolean = true,
    val lockMode: LayerLockMode = LayerLockMode.NONE,
    val opacity: Float = 1f,
    val isCollapsed: Boolean = false,
    val scale: Float = 1f,
    val rotationDegrees: Float = 0f,
    val parentGroupId: String? = null
) {
    val isLocked: Boolean get() = lockMode.isLocked()
}

data class ImageOverlayLayer(
    val id: String,
    val customName: String? = null,
    val cachedImagePath: String,
    val x: Float = 0.5f,
    val y: Float = 0.5f,
    val widthRatio: Float = 0.42f,
    val heightRatio: Float = 0.42f,
    val rotationDegrees: Float = 0f,
    val opacity: Float = 1f,
    val blendMode: LayerBlendMode = LayerBlendMode.NORMAL,
    val aspectLocked: Boolean = true,
    val isVisible: Boolean = true,
    val lockMode: LayerLockMode = LayerLockMode.NONE,
    val parentGroupId: String? = null,
    val adjustments: AdjustmentState = AdjustmentState(),
    val filter: FilterState = FilterState(),
    val cropRect: NormalizedRect = NormalizedRect(),
    val straightenDegrees: Float = 0f,
    val flipHorizontal: Boolean = false,
    val flipVertical: Boolean = false,
    val shadow: TextShadowStyle = TextShadowStyle(enabled = false)
) {
    val isLocked: Boolean get() = lockMode.isLocked()
}
