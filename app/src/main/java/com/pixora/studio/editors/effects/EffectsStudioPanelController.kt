package com.pixora.studio.editors.effects

import android.annotation.SuppressLint
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.drawable.GradientDrawable
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.annotation.StringRes
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import com.pixora.studio.R
import com.pixora.studio.databinding.DialogEffectPreviewBinding
import com.pixora.studio.databinding.PanelEffectsBinding
import com.pixora.studio.managers.EffectBrowseFilterTab
import com.pixora.studio.managers.EffectHistoryManager
import com.pixora.studio.models.AppliedEffectNode
import com.pixora.studio.models.EditorLayerItem
import com.pixora.studio.models.EditorToolType
import com.pixora.studio.models.EffectParamKind
import com.pixora.studio.models.EffectParams
import com.pixora.studio.models.LayerBlendMode
import com.pixora.studio.models.MaskToolMode
import com.pixora.studio.models.VisualEffectCategory
import com.pixora.studio.models.VisualEffectType
import com.pixora.studio.dialogs.ColorPickerDialogHelper
import com.pixora.studio.editors.EditorUiState
import com.pixora.studio.editors.EditorViewModel
import com.pixora.studio.adapters.AppliedEffectsAdapter
import com.pixora.studio.adapters.EffectsAdapter
import com.pixora.studio.utilities.setSnappedValue
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.slider.Slider
import com.google.android.material.snackbar.Snackbar
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

class EffectsStudioPanelController(
    private val activity: AppCompatActivity,
    private val binding: PanelEffectsBinding,
    private val viewModel: EditorViewModel
) {

    enum class FxStudioTab(@StringRes val labelRes: Int) {
        BROWSE(R.string.fx_tab_browse),
        APPLIED(R.string.fx_tab_applied),
        ADJUST(R.string.fx_tab_adjust),
        MASK(R.string.fx_tab_mask)
    }

    private data class SliderRowViews(
        val kind: EffectParamKind,
        val slider: Slider,
        val valueLabel: TextView
    )

    private var activeTab = FxStudioTab.BROWSE
    private var browseFilterTab = EffectBrowseFilterTab.ALL
    private var searchQuery = ""
    private var lastToolType: EditorToolType? = null

    private var suppressCallbacks = false
    private var renderedEditorNodeId: String? = null
    private var renderedEditorNodeType: VisualEffectType? = null
    private var previewDialogJob: Job? = null
    private val dynamicParamRows = mutableListOf<SliderRowViews>()

    private val tabViews = mutableMapOf<FxStudioTab, TextView>()
    private val filterPillViews = mutableMapOf<String, TextView>()
    private val fxBlendViews = mutableMapOf<LayerBlendMode, TextView>()
    private val maskToolViews = mutableMapOf<MaskToolMode, TextView>()

    private val effectsAdapter = EffectsAdapter(
        onSelectAdd = { type -> handleAddEffect(type) },
        onOpenPreview = { type -> showEffectPreviewDialog(type) },
        onToggleFavorite = { type -> viewModel.toggleEffectFavorite(activity, type) }
    )

    private val appliedAdapter = AppliedEffectsAdapter(
        onSelectEdit = { nodeId ->
            viewModel.selectActiveEffectNode(nodeId)
            switchTab(FxStudioTab.ADJUST)
        },
        onToggleEnabled = { nodeId -> viewModel.toggleEffectNodeEnabled(nodeId) },
        onMoveOrder = { nodeId, moveUp -> viewModel.moveEffectOrder(nodeId, moveUp) },
        onDuplicate = { nodeId -> viewModel.duplicateEffectNode(nodeId) },
        onDelete = { nodeId -> viewModel.removeEffectNode(nodeId) }
    )

    @SuppressLint("ClickableViewAccessibility")
    fun setup() {
        buildTopTabs()
        buildBrowseFilterPills()
        buildFxBlendPills()
        buildMaskToolPills()
        setupLists()
        setupSearch()
        setupListeners()
        switchTab(FxStudioTab.BROWSE)
    }

    private fun buildTopTabs() {
        val dp = activity.resources.displayMetrics.density
        binding.layoutFxStudioTabs.removeAllViews()
        tabViews.clear()
        FxStudioTab.entries.forEach { tab ->
            val label = if (tab == FxStudioTab.APPLIED) {
                activity.getString(tab.labelRes, 0)
            } else {
                activity.getString(tab.labelRes)
            }
            val tv = createPill(label, dp).apply {
                layoutParams = LinearLayout.LayoutParams(
                    0,
                    (30 * dp).toInt(),
                    1f
                ).apply {
                    marginEnd = if (tab != FxStudioTab.MASK) (5 * dp).toInt() else 0
                }
            }
            tv.setOnClickListener { switchTab(tab) }
            tabViews[tab] = tv
            binding.layoutFxStudioTabs.addView(tv)
        }
    }

    private fun buildBrowseFilterPills() {
        val dp = activity.resources.displayMetrics.density
        binding.layoutFxFilterCategoryPills.removeAllViews()
        filterPillViews.clear()

        val entries: List<Triple<String, String, () -> Unit>> = listOf(
            Triple("ALL", activity.getString(R.string.fx_filter_all)) {
                browseFilterTab = EffectBrowseFilterTab.ALL
                viewModel.setEffectBrowseCategory(null)
            },
            Triple("RECENT", activity.getString(R.string.fx_filter_recent)) {
                browseFilterTab = EffectBrowseFilterTab.RECENT
                viewModel.setEffectBrowseCategory(null)
            },
            Triple("FAVORITES", activity.getString(R.string.fx_filter_favorites)) {
                browseFilterTab = EffectBrowseFilterTab.FAVORITES
                viewModel.setEffectBrowseCategory(null)
            },
            Triple("BLUR", activity.getString(R.string.fx_cat_blur)) {
                browseFilterTab = EffectBrowseFilterTab.ALL
                viewModel.setEffectBrowseCategory(VisualEffectCategory.BLUR)
            },
            Triple("LIGHTING", activity.getString(R.string.fx_cat_lighting)) {
                browseFilterTab = EffectBrowseFilterTab.ALL
                viewModel.setEffectBrowseCategory(VisualEffectCategory.LIGHTING)
            },
            Triple("CINEMATIC", activity.getString(R.string.fx_cat_cinematic)) {
                browseFilterTab = EffectBrowseFilterTab.ALL
                viewModel.setEffectBrowseCategory(VisualEffectCategory.CINEMATIC)
            }
        )

        entries.forEach { (key, label, action) ->
            val tv = createPill(label, dp)
            tv.setOnClickListener {
                action()
                refreshBrowseList(viewModel.uiState.value)
            }
            filterPillViews[key] = tv
            binding.layoutFxFilterCategoryPills.addView(tv)
        }
    }

    private fun buildFxBlendPills() {
        val dp = activity.resources.displayMetrics.density
        binding.layoutFxBlendModes.removeAllViews()
        fxBlendViews.clear()
        LayerBlendMode.entries.forEach { mode ->
            val tv = createPill(activity.getString(mode.labelRes), dp)
            tv.setOnClickListener { viewModel.updateActiveEffectBlendMode(mode) }
            fxBlendViews[mode] = tv
            binding.layoutFxBlendModes.addView(tv)
        }
    }

    private fun buildMaskToolPills() {
        val dp = activity.resources.displayMetrics.density
        binding.layoutMaskToolModes.removeAllViews()
        maskToolViews.clear()
        MaskToolMode.entries.forEach { mode ->
            val tv = createPill(activity.getString(mode.labelRes), dp)
            tv.setOnClickListener { viewModel.setMaskToolMode(mode) }
            maskToolViews[mode] = tv
            binding.layoutMaskToolModes.addView(tv)
        }
    }

    private fun setupLists() {
        binding.rvEffectsGallery.layoutManager =
            LinearLayoutManager(activity, LinearLayoutManager.HORIZONTAL, false)
        binding.rvEffectsGallery.adapter = effectsAdapter

        binding.rvAppliedEffects.layoutManager = LinearLayoutManager(activity)
        binding.rvAppliedEffects.adapter = appliedAdapter
    }

    private fun setupSearch() {
        binding.etFxSearch.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                searchQuery = s?.toString().orEmpty()
                binding.btnFxSearchClear.visibility =
                    if (searchQuery.isEmpty()) View.GONE else View.VISIBLE
                refreshBrowseList(viewModel.uiState.value)
            }
        })
        binding.btnFxSearchClear.setOnClickListener {
            binding.etFxSearch.setText("")
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun setupListeners() {
        binding.btnFxTargetLayer.setOnClickListener { showTargetLayerDialog() }

        binding.btnFxCompareHold.setOnTouchListener { v, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    v.isPressed = true
                    viewModel.setComparingBefore(true)
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    v.isPressed = false
                    viewModel.setComparingBefore(false)
                    true
                }
                else -> false
            }
        }

        binding.btnEffectsReset.setOnClickListener { viewModel.resetAllEffects() }
        binding.btnEffectsCancel.setOnClickListener {
            viewModel.setMaskEditingMode(false)
            viewModel.closeActiveToolPanel(commit = false)
        }
        binding.btnEffectsApply.setOnClickListener {
            viewModel.setMaskEditingMode(false)
            viewModel.closeActiveToolPanel(commit = true)
        }

        binding.btnFxResetSingle.setOnClickListener { viewModel.resetActiveEffectNode() }
        binding.btnFxOpenMask.setOnClickListener { switchTab(FxStudioTab.MASK) }
        binding.btnFxPickColor.setOnClickListener {
            val active = viewModel.uiState.value.activeEffectNode() ?: return@setOnClickListener
            ColorPickerDialogHelper.show(
                context = activity,
                initialColor = active.params.colorInt,
                titleRes = R.string.fx_param_color
            ) { chosen ->
                viewModel.updateActiveEffectParams(immediate = true) { p -> p.copy(colorInt = chosen) }
            }
        }

        // Mask Studio Listeners
        binding.btnMaskInvert.setOnClickListener { viewModel.toggleMaskInvertOnActiveEffect() }
        binding.btnMaskClear.setOnClickListener { viewModel.clearMaskOnActiveEffect() }
        binding.btnMaskDone.setOnClickListener { switchTab(FxStudioTab.ADJUST) }

        binding.sliderMaskBrushSize.addOnChangeListener { _, v, fromUser ->
            if (fromUser && !suppressCallbacks) {
                val ratio = (v / 100f).coerceIn(0.02f, 0.25f)
                binding.tvMaskBrushSizeVal.text = "${v.roundToInt()}%"
                viewModel.setMaskBrushConfig(sizeRatio = ratio)
            }
        }
        binding.sliderMaskHardness.addOnChangeListener { _, v, fromUser ->
            if (fromUser && !suppressCallbacks) {
                val h = (v / 100f).coerceIn(0.05f, 1f)
                binding.tvMaskHardnessVal.text = "${v.roundToInt()}%"
                viewModel.setMaskBrushConfig(hardness = h)
            }
        }
        binding.sliderMaskFlow.addOnChangeListener { _, v, fromUser ->
            if (fromUser && !suppressCallbacks) {
                val fl = (v / 100f).coerceIn(0.1f, 1f)
                binding.tvMaskFlowVal.text = "${v.roundToInt()}%"
                viewModel.setMaskBrushConfig(flow = fl)
            }
        }
        binding.sliderMaskFeather.addOnChangeListener { _, v, fromUser ->
            if (fromUser && !suppressCallbacks) {
                binding.tvMaskFeatherVal.text = "${v.roundToInt()}%"
                viewModel.updateActiveEffectMask(immediate = false) { it.copy(feather = v) }
            }
        }
        binding.sliderMaskFeather.addOnSliderTouchListener(object : Slider.OnSliderTouchListener {
            override fun onStartTrackingTouch(slider: Slider) = Unit
            override fun onStopTrackingTouch(slider: Slider) {
                viewModel.updateActiveEffectMask(immediate = true) { it.copy(feather = slider.value) }
            }
        })
        binding.sliderMaskOpacity.addOnChangeListener { _, v, fromUser ->
            if (fromUser && !suppressCallbacks) {
                binding.tvMaskOpacityVal.text = "${v.roundToInt()}%"
                viewModel.updateActiveEffectMask(immediate = false) { it.copy(opacity = v) }
            }
        }
        binding.sliderMaskOpacity.addOnSliderTouchListener(object : Slider.OnSliderTouchListener {
            override fun onStartTrackingTouch(slider: Slider) = Unit
            override fun onStopTrackingTouch(slider: Slider) {
                viewModel.updateActiveEffectMask(immediate = true) { it.copy(opacity = slider.value) }
            }
        })
    }

    fun render(state: EditorUiState) {
        val enteringEffects = state.activeTool == EditorToolType.EFFECTS &&
            lastToolType != state.activeTool
        lastToolType = state.activeTool

        if (enteringEffects) {
            browseFilterTab = EffectBrowseFilterTab.ALL
            if (activeTab == FxStudioTab.MASK) {
                activeTab = if (state.activeEffectNode() != null) FxStudioTab.ADJUST else FxStudioTab.BROWSE
                viewModel.setMaskEditingMode(false)
            } else if (activeTab == FxStudioTab.ADJUST && state.activeEffectNode() == null) {
                activeTab = FxStudioTab.BROWSE
            }
        }

        suppressCallbacks = true
        try {
            // Sync header target pill & applied count
            val stack = state.workingSnapshot.effectStack
            val targetName = AppliedEffectsAdapter.resolveTargetName(
                activity,
                state.workingSnapshot,
                state.fxTargetLayerId
            )
            binding.btnFxTargetLayer.text = activity.getString(R.string.fx_target_label, targetName)
            tabViews[FxStudioTab.APPLIED]?.text = activity.getString(R.string.fx_tab_applied, stack.size)

            binding.btnEffectsReset.isEnabled = stack.isNotEmpty()
            binding.btnEffectsReset.alpha = if (stack.isNotEmpty()) 1f else 0.45f

            updateTabVisibility(state)
            refreshBrowseList(state)

            // Applied Stack List
            val activeNode = state.activeEffectNode()
            appliedAdapter.submitStack(stack, state.workingSnapshot, activeNode?.id)
            binding.rvAppliedEffects.visibility = if (stack.isNotEmpty()) View.VISIBLE else View.GONE
            binding.tvFxAppliedEmpty.visibility = if (stack.isEmpty()) View.VISIBLE else View.GONE

            // Active Effect Adjust Controls
            renderActiveAdjustSection(activeNode)

            // Mask Studio Controls
            renderMaskSection(state, activeNode)
        } finally {
            suppressCallbacks = false
        }
    }

    private fun updateTabVisibility(state: EditorUiState) {
        if (activeTab == FxStudioTab.MASK && state.activeEffectNode() == null) {
            activeTab = FxStudioTab.BROWSE
            viewModel.setMaskEditingMode(false)
        }
        tabViews.forEach { (tab, view) ->
            stylePill(view, tab == activeTab)
        }
        binding.sectionFxBrowse.visibility = if (activeTab == FxStudioTab.BROWSE) View.VISIBLE else View.GONE
        binding.sectionFxApplied.visibility = if (activeTab == FxStudioTab.APPLIED) View.VISIBLE else View.GONE
        binding.sectionFxAdjust.visibility = if (activeTab == FxStudioTab.ADJUST) View.VISIBLE else View.GONE
        binding.sectionFxMask.visibility = if (activeTab == FxStudioTab.MASK) View.VISIBLE else View.GONE
    }

    private fun switchTab(tab: FxStudioTab) {
        if (tab == FxStudioTab.MASK && viewModel.uiState.value.activeEffectNode() == null) {
            Snackbar.make(binding.root, R.string.fx_no_active_adjust, Snackbar.LENGTH_SHORT).show()
            return
        }
        activeTab = tab
        viewModel.setMaskEditingMode(tab == FxStudioTab.MASK)
        updateTabVisibility(viewModel.uiState.value)
    }

    private fun refreshBrowseList(state: EditorUiState) {
        val cat = state.effectBrowseCategory
        val activeKey = when {
            cat != null -> cat.name
            browseFilterTab == EffectBrowseFilterTab.RECENT -> "RECENT"
            browseFilterTab == EffectBrowseFilterTab.FAVORITES -> "FAVORITES"
            else -> "ALL"
        }
        filterPillViews.forEach { (k, v) -> stylePill(v, k == activeKey) }

        val items = EffectHistoryManager.queryEffects(
            context = activity,
            query = searchQuery,
            category = cat,
            filterTab = browseFilterTab
        )
        val favorites = EffectHistoryManager.getFavoriteTypes(activity)
        effectsAdapter.submitList(
            newItems = items,
            newFavorites = favorites,
            newThumbs = state.effectThumbnails,
            newActiveType = state.activeEffectNode()?.type
        )
        binding.rvEffectsGallery.visibility = if (items.isNotEmpty()) View.VISIBLE else View.GONE
        binding.tvFxBrowseEmpty.visibility = if (items.isEmpty()) View.VISIBLE else View.GONE
    }

    private fun handleAddEffect(type: VisualEffectType) {
        val state = viewModel.uiState.value
        val snap = state.workingSnapshot
        val targetId = state.fxTargetLayerId?.takeIf { snap.hasOverlayOrGroupId(it) }
            ?: state.selectedOverlayLayerId?.takeIf { snap.hasOverlayOrGroupId(it) }
        if (targetId == null) {
            Snackbar.make(binding.root, R.string.fx_no_selection_hint, Snackbar.LENGTH_SHORT).show()
            return
        }
        if (snap.getOverlayLockMode(targetId).blocksEdit()) {
            Snackbar.make(binding.root, R.string.layer_edit_locked_toast, Snackbar.LENGTH_SHORT).show()
            return
        }
        val ok = viewModel.addEffectNode(activity, type)
        if (!ok) {
            Snackbar.make(binding.root, R.string.fx_incompatible_layer, Snackbar.LENGTH_SHORT).show()
            return
        }
        switchTab(FxStudioTab.ADJUST)
    }

    private fun renderActiveAdjustSection(activeNode: AppliedEffectNode?) {
        if (activeNode == null) {
            binding.tvFxNoActiveHint.visibility = View.VISIBLE
            binding.layoutFxActiveEditor.visibility = View.GONE
            renderedEditorNodeId = null
            renderedEditorNodeType = null
            return
        }

        binding.tvFxNoActiveHint.visibility = View.GONE
        binding.layoutFxActiveEditor.visibility = View.VISIBLE
        binding.tvFxActiveTitle.setText(activeNode.type.labelRes)

        // Color swatch row
        if (activeNode.type.supportsColor) {
            binding.layoutFxColorRow.visibility = View.VISIBLE
            val dp = activity.resources.displayMetrics.density
            binding.viewFxColorSwatch.background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(activeNode.params.colorInt)
                setStroke((1.5f * dp).toInt(), ContextCompat.getColor(activity, R.color.border_hairline))
            }
        } else {
            binding.layoutFxColorRow.visibility = View.GONE
        }

        // Blend mode strip
        binding.layoutFxBlendRow.visibility = View.VISIBLE
        fxBlendViews.forEach { (mode, tv) -> stylePill(tv, mode == activeNode.blendMode) }

        // Dynamic parameter sliders
        if (renderedEditorNodeId != activeNode.id || renderedEditorNodeType != activeNode.type) {
            rebuildParameterSliders(activeNode)
            renderedEditorNodeId = activeNode.id
            renderedEditorNodeType = activeNode.type
        } else {
            syncParameterSliderValues(activeNode.params)
        }
    }

    private fun rebuildParameterSliders(node: AppliedEffectNode) {
        val dp = activity.resources.displayMetrics.density
        binding.layoutFxParamsContainer.removeAllViews()
        dynamicParamRows.clear()

        node.type.controls
            .filter { it != EffectParamKind.COLOR && it != EffectParamKind.BLEND_MODE }
            .forEach { kind ->
                val spec = paramSpec(kind)
                val row = LinearLayout(activity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        (34 * dp).toInt()
                    )
                }

                val labelTv = TextView(activity).apply {
                    setText(spec.labelRes)
                    setTextColor(ContextCompat.getColor(activity, R.color.text_secondary))
                    textSize = 11f
                    layoutParams = LinearLayout.LayoutParams((82 * dp).toInt(), LinearLayout.LayoutParams.WRAP_CONTENT)
                    maxLines = 1
                }

                val valueTv = TextView(activity).apply {
                    setTextColor(ContextCompat.getColor(activity, R.color.accent_coral))
                    textSize = 11f
                    gravity = Gravity.END
                    layoutParams = LinearLayout.LayoutParams((42 * dp).toInt(), LinearLayout.LayoutParams.WRAP_CONTENT)
                }

                val slider = Slider(activity).apply {
                    valueFrom = spec.min
                    valueTo = spec.max
                    stepSize = 1f
                    labelBehavior = com.google.android.material.slider.LabelFormatter.LABEL_GONE
                    thumbRadius = (6 * dp).toInt()
                    thumbTintList = ColorStateList.valueOf(ContextCompat.getColor(activity, R.color.text_primary))
                    trackHeight = (3 * dp).toInt()
                    trackActiveTintList = ColorStateList.valueOf(ContextCompat.getColor(activity, R.color.accent_coral))
                    trackInactiveTintList = ColorStateList.valueOf(ContextCompat.getColor(activity, R.color.border_hairline))
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                }

                val initialVal = readParamValue(node.params, kind).coerceIn(spec.min, spec.max)
                slider.setSnappedValue(initialVal)
                valueTv.text = formatParamValue(kind, initialVal)

                slider.addOnChangeListener { _, newVal, fromUser ->
                    if (fromUser && !suppressCallbacks) {
                        valueTv.text = formatParamValue(kind, newVal)
                        viewModel.updateActiveEffectParams(immediate = false) { p ->
                            writeParamValue(p, kind, newVal)
                        }
                    }
                }
                slider.addOnSliderTouchListener(object : Slider.OnSliderTouchListener {
                    override fun onStartTrackingTouch(s: Slider) = Unit
                    override fun onStopTrackingTouch(s: Slider) {
                        viewModel.updateActiveEffectParams(immediate = true) { p ->
                            writeParamValue(p, kind, s.value)
                        }
                    }
                })

                row.addView(labelTv)
                row.addView(slider)
                row.addView(valueTv)
                binding.layoutFxParamsContainer.addView(row)
                dynamicParamRows.add(SliderRowViews(kind, slider, valueTv))
            }
    }

    private fun syncParameterSliderValues(params: EffectParams) {
        dynamicParamRows.forEach { row ->
            val spec = paramSpec(row.kind)
            val v = readParamValue(params, row.kind).coerceIn(spec.min, spec.max)
            row.slider.setSnappedValue(v)
            row.valueLabel.text = formatParamValue(row.kind, v)
        }
    }

    private fun renderMaskSection(state: EditorUiState, activeNode: AppliedEffectNode?) {
        maskToolViews.forEach { (mode, tv) -> stylePill(tv, mode == state.maskToolMode) }

        val mask = activeNode?.mask
        stylePill(binding.btnMaskInvert, mask?.inverted == true)

        val sizePct = (state.maskBrushSize * 100f).roundToInt().toFloat().coerceIn(2f, 25f)
        val hardPct = (state.maskHardness * 100f).roundToInt().toFloat().coerceIn(5f, 100f)
        val flowPct = (state.maskFlow * 100f).roundToInt().toFloat().coerceIn(10f, 100f)
        val featherVal = (mask?.feather ?: 20f).roundToInt().toFloat().coerceIn(0f, 100f)
        val opacityVal = (mask?.opacity ?: 100f).roundToInt().toFloat().coerceIn(0f, 100f)

        binding.sliderMaskBrushSize.setSnappedValue(sizePct)
        binding.tvMaskBrushSizeVal.text = "${sizePct.roundToInt()}%"
        binding.sliderMaskHardness.setSnappedValue(hardPct)
        binding.tvMaskHardnessVal.text = "${hardPct.roundToInt()}%"
        binding.sliderMaskFlow.setSnappedValue(flowPct)
        binding.tvMaskFlowVal.text = "${flowPct.roundToInt()}%"
        binding.sliderMaskFeather.setSnappedValue(featherVal)
        binding.tvMaskFeatherVal.text = "${featherVal.roundToInt()}%"
        binding.sliderMaskOpacity.setSnappedValue(opacityVal)
        binding.tvMaskOpacityVal.text = "${opacityVal.roundToInt()}%"
    }

    private fun showTargetLayerDialog() {
        val state = viewModel.uiState.value
        val snap = state.workingSnapshot
        val candidates = mutableListOf<Pair<String, String>>()
        snap.effectiveOverlayOrder().asReversed().forEach { id ->
            val label = when {
                snap.findTextLayer(id) != null ->
                    "${activity.getString(R.string.ed_tool_text)}: ${snap.findTextLayer(id)?.let { it.customName ?: it.text }}"
                snap.findShapeLayer(id) != null ->
                    "${activity.getString(R.string.ed_tool_shape)}: ${snap.findShapeLayer(id)?.let { it.customName ?: activity.getString(it.type.labelRes) }}"
                snap.findStickerLayer(id) != null -> {
                    val s = snap.findStickerLayer(id)
                    val title = s?.customName?.takeIf { it.isNotBlank() }
                        ?: s?.labelRes?.takeIf { it != 0 }?.let { activity.getString(it) }
                        ?: "Sticker"
                    "${activity.getString(R.string.ed_tool_stickers)}: $title"
                }
                snap.findImageOverlay(id) != null ->
                    snap.findImageOverlay(id)?.customName ?: "Image Layer"
                snap.findMergedLayer(id) != null ->
                    snap.findMergedLayer(id)?.customName ?: "Merged Layer"
                else -> null
            }
            if (label != null) {
                candidates.add(id to label)
            }
        }

        if (candidates.isEmpty()) {
            Snackbar.make(binding.root, R.string.fx_no_selection_hint, Snackbar.LENGTH_SHORT).show()
            return
        }

        val labels = candidates.map { it.second }.toTypedArray()
        val checked = candidates.indexOfFirst { it.first == state.fxTargetLayerId }.coerceAtLeast(0)

        MaterialAlertDialogBuilder(activity)
            .setTitle(R.string.layers_title)
            .setSingleChoiceItems(labels, checked) { dialog, which ->
                val chosenId = candidates[which].first
                viewModel.selectEffectTargetLayer(chosenId)
                dialog.dismiss()
            }
            .setNegativeButton(R.string.action_cancel, null)
            .show()
    }

    private fun showEffectPreviewDialog(type: VisualEffectType) {
        val dlgBinding = DialogEffectPreviewBinding.inflate(LayoutInflater.from(activity))
        dlgBinding.tvPreviewFxName.setText(type.labelRes)
        dlgBinding.tvPreviewFxCategory.setText(type.category.labelRes)
        dlgBinding.tvPreviewFxDesc.setText(type.descriptionRes)

        fun syncFavBtn() {
            val isFav = type in EffectHistoryManager.getFavoriteTypes(activity)
            dlgBinding.btnPreviewFxFavorite.setText(
                if (isFav) R.string.sticker_preview_favorited else R.string.sticker_preview_favorite
            )
            stylePill(dlgBinding.btnPreviewFxFavorite, isFav)
        }
        syncFavBtn()

        var previewBmp: Bitmap? = null
        val dialog = MaterialAlertDialogBuilder(activity)
            .setView(dlgBinding.root)
            .create()

        dialog.setOnDismissListener {
            previewDialogJob?.cancel()
            previewDialogJob = null
            dlgBinding.ivPreviewFxImage.setImageDrawable(null)
            previewBmp?.let { if (!it.isRecycled) it.recycle() }
            previewBmp = null
        }

        previewDialogJob?.cancel()
        previewDialogJob = activity.lifecycleScope.launch {
            val rendered = withContext(Dispatchers.Default) {
                val targetBmp = viewModel.renderTargetLayerPreviewBitmap(activity, maxSide = 380)
                val base = if (targetBmp != null && !targetBmp.isRecycled && !EffectRenderer.isBlankOrUniform(targetBmp)) {
                    targetBmp
                } else {
                    if (targetBmp != null && !targetBmp.isRecycled) targetBmp.recycle()
                    val fallbackSrc = viewModel.uiState.value.originalPreviewBitmap
                    if (fallbackSrc != null && !fallbackSrc.isRecycled && !EffectRenderer.isBlankOrUniform(fallbackSrc)) {
                        val scale = min(1f, 380f / max(fallbackSrc.width, fallbackSrc.height).toFloat())
                        val sw = (fallbackSrc.width * scale).roundToInt().coerceAtLeast(48)
                        val sh = (fallbackSrc.height * scale).roundToInt().coerceAtLeast(48)
                        Bitmap.createScaledBitmap(fallbackSrc, sw, sh, true)
                    } else {
                        EffectRenderer.createSamplePreviewBitmap(240, 240)
                    }
                }
                val fx = EffectRenderer.applySingleEffect(
                    source = base,
                    node = AppliedEffectNode(id = "dlg_${type.name}", type = type),
                    preserveSourceAlpha = false
                )
                if (base !== fx && !base.isRecycled) base.recycle()
                fx
            }
            if (dialog.isShowing && !rendered.isRecycled) {
                previewBmp = rendered
                dlgBinding.ivPreviewFxImage.setImageBitmap(rendered)
            } else if (!rendered.isRecycled) {
                rendered.recycle()
            }
        }

        dlgBinding.btnPreviewFxFavorite.setOnClickListener {
            viewModel.toggleEffectFavorite(activity, type)
            syncFavBtn()
        }
        dlgBinding.btnPreviewFxAdd.setOnClickListener {
            dialog.dismiss()
            handleAddEffect(type)
        }

        dialog.show()
    }

    private fun createPill(label: String, dp: Float): TextView {
        return TextView(activity).apply {
            text = label
            gravity = Gravity.CENTER
            textSize = 11f
            maxLines = 1
            setPadding((11 * dp).toInt(), (5 * dp).toInt(), (11 * dp).toInt(), (5 * dp).toInt())
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                (30 * dp).toInt()
            ).apply {
                marginEnd = (6 * dp).toInt()
            }
            setBackgroundResource(R.drawable.bg_pill_dark)
            setTextColor(ContextCompat.getColor(activity, R.color.text_secondary))
        }
    }

    private fun stylePill(view: TextView, active: Boolean) {
        view.setBackgroundResource(if (active) R.drawable.bg_pill_coral else R.drawable.bg_pill_dark)
        view.setTextColor(
            ContextCompat.getColor(
                activity,
                if (active) R.color.text_primary else R.color.text_secondary
            )
        )
    }

    private data class ParamSpec(@StringRes val labelRes: Int, val min: Float, val max: Float)

    private fun paramSpec(kind: EffectParamKind): ParamSpec = when (kind) {
        EffectParamKind.INTENSITY -> ParamSpec(R.string.fx_param_intensity, 0f, 100f)
        EffectParamKind.OPACITY -> ParamSpec(R.string.fx_param_opacity, 0f, 100f)
        EffectParamKind.RADIUS -> ParamSpec(R.string.fx_param_radius, 0f, 100f)
        EffectParamKind.DISTANCE -> ParamSpec(R.string.fx_param_distance, 0f, 100f)
        EffectParamKind.ANGLE -> ParamSpec(R.string.fx_param_angle, -180f, 180f)
        EffectParamKind.STRENGTH -> ParamSpec(R.string.fx_param_strength, 0f, 100f)
        EffectParamKind.FEATHER -> ParamSpec(R.string.fx_param_feather, 0f, 100f)
        EffectParamKind.THRESHOLD -> ParamSpec(R.string.fx_param_threshold, 0f, 100f)
        EffectParamKind.MASK_REFINEMENT -> ParamSpec(R.string.fx_param_mask_refinement, 0f, 100f)
        EffectParamKind.CENTER_X -> ParamSpec(R.string.fx_param_center_x, 0f, 100f)
        EffectParamKind.CENTER_Y -> ParamSpec(R.string.fx_param_center_y, 0f, 100f)
        EffectParamKind.SIZE -> ParamSpec(R.string.fx_param_size, 0f, 100f)
        EffectParamKind.BLUR -> ParamSpec(R.string.fx_param_blur, 0f, 100f)
        EffectParamKind.TEMPERATURE -> ParamSpec(R.string.fx_param_temperature, -100f, 100f)
        EffectParamKind.TINT -> ParamSpec(R.string.fx_param_tint, -100f, 100f)
        EffectParamKind.EXPOSURE -> ParamSpec(R.string.fx_param_exposure, -100f, 100f)
        EffectParamKind.CONTRAST -> ParamSpec(R.string.fx_param_contrast, -100f, 100f)
        EffectParamKind.HIGHLIGHTS -> ParamSpec(R.string.fx_param_highlights, -100f, 100f)
        EffectParamKind.SHADOWS -> ParamSpec(R.string.fx_param_shadows, -100f, 100f)
        EffectParamKind.SATURATION -> ParamSpec(R.string.fx_param_saturation, -100f, 100f)
        EffectParamKind.VIBRANCE -> ParamSpec(R.string.fx_param_vibrance, -100f, 100f)
        EffectParamKind.ROUNDNESS -> ParamSpec(R.string.fx_param_roundness, 0f, 100f)
        EffectParamKind.RED_OFFSET -> ParamSpec(R.string.fx_param_red_offset, -50f, 50f)
        EffectParamKind.GREEN_OFFSET -> ParamSpec(R.string.fx_param_green_offset, -50f, 50f)
        EffectParamKind.BLUE_OFFSET -> ParamSpec(R.string.fx_param_blue_offset, -50f, 50f)
        EffectParamKind.FADE -> ParamSpec(R.string.fx_param_fade, 0f, 100f)
        EffectParamKind.COLOR -> ParamSpec(R.string.fx_param_color, 0f, 100f)
        EffectParamKind.BLEND_MODE -> ParamSpec(R.string.fx_blend_mode_title, 0f, 100f)
    }

    private fun readParamValue(p: EffectParams, kind: EffectParamKind): Float = when (kind) {
        EffectParamKind.INTENSITY -> p.intensity
        EffectParamKind.OPACITY -> p.opacity
        EffectParamKind.RADIUS -> p.radius
        EffectParamKind.DISTANCE -> p.distance
        EffectParamKind.ANGLE -> p.angle
        EffectParamKind.STRENGTH -> p.strength
        EffectParamKind.FEATHER -> p.feather
        EffectParamKind.THRESHOLD -> p.threshold
        EffectParamKind.MASK_REFINEMENT -> p.maskRefinement
        EffectParamKind.CENTER_X -> p.centerX * 100f
        EffectParamKind.CENTER_Y -> p.centerY * 100f
        EffectParamKind.SIZE -> p.size
        EffectParamKind.BLUR -> p.blur
        EffectParamKind.TEMPERATURE -> p.temperature
        EffectParamKind.TINT -> p.tint
        EffectParamKind.EXPOSURE -> p.exposure
        EffectParamKind.CONTRAST -> p.contrast
        EffectParamKind.HIGHLIGHTS -> p.highlights
        EffectParamKind.SHADOWS -> p.shadows
        EffectParamKind.SATURATION -> p.saturation
        EffectParamKind.VIBRANCE -> p.vibrance
        EffectParamKind.ROUNDNESS -> p.roundness
        EffectParamKind.RED_OFFSET -> p.redOffset
        EffectParamKind.GREEN_OFFSET -> p.greenOffset
        EffectParamKind.BLUE_OFFSET -> p.blueOffset
        EffectParamKind.FADE -> p.fade
        else -> 0f
    }

    private fun writeParamValue(p: EffectParams, kind: EffectParamKind, value: Float): EffectParams = when (kind) {
        EffectParamKind.INTENSITY -> p.copy(intensity = value)
        EffectParamKind.OPACITY -> p.copy(opacity = value)
        EffectParamKind.RADIUS -> p.copy(radius = value)
        EffectParamKind.DISTANCE -> p.copy(distance = value)
        EffectParamKind.ANGLE -> p.copy(angle = value)
        EffectParamKind.STRENGTH -> p.copy(strength = value)
        EffectParamKind.FEATHER -> p.copy(feather = value)
        EffectParamKind.THRESHOLD -> p.copy(threshold = value)
        EffectParamKind.MASK_REFINEMENT -> p.copy(maskRefinement = value)
        EffectParamKind.CENTER_X -> p.copy(centerX = (value / 100f).coerceIn(0f, 1f))
        EffectParamKind.CENTER_Y -> p.copy(centerY = (value / 100f).coerceIn(0f, 1f))
        EffectParamKind.SIZE -> p.copy(size = value)
        EffectParamKind.BLUR -> p.copy(blur = value)
        EffectParamKind.TEMPERATURE -> p.copy(temperature = value)
        EffectParamKind.TINT -> p.copy(tint = value)
        EffectParamKind.EXPOSURE -> p.copy(exposure = value)
        EffectParamKind.CONTRAST -> p.copy(contrast = value)
        EffectParamKind.HIGHLIGHTS -> p.copy(highlights = value)
        EffectParamKind.SHADOWS -> p.copy(shadows = value)
        EffectParamKind.SATURATION -> p.copy(saturation = value)
        EffectParamKind.VIBRANCE -> p.copy(vibrance = value)
        EffectParamKind.ROUNDNESS -> p.copy(roundness = value)
        EffectParamKind.RED_OFFSET -> p.copy(redOffset = value)
        EffectParamKind.GREEN_OFFSET -> p.copy(greenOffset = value)
        EffectParamKind.BLUE_OFFSET -> p.copy(blueOffset = value)
        EffectParamKind.FADE -> p.copy(fade = value)
        else -> p
    }

    private fun formatParamValue(kind: EffectParamKind, value: Float): String = when (kind) {
        EffectParamKind.ANGLE -> "${value.roundToInt()}°"
        EffectParamKind.OPACITY, EffectParamKind.CENTER_X, EffectParamKind.CENTER_Y -> "${value.roundToInt()}%"
        else -> value.roundToInt().toString()
    }
}
