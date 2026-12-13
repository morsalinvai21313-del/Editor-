package com.pixora.studio.adapters

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.pixora.studio.databinding.ItemTemplateBinding
import com.pixora.studio.models.TemplateItem

class TemplateAdapter(
    private val items: List<TemplateItem>,
    private val onItemClick: (TemplateItem) -> Unit
) : RecyclerView.Adapter<TemplateAdapter.TemplateViewHolder>() {

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): TemplateViewHolder {
        val binding = ItemTemplateBinding.inflate(
            LayoutInflater.from(parent.context),
            parent,
            false
        )
        return TemplateViewHolder(binding)
    }

    override fun onBindViewHolder(holder: TemplateViewHolder, position: Int) {
        holder.bind(items[position])
    }

    override fun getItemCount(): Int = items.size

    inner class TemplateViewHolder(
        private val binding: ItemTemplateBinding
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(item: TemplateItem) {
            val ctx = binding.root.context
            binding.ivTemplateThumb.setImageResource(item.thumbRes)
            binding.ivTemplateThumb.contentDescription = ctx.getString(item.titleRes)
            binding.tvTemplateTag.text = item.tagText
            binding.tvTemplateTitle.setText(item.titleRes)
            binding.cardTemplate.setOnClickListener { onItemClick(item) }
        }
    }
}
