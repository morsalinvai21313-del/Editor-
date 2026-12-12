package com.example.ui.editor.panels

import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.LinearLayoutManager
import com.example.R
import com.example.databinding.PanelTextBinding
import com.example.engine.ColorStudioManager
import com.example.engine.FontFilterTab
import com.example.engine.FontManager
import com.example.model.TextAlignOption
import com.example.model.TextCurveMode
import com.example.model.TextGradientConfig
import com.example.model.TextOverlayLayer
import com.example.ui.editor.ColorPickerDialogHelper
import com.example.ui.editor.EditorUiState
import com.example.ui.editor.EditorViewModel
import com.example.ui.editor.setSnappedValue
import com.example.ui.editor.EyedropperTarget
import com.example.ui.editor.adapters.ColorSwatchAdapter
import com.example.ui.editor.adapters.FontAdapter
import com.example.ui.editor.adapters.SwatchOption
import com.google.android.material.snackbar.Snackbar
import kotlin.math.roundToInt

class TextStudioPanelController(
    private val activity: AppCompatActivity,
    private val binding: PanelTextBinding,
    private val viewModel: EditorViewModel,
    private val onRequestTextDialog: (isEditing: Boolean, initial: String) -> Unit,
    private val onRequestImportFont: () -> Unit
) {

    enum class TextTab(val labelRes: Int) {
        BASIC(R.string.text_tab_basic),
        FONT(R.string.text_tab_font),
        COLOR(R.string.text_tab_color),
        BACKGROUND(R.string.text_tab_bg),
        SHADOW(R.string.text_tab_shadow),
        THREE_D(R.string.text_tab_3d),
        EMBOSS(R.string.text_tab_emboss),
        OUTLINE(R.string.text_tab_outline),
        GLOW(R.string.text_tab_glow),
        CURVE(R.string.text_tab_curve),
        TRANSFORM(R.string.text_tab_pos)
    }

    private var activeTab = TextTab.BASIC
    private var suppressCallbacks = false

    private val tabViews = mutableMapOf<TextTab, TextView>()
    private val curveModePills = mutableMapOf<TextCurveMode, TextView>()

    private lateinit var fontAdapter: FontAdapter
    private lateinit var solidSavedAdapter: ColorSwatchAdapter
    private lateinit var solidRecentAdapter: ColorSwatchAdapter
    private lateinit var savedGradientsAdapter: ColorSwatchAdapter
    private val effectsBinder = TextEffectsBinder(activity, binding, viewModel) { suppressCallbacks }

    fun setup() {
        buildTabs()
        setupHeaderActions()
        setupBasicSection()
        setupFontSection()
        setupColorGradientSection()
        setupCurveAndTransformSections()
        effectsBinder.setup()
        switchTab(TextTab.BASIC)
    }

    private fun buildTabs() {
        val dp = activity.resources.displayMetrics.density
        binding.layoutTextTabs.removeAllViews()
        TextTab.entries.forEach { tab ->
            val tv = createPill(activity.getString(tab.labelRes), dp)
            tv.setOnClickListener { switchTab(tab) }
            tabViews[tab] = tv
            binding.layoutTextTabs.addView(tv)
        }
    }

    private fun setupHeaderActions() {
        binding.btnAddText.setOnClickListener { onRequestTextDialog(false, "") }
        binding.btnEditText.setOnClickListener {
            val cur = viewModel.uiState.value.selectedTextLayer()?.text.orEmpty()
            onRequestTextDialog(cur.isNotEmpty(), cur)
        }
        binding.btnDuplicateText.setOnClickListener { viewModel.duplicateSelectedText() }
        binding.btnDeleteText.setOnClickListener { viewModel.deleteSelectedText() }
        binding.btnTextCancel.setOnClickListener { viewModel.closeActiveToolPanel(commit = false) }
        binding.btnTextApply.setOnClickListener { viewModel.closeActiveToolPanel(commit = true) }
    }

    private fun setupBasicSection() {
        val b = binding.sectionBasic
        b.btnTextBold.setOnClickListener { viewModel.toggleSelectedTextBold() }
        b.btnTextItalic.setOnClickListener { viewModel.toggleSelectedTextItalic() }
        b.btnTextUnderline.setOnClickListener { viewModel.toggleSelectedTextUnderline() }
        b.btnAlignLeft.setOnClickListener { viewModel.updateSelectedTextAlignment(TextAlignOption.LEFT) }
        b.btnAlignCenter.setOnClickListener { viewModel.updateSelectedTextAlignment(TextAlignOption.CENTER) }
        b.btnAlignRight.setOnClickListener { viewModel.updateSelectedTextAlignment(TextAlignOption.RIGHT) }

        b.sliderTextSize.addOnChangeListener { _, v, f ->
            if (f && !suppressCallbacks) viewModel.updateSelectedTextSize(v)
        }
        b.sliderLetterSpacing.addOnChangeListener { _, v, f ->
            if (f && !suppressCallbacks) viewModel.updateSelectedTextLetterSpacing(v / 100f)
        }
        b.sliderLineSpacing.addOnChangeListener { _, v, f ->
            if (f && !suppressCallbacks) viewModel.updateSelectedTextLineSpacing(v / 100f)
        }
        b.sliderTextOpacity.addOnChangeListener { _, v, f ->
            if (f && !suppressCallbacks) viewModel.updateSelectedTextOpacity(v / 100f)
        }
    }

    private fun setupFontSection() {
        val f = binding.sectionFont
        fontAdapter = FontAdapter(
            onSelect = { desc -> viewModel.updateSelectedTextFont(activity, desc.id) },
            onToggleFavorite = { desc -> viewModel.toggleFontFavorite(activity, desc.id) }
        )
        f.rvFonts.layoutManager = LinearLayoutManager(activity)
        f.rvFonts.adapter = fontAdapter

        f.btnImportFont.setOnClickListener { onRequestImportFont() }
        f.btnFontFilterAll.setOnClickListener { viewModel.setFontFilterTab(FontFilterTab.ALL) }
        f.btnFontFilterRecent.setOnClickListener { viewModel.setFontFilterTab(FontFilterTab.RECENT) }
        f.btnFontFilterFav.setOnClickListener { viewModel.setFontFilterTab(FontFilterTab.FAVORITES) }
        f.btnFontFilterCustom.setOnClickListener { viewModel.setFontFilterTab(FontFilterTab.CUSTOM) }

        f.etFontSearch.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                if (!suppressCallbacks) {
                    viewModel.setFontSearchQuery(s?.toString().orEmpty())
                }
            }
        })
    }

    private fun setupColorGradientSection() {
        val c = binding.sectionColor
        solidSavedAdapter = ColorSwatchAdapter(emptyList()) { opt ->
            if (opt is SwatchOption.SolidColor) {
                viewModel.updateSelectedTextColor(activity, opt.colorInt)
            }
        }
        c.rvTextColors.layoutManager = LinearLayoutManager(activity, LinearLayoutManager.HORIZONTAL, false)
        c.rvTextColors.adapter = solidSavedAdapter

        solidRecentAdapter = ColorSwatchAdapter(emptyList()) { opt ->
            if (opt is SwatchOption.SolidColor) {
                viewModel.updateSelectedTextColor(activity, opt.colorInt)
            }
        }
        c.rvRecentTextColors.layoutManager = LinearLayoutManager(activity, LinearLayoutManager.HORIZONTAL, false)
        c.rvRecentTextColors.adapter = solidRecentAdapter

        savedGradientsAdapter = ColorSwatchAdapter(emptyList()) { opt ->
            if (opt is SwatchOption.CustomGradient) {
                viewModel.updateSelectedTextGradient(opt.config.copy(enabled = true))
            }
        }
        c.rvSavedGradients.layoutManager = LinearLayoutManager(activity, LinearLayoutManager.HORIZONTAL, false)
        c.rvSavedGradients.adapter = savedGradientsAdapter

        c.btnColorModeSolid.setOnClickListener {
            val cur = viewModel.uiState.value.selectedTextLayer()
            viewModel.updateSelectedTextGradient((cur?.gradient ?: TextGradientConfig()).copy(enabled = false))
        }
        c.btnColorModeGradient.setOnClickListener {
            val cur = viewModel.uiState.value.selectedTextLayer()
            viewModel.updateSelectedTextGradient((cur?.gradient ?: TextGradientConfig()).copy(enabled = true))
        }
        c.btnOpenColorPicker.setOnClickListener {
            val cur = viewModel.uiState.value.selectedTextLayer()?.colorInt ?: Color.WHITE
            ColorPickerDialogHelper.show(
                context = activity,
                initialColor = cur,
                onSavedToPalette = { viewModel.bumpStudioRefresh() },
                onColorApplied = { chosen ->
                    viewModel.updateSelectedTextColor(activity, chosen)
                }
            )
        }
        c.btnTextEyedropper.setOnClickListener {
            viewModel.toggleEyedropper(EyedropperTarget.TEXT_FILL)
        }

        c.btnGradLinear.setOnClickListener {
            val g = viewModel.uiState.value.selectedTextLayer()?.gradient ?: TextGradientConfig()
            viewModel.updateSelectedTextGradient(g.copy(enabled = true, isRadial = false))
        }
        c.btnGradRadial.setOnClickListener {
            val g = viewModel.uiState.value.selectedTextLayer()?.gradient ?: TextGradientConfig()
            viewModel.updateSelectedTextGradient(g.copy(enabled = true, isRadial = true))
        }
        c.btnGradAddStop.setOnClickListener {
            val g = viewModel.uiState.value.selectedTextLayer()?.gradient ?: TextGradientConfig()
            if (g.colors.size < 4) {
                val nextCols = g.colors + 0xFF4FC3F7.toInt()
                val nextStops = List(nextCols.size) { i -> i.toFloat() / (nextCols.size - 1) }
                viewModel.updateSelectedTextGradient(g.copy(enabled = true, colors = nextCols, stops = nextStops))
            }
        }
        c.btnGradRemoveStop.setOnClickListener {
            val g = viewModel.uiState.value.selectedTextLayer()?.gradient ?: TextGradientConfig()
            if (g.colors.size > 2) {
                val nextCols = g.colors.dropLast(1)
                val nextStops = List(nextCols.size) { i -> i.toFloat() / (nextCols.size - 1) }
                viewModel.updateSelectedTextGradient(g.copy(enabled = true, colors = nextCols, stops = nextStops))
            }
        }
        c.btnSaveGradient.setOnClickListener {
            val g = viewModel.uiState.value.selectedTextLayer()?.gradient ?: return@setOnClickListener
            ColorStudioManager.saveGradient(activity, g)
            viewModel.bumpStudioRefresh()
            Snackbar.make(binding.root, R.string.color_save_gradient, Snackbar.LENGTH_SHORT).show()
        }
        c.sliderGradAngle.addOnChangeListener { _, v, f ->
            if (f && !suppressCallbacks) {
                val g = viewModel.uiState.value.selectedTextLayer()?.gradient ?: TextGradientConfig()
                viewModel.updateSelectedTextGradient(g.copy(enabled = true, angleDegrees = v))
            }
        }
        c.sliderGradPosition.addOnChangeListener { _, v, f ->
            if (f && !suppressCallbacks) {
                val g = viewModel.uiState.value.selectedTextLayer()?.gradient ?: TextGradientConfig()
                val norm = (v / 100f).coerceIn(0.1f, 0.9f)
                viewModel.updateSelectedTextGradient(g.copy(enabled = true, centerX = norm, centerY = norm))
            }
        }
    }

    private fun setupCurveAndTransformSections() {
        val cp = binding.sectionCurvePos
        val dp = activity.resources.displayMetrics.density
        cp.layoutCurveModePills.removeAllViews()
        TextCurveMode.entries.forEach { mode ->
            val tv = createPill(activity.getString(mode.labelRes), dp)
            tv.setOnClickListener {
                viewModel.updateSelectedTextCurve { it.copy(mode = mode) }
            }
            curveModePills[mode] = tv
            cp.layoutCurveModePills.addView(tv)
        }
        cp.sliderCurvature.addOnChangeListener { _, v, f ->
            if (f && !suppressCallbacks) viewModel.updateSelectedTextCurve { it.copy(curvature = v) }
        }
        cp.sliderTextStretchX.addOnChangeListener { _, v, f ->
            if (f && !suppressCallbacks) viewModel.updateSelectedTextCurve { it.copy(scaleX = v / 100f) }
        }
        cp.sliderTextStretchY.addOnChangeListener { _, v, f ->
            if (f && !suppressCallbacks) viewModel.updateSelectedTextCurve { it.copy(scaleY = v / 100f) }
        }

        cp.sliderTextRotation.addOnChangeListener { _, v, f ->
            if (f && !suppressCallbacks) viewModel.updateSelectedTextRotation(v)
        }
        cp.sliderTextScale.addOnChangeListener { _, v, f ->
            if (f && !suppressCallbacks) viewModel.updateSelectedTextScale(v / 100f)
        }
        cp.btnTextCenterPos.setOnClickListener { viewModel.centerSelectedText() }
        cp.btnTextNudgeLeft.setOnClickListener { viewModel.nudgeSelectedText(-0.02f, 0f) }
        cp.btnTextNudgeRight.setOnClickListener { viewModel.nudgeSelectedText(0.02f, 0f) }
        cp.btnTextNudgeUp.setOnClickListener { viewModel.nudgeSelectedText(0f, -0.02f) }
        cp.btnTextNudgeDown.setOnClickListener { viewModel.nudgeSelectedText(0f, 0.02f) }
    }

    private fun switchTab(tab: TextTab) {
        activeTab = tab
        tabViews.forEach { (t, tv) -> stylePill(tv, t == tab) }

        binding.sectionBasic.root.visibility = if (tab == TextTab.BASIC) View.VISIBLE else View.GONE
        binding.sectionFont.root.visibility = if (tab == TextTab.FONT) View.VISIBLE else View.GONE
        binding.sectionColor.root.visibility = if (tab == TextTab.COLOR) View.VISIBLE else View.GONE
        binding.sectionBg.root.visibility = if (tab == TextTab.BACKGROUND) View.VISIBLE else View.GONE
        binding.sectionShadow.root.visibility = if (tab == TextTab.SHADOW) View.VISIBLE else View.GONE
        binding.section3D.root.visibility = if (tab == TextTab.THREE_D) View.VISIBLE else View.GONE
        binding.sectionEmboss.root.visibility = if (tab == TextTab.EMBOSS) View.VISIBLE else View.GONE

        val showOg = tab == TextTab.OUTLINE || tab == TextTab.GLOW
        binding.sectionOutlineGlow.root.visibility = if (showOg) View.VISIBLE else View.GONE
        binding.sectionOutlineGlow.subOutlineControls.visibility = if (tab == TextTab.OUTLINE) View.VISIBLE else View.GONE
        binding.sectionOutlineGlow.subGlowControls.visibility = if (tab == TextTab.GLOW) View.VISIBLE else View.GONE

        val showCp = tab == TextTab.CURVE || tab == TextTab.TRANSFORM
        binding.sectionCurvePos.root.visibility = if (showCp) View.VISIBLE else View.GONE
        binding.sectionCurvePos.subCurveControls.visibility = if (tab == TextTab.CURVE) View.VISIBLE else View.GONE
        binding.sectionCurvePos.subTransformControls.visibility = if (tab == TextTab.TRANSFORM) View.VISIBLE else View.GONE

        binding.textSectionScroll.scrollTo(0, 0)
    }

    fun render(state: EditorUiState) {
        val text = state.selectedTextLayer()
        val hasText = text != null

        binding.btnEditText.isEnabled = hasText
        binding.btnEditText.alpha = if (hasText) 1f else 0.45f
        binding.btnDuplicateText.isEnabled = hasText
        binding.btnDuplicateText.alpha = if (hasText) 1f else 0.45f
        binding.btnDeleteText.isEnabled = hasText
        binding.btnDeleteText.alpha = if (hasText) 1f else 0.45f

        suppressCallbacks = true
        try {
            renderBasic(text)
            renderFonts(state, text)
            renderColor(state, text)
            renderCurveAndTransform(text)
            effectsBinder.render(text)
        } finally {
            suppressCallbacks = false
        }
    }

    private fun renderBasic(text: TextOverlayLayer?) {
        val b = binding.sectionBasic
        b.sliderTextSize.isEnabled = text != null
        b.sliderLetterSpacing.isEnabled = text != null
        b.sliderLineSpacing.isEnabled = text != null
        b.sliderTextOpacity.isEnabled = text != null

        if (text != null) {
            b.sliderTextSize.setSnappedValue(text.fontSizeSp)
            b.tvTextSizeValue.text = "${text.fontSizeSp.roundToInt()}sp"
            val ls = (text.letterSpacing * 100f).roundToInt().coerceIn(-10, 60)
            b.sliderLetterSpacing.setSnappedValue(ls.toFloat())
            b.tvLetterSpacingValue.text = "${ls}%"
            val lh = (text.lineSpacingMult * 100f).roundToInt().coerceIn(80, 220)
            b.sliderLineSpacing.setSnappedValue(lh.toFloat())
            b.tvLineSpacingValue.text = "${lh}%"
            val op = (text.opacity * 100f).roundToInt().coerceIn(10, 100)
            b.sliderTextOpacity.setSnappedValue(op.toFloat())
            b.tvTextOpacityValue.text = "${op}%"

            stylePill(b.btnTextBold, text.isBold)
            stylePill(b.btnTextItalic, text.isItalic)
            stylePill(b.btnTextUnderline, text.isUnderline)
            stylePill(b.btnAlignLeft, text.alignment == TextAlignOption.LEFT)
            stylePill(b.btnAlignCenter, text.alignment == TextAlignOption.CENTER)
            stylePill(b.btnAlignRight, text.alignment == TextAlignOption.RIGHT)
        } else {
            b.tvTextSizeValue.text = "32sp"
            b.tvLetterSpacingValue.text = "0%"
            b.tvLineSpacingValue.text = "110%"
            b.tvTextOpacityValue.text = "100%"
            stylePill(b.btnTextBold, false)
            stylePill(b.btnTextItalic, false)
            stylePill(b.btnTextUnderline, false)
            stylePill(b.btnAlignLeft, false)
            stylePill(b.btnAlignCenter, true)
            stylePill(b.btnAlignRight, false)
        }
    }

    private fun renderFonts(state: EditorUiState, text: TextOverlayLayer?) {
        val f = binding.sectionFont
        stylePill(f.btnFontFilterAll, state.activeFontTab == FontFilterTab.ALL)
        stylePill(f.btnFontFilterRecent, state.activeFontTab == FontFilterTab.RECENT)
        stylePill(f.btnFontFilterFav, state.activeFontTab == FontFilterTab.FAVORITES)
        stylePill(f.btnFontFilterCustom, state.activeFontTab == FontFilterTab.CUSTOM)

        val all = FontManager.getAllFonts(activity)
        val filtered = FontManager.filterFonts(
            allFonts = all,
            query = state.fontSearchQuery,
            tab = state.activeFontTab,
            recentIds = FontManager.getRecentIds(activity),
            favoriteIds = FontManager.getFavoriteIds(activity)
        )
        fontAdapter.submitList(
            fonts = filtered,
            activeFontId = text?.fontId,
            sampleText = text?.text ?: activity.getString(R.string.text_default_sample),
            favorites = FontManager.getFavoriteIds(activity)
        )
    }

    private fun renderColor(state: EditorUiState, text: TextOverlayLayer?) {
        val c = binding.sectionColor
        val isGrad = text?.gradient?.enabled == true
        stylePill(c.btnColorModeSolid, !isGrad)
        stylePill(c.btnColorModeGradient, isGrad)
        stylePill(
            c.btnTextEyedropper,
            state.isEyedropperActive && state.eyedropperTarget == EyedropperTarget.TEXT_FILL
        )
        c.groupSolidColor.visibility = if (!isGrad) View.VISIBLE else View.GONE
        c.groupGradientColor.visibility = if (isGrad) View.VISIBLE else View.GONE

        val savedOpts = ColorStudioManager.getSavedColors(activity).map { SwatchOption.SolidColor(it) }
        solidSavedAdapter.submitOptions(savedOpts, text?.let { SwatchOption.SolidColor(it.colorInt) })

        val recentColors = ColorStudioManager.getRecentColors(activity)
        val hasRecent = recentColors.isNotEmpty()
        c.tvRecentColorsLabel.visibility = if (hasRecent) View.VISIBLE else View.GONE
        c.rvRecentTextColors.visibility = if (hasRecent) View.VISIBLE else View.GONE
        if (hasRecent) {
            solidRecentAdapter.submitOptions(
                recentColors.map { SwatchOption.SolidColor(it) },
                text?.let { SwatchOption.SolidColor(it.colorInt) }
            )
        }

        val gradOpts = ColorStudioManager.getSavedGradients(activity).map { SwatchOption.CustomGradient(it) }
        savedGradientsAdapter.submitOptions(gradOpts, text?.let { SwatchOption.CustomGradient(it.gradient) })

        val g = text?.gradient ?: TextGradientConfig()
        stylePill(c.btnGradLinear, !g.isRadial)
        stylePill(c.btnGradRadial, g.isRadial)
        c.sliderGradAngle.setSnappedValue(g.angleDegrees)
        c.tvGradAngleValue.text = "${g.angleDegrees.roundToInt()}°"
        val posPct = (g.centerX * 100f).roundToInt().coerceIn(10, 90)
        c.sliderGradPosition.setSnappedValue(posPct.toFloat())
        c.tvGradPositionValue.text = "${posPct}%"

        rebuildGradientStopChips(g)
    }

    private fun rebuildGradientStopChips(grad: TextGradientConfig) {
        val dp = activity.resources.displayMetrics.density
        val host = binding.sectionColor.layoutGradientStopButtons
        host.removeAllViews()
        grad.colors.forEachIndexed { index, colInt ->
            val chip = TextView(activity).apply {
                text = "${index + 1}"
                textSize = 10f
                gravity = Gravity.CENTER
                setTextColor(if (Color.luminance(colInt) > 0.5f) Color.BLACK else Color.WHITE)
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(colInt)
                    setStroke((1.5f * dp).roundToInt(), Color.WHITE)
                }
                layoutParams = LinearLayout.LayoutParams((26 * dp).roundToInt(), (26 * dp).roundToInt()).apply {
                    marginEnd = (5 * dp).roundToInt()
                }
                setOnClickListener {
                    ColorPickerDialogHelper.show(activity, colInt) { chosen ->
                        val nextCols = grad.colors.toMutableList()
                        nextCols[index] = chosen
                        viewModel.updateSelectedTextGradient(grad.copy(enabled = true, colors = nextCols))
                    }
                }
            }
            host.addView(chip)
        }
    }

    private fun renderCurveAndTransform(text: TextOverlayLayer?) {
        val cp = binding.sectionCurvePos
        curveModePills.forEach { (m, tv) -> stylePill(tv, text?.curve?.mode == m) }
        if (text != null) {
            cp.sliderCurvature.setSnappedValue(text.curve.curvature)
            cp.tvCurvatureVal.text = "${text.curve.curvature.roundToInt()}%"
            val sx = (text.curve.scaleX * 100f).roundToInt().coerceIn(50, 180)
            cp.sliderTextStretchX.setSnappedValue(sx.toFloat())
            cp.tvTextStretchXVal.text = "${sx}%"
            val sy = (text.curve.scaleY * 100f).roundToInt().coerceIn(50, 180)
            cp.sliderTextStretchY.setSnappedValue(sy.toFloat())
            cp.tvTextStretchYVal.text = "${sy}%"

            cp.sliderTextRotation.setSnappedValue(text.rotationDegrees)
            cp.tvTextRotationVal.text = "${text.rotationDegrees.roundToInt()}°"
            val sc = (text.scale * 100f).roundToInt().coerceIn(40, 250)
            cp.sliderTextScale.setSnappedValue(sc.toFloat())
            cp.tvTextScaleVal.text = "${sc}%"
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
                marginEnd = (5 * dp).roundToInt()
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
