package com.pixora.studio.adapters

import android.graphics.drawable.GradientDrawable
import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.pixora.studio.R
import com.pixora.studio.databinding.ItemColorSwatchBinding
import com.pixora.studio.models.BackgroundGradientPreset
import com.pixora.studio.models.TextGradientConfig

sealed interface SwatchOption {
    data class SolidColor(val colorInt: Int) : SwatchOption
    data class GradientOption(val preset: BackgroundGradientPreset) : SwatchOption
    data class CustomGradient(val config: TextGradientConfig) : SwatchOption
}

class ColorSwatchAdapter(
    private var options: List<SwatchOption>,
    private val onSelect: (SwatchOption) -> Unit
) : RecyclerView.Adapter<ColorSwatchAdapter.SwatchViewHolder>() {

    private var selectedOption: SwatchOption? = null

    fun submitOptions(newOptions: List<SwatchOption>, selected: SwatchOption? = selectedOption) {
        options = newOptions
        selectedOption = selected
        notifyDataSetChanged()
    }

    fun setSelected(option: SwatchOption?) {
        selectedOption = option
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): SwatchViewHolder {
        val binding = ItemColorSwatchBinding.inflate(
            LayoutInflater.from(parent.context),
            parent,
            false
        )
        return SwatchViewHolder(binding)
    }

    override fun onBindViewHolder(holder: SwatchViewHolder, position: Int) {
        val opt = options[position]
        holder.bind(opt, opt == selectedOption)
    }

    override fun getItemCount(): Int = options.size

    inner class SwatchViewHolder(
        private val binding: ItemColorSwatchBinding
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(option: SwatchOption, isSelected: Boolean) {
            val drawable = when (option) {
                is SwatchOption.SolidColor -> GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(option.colorInt)
                    setStroke(2, 0x44FFFFFF)
                }
                is SwatchOption.GradientOption -> GradientDrawable(
                    GradientDrawable.Orientation.TL_BR,
                    intArrayOf(option.preset.startColor, option.preset.endColor)
                ).apply {
                    shape = GradientDrawable.OVAL
                    setStroke(2, 0x44FFFFFF)
                }
                is SwatchOption.CustomGradient -> GradientDrawable(
                    GradientDrawable.Orientation.LEFT_RIGHT,
                    option.config.normalizedColors()
                ).apply {
                    shape = GradientDrawable.OVAL
                    setStroke(2, 0x44FFFFFF)
                }
            }
            binding.viewSwatchFill.background = drawable
            binding.viewSwatchRing.setBackgroundResource(
                if (isSelected) R.drawable.bg_filter_selected else R.drawable.bg_filter_unselected
            )
            binding.root.setOnClickListener { onSelect(option) }
        }
    }
}
