package com.pixora.studio.activities

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Shader
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.pixora.studio.R
import com.pixora.studio.databinding.ActivityExportBinding
import com.pixora.studio.dialogs.ColorPickerDialogHelper
import com.pixora.studio.exporting.ExportPresetManager
import com.pixora.studio.exporting.ImageExportManager
import com.pixora.studio.managers.EditorSessionManager
import com.pixora.studio.managers.ImageTransformManager
import com.pixora.studio.models.EditorDocument
import com.pixora.studio.models.ExportAspectPolicy
import com.pixora.studio.models.ExportColorSpaceOption
import com.pixora.studio.models.ExportFormat
import com.pixora.studio.models.ExportProgress
import com.pixora.studio.models.ExportQualityPreset
import com.pixora.studio.models.ExportResolutionPreset
import com.pixora.studio.models.ExportScope
import com.pixora.studio.models.ExportSettings
import com.pixora.studio.models.ExportStage
import com.pixora.studio.utilities.InsetsHelper
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.snackbar.Snackbar
import kotlinx.coroutines.CancellationException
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
    private var activeExportJob: Job? = null
    private var isExporting = false
    private var hasInvalidCustomDims = false
    private var validSelectedLayerId: String? = null
    private var checkerboardDrawable: BitmapDrawable? = null
    private var hasConfirmedJpgFallback = false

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
        val requestedLayerId = intent.getStringExtra(EXTRA_SELECTED_LAYER_ID)
        validSelectedLayerId = requestedLayerId?.takeIf { document.snapshot.hasOverlayOrGroupId(it) }

        enableEdgeToEdge()
        binding = ActivityExportBinding.inflate(layoutInflater)
        setContentView(binding.root)

        InsetsHelper.applyEdgeToEdgePadding(
            topTarget = binding.exportTopBar,
            bottomTarget = binding.exportBottomActions
        )

        val defaultName = ImageExportManager.nextSequentialFileName(this)
        settings = settings.copy(
            fileName = defaultName,
            customWidth = document.originalWidth.coerceIn(
                ExportPresetManager.MIN_EXPORT_DIM,
                ExportPresetManager.MAX_EXPORT_DIM
            ),
            customHeight = document.originalHeight.coerceIn(
                ExportPresetManager.MIN_EXPORT_DIM,
                ExportPresetManager.MAX_EXPORT_DIM
            ),
            isLandscapeVariant = document.originalWidth > document.originalHeight,
            preserveTransparency = document.isTransparentCanvas || document.snapshot.background.isTransparent(),
            selectedLayerId = validSelectedLayerId,
            solidBackgroundFallbackColor = Color.WHITE
        )

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (isExporting) {
                    cancelActiveExport()
                } else {
                    isEnabled = false
                    onBackPressedDispatcher.onBackPressed()
                }
            }
        })

        buildCheckerboardDrawable()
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
                hasInvalidCustomDims = false
                updateSettings {
                    val isLandscape = when (preset) {
                        ExportResolutionPreset.FULL_HD,
                        ExportResolutionPreset.QHD_2K,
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

    private fun buildCheckerboardDrawable() {
        val dp = resources.displayMetrics.density
        val cellPx = (10f * dp).roundToInt().coerceIn(8, 28)
        val tile = Bitmap.createBitmap(cellPx * 2, cellPx * 2, Bitmap.Config.ARGB_8888)
        val c = Canvas(tile)
        val light = Paint().apply { color = 0xFF282830.toInt() }
        val dark = Paint().apply { color = 0xFF1B1B22.toInt() }
        c.drawRect(0f, 0f, (cellPx * 2).toFloat(), (cellPx * 2).toFloat(), dark)
        c.drawRect(0f, 0f, cellPx.toFloat(), cellPx.toFloat(), light)
        c.drawRect(cellPx.toFloat(), cellPx.toFloat(), (cellPx * 2).toFloat(), (cellPx * 2).toFloat(), light)
        checkerboardDrawable = BitmapDrawable(resources, tile).apply {
            setTileModeXY(Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)
        }
    }

    private fun setupListeners() {
        binding.btnExportBack.setOnClickListener {
            if (isExporting) cancelActiveExport() else finish()
        }

        binding.btnCancelExport.setOnClickListener {
            cancelActiveExport()
        }

        // Export Scope
        binding.btnScopeCanvas.setOnClickListener {
            updateSettings {
                it.copy(
                    scope = ExportScope.CANVAS,
                    preserveTransparency = if (it.format == ExportFormat.JPG) false else (document.isTransparentCanvas || document.snapshot.background.isTransparent() || it.preserveTransparency)
                )
            }
        }
        binding.btnScopeObject.setOnClickListener {
            val targetId = validSelectedLayerId
            if (targetId.isNullOrBlank()) {
                Snackbar.make(binding.root, R.string.export_no_object_selected, Snackbar.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            updateSettings {
                it.copy(
                    scope = ExportScope.SELECTED_OBJECT,
                    selectedLayerId = targetId,
                    preserveTransparency = it.format != ExportFormat.JPG
                )
            }
        }

        // Format
        val fmt = binding.panelExportFormat
        fmt.btnExportFormatPng.setOnClickListener {
            updateSettings {
                it.copy(
                    format = ExportFormat.PNG,
                    preserveTransparency = it.scope == ExportScope.SELECTED_OBJECT || document.isTransparentCanvas || document.snapshot.background.isTransparent() || it.preserveTransparency
                )
            }
        }
        fmt.btnExportFormatJpg.setOnClickListener {
            hasConfirmedJpgFallback = false
            updateSettings { it.copy(format = ExportFormat.JPG, preserveTransparency = false) }
        }
        fmt.btnExportFormatWebp.setOnClickListener {
            updateSettings {
                it.copy(
                    format = ExportFormat.WEBP,
                    preserveTransparency = it.scope == ExportScope.SELECTED_OBJECT || document.isTransparentCanvas || document.snapshot.background.isTransparent() || it.preserveTransparency
                )
            }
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
                val rawW = s?.toString()?.toIntOrNull()
                if (!ExportPresetManager.isValidDimension(rawW)) {
                    hasInvalidCustomDims = true
                    refreshMemoryAndActionButtonsOnly()
                    return
                }
                val w = rawW!!
                val ar = document.originalWidth.toFloat() / document.originalHeight.coerceAtLeast(1).toFloat()
                val h = if (settings.lockAspectRatio && ar > 0.01f) {
                    (w / ar).roundToInt().coerceIn(
                        ExportPresetManager.MIN_EXPORT_DIM,
                        ExportPresetManager.MAX_EXPORT_DIM
                    )
                } else {
                    settings.customHeight
                }
                hasInvalidCustomDims = !ExportPresetManager.isValidDimension(h)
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
                val rawH = s?.toString()?.toIntOrNull()
                if (!ExportPresetManager.isValidDimension(rawH)) {
                    hasInvalidCustomDims = true
                    refreshMemoryAndActionButtonsOnly()
                    return
                }
                val h = rawH!!
                val ar = document.originalWidth.toFloat() / document.originalHeight.coerceAtLeast(1).toFloat()
                val w = if (settings.lockAspectRatio && ar > 0.01f) {
                    (h * ar).roundToInt().coerceIn(
                        ExportPresetManager.MIN_EXPORT_DIM,
                        ExportPresetManager.MAX_EXPORT_DIM
                    )
                } else {
                    settings.customWidth
                }
                hasInvalidCustomDims = !ExportPresetManager.isValidDimension(w)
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

        binding.btnJpgBgWhite.setOnClickListener {
            hasConfirmedJpgFallback = true
            updateSettings { it.copy(solidBackgroundFallbackColor = Color.WHITE) }
        }
        binding.btnJpgBgCustom.setOnClickListener {
            ColorPickerDialogHelper.show(
                context = this,
                initialColor = settings.solidBackgroundFallbackColor,
                titleRes = R.string.export_jpg_bg_label
            ) { picked ->
                hasConfirmedJpgFallback = true
                updateSettings { it.copy(solidBackgroundFallbackColor = picked or (0xFF shl 24)) }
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
            ensureJpgFallbackThenRun {
                performExport(targetSafUri = null)
            }
        }
        binding.btnExportSaveFolder.setOnClickListener {
            ensureJpgFallbackThenRun {
                val base = ImageExportManager.sanitizeFileName(settings.fileName)
                    .ifBlank { ImageExportManager.nextSequentialFileName(this) }
                createDocumentLauncher.launch("$base.${settings.format.extension}")
            }
        }
    }

    private fun isExportContentTransparent(): Boolean {
        return settings.scope == ExportScope.SELECTED_OBJECT ||
            document.isTransparentCanvas ||
            document.snapshot.background.isTransparent()
    }

    private fun ensureJpgFallbackThenRun(onConfirmed: () -> Unit) {
        if (settings.format == ExportFormat.JPG && isExportContentTransparent() && !hasConfirmedJpgFallback) {
            showJpgTransparencyFallbackDialog(onConfirmed)
        } else {
            onConfirmed()
        }
    }

    private fun showJpgTransparencyFallbackDialog(onConfirmed: () -> Unit) {
        val options = arrayOf(
            getString(R.string.canvas_bg_white),
            getString(R.string.export_jpg_bg_black),
            getString(R.string.export_jpg_bg_charcoal),
            getString(R.string.bg_custom_color)
        )
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.export_jpg_prompt_title)
            .setMessage(R.string.export_jpg_prompt_message)
            .setItems(options) { _, which ->
                when (which) {
                    0 -> {
                        hasConfirmedJpgFallback = true
                        updateSettings { it.copy(solidBackgroundFallbackColor = Color.WHITE) }
                        onConfirmed()
                    }
                    1 -> {
                        hasConfirmedJpgFallback = true
                        updateSettings { it.copy(solidBackgroundFallbackColor = Color.BLACK) }
                        onConfirmed()
                    }
                    2 -> {
                        hasConfirmedJpgFallback = true
                        updateSettings { it.copy(solidBackgroundFallbackColor = 0xFF1F2430.toInt()) }
                        onConfirmed()
                    }
                    else -> {
                        ColorPickerDialogHelper.show(
                            context = this,
                            initialColor = settings.solidBackgroundFallbackColor,
                            titleRes = R.string.export_jpg_bg_label
                        ) { picked ->
                            hasConfirmedJpgFallback = true
                            updateSettings { it.copy(solidBackgroundFallbackColor = picked or (0xFF shl 24)) }
                            onConfirmed()
                        }
                    }
                }
            }
            .setNegativeButton(R.string.action_cancel, null)
            .show()
    }

    private fun updateSettings(transform: (ExportSettings) -> ExportSettings) {
        settings = transform(settings)
        renderUi()
        scheduleLivePreview(immediate = false)
    }

    private fun effectiveCanvasDimensions(): Pair<Int, Int> {
        return ImageTransformManager.computeOutputDimensions(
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
        refreshPreviewSummaryBadges()
        refreshMemoryAndActionButtonsOnly()
        scheduleLivePreview(immediate = false)
    }

    private fun refreshPreviewSummaryBadges() {
        val formatLabel = settings.format.name
        val qualityLabel = when (settings.format) {
            ExportFormat.PNG -> getString(R.string.export_lossless)
            ExportFormat.WEBP -> if (settings.quality >= 100) {
                getString(R.string.export_lossless)
            } else {
                getString(R.string.percent_format, settings.quality)
            }
            ExportFormat.JPG -> getString(R.string.percent_format, settings.quality)
        }
        binding.tvExportSummaryFormatQuality.text = getString(
            R.string.export_summary_format_quality,
            formatLabel,
            qualityLabel
        )

        val alphaActive = settings.format != ExportFormat.JPG && settings.preserveTransparency && isExportContentTransparent()
        binding.tvExportSummaryTransparency.text = getString(
            if (alphaActive) R.string.export_transparency_alpha else R.string.export_transparency_opaque
        )

        val csLabel = getString(settings.colorSpace.labelRes)
        binding.tvExportSummaryColorDpi.text = "$csLabel • ${settings.dpi} DPI"
    }

    private fun refreshMemoryAndActionButtonsOnly() {
        val (effW, effH) = effectiveCanvasDimensions()
        val (outW, outH) = ExportPresetManager.resolveOutputDimensions(
            canvasW = effW,
            canvasH = effH,
            settings = settings
        )
        val mem = ExportPresetManager.assessMemoryBudget(outW, outH)
        val isCustom = settings.resolutionPreset == ExportResolutionPreset.CUSTOM
        when {
            isCustom && hasInvalidCustomDims -> {
                binding.tvExportMemoryWarning.visibility = View.VISIBLE
                binding.tvExportMemoryWarning.text = getString(R.string.export_invalid_dims)
            }
            mem.isBlocked -> {
                binding.tvExportMemoryWarning.visibility = View.VISIBLE
                val maxMb = (Runtime.getRuntime().maxMemory() / (1024L * 1024L)).coerceAtLeast(128L)
                binding.tvExportMemoryWarning.text =
                    getString(R.string.export_mem_blocked, outW, outH, maxMb.toInt())
            }
            mem.isHighResolutionWarning -> {
                binding.tvExportMemoryWarning.visibility = View.VISIBLE
                binding.tvExportMemoryWarning.text =
                    getString(R.string.export_mem_warning, outW, outH, mem.estimatedPeakMb.toInt())
            }
            else -> {
                binding.tvExportMemoryWarning.visibility = View.GONE
            }
        }
        val canExport = !isExporting && !(isCustom && hasInvalidCustomDims) && !mem.isBlocked
        binding.btnExportSaveGallery.isEnabled = canExport
        binding.btnExportSaveFolder.isEnabled = canExport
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
            refreshPreviewSummaryBadges()
            refreshMemoryAndActionButtonsOnly()

            // Export Scope & Preview backdrop
            val isObjectScope = settings.scope == ExportScope.SELECTED_OBJECT && !validSelectedLayerId.isNullOrBlank()
            stylePill(binding.btnScopeCanvas, !isObjectScope)
            stylePill(binding.btnScopeObject, isObjectScope)
            binding.btnScopeObject.alpha = if (validSelectedLayerId != null) 1f else 0.5f
            val objLabel = validSelectedLayerId?.let { resolveLayerDisplayName(it) }
            binding.tvExportScopeObjectName.visibility = if (!objLabel.isNullOrBlank()) View.VISIBLE else View.GONE
            binding.tvExportScopeObjectName.text = objLabel.orEmpty()

            val showChecker = settings.format != ExportFormat.JPG && settings.preserveTransparency
            if (showChecker && checkerboardDrawable != null) {
                binding.frameExportPreview.background = checkerboardDrawable
            } else {
                binding.frameExportPreview.setBackgroundColor(ContextCompat.getColor(this, R.color.bg_canvas))
            }

            // Format
            val fmt = binding.panelExportFormat
            stylePill(fmt.btnExportFormatPng, settings.format == ExportFormat.PNG)
            stylePill(fmt.btnExportFormatJpg, settings.format == ExportFormat.JPG)
            stylePill(fmt.btnExportFormatWebp, settings.format == ExportFormat.WEBP)
            fmt.tvExportFormatDesc.text = when (settings.format) {
                ExportFormat.PNG -> getString(R.string.export_png_lossless_note)
                ExportFormat.JPG -> getString(R.string.export_format_jpg)
                ExportFormat.WEBP -> getString(R.string.export_format_webp)
            }

            // Resolution
            val res = binding.panelExportResolution
            resPresetViews.forEach { (preset, tv) -> stylePill(tv, settings.resolutionPreset == preset) }
            val showVariant = settings.resolutionPreset in listOf(
                ExportResolutionPreset.SD,
                ExportResolutionPreset.HD,
                ExportResolutionPreset.FULL_HD,
                ExportResolutionPreset.QHD_2K,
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

            // Metadata & Transparency / JPG Fallback Color
            val isJpg = settings.format == ExportFormat.JPG
            binding.rowExportTransparency.visibility = if (isJpg) View.GONE else View.VISIBLE
            binding.switchExportTransparency.isEnabled = !isJpg
            binding.switchExportTransparency.isChecked = !isJpg && settings.preserveTransparency

            binding.layoutJpgSolidBg.visibility = if (isJpg) View.VISIBLE else View.GONE
            if (isJpg) {
                val isWhite = (settings.solidBackgroundFallbackColor and 0x00FFFFFF) == (Color.WHITE and 0x00FFFFFF)
                stylePill(binding.btnJpgBgWhite, isWhite)
                stylePill(binding.btnJpgBgCustom, !isWhite)
                binding.viewJpgBgSwatch.background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(settings.solidBackgroundFallbackColor or (0xFF shl 24))
                    setStroke(
                        (1.5f * resources.displayMetrics.density).roundToInt(),
                        ContextCompat.getColor(this@ExportActivity, R.color.border_hairline)
                    )
                }
            }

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
            refreshPreviewSummaryBadges()
        }
    }

    private fun renderExportProgress(progress: ExportProgress) {
        val p = progress.percent.coerceIn(0, 100)
        binding.exportSaveProgress.progress = p
        binding.tvExportProgressPercent.text = getString(R.string.export_progress_percent, p)
        binding.tvExportProgressStage.text = when (progress.stage) {
            ExportStage.PREPARING -> getString(R.string.export_stage_preparing)
            ExportStage.RENDERING -> getString(R.string.export_stage_rendering)
            ExportStage.ENCODING -> getString(R.string.export_stage_encoding, settings.format.name)
            ExportStage.SAVING -> getString(R.string.export_stage_saving)
        }
    }

    private fun cancelActiveExport() {
        if (!isExporting) return
        activeExportJob?.cancel()
    }

    private fun performExport(targetSafUri: Uri?) {
        if (isExporting) return
        val (effW, effH) = effectiveCanvasDimensions()
        val (outW, outH) = ExportPresetManager.resolveOutputDimensions(effW, effH, settings)
        val mem = ExportPresetManager.assessMemoryBudget(outW, outH)
        if (mem.isBlocked) {
            val maxMb = (Runtime.getRuntime().maxMemory() / (1024L * 1024L)).coerceAtLeast(128L)
            Snackbar.make(
                binding.root,
                getString(R.string.export_mem_blocked, outW, outH, maxMb.toInt()),
                Snackbar.LENGTH_LONG
            ).show()
            return
        }

        isExporting = true
        binding.exportProgressContainer.visibility = View.VISIBLE
        renderExportProgress(ExportProgress(ExportStage.PREPARING, 2))
        binding.btnExportSaveGallery.isEnabled = false
        binding.btnExportSaveFolder.isEnabled = false

        activeExportJob = lifecycleScope.launch {
            try {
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
                    blankBackgroundColor = document.canvasBackgroundColor,
                    onProgress = { prog ->
                        runOnUiThread {
                            if (isExporting) {
                                renderExportProgress(prog)
                            }
                        }
                    }
                )
                isExporting = false
                binding.exportProgressContainer.visibility = View.GONE
                refreshMemoryAndActionButtonsOnly()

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
            } catch (_: CancellationException) {
                isExporting = false
                binding.exportProgressContainer.visibility = View.GONE
                refreshMemoryAndActionButtonsOnly()
                Snackbar.make(binding.root, R.string.export_cancelled_msg, Snackbar.LENGTH_SHORT).show()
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

    private fun resolveLayerDisplayName(layerId: String): String {
        val s = document.snapshot
        s.findTextLayer(layerId)?.let { return it.text.take(18).ifBlank { "Text" } }
        s.findShapeLayer(layerId)?.let {
            return it.customName?.takeIf { n -> n.isNotBlank() } ?: getString(it.type.labelRes)
        }
        s.findStickerLayer(layerId)?.let {
            return it.customName?.takeIf { n -> n.isNotBlank() }
                ?: if (it.labelRes != 0) getString(it.labelRes) else "Sticker"
        }
        s.findImageOverlay(layerId)?.let {
            return it.customName?.takeIf { n -> n.isNotBlank() } ?: "Image"
        }
        s.findMergedLayer(layerId)?.let { return it.customName.ifBlank { "Merged" } }
        s.findGroup(layerId)?.let { return it.name }
        return ""
    }

    companion object {
        const val EXTRA_EXPORT_MESSAGE = "extra_export_result_message"
        const val EXTRA_SELECTED_LAYER_ID = "extra_export_selected_layer_id"

        fun createIntent(context: Context, selectedLayerId: String?): Intent {
            return Intent(context, ExportActivity::class.java).apply {
                if (!selectedLayerId.isNullOrBlank()) {
                    putExtra(EXTRA_SELECTED_LAYER_ID, selectedLayerId)
                }
            }
        }
    }
}
