package com.pixora.studio.adapters

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.pixora.studio.databinding.ItemQuickActionBinding
import com.pixora.studio.models.QuickActionItem

class QuickActionAdapter(
    private val items: List<QuickActionItem>,
    private val onItemClick: (QuickActionItem) -> Unit
) : RecyclerView.Adapter<QuickActionAdapter.QuickActionViewHolder>() {

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): QuickActionViewHolder {
        val binding = ItemQuickActionBinding.inflate(
            LayoutInflater.from(parent.context),
            parent,
            false
        )
        return QuickActionViewHolder(binding)
    }

    override fun onBindViewHolder(holder: QuickActionViewHolder, position: Int) {
        holder.bind(items[position])
    }

    override fun getItemCount(): Int = items.size

    inner class QuickActionViewHolder(
        private val binding: ItemQuickActionBinding
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(item: QuickActionItem) {
            binding.ivQuickActionIcon.setImageResource(item.iconRes)
            binding.tvQuickActionLabel.setText(item.labelRes)
            binding.cardQuickAction.setOnClickListener { onItemClick(item) }
        }
    }
}
