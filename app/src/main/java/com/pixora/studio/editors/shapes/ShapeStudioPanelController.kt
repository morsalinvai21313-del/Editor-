package com.pixora.studio.editors.shapes

import android.graphics.Color
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.LinearLayoutManager
import com.pixora.studio.R
import com.pixora.studio.databinding.PanelShapeStudioBinding
import com.pixora.studio.managers.ColorStudioManager
import com.pixora.studio.models.ContextualToolActionId
import com.pixora.studio.models.GradientType
import com.pixora.studio.models.ShapeBooleanOp
import com.pixora.studio.models.ShapeCategory
import com.pixora.studio.models.ShapeEmbossMode
import com.pixora.studio.models.ShapeType
import com.pixora.studio.models.StrokeAlignment
import com.pixora.studio.models.StrokeStyleMode
import com.pixora.studio.models.VectorToolMode
import com.pixora.studio.dialogs.ColorPickerDialogHelper
import com.pixora.studio.editors.EditorUiState
import com.pixora.studio.editors.EditorViewModel
import com.pixora.studio.utilities.setSnappedValue
import com.pixora.studio.editors.EyedropperTarget
import com.pixora.studio.adapters.ColorSwatchAdapter
import com.pixora.studio.adapters.ShapeAdapter
import com.pixora.studio.adapters.SwatchOption
import com.google.android.material.snackbar.Snackbar
import kotlin.math.roundToInt

class ShapeStudioPanelController(
    private val activity: AppCompatActivity,
    private val binding: PanelShapeStudioBinding,
    private val viewModel: EditorViewModel,
    private val onRequestImportSvg: () -> Unit = {},
    private val onRequestExportSvg: () -> Unit = {}
) {

    enum class ShapeTab(val labelRes: Int) {
        SHAPES(R.string.shape_tab_shapes),
        VECTOR(R.string.shape_tab_vector),
        FILL(R.string.shape_tab_fill),
        STROKE(R.string.shape_tab_stroke),
        EFFECTS(R.string.shape_tab_effects),
        TRANSFORM(R.string.shape_tab_transform)
    }

    enum class ShapeEffectTab {
        SHADOW,
        EXTRUDE_3D,
        EMBOSS,
        BEVEL,
        GLOW,
        SURFACE
    }

    private var activeTab = ShapeTab.SHAPES
    private var activeEffectTab = ShapeEffectTab.SHADOW
    private var activeCategory = ShapeCategory.BASIC
    private var suppressCallbacks = false

    private val shapeAdapter = ShapeAdapter { type ->
        viewModel.addShapeLayer(type)
    }
    private lateinit var fillSwatchAdapter: ColorSwatchAdapter
    private lateinit var strokeSwatchAdapter: ColorSwatchAdapter

    private val tabViews = mutableMapOf<ShapeTab, TextView>()
    private val catViews = mutableMapOf<ShapeCategory, TextView>()
    private val embossModeViews = mutableMapOf<ShapeEmbossMode, TextView>()

    fun setup() {
        buildTabs()
        buildCategories()
        buildEmbossModes()
        setupLists()
        setupListeners()
        switchTab(ShapeTab.SHAPES)
        switchEffectTab(ShapeEffectTab.SHADOW)
        selectCategory(ShapeCategory.BASIC)
    }

    private fun buildTabs() {
        val dp = activity.resources.displayMetrics.density
        binding.layoutShapeTabs.removeAllViews()
        ShapeTab.entries.forEach { tab ->
            val tv = createPill(activity.getString(tab.labelRes), dp)
            tv.setOnClickListener { switchTab(tab) }
            tabViews[tab] = tv
            binding.layoutShapeTabs.addView(tv)
        }
    }

    private fun buildCategories() {
        val dp = activity.resources.displayMetrics.density
        binding.layoutShapeCategories.removeAllViews()
        ShapeCategory.entries.forEach { cat ->
            val tv = createPill(activity.getString(cat.labelRes), dp)
            tv.setOnClickListener { selectCategory(cat) }
            catViews[cat] = tv
            binding.layoutShapeCategories.addView(tv)
        }
    }

    private fun buildEmbossModes() {
        val dp = activity.resources.displayMetrics.density
        binding.layoutShapeEmbossModes.removeAllViews()
        ShapeEmbossMode.entries.forEach { mode ->
            val tv = createPill(activity.getString(mode.labelRes), dp)
            tv.setOnClickListener {
                viewModel.updateSelectedShape {
                    it.copy(emboss = it.emboss.copy(mode = mode))
                }
            }
            embossModeViews[mode] = tv
            binding.layoutShapeEmbossModes.addView(tv)
        }
    }

    private fun setupLists() {
        binding.rvShapeItems.layoutManager =
            LinearLayoutManager(activity, LinearLayoutManager.HORIZONTAL, false)
        binding.rvShapeItems.adapter = shapeAdapter

        val fillOpts = ColorStudioManager.getSavedColors(activity).map { SwatchOption.SolidColor(it) }
        fillSwatchAdapter = ColorSwatchAdapter(fillOpts) { opt ->
            when (opt) {
                is SwatchOption.SolidColor -> {
                    ColorStudioManager.recordRecentColor(activity, opt.colorInt)
                    viewModel.updateSelectedShape { it.copy(fillColor = opt.colorInt, useGradient = false) }
                }
                is SwatchOption.CustomGradient -> {
                    viewModel.updateSelectedShape { it.copy(useGradient = true, gradient = opt.config) }
                }
                else -> Unit
            }
        }
        binding.rvShapeFillSwatches.layoutManager =
            LinearLayoutManager(activity, LinearLayoutManager.HORIZONTAL, false)
        binding.rvShapeFillSwatches.adapter = fillSwatchAdapter

        val strokeOpts = ColorStudioManager.getSavedColors(activity).map { SwatchOption.SolidColor(it) }
        strokeSwatchAdapter = ColorSwatchAdapter(strokeOpts) { opt ->
            if (opt is SwatchOption.SolidColor) {
                ColorStudioManager.recordRecentColor(activity, opt.colorInt)
                viewModel.updateSelectedShape {
                    val width = if (it.strokeWidth <= 0f) 4f else it.strokeWidth
                    it.copy(strokeColor = opt.colorInt, strokeWidth = width, strokeUseGradient = false)
                }
            }
        }
        binding.rvShapeStrokeColors.layoutManager =
            LinearLayoutManager(activity, LinearLayoutManager.HORIZONTAL, false)
        binding.rvShapeStrokeColors.adapter = strokeSwatchAdapter
    }

    private fun setupListeners() {
        binding.btnShapeCancel.setOnClickListener { viewModel.closeActiveToolPanel(commit = false) }
        binding.btnShapeApply.setOnClickListener { viewModel.closeActiveToolPanel(commit = true) }

        binding.sliderShapeOpacityQuick.addOnChangeListener { _, value, fromUser ->
            if (fromUser && !suppressCallbacks) {
                viewModel.updateSelectedShape { it.copy(opacity = (value / 100f).coerceIn(0.1f, 1f)) }
            }
        }
        binding.sliderPolygonSides.addOnChangeListener { _, value, fromUser ->
            if (fromUser && !suppressCallbacks) {
                viewModel.updateSelectedShape { it.copy(polygonSides = value.roundToInt().coerceIn(3, 16)) }
            }
        }
        binding.sliderStarPoints.addOnChangeListener { _, value, fromUser ->
            if (fromUser && !suppressCallbacks) {
                viewModel.updateSelectedShape { it.copy(starPoints = value.roundToInt().coerceIn(3, 16)) }
            }
        }
        binding.sliderStarInnerRadius.addOnChangeListener { _, value, fromUser ->
            if (fromUser && !suppressCallbacks) {
                viewModel.updateSelectedShape { it.copy(starInnerRadiusRatio = (value / 100f).coerceIn(0.15f, 0.85f)) }
            }
        }

        // Fill
        binding.btnShapeFillSolid.setOnClickListener {
            viewModel.updateSelectedShape { it.copy(useGradient = false) }
        }
        binding.btnShapeFillGradient.setOnClickListener {
            viewModel.updateSelectedShape {
                it.copy(useGradient = true, gradient = it.gradient.copy(enabled = true))
            }
        }
        binding.btnShapeFillPicker.setOnClickListener {
            val cur = viewModel.uiState.value.selectedShapeLayer()?.fillColor ?: Color.WHITE
            ColorPickerDialogHelper.show(activity, cur) { chosen ->
                viewModel.updateSelectedShape { it.copy(fillColor = chosen, useGradient = false) }
                viewModel.bumpStudioRefresh()
            }
        }
        binding.btnShapeEyedropper.setOnClickListener {
            viewModel.toggleEyedropper(EyedropperTarget.SHAPE_FILL)
        }
        binding.btnShapeGradLinear.setOnClickListener {
            viewModel.updateSelectedShape {
                it.copy(useGradient = true, gradient = it.gradient.copy(enabled = true, isRadial = false, gradientType = GradientType.LINEAR))
            }
        }
        binding.btnShapeGradRadial.setOnClickListener {
            viewModel.updateSelectedShape {
                it.copy(useGradient = true, gradient = it.gradient.copy(enabled = true, isRadial = true, gradientType = GradientType.RADIAL))
            }
        }
        binding.btnShapeGradSweep.setOnClickListener {
            viewModel.updateSelectedShape {
                it.copy(useGradient = true, gradient = it.gradient.copy(enabled = true, isRadial = false, gradientType = GradientType.SWEEP))
            }
        }
        binding.btnShapeGradStop1.setOnClickListener { editGradStop(0) }
        binding.btnShapeGradStop2.setOnClickListener { editGradStop(1) }
        binding.sliderShapeGradAngle.addOnChangeListener { _, value, fromUser ->
            if (fromUser && !suppressCallbacks) {
                viewModel.updateSelectedShape {
                    it.copy(gradient = it.gradient.copy(angleDegrees = value))
                }
            }
        }
        binding.sliderShapeFillOpacity.addOnChangeListener { _, value, fromUser ->
            if (fromUser && !suppressCallbacks) {
                viewModel.updateSelectedShape { it.copy(fillOpacity = (value / 100f).coerceIn(0f, 1f)) }
            }
        }

        // Stroke
        binding.btnShapeStrokePicker.setOnClickListener {
            val cur = viewModel.uiState.value.selectedShapeLayer()?.strokeColor ?: Color.WHITE
            ColorPickerDialogHelper.show(activity, cur) { chosen ->
                viewModel.updateSelectedShape {
                    it.copy(strokeColor = chosen, strokeUseGradient = false, strokeWidth = if (it.strokeWidth <= 0f) 4f else it.strokeWidth)
                }
            }
        }
        binding.btnShapeStrokeGradientToggle.setOnClickListener {
            viewModel.updateSelectedShape {
                val width = if (it.strokeWidth <= 0f) 4f else it.strokeWidth
                it.copy(
                    strokeWidth = width,
                    strokeUseGradient = !it.strokeUseGradient,
                    strokeGradient = it.strokeGradient.copy(enabled = true)
                )
            }
        }
        binding.btnShapeStrokeSolid.setOnClickListener {
            viewModel.updateSelectedShape { it.copy(strokeStyle = StrokeStyleMode.SOLID) }
        }
        binding.btnShapeStrokeDashed.setOnClickListener {
            viewModel.updateSelectedShape { it.copy(strokeStyle = StrokeStyleMode.DASHED) }
        }
        binding.btnShapeStrokeDotted.setOnClickListener {
            viewModel.updateSelectedShape { it.copy(strokeStyle = StrokeStyleMode.DOTTED) }
        }
        binding.btnStrokeAlignCenter.setOnClickListener {
            viewModel.updateSelectedShape { it.copy(strokeAlignment = StrokeAlignment.CENTER) }
        }
        binding.btnStrokeAlignInside.setOnClickListener {
            viewModel.updateSelectedShape { it.copy(strokeAlignment = StrokeAlignment.INSIDE) }
        }
        binding.btnStrokeAlignOutside.setOnClickListener {
            viewModel.updateSelectedShape { it.copy(strokeAlignment = StrokeAlignment.OUTSIDE) }
        }
        binding.sliderShapeStrokeWidth.addOnChangeListener { _, value, fromUser ->
            if (fromUser && !suppressCallbacks) {
                viewModel.updateSelectedShape { it.copy(strokeWidth = value) }
            }
        }
        binding.sliderShapeStrokeOpacity.addOnChangeListener { _, value, fromUser ->
            if (fromUser && !suppressCallbacks) {
                viewModel.updateSelectedShape { it.copy(strokeOpacity = (value / 100f).coerceIn(0f, 1f)) }
            }
        }
        binding.sliderShapeCorner.addOnChangeListener { _, value, fromUser ->
            if (fromUser && !suppressCallbacks) {
                viewModel.updateSelectedShape { it.copy(cornerRadiusRatio = (value / 100f).coerceIn(0f, 1f)) }
            }
        }

        // Effects Sub-Tabs
        binding.tabShapeEffShadow.setOnClickListener { switchEffectTab(ShapeEffectTab.SHADOW) }
        binding.tabShapeEff3D.setOnClickListener { switchEffectTab(ShapeEffectTab.EXTRUDE_3D) }
        binding.tabShapeEffEmboss.setOnClickListener { switchEffectTab(ShapeEffectTab.EMBOSS) }
        binding.tabShapeEffBevel.setOnClickListener { switchEffectTab(ShapeEffectTab.BEVEL) }
        binding.tabShapeEffGlow.setOnClickListener { switchEffectTab(ShapeEffectTab.GLOW) }
        binding.tabShapeEffSurface.setOnClickListener { switchEffectTab(ShapeEffectTab.SURFACE) }

        // 4a. Shadow
        binding.btnShapeShadowToggle.setOnClickListener {
            viewModel.updateSelectedShape { it.copy(shadow = it.shadow.copy(enabled = !it.shadow.enabled)) }
        }
        binding.btnShapeShadowColor.setOnClickListener {
            val cur = viewModel.uiState.value.selectedShapeLayer()?.shadow?.colorInt ?: Color.BLACK
            ColorPickerDialogHelper.show(activity, cur, R.string.shadow_color) { chosen ->
                viewModel.updateSelectedShape { it.copy(shadow = it.shadow.copy(enabled = true, colorInt = chosen)) }
            }
        }
        binding.sliderShapeShadowBlur.addOnChangeListener { _, v, f ->
            if (f && !suppressCallbacks) {
                viewModel.updateSelectedShape { it.copy(shadow = it.shadow.copy(enabled = true, blurRadius = v)) }
            }
        }
        binding.sliderShapeShadowDist.addOnChangeListener { _, v, f ->
            if (f && !suppressCallbacks) {
                viewModel.updateSelectedShape { it.copy(shadow = it.shadow.copy(enabled = true, distance = v)) }
            }
        }
        binding.sliderShapeShadowAngle.addOnChangeListener { _, v, f ->
            if (f && !suppressCallbacks) {
                viewModel.updateSelectedShape { it.copy(shadow = it.shadow.copy(enabled = true, angleDegrees = v)) }
            }
        }
        binding.btnShapeInnerShadowToggle.setOnClickListener {
            viewModel.updateSelectedShape { it.copy(innerShadow = it.innerShadow.copy(enabled = !it.innerShadow.enabled)) }
        }
        binding.btnShapeInnerShadowColor.setOnClickListener {
            val cur = viewModel.uiState.value.selectedShapeLayer()?.innerShadow?.colorInt ?: Color.BLACK
            ColorPickerDialogHelper.show(activity, cur, R.string.shadow_color) { chosen ->
                viewModel.updateSelectedShape { it.copy(innerShadow = it.innerShadow.copy(enabled = true, colorInt = chosen)) }
            }
        }
        binding.sliderShapeInnerShadowBlur.addOnChangeListener { _, v, f ->
            if (f && !suppressCallbacks) {
                viewModel.updateSelectedShape { it.copy(innerShadow = it.innerShadow.copy(enabled = true, blurRadius = v)) }
            }
        }

        // 4b. 3D Extrusion & Perspective
        binding.btnShape3DToggle.setOnClickListener {
            viewModel.updateSelectedShape { it.copy(extrusion3d = it.extrusion3d.copy(enabled = !it.extrusion3d.enabled)) }
        }
        binding.btnShape3DColor.setOnClickListener {
            val cur = viewModel.uiState.value.selectedShapeLayer()?.extrusion3d?.colorInt ?: 0xFF7A1C38.toInt()
            ColorPickerDialogHelper.show(activity, cur, R.string.text3d_color) { chosen ->
                viewModel.updateSelectedShape { it.copy(extrusion3d = it.extrusion3d.copy(enabled = true, colorInt = chosen)) }
            }
        }
        binding.btnShape3DHighlightColor.setOnClickListener {
            val cur = viewModel.uiState.value.selectedShapeLayer()?.extrusion3d?.highlightColor ?: Color.WHITE
            ColorPickerDialogHelper.show(activity, cur, R.string.text3d_highlight_color) { chosen ->
                viewModel.updateSelectedShape {
                    it.copy(extrusion3d = it.extrusion3d.copy(enabled = true, highlightColor = chosen))
                }
            }
        }
        binding.sliderShape3DDepth.addOnChangeListener { _, v, f ->
            if (f && !suppressCallbacks) {
                viewModel.updateSelectedShape { it.copy(extrusion3d = it.extrusion3d.copy(enabled = true, depth = v)) }
            }
        }
        binding.sliderShape3DAngle.addOnChangeListener { _, v, f ->
            if (f && !suppressCallbacks) {
                viewModel.updateSelectedShape { it.copy(extrusion3d = it.extrusion3d.copy(enabled = true, angleDegrees = v)) }
            }
        }
        binding.sliderShape3DTiltX.addOnChangeListener { _, v, f ->
            if (f && !suppressCallbacks) {
                viewModel.updateSelectedShape {
                    it.copy(extrusion3d = it.extrusion3d.copy(enabled = true, perspectiveX = v))
                }
            }
        }
        binding.sliderShape3DHighlight.addOnChangeListener { _, v, f ->
            if (f && !suppressCallbacks) {
                viewModel.updateSelectedShape {
                    it.copy(extrusion3d = it.extrusion3d.copy(enabled = true, highlightIntensity = (v / 100f).coerceIn(0f, 1f)))
                }
            }
        }

        // 4c. Emboss / Engrave / Inner & Outer Shadow
        binding.btnShapeEmbossLightColor.setOnClickListener {
            val cur = viewModel.uiState.value.selectedShapeLayer()?.emboss?.highlightColor ?: Color.WHITE
            ColorPickerDialogHelper.show(activity, cur, R.string.emboss_highlight_color) { chosen ->
                viewModel.updateSelectedShape {
                    val mode = if (it.emboss.mode == ShapeEmbossMode.NONE) ShapeEmbossMode.EMBOSS else it.emboss.mode
                    it.copy(emboss = it.emboss.copy(mode = mode, highlightColor = chosen))
                }
            }
        }
        binding.btnShapeEmbossShadowColor.setOnClickListener {
            val cur = viewModel.uiState.value.selectedShapeLayer()?.emboss?.shadowColor ?: Color.BLACK
            ColorPickerDialogHelper.show(activity, cur, R.string.emboss_shadow_color) { chosen ->
                viewModel.updateSelectedShape {
                    val mode = if (it.emboss.mode == ShapeEmbossMode.NONE) ShapeEmbossMode.EMBOSS else it.emboss.mode
                    it.copy(emboss = it.emboss.copy(mode = mode, shadowColor = chosen))
                }
            }
        }
        binding.sliderShapeEmbossDepth.addOnChangeListener { _, v, f ->
            if (f && !suppressCallbacks) {
                viewModel.updateSelectedShape {
                    val mode = if (it.emboss.mode == ShapeEmbossMode.NONE) ShapeEmbossMode.EMBOSS else it.emboss.mode
                    it.copy(emboss = it.emboss.copy(mode = mode, depth = v))
                }
            }
        }
        binding.sliderShapeEmbossDir.addOnChangeListener { _, v, f ->
            if (f && !suppressCallbacks) {
                viewModel.updateSelectedShape {
                    val mode = if (it.emboss.mode == ShapeEmbossMode.NONE) ShapeEmbossMode.EMBOSS else it.emboss.mode
                    it.copy(emboss = it.emboss.copy(mode = mode, lightDirectionDegrees = v))
                }
            }
        }
        binding.sliderShapeEmbossIntensity.addOnChangeListener { _, v, f ->
            if (f && !suppressCallbacks) {
                viewModel.updateSelectedShape {
                    val mode = if (it.emboss.mode == ShapeEmbossMode.NONE) ShapeEmbossMode.EMBOSS else it.emboss.mode
                    it.copy(emboss = it.emboss.copy(mode = mode, lightIntensity = (v / 100f).coerceIn(0.05f, 1f)))
                }
            }
        }
        binding.sliderShapeEmbossRelief.addOnChangeListener { _, v, f ->
            if (f && !suppressCallbacks) {
                viewModel.updateSelectedShape {
                    val mode = if (it.emboss.mode == ShapeEmbossMode.NONE) ShapeEmbossMode.EMBOSS else it.emboss.mode
                    it.copy(emboss = it.emboss.copy(mode = mode, reliefStrength = (v / 100f).coerceIn(0.1f, 1f)))
                }
            }
        }

        // 4d. Bevel
        binding.btnShapeBevelToggle.setOnClickListener {
            viewModel.updateSelectedShape { it.copy(bevel = it.bevel.copy(enabled = !it.bevel.enabled)) }
        }
        binding.btnShapeBevelInner.setOnClickListener {
            viewModel.updateSelectedShape { it.copy(bevel = it.bevel.copy(enabled = true, isInnerBevel = true)) }
        }
        binding.btnShapeBevelOuter.setOnClickListener {
            viewModel.updateSelectedShape { it.copy(bevel = it.bevel.copy(enabled = true, isInnerBevel = false)) }
        }
        binding.sliderShapeBevelSize.addOnChangeListener { _, v, f ->
            if (f && !suppressCallbacks) {
                viewModel.updateSelectedShape { it.copy(bevel = it.bevel.copy(enabled = true, bevelSize = v)) }
            }
        }
        binding.sliderShapeBevelDepth.addOnChangeListener { _, v, f ->
            if (f && !suppressCallbacks) {
                viewModel.updateSelectedShape { it.copy(bevel = it.bevel.copy(enabled = true, bevelDepth = v)) }
            }
        }
        binding.sliderShapeBevelHighlight.addOnChangeListener { _, v, f ->
            if (f && !suppressCallbacks) {
                viewModel.updateSelectedShape {
                    it.copy(bevel = it.bevel.copy(enabled = true, highlightIntensity = (v / 100f).coerceIn(0f, 1f)))
                }
            }
        }

        // 4e. Inner & Outer Glow
        binding.btnShapeOuterGlowToggle.setOnClickListener {
            viewModel.updateSelectedShape { it.copy(glow = it.glow.copy(outerEnabled = !it.glow.outerEnabled)) }
        }
        binding.btnShapeOuterGlowColor.setOnClickListener {
            val cur = viewModel.uiState.value.selectedShapeLayer()?.glow?.outerColor ?: 0xFFFF525A.toInt()
            ColorPickerDialogHelper.show(activity, cur, R.string.shape_outer_color) { chosen ->
                viewModel.updateSelectedShape { it.copy(glow = it.glow.copy(outerEnabled = true, outerColor = chosen)) }
            }
        }
        binding.btnShapeInnerGlowToggle.setOnClickListener {
            viewModel.updateSelectedShape { it.copy(glow = it.glow.copy(innerEnabled = !it.glow.innerEnabled)) }
        }
        binding.btnShapeInnerGlowColor.setOnClickListener {
            val cur = viewModel.uiState.value.selectedShapeLayer()?.glow?.innerColor ?: Color.WHITE
            ColorPickerDialogHelper.show(activity, cur, R.string.shape_inner_color) { chosen ->
                viewModel.updateSelectedShape { it.copy(glow = it.glow.copy(innerEnabled = true, innerColor = chosen)) }
            }
        }
        binding.sliderShapeOuterGlowRadius.addOnChangeListener { _, v, f ->
            if (f && !suppressCallbacks) {
                viewModel.updateSelectedShape { it.copy(glow = it.glow.copy(outerEnabled = true, outerRadius = v)) }
            }
        }
        binding.sliderShapeInnerGlowRadius.addOnChangeListener { _, v, f ->
            if (f && !suppressCallbacks) {
                viewModel.updateSelectedShape { it.copy(glow = it.glow.copy(innerEnabled = true, innerRadius = v)) }
            }
        }

        // 4f. Surface Materials & Lighting
        binding.sliderShapeMetallic.addOnChangeListener { _, v, f ->
            if (f && !suppressCallbacks) {
                viewModel.updateSelectedShape { it.copy(surface = it.surface.copy(metallicIntensity = (v / 100f).coerceIn(0f, 1f))) }
            }
        }
        binding.sliderShapeGlass.addOnChangeListener { _, v, f ->
            if (f && !suppressCallbacks) {
                viewModel.updateSelectedShape { it.copy(surface = it.surface.copy(glassIntensity = (v / 100f).coerceIn(0f, 1f))) }
            }
        }
        binding.sliderShapeSoftLighting.addOnChangeListener { _, v, f ->
            if (f && !suppressCallbacks) {
                viewModel.updateSelectedShape { it.copy(surface = it.surface.copy(softLightingIntensity = (v / 100f).coerceIn(0f, 1f))) }
            }
        }
        binding.sliderShapeGradDepth.addOnChangeListener { _, v, f ->
            if (f && !suppressCallbacks) {
                viewModel.updateSelectedShape { it.copy(surface = it.surface.copy(gradientDepthIntensity = (v / 100f).coerceIn(0f, 1f))) }
            }
        }
        binding.sliderShapeHighlight.addOnChangeListener { _, v, f ->
            if (f && !suppressCallbacks) {
                viewModel.updateSelectedShape { it.copy(surface = it.surface.copy(highlightIntensity = (v / 100f).coerceIn(0f, 1f))) }
            }
        }
        binding.sliderShapeSurfaceDir.addOnChangeListener { _, v, f ->
            if (f && !suppressCallbacks) {
                viewModel.updateSelectedShape { it.copy(surface = it.surface.copy(directionalLightDegrees = v)) }
            }
        }
        binding.sliderShapeBlur.addOnChangeListener { _, v, f ->
            if (f && !suppressCallbacks) {
                viewModel.updateSelectedShape { it.copy(blurRadius = v.coerceIn(0f, 28f)) }
            }
        }
        binding.btnShapeSurfaceHighlightColor.setOnClickListener {
            val cur = viewModel.uiState.value.selectedShapeLayer()?.surface?.highlightColor ?: Color.WHITE
            ColorPickerDialogHelper.show(activity, cur, R.string.shape_highlight_color) { chosen ->
                viewModel.updateSelectedShape { it.copy(surface = it.surface.copy(highlightColor = chosen)) }
            }
        }

        // Transform
        binding.sliderShapeWidth.addOnChangeListener { _, v, f ->
            if (f && !suppressCallbacks) {
                viewModel.updateSelectedShape { it.copy(widthRatio = (v / 100f).coerceIn(0.06f, 0.95f)) }
            }
        }
        binding.sliderShapeHeight.addOnChangeListener { _, v, f ->
            if (f && !suppressCallbacks) {
                viewModel.updateSelectedShape { it.copy(heightRatio = (v / 100f).coerceIn(0.04f, 0.95f)) }
            }
        }
        binding.sliderShapeRotation.addOnChangeListener { _, v, f ->
            if (f && !suppressCallbacks) {
                viewModel.updateSelectedShape { it.copy(rotationDegrees = v) }
            }
        }
        binding.btnShapeCenterPos.setOnClickListener {
            viewModel.updateSelectedShape { it.copy(x = 0.5f, y = 0.5f) }
        }

        // Vector Drawing, Node Edit, SVG & Boolean Operations
        binding.btnVectorModeSelect.setOnClickListener { viewModel.setVectorToolMode(VectorToolMode.NONE) }
        binding.btnVectorModePen.setOnClickListener { viewModel.setVectorToolMode(VectorToolMode.PEN) }
        binding.btnVectorModeBezier.setOnClickListener { viewModel.setVectorToolMode(VectorToolMode.BEZIER) }
        binding.btnVectorModeFreehand.setOnClickListener { viewModel.setVectorToolMode(VectorToolMode.FREEHAND) }
        binding.btnVectorModeNodes.setOnClickListener { viewModel.setVectorToolMode(VectorToolMode.NODE_EDIT) }

        binding.btnVectorNodeModeToggle.setOnClickListener { viewModel.toggleVectorNodeMode() }
        binding.btnVectorClosePath.setOnClickListener { viewModel.toggleSelectedVectorClosed() }
        binding.btnVectorDeleteNode.setOnClickListener { viewModel.deleteSelectedVectorNode() }
        binding.btnVectorResetPath.setOnClickListener { viewModel.resetSelectedShapeCustomPath() }
        binding.btnSvgImport.setOnClickListener { onRequestImportSvg() }
        binding.btnSvgExport.setOnClickListener { onRequestExportSvg() }

        binding.btnBoolUnion.setOnClickListener { triggerBooleanOp(ShapeBooleanOp.UNION) }
        binding.btnBoolSubtract.setOnClickListener { triggerBooleanOp(ShapeBooleanOp.SUBTRACT) }
        binding.btnBoolIntersect.setOnClickListener { triggerBooleanOp(ShapeBooleanOp.INTERSECT) }
        binding.btnBoolExclude.setOnClickListener { triggerBooleanOp(ShapeBooleanOp.EXCLUDE) }
        binding.btnBoolCombine.setOnClickListener { triggerBooleanOp(ShapeBooleanOp.COMBINE) }
        binding.btnBoolSplit.setOnClickListener { triggerBooleanOp(ShapeBooleanOp.SPLIT) }
        binding.btnShapeGroup.setOnClickListener {
            if (!viewModel.groupActiveOrAdjacentShapes()) {
                Snackbar.make(binding.root, R.string.layer_min_two_for_group, Snackbar.LENGTH_SHORT).show()
            }
        }
        binding.btnShapeUngroup.setOnClickListener {
            viewModel.ungroupActiveShapeGroup()
        }
    }

    private fun triggerBooleanOp(op: ShapeBooleanOp) {
        val ok = viewModel.applyBooleanOperation(op)
        if (ok) {
            Snackbar.make(
                binding.root,
                activity.getString(R.string.shape_boolean_applied, activity.getString(op.labelRes)),
                Snackbar.LENGTH_SHORT
            ).show()
        } else {
            Snackbar.make(binding.root, R.string.shape_boolean_need_two, Snackbar.LENGTH_SHORT).show()
        }
    }

    private fun editGradStop(index: Int) {
        val shape = viewModel.uiState.value.selectedShapeLayer() ?: return
        val cols = shape.gradient.normalizedColors().toMutableList()
        val cur = cols.getOrElse(index) { Color.WHITE }
        ColorPickerDialogHelper.show(activity, cur) { chosen ->
            if (index < cols.size) cols[index] = chosen else cols.add(chosen)
            viewModel.updateSelectedShape {
                it.copy(useGradient = true, gradient = it.gradient.copy(enabled = true, colors = cols))
            }
        }
    }

    private fun switchTab(tab: ShapeTab) {
        activeTab = tab
        tabViews.forEach { (t, tv) -> stylePill(tv, t == tab) }
        binding.sectionShapePicker.visibility = if (tab == ShapeTab.SHAPES) View.VISIBLE else View.GONE
        binding.sectionShapeVector.visibility = if (tab == ShapeTab.VECTOR) View.VISIBLE else View.GONE
        binding.sectionShapeFill.visibility = if (tab == ShapeTab.FILL) View.VISIBLE else View.GONE
        binding.sectionShapeStroke.visibility = if (tab == ShapeTab.STROKE) View.VISIBLE else View.GONE
        binding.sectionShapeEffects.visibility = if (tab == ShapeTab.EFFECTS) View.VISIBLE else View.GONE
        binding.sectionShapeTransform.visibility = if (tab == ShapeTab.TRANSFORM) View.VISIBLE else View.GONE
        binding.scrollShapeBody.scrollTo(0, 0)
        tabViews[tab]?.let { pill ->
            binding.hsvShapeTabs.post {
                val targetX = (pill.left - binding.hsvShapeTabs.width / 3).coerceAtLeast(0)
                binding.hsvShapeTabs.smoothScrollTo(targetX, 0)
            }
        }
    }

    fun openForAction(actionId: ContextualToolActionId) {
        when (actionId) {
            ContextualToolActionId.SHP_SHAPE,
            ContextualToolActionId.SHP_OPACITY -> switchTab(ShapeTab.SHAPES)
            ContextualToolActionId.SHP_FILL -> {
                switchTab(ShapeTab.FILL)
                val shape = viewModel.uiState.value.selectedShapeLayer()
                if (shape != null && shape.useGradient) {
                    viewModel.updateSelectedShape { it.copy(useGradient = false) }
                }
            }
            ContextualToolActionId.SHP_GRADIENT -> {
                switchTab(ShapeTab.FILL)
                val shape = viewModel.uiState.value.selectedShapeLayer()
                if (shape != null && !shape.useGradient) {
                    viewModel.updateSelectedShape {
                        it.copy(useGradient = true, gradient = it.gradient.copy(enabled = true))
                    }
                }
            }
            ContextualToolActionId.SHP_STROKE -> switchTab(ShapeTab.STROKE)
            ContextualToolActionId.SHP_STROKE_WIDTH -> {
                switchTab(ShapeTab.STROKE)
                binding.scrollShapeBody.post {
                    binding.scrollShapeBody.smoothScrollTo(0, binding.sliderShapeStrokeWidth.top)
                }
            }
            ContextualToolActionId.SHP_SHADOW -> {
                switchTab(ShapeTab.EFFECTS)
                switchEffectTab(ShapeEffectTab.SHADOW)
            }
            ContextualToolActionId.SHP_SHADOW_COLOR -> {
                switchTab(ShapeTab.EFFECTS)
                switchEffectTab(ShapeEffectTab.SHADOW)
                val cur = viewModel.uiState.value.selectedShapeLayer()?.shadow?.colorInt ?: Color.BLACK
                ColorPickerDialogHelper.show(activity, cur, R.string.shadow_color) { chosen ->
                    viewModel.updateSelectedShape { it.copy(shadow = it.shadow.copy(enabled = true, colorInt = chosen)) }
                }
            }
            ContextualToolActionId.SHP_EMBOSS -> {
                switchTab(ShapeTab.EFFECTS)
                switchEffectTab(ShapeEffectTab.EMBOSS)
            }
            ContextualToolActionId.SHP_3D_DEPTH,
            ContextualToolActionId.SHP_EXTRUDE -> {
                switchTab(ShapeTab.EFFECTS)
                switchEffectTab(ShapeEffectTab.EXTRUDE_3D)
            }
            ContextualToolActionId.SHP_ROTATION,
            ContextualToolActionId.SHP_SIZE_POSITION -> switchTab(ShapeTab.TRANSFORM)
            else -> switchTab(ShapeTab.SHAPES)
        }
    }

    private fun switchEffectTab(tab: ShapeEffectTab) {
        activeEffectTab = tab
        stylePill(binding.tabShapeEffShadow, tab == ShapeEffectTab.SHADOW)
        stylePill(binding.tabShapeEff3D, tab == ShapeEffectTab.EXTRUDE_3D)
        stylePill(binding.tabShapeEffEmboss, tab == ShapeEffectTab.EMBOSS)
        stylePill(binding.tabShapeEffBevel, tab == ShapeEffectTab.BEVEL)
        stylePill(binding.tabShapeEffGlow, tab == ShapeEffectTab.GLOW)
        stylePill(binding.tabShapeEffSurface, tab == ShapeEffectTab.SURFACE)

        binding.subShapeShadow.visibility = if (tab == ShapeEffectTab.SHADOW) View.VISIBLE else View.GONE
        binding.subShape3D.visibility = if (tab == ShapeEffectTab.EXTRUDE_3D) View.VISIBLE else View.GONE
        binding.subShapeEmboss.visibility = if (tab == ShapeEffectTab.EMBOSS) View.VISIBLE else View.GONE
        binding.subShapeBevel.visibility = if (tab == ShapeEffectTab.BEVEL) View.VISIBLE else View.GONE
        binding.subShapeGlow.visibility = if (tab == ShapeEffectTab.GLOW) View.VISIBLE else View.GONE
        binding.subShapeSurface.visibility = if (tab == ShapeEffectTab.SURFACE) View.VISIBLE else View.GONE
    }

    private fun selectCategory(category: ShapeCategory) {
        activeCategory = category
        catViews.forEach { (c, tv) -> stylePill(tv, c == category) }
        val filtered = ShapeType.entries.filter { it.category == category }
        val activeType = viewModel.uiState.value.selectedShapeLayer()?.type
        shapeAdapter.submitShapes(filtered, activeType)
    }

    fun render(state: EditorUiState) {
        val shape = state.selectedShapeLayer()

        val filtered = ShapeType.entries.filter { it.category == activeCategory }
        shapeAdapter.submitShapes(filtered, shape?.type)

        val savedSwatches = ColorStudioManager.getSavedColors(activity).map { SwatchOption.SolidColor(it) }
        val gradSwatches = ColorStudioManager.getSavedGradients(activity).map { SwatchOption.CustomGradient(it) }

        suppressCallbacks = true
        try {
            // Vector draw mode pills always reflect active tool mode even before shape creation
            stylePill(binding.btnVectorModeSelect, state.vectorToolMode == VectorToolMode.NONE)
            stylePill(binding.btnVectorModePen, state.vectorToolMode == VectorToolMode.PEN)
            stylePill(binding.btnVectorModeBezier, state.vectorToolMode == VectorToolMode.BEZIER)
            stylePill(binding.btnVectorModeFreehand, state.vectorToolMode == VectorToolMode.FREEHAND)
            stylePill(binding.btnVectorModeNodes, state.vectorToolMode == VectorToolMode.NODE_EDIT)

            if (shape != null) {
                val opPct = (shape.opacity * 100f).roundToInt().coerceIn(10, 100)
                binding.sliderShapeOpacityQuick.setSnappedValue(opPct.toFloat())
                binding.tvShapeOpacityQuickVal.text = "${opPct}%"

                val isPolygon = shape.type in setOf(ShapeType.TRIANGLE, ShapeType.PENTAGON, ShapeType.HEXAGON, ShapeType.OCTAGON)
                val isStar = shape.type == ShapeType.STAR
                binding.groupShapePolygonParams.visibility = if (isPolygon) View.VISIBLE else View.GONE
                binding.groupShapeStarParams.visibility = if (isStar) View.VISIBLE else View.GONE
                if (isPolygon) {
                    val sides = shape.polygonSides.coerceIn(3, 16)
                    binding.sliderPolygonSides.setSnappedValue(sides.toFloat())
                    binding.tvPolygonSidesVal.text = "$sides"
                }
                if (isStar) {
                    val pts = shape.starPoints.coerceIn(3, 16)
                    val innerPct = (shape.starInnerRadiusRatio * 100f).roundToInt().coerceIn(15, 85)
                    binding.sliderStarPoints.setSnappedValue(pts.toFloat())
                    binding.tvStarPointsVal.text = "$pts"
                    binding.sliderStarInnerRadius.setSnappedValue(innerPct.toFloat())
                    binding.tvStarInnerRadiusVal.text = "${innerPct}%"
                }

                stylePill(binding.btnShapeFillSolid, !shape.useGradient)
                stylePill(binding.btnShapeFillGradient, shape.useGradient)
                stylePill(binding.btnShapeEyedropper, state.isEyedropperActive && state.eyedropperTarget == EyedropperTarget.SHAPE_FILL)
                binding.groupShapeGradExtra.visibility = if (shape.useGradient) View.VISIBLE else View.GONE
                if (shape.useGradient) {
                    fillSwatchAdapter.submitOptions(gradSwatches, SwatchOption.CustomGradient(shape.gradient))
                } else {
                    fillSwatchAdapter.submitOptions(savedSwatches, SwatchOption.SolidColor(shape.fillColor))
                }
                val fgType = shape.gradient.effectiveGradientType()
                stylePill(binding.btnShapeGradLinear, fgType == GradientType.LINEAR)
                stylePill(binding.btnShapeGradRadial, fgType == GradientType.RADIAL)
                stylePill(binding.btnShapeGradSweep, fgType == GradientType.SWEEP)
                binding.sliderShapeGradAngle.setSnappedValue(shape.gradient.angleDegrees)
                binding.tvShapeGradAngleVal.text = "${shape.gradient.angleDegrees.roundToInt()}°"
                val fillOpPct = (shape.fillOpacity * 100f).roundToInt().coerceIn(0, 100)
                binding.sliderShapeFillOpacity.setSnappedValue(fillOpPct.toFloat())
                binding.tvShapeFillOpacityVal.text = "${fillOpPct}%"

                // Stroke
                strokeSwatchAdapter.submitOptions(savedSwatches, SwatchOption.SolidColor(shape.strokeColor))
                stylePill(binding.btnShapeStrokeGradientToggle, shape.strokeUseGradient)
                stylePill(binding.btnShapeStrokeSolid, shape.strokeStyle == StrokeStyleMode.SOLID)
                stylePill(binding.btnShapeStrokeDashed, shape.strokeStyle == StrokeStyleMode.DASHED)
                stylePill(binding.btnShapeStrokeDotted, shape.strokeStyle == StrokeStyleMode.DOTTED)
                stylePill(binding.btnStrokeAlignCenter, shape.strokeAlignment == StrokeAlignment.CENTER)
                stylePill(binding.btnStrokeAlignInside, shape.strokeAlignment == StrokeAlignment.INSIDE)
                stylePill(binding.btnStrokeAlignOutside, shape.strokeAlignment == StrokeAlignment.OUTSIDE)
                binding.sliderShapeStrokeWidth.setSnappedValue(shape.strokeWidth)
                binding.tvShapeStrokeWidthVal.text = "${shape.strokeWidth.roundToInt()}px"
                val stOpPct = (shape.strokeOpacity * 100f).roundToInt().coerceIn(0, 100)
                binding.sliderShapeStrokeOpacity.setSnappedValue(stOpPct.toFloat())
                binding.tvShapeStrokeOpacityVal.text = "${stOpPct}%"
                val cornerPct = (shape.cornerRadiusRatio * 100f).roundToInt().coerceIn(0, 100)
                binding.sliderShapeCorner.setSnappedValue(cornerPct.toFloat())
                binding.tvShapeCornerVal.text = "${cornerPct}%"

                // Effects: Shadow & Inner Shadow
                stylePill(binding.btnShapeShadowToggle, shape.shadow.enabled)
                binding.sliderShapeShadowBlur.setSnappedValue(shape.shadow.blurRadius)
                binding.tvShapeShadowBlurVal.text = "${shape.shadow.blurRadius.roundToInt()}"
                binding.sliderShapeShadowDist.setSnappedValue(shape.shadow.distance)
                binding.tvShapeShadowDistVal.text = "${shape.shadow.distance.roundToInt()}"
                binding.sliderShapeShadowAngle.setSnappedValue(shape.shadow.angleDegrees)
                binding.tvShapeShadowAngleVal.text = "${shape.shadow.angleDegrees.roundToInt()}°"
                stylePill(binding.btnShapeInnerShadowToggle, shape.innerShadow.enabled)
                binding.sliderShapeInnerShadowBlur.setSnappedValue(shape.innerShadow.blurRadius.coerceIn(0f, 28f))
                binding.tvShapeInnerShadowBlurVal.text = "${shape.innerShadow.blurRadius.roundToInt()}"

                // Effects: 3D
                stylePill(binding.btnShape3DToggle, shape.extrusion3d.enabled)
                binding.sliderShape3DDepth.setSnappedValue(shape.extrusion3d.depth)
                binding.tvShape3DDepthVal.text = "${shape.extrusion3d.depth.roundToInt()}"
                binding.sliderShape3DAngle.setSnappedValue(shape.extrusion3d.angleDegrees)
                binding.tvShape3DAngleVal.text = "${shape.extrusion3d.angleDegrees.roundToInt()}°"
                binding.sliderShape3DTiltX.setSnappedValue(shape.extrusion3d.perspectiveX)
                binding.tvShape3DTiltXVal.text = "${shape.extrusion3d.perspectiveX.roundToInt()}°"
                val hi3dPct = (shape.extrusion3d.highlightIntensity * 100f).roundToInt().coerceIn(0, 100)
                binding.sliderShape3DHighlight.setSnappedValue(hi3dPct.toFloat())
                binding.tvShape3DHighlightVal.text = "${hi3dPct}%"

                // Effects: Emboss
                embossModeViews.forEach { (m, tv) -> stylePill(tv, shape.emboss.mode == m) }
                binding.sliderShapeEmbossDepth.setSnappedValue(shape.emboss.depth)
                binding.tvShapeEmbossDepthVal.text = "${shape.emboss.depth.roundToInt()}"
                binding.sliderShapeEmbossDir.setSnappedValue(shape.emboss.lightDirectionDegrees)
                binding.tvShapeEmbossDirVal.text = "${shape.emboss.lightDirectionDegrees.roundToInt()}°"
                val embIntPct = (shape.emboss.lightIntensity * 100f).roundToInt().coerceIn(5, 100)
                binding.sliderShapeEmbossIntensity.setSnappedValue(embIntPct.toFloat())
                binding.tvShapeEmbossIntensityVal.text = "${embIntPct}%"
                val embRelPct = (shape.emboss.reliefStrength * 100f).roundToInt().coerceIn(10, 100)
                binding.sliderShapeEmbossRelief.setSnappedValue(embRelPct.toFloat())
                binding.tvShapeEmbossReliefVal.text = "${embRelPct}%"

                // Effects: Bevel
                stylePill(binding.btnShapeBevelToggle, shape.bevel.enabled)
                stylePill(binding.btnShapeBevelInner, shape.bevel.enabled && shape.bevel.isInnerBevel)
                stylePill(binding.btnShapeBevelOuter, shape.bevel.enabled && !shape.bevel.isInnerBevel)
                binding.sliderShapeBevelSize.setSnappedValue(shape.bevel.bevelSize)
                binding.tvShapeBevelSizeVal.text = "${shape.bevel.bevelSize.roundToInt()}"
                binding.sliderShapeBevelDepth.setSnappedValue(shape.bevel.bevelDepth)
                binding.tvShapeBevelDepthVal.text = "${shape.bevel.bevelDepth.roundToInt()}"
                val bevHiPct = (shape.bevel.highlightIntensity * 100f).roundToInt().coerceIn(0, 100)
                binding.sliderShapeBevelHighlight.setSnappedValue(bevHiPct.toFloat())
                binding.tvShapeBevelHighlightVal.text = "${bevHiPct}%"

                // Effects: Glow
                stylePill(binding.btnShapeOuterGlowToggle, shape.glow.outerEnabled)
                stylePill(binding.btnShapeInnerGlowToggle, shape.glow.innerEnabled)
                binding.sliderShapeOuterGlowRadius.setSnappedValue(shape.glow.outerRadius)
                binding.tvShapeOuterGlowVal.text = "${shape.glow.outerRadius.roundToInt()}"
                binding.sliderShapeInnerGlowRadius.setSnappedValue(shape.glow.innerRadius)
                binding.tvShapeInnerGlowVal.text = "${shape.glow.innerRadius.roundToInt()}"

                // Effects: Surface Materials, Lighting & Blur
                val metPct = (shape.surface.metallicIntensity * 100f).roundToInt().coerceIn(0, 100)
                val glsPct = (shape.surface.glassIntensity * 100f).roundToInt().coerceIn(0, 100)
                val softPct = (shape.surface.softLightingIntensity * 100f).roundToInt().coerceIn(0, 100)
                val gradDPct = (shape.surface.gradientDepthIntensity * 100f).roundToInt().coerceIn(0, 100)
                val hiSurfPct = (shape.surface.highlightIntensity * 100f).roundToInt().coerceIn(0, 100)
                binding.sliderShapeMetallic.setSnappedValue(metPct.toFloat())
                binding.tvShapeMetallicVal.text = "${metPct}%"
                binding.sliderShapeGlass.setSnappedValue(glsPct.toFloat())
                binding.tvShapeGlassVal.text = "${glsPct}%"
                binding.sliderShapeSoftLighting.setSnappedValue(softPct.toFloat())
                binding.tvShapeSoftLightingVal.text = "${softPct}%"
                binding.sliderShapeGradDepth.setSnappedValue(gradDPct.toFloat())
                binding.tvShapeGradDepthVal.text = "${gradDPct}%"
                binding.sliderShapeHighlight.setSnappedValue(hiSurfPct.toFloat())
                binding.tvShapeHighlightVal.text = "${hiSurfPct}%"
                binding.sliderShapeSurfaceDir.setSnappedValue(shape.surface.directionalLightDegrees)
                binding.tvShapeSurfaceDirVal.text = "${shape.surface.directionalLightDegrees.roundToInt()}°"
                binding.sliderShapeBlur.setSnappedValue(shape.blurRadius.coerceIn(0f, 28f))
                binding.tvShapeBlurVal.text = "${shape.blurRadius.roundToInt()}"

                // Transform
                val wPct = (shape.widthRatio * 100f).roundToInt().coerceIn(6, 95)
                val hPct = (shape.heightRatio * 100f).roundToInt().coerceIn(4, 95)
                binding.sliderShapeWidth.setSnappedValue(wPct.toFloat())
                binding.tvShapeWidthVal.text = "${wPct}%"
                binding.sliderShapeHeight.setSnappedValue(hPct.toFloat())
                binding.tvShapeHeightVal.text = "${hPct}%"
                binding.sliderShapeRotation.setSnappedValue(shape.rotationDegrees)
                binding.tvShapeRotationVal.text = "${shape.rotationDegrees.roundToInt()}°"
            } else {
                binding.groupShapePolygonParams.visibility = View.GONE
                binding.groupShapeStarParams.visibility = View.GONE
            }
        } finally {
            suppressCallbacks = false
        }
    }

    private fun createPill(label: String, dp: Float): TextView {
        return TextView(activity).apply {
            text = label
            textSize = 11f
            gravity = Gravity.CENTER
            setPadding((11 * dp).roundToInt(), 0, (11 * dp).roundToInt(), 0)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                (28 * dp).roundToInt()
            ).apply {
                marginEnd = (6 * dp).roundToInt()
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
}
