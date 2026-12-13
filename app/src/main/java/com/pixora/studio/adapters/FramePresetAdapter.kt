package com.pixora.studio.adapters

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.pixora.studio.R
import com.pixora.studio.databinding.ItemFramePresetBinding
import com.pixora.studio.editors.stickers.FrameOverlayRenderer
import com.pixora.studio.models.FramePresetDefinition

data class FramePresetUiItem(
    val preset: FramePresetDefinition,
    val isSelected: Boolean
)

class FramePresetAdapter(
    private val onPresetClick: (FramePresetDefinition) -> Unit
) : ListAdapter<FramePresetUiItem, FramePresetAdapter.FrameViewHolder>(DIFF) {

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): FrameViewHolder {
        val binding = ItemFramePresetBinding.inflate(
            LayoutInflater.from(parent.context),
            parent,
            false
        )
        return FrameViewHolder(binding)
    }

    override fun onBindViewHolder(holder: FrameViewHolder, position: Int) {
        holder.bind(getItem(position))
    }

    inner class FrameViewHolder(
        private val binding: ItemFramePresetBinding
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(item: FramePresetUiItem) {
            val preset = item.preset
            val ctx = binding.root.context
            binding.tvFrameName.text = preset.name
            val thumb = FrameOverlayRenderer.renderPresetThumbnail(preset, 128)
            binding.ivFrameThumb.setImageBitmap(thumb)
            binding.cardFramePreset.strokeWidth = if (item.isSelected) 2 else 1
            binding.cardFramePreset.strokeColor = ContextCompat.getColor(
                ctx,
                if (item.isSelected) R.color.accent_coral else R.color.border_hairline
            )
            binding.root.setOnClickListener { onPresetClick(preset) }
        }
    }

    companion object {
        private val DIFF = object : DiffUtil.ItemCallback<FramePresetUiItem>() {
            override fun areItemsTheSame(oldItem: FramePresetUiItem, newItem: FramePresetUiItem): Boolean =
                oldItem.preset.id == newItem.preset.id

            override fun areContentsTheSame(oldItem: FramePresetUiItem, newItem: FramePresetUiItem): Boolean =
                oldItem == newItem
        }
    }
}
