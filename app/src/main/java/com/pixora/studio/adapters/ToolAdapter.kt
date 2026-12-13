package com.pixora.studio.adapters

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.pixora.studio.databinding.ItemToolBinding
import com.pixora.studio.models.ToolItem

class ToolAdapter(
    private val items: List<ToolItem>,
    private val onItemClick: (ToolItem) -> Unit
) : RecyclerView.Adapter<ToolAdapter.ToolViewHolder>() {

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ToolViewHolder {
        val binding = ItemToolBinding.inflate(
            LayoutInflater.from(parent.context),
            parent,
            false
        )
        return ToolViewHolder(binding)
    }

    override fun onBindViewHolder(holder: ToolViewHolder, position: Int) {
        holder.bind(items[position])
    }

    override fun getItemCount(): Int = items.size

    inner class ToolViewHolder(
        private val binding: ItemToolBinding
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(item: ToolItem) {
            binding.ivToolIcon.setImageResource(item.iconRes)
            binding.tvToolLabel.setText(item.labelRes)
            binding.cardTool.setOnClickListener { onItemClick(item) }
        }
    }
}
