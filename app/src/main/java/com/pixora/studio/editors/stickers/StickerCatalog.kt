package com.pixora.studio.editors.stickers

import android.graphics.Color
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import com.pixora.studio.R

data class StickerAsset(
    val id: String,
    @DrawableRes val drawableRes: Int,
    @StringRes val labelRes: Int
)

object StickerCatalog {

    fun getStickers(): List<StickerAsset> = listOf(
        StickerAsset("sparkle", R.drawable.sticker_sparkle, R.string.sticker_sparkle),
        StickerAsset("heart", R.drawable.sticker_heart, R.string.sticker_heart),
        StickerAsset("star", R.drawable.sticker_star, R.string.sticker_star),
        StickerAsset("sun", R.drawable.sticker_sun, R.string.sticker_sun),
        StickerAsset("smile", R.drawable.sticker_smile, R.string.sticker_smile),
        StickerAsset("fire", R.drawable.sticker_fire, R.string.sticker_fire),
        StickerAsset("crown", R.drawable.sticker_crown, R.string.sticker_crown),
        StickerAsset("camera", R.drawable.sticker_camera, R.string.sticker_camera),
        StickerAsset("verified", R.drawable.sticker_verified, R.string.sticker_verified),
        StickerAsset("bolt", R.drawable.sticker_bolt, R.string.sticker_bolt),
        StickerAsset("leaf", R.drawable.sticker_leaf, R.string.sticker_leaf),
        StickerAsset("diamond", R.drawable.sticker_diamond, R.string.sticker_diamond)
    )

    fun getTextColors(): List<Int> = listOf(
        Color.WHITE,
        0xFF121214.toInt(),
        0xFFFF525A.toInt(),
        0xFFFFD54F.toInt(),
        0xFF4FC3F7.toInt(),
        0xFF66BB6A.toInt(),
        0xFFA78BFA.toInt(),
        0xFFEC3874.toInt()
    )

    fun getSolidBackgroundColors(): List<Int> = listOf(
        0xFF050505.toInt(),
        Color.WHITE,
        0xFFF5EFE6.toInt(),
        0xFFFF525A.toInt(),
        0xFF1F1638.toInt(),
        0xFF0F2027.toInt(),
        0xFF1B4332.toInt(),
        0xFF4A1942.toInt()
    )
}
