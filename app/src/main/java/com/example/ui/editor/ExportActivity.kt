package com.example.ui.editor

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.example.R
import com.example.databinding.ActivityExportBinding
import com.example.engine.EditorSessionManager
import com.example.engine.ExportPresetManager
import com.example.engine.ImageExportManager
import com.example.model.EditorDocument
import com.example.model.ExportAspectPolicy
import com.example.model.ExportColorSpaceOption
import com.example.model.ExportFormat
import com.example.model.ExportQualityPreset
import com.example.model.ExportResolutionPreset
import com.example.model.ExportSettings
import com.example.utils.InsetsHelper
import com.google.android.material.snackbar.Snackbar
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

class ExportActivity : AppCompatActivity() {

    private lateinit var binding: ActivityExportBinding
    private lateinit var document: EditorDocument

    private var settings = ExportSettings(
        fileName = ImageExportManager.defaultFileName()
    )
    private var suppressUiCallbacks = false
    private var previewJob: Job? = null
    private var isExporting = false

    private val resPresetViews = mutableMapOf<ExportResolutionPreset, TextView>()
    private val qualityPresetViews = mutableMapOf<ExportQualityPreset, TextView>()

    private val createDocumentLauncher =
        registerForActivityResult(ActivityResultContracts.CreateDocument("*/*")) { uri: Uri? ->
            if (uri == null) {
                Snackbar.make(binding.root, R.string.picker_cancelled, Snackbar.LENGTH_SHORT).show()
                return@registerForActivityResult
            }
            performExport(targetSafUri = uri)
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val activeDoc = EditorSessionManager.getActiveDocument()
        if (activeDoc == null || !EditorSessionManager.hasActiveImage()) {
            finish()
            return
        }
        document = activeDoc

        enableEdgeToEdge()
        binding = ActivityExportBinding.inflate(layoutInflater)
        setContentView(binding.root)

        InsetsHelper.applyEdgeToEdgePadding(
            topTarget = binding.exportTopBar,
            bottomTarget = binding.exportBottomActions
        )

        settings = settings.copy(
            customWidth = document.originalWidth.coerceAtLeast(1080),
            customHeight = document.originalHeight.coerceAtLeast(1080),
            isLandscapeVariant = document.originalWidth > document.originalHeight,
            preserveTransparency = document.isTransparentCanvas
        )

        buildResolutionPresets()
        buildQualityPresets()
        setupListeners()
        renderUi()
        scheduleLivePreview(immediate = true)
    }

    private fun buildResolutionPresets() {
        val dp = resources.displayMetrics.density
        val container = binding.panelExportResolution.layoutExportResolutionPresets
        container.removeAllViews()
        ExportResolutionPreset.entries.forEach { preset ->
            val tv = createPill(getString(preset.labelRes), dp)
            tv.setOnClickListener {
                updateSettings {
                    val isLandscape = when (preset) {
                        ExportResolutionPreset.FULL_HD,
                        ExportResolutionPreset.ULTRA_HD -> true
                        ExportResolutionPreset.SD,
                        ExportResolutionPreset.HD -> false
                        else -> it.isLandscapeVariant
                    }
                    it.copy(
                        resolutionPreset = preset,
                        isLandscapeVariant = isLandscape
                    )
                }
            }
            resPresetViews[preset] = tv
            container.addView(tv)
        }
    }

    private fun buildQualityPresets() {
        val dp = resources.displayMetrics.density
        val container = binding.panelExportQuality.layoutQualityPresets
        container.removeAllViews()
        ExportQualityPreset.entries.forEach { preset ->
            val tv = createPill(getString(preset.labelRes), dp)
            tv.setOnClickListener {
                updateSettings {
                    it.copy(
                        qualityPreset = preset,
                        quality = if (preset == ExportQualityPreset.CUSTOM) it.quality else preset.qualityValue
                    )
                }
            }
            qualityPresetViews[preset] = tv
            container.addView(tv)
        }
    }

    private fun setupListeners() {
        binding.btnExportBack.setOnClickListener { finish() }

        // Format
        val fmt = binding.panelExportFormat
        fmt.btnExportFormatPng.setOnClickListener {
            updateSettings { it.copy(format = ExportFormat.PNG) }
        }
        fmt.btnExportFormatJpg.setOnClickListener {
            updateSettings { it.copy(format = ExportFormat.JPG, preserveTransparency = false) }
        }
        fmt.btnExportFormatWebp.setOnClickListener {
            updateSettings { it.copy(format = ExportFormat.WEBP) }
        }

        // Resolution Variant, Custom Dimensions & Framing
        val res = binding.panelExportResolution
        res.btnVariantPortrait.setOnClickListener {
            updateSettings { it.copy(isLandscapeVariant = false) }
        }
        res.btnVariantLandscape.setOnClickListener {
            updateSettings { it.copy(isLandscapeVariant = true) }
        }
        res.btnExportLockRatio.setOnClickListener {
            updateSettings { it.copy(lockAspectRatio = !it.lockAspectRatio) }
        }
        res.btnAspectPreserve.setOnClickListener {
            updateSettings { it.copy(aspectPolicy = ExportAspectPolicy.PRESERVE_ASPECT) }
        }
        res.btnAspectFit.setOnClickListener {
            updateSettings { it.copy(aspectPolicy = ExportAspectPolicy.FIT_CANVAS) }
        }
        res.btnAspectCrop.setOnClickListener {
            updateSettings { it.copy(aspectPolicy = ExportAspectPolicy.CROP_TO_FILL) }
        }

        res.etCustomExportWidth.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                if (suppressUiCallbacks) return
                val w = s?.toString()?.toIntOrNull()?.coerceIn(64, 8192) ?: return
                val ar = document.originalWidth.toFloat() / document.originalHeight.coerceAtLeast(1).toFloat()
                val h = if (settings.lockAspectRatio && ar > 0.01f) {
                    (w / ar).roundToInt().coerceIn(64, 8192)
                } else {
                    settings.customHeight
                }
                settings = settings.copy(customWidth = w, customHeight = h)
                if (settings.lockAspectRatio) {
                    suppressUiCallbacks = true
                    res.etCustomExportHeight.setText(h.toString())
                    suppressUiCallbacks = false
                }
                refreshEstimatesOnly()
            }
        })

        res.etCustomExportHeight.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                if (suppressUiCallbacks) return
                val h = s?.toString()?.toIntOrNull()?.coerceIn(64, 8192) ?: return
                val ar = document.originalWidth.toFloat() / document.originalHeight.coerceAtLeast(1).toFloat()
                val w = if (settings.lockAspectRatio && ar > 0.01f) {
                    (h * ar).roundToInt().coerceIn(64, 8192)
                } else {
                    settings.customWidth
                }
                settings = settings.copy(customWidth = w, customHeight = h)
                if (settings.lockAspectRatio) {
                    suppressUiCallbacks = true
                    res.etCustomExportWidth.setText(w.toString())
                    suppressUiCallbacks = false
                }
                refreshEstimatesOnly()
            }
        })

        // Quality slider
        binding.panelExportQuality.sliderExportQuality.addOnChangeListener { _, value, fromUser ->
            if (fromUser && !suppressUiCallbacks) {
                updateSettings {
                    it.copy(
                        qualityPreset = ExportQualityPreset.CUSTOM,
                        quality = value.roundToInt().coerceIn(10, 100)
                    )
                }
            }
        }

        // Metadata & Transparency
        binding.etStudioFileName.setText(settings.fileName)
        binding.etStudioFileName.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                if (!suppressUiCallbacks) {
                    settings = settings.copy(fileName = s?.toString().orEmpty())
                }
            }
        })

        binding.switchExportTransparency.setOnCheckedChangeListener { _, isChecked ->
            if (!suppressUiCallbacks) {
                updateSettings { it.copy(preserveTransparency = isChecked) }
            }
        }

        binding.btnDpi72.setOnClickListener { updateSettings { it.copy(dpi = 72) } }
        binding.btnDpi150.setOnClickListener { updateSettings { it.copy(dpi = 150) } }
        binding.btnDpi300.setOnClickListener { updateSettings { it.copy(dpi = 300) } }

        binding.btnCsSrgb.setOnClickListener {
            updateSettings { it.copy(colorSpace = ExportColorSpaceOption.SRGB) }
        }
        binding.btnCsP3.setOnClickListener {
            updateSettings { it.copy(colorSpace = ExportColorSpaceOption.DISPLAY_P3) }
        }

        // Save buttons
        binding.btnExportSaveGallery.setOnClickListener {
            performExport(targetSafUri = null)
        }
        binding.btnExportSaveFolder.setOnClickListener {
            val base = ImageExportManager.sanitizeFileName(settings.fileName)
                .ifBlank { ImageExportManager.defaultFileName() }
            createDocumentLauncher.launch("$base.${settings.format.extension}")
        }
    }

    private fun updateSettings(transform: (ExportSettings) -> ExportSettings) {
        settings = transform(settings)
        renderUi()
        scheduleLivePreview(immediate = false)
    }

    private fun effectiveCanvasDimensions(): Pair<Int, Int> {
        return com.example.engine.ImageTransformManager.computeOutputDimensions(
            originalWidth = document.originalWidth,
            originalHeight = document.originalHeight,
            transform = document.snapshot.transform
        )
    }

    private fun refreshEstimatesOnly() {
        val (effW, effH) = effectiveCanvasDimensions()
        val (outW, outH) = ExportPresetManager.resolveOutputDimensions(
            canvasW = effW,
            canvasH = effH,
            settings = settings
        )
        binding.tvExportHeaderDims.text = getString(R.string.export_dimensions_format, outW, outH)
        val est = ExportPresetManager.estimateFileSizeBytes(
            width = outW,
            height = outH,
            format = settings.format,
            quality = settings.quality,
            preserveTransparency = settings.preserveTransparency
        )
        binding.tvExportEstSize.text = getString(R.string.export_est_size_label, ExportPresetManager.formatByteSize(est))
        scheduleLivePreview(immediate = false)
    }

    private fun renderUi() {
        suppressUiCallbacks = true
        try {
            val (effW, effH) = effectiveCanvasDimensions()
            val (outW, outH) = ExportPresetManager.resolveOutputDimensions(
                canvasW = effW,
                canvasH = effH,
                settings = settings
            )
            binding.tvExportHeaderDims.text = getString(R.string.export_dimensions_format, outW, outH)
            val est = ExportPresetManager.estimateFileSizeBytes(
                width = outW,
                height = outH,
                format = settings.format,
                quality = settings.quality,
                preserveTransparency = settings.preserveTransparency
            )
            binding.tvExportEstSize.text = getString(R.string.export_est_size_label, ExportPresetManager.formatByteSize(est))

            // Format
            val fmt = binding.panelExportFormat
            stylePill(fmt.btnExportFormatPng, settings.format == ExportFormat.PNG)
            stylePill(fmt.btnExportFormatJpg, settings.format == ExportFormat.JPG)
            stylePill(fmt.btnExportFormatWebp, settings.format == ExportFormat.WEBP)
            fmt.tvExportFormatDesc.text = when (settings.format) {
                ExportFormat.PNG -> getString(R.string.export_png_lossless_note)
                ExportFormat.JPG -> "High-efficiency photographic JPEG (opaque canvas)."
                ExportFormat.WEBP -> "Modern WebP supporting alpha transparency & small files."
            }

            // Resolution
            val res = binding.panelExportResolution
            resPresetViews.forEach { (preset, tv) -> stylePill(tv, settings.resolutionPreset == preset) }
            val showVariant = settings.resolutionPreset in listOf(
                ExportResolutionPreset.SD,
                ExportResolutionPreset.HD,
                ExportResolutionPreset.FULL_HD,
                ExportResolutionPreset.ULTRA_HD
            )
            res.rowExportVariant.visibility = if (showVariant) View.VISIBLE else View.GONE
            stylePill(res.btnVariantPortrait, !settings.isLandscapeVariant)
            stylePill(res.btnVariantLandscape, settings.isLandscapeVariant)

            val isCustom = settings.resolutionPreset == ExportResolutionPreset.CUSTOM
            res.rowExportCustomDims.visibility = if (isCustom) View.VISIBLE else View.GONE
            if (isCustom) {
                if (res.etCustomExportWidth.text.toString().toIntOrNull() != settings.customWidth) {
                    res.etCustomExportWidth.setText(settings.customWidth.toString())
                }
                if (res.etCustomExportHeight.text.toString().toIntOrNull() != settings.customHeight) {
                    res.etCustomExportHeight.setText(settings.customHeight.toString())
                }
                stylePill(res.btnExportLockRatio, settings.lockAspectRatio)
            }

            stylePill(res.btnAspectPreserve, settings.aspectPolicy == ExportAspectPolicy.PRESERVE_ASPECT)
            stylePill(res.btnAspectFit, settings.aspectPolicy == ExportAspectPolicy.FIT_CANVAS)
            stylePill(res.btnAspectCrop, settings.aspectPolicy == ExportAspectPolicy.CROP_TO_FILL)

            // Quality
            val qual = binding.panelExportQuality
            val isPng = settings.format == ExportFormat.PNG
            qual.scrollQualityPresets.visibility = if (isPng) View.GONE else View.VISIBLE
            qual.sliderExportQuality.visibility = if (isPng) View.GONE else View.VISIBLE
            qual.tvExportPngLosslessBanner.visibility = if (isPng) View.VISIBLE else View.GONE
            if (isPng) {
                qual.tvExportQualityValue.text = getString(R.string.export_lossless)
            } else {
                qual.tvExportQualityValue.text = getString(R.string.percent_format, settings.quality)
                qual.sliderExportQuality.value = settings.quality.toFloat().coerceIn(10f, 100f)
                qualityPresetViews.forEach { (p, tv) -> stylePill(tv, settings.qualityPreset == p) }
            }

            // Metadata & Transparency
            binding.switchExportTransparency.isEnabled = settings.format != ExportFormat.JPG
            binding.switchExportTransparency.isChecked =
                settings.format != ExportFormat.JPG && settings.preserveTransparency

            stylePill(binding.btnDpi72, settings.dpi == 72)
            stylePill(binding.btnDpi150, settings.dpi == 150)
            stylePill(binding.btnDpi300, settings.dpi == 300)

            stylePill(binding.btnCsSrgb, settings.colorSpace == ExportColorSpaceOption.SRGB)
            stylePill(binding.btnCsP3, settings.colorSpace == ExportColorSpaceOption.DISPLAY_P3)
        } finally {
            suppressUiCallbacks = false
        }
    }

    private fun scheduleLivePreview(immediate: Boolean) {
        val previewSrc = document.originalPreviewBitmap ?: return
        if (previewSrc.isRecycled) return
        previewJob?.cancel()
        previewJob = lifecycleScope.launch {
            if (!immediate) delay(90)
            binding.exportPreviewProgress.visibility = View.VISIBLE
            val (effW, effH) = effectiveCanvasDimensions()
            val payload = ImageExportManager.generateLivePreview(
                context = applicationContext,
                previewSourceBitmap = previewSrc,
                snapshot = document.snapshot,
                settings = settings,
                fullCanvasW = effW,
                fullCanvasH = effH
            )
            binding.exportPreviewProgress.visibility = View.GONE
            binding.ivExportLivePreview.setImageBitmap(payload.previewBitmap)
            binding.tvExportHeaderDims.text =
                getString(R.string.export_dimensions_format, payload.outputWidth, payload.outputHeight)
            binding.tvExportEstSize.text = getString(
                R.string.export_est_size_label,
                ExportPresetManager.formatByteSize(payload.estimatedBytes)
            )
        }
    }

    private fun performExport(targetSafUri: Uri?) {
        if (isExporting) return
        isExporting = true
        binding.exportSaveProgress.visibility = View.VISIBLE
        binding.btnExportSaveGallery.isEnabled = false
        binding.btnExportSaveFolder.isEnabled = false

        lifecycleScope.launch {
            val result = ImageExportManager.exportWithSettings(
                context = applicationContext,
                sourceUri = document.sourceUri,
                sourceDrawableRes = document.sourceDrawableRes,
                cachedSourceFilePath = document.cachedSourceFilePath,
                snapshot = document.snapshot,
                settings = settings,
                targetSafUri = targetSafUri,
                isBlankProject = document.isBlankProject,
                blankWidth = document.originalWidth,
                blankHeight = document.originalHeight,
                blankBackgroundColor = document.canvasBackgroundColor
            )
            isExporting = false
            binding.exportSaveProgress.visibility = View.GONE
            binding.btnExportSaveGallery.isEnabled = true
            binding.btnExportSaveFolder.isEnabled = true

            result.onSuccess { res ->
                EditorSessionManager.markExportedClean()
                val sizeLabel = ExportPresetManager.formatByteSize(res.fileSizeBytes)
                val msg = if (targetSafUri != null) {
                    getString(R.string.export_saved_folder_success, res.fileName, res.width, res.height, sizeLabel)
                } else {
                    getString(R.string.export_saved_gallery_success, res.fileName, res.width, res.height, sizeLabel)
                }
                setResult(
                    Activity.RESULT_OK,
                    Intent().apply {
                        putExtra(EXTRA_EXPORT_MESSAGE, msg)
                    }
                )
                finish()
            }.onFailure { err ->
                Snackbar.make(
                    binding.root,
                    getString(R.string.export_error_generic, err.message ?: "Export failed"),
                    Snackbar.LENGTH_LONG
                ).show()
            }
        }
    }

    private fun createPill(label: String, dp: Float): TextView {
        return TextView(this).apply {
            text = label
            textSize = 11f
            gravity = Gravity.CENTER
            setPadding((11 * dp).roundToInt(), 0, (11 * dp).roundToInt(), 0)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                (30 * dp).roundToInt()
            ).apply {
                marginEnd = (6 * dp).roundToInt()
            }
            setBackgroundResource(R.drawable.bg_pill_dark)
            setTextColor(ContextCompat.getColor(this@ExportActivity, R.color.text_secondary))
        }
    }

    private fun stylePill(view: TextView, active: Boolean) {
        view.setBackgroundResource(if (active) R.drawable.bg_pill_coral else R.drawable.bg_pill_dark)
        view.setTextColor(
            ContextCompat.getColor(
                this,
                if (active) R.color.text_primary else R.color.text_secondary
            )
        )
    }

    companion object {
        const val EXTRA_EXPORT_MESSAGE = "extra_export_result_message"
    }
}
