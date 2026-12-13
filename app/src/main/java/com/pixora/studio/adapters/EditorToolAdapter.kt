package com.pixora.studio.adapters

import android.content.res.ColorStateList
import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.RecyclerView
import com.pixora.studio.R
import com.pixora.studio.databinding.ItemEditorToolBinding
import com.pixora.studio.models.ContextualToolActionId
import com.pixora.studio.models.ContextualToolItem
import com.pixora.studio.models.ContextualToolbarResolver
import com.pixora.studio.models.EditorToolType

class EditorToolAdapter(
    initialItems: List<ContextualToolItem> = ContextualToolbarResolver.generalTools,
    private val onToolSelected: (ContextualToolItem) -> Unit
) : RecyclerView.Adapter<EditorToolAdapter.ToolViewHolder>() {

    private var items: List<ContextualToolItem> = initialItems
    private var activeActionId: ContextualToolActionId? = null
    private var activeEditorTool: EditorToolType? = null

    fun currentItems(): List<ContextualToolItem> = items

    fun submitContext(
        newItems: List<ContextualToolItem>,
        actionId: ContextualToolActionId?,
        editorTool: EditorToolType?
    ) {
        if (items == newItems && activeActionId == actionId && activeEditorTool == editorTool) {
            return
        }
        items = newItems
        activeActionId = actionId
        activeEditorTool = editorTool
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ToolViewHolder {
        val binding = ItemEditorToolBinding.inflate(
            LayoutInflater.from(parent.context),
            parent,
            false
        )
        return ToolViewHolder(binding)
    }

    override fun onBindViewHolder(holder: ToolViewHolder, position: Int) {
        val item = items[position]
        val isSelected = when {
            activeEditorTool == null -> false
            activeActionId != null -> item.id == activeActionId
            else -> item.linkedEditorTool == activeEditorTool
        }
        holder.bind(item, isSelected)
    }

    override fun getItemCount(): Int = items.size

    inner class ToolViewHolder(
        private val binding: ItemEditorToolBinding
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(item: ContextualToolItem, isSelected: Boolean) {
            val ctx = binding.root.context
            binding.root.tag = "tool_${item.id.name.lowercase()}"
            binding.ivEditorToolIcon.setImageResource(item.iconRes)
            binding.tvEditorToolLabel.setText(item.labelRes)
            binding.cardEditorTool.contentDescription = ctx.getString(item.labelRes)

            val accent = ContextCompat.getColor(ctx, R.color.accent_coral)
            val primary = ContextCompat.getColor(ctx, R.color.text_primary)
            val secondary = ContextCompat.getColor(ctx, R.color.text_secondary)
            val strokeColor = if (isSelected) accent else ContextCompat.getColor(ctx, R.color.border_hairline)
            val bgColor = if (isSelected) {
                ContextCompat.getColor(ctx, R.color.surface_pro_tint)
            } else {
                ContextCompat.getColor(ctx, R.color.surface_card)
            }

            binding.cardEditorTool.strokeColor = strokeColor
            binding.cardEditorTool.setCardBackgroundColor(bgColor)

            val iconTint = when {
                item.isDestructive -> accent
                isSelected -> accent
                else -> primary
            }
            val labelColor = when {
                item.isDestructive -> accent
                isSelected -> primary
                else -> secondary
            }
            binding.ivEditorToolIcon.imageTintList = ColorStateList.valueOf(iconTint)
            binding.tvEditorToolLabel.setTextColor(labelColor)

            binding.root.setOnClickListener { onToolSelected(item) }
        }
    }
}
