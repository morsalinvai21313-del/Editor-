package com.pixora.studio.adapters

import android.graphics.Bitmap
import android.graphics.Canvas
import android.util.LruCache
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.pixora.studio.R
import com.pixora.studio.editors.background.BackgroundAssetItem
import com.pixora.studio.databinding.ItemBgPresetBinding
import com.pixora.studio.editors.background.BackgroundAssetRenderer
import com.pixora.studio.rendering.ImageRenderPipeline
import com.pixora.studio.rendering.LayerThumbnailRenderer
import com.pixora.studio.models.SavedBackgroundPreset

sealed interface BgPresetCard {
    val keyId: String
    val displayLabel: String

    data class AssetCard(val asset: BackgroundAssetItem) : BgPresetCard {
        override val keyId: String get() = asset.id
        override val displayLabel: String get() = asset.label
    }

    data class SavedCard(val preset: SavedBackgroundPreset) : BgPresetCard {
        override val keyId: String get() = preset.id
        override val displayLabel: String get() = preset.name
    }
}

class BackgroundPresetAdapter(
    private val onSelect: (BgPresetCard) -> Unit,
    private val onDeleteSaved: ((SavedBackgroundPreset) -> Unit)? = null
) : RecyclerView.Adapter<BackgroundPresetAdapter.PresetViewHolder>() {

    private val items = mutableListOf<BgPresetCard>()
    private var selectedKey: String? = null

    private val cardThumbCache = object : LruCache<String, Bitmap>(6 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }

    fun submitCards(newCards: List<BgPresetCard>, activeKey: String?) {
        items.clear()
        items.addAll(newCards)
        selectedKey = activeKey
        notifyDataSetChanged()
    }

    fun setSelectedKey(activeKey: String?) {
        if (selectedKey == activeKey) return
        selectedKey = activeKey
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): PresetViewHolder {
        val binding = ItemBgPresetBinding.inflate(
            LayoutInflater.from(parent.context),
            parent,
            false
        )
        return PresetViewHolder(binding)
    }

    override fun onBindViewHolder(holder: PresetViewHolder, position: Int) {
        val card = items[position]
        holder.bind(card, card.keyId == selectedKey)
    }

    override fun getItemCount(): Int = items.size

    inner class PresetViewHolder(
        private val binding: ItemBgPresetBinding
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(card: BgPresetCard, isSelected: Boolean) {
            val ctx = binding.root.context
            binding.bgPresetRoot.setBackgroundResource(
                if (isSelected) R.drawable.bg_filter_selected else R.drawable.bg_filter_unselected
            )
            binding.tvBgPresetLabel.text = card.displayLabel

            val thumbKey = when (card) {
                is BgPresetCard.AssetCard -> "asset_${card.asset.id}"
                is BgPresetCard.SavedCard -> "saved_${card.preset.id}_${card.preset.state.hashCode()}"
            }
            var bmp = cardThumbCache.get(thumbKey)?.takeIf { !it.isRecycled }
            if (bmp == null) {
                bmp = when (card) {
                    is BgPresetCard.AssetCard -> {
                        val raw = BackgroundAssetRenderer.getOrRenderAssetBitmap(ctx, card.asset.id, 144, 112)
                        if (card.asset.isTexture) {
                            val composed = Bitmap.createBitmap(144, 112, Bitmap.Config.ARGB_8888)
                            val c = Canvas(composed)
                            c.drawColor(0xFF2B2F3D.toInt())
                            if (raw != null && !raw.isRecycled) {
                                c.drawBitmap(raw, null, android.graphics.RectF(0f, 0f, 144f, 112f), null)
                            }
                            composed
                        } else {
                            raw
                        }
                    }
                    is BgPresetCard.SavedCard -> {
                        val composed = Bitmap.createBitmap(144, 112, Bitmap.Config.ARGB_8888)
                        val c = Canvas(composed)
                        LayerThumbnailRenderer.drawCheckerboard(c, 144, 112, cellSize = 14)
                        ImageRenderPipeline.drawBackground(ctx, c, card.preset.state, 144, 112)
                        composed
                    }
                }
                if (bmp != null) {
                    cardThumbCache.put(thumbKey, bmp)
                }
            }
            binding.ivBgPresetPreview.setImageBitmap(bmp)

            if (card is BgPresetCard.SavedCard && onDeleteSaved != null) {
                binding.btnDeleteBgPreset.visibility = View.VISIBLE
                binding.btnDeleteBgPreset.setOnClickListener { onDeleteSaved.invoke(card.preset) }
            } else {
                binding.btnDeleteBgPreset.visibility = View.GONE
                binding.btnDeleteBgPreset.setOnClickListener(null)
            }

            binding.root.setOnClickListener { onSelect(card) }
        }
    }
}
