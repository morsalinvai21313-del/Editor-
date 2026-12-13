package com.pixora.studio.adapters

import android.net.Uri
import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import coil.load
import com.pixora.studio.databinding.ItemCollectionGridBinding

data class CollectionGridItem(
    val id: String,
    val title: String,
    val drawableRes: Int? = null,
    val uriString: String? = null
)

class CollectionGridAdapter(
    private var items: List<CollectionGridItem>,
    private val onItemClick: (CollectionGridItem) -> Unit
) : RecyclerView.Adapter<CollectionGridAdapter.GridViewHolder>() {

    fun submitList(newItems: List<CollectionGridItem>) {
        items = newItems
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): GridViewHolder {
        val binding = ItemCollectionGridBinding.inflate(
            LayoutInflater.from(parent.context),
            parent,
            false
        )
        return GridViewHolder(binding)
    }

    override fun onBindViewHolder(holder: GridViewHolder, position: Int) {
        holder.bind(items[position])
    }

    override fun getItemCount(): Int = items.size

    inner class GridViewHolder(
        private val binding: ItemCollectionGridBinding
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(item: CollectionGridItem) {
            binding.tvGridTitle.text = item.title
            binding.ivGridImage.contentDescription = item.title
            if (!item.uriString.isNullOrBlank()) {
                binding.ivGridImage.load(Uri.parse(item.uriString)) {
                    crossfade(true)
                }
            } else if (item.drawableRes != null) {
                binding.ivGridImage.setImageResource(item.drawableRes)
            }
            binding.root.setOnClickListener { onItemClick(item) }
        }
    }
}
