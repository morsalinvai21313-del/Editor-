package com.pixora.studio.adapters

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.pixora.studio.R
import com.pixora.studio.databinding.ItemStickerPackBinding
import com.pixora.studio.editors.stickers.StickerAssetDecoder
import com.pixora.studio.models.StickerLibraryAsset
import com.pixora.studio.models.StickerPack

data class StickerPackUiItem(
    val pack: StickerPack,
    val coverAsset: StickerLibraryAsset?
)

class StickerPackAdapter(
    private val onPackClick: (StickerPack) -> Unit,
    private val onPackMenuClick: (StickerPack) -> Unit
) : RecyclerView.Adapter<StickerPackAdapter.PackViewHolder>() {

    private var items: List<StickerPackUiItem> = emptyList()

    fun submitPacks(newItems: List<StickerPackUiItem>) {
        items = newItems
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): PackViewHolder {
        val binding = ItemStickerPackBinding.inflate(
            LayoutInflater.from(parent.context),
            parent,
            false
        )
        return PackViewHolder(binding)
    }

    override fun onBindViewHolder(holder: PackViewHolder, position: Int) {
        holder.bind(items[position])
    }

    override fun getItemCount(): Int = items.size

    inner class PackViewHolder(
        private val binding: ItemStickerPackBinding
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(item: StickerPackUiItem) {
            val ctx = binding.root.context
            binding.tvPackName.text = item.pack.name
            binding.tvPackMeta.text = ctx.getString(R.string.sticker_pack_count, item.pack.stickerIds.size)

            val cover = item.coverAsset
            binding.ivPackCover.tag = cover?.id
            if (cover == null) {
                binding.ivPackCover.setImageResource(R.drawable.ic_stickers)
            } else if (cover.drawableRes != 0 && cover.filePath.isNullOrBlank()) {
                binding.ivPackCover.setImageResource(cover.drawableRes)
            } else {
                StickerAssetDecoder.loadThumbnailAsync(
                    context = ctx,
                    assetId = cover.id,
                    thumbnailPath = cover.thumbnailPath,
                    assetPath = cover.filePath,
                    drawableRes = cover.drawableRes,
                    format = cover.format
                ) { loadedId, bmp ->
                    if (binding.ivPackCover.tag == loadedId && bmp != null && !bmp.isRecycled) {
                        binding.ivPackCover.setImageBitmap(bmp)
                    }
                }
            }

            binding.root.setOnClickListener { onPackClick(item.pack) }
            binding.btnPackMore.setOnClickListener { onPackMenuClick(item.pack) }
        }
    }
}
