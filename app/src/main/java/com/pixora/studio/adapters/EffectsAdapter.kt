package com.pixora.studio.adapters

import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.RecyclerView
import com.pixora.studio.R
import com.pixora.studio.databinding.ItemEffectCardBinding
import com.pixora.studio.models.VisualEffectType

class EffectsAdapter(
    private val onSelectAdd: (VisualEffectType) -> Unit,
    private val onOpenPreview: (VisualEffectType) -> Unit,
    private val onToggleFavorite: (VisualEffectType) -> Unit
) : RecyclerView.Adapter<EffectsAdapter.ViewHolder>() {

    private var items: List<VisualEffectType> = emptyList()
    private var favorites: Set<VisualEffectType> = emptySet()
    private var thumbnails: Map<VisualEffectType, Bitmap> = emptyMap()
    private var activeType: VisualEffectType? = null

    fun submitList(
        newItems: List<VisualEffectType>,
        newFavorites: Set<VisualEffectType>,
        newThumbs: Map<VisualEffectType, Bitmap>,
        newActiveType: VisualEffectType?
    ) {
        items = newItems
        favorites = newFavorites
        thumbnails = newThumbs
        activeType = newActiveType
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val binding = ItemEffectCardBinding.inflate(
            LayoutInflater.from(parent.context),
            parent,
            false
        )
        return ViewHolder(binding)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        holder.bind(items[position])
    }

    override fun getItemCount(): Int = items.size

    inner class ViewHolder(
        private val binding: ItemEffectCardBinding
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(type: VisualEffectType) {
            val ctx = binding.root.context
            val isSelected = type == activeType
            val isFav = type in favorites
            val dp = ctx.resources.displayMetrics.density

            binding.tvEffectCardName.setText(type.labelRes)
            binding.tvEffectCategoryBadge.text = ctx.getString(type.category.labelRes).uppercase()

            val thumb = thumbnails[type]
            if (thumb != null && !thumb.isRecycled) {
                binding.ivEffectThumb.setImageBitmap(thumb)
            } else {
                binding.ivEffectThumb.setImageDrawable(null)
            }

            binding.cardEffectItem.strokeWidth = if (isSelected) (2f * dp).toInt() else (1f * dp).toInt()
            binding.cardEffectItem.strokeColor = ContextCompat.getColor(
                ctx,
                if (isSelected) R.color.accent_coral else R.color.border_hairline
            )

            binding.btnEffectFavorite.setImageResource(
                if (isFav) R.drawable.ic_star_filled else R.drawable.ic_star_outline
            )
            binding.btnEffectFavorite.imageTintList = ColorStateList.valueOf(
                ContextCompat.getColor(ctx, if (isFav) R.color.accent_coral else R.color.text_secondary)
            )

            binding.cardEffectItem.setOnClickListener { onSelectAdd(type) }
            binding.cardEffectItem.setOnLongClickListener {
                onOpenPreview(type)
                true
            }
            binding.btnEffectPreviewInfo.setOnClickListener { onOpenPreview(type) }
            binding.btnEffectFavorite.setOnClickListener { onToggleFavorite(type) }
        }
    }
}
