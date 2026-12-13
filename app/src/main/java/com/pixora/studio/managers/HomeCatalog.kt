package com.pixora.studio.managers

import com.pixora.studio.R
import com.pixora.studio.models.AiStudioItem
import com.pixora.studio.models.HeroSlide
import com.pixora.studio.models.PhotoItem
import com.pixora.studio.models.ProjectSummaryItem
import com.pixora.studio.models.QuickActionItem
import com.pixora.studio.models.TemplateItem
import com.pixora.studio.models.ToolItem

object HomeCatalog {

    private val sessionPickedPhotos = mutableListOf<PhotoItem>()

    fun addPickedPhoto(uriString: String) {
        if (sessionPickedPhotos.none { it.uriString == uriString }) {
            sessionPickedPhotos.add(
                0,
                PhotoItem(
                    id = "picked_${uriString.hashCode()}",
                    titleRes = R.string.source_device_photo,
                    drawableRes = null,
                    uriString = uriString
                )
            )
        }
    }

    fun getHeroSlides(): List<HeroSlide> = listOf(
        HeroSlide(
            id = "hero_portrait",
            badgeRes = R.string.hero_badge_new,
            titleRes = R.string.hero_title_1,
            subtitleRes = R.string.hero_sub_1,
            imageRes = R.drawable.img_hero_portrait_1796997605598
        ),
        HeroSlide(
            id = "hero_product",
            badgeRes = R.string.hero_badge_ai,
            titleRes = R.string.hero_title_2,
            subtitleRes = R.string.hero_sub_2,
            imageRes = R.drawable.img_sample_product_1796997606281
        ),
        HeroSlide(
            id = "hero_interior",
            badgeRes = R.string.hero_badge_new,
            titleRes = R.string.hero_title_3,
            subtitleRes = R.string.hero_sub_3,
            imageRes = R.drawable.img_sample_interior_1796997607430
        )
    )

    fun getQuickActions(): List<QuickActionItem> = listOf(
        QuickActionItem("ai_fill", R.string.qa_ai_fill, R.drawable.ic_ai_fill, isHighlighted = true),
        QuickActionItem("replace", R.string.qa_replace, R.drawable.ic_replace),
        QuickActionItem("remove_bg", R.string.qa_remove_bg, R.drawable.ic_remove_bg),
        QuickActionItem("blur_bg", R.string.qa_blur_bg, R.drawable.ic_blur_bg),
        QuickActionItem("enhance", R.string.qa_enhance, R.drawable.ic_enhance),
        QuickActionItem("ai_hair", R.string.qa_ai_hair, R.drawable.ic_ai_hair),
        QuickActionItem("ai_face", R.string.qa_ai_face, R.drawable.ic_ai_face),
        QuickActionItem("upscale", R.string.qa_upscale, R.drawable.ic_upscale)
    )

    fun getPopularTools(): List<ToolItem> = listOf(
        ToolItem("crop", R.string.tool_crop, R.drawable.ic_crop),
        ToolItem("resize", R.string.tool_resize, R.drawable.ic_resize),
        ToolItem("adjust", R.string.tool_adjust, R.drawable.ic_adjust),
        ToolItem("filters", R.string.tool_filters, R.drawable.ic_filters),
        ToolItem("effects", R.string.tool_effects, R.drawable.ic_effects),
        ToolItem("blur", R.string.tool_blur, R.drawable.ic_blur_bg),
        ToolItem("text", R.string.tool_text, R.drawable.ic_text),
        ToolItem("stickers", R.string.tool_stickers, R.drawable.ic_stickers)
    )

    fun getAiStudioItems(): List<AiStudioItem> = listOf(
        AiStudioItem(
            id = "ai_bg_remover",
            titleRes = R.string.ai_bg_remover,
            subtitleRes = R.string.ai_bg_remover_sub,
            iconRes = R.drawable.ic_remove_bg,
            previewRes = R.drawable.img_sample_product_1796997606281
        ),
        AiStudioItem(
            id = "ai_enhance",
            titleRes = R.string.ai_enhance,
            subtitleRes = R.string.ai_enhance_sub,
            iconRes = R.drawable.ic_enhance,
            previewRes = R.drawable.img_hero_portrait_1796997605598
        ),
        AiStudioItem(
            id = "ai_upscale",
            titleRes = R.string.ai_upscale,
            subtitleRes = R.string.ai_upscale_sub,
            iconRes = R.drawable.ic_upscale,
            previewRes = R.drawable.img_sample_landscape_1796997606409
        ),
        AiStudioItem(
            id = "ai_object_remover",
            titleRes = R.string.ai_object_remover,
            subtitleRes = R.string.ai_object_remover_sub,
            iconRes = R.drawable.ic_object_remove,
            previewRes = R.drawable.img_sample_interior_1796997607430
        ),
        AiStudioItem(
            id = "ai_image_gen",
            titleRes = R.string.ai_image_gen,
            subtitleRes = R.string.ai_image_gen_sub,
            iconRes = R.drawable.ic_image_gen,
            previewRes = R.drawable.img_sample_landscape_1796997606409
        ),
        AiStudioItem(
            id = "ai_bg_gen",
            titleRes = R.string.ai_bg_gen,
            subtitleRes = R.string.ai_bg_gen_sub,
            iconRes = R.drawable.ic_bg_gen,
            previewRes = R.drawable.img_sample_product_1796997606281
        )
    )

    fun getYourPhotos(): List<PhotoItem> {
        val defaults = listOf(
            PhotoItem("your_1", R.string.sample_product, R.drawable.img_sample_product_1796997606281),
            PhotoItem("your_2", R.string.sample_portrait, R.drawable.img_hero_portrait_1796997605598),
            PhotoItem("your_3", R.string.sample_interior, R.drawable.img_sample_interior_1796997607430),
            PhotoItem("your_4", R.string.sample_landscape, R.drawable.img_sample_landscape_1796997606409)
        )
        return sessionPickedPhotos + defaults
    }

    fun getSampleImages(): List<PhotoItem> = listOf(
        PhotoItem("sample_1", R.string.sample_portrait, R.drawable.img_hero_portrait_1796997605598),
        PhotoItem("sample_2", R.string.sample_product, R.drawable.img_sample_product_1796997606281),
        PhotoItem("sample_3", R.string.sample_interior, R.drawable.img_sample_interior_1796997607430),
        PhotoItem("sample_4", R.string.sample_landscape, R.drawable.img_sample_landscape_1796997606409)
    )

    fun getRecentProjects(): List<ProjectSummaryItem> = listOf(
        ProjectSummaryItem(
            id = "proj_editorial",
            titleRes = R.string.project_editorial,
            metaRes = R.string.project_editorial_meta,
            badgeText = "4 Layers",
            thumbRes = R.drawable.img_hero_portrait_1796997605598
        ),
        ProjectSummaryItem(
            id = "proj_serum",
            titleRes = R.string.project_serum,
            metaRes = R.string.project_serum_meta,
            badgeText = "3 Layers",
            thumbRes = R.drawable.img_sample_product_1796997606281
        ),
        ProjectSummaryItem(
            id = "proj_loft",
            titleRes = R.string.project_loft,
            metaRes = R.string.project_loft_meta,
            badgeText = "2 Layers",
            thumbRes = R.drawable.img_sample_interior_1796997607430
        )
    )

    fun getTrendingTemplates(): List<TemplateItem> = listOf(
        TemplateItem("tpl_mag", R.string.template_magazine, "Portrait", R.drawable.img_hero_portrait_1796997605598),
        TemplateItem("tpl_prod", R.string.template_product, "Studio", R.drawable.img_sample_product_1796997606281),
        TemplateItem("tpl_min", R.string.template_minimal, "Interior", R.drawable.img_sample_interior_1796997607430),
        TemplateItem("tpl_trv", R.string.template_travel, "4K LUT", R.drawable.img_sample_landscape_1796997606409)
    )
}
