package com.example.ui.editor.panels

import android.graphics.Color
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
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.LinearLayoutManager
import com.example.R
import com.example.data.StickerLibraryRepository
import com.example.databinding.DialogPackPreviewBinding
import com.example.databinding.DialogStickerPreviewBinding
import com.example.databinding.PanelStickersBinding
import android.view.inputmethod.EditorInfo
import com.example.engine.FrameOverlayRenderer
import com.example.engine.LayerZOrderAction
import com.example.engine.ObjectAlignmentAction
import com.example.engine.StickerAssetDecoder
import com.example.model.ContextualToolActionId
import com.example.model.FrameCategory
import com.example.model.LayerBlendMode
import com.example.model.OutlinePlacement
import com.example.model.ShapeEmbossMode
import com.example.model.StickerFilterTab
import com.example.model.StickerLibraryAsset
import com.example.model.StickerOverlayLayer
import com.example.model.StickerPack
import com.example.model.StickerSourceType
import com.example.model.TextShadowMode
import com.example.ui.editor.ColorPickerDialogHelper
import com.example.ui.editor.EditorUiState
import com.example.ui.editor.EditorViewModel
import com.example.ui.editor.setSnappedValue
import com.example.ui.editor.adapters.FramePresetAdapter
import com.example.ui.editor.adapters.FramePresetUiItem
import com.example.ui.editor.adapters.StickerAdapter
import com.example.ui.editor.adapters.StickerGridEntry
import com.example.ui.editor.adapters.StickerPackAdapter
import com.example.ui.editor.adapters.StickerPackUiItem
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.snackbar.Snackbar
import com.google.android.material.textfield.TextInputEditText
import kotlin.math.roundToInt

class StickerStudioPanelController(
    private val activity: AppCompatActivity,
    private val binding: PanelStickersBinding,
    private val viewModel: EditorViewModel,
    private val onRequestImportSticker: () -> Unit,
    private val onRequestImportPack: () -> Unit = {},
    private val onRequestExportPack: (StickerPack) -> Unit = {}
) {

    enum class StudioTab(val labelRes: Int) {
        LIBRARY(R.string.sticker_tab_library),
        FRAMES(R.string.sticker_tab_frames),
        PACKS(R.string.sticker_tab_packs),
        EFFECTS(R.string.sticker_tab_effects),
        TRANSFORM(R.string.sticker_tab_transform)
    }

    enum class EffectSubTab(val labelRes: Int) {
        COLOR(R.string.sticker_eff_color),
        OUTLINE(R.string.sticker_eff_outline),
        SHADOW(R.string.sticker_eff_shadow),
        GLOW(R.string.sticker_eff_glow),
        BLUR(R.string.sticker_eff_blur),
        EMBOSS(R.string.sticker_eff_emboss),
        EXTRUDE_3D(R.string.sticker_eff_3d)
    }

    private var activeTab = StudioTab.LIBRARY
    private var activeFilterTab = StickerFilterTab.ALL
    private var activeEffectSubTab = EffectSubTab.OUTLINE
    private var selectedStudioCollectionId: String? = null
    private var selectedCategoryId: String? = null
    private var selectedPackIdForFilter: String? = null
    private var selectedFrameCategory: FrameCategory? = null
    private var searchQuery: String = ""
    private var isExpanded = false
    private var isReplaceMode = false
    private var suppressCallbacks = false

    private val studioTabViews = mutableMapOf<StudioTab, TextView>()
    private val filterTabViews = mutableMapOf<StickerFilterTab, TextView>()
    private val studioCollectionViews = mutableMapOf<String, TextView>()
    private val categoryViews = mutableMapOf<String, TextView>()
    private val frameCategoryViews = mutableMapOf<String, TextView>()
    private val effectSubTabViews = mutableMapOf<EffectSubTab, TextView>()
    private val embossModeViews = mutableMapOf<ShapeEmbossMode, TextView>()
    private val blendModeViews = mutableMapOf<LayerBlendMode, TextView>()

    private lateinit var stickerAdapter: StickerAdapter
    private lateinit var framePresetAdapter: FramePresetAdapter
    private lateinit var packAdapter: StickerPackAdapter

    fun setup() {
        StickerLibraryRepository.ensureLoaded(activity)
        buildStudioTabs()
        buildFilterTabs()
        buildStudioCollectionsStrip()
        buildCategoryStrip()
        buildFrameCategoryStrip()
        buildSuggestionChips()
        buildBlendModeChips()
        buildEffectSubTabs()
        buildEmbossModes()
        setupLists()
        setupListeners()
        switchTab(StudioTab.LIBRARY)
        switchEffectSubTab(EffectSubTab.OUTLINE)
        refreshCatalogViews()
        refreshRecentSearches()
        refreshFramesList(viewModel.uiState.value.selectedStickerLayer())
    }

    fun setImportingLoading(loading: Boolean) {
        binding.layoutStickerLoading.visibility = if (loading) View.VISIBLE else View.GONE
        binding.btnStickerImport.isEnabled = !loading
        binding.btnStickerImport.alpha = if (loading) 0.55f else 1f
    }

    fun refreshAfterExternalChange() {
        refreshCatalogViews()
        refreshPacksList()
        refreshRecentSearches()
    }

    fun render(state: EditorUiState) {
        val sel = state.selectedStickerLayer()
        val hasSelection = sel != null
        if (!hasSelection && isReplaceMode) {
            isReplaceMode = false
        }
        binding.tvStickerReplaceBanner.visibility =
            if (isReplaceMode && hasSelection) View.VISIBLE else View.GONE

        val needsSelection = activeTab == StudioTab.EFFECTS || activeTab == StudioTab.TRANSFORM
        binding.tvStickerNoSelectionHint.visibility =
            if (needsSelection && !hasSelection) View.VISIBLE else View.GONE

        if (activeTab == StudioTab.EFFECTS) {
            binding.sectionStickerEffects.visibility = if (hasSelection) View.VISIBLE else View.GONE
        }
        if (activeTab == StudioTab.TRANSFORM) {
            binding.sectionStickerTransform.visibility = if (hasSelection) View.VISIBLE else View.GONE
        }

        if (sel != null) {
            suppressCallbacks = true
            try {
                renderSelectedEffects(state, sel)
                renderSelectedTransform(state, sel)
                renderSelectedFrameControls(sel)
            } finally {
                suppressCallbacks = false
            }
        } else {
            binding.layoutSelectedFrameControls.visibility = View.GONE
        }
        refreshFramesList(sel)
        refreshCatalogViews()
    }

    private fun buildStudioTabs() {
        val dp = activity.resources.displayMetrics.density
        binding.layoutStickerStudioTabs.removeAllViews()
        StudioTab.entries.forEach { tab ->
            val tv = createPill(activity.getString(tab.labelRes), dp, fillWidth = true)
            tv.setOnClickListener { switchTab(tab) }
            studioTabViews[tab] = tv
            binding.layoutStickerStudioTabs.addView(tv)
        }
    }

    private fun buildFilterTabs() {
        val dp = activity.resources.displayMetrics.density
        binding.layoutStickerFilterTabs.removeAllViews()
        val entries = listOf(
            StickerFilterTab.ALL to R.string.sticker_filter_all,
            StickerFilterTab.POPULAR to R.string.sticker_filter_popular,
            StickerFilterTab.RECENTLY_ADDED to R.string.sticker_filter_recently_added,
            StickerFilterTab.RECENT to R.string.sticker_filter_recent,
            StickerFilterTab.FAVORITES to R.string.sticker_filter_favorites,
            StickerFilterTab.MY_STICKERS to R.string.sticker_filter_my,
            StickerFilterTab.IMPORTED to R.string.sticker_filter_imported,
            StickerFilterTab.PACKS to R.string.sticker_filter_packs
        )
        entries.forEach { (tab, labelRes) ->
            val tv = createPill(activity.getString(labelRes), dp)
            tv.setOnClickListener {
                activeFilterTab = tab
                if (tab != StickerFilterTab.PACKS) selectedPackIdForFilter = null
                refreshCatalogViews()
            }
            filterTabViews[tab] = tv
            binding.layoutStickerFilterTabs.addView(tv)
        }
    }

    private fun buildStudioCollectionsStrip() {
        val dp = activity.resources.displayMetrics.density
        binding.layoutStudioCategories.removeAllViews()
        studioCollectionViews.clear()

        val allPill = createPill(activity.getString(R.string.sticker_studio_cats_label), dp)
        allPill.setOnClickListener {
            selectedStudioCollectionId = null
            refreshCatalogViews()
        }
        studioCollectionViews[KEY_ALL_STUDIO] = allPill
        binding.layoutStudioCategories.addView(allPill)

        StickerLibraryRepository.getStudioCategories(activity).forEach { col ->
            val tv = createPill(col.name, dp)
            tv.setOnClickListener {
                selectedStudioCollectionId = col.id
                selectedCategoryId = null
                refreshCatalogViews()
            }
            studioCollectionViews[col.id] = tv
            binding.layoutStudioCategories.addView(tv)
        }
    }

    private fun buildCategoryStrip() {
        val dp = activity.resources.displayMetrics.density
        binding.layoutStickerCategories.removeAllViews()
        categoryViews.clear()

        val allPill = createPill(activity.getString(R.string.sticker_cat_all), dp)
        allPill.setOnClickListener {
            selectedCategoryId = null
            selectedStudioCollectionId = null
            refreshCatalogViews()
        }
        categoryViews[KEY_ALL_CAT] = allPill
        binding.layoutStickerCategories.addView(allPill)

        StickerLibraryRepository.getCategories(activity).forEach { cat ->
            val tv = createPill(cat.name, dp)
            tv.setOnClickListener {
                selectedCategoryId = cat.id
                selectedStudioCollectionId = null
                refreshCatalogViews()
            }
            categoryViews[cat.id] = tv
            binding.layoutStickerCategories.addView(tv)
        }
    }

    private fun buildFrameCategoryStrip() {
        val dp = activity.resources.displayMetrics.density
        binding.layoutFrameCategories.removeAllViews()
        frameCategoryViews.clear()

        val allPill = createPill(activity.getString(R.string.frames_cat_all), dp)
        allPill.setOnClickListener {
            selectedFrameCategory = null
            refreshFramesList(viewModel.uiState.value.selectedStickerLayer())
        }
        frameCategoryViews[KEY_ALL_FRAMES] = allPill
        binding.layoutFrameCategories.addView(allPill)

        FrameCategory.entries.forEach { cat ->
            val tv = createPill(activity.getString(cat.labelRes), dp)
            tv.setOnClickListener {
                selectedFrameCategory = cat
                refreshFramesList(viewModel.uiState.value.selectedStickerLayer())
            }
            frameCategoryViews[cat.name] = tv
            binding.layoutFrameCategories.addView(tv)
        }
    }

    private fun buildSuggestionChips() {
        val dp = activity.resources.displayMetrics.density
        binding.layoutStickerSuggestions.removeAllViews()
        StickerLibraryRepository.getSearchSuggestions(activity).forEach { term ->
            val tv = createPill(term, dp)
            tv.setOnClickListener {
                binding.etStickerSearch.setText(term)
                binding.etStickerSearch.setSelection(term.length)
                StickerLibraryRepository.recordSearchQuery(activity, term)
                refreshRecentSearches()
            }
            binding.layoutStickerSuggestions.addView(tv)
        }
    }

    private fun buildBlendModeChips() {
        val dp = activity.resources.displayMetrics.density
        binding.layoutStickerBlendModes.removeAllViews()
        blendModeViews.clear()
        LayerBlendMode.entries.forEach { mode ->
            val tv = createPill(activity.getString(mode.labelRes), dp)
            tv.setOnClickListener {
                viewModel.setSelectedStickerBlendMode(mode)
            }
            blendModeViews[mode] = tv
            binding.layoutStickerBlendModes.addView(tv)
        }
    }

    private fun buildEffectSubTabs() {
        val dp = activity.resources.displayMetrics.density
        binding.layoutStickerEffectTabs.removeAllViews()
        EffectSubTab.entries.forEach { sub ->
            val tv = createPill(activity.getString(sub.labelRes), dp)
            tv.setOnClickListener { switchEffectSubTab(sub) }
            effectSubTabViews[sub] = tv
            binding.layoutStickerEffectTabs.addView(tv)
        }
    }

    private fun buildEmbossModes() {
        val dp = activity.resources.displayMetrics.density
        binding.layoutStickerEmbossModes.removeAllViews()
        ShapeEmbossMode.entries.forEach { mode ->
            val tv = createPill(activity.getString(mode.labelRes), dp)
            tv.setOnClickListener {
                viewModel.updateSelectedStickerEmboss { it.copy(mode = mode) }
            }
            embossModeViews[mode] = tv
            binding.layoutStickerEmbossModes.addView(tv)
        }
    }

    private fun setupLists() {
        stickerAdapter = StickerAdapter(
            onStickerClick = { asset ->
                applyOrReplaceSticker(asset)
            },
            onStickerPreview = { asset ->
                showStickerPreviewDialog(asset)
            },
            onFavoriteToggle = { asset ->
                val added = StickerLibraryRepository.toggleFavorite(activity, asset.id)
                refreshCatalogViews()
                Snackbar.make(
                    binding.root,
                    if (added) "${asset.name}: ${activity.getString(R.string.sticker_preview_favorited)}"
                    else "${asset.name}: removed from Favorites",
                    Snackbar.LENGTH_SHORT
                ).show()
            }
        )
        binding.rvStickers.layoutManager = GridLayoutManager(activity, 4)
        binding.rvStickers.adapter = stickerAdapter

        framePresetAdapter = FramePresetAdapter { preset ->
            viewModel.addFramePresetLayer(preset)
        }
        binding.rvFramePresets.layoutManager = GridLayoutManager(activity, 3)
        binding.rvFramePresets.adapter = framePresetAdapter

        packAdapter = StickerPackAdapter(
            onPackClick = { pack -> showPackPreviewDialog(pack) },
            onPackMenuClick = { pack -> showPackActionsMenu(pack) }
        )
        binding.rvStickerPacks.layoutManager = LinearLayoutManager(activity)
        binding.rvStickerPacks.adapter = packAdapter
    }

    private fun setupListeners() {
        binding.btnStickerImport.setOnClickListener { onRequestImportSticker() }
        binding.btnStickersCancel.setOnClickListener {
            isReplaceMode = false
            viewModel.closeActiveToolPanel(commit = false)
        }
        binding.btnStickersApply.setOnClickListener {
            isReplaceMode = false
            viewModel.closeActiveToolPanel(commit = true)
        }

        binding.btnStickerExpand.setOnClickListener {
            isExpanded = !isExpanded
            val dp = activity.resources.displayMetrics.density
            val targetH = ((if (isExpanded) 290f else 176f) * dp).roundToInt()
            binding.rvStickers.layoutParams = binding.rvStickers.layoutParams.apply { height = targetH }
            binding.rvStickerPacks.layoutParams = binding.rvStickerPacks.layoutParams.apply { height = targetH }
            binding.btnStickerExpand.setText(if (isExpanded) R.string.sticker_collapse else R.string.sticker_expand)
            stylePill(binding.btnStickerExpand, isExpanded)
        }

        binding.etStickerSearch.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                searchQuery = s?.toString().orEmpty()
                binding.btnStickerSearchClear.visibility =
                    if (searchQuery.isNotEmpty()) View.VISIBLE else View.GONE
                refreshCatalogViews()
            }
            override fun afterTextChanged(s: Editable?) = Unit
        })
        binding.etStickerSearch.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH && searchQuery.trim().isNotEmpty()) {
                StickerLibraryRepository.recordSearchQuery(activity, searchQuery)
                refreshRecentSearches()
            }
            false
        }
        binding.btnStickerSearchClear.setOnClickListener {
            binding.etStickerSearch.setText("")
        }
        binding.btnClearRecentSearches.setOnClickListener {
            StickerLibraryRepository.clearRecentSearches(activity)
            refreshRecentSearches()
        }

        binding.btnStickerCreatePack.setOnClickListener { showCreatePackDialog() }
        binding.btnStickerImportPack.setOnClickListener { onRequestImportPack() }

        // Frames & Borders controls
        binding.btnFramePrimaryColor.setOnClickListener {
            val cur = viewModel.uiState.value.selectedStickerLayer()?.frameStyle?.primaryColor ?: Color.WHITE
            ColorPickerDialogHelper.show(activity, cur, R.string.frame_primary_color) { chosen ->
                viewModel.updateSelectedFrameStyle { it.copy(primaryColor = chosen) }
            }
        }
        binding.btnFrameSecondaryColor.setOnClickListener {
            val cur = viewModel.uiState.value.selectedStickerLayer()?.frameStyle?.secondaryColor ?: 0xFFFF525A.toInt()
            ColorPickerDialogHelper.show(activity, cur, R.string.frame_secondary_color) { chosen ->
                viewModel.updateSelectedFrameStyle { it.copy(secondaryColor = chosen) }
            }
        }
        binding.sliderFrameThickness.addOnChangeListener { _, v, fromUser ->
            if (fromUser && !suppressCallbacks) {
                viewModel.updateSelectedFrameStyle { it.copy(thicknessPx = v) }
            }
        }
        binding.sliderFrameCorner.addOnChangeListener { _, v, fromUser ->
            if (fromUser && !suppressCallbacks) {
                viewModel.updateSelectedFrameStyle { it.copy(cornerRadiusDp = v) }
            }
        }
        binding.sliderFrameOpacity.addOnChangeListener { _, v, fromUser ->
            if (fromUser && !suppressCallbacks) {
                viewModel.updateSelectedStickerOpacity(v)
            }
        }

        // Opacity & Effects listeners
        binding.sliderStickerOpacity.addOnChangeListener { _, v, fromUser ->
            if (fromUser && !suppressCallbacks) {
                viewModel.updateSelectedStickerOpacity(v)
            }
        }
        binding.btnStickerShadowToggle.setOnClickListener {
            viewModel.updateSelectedStickerShadow { it.copy(enabled = !it.enabled) }
        }
        binding.btnStickerShadowColor.setOnClickListener {
            val cur = viewModel.uiState.value.selectedStickerLayer()?.shadow?.colorInt ?: Color.BLACK
            ColorPickerDialogHelper.show(activity, cur, R.string.shadow_color) { chosen ->
                viewModel.updateSelectedStickerShadow { it.copy(enabled = true, colorInt = chosen) }
            }
        }
        binding.btnStickerShadowSoft.setOnClickListener {
            viewModel.setSelectedStickerShadowMode(TextShadowMode.SOFT_OUTER)
        }
        binding.btnStickerShadowHard.setOnClickListener {
            viewModel.setSelectedStickerShadowMode(TextShadowMode.HARD_OUTER)
        }
        binding.btnStickerShadowInner.setOnClickListener {
            viewModel.setSelectedStickerShadowMode(TextShadowMode.INNER)
        }
        binding.sliderStickerShadowBlur.addOnChangeListener { _, v, fromUser ->
            if (fromUser && !suppressCallbacks) {
                viewModel.updateSelectedStickerShadow { it.copy(enabled = true, blurRadius = v) }
            }
        }
        binding.sliderStickerShadowDist.addOnChangeListener { _, v, fromUser ->
            if (fromUser && !suppressCallbacks) {
                viewModel.updateSelectedStickerShadow { it.copy(enabled = true, distance = v) }
            }
        }
        binding.sliderStickerShadowOpacity.addOnChangeListener { _, v, fromUser ->
            if (fromUser && !suppressCallbacks) {
                viewModel.setSelectedStickerShadowOpacity(v / 100f)
            }
        }
        binding.sliderStickerShadowAngle.addOnChangeListener { _, v, fromUser ->
            if (fromUser && !suppressCallbacks) {
                viewModel.setSelectedStickerShadowAngle(v)
            }
        }

        binding.btnStickerOuterGlowToggle.setOnClickListener {
            viewModel.updateSelectedStickerGlow { it.copy(outerEnabled = !it.outerEnabled) }
        }
        binding.btnStickerOuterGlowColor.setOnClickListener {
            val cur = viewModel.uiState.value.selectedStickerLayer()?.glow?.outerColor ?: 0xFFFF525A.toInt()
            ColorPickerDialogHelper.show(activity, cur, R.string.shape_outer_color) { chosen ->
                viewModel.updateSelectedStickerGlow { it.copy(outerEnabled = true, outerColor = chosen) }
            }
        }
        binding.btnStickerInnerGlowToggle.setOnClickListener {
            viewModel.updateSelectedStickerGlow { it.copy(innerEnabled = !it.innerEnabled) }
        }
        binding.btnStickerDualGlowToggle.setOnClickListener {
            viewModel.toggleSelectedStickerDualGlow()
        }
        binding.btnStickerDualGlowColor.setOnClickListener {
            val cur = viewModel.uiState.value.selectedStickerLayer()?.glow?.secondaryOuterColor ?: 0xFF38BDF8.toInt()
            ColorPickerDialogHelper.show(activity, cur, R.string.sticker_glow_dual_color) { chosen ->
                viewModel.setSelectedStickerDualGlowColor(chosen)
            }
        }
        binding.sliderStickerGlowRadius.addOnChangeListener { _, v, fromUser ->
            if (fromUser && !suppressCallbacks) {
                viewModel.updateSelectedStickerGlow {
                    it.copy(outerEnabled = true, outerRadius = v, innerRadius = (v * 0.7f).coerceAtLeast(2f))
                }
            }
        }

        binding.btnStickerOutlineToggle.setOnClickListener {
            viewModel.updateSelectedStickerOutline { it.copy(enabled = !it.enabled) }
        }
        binding.btnStickerOutlineColor.setOnClickListener {
            val cur = viewModel.uiState.value.selectedStickerLayer()?.outline?.colorInt ?: Color.WHITE
            ColorPickerDialogHelper.show(activity, cur, R.string.sticker_outline_color) { chosen ->
                viewModel.updateSelectedStickerOutline { it.copy(enabled = true, colorInt = chosen) }
            }
        }
        binding.btnStickerOutlineOuter.setOnClickListener {
            viewModel.setSelectedStickerOutlinePlacement(OutlinePlacement.OUTER)
        }
        binding.btnStickerOutlineInner.setOnClickListener {
            viewModel.setSelectedStickerOutlinePlacement(OutlinePlacement.INNER)
        }
        binding.btnStickerOutlineBoth.setOnClickListener {
            viewModel.setSelectedStickerOutlinePlacement(OutlinePlacement.BOTH)
        }
        binding.btnStickerOutlineRounded.setOnClickListener {
            viewModel.toggleSelectedStickerOutlineRounded()
        }
        binding.btnStickerOutlineGradient.setOnClickListener {
            viewModel.toggleSelectedStickerOutlineGradient()
        }
        binding.btnStickerOutlineGradColor2.setOnClickListener {
            val cur = viewModel.uiState.value.selectedStickerLayer()?.outline?.gradient?.colors?.getOrNull(1)
                ?: 0xFF38BDF8.toInt()
            ColorPickerDialogHelper.show(activity, cur, R.string.sticker_outline_gradient_2) { chosen ->
                viewModel.setSelectedStickerOutlineGradientColor(1, chosen)
            }
        }
        binding.btnStickerOutlineAddLayer.setOnClickListener {
            val cur = viewModel.uiState.value.selectedStickerLayer()?.outline?.extraStrokes?.lastOrNull()?.colorInt
                ?: 0xFF38BDF8.toInt()
            ColorPickerDialogHelper.show(activity, cur, R.string.sticker_outline_add_layer) { chosen ->
                viewModel.addSelectedStickerOutlineExtraLayer(colorInt = chosen, width = 5f)
            }
        }
        binding.btnStickerOutlineClearLayers.setOnClickListener {
            viewModel.clearSelectedStickerOutlineExtraLayers()
        }
        binding.sliderStickerOutlineWidth.addOnChangeListener { _, v, fromUser ->
            if (fromUser && !suppressCallbacks) {
                viewModel.updateSelectedStickerOutline { it.copy(enabled = true, width = v) }
            }
        }

        // Color adjustment listeners
        binding.btnStickerColorTint.setOnClickListener {
            val cur = viewModel.uiState.value.selectedStickerLayer()?.colorAdjustment?.tintColor ?: 0xFFFF525A.toInt()
            ColorPickerDialogHelper.show(activity, cur, R.string.sticker_color_tint) { chosen ->
                viewModel.updateSelectedStickerColorAdjustment { adj ->
                    adj.copy(
                        tintColor = chosen,
                        tintIntensity = if (adj.tintIntensity < 0.1f) 0.5f else adj.tintIntensity
                    )
                }
            }
        }
        binding.btnStickerColorReset.setOnClickListener {
            viewModel.resetSelectedStickerColorAdjustment()
        }
        binding.sliderStickerTintIntensity.addOnChangeListener { _, v, fromUser ->
            if (fromUser && !suppressCallbacks) {
                viewModel.updateSelectedStickerColorAdjustment { it.copy(tintIntensity = (v / 100f).coerceIn(0f, 1f)) }
            }
        }
        binding.sliderStickerBrightness.addOnChangeListener { _, v, fromUser ->
            if (fromUser && !suppressCallbacks) {
                viewModel.updateSelectedStickerColorAdjustment { it.copy(brightness = v) }
            }
        }
        binding.sliderStickerContrast.addOnChangeListener { _, v, fromUser ->
            if (fromUser && !suppressCallbacks) {
                viewModel.updateSelectedStickerColorAdjustment { it.copy(contrast = v) }
            }
        }
        binding.sliderStickerSaturation.addOnChangeListener { _, v, fromUser ->
            if (fromUser && !suppressCallbacks) {
                viewModel.updateSelectedStickerColorAdjustment { it.copy(saturation = v) }
            }
        }

        binding.sliderStickerEmbossDepth.addOnChangeListener { _, v, fromUser ->
            if (fromUser && !suppressCallbacks) {
                viewModel.updateSelectedStickerEmboss {
                    val mode = if (it.mode == ShapeEmbossMode.NONE) ShapeEmbossMode.EMBOSS else it.mode
                    it.copy(mode = mode, depth = v)
                }
            }
        }

        binding.btnSticker3DToggle.setOnClickListener {
            viewModel.updateSelectedSticker3D { it.copy(enabled = !it.enabled) }
        }
        binding.btnSticker3DColor.setOnClickListener {
            val cur = viewModel.uiState.value.selectedStickerLayer()?.extrusion3d?.colorInt ?: 0xFF881122.toInt()
            ColorPickerDialogHelper.show(activity, cur, R.string.text3d_color) { chosen ->
                viewModel.updateSelectedSticker3D { it.copy(enabled = true, colorInt = chosen) }
            }
        }
        binding.sliderSticker3DDepth.addOnChangeListener { _, v, fromUser ->
            if (fromUser && !suppressCallbacks) {
                viewModel.updateSelectedSticker3D { it.copy(enabled = true, depth = v) }
            }
        }

        binding.btnStickerBlurReset.setOnClickListener {
            viewModel.updateSelectedStickerBlur(0f)
        }
        binding.sliderStickerBlur.addOnChangeListener { _, v, fromUser ->
            if (fromUser && !suppressCallbacks) {
                viewModel.updateSelectedStickerBlur(v)
            }
        }

        // Transform listeners
        binding.btnStickerFlipH.setOnClickListener { viewModel.toggleSelectedStickerFlipH() }
        binding.btnStickerFlipV.setOnClickListener { viewModel.toggleSelectedStickerFlipV() }
        binding.btnStickerLock.setOnClickListener { viewModel.toggleSelectedStickerLock() }
        binding.btnStickerCenter.setOnClickListener { viewModel.centerSelectedSticker() }
        binding.btnStickerNudgeLeft.setOnClickListener { viewModel.nudgeSelectedSticker(-0.015f, 0f) }
        binding.btnStickerNudgeUp.setOnClickListener { viewModel.nudgeSelectedSticker(0f, -0.015f) }
        binding.btnStickerNudgeDown.setOnClickListener { viewModel.nudgeSelectedSticker(0f, 0.015f) }
        binding.btnStickerNudgeRight.setOnClickListener { viewModel.nudgeSelectedSticker(0.015f, 0f) }
        binding.btnStickerAlignLeft.setOnClickListener { viewModel.alignSelectedSticker(ObjectAlignmentAction.ALIGN_LEFT) }
        binding.btnStickerAlignCenterH.setOnClickListener { viewModel.alignSelectedSticker(ObjectAlignmentAction.CENTER_HORIZONTAL) }
        binding.btnStickerAlignRight.setOnClickListener { viewModel.alignSelectedSticker(ObjectAlignmentAction.ALIGN_RIGHT) }
        binding.btnStickerAlignTop.setOnClickListener { viewModel.alignSelectedSticker(ObjectAlignmentAction.ALIGN_TOP) }
        binding.btnStickerAlignCenterV.setOnClickListener { viewModel.alignSelectedSticker(ObjectAlignmentAction.CENTER_VERTICAL) }
        binding.btnStickerAlignBottom.setOnClickListener { viewModel.alignSelectedSticker(ObjectAlignmentAction.ALIGN_BOTTOM) }
        binding.btnStickerBringFront.setOnClickListener { viewModel.moveSelectedStickerZOrder(LayerZOrderAction.BRING_TO_FRONT) }
        binding.btnStickerForward.setOnClickListener { viewModel.moveSelectedStickerZOrder(LayerZOrderAction.MOVE_FORWARD) }
        binding.btnStickerBackward.setOnClickListener { viewModel.moveSelectedStickerZOrder(LayerZOrderAction.MOVE_BACKWARD) }
        binding.btnStickerSendBack.setOnClickListener { viewModel.moveSelectedStickerZOrder(LayerZOrderAction.SEND_TO_BACK) }

        binding.sliderStickerSize.addOnChangeListener { _, value, fromUser ->
            if (fromUser && !suppressCallbacks) {
                viewModel.updateSelectedStickerScale(value)
            }
        }
        binding.sliderStickerRotate.addOnChangeListener { _, value, fromUser ->
            if (fromUser && !suppressCallbacks) {
                viewModel.updateSelectedStickerRotation(value)
            }
        }
    }

    private fun switchTab(tab: StudioTab) {
        activeTab = tab
        if (tab != StudioTab.LIBRARY && tab != StudioTab.PACKS) {
            isReplaceMode = false
        }
        binding.tvStickerReplaceBanner.visibility =
            if (isReplaceMode && viewModel.uiState.value.selectedStickerLayer() != null) View.VISIBLE else View.GONE
        studioTabViews.forEach { (t, tv) -> stylePill(tv, t == tab) }
        binding.sectionStickerLibrary.visibility = if (tab == StudioTab.LIBRARY) View.VISIBLE else View.GONE
        binding.sectionStickerFrames.visibility = if (tab == StudioTab.FRAMES) View.VISIBLE else View.GONE
        binding.sectionStickerPacks.visibility = if (tab == StudioTab.PACKS) View.VISIBLE else View.GONE
        val sel = viewModel.uiState.value.selectedStickerLayer()
        val hasSel = sel != null
        binding.sectionStickerEffects.visibility =
            if (tab == StudioTab.EFFECTS && hasSel) View.VISIBLE else View.GONE
        binding.sectionStickerTransform.visibility =
            if (tab == StudioTab.TRANSFORM && hasSel) View.VISIBLE else View.GONE
        binding.tvStickerNoSelectionHint.visibility =
            if ((tab == StudioTab.EFFECTS || tab == StudioTab.TRANSFORM) && !hasSel) View.VISIBLE else View.GONE
        binding.scrollStickerBody.scrollTo(0, 0)
        if (tab == StudioTab.PACKS) {
            refreshPacksList()
        } else if (tab == StudioTab.FRAMES) {
            refreshFramesList(sel)
        }
    }

    fun enterReplaceMode() {
        isReplaceMode = viewModel.uiState.value.selectedStickerLayer() != null
        switchTab(StudioTab.LIBRARY)
        binding.tvStickerReplaceBanner.visibility = if (isReplaceMode) View.VISIBLE else View.GONE
    }

    fun clearReplaceMode() {
        isReplaceMode = false
        binding.tvStickerReplaceBanner.visibility = View.GONE
    }

    fun consumeReplaceModeIfActive(): Boolean {
        val was = isReplaceMode && viewModel.uiState.value.selectedStickerLayer() != null
        if (was) {
            isReplaceMode = false
            binding.tvStickerReplaceBanner.visibility = View.GONE
        }
        return was
    }

    private fun applyOrReplaceSticker(asset: StickerLibraryAsset) {
        if (searchQuery.trim().isNotEmpty()) {
            StickerLibraryRepository.recordSearchQuery(activity, searchQuery)
            refreshRecentSearches()
        }
        if (consumeReplaceModeIfActive() && viewModel.replaceSelectedStickerAsset(activity, asset)) {
            Snackbar.make(binding.root, R.string.sticker_replaced_msg, Snackbar.LENGTH_SHORT).show()
        } else {
            viewModel.addStickerLibraryAsset(activity, asset)
        }
    }

    fun openForAction(actionId: ContextualToolActionId) {
        when (actionId) {
            ContextualToolActionId.STK_REPLACE -> enterReplaceMode()
            ContextualToolActionId.STK_OPACITY -> {
                clearReplaceMode()
                switchTab(StudioTab.EFFECTS)
            }
            ContextualToolActionId.STK_COLOR_ADJUST -> {
                clearReplaceMode()
                switchTab(StudioTab.EFFECTS)
                switchEffectSubTab(EffectSubTab.COLOR)
            }
            ContextualToolActionId.STK_SHADOW -> {
                clearReplaceMode()
                switchTab(StudioTab.EFFECTS)
                switchEffectSubTab(EffectSubTab.SHADOW)
            }
            ContextualToolActionId.STK_GLOW -> {
                clearReplaceMode()
                switchTab(StudioTab.EFFECTS)
                switchEffectSubTab(EffectSubTab.GLOW)
            }
            ContextualToolActionId.STK_STROKE -> {
                clearReplaceMode()
                switchTab(StudioTab.EFFECTS)
                switchEffectSubTab(EffectSubTab.OUTLINE)
            }
            ContextualToolActionId.STK_BLUR -> {
                clearReplaceMode()
                switchTab(StudioTab.EFFECTS)
                switchEffectSubTab(EffectSubTab.BLUR)
            }
            ContextualToolActionId.STK_3D -> {
                clearReplaceMode()
                switchTab(StudioTab.EFFECTS)
                switchEffectSubTab(EffectSubTab.EXTRUDE_3D)
            }
            ContextualToolActionId.STK_TRANSFORM,
            ContextualToolActionId.STK_RESIZE,
            ContextualToolActionId.STK_ROTATE,
            ContextualToolActionId.STK_FLIP -> {
                clearReplaceMode()
                switchTab(StudioTab.TRANSFORM)
            }
            else -> {
                clearReplaceMode()
                switchTab(StudioTab.LIBRARY)
            }
        }
    }

    private fun switchEffectSubTab(sub: EffectSubTab) {
        activeEffectSubTab = sub
        effectSubTabViews.forEach { (s, tv) -> stylePill(tv, s == sub) }
        binding.groupStickerEffColor.visibility = if (sub == EffectSubTab.COLOR) View.VISIBLE else View.GONE
        binding.groupStickerEffShadow.visibility = if (sub == EffectSubTab.SHADOW) View.VISIBLE else View.GONE
        binding.groupStickerEffGlow.visibility = if (sub == EffectSubTab.GLOW) View.VISIBLE else View.GONE
        binding.groupStickerEffOutline.visibility = if (sub == EffectSubTab.OUTLINE) View.VISIBLE else View.GONE
        binding.groupStickerEffBlur.visibility = if (sub == EffectSubTab.BLUR) View.VISIBLE else View.GONE
        binding.groupStickerEffEmboss.visibility = if (sub == EffectSubTab.EMBOSS) View.VISIBLE else View.GONE
        binding.groupStickerEff3D.visibility = if (sub == EffectSubTab.EXTRUDE_3D) View.VISIBLE else View.GONE
    }

    private fun refreshRecentSearches() {
        val recent = StickerLibraryRepository.getRecentSearches(activity)
        binding.layoutStickerRecentSearches.removeAllViews()
        binding.layoutStickerRecentSearchBar.visibility = if (recent.isEmpty()) View.GONE else View.VISIBLE
        if (recent.isEmpty()) return
        val dp = activity.resources.displayMetrics.density
        recent.forEach { term ->
            val tv = createPill(term, dp)
            tv.setOnClickListener {
                binding.etStickerSearch.setText(term)
                binding.etStickerSearch.setSelection(term.length)
            }
            binding.layoutStickerRecentSearches.addView(tv)
        }
    }

    private fun refreshFramesList(selectedLayer: StickerOverlayLayer?) {
        frameCategoryViews.forEach { (key, tv) ->
            val isSel = (key == KEY_ALL_FRAMES && selectedFrameCategory == null) ||
                (key == selectedFrameCategory?.name)
            stylePill(tv, isSel)
        }
        val activePresetId = selectedLayer?.frameStyle?.presetId
        val items = StickerLibraryRepository.getFramePresets(selectedFrameCategory).map { preset ->
            FramePresetUiItem(preset = preset, isSelected = preset.id == activePresetId)
        }
        framePresetAdapter.submitList(items)
    }

    private fun renderSelectedFrameControls(sel: StickerOverlayLayer) {
        val fs = sel.frameStyle
        if (fs == null) {
            binding.layoutSelectedFrameControls.visibility = View.GONE
            return
        }
        binding.layoutSelectedFrameControls.visibility = View.VISIBLE
        val thick = fs.thicknessPx.coerceIn(2f, 36f)
        binding.sliderFrameThickness.setSnappedValue(thick)
        binding.tvFrameThicknessVal.text = thick.roundToInt().toString()
        val corner = fs.cornerRadiusDp.coerceIn(0f, 60f)
        binding.sliderFrameCorner.setSnappedValue(corner)
        binding.tvFrameCornerVal.text = corner.roundToInt().toString()
        val opPct = (sel.opacity * 100f).roundToInt().coerceIn(10, 100)
        binding.sliderFrameOpacity.setSnappedValue(opPct.toFloat())
        binding.tvFrameOpacityVal.text = activity.getString(R.string.percent_format, opPct)
    }

    private fun refreshCatalogViews() {
        filterTabViews.forEach { (tab, tv) -> stylePill(tv, tab == activeFilterTab) }
        studioCollectionViews.forEach { (key, tv) ->
            val selected = (key == KEY_ALL_STUDIO && selectedStudioCollectionId == null) ||
                (key == selectedStudioCollectionId)
            stylePill(tv, selected)
        }
        categoryViews.forEach { (key, tv) ->
            val selected = (key == KEY_ALL_CAT && selectedCategoryId == null && selectedStudioCollectionId == null) ||
                (key == selectedCategoryId && selectedStudioCollectionId == null)
            stylePill(tv, selected)
        }

        val list = StickerLibraryRepository.searchStickers(
            context = activity,
            query = searchQuery,
            categoryId = selectedCategoryId,
            tab = activeFilterTab,
            selectedPackId = selectedPackIdForFilter,
            studioCollectionId = selectedStudioCollectionId
        )
        val entries = list.map { asset ->
            StickerGridEntry(
                asset = asset,
                isFavorite = StickerLibraryRepository.isFavorite(activity, asset.id)
            )
        }
        stickerAdapter.submitList(entries)
        val isEmpty = entries.isEmpty()
        binding.rvStickers.visibility = if (isEmpty) View.GONE else View.VISIBLE
        binding.stickerEmptyState.visibility = if (isEmpty) View.VISIBLE else View.GONE
    }

    private fun refreshPacksList() {
        val packs = StickerLibraryRepository.getPacks(activity)
        val items = packs.map { pack ->
            val cover = pack.stickerIds.firstOrNull()?.let {
                StickerLibraryRepository.findStickerById(activity, it)
            }
            StickerPackUiItem(pack = pack, coverAsset = cover)
        }
        packAdapter.submitPacks(items)
        binding.rvStickerPacks.visibility = if (items.isEmpty()) View.GONE else View.VISIBLE
        binding.tvStickerPacksEmpty.visibility = if (items.isEmpty()) View.VISIBLE else View.GONE
    }

    private fun renderSelectedEffects(state: EditorUiState, sel: StickerOverlayLayer) {
        val opPct = (sel.opacity * 100f).roundToInt().coerceIn(5, 100)
        binding.sliderStickerOpacity.setSnappedValue(opPct.toFloat())
        binding.tvStickerOpacityValue.text = activity.getString(R.string.percent_format, opPct)

        val activeBlend = state.workingSnapshot.getLayerBlendMode(sel.id)
        blendModeViews.forEach { (mode, tv) -> stylePill(tv, mode == activeBlend) }

        // Color adjustment
        val adj = sel.colorAdjustment
        val tintPct = (adj.tintIntensity * 100f).roundToInt().coerceIn(0, 100)
        binding.sliderStickerTintIntensity.setSnappedValue(tintPct.toFloat())
        binding.tvStickerTintIntensityVal.text = activity.getString(R.string.percent_format, tintPct)
        binding.sliderStickerBrightness.setSnappedValue(adj.brightness.coerceIn(-100f, 100f))
        binding.tvStickerBrightnessVal.text = adj.brightness.roundToInt().toString()
        binding.sliderStickerContrast.setSnappedValue(adj.contrast.coerceIn(-100f, 100f))
        binding.tvStickerContrastVal.text = adj.contrast.roundToInt().toString()
        binding.sliderStickerSaturation.setSnappedValue(adj.saturation.coerceIn(-100f, 100f))
        binding.tvStickerSaturationVal.text = adj.saturation.roundToInt().toString()
        stylePill(binding.btnStickerColorReset, !adj.isDefault())

        // Shadow
        stylePill(binding.btnStickerShadowToggle, sel.shadow.enabled)
        stylePill(binding.btnStickerShadowSoft, sel.shadow.enabled && sel.shadow.mode == TextShadowMode.SOFT_OUTER)
        stylePill(binding.btnStickerShadowHard, sel.shadow.enabled && sel.shadow.mode == TextShadowMode.HARD_OUTER)
        stylePill(binding.btnStickerShadowInner, sel.shadow.enabled && sel.shadow.mode == TextShadowMode.INNER)
        binding.sliderStickerShadowBlur.setSnappedValue(sel.shadow.blurRadius.coerceIn(0f, 36f))
        binding.tvStickerShadowBlurVal.text = sel.shadow.blurRadius.roundToInt().toString()
        binding.sliderStickerShadowDist.setSnappedValue(sel.shadow.distance.coerceIn(0f, 40f))
        binding.tvStickerShadowDistVal.text = sel.shadow.distance.roundToInt().toString()
        val shOpPct = (sel.shadow.opacity * 100f).roundToInt().coerceIn(5, 100)
        binding.sliderStickerShadowOpacity.setSnappedValue(shOpPct.toFloat())
        binding.tvStickerShadowOpacityVal.text = activity.getString(R.string.percent_format, shOpPct)
        val shAngle = ((sel.shadow.angleDegrees % 360f) + 360f) % 360f
        binding.sliderStickerShadowAngle.setSnappedValue(shAngle)
        binding.tvStickerShadowAngleVal.text = "${shAngle.roundToInt()}°"

        // Glow
        stylePill(binding.btnStickerOuterGlowToggle, sel.glow.outerEnabled)
        stylePill(binding.btnStickerInnerGlowToggle, sel.glow.innerEnabled)
        stylePill(binding.btnStickerDualGlowToggle, sel.glow.secondaryOuterEnabled)
        binding.sliderStickerGlowRadius.setSnappedValue(sel.glow.outerRadius.coerceIn(2f, 40f))
        binding.tvStickerGlowRadiusVal.text = sel.glow.outerRadius.roundToInt().toString()

        // Outline
        stylePill(binding.btnStickerOutlineToggle, sel.outline.enabled)
        stylePill(binding.btnStickerOutlineOuter, sel.outline.enabled && sel.outline.placement == OutlinePlacement.OUTER)
        stylePill(binding.btnStickerOutlineInner, sel.outline.enabled && sel.outline.placement == OutlinePlacement.INNER)
        stylePill(binding.btnStickerOutlineBoth, sel.outline.enabled && sel.outline.placement == OutlinePlacement.BOTH)
        stylePill(binding.btnStickerOutlineRounded, sel.outline.roundedEdges)
        stylePill(binding.btnStickerOutlineGradient, sel.outline.useGradient)
        binding.sliderStickerOutlineWidth.setSnappedValue(sel.outline.width.coerceIn(1f, 28f))
        binding.tvStickerOutlineWidthVal.text = sel.outline.width.roundToInt().toString()
        val layerCount = if (sel.outline.enabled) 1 + sel.outline.extraStrokes.size else 0
        binding.tvStickerOutlineLayerCount.text =
            activity.getString(R.string.sticker_outline_layers_count, layerCount)

        val blurVal = sel.blurRadius.coerceIn(0f, 30f)
        binding.sliderStickerBlur.setSnappedValue(blurVal)
        binding.tvStickerBlurVal.text = blurVal.roundToInt().toString()
        stylePill(binding.btnStickerBlurReset, blurVal > 0.2f)

        embossModeViews.forEach { (mode, tv) -> stylePill(tv, mode == sel.emboss.mode) }
        binding.sliderStickerEmbossDepth.setSnappedValue(sel.emboss.depth)
        binding.tvStickerEmbossDepthVal.text = sel.emboss.depth.roundToInt().toString()

        stylePill(binding.btnSticker3DToggle, sel.extrusion3d.enabled)
        binding.sliderSticker3DDepth.setSnappedValue(sel.extrusion3d.depth)
        binding.tvSticker3DDepthVal.text = sel.extrusion3d.depth.roundToInt().toString()
    }

    private fun renderSelectedTransform(state: EditorUiState, sel: StickerOverlayLayer) {
        stylePill(binding.btnStickerFlipH, sel.flipHorizontal)
        stylePill(binding.btnStickerFlipV, sel.flipVertical)
        val isLocked = state.workingSnapshot.getOverlayLockMode(sel.id).isLocked()
        stylePill(binding.btnStickerLock, isLocked)
        binding.btnStickerLock.setText(if (isLocked) R.string.sticker_unlock_btn else R.string.sticker_lock_btn)

        val sizePct = (sel.scale * 100f).roundToInt().coerceIn(6, 85)
        val rotDeg = sel.rotationDegrees.roundToInt().coerceIn(-180, 180)
        binding.sliderStickerSize.setSnappedValue(sizePct.toFloat())
        binding.tvStickerSizeValue.text = activity.getString(R.string.percent_format, sizePct)
        binding.sliderStickerRotate.setSnappedValue(rotDeg.toFloat())
        binding.tvStickerRotateValue.text = activity.getString(R.string.crop_degrees_format, rotDeg)
    }

    // --- Preview & Management Dialogs ---

    private fun showStickerPreviewDialog(asset: StickerLibraryAsset) {
        val dlgBinding = DialogStickerPreviewBinding.inflate(LayoutInflater.from(activity))
        dlgBinding.tvPreviewStickerName.text = asset.name
        dlgBinding.tvPreviewFormatBadge.text = asset.format.label
        val catName = StickerLibraryRepository.getCategoryName(activity, asset.categoryId)
        val uses = StickerLibraryRepository.getUsageCount(activity, asset.id)
        dlgBinding.tvPreviewMeta.text = "$catName • ${asset.widthPx}×${asset.heightPx} • Used ${uses}×"

        if (asset.drawableRes != 0 && asset.filePath.isNullOrBlank()) {
            dlgBinding.ivPreviewSticker.setImageResource(asset.drawableRes)
        } else {
            val bmp = StickerAssetDecoder.decodeStickerBitmap(
                context = activity,
                assetPath = asset.filePath,
                drawableRes = asset.drawableRes,
                format = asset.format,
                targetWidth = 360,
                targetHeight = 360
            )
            dlgBinding.ivPreviewSticker.setImageBitmap(bmp)
        }

        fun updateFavButton() {
            val fav = StickerLibraryRepository.isFavorite(activity, asset.id)
            dlgBinding.btnPreviewFavorite.setText(
                if (fav) R.string.sticker_preview_favorited else R.string.sticker_preview_favorite
            )
            stylePill(dlgBinding.btnPreviewFavorite, fav)
        }
        updateFavButton()

        dlgBinding.layoutPreviewImportedActions.visibility =
            if (asset.isImported) View.VISIBLE else View.GONE

        val dialog = MaterialAlertDialogBuilder(activity)
            .setView(dlgBinding.root)
            .create()

        dlgBinding.btnPreviewFavorite.setOnClickListener {
            StickerLibraryRepository.toggleFavorite(activity, asset.id)
            updateFavButton()
            refreshCatalogViews()
        }
        dlgBinding.btnPreviewAddToPack.setOnClickListener {
            showChoosePackForStickerDialog(asset)
        }
        dlgBinding.btnPreviewRename.setOnClickListener {
            showRenameImportedStickerDialog(asset) { updatedName ->
                dlgBinding.tvPreviewStickerName.text = updatedName
                refreshCatalogViews()
            }
        }
        dlgBinding.btnPreviewDelete.setOnClickListener {
            StickerLibraryRepository.deleteImportedSticker(activity, asset.id)
            dialog.dismiss()
            refreshCatalogViews()
            refreshPacksList()
        }
        dlgBinding.btnPreviewAddCanvas.setOnClickListener {
            applyOrReplaceSticker(asset)
            dialog.dismiss()
        }

        dialog.show()
    }

    private fun showChoosePackForStickerDialog(asset: StickerLibraryAsset) {
        val packs = StickerLibraryRepository.getPacks(activity)
        if (packs.isEmpty()) {
            showCreatePackDialog(initialStickerId = asset.id)
            return
        }
        val names = packs.map { it.name }.toTypedArray()
        MaterialAlertDialogBuilder(activity)
            .setTitle(R.string.sticker_preview_add_pack)
            .setItems(names) { _, which ->
                val chosen = packs[which]
                StickerLibraryRepository.addStickerToPack(activity, chosen.id, asset.id)
                refreshPacksList()
                Snackbar.make(
                    binding.root,
                    activity.getString(R.string.sticker_added_to_pack, asset.name, chosen.name),
                    Snackbar.LENGTH_SHORT
                ).show()
            }
            .setNeutralButton(R.string.sticker_create_pack) { _, _ ->
                showCreatePackDialog(initialStickerId = asset.id)
            }
            .setNegativeButton(R.string.action_cancel, null)
            .show()
    }

    private fun showCreatePackDialog(initialStickerId: String? = null) {
        showTextPromptDialog(
            title = activity.getString(R.string.sticker_create_pack),
            hint = activity.getString(R.string.sticker_pack_name_hint),
            initial = ""
        ) { name ->
            val created = StickerLibraryRepository.createPack(
                context = activity,
                name = name,
                initialStickerIds = listOfNotNull(initialStickerId)
            )
            if (created != null) {
                refreshPacksList()
                Snackbar.make(binding.root, created.name, Snackbar.LENGTH_SHORT).show()
            }
        }
    }

    private fun showRenameImportedStickerDialog(asset: StickerLibraryAsset, onRenamed: (String) -> Unit) {
        showTextPromptDialog(
            title = activity.getString(R.string.sticker_preview_rename),
            hint = activity.getString(R.string.layers_rename_hint),
            initial = asset.name
        ) { nextName ->
            if (StickerLibraryRepository.renameImportedSticker(activity, asset.id, nextName)) {
                onRenamed(nextName.trim())
            }
        }
    }

    private fun showPackActionsMenu(pack: StickerPack) {
        val options = arrayOf(
            activity.getString(R.string.sticker_pack_add_stickers),
            activity.getString(R.string.sticker_pack_rename),
            activity.getString(R.string.sticker_pack_duplicate),
            activity.getString(R.string.sticker_pack_export),
            activity.getString(R.string.sticker_pack_delete)
        )
        MaterialAlertDialogBuilder(activity)
            .setTitle(pack.name)
            .setItems(options) { _, which ->
                when (which) {
                    0 -> showAddStickersToPackDialog(pack) { refreshPacksList() }
                    1 -> showTextPromptDialog(
                        title = activity.getString(R.string.sticker_pack_rename),
                        hint = activity.getString(R.string.sticker_pack_name_hint),
                        initial = pack.name
                    ) { newName ->
                        StickerLibraryRepository.renamePack(activity, pack.id, newName)
                        refreshPacksList()
                    }
                    2 -> {
                        StickerLibraryRepository.duplicatePack(activity, pack.id)
                        refreshPacksList()
                    }
                    3 -> onRequestExportPack(pack)
                    4 -> {
                        StickerLibraryRepository.deletePack(activity, pack.id)
                        refreshPacksList()
                    }
                }
            }
            .show()
    }

    private fun showPackPreviewDialog(pack: StickerPack) {
        val dlgBinding = DialogPackPreviewBinding.inflate(LayoutInflater.from(activity))
        val dialog = MaterialAlertDialogBuilder(activity)
            .setView(dlgBinding.root)
            .create()

        lateinit var packGridAdapter: StickerAdapter
        fun bindCurrentPack() {
            val freshPack = StickerLibraryRepository.getPackById(activity, pack.id) ?: return
            dlgBinding.tvPackPreviewTitle.text = freshPack.name
            val stickers = StickerLibraryRepository.getPackStickers(activity, freshPack.id)
            dlgBinding.tvPackPreviewCount.text = activity.getString(R.string.sticker_pack_count, stickers.size)
            val entries = stickers.map {
                StickerGridEntry(it, StickerLibraryRepository.isFavorite(activity, it.id))
            }
            packGridAdapter.submitList(entries)
            dlgBinding.rvPackPreviewGrid.visibility = if (entries.isEmpty()) View.GONE else View.VISIBLE
            dlgBinding.tvPackPreviewEmpty.visibility = if (entries.isEmpty()) View.VISIBLE else View.GONE
        }

        packGridAdapter = StickerAdapter(
            onStickerClick = { asset ->
                applyOrReplaceSticker(asset)
                dialog.dismiss()
            },
            onStickerPreview = { asset ->
                val freshPack = StickerLibraryRepository.getPackById(activity, pack.id)
                val ids = freshPack?.stickerIds.orEmpty()
                val curIdx = ids.indexOf(asset.id)
                val actionLabels = mutableListOf<String>()
                val actions = mutableListOf<() -> Unit>()

                actionLabels += activity.getString(R.string.sticker_preview_add_canvas)
                actions += {
                    applyOrReplaceSticker(asset)
                    dialog.dismiss()
                }
                if (curIdx > 0) {
                    actionLabels += activity.getString(R.string.sticker_pack_move_up)
                    actions += {
                        StickerLibraryRepository.moveStickerInPack(activity, pack.id, asset.id, -1)
                        bindCurrentPack()
                        refreshPacksList()
                    }
                }
                if (curIdx in 0 until ids.lastIndex) {
                    actionLabels += activity.getString(R.string.sticker_pack_move_down)
                    actions += {
                        StickerLibraryRepository.moveStickerInPack(activity, pack.id, asset.id, 1)
                        bindCurrentPack()
                        refreshPacksList()
                    }
                }
                actionLabels += activity.getString(R.string.sticker_pack_remove)
                actions += {
                    StickerLibraryRepository.removeStickerFromPack(activity, pack.id, asset.id)
                    bindCurrentPack()
                    refreshPacksList()
                }

                MaterialAlertDialogBuilder(activity)
                    .setTitle(asset.name)
                    .setItems(actionLabels.toTypedArray()) { _, idx ->
                        actions[idx].invoke()
                    }
                    .show()
            },
            onFavoriteToggle = { asset ->
                StickerLibraryRepository.toggleFavorite(activity, asset.id)
                bindCurrentPack()
                refreshCatalogViews()
            }
        )
        dlgBinding.rvPackPreviewGrid.layoutManager = GridLayoutManager(activity, 3)
        dlgBinding.rvPackPreviewGrid.adapter = packGridAdapter
        bindCurrentPack()

        dlgBinding.btnPackAddStickers.setOnClickListener {
            showAddStickersToPackDialog(pack) {
                bindCurrentPack()
                refreshPacksList()
            }
        }
        dlgBinding.btnPackRename.setOnClickListener {
            val fresh = StickerLibraryRepository.getPackById(activity, pack.id) ?: pack
            showTextPromptDialog(
                title = activity.getString(R.string.sticker_pack_rename),
                hint = activity.getString(R.string.sticker_pack_name_hint),
                initial = fresh.name
            ) { newName ->
                StickerLibraryRepository.renamePack(activity, pack.id, newName)
                bindCurrentPack()
                refreshPacksList()
            }
        }
        dlgBinding.btnPackDuplicate.setOnClickListener {
            StickerLibraryRepository.duplicatePack(activity, pack.id)
            refreshPacksList()
            dialog.dismiss()
        }
        dlgBinding.btnPackDelete.setOnClickListener {
            StickerLibraryRepository.deletePack(activity, pack.id)
            refreshPacksList()
            dialog.dismiss()
        }

        dialog.show()
    }

    private fun showAddStickersToPackDialog(pack: StickerPack, onUpdated: () -> Unit) {
        val freshPack = StickerLibraryRepository.getPackById(activity, pack.id) ?: return
        val all = StickerLibraryRepository.getAllStickers(activity)
        val labels = all.map { "${it.name} (${it.format.label})" }.toTypedArray()
        val checked = BooleanArray(all.size) { i -> all[i].id in freshPack.stickerIds }

        MaterialAlertDialogBuilder(activity)
            .setTitle("${freshPack.name}: ${activity.getString(R.string.sticker_pack_add_stickers)}")
            .setMultiChoiceItems(labels, checked) { _, which, isChecked ->
                checked[which] = isChecked
            }
            .setPositiveButton(R.string.action_apply) { _, _ ->
                for (i in all.indices) {
                    val sid = all[i].id
                    if (checked[i]) {
                        StickerLibraryRepository.addStickerToPack(activity, pack.id, sid)
                    } else if (sid in freshPack.stickerIds) {
                        StickerLibraryRepository.removeStickerFromPack(activity, pack.id, sid)
                    }
                }
                onUpdated()
            }
            .setNegativeButton(R.string.action_cancel, null)
            .show()
    }

    private fun showTextPromptDialog(
        title: String,
        hint: String,
        initial: String,
        onConfirm: (String) -> Unit
    ) {
        val editText = TextInputEditText(activity).apply {
            setHint(hint)
            setText(initial)
            setTextColor(ContextCompat.getColor(activity, R.color.text_primary))
            setSelection(text?.length ?: 0)
        }
        val pad = activity.resources.getDimensionPixelSize(R.dimen.space_base)
        val container = FrameLayout(activity).apply {
            setPadding(pad, pad / 2, pad, 0)
            addView(editText)
        }
        MaterialAlertDialogBuilder(activity)
            .setTitle(title)
            .setView(container)
            .setPositiveButton(R.string.action_apply) { _, _ ->
                val value = editText.text?.toString().orEmpty().trim()
                if (value.isNotEmpty()) onConfirm(value)
            }
            .setNegativeButton(R.string.action_cancel, null)
            .show()
    }

    private fun createPill(label: String, dp: Float, fillWidth: Boolean = false): TextView {
        return TextView(activity).apply {
            text = label
            textSize = 11f
            gravity = Gravity.CENTER
            setBackgroundResource(R.drawable.bg_pill_dark)
            setTextColor(ContextCompat.getColor(activity, R.color.text_secondary))
            setPadding((10 * dp).roundToInt(), 0, (10 * dp).roundToInt(), 0)
            layoutParams = if (fillWidth) {
                LinearLayout.LayoutParams(0, (30 * dp).roundToInt(), 1f).apply {
                    marginEnd = (5 * dp).roundToInt()
                }
            } else {
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    (28 * dp).roundToInt()
                ).apply {
                    marginEnd = (6 * dp).roundToInt()
                }
            }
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

    companion object {
        private const val KEY_ALL_CAT = "__all_categories__"
        private const val KEY_ALL_STUDIO = "__all_studio_collections__"
        private const val KEY_ALL_FRAMES = "__all_frame_categories__"
    }
}
