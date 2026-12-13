package com.example.ui.editor

import android.annotation.SuppressLint
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.annotation.DrawableRes
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import com.example.R
import com.example.data.HomeCatalog
import com.example.data.StickerCatalog
import com.example.data.StickerLibraryRepository
import com.example.databinding.ActivityEditorBinding
import com.example.engine.EditorSessionManager
import com.example.engine.FontManager
import com.example.engine.ImageExportManager
import com.example.engine.PixoraProjectRepository
import com.example.engine.ProjectRecoveryManager
import com.example.model.AdjustmentState
import com.example.model.AdjustmentType
import com.example.model.BackgroundGradientPreset
import com.example.model.BackgroundMode
import com.example.model.ContextualToolActionId
import com.example.model.ContextualToolItem
import com.example.model.ContextualToolbarResolver
import com.example.model.CropAspectRatio
import com.example.model.CustomFilterPreset
import com.example.model.EditorToolType
import com.example.model.FilterPreset
import com.example.model.FilterState
import com.example.model.NormalizedRect
import com.example.model.PixoraCanvasPreset
import com.example.model.PixoraProjectConfig
import com.example.model.PixoraProjectConstants
import com.example.model.TextShadowStyle
import com.example.model.ToolbarContextMode
import com.example.model.VectorToolMode
import com.example.model.VisualEffectType
import com.example.ui.editor.adapters.AdjustmentChipAdapter
import com.example.ui.editor.adapters.ColorSwatchAdapter
import com.example.ui.editor.adapters.CropRatioAdapter
import com.example.ui.editor.adapters.EditorToolAdapter
import com.example.ui.editor.adapters.FilterAdapter
import com.example.ui.editor.adapters.SwatchOption
import com.example.ui.editor.panels.AlignDistributePanelController
import com.example.ui.editor.panels.BlurStudioPanelController
import com.example.ui.editor.panels.CanvasGuidesPanelController
import com.example.ui.editor.panels.EffectsStudioPanelController
import com.example.ui.editor.panels.LayersPanelController
import com.example.ui.editor.panels.ShapeStudioPanelController
import com.example.ui.editor.panels.StickerStudioPanelController
import com.example.ui.editor.panels.TextStudioPanelController
import com.example.ui.editor.panels.TransformPanelController
import com.example.utils.InsetsHelper
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.snackbar.Snackbar
import com.google.android.material.textfield.TextInputEditText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.roundToInt

class EditorActivity : AppCompatActivity(), CanvasSetupBottomSheet.Listener, ExportOptionBottomSheet.Listener {

    private lateinit var binding: ActivityEditorBinding
    private val viewModel: EditorViewModel by viewModels()

    private lateinit var toolAdapter: EditorToolAdapter
    private lateinit var adjustmentAdapter: AdjustmentChipAdapter
    private lateinit var cropRatioAdapter: CropRatioAdapter
    private lateinit var filterAdapter: FilterAdapter
    private lateinit var bgSwatchAdapter: ColorSwatchAdapter
    private lateinit var textStudioController: TextStudioPanelController
    private lateinit var shapeStudioController: ShapeStudioPanelController
    private lateinit var stickerStudioController: StickerStudioPanelController
    private lateinit var effectsStudioController: EffectsStudioPanelController
    private lateinit var blurStudioController: BlurStudioPanelController
    private lateinit var transformPanelController: TransformPanelController
    private lateinit var alignDistributeController: AlignDistributePanelController
    private lateinit var canvasGuidesController: CanvasGuidesPanelController
    private lateinit var layersPanelController: LayersPanelController

    private var pendingInitialTool: EditorToolType? = null
    private var suppressSliderCallbacks = false
    private var lastLoadedCropToolState = false
    private var blankEmptyDismissed = false
    private var pendingSafProjectName: String? = null
    private var pendingExportPackId: String? = null
    private var activeToolbarMode: ToolbarContextMode? = null
    private var activeContextualActionId: ContextualToolActionId? = null
    private var lastToolbarHash: Int = 0

    private val customBgRemoverLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            activeContextualActionId = null
            if (result.resultCode == RESULT_OK && result.data != null) {
                val layerId = result.data?.getStringExtra(CustomBgRemoverActivity.EXTRA_LAYER_ID).orEmpty()
                val outPath = result.data?.getStringExtra(CustomBgRemoverActivity.EXTRA_RESULT_IMAGE_PATH).orEmpty()
                viewModel.applyCustomBgRemoverResult(layerId, outPath)
            }
        }

    private val pickMainPhotoLauncher =
        registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri: Uri? ->
            if (uri == null) {
                Snackbar.make(binding.root, R.string.picker_cancelled, Snackbar.LENGTH_SHORT).show()
                return@registerForActivityResult
            }
            takeBestEffortPersistablePermission(uri)
            HomeCatalog.addPickedPhoto(uri.toString())
            val toolToOpen = pendingInitialTool
            pendingInitialTool = null
            viewModel.loadNewImage(this, uri = uri, drawableRes = null, initialTool = toolToOpen)
        }

    private val pickBackgroundImageLauncher =
        registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri: Uri? ->
            if (uri == null) {
                Snackbar.make(binding.root, R.string.picker_cancelled, Snackbar.LENGTH_SHORT).show()
                return@registerForActivityResult
            }
            takeBestEffortPersistablePermission(uri)
            viewModel.setBackgroundImageUri(this, uri)
        }

    private val importStickerLauncher =
        registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris: List<Uri> ->
            if (uris.isEmpty()) return@registerForActivityResult
            uris.forEach { takeBestEffortPersistablePermission(it) }
            stickerStudioController.setImportingLoading(true)
            lifecycleScope.launch {
                val results = withContext(Dispatchers.IO) {
                    uris.map { uri ->
                        StickerLibraryRepository.importStickerFromUri(this@EditorActivity, uri)
                    }
                }
                stickerStudioController.setImportingLoading(false)
                val imported = results.mapNotNull { it.getOrNull() }
                if (imported.isEmpty()) {
                    val firstErr = results.firstNotNullOfOrNull { it.exceptionOrNull()?.message }
                    Snackbar.make(
                        binding.root,
                        firstErr ?: getString(R.string.sticker_import_failed),
                        Snackbar.LENGTH_LONG
                    ).show()
                    return@launch
                }
                stickerStudioController.refreshAfterExternalChange()
                if (stickerStudioController.consumeReplaceModeIfActive() &&
                    viewModel.replaceSelectedStickerAsset(this@EditorActivity, imported.first())
                ) {
                    imported.drop(1).forEach { viewModel.addStickerLibraryAsset(this@EditorActivity, it) }
                    Snackbar.make(binding.root, R.string.sticker_replaced_msg, Snackbar.LENGTH_SHORT).show()
                } else {
                    imported.forEach { viewModel.addStickerLibraryAsset(this@EditorActivity, it) }
                    val msg = if (imported.size == 1) {
                        getString(R.string.sticker_import_success, imported.first().name)
                    } else {
                        getString(R.string.sticker_multi_import_success, imported.size)
                    }
                    Snackbar.make(binding.root, msg, Snackbar.LENGTH_SHORT).show()
                }
            }
        }

    private val importPackLauncher =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
            if (uri == null) return@registerForActivityResult
            takeBestEffortPersistablePermission(uri)
            lifecycleScope.launch {
                val res = withContext(Dispatchers.IO) {
                    StickerLibraryRepository.importPackFromUri(this@EditorActivity, uri)
                }
                res.onSuccess { pack ->
                    stickerStudioController.refreshAfterExternalChange()
                    Snackbar.make(
                        binding.root,
                        getString(R.string.sticker_pack_imported, pack.name),
                        Snackbar.LENGTH_SHORT
                    ).show()
                }.onFailure { err ->
                    Snackbar.make(
                        binding.root,
                        err.message ?: getString(R.string.sticker_pack_import_failed),
                        Snackbar.LENGTH_LONG
                    ).show()
                }
            }
        }

    private val exportPackLauncher =
        registerForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri: Uri? ->
            val packId = pendingExportPackId
            pendingExportPackId = null
            if (uri == null || packId == null) return@registerForActivityResult
            val packName = StickerLibraryRepository.getPackById(this, packId)?.name ?: "pack"
            lifecycleScope.launch {
                val res = withContext(Dispatchers.IO) {
                    StickerLibraryRepository.exportPackToUri(this@EditorActivity, packId, uri)
                }
                res.onSuccess {
                    Snackbar.make(
                        binding.root,
                        getString(R.string.sticker_pack_exported, packName),
                        Snackbar.LENGTH_SHORT
                    ).show()
                }.onFailure { err ->
                    Snackbar.make(
                        binding.root,
                        err.message ?: getString(R.string.sticker_pack_import_failed),
                        Snackbar.LENGTH_LONG
                    ).show()
                }
            }
        }

    private val importFontLauncher =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
            if (uri == null) return@registerForActivityResult
            takeBestEffortPersistablePermission(uri)
            viewModel.importCustomFontUri(this, uri) { font ->
                if (font != null) {
                    Snackbar.make(
                        binding.root,
                        getString(R.string.font_import_success, font.displayName),
                        Snackbar.LENGTH_SHORT
                    ).show()
                } else {
                    Snackbar.make(binding.root, R.string.font_import_failed, Snackbar.LENGTH_SHORT).show()
                }
            }
        }

    private val importSvgLauncher =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
            if (uri == null) return@registerForActivityResult
            takeBestEffortPersistablePermission(uri)
            lifecycleScope.launch {
                val res = withContext(Dispatchers.IO) {
                    runCatching {
                        contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
                            ?: error("Cannot read SVG file")
                    }
                }
                res.onSuccess { svgText ->
                    viewModel.importSvgVectorShapes(svgText)
                        .onSuccess {
                            Snackbar.make(binding.root, R.string.shape_svg_import_success, Snackbar.LENGTH_SHORT).show()
                        }
                        .onFailure {
                            Snackbar.make(binding.root, R.string.shape_svg_import_failed, Snackbar.LENGTH_LONG).show()
                        }
                }.onFailure {
                    Snackbar.make(binding.root, R.string.shape_svg_import_failed, Snackbar.LENGTH_LONG).show()
                }
            }
        }

    private val exportSvgLauncher =
        registerForActivityResult(ActivityResultContracts.CreateDocument("image/svg+xml")) { uri: Uri? ->
            if (uri == null) return@registerForActivityResult
            val svgXml = viewModel.exportSvgVectorDocument()
            lifecycleScope.launch {
                val res = withContext(Dispatchers.IO) {
                    runCatching {
                        contentResolver.openOutputStream(uri)?.bufferedWriter()?.use { it.write(svgXml) }
                            ?: error("Cannot write SVG file")
                    }
                }
                res.onSuccess {
                    Snackbar.make(binding.root, R.string.shape_svg_export_success, Snackbar.LENGTH_SHORT).show()
                }.onFailure {
                    Snackbar.make(binding.root, R.string.shape_svg_export_failed, Snackbar.LENGTH_LONG).show()
                }
            }
        }

    private val pickOverlayImagesLauncher =
        registerForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(10)) { uris: List<Uri> ->
            if (uris.isEmpty()) {
                Snackbar.make(binding.root, R.string.picker_cancelled, Snackbar.LENGTH_SHORT).show()
                return@registerForActivityResult
            }
            uris.forEach { takeBestEffortPersistablePermission(it) }
            viewModel.addMultipleImageOverlayLayers(this, uris) { addedCount ->
                val msg = if (addedCount > 0) {
                    getString(R.string.import_images_added, addedCount)
                } else {
                    getString(R.string.import_images_failed)
                }
                Snackbar.make(binding.root, msg, Snackbar.LENGTH_SHORT).show()
            }
        }

    private val saveProjectLauncher =
        registerForActivityResult(ActivityResultContracts.CreateDocument(PixoraProjectConstants.PROJECT_MIME_TYPE)) { uri: Uri? ->
            val customName = pendingSafProjectName
            pendingSafProjectName = null
            if (uri == null) return@registerForActivityResult
            val baseProject = viewModel.buildProjectDocument(this) ?: return@registerForActivityResult
            val project = if (!customName.isNullOrBlank()) {
                baseProject.copy(projectName = customName, updatedAtMillis = System.currentTimeMillis())
            } else {
                baseProject
            }
            lifecycleScope.launch {
                val res = PixoraProjectRepository.saveProjectToUri(this@EditorActivity, uri, project)
                res.onSuccess {
                    viewModel.updateProjectName(project.projectName)
                    viewModel.markProjectSavedClean(this@EditorActivity)
                    Snackbar.make(
                        binding.root,
                        getString(R.string.project_save_success, project.projectName),
                        Snackbar.LENGTH_LONG
                    ).show()
                }.onFailure { err ->
                    Snackbar.make(
                        binding.root,
                        getString(R.string.export_error_generic, err.message ?: "Save failed"),
                        Snackbar.LENGTH_LONG
                    ).show()
                }
            }
        }

    private val exportStudioLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            if (result.resultCode == RESULT_OK) {
                viewModel.syncExportedClean()
                val msg = result.data?.getStringExtra(ExportActivity.EXTRA_EXPORT_MESSAGE)
                if (!msg.isNullOrBlank()) {
                    Snackbar.make(binding.root, msg, Snackbar.LENGTH_LONG).show()
                }
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        binding = ActivityEditorBinding.inflate(layoutInflater)
        setContentView(binding.root)

        InsetsHelper.applyEdgeToEdgePadding(
            topTarget = binding.editorTopToolbar,
            bottomTarget = binding.bottomDockContainer,
            horizontalTargets = listOf(binding.panelContainer)
        )

        setupTopToolbar()
        setupCanvas()
        setupBottomTools()
        setupAdjustPanel()
        setupCropPanel()
        setupRotateFlipPanel()
        setupImageShadowPanel()
        setupFiltersPanel()
        setupEffectsPanel()
        setupBlurPanel()
        setupTextPanel()
        setupShapePanel()
        setupStickersPanel()
        setupTransformPanel()
        setupAlignDistributePanel()
        setupCanvasGuidesPanel()
        setupQuickCanvasTools()
        setupBackgroundPanel()
        setupLayersPanel()
        setupMoreToolsPanel()
        viewModel.attachContext(this)
        setupBackHandling()
        observeUiState()

        if (!viewModel.uiState.value.hasImage && !viewModel.uiState.value.isLoading) {
            handleLaunchIntent(intent)
        }
    }

    override fun onStop() {
        super.onStop()
        if (!isFinishing && viewModel.uiState.value.hasUnsavedChanges) {
            viewModel.flushAutoSaveDraft(this)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleLaunchIntent(intent)
    }

    private fun handleLaunchIntent(intent: Intent) {
        blankEmptyDismissed = false
        val toolName = intent.getStringExtra(EXTRA_INITIAL_TOOL)
        val initialTool = toolName?.let { runCatching { EditorToolType.valueOf(it) }.getOrNull() }
        pendingInitialTool = initialTool

        val pendingProject = EditorSessionManager.consumePendingProjectLaunch()
        if (pendingProject != null) {
            val warnings = EditorSessionManager.consumePendingProjectWarnings()
            viewModel.loadPixoraProject(this, pendingProject, initialTool)
            if (warnings.isNotEmpty()) {
                showProjectLoadWarningsDialog(warnings)
            }
            return
        }

        val projectFilePath = intent.getStringExtra(EXTRA_PIXORA_PROJECT_FILE)
        if (!projectFilePath.isNullOrBlank()) {
            lifecycleScope.launch {
                val loaded = PixoraProjectRepository.loadProjectWithReportFromFile(
                    this@EditorActivity,
                    File(projectFilePath)
                )
                loaded.onSuccess { report ->
                    viewModel.loadPixoraProject(this@EditorActivity, report.document, initialTool)
                    if (report.warnings.isNotEmpty()) {
                        showProjectLoadWarningsDialog(report.warnings)
                    }
                }.onFailure { err ->
                    val detail = err.message?.takeIf { it.isNotBlank() } ?: "Corrupted or unsupported project file"
                    MaterialAlertDialogBuilder(this@EditorActivity)
                        .setTitle(R.string.project_import_error_title)
                        .setMessage(getString(R.string.project_import_failed, detail))
                        .setPositiveButton(R.string.dialog_ok, null)
                        .show()
                }
            }
            return
        }

        if (intent.getBooleanExtra(EXTRA_IS_BLANK_PROJECT, false)) {
            val w = intent.getIntExtra(EXTRA_CANVAS_WIDTH, 1080).coerceIn(64, 8192)
            val h = intent.getIntExtra(EXTRA_CANVAS_HEIGHT, 1080).coerceIn(64, 8192)
            val bgColor = intent.getIntExtra(EXTRA_CANVAS_BG_COLOR, Color.TRANSPARENT)
            val isTransparent = intent.getBooleanExtra(EXTRA_CANVAS_TRANSPARENT, bgColor == Color.TRANSPARENT)
            val name = intent.getStringExtra(EXTRA_PROJECT_NAME).orEmpty().ifBlank { getString(R.string.canvas_name_hint) }
            val preset = PixoraCanvasPreset.entries.firstOrNull {
                it != PixoraCanvasPreset.CUSTOM && it.defaultWidth == w && it.defaultHeight == h
            } ?: PixoraCanvasPreset.CUSTOM
            val config = PixoraProjectConfig(
                projectName = name,
                canvasWidth = w,
                canvasHeight = h,
                preset = preset,
                backgroundColor = bgColor,
                isTransparentBackground = isTransparent
            )
            viewModel.startBlankProject(this, config, initialTool)
            return
        }

        val uriString = intent.dataString ?: intent.getStringExtra(EXTRA_IMAGE_URI)
        val uri = uriString?.let { Uri.parse(it) }
        val drawableRes = intent.getIntExtra(EXTRA_DRAWABLE_RES, 0).takeIf { it != 0 }

        viewModel.initializeSession(
            context = this,
            uri = uri,
            drawableRes = drawableRes,
            initialTool = initialTool
        )
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun setupTopToolbar() {
        binding.btnEditorBack.setOnClickListener { handleBackAction() }
        binding.btnUndo.setOnClickListener { viewModel.undo() }
        binding.btnRedo.setOnClickListener { viewModel.redo() }

        binding.btnBeforeAfter.setOnTouchListener { view, event ->
            if (!viewModel.uiState.value.hasImage) return@setOnTouchListener false
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    view.isPressed = true
                    viewModel.setComparingBefore(true)
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    view.isPressed = false
                    viewModel.setComparingBefore(false)
                    true
                }
                else -> false
            }
        }

        binding.btnZoomContainer.setOnClickListener {
            binding.editorCanvas.toggleFitOrOriginalZoom()
        }

        binding.btnExport.setOnClickListener {
            val state = viewModel.uiState.value
            if (!state.hasImage) {
                Snackbar.make(binding.root, R.string.editor_no_photo_title, Snackbar.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            if (state.activeTool != null) {
                viewModel.closeActiveToolPanel(commit = true)
            }
            val latest = viewModel.uiState.value
            if (supportFragmentManager.findFragmentByTag(ExportOptionBottomSheet.TAG) == null) {
                ExportOptionBottomSheet.newInstance(
                    projectName = latest.projectName,
                    width = latest.originalWidth,
                    height = latest.originalHeight
                ).show(supportFragmentManager, ExportOptionBottomSheet.TAG)
            }
        }

        binding.btnEditorPickPhoto.setOnClickListener { launchMainPhotoPicker() }
        binding.btnEditorBlankCanvas.setOnClickListener {
            viewModel.startBlankProject(this, PixoraProjectConfig())
        }
        binding.btnEmptyImportImages.setOnClickListener { launchMultiImageOverlayPicker() }
        binding.btnEmptyCanvasSize.setOnClickListener { openCanvasSetupSheet() }
        binding.btnEmptyDismiss.setOnClickListener {
            blankEmptyDismissed = true
            binding.emptyBlankCanvasOverlay.visibility = View.GONE
        }
    }

    private fun setupCanvas() {
        binding.editorCanvas.onZoomChanged = { percent, isFit ->
            binding.tvZoomBadge.text = if (isFit) {
                getString(R.string.editor_zoom_fit)
            } else {
                getString(R.string.editor_zoom_percent, percent)
            }
        }

        binding.editorCanvas.onEmptyCanvasTapped = {
            val cur = viewModel.uiState.value
            if (cur.activeTool == null && cur.selectedOverlayLayerId != null) {
                viewModel.deselectOverlayLayer()
            }
        }

        binding.editorCanvas.onImageBoundsUpdated = { bounds ->
            val st = viewModel.uiState.value
            if (st.activeTool == EditorToolType.CROP) {
                val cropRect = viewModel.getDisplayCropRectForSelectedLayer()
                binding.cropOverlay.setImageBounds(bounds, cropRect, resolveCropAspectRatioFloat(st))
            }
            binding.overlayCanvas.updateImageBounds(bounds)
            binding.maskCanvas.updateImageBounds(bounds)
            binding.rulerGuidesOverlay.updateImageBounds(bounds)
        }

        binding.maskCanvas.onStrokeCommitted = { stroke ->
            viewModel.addMaskStrokeToActiveEffect(stroke)
        }
        binding.maskCanvas.onGradientUpdated = { mode, sx, sy, ex, ey, immediate ->
            viewModel.setMaskGradientOnActiveEffect(mode, sx, sy, ex, ey, immediate = immediate)
        }
        binding.maskCanvas.onCenterPositionChanged = { normX, normY, commit ->
            viewModel.updateActiveEffectParams(immediate = commit) { params ->
                params.copy(centerX = normX, centerY = normY)
            }
        }

        binding.overlayCanvas.onLayerSelected = { layerId ->
            viewModel.selectOverlayLayer(layerId)
        }
        binding.overlayCanvas.onLayerMoved = { layerId, normX, normY ->
            viewModel.moveOverlayLayer(layerId, normX, normY)
        }
        binding.overlayCanvas.onLayerTransformGesture = { layerId, scaleFactor, dRot ->
            viewModel.transformOverlayLayerGesture(layerId, scaleFactor, dRot)
        }
        binding.overlayCanvas.onLayerResized = { layerId, factorX, factorY ->
            viewModel.resizeOverlayLayer(layerId, factorX, factorY)
        }
        binding.overlayCanvas.onLayerRotated = { layerId, angleDeg ->
            viewModel.rotateOverlayLayer(layerId, angleDeg)
        }
        binding.overlayCanvas.onMultiSelectionChanged = { ids ->
            viewModel.setMultiSelectedLayerIds(ids)
        }
        binding.overlayCanvas.onMultiMoved = { dxNorm, dyNorm ->
            viewModel.moveMultiSelectionByDelta(dxNorm, dyNorm)
        }
        binding.overlayCanvas.onMultiResized = { factorX, factorY, pivotX, pivotY ->
            viewModel.resizeMultiSelectionAroundPivot(factorX, factorY, pivotX, pivotY)
        }
        binding.overlayCanvas.onMultiRotated = { deltaDeg, pivotX, pivotY ->
            viewModel.rotateMultiSelectionAroundPivot(deltaDeg, pivotX, pivotY)
        }
        binding.overlayCanvas.onLayerDragFinished = {
            viewModel.finishOverlayDrag()
        }
        binding.overlayCanvas.onLockedLayerTouched = {
            Snackbar.make(binding.root, R.string.layer_locked_toast, Snackbar.LENGTH_SHORT).show()
        }
        binding.overlayCanvas.onColorSampled = { colorInt, commit ->
            viewModel.applySampledColor(this, colorInt, commit)
        }
        binding.overlayCanvas.onVectorPenPointAdded = { normX, normY, isBezier ->
            viewModel.startOrAppendVectorPenPoint(normX, normY, isBezier)
        }
        binding.overlayCanvas.onVectorFreehandStroke = { pts ->
            viewModel.addVectorFreehandStroke(pts)
        }
        binding.overlayCanvas.onVectorNodeSelected = { subIdx, ptIdx ->
            viewModel.selectVectorNode(subIdx, ptIdx)
        }
        binding.overlayCanvas.onVectorNodeMoved = { subIdx, ptIdx, nx, ny ->
            viewModel.moveVectorNode(subIdx, ptIdx, nx, ny)
        }
        binding.overlayCanvas.onVectorHandleMoved = { subIdx, ptIdx, isOut, nx, ny ->
            viewModel.moveVectorHandle(subIdx, ptIdx, isOut, nx, ny)
        }
        binding.overlayCanvas.onVectorNodeDoubleTapped = { subIdx, ptIdx ->
            viewModel.toggleVectorNodeMode(subIdx, ptIdx)
        }

        binding.rulerGuidesOverlay.onGuideCreated = { orientation, normPos ->
            viewModel.addGuide(orientation, normPos)
        }
        binding.rulerGuidesOverlay.onGuideMoved = { guideId, normPos, commit ->
            viewModel.moveGuide(guideId, normPos, commit)
        }
        binding.rulerGuidesOverlay.onGuideDeleted = { guideId ->
            viewModel.deleteGuide(guideId)
        }

        binding.cropOverlay.onCropChanged = { rect ->
            viewModel.updateCropRectFromDisplay(rect)
        }
        binding.cropOverlay.onTransformTouchEvent = { ev ->
            binding.editorCanvas.onTouchEvent(ev)
        }
    }

    private fun setupBottomTools() {
        toolAdapter = EditorToolAdapter(ContextualToolbarResolver.generalTools) { item ->
            handleContextualToolClick(item)
        }
        binding.rvEditorTools.layoutManager =
            LinearLayoutManager(this, LinearLayoutManager.HORIZONTAL, false)
        binding.rvEditorTools.adapter = toolAdapter
    }

    private fun handleContextualToolClick(item: ContextualToolItem) {
        val state = viewModel.uiState.value
        if (!state.hasImage) {
            when (item.id) {
                ContextualToolActionId.GEN_IMPORT -> {
                    viewModel.startBlankProject(this, PixoraProjectConfig())
                    launchMultiImageOverlayPicker()
                }
                ContextualToolActionId.GEN_NEW_TEXT -> {
                    viewModel.startBlankProject(this, PixoraProjectConfig())
                    showTextInputDialog(isEditing = false, forceNew = true, initial = "")
                }
                else -> {
                    viewModel.startBlankProject(this, PixoraProjectConfig(), initialTool = item.linkedEditorTool)
                }
            }
            return
        }

        when (item.id) {
            ContextualToolActionId.COMMON_COPY -> {
                activeContextualActionId = null
                viewModel.copySelectedObject()
                return
            }
            ContextualToolActionId.COMMON_DELETE -> {
                activeContextualActionId = null
                viewModel.deleteSelectedObject()
                return
            }
            ContextualToolActionId.MULTI_GROUP -> {
                activeContextualActionId = null
                viewModel.groupSelectedLayers()
                return
            }
            ContextualToolActionId.GRP_UNGROUP -> {
                activeContextualActionId = null
                viewModel.ungroupSelected()
                return
            }
            ContextualToolActionId.GEN_IMPORT -> {
                if (state.activeTool != null) {
                    viewModel.closeActiveToolPanel(commit = true)
                }
                activeContextualActionId = null
                launchMultiImageOverlayPicker()
                return
            }
            ContextualToolActionId.GEN_NEW_TEXT,
            ContextualToolActionId.TXT_NEW_TEXT -> {
                if (state.activeTool != null && state.activeTool != EditorToolType.TEXT) {
                    viewModel.closeActiveToolPanel(commit = true)
                }
                activeContextualActionId = null
                showTextInputDialog(isEditing = false, forceNew = true, initial = "")
                return
            }
            ContextualToolActionId.TXT_EDIT_TEXT -> {
                val cur = state.selectedTextLayer()?.text.orEmpty()
                activeContextualActionId = item.id
                showTextInputDialog(isEditing = cur.isNotEmpty(), forceNew = cur.isEmpty(), initial = cur)
                return
            }
            ContextualToolActionId.IMG_CUSTOM_BG_REMOVER,
            ContextualToolActionId.TXT_COLOR_REMOVER,
            ContextualToolActionId.SHP_COLOR_REMOVER,
            ContextualToolActionId.STK_COLOR_REMOVER -> {
                if (state.activeTool != null) {
                    viewModel.closeActiveToolPanel(commit = true)
                }
                val latestState = viewModel.uiState.value
                val snap = latestState.workingSnapshot
                val targetId = latestState.selectedOverlayLayerId?.takeIf {
                    snap.findImageOverlay(it) != null ||
                        snap.findMergedLayer(it) != null ||
                        snap.findShapeLayer(it) != null ||
                        snap.findStickerLayer(it) != null ||
                        snap.findTextLayer(it) != null
                } ?: snap.effectiveOverlayOrder().asReversed().firstOrNull {
                    snap.findImageOverlay(it) != null ||
                        snap.findMergedLayer(it) != null ||
                        snap.findShapeLayer(it) != null ||
                        snap.findStickerLayer(it) != null ||
                        snap.findTextLayer(it) != null
                }
                if (targetId == null) {
                    Snackbar.make(binding.root, R.string.bg_rem_select_image_layer, Snackbar.LENGTH_SHORT).show()
                    return
                }
                if (snap.getOverlayLockMode(targetId).blocksEdit()) {
                    Snackbar.make(binding.root, R.string.layer_edit_locked_toast, Snackbar.LENGTH_SHORT).show()
                    return
                }
                activeContextualActionId = item.id
                val directPath = snap.findImageOverlay(targetId)?.cachedImagePath
                    ?: snap.findMergedLayer(targetId)?.bakedPngPath
                if (!directPath.isNullOrBlank() && File(directPath).exists()) {
                    customBgRemoverLauncher.launch(
                        CustomBgRemoverActivity.createIntent(this, targetId, directPath)
                    )
                    return
                }
                lifecycleScope.launch {
                    val prepared = withContext(Dispatchers.Default) {
                        viewModel.prepareLayerForBgRemover(this@EditorActivity, targetId)
                    }
                    if (isFinishing || isDestroyed) return@launch
                    val path = prepared?.sourcePngPath
                    if (path.isNullOrBlank() || !File(path).exists()) {
                        activeContextualActionId = null
                        Snackbar.make(binding.root, R.string.bg_rem_error_load, Snackbar.LENGTH_SHORT).show()
                    } else {
                        customBgRemoverLauncher.launch(
                            CustomBgRemoverActivity.createIntent(this@EditorActivity, targetId, path)
                        )
                    }
                }
                return
            }
            else -> Unit
        }

        val targetTool = item.linkedEditorTool ?: return
        val currentTool = viewModel.uiState.value.activeTool
        if (currentTool != null && currentTool != targetTool) {
            viewModel.closeActiveToolPanel(commit = true)
        }
        activeContextualActionId = item.id
        if (viewModel.uiState.value.activeTool != targetTool) {
            viewModel.selectTool(targetTool)
        }
        when (targetTool) {
            EditorToolType.TEXT -> textStudioController.openForAction(item.id)
            EditorToolType.SHAPE -> shapeStudioController.openForAction(item.id)
            EditorToolType.STICKERS -> stickerStudioController.openForAction(item.id)
            EditorToolType.TRANSFORM -> transformPanelController.openForAction(item.id)
            else -> Unit
        }
        val latest = viewModel.uiState.value
        val resolved = latest.resolvedContextualToolbar()
        toolAdapter.submitContext(resolved.items, activeContextualActionId, latest.activeTool)
    }

    private fun setupAdjustPanel() {
        val p = binding.panelAdjust
        adjustmentAdapter = AdjustmentChipAdapter(AdjustmentType.entries) { type ->
            viewModel.selectAdjustmentType(type)
        }
        p.rvAdjustmentTypes.layoutManager =
            LinearLayoutManager(this, LinearLayoutManager.HORIZONTAL, false)
        p.rvAdjustmentTypes.adapter = adjustmentAdapter

        p.sliderAdjustment.addOnChangeListener { _, value, fromUser ->
            if (fromUser && !suppressSliderCallbacks) {
                viewModel.updateAdjustmentValue(value)
            }
        }

        p.btnResetAdjustmentSingle.setOnClickListener { viewModel.resetCurrentAdjustment() }
        p.btnResetAdjustmentsAll.setOnClickListener { viewModel.resetAllAdjustments() }
        p.btnAdjustCancel.setOnClickListener { viewModel.closeActiveToolPanel(commit = false) }
        p.btnAdjustApply.setOnClickListener { viewModel.closeActiveToolPanel(commit = true) }
    }

    private fun setupCropPanel() {
        val p = binding.panelCrop
        cropRatioAdapter = CropRatioAdapter(CropAspectRatio.entries) { ratio ->
            viewModel.selectCropAspectRatio(ratio)
            val resolvedRatio = when {
                ratio == CropAspectRatio.ORIGINAL -> {
                    val bmp = viewModel.uiState.value.cropPreviewBitmap ?: viewModel.uiState.value.renderedBitmap
                    if (bmp != null && bmp.height > 0) bmp.width.toFloat() / bmp.height.toFloat() else null
                }
                else -> ratio.ratio
            }
            binding.cropOverlay.setAspectRatio(resolvedRatio, emitChange = false)
        }
        p.rvCropRatios.layoutManager =
            LinearLayoutManager(this, LinearLayoutManager.HORIZONTAL, false)
        p.rvCropRatios.adapter = cropRatioAdapter

        p.sliderStraighten.addOnChangeListener { _, value, fromUser ->
            if (fromUser && !suppressSliderCallbacks) {
                viewModel.updateStraightenDegrees(value)
            }
        }

        p.btnCropRotateLeft.setOnClickListener {
            viewModel.rotateCropImage(-90)
        }
        p.btnCropRotateRight.setOnClickListener {
            viewModel.rotateCropImage(90)
        }
        p.btnCropReset.setOnClickListener {
            viewModel.resetCropAndStraighten()
            binding.cropOverlay.resetCrop()
        }
        p.btnCropCancel.setOnClickListener { viewModel.closeActiveToolPanel(commit = false) }
        p.btnCropApply.setOnClickListener { viewModel.closeActiveToolPanel(commit = true) }
    }

    private fun setupRotateFlipPanel() {
        val p = binding.panelRotateFlip
        p.btnRotateLeft.setOnClickListener { viewModel.rotateBy(-90) }
        p.btnRotateRight.setOnClickListener { viewModel.rotateBy(90) }
        p.btnRotate180.setOnClickListener { viewModel.rotateBy(180) }
        p.btnFlipHorizontal.setOnClickListener { viewModel.toggleFlipHorizontal() }
        p.btnFlipVertical.setOnClickListener { viewModel.toggleFlipVertical() }
        p.btnResetOrientation.setOnClickListener { viewModel.resetOrientation() }
        p.btnRotateFlipCancel.setOnClickListener { viewModel.closeActiveToolPanel(commit = false) }
        p.btnRotateFlipApply.setOnClickListener { viewModel.closeActiveToolPanel(commit = true) }
    }

    private fun setupImageShadowPanel() {
        val p = binding.panelImageShadow
        p.btnImgShadowToggle.setOnClickListener {
            viewModel.updateSelectedImageShadow { it.copy(enabled = !it.enabled) }
        }
        p.btnImgShadowColor.setOnClickListener {
            val cur = viewModel.uiState.value.selectedImageOrMergedShadow()?.colorInt ?: Color.BLACK
            ColorPickerDialogHelper.show(this, cur, R.string.shadow_color) { chosen ->
                viewModel.updateSelectedImageShadow { it.copy(enabled = true, colorInt = chosen) }
            }
        }
        p.sliderImgShadowBlur.addOnChangeListener { _, value, fromUser ->
            if (fromUser && !suppressSliderCallbacks) {
                viewModel.updateSelectedImageShadow { it.copy(enabled = true, blurRadius = value) }
            }
        }
        p.sliderImgShadowDist.addOnChangeListener { _, value, fromUser ->
            if (fromUser && !suppressSliderCallbacks) {
                viewModel.updateSelectedImageShadow { it.copy(enabled = true, distance = value) }
            }
        }
        p.sliderImgShadowAngle.addOnChangeListener { _, value, fromUser ->
            if (fromUser && !suppressSliderCallbacks) {
                viewModel.updateSelectedImageShadow { it.copy(enabled = true, angleDegrees = value) }
            }
        }
        p.btnImgShadowCancel.setOnClickListener { viewModel.closeActiveToolPanel(commit = false) }
        p.btnImgShadowApply.setOnClickListener { viewModel.closeActiveToolPanel(commit = true) }
    }

    private fun setupFiltersPanel() {
        val p = binding.panelFilters
        filterAdapter = FilterAdapter { preset ->
            viewModel.selectFilterPreset(preset)
        }
        p.rvFilters.layoutManager =
            LinearLayoutManager(this, LinearLayoutManager.HORIZONTAL, false)
        p.rvFilters.adapter = filterAdapter

        p.sliderFilterIntensity.addOnChangeListener { _, value, fromUser ->
            if (fromUser && !suppressSliderCallbacks) {
                viewModel.updateFilterIntensity(value)
            }
        }

        p.btnFilterSaveCustom.setOnClickListener { showSaveCustomFilterDialog() }
        p.btnFilterReset.setOnClickListener { viewModel.resetFilters() }
        p.btnFiltersCancel.setOnClickListener { viewModel.closeActiveToolPanel(commit = false) }
        p.btnFiltersApply.setOnClickListener { viewModel.closeActiveToolPanel(commit = true) }
    }

    private fun showSaveCustomFilterDialog() {
        if (!viewModel.uiState.value.hasEditableRasterSelection()) {
            Snackbar.make(binding.root, R.string.filter_no_selection_hint, Snackbar.LENGTH_SHORT).show()
            return
        }
        val editText = TextInputEditText(this).apply {
            setHint(R.string.filter_custom_name_hint)
            setTextColor(ContextCompat.getColor(this@EditorActivity, R.color.text_primary))
        }
        val pad = resources.getDimensionPixelSize(R.dimen.space_base)
        val container = android.widget.FrameLayout(this).apply {
            setPadding(pad, pad / 2, pad, 0)
            addView(editText)
        }
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.filter_save_custom)
            .setView(container)
            .setPositiveButton(R.string.action_apply) { _, _ ->
                val name = editText.text?.toString()?.trim().orEmpty().ifBlank { getString(R.string.filter_custom) }
                val saved = viewModel.saveCustomFilterPreset(this, name)
                Snackbar.make(
                    binding.root,
                    getString(R.string.filter_custom_saved, saved.name),
                    Snackbar.LENGTH_SHORT
                ).show()
            }
            .setNegativeButton(R.string.action_cancel, null)
            .show()
    }

    private fun renderCustomFilterPills(presets: List<CustomFilterPreset>, activeCustomId: String?) {
        val p = binding.panelFilters
        p.layoutCustomFilterPresets.removeAllViews()
        if (presets.isEmpty()) {
            p.scrollCustomFilterPresets.visibility = View.GONE
            return
        }
        p.scrollCustomFilterPresets.visibility = View.VISIBLE
        val dp = resources.displayMetrics.density
        presets.forEach { preset ->
            val tv = TextView(this).apply {
                text = preset.name
                gravity = Gravity.CENTER
                textSize = 11f
                maxLines = 1
                setPadding((11 * dp).toInt(), (5 * dp).toInt(), (11 * dp).toInt(), (5 * dp).toInt())
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    (30 * dp).toInt()
                ).apply { marginEnd = (6 * dp).toInt() }
                styleTogglePill(this, preset.id == activeCustomId)
                setOnClickListener { viewModel.applyCustomFilterPreset(preset) }
                setOnLongClickListener {
                    viewModel.deleteCustomFilterPreset(this@EditorActivity, preset.id)
                    true
                }
            }
            p.layoutCustomFilterPresets.addView(tv)
        }
    }

    private fun setupEffectsPanel() {
        effectsStudioController = EffectsStudioPanelController(
            activity = this,
            binding = binding.panelEffects,
            viewModel = viewModel
        )
        effectsStudioController.setup()
    }

    private fun setupBlurPanel() {
        blurStudioController = BlurStudioPanelController(
            activity = this,
            binding = binding.panelBlur,
            viewModel = viewModel
        )
        blurStudioController.setup()
    }

    private fun setupTextPanel() {
        textStudioController = TextStudioPanelController(
            activity = this,
            binding = binding.panelText,
            viewModel = viewModel,
            onRequestTextDialog = { isEditing, forceNew, initial ->
                showTextInputDialog(isEditing, forceNew, initial)
            },
            onRequestImportFont = {
                importFontLauncher.launch(arrayOf("font/ttf", "font/otf", "application/x-font-ttf", "application/x-font-otf", "*/*"))
            }
        )
        textStudioController.setup()
    }

    private fun setupShapePanel() {
        shapeStudioController = ShapeStudioPanelController(
            activity = this,
            binding = binding.panelShapeStudio,
            viewModel = viewModel,
            onRequestImportSvg = {
                importSvgLauncher.launch(arrayOf("image/svg+xml", "text/xml", "application/xml", "*/*"))
            },
            onRequestExportSvg = {
                val baseName = ImageExportManager.sanitizeFileName(viewModel.uiState.value.projectName)
                    .ifBlank { "pixora_vector" }
                exportSvgLauncher.launch("$baseName.svg")
            }
        )
        shapeStudioController.setup()
    }

    private fun setupStickersPanel() {
        stickerStudioController = StickerStudioPanelController(
            activity = this,
            binding = binding.panelStickers,
            viewModel = viewModel,
            onRequestImportSticker = {
                importStickerLauncher.launch(
                    arrayOf("image/png", "image/webp", "image/jpeg", "image/svg+xml")
                )
            },
            onRequestImportPack = {
                importPackLauncher.launch(arrayOf("application/json", "text/plain", "*/*"))
            },
            onRequestExportPack = { pack ->
                pendingExportPackId = pack.id
                val safeName = ImageExportManager.sanitizeFileName(pack.name).ifBlank { "sticker_pack" }
                exportPackLauncher.launch("$safeName.pxpack.json")
            }
        )
        stickerStudioController.setup()
    }

    private fun setupBackgroundPanel() {
        val p = binding.panelBackground
        val options = buildList {
            StickerCatalog.getSolidBackgroundColors().forEach { add(SwatchOption.SolidColor(it)) }
            BackgroundGradientPreset.entries.forEach { add(SwatchOption.GradientOption(it)) }
        }
        bgSwatchAdapter = ColorSwatchAdapter(options) { opt ->
            when (opt) {
                is SwatchOption.SolidColor -> viewModel.setBackgroundSolid(opt.colorInt)
                is SwatchOption.GradientOption -> viewModel.setBackgroundGradient(opt.preset)
                is SwatchOption.CustomGradient -> Unit
            }
        }
        p.rvBackgroundSwatches.layoutManager =
            LinearLayoutManager(this, LinearLayoutManager.HORIZONTAL, false)
        p.rvBackgroundSwatches.adapter = bgSwatchAdapter

        p.btnBgTransparent.setOnClickListener { viewModel.setBackgroundTransparent() }
        p.btnBgCustomColor.setOnClickListener {
            val cur = viewModel.uiState.value.workingSnapshot.background
            val initial = if (Color.alpha(cur.solidColor) == 0) 0xFF1F2430.toInt() else cur.solidColor
            ColorPickerDialogHelper.show(
                context = this,
                initialColor = initial,
                titleRes = R.string.bg_custom_color
            ) { chosen ->
                viewModel.setBackgroundCustomColor(chosen)
            }
        }
        p.btnBgCustomGradient.setOnClickListener {
            val cur = viewModel.uiState.value.workingSnapshot.background
            viewModel.setBackgroundCustomGradient(
                startColor = cur.customGradientStartColor,
                endColor = cur.customGradientEndColor,
                angleDegrees = cur.customGradientAngle
            )
        }
        p.btnBgGradStart.setOnClickListener {
            val cur = viewModel.uiState.value.workingSnapshot.background
            ColorPickerDialogHelper.show(
                context = this,
                initialColor = cur.customGradientStartColor,
                titleRes = R.string.bg_gradient_start
            ) { chosen ->
                viewModel.setBackgroundCustomGradient(chosen, cur.customGradientEndColor, cur.customGradientAngle)
            }
        }
        p.btnBgGradEnd.setOnClickListener {
            val cur = viewModel.uiState.value.workingSnapshot.background
            ColorPickerDialogHelper.show(
                context = this,
                initialColor = cur.customGradientEndColor,
                titleRes = R.string.bg_gradient_end
            ) { chosen ->
                viewModel.setBackgroundCustomGradient(cur.customGradientStartColor, chosen, cur.customGradientAngle)
            }
        }
        p.sliderBgGradAngle.addOnChangeListener { _, value, fromUser ->
            if (fromUser && !suppressSliderCallbacks) {
                val cur = viewModel.uiState.value.workingSnapshot.background
                p.tvBgGradAngleVal.text = "${value.roundToInt()}°"
                viewModel.setBackgroundCustomGradient(cur.customGradientStartColor, cur.customGradientEndColor, value)
            }
        }
        p.btnBgReplaceImage.setOnClickListener {
            pickBackgroundImageLauncher.launch(
                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
            )
        }
        p.sliderBgPadding.addOnChangeListener { _, value, fromUser ->
            if (fromUser && !suppressSliderCallbacks) {
                viewModel.updateBackgroundPadding(value)
            }
        }
        p.btnBgCancel.setOnClickListener { viewModel.closeActiveToolPanel(commit = false) }
        p.btnBgApply.setOnClickListener { viewModel.closeActiveToolPanel(commit = true) }
    }

    private fun setupTransformPanel() {
        transformPanelController = TransformPanelController(
            activity = this,
            binding = binding.panelTransform,
            viewModel = viewModel
        )
        transformPanelController.setup()
    }

    private fun setupAlignDistributePanel() {
        alignDistributeController = AlignDistributePanelController(
            activity = this,
            binding = binding.panelAlignDistribute,
            viewModel = viewModel
        )
        alignDistributeController.setup()
    }

    private fun setupCanvasGuidesPanel() {
        canvasGuidesController = CanvasGuidesPanelController(
            activity = this,
            binding = binding.panelCanvasGuides,
            viewModel = viewModel
        )
        canvasGuidesController.setup()
    }

    private fun setupQuickCanvasTools() {
        binding.btnQuickMultiSelect.setOnClickListener {
            viewModel.toggleMultiSelectMode()
        }
        binding.btnQuickSelectAll.setOnClickListener {
            viewModel.selectAllOverlays()
        }
        binding.btnQuickClearSelection.setOnClickListener {
            viewModel.clearSelection()
        }
        binding.btnQuickGuides.setOnClickListener {
            val cur = viewModel.uiState.value.activeTool
            if (cur == EditorToolType.CANVAS_GUIDES) {
                viewModel.closeActiveToolPanel(commit = true)
            } else {
                viewModel.selectTool(EditorToolType.CANVAS_GUIDES)
            }
        }
        binding.btnQuickSnap.setOnClickListener {
            viewModel.toggleSnappingEnabled()
        }
    }

    private fun setupLayersPanel() {
        layersPanelController = LayersPanelController(
            activity = this,
            binding = binding.panelLayers,
            viewModel = viewModel,
            onOpenImagePicker = {
                launchMultiImageOverlayPicker()
            }
        )
        layersPanelController.setup()
    }

    private fun setupMoreToolsPanel() {
        val p = binding.panelMoreTools
        p.btnMoreImportImages.setOnClickListener {
            viewModel.closeActiveToolPanel(commit = true)
            launchMultiImageOverlayPicker()
        }
        p.btnMoreSaveProject.setOnClickListener {
            viewModel.closeActiveToolPanel(commit = true)
            openSaveProjectDialog()
        }
        p.btnMoreCanvasSize.setOnClickListener {
            viewModel.closeActiveToolPanel(commit = true)
            openCanvasSetupSheet()
        }
        p.btnMoreFitScreen.setOnClickListener {
            binding.editorCanvas.fitToScreen()
            viewModel.closeActiveToolPanel(commit = false)
        }
        p.btnMoreChangePhoto.setOnClickListener {
            viewModel.closeActiveToolPanel(commit = false)
            launchMainPhotoPicker()
        }
        p.btnMoreResetAll.setOnClickListener {
            viewModel.resetAllEdits()
        }
        p.btnMoreGuidesGrid.setOnClickListener {
            viewModel.selectTool(EditorToolType.CANVAS_GUIDES)
        }
        p.btnMoreAlignDistribute.setOnClickListener {
            viewModel.selectTool(EditorToolType.ALIGN_DISTRIBUTE)
        }
        p.btnMoreMultiSelect.setOnClickListener {
            viewModel.closeActiveToolPanel(commit = true)
            viewModel.toggleMultiSelectMode()
        }
        p.btnMoreTransform.setOnClickListener {
            viewModel.selectTool(EditorToolType.TRANSFORM)
        }
        p.btnMoreClose.setOnClickListener {
            viewModel.closeActiveToolPanel(commit = false)
        }
    }

    override fun onChooseSaveAsProject() {
        openSaveProjectDialog()
    }

    override fun onChooseSaveToGallery() {
        val state = viewModel.uiState.value
        if (!state.hasImage) return
        exportStudioLauncher.launch(
            ExportActivity.createIntent(this, state.selectedOverlayLayerId)
        )
    }

    private fun launchMultiImageOverlayPicker() {
        pickOverlayImagesLauncher.launch(
            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
        )
    }

    private fun openSaveProjectDialog() {
        val state = viewModel.uiState.value
        if (!state.hasImage) return
        val projectDoc = viewModel.buildProjectDocument(this) ?: return
        SaveProjectDialogHelper.show(
            activity = this,
            initialProject = projectDoc,
            previewSourceBitmap = state.originalPreviewBitmap,
            onSavedToWorkspace = { savedName ->
                viewModel.updateProjectName(savedName)
                viewModel.markProjectSavedClean(this)
                Snackbar.make(
                    binding.root,
                    getString(R.string.project_save_success, savedName),
                    Snackbar.LENGTH_LONG
                ).show()
            },
            onRequestDeviceSafSave = { enteredName ->
                pendingSafProjectName = enteredName
                viewModel.updateProjectName(enteredName)
                val safeBase = ImageExportManager.sanitizeFileName(enteredName).ifBlank { "pixora_project" }
                saveProjectLauncher.launch("$safeBase.${PixoraProjectConstants.PROJECT_FILE_EXTENSION}")
            },
            onError = { errMsg ->
                Snackbar.make(binding.root, errMsg, Snackbar.LENGTH_LONG).show()
            }
        )
    }

    private fun showProjectLoadWarningsDialog(warnings: List<String>) {
        if (warnings.isEmpty()) return
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.project_import_warnings_title)
            .setMessage(warnings.joinToString("\n• ", prefix = "• "))
            .setPositiveButton(R.string.dialog_ok, null)
            .show()
    }

    private fun openCanvasSetupSheet() {
        val state = viewModel.uiState.value
        if (!state.hasImage) return
        if (supportFragmentManager.findFragmentByTag(CanvasSetupBottomSheet.TAG) != null) return
        CanvasSetupBottomSheet.newInstance(
            projectName = state.projectName,
            width = state.originalWidth.coerceAtLeast(1080),
            height = state.originalHeight.coerceAtLeast(1080),
            backgroundColor = state.canvasBackgroundColor,
            isTransparent = state.isTransparentCanvas
        ).show(supportFragmentManager, CanvasSetupBottomSheet.TAG)
    }

    override fun onUpdateCanvasConfig(
        width: Int,
        height: Int,
        backgroundColor: Int,
        isTransparent: Boolean,
        projectName: String
    ) {
        viewModel.updateBlankCanvasConfig(
            canvasWidth = width,
            canvasHeight = height,
            backgroundColor = backgroundColor,
            isTransparent = isTransparent,
            projectName = projectName
        )
    }

    private fun showTextInputDialog(isEditing: Boolean, forceNew: Boolean, initial: String) {
        val editText = TextInputEditText(this).apply {
            setHint(R.string.text_dialog_hint)
            setText(if (initial.isNotEmpty()) initial else getString(R.string.text_default_sample))
            setTextColor(ContextCompat.getColor(this@EditorActivity, R.color.text_primary))
            setSelection(text?.length ?: 0)
        }
        val pad = resources.getDimensionPixelSize(R.dimen.space_base)
        val container = android.widget.FrameLayout(this).apply {
            setPadding(pad, pad / 2, pad, 0)
            addView(editText)
        }
        MaterialAlertDialogBuilder(this)
            .setTitle(if (isEditing) R.string.text_edit else R.string.text_new_layer_btn)
            .setView(container)
            .setPositiveButton(R.string.action_apply) { _, _ ->
                val value = editText.text?.toString().orEmpty()
                when {
                    forceNew -> viewModel.createNewTextLayer(value)
                    isEditing -> viewModel.updateSelectedTextContent(value)
                    else -> viewModel.addTextLayer(value)
                }
            }
            .setNegativeButton(R.string.action_cancel, null)
            .show()
    }

    private fun observeUiState() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.uiState.collect { state ->
                    renderState(state)
                }
            }
        }
    }

    private fun renderState(state: EditorUiState) {
        binding.editorLoadingIndicator.visibility = if (state.isLoading) View.VISIBLE else View.GONE

        if (state.loadError != null && !state.hasImage) {
            binding.emptyPhotoState.visibility = View.VISIBLE
            binding.tvEmptyPhotoMessage.text = if (state.isPermissionError) {
                getString(R.string.editor_load_permission_error)
            } else {
                getString(R.string.editor_load_format_error, state.loadError)
            }
        } else if (!state.hasImage && !state.isLoading) {
            binding.emptyPhotoState.visibility = View.VISIBLE
            binding.tvEmptyPhotoMessage.text = getString(R.string.editor_no_photo_title)
        } else {
            binding.emptyPhotoState.visibility = View.GONE
        }

        val showBlankEmpty = state.isEmptyCanvas &&
            !blankEmptyDismissed &&
            state.activeTool == null &&
            !state.isLoading &&
            !state.isComparingBefore
        binding.emptyBlankCanvasOverlay.visibility = if (showBlankEmpty) View.VISIBLE else View.GONE
        if (showBlankEmpty) {
            val bgLabel = if (state.isTransparentCanvas) {
                getString(R.string.canvas_bg_transparent)
            } else {
                state.projectName
            }
            binding.tvEmptyCanvasSubtitle.text = getString(
                R.string.empty_canvas_dims_format,
                state.originalWidth,
                state.originalHeight,
                bgLabel
            )
        }

        // Toolbar controls
        updateToolbarIconState(binding.btnUndo, state.canUndo)
        updateToolbarIconState(binding.btnRedo, state.canRedo)
        updateToolbarIconState(binding.btnBeforeAfter, state.hasImage)
        binding.btnExport.isEnabled = state.hasImage
        binding.btnExport.alpha = if (state.hasImage) 1f else 0.5f

        val isCropMode = state.activeTool == EditorToolType.CROP && !state.isComparingBefore
        val hasCropPreview = isCropMode && state.cropPreviewBitmap != null && !state.cropPreviewBitmap.isRecycled
        val displayBitmap = when {
            state.isComparingBefore -> state.originalPreviewBitmap
            hasCropPreview -> state.cropPreviewBitmap
            else -> state.renderedBitmap
        }
        binding.tvBeforeAfterBadge.visibility =
            if (state.isComparingBefore && state.hasImage) View.VISIBLE else View.GONE

        val snapshotForDisplay = if (state.isComparingBefore) {
            viewModel.getBeforeComparisonSnapshot()
        } else {
            state.workingSnapshot
        }
        val showCheckerboard = if (state.isComparingBefore) {
            snapshotForDisplay.background.isTransparent()
        } else {
            state.isTransparentCanvas
        }
        binding.editorCanvas.gesturesEnabled = true
        binding.editorCanvas.showTransparentCheckerboard = showCheckerboard && !isCropMode
        binding.editorCanvas.drawCanvasFrame = state.isBlankProject && !isCropMode

        if (displayBitmap != null && !displayBitmap.isRecycled) {
            val enteringCrop = hasCropPreview && !lastLoadedCropToolState
            val exitingCrop = !isCropMode && lastLoadedCropToolState
            val origW = if (hasCropPreview) displayBitmap.width else state.originalWidth
            val origH = if (hasCropPreview) displayBitmap.height else state.originalHeight
            binding.editorCanvas.setBitmap(
                newBitmap = displayBitmap,
                origW = origW,
                origH = origH,
                resetTransform = enteringCrop || exitingCrop
            )
        }

        val bounds = binding.editorCanvas.getImageDisplayRect()

        // Interactive Text, Shape, Sticker & Eyedropper Overlay Canvas
        binding.tvEyedropperBadge.visibility =
            if (state.isEyedropperActive && state.hasImage) View.VISIBLE else View.GONE

        val validMulti = state.validMultiSelectionIds()
        val (docW, docH) = state.outputDimensions().let { (ow, oh) ->
            if (ow > 0 && oh > 0) ow to oh else state.originalWidth.coerceAtLeast(1) to state.originalHeight.coerceAtLeast(1)
        }
        val hasOverlays = snapshotForDisplay.hasOverlays()
        val isVectorDrawing = state.vectorToolMode != VectorToolMode.NONE
        if (state.hasImage && (hasOverlays || state.isEyedropperActive || isVectorDrawing) && !hasCropPreview) {
            binding.overlayCanvas.visibility = View.VISIBLE
            val showSelection = !state.isComparingBefore && (
                state.activeTool == EditorToolType.TEXT ||
                    state.activeTool == EditorToolType.SHAPE ||
                    state.activeTool == EditorToolType.STICKERS ||
                    state.activeTool == EditorToolType.TRANSFORM ||
                    state.activeTool == EditorToolType.ALIGN_DISTRIBUTE ||
                    state.activeTool == EditorToolType.CANVAS_GUIDES ||
                    state.activeTool == EditorToolType.LAYERS ||
                    state.activeTool == EditorToolType.IMAGE_SHADOW ||
                    state.activeTool == EditorToolType.ADJUST ||
                    state.activeTool == EditorToolType.FILTERS ||
                    state.activeTool == EditorToolType.EFFECTS ||
                    state.activeTool == EditorToolType.BLUR ||
                    state.activeTool == EditorToolType.ROTATE ||
                    state.activeTool == EditorToolType.FLIP ||
                    state.isMultiSelectMode ||
                    validMulti.size >= 2 ||
                    (state.activeTool == null && state.selectedOverlayLayerId != null)
                )
            binding.overlayCanvas.setState(
                bounds = bounds,
                newSnapshot = snapshotForDisplay,
                selectedId = state.selectedOverlayLayerId,
                showSelection = showSelection,
                isEyedropper = state.isEyedropperActive,
                bitmapForSampling = displayBitmap,
                documentWidth = docW,
                documentHeight = docH,
                activeVectorToolMode = state.vectorToolMode,
                activeVectorSubpathIndex = state.selectedVectorSubpathIndex,
                activeVectorPointIndex = state.selectedVectorPointIndex,
                multiSelectedIds = validMulti,
                multiSelectMode = state.isMultiSelectMode
            )
        } else {
            binding.overlayCanvas.visibility = View.GONE
        }

        // Ruler, Custom Guides & Grid Overlay
        val rulerCfg = snapshotForDisplay.rulerSettings
        val gridCfg = snapshotForDisplay.gridSettings
        val showRulersAndGuides = state.hasImage &&
            !hasCropPreview &&
            !state.isComparingBefore &&
            (rulerCfg.showRulers || rulerCfg.showGuides || gridCfg.showGrid || state.activeTool == EditorToolType.CANVAS_GUIDES)
        if (showRulersAndGuides) {
            binding.rulerGuidesOverlay.visibility = View.VISIBLE
            binding.rulerGuidesOverlay.setState(
                bounds = bounds,
                documentWidth = docW,
                documentHeight = docH,
                guides = snapshotForDisplay.guides,
                rulerSettings = rulerCfg,
                gridSettings = gridCfg,
                interactive = !state.isEyedropperActive && state.vectorToolMode == VectorToolMode.NONE && !state.isMaskEditing
            )
        } else {
            binding.rulerGuidesOverlay.visibility = View.GONE
        }

        // Compact Canvas Studio Quick Tools Bar
        val showQuickTools = state.hasImage &&
            !isCropMode &&
            !state.isComparingBefore &&
            !state.isMaskEditing &&
            !state.isEyedropperActive
        binding.scrollCanvasQuickTools.visibility = if (showQuickTools) View.VISIBLE else View.GONE
        if (showQuickTools) {
            val multiActive = state.isMultiSelectMode || validMulti.size >= 2
            styleTogglePill(binding.btnQuickMultiSelect, multiActive)
            binding.btnQuickMultiSelect.text = if (validMulti.size >= 2) {
                getString(R.string.studio_multi_select_active, validMulti.size)
            } else {
                getString(R.string.studio_multi_select)
            }
            binding.btnQuickSelectAll.visibility = if (multiActive && hasOverlays) View.VISIBLE else View.GONE
            val hasAnySel = validMulti.isNotEmpty() || state.selectedOverlayLayerId != null
            binding.btnQuickClearSelection.visibility = if (hasAnySel || state.isMultiSelectMode) View.VISIBLE else View.GONE
            val guidesActive = state.activeTool == EditorToolType.CANVAS_GUIDES ||
                gridCfg.showGrid ||
                snapshotForDisplay.guides.isNotEmpty()
            styleTogglePill(binding.btnQuickGuides, guidesActive)
            styleTogglePill(binding.btnQuickSnap, snapshotForDisplay.snappingEnabled && snapshotForDisplay.snapSettings.snapEnabled)
        }

        // Interactive Mask & FX Focal Center Canvas
        val activeFx = state.activeEffectNode()
        val inFxStudio = state.activeTool == EditorToolType.EFFECTS || state.activeTool == EditorToolType.BLUR
        val showMaskCanvas = state.hasImage && !isCropMode && !state.isComparingBefore && inFxStudio &&
            activeFx != null && (state.isMaskEditing || (activeFx.enabled && activeFx.type.supportsPositioning))
        binding.tvMaskModeBadge.visibility =
            if (state.hasImage && state.isMaskEditing && !state.isComparingBefore) View.VISIBLE else View.GONE
        if (showMaskCanvas) {
            binding.maskCanvas.visibility = View.VISIBLE
            binding.maskCanvas.setMaskState(
                bounds = bounds,
                maskMode = state.isMaskEditing,
                centerMode = !state.isMaskEditing && activeFx.type.supportsPositioning,
                config = activeFx.mask,
                toolMode = state.maskToolMode,
                sizeRatio = state.maskBrushSize,
                hardness = state.maskHardness,
                flow = state.maskFlow,
                centerX = activeFx.params.centerX,
                centerY = activeFx.params.centerY,
                lockCenterX = activeFx.type == VisualEffectType.TILT_SHIFT
            )
        } else {
            binding.maskCanvas.visibility = View.GONE
        }

        if (hasCropPreview && state.hasImage) {
            binding.cropOverlay.visibility = View.VISIBLE
            if (bounds.width() > 0f) {
                val cropRect = viewModel.getDisplayCropRectForSelectedLayer()
                binding.cropOverlay.setImageBounds(
                    bounds = bounds,
                    normalizedCrop = cropRect,
                    targetAspectRatio = resolveCropAspectRatioFloat(state)
                )
            }
        } else {
            binding.cropOverlay.visibility = View.GONE
        }
        lastLoadedCropToolState = hasCropPreview

        val resolvedToolbar = state.resolvedContextualToolbar()
        val modeChanged = activeToolbarMode != resolvedToolbar.contextMode
        activeToolbarMode = resolvedToolbar.contextMode
        if (state.activeTool == null) {
            activeContextualActionId = null
        }
        val toolbarHash = resolvedToolbar.contextMode.hashCode() * 31 +
            (activeContextualActionId?.hashCode() ?: 0) * 17 +
            (state.activeTool?.hashCode() ?: 0) * 7 +
            validMulti.size
        if (toolbarHash != lastToolbarHash || modeChanged) {
            lastToolbarHash = toolbarHash
            toolAdapter.submitContext(
                newItems = resolvedToolbar.items,
                actionId = activeContextualActionId,
                editorTool = state.activeTool
            )
        }
        if (modeChanged) {
            binding.rvEditorTools.scrollToPosition(0)
        }
        renderActivePanel(state)

        when (val exportStatus = state.exportStatus) {
            is ExportStatus.Success -> {
                val res = exportStatus.result
                Snackbar.make(
                    binding.root,
                    getString(R.string.export_success, res.fileName, res.width, res.height),
                    Snackbar.LENGTH_LONG
                ).show()
                viewModel.resetExportStatus()
            }
            is ExportStatus.Error -> {
                Snackbar.make(
                    binding.root,
                    getString(R.string.export_error_generic, exportStatus.message),
                    Snackbar.LENGTH_LONG
                ).show()
                viewModel.resetExportStatus()
            }
            else -> {}
        }
    }

    private fun renderActivePanel(state: EditorUiState) {
        val active = state.activeTool
        binding.panelContainer.visibility = if (active != null) View.VISIBLE else View.GONE

        binding.panelAdjust.root.visibility = if (active == EditorToolType.ADJUST) View.VISIBLE else View.GONE
        binding.panelCrop.root.visibility = if (active == EditorToolType.CROP) View.VISIBLE else View.GONE
        binding.panelRotateFlip.root.visibility =
            if (active == EditorToolType.ROTATE || active == EditorToolType.FLIP) View.VISIBLE else View.GONE
        binding.panelFilters.root.visibility = if (active == EditorToolType.FILTERS) View.VISIBLE else View.GONE
        binding.panelEffects.root.visibility = if (active == EditorToolType.EFFECTS) View.VISIBLE else View.GONE
        binding.panelBlur.root.visibility = if (active == EditorToolType.BLUR) View.VISIBLE else View.GONE
        binding.panelText.root.visibility = if (active == EditorToolType.TEXT) View.VISIBLE else View.GONE
        binding.panelShapeStudio.root.visibility = if (active == EditorToolType.SHAPE) View.VISIBLE else View.GONE
        binding.panelStickers.root.visibility = if (active == EditorToolType.STICKERS) View.VISIBLE else View.GONE
        binding.panelTransform.root.visibility = if (active == EditorToolType.TRANSFORM) View.VISIBLE else View.GONE
        binding.panelBackground.root.visibility = if (active == EditorToolType.BACKGROUND) View.VISIBLE else View.GONE
        binding.panelLayers.root.visibility = if (active == EditorToolType.LAYERS) View.VISIBLE else View.GONE
        binding.panelImageShadow.root.visibility = if (active == EditorToolType.IMAGE_SHADOW) View.VISIBLE else View.GONE
        binding.panelMoreTools.root.visibility = if (active == EditorToolType.MORE) View.VISIBLE else View.GONE
        binding.panelAlignDistribute.root.visibility = if (active == EditorToolType.ALIGN_DISTRIBUTE) View.VISIBLE else View.GONE
        binding.panelCanvasGuides.root.visibility = if (active == EditorToolType.CANVAS_GUIDES) View.VISIBLE else View.GONE

        suppressSliderCallbacks = true
        try {
            when (active) {
                EditorToolType.ADJUST -> {
                    val adj = state.selectedImageOrMergedAdjustments()
                    val canAdjust = state.hasEditableRasterSelection() && adj != null
                    binding.panelAdjust.tvAdjustNoSelectionHint.visibility = if (canAdjust) View.GONE else View.VISIBLE
                    binding.panelAdjust.layoutAdjustControls.visibility = if (canAdjust) View.VISIBLE else View.GONE
                    if (canAdjust && adj != null) {
                        val sel = state.selectedAdjustment
                        val value = adj.getValue(sel)
                        binding.panelAdjust.tvAdjustmentName.setText(sel.labelRes)
                        binding.panelAdjust.tvAdjustmentValue.text = value.roundToInt().toString()
                        binding.panelAdjust.sliderAdjustment.valueFrom = sel.min
                        binding.panelAdjust.sliderAdjustment.valueTo = sel.max
                        binding.panelAdjust.sliderAdjustment.setSnappedValue(value)
                        adjustmentAdapter.updateSelection(sel, adj)
                    }
                }

                EditorToolType.CROP -> {
                    val cropPair = state.selectedImageOrMergedCropAndStraighten()
                    val canCrop = state.hasEditableRasterSelection() && cropPair != null
                    binding.panelCrop.tvCropNoSelectionHint.visibility = if (canCrop) View.GONE else View.VISIBLE
                    binding.panelCrop.layoutCropControls.visibility = if (canCrop) View.VISIBLE else View.GONE
                    if (canCrop && cropPair != null) {
                        val deg = cropPair.second.roundToInt()
                        binding.panelCrop.tvStraightenDegrees.text =
                            getString(R.string.crop_degrees_format, deg)
                        binding.panelCrop.sliderStraighten.setSnappedValue(deg.toFloat())
                        cropRatioAdapter.setSelected(state.workingSnapshot.transform.aspectRatio)
                    }
                }

                EditorToolType.ROTATE, EditorToolType.FLIP -> {
                    val rotInfo = state.selectedRotateFlipInfo()
                    val transformInfo = state.selectedTransformInfo()
                    val canTransform = rotInfo != null && transformInfo != null && !transformInfo.transformBlocked
                    binding.panelRotateFlip.tvRotateFlipNoSelectionHint.visibility =
                        if (canTransform) View.GONE else View.VISIBLE
                    binding.panelRotateFlip.layoutRotateFlipControls.visibility =
                        if (canTransform) View.VISIBLE else View.GONE
                    if (canTransform && rotInfo != null) {
                        val accent = ContextCompat.getColor(this, R.color.accent_coral)
                        val white = ContextCompat.getColor(this, R.color.text_primary)
                        binding.panelRotateFlip.ivFlipHorizontalIcon.imageTintList =
                            ColorStateList.valueOf(if (rotInfo.second) accent else white)
                        binding.panelRotateFlip.ivFlipVerticalIcon.imageTintList =
                            ColorStateList.valueOf(if (rotInfo.third) accent else white)
                        val rot = ((rotInfo.first.roundToInt() % 360) + 360) % 360
                        binding.panelRotateFlip.tvRotateFlipStatus.text =
                            if (rot == 0) getString(R.string.ed_tool_rotate) else "${getString(R.string.ed_tool_rotate)} ($rot°)"
                    }
                }

                EditorToolType.FILTERS -> {
                    val filter = state.selectedImageOrMergedFilter()
                    val canFilter = state.hasEditableRasterSelection() && filter != null
                    binding.panelFilters.tvFilterNoSelectionHint.visibility = if (canFilter) View.GONE else View.VISIBLE
                    binding.panelFilters.layoutFilterControls.visibility = if (canFilter) View.VISIBLE else View.GONE
                    if (canFilter && filter != null) {
                        if (state.filterThumbnails.isNotEmpty()) {
                            filterAdapter.submitThumbnails(state.filterThumbnails)
                        }
                        filterAdapter.setSelected(filter.preset)
                        val customMatch = if (filter.preset == FilterPreset.CUSTOM) {
                            state.customFilterPresets.firstOrNull { it.id == filter.customPresetId }
                        } else null
                        if (customMatch != null) {
                            binding.panelFilters.tvSelectedFilterName.text = customMatch.name
                        } else {
                            binding.panelFilters.tvSelectedFilterName.setText(filter.preset.labelRes)
                        }
                        binding.panelFilters.tvFilterIntensityValue.text =
                            getString(R.string.percent_format, filter.intensity.roundToInt())
                        binding.panelFilters.sliderFilterIntensity.isEnabled = !filter.isDefault()
                        binding.panelFilters.sliderFilterIntensity.setSnappedValue(filter.intensity)
                        renderCustomFilterPills(state.customFilterPresets, filter.customPresetId)
                    }
                }

                EditorToolType.EFFECTS -> effectsStudioController.render(state)

                EditorToolType.BLUR -> blurStudioController.render(state)

                EditorToolType.TEXT -> textStudioController.render(state)

                EditorToolType.SHAPE -> shapeStudioController.render(state)

                EditorToolType.STICKERS -> stickerStudioController.render(state)

                EditorToolType.BACKGROUND -> {
                    val bg = state.workingSnapshot.background
                    val p = binding.panelBackground
                    p.sliderBgPadding.setSnappedValue(bg.paddingPercent)
                    p.tvBgPaddingValue.text = getString(R.string.percent_format, bg.paddingPercent.roundToInt())
                    styleTogglePill(p.btnBgTransparent, bg.isTransparent())
                    styleTogglePill(p.btnBgCustomColor, bg.mode == BackgroundMode.CUSTOM_COLOR)
                    val isCustomGrad = bg.mode == BackgroundMode.GRADIENT && bg.useCustomGradient
                    styleTogglePill(p.btnBgCustomGradient, isCustomGrad)
                    p.layoutBgCustomGradient.visibility = if (isCustomGrad) View.VISIBLE else View.GONE
                    if (isCustomGrad) {
                        p.sliderBgGradAngle.setSnappedValue(bg.customGradientAngle.coerceIn(0f, 360f))
                        p.tvBgGradAngleVal.text = "${bg.customGradientAngle.roundToInt()}°"
                    }
                    val swatchSel = when {
                        bg.mode == BackgroundMode.SOLID -> SwatchOption.SolidColor(bg.solidColor)
                        bg.mode == BackgroundMode.GRADIENT && !bg.useCustomGradient -> SwatchOption.GradientOption(bg.gradientPreset)
                        else -> null
                    }
                    bgSwatchAdapter.setSelected(swatchSel)
                }

                EditorToolType.TRANSFORM -> transformPanelController.render(state)

                EditorToolType.ALIGN_DISTRIBUTE -> alignDistributeController.render(state)

                EditorToolType.CANVAS_GUIDES -> canvasGuidesController.render(state)

                EditorToolType.LAYERS -> layersPanelController.render(state)

                EditorToolType.IMAGE_SHADOW -> {
                    val p = binding.panelImageShadow
                    val shadow = state.selectedImageOrMergedShadow()
                    val canEditShadow = state.hasEditableRasterSelection() && shadow != null
                    p.tvImgShadowNoSelectionHint.visibility = if (canEditShadow) View.GONE else View.VISIBLE
                    p.layoutImgShadowControls.visibility = if (canEditShadow) View.VISIBLE else View.GONE
                    if (canEditShadow && shadow != null) {
                        styleTogglePill(p.btnImgShadowToggle, shadow.enabled)
                        p.btnImgShadowToggle.setText(
                            if (shadow.enabled) R.string.effect_enable else R.string.emboss_none
                        )
                        val blurVal = shadow.blurRadius.coerceIn(0f, 40f)
                        p.sliderImgShadowBlur.setSnappedValue(blurVal)
                        p.tvImgShadowBlurVal.text = "${blurVal.roundToInt()}"
                        val distVal = shadow.distance.coerceIn(0f, 48f)
                        p.sliderImgShadowDist.setSnappedValue(distVal)
                        p.tvImgShadowDistVal.text = "${distVal.roundToInt()}"
                        val angleVal = ((shadow.angleDegrees % 360f) + 360f) % 360f
                        p.sliderImgShadowAngle.setSnappedValue(angleVal)
                        p.tvImgShadowAngleVal.text = "${angleVal.roundToInt()}°"
                    }
                }

                else -> Unit
            }
        } finally {
            suppressSliderCallbacks = false
        }
    }

    private fun resolveCropAspectRatioFloat(state: EditorUiState): Float? {
        return when (val ratio = state.workingSnapshot.transform.aspectRatio) {
            CropAspectRatio.FREE -> null
            CropAspectRatio.ORIGINAL -> {
                val bmp = state.cropPreviewBitmap ?: state.renderedBitmap
                if (bmp != null && !bmp.isRecycled && bmp.height > 0) {
                    bmp.width.toFloat() / bmp.height.toFloat()
                } else null
            }
            else -> ratio.ratio
        }
    }

    private fun styleTogglePill(view: TextView, active: Boolean) {
        view.setBackgroundResource(if (active) R.drawable.bg_pill_coral else R.drawable.bg_pill_dark)
        view.setTextColor(
            ContextCompat.getColor(
                this,
                if (active) R.color.text_primary else R.color.text_secondary
            )
        )
    }

    private fun updateToolbarIconState(button: ImageButton, enabled: Boolean) {
        button.isEnabled = enabled
        button.alpha = if (enabled) 1f else 0.35f
    }

    private fun launchMainPhotoPicker() {
        pickMainPhotoLauncher.launch(
            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
        )
    }

    private fun takeBestEffortPersistablePermission(uri: Uri) {
        try {
            contentResolver.takePersistableUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION
            )
        } catch (_: SecurityException) {
            // Photo Picker grants temporary read access automatically.
        }
    }

    private fun setupBackHandling() {
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                handleBackAction()
            }
        })
    }

    private fun handleBackAction() {
        val state = viewModel.uiState.value
        if (state.activeTool != null) {
            viewModel.closeActiveToolPanel(commit = false)
            return
        }
        if (state.hasUnsavedChanges) {
            MaterialAlertDialogBuilder(this)
                .setTitle(R.string.editor_discard_title)
                .setMessage(R.string.editor_discard_message)
                .setPositiveButton(R.string.editor_discard_confirm) { _, _ ->
                    ProjectRecoveryManager.clearDraft(this)
                    finish()
                }
                .setNeutralButton(R.string.project_save_cta) { _, _ ->
                    openSaveProjectDialog()
                }
                .setNegativeButton(R.string.editor_keep_editing, null)
                .show()
        } else {
            ProjectRecoveryManager.clearDraft(this)
            finish()
        }
    }

    companion object {
        private const val EXTRA_IMAGE_URI = "extra_editor_image_uri"
        private const val EXTRA_DRAWABLE_RES = "extra_editor_drawable_res"
        private const val EXTRA_INITIAL_TOOL = "extra_editor_initial_tool"
        private const val EXTRA_IS_BLANK_PROJECT = "extra_editor_is_blank_project"
        private const val EXTRA_CANVAS_WIDTH = "extra_editor_canvas_width"
        private const val EXTRA_CANVAS_HEIGHT = "extra_editor_canvas_height"
        private const val EXTRA_CANVAS_BG_COLOR = "extra_editor_canvas_bg_color"
        private const val EXTRA_CANVAS_TRANSPARENT = "extra_editor_canvas_transparent"
        private const val EXTRA_PROJECT_NAME = "extra_editor_project_name"
        private const val EXTRA_PIXORA_PROJECT_FILE = "extra_editor_pixora_project_file"
        private const val TAG_EXPORT_SHEET = "export_bottom_sheet"

        fun createBlankProjectIntent(
            context: Context,
            config: PixoraProjectConfig,
            initialTool: EditorToolType? = null
        ): Intent = Intent(context, EditorActivity::class.java).apply {
            putExtra(EXTRA_IS_BLANK_PROJECT, true)
            putExtra(EXTRA_PROJECT_NAME, config.projectName)
            putExtra(EXTRA_CANVAS_WIDTH, config.canvasWidth)
            putExtra(EXTRA_CANVAS_HEIGHT, config.canvasHeight)
            putExtra(EXTRA_CANVAS_BG_COLOR, config.backgroundColor)
            putExtra(EXTRA_CANVAS_TRANSPARENT, config.isTransparentBackground)
            initialTool?.let { putExtra(EXTRA_INITIAL_TOOL, it.name) }
        }

        fun createPendingProjectIntent(
            context: Context,
            initialTool: EditorToolType? = null
        ): Intent = Intent(context, EditorActivity::class.java).apply {
            initialTool?.let { putExtra(EXTRA_INITIAL_TOOL, it.name) }
        }

        fun createProjectFileIntent(
            context: Context,
            filePath: String,
            initialTool: EditorToolType? = null
        ): Intent = Intent(context, EditorActivity::class.java).apply {
            putExtra(EXTRA_PIXORA_PROJECT_FILE, filePath)
            initialTool?.let { putExtra(EXTRA_INITIAL_TOOL, it.name) }
        }

        fun createUriIntent(
            context: Context,
            uri: Uri,
            initialTool: EditorToolType? = null
        ): Intent = Intent(context, EditorActivity::class.java).apply {
            // CRITICAL: Transfer temporary Photo Picker URI read grant to EditorActivity
            data = uri
            clipData = ClipData.newRawUri("selected_image", uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            putExtra(EXTRA_IMAGE_URI, uri.toString())
            initialTool?.let { putExtra(EXTRA_INITIAL_TOOL, it.name) }
        }

        fun createDrawableIntent(
            context: Context,
            @DrawableRes drawableRes: Int,
            initialTool: EditorToolType? = null
        ): Intent = Intent(context, EditorActivity::class.java).apply {
            putExtra(EXTRA_DRAWABLE_RES, drawableRes)
            initialTool?.let { putExtra(EXTRA_INITIAL_TOOL, it.name) }
        }

        fun createToolIntent(
            context: Context,
            toolIdOrLabel: String,
            @DrawableRes previewDrawableRes: Int? = null
        ): Intent = Intent(context, EditorActivity::class.java).apply {
            previewDrawableRes?.let { putExtra(EXTRA_DRAWABLE_RES, it) }
            putExtra(EXTRA_INITIAL_TOOL, mapToEditorTool(toolIdOrLabel).name)
        }

        fun mapToEditorTool(idOrLabel: String): EditorToolType {
            return when (idOrLabel.lowercase()) {
                "crop", "resize" -> EditorToolType.CROP
                "adjust", "enhance", "ai_enhance" -> EditorToolType.ADJUST
                "filters" -> EditorToolType.FILTERS
                "effects" -> EditorToolType.EFFECTS
                "blur", "blur_bg", "blur bg" -> EditorToolType.BLUR
                "rotate" -> EditorToolType.ROTATE
                "flip" -> EditorToolType.FLIP
                "text" -> EditorToolType.TEXT
                "shape", "shapes" -> EditorToolType.SHAPE
                "stickers" -> EditorToolType.STICKERS
                "remove_bg", "remove bg", "replace", "ai_bg_remover", "ai_bg_gen" -> EditorToolType.BACKGROUND
                "transform", "move" -> EditorToolType.TRANSFORM
                "layers" -> EditorToolType.LAYERS
                else -> EditorToolType.MORE
            }
        }
    }
}
