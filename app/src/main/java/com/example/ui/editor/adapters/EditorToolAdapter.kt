package com.example.ui.editor.adapters

import android.content.res.ColorStateList
import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.RecyclerView
import com.example.R
import com.example.databinding.ItemEditorToolBinding
import com.example.model.EditorToolType

class EditorToolAdapter(
    private val tools: List<EditorToolType>,
    private val onToolSelected: (EditorToolType) -> Unit
) : RecyclerView.Adapter<EditorToolAdapter.ToolViewHolder>() {

    private var activeTool: EditorToolType? = null

    fun setActiveTool(tool: EditorToolType?) {
        if (activeTool == tool) return
        activeTool = tool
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
        holder.bind(tools[position], tools[position] == activeTool)
    }

    override fun getItemCount(): Int = tools.size

    inner class ToolViewHolder(
        private val binding: ItemEditorToolBinding
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(tool: EditorToolType, isSelected: Boolean) {
            val ctx = binding.root.context
            binding.ivEditorToolIcon.setImageResource(tool.iconRes)
            binding.tvEditorToolLabel.setText(tool.labelRes)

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
            binding.ivEditorToolIcon.imageTintList = ColorStateList.valueOf(if (isSelected) accent else primary)
            binding.tvEditorToolLabel.setTextColor(if (isSelected) primary else secondary)

            binding.root.setOnClickListener { onToolSelected(tool) }
        }
    }
}
