package com.pixora.studio.adapters

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.pixora.studio.databinding.ItemProjectBinding
import com.pixora.studio.models.ProjectSummaryItem

class ProjectCardAdapter(
    private val items: List<ProjectSummaryItem>,
    private val onItemClick: (ProjectSummaryItem) -> Unit
) : RecyclerView.Adapter<ProjectCardAdapter.ProjectViewHolder>() {

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ProjectViewHolder {
        val binding = ItemProjectBinding.inflate(
            LayoutInflater.from(parent.context),
            parent,
            false
        )
        return ProjectViewHolder(binding)
    }

    override fun onBindViewHolder(holder: ProjectViewHolder, position: Int) {
        holder.bind(items[position])
    }

    override fun getItemCount(): Int = items.size

    inner class ProjectViewHolder(
        private val binding: ItemProjectBinding
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(item: ProjectSummaryItem) {
            val ctx = binding.root.context
            binding.ivProjectThumb.setImageResource(item.thumbRes)
            binding.ivProjectThumb.contentDescription = ctx.getString(item.titleRes)
            binding.tvProjectBadge.text = item.badgeText
            binding.tvProjectTitle.setText(item.titleRes)
            binding.tvProjectMeta.setText(item.metaRes)
            binding.cardProject.setOnClickListener { onItemClick(item) }
        }
    }
}
