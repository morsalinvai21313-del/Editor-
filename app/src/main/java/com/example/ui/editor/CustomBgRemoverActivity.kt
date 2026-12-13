package com.example.ui.editor

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.View
import androidx.activity.OnBackPressedCallback
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.example.R
import com.example.databinding.ActivityCustomBgRemoverBinding
import com.example.engine.BgRemoverEngine
import com.example.engine.BgRemoverParams
import com.example.engine.ColorStudioManager
import com.example.engine.RestoreBrushParams
import com.example.ui.widgets.BgRemoverInteractionMode
import com.example.utils.InsetsHelper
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

class CustomBgRemoverActivity : AppCompatActivity() {

    private lateinit var binding: ActivityCustomBgRemoverBinding

    private var targetLayerId: String = ""
    private var sourceImagePath: String = ""
    private var engine: BgRemoverEngine? = null
    private var previewBitmap: Bitmap? = null
    private var previewRenderJob: Job? = null
    private var isCommitting = false
    @OptIn(ExperimentalCoroutinesApi::class)
    private val previewDispatcher = Dispatchers.Default.limitedParallelism(1)

    private var params = BgRemoverParams()
    private var brushParams = RestoreBrushParams()
    private var currentMode = BgRemoverInteractionMode.EYEDROPPER
    private var sampledTransparentOnly = false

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

    private fun setupTopBar() {
        binding.btnBgRemCancel.setOnClickListener {
            setResult(RESULT_CANCELED)
            finish()
        }
        binding.btnBgRemUndo.setOnClickListener {
            if (isCommitting) return@setOnClickListener
            val eng = engine ?: return@setOnClickListener
            previewRenderJob?.cancel()
            if (eng.undo()) {
                sampledTransparentOnly = false
                params = params.copy(hasSelectedColor = false)
                renderCommittedImmediately()
                updateUiChrome()
            }
        }
        binding.btnBgRemRedo.setOnClickListener {
            if (isCommitting) return@setOnClickListener
            val eng = engine ?: return@setOnClickListener
            previewRenderJob?.cancel()
            if (eng.redo()) {
                sampledTransparentOnly = false
                params = params.copy(hasSelectedColor = false)
                renderCommittedImmediately()
                updateUiChrome()
            }
        }
        binding.btnBgRemReset.setOnClickListener {
            if (isCommitting) return@setOnClickListener
            val eng = engine ?: return@setOnClickListener
            previewRenderJob?.cancel()
            eng.resetAll()
            sampledTransparentOnly = false
            params = BgRemoverParams(
                contiguousMode = params.contiguousMode,
                globalColorMode = params.globalColorMode
            )
            syncSlidersFromParams()
            binding.bgRemoverCanvas.updateSampleMarker(-1, -1, Color.WHITE)
            renderCommittedImmediately()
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
                if (params.hasSelectedColor) {
                    eng.commitColorRemoval(params)
                    sampledTransparentOnly = false
                    params = params.copy(hasSelectedColor = false)
                    binding.bgRemoverCanvas.updateSampleMarker(-1, -1, params.targetColor)
                }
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
            previewRenderJob?.cancel()
            isCommitting = true
            binding.btnRemoveSelectedColor.isEnabled = false
            lifecycleScope.launch {
                try {
                    val committed = withContext(previewDispatcher) {
                        eng.commitColorRemoval(snapParams)
                    }
                    if (isFinishing || isDestroyed) return@launch
                    if (committed) {
                        sampledTransparentOnly = false
                        params = params.copy(hasSelectedColor = false, sampledX = -1, sampledY = -1)
                        binding.bgRemoverCanvas.updateSampleMarker(-1, -1, params.targetColor)
                        renderCommittedImmediately()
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
            // Keep at least one mode active so color removal always produces expected behavior
            val nextGlobal = if (!nextContiguous && !params.globalColorMode) true else params.globalColorMode
            params = params.copy(contiguousMode = nextContiguous, globalColorMode = nextGlobal)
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
    }

    private fun setupSliders() {
        syncSlidersFromParams()

        binding.sliderTolerance.addOnChangeListener { _, value, fromUser ->
            if (fromUser) {
                params = params.copy(tolerance = value)
                binding.tvToleranceVal.text = value.roundToInt().toString()
                scheduleLiveColorPreview()
            }
        }
        binding.sliderThreshold.addOnChangeListener { _, value, fromUser ->
            if (fromUser) {
                params = params.copy(threshold = value)
                binding.tvThresholdVal.text = getString(R.string.percent_format, value.roundToInt())
                scheduleLiveColorPreview()
            }
        }
        binding.sliderFeather.addOnChangeListener { _, value, fromUser ->
            if (fromUser) {
                params = params.copy(feather = value)
                binding.tvFeatherVal.text = value.roundToInt().toString()
                scheduleLiveColorPreview()
            }
        }
        binding.sliderEdgeSmooth.addOnChangeListener { _, value, fromUser ->
            if (fromUser) {
                params = params.copy(edgeSmooth = value)
                binding.tvEdgeSmoothVal.text = value.roundToInt().toString()
                scheduleLiveColorPreview()
            }
        }
        binding.sliderOpacity.addOnChangeListener { _, value, fromUser ->
            if (fromUser) {
                params = params.copy(opacity = value)
                binding.tvOpacityVal.text = getString(R.string.percent_format, value.roundToInt())
                scheduleLiveColorPreview()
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
        binding.sliderOpacity.setSnappedValue(params.opacity)
        binding.tvOpacityVal.text = getString(R.string.percent_format, params.opacity.roundToInt())

        binding.sliderBrushSize.setSnappedValue(brushParams.sizePx)
        binding.tvBrushSizeVal.text = "${brushParams.sizePx.roundToInt()} px"
        binding.bgRemoverCanvas.restoreBrushSizePx = brushParams.sizePx
        binding.sliderBrushHardness.setSnappedValue(brushParams.hardness)
        binding.tvBrushHardnessVal.text = getString(R.string.percent_format, brushParams.hardness.roundToInt())
        binding.sliderBrushFeather.setSnappedValue(brushParams.feather)
        binding.tvBrushFeatherVal.text = getString(R.string.percent_format, brushParams.feather.roundToInt())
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
                val loadedBmp = decodeWorkingBitmap(sourceImagePath, maxDim = 1280)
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
                delay(45L)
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
            val outPath = withContext(Dispatchers.IO) {
                if (snapParams.hasSelectedColor) {
                    eng.commitColorRemoval(snapParams)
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

        styleModeButton(binding.btnModeEyedropper, currentMode == BgRemoverInteractionMode.EYEDROPPER)
        styleModeButton(binding.btnModeRestore, currentMode == BgRemoverInteractionMode.RESTORE)
        styleModeButton(binding.btnModeZoomPan, currentMode == BgRemoverInteractionMode.ZOOM_PAN)

        styleTogglePill(binding.btnModeContiguous, params.contiguousMode)
        styleTogglePill(binding.btnModeGlobalColor, params.globalColorMode)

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

    private fun styleTogglePill(view: android.widget.TextView, active: Boolean) {
        view.setBackgroundResource(if (active) R.drawable.bg_pill_coral else R.drawable.bg_pill_dark)
        view.setTextColor(ContextCompat.getColor(this, if (active) R.color.text_primary else R.color.text_secondary))
    }

    private fun decodeWorkingBitmap(path: String, maxDim: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (max(bounds.outWidth, bounds.outHeight) / sample > maxDim) {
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
