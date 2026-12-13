package com.pixora.studio.editors.background

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import com.pixora.studio.R

enum class BackgroundStudioTab(@StringRes val labelRes: Int) {
    TRANSPARENT(R.string.bg_tab_transparent),
    SOLID(R.string.bg_tab_solid),
    GRADIENT(R.string.bg_tab_gradient),
    SCENES(R.string.bg_tab_scenes),
    TEXTURES(R.string.bg_tab_textures),
    IMPORTED(R.string.bg_tab_imported),
    MY_BACKGROUNDS(R.string.bg_tab_saved)
}

enum class ScenicCategory(@StringRes val labelRes: Int) {
    ALL(R.string.bg_cat_all),
    NATURE(R.string.bg_cat_nature),
    VILLAGE(R.string.bg_cat_village),
    CITY(R.string.bg_cat_city),
    FOREST(R.string.bg_cat_forest),
    LANDSCAPE(R.string.bg_cat_landscape),
    SKY_CLOUDS(R.string.bg_cat_sky),
    BEACH_SEA(R.string.bg_cat_beach)
}

data class BackgroundAssetItem(
    val id: String,
    val label: String,
    val category: ScenicCategory,
    @DrawableRes val drawableRes: Int = 0,
    val isTexture: Boolean = false
)

object BackgroundCatalog {

    val scenicAssets: List<BackgroundAssetItem> = listOf(
        BackgroundAssetItem(
            id = "scenic_nature_meadow",
            label = "Golden Meadow",
            category = ScenicCategory.NATURE,
            drawableRes = R.drawable.bg_nature_meadow_1797162159200
        ),
        BackgroundAssetItem(
            id = "proc_nature_sunset_hills",
            label = "Rolling Hills",
            category = ScenicCategory.NATURE
        ),
        BackgroundAssetItem(
            id = "scenic_village_lane",
            label = "Village Dusk",
            category = ScenicCategory.VILLAGE,
            drawableRes = R.drawable.bg_village_lane_1797162159154
        ),
        BackgroundAssetItem(
            id = "proc_village_dusk",
            label = "Cottage Valley",
            category = ScenicCategory.VILLAGE
        ),
        BackgroundAssetItem(
            id = "scenic_city_night",
            label = "City Skyline",
            category = ScenicCategory.CITY,
            drawableRes = R.drawable.bg_city_night_1797162159254
        ),
        BackgroundAssetItem(
            id = "proc_city_neon",
            label = "Neon Dusk",
            category = ScenicCategory.CITY
        ),
        BackgroundAssetItem(
            id = "scenic_forest_rays",
            label = "Pine Sunbeams",
            category = ScenicCategory.FOREST,
            drawableRes = R.drawable.bg_forest_rays_1797162159585
        ),
        BackgroundAssetItem(
            id = "proc_forest_mist",
            label = "Misty Woods",
            category = ScenicCategory.FOREST
        ),
        BackgroundAssetItem(
            id = "scenic_landscape_alpine",
            label = "Mountain Lake",
            category = ScenicCategory.LANDSCAPE,
            drawableRes = R.drawable.img_sample_landscape_1796997606409
        ),
        BackgroundAssetItem(
            id = "proc_landscape_alpine",
            label = "Alpine Peaks",
            category = ScenicCategory.LANDSCAPE
        ),
        BackgroundAssetItem(
            id = "proc_sky_sunrise",
            label = "Coral Clouds",
            category = ScenicCategory.SKY_CLOUDS
        ),
        BackgroundAssetItem(
            id = "proc_sky_aurora",
            label = "Aurora Sky",
            category = ScenicCategory.SKY_CLOUDS
        ),
        BackgroundAssetItem(
            id = "proc_sky_twilight",
            label = "Starry Twilight",
            category = ScenicCategory.SKY_CLOUDS
        ),
        BackgroundAssetItem(
            id = "scenic_beach_horizon",
            label = "Turquoise Shore",
            category = ScenicCategory.BEACH_SEA,
            drawableRes = R.drawable.bg_beach_horizon_1797162160052
        ),
        BackgroundAssetItem(
            id = "proc_beach_lagoon",
            label = "Sunset Lagoon",
            category = ScenicCategory.BEACH_SEA
        )
    )

    val textureAssets: List<BackgroundAssetItem> = listOf(
        BackgroundAssetItem(
            id = "tex_linen_weave",
            label = "Linen Weave",
            category = ScenicCategory.ALL,
            isTexture = true
        ),
        BackgroundAssetItem(
            id = "tex_craft_paper",
            label = "Craft Paper",
            category = ScenicCategory.ALL,
            isTexture = true
        ),
        BackgroundAssetItem(
            id = "tex_subtle_grid",
            label = "Studio Grid",
            category = ScenicCategory.ALL,
            isTexture = true
        ),
        BackgroundAssetItem(
            id = "tex_polka_dots",
            label = "Soft Dots",
            category = ScenicCategory.ALL,
            isTexture = true
        ),
        BackgroundAssetItem(
            id = "tex_marble_veins",
            label = "Stone Marble",
            category = ScenicCategory.ALL,
            isTexture = true
        ),
        BackgroundAssetItem(
            id = "tex_diagonal_stripe",
            label = "Diagonal Weave",
            category = ScenicCategory.ALL,
            isTexture = true
        ),
        BackgroundAssetItem(
            id = "tex_brush_grain",
            label = "Canvas Grain",
            category = ScenicCategory.ALL,
            isTexture = true
        )
    )

    fun findById(id: String?): BackgroundAssetItem? {
        if (id.isNullOrBlank()) return null
        return scenicAssets.firstOrNull { it.id == id }
            ?: textureAssets.firstOrNull { it.id == id }
    }

    fun filterScenes(category: ScenicCategory): List<BackgroundAssetItem> {
        return if (category == ScenicCategory.ALL) scenicAssets
        else scenicAssets.filter { it.category == category }
    }
}
