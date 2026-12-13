package com.pixora.studio.adapters

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.RecyclerView
import com.pixora.studio.R
import com.pixora.studio.databinding.ItemCropRatioBinding
import com.pixora.studio.models.CropAspectRatio

class CropRatioAdapter(
    private val ratios: List<CropAspectRatio>,
    private val onSelect: (CropAspectRatio) -> Unit
) : RecyclerView.Adapter<CropRatioAdapter.RatioViewHolder>() {

    private var selected: CropAspectRatio = CropAspectRatio.FREE

    fun setSelected(ratio: CropAspectRatio) {
        if (selected == ratio) return
        selected = ratio
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RatioViewHolder {
        val binding = ItemCropRatioBinding.inflate(
            LayoutInflater.from(parent.context),
            parent,
            false
        )
        return RatioViewHolder(binding)
    }

    override fun onBindViewHolder(holder: RatioViewHolder, position: Int) {
        val item = ratios[position]
        holder.bind(item, item == selected)
    }

    override fun getItemCount(): Int = ratios.size

    inner class RatioViewHolder(
        private val binding: ItemCropRatioBinding
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(item: CropAspectRatio, isSelected: Boolean) {
            val ctx = binding.root.context
            binding.tvCropRatioLabel.setText(item.labelRes)
            binding.tvCropRatioLabel.setBackgroundResource(
                if (isSelected) R.drawable.bg_pill_coral else R.drawable.bg_pill_dark
            )
            binding.tvCropRatioLabel.setTextColor(
                ContextCompat.getColor(
                    ctx,
                    if (isSelected) R.color.text_primary else R.color.text_secondary
                )
            )
            binding.root.setOnClickListener { onSelect(item) }
        }
    }
}
