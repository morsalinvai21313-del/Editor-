package com.pixora.studio.editors.layers

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.pixora.studio.R
import com.pixora.studio.databinding.DialogLayerInfoBinding
import com.pixora.studio.databinding.DialogMergeLayersBinding
import com.pixora.studio.databinding.PanelLayerActionsBinding
import com.pixora.studio.databinding.PanelLayersBinding
import com.pixora.studio.rendering.LayerThumbnailRenderer
import com.pixora.studio.editors.canvas.ObjectTransformManager
import com.pixora.studio.models.EditorLayerItem
import com.pixora.studio.models.EditorSnapshot
import com.pixora.studio.models.EditorToolType
import com.pixora.studio.models.LayerBlendMode
import com.pixora.studio.models.LayerLockMode
import com.pixora.studio.editors.EditorUiState
import com.pixora.studio.editors.EditorViewModel
import com.pixora.studio.adapters.LayerAdapter
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.snackbar.Snackbar
import com.google.android.material.textfield.TextInputEditText
import java.util.Locale
import kotlin.math.min
import kotlin.math.roundToInt

enum class LayerTypeFilter {
    ALL,
    IMAGES,
    TEXT,
    STICKERS,
    SHAPES,
    GROUPS,
    MERGED
}

class LayersPanelController(
    private val activity: AppCompatActivity,
    private val binding: PanelLayersBinding,
    private val viewModel: EditorViewModel,
    private val onOpenImagePicker: () -> Unit,
    private val onReplacePhotoBg: ((String) -> Unit)? = null
) {

    private var itemTouchHelper: ItemTouchHelper? = null
    private val dragIndicatorDecoration = LayerDragIndicatorDecoration(activity)
    private var searchQuery: String = ""
    private var activeTypeFilter: LayerTypeFilter = LayerTypeFilter.ALL
    private var lastScrolledSelectionId: String? = null
    private var suppressSearchCallback = false

    private val layerAdapter: LayerAdapter = LayerAdapter(
        onSelect = { viewModel.selectLayerFromPanel(it) },
        onToggleMultiSelect = { viewModel.toggleLayerMultiSelect(it.id) },
        onToggleGroupCollapse = { viewModel.toggleGroupCollapsed(it.id) },
        onToggleVisibility = { viewModel.toggleLayerVisibility(it) },
        onToggleLock = { viewModel.toggleLayerLock(it) },
        onMoveUp = { viewModel.moveLayerOrder(it.id, moveUpInList = true) },
        onMoveDown = { viewModel.moveLayerOrder(it.id, moveUpInList = false) },
        onOpenActions = { showLayerActionsDialog(it) },
        onDelete = { confirmAndDeleteLayer(it) },
        onStartDrag = { vh ->
            if (layerAdapter.isDragReorderEnabled) {
                itemTouchHelper?.startDrag(vh)
            }
        }
    )

    fun setup() {
        binding.rvLayers.layoutManager = LinearLayoutManager(activity)
        binding.rvLayers.adapter = layerAdapter
        binding.rvLayers.addItemDecoration(dragIndicatorDecoration)

        val callback = object : ItemTouchHelper.SimpleCallback(
            ItemTouchHelper.UP or ItemTouchHelper.DOWN,
            0
        ) {
            private var movedDuringDrag = false

            override fun getMovementFlags(
                recyclerView: RecyclerView,
                viewHolder: RecyclerView.ViewHolder
            ): Int {
                if (!layerAdapter.isDragReorderEnabled) return makeMovementFlags(0, 0)
                val item = layerAdapter.getItemAt(viewHolder.bindingAdapterPosition)
                val dragFlags = if (layerAdapter.isDraggableOverlay(item)) {
                    ItemTouchHelper.UP or ItemTouchHelper.DOWN
                } else {
                    0
                }
                return makeMovementFlags(dragFlags, 0)
            }

            override fun canDropOver(
                recyclerView: RecyclerView,
                current: RecyclerView.ViewHolder,
                target: RecyclerView.ViewHolder
            ): Boolean {
                val targetItem = layerAdapter.getItemAt(target.bindingAdapterPosition)
                return layerAdapter.isDraggableOverlay(targetItem)
            }

            override fun onSelectedChanged(viewHolder: RecyclerView.ViewHolder?, actionState: Int) {
                super.onSelectedChanged(viewHolder, actionState)
                if (actionState == ItemTouchHelper.ACTION_STATE_DRAG && viewHolder != null) {
                    viewHolder.itemView.animate().scaleX(1.02f).scaleY(1.02f).alpha(0.92f).setDuration(120).start()
                    dragIndicatorDecoration.setTarget(viewHolder.bindingAdapterPosition, drawBelow = true)
                    binding.rvLayers.invalidateItemDecorations()
                }
            }

            override fun onMove(
                recyclerView: RecyclerView,
                viewHolder: RecyclerView.ViewHolder,
                target: RecyclerView.ViewHolder
            ): Boolean {
                val fromPos = viewHolder.bindingAdapterPosition
                val toPos = target.bindingAdapterPosition
                val moved = layerAdapter.moveItem(fromPos, toPos)
                if (moved) {
                    movedDuringDrag = true
                    dragIndicatorDecoration.setTarget(toPos, drawBelow = toPos > fromPos)
                    recyclerView.invalidateItemDecorations()
                }
                return moved
            }

            override fun onSwiped(viewHolder: RecyclerView.ViewHolder, direction: Int) = Unit

            override fun clearView(recyclerView: RecyclerView, viewHolder: RecyclerView.ViewHolder) {
                super.clearView(recyclerView, viewHolder)
                viewHolder.itemView.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(120).start()
                dragIndicatorDecoration.clear()
                recyclerView.invalidateItemDecorations()
                if (movedDuringDrag) {
                    movedDuringDrag = false
                    viewModel.reorderLayersFromPanel(layerAdapter.currentOverlayIdsTopDown())
                }
            }
        }
        itemTouchHelper = ItemTouchHelper(callback).apply {
            attachToRecyclerView(binding.rvLayers)
        }

        // Search & non-destructive type filters
        binding.etLayerSearch.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                if (suppressSearchCallback) return
                searchQuery = s?.toString().orEmpty()
                render(viewModel.uiState.value)
            }
        })
        binding.btnClearLayerSearch.setOnClickListener {
            suppressSearchCallback = true
            binding.etLayerSearch.setText("")
            suppressSearchCallback = false
            searchQuery = ""
            activeTypeFilter = LayerTypeFilter.ALL
            render(viewModel.uiState.value)
        }

        val chipPairs = listOf(
            binding.chipLayerFilterAll to LayerTypeFilter.ALL,
            binding.chipLayerFilterImages to LayerTypeFilter.IMAGES,
            binding.chipLayerFilterText to LayerTypeFilter.TEXT,
            binding.chipLayerFilterStickers to LayerTypeFilter.STICKERS,
            binding.chipLayerFilterShapes to LayerTypeFilter.SHAPES,
            binding.chipLayerFilterGroups to LayerTypeFilter.GROUPS,
            binding.chipLayerFilterMerged to LayerTypeFilter.MERGED
        )
        chipPairs.forEach { (chip, filter) ->
            chip.setOnClickListener {
                activeTypeFilter = filter
                render(viewModel.uiState.value)
            }
        }

        binding.btnAddImageLayer.setOnClickListener { onOpenImagePicker() }
        binding.btnSelectAllLayers.setOnClickListener { viewModel.selectAllOverlayLayers() }
        binding.btnSelectVisibleLayers.setOnClickListener { viewModel.selectVisibleOverlayLayers() }
        binding.btnRangeSelectLayers.setOnClickListener { viewModel.rangeSelectLayer() }
        binding.btnDeselectAllLayers.setOnClickListener { viewModel.deselectAllLayers() }

        binding.btnBatchLockLayers.setOnClickListener {
            val ids = activeSelectionIds()
            if (ids.isNotEmpty()) {
                val state = viewModel.uiState.value
                if (state.selectedLayerIds.isNotEmpty()) {
                    viewModel.batchSetSelectedLockMode(LayerLockMode.ALL)
                } else {
                    ids.forEach { viewModel.setLayerLockMode(it, LayerLockMode.ALL) }
                }
            }
        }
        binding.btnBatchUnlockLayers.setOnClickListener {
            val ids = activeSelectionIds()
            if (ids.isNotEmpty()) {
                val state = viewModel.uiState.value
                if (state.selectedLayerIds.isNotEmpty()) {
                    viewModel.batchSetSelectedLockMode(LayerLockMode.NONE)
                } else {
                    ids.forEach { viewModel.setLayerLockMode(it, LayerLockMode.NONE) }
                }
            }
        }
        binding.btnBatchHideLayers.setOnClickListener {
            val state = viewModel.uiState.value
            if (state.selectedLayerIds.isNotEmpty()) {
                viewModel.batchSetSelectedVisibility(visible = false)
            } else {
                val sel = state.selectedOverlayLayerId
                val item = state.workingSnapshot.buildOrderedLayers(
                    state.originalWidth,
                    state.originalHeight,
                    includeBackgroundLayer = false
                ).firstOrNull { it.id == sel }
                if (item != null && item.isVisible) {
                    viewModel.toggleLayerVisibility(item)
                }
            }
        }
        binding.btnBatchShowLayers.setOnClickListener {
            val state = viewModel.uiState.value
            if (state.selectedLayerIds.isNotEmpty()) {
                viewModel.batchSetSelectedVisibility(visible = true)
            } else {
                val sel = state.selectedOverlayLayerId
                val item = state.workingSnapshot.buildOrderedLayers(
                    state.originalWidth,
                    state.originalHeight,
                    includeBackgroundLayer = false
                ).firstOrNull { it.id == sel }
                if (item != null && !item.isVisible) {
                    viewModel.toggleLayerVisibility(item)
                }
            }
        }
        binding.btnBatchDuplicateLayers.setOnClickListener {
            viewModel.duplicateSelectedLayers()
        }
        binding.btnBatchRenameLayer.setOnClickListener {
            val state = viewModel.uiState.value
            val targetId = state.selectedLayerIds.firstOrNull() ?: state.selectedOverlayLayerId ?: return@setOnClickListener
            val item = state.workingSnapshot.buildOrderedLayers(
                state.originalWidth,
                state.originalHeight,
                includeBackgroundLayer = false
            ).firstOrNull { it.id == targetId } ?: return@setOnClickListener
            if (item !is EditorLayerItem.BackgroundLayer) {
                showRenameDialog(item)
            }
        }
        binding.btnBatchDeleteLayers.setOnClickListener {
            confirmBatchDeleteSelectedLayers()
        }

        binding.btnGroupLayers.setOnClickListener {
            if (viewModel.uiState.value.validMultiSelectionIds().size < 2) {
                Snackbar.make(binding.root, R.string.layer_min_two_for_group, Snackbar.LENGTH_SHORT).show()
            } else {
                viewModel.groupSelectedLayers()
            }
        }

        binding.btnUngroupLayers.setOnClickListener {
            val state = viewModel.uiState.value
            val selId = state.selectedOverlayLayerId
            val targetGroupId = when {
                selId != null && state.workingSnapshot.findGroup(selId) != null -> selId
                selId != null -> state.workingSnapshot.getOverlayParentGroupId(selId)
                else -> state.selectedLayerIds.firstOrNull { state.workingSnapshot.findGroup(it) != null }
            }
            if (targetGroupId != null) {
                viewModel.ungroupLayer(targetGroupId)
            }
        }

        binding.btnMergeOverlays.setOnClickListener {
            showMergeOptionsMenu()
        }

        binding.btnMergeVisibleOverlays.setOnClickListener {
            startMergeVisibleFlow()
        }

        binding.btnLayersCancel.setOnClickListener { viewModel.closeActiveToolPanel(commit = false) }
        binding.btnLayersApply.setOnClickListener { viewModel.closeActiveToolPanel(commit = true) }
    }

    private fun activeSelectionIds(): Set<String> {
        val state = viewModel.uiState.value
        return if (state.selectedLayerIds.isNotEmpty()) {
            state.selectedLayerIds
        } else {
            setOfNotNull(state.selectedOverlayLayerId)
        }
    }

    fun render(state: EditorUiState) {
        // Keep canvas background separate from object layers in the Layer Manager
        val allLayers = state.workingSnapshot.buildOrderedLayers(
            width = state.originalWidth,
            height = state.originalHeight,
            includeBackgroundLayer = false
        )
        val filteredLayers = filterLayers(
            layers = allLayers,
            snapshot = state.workingSnapshot,
            query = searchQuery,
            filter = activeTypeFilter
        )

        val isFiltered = searchQuery.isNotBlank() || activeTypeFilter != LayerTypeFilter.ALL
        binding.btnClearLayerSearch.visibility = if (isFiltered) View.VISIBLE else View.GONE
        updateFilterChipStyles()
        layerAdapter.isDragReorderEnabled = !isFiltered

        binding.tvLayerCount.text = if (isFiltered && allLayers.isNotEmpty()) {
            "${filteredLayers.size}/${allLayers.size}"
        } else {
            activity.getString(R.string.layers_count_format, allLayers.size)
        }

        val isEmpty = filteredLayers.isEmpty()
        binding.rvLayers.visibility = if (isEmpty) View.GONE else View.VISIBLE
        binding.layoutLayersEmptyState.visibility = if (isEmpty) View.VISIBLE else View.GONE
        if (isEmpty) {
            if (isFiltered && allLayers.isNotEmpty()) {
                binding.tvLayersEmptyTitle.setText(R.string.layers_search_empty)
                binding.tvLayersEmptySubtitle.setText(R.string.layers_search_empty_sub)
            } else {
                binding.tvLayersEmptyTitle.setText(R.string.layers_empty_state)
                binding.tvLayersEmptySubtitle.setText(R.string.layers_empty_subtitle)
            }
        }

        val selectedCount = state.selectedLayerIds.size
        binding.tvSelectedLayersCount.text = if (selectedCount > 0) {
            activity.getString(R.string.layers_selected_count, selectedCount)
        } else {
            ""
        }

        val hasAnySelection = selectedCount > 0 || state.selectedOverlayLayerId != null
        binding.batchLayerActionStrip.visibility = if (hasAnySelection) View.VISIBLE else View.GONE

        val canGroup = selectedCount >= 2
        binding.btnGroupLayers.alpha = if (canGroup) 1f else 0.5f

        val selId = state.selectedOverlayLayerId
        val canUngroup = (selId != null && (state.workingSnapshot.findGroup(selId) != null ||
            state.workingSnapshot.getOverlayParentGroupId(selId) != null)) ||
            state.selectedLayerIds.any { state.workingSnapshot.findGroup(it) != null }
        binding.btnUngroupLayers.isEnabled = canUngroup
        binding.btnUngroupLayers.alpha = if (canUngroup) 1f else 0.4f

        val mergeEnabled = state.hasImage && state.workingSnapshot.effectiveOverlayOrder().isNotEmpty()
        binding.btnMergeOverlays.isEnabled = mergeEnabled
        binding.btnMergeOverlays.alpha = if (mergeEnabled) 1f else 0.4f

        val visibleCount = LayerOperationsManager.findVisibleOverlayIds(state.workingSnapshot).size
        val mergeVisibleEnabled = state.hasImage && visibleCount >= 2
        binding.btnMergeVisibleOverlays.isEnabled = mergeVisibleEnabled
        binding.btnMergeVisibleOverlays.alpha = if (mergeVisibleEnabled) 1f else 0.4f

        layerAdapter.submitLayers(
            newLayers = filteredLayers,
            activeId = state.selectedOverlayLayerId,
            multiSelectedIds = state.selectedLayerIds,
            snapshot = state.workingSnapshot
        )

        // Synchronized selection: ensure canvas-selected layer scrolls into view
        if (selId != lastScrolledSelectionId) {
            lastScrolledSelectionId = selId
            val targetIdx = layerAdapter.indexOfLayer(selId)
            if (targetIdx >= 0) {
                binding.rvLayers.post {
                    binding.rvLayers.smoothScrollToPosition(targetIdx)
                }
            }
        }
    }

    private fun filterLayers(
        layers: List<EditorLayerItem>,
        snapshot: EditorSnapshot,
        query: String,
        filter: LayerTypeFilter
    ): List<EditorLayerItem> {
        val trimmed = query.trim().lowercase(Locale.US)
        if (trimmed.isEmpty() && filter == LayerTypeFilter.ALL) return layers
        return layers.filter { item ->
            val typeOk = when (filter) {
                LayerTypeFilter.ALL -> true
                LayerTypeFilter.IMAGES -> item is EditorLayerItem.ImageOverlayItem || item is EditorLayerItem.ImageLayer
                LayerTypeFilter.TEXT -> item is EditorLayerItem.TextLayer
                LayerTypeFilter.STICKERS -> item is EditorLayerItem.StickerLayer
                LayerTypeFilter.SHAPES -> item is EditorLayerItem.ShapeLayer
                LayerTypeFilter.GROUPS -> item is EditorLayerItem.GroupLayer
                LayerTypeFilter.MERGED -> item is EditorLayerItem.MergedLayer
            }
            if (!typeOk) return@filter false
            if (trimmed.isEmpty()) return@filter true
            val searchableText = buildSearchableLabel(item, snapshot).lowercase(Locale.US)
            searchableText.contains(trimmed)
        }
    }

    private fun buildSearchableLabel(item: EditorLayerItem, snapshot: EditorSnapshot): String {
        return when (item) {
            is EditorLayerItem.GroupLayer -> "group ${item.group.name}"
            is EditorLayerItem.ImageOverlayItem -> {
                val idx = snapshot.imageOverlays.indexOfFirst { it.id == item.id }.coerceAtLeast(0) + 1
                "image ${item.layer.customName ?: ""} image %02d".format(Locale.US, idx)
            }
            is EditorLayerItem.TextLayer -> "text ${item.layer.customName ?: ""} ${item.layer.text}"
            is EditorLayerItem.ShapeLayer -> "shape ${item.layer.customName ?: ""} ${activity.getString(item.layer.type.labelRes)}"
            is EditorLayerItem.StickerLayer -> {
                val fb = if (item.layer.labelRes != 0) activity.getString(item.layer.labelRes) else ""
                "sticker ${item.layer.customName ?: ""} $fb"
            }
            is EditorLayerItem.MergedLayer -> "merged ${item.layer.customName}"
            is EditorLayerItem.ImageLayer -> "main image"
            is EditorLayerItem.BackgroundLayer -> "background"
        }
    }

    private fun updateFilterChipStyles() {
        styleLockPill(binding.chipLayerFilterAll, activeTypeFilter == LayerTypeFilter.ALL)
        styleLockPill(binding.chipLayerFilterImages, activeTypeFilter == LayerTypeFilter.IMAGES)
        styleLockPill(binding.chipLayerFilterText, activeTypeFilter == LayerTypeFilter.TEXT)
        styleLockPill(binding.chipLayerFilterStickers, activeTypeFilter == LayerTypeFilter.STICKERS)
        styleLockPill(binding.chipLayerFilterShapes, activeTypeFilter == LayerTypeFilter.SHAPES)
        styleLockPill(binding.chipLayerFilterGroups, activeTypeFilter == LayerTypeFilter.GROUPS)
        styleLockPill(binding.chipLayerFilterMerged, activeTypeFilter == LayerTypeFilter.MERGED)
    }

    private fun confirmAndDeleteLayer(item: EditorLayerItem) {
        val state = viewModel.uiState.value
        val multiIds = state.validMultiSelectionIds()
        if (multiIds.size >= 2) {
            val layerLabel = resolveLayerDisplayTitle(item, state.workingSnapshot)
            MaterialAlertDialogBuilder(activity)
                .setTitle(R.string.layers_delete_scope_title)
                .setMessage(activity.getString(R.string.layers_delete_single_msg, layerLabel))
                .setPositiveButton(R.string.layers_delete_single_only) { _, _ ->
                    viewModel.deleteLayerById(item.id)
                }
                .setNeutralButton(activity.getString(R.string.layers_delete_selected_batch, multiIds.size)) { _, _ ->
                    viewModel.deleteSelectedLayersBatch()
                }
                .setNegativeButton(R.string.action_cancel, null)
                .show()
        } else {
            viewModel.deleteLayerById(item.id)
        }
    }

    private fun confirmBatchDeleteSelectedLayers() {
        val state = viewModel.uiState.value
        val multiIds = state.validMultiSelectionIds()
        if (multiIds.size >= 2) {
            MaterialAlertDialogBuilder(activity)
                .setTitle(R.string.layers_delete_scope_title)
                .setMessage(activity.getString(R.string.layers_delete_batch_msg, multiIds.size))
                .setPositiveButton(activity.getString(R.string.layers_delete_selected_batch, multiIds.size)) { _, _ ->
                    viewModel.deleteSelectedLayersBatch()
                }
                .setNegativeButton(R.string.action_cancel, null)
                .show()
        } else {
            viewModel.deleteSelectedLayersBatch()
        }
    }

    private fun resolveLayerDisplayTitle(item: EditorLayerItem, snapshot: EditorSnapshot): String {
        return when (item) {
            is EditorLayerItem.GroupLayer -> item.group.name
            is EditorLayerItem.TextLayer -> item.layer.customName?.takeIf { it.isNotBlank() }
                ?: "Text — ${item.layer.text.trim().ifBlank { "Text" }}"
            is EditorLayerItem.ShapeLayer -> item.layer.customName?.takeIf { it.isNotBlank() }
                ?: "Shape — ${activity.getString(item.layer.type.labelRes)}"
            is EditorLayerItem.StickerLayer -> item.layer.customName?.takeIf { it.isNotBlank() }
                ?: "Sticker — ${if (item.layer.labelRes != 0) activity.getString(item.layer.labelRes) else "Sticker"}"
            is EditorLayerItem.ImageOverlayItem -> {
                val idx = snapshot.imageOverlays.indexOfFirst { it.id == item.id }.coerceAtLeast(0) + 1
                item.layer.customName?.takeIf { it.isNotBlank() } ?: "Image %02d".format(Locale.US, idx)
            }
            is EditorLayerItem.MergedLayer -> {
                val idx = snapshot.mergedLayers.indexOfFirst { it.id == item.id }.coerceAtLeast(0) + 1
                item.layer.customName.takeIf { it.isNotBlank() } ?: "Merged Layer — %02d".format(Locale.US, idx)
            }
            is EditorLayerItem.ImageLayer -> activity.getString(R.string.layers_main_image)
            is EditorLayerItem.BackgroundLayer -> activity.getString(R.string.layers_background)
        }
    }

    private fun showMergeOptionsMenu() {
        val selectedExpanded = LayerOperationsManager.expandToOverlayIds(
            viewModel.uiState.value.workingSnapshot,
            viewModel.uiState.value.selectedLayerIds
        )
        val selectedOptionLabel = if (selectedExpanded.isNotEmpty()) {
            activity.getString(R.string.layers_merge_opt_selected, selectedExpanded.size)
        } else {
            activity.getString(R.string.layers_merge_opt_selected_empty)
        }

        val options = arrayOf(
            selectedOptionLabel,
            activity.getString(R.string.layers_merge_opt_down),
            activity.getString(R.string.layers_merge_opt_visible),
            activity.getString(R.string.layers_merge_opt_flatten)
        )

        MaterialAlertDialogBuilder(activity)
            .setTitle(R.string.layers_merge_menu_title)
            .setItems(options) { _, which ->
                when (which) {
                    0 -> startMergeSelectedFlow()
                    1 -> startMergeDownFlow()
                    2 -> startMergeVisibleFlow()
                    3 -> confirmFlattenImage()
                }
            }
            .setNegativeButton(R.string.action_cancel, null)
            .show()
    }

    private fun startMergeSelectedFlow() {
        val analysis = viewModel.analyzeMergeSelected()
        if (analysis.allExpandedIds.size < 2) {
            Snackbar.make(binding.root, R.string.layer_min_two_for_merge, Snackbar.LENGTH_SHORT).show()
            return
        }

        if (analysis.lockedIds.isNotEmpty()) {
            MaterialAlertDialogBuilder(activity)
                .setTitle(R.string.layers_merge_locked_title)
                .setMessage(activity.getString(R.string.layers_merge_locked_message, analysis.lockedIds.size))
                .setPositiveButton(R.string.layers_merge_skip_locked) { _, _ ->
                    if (analysis.unlockedIds.size < 2) {
                        Snackbar.make(binding.root, R.string.layers_merge_min_unlocked, Snackbar.LENGTH_SHORT).show()
                    } else {
                        handleHiddenAndConfirm(analysis.unlockedIds, analysis.unlockedHiddenIds, customName = null)
                    }
                }
                .setNegativeButton(R.string.action_cancel, null)
                .show()
            return
        }

        handleHiddenAndConfirm(analysis.unlockedIds, analysis.unlockedHiddenIds, customName = null)
    }

    private fun handleHiddenAndConfirm(
        candidateIds: Set<String>,
        hiddenIds: Set<String>,
        customName: String?
    ) {
        if (hiddenIds.isNotEmpty()) {
            val visibleOnly = candidateIds - hiddenIds
            MaterialAlertDialogBuilder(activity)
                .setTitle(R.string.layers_merge_hidden_title)
                .setMessage(activity.getString(R.string.layers_merge_hidden_message, hiddenIds.size))
                .setPositiveButton(R.string.layers_merge_include_hidden) { _, _ ->
                    showExactMergeConfirmation(candidateIds, includeHidden = true, customName = customName)
                }
                .setNeutralButton(R.string.layers_merge_skip_hidden) { _, _ ->
                    if (visibleOnly.size < 2) {
                        Snackbar.make(binding.root, R.string.layer_min_two_for_merge, Snackbar.LENGTH_SHORT).show()
                    } else {
                        showExactMergeConfirmation(visibleOnly, includeHidden = false, customName = customName)
                    }
                }
                .setNegativeButton(R.string.action_cancel, null)
                .show()
            return
        }

        showExactMergeConfirmation(candidateIds, includeHidden = false, customName = customName)
    }

    private fun showExactMergeConfirmation(
        finalIds: Set<String>,
        includeHidden: Boolean,
        customName: String?
    ) {
        if (finalIds.size < 2) {
            Snackbar.make(binding.root, R.string.layer_min_two_for_merge, Snackbar.LENGTH_SHORT).show()
            return
        }
        val dlgBinding = DialogMergeLayersBinding.inflate(LayoutInflater.from(activity))
        dlgBinding.tvMergeDialogMessage.text =
            activity.getString(R.string.layers_merge_exact_message, finalIds.size)

        MaterialAlertDialogBuilder(activity)
            .setView(dlgBinding.root)
            .setPositiveButton(R.string.layers_merge_confirm) { _, _ ->
                viewModel.executeMergeLayers(
                    context = activity,
                    targetIds = finalIds,
                    includeHidden = includeHidden,
                    customMergedName = customName
                ) { ok ->
                    if (ok) {
                        Snackbar.make(binding.root, R.string.layers_merge_success, Snackbar.LENGTH_SHORT).show()
                    }
                }
            }
            .setNegativeButton(R.string.action_cancel, null)
            .show()
    }

    private fun startMergeDownFlow() {
        val pair = viewModel.computeMergeDownIds()
        if (pair == null || pair.size < 2) {
            Snackbar.make(binding.root, R.string.layers_merge_down_none, Snackbar.LENGTH_SHORT).show()
            return
        }
        val analysis = LayerOperationsManager.analyzeMergeSelection(viewModel.uiState.value.workingSnapshot, pair)
        if (analysis.lockedIds.isNotEmpty()) {
            Snackbar.make(binding.root, R.string.layers_merge_down_locked, Snackbar.LENGTH_SHORT).show()
            return
        }
        val dlgBinding = DialogMergeLayersBinding.inflate(LayoutInflater.from(activity))
        dlgBinding.tvMergeDialogTitle.setText(R.string.layers_merge_opt_down)
        dlgBinding.tvMergeDialogMessage.setText(R.string.layers_merge_down_message)

        MaterialAlertDialogBuilder(activity)
            .setView(dlgBinding.root)
            .setPositiveButton(R.string.layers_merge_confirm) { _, _ ->
                viewModel.executeMergeLayers(
                    context = activity,
                    targetIds = pair,
                    includeHidden = true,
                    customMergedName = "Merged Layer — Down"
                ) { ok ->
                    if (ok) {
                        Snackbar.make(binding.root, R.string.layers_merge_success, Snackbar.LENGTH_SHORT).show()
                    }
                }
            }
            .setNegativeButton(R.string.action_cancel, null)
            .show()
    }

    private fun startMergeVisibleFlow() {
        val analysis = viewModel.analyzeMergeVisible()
        if (analysis.allExpandedIds.size < 2) {
            Snackbar.make(binding.root, R.string.layers_merge_visible_min, Snackbar.LENGTH_SHORT).show()
            return
        }

        if (analysis.lockedIds.isNotEmpty()) {
            MaterialAlertDialogBuilder(activity)
                .setTitle(R.string.layers_merge_locked_title)
                .setMessage(activity.getString(R.string.layers_merge_locked_message, analysis.lockedIds.size))
                .setPositiveButton(R.string.layers_merge_skip_locked) { _, _ ->
                    if (analysis.unlockedVisibleIds.size < 2) {
                        Snackbar.make(binding.root, R.string.layers_merge_visible_min, Snackbar.LENGTH_SHORT).show()
                    } else {
                        confirmMergeVisibleDialog(analysis.unlockedVisibleIds)
                    }
                }
                .setNegativeButton(R.string.action_cancel, null)
                .show()
            return
        }

        confirmMergeVisibleDialog(analysis.unlockedVisibleIds)
    }

    private fun confirmMergeVisibleDialog(visibleIds: Set<String>) {
        if (visibleIds.size < 2) {
            Snackbar.make(binding.root, R.string.layers_merge_visible_min, Snackbar.LENGTH_SHORT).show()
            return
        }
        val dlgBinding = DialogMergeLayersBinding.inflate(LayoutInflater.from(activity))
        dlgBinding.tvMergeDialogTitle.setText(R.string.layers_merge_opt_visible)
        dlgBinding.tvMergeDialogMessage.text =
            activity.getString(R.string.layers_merge_visible_message, visibleIds.size)

        MaterialAlertDialogBuilder(activity)
            .setView(dlgBinding.root)
            .setPositiveButton(R.string.layers_merge_confirm) { _, _ ->
                viewModel.executeMergeLayers(
                    context = activity,
                    targetIds = visibleIds,
                    includeHidden = false,
                    customMergedName = "Merged Layer — Visible (${visibleIds.size})"
                ) { ok ->
                    if (ok) {
                        Snackbar.make(binding.root, R.string.layers_merge_success, Snackbar.LENGTH_SHORT).show()
                    }
                }
            }
            .setNegativeButton(R.string.action_cancel, null)
            .show()
    }

    private fun confirmFlattenImage() {
        val dlgBinding = DialogMergeLayersBinding.inflate(LayoutInflater.from(activity))
        dlgBinding.tvMergeDialogTitle.setText(R.string.layers_flatten_title)
        dlgBinding.tvMergeDialogMessage.setText(R.string.layers_flatten_message)

        MaterialAlertDialogBuilder(activity)
            .setView(dlgBinding.root)
            .setPositiveButton(R.string.layers_flatten_confirm) { _, _ ->
                viewModel.executeFlattenImage(activity) { ok ->
                    if (ok) {
                        Snackbar.make(binding.root, R.string.layers_flatten_success, Snackbar.LENGTH_SHORT).show()
                    }
                }
            }
            .setNegativeButton(R.string.action_cancel, null)
            .show()
    }

    private fun showLayerActionsDialog(item: EditorLayerItem) {
        val actionsBinding = PanelLayerActionsBinding.inflate(LayoutInflater.from(activity))
        val snap = viewModel.uiState.value.workingSnapshot
        actionsBinding.tvLayerActionsTitle.text = resolveLayerDisplayTitle(item, snap)

        actionsBinding.actionLayerVisibility.setText(
            if (item.isVisible) R.string.layers_hide else R.string.layers_show
        )

        val currentLock = snap.getOverlayLockMode(item.id)
        styleLockPill(actionsBinding.actionLockNone, currentLock == LayerLockMode.NONE)
        styleLockPill(actionsBinding.actionLockPosition, currentLock == LayerLockMode.POSITION)
        styleLockPill(actionsBinding.actionLockTransform, currentLock == LayerLockMode.TRANSFORM)
        styleLockPill(actionsBinding.actionLockEdit, currentLock == LayerLockMode.EDIT)
        styleLockPill(actionsBinding.actionLockAll, currentLock == LayerLockMode.ALL)

        val isBackground = item is EditorLayerItem.BackgroundLayer
        val isOverlayOrGroup = item !is EditorLayerItem.ImageLayer && !isBackground
        actionsBinding.actionLayerOpacityContainer.visibility = if (isOverlayOrGroup) View.VISIBLE else View.GONE
        if (isOverlayOrGroup) {
            val initOpacity = (ObjectTransformManager.getObjectOpacity(snap, item.id) * 100f).roundToInt().coerceIn(0, 100)
            actionsBinding.sliderLayerActionOpacity.isEnabled = !currentLock.blocksEdit()
            actionsBinding.sliderLayerActionOpacity.value = initOpacity.toFloat()
            actionsBinding.tvLayerActionOpacityVal.text = "${initOpacity}%"
            actionsBinding.sliderLayerActionOpacity.addOnChangeListener { _, value, fromUser ->
                if (fromUser) {
                    val pct = value.roundToInt().coerceIn(0, 100)
                    actionsBinding.tvLayerActionOpacityVal.text = "${pct}%"
                    viewModel.setLayerOpacity(item.id, pct / 100f, commitHistory = false)
                }
            }
            actionsBinding.sliderLayerActionOpacity.addOnSliderTouchListener(object :
                com.google.android.material.slider.Slider.OnSliderTouchListener {
                override fun onStartTrackingTouch(slider: com.google.android.material.slider.Slider) = Unit
                override fun onStopTrackingTouch(slider: com.google.android.material.slider.Slider) {
                    viewModel.setLayerOpacity(item.id, slider.value / 100f, commitHistory = true)
                }
            })
        }

        val isGroup = item is EditorLayerItem.GroupLayer
        val inGroup = item.parentGroupId != null
        val canBlendOrFx = !isBackground && item !is EditorLayerItem.GroupLayer
        (actionsBinding.actionLayerBringFront.parent as? View)?.visibility = if (isBackground) View.GONE else View.VISIBLE
        (actionsBinding.actionLayerGroup.parent as? View)?.visibility = if (isBackground) View.GONE else View.VISIBLE
        actionsBinding.actionLayerUngroup.visibility = if (isGroup || inGroup) View.VISIBLE else View.GONE
        actionsBinding.actionLayerExportPng.visibility = if (isOverlayOrGroup) View.VISIBLE else View.GONE
        actionsBinding.actionLayerBlendContainer.visibility = if (canBlendOrFx) View.VISIBLE else View.GONE
        actionsBinding.actionLayerAddEffects.visibility = if (canBlendOrFx) View.VISIBLE else View.GONE
        if (isBackground) {
            actionsBinding.actionLayerRename.setText(R.string.layers_background_edit)
        }

        val dialog = MaterialAlertDialogBuilder(activity)
            .setView(actionsBinding.root)
            .create()

        actionsBinding.actionLayerSelect.setOnClickListener {
            dialog.dismiss()
            viewModel.selectLayerFromPanel(item)
        }
        actionsBinding.actionLayerInfo.setOnClickListener {
            dialog.dismiss()
            showLayerInfoDialog(item)
        }

        if (canBlendOrFx) {
            val activeBlend = snap.getLayerBlendMode(item.id)
            val dp = activity.resources.displayMetrics.density
            actionsBinding.layoutLayerBlendModes.removeAllViews()
            LayerBlendMode.entries.forEach { mode ->
                val pill = TextView(activity).apply {
                    text = activity.getString(mode.labelRes)
                    gravity = Gravity.CENTER
                    textSize = 11f
                    maxLines = 1
                    setPadding((10 * dp).toInt(), (4 * dp).toInt(), (10 * dp).toInt(), (4 * dp).toInt())
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        (32 * dp).toInt()
                    ).apply { marginEnd = (6 * dp).toInt() }
                }
                styleLockPill(pill, mode == activeBlend)
                pill.setOnClickListener {
                    dialog.dismiss()
                    viewModel.setLayerBlendMode(item.id, mode)
                }
                actionsBinding.layoutLayerBlendModes.addView(pill)
            }
            actionsBinding.actionLayerAddEffects.setOnClickListener {
                dialog.dismiss()
                viewModel.openEffectsForLayer(item.id)
            }
        }

        val isImageOrMerged = item is EditorLayerItem.ImageOverlayItem || item is EditorLayerItem.MergedLayer
        actionsBinding.actionLayerReplaceBg.visibility =
            if (isImageOrMerged && onReplacePhotoBg != null) View.VISIBLE else View.GONE
        actionsBinding.actionLayerReplaceBg.setOnClickListener {
            dialog.dismiss()
            onReplacePhotoBg?.invoke(item.id)
        }

        actionsBinding.actionLayerDuplicate.setOnClickListener {
            dialog.dismiss()
            viewModel.duplicateLayer(item)
        }
        actionsBinding.actionLayerRename.setOnClickListener {
            dialog.dismiss()
            if (isBackground) {
                viewModel.selectTool(EditorToolType.BACKGROUND)
            } else {
                showRenameDialog(item)
            }
        }
        actionsBinding.actionLayerVisibility.setOnClickListener {
            dialog.dismiss()
            viewModel.toggleLayerVisibility(item)
        }

        actionsBinding.actionLayerBringFront.setOnClickListener {
            dialog.dismiss()
            viewModel.moveLayerZOrder(item.id, LayerZOrderAction.BRING_TO_FRONT)
        }
        actionsBinding.actionLayerForward.setOnClickListener {
            dialog.dismiss()
            viewModel.moveLayerZOrder(item.id, LayerZOrderAction.MOVE_FORWARD)
        }
        actionsBinding.actionLayerBackward.setOnClickListener {
            dialog.dismiss()
            viewModel.moveLayerZOrder(item.id, LayerZOrderAction.MOVE_BACKWARD)
        }
        actionsBinding.actionLayerSendBack.setOnClickListener {
            dialog.dismiss()
            viewModel.moveLayerZOrder(item.id, LayerZOrderAction.SEND_TO_BACK)
        }

        actionsBinding.actionLockNone.setOnClickListener {
            dialog.dismiss()
            viewModel.setLayerLockMode(item.id, LayerLockMode.NONE)
        }
        actionsBinding.actionLockPosition.setOnClickListener {
            dialog.dismiss()
            viewModel.setLayerLockMode(item.id, LayerLockMode.POSITION)
        }
        actionsBinding.actionLockTransform.setOnClickListener {
            dialog.dismiss()
            viewModel.setLayerLockMode(item.id, LayerLockMode.TRANSFORM)
        }
        actionsBinding.actionLockEdit.setOnClickListener {
            dialog.dismiss()
            viewModel.setLayerLockMode(item.id, LayerLockMode.EDIT)
        }
        actionsBinding.actionLockAll.setOnClickListener {
            dialog.dismiss()
            viewModel.setLayerLockMode(item.id, LayerLockMode.ALL)
        }

        actionsBinding.actionLayerGroup.setOnClickListener {
            dialog.dismiss()
            if (viewModel.uiState.value.selectedLayerIds.size >= 2) {
                viewModel.groupSelectedLayers()
            } else {
                Snackbar.make(binding.root, R.string.layer_min_two_for_group, Snackbar.LENGTH_SHORT).show()
            }
        }
        actionsBinding.actionLayerUngroup.setOnClickListener {
            dialog.dismiss()
            val gid = if (item is EditorLayerItem.GroupLayer) item.id else item.parentGroupId
            if (gid != null) viewModel.ungroupLayer(gid)
        }
        actionsBinding.actionLayerMerge.setOnClickListener {
            dialog.dismiss()
            showMergeOptionsMenu()
        }
        actionsBinding.actionLayerExportPng.setOnClickListener {
            dialog.dismiss()
            val rawName = "PIXORA_OBJ_${System.currentTimeMillis() / 1000}"
            viewModel.exportSingleSelectedLayer(activity, item.id, rawName)
        }
        actionsBinding.actionLayerDelete.setOnClickListener {
            dialog.dismiss()
            confirmAndDeleteLayer(item)
        }

        dialog.show()
    }

    private fun showLayerInfoDialog(item: EditorLayerItem) {
        val infoBinding = DialogLayerInfoBinding.inflate(LayoutInflater.from(activity))
        val state = viewModel.uiState.value
        val snap = state.workingSnapshot
        val cw = state.originalWidth.coerceAtLeast(1080)
        val ch = state.originalHeight.coerceAtLeast(1080)

        infoBinding.ivLayerInfoPreview.setImageBitmap(
            LayerThumbnailRenderer.getOrRenderThumbnail(activity, item, snap, sizePx = 128)
        )
        val displayName = resolveLayerDisplayTitle(item, snap)
        infoBinding.tvLayerInfoTitle.text = displayName

        val typeName = when (item) {
            is EditorLayerItem.ImageOverlayItem, is EditorLayerItem.ImageLayer -> activity.getString(R.string.layers_type_image)
            is EditorLayerItem.TextLayer -> activity.getString(R.string.layers_type_text)
            is EditorLayerItem.StickerLayer -> activity.getString(R.string.layers_type_sticker)
            is EditorLayerItem.ShapeLayer -> activity.getString(R.string.layers_type_shape)
            is EditorLayerItem.GroupLayer -> activity.getString(R.string.layers_type_group)
            is EditorLayerItem.MergedLayer -> activity.getString(R.string.layers_type_merged)
            is EditorLayerItem.BackgroundLayer -> activity.getString(R.string.layers_background)
        }
        infoBinding.tvLayerInfoTypeBadge.text = typeName

        fun addInfoRow(label: String, value: String) {
            val dp = activity.resources.displayMetrics.density
            val row = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, (6 * dp).toInt(), 0, (6 * dp).toInt())
            }
            val tvL = TextView(activity).apply {
                text = label
                textSize = 12f
                setTextColor(ContextCompat.getColor(activity, R.color.text_secondary))
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            val tvV = TextView(activity).apply {
                text = value
                textSize = 12f
                gravity = Gravity.END
                setTextColor(ContextCompat.getColor(activity, R.color.text_primary))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
            }
            row.addView(tvL)
            row.addView(tvV)
            infoBinding.layoutLayerInfoRows.addView(row)
        }

        addInfoRow(activity.getString(R.string.layers_info_name), displayName)
        addInfoRow(activity.getString(R.string.layers_info_type), typeName)
        addInfoRow(
            activity.getString(R.string.layers_info_visibility),
            activity.getString(if (item.isVisible) R.string.layers_info_visible_val else R.string.layers_info_hidden_val)
        )
        val lockStr = when (item.lockMode) {
            LayerLockMode.NONE -> activity.getString(R.string.lock_mode_none)
            LayerLockMode.POSITION -> activity.getString(R.string.lock_mode_position)
            LayerLockMode.TRANSFORM -> activity.getString(R.string.lock_mode_transform)
            LayerLockMode.EDIT -> activity.getString(R.string.lock_mode_edit)
            LayerLockMode.ALL -> activity.getString(R.string.lock_mode_all)
        }
        addInfoRow(activity.getString(R.string.layers_info_lock), lockStr)

        val tInfo = ObjectTransformManager.getTransformInfo(snap, item.id, cw, ch)
        if (tInfo != null) {
            val px = (tInfo.x * cw).roundToInt()
            val py = (tInfo.y * ch).roundToInt()
            val shortSide = min(cw, ch).toFloat()
            val wPx = (tInfo.widthRatio * shortSide).roundToInt().coerceAtLeast(1)
            val hPx = (tInfo.heightRatio * shortSide).roundToInt().coerceAtLeast(1)
            addInfoRow(activity.getString(R.string.layers_info_position), "$px px, $py px")
            addInfoRow(activity.getString(R.string.layers_info_dimensions), "$wPx × $hPx px")
            addInfoRow(activity.getString(R.string.layers_info_rotation), "${tInfo.rotationDegrees.roundToInt()}°")
        }

        val opPct = (ObjectTransformManager.getObjectOpacity(snap, item.id) * 100f).roundToInt().coerceIn(0, 100)
        addInfoRow(activity.getString(R.string.layers_info_opacity), "$opPct%")

        val groupName = item.parentGroupId?.let { snap.findGroup(it)?.name }
            ?: if (item is EditorLayerItem.GroupLayer) "${item.childCount} child layers"
            else activity.getString(R.string.layers_info_none_group)
        addInfoRow(activity.getString(R.string.layers_info_group), groupName)

        MaterialAlertDialogBuilder(activity)
            .setTitle(R.string.layers_info_title)
            .setView(infoBinding.root)
            .setPositiveButton(R.string.layers_info_close, null)
            .show()
    }

    private fun styleLockPill(view: TextView, active: Boolean) {
        view.setBackgroundResource(if (active) R.drawable.bg_pill_coral else R.drawable.bg_pill_dark)
        view.setTextColor(
            ContextCompat.getColor(
                activity,
                if (active) R.color.text_primary else R.color.text_secondary
            )
        )
    }

    private fun showRenameDialog(item: EditorLayerItem) {
        val ctx: Context = activity
        val snap = viewModel.uiState.value.workingSnapshot
        val initial = resolveLayerDisplayTitle(item, snap)
        val editText = TextInputEditText(ctx).apply {
            setHint(R.string.layers_rename_hint)
            setText(initial)
            setTextColor(ContextCompat.getColor(ctx, R.color.text_primary))
            setSelection(text?.length ?: 0)
        }
        val pad = ctx.resources.getDimensionPixelSize(R.dimen.space_base)
        val container = FrameLayout(ctx).apply {
            setPadding(pad, pad / 2, pad, 0)
            addView(editText)
        }
        MaterialAlertDialogBuilder(ctx)
            .setTitle(R.string.layers_rename_title)
            .setView(container)
            .setPositiveButton(R.string.action_apply) { _, _ ->
                viewModel.renameLayer(item, editText.text?.toString().orEmpty())
            }
            .setNegativeButton(R.string.action_cancel, null)
            .show()
    }

    private class LayerDragIndicatorDecoration(context: Context) : RecyclerView.ItemDecoration() {
        private val density = context.resources.displayMetrics.density
        private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = ContextCompat.getColor(context, R.color.accent_coral)
            strokeWidth = 2.5f * density
            style = Paint.Style.STROKE
        }
        private val capPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = ContextCompat.getColor(context, R.color.accent_coral)
            style = Paint.Style.FILL
        }

        private var targetAdapterPos: Int = RecyclerView.NO_POSITION
        private var drawBelow: Boolean = true

        fun setTarget(pos: Int, drawBelow: Boolean) {
            this.targetAdapterPos = pos
            this.drawBelow = drawBelow
        }

        fun clear() {
            targetAdapterPos = RecyclerView.NO_POSITION
        }

        override fun onDrawOver(c: Canvas, parent: RecyclerView, state: RecyclerView.State) {
            if (targetAdapterPos == RecyclerView.NO_POSITION) return
            val vh = parent.findViewHolderForAdapterPosition(targetAdapterPos) ?: return
            val view = vh.itemView
            val y = if (drawBelow) view.bottom.toFloat() + 2f * density else view.top.toFloat() - 2f * density
            val startX = parent.paddingLeft + 8f * density
            val endX = parent.width - parent.paddingRight - 8f * density
            c.drawLine(startX, y, endX, y, linePaint)
            c.drawCircle(startX, y, 4f * density, capPaint)
            c.drawCircle(endX, y, 4f * density, capPaint)
        }
    }
}
