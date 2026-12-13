package com.pixora.studio.adapters

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.pixora.studio.databinding.ItemAiStudioBinding
import com.pixora.studio.models.AiStudioItem

class AiStudioAdapter(
    private val items: List<AiStudioItem>,
    private val onItemClick: (AiStudioItem) -> Unit
) : RecyclerView.Adapter<AiStudioAdapter.AiStudioViewHolder>() {

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): AiStudioViewHolder {
        val binding = ItemAiStudioBinding.inflate(
            LayoutInflater.from(parent.context),
            parent,
            false
        )
        return AiStudioViewHolder(binding)
    }

    override fun onBindViewHolder(holder: AiStudioViewHolder, position: Int) {
        holder.bind(items[position])
    }

    override fun getItemCount(): Int = items.size

    inner class AiStudioViewHolder(
        private val binding: ItemAiStudioBinding
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(item: AiStudioItem) {
            binding.ivAiPreview.setImageResource(item.previewRes)
            binding.ivAiIcon.setImageResource(item.iconRes)
            binding.tvAiTitle.setText(item.titleRes)
            binding.tvAiSubtitle.setText(item.subtitleRes)
            binding.cardAiStudio.setOnClickListener { onItemClick(item) }
        }
    }
}
