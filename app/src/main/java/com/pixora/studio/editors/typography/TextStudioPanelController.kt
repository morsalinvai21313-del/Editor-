package com.pixora.studio.editors.typography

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
import com.pixora.studio.R
import com.pixora.studio.databinding.PanelTextBinding
import com.pixora.studio.managers.ColorStudioManager
import com.pixora.studio.models.ContextualToolActionId
import com.pixora.studio.models.GradientType
import com.pixora.studio.models.TextAlignOption
import com.pixora.studio.models.TextGradientConfig
import com.pixora.studio.models.TextOverlayLayer
import com.pixora.studio.models.TextPathPoint
import com.pixora.studio.models.TextTransformMode
import com.pixora.studio.models.TextVerticalAlign
import com.pixora.studio.dialogs.ColorPickerDialogHelper
import com.pixora.studio.editors.EditorUiState
import com.pixora.studio.editors.EditorViewModel
import com.pixora.studio.utilities.setSnappedValue
import com.pixora.studio.editors.EyedropperTarget
import com.pixora.studio.adapters.ColorSwatchAdapter
import com.pixora.studio.adapters.FontAdapter
import com.pixora.studio.adapters.SwatchOption
import com.google.android.material.snackbar.Snackbar
import kotlin.math.roundToInt

class TextStudioPanelController(
    private val activity: AppCompatActivity,
    private val binding: PanelTextBinding,
    private val viewModel: EditorViewModel,
    private val onRequestTextDialog: (isEditing: Boolean, forceNew: Boolean, initial: String) -> Unit,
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
    private val transformModePills = mutableMapOf<TextTransformMode, TextView>()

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
        binding.btnAddText.setOnClickListener { onRequestTextDialog(false, true, "") }
        binding.btnEditText.setOnClickListener {
            val cur = viewModel.uiState.value.selectedTextLayer()?.text.orEmpty()
            if (cur.isNotEmpty()) {
                onRequestTextDialog(true, false, cur)
            } else {
                onRequestTextDialog(false, true, "")
            }
        }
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
        b.btnVAlignTop.setOnClickListener { viewModel.updateSelectedTextVerticalAlign(TextVerticalAlign.TOP) }
        b.btnVAlignCenter.setOnClickListener { viewModel.updateSelectedTextVerticalAlign(TextVerticalAlign.CENTER) }
        b.btnVAlignBottom.setOnClickListener { viewModel.updateSelectedTextVerticalAlign(TextVerticalAlign.BOTTOM) }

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
        b.sliderTextPadding.addOnChangeListener { _, v, f ->
            if (f && !suppressCallbacks) viewModel.updateSelectedTextPadding(v)
        }
        b.sliderTextBoxWidth.addOnChangeListener { _, v, f ->
            if (f && !suppressCallbacks) viewModel.updateSelectedTextBoxWidth(v / 100f)
        }
        b.sliderTextBoxHeight.addOnChangeListener { _, v, f ->
            if (f && !suppressCallbacks) viewModel.updateSelectedTextBoxHeight(v / 100f)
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
            viewModel.updateSelectedTextGradient(g.copy(enabled = true, isRadial = false, gradientType = GradientType.LINEAR))
        }
        c.btnGradRadial.setOnClickListener {
            val g = viewModel.uiState.value.selectedTextLayer()?.gradient ?: TextGradientConfig()
            viewModel.updateSelectedTextGradient(g.copy(enabled = true, isRadial = true, gradientType = GradientType.RADIAL))
        }
        c.btnGradSweep.setOnClickListener {
            val g = viewModel.uiState.value.selectedTextLayer()?.gradient ?: TextGradientConfig()
            viewModel.updateSelectedTextGradient(g.copy(enabled = true, isRadial = false, gradientType = GradientType.SWEEP))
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
        transformModePills.clear()
        TextTransformMode.entries.forEach { mode ->
            val tv = createPill(activity.getString(mode.labelRes), dp)
            tv.setOnClickListener {
                viewModel.updateSelectedTextTransformMode(mode)
            }
            transformModePills[mode] = tv
            cp.layoutCurveModePills.addView(tv)
        }
        cp.sliderCurvature.addOnChangeListener { _, v, f ->
            if (f && !suppressCallbacks) viewModel.updateSelectedTextCurve { it.copy(curvature = v) }
        }
        cp.sliderTextStretchX.addOnChangeListener { _, v, f ->
            if (f && !suppressCallbacks) {
                val curY = viewModel.uiState.value.selectedTextLayer()?.curve?.scaleY ?: 1f
                viewModel.updateSelectedTextScaleXY(v / 100f, curY)
            }
        }
        cp.sliderTextStretchY.addOnChangeListener { _, v, f ->
            if (f && !suppressCallbacks) {
                val curX = viewModel.uiState.value.selectedTextLayer()?.curve?.scaleX ?: 1f
                viewModel.updateSelectedTextScaleXY(curX, v / 100f)
            }
        }
        cp.btnApplyWavePath.setOnClickListener {
            val wavePts = listOf(
                TextPathPoint(0.0f, 0.56f),
                TextPathPoint(0.33f, 0.34f),
                TextPathPoint(0.67f, 0.68f),
                TextPathPoint(1.0f, 0.44f)
            )
            viewModel.updateSelectedTextCustomPath(wavePts)
        }
        cp.btnResetTextPath.setOnClickListener {
            viewModel.updateSelectedTextTransformMode(TextTransformMode.NORMAL)
        }

        cp.sliderTextRotation.addOnChangeListener { _, v, f ->
            if (f && !suppressCallbacks) viewModel.updateSelectedTextRotation(v)
        }
        cp.sliderTextScale.addOnChangeListener { _, v, f ->
            if (f && !suppressCallbacks) viewModel.updateSelectedTextScale(v / 100f)
        }
        cp.sliderTransformScaleX.addOnChangeListener { _, v, f ->
            if (f && !suppressCallbacks) {
                val curY = viewModel.uiState.value.selectedTextLayer()?.curve?.scaleY ?: 1f
                viewModel.updateSelectedTextScaleXY(v / 100f, curY)
            }
        }
        cp.sliderTransformScaleY.addOnChangeListener { _, v, f ->
            if (f && !suppressCallbacks) {
                val curX = viewModel.uiState.value.selectedTextLayer()?.curve?.scaleX ?: 1f
                viewModel.updateSelectedTextScaleXY(curX, v / 100f)
            }
        }
        cp.sliderTextTiltX.addOnChangeListener { _, v, f ->
            if (f && !suppressCallbacks) {
                val curY = viewModel.uiState.value.selectedTextLayer()?.perspectiveY ?: 0f
                viewModel.updateSelectedTextPerspective(v, curY)
            }
        }
        cp.sliderTextTiltY.addOnChangeListener { _, v, f ->
            if (f && !suppressCallbacks) {
                val curX = viewModel.uiState.value.selectedTextLayer()?.perspectiveX ?: 0f
                viewModel.updateSelectedTextPerspective(curX, v)
            }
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
        tabViews[tab]?.let { pill ->
            binding.hsvTextTabs.post {
                val targetX = (pill.left - binding.hsvTextTabs.width / 3).coerceAtLeast(0)
                binding.hsvTextTabs.smoothScrollTo(targetX, 0)
            }
        }
    }

    fun openForAction(actionId: ContextualToolActionId) {
        when (actionId) {
            ContextualToolActionId.TXT_FONT -> switchTab(TextTab.FONT)
            ContextualToolActionId.TXT_SIZE,
            ContextualToolActionId.TXT_ALIGNMENT -> switchTab(TextTab.BASIC)
            ContextualToolActionId.TXT_SPACING -> {
                switchTab(TextTab.BASIC)
                binding.textSectionScroll.post {
                    binding.textSectionScroll.smoothScrollTo(0, binding.sectionBasic.sliderLetterSpacing.top)
                }
            }
            ContextualToolActionId.TXT_OPACITY -> {
                switchTab(TextTab.BASIC)
                binding.textSectionScroll.post {
                    binding.textSectionScroll.smoothScrollTo(0, binding.sectionBasic.sliderTextOpacity.top)
                }
            }
            ContextualToolActionId.TXT_COLOR -> {
                switchTab(TextTab.COLOR)
                val cur = viewModel.uiState.value.selectedTextLayer()
                if (cur != null && cur.gradient.enabled) {
                    viewModel.updateSelectedTextGradient(cur.gradient.copy(enabled = false))
                }
            }
            ContextualToolActionId.TXT_GRADIENT -> {
                switchTab(TextTab.COLOR)
                val cur = viewModel.uiState.value.selectedTextLayer()
                if (cur != null && !cur.gradient.enabled) {
                    viewModel.updateSelectedTextGradient(cur.gradient.copy(enabled = true))
                }
            }
            ContextualToolActionId.TXT_BACKGROUND -> switchTab(TextTab.BACKGROUND)
            ContextualToolActionId.TXT_STROKE -> switchTab(TextTab.OUTLINE)
            ContextualToolActionId.TXT_SHADOW -> switchTab(TextTab.SHADOW)
            ContextualToolActionId.TXT_3D,
            ContextualToolActionId.TXT_EXTRUDE -> switchTab(TextTab.THREE_D)
            ContextualToolActionId.TXT_EMBOSS -> switchTab(TextTab.EMBOSS)
            ContextualToolActionId.TXT_ROTATION -> switchTab(TextTab.TRANSFORM)
            else -> switchTab(TextTab.BASIC)
        }
    }

    fun render(state: EditorUiState) {
        val text = state.selectedTextLayer()
        val hasText = text != null

        binding.tvTextPanelTitle.text = if (text != null) {
            val preview = text.text.replace('\n', ' ').take(16)
            activity.getString(R.string.text_editing_layer_fmt, preview)
        } else {
            activity.getString(R.string.ed_tool_text)
        }

        binding.btnEditText.isEnabled = hasText
        binding.btnEditText.alpha = if (hasText) 1f else 0.45f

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
        b.sliderTextPadding.isEnabled = text != null
        b.sliderTextBoxWidth.isEnabled = text != null
        b.sliderTextBoxHeight.isEnabled = text != null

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

            val padDp = text.paddingDp.roundToInt().coerceIn(0, 48)
            b.sliderTextPadding.setSnappedValue(padDp.toFloat())
            b.tvTextPaddingValue.text = "${padDp}dp"
            val bwPct = (text.boxWidthRatio * 100f).roundToInt().coerceIn(0, 200)
            b.sliderTextBoxWidth.setSnappedValue(bwPct.toFloat())
            b.tvTextBoxWidthValue.text = if (bwPct == 0) "Auto" else "${bwPct}%"
            val bhPct = (text.boxHeightRatio * 100f).roundToInt().coerceIn(0, 200)
            b.sliderTextBoxHeight.setSnappedValue(bhPct.toFloat())
            b.tvTextBoxHeightValue.text = if (bhPct == 0) "Auto" else "${bhPct}%"

            stylePill(b.btnTextBold, text.isBold)
            stylePill(b.btnTextItalic, text.isItalic)
            stylePill(b.btnTextUnderline, text.isUnderline)
            stylePill(b.btnAlignLeft, text.alignment == TextAlignOption.LEFT)
            stylePill(b.btnAlignCenter, text.alignment == TextAlignOption.CENTER)
            stylePill(b.btnAlignRight, text.alignment == TextAlignOption.RIGHT)
            stylePill(b.btnVAlignTop, text.verticalAlignment == TextVerticalAlign.TOP)
            stylePill(b.btnVAlignCenter, text.verticalAlignment == TextVerticalAlign.CENTER)
            stylePill(b.btnVAlignBottom, text.verticalAlignment == TextVerticalAlign.BOTTOM)
        } else {
            b.tvTextSizeValue.text = "32sp"
            b.tvLetterSpacingValue.text = "0%"
            b.tvLineSpacingValue.text = "110%"
            b.tvTextOpacityValue.text = "100%"
            b.tvTextPaddingValue.text = "0dp"
            b.tvTextBoxWidthValue.text = "Auto"
            b.tvTextBoxHeightValue.text = "Auto"
            stylePill(b.btnTextBold, false)
            stylePill(b.btnTextItalic, false)
            stylePill(b.btnTextUnderline, false)
            stylePill(b.btnAlignLeft, false)
            stylePill(b.btnAlignCenter, true)
            stylePill(b.btnAlignRight, false)
            stylePill(b.btnVAlignTop, false)
            stylePill(b.btnVAlignCenter, true)
            stylePill(b.btnVAlignBottom, false)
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
        val gType = g.effectiveGradientType()
        stylePill(c.btnGradLinear, gType == GradientType.LINEAR)
        stylePill(c.btnGradRadial, gType == GradientType.RADIAL)
        stylePill(c.btnGradSweep, gType == GradientType.SWEEP)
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
        val activeMode = text?.effectiveTransformMode ?: TextTransformMode.NORMAL
        transformModePills.forEach { (m, tv) -> stylePill(tv, activeMode == m) }
        cp.groupPathTextActions.visibility =
            if (activeMode == TextTransformMode.PATH || activeMode == TextTransformMode.WAVE || activeMode == TextTransformMode.CURVED) {
                View.VISIBLE
            } else {
                View.GONE
            }
        if (text != null) {
            cp.sliderCurvature.setSnappedValue(text.curve.curvature)
            cp.tvCurvatureVal.text = "${text.curve.curvature.roundToInt()}%"
            val sxCurve = (text.curve.scaleX * 100f).roundToInt().coerceIn(50, 180)
            cp.sliderTextStretchX.setSnappedValue(sxCurve.toFloat())
            cp.tvTextStretchXVal.text = "${sxCurve}%"
            val syCurve = (text.curve.scaleY * 100f).roundToInt().coerceIn(50, 180)
            cp.sliderTextStretchY.setSnappedValue(syCurve.toFloat())
            cp.tvTextStretchYVal.text = "${syCurve}%"

            cp.sliderTextRotation.setSnappedValue(text.rotationDegrees)
            cp.tvTextRotationVal.text = "${text.rotationDegrees.roundToInt()}°"
            val sc = (text.scale * 100f).roundToInt().coerceIn(40, 250)
            cp.sliderTextScale.setSnappedValue(sc.toFloat())
            cp.tvTextScaleVal.text = "${sc}%"

            val sxT = (text.curve.scaleX * 100f).roundToInt().coerceIn(35, 220)
            cp.sliderTransformScaleX.setSnappedValue(sxT.toFloat())
            cp.tvTransformScaleXVal.text = "${sxT}%"
            val syT = (text.curve.scaleY * 100f).roundToInt().coerceIn(35, 220)
            cp.sliderTransformScaleY.setSnappedValue(syT.toFloat())
            cp.tvTransformScaleYVal.text = "${syT}%"

            val tx = text.perspectiveX.roundToInt().coerceIn(-45, 45)
            cp.sliderTextTiltX.setSnappedValue(tx.toFloat())
            cp.tvTextTiltXVal.text = "${tx}°"
            val ty = text.perspectiveY.roundToInt().coerceIn(-45, 45)
            cp.sliderTextTiltY.setSnappedValue(ty.toFloat())
            cp.tvTextTiltYVal.text = "${ty}°"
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
