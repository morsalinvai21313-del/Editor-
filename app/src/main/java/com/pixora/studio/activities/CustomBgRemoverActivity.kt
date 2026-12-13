package com.pixora.studio.activities

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.pixora.studio.R
import com.pixora.studio.databinding.ActivityCustomBgRemoverBinding
import com.pixora.studio.editors.background.BgRemoverEngine
import com.pixora.studio.editors.background.BgRemoverParams
import com.pixora.studio.managers.ColorStudioManager
import com.pixora.studio.editors.background.RestoreBrushParams
import com.pixora.studio.editors.canvas.BgRemoverInteractionMode
import com.pixora.studio.utilities.InsetsHelper
import com.google.android.material.slider.Slider
import com.google.android.material.snackbar.Snackbar
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.util.UUID
import kotlin.math.max
import kotlin.math.roundToInt
import com.pixora.studio.dialogs.ColorPickerDialogHelper
import com.pixora.studio.utilities.setSnappedValue

class CustomBgRemoverActivity : AppCompatActivity() {

    private data class CommittedColorRule(
        val id: String = UUID.randomUUID().toString(),
        val params: BgRemoverParams
    )

    private lateinit var binding: ActivityCustomBgRemoverBinding

    private var targetLayerId: String = ""
    private var sourceImagePath: String = ""
    private var engine: BgRemoverEngine? = null
    private var previewBitmap: Bitmap? = null
    private var previewRenderJob: Job? = null
    private var isCommitting = false

    @OptIn(ExperimentalCoroutinesApi::class)
    private val previewDispatcher = Dispatchers.Default.limitedParallelism(1)

    private var params = BgRemoverParams(
        tolerance = 24f,
        threshold = 45f,
        feather = 18f,
        edgeSmooth = 25f,
        edgeRefinement = 20f,
        opacity = 100f,
        softRemoval = true
    )
    private var brushParams = RestoreBrushParams()
    private var currentMode = BgRemoverInteractionMode.EYEDROPPER
    private var sampledTransparentOnly = false

    private val committedRules = mutableListOf<CommittedColorRule>()
    private var activeRuleId: String? = null
    private var activeRuleBaselineAlpha: ByteArray? = null
    private var isRefiningCommittedRule = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        binding = ActivityCustomBgRemoverBinding.inflate(layoutInflater)
        setContentView(binding.root)

        InsetsHelper.applyEdgeToEdgePadding(
            topTarget = binding.topBarBgRemover,
            bottomTarget = binding.bottomControlsBgRemover,
            horizontalTargets = listOf(binding.canvasStageBgRemover)
        )

        targetLayerId = intent.getStringExtra(EXTRA_LAYER_ID).orEmpty()
        sourceImagePath = intent.getStringExtra(EXTRA_IMAGE_PATH).orEmpty()

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                setResult(RESULT_CANCELED)
                finish()
            }
        })

        setupTopBar()
        setupCanvasCallbacks()
        setupToolButtons()
        setupSliders()
        updateUiChrome()
        loadSourceBitmap()
    }

    private fun finalizeRefinedRuleIfOpen() {
        val eng = engine ?: return
        val baseline = activeRuleBaselineAlpha
        val ruleId = activeRuleId
        if (isRefiningCommittedRule && baseline != null && ruleId != null && params.hasSelectedColor) {
            eng.replaceCommitFromBaseline(baseline, params)
            val idx = committedRules.indexOfFirst { it.id == ruleId }
            if (idx >= 0) {
                committedRules[idx] = committedRules[idx].copy(params = params)
            }
        }
        isRefiningCommittedRule = false
    }

    private fun ensureActiveColorForAdjustment(): Boolean {
        if (params.hasSelectedColor) return true
        val eng = engine ?: return false

        val ruleId = activeRuleId
        val baseline = activeRuleBaselineAlpha
        if (ruleId != null && baseline != null) {
            val existingRule = committedRules.firstOrNull { it.id == ruleId }
            if (existingRule != null) {
                eng.restoreSnapshotSilent(baseline)
                isRefiningCommittedRule = true
                params = existingRule.params.copy(
                    tolerance = params.tolerance,
                    threshold = params.threshold,
                    feather = params.feather,
                    edgeSmooth = params.edgeSmooth,
                    edgeRefinement = params.edgeRefinement,
                    opacity = params.opacity,
                    contiguousMode = params.contiguousMode,
                    globalColorMode = params.globalColorMode,
                    softRemoval = params.softRemoval,
                    hasSelectedColor = true
                )
                binding.bgRemoverCanvas.updateSampleMarker(
                    params.sampledX,
                    params.sampledY,
                    params.targetColor
                )
                return true
            }
        }

        // Auto-sample first visible pixel (or 0,0) so dragging sliders immediately previews results
        val seed = eng.findFirstOpaquePixel() ?: (0 to 0)
        val color = eng.sampleColorAt(seed.first, seed.second)
        sampledTransparentOnly = false
        params = params.copy(
            sampledX = seed.first,
            sampledY = seed.second,
            targetColor = color,
            hasSelectedColor = true
        )
        binding.bgRemoverCanvas.updateSampleMarker(seed.first, seed.second, color)
        return true
    }

    private fun setupTopBar() {
        binding.btnBgRemCancel.setOnClickListener {
            setResult(RESULT_CANCELED)
            finish()
        }
        binding.btnBgRemUndo.setOnClickListener {
            if (isCommitting) return@setOnClickListener
            val eng = engine ?: return@setOnClickListener
            previewRenderJob?.cancel()
            finalizeRefinedRuleIfOpen()
            if (eng.undo()) {
                sampledTransparentOnly = false
                activeRuleId = null
                activeRuleBaselineAlpha = null
                params = params.copy(hasSelectedColor = false)
                binding.bgRemoverCanvas.updateSampleMarker(-1, -1, params.targetColor)
                renderCommittedImmediately()
                updateUiChrome()
            }
        }
        binding.btnBgRemRedo.setOnClickListener {
            if (isCommitting) return@setOnClickListener
            val eng = engine ?: return@setOnClickListener
            previewRenderJob?.cancel()
            finalizeRefinedRuleIfOpen()
            if (eng.redo()) {
                sampledTransparentOnly = false
                activeRuleId = null
                activeRuleBaselineAlpha = null
                params = params.copy(hasSelectedColor = false)
                binding.bgRemoverCanvas.updateSampleMarker(-1, -1, params.targetColor)
                renderCommittedImmediately()
                updateUiChrome()
            }
        }
        binding.btnBgRemReset.setOnClickListener {
            if (isCommitting) return@setOnClickListener
            val eng = engine ?: return@setOnClickListener
            previewRenderJob?.cancel()
            isRefiningCommittedRule = false
            activeRuleId = null
            activeRuleBaselineAlpha = null
            committedRules.clear()
            eng.resetAll()
            sampledTransparentOnly = false
            params = BgRemoverParams(
                tolerance = 24f,
                threshold = 45f,
                feather = 18f,
                edgeSmooth = 25f,
                edgeRefinement = 20f,
                opacity = 100f,
                contiguousMode = params.contiguousMode,
                globalColorMode = params.globalColorMode,
                softRemoval = params.softRemoval
            )
            syncSlidersFromParams()
            binding.bgRemoverCanvas.updateSampleMarker(-1, -1, Color.WHITE)
            renderCommittedImmediately()
            refreshRemovedColorChips()
            updateUiChrome()
        }
        binding.btnBgRemApply.setOnClickListener {
            commitAndReturnResult()
        }
        binding.tvBgRemZoomBadge.setOnClickListener {
            binding.bgRemoverCanvas.fitToScreen()
        }
    }

    private fun setupCanvasCallbacks() {
        binding.bgRemoverCanvas.onZoomChanged = { percent ->
            binding.tvBgRemZoomBadge.text = if (percent in 96..104) {
                getString(R.string.editor_zoom_fit)
            } else {
                getString(R.string.editor_zoom_percent, percent)
            }
        }

        binding.bgRemoverCanvas.onPixelSampled = { px, py, commit ->
            val eng = engine
            if (eng != null && !isCommitting) {
                finalizeRefinedRuleIfOpen()
                if (activeRuleId != null) {
                    activeRuleId = null
                    activeRuleBaselineAlpha = null
                }
                val color = eng.sampleColorAt(px, py)
                val alphaAtTap = eng.currentAlphaAt(px, py)
                sampledTransparentOnly = alphaAtTap <= 4 && params.contiguousMode && !params.globalColorMode
                params = params.copy(
                    sampledX = px,
                    sampledY = py,
                    targetColor = color,
                    hasSelectedColor = true
                )
                binding.bgRemoverCanvas.updateSampleMarker(px, py, color)
                updateUiChrome()
                scheduleLiveColorPreview(immediate = commit)
            }
        }

        binding.bgRemoverCanvas.onRestoreStrokeStarted = {
            val eng = engine
            if (eng != null && !isCommitting) {
                previewRenderJob?.cancel()
                if (isRefiningCommittedRule) {
                    finalizeRefinedRuleIfOpen()
                } else if (params.hasSelectedColor) {
                    val preBaseline = eng.snapshotBaseAlpha()
                    if (eng.commitColorRemoval(params)) {
                        val rule = CommittedColorRule(params = params)
                        committedRules.add(rule)
                        activeRuleId = rule.id
                        activeRuleBaselineAlpha = preBaseline
                        refreshRemovedColorChips()
                    }
                }
                sampledTransparentOnly = false
                params = params.copy(hasSelectedColor = false)
                activeRuleId = null
                activeRuleBaselineAlpha = null
                binding.bgRemoverCanvas.updateSampleMarker(-1, -1, params.targetColor)
                eng.beginRestoreStroke()
            }
        }

        binding.bgRemoverCanvas.onRestoreStrokeMove = { fromX, fromY, toX, toY ->
            val eng = engine
            val bmp = previewBitmap
            if (eng != null && bmp != null && !bmp.isRecycled && !isCommitting) {
                if (eng.paintRestoreDab(fromX, fromY, toX, toY, brushParams)) {
                    eng.renderIntoBitmap(bmp)
                    binding.bgRemoverCanvas.invalidate()
                }
            }
        }

        binding.bgRemoverCanvas.onRestoreStrokeEnded = {
            engine?.endRestoreStroke()
            updateUiChrome()
        }
    }

    private fun setupToolButtons() {
        binding.btnModeEyedropper.setOnClickListener {
            currentMode = BgRemoverInteractionMode.EYEDROPPER
            binding.bgRemoverCanvas.interactionMode = currentMode
            updateUiChrome()
        }

        binding.btnOpenColorPicker.setOnClickListener {
            val initial = if (params.hasSelectedColor) params.targetColor else Color.WHITE
            ColorPickerDialogHelper.show(
                context = this,
                initialColor = initial,
                titleRes = R.string.bg_rem_color_picker
            ) { chosen ->
                finalizeRefinedRuleIfOpen()
                activeRuleId = null
                activeRuleBaselineAlpha = null
                sampledTransparentOnly = false
                params = params.copy(
                    sampledX = -1,
                    sampledY = -1,
                    targetColor = chosen,
                    hasSelectedColor = true
                )
                binding.bgRemoverCanvas.updateSampleMarker(-1, -1, chosen)
                currentMode = BgRemoverInteractionMode.EYEDROPPER
                binding.bgRemoverCanvas.interactionMode = currentMode
                updateUiChrome()
                scheduleLiveColorPreview(immediate = true)
            }
        }

        binding.btnRemoveSelectedColor.setOnClickListener {
            val eng = engine ?: return@setOnClickListener
            if (isCommitting) return@setOnClickListener
            if (!params.hasSelectedColor) {
                Snackbar.make(binding.root, R.string.bg_rem_error_no_color, Snackbar.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            val snapParams = params
            val wasRefining = isRefiningCommittedRule
            val existingRuleId = activeRuleId
            val existingBaseline = activeRuleBaselineAlpha
            previewRenderJob?.cancel()
            isCommitting = true
            binding.btnRemoveSelectedColor.isEnabled = false
            lifecycleScope.launch {
                try {
                    var savedBaseline: ByteArray? = existingBaseline
                    val committed = withContext(previewDispatcher) {
                        if (wasRefining && existingBaseline != null && existingRuleId != null) {
                            eng.replaceCommitFromBaseline(existingBaseline, snapParams)
                            true
                        } else {
                            savedBaseline = eng.snapshotBaseAlpha()
                            eng.commitColorRemoval(snapParams)
                        }
                    }
                    if (isFinishing || isDestroyed) return@launch
                    if (committed) {
                        sampledTransparentOnly = false
                        isRefiningCommittedRule = false
                        if (wasRefining && existingRuleId != null) {
                            val idx = committedRules.indexOfFirst { it.id == existingRuleId }
                            if (idx >= 0) {
                                committedRules[idx] = committedRules[idx].copy(params = snapParams)
                            }
                        } else {
                            val rule = CommittedColorRule(params = snapParams)
                            committedRules.add(rule)
                            activeRuleId = rule.id
                            activeRuleBaselineAlpha = savedBaseline
                        }
                        params = params.copy(hasSelectedColor = false)
                        binding.bgRemoverCanvas.updateSampleMarker(-1, -1, params.targetColor)
                        renderCommittedImmediately()
                        refreshRemovedColorChips()
                        Snackbar.make(binding.root, R.string.bg_rem_color_removed_toast, Snackbar.LENGTH_SHORT).show()
                    } else if (sampledTransparentOnly) {
                        Snackbar.make(binding.root, R.string.bg_rem_transparent_area_hint, Snackbar.LENGTH_SHORT).show()
                    }
                } finally {
                    isCommitting = false
                    if (!isFinishing && !isDestroyed) {
                        updateUiChrome()
                    }
                }
            }
        }

        binding.btnModeRestore.setOnClickListener {
            finalizeRefinedRuleIfOpen()
            currentMode = BgRemoverInteractionMode.RESTORE
            binding.bgRemoverCanvas.interactionMode = currentMode
            updateUiChrome()
        }

        binding.btnModeZoomPan.setOnClickListener {
            currentMode = BgRemoverInteractionMode.ZOOM_PAN
            binding.bgRemoverCanvas.interactionMode = currentMode
            updateUiChrome()
        }

        binding.btnModeContiguous.setOnClickListener {
            val nextContiguous = !params.contiguousMode
            val nextGlobal = if (!nextContiguous && !params.globalColorMode) true else params.globalColorMode
            params = params.copy(contiguousMode = nextContiguous, globalColorMode = nextGlobal)
            ensureActiveColorForAdjustment()
            val eng = engine
            sampledTransparentOnly = eng != null &&
                params.hasSelectedColor &&
                params.sampledX >= 0 &&
                params.sampledY >= 0 &&
                eng.currentAlphaAt(params.sampledX, params.sampledY) <= 4 &&
                nextContiguous &&
                !nextGlobal
            updateUiChrome()
            scheduleLiveColorPreview(immediate = true)
        }

        binding.btnModeGlobalColor.setOnClickListener {
            val nextGlobal = !params.globalColorMode
            val nextContiguous = if (!nextGlobal && !params.contiguousMode) true else params.contiguousMode
            params = params.copy(contiguousMode = nextContiguous, globalColorMode = nextGlobal)
            ensureActiveColorForAdjustment()
            val eng = engine
            sampledTransparentOnly = eng != null &&
                params.hasSelectedColor &&
                params.sampledX >= 0 &&
                params.sampledY >= 0 &&
                eng.currentAlphaAt(params.sampledX, params.sampledY) <= 4 &&
                nextContiguous &&
                !nextGlobal
            updateUiChrome()
            scheduleLiveColorPreview(immediate = true)
        }

        binding.btnModeSoftRemoval.setOnClickListener {
            if (!params.softRemoval) {
                params = params.copy(softRemoval = true)
                ensureActiveColorForAdjustment()
                updateUiChrome()
                scheduleLiveColorPreview(immediate = true)
            }
        }

        binding.btnModeHardRemoval.setOnClickListener {
            if (params.softRemoval) {
                params = params.copy(softRemoval = false)
                ensureActiveColorForAdjustment()
                updateUiChrome()
                scheduleLiveColorPreview(immediate = true)
            }
        }
    }

    private fun setupSliders() {
        syncSlidersFromParams()

        val colorSliders = listOf(
            binding.sliderTolerance,
            binding.sliderThreshold,
            binding.sliderFeather,
            binding.sliderEdgeSmooth,
            binding.sliderEdgeRefinement,
            binding.sliderOpacity,
            binding.sliderBrushSize,
            binding.sliderBrushHardness,
            binding.sliderBrushFeather,
            binding.sliderBrushOpacity
        )
        colorSliders.forEach { slider ->
            slider.addOnSliderTouchListener(object : Slider.OnSliderTouchListener {
                override fun onStartTrackingTouch(slider: Slider) {
                    binding.scrollBgRemSliders.requestDisallowInterceptTouchEvent(true)
                }

                override fun onStopTrackingTouch(slider: Slider) {
                    binding.scrollBgRemSliders.requestDisallowInterceptTouchEvent(false)
                }
            })
        }

        binding.sliderTolerance.addOnChangeListener { _, value, fromUser ->
            if (fromUser) {
                params = params.copy(tolerance = value)
                binding.tvToleranceVal.text = value.roundToInt().toString()
                if (ensureActiveColorForAdjustment()) {
                    updateUiChrome()
                    scheduleLiveColorPreview()
                }
            }
        }
        binding.sliderThreshold.addOnChangeListener { _, value, fromUser ->
            if (fromUser) {
                params = params.copy(threshold = value)
                binding.tvThresholdVal.text = getString(R.string.percent_format, value.roundToInt())
                if (ensureActiveColorForAdjustment()) {
                    updateUiChrome()
                    scheduleLiveColorPreview()
                }
            }
        }
        binding.sliderFeather.addOnChangeListener { _, value, fromUser ->
            if (fromUser) {
                params = params.copy(feather = value)
                binding.tvFeatherVal.text = value.roundToInt().toString()
                if (ensureActiveColorForAdjustment()) {
                    updateUiChrome()
                    scheduleLiveColorPreview()
                }
            }
        }
        binding.sliderEdgeSmooth.addOnChangeListener { _, value, fromUser ->
            if (fromUser) {
                params = params.copy(edgeSmooth = value)
                binding.tvEdgeSmoothVal.text = value.roundToInt().toString()
                if (ensureActiveColorForAdjustment()) {
                    updateUiChrome()
                    scheduleLiveColorPreview()
                }
            }
        }
        binding.sliderEdgeRefinement.addOnChangeListener { _, value, fromUser ->
            if (fromUser) {
                params = params.copy(edgeRefinement = value)
                binding.tvEdgeRefinementVal.text = value.roundToInt().toString()
                if (ensureActiveColorForAdjustment()) {
                    updateUiChrome()
                    scheduleLiveColorPreview()
                }
            }
        }
        binding.sliderOpacity.addOnChangeListener { _, value, fromUser ->
            if (fromUser) {
                params = params.copy(opacity = value)
                binding.tvOpacityVal.text = getString(R.string.percent_format, value.roundToInt())
                if (ensureActiveColorForAdjustment()) {
                    updateUiChrome()
                    scheduleLiveColorPreview()
                }
            }
        }

        binding.sliderBrushSize.addOnChangeListener { _, value, fromUser ->
            if (fromUser) {
                brushParams = brushParams.copy(sizePx = value)
                binding.bgRemoverCanvas.restoreBrushSizePx = value
                binding.tvBrushSizeVal.text = "${value.roundToInt()} px"
            }
        }
        binding.sliderBrushHardness.addOnChangeListener { _, value, fromUser ->
            if (fromUser) {
                brushParams = brushParams.copy(hardness = value)
                binding.tvBrushHardnessVal.text = getString(R.string.percent_format, value.roundToInt())
            }
        }
        binding.sliderBrushFeather.addOnChangeListener { _, value, fromUser ->
            if (fromUser) {
                brushParams = brushParams.copy(feather = value)
                binding.tvBrushFeatherVal.text = getString(R.string.percent_format, value.roundToInt())
            }
        }
        binding.sliderBrushOpacity.addOnChangeListener { _, value, fromUser ->
            if (fromUser) {
                brushParams = brushParams.copy(opacity = value)
                binding.tvBrushOpacityVal.text = getString(R.string.percent_format, value.roundToInt())
            }
        }
    }

    private fun syncSlidersFromParams() {
        binding.sliderTolerance.setSnappedValue(params.tolerance)
        binding.tvToleranceVal.text = params.tolerance.roundToInt().toString()
        binding.sliderThreshold.setSnappedValue(params.threshold)
        binding.tvThresholdVal.text = getString(R.string.percent_format, params.threshold.roundToInt())
        binding.sliderFeather.setSnappedValue(params.feather)
        binding.tvFeatherVal.text = params.feather.roundToInt().toString()
        binding.sliderEdgeSmooth.setSnappedValue(params.edgeSmooth)
        binding.tvEdgeSmoothVal.text = params.edgeSmooth.roundToInt().toString()
        binding.sliderEdgeRefinement.setSnappedValue(params.edgeRefinement)
        binding.tvEdgeRefinementVal.text = params.edgeRefinement.roundToInt().toString()
        binding.sliderOpacity.setSnappedValue(params.opacity)
        binding.tvOpacityVal.text = getString(R.string.percent_format, params.opacity.roundToInt())

        binding.sliderBrushSize.setSnappedValue(brushParams.sizePx)
        binding.tvBrushSizeVal.text = "${brushParams.sizePx.roundToInt()} px"
        binding.bgRemoverCanvas.restoreBrushSizePx = brushParams.sizePx
        binding.sliderBrushHardness.setSnappedValue(brushParams.hardness)
        binding.tvBrushHardnessVal.text = getString(R.string.percent_format, brushParams.hardness.roundToInt())
        binding.sliderBrushFeather.setSnappedValue(brushParams.feather)
        binding.tvBrushFeatherVal.text = getString(R.string.percent_format, brushParams.feather.roundToInt())
        binding.sliderBrushOpacity.setSnappedValue(brushParams.opacity)
        binding.tvBrushOpacityVal.text = getString(R.string.percent_format, brushParams.opacity.roundToInt())
    }

    private fun refreshRemovedColorChips() {
        val container = binding.layoutRemovedColors
        container.removeAllViews()
        if (committedRules.isEmpty()) {
            binding.hsvRemovedColors.visibility = View.GONE
            return
        }
        binding.hsvRemovedColors.visibility = View.VISIBLE
        val dp = resources.displayMetrics.density

        val label = TextView(this).apply {
            text = getString(R.string.bg_rem_removed_colors)
            textSize = 11f
            setTextColor(ContextCompat.getColor(this@CustomBgRemoverActivity, R.color.text_secondary))
            setPadding(0, 0, (6 * dp).roundToInt(), 0)
        }
        container.addView(label)

        committedRules.forEach { rule ->
            val chip = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setBackgroundResource(R.drawable.bg_pill_dark)
                val padH = (8 * dp).roundToInt()
                val padV = (4 * dp).roundToInt()
                setPadding(padH, padV, padH, padV)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    marginEnd = (6 * dp).roundToInt()
                }
            }

            val swatch = View(this).apply {
                val sz = (12 * dp).roundToInt()
                layoutParams = LinearLayout.LayoutParams(sz, sz).apply {
                    marginEnd = (5 * dp).roundToInt()
                }
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(rule.params.targetColor)
                    setStroke(1, ContextCompat.getColor(this@CustomBgRemoverActivity, R.color.border_hairline))
                }
            }
            val hex = TextView(this).apply {
                text = ColorStudioManager.formatHexColor(rule.params.targetColor, includeAlpha = false)
                textSize = 11f
                setTextColor(ContextCompat.getColor(this@CustomBgRemoverActivity, R.color.text_primary))
            }
            val removeBtn = TextView(this).apply {
                text = " ×"
                textSize = 13f
                setTextColor(ContextCompat.getColor(this@CustomBgRemoverActivity, R.color.accent_coral))
                setPadding((4 * dp).roundToInt(), 0, 0, 0)
                setOnClickListener {
                    removeColorRule(rule.id)
                }
            }
            chip.addView(swatch)
            chip.addView(hex)
            chip.addView(removeBtn)
            container.addView(chip)
        }
    }

    private fun removeColorRule(ruleId: String) {
        val eng = engine ?: return
        if (isCommitting) return
        previewRenderJob?.cancel()
        finalizeRefinedRuleIfOpen()
        val removed = committedRules.removeAll { it.id == ruleId }
        if (!removed) return
        if (activeRuleId == ruleId) {
            activeRuleId = null
            activeRuleBaselineAlpha = null
        }
        eng.rebuildFromRules(committedRules.map { it.params }, pushUndo = true)
        if (params.hasSelectedColor) {
            scheduleLiveColorPreview(immediate = true)
        } else {
            renderCommittedImmediately()
        }
        refreshRemovedColorChips()
        updateUiChrome()
    }

    private fun loadSourceBitmap() {
        if (sourceImagePath.isBlank() || !File(sourceImagePath).exists()) {
            Snackbar.make(binding.root, R.string.bg_rem_error_load, Snackbar.LENGTH_LONG).show()
            setResult(RESULT_CANCELED)
            finish()
            return
        }
        binding.progressBgRemover.visibility = View.VISIBLE
        lifecycleScope.launch {
            val prepared = withContext(Dispatchers.IO) {
                val loadedBmp = decodeWorkingBitmap(sourceImagePath, maxDim = 2048)
                if (loadedBmp == null || loadedBmp.isRecycled) return@withContext null
                try {
                    val newEngine = BgRemoverEngine(loadedBmp)
                    val workingPreview = Bitmap.createBitmap(
                        newEngine.width,
                        newEngine.height,
                        Bitmap.Config.ARGB_8888
                    )
                    newEngine.renderIntoBitmap(workingPreview)
                    newEngine to workingPreview
                } catch (_: OutOfMemoryError) {
                    null
                } finally {
                    if (!loadedBmp.isRecycled) loadedBmp.recycle()
                }
            }
            if (isFinishing || isDestroyed) {
                prepared?.second?.let { if (!it.isRecycled) it.recycle() }
                return@launch
            }
            binding.progressBgRemover.visibility = View.GONE
            if (prepared == null) {
                Snackbar.make(binding.root, R.string.bg_rem_error_load, Snackbar.LENGTH_LONG).show()
                setResult(RESULT_CANCELED)
                finish()
                return@launch
            }
            engine = prepared.first
            previewBitmap = prepared.second
            binding.bgRemoverCanvas.setPreviewBitmap(prepared.second, resetView = true)
            updateUiChrome()
        }
    }

    private fun scheduleLiveColorPreview(immediate: Boolean = false) {
        val eng = engine ?: return
        val bmp = previewBitmap ?: return
        if (bmp.isRecycled || isFinishing || isDestroyed) return
        val snapshotParams = params
        if (!snapshotParams.hasSelectedColor) {
            renderCommittedImmediately()
            return
        }
        previewRenderJob?.cancel()
        previewRenderJob = lifecycleScope.launch {
            if (!immediate) {
                delay(35L)
            }
            val alpha = try {
                withContext(previewDispatcher) {
                    eng.computePreviewAlpha(snapshotParams) { !isActive }
                }
            } catch (_: CancellationException) {
                return@launch
            }
            if (!isActive || isFinishing || isDestroyed || bmp.isRecycled) return@launch
            eng.renderIntoBitmap(bmp, alpha)
            binding.bgRemoverCanvas.invalidate()
        }
    }

    private fun renderCommittedImmediately() {
        previewRenderJob?.cancel()
        val eng = engine ?: return
        val bmp = previewBitmap ?: return
        if (bmp.isRecycled || isFinishing || isDestroyed) return
        eng.renderIntoBitmap(bmp)
        binding.bgRemoverCanvas.invalidate()
    }

    private fun commitAndReturnResult() {
        val eng = engine
        if (eng == null) {
            setResult(RESULT_CANCELED)
            finish()
            return
        }
        if (isCommitting) return
        isCommitting = true
        previewRenderJob?.cancel()
        binding.progressBgRemover.visibility = View.VISIBLE
        binding.btnBgRemApply.isEnabled = false
        lifecycleScope.launch {
            val snapParams = params
            val wasRefining = isRefiningCommittedRule
            val existingRuleId = activeRuleId
            val existingBaseline = activeRuleBaselineAlpha
            val outPath = withContext(Dispatchers.IO) {
                if (snapParams.hasSelectedColor) {
                    if (wasRefining && existingBaseline != null && existingRuleId != null) {
                        eng.replaceCommitFromBaseline(existingBaseline, snapParams)
                    } else {
                        eng.commitColorRemoval(snapParams)
                    }
                }
                val outBmp = eng.buildOutputBitmap()
                try {
                    val dir = File(cacheDir, "pixora_images").apply { if (!exists()) mkdirs() }
                    val outFile = File(dir, "bgrem_${UUID.randomUUID()}.png")
                    FileOutputStream(outFile).use { stream ->
                        outBmp.compress(Bitmap.CompressFormat.PNG, 100, stream)
                        stream.flush()
                    }
                    outFile.absolutePath
                } finally {
                    if (!outBmp.isRecycled) outBmp.recycle()
                }
            }
            isCommitting = false
            if (isFinishing || isDestroyed) return@launch
            binding.progressBgRemover.visibility = View.GONE
            if (outPath.isNotBlank() && File(outPath).exists()) {
                setResult(
                    RESULT_OK,
                    Intent()
                        .putExtra(EXTRA_LAYER_ID, targetLayerId)
                        .putExtra(EXTRA_RESULT_IMAGE_PATH, outPath)
                )
            } else {
                setResult(RESULT_CANCELED)
            }
            finish()
        }
    }

    private fun updateUiChrome() {
        val eng = engine
        val canUndo = eng?.canUndo() == true
        val canRedo = eng?.canRedo() == true
        binding.btnBgRemUndo.isEnabled = canUndo
        binding.btnBgRemUndo.alpha = if (canUndo) 1f else 0.35f
        binding.btnBgRemRedo.isEnabled = canRedo
        binding.btnBgRemRedo.alpha = if (canRedo) 1f else 0.35f

        val isRestore = currentMode == BgRemoverInteractionMode.RESTORE
        binding.layoutColorRemovalSliders.visibility = if (isRestore) View.GONE else View.VISIBLE
        binding.layoutSelectionModeRow.visibility = if (isRestore) View.GONE else View.VISIBLE
        binding.layoutRestoreBrushSliders.visibility = if (isRestore) View.VISIBLE else View.GONE
        binding.hsvRemovedColors.visibility = if (!isRestore && committedRules.isNotEmpty()) View.VISIBLE else View.GONE

        styleModeButton(binding.btnModeEyedropper, currentMode == BgRemoverInteractionMode.EYEDROPPER)
        styleModeButton(binding.btnModeRestore, currentMode == BgRemoverInteractionMode.RESTORE)
        styleModeButton(binding.btnModeZoomPan, currentMode == BgRemoverInteractionMode.ZOOM_PAN)

        styleTogglePill(binding.btnModeContiguous, params.contiguousMode)
        styleTogglePill(binding.btnModeGlobalColor, params.globalColorMode)
        styleTogglePill(binding.btnModeSoftRemoval, params.softRemoval)
        styleTogglePill(binding.btnModeHardRemoval, !params.softRemoval)

        binding.btnRemoveSelectedColor.isEnabled = params.hasSelectedColor && !isRestore && !isCommitting
        binding.btnRemoveSelectedColor.alpha = if (params.hasSelectedColor && !isRestore && !isCommitting) 1f else 0.5f

        val swatchColor = if (params.hasSelectedColor) params.targetColor else Color.TRANSPARENT
        binding.viewSampledColorSwatch.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(swatchColor)
            setStroke(2, ContextCompat.getColor(this@CustomBgRemoverActivity, R.color.border_hairline))
        }

        binding.tvBgRemStatus.text = when {
            currentMode == BgRemoverInteractionMode.RESTORE -> getString(R.string.bg_rem_restore_hint)
            currentMode == BgRemoverInteractionMode.ZOOM_PAN -> getString(R.string.bg_rem_zoom_hint)
            sampledTransparentOnly -> getString(R.string.bg_rem_transparent_area_hint)
            isRefiningCommittedRule && params.hasSelectedColor -> getString(
                R.string.bg_rem_refining_label,
                ColorStudioManager.formatHexColor(params.targetColor, includeAlpha = false)
            )
            params.hasSelectedColor -> getString(
                R.string.bg_rem_sampled_label,
                ColorStudioManager.formatHexColor(params.targetColor, includeAlpha = false)
            )
            else -> getString(R.string.bg_rem_tap_sample_hint)
        }
    }

    private fun styleModeButton(button: com.google.android.material.button.MaterialButton, active: Boolean) {
        button.setBackgroundResource(if (active) R.drawable.bg_pill_coral else R.drawable.bg_pill_dark)
        val color = ContextCompat.getColor(this, if (active) R.color.text_primary else R.color.text_secondary)
        button.setTextColor(color)
        button.iconTint = android.content.res.ColorStateList.valueOf(color)
    }

    private fun styleTogglePill(view: TextView, active: Boolean) {
        view.setBackgroundResource(if (active) R.drawable.bg_pill_coral else R.drawable.bg_pill_dark)
        view.setTextColor(ContextCompat.getColor(this, if (active) R.color.text_primary else R.color.text_secondary))
    }

    private fun decodeWorkingBitmap(path: String, maxDim: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (max(bounds.outWidth, bounds.outHeight) / (sample * 2) >= maxDim) {
            sample *= 2
        }
        var decoded: Bitmap? = null
        repeat(3) {
            try {
                val opts = BitmapFactory.Options().apply {
                    inSampleSize = sample
                    inPreferredConfig = Bitmap.Config.ARGB_8888
                }
                decoded = BitmapFactory.decodeFile(path, opts)
                if (decoded != null) return@repeat
            } catch (_: OutOfMemoryError) {
                sample *= 2
            }
        }
        return decoded
    }

    override fun onDestroy() {
        previewRenderJob?.cancel()
        binding.bgRemoverCanvas.setPreviewBitmap(null, resetView = false)
        previewBitmap = null
        super.onDestroy()
    }

    companion object {
        const val EXTRA_LAYER_ID = "extra_layer_id"
        const val EXTRA_IMAGE_PATH = "extra_image_path"
        const val EXTRA_RESULT_IMAGE_PATH = "extra_result_image_path"

        fun createIntent(context: Context, layerId: String, imagePath: String): Intent {
            return Intent(context, CustomBgRemoverActivity::class.java)
                .putExtra(EXTRA_LAYER_ID, layerId)
                .putExtra(EXTRA_IMAGE_PATH, imagePath)
        }
    }
}

