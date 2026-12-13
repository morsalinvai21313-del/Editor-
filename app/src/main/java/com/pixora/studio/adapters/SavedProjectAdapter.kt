package com.pixora.studio.adapters

import android.graphics.BitmapFactory
import android.view.LayoutInflater
import android.view.ViewGroup
import android.widget.ImageView
import androidx.appcompat.widget.PopupMenu
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.RecyclerView
import com.pixora.studio.R
import com.pixora.studio.databinding.ItemSavedProjectBinding
import com.pixora.studio.exporting.ExportPresetManager
import com.pixora.studio.models.PixoraProjectSummary
import java.io.File
import java.text.DateFormat
import java.util.Date

class SavedProjectAdapter(
    private val onOpen: (PixoraProjectSummary) -> Unit,
    private val onRename: (PixoraProjectSummary) -> Unit,
    private val onDuplicate: (PixoraProjectSummary) -> Unit,
    private val onShare: (PixoraProjectSummary) -> Unit,
    private val onExportProjectFile: (PixoraProjectSummary) -> Unit,
    private val onExportImage: (PixoraProjectSummary) -> Unit,
    private val onDelete: (PixoraProjectSummary) -> Unit
) : RecyclerView.Adapter<SavedProjectAdapter.ViewHolder>() {

    private var items: List<PixoraProjectSummary> = emptyList()

    fun submitList(list: List<PixoraProjectSummary>) {
        items = list
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val binding = ItemSavedProjectBinding.inflate(
            LayoutInflater.from(parent.context),
            parent,
            false
        )
        return ViewHolder(binding)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        holder.bind(items[position])
    }

    override fun getItemCount(): Int = items.size

    inner class ViewHolder(
        private val binding: ItemSavedProjectBinding
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(item: PixoraProjectSummary) {
            val ctx = binding.root.context
            binding.tvSavedProjectName.text = item.projectName
            binding.tvSavedProjectBadge.text = item.fileType
            binding.tvSavedProjectMeta.text = ctx.getString(
                R.string.projects_item_meta,
                item.canvasWidth,
                item.canvasHeight,
                item.layerCount
            )
            val dateStr = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT)
                .format(Date(item.updatedAtMillis))
            val sizeLabel = if (item.fileSizeBytes > 0L) {
                ExportPresetManager.formatByteSize(item.fileSizeBytes)
            } else {
                ""
            }
            binding.tvSavedProjectDate.text = if (sizeLabel.isNotBlank()) {
                ctx.getString(R.string.projects_item_date_meta, dateStr, sizeLabel)
            } else {
                dateStr
            }

            val thumbFile = item.thumbnailPath?.let(::File)?.takeIf { it.exists() && it.length() > 0L }
            val thumbBmp = thumbFile?.let { runCatching { BitmapFactory.decodeFile(it.absolutePath) }.getOrNull() }
            if (thumbBmp != null) {
                binding.ivSavedProjectThumb.scaleType = ImageView.ScaleType.CENTER_CROP
                binding.ivSavedProjectThumb.imageTintList = null
                binding.ivSavedProjectThumb.setPadding(0, 0, 0, 0)
                binding.ivSavedProjectThumb.setImageBitmap(thumbBmp)
            } else {
                val pad = (14 * ctx.resources.displayMetrics.density).toInt()
                binding.ivSavedProjectThumb.scaleType = ImageView.ScaleType.CENTER_INSIDE
                binding.ivSavedProjectThumb.setPadding(pad, pad, pad, pad)
                binding.ivSavedProjectThumb.setImageResource(R.drawable.ic_layers)
                binding.ivSavedProjectThumb.imageTintList =
                    android.content.res.ColorStateList.valueOf(ContextCompat.getColor(ctx, R.color.accent_coral))
            }

            binding.root.setOnClickListener { onOpen(item) }
            binding.btnShareSavedProject.setOnClickListener { onShare(item) }
            binding.btnSavedProjectMore.setOnClickListener { anchor ->
                val popup = PopupMenu(ctx, anchor)
                popup.menu.add(0, ACTION_OPEN, 0, R.string.project_action_open)
                popup.menu.add(0, ACTION_RENAME, 1, R.string.project_action_rename)
                popup.menu.add(0, ACTION_DUPLICATE, 2, R.string.project_action_duplicate)
                popup.menu.add(0, ACTION_SHARE, 3, R.string.project_action_share)
                popup.menu.add(0, ACTION_EXPORT_PXPROJ, 4, R.string.project_action_export_pxproj)
                popup.menu.add(0, ACTION_EXPORT_IMAGE, 5, R.string.project_action_export_image)
                popup.menu.add(0, ACTION_DELETE, 6, R.string.project_action_delete)
                popup.setOnMenuItemClickListener { menuItem ->
                    when (menuItem.itemId) {
                        ACTION_OPEN -> onOpen(item)
                        ACTION_RENAME -> onRename(item)
                        ACTION_DUPLICATE -> onDuplicate(item)
                        ACTION_SHARE -> onShare(item)
                        ACTION_EXPORT_PXPROJ -> onExportProjectFile(item)
                        ACTION_EXPORT_IMAGE -> onExportImage(item)
                        ACTION_DELETE -> onDelete(item)
                    }
                    true
                }
                popup.show()
            }
        }
    }

    companion object {
        private const val ACTION_OPEN = 1
        private const val ACTION_RENAME = 2
        private const val ACTION_DUPLICATE = 3
        private const val ACTION_SHARE = 4
        private const val ACTION_EXPORT_PXPROJ = 5
        private const val ACTION_EXPORT_IMAGE = 6
        private const val ACTION_DELETE = 7
    }
}
