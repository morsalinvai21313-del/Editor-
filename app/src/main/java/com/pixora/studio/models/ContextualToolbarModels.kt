package com.pixora.studio.models

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import com.pixora.studio.R
import com.pixora.studio.editors.EditorUiState

enum class ToolbarContextMode {
    GENERAL,
    IMAGE,
    TEXT,
    SHAPE,
    STICKER,
    GROUP,
    MULTI_SELECT
}

enum class ContextualToolActionId {
    // Nothing Selected (General)
    GEN_IMPORT,
    GEN_NEW_TEXT,
    GEN_SHAPES,
    GEN_STICKERS,
    GEN_BACKGROUND,
    GEN_LAYERS,
    GEN_MORE_TOOLS,

    // Image Selected
    IMG_ADJUST,
    IMG_CROP,
    IMG_ROTATE,
    IMG_FLIP,
    IMG_RESIZE,
    IMG_FILTERS,
    IMG_EFFECTS,
    IMG_BLUR,
    IMG_OPACITY,
    IMG_SHADOW,
    IMG_TRANSFORM,
    IMG_CUSTOM_BG_REMOVER,
    IMG_REPLACE_BG,

    // Text Selected
    TXT_NEW_TEXT,
    TXT_EDIT_TEXT,
    TXT_FONT,
    TXT_SIZE,
    TXT_COLOR,
    TXT_GRADIENT,
    TXT_BACKGROUND,
    TXT_STROKE,
    TXT_SHADOW,
    TXT_3D,
    TXT_EMBOSS,
    TXT_EXTRUDE,
    TXT_ALIGNMENT,
    TXT_SPACING,
    TXT_ROTATION,
    TXT_OPACITY,
    TXT_COLOR_REMOVER,

    // Shape Selected
    SHP_SHAPE,
    SHP_FILL,
    SHP_GRADIENT,
    SHP_STROKE,
    SHP_STROKE_WIDTH,
    SHP_OPACITY,
    SHP_SHADOW,
    SHP_SHADOW_COLOR,
    SHP_EMBOSS,
    SHP_3D_DEPTH,
    SHP_EXTRUDE,
    SHP_ROTATION,
    SHP_SIZE_POSITION,
    SHP_COLOR_REMOVER,

    // Sticker Selected
    STK_REPLACE,
    STK_OPACITY,
    STK_COLOR_ADJUST,
    STK_SHADOW,
    STK_GLOW,
    STK_STROKE,
    STK_BLUR,
    STK_3D,
    STK_TRANSFORM,
    STK_RESIZE,
    STK_ROTATE,
    STK_FLIP,
    STK_COLOR_REMOVER,

    // Multi-Select & Group Contextual Actions
    MULTI_GROUP,
    GRP_UNGROUP,
    MULTI_ALIGN,
    MULTI_DISTRIBUTE,
    MULTI_TRANSFORM,

    // Common Object Actions (mandatory inside every contextual object toolbar)
    COMMON_COPY,
    COMMON_DELETE
}

data class ContextualToolItem(
    val id: ContextualToolActionId,
    @StringRes val labelRes: Int,
    @DrawableRes val iconRes: Int,
    val linkedEditorTool: EditorToolType? = null,
    val isDestructive: Boolean = false
)

data class ResolvedContextualToolbar(
    val contextMode: ToolbarContextMode,
    val selectedLayerId: String?,
    val items: List<ContextualToolItem>
)

object ContextualToolbarResolver {

    val generalTools: List<ContextualToolItem> = listOf(
        ContextualToolItem(ContextualToolActionId.GEN_IMPORT, R.string.ed_tool_import_image, R.drawable.ic_add_photo, EditorToolType.IMPORT_IMAGE),
        ContextualToolItem(ContextualToolActionId.GEN_NEW_TEXT, R.string.tool_ctx_new_text, R.drawable.ic_text, EditorToolType.TEXT),
        ContextualToolItem(ContextualToolActionId.GEN_SHAPES, R.string.tool_ctx_shapes, R.drawable.ic_shapes, EditorToolType.SHAPE),
        ContextualToolItem(ContextualToolActionId.GEN_STICKERS, R.string.ed_tool_stickers, R.drawable.ic_stickers, EditorToolType.STICKERS),
        ContextualToolItem(ContextualToolActionId.GEN_BACKGROUND, R.string.ed_tool_background, R.drawable.ic_background, EditorToolType.BACKGROUND),
        ContextualToolItem(ContextualToolActionId.GEN_LAYERS, R.string.ed_tool_layers, R.drawable.ic_layers, EditorToolType.LAYERS),
        ContextualToolItem(ContextualToolActionId.GEN_MORE_TOOLS, R.string.tool_ctx_more_tools, R.drawable.ic_more_horiz, EditorToolType.MORE)
    )

    val imageTools: List<ContextualToolItem> = listOf(
        ContextualToolItem(ContextualToolActionId.IMG_ADJUST, R.string.ed_tool_adjust, R.drawable.ic_adjust, EditorToolType.ADJUST),
        ContextualToolItem(ContextualToolActionId.IMG_CROP, R.string.ed_tool_crop, R.drawable.ic_crop, EditorToolType.CROP),
        ContextualToolItem(ContextualToolActionId.IMG_ROTATE, R.string.ed_tool_rotate, R.drawable.ic_rotate_cw, EditorToolType.ROTATE),
        ContextualToolItem(ContextualToolActionId.IMG_FLIP, R.string.ed_tool_flip, R.drawable.ic_flip_h, EditorToolType.FLIP),
        ContextualToolItem(ContextualToolActionId.IMG_RESIZE, R.string.tool_ctx_resize, R.drawable.ic_resize, EditorToolType.TRANSFORM),
        ContextualToolItem(ContextualToolActionId.IMG_FILTERS, R.string.ed_tool_filters, R.drawable.ic_filters, EditorToolType.FILTERS),
        ContextualToolItem(ContextualToolActionId.IMG_EFFECTS, R.string.ed_tool_effects, R.drawable.ic_effects, EditorToolType.EFFECTS),
        ContextualToolItem(ContextualToolActionId.IMG_BLUR, R.string.ed_tool_blur, R.drawable.ic_blur_bg, EditorToolType.BLUR),
        ContextualToolItem(ContextualToolActionId.IMG_OPACITY, R.string.tool_ctx_opacity, R.drawable.ic_opacity, EditorToolType.TRANSFORM),
        ContextualToolItem(ContextualToolActionId.IMG_SHADOW, R.string.tool_ctx_shadow, R.drawable.ic_shadow, EditorToolType.IMAGE_SHADOW),
        ContextualToolItem(ContextualToolActionId.IMG_TRANSFORM, R.string.ed_tool_transform, R.drawable.ic_crop, EditorToolType.TRANSFORM),
        ContextualToolItem(ContextualToolActionId.IMG_CUSTOM_BG_REMOVER, R.string.ed_tool_custom_bg_remover, R.drawable.ic_remove_bg, EditorToolType.CUSTOM_BG_REMOVER),
        ContextualToolItem(ContextualToolActionId.COMMON_COPY, R.string.tool_ctx_copy, R.drawable.ic_duplicate),
        ContextualToolItem(ContextualToolActionId.COMMON_DELETE, R.string.tool_ctx_delete, R.drawable.ic_delete, isDestructive = true)
    )

    val textTools: List<ContextualToolItem> = listOf(
        ContextualToolItem(ContextualToolActionId.TXT_NEW_TEXT, R.string.tool_ctx_new_text, R.drawable.ic_text, EditorToolType.TEXT),
        ContextualToolItem(ContextualToolActionId.TXT_EDIT_TEXT, R.string.tool_ctx_edit_text, R.drawable.ic_rename, EditorToolType.TEXT),
        ContextualToolItem(ContextualToolActionId.TXT_FONT, R.string.tool_ctx_font, R.drawable.ic_font, EditorToolType.TEXT),
        ContextualToolItem(ContextualToolActionId.TXT_SIZE, R.string.tool_ctx_size, R.drawable.ic_text_size, EditorToolType.TEXT),
        ContextualToolItem(ContextualToolActionId.TXT_COLOR, R.string.tool_ctx_color, R.drawable.ic_color_palette, EditorToolType.TEXT),
        ContextualToolItem(ContextualToolActionId.TXT_GRADIENT, R.string.tool_ctx_gradient, R.drawable.ic_gradient, EditorToolType.TEXT),
        ContextualToolItem(ContextualToolActionId.TXT_BACKGROUND, R.string.tool_ctx_background, R.drawable.ic_background, EditorToolType.TEXT),
        ContextualToolItem(ContextualToolActionId.TXT_STROKE, R.string.tool_ctx_stroke, R.drawable.ic_stroke, EditorToolType.TEXT),
        ContextualToolItem(ContextualToolActionId.TXT_SHADOW, R.string.tool_ctx_shadow, R.drawable.ic_shadow, EditorToolType.TEXT),
        ContextualToolItem(ContextualToolActionId.TXT_3D, R.string.tool_ctx_3d, R.drawable.ic_3d_cube, EditorToolType.TEXT),
        ContextualToolItem(ContextualToolActionId.TXT_EMBOSS, R.string.tool_ctx_emboss, R.drawable.ic_emboss, EditorToolType.TEXT),
        ContextualToolItem(ContextualToolActionId.TXT_EXTRUDE, R.string.tool_ctx_extrude, R.drawable.ic_extrude, EditorToolType.TEXT),
        ContextualToolItem(ContextualToolActionId.TXT_ALIGNMENT, R.string.tool_ctx_alignment, R.drawable.ic_align_center, EditorToolType.TEXT),
        ContextualToolItem(ContextualToolActionId.TXT_SPACING, R.string.tool_ctx_spacing, R.drawable.ic_spacing, EditorToolType.TEXT),
        ContextualToolItem(ContextualToolActionId.TXT_ROTATION, R.string.tool_ctx_rotation, R.drawable.ic_rotate_cw, EditorToolType.TEXT),
        ContextualToolItem(ContextualToolActionId.TXT_OPACITY, R.string.tool_ctx_opacity, R.drawable.ic_opacity, EditorToolType.TEXT),
        ContextualToolItem(ContextualToolActionId.TXT_COLOR_REMOVER, R.string.ed_tool_custom_bg_remover, R.drawable.ic_remove_bg, EditorToolType.CUSTOM_BG_REMOVER),
        ContextualToolItem(ContextualToolActionId.COMMON_COPY, R.string.tool_ctx_copy, R.drawable.ic_duplicate),
        ContextualToolItem(ContextualToolActionId.COMMON_DELETE, R.string.tool_ctx_delete, R.drawable.ic_delete, isDestructive = true)
    )

    val shapeTools: List<ContextualToolItem> = listOf(
        ContextualToolItem(ContextualToolActionId.SHP_SHAPE, R.string.tool_ctx_shape, R.drawable.ic_shapes, EditorToolType.SHAPE),
        ContextualToolItem(ContextualToolActionId.SHP_FILL, R.string.tool_ctx_fill, R.drawable.ic_color_palette, EditorToolType.SHAPE),
        ContextualToolItem(ContextualToolActionId.SHP_GRADIENT, R.string.tool_ctx_gradient, R.drawable.ic_gradient, EditorToolType.SHAPE),
        ContextualToolItem(ContextualToolActionId.SHP_STROKE, R.string.tool_ctx_stroke, R.drawable.ic_stroke, EditorToolType.SHAPE),
        ContextualToolItem(ContextualToolActionId.SHP_STROKE_WIDTH, R.string.tool_ctx_stroke_width, R.drawable.ic_adjust, EditorToolType.SHAPE),
        ContextualToolItem(ContextualToolActionId.SHP_OPACITY, R.string.tool_ctx_opacity, R.drawable.ic_opacity, EditorToolType.SHAPE),
        ContextualToolItem(ContextualToolActionId.SHP_SHADOW, R.string.tool_ctx_shadow, R.drawable.ic_shadow, EditorToolType.SHAPE),
        ContextualToolItem(ContextualToolActionId.SHP_SHADOW_COLOR, R.string.tool_ctx_shadow_color, R.drawable.ic_color_palette, EditorToolType.SHAPE),
        ContextualToolItem(ContextualToolActionId.SHP_EMBOSS, R.string.tool_ctx_emboss, R.drawable.ic_emboss, EditorToolType.SHAPE),
        ContextualToolItem(ContextualToolActionId.SHP_3D_DEPTH, R.string.tool_ctx_3d_depth, R.drawable.ic_3d_cube, EditorToolType.SHAPE),
        ContextualToolItem(ContextualToolActionId.SHP_EXTRUDE, R.string.tool_ctx_extrude, R.drawable.ic_extrude, EditorToolType.SHAPE),
        ContextualToolItem(ContextualToolActionId.SHP_ROTATION, R.string.tool_ctx_rotation, R.drawable.ic_rotate_cw, EditorToolType.SHAPE),
        ContextualToolItem(ContextualToolActionId.SHP_SIZE_POSITION, R.string.tool_ctx_size_position, R.drawable.ic_resize, EditorToolType.SHAPE),
        ContextualToolItem(ContextualToolActionId.SHP_COLOR_REMOVER, R.string.ed_tool_custom_bg_remover, R.drawable.ic_remove_bg, EditorToolType.CUSTOM_BG_REMOVER),
        ContextualToolItem(ContextualToolActionId.COMMON_COPY, R.string.tool_ctx_copy, R.drawable.ic_duplicate),
        ContextualToolItem(ContextualToolActionId.COMMON_DELETE, R.string.tool_ctx_delete, R.drawable.ic_delete, isDestructive = true)
    )

    val stickerTools: List<ContextualToolItem> = listOf(
        ContextualToolItem(ContextualToolActionId.STK_TRANSFORM, R.string.ed_tool_transform, R.drawable.ic_crop, EditorToolType.STICKERS),
        ContextualToolItem(ContextualToolActionId.STK_RESIZE, R.string.tool_ctx_resize, R.drawable.ic_resize, EditorToolType.STICKERS),
        ContextualToolItem(ContextualToolActionId.STK_ROTATE, R.string.tool_ctx_rotation, R.drawable.ic_rotate_cw, EditorToolType.STICKERS),
        ContextualToolItem(ContextualToolActionId.STK_FLIP, R.string.ed_tool_flip, R.drawable.ic_flip_h, EditorToolType.STICKERS),
        ContextualToolItem(ContextualToolActionId.STK_OPACITY, R.string.tool_ctx_opacity, R.drawable.ic_opacity, EditorToolType.STICKERS),
        ContextualToolItem(ContextualToolActionId.STK_COLOR_ADJUST, R.string.tool_ctx_color_adjust, R.drawable.ic_adjust, EditorToolType.STICKERS),
        ContextualToolItem(ContextualToolActionId.STK_STROKE, R.string.tool_ctx_stroke, R.drawable.ic_stroke, EditorToolType.STICKERS),
        ContextualToolItem(ContextualToolActionId.STK_SHADOW, R.string.tool_ctx_shadow, R.drawable.ic_shadow, EditorToolType.STICKERS),
        ContextualToolItem(ContextualToolActionId.STK_GLOW, R.string.tool_ctx_glow, R.drawable.ic_glow, EditorToolType.STICKERS),
        ContextualToolItem(ContextualToolActionId.STK_BLUR, R.string.tool_ctx_blur, R.drawable.ic_blur_bg, EditorToolType.STICKERS),
        ContextualToolItem(ContextualToolActionId.STK_3D, R.string.tool_ctx_3d, R.drawable.ic_3d_cube, EditorToolType.STICKERS),
        ContextualToolItem(ContextualToolActionId.STK_REPLACE, R.string.tool_ctx_replace, R.drawable.ic_replace, EditorToolType.STICKERS),
        ContextualToolItem(ContextualToolActionId.STK_COLOR_REMOVER, R.string.ed_tool_custom_bg_remover, R.drawable.ic_remove_bg, EditorToolType.CUSTOM_BG_REMOVER),
        ContextualToolItem(ContextualToolActionId.COMMON_COPY, R.string.tool_ctx_copy, R.drawable.ic_duplicate),
        ContextualToolItem(ContextualToolActionId.COMMON_DELETE, R.string.tool_ctx_delete, R.drawable.ic_delete, isDestructive = true)
    )

    val groupTools: List<ContextualToolItem> = listOf(
        ContextualToolItem(ContextualToolActionId.GRP_UNGROUP, R.string.tool_ctx_ungroup, R.drawable.ic_ungroup),
        ContextualToolItem(ContextualToolActionId.IMG_TRANSFORM, R.string.tool_ctx_transform, R.drawable.ic_resize, EditorToolType.TRANSFORM),
        ContextualToolItem(ContextualToolActionId.MULTI_ALIGN, R.string.tool_ctx_align, R.drawable.ic_align_center, EditorToolType.ALIGN_DISTRIBUTE),
        ContextualToolItem(ContextualToolActionId.IMG_OPACITY, R.string.tool_ctx_opacity, R.drawable.ic_opacity, EditorToolType.TRANSFORM),
        ContextualToolItem(ContextualToolActionId.GEN_LAYERS, R.string.ed_tool_layers, R.drawable.ic_layers, EditorToolType.LAYERS),
        ContextualToolItem(ContextualToolActionId.COMMON_COPY, R.string.tool_ctx_copy, R.drawable.ic_duplicate),
        ContextualToolItem(ContextualToolActionId.COMMON_DELETE, R.string.tool_ctx_delete, R.drawable.ic_delete, isDestructive = true)
    )

    val multiSelectTools: List<ContextualToolItem> = listOf(
        ContextualToolItem(ContextualToolActionId.MULTI_GROUP, R.string.tool_ctx_group, R.drawable.ic_group),
        ContextualToolItem(ContextualToolActionId.MULTI_ALIGN, R.string.tool_ctx_align, R.drawable.ic_align_center, EditorToolType.ALIGN_DISTRIBUTE),
        ContextualToolItem(ContextualToolActionId.MULTI_DISTRIBUTE, R.string.tool_ctx_distribute, R.drawable.ic_distribute, EditorToolType.ALIGN_DISTRIBUTE),
        ContextualToolItem(ContextualToolActionId.COMMON_COPY, R.string.tool_ctx_duplicate, R.drawable.ic_duplicate),
        ContextualToolItem(ContextualToolActionId.COMMON_DELETE, R.string.tool_ctx_delete, R.drawable.ic_delete, isDestructive = true),
        ContextualToolItem(ContextualToolActionId.MULTI_TRANSFORM, R.string.tool_ctx_transform, R.drawable.ic_resize, EditorToolType.TRANSFORM)
    )

    fun resolve(state: EditorUiState): ResolvedContextualToolbar {
        val snap = state.workingSnapshot
        val validMulti = state.selectedLayerIds.filter { snap.hasOverlayOrGroupId(it) }
        if (validMulti.size >= 2) {
            return ResolvedContextualToolbar(
                contextMode = ToolbarContextMode.MULTI_SELECT,
                selectedLayerId = state.selectedOverlayLayerId ?: validMulti.lastOrNull(),
                items = multiSelectTools
            )
        }
        val selId = state.selectedOverlayLayerId ?: validMulti.firstOrNull()
        if (selId.isNullOrBlank()) {
            return ResolvedContextualToolbar(ToolbarContextMode.GENERAL, null, generalTools)
        }
        val mode = when {
            snap.findImageOverlay(selId) != null || snap.findMergedLayer(selId) != null -> ToolbarContextMode.IMAGE
            snap.findTextLayer(selId) != null -> ToolbarContextMode.TEXT
            snap.findShapeLayer(selId) != null -> ToolbarContextMode.SHAPE
            snap.findStickerLayer(selId) != null -> ToolbarContextMode.STICKER
            snap.findGroup(selId) != null -> ToolbarContextMode.GROUP
            else -> ToolbarContextMode.GENERAL
        }
        val items = when (mode) {
            ToolbarContextMode.GENERAL -> generalTools
            ToolbarContextMode.IMAGE -> imageTools
            ToolbarContextMode.TEXT -> textTools
            ToolbarContextMode.SHAPE -> shapeTools
            ToolbarContextMode.STICKER -> stickerTools
            ToolbarContextMode.GROUP -> groupTools
            ToolbarContextMode.MULTI_SELECT -> multiSelectTools
        }
        return ResolvedContextualToolbar(
            contextMode = mode,
            selectedLayerId = if (mode == ToolbarContextMode.GENERAL) null else selId,
            items = items
        )
    }
}
