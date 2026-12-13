package com.pixora.studio.adapters

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.pixora.studio.databinding.ItemHeroBannerBinding
import com.pixora.studio.models.HeroSlide

class HeroBannerAdapter(
    private val slides: List<HeroSlide>,
    private val onSlideClick: (HeroSlide) -> Unit,
    private val onQuickEditClick: (HeroSlide) -> Unit
) : RecyclerView.Adapter<HeroBannerAdapter.HeroViewHolder>() {

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): HeroViewHolder {
        val binding = ItemHeroBannerBinding.inflate(
            LayoutInflater.from(parent.context),
            parent,
            false
        )
        return HeroViewHolder(binding)
    }

    override fun onBindViewHolder(holder: HeroViewHolder, position: Int) {
        holder.bind(slides[position])
    }

    override fun getItemCount(): Int = slides.size

    inner class HeroViewHolder(
        private val binding: ItemHeroBannerBinding
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(item: HeroSlide) {
            val ctx = binding.root.context
            binding.ivHeroImage.setImageResource(item.imageRes)
            binding.ivHeroImage.contentDescription = ctx.getString(item.titleRes)
            binding.tvHeroBadge.text = ctx.getString(item.badgeRes)
            binding.tvHeroTitle.text = ctx.getString(item.titleRes)
            binding.tvHeroSubtitle.text = ctx.getString(item.subtitleRes)
            binding.root.setOnClickListener { onSlideClick(item) }
            binding.btnHeroQuickEdit.setOnClickListener { onQuickEditClick(item) }
        }
    }
}
