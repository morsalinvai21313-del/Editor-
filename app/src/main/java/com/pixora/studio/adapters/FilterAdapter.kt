package com.pixora.studio.adapters

import android.graphics.Bitmap
import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.RecyclerView
import com.pixora.studio.R
import com.pixora.studio.databinding.ItemFilterBinding
import com.pixora.studio.models.FilterPreset

data class FilterPreviewItem(
    val preset: FilterPreset,
    val thumbnail: Bitmap?
)

class FilterAdapter(
    private val onSelect: (FilterPreset) -> Unit
) : RecyclerView.Adapter<FilterAdapter.FilterViewHolder>() {

    private var items: List<FilterPreviewItem> =
        FilterPreset.entries.filter { it != FilterPreset.CUSTOM }.map { FilterPreviewItem(it, null) }
    private var selectedPreset: FilterPreset = FilterPreset.ORIGINAL

    fun submitThumbnails(newItems: List<FilterPreviewItem>) {
        items = newItems.filter { it.preset != FilterPreset.CUSTOM }
        notifyDataSetChanged()
    }

    fun setSelected(preset: FilterPreset) {
        if (selectedPreset == preset) return
        selectedPreset = preset
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): FilterViewHolder {
        val binding = ItemFilterBinding.inflate(
            LayoutInflater.from(parent.context),
            parent,
            false
        )
        return FilterViewHolder(binding)
    }

    override fun onBindViewHolder(holder: FilterViewHolder, position: Int) {
        val item = items[position]
        holder.bind(item, item.preset == selectedPreset)
    }

    override fun getItemCount(): Int = items.size

    inner class FilterViewHolder(
        private val binding: ItemFilterBinding
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(item: FilterPreviewItem, isSelected: Boolean) {
            val ctx = binding.root.context
            binding.tvFilterLabel.setText(item.preset.labelRes)
            if (item.thumbnail != null && !item.thumbnail.isRecycled) {
                binding.ivFilterThumb.setImageBitmap(item.thumbnail)
            } else {
                binding.ivFilterThumb.setImageDrawable(null)
            }
            binding.viewFilterBorder.setBackgroundResource(
                if (isSelected) R.drawable.bg_filter_selected else R.drawable.bg_filter_unselected
            )
            binding.tvFilterLabel.setTextColor(
                ContextCompat.getColor(
                    ctx,
                    if (isSelected) R.color.accent_coral else R.color.text_secondary
                )
            )
            binding.root.setOnClickListener { onSelect(item.preset) }
        }
    }
}
