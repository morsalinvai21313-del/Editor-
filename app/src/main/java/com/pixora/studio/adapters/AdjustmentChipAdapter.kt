package com.pixora.studio.adapters

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.RecyclerView
import com.pixora.studio.R
import com.pixora.studio.databinding.ItemAdjustmentChipBinding
import com.pixora.studio.models.AdjustmentState
import com.pixora.studio.models.AdjustmentType
import kotlin.math.abs

class AdjustmentChipAdapter(
    private val items: List<AdjustmentType>,
    private val onSelect: (AdjustmentType) -> Unit
) : RecyclerView.Adapter<AdjustmentChipAdapter.ChipViewHolder>() {

    private var selectedType: AdjustmentType = AdjustmentType.BRIGHTNESS
    private var currentState: AdjustmentState = AdjustmentState()

    fun updateSelection(type: AdjustmentType, state: AdjustmentState) {
        selectedType = type
        currentState = state
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ChipViewHolder {
        val binding = ItemAdjustmentChipBinding.inflate(
            LayoutInflater.from(parent.context),
            parent,
            false
        )
        return ChipViewHolder(binding)
    }

    override fun onBindViewHolder(holder: ChipViewHolder, position: Int) {
        val item = items[position]
        holder.bind(
            type = item,
            isSelected = item == selectedType,
            isModified = abs(currentState.getValue(item)) > 0.5f
        )
    }

    override fun getItemCount(): Int = items.size

    inner class ChipViewHolder(
        private val binding: ItemAdjustmentChipBinding
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(type: AdjustmentType, isSelected: Boolean, isModified: Boolean) {
            val ctx = binding.root.context
            binding.tvAdjustmentChipLabel.setText(type.labelRes)
            binding.chipAdjustmentBg.setBackgroundResource(
                if (isSelected) R.drawable.bg_pill_coral else R.drawable.bg_pill_dark
            )
            binding.tvAdjustmentChipLabel.setTextColor(
                ContextCompat.getColor(
                    ctx,
                    if (isSelected) R.color.text_primary else R.color.text_secondary
                )
            )
            binding.viewModifiedDot.visibility = if (isModified) View.VISIBLE else View.GONE
            binding.root.setOnClickListener { onSelect(type) }
        }
    }
}
