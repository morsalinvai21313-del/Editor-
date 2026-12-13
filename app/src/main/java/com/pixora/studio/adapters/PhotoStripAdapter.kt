package com.pixora.studio.adapters

import android.net.Uri
import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import coil.load
import com.pixora.studio.databinding.ItemPhotoBinding
import com.pixora.studio.models.PhotoItem

class PhotoStripAdapter(
    private var items: List<PhotoItem>,
    private val onItemClick: (PhotoItem) -> Unit
) : RecyclerView.Adapter<PhotoStripAdapter.PhotoViewHolder>() {

    fun submitList(newItems: List<PhotoItem>) {
        items = newItems
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): PhotoViewHolder {
        val binding = ItemPhotoBinding.inflate(
            LayoutInflater.from(parent.context),
            parent,
            false
        )
        return PhotoViewHolder(binding)
    }

    override fun onBindViewHolder(holder: PhotoViewHolder, position: Int) {
        holder.bind(items[position])
    }

    override fun getItemCount(): Int = items.size

    inner class PhotoViewHolder(
        private val binding: ItemPhotoBinding
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(item: PhotoItem) {
            val ctx = binding.root.context
            binding.ivPhotoThumb.contentDescription = ctx.getString(item.titleRes)
            val uriStr = item.uriString
            if (!uriStr.isNullOrBlank()) {
                binding.ivPhotoThumb.load(Uri.parse(uriStr)) {
                    crossfade(true)
                }
            } else if (item.drawableRes != null) {
                binding.ivPhotoThumb.setImageResource(item.drawableRes)
            }
            binding.cardPhoto.setOnClickListener { onItemClick(item) }
        }
    }
}
