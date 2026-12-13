package com.pixora.studio.adapters

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.pixora.studio.R
import com.pixora.studio.databinding.ItemStickerBinding
import com.pixora.studio.editors.stickers.StickerAssetDecoder
import com.pixora.studio.models.StickerFormat
import com.pixora.studio.models.StickerLibraryAsset

data class StickerGridEntry(
    val asset: StickerLibraryAsset,
    val isFavorite: Boolean
)

class StickerAdapter(
    private val onStickerClick: (StickerLibraryAsset) -> Unit,
    private val onStickerPreview: (StickerLibraryAsset) -> Unit,
    private val onFavoriteToggle: (StickerLibraryAsset) -> Unit
) : ListAdapter<StickerGridEntry, StickerAdapter.StickerViewHolder>(DIFF) {

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): StickerViewHolder {
        val binding = ItemStickerBinding.inflate(
            LayoutInflater.from(parent.context),
            parent,
            false
        )
        return StickerViewHolder(binding)
    }

    override fun onBindViewHolder(holder: StickerViewHolder, position: Int) {
        holder.bind(getItem(position))
    }

    inner class StickerViewHolder(
        private val binding: ItemStickerBinding
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(entry: StickerGridEntry) {
            val item = entry.asset
            val ctx = binding.root.context
            binding.tvStickerLabel.text = item.name

            val showBadge = item.format != StickerFormat.VECTOR_DRAWABLE
            binding.tvStickerFormatBadge.visibility = if (showBadge) View.VISIBLE else View.GONE
            if (showBadge) {
                binding.tvStickerFormatBadge.text = item.format.label
            }

            binding.btnStickerFavorite.setImageResource(
                if (entry.isFavorite) R.drawable.ic_star_filled else R.drawable.ic_star_outline
            )
            binding.btnStickerFavorite.setColorFilter(
                ContextCompat.getColor(
                    ctx,
                    if (entry.isFavorite) R.color.accent_coral else R.color.text_secondary
                )
            )
            binding.btnStickerFavorite.setOnClickListener {
                onFavoriteToggle(item)
            }

            binding.ivStickerThumb.tag = item.id
            if (item.drawableRes != 0 && item.filePath.isNullOrBlank()) {
                binding.ivStickerThumb.setImageResource(item.drawableRes)
            } else {
                binding.ivStickerThumb.setImageDrawable(null)
                StickerAssetDecoder.loadThumbnailAsync(
                    context = ctx,
                    assetId = item.id,
                    thumbnailPath = item.thumbnailPath,
                    assetPath = item.filePath,
                    drawableRes = item.drawableRes,
                    format = item.format
                ) { loadedId, bmp ->
                    if (binding.ivStickerThumb.tag == loadedId && bmp != null && !bmp.isRecycled) {
                        binding.ivStickerThumb.setImageBitmap(bmp)
                    }
                }
            }

            binding.root.setOnClickListener { onStickerClick(item) }
            binding.root.setOnLongClickListener {
                onStickerPreview(item)
                true
            }
        }
    }

    companion object {
        private val DIFF = object : DiffUtil.ItemCallback<StickerGridEntry>() {
            override fun areItemsTheSame(oldItem: StickerGridEntry, newItem: StickerGridEntry): Boolean =
                oldItem.asset.id == newItem.asset.id

            override fun areContentsTheSame(oldItem: StickerGridEntry, newItem: StickerGridEntry): Boolean =
                oldItem == newItem
        }
    }
}
