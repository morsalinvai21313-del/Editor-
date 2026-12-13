package com.pixora.studio.models

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes

data class HeroSlide(
    val id: String,
    @StringRes val badgeRes: Int,
    @StringRes val titleRes: Int,
    @StringRes val subtitleRes: Int,
    @DrawableRes val imageRes: Int
)

data class QuickActionItem(
    val id: String,
    @StringRes val labelRes: Int,
    @DrawableRes val iconRes: Int,
    val isHighlighted: Boolean = false
)

data class ToolItem(
    val id: String,
    @StringRes val labelRes: Int,
    @DrawableRes val iconRes: Int
)

data class AiStudioItem(
    val id: String,
    @StringRes val titleRes: Int,
    @StringRes val subtitleRes: Int,
    @DrawableRes val iconRes: Int,
    @DrawableRes val previewRes: Int
)

data class PhotoItem(
    val id: String,
    @StringRes val titleRes: Int,
    @DrawableRes val drawableRes: Int? = null,
    val uriString: String? = null
)

data class ProjectSummaryItem(
    val id: String,
    @StringRes val titleRes: Int,
    @StringRes val metaRes: Int,
    val badgeText: String,
    @DrawableRes val thumbRes: Int
)

data class TemplateItem(
    val id: String,
    @StringRes val titleRes: Int,
    val tagText: String,
    @DrawableRes val thumbRes: Int
)
