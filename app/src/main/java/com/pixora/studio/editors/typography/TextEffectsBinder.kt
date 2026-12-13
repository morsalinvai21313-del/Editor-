package com.pixora.studio.editors.typography

import android.graphics.Color
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.LinearLayoutManager
import com.pixora.studio.R
import com.pixora.studio.databinding.PanelTextBinding
import com.pixora.studio.managers.ColorStudioManager
import com.pixora.studio.models.StrokeStyleMode
import com.pixora.studio.models.TextBackgroundShape
import com.pixora.studio.models.TextEmbossMode
import com.pixora.studio.models.TextOverlayLayer
import com.pixora.studio.models.TextShadowMode
import com.pixora.studio.models.TextStrokeLayer
import com.pixora.studio.dialogs.ColorPickerDialogHelper
import com.pixora.studio.editors.EditorViewModel
import com.pixora.studio.adapters.ColorSwatchAdapter
import com.pixora.studio.adapters.SwatchOption
import com.pixora.studio.utilities.setSnappedValue
import kotlin.math.roundToInt

class TextEffectsBinder(
    private val activity: AppCompatActivity,
    private val binding: PanelTextBinding,
    private val viewModel: EditorViewModel,
    private val suppressCheck: () -> Boolean
) {

    private val bgShapePills = mutableMapOf<TextBackgroundShape, TextView>()
    private val embossModePills = mutableMapOf<TextEmbossMode, TextView>()

    private lateinit var bgColorAdapter: ColorSwatchAdapter
    private lateinit var shadowColorAdapter: ColorSwatchAdapter
    private lateinit var outlineColorAdapter: ColorSwatchAdapter
    private lateinit var glowColorAdapter: ColorSwatchAdapter

    fun setup() {
        setupBackgroundSection()
        setupShadowSection()
        setup3DSection()
        setupEmbossSection()
        setupOutlineGlowSections()
    }

    private fun setupBackgroundSection() {
        val bg = binding.sectionBg
        val dp = activity.resources.displayMetrics.density
        bg.layoutBgShapePills.removeAllViews()
        TextBackgroundShape.entries.forEach { shape ->
            val tv = createPill(activity.getString(shape.labelRes), dp)
            tv.setOnClickListener {
                viewModel.updateSelectedTextBackground { it.copy(shape = shape) }
            }
            bgShapePills[shape] = tv
            bg.layoutBgShapePills.addView(tv)
        }

        val swatches = ColorStudioManager.getSavedColors(activity).map { SwatchOption.SolidColor(it) }
        bgColorAdapter = ColorSwatchAdapter(swatches) { opt ->
            when (opt) {
                is SwatchOption.SolidColor -> {
                    viewModel.updateSelectedTextBackground {
                        val nextShape = if (it.shape == TextBackgroundShape.NONE) TextBackgroundShape.ROUNDED_RECT else it.shape
                        it.copy(shape = nextShape, solidColor = opt.colorInt, useGradient = false)
                    }
                }
                is SwatchOption.CustomGradient -> {
                    viewModel.updateSelectedTextBackground {
                        val nextShape = if (it.shape == TextBackgroundShape.NONE) TextBackgroundShape.ROUNDED_RECT else it.shape
                        it.copy(shape = nextShape, useGradient = true, gradient = opt.config)
                    }
                }
                else -> Unit
            }
        }
        bg.rvTextBgColors.layoutManager = LinearLayoutManager(activity, LinearLayoutManager.HORIZONTAL, false)
        bg.rvTextBgColors.adapter = bgColorAdapter

        bg.btnBgColorPicker.setOnClickListener {
            val cur = viewModel.uiState.value.selectedTextLayer()?.background?.solidColor ?: Color.BLACK
            ColorPickerDialogHelper.show(activity, cur) { chosen ->
                viewModel.updateSelectedTextBackground {
                    val nextShape = if (it.shape == TextBackgroundShape.NONE) TextBackgroundShape.ROUNDED_RECT else it.shape
                    it.copy(shape = nextShape, solidColor = chosen, useGradient = false)
                }
            }
        }
        bg.btnBgGradientToggle.setOnClickListener {
            viewModel.updateSelectedTextBackground {
                val nextShape = if (it.shape == TextBackgroundShape.NONE) TextBackgroundShape.ROUNDED_RECT else it.shape
                it.copy(shape = nextShape, useGradient = !it.useGradient, gradient = it.gradient.copy(enabled = true))
            }
        }
        bg.btnBgBorderColor.setOnClickListener {
            val cur = viewModel.uiState.value.selectedTextLayer()?.background?.borderColor ?: Color.WHITE
            ColorPickerDialogHelper.show(activity, cur) { chosen ->
                viewModel.updateSelectedTextBackground {
                    it.copy(borderColor = chosen, borderWidth = if (it.borderWidth <= 0f) 3f else it.borderWidth)
                }
            }
        }
        bg.btnBgBorderStyle.setOnClickListener {
            viewModel.updateSelectedTextBackground { style ->
                val next = when (style.borderStyle) {
                    StrokeStyleMode.SOLID -> StrokeStyleMode.DASHED
                    StrokeStyleMode.DASHED -> StrokeStyleMode.DOTTED
                    StrokeStyleMode.DOTTED -> StrokeStyleMode.SOLID
                }
                style.copy(borderStyle = next)
            }
        }
        bg.btnBgShadowToggle.setOnClickListener {
            viewModel.updateSelectedTextBackground { it.copy(shadowEnabled = !it.shadowEnabled) }
        }

        bg.sliderTextBgOpacity.addOnChangeListener { _, v, f ->
            if (f && !suppressCheck()) viewModel.updateSelectedTextBackground { it.copy(opacity = v / 100f) }
        }
        bg.sliderTextBgRadius.addOnChangeListener { _, v, f ->
            if (f && !suppressCheck()) viewModel.updateSelectedTextBackground { it.copy(cornerRadiusDp = v) }
        }
        bg.sliderTextBgPadding.addOnChangeListener { _, v, f ->
            if (f && !suppressCheck()) viewModel.updateSelectedTextBackground { it.copy(paddingDp = v) }
        }
        bg.sliderTextBgBorderWidth.addOnChangeListener { _, v, f ->
            if (f && !suppressCheck()) viewModel.updateSelectedTextBackground { it.copy(borderWidth = v) }
        }
        bg.sliderTextBgRotation.addOnChangeListener { _, v, f ->
            if (f && !suppressCheck()) viewModel.updateSelectedTextBackground { it.copy(rotationOffsetDegrees = v) }
        }
    }

    private fun setupShadowSection() {
        val sh = binding.sectionShadow
        val swatches = ColorStudioManager.getSavedColors(activity).map { SwatchOption.SolidColor(it) }
        shadowColorAdapter = ColorSwatchAdapter(swatches) { opt ->
            if (opt is SwatchOption.SolidColor) {
                viewModel.updateSelectedTextShadow { it.copy(enabled = true, colorInt = opt.colorInt) }
            }
        }
        sh.rvShadowColors.layoutManager = LinearLayoutManager(activity, LinearLayoutManager.HORIZONTAL, false)
        sh.rvShadowColors.adapter = shadowColorAdapter

        sh.btnShadowEnable.setOnClickListener {
            viewModel.updateSelectedTextShadow { it.copy(enabled = !it.enabled) }
        }
        sh.btnShadowModeSoft.setOnClickListener {
            viewModel.updateSelectedTextShadow { it.copy(enabled = true, mode = TextShadowMode.SOFT_OUTER) }
        }
        sh.btnShadowModeHard.setOnClickListener {
            viewModel.updateSelectedTextShadow { it.copy(enabled = true, mode = TextShadowMode.HARD_OUTER) }
        }
        sh.btnShadowModeInner.setOnClickListener {
            viewModel.updateSelectedTextShadow { it.copy(enabled = true, mode = TextShadowMode.INNER, innerEnabled = true) }
        }
        sh.btnShadowColorPicker.setOnClickListener {
            val cur = viewModel.uiState.value.selectedTextLayer()?.shadow?.colorInt ?: Color.BLACK
            ColorPickerDialogHelper.show(activity, cur, R.string.shadow_color) { chosen ->
                viewModel.updateSelectedTextShadow { it.copy(enabled = true, colorInt = chosen) }
            }
        }
        sh.sliderShadowOpacity.addOnChangeListener { _, v, f ->
            if (f && !suppressCheck()) viewModel.updateSelectedTextShadow { it.copy(enabled = true, opacity = v / 100f) }
        }
        sh.sliderShadowBlur.addOnChangeListener { _, v, f ->
            if (f && !suppressCheck()) viewModel.updateSelectedTextShadow { it.copy(enabled = true, blurRadius = v) }
        }
        sh.sliderShadowDistance.addOnChangeListener { _, v, f ->
            if (f && !suppressCheck()) viewModel.updateSelectedTextShadow { it.copy(enabled = true, distance = v) }
        }
        sh.sliderShadowAngle.addOnChangeListener { _, v, f ->
            if (f && !suppressCheck()) viewModel.updateSelectedTextShadow { it.copy(enabled = true, angleDegrees = v) }
        }
        sh.sliderShadowSpread.addOnChangeListener { _, v, f ->
            if (f && !suppressCheck()) viewModel.updateSelectedTextShadow { it.copy(enabled = true, spread = v) }
        }
        sh.btnInnerShadowEnable.setOnClickListener {
            viewModel.updateSelectedTextShadow { it.copy(innerEnabled = !it.innerEnabled) }
        }
        sh.btnInnerShadowColor.setOnClickListener {
            val cur = viewModel.uiState.value.selectedTextLayer()?.shadow?.innerColorInt ?: Color.BLACK
            ColorPickerDialogHelper.show(activity, cur, R.string.shadow_color) { chosen ->
                viewModel.updateSelectedTextShadow { it.copy(innerEnabled = true, innerColorInt = chosen) }
            }
        }
        sh.sliderInnerShadowBlur.addOnChangeListener { _, v, f ->
            if (f && !suppressCheck()) viewModel.updateSelectedTextShadow { it.copy(innerEnabled = true, innerBlurRadius = v) }
        }
        sh.sliderInnerShadowDist.addOnChangeListener { _, v, f ->
            if (f && !suppressCheck()) viewModel.updateSelectedTextShadow { it.copy(innerEnabled = true, innerDistance = v) }
        }
    }

    private fun setup3DSection() {
        val t3d = binding.section3D
        t3d.btn3DEnable.setOnClickListener {
            viewModel.updateSelectedText3D { it.copy(enabled = !it.enabled) }
        }
        t3d.btn3DShadowToggle.setOnClickListener {
            viewModel.updateSelectedText3D { it.copy(enabled = true, shadowEnabled = !it.shadowEnabled) }
        }
        t3d.btn3DExtrudeColor.setOnClickListener {
            val cur = viewModel.uiState.value.selectedTextLayer()?.extrusion3d?.colorInt ?: 0xFF7A1C38.toInt()
            ColorPickerDialogHelper.show(activity, cur, R.string.text3d_color) { chosen ->
                viewModel.updateSelectedText3D { it.copy(enabled = true, colorInt = chosen) }
            }
        }
        t3d.btn3DHighlightColor.setOnClickListener {
            val cur = viewModel.uiState.value.selectedTextLayer()?.extrusion3d?.highlightColor ?: Color.WHITE
            ColorPickerDialogHelper.show(activity, cur, R.string.text3d_highlight_color) { chosen ->
                viewModel.updateSelectedText3D { it.copy(enabled = true, highlightColor = chosen) }
            }
        }
        t3d.slider3DDepth.addOnChangeListener { _, v, f ->
            if (f && !suppressCheck()) viewModel.updateSelectedText3D { it.copy(enabled = true, depth = v) }
        }
        t3d.slider3DAngle.addOnChangeListener { _, v, f ->
            if (f && !suppressCheck()) viewModel.updateSelectedText3D { it.copy(enabled = true, angleDegrees = v) }
        }
        t3d.slider3DHighlight.addOnChangeListener { _, v, f ->
            if (f && !suppressCheck()) viewModel.updateSelectedText3D { it.copy(enabled = true, highlightIntensity = v / 100f) }
        }
        t3d.slider3DPerspX.addOnChangeListener { _, v, f ->
            if (f && !suppressCheck()) viewModel.updateSelectedText3D { it.copy(enabled = true, perspectiveX = v) }
        }
        t3d.slider3DPerspY.addOnChangeListener { _, v, f ->
            if (f && !suppressCheck()) viewModel.updateSelectedText3D { it.copy(enabled = true, perspectiveY = v) }
        }
    }

    private fun setupEmbossSection() {
        val em = binding.sectionEmboss
        val dp = activity.resources.displayMetrics.density
        em.layoutEmbossModePills.removeAllViews()
        TextEmbossMode.entries.forEach { mode ->
            val tv = createPill(activity.getString(mode.labelRes), dp)
            tv.setOnClickListener {
                viewModel.updateSelectedTextEmboss { it.copy(mode = mode) }
            }
            embossModePills[mode] = tv
            em.layoutEmbossModePills.addView(tv)
        }
        em.btnEmbossHighlightColor.setOnClickListener {
            val cur = viewModel.uiState.value.selectedTextLayer()?.emboss?.highlightColor ?: Color.WHITE
            ColorPickerDialogHelper.show(activity, cur, R.string.emboss_highlight_color) { chosen ->
                viewModel.updateSelectedTextEmboss {
                    val m = if (it.mode == TextEmbossMode.NONE) TextEmbossMode.EMBOSS else it.mode
                    it.copy(mode = m, highlightColor = chosen)
                }
            }
        }
        em.btnEmbossShadowColor.setOnClickListener {
            val cur = viewModel.uiState.value.selectedTextLayer()?.emboss?.shadowColor ?: Color.BLACK
            ColorPickerDialogHelper.show(activity, cur, R.string.emboss_shadow_color) { chosen ->
                viewModel.updateSelectedTextEmboss {
                    val m = if (it.mode == TextEmbossMode.NONE) TextEmbossMode.EMBOSS else it.mode
                    it.copy(mode = m, shadowColor = chosen)
                }
            }
        }
        em.sliderEmbossAngle.addOnChangeListener { _, v, f ->
            if (f && !suppressCheck()) viewModel.updateSelectedTextEmboss {
                val m = if (it.mode == TextEmbossMode.NONE) TextEmbossMode.EMBOSS else it.mode
                it.copy(mode = m, directionDegrees = v)
            }
        }
        em.sliderEmbossIntensity.addOnChangeListener { _, v, f ->
            if (f && !suppressCheck()) viewModel.updateSelectedTextEmboss {
                val m = if (it.mode == TextEmbossMode.NONE) TextEmbossMode.EMBOSS else it.mode
                it.copy(mode = m, intensity = v / 100f)
            }
        }
        em.sliderEmbossDepth.addOnChangeListener { _, v, f ->
            if (f && !suppressCheck()) viewModel.updateSelectedTextEmboss {
                val m = if (it.mode == TextEmbossMode.NONE) TextEmbossMode.EMBOSS else it.mode
                it.copy(mode = m, depth = v)
            }
        }
        em.sliderEmbossRelief.addOnChangeListener { _, v, f ->
            if (f && !suppressCheck()) viewModel.updateSelectedTextEmboss {
                val m = if (it.mode == TextEmbossMode.NONE) TextEmbossMode.EMBOSS else it.mode
                it.copy(mode = m, reliefStrength = v / 100f)
            }
        }
        em.sliderEmbossContrast.addOnChangeListener { _, v, f ->
            if (f && !suppressCheck()) viewModel.updateSelectedTextEmboss {
                val m = if (it.mode == TextEmbossMode.NONE) TextEmbossMode.EMBOSS else it.mode
                it.copy(mode = m, surfaceContrast = v / 100f)
            }
        }
    }

    private fun setupOutlineGlowSections() {
        val og = binding.sectionOutlineGlow
        val swatches = ColorStudioManager.getSavedColors(activity).map { SwatchOption.SolidColor(it) }

        outlineColorAdapter = ColorSwatchAdapter(swatches) { opt ->
            when (opt) {
                is SwatchOption.SolidColor -> viewModel.updateSelectedTextOutline {
                    it.copy(enabled = true, colorInt = opt.colorInt, useGradient = false)
                }
                is SwatchOption.CustomGradient -> viewModel.updateSelectedTextOutline {
                    it.copy(enabled = true, useGradient = true, gradient = opt.config)
                }
                else -> Unit
            }
        }
        og.rvOutlineColors.layoutManager = LinearLayoutManager(activity, LinearLayoutManager.HORIZONTAL, false)
        og.rvOutlineColors.adapter = outlineColorAdapter

        og.btnOutlineEnable.setOnClickListener {
            viewModel.updateSelectedTextOutline { it.copy(enabled = !it.enabled) }
        }
        og.btnOutlineGradientToggle.setOnClickListener {
            viewModel.updateSelectedTextOutline {
                it.copy(enabled = true, useGradient = !it.useGradient, gradient = it.gradient.copy(enabled = true))
            }
        }
        og.btnOutlineColorPicker.setOnClickListener {
            val cur = viewModel.uiState.value.selectedTextLayer()?.outline?.colorInt ?: Color.BLACK
            ColorPickerDialogHelper.show(activity, cur) { chosen ->
                viewModel.updateSelectedTextOutline { it.copy(enabled = true, colorInt = chosen, useGradient = false) }
            }
        }
        og.sliderOutlineWidth.addOnChangeListener { _, v, f ->
            if (f && !suppressCheck()) viewModel.updateSelectedTextOutline { it.copy(enabled = true, width = v) }
        }
        og.btnAddExtraStroke.setOnClickListener {
            val layer = viewModel.uiState.value.selectedTextLayer() ?: return@setOnClickListener
            val baseWidth = layer.outline.width + (layer.outline.extraStrokes.size + 1) * 3f
            ColorPickerDialogHelper.show(activity, 0xFF38BDF8.toInt()) { chosen ->
                viewModel.addSelectedTextExtraStroke(
                    TextStrokeLayer(colorInt = chosen, width = baseWidth.coerceIn(2f, 26f))
                )
            }
        }
        og.btnClearExtraStrokes.setOnClickListener {
            viewModel.clearSelectedTextExtraStrokes()
        }

        glowColorAdapter = ColorSwatchAdapter(swatches) { opt ->
            if (opt is SwatchOption.SolidColor) {
                viewModel.updateSelectedTextGlow { it.copy(enabled = true, colorInt = opt.colorInt) }
            }
        }
        og.rvGlowColors.layoutManager = LinearLayoutManager(activity, LinearLayoutManager.HORIZONTAL, false)
        og.rvGlowColors.adapter = glowColorAdapter

        og.btnGlowEnable.setOnClickListener {
            viewModel.updateSelectedTextGlow { it.copy(enabled = !it.enabled) }
        }
        og.btnGlowOuterToggle.setOnClickListener {
            viewModel.updateSelectedTextGlow { it.copy(enabled = true, isOuterGlow = !it.isOuterGlow) }
        }
        og.btnGlowSoftToggle.setOnClickListener {
            viewModel.updateSelectedTextGlow { it.copy(enabled = true, isSoftGlow = !it.isSoftGlow) }
        }
        og.btnGlowColorPicker.setOnClickListener {
            val cur = viewModel.uiState.value.selectedTextLayer()?.glow?.colorInt ?: 0xFFFF525A.toInt()
            ColorPickerDialogHelper.show(activity, cur) { chosen ->
                viewModel.updateSelectedTextGlow { it.copy(enabled = true, colorInt = chosen) }
            }
        }
        og.sliderGlowRadius.addOnChangeListener { _, v, f ->
            if (f && !suppressCheck()) viewModel.updateSelectedTextGlow { it.copy(enabled = true, radius = v) }
        }
        og.sliderGlowIntensity.addOnChangeListener { _, v, f ->
            if (f && !suppressCheck()) viewModel.updateSelectedTextGlow { it.copy(enabled = true, intensity = v / 100f) }
        }
        og.sliderGlowOpacity.addOnChangeListener { _, v, f ->
            if (f && !suppressCheck()) viewModel.updateSelectedTextGlow { it.copy(enabled = true, opacity = v / 100f) }
        }
    }

    fun render(text: TextOverlayLayer?) {
        val solidSwatches = ColorStudioManager.getSavedColors(activity).map { SwatchOption.SolidColor(it) }
        val gradSwatches = ColorStudioManager.getSavedGradients(activity).map { SwatchOption.CustomGradient(it) }

        val bg = binding.sectionBg
        val tBg = text?.background
        bgShapePills.forEach { (shape, tv) -> stylePill(tv, tBg?.shape == shape) }
        stylePill(bg.btnBgGradientToggle, tBg?.useGradient == true)
        stylePill(bg.btnBgShadowToggle, tBg?.shadowEnabled == true)
        bg.btnBgBorderStyle.setText(tBg?.borderStyle?.labelRes ?: StrokeStyleMode.SOLID.labelRes)
        if (tBg != null) {
            if (tBg.useGradient) {
                bgColorAdapter.submitOptions(gradSwatches, SwatchOption.CustomGradient(tBg.gradient))
            } else {
                bgColorAdapter.submitOptions(solidSwatches, SwatchOption.SolidColor(tBg.solidColor))
            }
            val opPct = (tBg.opacity * 100f).roundToInt().coerceIn(10, 100)
            bg.sliderTextBgOpacity.setSnappedValue(opPct.toFloat())
            bg.tvTextBgOpacityVal.text = "${opPct}%"
            bg.sliderTextBgRadius.setSnappedValue(tBg.cornerRadiusDp)
            bg.tvTextBgRadiusVal.text = "${tBg.cornerRadiusDp.roundToInt()}"
            bg.sliderTextBgPadding.setSnappedValue(tBg.paddingDp)
            bg.tvTextBgPaddingVal.text = "${tBg.paddingDp.roundToInt()}"
            bg.sliderTextBgBorderWidth.setSnappedValue(tBg.borderWidth)
            bg.tvTextBgBorderWidthVal.text = "${tBg.borderWidth.roundToInt()}px"
            bg.sliderTextBgRotation.setSnappedValue(tBg.rotationOffsetDegrees)
            bg.tvTextBgRotationVal.text = "${tBg.rotationOffsetDegrees.roundToInt()}°"
        }

        val sh = binding.sectionShadow
        val tSh = text?.shadow
        stylePill(sh.btnShadowEnable, tSh?.enabled == true)
        stylePill(sh.btnShadowModeSoft, tSh?.mode == TextShadowMode.SOFT_OUTER)
        stylePill(sh.btnShadowModeHard, tSh?.mode == TextShadowMode.HARD_OUTER)
        stylePill(sh.btnShadowModeInner, tSh?.mode == TextShadowMode.INNER)
        stylePill(sh.btnInnerShadowEnable, tSh?.innerEnabled == true)
        shadowColorAdapter.submitOptions(solidSwatches, tSh?.let { SwatchOption.SolidColor(it.colorInt) })
        if (tSh != null) {
            val opPct = (tSh.opacity * 100f).roundToInt().coerceIn(5, 100)
            sh.sliderShadowOpacity.setSnappedValue(opPct.toFloat())
            sh.tvShadowOpacityVal.text = "${opPct}%"
            sh.sliderShadowBlur.setSnappedValue(tSh.blurRadius)
            sh.tvShadowBlurVal.text = "${tSh.blurRadius.roundToInt()}"
            sh.sliderShadowDistance.setSnappedValue(tSh.distance)
            sh.tvShadowDistVal.text = "${tSh.distance.roundToInt()}"
            sh.sliderShadowAngle.setSnappedValue(tSh.angleDegrees)
            sh.tvShadowAngleVal.text = "${tSh.angleDegrees.roundToInt()}°"
            sh.sliderShadowSpread.setSnappedValue(tSh.spread)
            sh.tvShadowSpreadVal.text = "${tSh.spread.roundToInt()}"
            sh.sliderInnerShadowBlur.setSnappedValue(tSh.innerBlurRadius.coerceIn(0f, 24f))
            sh.tvInnerShadowBlurVal.text = "${tSh.innerBlurRadius.roundToInt()}"
            sh.sliderInnerShadowDist.setSnappedValue(tSh.innerDistance.coerceIn(0f, 20f))
            sh.tvInnerShadowDistVal.text = "${tSh.innerDistance.roundToInt()}"
        }

        val t3d = binding.section3D
        val d3 = text?.extrusion3d
        stylePill(t3d.btn3DEnable, d3?.enabled == true)
        stylePill(t3d.btn3DShadowToggle, d3?.shadowEnabled == true)
        if (d3 != null) {
            t3d.slider3DDepth.setSnappedValue(d3.depth)
            t3d.tv3DDepthVal.text = "${d3.depth.roundToInt()}"
            t3d.slider3DAngle.setSnappedValue(d3.angleDegrees)
            t3d.tv3DAngleVal.text = "${d3.angleDegrees.roundToInt()}°"
            val hiPct = (d3.highlightIntensity * 100f).roundToInt().coerceIn(0, 100)
            t3d.slider3DHighlight.setSnappedValue(hiPct.toFloat())
            t3d.tv3DHighlightVal.text = "${hiPct}%"
            t3d.slider3DPerspX.setSnappedValue(d3.perspectiveX)
            t3d.tv3DPerspXVal.text = "${d3.perspectiveX.roundToInt()}°"
            t3d.slider3DPerspY.setSnappedValue(d3.perspectiveY)
            t3d.tv3DPerspYVal.text = "${d3.perspectiveY.roundToInt()}°"
        }

        val em = binding.sectionEmboss
        val tEm = text?.emboss
        embossModePills.forEach { (m, tv) -> stylePill(tv, tEm?.mode == m) }
        if (tEm != null) {
            em.sliderEmbossAngle.setSnappedValue(tEm.directionDegrees)
            em.tvEmbossAngleVal.text = "${tEm.directionDegrees.roundToInt()}°"
            val intPct = (tEm.intensity * 100f).roundToInt().coerceIn(10, 100)
            em.sliderEmbossIntensity.setSnappedValue(intPct.toFloat())
            em.tvEmbossIntensityVal.text = "${intPct}%"
            em.sliderEmbossDepth.setSnappedValue(tEm.depth)
            em.tvEmbossDepthVal.text = "${tEm.depth.roundToInt()}"
            val relPct = (tEm.reliefStrength * 100f).roundToInt().coerceIn(10, 100)
            em.sliderEmbossRelief.setSnappedValue(relPct.toFloat())
            em.tvEmbossReliefVal.text = "${relPct}%"
            val conPct = (tEm.surfaceContrast * 100f).roundToInt().coerceIn(10, 100)
            em.sliderEmbossContrast.setSnappedValue(conPct.toFloat())
            em.tvEmbossContrastVal.text = "${conPct}%"
        }

        val og = binding.sectionOutlineGlow
        val tOut = text?.outline
        stylePill(og.btnOutlineEnable, tOut?.enabled == true)
        stylePill(og.btnOutlineGradientToggle, tOut?.useGradient == true)
        if (tOut != null) {
            if (tOut.useGradient) {
                outlineColorAdapter.submitOptions(gradSwatches, SwatchOption.CustomGradient(tOut.gradient))
            } else {
                outlineColorAdapter.submitOptions(solidSwatches, SwatchOption.SolidColor(tOut.colorInt))
            }
            og.sliderOutlineWidth.setSnappedValue(tOut.width)
            og.tvOutlineWidthVal.text = "${tOut.width.roundToInt()}px"
            og.tvExtraStrokeCount.text = activity.getString(R.string.text_extra_stroke_count, tOut.extraStrokes.size)
            og.btnClearExtraStrokes.isEnabled = tOut.extraStrokes.isNotEmpty()
            og.btnClearExtraStrokes.alpha = if (tOut.extraStrokes.isNotEmpty()) 1f else 0.45f
        } else {
            og.tvExtraStrokeCount.text = activity.getString(R.string.text_extra_stroke_count, 0)
        }

        val tGlow = text?.glow
        stylePill(og.btnGlowEnable, tGlow?.enabled == true)
        stylePill(og.btnGlowOuterToggle, tGlow?.isOuterGlow == true)
        stylePill(og.btnGlowSoftToggle, tGlow?.isSoftGlow == true)
        glowColorAdapter.submitOptions(solidSwatches, tGlow?.let { SwatchOption.SolidColor(it.colorInt) })
        if (tGlow != null) {
            og.sliderGlowRadius.setSnappedValue(tGlow.radius)
            og.tvGlowRadiusVal.text = "${tGlow.radius.roundToInt()}"
            val gInt = (tGlow.intensity * 100f).roundToInt().coerceIn(10, 100)
            og.sliderGlowIntensity.setSnappedValue(gInt.toFloat())
            og.tvGlowIntensityVal.text = "${gInt}%"
            val gOp = (tGlow.opacity * 100f).roundToInt().coerceIn(10, 100)
            og.sliderGlowOpacity.setSnappedValue(gOp.toFloat())
            og.tvGlowOpacityVal.text = "${gOp}%"
        }
    }

    private fun createPill(label: String, dp: Float): TextView {
        return TextView(activity).apply {
            text = label
            textSize = 11f
            gravity = Gravity.CENTER
            setPadding((10 * dp).roundToInt(), 0, (10 * dp).roundToInt(), 0)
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
