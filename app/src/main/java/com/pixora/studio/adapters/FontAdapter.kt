package com.pixora.studio.adapters

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.RecyclerView
import com.pixora.studio.R
import com.pixora.studio.databinding.ItemFontPreviewBinding
import com.pixora.studio.editors.typography.FontDescriptor
import com.pixora.studio.editors.typography.FontManager
import com.pixora.studio.editors.typography.FontSourceType

class FontAdapter(
    private val onSelect: (FontDescriptor) -> Unit,
    private val onToggleFavorite: (FontDescriptor) -> Unit
) : RecyclerView.Adapter<FontAdapter.FontViewHolder>() {

    private var items: List<FontDescriptor> = emptyList()
    private var selectedFontId: String? = null
    private var previewSample: String = "Pixora Studio"
    private var favoriteIds: Set<String> = emptySet()

    fun submitList(
        fonts: List<FontDescriptor>,
        activeFontId: String?,
        sampleText: String,
        favorites: Set<String>
    ) {
        items = fonts
        selectedFontId = activeFontId
        previewSample = sampleText.ifBlank { "Pixora Studio" }
        favoriteIds = favorites
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): FontViewHolder {
        val binding = ItemFontPreviewBinding.inflate(
            LayoutInflater.from(parent.context),
            parent,
            false
        )
        return FontViewHolder(binding)
    }

    override fun onBindViewHolder(holder: FontViewHolder, position: Int) {
        val desc = items[position]
        holder.bind(desc, desc.id == selectedFontId, desc.id in favoriteIds)
    }

    override fun getItemCount(): Int = items.size

    inner class FontViewHolder(
        private val binding: ItemFontPreviewBinding
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(desc: FontDescriptor, isSelected: Boolean, isFav: Boolean) {
            val ctx = binding.root.context
            binding.fontItemRoot.setBackgroundResource(
                if (isSelected) R.drawable.bg_filter_selected else R.drawable.bg_card_surface
            )
            binding.tvFontPreview.text = previewSample
            binding.tvFontPreview.typeface = FontManager.getBaseTypeface(ctx, desc.id)

            val sourceTag = when (desc.sourceType) {
                FontSourceType.BUNDLED -> "Studio"
                FontSourceType.SYSTEM -> "System"
                FontSourceType.CUSTOM -> "Custom"
            }
            binding.tvFontName.text = "${desc.displayName} • $sourceTag"
            binding.btnFontFavorite.setImageResource(
                if (isFav) R.drawable.ic_star_filled else R.drawable.ic_star_outline
            )
            binding.btnFontFavorite.setColorFilter(
                ContextCompat.getColor(
                    ctx,
                    if (isFav) R.color.accent_coral else R.color.text_muted
                )
            )

            binding.fontItemRoot.setOnClickListener { onSelect(desc) }
            binding.btnFontFavorite.setOnClickListener { onToggleFavorite(desc) }
        }
    }
}
