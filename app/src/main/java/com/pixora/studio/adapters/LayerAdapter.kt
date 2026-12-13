package com.pixora.studio.adapters

import android.annotation.SuppressLint
import android.view.HapticFeedbackConstants
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.RecyclerView
import com.pixora.studio.R
import com.pixora.studio.databinding.ItemLayerBinding
import com.pixora.studio.rendering.LayerThumbnailRenderer
import com.pixora.studio.models.BackgroundMode
import com.pixora.studio.models.EditorLayerItem
import com.pixora.studio.models.EditorSnapshot
import com.pixora.studio.models.LayerLockMode
import java.util.Collections
import java.util.Locale
import kotlin.math.roundToInt

class LayerAdapter(
    private val onSelect: (EditorLayerItem) -> Unit,
    private val onToggleMultiSelect: (EditorLayerItem) -> Unit,
    private val onToggleGroupCollapse: (EditorLayerItem) -> Unit,
    private val onToggleVisibility: (EditorLayerItem) -> Unit,
    private val onToggleLock: (EditorLayerItem) -> Unit,
    private val onMoveUp: (EditorLayerItem) -> Unit,
    private val onMoveDown: (EditorLayerItem) -> Unit,
    private val onOpenActions: (EditorLayerItem) -> Unit,
    private val onDelete: (EditorLayerItem) -> Unit,
    private val onStartDrag: (RecyclerView.ViewHolder) -> Unit
) : RecyclerView.Adapter<LayerAdapter.LayerViewHolder>() {

    private var layers: MutableList<EditorLayerItem> = mutableListOf()
    private var selectedId: String? = null
    private var selectedMultiIds: Set<String> = emptySet()
    private var currentSnapshot: EditorSnapshot = EditorSnapshot()
    var isDragReorderEnabled: Boolean = true

    fun submitLayers(
        newLayers: List<EditorLayerItem>,
        activeId: String?,
        multiSelectedIds: Set<String>,
        snapshot: EditorSnapshot = EditorSnapshot()
    ) {
        layers = newLayers.toMutableList()
        selectedId = activeId
        selectedMultiIds = multiSelectedIds
        currentSnapshot = snapshot
        notifyDataSetChanged()
    }

    fun getItemAt(position: Int): EditorLayerItem? = layers.getOrNull(position)

    fun indexOfLayer(layerId: String?): Int {
        if (layerId == null) return -1
        return layers.indexOfFirst { it.id == layerId }
    }

    fun isDraggableOverlay(item: EditorLayerItem?): Boolean =
        item is EditorLayerItem.TextLayer ||
            item is EditorLayerItem.ShapeLayer ||
            item is EditorLayerItem.StickerLayer ||
            item is EditorLayerItem.ImageOverlayItem ||
            item is EditorLayerItem.MergedLayer

    fun moveItem(fromPos: Int, toPos: Int): Boolean {
        val fromItem = layers.getOrNull(fromPos) ?: return false
        val toItem = layers.getOrNull(toPos) ?: return false
        if (!isDraggableOverlay(fromItem) || !isDraggableOverlay(toItem)) return false
        if (fromPos < toPos) {
            for (i in fromPos until toPos) {
                Collections.swap(layers, i, i + 1)
            }
        } else {
            for (i in fromPos downTo toPos + 1) {
                Collections.swap(layers, i, i - 1)
            }
        }
        notifyItemMoved(fromPos, toPos)
        return true
    }

    fun currentOverlayIdsTopDown(): List<String> =
        layers.filter { isDraggableOverlay(it) }.map { it.id }

    private fun isOverlayOrGroupItem(item: EditorLayerItem): Boolean =
        isDraggableOverlay(item) || item is EditorLayerItem.GroupLayer

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): LayerViewHolder {
        val binding = ItemLayerBinding.inflate(
            LayoutInflater.from(parent.context),
            parent,
            false
        )
        return LayerViewHolder(binding)
    }

    override fun onBindViewHolder(holder: LayerViewHolder, position: Int) {
        val item = layers[position]
        val isOverlay = isDraggableOverlay(item)
        val isOverlayOrGroup = isOverlayOrGroupItem(item)
        val overlays = layers.filter { isDraggableOverlay(it) }
        val overlayIndex = overlays.indexOfFirst { it.id == item.id }
        val topLevelItems = layers.filter {
            (isDraggableOverlay(it) && it.parentGroupId == null) || it is EditorLayerItem.GroupLayer
        }
        val topLevelIndex = topLevelItems.indexOfFirst { it.id == item.id }

        val canMoveUp = isDragReorderEnabled && when {
            item is EditorLayerItem.GroupLayer -> topLevelIndex > 0
            isOverlay -> overlayIndex > 0
            else -> false
        }
        val canMoveDown = isDragReorderEnabled && when {
            item is EditorLayerItem.GroupLayer -> topLevelIndex in 0 until (topLevelItems.size - 1)
            isOverlay -> overlayIndex in 0 until (overlays.size - 1)
            else -> false
        }

        val hasActionsOrDelete = isOverlayOrGroup || item is EditorLayerItem.BackgroundLayer
        val depth = nestingDepthFor(item)
        holder.bind(
            item = item,
            snapshot = currentSnapshot,
            isSelected = item.id == selectedId,
            isMultiChecked = item.id in selectedMultiIds,
            isDraggable = isOverlay && isDragReorderEnabled,
            isOverlayOrGroup = isOverlayOrGroup,
            hasActions = hasActionsOrDelete,
            canMoveUp = canMoveUp,
            canMoveDown = canMoveDown,
            canDelete = hasActionsOrDelete,
            nestingDepth = depth
        )
    }

    private fun nestingDepthFor(item: EditorLayerItem): Int {
        var depth = 0
        var curParent = item.parentGroupId
        val visited = HashSet<String>()
        while (curParent != null && visited.add(curParent)) {
            depth++
            val parentItem = layers.firstOrNull { it.id == curParent }
            curParent = parentItem?.parentGroupId
        }
        return depth.coerceAtMost(4)
    }

    override fun getItemCount(): Int = layers.size

    inner class LayerViewHolder(
        private val binding: ItemLayerBinding
    ) : RecyclerView.ViewHolder(binding.root) {

        @SuppressLint("ClickableViewAccessibility")
        fun bind(
            item: EditorLayerItem,
            snapshot: EditorSnapshot,
            isSelected: Boolean,
            isMultiChecked: Boolean,
            isDraggable: Boolean,
            isOverlayOrGroup: Boolean,
            hasActions: Boolean,
            canMoveUp: Boolean,
            canMoveDown: Boolean,
            canDelete: Boolean,
            nestingDepth: Int = 0
        ) {
            val ctx = binding.root.context
            binding.layerItemRoot.setBackgroundResource(
                if (isSelected || isMultiChecked) R.drawable.bg_filter_selected else R.drawable.bg_card_surface
            )

            if (nestingDepth > 0) {
                val density = ctx.resources.displayMetrics.density
                val lp = binding.viewGroupIndent.layoutParams
                lp.width = (14f * density * nestingDepth).roundToInt().coerceAtLeast(1)
                binding.viewGroupIndent.layoutParams = lp
                binding.viewGroupIndent.visibility = View.VISIBLE
            } else {
                binding.viewGroupIndent.visibility = View.GONE
            }

            binding.ivLayerDragHandle.visibility = if (isDraggable) View.VISIBLE else View.INVISIBLE
            binding.ivLayerDragHandle.setOnTouchListener { _, event ->
                if (isDraggable && event.actionMasked == MotionEvent.ACTION_DOWN) {
                    onStartDrag(this)
                }
                false
            }

            binding.cbLayerMultiSelect.visibility = if (isOverlayOrGroup) View.VISIBLE else View.GONE
            binding.cbLayerMultiSelect.setOnCheckedChangeListener(null)
            binding.cbLayerMultiSelect.isChecked = isMultiChecked
            binding.cbLayerMultiSelect.setOnCheckedChangeListener { _, _ ->
                onToggleMultiSelect(item)
            }

            if (item is EditorLayerItem.GroupLayer) {
                binding.btnGroupCollapse.visibility = View.VISIBLE
                binding.btnGroupCollapse.rotation = if (item.group.isCollapsed) -90f else 0f
                binding.btnGroupCollapse.setOnClickListener { onToggleGroupCollapse(item) }
            } else {
                binding.btnGroupCollapse.visibility = View.GONE
                binding.btnGroupCollapse.setOnClickListener(null)
            }

            // Real visual layer content thumbnail rendered over checkerboard
            val thumbBitmap = LayerThumbnailRenderer.getOrRenderThumbnail(ctx, item, snapshot)
            binding.ivLayerThumbnail.setImageBitmap(thumbBitmap)
            binding.ivLayerThumbnail.alpha = if (item.isVisible) 1f else 0.4f

            binding.btnLayerVisibility.setImageResource(
                if (item.isVisible) R.drawable.ic_visibility else R.drawable.ic_visibility_off
            )
            binding.btnLayerVisibility.alpha = if (item.isVisible) 1f else 0.45f

            val isSystemLockedDefault = item is EditorLayerItem.ImageLayer || item is EditorLayerItem.BackgroundLayer
            binding.btnLayerLock.visibility = if (isOverlayOrGroup || !isSystemLockedDefault) View.VISIBLE else View.VISIBLE
            binding.btnLayerLock.setImageResource(
                if (item.isLocked) R.drawable.ic_lock else R.drawable.ic_unlock
            )
            binding.btnLayerLock.setColorFilter(
                ContextCompat.getColor(
                    ctx,
                    if (item.isLocked) R.color.accent_coral else R.color.text_secondary
                )
            )

            val lockBadge = when (item.lockMode) {
                LayerLockMode.NONE -> ""
                LayerLockMode.POSITION -> " • Pos Lock"
                LayerLockMode.TRANSFORM -> " • Transform Lock"
                LayerLockMode.EDIT -> " • Edit Lock"
                LayerLockMode.ALL -> " • ${ctx.getString(R.string.layers_locked_badge)}"
            }

            when (item) {
                is EditorLayerItem.ImageLayer -> {
                    binding.ivLayerTypeIcon.setImageResource(R.drawable.ic_add_photo)
                    binding.tvLayerTitle.setText(
                        if (item.isFlattened) R.string.layers_main_flattened else R.string.layers_main_image
                    )
                    binding.tvLayerSubtitle.text = "${item.width} × ${item.height} px$lockBadge"
                }
                is EditorLayerItem.BackgroundLayer -> {
                    binding.ivLayerTypeIcon.setImageResource(R.drawable.ic_background)
                    binding.tvLayerTitle.setText(R.string.layers_background)
                    val modeName = when (item.mode) {
                        BackgroundMode.TRANSPARENT -> ctx.getString(R.string.bg_transparent)
                        BackgroundMode.CUSTOM_COLOR -> ctx.getString(R.string.bg_custom_color)
                        BackgroundMode.SOLID -> ctx.getString(R.string.bg_solid_tab)
                        BackgroundMode.GRADIENT -> ctx.getString(R.string.bg_gradient_tab)
                        BackgroundMode.IMAGE -> ctx.getString(R.string.bg_image_btn)
                        BackgroundMode.NONE -> ctx.getString(R.string.bg_none)
                    }
                    binding.tvLayerSubtitle.text = "$modeName$lockBadge"
                }
                is EditorLayerItem.GroupLayer -> {
                    binding.ivLayerTypeIcon.setImageResource(R.drawable.ic_group)
                    val name = item.group.name.takeIf { it.isNotBlank() }
                        ?: "Group — %02d".format(Locale.US, snapshot.groups.indexOfFirst { it.id == item.id }.coerceAtLeast(0) + 1)
                    binding.tvLayerTitle.text = name
                    binding.tvLayerSubtitle.text = "Group • ${item.childCount} layers$lockBadge"
                }
                is EditorLayerItem.ImageOverlayItem -> {
                    binding.ivLayerTypeIcon.setImageResource(R.drawable.ic_add_photo)
                    val idx = snapshot.imageOverlays.indexOfFirst { it.id == item.id }.coerceAtLeast(0) + 1
                    val label = item.layer.customName?.takeIf { it.isNotBlank() }
                        ?: "Image %02d".format(Locale.US, idx)
                    binding.tvLayerTitle.text = label
                    val opPct = (item.layer.opacity * 100f).roundToInt().coerceIn(0, 100)
                    binding.tvLayerSubtitle.text = "Image • ${(item.layer.widthRatio * 100).toInt()}×${(item.layer.heightRatio * 100).toInt()}% • ${opPct}%$lockBadge"
                }
                is EditorLayerItem.TextLayer -> {
                    binding.ivLayerTypeIcon.setImageResource(R.drawable.ic_text)
                    val label = item.layer.customName?.takeIf { it.isNotBlank() }
                        ?: "Text — ${item.layer.text.trim().ifBlank { "Text" }}"
                    binding.tvLayerTitle.text = label
                    val opPct = (item.layer.opacity * 100f).roundToInt().coerceIn(0, 100)
                    binding.tvLayerSubtitle.text = "Text • ${item.layer.fontSizeSp.toInt()}sp • ${opPct}%$lockBadge"
                }
                is EditorLayerItem.ShapeLayer -> {
                    binding.ivLayerTypeIcon.setImageResource(R.drawable.ic_shapes)
                    val shapeLabel = ctx.getString(item.layer.type.labelRes)
                    val label = item.layer.customName?.takeIf { it.isNotBlank() }
                        ?: "Shape — $shapeLabel"
                    binding.tvLayerTitle.text = label
                    val opPct = (item.layer.opacity * 100f).roundToInt().coerceIn(0, 100)
                    binding.tvLayerSubtitle.text = "Shape • ${(item.layer.widthRatio * 100).toInt()}×${(item.layer.heightRatio * 100).toInt()}% • ${opPct}%$lockBadge"
                }
                is EditorLayerItem.StickerLayer -> {
                    binding.ivLayerTypeIcon.setImageResource(R.drawable.ic_stickers)
                    val fallback = if (item.layer.labelRes != 0) ctx.getString(item.layer.labelRes) else "Sticker"
                    val label = item.layer.customName?.takeIf { it.isNotBlank() }
                        ?: "Sticker — $fallback"
                    binding.tvLayerTitle.text = label
                    val opPct = (item.layer.opacity * 100f).roundToInt().coerceIn(0, 100)
                    binding.tvLayerSubtitle.text = "Sticker • ${(item.layer.scale * 100).toInt()}% • ${opPct}%$lockBadge"
                }
                is EditorLayerItem.MergedLayer -> {
                    binding.ivLayerTypeIcon.setImageResource(R.drawable.ic_layers)
                    val idx = snapshot.mergedLayers.indexOfFirst { it.id == item.id }.coerceAtLeast(0) + 1
                    val label = item.layer.customName.takeIf { it.isNotBlank() }
                        ?: "Merged Layer — %02d".format(Locale.US, idx)
                    binding.tvLayerTitle.text = label
                    val opPct = (item.layer.opacity * 100f).roundToInt().coerceIn(0, 100)
                    binding.tvLayerSubtitle.text = "Merged • ${ctx.getString(R.string.layers_merged_opacity_pct, opPct)}$lockBadge"
                }
            }

            binding.btnLayerUp.visibility = if (canMoveUp) View.VISIBLE else View.GONE
            binding.btnLayerDown.visibility = if (canMoveDown) View.VISIBLE else View.GONE
            binding.btnLayerActions.visibility = if (hasActions) View.VISIBLE else View.GONE
            binding.btnLayerDelete.visibility = if (canDelete) View.VISIBLE else View.GONE

            binding.layerItemRoot.setOnClickListener { onSelect(item) }
            binding.layerItemRoot.setOnLongClickListener { view ->
                if (isOverlayOrGroup) {
                    view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                    onToggleMultiSelect(item)
                    true
                } else {
                    false
                }
            }
            binding.btnLayerVisibility.setOnClickListener { onToggleVisibility(item) }
            binding.btnLayerLock.setOnClickListener { onToggleLock(item) }
            binding.btnLayerUp.setOnClickListener { onMoveUp(item) }
            binding.btnLayerDown.setOnClickListener { onMoveDown(item) }
            binding.btnLayerActions.setOnClickListener { onOpenActions(item) }
            binding.btnLayerDelete.setOnClickListener { onDelete(item) }

            val titleColor = if (item.isVisible) R.color.text_primary else R.color.text_muted
            binding.tvLayerTitle.setTextColor(ContextCompat.getColor(ctx, titleColor))
        }
    }
}
