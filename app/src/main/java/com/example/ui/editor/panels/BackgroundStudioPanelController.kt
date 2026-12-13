package com.example.ui.editor.panels

import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.LinearLayoutManager
import com.example.R
import com.example.data.BackgroundCatalog
import com.example.data.BackgroundStudioTab
import com.example.data.ScenicCategory
import com.example.data.StickerCatalog
import com.example.databinding.PanelBackgroundBinding
import com.example.engine.ColorStudioManager
import com.example.model.BackgroundGradientPreset
import com.example.model.BackgroundGradientStop
import com.example.model.BackgroundGradientType
import com.example.model.BackgroundMode
import com.example.model.BackgroundScaleMode
import com.example.model.BackgroundState
import com.example.model.TextGradientConfig
import com.example.ui.editor.ColorPickerDialogHelper
import com.example.ui.editor.EditorUiState
import com.example.ui.editor.EditorViewModel
import com.example.ui.editor.adapters.BackgroundPresetAdapter
import com.example.ui.editor.adapters.BgPresetCard
import com.example.ui.editor.adapters.ColorSwatchAdapter
import com.example.ui.editor.adapters.SwatchOption
import com.example.ui.editor.setSnappedValue
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.snackbar.Snackbar
import com.google.android.material.textfield.TextInputEditText
import kotlin.math.roundToInt

class BackgroundStudioPanelController(
    private val activity: AppCompatActivity,
    private val binding: PanelBackgroundBinding,
    private val viewModel: EditorViewModel,
    private val onPickBackgroundImage: () -> Unit
) {

    private var activeTab: BackgroundStudioTab = BackgroundStudioTab.SOLID
    private var selectedScenicCategory: ScenicCategory = ScenicCategory.ALL
    private var selectedGradientStopIdx: Int = 0
    private var suppressCallbacks = false
    private var lastObservedBgMode: BackgroundMode? = null
    private var lastStudioRefreshTick = -1

    private lateinit var solidSwatchAdapter: ColorSwatchAdapter
    private lateinit var gradientSwatchAdapter: ColorSwatchAdapter
    private lateinit var scenesAdapter: BackgroundPresetAdapter
    private lateinit var texturesAdapter: BackgroundPresetAdapter
    private lateinit var savedPresetsAdapter: BackgroundPresetAdapter

    private val sceneCategoryViews = mutableMapOf<ScenicCategory, TextView>()

    fun setup() {
        ColorStudioManager.ensureLoaded(activity)

        // Solid swatches (palette + favorites + recent)
        solidSwatchAdapter = ColorSwatchAdapter(buildSolidSwatchOptions()) { opt ->
            if (opt is SwatchOption.SolidColor) {
                viewModel.setBackgroundSolid(opt.colorInt)
            }
        }
        binding.rvBgSolidSwatches.layoutManager =
            LinearLayoutManager(activity, LinearLayoutManager.HORIZONTAL, false)
        binding.rvBgSolidSwatches.adapter = solidSwatchAdapter

        // Gradient preset swatches
        gradientSwatchAdapter = ColorSwatchAdapter(buildGradientSwatchOptions()) { opt ->
            when (opt) {
                is SwatchOption.GradientOption -> viewModel.setBackgroundGradient(opt.preset)
                is SwatchOption.CustomGradient -> {
                    val cfg = opt.config
                    val colors = cfg.colors.ifEmpty { listOf(0xFFFF5E4D.toInt(), 0xFF8B5CF6.toInt()) }
                    val stops = colors.mapIndexed { idx, c ->
                        val pos = cfg.stops.getOrNull(idx)
                            ?: (idx.toFloat() / (colors.size - 1).coerceAtLeast(1))
                        BackgroundGradientStop(c, pos)
                    }
                    viewModel.setBackgroundGradientConfig(
                        type = if (cfg.isRadial) BackgroundGradientType.RADIAL else BackgroundGradientType.LINEAR,
                        stops = stops,
                        angleDegrees = cfg.angleDegrees,
                        centerX = cfg.centerX,
                        centerY = cfg.centerY
                    )
                }
                else -> Unit
            }
        }
        binding.rvBgGradientSwatches.layoutManager =
            LinearLayoutManager(activity, LinearLayoutManager.HORIZONTAL, false)
        binding.rvBgGradientSwatches.adapter = gradientSwatchAdapter

        // Scenic presets
        scenesAdapter = BackgroundPresetAdapter(onSelect = { card ->
            if (card is BgPresetCard.AssetCard) {
                viewModel.setBackgroundSceneOrTextureAsset(activity, card.asset)
            }
        })
        binding.rvBgScenes.layoutManager =
            LinearLayoutManager(activity, LinearLayoutManager.HORIZONTAL, false)
        binding.rvBgScenes.adapter = scenesAdapter

        // Texture presets
        texturesAdapter = BackgroundPresetAdapter(onSelect = { card ->
            if (card is BgPresetCard.AssetCard) {
                viewModel.setBackgroundSceneOrTextureAsset(activity, card.asset)
            }
        })
        binding.rvBgTextures.layoutManager =
            LinearLayoutManager(activity, LinearLayoutManager.HORIZONTAL, false)
        binding.rvBgTextures.adapter = texturesAdapter
        texturesAdapter.submitCards(
            BackgroundCatalog.textureAssets.map { BgPresetCard.AssetCard(it) },
            activeKey = null
        )

        // Saved Background Presets
        savedPresetsAdapter = BackgroundPresetAdapter(
            onSelect = { card ->
                if (card is BgPresetCard.SavedCard) {
                    viewModel.applySavedBackgroundPreset(card.preset)
                    activeTab = inferTabForBackground(card.preset.state)
                    render(viewModel.uiState.value)
                }
            },
            onDeleteSaved = { preset ->
                viewModel.deleteSavedBackgroundPreset(activity, preset.id)
                refreshSavedPresetsList()
            }
        )
        binding.rvBgSavedPresets.layoutManager =
            LinearLayoutManager(activity, LinearLayoutManager.HORIZONTAL, false)
        binding.rvBgSavedPresets.adapter = savedPresetsAdapter

        buildScenicCategoryPills()
        refreshScenesList()
        refreshSavedPresetsList()

        // Tab Click Listeners
        val tabPairs = listOf(
            binding.tabBgTransparent to BackgroundStudioTab.TRANSPARENT,
            binding.tabBgSolid to BackgroundStudioTab.SOLID,
            binding.tabBgGradient to BackgroundStudioTab.GRADIENT,
            binding.tabBgScenes to BackgroundStudioTab.SCENES,
            binding.tabBgTextures to BackgroundStudioTab.TEXTURES,
            binding.tabBgImported to BackgroundStudioTab.IMPORTED,
            binding.tabBgSaved to BackgroundStudioTab.MY_BACKGROUNDS
        )
        tabPairs.forEach { (tv, tab) ->
            tv.setOnClickListener {
                activeTab = tab
                when (tab) {
                    BackgroundStudioTab.TRANSPARENT -> viewModel.setBackgroundTransparent()
                    BackgroundStudioTab.SOLID -> {
                        val cur = viewModel.uiState.value.workingSnapshot.background
                        if (cur.mode != BackgroundMode.SOLID && cur.mode != BackgroundMode.CUSTOM_COLOR) {
                            val color = if (Color.alpha(cur.solidColor) > 0) cur.solidColor else 0xFF1F2430.toInt()
                            viewModel.setBackgroundSolid(color)
                        }
                    }
                    BackgroundStudioTab.GRADIENT -> {
                        val cur = viewModel.uiState.value.workingSnapshot.background
                        if (cur.mode != BackgroundMode.GRADIENT) {
                            viewModel.setBackgroundGradient(cur.gradientPreset)
                        }
                    }
                    BackgroundStudioTab.MY_BACKGROUNDS -> refreshSavedPresetsList()
                    else -> Unit
                }
                render(viewModel.uiState.value)
            }
        }

        // Save Background Preset button
        binding.btnBgSavePreset.setOnClickListener { showSavePresetDialog() }

        // Solid Custom Color Picker
        binding.btnBgCustomColor.setOnClickListener {
            val cur = viewModel.uiState.value.workingSnapshot.background
            val initial = if (Color.alpha(cur.solidColor) == 0) 0xFF1F2430.toInt() else cur.solidColor
            ColorPickerDialogHelper.show(
                context = activity,
                initialColor = initial,
                titleRes = R.string.bg_custom_color
            ) { chosen ->
                viewModel.setBackgroundCustomColor(chosen)
            }
        }

        // Gradient Type Pills
        binding.btnBgGradLinear.setOnClickListener {
            viewModel.setBackgroundGradientConfig(type = BackgroundGradientType.LINEAR)
        }
        binding.btnBgGradRadial.setOnClickListener {
            viewModel.setBackgroundGradientConfig(type = BackgroundGradientType.RADIAL)
        }
        binding.btnBgGradAngular.setOnClickListener {
            viewModel.setBackgroundGradientConfig(type = BackgroundGradientType.ANGULAR)
        }

        // Gradient Multi-Stop Editing
        binding.btnBgGradEditStopColor.setOnClickListener {
            val cur = viewModel.uiState.value.workingSnapshot.background
            val stops = cur.effectiveGradientStops().toMutableList()
            val idx = selectedGradientStopIdx.coerceIn(0, stops.lastIndex)
            ColorPickerDialogHelper.show(
                context = activity,
                initialColor = stops[idx].colorInt,
                titleRes = R.string.bg_grad_stops_label
            ) { chosen ->
                stops[idx] = stops[idx].copy(colorInt = chosen)
                viewModel.setBackgroundGradientConfig(stops = stops)
            }
        }
        binding.btnBgGradAddStop.setOnClickListener {
            val cur = viewModel.uiState.value.workingSnapshot.background
            val stops = cur.effectiveGradientStops().toMutableList()
            if (stops.size >= 6) return@setOnClickListener
            val idx = selectedGradientStopIdx.coerceIn(0, stops.lastIndex)
            val neighborIdx = if (idx < stops.lastIndex) idx + 1 else idx - 1
            val pos = ((stops[idx].position + stops[neighborIdx].position) * 0.5f).coerceIn(0.05f, 0.95f)
            val newStop = BackgroundGradientStop(0xFFFFD54F.toInt(), pos)
            stops.add(newStop)
            stops.sortBy { it.position }
            selectedGradientStopIdx = stops.indexOf(newStop).coerceAtLeast(0)
            viewModel.setBackgroundGradientConfig(stops = stops)
        }
        binding.btnBgGradRemoveStop.setOnClickListener {
            val cur = viewModel.uiState.value.workingSnapshot.background
            val stops = cur.effectiveGradientStops().toMutableList()
            if (stops.size <= 2) return@setOnClickListener
            val idx = selectedGradientStopIdx.coerceIn(0, stops.lastIndex)
            stops.removeAt(idx)
            selectedGradientStopIdx = (idx - 1).coerceAtLeast(0)
            viewModel.setBackgroundGradientConfig(stops = stops)
        }
        binding.btnBgSaveGradient.setOnClickListener {
            val cur = viewModel.uiState.value.workingSnapshot.background
            val stops = cur.effectiveGradientStops()
            val cfg = TextGradientConfig(
                enabled = true,
                isRadial = cur.gradientType == BackgroundGradientType.RADIAL,
                colors = stops.map { it.colorInt },
                stops = stops.map { it.position },
                angleDegrees = cur.customGradientAngle,
                centerX = cur.gradientCenterX,
                centerY = cur.gradientCenterY
            )
            ColorStudioManager.saveGradient(activity, cfg)
            gradientSwatchAdapter.submitOptions(buildGradientSwatchOptions())
            Snackbar.make(binding.root, R.string.color_save_gradient, Snackbar.LENGTH_SHORT).show()
        }

        binding.sliderBgGradStopPos.addOnChangeListener { _, value, fromUser ->
            if (fromUser && !suppressCallbacks) {
                val cur = viewModel.uiState.value.workingSnapshot.background
                val stops = cur.effectiveGradientStops().toMutableList()
                val idx = selectedGradientStopIdx.coerceIn(0, stops.lastIndex)
                stops[idx] = stops[idx].copy(position = (value / 100f).coerceIn(0f, 1f))
                binding.tvBgGradStopPosVal.text = "${value.roundToInt()}%"
                viewModel.setBackgroundGradientConfig(stops = stops, immediate = false)
            }
        }
        binding.sliderBgGradAngle.addOnChangeListener { _, value, fromUser ->
            if (fromUser && !suppressCallbacks) {
                binding.tvBgGradAngleVal.text = "${value.roundToInt()}°"
                viewModel.setBackgroundGradientConfig(angleDegrees = value, immediate = false)
            }
        }
        binding.sliderBgGradCenterX.addOnChangeListener { _, value, fromUser ->
            if (fromUser && !suppressCallbacks) {
                viewModel.setBackgroundGradientConfig(centerX = value / 100f, immediate = false)
            }
        }
        binding.sliderBgGradCenterY.addOnChangeListener { _, value, fromUser ->
            if (fromUser && !suppressCallbacks) {
                viewModel.setBackgroundGradientConfig(centerY = value / 100f, immediate = false)
            }
        }
        binding.sliderBgGradScale.addOnChangeListener { _, value, fromUser ->
            if (fromUser && !suppressCallbacks) {
                viewModel.setBackgroundGradientConfig(scale = value / 100f, immediate = false)
            }
        }

        // Textures sliders & tint
        binding.sliderBgTexScale.addOnChangeListener { _, value, fromUser ->
            if (fromUser && !suppressCallbacks) {
                binding.tvBgTexScaleVal.text = "${value.roundToInt()}%"
                viewModel.updateBackgroundTexture(immediate = false) { it.copy(scale = (value / 100f).coerceIn(0.3f, 3f)) }
            }
        }
        binding.sliderBgTexOpacity.addOnChangeListener { _, value, fromUser ->
            if (fromUser && !suppressCallbacks) {
                binding.tvBgTexOpacityVal.text = "${value.roundToInt()}%"
                viewModel.updateBackgroundTexture(immediate = false) { it.copy(opacity = (value / 100f).coerceIn(0f, 1f)) }
            }
        }
        binding.sliderBgTexRot.addOnChangeListener { _, value, fromUser ->
            if (fromUser && !suppressCallbacks) {
                binding.tvBgTexRotVal.text = "${value.roundToInt()}°"
                viewModel.updateBackgroundTexture(immediate = false) { it.copy(rotationDegrees = value) }
            }
        }
        binding.sliderBgTexOffsetX.addOnChangeListener { _, value, fromUser ->
            if (fromUser && !suppressCallbacks) {
                viewModel.updateBackgroundTexture(immediate = false) { it.copy(offsetX = value / 100f) }
            }
        }
        binding.sliderBgTexOffsetY.addOnChangeListener { _, value, fromUser ->
            if (fromUser && !suppressCallbacks) {
                viewModel.updateBackgroundTexture(immediate = false) { it.copy(offsetY = value / 100f) }
            }
        }
        binding.btnBgTexTint.setOnClickListener {
            val curTint = viewModel.uiState.value.workingSnapshot.background.textureConfig?.tintColor
                ?.takeIf { Color.alpha(it) > 0 } ?: 0xFFFF525A.toInt()
            ColorPickerDialogHelper.show(
                context = activity,
                initialColor = curTint,
                titleRes = R.string.bg_tex_tint
            ) { chosen ->
                viewModel.updateBackgroundTexture(immediate = true) { it.copy(tintColor = chosen) }
            }
        }
        binding.btnBgTexNoTint.setOnClickListener {
            viewModel.updateBackgroundTexture(immediate = true) { it.copy(tintColor = Color.TRANSPARENT) }
        }
        binding.btnBgTexRemove.setOnClickListener {
            viewModel.clearBackgroundTexture()
        }

        // Imported gallery picker
        binding.btnBgReplaceImage.setOnClickListener { onPickBackgroundImage() }

        // Image Framing & Color Adjustments
        binding.btnBgScaleFit.setOnClickListener {
            viewModel.updateBackgroundState(immediate = true) { it.copy(scaleMode = BackgroundScaleMode.FIT) }
        }
        binding.btnBgScaleFill.setOnClickListener {
            viewModel.updateBackgroundState(immediate = true) { it.copy(scaleMode = BackgroundScaleMode.FILL) }
        }
        binding.btnBgScaleStretch.setOnClickListener {
            viewModel.updateBackgroundState(immediate = true) { it.copy(scaleMode = BackgroundScaleMode.STRETCH) }
        }
        binding.btnBgScaleCenter.setOnClickListener {
            viewModel.updateBackgroundState(immediate = true) { it.copy(scaleMode = BackgroundScaleMode.CENTER) }
        }
        binding.btnBgImageFlipH.setOnClickListener {
            viewModel.updateBackgroundState(immediate = true) { it.copy(imageFlipH = !it.imageFlipH) }
        }
        binding.btnBgImageFlipV.setOnClickListener {
            viewModel.updateBackgroundState(immediate = true) { it.copy(imageFlipV = !it.imageFlipV) }
        }
        binding.sliderBgImageZoom.addOnChangeListener { _, value, fromUser ->
            if (fromUser && !suppressCallbacks) {
                binding.tvBgImageZoomVal.text = "${value.roundToInt()}%"
                viewModel.updateBackgroundState(immediate = false) { it.copy(imageZoom = (value / 100f).coerceIn(0.5f, 3f)) }
            }
        }
        binding.sliderBgImageOffsetX.addOnChangeListener { _, value, fromUser ->
            if (fromUser && !suppressCallbacks) {
                viewModel.updateBackgroundState(immediate = false) { it.copy(imageOffsetX = (value / 100f).coerceIn(-1f, 1f)) }
            }
        }
        binding.sliderBgImageOffsetY.addOnChangeListener { _, value, fromUser ->
            if (fromUser && !suppressCallbacks) {
                viewModel.updateBackgroundState(immediate = false) { it.copy(imageOffsetY = (value / 100f).coerceIn(-1f, 1f)) }
            }
        }
        binding.sliderBgImageRot.addOnChangeListener { _, value, fromUser ->
            if (fromUser && !suppressCallbacks) {
                viewModel.updateBackgroundState(immediate = false) { it.copy(imageRotation = value) }
            }
        }
        binding.sliderBgImageBright.addOnChangeListener { _, value, fromUser ->
            if (fromUser && !suppressCallbacks) {
                viewModel.updateBackgroundState(immediate = false) { it.copy(imageBrightness = value) }
            }
        }
        binding.sliderBgImageContrast.addOnChangeListener { _, value, fromUser ->
            if (fromUser && !suppressCallbacks) {
                viewModel.updateBackgroundState(immediate = false) { it.copy(imageContrast = value) }
            }
        }
        binding.sliderBgImageSat.addOnChangeListener { _, value, fromUser ->
            if (fromUser && !suppressCallbacks) {
                viewModel.updateBackgroundState(immediate = false) { it.copy(imageSaturation = value) }
            }
        }

        // Global Blur, Opacity & Frame Padding
        binding.sliderBgBlur.addOnChangeListener { _, value, fromUser ->
            if (fromUser && !suppressCallbacks) {
                binding.tvBgBlurVal.text = "${value.roundToInt()}"
                viewModel.updateBackgroundBlur(value, immediate = false)
            }
        }
        binding.btnBgBlurReset.setOnClickListener {
            viewModel.resetBackgroundBlur()
        }
        binding.sliderBgOpacity.addOnChangeListener { _, value, fromUser ->
            if (fromUser && !suppressCallbacks) {
                binding.tvBgOpacityVal.text = "${value.roundToInt()}%"
                viewModel.updateBackgroundOpacity((value / 100f).coerceIn(0f, 1f), immediate = false)
            }
        }
        binding.sliderBgPadding.addOnChangeListener { _, value, fromUser ->
            if (fromUser && !suppressCallbacks) {
                binding.tvBgPaddingValue.text = "${value.roundToInt()}%"
                viewModel.updateBackgroundPadding(value)
            }
        }

        binding.btnBgCancel.setOnClickListener {
            lastObservedBgMode = null
            viewModel.closeActiveToolPanel(commit = false)
        }
        binding.btnBgApply.setOnClickListener {
            lastObservedBgMode = null
            viewModel.closeActiveToolPanel(commit = true)
        }
    }

    fun onPanelOpened(state: EditorUiState) {
        activeTab = inferTabForBackground(state.workingSnapshot.background)
        lastObservedBgMode = state.workingSnapshot.background.mode
        refreshSolidSwatches()
        refreshSavedPresetsList()
    }

    fun render(state: EditorUiState) {
        val bg = state.workingSnapshot.background
        if (lastObservedBgMode == null) {
            activeTab = inferTabForBackground(bg)
            lastObservedBgMode = bg.mode
        }
        if (state.studioRefreshTick != lastStudioRefreshTick) {
            lastStudioRefreshTick = state.studioRefreshTick
            refreshSolidSwatches()
            refreshSavedPresetsList()
        }

        suppressCallbacks = true
        try {
            styleTabPill(binding.tabBgTransparent, activeTab == BackgroundStudioTab.TRANSPARENT)
            styleTabPill(binding.tabBgSolid, activeTab == BackgroundStudioTab.SOLID)
            styleTabPill(binding.tabBgGradient, activeTab == BackgroundStudioTab.GRADIENT)
            styleTabPill(binding.tabBgScenes, activeTab == BackgroundStudioTab.SCENES)
            styleTabPill(binding.tabBgTextures, activeTab == BackgroundStudioTab.TEXTURES)
            styleTabPill(binding.tabBgImported, activeTab == BackgroundStudioTab.IMPORTED)
            styleTabPill(binding.tabBgSaved, activeTab == BackgroundStudioTab.MY_BACKGROUNDS)

            binding.sectionBgTransparent.visibility =
                if (activeTab == BackgroundStudioTab.TRANSPARENT) View.VISIBLE else View.GONE
            binding.sectionBgSolid.visibility =
                if (activeTab == BackgroundStudioTab.SOLID) View.VISIBLE else View.GONE
            binding.sectionBgGradient.visibility =
                if (activeTab == BackgroundStudioTab.GRADIENT) View.VISIBLE else View.GONE
            binding.sectionBgScenes.visibility =
                if (activeTab == BackgroundStudioTab.SCENES) View.VISIBLE else View.GONE
            binding.sectionBgTextures.visibility =
                if (activeTab == BackgroundStudioTab.TEXTURES) View.VISIBLE else View.GONE
            binding.sectionBgImported.visibility =
                if (activeTab == BackgroundStudioTab.IMPORTED) View.VISIBLE else View.GONE
            binding.sectionBgSaved.visibility =
                if (activeTab == BackgroundStudioTab.MY_BACKGROUNDS) View.VISIBLE else View.GONE

            // Solid swatch selection
            if (activeTab == BackgroundStudioTab.SOLID) {
                val sel = if (bg.mode == BackgroundMode.SOLID || bg.mode == BackgroundMode.CUSTOM_COLOR) {
                    SwatchOption.SolidColor(bg.solidColor)
                } else null
                solidSwatchAdapter.setSelected(sel)
            }

            // Gradient controls
            if (activeTab == BackgroundStudioTab.GRADIENT) {
                styleTabPill(binding.btnBgGradLinear, bg.gradientType == BackgroundGradientType.LINEAR)
                styleTabPill(binding.btnBgGradRadial, bg.gradientType == BackgroundGradientType.RADIAL)
                styleTabPill(binding.btnBgGradAngular, bg.gradientType == BackgroundGradientType.ANGULAR)

                val gradSel = if (bg.mode == BackgroundMode.GRADIENT && !bg.useCustomGradient) {
                    SwatchOption.GradientOption(bg.gradientPreset)
                } else null
                gradientSwatchAdapter.setSelected(gradSel)

                val stops = bg.effectiveGradientStops()
                if (selectedGradientStopIdx > stops.lastIndex) selectedGradientStopIdx = stops.lastIndex
                renderGradientStopChips(stops)

                val activeStop = stops[selectedGradientStopIdx]
                val stopPct = (activeStop.position * 100f).coerceIn(0f, 100f)
                binding.sliderBgGradStopPos.setSnappedValue(stopPct)
                binding.tvBgGradStopPosVal.text = "${stopPct.roundToInt()}%"

                binding.btnBgGradRemoveStop.isEnabled = stops.size > 2
                binding.btnBgGradRemoveStop.alpha = if (stops.size > 2) 1f else 0.4f
                binding.btnBgGradAddStop.isEnabled = stops.size < 6
                binding.btnBgGradAddStop.alpha = if (stops.size < 6) 1f else 0.4f

                binding.sliderBgGradAngle.setSnappedValue(bg.customGradientAngle.coerceIn(0f, 360f))
                binding.tvBgGradAngleVal.text = "${bg.customGradientAngle.roundToInt()}°"
                binding.sliderBgGradCenterX.setSnappedValue((bg.gradientCenterX * 100f).coerceIn(0f, 100f))
                binding.sliderBgGradCenterY.setSnappedValue((bg.gradientCenterY * 100f).coerceIn(0f, 100f))
                binding.sliderBgGradScale.setSnappedValue((bg.gradientScale * 100f).coerceIn(30f, 250f))
            }

            // Scenes selection
            if (activeTab == BackgroundStudioTab.SCENES) {
                sceneCategoryViews.forEach { (cat, tv) -> styleTabPill(tv, cat == selectedScenicCategory) }
                scenesAdapter.setSelectedKey(bg.builtinAssetId)
            }

            // Textures controls
            if (activeTab == BackgroundStudioTab.TEXTURES) {
                val tex = bg.textureConfig
                texturesAdapter.setSelectedKey(tex?.textureId)
                binding.layoutBgTextureControls.visibility = if (tex != null) View.VISIBLE else View.GONE
                if (tex != null) {
                    val scPct = (tex.scale * 100f).coerceIn(30f, 300f)
                    binding.sliderBgTexScale.setSnappedValue(scPct)
                    binding.tvBgTexScaleVal.text = "${scPct.roundToInt()}%"

                    val opPct = (tex.opacity * 100f).coerceIn(0f, 100f)
                    binding.sliderBgTexOpacity.setSnappedValue(opPct)
                    binding.tvBgTexOpacityVal.text = "${opPct.roundToInt()}%"

                    val rot = ((tex.rotationDegrees % 360f) + 360f) % 360f
                    binding.sliderBgTexRot.setSnappedValue(rot)
                    binding.tvBgTexRotVal.text = "${rot.roundToInt()}°"

                    binding.sliderBgTexOffsetX.setSnappedValue((tex.offsetX * 100f).coerceIn(-100f, 100f))
                    binding.sliderBgTexOffsetY.setSnappedValue((tex.offsetY * 100f).coerceIn(-100f, 100f))
                }
            }

            // Shared Image Framing & Color Adjustments
            val hasImageBackdrop = bg.mode == BackgroundMode.IMAGE &&
                (!bg.builtinAssetId.isNullOrBlank() || !bg.cachedImagePath.isNullOrBlank()) &&
                (activeTab == BackgroundStudioTab.SCENES || activeTab == BackgroundStudioTab.IMPORTED)
            binding.sectionBgImageControls.visibility = if (hasImageBackdrop) View.VISIBLE else View.GONE
            if (hasImageBackdrop) {
                styleTabPill(binding.btnBgScaleFit, bg.scaleMode == BackgroundScaleMode.FIT)
                styleTabPill(binding.btnBgScaleFill, bg.scaleMode == BackgroundScaleMode.FILL)
                styleTabPill(binding.btnBgScaleStretch, bg.scaleMode == BackgroundScaleMode.STRETCH)
                styleTabPill(binding.btnBgScaleCenter, bg.scaleMode == BackgroundScaleMode.CENTER)
                styleTabPill(binding.btnBgImageFlipH, bg.imageFlipH)
                styleTabPill(binding.btnBgImageFlipV, bg.imageFlipV)

                val zoomPct = (bg.imageZoom * 100f).coerceIn(50f, 300f)
                binding.sliderBgImageZoom.setSnappedValue(zoomPct)
                binding.tvBgImageZoomVal.text = "${zoomPct.roundToInt()}%"
                binding.sliderBgImageOffsetX.setSnappedValue((bg.imageOffsetX * 100f).coerceIn(-100f, 100f))
                binding.sliderBgImageOffsetY.setSnappedValue((bg.imageOffsetY * 100f).coerceIn(-100f, 100f))
                binding.sliderBgImageRot.setSnappedValue(bg.imageRotation.coerceIn(-180f, 180f))
                binding.sliderBgImageBright.setSnappedValue(bg.imageBrightness.coerceIn(-60f, 60f))
                binding.sliderBgImageContrast.setSnappedValue(bg.imageContrast.coerceIn(-60f, 60f))
                binding.sliderBgImageSat.setSnappedValue(bg.imageSaturation.coerceIn(-100f, 100f))
            }

            // Global Blur, Opacity & Frame Padding
            binding.layoutBgBlurRow.visibility = if (bg.isTransparent()) View.GONE else View.VISIBLE
            val blurVal = bg.blurRadius.coerceIn(0f, 25f)
            binding.sliderBgBlur.setSnappedValue(blurVal)
            binding.tvBgBlurVal.text = "${blurVal.roundToInt()}"
            binding.btnBgBlurReset.isEnabled = blurVal > 0.1f
            binding.btnBgBlurReset.alpha = if (blurVal > 0.1f) 1f else 0.4f

            val bgOpPct = (bg.opacity * 100f).coerceIn(0f, 100f)
            binding.sliderBgOpacity.setSnappedValue(bgOpPct)
            binding.tvBgOpacityVal.text = "${bgOpPct.roundToInt()}%"

            binding.sliderBgPadding.setSnappedValue(bg.paddingPercent.coerceIn(0f, 25f))
            binding.tvBgPaddingValue.text = "${bg.paddingPercent.roundToInt()}%"
        } finally {
            suppressCallbacks = false
        }
    }

    private fun inferTabForBackground(bg: BackgroundState): BackgroundStudioTab {
        return when {
            bg.textureConfig != null -> BackgroundStudioTab.TEXTURES
            bg.mode == BackgroundMode.GRADIENT -> BackgroundStudioTab.GRADIENT
            bg.mode == BackgroundMode.IMAGE && !bg.builtinAssetId.isNullOrBlank() -> BackgroundStudioTab.SCENES
            bg.mode == BackgroundMode.IMAGE -> BackgroundStudioTab.IMPORTED
            bg.mode == BackgroundMode.SOLID || bg.mode == BackgroundMode.CUSTOM_COLOR -> BackgroundStudioTab.SOLID
            else -> BackgroundStudioTab.TRANSPARENT
        }
    }

    private fun buildScenicCategoryPills() {
        val dp = activity.resources.displayMetrics.density
        binding.layoutBgSceneCategories.removeAllViews()
        sceneCategoryViews.clear()
        ScenicCategory.entries.forEach { cat ->
            val pill = TextView(activity).apply {
                setText(cat.labelRes)
                gravity = Gravity.CENTER
                textSize = 11f
                setPadding((10 * dp).toInt(), 0, (10 * dp).toInt(), 0)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    (28 * dp).toInt()
                ).apply { marginEnd = (6 * dp).toInt() }
                setOnClickListener {
                    selectedScenicCategory = cat
                    refreshScenesList()
                    render(viewModel.uiState.value)
                }
            }
            sceneCategoryViews[cat] = pill
            binding.layoutBgSceneCategories.addView(pill)
        }
    }

    private fun refreshScenesList() {
        val cards = BackgroundCatalog.filterScenes(selectedScenicCategory)
            .map { BgPresetCard.AssetCard(it) }
        val activeAsset = viewModel.uiState.value.workingSnapshot.background.builtinAssetId
        scenesAdapter.submitCards(cards, activeAsset)
    }

    private fun refreshSavedPresetsList() {
        val saved = ColorStudioManager.getSavedBackgrounds(activity)
        val cards = saved.map { BgPresetCard.SavedCard(it) }
        savedPresetsAdapter.submitCards(cards, activeKey = null)
        binding.tvBgSavedEmpty.visibility = if (cards.isEmpty()) View.VISIBLE else View.GONE
        binding.rvBgSavedPresets.visibility = if (cards.isEmpty()) View.GONE else View.VISIBLE
    }

    private fun buildSolidSwatchOptions(): List<SwatchOption> {
        val merged = linkedSetOf<Int>()
        merged.addAll(ColorStudioManager.getFavoriteColors(activity))
        merged.addAll(ColorStudioManager.getRecentColors(activity))
        merged.addAll(StickerCatalog.getSolidBackgroundColors())
        return merged.map { SwatchOption.SolidColor(it) }
    }

    private fun refreshSolidSwatches() {
        solidSwatchAdapter.submitOptions(buildSolidSwatchOptions())
    }

    private fun buildGradientSwatchOptions(): List<SwatchOption> {
        return buildList {
            BackgroundGradientPreset.entries.forEach { add(SwatchOption.GradientOption(it)) }
            ColorStudioManager.getSavedGradients(activity).forEach { add(SwatchOption.CustomGradient(it)) }
        }
    }

    private fun renderGradientStopChips(stops: List<BackgroundGradientStop>) {
        val dp = activity.resources.displayMetrics.density
        binding.layoutBgGradStopChips.removeAllViews()
        stops.forEachIndexed { idx, stop ->
            val chip = TextView(activity).apply {
                text = "${(stop.position * 100f).roundToInt()}%"
                textSize = 10f
                gravity = Gravity.CENTER
                setTextColor(
                    if (Color.luminance(stop.colorInt) > 0.55f) Color.BLACK else Color.WHITE
                )
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = 14f * dp
                    setColor(stop.colorInt or (0xFF shl 24))
                    setStroke(
                        if (idx == selectedGradientStopIdx) (2.5f * dp).roundToInt() else (1f * dp).roundToInt(),
                        if (idx == selectedGradientStopIdx) 0xFFFFFFFF.toInt() else 0x55FFFFFF
                    )
                }
                layoutParams = LinearLayout.LayoutParams(
                    (40 * dp).roundToInt(),
                    (26 * dp).roundToInt()
                ).apply { marginEnd = (6 * dp).toInt() }
                setOnClickListener {
                    selectedGradientStopIdx = idx
                    render(viewModel.uiState.value)
                }
            }
            binding.layoutBgGradStopChips.addView(chip)
        }
    }

    private fun showSavePresetDialog() {
        val editText = TextInputEditText(activity).apply {
            setHint(R.string.bg_save_preset_hint)
            setTextColor(ContextCompat.getColor(activity, R.color.text_primary))
        }
        val pad = activity.resources.getDimensionPixelSize(R.dimen.space_base)
        val container = FrameLayout(activity).apply {
            setPadding(pad, pad / 2, pad, 0)
            addView(editText)
        }
        MaterialAlertDialogBuilder(activity)
            .setTitle(R.string.bg_save_preset)
            .setView(container)
            .setPositiveButton(R.string.action_save) { _, _ ->
                val name = editText.text?.toString().orEmpty()
                val saved = viewModel.saveCurrentBackgroundPreset(activity, name)
                if (saved != null) {
                    refreshSavedPresetsList()
                    Snackbar.make(
                        binding.root,
                        activity.getString(R.string.bg_preset_saved, saved.name),
                        Snackbar.LENGTH_SHORT
                    ).show()
                }
            }
            .setNegativeButton(R.string.action_cancel, null)
            .show()
    }

    private fun styleTabPill(view: TextView, active: Boolean) {
        view.setBackgroundResource(if (active) R.drawable.bg_pill_coral else R.drawable.bg_pill_dark)
        view.setTextColor(
            ContextCompat.getColor(
                activity,
                if (active) R.color.text_primary else R.color.text_secondary
            )
        )
    }
}
