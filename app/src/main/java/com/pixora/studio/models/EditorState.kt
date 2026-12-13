package com.pixora.studio.models

import android.graphics.Color
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import com.pixora.studio.R

data class NormalizedRect(
    val left: Float = 0f,
    val top: Float = 0f,
    val right: Float = 1f,
    val bottom: Float = 1f
) {
    val width: Float get() = (right - left).coerceAtLeast(0.05f)
    val height: Float get() = (bottom - top).coerceAtLeast(0.05f)

    fun isFull(): Boolean = left <= 0.001f && top <= 0.001f && right >= 0.999f && bottom >= 0.999f
}

enum class CropAspectRatio(
    @StringRes val labelRes: Int,
    val ratio: Float?
) {
    FREE(R.string.crop_free, null),
    ORIGINAL(R.string.crop_original, -1f), // Resolved dynamically from active image aspect ratio
    RATIO_1_1(R.string.crop_1_1, 1f),
    RATIO_4_5(R.string.crop_4_5, 4f / 5f),
    RATIO_3_4(R.string.crop_3_4, 3f / 4f),
    RATIO_16_9(R.string.crop_16_9, 16f / 9f),
    RATIO_9_16(R.string.crop_9_16, 9f / 16f)
}

data class TransformState(
    val rotationDegrees: Int = 0,
    val straightenDegrees: Float = 0f,
    val flipHorizontal: Boolean = false,
    val flipVertical: Boolean = false,
    val cropRect: NormalizedRect = NormalizedRect(),
    val aspectRatio: CropAspectRatio = CropAspectRatio.FREE
) {
    fun isDefault(): Boolean =
        rotationDegrees % 360 == 0 &&
            straightenDegrees == 0f &&
            !flipHorizontal &&
            !flipVertical &&
            cropRect.isFull()
}

enum class AdjustmentType(
    @StringRes val labelRes: Int,
    val min: Float,
    val max: Float,
    val defaultValue: Float = 0f
) {
    BRIGHTNESS(R.string.adj_brightness, -100f, 100f),
    CONTRAST(R.string.adj_contrast, -100f, 100f),
    SATURATION(R.string.adj_saturation, -100f, 100f),
    EXPOSURE(R.string.adj_exposure, -100f, 100f),
    TEMPERATURE(R.string.adj_temperature, -100f, 100f),
    TINT(R.string.adj_tint, -100f, 100f),
    HIGHLIGHTS(R.string.adj_highlights, -100f, 100f),
    SHADOWS(R.string.adj_shadows, -100f, 100f),
    SHARPNESS(R.string.adj_sharpness, 0f, 100f),
    CLARITY(R.string.adj_clarity, -100f, 100f),
    VIBRANCE(R.string.adj_vibrance, -100f, 100f),
    VIGNETTE(R.string.adj_vignette, 0f, 100f)
}

data class AdjustmentState(
    val brightness: Float = 0f,
    val contrast: Float = 0f,
    val saturation: Float = 0f,
    val temperature: Float = 0f,
    val tint: Float = 0f,
    val exposure: Float = 0f,
    val highlights: Float = 0f,
    val shadows: Float = 0f,
    val sharpness: Float = 0f,
    val clarity: Float = 0f,
    val vibrance: Float = 0f,
    val vignette: Float = 0f
) {
    fun getValue(type: AdjustmentType): Float = when (type) {
        AdjustmentType.BRIGHTNESS -> brightness
        AdjustmentType.CONTRAST -> contrast
        AdjustmentType.SATURATION -> saturation
        AdjustmentType.TEMPERATURE -> temperature
        AdjustmentType.TINT -> tint
        AdjustmentType.EXPOSURE -> exposure
        AdjustmentType.HIGHLIGHTS -> highlights
        AdjustmentType.SHADOWS -> shadows
        AdjustmentType.SHARPNESS -> sharpness
        AdjustmentType.CLARITY -> clarity
        AdjustmentType.VIBRANCE -> vibrance
        AdjustmentType.VIGNETTE -> vignette
    }

    fun withValue(type: AdjustmentType, value: Float): AdjustmentState {
        val clamped = value.coerceIn(type.min, type.max)
        return when (type) {
            AdjustmentType.BRIGHTNESS -> copy(brightness = clamped)
            AdjustmentType.CONTRAST -> copy(contrast = clamped)
            AdjustmentType.SATURATION -> copy(saturation = clamped)
            AdjustmentType.TEMPERATURE -> copy(temperature = clamped)
            AdjustmentType.TINT -> copy(tint = clamped)
            AdjustmentType.EXPOSURE -> copy(exposure = clamped)
            AdjustmentType.HIGHLIGHTS -> copy(highlights = clamped)
            AdjustmentType.SHADOWS -> copy(shadows = clamped)
            AdjustmentType.SHARPNESS -> copy(sharpness = clamped)
            AdjustmentType.CLARITY -> copy(clarity = clamped)
            AdjustmentType.VIBRANCE -> copy(vibrance = clamped)
            AdjustmentType.VIGNETTE -> copy(vignette = clamped)
        }
    }

    fun isDefault(): Boolean =
        brightness == 0f &&
            contrast == 0f &&
            saturation == 0f &&
            temperature == 0f &&
            tint == 0f &&
            exposure == 0f &&
            highlights == 0f &&
            shadows == 0f &&
            sharpness == 0f &&
            clarity == 0f &&
            vibrance == 0f &&
            vignette == 0f
}

enum class FilterPreset(@StringRes val labelRes: Int) {
    ORIGINAL(R.string.filter_original),
    NATURAL(R.string.filter_natural),
    WARM(R.string.filter_warm),
    COOL(R.string.filter_cool),
    VINTAGE(R.string.filter_vintage),
    CINEMATIC(R.string.filter_cinematic),
    BW(R.string.filter_bw),
    DRAMATIC(R.string.filter_dramatic),
    SOFT(R.string.filter_soft),
    PORTRAIT(R.string.filter_portrait),
    CUSTOM(R.string.filter_custom)
}

data class CustomFilterPreset(
    val id: String,
    val name: String,
    val matrixValues: List<Float>
)

data class FilterState(
    val preset: FilterPreset = FilterPreset.ORIGINAL,
    val intensity: Float = 100f,
    val customPresetId: String? = null,
    val customMatrix: List<Float>? = null
) {
    fun isDefault(): Boolean =
        intensity <= 0f ||
            (preset == FilterPreset.ORIGINAL && customMatrix == null) ||
            (preset == FilterPreset.CUSTOM && customMatrix == null)
}

enum class EffectType(@StringRes val labelRes: Int) {
    BLUR(R.string.eff_blur),
    VIGNETTE(R.string.eff_vignette),
    GRAIN(R.string.eff_grain),
    SOFT_GLOW(R.string.eff_soft_glow)
}

data class EffectsState(
    val blur: Float = 0f,
    val vignette: Float = 0f,
    val grain: Float = 0f,
    val softGlow: Float = 0f
) {
    fun getValue(type: EffectType): Float = when (type) {
        EffectType.BLUR -> blur
        EffectType.VIGNETTE -> vignette
        EffectType.GRAIN -> grain
        EffectType.SOFT_GLOW -> softGlow
    }

    fun withValue(type: EffectType, value: Float): EffectsState {
        val clamped = value.coerceIn(0f, 100f)
        return when (type) {
            EffectType.BLUR -> copy(blur = clamped)
            EffectType.VIGNETTE -> copy(vignette = clamped)
            EffectType.GRAIN -> copy(grain = clamped)
            EffectType.SOFT_GLOW -> copy(softGlow = clamped)
        }
    }

    fun isDefault(): Boolean = blur == 0f && vignette == 0f && grain == 0f && softGlow == 0f
}


data class StickerOverlayLayer(
    val id: String,
    val customName: String? = null,
    val assetId: String? = null,
    val assetPath: String? = null,
    val assetFormat: StickerFormat = StickerFormat.VECTOR_DRAWABLE,
    @DrawableRes val drawableRes: Int = 0,
    @StringRes val labelRes: Int = 0,
    val x: Float = 0.5f,
    val y: Float = 0.5f,
    val scale: Float = 0.22f,
    val widthRatio: Float = scale,
    val heightRatio: Float = scale,
    val rotationDegrees: Float = 0f,
    val flipHorizontal: Boolean = false,
    val flipVertical: Boolean = false,
    val opacity: Float = 1f,
    val aspectLocked: Boolean = true,
    val shadow: TextShadowStyle = TextShadowStyle(enabled = false),
    val glow: ShapeGlowStyle = ShapeGlowStyle(),
    val outline: TextOutlineStyle = TextOutlineStyle(enabled = false),
    val emboss: ShapeEmbossStyle = ShapeEmbossStyle(),
    val extrusion3d: Text3DStyle = Text3DStyle(enabled = false),
    val blurRadius: Float = 0f,
    val colorAdjustment: StickerColorAdjustment = StickerColorAdjustment(),
    val frameStyle: StickerFrameStyle? = null,
    val blendMode: LayerBlendMode = LayerBlendMode.NORMAL,
    val isVisible: Boolean = true,
    val isLocked: Boolean = false,
    val lockMode: LayerLockMode = LayerLockMode.NONE,
    val parentGroupId: String? = null
) {
    val effectiveLockMode: LayerLockMode
        get() = if (lockMode != LayerLockMode.NONE) lockMode else if (isLocked) LayerLockMode.ALL else LayerLockMode.NONE
}

data class MergedOverlayLayer(
    val id: String,
    val customName: String,
    val bakedPngPath: String,
    val x: Float = 0.5f,
    val y: Float = 0.5f,
    val widthRatio: Float = 1f,
    val heightRatio: Float = 1f,
    val rotationDegrees: Float = 0f,
    val opacity: Float = 1f,
    val blendMode: LayerBlendMode = LayerBlendMode.NORMAL,
    val aspectLocked: Boolean = true,
    val isVisible: Boolean = true,
    val isLocked: Boolean = false,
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
    val effectiveLockMode: LayerLockMode
        get() = if (lockMode != LayerLockMode.NONE) lockMode else if (isLocked) LayerLockMode.ALL else LayerLockMode.NONE
}

enum class BackgroundMode {
    TRANSPARENT, NONE, SOLID, CUSTOM_COLOR, GRADIENT, IMAGE
}

enum class BackgroundGradientType {
    LINEAR, RADIAL, ANGULAR
}

enum class BackgroundScaleMode {
    FIT, FILL, STRETCH, CENTER
}

data class BackgroundGradientStop(
    val colorInt: Int,
    val position: Float
)

data class BackgroundTextureConfig(
    val textureId: String = "",
    val scale: Float = 1f,
    val offsetX: Float = 0f,
    val offsetY: Float = 0f,
    val rotationDegrees: Float = 0f,
    val opacity: Float = 0.85f,
    val tintColor: Int = Color.TRANSPARENT
)

enum class BackgroundGradientPreset(
    val startColor: Int,
    val endColor: Int,
    val label: String
) {
    CORAL_SUNSET(0xFFFF5E4D.toInt(), 0xFFEC3874.toInt(), "Coral"),
    MIDNIGHT_VIOLET(0xFF1F1638.toInt(), 0xFF8B5CF6.toInt(), "Violet"),
    OCEAN_TEAL(0xFF0F2027.toInt(), 0xFF2C778D.toInt(), "Ocean"),
    GOLDEN_HOUR(0xFF3E2723.toInt(), 0xFFFF9800.toInt(), "Golden"),
    OBSIDIAN_MIST(0xFF0A0A0C.toInt(), 0xFF2D2D36.toInt(), "Charcoal")
}

data class BackgroundState(
    val mode: BackgroundMode = BackgroundMode.TRANSPARENT,
    val solidColor: Int = Color.TRANSPARENT,
    val gradientPreset: BackgroundGradientPreset = BackgroundGradientPreset.CORAL_SUNSET,
    val useCustomGradient: Boolean = false,
    val customGradientStartColor: Int = 0xFFFF5E4D.toInt(),
    val customGradientEndColor: Int = 0xFF8B5CF6.toInt(),
    val customGradientAngle: Float = 45f,
    val imageUriString: String? = null,
    val cachedImagePath: String? = null,
    val paddingPercent: Float = 0f,
    val isVisible: Boolean = true,
    val opacity: Float = 1f,
    val gradientType: BackgroundGradientType = BackgroundGradientType.LINEAR,
    val gradientStops: List<BackgroundGradientStop> = emptyList(),
    val gradientCenterX: Float = 0.5f,
    val gradientCenterY: Float = 0.5f,
    val gradientScale: Float = 1f,
    val builtinAssetId: String? = null,
    val scaleMode: BackgroundScaleMode = BackgroundScaleMode.FILL,
    val imageZoom: Float = 1f,
    val imageOffsetX: Float = 0f,
    val imageOffsetY: Float = 0f,
    val imageRotation: Float = 0f,
    val imageFlipH: Boolean = false,
    val imageFlipV: Boolean = false,
    val imageBrightness: Float = 0f,
    val imageContrast: Float = 0f,
    val imageSaturation: Float = 0f,
    val blurRadius: Float = 0f,
    val textureConfig: BackgroundTextureConfig? = null
) {
    fun effectiveGradientStops(): List<BackgroundGradientStop> {
        if (gradientStops.size >= 2) {
            return gradientStops
                .sortedBy { it.position }
                .map { BackgroundGradientStop(it.colorInt, it.position.coerceIn(0f, 1f)) }
        }
        val startC = if (useCustomGradient) customGradientStartColor else gradientPreset.startColor
        val endC = if (useCustomGradient) customGradientEndColor else gradientPreset.endColor
        return listOf(
            BackgroundGradientStop(startC, 0f),
            BackgroundGradientStop(endC, 1f)
        )
    }

    fun isTransparent(): Boolean =
        !isVisible ||
            opacity <= 0.01f ||
            ((mode == BackgroundMode.TRANSPARENT ||
                mode == BackgroundMode.NONE ||
                ((mode == BackgroundMode.SOLID || mode == BackgroundMode.CUSTOM_COLOR) && Color.alpha(solidColor) == 0)) &&
                (textureConfig == null || textureConfig.opacity <= 0.01f))

    fun hasExplicitFill(): Boolean =
        ((mode == BackgroundMode.SOLID || mode == BackgroundMode.CUSTOM_COLOR) && Color.alpha(solidColor) != 0) ||
            mode == BackgroundMode.GRADIENT ||
            mode == BackgroundMode.IMAGE ||
            textureConfig != null

    fun isDefault(): Boolean =
        (mode == BackgroundMode.NONE || mode == BackgroundMode.TRANSPARENT) &&
            paddingPercent <= 0.1f &&
            !useCustomGradient &&
            builtinAssetId == null &&
            cachedImagePath == null &&
            textureConfig == null &&
            blurRadius <= 0.01f &&
            opacity >= 0.99f
}

data class SavedBackgroundPreset(
    val id: String,
    val name: String,
    val state: BackgroundState,
    val createdAtMillis: Long = System.currentTimeMillis()
)

sealed interface EditorLayerItem {
    val id: String
    val isVisible: Boolean
    val isLocked: Boolean
    val lockMode: LayerLockMode
    val parentGroupId: String?

    data class ImageLayer(
        override val id: String = LAYER_MAIN_IMAGE_ID,
        val width: Int,
        val height: Int,
        override val isVisible: Boolean,
        override val lockMode: LayerLockMode = LayerLockMode.ALL,
        override val parentGroupId: String? = null,
        val isFlattened: Boolean = false
    ) : EditorLayerItem {
        override val isLocked: Boolean get() = lockMode.isLocked()
    }

    data class BackgroundLayer(
        override val id: String = LAYER_BACKGROUND_ID,
        val mode: BackgroundMode,
        override val isVisible: Boolean,
        override val lockMode: LayerLockMode = LayerLockMode.ALL,
        override val parentGroupId: String? = null
    ) : EditorLayerItem {
        override val isLocked: Boolean get() = lockMode.isLocked()
    }

    data class GroupLayer(
        val group: LayerGroup,
        val childCount: Int
    ) : EditorLayerItem {
        override val id: String get() = group.id
        override val isVisible: Boolean get() = group.isVisible
        override val lockMode: LayerLockMode get() = group.lockMode
        override val isLocked: Boolean get() = group.isLocked
        override val parentGroupId: String? get() = group.parentGroupId
    }

    data class ImageOverlayItem(
        val layer: ImageOverlayLayer
    ) : EditorLayerItem {
        override val id: String get() = layer.id
        override val isVisible: Boolean get() = layer.isVisible
        override val lockMode: LayerLockMode get() = layer.lockMode
        override val isLocked: Boolean get() = layer.isLocked
        override val parentGroupId: String? get() = layer.parentGroupId
    }

    data class TextLayer(
        val layer: TextOverlayLayer
    ) : EditorLayerItem {
        override val id: String get() = layer.id
        override val isVisible: Boolean get() = layer.isVisible
        override val lockMode: LayerLockMode get() = layer.effectiveLockMode
        override val isLocked: Boolean get() = lockMode.isLocked()
        override val parentGroupId: String? get() = layer.parentGroupId
    }

    data class ShapeLayer(
        val layer: ShapeOverlayLayer
    ) : EditorLayerItem {
        override val id: String get() = layer.id
        override val isVisible: Boolean get() = layer.isVisible
        override val lockMode: LayerLockMode get() = layer.effectiveLockMode
        override val isLocked: Boolean get() = lockMode.isLocked()
        override val parentGroupId: String? get() = layer.parentGroupId
    }

    data class StickerLayer(
        val layer: StickerOverlayLayer
    ) : EditorLayerItem {
        override val id: String get() = layer.id
        override val isVisible: Boolean get() = layer.isVisible
        override val lockMode: LayerLockMode get() = layer.effectiveLockMode
        override val isLocked: Boolean get() = lockMode.isLocked()
        override val parentGroupId: String? get() = layer.parentGroupId
    }

    data class MergedLayer(
        val layer: MergedOverlayLayer
    ) : EditorLayerItem {
        override val id: String get() = layer.id
        override val isVisible: Boolean get() = layer.isVisible
        override val lockMode: LayerLockMode get() = layer.effectiveLockMode
        override val isLocked: Boolean get() = lockMode.isLocked()
        override val parentGroupId: String? get() = layer.parentGroupId
    }

    companion object {
        const val LAYER_MAIN_IMAGE_ID = "layer_main_image"
        const val LAYER_BACKGROUND_ID = "layer_background"
    }
}

data class EditorSnapshot(
    val transform: TransformState = TransformState(),
    val adjustments: AdjustmentState = AdjustmentState(),
    val filter: FilterState = FilterState(),
    val effects: EffectsState = EffectsState(),
    val effectStack: List<AppliedEffectNode> = emptyList(),
    val background: BackgroundState = BackgroundState(),
    val imageLayerVisible: Boolean = true,
    val imageLayerBlendMode: LayerBlendMode = LayerBlendMode.NORMAL,
    val imageLayerLockMode: LayerLockMode = LayerLockMode.ALL,
    val backgroundLockMode: LayerLockMode = LayerLockMode.NONE,
    val textLayers: List<TextOverlayLayer> = emptyList(),
    val shapeLayers: List<ShapeOverlayLayer> = emptyList(),
    val stickerLayers: List<StickerOverlayLayer> = emptyList(),
    val imageOverlays: List<ImageOverlayLayer> = emptyList(),
    val mergedLayers: List<MergedOverlayLayer> = emptyList(),
    val groups: List<LayerGroup> = emptyList(),
    val overlayOrder: List<String> = emptyList(),
    val snappingEnabled: Boolean = true,
    val constrainToCanvas: Boolean = true,
    val guides: List<CanvasGuide> = emptyList(),
    val rulerSettings: RulerGuideSettings = RulerGuideSettings(),
    val gridSettings: GridSettings = GridSettings(),
    val snapSettings: SnapSettings = SnapSettings(),
    val flattenedImagePath: String? = null,
    val extraFieldsJson: String? = null
) {
    fun hasOverlays(): Boolean =
        textLayers.isNotEmpty() ||
            shapeLayers.isNotEmpty() ||
            stickerLayers.isNotEmpty() ||
            imageOverlays.isNotEmpty() ||
            mergedLayers.isNotEmpty()

    fun hasChanges(): Boolean =
        flattenedImagePath != null ||
            !transform.isDefault() ||
            !adjustments.isDefault() ||
            !filter.isDefault() ||
            !effects.isDefault() ||
            effectStack.isNotEmpty() ||
            imageLayerBlendMode != LayerBlendMode.NORMAL ||
            !background.isDefault() ||
            !imageLayerVisible ||
            hasOverlays()

    fun effectsForTarget(targetLayerId: String): List<AppliedEffectNode> =
        effectStack.filter { it.enabled && it.targetLayerId == targetLayerId }

    fun getLayerBlendMode(layerId: String?): LayerBlendMode {
        if (layerId == null) return LayerBlendMode.NORMAL
        return findTextLayer(layerId)?.blendMode
            ?: findShapeLayer(layerId)?.blendMode
            ?: findStickerLayer(layerId)?.blendMode
            ?: findImageOverlay(layerId)?.blendMode
            ?: findMergedLayer(layerId)?.blendMode
            ?: LayerBlendMode.NORMAL
    }

    fun findTextLayer(id: String?): TextOverlayLayer? = textLayers.firstOrNull { it.id == id }
    fun findShapeLayer(id: String?): ShapeOverlayLayer? = shapeLayers.firstOrNull { it.id == id }
    fun findStickerLayer(id: String?): StickerOverlayLayer? = stickerLayers.firstOrNull { it.id == id }
    fun findImageOverlay(id: String?): ImageOverlayLayer? = imageOverlays.firstOrNull { it.id == id }
    fun findMergedLayer(id: String?): MergedOverlayLayer? = mergedLayers.firstOrNull { it.id == id }
    fun findGroup(id: String?): LayerGroup? = groups.firstOrNull { it.id == id }

    fun hasOverlayOrGroupId(id: String?): Boolean {
        if (id == null) return false
        return findTextLayer(id) != null ||
            findShapeLayer(id) != null ||
            findStickerLayer(id) != null ||
            findImageOverlay(id) != null ||
            findMergedLayer(id) != null ||
            findGroup(id) != null
    }

    fun getOverlayParentGroupId(id: String?): String? {
        if (id == null) return null
        return findTextLayer(id)?.parentGroupId
            ?: findShapeLayer(id)?.parentGroupId
            ?: findStickerLayer(id)?.parentGroupId
            ?: findImageOverlay(id)?.parentGroupId
            ?: findMergedLayer(id)?.parentGroupId
            ?: findGroup(id)?.parentGroupId
    }

    fun getRootAncestorGroupId(id: String?): String? {
        var cur = id ?: return null
        val visited = HashSet<String>()
        var parent = getOverlayParentGroupId(cur)
        var lastGroup: String? = if (findGroup(cur) != null) cur else null
        while (parent != null && visited.add(parent)) {
            if (findGroup(parent) != null) {
                lastGroup = parent
            }
            cur = parent
            parent = getOverlayParentGroupId(cur)
        }
        return lastGroup
    }

    fun getGroupDirectChildGroupIds(groupId: String): List<String> =
        groups.filter { it.parentGroupId == groupId && it.id != groupId }.map { it.id }

    fun getGroupChildIds(groupId: String): List<String> {
        val result = mutableListOf<String>()
        val directChildGroups = getGroupDirectChildGroupIds(groupId).toSet()
        val visited = hashSetOf(groupId)
        val groupScope = LinkedHashSet<String>()
        groupScope.add(groupId)
        val queue = ArrayDeque<String>()
        directChildGroups.forEach { queue.addLast(it) }
        while (queue.isNotEmpty()) {
            val gid = queue.removeFirst()
            if (visited.add(gid)) {
                groupScope.add(gid)
                getGroupDirectChildGroupIds(gid).forEach { queue.addLast(it) }
            }
        }
        effectiveOverlayOrder().forEach { oid ->
            val pid = getOverlayParentGroupId(oid)
            if (pid != null && pid in groupScope) {
                result.add(oid)
            }
        }
        return result
    }

    fun getOverlayLockMode(id: String?): LayerLockMode {
        if (id == null) return LayerLockMode.NONE
        if (id == EditorLayerItem.LAYER_BACKGROUND_ID) return backgroundLockMode
        val ownMode = findGroup(id)?.lockMode
            ?: findTextLayer(id)?.effectiveLockMode
            ?: findShapeLayer(id)?.effectiveLockMode
            ?: findStickerLayer(id)?.effectiveLockMode
            ?: findImageOverlay(id)?.lockMode
            ?: findMergedLayer(id)?.effectiveLockMode
            ?: LayerLockMode.NONE
        var ancestorLockedAll = false
        var ancestorFirstLock = LayerLockMode.NONE
        var curParent = getOverlayParentGroupId(id)
        val visited = HashSet<String>()
        while (curParent != null && visited.add(curParent)) {
            val gMode = findGroup(curParent)?.lockMode ?: LayerLockMode.NONE
            if (gMode == LayerLockMode.ALL) {
                ancestorLockedAll = true
                break
            }
            if (gMode != LayerLockMode.NONE && ancestorFirstLock == LayerLockMode.NONE) {
                ancestorFirstLock = gMode
            }
            curParent = findGroup(curParent)?.parentGroupId
        }
        return when {
            ancestorLockedAll -> LayerLockMode.ALL
            ownMode != LayerLockMode.NONE -> ownMode
            else -> ancestorFirstLock
        }
    }

    fun isOverlayLocked(id: String?): Boolean = getOverlayLockMode(id).blocksTransform()

    fun isOverlayVisibleInHierarchy(id: String): Boolean {
        val ownVisible = findGroup(id)?.isVisible
            ?: findTextLayer(id)?.isVisible
            ?: findShapeLayer(id)?.isVisible
            ?: findStickerLayer(id)?.isVisible
            ?: findImageOverlay(id)?.isVisible
            ?: findMergedLayer(id)?.isVisible
            ?: true
        if (!ownVisible) return false
        var gid = getOverlayParentGroupId(id)
        val visited = HashSet<String>()
        while (gid != null && visited.add(gid)) {
            val grp = findGroup(gid) ?: break
            if (!grp.isVisible) return false
            gid = grp.parentGroupId
        }
        return true
    }

    fun getHierarchyGroupOpacity(id: String): Float {
        var acc = 1f
        var gid = getOverlayParentGroupId(id)
        val visited = HashSet<String>()
        while (gid != null && visited.add(gid)) {
            val grp = findGroup(gid) ?: break
            acc *= grp.opacity.coerceIn(0f, 1f)
            gid = grp.parentGroupId
        }
        return acc.coerceIn(0f, 1f)
    }

    fun isAspectLocked(id: String?): Boolean {
        if (id == null) return true
        if (findGroup(id) != null) return true
        return findTextLayer(id)?.aspectLocked
            ?: findShapeLayer(id)?.aspectLocked
            ?: findStickerLayer(id)?.aspectLocked
            ?: findImageOverlay(id)?.aspectLocked
            ?: findMergedLayer(id)?.aspectLocked
            ?: true
    }

    fun effectiveOverlayOrder(): List<String> {
        val knownIds = buildList {
            mergedLayers.forEach { add(it.id) }
            imageOverlays.forEach { add(it.id) }
            shapeLayers.forEach { add(it.id) }
            stickerLayers.forEach { add(it.id) }
            textLayers.forEach { add(it.id) }
        }
        if (overlayOrder.isEmpty()) return knownIds
        val set = knownIds.toSet()
        val ordered = overlayOrder.filter { it in set }.toMutableList()
        knownIds.forEach { id ->
            if (id !in ordered) ordered.add(id)
        }
        return ordered
    }

    fun buildOrderedLayers(
        width: Int,
        height: Int,
        includeBackgroundLayer: Boolean = true
    ): List<EditorLayerItem> {
        val result = mutableListOf<EditorLayerItem>()
        val textMap = textLayers.associateBy { it.id }
        val shapeMap = shapeLayers.associateBy { it.id }
        val stickerMap = stickerLayers.associateBy { it.id }
        val imgMap = imageOverlays.associateBy { it.id }
        val mergedMap = mergedLayers.associateBy { it.id }
        val emittedGroups = HashSet<String>()

        fun ancestorChainTopDown(groupId: String): List<LayerGroup> {
            val chain = mutableListOf<LayerGroup>()
            var cur: String? = groupId
            val visited = HashSet<String>()
            while (cur != null && visited.add(cur)) {
                val g = findGroup(cur) ?: break
                chain.add(g)
                cur = g.parentGroupId
            }
            return chain.asReversed()
        }

        effectiveOverlayOrder().asReversed().forEach { layerId ->
            val directGid = getOverlayParentGroupId(layerId)
            val chain = directGid?.let { ancestorChainTopDown(it) } ?: emptyList()
            var anyAncestorCollapsed = false
            chain.forEach { grp ->
                val parentCollapsed = anyAncestorCollapsed
                if (!parentCollapsed && emittedGroups.add(grp.id)) {
                    val directAndNestedCount = getGroupChildIds(grp.id).size + getGroupDirectChildGroupIds(grp.id).size
                    result.add(EditorLayerItem.GroupLayer(grp, directAndNestedCount))
                }
                if (grp.isCollapsed) {
                    anyAncestorCollapsed = true
                }
            }
            if (!anyAncestorCollapsed) {
                textMap[layerId]?.let { result.add(EditorLayerItem.TextLayer(it)) }
                shapeMap[layerId]?.let { result.add(EditorLayerItem.ShapeLayer(it)) }
                stickerMap[layerId]?.let { result.add(EditorLayerItem.StickerLayer(it)) }
                imgMap[layerId]?.let { result.add(EditorLayerItem.ImageOverlayItem(it)) }
                mergedMap[layerId]?.let { result.add(EditorLayerItem.MergedLayer(it)) }
            }
        }
        if (includeBackgroundLayer && background.hasExplicitFill()) {
            result.add(
                EditorLayerItem.BackgroundLayer(
                    mode = background.mode,
                    isVisible = background.isVisible,
                    lockMode = backgroundLockMode
                )
            )
        }
        return result
    }
}

enum class EditorToolType(
    @StringRes val labelRes: Int,
    @DrawableRes val iconRes: Int
) {
    ADJUST(R.string.ed_tool_adjust, R.drawable.ic_adjust),
    CROP(R.string.ed_tool_crop, R.drawable.ic_crop),
    ROTATE(R.string.ed_tool_rotate, R.drawable.ic_rotate_cw),
    FLIP(R.string.ed_tool_flip, R.drawable.ic_flip_h),
    FILTERS(R.string.ed_tool_filters, R.drawable.ic_filters),
    EFFECTS(R.string.ed_tool_effects, R.drawable.ic_effects),
    BLUR(R.string.ed_tool_blur, R.drawable.ic_blur_bg),
    IMPORT_IMAGE(R.string.ed_tool_import_image, R.drawable.ic_add_photo),
    TEXT(R.string.ed_tool_text, R.drawable.ic_text),
    SHAPE(R.string.ed_tool_shape, R.drawable.ic_shapes),
    STICKERS(R.string.ed_tool_stickers, R.drawable.ic_stickers),
    TRANSFORM(R.string.ed_tool_transform, R.drawable.ic_resize),
    BACKGROUND(R.string.ed_tool_background, R.drawable.ic_background),
    LAYERS(R.string.ed_tool_layers, R.drawable.ic_layers),
    MORE(R.string.ed_tool_more, R.drawable.ic_more_horiz),
    IMAGE_SHADOW(R.string.tool_ctx_shadow, R.drawable.ic_shadow),
    CUSTOM_BG_REMOVER(R.string.ed_tool_custom_bg_remover, R.drawable.ic_remove_bg),
    CANVAS_GUIDES(R.string.ed_tool_canvas_guides, R.drawable.ic_ruler),
    ALIGN_DISTRIBUTE(R.string.ed_tool_align_distribute, R.drawable.ic_align_center)
}

enum class ExportFormat(val extension: String, val mimeType: String) {
    PNG("png", "image/png"),
    JPG("jpg", "image/jpeg"),
    WEBP("webp", "image/webp")
}

data class ExportResult(
    val fileName: String,
    val width: Int,
    val height: Int,
    val outputUriString: String,
    val fileSizeBytes: Long = 0L
)
