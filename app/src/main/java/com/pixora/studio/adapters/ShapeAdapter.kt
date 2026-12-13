package com.pixora.studio.adapters

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.RecyclerView
import com.pixora.studio.R
import com.pixora.studio.databinding.ItemShapeOptionBinding
import com.pixora.studio.models.ShapeType

class ShapeAdapter(
    private val onSelect: (ShapeType) -> Unit
) : RecyclerView.Adapter<ShapeAdapter.ShapeViewHolder>() {

    private var items: List<ShapeType> = emptyList()
    private var selectedType: ShapeType? = null

    fun submitShapes(shapes: List<ShapeType>, active: ShapeType?) {
        items = shapes
        selectedType = active
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ShapeViewHolder {
        val binding = ItemShapeOptionBinding.inflate(
            LayoutInflater.from(parent.context),
            parent,
            false
        )
        return ShapeViewHolder(binding)
    }

    override fun onBindViewHolder(holder: ShapeViewHolder, position: Int) {
        val type = items[position]
        holder.bind(type, type == selectedType)
    }

    override fun getItemCount(): Int = items.size

    inner class ShapeViewHolder(
        private val binding: ItemShapeOptionBinding
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(type: ShapeType, isSelected: Boolean) {
            val ctx = binding.root.context
            binding.shapeItemRoot.setBackgroundResource(
                if (isSelected) R.drawable.bg_filter_selected else R.drawable.bg_card_surface
            )
            val color = ContextCompat.getColor(
                ctx,
                if (isSelected) R.color.accent_coral else R.color.text_primary
            )
            binding.shapePreviewThumb.setShape(type, color)
            binding.tvShapeLabel.setText(type.labelRes)
            binding.tvShapeLabel.setTextColor(
                ContextCompat.getColor(
                    ctx,
                    if (isSelected) R.color.text_primary else R.color.text_secondary
                )
            )
            binding.shapeItemRoot.setOnClickListener { onSelect(type) }
        }
    }
}
