package com.example.ui.editor

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import androidx.annotation.DrawableRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.R
import com.example.data.StickerAsset
import com.example.data.StickerLibraryRepository
import com.example.engine.ColorStudioManager
import com.example.engine.EditorHistoryManager
import com.example.engine.EditorSessionManager
import com.example.engine.FontDescriptor
import com.example.engine.FontFilterTab
import com.example.engine.FontManager
import com.example.engine.ImageExportManager
import com.example.engine.ImageFilterManager
import com.example.engine.ImageLoaderHelper
import com.example.engine.ImageOverlayRenderer
import com.example.engine.ImagePermissionException
import com.example.engine.ImageRenderPipeline
import com.example.engine.ImageTransformManager
import com.example.engine.LayerOperationsManager
import com.example.engine.LayerZOrderAction
import com.example.engine.ObjectAlignmentAction
import com.example.engine.ObjectAlignmentManager
import com.example.engine.ObjectTransformManager
import com.example.engine.PixoraProjectRepository
import com.example.engine.SvgVectorCodec
import com.example.engine.VectorPathEngine
import com.example.model.AdjustmentState
import com.example.model.AdjustmentType
import com.example.model.AppliedEffectNode
import com.example.model.BackgroundGradientPreset
import com.example.model.BackgroundMode
import com.example.model.BackgroundState
import com.example.model.CropAspectRatio
import com.example.model.EditorDocument
import com.example.model.EditorLayerItem
import com.example.model.EditorSnapshot
import com.example.model.EditorToolType
import com.example.model.EffectMaskConfig
import com.example.model.EffectParams
import com.example.model.EffectType
import com.example.model.EffectsState
import com.example.model.ExportFormat
import com.example.model.ExportResult
import com.example.model.FilterPreset
import com.example.model.FilterState
import com.example.model.GradientType
import com.example.model.ImageOverlayLayer
import com.example.model.LayerBlendMode
import com.example.model.LayerGroup
import com.example.model.LayerLockMode
import com.example.model.MaskGradientMode
import com.example.model.MaskStroke
import com.example.model.MaskToolMode
import com.example.model.MergedOverlayLayer
import com.example.model.NormalizedRect
import com.example.model.PixoraProjectConfig
import com.example.model.PixoraProjectDocument
import com.example.model.ShapeBooleanOp
import com.example.model.ShapeEmbossStyle
import com.example.model.ShapeGlowStyle
import com.example.model.ShapeOverlayLayer
import com.example.model.ShapeType
import com.example.model.StickerLibraryAsset
import com.example.model.StickerOverlayLayer
import com.example.model.StrokeAlignment
import com.example.model.Text3DStyle
import com.example.model.TextAlignOption
import com.example.model.TextBackgroundStyle
import com.example.model.TextCurveStyle
import com.example.model.TextEmbossStyle
import com.example.model.TextGlowStyle
import com.example.model.TextGradientConfig
import com.example.model.TextOutlineStyle
import com.example.model.TextOverlayLayer
import com.example.model.TextPathPoint
import com.example.model.TextShadowStyle
import com.example.model.TextStrokeLayer
import com.example.model.TextTransformMode
import com.example.model.TextVerticalAlign
import com.example.model.VectorToolMode
import com.example.model.VisualEffectCategory
import com.example.model.VisualEffectType
import com.example.engine.EffectHistoryManager
import com.example.engine.EffectRenderer
import com.example.ui.editor.adapters.FilterPreviewItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID
import kotlin.math.min

enum class EyedropperTarget {
    TEXT_FILL,
    SHAPE_FILL
}

sealed interface ExportStatus {
    data object Idle : ExportStatus
    data object Exporting : ExportStatus
    data class Success(val result: ExportResult) : ExportStatus
    data class Error(val message: String) : ExportStatus
}

data class EditorUiState(
    val isLoading: Boolean = false,
    val hasImage: Boolean = false,
    val hasAlpha: Boolean = false,
    val projectId: String = "",
    val projectName: String = "Untitled Project",
    val isBlankProject: Boolean = false,
    val canvasBackgroundColor: Int = Color.TRANSPARENT,
    val isTransparentCanvas: Boolean = true,
    val loadError: String? = null,
    val isPermissionError: Boolean = false,
    val originalWidth: Int = 0,
    val originalHeight: Int = 0,
    val originalPreviewBitmap: Bitmap? = null,
    val renderedBitmap: Bitmap? = null,
    val activeTool: EditorToolType? = null,
    val selectedAdjustment: AdjustmentType = AdjustmentType.BRIGHTNESS,
    val selectedEffect: EffectType = EffectType.BLUR,
    val selectedOverlayLayerId: String? = null,
    val selectedLayerIds: Set<String> = emptySet(),
    val rangeAnchorLayerId: String? = null,
    val isEyedropperActive: Boolean = false,
    val eyedropperTarget: EyedropperTarget = EyedropperTarget.TEXT_FILL,
    val activeFontTab: FontFilterTab = FontFilterTab.ALL,
    val fontSearchQuery: String = "",
    val studioRefreshTick: Int = 0,
    val vectorToolMode: VectorToolMode = VectorToolMode.NONE,
    val selectedVectorSubpathIndex: Int = 0,
    val selectedVectorPointIndex: Int? = null,
    val workingSnapshot: EditorSnapshot = EditorSnapshot(),
    val committedSnapshot: EditorSnapshot = EditorSnapshot(),
    val filterThumbnails: List<FilterPreviewItem> = emptyList(),
    val activeEffectNodeId: String? = null,
    val fxTargetLayerId: String = EditorLayerItem.LAYER_MAIN_IMAGE_ID,
    val isMaskEditing: Boolean = false,
    val maskToolMode: MaskToolMode = MaskToolMode.BRUSH,
    val maskBrushSize: Float = 0.08f,
    val maskHardness: Float = 0.65f,
    val maskFlow: Float = 0.85f,
    val effectBrowseCategory: VisualEffectCategory? = null,
    val effectThumbnails: Map<VisualEffectType, Bitmap> = emptyMap(),
    val canUndo: Boolean = false,
    val canRedo: Boolean = false,
    val isComparingBefore: Boolean = false,
    val isExportedClean: Boolean = true,
    val exportStatus: ExportStatus = ExportStatus.Idle
) {
    val isEmptyCanvas: Boolean
        get() = hasImage && isBlankProject && !workingSnapshot.hasChanges()

    val hasUnsavedChanges: Boolean
        get() = !isExportedClean && (committedSnapshot.hasChanges() || workingSnapshot != committedSnapshot)

    fun outputDimensions(): Pair<Int, Int> {
        if (originalWidth <= 0 || originalHeight <= 0) return 0 to 0
        return ImageTransformManager.computeOutputDimensions(
            originalWidth = originalWidth,
            originalHeight = originalHeight,
            transform = committedSnapshot.transform
        )
    }

    fun selectedTextLayer(): TextOverlayLayer? = workingSnapshot.findTextLayer(selectedOverlayLayerId)
    fun selectedShapeLayer(): ShapeOverlayLayer? = workingSnapshot.findShapeLayer(selectedOverlayLayerId)
    fun selectedStickerLayer(): StickerOverlayLayer? = workingSnapshot.findStickerLayer(selectedOverlayLayerId)
    fun selectedImageOverlay(): ImageOverlayLayer? = workingSnapshot.findImageOverlay(selectedOverlayLayerId)
    fun selectedMergedLayer(): MergedOverlayLayer? = workingSnapshot.findMergedLayer(selectedOverlayLayerId)
    fun selectedGroup(): LayerGroup? = workingSnapshot.findGroup(selectedOverlayLayerId)

    fun activeEffectNode(): AppliedEffectNode? =
        workingSnapshot.effectStack.firstOrNull { it.id == activeEffectNodeId }

    fun selectedTransformTargetId(): String? {
        val id = selectedOverlayLayerId ?: return null
        val cw = originalWidth.takeIf { it > 0 } ?: 1080
        val ch = originalHeight.takeIf { it > 0 } ?: 1080
        return if (ObjectTransformManager.getTransformInfo(
                workingSnapshot,
                id,
                cw,
                ch
            ) != null
        ) id else null
    }
}

class EditorViewModel : ViewModel() {

    private var historyManager = EditorHistoryManager()
    private val _uiState = MutableStateFlow(EditorUiState())
    val uiState: StateFlow<EditorUiState> = _uiState.asStateFlow()

    var sourceUri: Uri? = null
        private set

    @DrawableRes
    var sourceDrawableRes: Int? = null
        private set

    var cachedSourceFilePath: String? = null
        private set

    private var renderJob: Job? = null
    private var filterThumbJob: Job? = null
    private var effectThumbJob: Job? = null
    private var autoSaveJob: Job? = null
    private var appContextRef: Context? = null
    private var panelBaselineSnapshot: EditorSnapshot = EditorSnapshot()
    private var directDragBaselineSnapshot: EditorSnapshot? = null
    private var autoCreatedTextLayerId: String? = null

    fun attachContext(context: Context) {
        appContextRef = context.applicationContext
    }

    fun initializeSession(
        context: Context,
        uri: Uri?,
        @DrawableRes drawableRes: Int?,
        initialTool: EditorToolType? = null
    ) {
        appContextRef = context.applicationContext
        ColorStudioManager.ensureLoaded(context.applicationContext)
        FontManager.ensureLoaded(context.applicationContext)
        StickerLibraryRepository.ensureLoaded(context.applicationContext)

        val activeDoc = EditorSessionManager.getActiveDocument()

        if (uri == null && (drawableRes == null || drawableRes == 0)) {
            if (activeDoc != null && EditorSessionManager.hasActiveImage()) {
                attachExistingDocument(activeDoc, initialTool)
            } else {
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        hasImage = false,
                        loadError = null,
                        isPermissionError = false,
                        activeTool = initialTool
                    )
                }
            }
            return
        }

        if (activeDoc != null && EditorSessionManager.hasActiveImage() && activeDoc.matchesSource(uri, drawableRes)) {
            attachExistingDocument(activeDoc, initialTool)
            return
        }

        loadNewImage(context, uri, drawableRes, initialTool)
    }

    fun loadNewImage(
        context: Context,
        uri: Uri?,
        @DrawableRes drawableRes: Int?,
        initialTool: EditorToolType? = null
    ) {
        if (uri == null && (drawableRes == null || drawableRes == 0)) return

        sourceUri = uri
        sourceDrawableRes = drawableRes
        cachedSourceFilePath = null

        _uiState.update {
            it.copy(
                isLoading = true,
                loadError = null,
                isPermissionError = false,
                activeTool = null,
                isEyedropperActive = false
            )
        }

        viewModelScope.launch {
            val result = ImageLoaderHelper.loadPreview(context.applicationContext, uri, drawableRes)
            result.onSuccess { loaded ->
                val doc = EditorSessionManager.startNewDocument(
                    sourceUri = uri,
                    sourceDrawableRes = drawableRes,
                    cachedSourceFilePath = loaded.cachedSourceFilePath,
                    originalWidth = loaded.originalWidth,
                    originalHeight = loaded.originalHeight,
                    hasAlpha = loaded.hasAlpha,
                    previewBitmap = loaded.previewBitmap
                )
                cachedSourceFilePath = doc.cachedSourceFilePath
                historyManager = doc.historyManager
                panelBaselineSnapshot = doc.snapshot

                _uiState.update {
                    it.copy(
                        isLoading = false,
                        hasImage = true,
                        hasAlpha = doc.hasAlpha,
                        projectId = doc.projectId,
                        projectName = doc.projectName,
                        isBlankProject = doc.isBlankProject,
                        canvasBackgroundColor = doc.canvasBackgroundColor,
                        isTransparentCanvas = doc.isTransparentCanvas,
                        loadError = null,
                        isPermissionError = false,
                        originalWidth = doc.originalWidth,
                        originalHeight = doc.originalHeight,
                        originalPreviewBitmap = doc.originalPreviewBitmap,
                        renderedBitmap = doc.originalPreviewBitmap,
                        workingSnapshot = doc.snapshot,
                        committedSnapshot = doc.snapshot,
                        selectedOverlayLayerId = null,
                        selectedLayerIds = emptySet(),
                        canUndo = false,
                        canRedo = false,
                        isExportedClean = true
                    )
                }
                generateFilterThumbnails(loaded.previewBitmap)
                generateEffectThumbnails(loaded.previewBitmap)
                if (initialTool != null) {
                    selectTool(initialTool)
                }
            }.onFailure { err ->
                val isPerm = err is ImagePermissionException || err is SecurityException
                val msg = err.message ?: context.getString(R.string.editor_load_failed)
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        hasImage = false,
                        loadError = msg,
                        isPermissionError = isPerm
                    )
                }
            }
        }
    }

    fun startBlankProject(
        context: Context,
        config: PixoraProjectConfig,
        initialTool: EditorToolType? = null
    ) {
        appContextRef = context.applicationContext
        ColorStudioManager.ensureLoaded(context.applicationContext)
        FontManager.ensureLoaded(context.applicationContext)
        StickerLibraryRepository.ensureLoaded(context.applicationContext)

        sourceUri = null
        sourceDrawableRes = null
        cachedSourceFilePath = null

        val previewBitmap = ImageLoaderHelper.createBlankCanvasBitmap(
            targetWidth = config.canvasWidth,
            targetHeight = config.canvasHeight,
            backgroundColor = config.backgroundColor
        )
        val doc = EditorSessionManager.startBlankProjectDocument(config, previewBitmap)
        historyManager = doc.historyManager
        panelBaselineSnapshot = doc.snapshot

        _uiState.update {
            it.copy(
                isLoading = false,
                hasImage = true,
                hasAlpha = doc.hasAlpha,
                projectId = doc.projectId,
                projectName = doc.projectName,
                isBlankProject = true,
                canvasBackgroundColor = doc.canvasBackgroundColor,
                isTransparentCanvas = doc.isTransparentCanvas,
                loadError = null,
                isPermissionError = false,
                originalWidth = doc.originalWidth,
                originalHeight = doc.originalHeight,
                originalPreviewBitmap = previewBitmap,
                renderedBitmap = previewBitmap,
                workingSnapshot = doc.snapshot,
                committedSnapshot = doc.snapshot,
                selectedOverlayLayerId = null,
                selectedLayerIds = emptySet(),
                activeTool = null,
                isEyedropperActive = false,
                isMaskEditing = false,
                canUndo = false,
                canRedo = false,
                isExportedClean = true
            )
        }
        generateFilterThumbnails(previewBitmap)
        generateEffectThumbnails(previewBitmap)
        if (initialTool != null) {
            selectTool(initialTool)
        }
    }

    fun updateBlankCanvasConfig(
        canvasWidth: Int,
        canvasHeight: Int,
        backgroundColor: Int,
        isTransparent: Boolean,
        projectName: String? = null
    ) {
        val state = _uiState.value
        if (!state.hasImage) return
        val newPreview = ImageLoaderHelper.createBlankCanvasBitmap(
            targetWidth = canvasWidth,
            targetHeight = canvasHeight,
            backgroundColor = backgroundColor
        )
        val updatedDoc = EditorSessionManager.updateBlankCanvasDocument(
            canvasWidth = canvasWidth,
            canvasHeight = canvasHeight,
            backgroundColor = backgroundColor,
            isTransparent = isTransparent,
            newPreviewBitmap = newPreview,
            projectName = projectName
        ) ?: return

        _uiState.update { state ->
            val clampedWorking = ObjectTransformManager.enforceAllOverlayBoundaries(
                state.workingSnapshot,
                updatedDoc.originalWidth,
                updatedDoc.originalHeight
            )
            val clampedCommitted = ObjectTransformManager.enforceAllOverlayBoundaries(
                state.committedSnapshot,
                updatedDoc.originalWidth,
                updatedDoc.originalHeight
            )
            state.copy(
                projectName = updatedDoc.projectName,
                hasAlpha = updatedDoc.hasAlpha,
                canvasBackgroundColor = updatedDoc.canvasBackgroundColor,
                isTransparentCanvas = updatedDoc.isTransparentCanvas,
                originalWidth = updatedDoc.originalWidth,
                originalHeight = updatedDoc.originalHeight,
                originalPreviewBitmap = newPreview,
                workingSnapshot = clampedWorking,
                committedSnapshot = clampedCommitted,
                isExportedClean = false
            )
        }
        generateFilterThumbnails(newPreview)
        generateEffectThumbnails(newPreview)
        scheduleRender(immediate = true)
    }

    fun loadPixoraProject(
        context: Context,
        project: PixoraProjectDocument,
        initialTool: EditorToolType? = null
    ) {
        val appCtx = context.applicationContext
        appContextRef = appCtx
        ColorStudioManager.ensureLoaded(appCtx)
        FontManager.ensureLoaded(appCtx)
        StickerLibraryRepository.ensureLoaded(appCtx)

        _uiState.update {
            it.copy(
                isLoading = true,
                loadError = null,
                isPermissionError = false,
                activeTool = null,
                isEyedropperActive = false
            )
        }

        viewModelScope.launch {
            val (resolvedUri, previewBitmap) = withContext(Dispatchers.IO) {
                if (project.isBlankCanvas) {
                    null to ImageLoaderHelper.createBlankCanvasBitmap(
                        targetWidth = project.canvasWidth,
                        targetHeight = project.canvasHeight,
                        backgroundColor = project.canvasBackgroundColor
                    )
                } else {
                    val uri = project.sourceUriString?.let { runCatching { Uri.parse(it) }.getOrNull() }
                    val cachedExists = project.cachedSourceFilePath?.let(::File)?.exists() == true
                    val loaded = if (cachedExists) {
                        ImageLoaderHelper.loadPreview(appCtx, null, project.sourceDrawableRes, project.cachedSourceFilePath).getOrNull()
                    } else {
                        null
                    } ?: ImageLoaderHelper.loadPreview(appCtx, uri, project.sourceDrawableRes, project.cachedSourceFilePath).getOrNull()

                    if (loaded != null) {
                        uri to loaded.previewBitmap
                    } else {
                        uri to ImageLoaderHelper.createBlankCanvasBitmap(
                            targetWidth = project.canvasWidth,
                            targetHeight = project.canvasHeight,
                            backgroundColor = project.canvasBackgroundColor
                        )
                    }
                }
            }

            val doc = EditorSessionManager.restoreProjectDocument(
                project = project,
                sourceUri = resolvedUri,
                previewBitmap = previewBitmap
            )
            sourceUri = doc.sourceUri
            sourceDrawableRes = doc.sourceDrawableRes
            cachedSourceFilePath = doc.cachedSourceFilePath
            historyManager = doc.historyManager
            panelBaselineSnapshot = doc.snapshot

            _uiState.update {
                it.copy(
                    isLoading = false,
                    hasImage = true,
                    hasAlpha = doc.hasAlpha,
                    projectId = doc.projectId,
                    projectName = doc.projectName,
                    isBlankProject = doc.isBlankProject,
                    canvasBackgroundColor = doc.canvasBackgroundColor,
                    isTransparentCanvas = doc.isTransparentCanvas,
                    loadError = null,
                    isPermissionError = false,
                    originalWidth = doc.originalWidth,
                    originalHeight = doc.originalHeight,
                    originalPreviewBitmap = previewBitmap,
                    renderedBitmap = previewBitmap,
                    workingSnapshot = doc.snapshot,
                    committedSnapshot = doc.snapshot,
                    selectedOverlayLayerId = doc.snapshot.effectiveOverlayOrder().lastOrNull(),
                    selectedLayerIds = emptySet(),
                    activeEffectNodeId = doc.snapshot.effectStack.lastOrNull()?.id,
                    canUndo = false,
                    canRedo = false,
                    isExportedClean = true
                )
            }
            generateFilterThumbnails(previewBitmap)
            generateEffectThumbnails(previewBitmap)
            scheduleRender(immediate = true)
            if (initialTool != null) {
                selectTool(initialTool)
            }
        }
    }

    fun buildProjectDocument(context: Context? = null): PixoraProjectDocument? {
        val doc = EditorSessionManager.getActiveDocument() ?: return null
        return PixoraProjectRepository.fromEditorDocument(
            context = context,
            doc = doc,
            snapshot = _uiState.value.committedSnapshot
        )
    }

    fun saveWorkspaceProject(context: Context, onComplete: ((Boolean) -> Unit)? = null) {
        val proj = buildProjectDocument(context.applicationContext)
        if (proj == null) {
            onComplete?.invoke(false)
            return
        }
        val appCtx = context.applicationContext
        viewModelScope.launch {
            val saved = PixoraProjectRepository.saveProjectToWorkspace(appCtx, proj, embedLocalAssets = true)
            onComplete?.invoke(saved.isSuccess)
        }
    }

    private fun attachExistingDocument(doc: EditorDocument, initialTool: EditorToolType?) {
        sourceUri = doc.sourceUri
        sourceDrawableRes = doc.sourceDrawableRes
        cachedSourceFilePath = doc.cachedSourceFilePath
        historyManager = doc.historyManager
        panelBaselineSnapshot = doc.snapshot

        val origBmp = doc.originalPreviewBitmap ?: return
        _uiState.update {
            it.copy(
                isLoading = false,
                hasImage = true,
                hasAlpha = doc.hasAlpha,
                projectId = doc.projectId,
                projectName = doc.projectName,
                isBlankProject = doc.isBlankProject,
                canvasBackgroundColor = doc.canvasBackgroundColor,
                isTransparentCanvas = doc.isTransparentCanvas,
                loadError = null,
                isPermissionError = false,
                originalWidth = doc.originalWidth,
                originalHeight = doc.originalHeight,
                originalPreviewBitmap = origBmp,
                workingSnapshot = doc.snapshot,
                committedSnapshot = doc.snapshot,
                canUndo = historyManager.canUndo(),
                canRedo = historyManager.canRedo(),
                isExportedClean = doc.isExportedClean
            )
        }
        generateFilterThumbnails(origBmp)
        generateEffectThumbnails(origBmp)
        scheduleRender(immediate = true)
        if (initialTool != null) {
            selectTool(initialTool)
        }
    }

    fun selectTool(tool: EditorToolType) {
        val state = _uiState.value
        if (state.activeTool != null && state.activeTool != tool) {
            revertPendingWorkingStateSilently()
        }

        val currentCommitted = _uiState.value.committedSnapshot
        panelBaselineSnapshot = currentCommitted

        when (tool) {
            EditorToolType.BLUR -> {
                val blurNode = state.activeEffectNodeId
                    ?.let { id -> currentCommitted.effectStack.firstOrNull { it.id == id && it.type.category == VisualEffectCategory.BLUR } }
                    ?: currentCommitted.effectStack.lastOrNull { fx -> fx.type.category == VisualEffectCategory.BLUR }
                    ?: currentCommitted.effectStack.lastOrNull()
                _uiState.update {
                    it.copy(
                        activeTool = EditorToolType.BLUR,
                        selectedEffect = EffectType.BLUR,
                        effectBrowseCategory = VisualEffectCategory.BLUR,
                        fxTargetLayerId = blurNode?.targetLayerId ?: EditorLayerItem.LAYER_MAIN_IMAGE_ID,
                        activeEffectNodeId = blurNode?.id,
                        isMaskEditing = false,
                        isEyedropperActive = false,
                        workingSnapshot = currentCommitted
                    )
                }
            }
            EditorToolType.EFFECTS -> {
                val preserved = state.activeEffectNodeId
                    ?.takeIf { id -> currentCommitted.effectStack.any { it.id == id } }
                    ?.let { id -> currentCommitted.effectStack.firstOrNull { it.id == id } }
                    ?: currentCommitted.effectStack.lastOrNull()
                _uiState.update {
                    it.copy(
                        activeTool = EditorToolType.EFFECTS,
                        effectBrowseCategory = null,
                        fxTargetLayerId = preserved?.targetLayerId ?: it.fxTargetLayerId,
                        activeEffectNodeId = preserved?.id,
                        isMaskEditing = false,
                        isEyedropperActive = false,
                        workingSnapshot = currentCommitted
                    )
                }
            }
            EditorToolType.CROP -> {
                _uiState.update {
                    it.copy(
                        activeTool = EditorToolType.CROP,
                        isEyedropperActive = false,
                        workingSnapshot = currentCommitted
                    )
                }
                scheduleRender(immediate = true)
            }
            EditorToolType.TEXT -> {
                val preservedTextId = state.selectedOverlayLayerId
                    ?.takeIf { currentCommitted.findTextLayer(it) != null }
                if (preservedTextId != null) {
                    autoCreatedTextLayerId = null
                    _uiState.update {
                        it.copy(
                            activeTool = EditorToolType.TEXT,
                            isEyedropperActive = false,
                            vectorToolMode = VectorToolMode.NONE,
                            selectedVectorPointIndex = null,
                            selectedOverlayLayerId = preservedTextId,
                            workingSnapshot = currentCommitted
                        )
                    }
                } else {
                    val defaultSample = appContextRef?.getString(R.string.text_default_sample) ?: "Your Text"
                    val newLayer = buildIndependentTextLayer(currentCommitted, defaultSample)
                    val nextSnap = ObjectTransformManager.enforceCanvasBoundary(
                        currentCommitted.copy(
                            textLayers = currentCommitted.textLayers + newLayer,
                            overlayOrder = currentCommitted.effectiveOverlayOrder() + newLayer.id
                        ),
                        newLayer.id,
                        effectiveDocWidth(state),
                        effectiveDocHeight(state)
                    )
                    autoCreatedTextLayerId = newLayer.id
                    _uiState.update {
                        it.copy(
                            activeTool = EditorToolType.TEXT,
                            isEyedropperActive = false,
                            vectorToolMode = VectorToolMode.NONE,
                            selectedVectorPointIndex = null,
                            selectedOverlayLayerId = newLayer.id,
                            workingSnapshot = nextSnap
                        )
                    }
                }
            }
            EditorToolType.SHAPE -> {
                val firstShapeId = state.selectedOverlayLayerId
                    ?.takeIf { currentCommitted.findShapeLayer(it) != null }
                    ?: currentCommitted.shapeLayers.lastOrNull()?.id
                _uiState.update {
                    it.copy(
                        activeTool = EditorToolType.SHAPE,
                        isEyedropperActive = false,
                        vectorToolMode = VectorToolMode.NONE,
                        selectedVectorPointIndex = null,
                        selectedOverlayLayerId = firstShapeId,
                        workingSnapshot = currentCommitted
                    )
                }
            }
            EditorToolType.STICKERS -> {
                val firstStickerId = currentCommitted.stickerLayers.lastOrNull()?.id
                _uiState.update {
                    it.copy(
                        activeTool = EditorToolType.STICKERS,
                        isEyedropperActive = false,
                        vectorToolMode = VectorToolMode.NONE,
                        selectedOverlayLayerId = firstStickerId,
                        workingSnapshot = currentCommitted
                    )
                }
            }
            EditorToolType.TRANSFORM -> {
                val curSel = state.selectedOverlayLayerId
                val validTarget = if (curSel != null && ObjectTransformManager.getTransformInfo(currentCommitted, curSel) != null) {
                    curSel
                } else {
                    currentCommitted.effectiveOverlayOrder().lastOrNull()
                }
                _uiState.update {
                    it.copy(
                        activeTool = EditorToolType.TRANSFORM,
                        isEyedropperActive = false,
                        vectorToolMode = VectorToolMode.NONE,
                        selectedOverlayLayerId = validTarget,
                        workingSnapshot = currentCommitted
                    )
                }
            }
            else -> {
                _uiState.update {
                    it.copy(
                        activeTool = tool,
                        isEyedropperActive = false,
                        vectorToolMode = VectorToolMode.NONE,
                        workingSnapshot = currentCommitted
                    )
                }
            }
        }
    }

    fun closeActiveToolPanel(commit: Boolean) {
        val state = _uiState.value
        val active = state.activeTool ?: return
        autoCreatedTextLayerId = null

        if (commit) {
            val updated = state.workingSnapshot
            if (updated != panelBaselineSnapshot) {
                historyManager.recordState(panelBaselineSnapshot, updated)
                EditorSessionManager.updateActiveSnapshot(updated, markDirty = true)
            }
            val preservedActiveId = state.activeEffectNodeId
                ?.takeIf { id -> updated.effectStack.any { it.id == id } }
                ?: updated.effectStack.lastOrNull()?.id
            _uiState.update {
                it.copy(
                    activeTool = null,
                    isEyedropperActive = false,
                    isMaskEditing = false,
                    vectorToolMode = VectorToolMode.NONE,
                    selectedVectorPointIndex = null,
                    committedSnapshot = updated,
                    workingSnapshot = updated,
                    activeEffectNodeId = preservedActiveId,
                    canUndo = historyManager.canUndo(),
                    canRedo = historyManager.canRedo(),
                    isExportedClean = if (updated != panelBaselineSnapshot) false else it.isExportedClean
                )
            }
            if (updated != panelBaselineSnapshot) {
                scheduleAutoSaveDraft()
            }
        } else {
            val preservedActiveId = state.activeEffectNodeId
                ?.takeIf { id -> panelBaselineSnapshot.effectStack.any { it.id == id } }
                ?: panelBaselineSnapshot.effectStack.lastOrNull()?.id
            _uiState.update {
                it.copy(
                    activeTool = null,
                    isEyedropperActive = false,
                    isMaskEditing = false,
                    vectorToolMode = VectorToolMode.NONE,
                    selectedVectorPointIndex = null,
                    workingSnapshot = panelBaselineSnapshot,
                    committedSnapshot = panelBaselineSnapshot,
                    activeEffectNodeId = preservedActiveId
                )
            }
        }

        if (active == EditorToolType.CROP || !commit) {
            scheduleRender(immediate = true)
        }
    }

    private fun revertPendingWorkingStateSilently() {
        val active = _uiState.value.activeTool
        autoCreatedTextLayerId = null
        _uiState.update {
            it.copy(
                activeTool = null,
                isEyedropperActive = false,
                isMaskEditing = false,
                vectorToolMode = VectorToolMode.NONE,
                selectedVectorPointIndex = null,
                workingSnapshot = panelBaselineSnapshot,
                committedSnapshot = panelBaselineSnapshot,
                activeEffectNodeId = panelBaselineSnapshot.effectStack.lastOrNull()?.id
            )
        }
        if (active == EditorToolType.CROP) {
            scheduleRender(immediate = true)
        }
    }

    // --- Undo / Redo ---

    fun undo() {
        val cur = _uiState.value
        if (cur.activeTool != null && cur.activeTool != EditorToolType.LAYERS) {
            closeActiveToolPanel(commit = false)
        }
        val currentCommitted = _uiState.value.committedSnapshot
        val prev = historyManager.undo(currentCommitted) ?: return
        panelBaselineSnapshot = prev
        EditorSessionManager.updateActiveSnapshot(prev, markDirty = prev.hasChanges())
        _uiState.update { state ->
            val validSel = state.selectedOverlayLayerId?.takeIf { prev.hasOverlayOrGroupId(it) }
            val validFx = state.activeEffectNodeId?.takeIf { id -> prev.effectStack.any { it.id == id } }
                ?: prev.effectStack.lastOrNull()?.id
            state.copy(
                committedSnapshot = prev,
                workingSnapshot = prev,
                selectedOverlayLayerId = validSel,
                selectedLayerIds = state.selectedLayerIds.filter { prev.hasOverlayOrGroupId(it) }.toSet(),
                activeEffectNodeId = validFx,
                isMaskEditing = false,
                canUndo = historyManager.canUndo(),
                canRedo = historyManager.canRedo(),
                isExportedClean = !prev.hasChanges()
            )
        }
        scheduleRender(immediate = true)
    }

    fun redo() {
        val cur = _uiState.value
        if (cur.activeTool != null && cur.activeTool != EditorToolType.LAYERS) {
            closeActiveToolPanel(commit = false)
        }
        val currentCommitted = _uiState.value.committedSnapshot
        val next = historyManager.redo(currentCommitted) ?: return
        panelBaselineSnapshot = next
        EditorSessionManager.updateActiveSnapshot(next, markDirty = true)
        _uiState.update { state ->
            val validSel = state.selectedOverlayLayerId?.takeIf { next.hasOverlayOrGroupId(it) }
            val validFx = state.activeEffectNodeId?.takeIf { id -> next.effectStack.any { it.id == id } }
                ?: next.effectStack.lastOrNull()?.id
            state.copy(
                committedSnapshot = next,
                workingSnapshot = next,
                selectedOverlayLayerId = validSel,
                selectedLayerIds = state.selectedLayerIds.filter { next.hasOverlayOrGroupId(it) }.toSet(),
                activeEffectNodeId = validFx,
                isMaskEditing = false,
                canUndo = historyManager.canUndo(),
                canRedo = historyManager.canRedo(),
                isExportedClean = false
            )
        }
        scheduleRender(immediate = true)
        scheduleAutoSaveDraft()
    }

    fun resetAllEdits() {
        val current = _uiState.value.committedSnapshot
        val clean = EditorSnapshot()
        if (current != clean) {
            historyManager.recordState(current, clean)
            EditorSessionManager.updateActiveSnapshot(clean, markDirty = false)
        }
        panelBaselineSnapshot = clean
        _uiState.update {
            it.copy(
                activeTool = null,
                isEyedropperActive = false,
                selectedOverlayLayerId = null,
                committedSnapshot = clean,
                workingSnapshot = clean,
                canUndo = historyManager.canUndo(),
                canRedo = historyManager.canRedo(),
                isExportedClean = true
            )
        }
        scheduleRender(immediate = true)
    }

    fun setComparingBefore(comparing: Boolean) {
        _uiState.update { it.copy(isComparingBefore = comparing) }
    }

    // --- Adjustments ---

    fun selectAdjustmentType(type: AdjustmentType) {
        _uiState.update { it.copy(selectedAdjustment = type) }
    }

    fun updateAdjustmentValue(value: Float) {
        val type = _uiState.value.selectedAdjustment
        _uiState.update { state ->
            val nextAdj = state.workingSnapshot.adjustments.withValue(type, value)
            state.copy(workingSnapshot = state.workingSnapshot.copy(adjustments = nextAdj))
        }
        scheduleRender(immediate = false)
    }

    fun resetCurrentAdjustment() {
        updateAdjustmentValue(_uiState.value.selectedAdjustment.defaultValue)
    }

    fun resetAllAdjustments() {
        _uiState.update { state ->
            state.copy(workingSnapshot = state.workingSnapshot.copy(adjustments = AdjustmentState()))
        }
        scheduleRender(immediate = true)
    }

    // --- Crop & Straighten ---

    fun selectCropAspectRatio(ratio: CropAspectRatio) {
        _uiState.update { state ->
            val nextTransform = state.workingSnapshot.transform.copy(aspectRatio = ratio)
            state.copy(workingSnapshot = state.workingSnapshot.copy(transform = nextTransform))
        }
    }

    fun updateCropRect(rect: NormalizedRect) {
        _uiState.update { state ->
            val nextTransform = state.workingSnapshot.transform.copy(cropRect = rect)
            state.copy(workingSnapshot = state.workingSnapshot.copy(transform = nextTransform))
        }
    }

    fun updateStraightenDegrees(degrees: Float) {
        _uiState.update { state ->
            val nextTransform = state.workingSnapshot.transform.copy(
                straightenDegrees = degrees.coerceIn(-45f, 45f)
            )
            state.copy(workingSnapshot = state.workingSnapshot.copy(transform = nextTransform))
        }
        scheduleRender(immediate = false)
    }

    fun resetCropAndStraighten() {
        _uiState.update { state ->
            val nextTransform = state.workingSnapshot.transform.copy(
                straightenDegrees = 0f,
                cropRect = NormalizedRect(),
                aspectRatio = CropAspectRatio.FREE
            )
            state.copy(workingSnapshot = state.workingSnapshot.copy(transform = nextTransform))
        }
        scheduleRender(immediate = true)
    }

    // --- Rotate & Flip ---

    fun rotateBy(deltaDegrees: Int) {
        _uiState.update { state ->
            val currentRot = state.workingSnapshot.transform.rotationDegrees
            val nextRot = ((currentRot + deltaDegrees) % 360 + 360) % 360
            val nextTransform = state.workingSnapshot.transform.copy(rotationDegrees = nextRot)
            state.copy(workingSnapshot = state.workingSnapshot.copy(transform = nextTransform))
        }
        scheduleRender(immediate = true)
    }

    fun toggleFlipHorizontal() {
        _uiState.update { state ->
            val nextTransform = state.workingSnapshot.transform.copy(
                flipHorizontal = !state.workingSnapshot.transform.flipHorizontal
            )
            state.copy(workingSnapshot = state.workingSnapshot.copy(transform = nextTransform))
        }
        scheduleRender(immediate = true)
    }

    fun toggleFlipVertical() {
        _uiState.update { state ->
            val nextTransform = state.workingSnapshot.transform.copy(
                flipVertical = !state.workingSnapshot.transform.flipVertical
            )
            state.copy(workingSnapshot = state.workingSnapshot.copy(transform = nextTransform))
        }
        scheduleRender(immediate = true)
    }

    fun resetOrientation() {
        _uiState.update { state ->
            val nextTransform = state.workingSnapshot.transform.copy(
                rotationDegrees = 0,
                flipHorizontal = false,
                flipVertical = false
            )
            state.copy(workingSnapshot = state.workingSnapshot.copy(transform = nextTransform))
        }
        scheduleRender(immediate = true)
    }

    // --- Filters ---

    fun selectFilterPreset(preset: FilterPreset) {
        _uiState.update { state ->
            val currentIntensity = if (preset == FilterPreset.ORIGINAL) 100f
            else if (state.workingSnapshot.filter.intensity <= 0f) 100f
            else state.workingSnapshot.filter.intensity

            val nextFilter = state.workingSnapshot.filter.copy(
                preset = preset,
                intensity = currentIntensity
            )
            state.copy(workingSnapshot = state.workingSnapshot.copy(filter = nextFilter))
        }
        scheduleRender(immediate = true)
    }

    fun updateFilterIntensity(intensity: Float) {
        _uiState.update { state ->
            val nextFilter = state.workingSnapshot.filter.copy(
                intensity = intensity.coerceIn(0f, 100f)
            )
            state.copy(workingSnapshot = state.workingSnapshot.copy(filter = nextFilter))
        }
        scheduleRender(immediate = false)
    }

    fun resetFilters() {
        _uiState.update { state ->
            state.copy(workingSnapshot = state.workingSnapshot.copy(filter = FilterState()))
        }
        scheduleRender(immediate = true)
    }

    // --- Effects Studio & Visual FX Engine (Non-Destructive Stack + Masks + Blend) ---

    fun selectEffectType(type: EffectType) {
        _uiState.update { it.copy(selectedEffect = type) }
    }

    fun updateEffectIntensity(value: Float) {
        val type = _uiState.value.selectedEffect
        _uiState.update { state ->
            val nextEffects = state.workingSnapshot.effects.withValue(type, value)
            state.copy(workingSnapshot = state.workingSnapshot.copy(effects = nextEffects))
        }
        scheduleRender(immediate = false)
    }

    fun resetAllEffects() {
        _uiState.update { state ->
            state.copy(
                activeEffectNodeId = null,
                isMaskEditing = false,
                workingSnapshot = state.workingSnapshot.copy(
                    effects = EffectsState(),
                    effectStack = emptyList()
                )
            )
        }
        scheduleRender(immediate = true)
    }

    fun setEffectBrowseCategory(category: VisualEffectCategory?) {
        _uiState.update { it.copy(effectBrowseCategory = category) }
    }

    fun selectEffectTargetLayer(layerId: String) {
        val snap = _uiState.value.workingSnapshot
        val validTarget = if (snap.hasOverlayOrGroupId(layerId) && layerId != EditorLayerItem.LAYER_BACKGROUND_ID) {
            layerId
        } else {
            EditorLayerItem.LAYER_MAIN_IMAGE_ID
        }
        _uiState.update { it.copy(fxTargetLayerId = validTarget) }
    }

    fun openEffectsForLayer(layerId: String) {
        val state = _uiState.value
        if (state.activeTool != null && state.activeTool != EditorToolType.EFFECTS) {
            closeActiveToolPanel(commit = true)
        }
        val currentCommitted = _uiState.value.committedSnapshot
        panelBaselineSnapshot = currentCommitted
        val target = if (currentCommitted.hasOverlayOrGroupId(layerId) && layerId != EditorLayerItem.LAYER_BACKGROUND_ID) {
            layerId
        } else {
            EditorLayerItem.LAYER_MAIN_IMAGE_ID
        }
        _uiState.update {
            it.copy(
                activeTool = EditorToolType.EFFECTS,
                effectBrowseCategory = null,
                fxTargetLayerId = target,
                activeEffectNodeId = currentCommitted.effectStack.lastOrNull { fx -> fx.targetLayerId == target }?.id,
                isMaskEditing = false,
                isEyedropperActive = false,
                workingSnapshot = currentCommitted
            )
        }
    }

    fun isEffectCompatibleWithTarget(type: VisualEffectType, targetLayerId: String): Boolean {
        if (type.supportsOverlayTargets) return true
        val snap = _uiState.value.workingSnapshot
        val isVectorOverlay = snap.findTextLayer(targetLayerId) != null ||
            snap.findShapeLayer(targetLayerId) != null ||
            targetLayerId.startsWith("text_") ||
            targetLayerId.startsWith("shape_")
        return !isVectorOverlay
    }

    fun addEffectNode(context: Context?, type: VisualEffectType): Boolean {
        val state = _uiState.value
        val targetId = state.fxTargetLayerId
        if (!isEffectCompatibleWithTarget(type, targetId)) {
            return false
        }
        if (context != null) {
            EffectHistoryManager.recordRecent(context, type)
        }
        val node = AppliedEffectNode(
            type = type,
            targetLayerId = targetId
        )
        _uiState.update { st ->
            st.copy(
                activeEffectNodeId = node.id,
                isMaskEditing = false,
                studioRefreshTick = st.studioRefreshTick + 1,
                workingSnapshot = st.workingSnapshot.copy(
                    effectStack = st.workingSnapshot.effectStack + node
                )
            )
        }
        if (targetId == EditorLayerItem.LAYER_MAIN_IMAGE_ID) {
            scheduleRender(immediate = true)
        }
        return true
    }

    fun selectActiveEffectNode(nodeId: String) {
        _uiState.update { st ->
            val node = st.workingSnapshot.effectStack.firstOrNull { it.id == nodeId } ?: return@update st
            st.copy(
                activeEffectNodeId = node.id,
                fxTargetLayerId = node.targetLayerId
            )
        }
    }

    fun toggleEffectNodeEnabled(nodeId: String) {
        var targetIsMain = false
        _uiState.update { st ->
            val nextStack = st.workingSnapshot.effectStack.map { node ->
                if (node.id == nodeId) {
                    targetIsMain = node.targetLayerId == EditorLayerItem.LAYER_MAIN_IMAGE_ID
                    node.copy(enabled = !node.enabled)
                } else node
            }
            st.copy(workingSnapshot = st.workingSnapshot.copy(effectStack = nextStack))
        }
        if (targetIsMain) scheduleRender(immediate = true)
    }

    fun duplicateEffectNode(nodeId: String) {
        val src = _uiState.value.workingSnapshot.effectStack.firstOrNull { it.id == nodeId } ?: return
        val copy = src.copy(id = "fx_${UUID.randomUUID()}")
        _uiState.update { st ->
            val list = st.workingSnapshot.effectStack.toMutableList()
            val idx = list.indexOfFirst { it.id == nodeId }
            if (idx >= 0) list.add(idx + 1, copy) else list.add(copy)
            st.copy(
                activeEffectNodeId = copy.id,
                workingSnapshot = st.workingSnapshot.copy(effectStack = list)
            )
        }
        if (src.targetLayerId == EditorLayerItem.LAYER_MAIN_IMAGE_ID) {
            scheduleRender(immediate = true)
        }
    }

    fun removeEffectNode(nodeId: String) {
        val target = _uiState.value.workingSnapshot.effectStack.firstOrNull { it.id == nodeId } ?: return
        _uiState.update { st ->
            val nextStack = st.workingSnapshot.effectStack.filterNot { it.id == nodeId }
            val nextActive = if (st.activeEffectNodeId == nodeId) nextStack.lastOrNull()?.id else st.activeEffectNodeId
            st.copy(
                activeEffectNodeId = nextActive,
                isMaskEditing = if (nextActive == null) false else st.isMaskEditing,
                workingSnapshot = st.workingSnapshot.copy(effectStack = nextStack)
            )
        }
        if (target.targetLayerId == EditorLayerItem.LAYER_MAIN_IMAGE_ID) {
            scheduleRender(immediate = true)
        }
    }

    fun moveEffectOrder(nodeId: String, moveUp: Boolean) {
        var targetIsMain = false
        _uiState.update { st ->
            val list = st.workingSnapshot.effectStack.toMutableList()
            val idx = list.indexOfFirst { it.id == nodeId }
            if (idx < 0) return@update st
            // Applied list renders top-to-bottom as reverse order (or forward order). Support swapping neighbor:
            val targetIdx = if (moveUp) idx - 1 else idx + 1
            if (targetIdx !in list.indices) return@update st
            targetIsMain = list[idx].targetLayerId == EditorLayerItem.LAYER_MAIN_IMAGE_ID ||
                list[targetIdx].targetLayerId == EditorLayerItem.LAYER_MAIN_IMAGE_ID
            val item = list.removeAt(idx)
            list.add(targetIdx, item)
            st.copy(workingSnapshot = st.workingSnapshot.copy(effectStack = list))
        }
        if (targetIsMain) scheduleRender(immediate = true)
    }

    fun resetActiveEffectNode() {
        val active = _uiState.value.activeEffectNode() ?: return
        _uiState.update { st ->
            val nextStack = st.workingSnapshot.effectStack.map { node ->
                if (node.id == active.id) node.withReset() else node
            }
            st.copy(workingSnapshot = st.workingSnapshot.copy(effectStack = nextStack))
        }
        if (active.targetLayerId == EditorLayerItem.LAYER_MAIN_IMAGE_ID) {
            scheduleRender(immediate = true)
        }
    }

    fun updateActiveEffectParams(immediate: Boolean = false, transform: (EffectParams) -> EffectParams) {
        val active = _uiState.value.activeEffectNode() ?: return
        _uiState.update { st ->
            val nextStack = st.workingSnapshot.effectStack.map { node ->
                if (node.id == active.id) node.copy(params = transform(node.params)) else node
            }
            st.copy(workingSnapshot = st.workingSnapshot.copy(effectStack = nextStack))
        }
        if (active.targetLayerId == EditorLayerItem.LAYER_MAIN_IMAGE_ID) {
            scheduleRender(immediate = immediate)
        }
    }

    fun updateActiveEffectBlendMode(blendMode: LayerBlendMode) {
        val active = _uiState.value.activeEffectNode() ?: return
        _uiState.update { st ->
            val nextStack = st.workingSnapshot.effectStack.map { node ->
                if (node.id == active.id) node.copy(blendMode = blendMode) else node
            }
            st.copy(workingSnapshot = st.workingSnapshot.copy(effectStack = nextStack))
        }
        if (active.targetLayerId == EditorLayerItem.LAYER_MAIN_IMAGE_ID) {
            scheduleRender(immediate = true)
        }
    }

    fun setMaskEditingMode(enabled: Boolean) {
        _uiState.update { st ->
            val canEdit = enabled && st.activeEffectNode() != null
            st.copy(isMaskEditing = canEdit)
        }
    }

    fun setMaskToolMode(mode: MaskToolMode) {
        _uiState.update { it.copy(maskToolMode = mode) }
    }

    fun setMaskBrushConfig(sizeRatio: Float? = null, hardness: Float? = null, flow: Float? = null) {
        _uiState.update { st ->
            st.copy(
                maskBrushSize = sizeRatio?.coerceIn(0.02f, 0.25f) ?: st.maskBrushSize,
                maskHardness = hardness?.coerceIn(0.05f, 1f) ?: st.maskHardness,
                maskFlow = flow?.coerceIn(0.1f, 1f) ?: st.maskFlow
            )
        }
    }

    fun updateActiveEffectMask(immediate: Boolean = true, transform: (EffectMaskConfig) -> EffectMaskConfig) {
        val active = _uiState.value.activeEffectNode() ?: return
        _uiState.update { st ->
            val nextStack = st.workingSnapshot.effectStack.map { node ->
                if (node.id == active.id) node.copy(mask = transform(node.mask)) else node
            }
            st.copy(workingSnapshot = st.workingSnapshot.copy(effectStack = nextStack))
        }
        if (active.targetLayerId == EditorLayerItem.LAYER_MAIN_IMAGE_ID) {
            scheduleRender(immediate = immediate)
        }
    }

    fun addMaskStrokeToActiveEffect(stroke: MaskStroke) {
        updateActiveEffectMask(immediate = true) { m ->
            m.copy(strokes = m.strokes + stroke)
        }
    }

    fun setMaskGradientOnActiveEffect(
        mode: MaskGradientMode,
        startX: Float,
        startY: Float,
        endX: Float,
        endY: Float,
        immediate: Boolean = false
    ) {
        updateActiveEffectMask(immediate = immediate) { m ->
            m.copy(
                gradientMode = mode,
                gradStartX = startX.coerceIn(0f, 1f),
                gradStartY = startY.coerceIn(0f, 1f),
                gradEndX = endX.coerceIn(0f, 1f),
                gradEndY = endY.coerceIn(0f, 1f)
            )
        }
    }

    fun toggleMaskInvertOnActiveEffect() {
        updateActiveEffectMask(immediate = true) { m -> m.copy(inverted = !m.inverted) }
    }

    fun clearMaskOnActiveEffect() {
        updateActiveEffectMask(immediate = true) { EffectMaskConfig() }
    }

    fun toggleEffectFavorite(context: Context, type: VisualEffectType) {
        EffectHistoryManager.toggleFavorite(context, type)
        bumpStudioRefresh()
    }

    // --- Text Overlays & Typography Studio ---

    private fun buildIndependentTextLayer(snapshot: EditorSnapshot, text: String): TextOverlayLayer {
        val offsetIndex = snapshot.textLayers.size % 5
        return TextOverlayLayer(
            id = "text_${UUID.randomUUID()}",
            text = text,
            x = (0.5f + (offsetIndex - 2) * 0.035f).coerceIn(0.2f, 0.8f),
            y = (0.42f + offsetIndex * 0.065f).coerceIn(0.2f, 0.8f)
        )
    }

    fun addTextLayer(text: String) {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return
        val pendingAutoId = autoCreatedTextLayerId
        if (pendingAutoId != null && _uiState.value.workingSnapshot.findTextLayer(pendingAutoId) != null) {
            autoCreatedTextLayerId = null
            _uiState.update { state ->
                val nextTexts = state.workingSnapshot.textLayers.map {
                    if (it.id == pendingAutoId) it.copy(text = trimmed) else it
                }
                val bounded = ObjectTransformManager.enforceCanvasBoundary(
                    state.workingSnapshot.copy(textLayers = nextTexts),
                    pendingAutoId,
                    effectiveDocWidth(state),
                    effectiveDocHeight(state)
                )
                state.copy(
                    selectedOverlayLayerId = pendingAutoId,
                    workingSnapshot = bounded
                )
            }
            return
        }
        createNewTextLayer(trimmed)
    }

    fun createNewTextLayer(text: String = appContextRef?.getString(R.string.text_default_sample) ?: "New Text"): TextOverlayLayer? {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return null
        autoCreatedTextLayerId = null
        var createdLayer: TextOverlayLayer? = null
        _uiState.update { state ->
            val newLayer = buildIndependentTextLayer(state.workingSnapshot, trimmed)
            createdLayer = newLayer
            val nextTexts = state.workingSnapshot.textLayers + newLayer
            val nextOrder = state.workingSnapshot.effectiveOverlayOrder() + newLayer.id
            val nextSnap = ObjectTransformManager.enforceCanvasBoundary(
                state.workingSnapshot.copy(
                    textLayers = nextTexts,
                    overlayOrder = nextOrder
                ),
                newLayer.id,
                effectiveDocWidth(state),
                effectiveDocHeight(state)
            )
            state.copy(
                selectedOverlayLayerId = newLayer.id,
                workingSnapshot = nextSnap,
                studioRefreshTick = state.studioRefreshTick + 1
            )
        }
        return createdLayer
    }

    fun duplicateSelectedText() {
        val src = _uiState.value.selectedTextLayer() ?: return
        autoCreatedTextLayerId = null
        val copyLayer = src.copy(
            id = "text_${UUID.randomUUID()}",
            x = src.x + 0.05f,
            y = src.y + 0.05f,
            isLocked = false,
            lockMode = LayerLockMode.NONE,
            parentGroupId = null
        )
        _uiState.update { state ->
            val nextTexts = state.workingSnapshot.textLayers + copyLayer
            val nextOrder = state.workingSnapshot.effectiveOverlayOrder() + copyLayer.id
            val nextSnap = ObjectTransformManager.enforceCanvasBoundary(
                state.workingSnapshot.copy(
                    textLayers = nextTexts,
                    overlayOrder = nextOrder
                ),
                copyLayer.id,
                effectiveDocWidth(state),
                effectiveDocHeight(state)
            )
            state.copy(
                selectedOverlayLayerId = copyLayer.id,
                workingSnapshot = nextSnap
            )
        }
    }

    fun updateSelectedTextContent(newText: String) {
        val trimmed = newText.trim()
        if (trimmed.isEmpty()) return
        updateSelectedText { it.copy(text = trimmed) }
    }

    fun updateSelectedTextFont(context: Context, fontId: String) {
        FontManager.recordRecent(context, fontId)
        updateSelectedText { it.copy(fontId = fontId) }
        bumpStudioRefresh()
    }

    fun importCustomFontUri(context: Context, uri: Uri, onComplete: ((FontDescriptor?) -> Unit)? = null) {
        FontManager.ensureLoaded(context)
        val result = FontManager.importCustomFont(context, uri)
        val descriptor = result.getOrNull()
        if (descriptor != null && _uiState.value.selectedTextLayer() != null) {
            updateSelectedTextFont(context, descriptor.id)
        } else {
            bumpStudioRefresh()
        }
        onComplete?.invoke(descriptor)
    }

    fun setFontFilterTab(tab: FontFilterTab) {
        _uiState.update { it.copy(activeFontTab = tab) }
    }

    fun setFontSearchQuery(query: String) {
        _uiState.update { it.copy(fontSearchQuery = query) }
    }

    fun toggleFontFavorite(context: Context, fontId: String) {
        FontManager.toggleFavorite(context, fontId)
        bumpStudioRefresh()
    }

    fun updateSelectedTextColor(context: Context?, colorInt: Int, recordRecent: Boolean = true) {
        if (recordRecent) ColorStudioManager.recordRecentColor(context, colorInt)
        updateSelectedText {
            it.copy(
                colorInt = colorInt,
                gradient = it.gradient.copy(enabled = false)
            )
        }
        if (recordRecent) bumpStudioRefresh()
    }

    fun updateSelectedTextGradient(gradient: TextGradientConfig) {
        updateSelectedText { it.copy(gradient = gradient) }
    }

    fun updateSelectedTextSize(sizeSp: Float) =
        updateSelectedText { it.copy(fontSizeSp = sizeSp.coerceIn(12f, 96f)) }

    fun toggleSelectedTextBold() = updateSelectedText { it.copy(isBold = !it.isBold) }
    fun toggleSelectedTextItalic() = updateSelectedText { it.copy(isItalic = !it.isItalic) }
    fun toggleSelectedTextUnderline() = updateSelectedText { it.copy(isUnderline = !it.isUnderline) }
    fun updateSelectedTextAlignment(align: TextAlignOption) = updateSelectedText { it.copy(alignment = align) }

    fun updateSelectedTextVerticalAlign(align: TextVerticalAlign) =
        updateSelectedText { it.copy(verticalAlignment = align) }

    fun updateSelectedTextPadding(paddingDp: Float) =
        updateSelectedText { it.copy(paddingDp = paddingDp.coerceIn(0f, 48f)) }

    fun updateSelectedTextBoxWidth(widthRatio: Float) =
        updateSelectedText { it.copy(boxWidthRatio = widthRatio.coerceIn(0f, 2.5f)) }

    fun updateSelectedTextBoxHeight(heightRatio: Float) =
        updateSelectedText { it.copy(boxHeightRatio = heightRatio.coerceIn(0f, 2.5f)) }

    fun updateSelectedTextTransformMode(mode: TextTransformMode) {
        updateSelectedText { layer ->
            val mappedCurve = when (mode) {
                TextTransformMode.ARC_UP, TextTransformMode.CURVED -> com.example.model.TextCurveMode.ARC_UP
                TextTransformMode.ARC_DOWN -> com.example.model.TextCurveMode.ARC_DOWN
                TextTransformMode.CIRCULAR -> com.example.model.TextCurveMode.CIRCLE
                TextTransformMode.WAVE -> com.example.model.TextCurveMode.WAVE
                else -> com.example.model.TextCurveMode.NONE
            }
            layer.copy(
                transformMode = mode,
                curve = layer.curve.copy(mode = mappedCurve)
            )
        }
    }

    fun updateSelectedTextPerspective(perspX: Float, perspY: Float) =
        updateSelectedText {
            it.copy(
                perspectiveX = perspX.coerceIn(-45f, 45f),
                perspectiveY = perspY.coerceIn(-45f, 45f)
            )
        }

    fun updateSelectedTextCustomPath(points: List<TextPathPoint>) =
        updateSelectedText {
            it.copy(
                transformMode = TextTransformMode.PATH,
                customPathPoints = points
            )
        }

    fun updateSelectedTextScaleXY(scaleX: Float, scaleY: Float) =
        updateSelectedText {
            it.copy(
                aspectLocked = false,
                curve = it.curve.copy(
                    scaleX = scaleX.coerceIn(0.35f, 3.0f),
                    scaleY = scaleY.coerceIn(0.35f, 3.0f)
                )
            )
        }

    fun addSelectedTextExtraStroke(stroke: TextStrokeLayer) =
        updateSelectedText {
            it.copy(outline = it.outline.copy(extraStrokes = it.outline.extraStrokes + stroke))
        }

    fun removeSelectedTextExtraStroke(index: Int) =
        updateSelectedText {
            val list = it.outline.extraStrokes.toMutableList()
            if (index in list.indices) list.removeAt(index)
            it.copy(outline = it.outline.copy(extraStrokes = list))
        }

    fun clearSelectedTextExtraStrokes() =
        updateSelectedText { it.copy(outline = it.outline.copy(extraStrokes = emptyList())) }

    fun updateSelectedTextLetterSpacing(spacing: Float) =
        updateSelectedText { it.copy(letterSpacing = spacing.coerceIn(-0.15f, 0.8f)) }

    fun updateSelectedTextLineSpacing(mult: Float) =
        updateSelectedText { it.copy(lineSpacingMult = mult.coerceIn(0.75f, 2.2f)) }

    fun updateSelectedTextOpacity(opacity: Float) =
        updateSelectedText { it.copy(opacity = opacity.coerceIn(0.05f, 1f)) }

    fun updateSelectedTextScale(scale: Float) =
        updateSelectedText { it.copy(scale = scale.coerceIn(0.4f, 2.5f)) }

    fun updateSelectedTextRotation(degrees: Float) =
        updateSelectedText { it.copy(rotationDegrees = ObjectTransformManager.wrapDegrees(degrees)) }

    fun nudgeSelectedText(dx: Float, dy: Float) {
        val targetId = _uiState.value.selectedOverlayLayerId ?: return
        autoCreatedTextLayerId = null
        _uiState.update { state ->
            val cw = effectiveDocWidth(state)
            val ch = effectiveDocHeight(state)
            val cur = state.workingSnapshot.findTextLayer(targetId) ?: return@update state
            state.copy(workingSnapshot = ObjectTransformManager.moveObject(state.workingSnapshot, targetId, cur.x + dx, cur.y + dy, cw, ch))
        }
    }

    fun centerSelectedText() = updateSelectedText { it.copy(x = 0.5f, y = 0.5f) }

    fun updateSelectedTextBackground(transform: (TextBackgroundStyle) -> TextBackgroundStyle) =
        updateSelectedText { it.copy(background = transform(it.background)) }

    fun updateSelectedTextShadow(transform: (TextShadowStyle) -> TextShadowStyle) =
        updateSelectedText { it.copy(shadow = transform(it.shadow)) }

    fun updateSelectedText3D(transform: (Text3DStyle) -> Text3DStyle) =
        updateSelectedText { it.copy(extrusion3d = transform(it.extrusion3d)) }

    fun updateSelectedTextEmboss(transform: (TextEmbossStyle) -> TextEmbossStyle) =
        updateSelectedText { it.copy(emboss = transform(it.emboss)) }

    fun updateSelectedTextOutline(transform: (TextOutlineStyle) -> TextOutlineStyle) =
        updateSelectedText { it.copy(outline = transform(it.outline)) }

    fun updateSelectedTextGlow(transform: (TextGlowStyle) -> TextGlowStyle) =
        updateSelectedText { it.copy(glow = transform(it.glow)) }

    fun updateSelectedTextCurve(transform: (TextCurveStyle) -> TextCurveStyle) =
        updateSelectedText { layer ->
            val nextCurve = transform(layer.curve)
            val syncedTransform = when (nextCurve.mode) {
                com.example.model.TextCurveMode.ARC_UP -> TextTransformMode.ARC_UP
                com.example.model.TextCurveMode.ARC_DOWN -> TextTransformMode.ARC_DOWN
                com.example.model.TextCurveMode.CIRCLE -> TextTransformMode.CIRCULAR
                com.example.model.TextCurveMode.WAVE -> TextTransformMode.WAVE
                com.example.model.TextCurveMode.NONE -> if (layer.transformMode in listOf(
                        TextTransformMode.ARC_UP,
                        TextTransformMode.ARC_DOWN,
                        TextTransformMode.CIRCULAR,
                        TextTransformMode.WAVE,
                        TextTransformMode.CURVED
                    )
                ) TextTransformMode.NORMAL else layer.transformMode
            }
            layer.copy(curve = nextCurve, transformMode = syncedTransform)
        }

    fun deleteSelectedText() {
        val targetId = _uiState.value.selectedOverlayLayerId ?: return
        autoCreatedTextLayerId = null
        _uiState.update { state ->
            val nextTexts = state.workingSnapshot.textLayers.filterNot { it.id == targetId }
            val nextOrder = state.workingSnapshot.overlayOrder.filterNot { it == targetId }
            state.copy(
                selectedOverlayLayerId = nextTexts.lastOrNull()?.id,
                workingSnapshot = state.workingSnapshot.copy(
                    textLayers = nextTexts,
                    overlayOrder = nextOrder
                )
            )
        }
    }

    private inline fun updateSelectedText(transform: (TextOverlayLayer) -> TextOverlayLayer) {
        val targetId = _uiState.value.selectedOverlayLayerId ?: return
        autoCreatedTextLayerId = null
        _uiState.update { state ->
            if (state.workingSnapshot.getOverlayLockMode(targetId).blocksEdit()) return@update state
            val nextTexts = state.workingSnapshot.textLayers.map {
                if (it.id == targetId) transform(it) else it
            }
            val bounded = ObjectTransformManager.enforceCanvasBoundary(
                state.workingSnapshot.copy(textLayers = nextTexts),
                targetId,
                effectiveDocWidth(state),
                effectiveDocHeight(state)
            )
            state.copy(workingSnapshot = bounded)
        }
    }

    // --- Shape & Vector Studio ---

    fun addShapeLayer(type: ShapeType) {
        val offsetIndex = _uiState.value.workingSnapshot.shapeLayers.size % 4
        val newLayer = ShapeOverlayLayer(
            id = "shape_${UUID.randomUUID()}",
            type = type,
            polygonSides = when (type) {
                ShapeType.HEXAGON -> 6
                ShapeType.OCTAGON -> 8
                else -> 5
            },
            x = (0.5f + (offsetIndex - 1) * 0.04f).coerceIn(0.15f, 0.85f),
            y = (0.5f + (offsetIndex - 1) * 0.04f).coerceIn(0.15f, 0.85f)
        )
        _uiState.update { state ->
            val nextShapes = state.workingSnapshot.shapeLayers + newLayer
            val nextOrder = state.workingSnapshot.effectiveOverlayOrder() + newLayer.id
            val nextSnap = ObjectTransformManager.enforceCanvasBoundary(
                state.workingSnapshot.copy(
                    shapeLayers = nextShapes,
                    overlayOrder = nextOrder
                ),
                newLayer.id,
                effectiveDocWidth(state),
                effectiveDocHeight(state)
            )
            state.copy(
                selectedOverlayLayerId = newLayer.id,
                vectorToolMode = VectorToolMode.NONE,
                selectedVectorPointIndex = null,
                workingSnapshot = nextSnap
            )
        }
    }

    fun duplicateSelectedShape() {
        val src = _uiState.value.selectedShapeLayer() ?: return
        val copyLayer = src.copy(
            id = "shape_${UUID.randomUUID()}",
            x = src.x + 0.05f,
            y = src.y + 0.05f,
            isLocked = false,
            lockMode = LayerLockMode.NONE,
            parentGroupId = null
        )
        _uiState.update { state ->
            val nextShapes = state.workingSnapshot.shapeLayers + copyLayer
            val nextOrder = state.workingSnapshot.effectiveOverlayOrder() + copyLayer.id
            val nextSnap = ObjectTransformManager.enforceCanvasBoundary(
                state.workingSnapshot.copy(
                    shapeLayers = nextShapes,
                    overlayOrder = nextOrder
                ),
                copyLayer.id,
                effectiveDocWidth(state),
                effectiveDocHeight(state)
            )
            state.copy(
                selectedOverlayLayerId = copyLayer.id,
                workingSnapshot = nextSnap
            )
        }
    }

    fun updateSelectedShape(transform: (ShapeOverlayLayer) -> ShapeOverlayLayer) {
        val targetId = _uiState.value.selectedOverlayLayerId ?: return
        _uiState.update { state ->
            if (state.workingSnapshot.getOverlayLockMode(targetId).blocksEdit()) return@update state
            val nextShapes = state.workingSnapshot.shapeLayers.map {
                if (it.id == targetId) transform(it) else it
            }
            val bounded = ObjectTransformManager.enforceCanvasBoundary(
                state.workingSnapshot.copy(shapeLayers = nextShapes),
                targetId,
                effectiveDocWidth(state),
                effectiveDocHeight(state)
            )
            state.copy(workingSnapshot = bounded)
        }
    }

    fun setVectorToolMode(mode: VectorToolMode) {
        _uiState.update { state ->
            if (mode == VectorToolMode.NODE_EDIT) {
                val sel = state.selectedShapeLayer()
                if (sel != null && (!sel.useCustomVectorPath || sel.vectorPath == null)) {
                    val vec = VectorPathEngine.toNormalizedVectorPath(sel)
                    val nextShapes = state.workingSnapshot.shapeLayers.map {
                        if (it.id == sel.id) it.copy(vectorPath = vec, useCustomVectorPath = true) else it
                    }
                    return@update state.copy(
                        vectorToolMode = mode,
                        selectedVectorSubpathIndex = 0,
                        selectedVectorPointIndex = null,
                        workingSnapshot = state.workingSnapshot.copy(shapeLayers = nextShapes)
                    )
                }
            }
            state.copy(
                vectorToolMode = mode,
                selectedVectorPointIndex = null
            )
        }
    }

    fun startOrAppendVectorPenPoint(docNormX: Float, docNormY: Float, isBezier: Boolean) {
        val cw = effectiveDocWidth(_uiState.value).toFloat()
        val ch = effectiveDocHeight(_uiState.value).toFloat()
        val shortSide = min(cw, ch).coerceAtLeast(1f)
        val sel = _uiState.value.selectedShapeLayer()

        if (sel == null || !sel.useCustomVectorPath || sel.svgSourceTag != "pen_live") {
            val boxW = 0.56f
            val boxH = 0.56f
            val localX = ((docNormX - 0.5f) * cw / (boxW * shortSide) + 0.5f).coerceIn(-0.4f, 1.4f)
            val localY = ((docNormY - 0.5f) * ch / (boxH * shortSide) + 0.5f).coerceIn(-0.4f, 1.4f)
            val vec = VectorPathEngine.appendPenPoint(null, localX, localY, smooth = isBezier)
            val newLayer = ShapeOverlayLayer(
                id = "shape_${UUID.randomUUID()}",
                customName = if (isBezier) "Bezier Path" else "Pen Path",
                type = ShapeType.RECTANGLE,
                x = 0.5f,
                y = 0.5f,
                widthRatio = boxW,
                heightRatio = boxH,
                fillOpacity = 0f,
                strokeWidth = 5f,
                strokeColor = 0xFF38BDF8.toInt(),
                vectorPath = vec,
                useCustomVectorPath = true,
                svgSourceTag = "pen_live"
            )
            _uiState.update { state ->
                state.copy(
                    selectedOverlayLayerId = newLayer.id,
                    workingSnapshot = state.workingSnapshot.copy(
                        shapeLayers = state.workingSnapshot.shapeLayers + newLayer,
                        overlayOrder = state.workingSnapshot.effectiveOverlayOrder() + newLayer.id
                    )
                )
            }
            return
        }

        val localX = ((docNormX - sel.x) * cw / (sel.widthRatio * shortSide).coerceAtLeast(1f) + 0.5f).coerceIn(-0.4f, 1.4f)
        val localY = ((docNormY - sel.y) * ch / (sel.heightRatio * shortSide).coerceAtLeast(1f) + 0.5f).coerceIn(-0.4f, 1.4f)
        val nextVec = VectorPathEngine.appendPenPoint(sel.vectorPath, localX, localY, smooth = isBezier)
        updateSelectedShape {
            it.copy(
                vectorPath = nextVec,
                useCustomVectorPath = true,
                fillOpacity = if (nextVec.subpaths.firstOrNull()?.closed == true) it.fillOpacity else 0f
            )
        }
    }

    fun addVectorFreehandStroke(docNormPoints: List<Pair<Float, Float>>) {
        if (docNormPoints.size < 2) return
        val cw = effectiveDocWidth(_uiState.value).toFloat()
        val ch = effectiveDocHeight(_uiState.value).toFloat()
        val shortSide = min(cw, ch).coerceAtLeast(1f)

        var minX = Float.POSITIVE_INFINITY
        var minY = Float.POSITIVE_INFINITY
        var maxX = Float.NEGATIVE_INFINITY
        var maxY = Float.NEGATIVE_INFINITY
        docNormPoints.forEach { (px, py) ->
            minX = minOf(minX, px)
            minY = minOf(minY, py)
            maxX = maxOf(maxX, px)
            maxY = maxOf(maxY, py)
        }
        val spanW = (maxX - minX).coerceAtLeast(0.06f)
        val spanH = (maxY - minY).coerceAtLeast(0.06f)
        val cx = (minX + maxX) * 0.5f
        val cy = (minY + maxY) * 0.5f
        val localPts = docNormPoints.map { (px, py) ->
            ((px - minX) / spanW).coerceIn(0f, 1f) to ((py - minY) / spanH).coerceIn(0f, 1f)
        }
        val vec = VectorPathEngine.appendFreehandPoints(localPts, simplifyTolerance = 0.014f, closed = false)
        val newLayer = ShapeOverlayLayer(
            id = "shape_${UUID.randomUUID()}",
            customName = "Freehand Vector",
            type = ShapeType.LINE_CURVED,
            x = cx.coerceIn(0.05f, 0.95f),
            y = cy.coerceIn(0.05f, 0.95f),
            widthRatio = ((spanW * cw) / shortSide).coerceIn(0.08f, 1.8f),
            heightRatio = ((spanH * ch) / shortSide).coerceIn(0.08f, 1.8f),
            fillOpacity = 0f,
            strokeColor = 0xFF38BDF8.toInt(),
            strokeWidth = 6f,
            vectorPath = vec,
            useCustomVectorPath = true,
            svgSourceTag = "freehand"
        )
        _uiState.update { state ->
            state.copy(
                selectedOverlayLayerId = newLayer.id,
                workingSnapshot = state.workingSnapshot.copy(
                    shapeLayers = state.workingSnapshot.shapeLayers + newLayer,
                    overlayOrder = state.workingSnapshot.effectiveOverlayOrder() + newLayer.id
                )
            )
        }
    }

    fun selectVectorNode(subpathIdx: Int, pointIdx: Int) {
        _uiState.update {
            it.copy(selectedVectorSubpathIndex = subpathIdx, selectedVectorPointIndex = pointIdx)
        }
    }

    fun moveVectorNode(subpathIdx: Int, pointIdx: Int, shapeNormX: Float, shapeNormY: Float) {
        updateSelectedShape { shape ->
            val vec = VectorPathEngine.toNormalizedVectorPath(shape)
            shape.copy(
                vectorPath = VectorPathEngine.moveVectorPoint(vec, subpathIdx, pointIdx, shapeNormX, shapeNormY),
                useCustomVectorPath = true
            )
        }
    }

    fun moveVectorHandle(
        subpathIdx: Int,
        pointIdx: Int,
        isOutHandle: Boolean,
        shapeNormX: Float,
        shapeNormY: Float
    ) {
        updateSelectedShape { shape ->
            val vec = VectorPathEngine.toNormalizedVectorPath(shape)
            shape.copy(
                vectorPath = VectorPathEngine.moveVectorHandle(vec, subpathIdx, pointIdx, isOutHandle, shapeNormX, shapeNormY),
                useCustomVectorPath = true
            )
        }
    }

    fun toggleVectorNodeMode(subpathIdx: Int = _uiState.value.selectedVectorSubpathIndex, pointIdx: Int? = _uiState.value.selectedVectorPointIndex) {
        val idx = pointIdx ?: return
        updateSelectedShape { shape ->
            val vec = VectorPathEngine.toNormalizedVectorPath(shape)
            shape.copy(
                vectorPath = VectorPathEngine.togglePointMode(vec, subpathIdx, idx),
                useCustomVectorPath = true
            )
        }
    }

    fun deleteSelectedVectorNode() {
        val idx = _uiState.value.selectedVectorPointIndex ?: return
        val subIdx = _uiState.value.selectedVectorSubpathIndex
        updateSelectedShape { shape ->
            val vec = VectorPathEngine.toNormalizedVectorPath(shape)
            shape.copy(
                vectorPath = VectorPathEngine.deleteVectorPoint(vec, subIdx, idx),
                useCustomVectorPath = true
            )
        }
        _uiState.update { it.copy(selectedVectorPointIndex = null) }
    }

    fun toggleSelectedVectorClosed() {
        val subIdx = _uiState.value.selectedVectorSubpathIndex
        updateSelectedShape { shape ->
            val vec = VectorPathEngine.toNormalizedVectorPath(shape)
            val toggled = VectorPathEngine.toggleSubpathClosed(vec, subIdx)
            val nowClosed = toggled.subpaths.getOrNull(subIdx)?.closed == true
            shape.copy(
                vectorPath = toggled,
                useCustomVectorPath = true,
                fillOpacity = if (nowClosed && shape.fillOpacity <= 0.01f) 1f else shape.fillOpacity
            )
        }
    }

    fun resetSelectedShapeCustomPath() {
        updateSelectedShape {
            it.copy(useCustomVectorPath = false, vectorPath = null, svgSourceTag = null)
        }
        _uiState.update { it.copy(selectedVectorPointIndex = null) }
    }

    fun applyBooleanOperation(op: ShapeBooleanOp): Boolean {
        val state = _uiState.value
        val shapes = state.workingSnapshot.shapeLayers
        val selectedId = state.selectedOverlayLayerId ?: shapes.lastOrNull()?.id ?: return false
        val primary = shapes.firstOrNull { it.id == selectedId } ?: return false
        val multiOther = state.selectedLayerIds
            .mapNotNull { id -> shapes.firstOrNull { it.id == id && it.id != primary.id } }
            .firstOrNull()
        val secondary = multiOther ?: shapes.lastOrNull { it.id != primary.id }

        if (op != ShapeBooleanOp.SPLIT && secondary == null) return false

        val cw = effectiveDocWidth(state)
        val ch = effectiveDocHeight(state)
        val produced = VectorPathEngine.applyBooleanOp(primary, secondary, op, cw, ch)
        if (produced.isEmpty()) return false

        val consumedIds = if (op == ShapeBooleanOp.SPLIT) {
            if (secondary != null && VectorPathEngine.toNormalizedVectorPath(primary).subpaths.size <= 1) {
                setOf(primary.id, secondary.id)
            } else {
                setOf(primary.id)
            }
        } else {
            setOfNotNull(primary.id, secondary?.id)
        }

        _uiState.update { st ->
            val remainingShapes = st.workingSnapshot.shapeLayers.filterNot { it.id in consumedIds }
            val nextShapes = remainingShapes + produced
            val nextOrder = st.workingSnapshot.effectiveOverlayOrder()
                .filterNot { it in consumedIds } + produced.map { it.id }
            st.copy(
                selectedOverlayLayerId = produced.last().id,
                selectedLayerIds = emptySet(),
                workingSnapshot = st.workingSnapshot.copy(
                    shapeLayers = nextShapes,
                    overlayOrder = nextOrder
                ),
                studioRefreshTick = st.studioRefreshTick + 1
            )
        }
        return true
    }

    fun importSvgVectorShapes(svgContent: String): Result<Int> {
        val res = SvgVectorCodec.importSvg(svgContent)
        res.onSuccess { imported ->
            _uiState.update { state ->
                val cw = effectiveDocWidth(state)
                val ch = effectiveDocHeight(state)
                var snap = state.workingSnapshot.copy(
                    shapeLayers = state.workingSnapshot.shapeLayers + imported,
                    overlayOrder = state.workingSnapshot.effectiveOverlayOrder() + imported.map { it.id }
                )
                imported.forEach { layer ->
                    snap = ObjectTransformManager.enforceCanvasBoundary(snap, layer.id, cw, ch)
                }
                state.copy(
                    selectedOverlayLayerId = imported.lastOrNull()?.id ?: state.selectedOverlayLayerId,
                    workingSnapshot = snap,
                    studioRefreshTick = state.studioRefreshTick + 1
                )
            }
        }
        return res.map { it.size }
    }

    fun exportSvgVectorDocument(): String {
        val state = _uiState.value
        val cw = effectiveDocWidth(state)
        val ch = effectiveDocHeight(state)
        return SvgVectorCodec.exportSvg(state.workingSnapshot.shapeLayers, cw, ch)
    }

    fun groupActiveOrAdjacentShapes(): Boolean {
        val state = _uiState.value
        if (state.selectedLayerIds.size >= 2) {
            groupSelectedLayers()
            return true
        }
        val shapes = state.workingSnapshot.shapeLayers
        if (shapes.size < 2) return false
        val primary = state.selectedShapeLayer() ?: shapes.last()
        val secondary = shapes.lastOrNull { it.id != primary.id } ?: return false
        val ids = setOf(primary.id, secondary.id)
        val label = "Shape Group ${state.workingSnapshot.groups.size + 1}"
        val (nextSnap, groupId) = LayerOperationsManager.groupSelectedLayers(state.workingSnapshot, ids, label)
        if (groupId == null) return false
        commitLayerSnapshot(
            nextSnap = nextSnap,
            selectedOverlayId = groupId,
            selectedLayerIds = emptySet()
        )
        return true
    }

    fun ungroupActiveShapeGroup(): Boolean {
        val state = _uiState.value
        val selId = state.selectedOverlayLayerId ?: return false
        val directGroup = state.workingSnapshot.findGroup(selId)?.id
        val parentGroup = state.workingSnapshot.findShapeLayer(selId)?.parentGroupId
        val targetGroupId = directGroup ?: parentGroup ?: return false
        val topMemberShapeId = state.workingSnapshot.shapeLayers
            .lastOrNull { it.parentGroupId == targetGroupId }?.id
        ungroupLayer(targetGroupId)
        val postSnap = _uiState.value.workingSnapshot
        val nextSelected = if (directGroup != null) {
            topMemberShapeId ?: postSnap.shapeLayers.lastOrNull()?.id
        } else {
            selId
        }
        _uiState.update { it.copy(selectedOverlayLayerId = nextSelected) }
        return true
    }

    fun deleteSelectedShape() {
        val targetId = _uiState.value.selectedOverlayLayerId ?: return
        _uiState.update { state ->
            val nextShapes = state.workingSnapshot.shapeLayers.filterNot { it.id == targetId }
            val nextOrder = state.workingSnapshot.overlayOrder.filterNot { it == targetId }
            state.copy(
                selectedOverlayLayerId = nextShapes.lastOrNull()?.id,
                selectedVectorPointIndex = null,
                workingSnapshot = state.workingSnapshot.copy(
                    shapeLayers = nextShapes,
                    overlayOrder = nextOrder
                )
            )
        }
    }

    // --- Eyedropper ---

    fun toggleEyedropper(target: EyedropperTarget) {
        _uiState.update { state ->
            val turnOn = !(state.isEyedropperActive && state.eyedropperTarget == target)
            state.copy(
                isEyedropperActive = turnOn,
                eyedropperTarget = target
            )
        }
    }

    fun applySampledColor(context: Context?, colorInt: Int, commit: Boolean) {
        val target = _uiState.value.eyedropperTarget
        when (target) {
            EyedropperTarget.TEXT_FILL -> updateSelectedTextColor(context, colorInt, recordRecent = commit)
            EyedropperTarget.SHAPE_FILL -> {
                if (commit) ColorStudioManager.recordRecentColor(context, colorInt)
                updateSelectedShape { it.copy(fillColor = colorInt, useGradient = false) }
                if (commit) bumpStudioRefresh()
            }
        }
        if (commit) {
            _uiState.update { it.copy(isEyedropperActive = false) }
        }
    }

    fun bumpStudioRefresh() {
        _uiState.update { it.copy(studioRefreshTick = it.studioRefreshTick + 1) }
    }

    // --- Sticker Studio ---

    fun addSticker(asset: StickerAsset) {
        val offsetIndex = _uiState.value.workingSnapshot.stickerLayers.size % 4
        val newLayer = StickerOverlayLayer(
            id = "sticker_${UUID.randomUUID()}",
            drawableRes = asset.drawableRes,
            labelRes = asset.labelRes,
            x = (0.5f + (offsetIndex - 1) * 0.04f).coerceIn(0.15f, 0.85f),
            y = (0.5f + (offsetIndex - 1) * 0.04f).coerceIn(0.15f, 0.85f)
        )
        insertStickerLayer(newLayer)
    }

    fun addStickerLibraryAsset(context: Context, asset: StickerLibraryAsset) {
        StickerLibraryRepository.recordUsage(context, asset.id)
        val baseSize = 0.24f
        val aspect = if (asset.heightPx > 0) {
            (asset.widthPx.toFloat() / asset.heightPx.toFloat()).coerceIn(0.35f, 2.8f)
        } else 1f
        val wRatio: Float
        val hRatio: Float
        if (aspect >= 1f) {
            wRatio = baseSize
            hRatio = (baseSize / aspect).coerceIn(0.08f, 0.45f)
        } else {
            hRatio = baseSize
            wRatio = (baseSize * aspect).coerceIn(0.08f, 0.45f)
        }
        val offsetIndex = _uiState.value.workingSnapshot.stickerLayers.size % 4
        val newLayer = StickerOverlayLayer(
            id = "sticker_${UUID.randomUUID()}",
            customName = asset.name,
            assetId = asset.id,
            assetPath = asset.filePath,
            assetFormat = asset.format,
            drawableRes = asset.drawableRes,
            labelRes = 0,
            x = (0.5f + (offsetIndex - 1) * 0.04f).coerceIn(0.15f, 0.85f),
            y = (0.5f + (offsetIndex - 1) * 0.04f).coerceIn(0.15f, 0.85f),
            scale = baseSize,
            widthRatio = wRatio,
            heightRatio = hRatio
        )
        insertStickerLayer(newLayer)
        bumpStudioRefresh()
    }

    private fun insertStickerLayer(newLayer: StickerOverlayLayer) {
        _uiState.update { state ->
            val nextStickers = state.workingSnapshot.stickerLayers + newLayer
            val nextOrder = state.workingSnapshot.effectiveOverlayOrder() + newLayer.id
            val bounded = ObjectTransformManager.enforceCanvasBoundary(
                state.workingSnapshot.copy(
                    stickerLayers = nextStickers,
                    overlayOrder = nextOrder
                ),
                newLayer.id,
                effectiveDocWidth(state),
                effectiveDocHeight(state)
            )
            state.copy(
                selectedOverlayLayerId = newLayer.id,
                workingSnapshot = bounded
            )
        }
    }

    fun duplicateSelectedSticker() {
        val src = _uiState.value.selectedStickerLayer() ?: return
        val copyLayer = src.copy(
            id = "sticker_${UUID.randomUUID()}",
            x = src.x + 0.05f,
            y = src.y + 0.05f,
            isLocked = false,
            lockMode = LayerLockMode.NONE
        )
        insertStickerLayer(copyLayer)
    }

    fun updateSelectedSticker(transform: (StickerOverlayLayer) -> StickerOverlayLayer) {
        val targetId = _uiState.value.selectedOverlayLayerId ?: return
        _uiState.update { state ->
            if (state.workingSnapshot.getOverlayLockMode(targetId).blocksEdit()) return@update state
            val nextStickers = state.workingSnapshot.stickerLayers.map {
                if (it.id == targetId) transform(it) else it
            }
            val bounded = ObjectTransformManager.enforceCanvasBoundary(
                state.workingSnapshot.copy(stickerLayers = nextStickers),
                targetId,
                effectiveDocWidth(state),
                effectiveDocHeight(state)
            )
            state.copy(workingSnapshot = bounded)
        }
    }

    fun updateSelectedStickerScale(percent: Float) {
        val targetId = _uiState.value.selectedOverlayLayerId ?: return
        val nextScale = (percent / 100f).coerceIn(0.05f, 1.50f)
        _uiState.update { state ->
            if (state.workingSnapshot.getOverlayLockMode(targetId).blocksTransform()) return@update state
            val nextStickers = state.workingSnapshot.stickerLayers.map { st ->
                if (st.id == targetId) {
                    val ratio = (nextScale / st.scale.coerceAtLeast(0.04f))
                    st.copy(
                        scale = nextScale,
                        widthRatio = (st.widthRatio * ratio).coerceIn(0.05f, 2.0f),
                        heightRatio = (st.heightRatio * ratio).coerceIn(0.05f, 2.0f)
                    )
                } else st
            }
            val bounded = ObjectTransformManager.enforceCanvasBoundary(
                state.workingSnapshot.copy(stickerLayers = nextStickers),
                targetId,
                effectiveDocWidth(state),
                effectiveDocHeight(state)
            )
            state.copy(workingSnapshot = bounded)
        }
    }

    fun updateSelectedStickerRotation(degrees: Float) {
        val targetId = _uiState.value.selectedOverlayLayerId ?: return
        val clamped = ObjectTransformManager.wrapDegrees(degrees)
        _uiState.update { state ->
            if (state.workingSnapshot.getOverlayLockMode(targetId).blocksTransform()) return@update state
            val nextSnap = ObjectTransformManager.setObjectRotation(
                snapshot = state.workingSnapshot,
                targetId = targetId,
                angleDegrees = clamped,
                isDelta = false,
                canvasWidth = effectiveDocWidth(state),
                canvasHeight = effectiveDocHeight(state)
            )
            state.copy(workingSnapshot = nextSnap)
        }
    }

    fun updateSelectedStickerOpacity(percent: Float) {
        val clamped = (percent / 100f).coerceIn(0.05f, 1f)
        updateSelectedSticker { it.copy(opacity = clamped) }
    }

    fun updateSelectedStickerBlur(radius: Float) {
        val clamped = radius.coerceIn(0f, 32f)
        updateSelectedSticker { it.copy(blurRadius = clamped) }
    }

    fun setSelectedStickerBlendMode(blendMode: LayerBlendMode) {
        val targetId = _uiState.value.selectedOverlayLayerId ?: return
        _uiState.update { state ->
            if (state.workingSnapshot.findStickerLayer(targetId) == null) return@update state
            val nextSnap = LayerOperationsManager.setLayerBlendMode(state.workingSnapshot, targetId, blendMode)
            state.copy(workingSnapshot = nextSnap)
        }
    }

    fun nudgeSelectedSticker(dx: Float, dy: Float) {
        val targetId = _uiState.value.selectedOverlayLayerId ?: return
        _uiState.update { state ->
            val st = state.workingSnapshot.findStickerLayer(targetId) ?: return@update state
            val nextSnap = ObjectTransformManager.moveObject(
                snapshot = state.workingSnapshot,
                targetId = targetId,
                newX = st.x + dx,
                newY = st.y + dy,
                canvasWidth = effectiveDocWidth(state),
                canvasHeight = effectiveDocHeight(state)
            )
            state.copy(workingSnapshot = nextSnap)
        }
    }

    fun alignSelectedSticker(action: ObjectAlignmentAction) {
        val targetId = _uiState.value.selectedOverlayLayerId ?: return
        _uiState.update { state ->
            if (state.workingSnapshot.findStickerLayer(targetId) == null) return@update state
            val nextSnap = ObjectAlignmentManager.alignObject(
                snapshot = state.workingSnapshot,
                targetId = targetId,
                action = action,
                canvasWidth = effectiveDocWidth(state),
                canvasHeight = effectiveDocHeight(state)
            )
            state.copy(workingSnapshot = nextSnap)
        }
    }

    fun toggleSelectedStickerFlipH() {
        updateSelectedSticker { it.copy(flipHorizontal = !it.flipHorizontal) }
    }

    fun toggleSelectedStickerFlipV() {
        updateSelectedSticker { it.copy(flipVertical = !it.flipVertical) }
    }

    fun toggleSelectedStickerLock() {
        val targetId = _uiState.value.selectedOverlayLayerId ?: return
        _uiState.update { state ->
            val current = state.workingSnapshot.getOverlayLockMode(targetId)
            val nextMode = if (current.isLocked()) LayerLockMode.NONE else LayerLockMode.ALL
            val nextSnap = LayerOperationsManager.setLockMode(state.workingSnapshot, targetId, nextMode)
            state.copy(workingSnapshot = nextSnap)
        }
    }

    fun moveSelectedStickerZOrder(action: LayerZOrderAction) {
        val targetId = _uiState.value.selectedOverlayLayerId ?: return
        _uiState.update { state ->
            val nextSnap = LayerOperationsManager.moveZOrder(state.workingSnapshot, targetId, action)
            state.copy(workingSnapshot = nextSnap)
        }
    }

    fun centerSelectedSticker() {
        alignSelectedSticker(ObjectAlignmentAction.CENTER_CANVAS)
    }

    fun updateSelectedStickerShadow(transform: (TextShadowStyle) -> TextShadowStyle) =
        updateSelectedSticker { it.copy(shadow = transform(it.shadow)) }

    fun updateSelectedStickerGlow(transform: (ShapeGlowStyle) -> ShapeGlowStyle) =
        updateSelectedSticker { it.copy(glow = transform(it.glow)) }

    fun updateSelectedStickerOutline(transform: (TextOutlineStyle) -> TextOutlineStyle) =
        updateSelectedSticker { it.copy(outline = transform(it.outline)) }

    fun updateSelectedStickerEmboss(transform: (ShapeEmbossStyle) -> ShapeEmbossStyle) =
        updateSelectedSticker { it.copy(emboss = transform(it.emboss)) }

    fun updateSelectedSticker3D(transform: (Text3DStyle) -> Text3DStyle) =
        updateSelectedSticker { it.copy(extrusion3d = transform(it.extrusion3d)) }

    fun deleteSelectedSticker() {
        val targetId = _uiState.value.selectedOverlayLayerId ?: return
        _uiState.update { state ->
            val nextStickers = state.workingSnapshot.stickerLayers.filterNot { it.id == targetId }
            val nextOrder = state.workingSnapshot.overlayOrder.filterNot { it == targetId }
            state.copy(
                selectedOverlayLayerId = nextStickers.lastOrNull()?.id,
                workingSnapshot = state.workingSnapshot.copy(
                    stickerLayers = nextStickers,
                    overlayOrder = nextOrder
                )
            )
        }
    }

    // --- Canvas Direct Overlay Interaction & Universal Object Transform ---

    private fun effectiveDocWidth(state: EditorUiState): Int {
        if (state.originalWidth <= 0 || state.originalHeight <= 0) return 1080
        return ImageTransformManager.computeOutputDimensions(
            originalWidth = state.originalWidth,
            originalHeight = state.originalHeight,
            transform = state.workingSnapshot.transform
        ).first
    }

    private fun effectiveDocHeight(state: EditorUiState): Int {
        if (state.originalWidth <= 0 || state.originalHeight <= 0) return 1080
        return ImageTransformManager.computeOutputDimensions(
            originalWidth = state.originalWidth,
            originalHeight = state.originalHeight,
            transform = state.workingSnapshot.transform
        ).second
    }

    fun selectOverlayLayer(layerId: String) {
        if (_uiState.value.activeTool == null) {
            directDragBaselineSnapshot = _uiState.value.committedSnapshot
        }
        _uiState.update { it.copy(selectedOverlayLayerId = layerId) }
    }

    fun deselectOverlayLayer() {
        _uiState.update { state ->
            if (state.selectedOverlayLayerId == null) state
            else state.copy(selectedOverlayLayerId = null)
        }
    }

    fun moveOverlayLayer(layerId: String, normX: Float, normY: Float) {
        _uiState.update { state ->
            val next = ObjectTransformManager.moveObject(
                snapshot = state.workingSnapshot,
                targetId = layerId,
                newX = normX,
                newY = normY,
                canvasWidth = effectiveDocWidth(state),
                canvasHeight = effectiveDocHeight(state)
            )
            state.copy(workingSnapshot = next)
        }
    }

    fun resizeOverlayLayer(layerId: String, factorX: Float, factorY: Float) {
        _uiState.update { state ->
            val next = ObjectTransformManager.resizeObjectByFactors(
                snapshot = state.workingSnapshot,
                targetId = layerId,
                scaleFactorX = factorX,
                scaleFactorY = factorY,
                canvasWidth = effectiveDocWidth(state),
                canvasHeight = effectiveDocHeight(state)
            )
            state.copy(workingSnapshot = next)
        }
    }

    fun rotateOverlayLayer(layerId: String, angleDegrees: Float) {
        _uiState.update { state ->
            val next = ObjectTransformManager.setObjectRotation(
                snapshot = state.workingSnapshot,
                targetId = layerId,
                angleDegrees = angleDegrees,
                isDelta = false,
                canvasWidth = effectiveDocWidth(state),
                canvasHeight = effectiveDocHeight(state)
            )
            state.copy(workingSnapshot = next)
        }
    }

    fun transformOverlayLayerGesture(layerId: String, scaleFactor: Float, deltaRotationDeg: Float) {
        _uiState.update { state ->
            val cw = effectiveDocWidth(state)
            val ch = effectiveDocHeight(state)
            val scaled = ObjectTransformManager.resizeObjectByFactors(state.workingSnapshot, layerId, scaleFactor, scaleFactor, cw, ch)
            val rotated = ObjectTransformManager.setObjectRotation(scaled, layerId, deltaRotationDeg, isDelta = true, canvasWidth = cw, canvasHeight = ch)
            state.copy(workingSnapshot = rotated)
        }
    }

    fun setTransformAspectLocked(locked: Boolean) {
        val id = _uiState.value.selectedTransformTargetId() ?: return
        _uiState.update { state ->
            state.copy(workingSnapshot = ObjectTransformManager.setAspectLocked(state.workingSnapshot, id, locked))
        }
    }

    fun setTransformScale(scale: Float) {
        val id = _uiState.value.selectedTransformTargetId() ?: return
        _uiState.update { state ->
            state.copy(
                workingSnapshot = ObjectTransformManager.setObjectScale(
                    state.workingSnapshot,
                    id,
                    scale,
                    effectiveDocWidth(state),
                    effectiveDocHeight(state)
                )
            )
        }
    }

    fun setTransformWidthRatio(widthRatio: Float) {
        val id = _uiState.value.selectedTransformTargetId() ?: return
        _uiState.update { state ->
            state.copy(
                workingSnapshot = ObjectTransformManager.setObjectWidthHeight(
                    state.workingSnapshot,
                    id,
                    widthRatio,
                    null,
                    effectiveDocWidth(state),
                    effectiveDocHeight(state)
                )
            )
        }
    }

    fun setTransformHeightRatio(heightRatio: Float) {
        val id = _uiState.value.selectedTransformTargetId() ?: return
        _uiState.update { state ->
            state.copy(
                workingSnapshot = ObjectTransformManager.setObjectWidthHeight(
                    state.workingSnapshot,
                    id,
                    null,
                    heightRatio,
                    effectiveDocWidth(state),
                    effectiveDocHeight(state)
                )
            )
        }
    }

    fun setTransformRotation(degrees: Float, isDelta: Boolean = false) {
        val id = _uiState.value.selectedTransformTargetId() ?: return
        _uiState.update { state ->
            state.copy(
                workingSnapshot = ObjectTransformManager.setObjectRotation(
                    state.workingSnapshot,
                    id,
                    degrees,
                    isDelta,
                    effectiveDocWidth(state),
                    effectiveDocHeight(state)
                )
            )
        }
    }

    fun setTransformOpacity(opacity: Float) {
        val id = _uiState.value.selectedTransformTargetId() ?: return
        _uiState.update { state ->
            state.copy(workingSnapshot = ObjectTransformManager.setObjectOpacity(state.workingSnapshot, id, opacity))
        }
    }

    fun nudgeSelectedTransformObject(dx: Float, dy: Float) {
        val id = _uiState.value.selectedTransformTargetId() ?: return
        _uiState.update { state ->
            val cw = effectiveDocWidth(state)
            val ch = effectiveDocHeight(state)
            val info = ObjectTransformManager.getTransformInfo(state.workingSnapshot, id, cw, ch) ?: return@update state
            state.copy(workingSnapshot = ObjectTransformManager.moveObject(state.workingSnapshot, id, info.x + dx, info.y + dy, cw, ch))
        }
    }

    fun alignSelectedObject(action: ObjectAlignmentAction) {
        val id = _uiState.value.selectedTransformTargetId() ?: return
        _uiState.update { state ->
            state.copy(
                workingSnapshot = ObjectAlignmentManager.alignObject(
                    state.workingSnapshot,
                    id,
                    action,
                    effectiveDocWidth(state),
                    effectiveDocHeight(state)
                )
            )
        }
    }

    fun toggleSnappingEnabled() {
        _uiState.update { state ->
            state.copy(workingSnapshot = state.workingSnapshot.copy(snappingEnabled = !state.workingSnapshot.snappingEnabled))
        }
    }

    fun toggleConstrainToCanvas() {
        _uiState.update { state ->
            val nextConstrained = !state.workingSnapshot.constrainToCanvas
            val toggled = state.workingSnapshot.copy(constrainToCanvas = nextConstrained)
            val updated = if (nextConstrained) {
                ObjectTransformManager.enforceAllOverlayBoundaries(
                    toggled,
                    effectiveDocWidth(state),
                    effectiveDocHeight(state)
                )
            } else {
                toggled
            }
            state.copy(workingSnapshot = updated)
        }
    }

    fun updateProjectName(name: String) {
        val cleaned = name.trim()
        if (cleaned.isEmpty()) return
        EditorSessionManager.updateProjectName(cleaned)
        _uiState.update { it.copy(projectName = cleaned) }
    }

    fun markProjectSavedClean(context: Context? = null) {
        EditorSessionManager.markExportedClean()
        _uiState.update { it.copy(isExportedClean = true) }
        val ctx = context?.applicationContext ?: appContextRef
        if (ctx != null) {
            autoSaveJob?.cancel()
            com.example.engine.ProjectRecoveryManager.clearDraft(ctx)
        }
    }

    fun scheduleAutoSaveDraft() {
        val ctx = appContextRef ?: return
        val proj = buildProjectDocument(ctx) ?: return
        if (!_uiState.value.hasUnsavedChanges) return
        autoSaveJob?.cancel()
        autoSaveJob = viewModelScope.launch {
            delay(1200)
            com.example.engine.ProjectRecoveryManager.saveDraftAtomicAsync(ctx, proj)
        }
    }

    fun flushAutoSaveDraft(context: Context? = null) {
        val ctx = context?.applicationContext ?: appContextRef ?: return
        val state = _uiState.value
        if (!state.hasImage || !state.hasUnsavedChanges) return
        val proj = buildProjectDocument(ctx) ?: return
        autoSaveJob?.cancel()
        viewModelScope.launch {
            com.example.engine.ProjectRecoveryManager.saveDraftAtomicAsync(ctx, proj)
        }
    }

    fun finishOverlayDrag() {
        val state = _uiState.value
        if (state.activeTool == null) {
            val base = directDragBaselineSnapshot ?: state.committedSnapshot
            val updated = state.workingSnapshot
            if (updated != base) {
                historyManager.recordState(base, updated)
                EditorSessionManager.updateActiveSnapshot(updated, markDirty = true)
                _uiState.update {
                    it.copy(
                        committedSnapshot = updated,
                        canUndo = historyManager.canUndo(),
                        canRedo = historyManager.canRedo(),
                        isExportedClean = false
                    )
                }
                scheduleAutoSaveDraft()
            }
            directDragBaselineSnapshot = null
        }
    }

    // --- Background ---

    fun setBackgroundNone() {
        _uiState.update { state ->
            state.copy(
                workingSnapshot = state.workingSnapshot.copy(
                    background = BackgroundState(mode = BackgroundMode.NONE, paddingPercent = 0f)
                )
            )
        }
        scheduleRender(immediate = true)
    }

    fun setBackgroundSolid(colorInt: Int) {
        _uiState.update { state ->
            val currentBg = state.workingSnapshot.background
            val pad = if (!state.hasAlpha && currentBg.paddingPercent < 1f) 8f else currentBg.paddingPercent
            val nextBg = currentBg.copy(
                mode = BackgroundMode.SOLID,
                solidColor = colorInt,
                paddingPercent = pad,
                isVisible = true
            )
            state.copy(workingSnapshot = state.workingSnapshot.copy(background = nextBg))
        }
        scheduleRender(immediate = true)
    }

    fun setBackgroundGradient(preset: BackgroundGradientPreset) {
        _uiState.update { state ->
            val currentBg = state.workingSnapshot.background
            val pad = if (!state.hasAlpha && currentBg.paddingPercent < 1f) 8f else currentBg.paddingPercent
            val nextBg = currentBg.copy(
                mode = BackgroundMode.GRADIENT,
                gradientPreset = preset,
                paddingPercent = pad,
                isVisible = true
            )
            state.copy(workingSnapshot = state.workingSnapshot.copy(background = nextBg))
        }
        scheduleRender(immediate = true)
    }

    fun setBackgroundImageUri(context: Context, uri: Uri) {
        viewModelScope.launch {
            val cached = ImageLoaderHelper.cacheBackgroundUri(context.applicationContext, uri)
            cached.onSuccess { path ->
                _uiState.update { state ->
                    val currentBg = state.workingSnapshot.background
                    val pad = if (!state.hasAlpha && currentBg.paddingPercent < 1f) 8f else currentBg.paddingPercent
                    val nextBg = currentBg.copy(
                        mode = BackgroundMode.IMAGE,
                        imageUriString = uri.toString(),
                        cachedImagePath = path,
                        paddingPercent = pad,
                        isVisible = true
                    )
                    state.copy(workingSnapshot = state.workingSnapshot.copy(background = nextBg))
                }
                scheduleRender(immediate = true)
            }
        }
    }

    fun updateBackgroundPadding(percent: Float) {
        _uiState.update { state ->
            val nextBg = state.workingSnapshot.background.copy(
                paddingPercent = percent.coerceIn(0f, 25f)
            )
            state.copy(workingSnapshot = state.workingSnapshot.copy(background = nextBg))
        }
        scheduleRender(immediate = false)
    }

    // --- Enhanced Phase 05 / 05.1 Layers System ---

    private fun commitLayerSnapshot(
        nextSnap: EditorSnapshot,
        selectedOverlayId: String? = _uiState.value.selectedOverlayLayerId,
        selectedLayerIds: Set<String> = _uiState.value.selectedLayerIds,
        needsBitmapRender: Boolean = false
    ) {
        val base = _uiState.value.committedSnapshot
        if (nextSnap != base) {
            historyManager.recordState(base, nextSnap)
            EditorSessionManager.updateActiveSnapshot(nextSnap, markDirty = nextSnap.hasChanges())
        }
        panelBaselineSnapshot = nextSnap
        _uiState.update { state ->
            state.copy(
                workingSnapshot = nextSnap,
                committedSnapshot = nextSnap,
                selectedOverlayLayerId = selectedOverlayId,
                selectedLayerIds = selectedLayerIds,
                canUndo = historyManager.canUndo(),
                canRedo = historyManager.canRedo(),
                isExportedClean = if (nextSnap != base) false else state.isExportedClean
            )
        }
        if (nextSnap != base) {
            scheduleAutoSaveDraft()
        }
        if (needsBitmapRender) {
            scheduleRender(immediate = true)
        }
    }

    fun selectLayerFromPanel(item: EditorLayerItem) {
        _uiState.update { it.copy(selectedOverlayLayerId = item.id, rangeAnchorLayerId = item.id) }
    }

    fun toggleLayerMultiSelect(layerId: String) {
        if (layerId == EditorLayerItem.LAYER_MAIN_IMAGE_ID || layerId == EditorLayerItem.LAYER_BACKGROUND_ID) return
        _uiState.update { state ->
            val next = state.selectedLayerIds.toMutableSet()
            if (layerId in next) next.remove(layerId) else next.add(layerId)
            state.copy(
                selectedOverlayLayerId = layerId,
                selectedLayerIds = next,
                rangeAnchorLayerId = state.rangeAnchorLayerId ?: layerId
            )
        }
    }

    fun selectAllOverlayLayers() {
        _uiState.update { state ->
            val allIds = state.workingSnapshot.effectiveOverlayOrder().toSet()
            state.copy(selectedLayerIds = allIds)
        }
    }

    fun selectVisibleOverlayLayers() {
        _uiState.update { state ->
            val visibleIds = LayerOperationsManager.findVisibleOverlayIds(state.workingSnapshot)
            state.copy(selectedLayerIds = visibleIds)
        }
    }

    fun deselectAllLayers() {
        _uiState.update { it.copy(selectedLayerIds = emptySet()) }
    }

    fun rangeSelectLayer(targetId: String? = null) {
        _uiState.update { state ->
            val orderedUi = state.workingSnapshot.buildOrderedLayers(state.originalWidth, state.originalHeight)
                .filterNot { it is EditorLayerItem.ImageLayer || it is EditorLayerItem.BackgroundLayer }
                .map { it.id }
            if (orderedUi.isEmpty()) return@update state
            val anchor = state.rangeAnchorLayerId ?: orderedUi.first()
            val end = targetId ?: state.selectedOverlayLayerId ?: orderedUi.last()
            val i1 = orderedUi.indexOf(anchor).coerceAtLeast(0)
            val i2 = orderedUi.indexOf(end).coerceAtLeast(0)
            val lo = minOf(i1, i2)
            val hi = maxOf(i1, i2)
            val rangeIds = orderedUi.subList(lo, hi + 1).toSet()
            state.copy(selectedLayerIds = state.selectedLayerIds + rangeIds)
        }
    }

    fun addImageOverlayLayer(context: Context, uri: Uri) {
        addMultipleImageOverlayLayers(context, listOf(uri))
    }

    fun addMultipleImageOverlayLayers(
        context: Context,
        uris: List<Uri>,
        onComplete: ((Int) -> Unit)? = null
    ) {
        if (uris.isEmpty()) {
            onComplete?.invoke(0)
            return
        }
        val appCtx = context.applicationContext
        val canvasW = _uiState.value.originalWidth.coerceAtLeast(100)
        val canvasH = _uiState.value.originalHeight.coerceAtLeast(100)

        viewModelScope.launch {
            val importedList = withContext(Dispatchers.IO) {
                uris.mapNotNull { uri ->
                    ImageLoaderHelper.importOverlayImage(appCtx, uri).getOrNull()
                }
            }
            if (importedList.isEmpty()) {
                onComplete?.invoke(0)
                return@launch
            }

            if (_uiState.value.activeTool != null && _uiState.value.activeTool != EditorToolType.LAYERS) {
                closeActiveToolPanel(commit = true)
            }

            val baseSnap = _uiState.value.committedSnapshot
            val canvasShort = min(canvasW, canvasH).toFloat().coerceAtLeast(1f)
            val canvasLongRatioW = canvasW.toFloat() / canvasShort
            val canvasLongRatioH = canvasH.toFloat() / canvasShort
            val baseFraction = if (importedList.size == 1 && baseSnap.imageOverlays.isEmpty()) 0.58f else 0.44f

            val existingCount = baseSnap.imageOverlays.size
            val newLayers = importedList.mapIndexed { idx, imported ->
                val aspect = imported.width.toFloat() / imported.height.coerceAtLeast(1).toFloat()
                var wRatio: Float
                var hRatio: Float
                if (imported.width >= imported.height) {
                    wRatio = baseFraction * min(1.35f, canvasLongRatioW)
                    hRatio = wRatio / aspect
                    val maxH = canvasLongRatioH * 0.82f
                    if (hRatio > maxH) {
                        hRatio = maxH
                        wRatio = hRatio * aspect
                    }
                } else {
                    hRatio = baseFraction * min(1.35f, canvasLongRatioH)
                    wRatio = hRatio * aspect
                    val maxW = canvasLongRatioW * 0.82f
                    if (wRatio > maxW) {
                        wRatio = maxW
                        hRatio = wRatio / aspect
                    }
                }
                val step = if (importedList.size > 1) {
                    idx - (importedList.size - 1) / 2f
                } else {
                    ((existingCount % 5) - 2) * 0.5f
                }
                val posX = (0.5f + step * 0.065f).coerceIn(0.18f, 0.82f)
                val posY = (0.5f + step * 0.065f).coerceIn(0.18f, 0.82f)
                val layerNum = existingCount + idx + 1
                val cleanLabel = imported.displayName.takeIf { it.isNotBlank() } ?: "Image Layer $layerNum"
                ImageOverlayLayer(
                    id = "img_${UUID.randomUUID()}",
                    customName = cleanLabel,
                    cachedImagePath = imported.cachedPath,
                    x = posX,
                    y = posY,
                    widthRatio = wRatio.coerceIn(0.06f, 2.8f),
                    heightRatio = hRatio.coerceIn(0.06f, 2.8f),
                    aspectLocked = true
                )
            }

            val rawSnap = baseSnap.copy(
                imageOverlays = baseSnap.imageOverlays + newLayers,
                overlayOrder = baseSnap.effectiveOverlayOrder() + newLayers.map { it.id }
            )
            var boundedSnap = rawSnap
            newLayers.forEach { layer ->
                boundedSnap = ObjectTransformManager.enforceCanvasBoundary(boundedSnap, layer.id, canvasW, canvasH)
            }
            commitLayerSnapshot(
                nextSnap = boundedSnap,
                selectedOverlayId = newLayers.last().id
            )
            _uiState.update { it.copy(isComparingBefore = false) }
            onComplete?.invoke(newLayers.size)
        }
    }

    fun toggleLayerVisibility(item: EditorLayerItem) {
        val needsBitmapRerender = item is EditorLayerItem.ImageLayer || item is EditorLayerItem.BackgroundLayer
        val nextSnap = LayerOperationsManager.toggleVisibility(_uiState.value.workingSnapshot, item.id)
        commitLayerSnapshot(nextSnap = nextSnap, needsBitmapRender = needsBitmapRerender)
    }

    fun batchSetSelectedVisibility(visible: Boolean) {
        val state = _uiState.value
        if (state.selectedLayerIds.isEmpty()) return
        val nextSnap = LayerOperationsManager.batchSetVisibility(state.workingSnapshot, state.selectedLayerIds, visible)
        commitLayerSnapshot(nextSnap = nextSnap)
    }

    fun toggleLayerLock(item: EditorLayerItem) {
        val snap = _uiState.value.workingSnapshot
        val currentMode = snap.getOverlayLockMode(item.id)
        val nextMode = if (currentMode.isLocked()) LayerLockMode.NONE else LayerLockMode.ALL
        val nextSnap = LayerOperationsManager.setLockMode(snap, item.id, nextMode)
        commitLayerSnapshot(nextSnap = nextSnap)
    }

    fun setLayerLockMode(layerId: String, mode: LayerLockMode) {
        val nextSnap = LayerOperationsManager.setLockMode(_uiState.value.workingSnapshot, layerId, mode)
        commitLayerSnapshot(nextSnap = nextSnap)
    }

    fun batchSetSelectedLockMode(mode: LayerLockMode) {
        val state = _uiState.value
        if (state.selectedLayerIds.isEmpty()) return
        val nextSnap = LayerOperationsManager.batchSetLockMode(state.workingSnapshot, state.selectedLayerIds, mode)
        commitLayerSnapshot(nextSnap = nextSnap)
    }

    fun setLayerOpacity(layerId: String, opacity: Float, commitHistory: Boolean = true) {
        val nextSnap = ObjectTransformManager.setObjectOpacity(_uiState.value.workingSnapshot, layerId, opacity)
        if (commitHistory) {
            commitLayerSnapshot(nextSnap = nextSnap)
        } else {
            _uiState.update { it.copy(workingSnapshot = nextSnap) }
        }
    }

    fun setLayerBlendMode(layerId: String, blendMode: LayerBlendMode) {
        val nextSnap = LayerOperationsManager.setLayerBlendMode(_uiState.value.workingSnapshot, layerId, blendMode)
        val needsRender = layerId == EditorLayerItem.LAYER_MAIN_IMAGE_ID
        commitLayerSnapshot(nextSnap = nextSnap, needsBitmapRender = needsRender)
    }

    fun renameLayer(item: EditorLayerItem, newName: String) {
        renameLayerById(item.id, newName)
    }

    fun renameLayerById(layerId: String, newName: String) {
        val nextSnap = LayerOperationsManager.renameLayer(_uiState.value.workingSnapshot, layerId, newName)
        commitLayerSnapshot(nextSnap = nextSnap)
    }

    fun duplicateLayer(item: EditorLayerItem) {
        duplicateLayerById(item.id)
    }

    fun duplicateLayerById(layerId: String) {
        val state = _uiState.value
        val (nextSnap, newId) = LayerOperationsManager.duplicateById(
            state.workingSnapshot,
            layerId,
            effectiveDocWidth(state),
            effectiveDocHeight(state)
        )
        commitLayerSnapshot(
            nextSnap = nextSnap,
            selectedOverlayId = newId ?: state.selectedOverlayLayerId
        )
    }

    fun groupSelectedLayers(groupName: String? = null) {
        val state = _uiState.value
        val ids = if (state.selectedLayerIds.size >= 2) state.selectedLayerIds else return
        val label = groupName?.takeIf { it.isNotBlank() } ?: "Group ${state.workingSnapshot.groups.size + 1}"
        val (nextSnap, groupId) = LayerOperationsManager.groupSelectedLayers(state.workingSnapshot, ids, label)
        if (groupId == null) return
        commitLayerSnapshot(
            nextSnap = nextSnap,
            selectedOverlayId = groupId,
            selectedLayerIds = emptySet()
        )
    }

    fun ungroupLayer(groupId: String) {
        val nextSnap = LayerOperationsManager.ungroup(_uiState.value.workingSnapshot, groupId)
        commitLayerSnapshot(nextSnap = nextSnap, selectedLayerIds = emptySet())
    }

    fun toggleGroupCollapsed(groupId: String) {
        val nextSnap = LayerOperationsManager.toggleGroupCollapsed(_uiState.value.workingSnapshot, groupId)
        _uiState.update { it.copy(workingSnapshot = nextSnap, committedSnapshot = nextSnap) }
        panelBaselineSnapshot = nextSnap
    }

    fun moveLayerOrder(layerId: String, moveUpInList: Boolean) {
        val action = if (moveUpInList) LayerZOrderAction.MOVE_FORWARD else LayerZOrderAction.MOVE_BACKWARD
        moveLayerZOrder(layerId, action)
    }

    fun moveLayerZOrder(layerId: String, action: LayerZOrderAction) {
        val nextSnap = LayerOperationsManager.moveZOrder(_uiState.value.workingSnapshot, layerId, action)
        commitLayerSnapshot(nextSnap = nextSnap)
    }

    fun reorderLayersFromPanel(topDownOverlayIds: List<String>) {
        val nextSnap = LayerOperationsManager.reorderFromTopDownUiList(_uiState.value.workingSnapshot, topDownOverlayIds)
        commitLayerSnapshot(nextSnap = nextSnap)
    }

    fun deleteLayer(item: EditorLayerItem) {
        deleteLayerById(item.id)
    }

    fun deleteLayerById(layerId: String) {
        val state = _uiState.value
        val needsBitmapRerender = layerId == EditorLayerItem.LAYER_BACKGROUND_ID
        val nextSnap = LayerOperationsManager.deleteByIds(state.workingSnapshot, setOf(layerId))
        val nextSel = if (state.selectedOverlayLayerId == layerId) null else state.selectedOverlayLayerId
        commitLayerSnapshot(
            nextSnap = nextSnap,
            selectedOverlayId = nextSel,
            selectedLayerIds = state.selectedLayerIds - layerId,
            needsBitmapRender = needsBitmapRerender
        )
    }

    fun analyzeMergeSelected(): LayerOperationsManager.MergeSelectionAnalysis {
        val state = _uiState.value
        return LayerOperationsManager.analyzeMergeSelection(state.workingSnapshot, state.selectedLayerIds)
    }

    fun analyzeMergeVisible(): LayerOperationsManager.MergeSelectionAnalysis {
        val state = _uiState.value
        val visibleIds = LayerOperationsManager.findVisibleOverlayIds(state.workingSnapshot)
        return LayerOperationsManager.analyzeMergeSelection(state.workingSnapshot, visibleIds)
    }

    fun computeMergeDownIds(): Set<String>? {
        val state = _uiState.value
        val activeId = state.selectedOverlayLayerId ?: state.selectedLayerIds.singleOrNull()
        return LayerOperationsManager.computeMergeDownPair(state.workingSnapshot, activeId)
    }

    fun executeMergeLayers(
        context: Context,
        targetIds: Set<String>,
        includeHidden: Boolean,
        customMergedName: String? = null,
        onComplete: ((Boolean) -> Unit)? = null
    ) {
        val state = _uiState.value
        val snap = state.workingSnapshot
        val renderedBmp = state.renderedBitmap ?: state.originalPreviewBitmap
        if (targetIds.size < 2 || renderedBmp == null) {
            onComplete?.invoke(false)
            return
        }

        viewModelScope.launch {
            val nextSnap = withContext(Dispatchers.Default) {
                LayerOperationsManager.mergeSelectedLayers(
                    context = context.applicationContext,
                    snapshot = snap,
                    selectedIds = targetIds,
                    canvasWidth = renderedBmp.width,
                    canvasHeight = renderedBmp.height,
                    includeHiddenSelected = includeHidden,
                    customMergedName = customMergedName
                )
            }
            if (nextSnap == null) {
                onComplete?.invoke(false)
                return@launch
            }
            val newMergedId = nextSnap.mergedLayers.lastOrNull()?.id
            commitLayerSnapshot(
                nextSnap = nextSnap,
                selectedOverlayId = newMergedId ?: state.selectedOverlayLayerId,
                selectedLayerIds = emptySet()
            )
            onComplete?.invoke(true)
        }
    }

    fun executeFlattenImage(context: Context, onComplete: ((Boolean) -> Unit)? = null) {
        val state = _uiState.value
        if (!state.hasImage) {
            onComplete?.invoke(false)
            return
        }
        val appCtx = context.applicationContext
        val snap = state.workingSnapshot
        val previewFallback = state.originalPreviewBitmap

        viewModelScope.launch {
            val flattenedSnap = withContext(Dispatchers.IO) {
                val fullRes = if (state.isBlankProject && sourceUri == null && sourceDrawableRes == null && cachedSourceFilePath == null) {
                    ImageLoaderHelper.createBlankCanvasBitmap(
                        targetWidth = state.originalWidth,
                        targetHeight = state.originalHeight,
                        backgroundColor = state.canvasBackgroundColor,
                        maxDimCap = 4096
                    )
                } else {
                    ImageLoaderHelper.loadFullResolution(
                        context = appCtx,
                        uri = sourceUri,
                        drawableRes = sourceDrawableRes,
                        cachedFilePath = cachedSourceFilePath
                    ).getOrNull()
                }
                val sourceForFlatten = fullRes ?: previewFallback ?: return@withContext null
                try {
                    LayerOperationsManager.flattenProjectSnapshot(appCtx, snap, sourceForFlatten)
                } finally {
                    if (fullRes != null && !fullRes.isRecycled) {
                        fullRes.recycle()
                    }
                }
            }
            if (flattenedSnap == null) {
                onComplete?.invoke(false)
                return@launch
            }
            commitLayerSnapshot(
                nextSnap = flattenedSnap,
                selectedOverlayId = EditorLayerItem.LAYER_MAIN_IMAGE_ID,
                selectedLayerIds = emptySet(),
                needsBitmapRender = true
            )
            onComplete?.invoke(true)
        }
    }

    fun exportSingleSelectedLayer(context: Context, layerId: String, fileName: String) {
        val state = _uiState.value
        _uiState.update { it.copy(exportStatus = ExportStatus.Exporting) }
        viewModelScope.launch {
            val res = ImageExportManager.exportSingleLayer(
                context = context.applicationContext,
                snapshot = state.workingSnapshot,
                layerId = layerId,
                rawFileName = fileName
            )
            res.onSuccess { exportResult ->
                _uiState.update { it.copy(exportStatus = ExportStatus.Success(exportResult)) }
            }.onFailure { err ->
                _uiState.update { it.copy(exportStatus = ExportStatus.Error(err.message ?: "Layer export failed")) }
            }
        }
    }

    // --- Export ---

    fun exportFullResolution(
        context: Context,
        format: ExportFormat,
        quality: Int,
        fileName: String
    ) {
        if (_uiState.value.activeTool != null) {
            closeActiveToolPanel(commit = true)
        }
        val state = _uiState.value
        if (!state.hasImage) return

        _uiState.update { it.copy(exportStatus = ExportStatus.Exporting) }
        viewModelScope.launch {
            val result = ImageExportManager.exportFullResolution(
                context = context.applicationContext,
                sourceUri = sourceUri,
                sourceDrawableRes = sourceDrawableRes,
                cachedSourceFilePath = cachedSourceFilePath,
                snapshot = state.committedSnapshot,
                format = format,
                quality = quality,
                rawFileName = fileName,
                isBlankProject = state.isBlankProject,
                blankWidth = state.originalWidth,
                blankHeight = state.originalHeight,
                blankBackgroundColor = state.canvasBackgroundColor
            )
            result.onSuccess { exportResult ->
                EditorSessionManager.markExportedClean()
                _uiState.update {
                    it.copy(
                        isExportedClean = true,
                        exportStatus = ExportStatus.Success(exportResult)
                    )
                }
            }.onFailure { err ->
                _uiState.update {
                    it.copy(
                        exportStatus = ExportStatus.Error(err.message ?: "Unknown export error")
                    )
                }
            }
        }
    }

    fun resetExportStatus() {
        _uiState.update { it.copy(exportStatus = ExportStatus.Idle) }
    }

    fun syncExportedClean() {
        val clean = EditorSessionManager.getActiveDocument()?.isExportedClean ?: false
        _uiState.update { it.copy(isExportedClean = clean) }
    }

    // --- Internal Rendering ---

    private fun scheduleRender(immediate: Boolean) {
        val source = _uiState.value.originalPreviewBitmap ?: return
        if (source.isRecycled) return
        renderJob?.cancel()
        renderJob = viewModelScope.launch {
            if (!immediate) {
                delay(24)
            }
            val currentState = _uiState.value
            val snapshotToRender = currentState.workingSnapshot
            val includeCrop = currentState.activeTool != EditorToolType.CROP

            val rendered = withContext(Dispatchers.Default) {
                ImageRenderPipeline.render(
                    source = source,
                    snapshot = snapshotToRender,
                    includeCrop = includeCrop,
                    context = null,
                    includeOverlays = false
                )
            }
            _uiState.update { it.copy(renderedBitmap = rendered) }
        }
    }

    private fun generateFilterThumbnails(preview: Bitmap) {
        if (preview.isRecycled) return
        filterThumbJob?.cancel()
        filterThumbJob = viewModelScope.launch(Dispatchers.Default) {
            val thumbs = FilterPreset.entries.map { preset ->
                FilterPreviewItem(
                    preset = preset,
                    thumbnail = ImageFilterManager.generateThumbnail(preview, preset)
                )
            }
            _uiState.update { it.copy(filterThumbnails = thumbs) }
        }
    }

    private fun generateEffectThumbnails(preview: Bitmap) {
        if (preview.isRecycled) return
        effectThumbJob?.cancel()
        effectThumbJob = viewModelScope.launch(Dispatchers.Default) {
            val map = linkedMapOf<VisualEffectType, Bitmap>()
            VisualEffectType.entries.forEach { fx ->
                if (!preview.isRecycled) {
                    map[fx] = EffectRenderer.generateEffectThumbnail(preview, fx)
                }
            }
            _uiState.update { it.copy(effectThumbnails = map) }
        }
    }

    override fun onCleared() {
        super.onCleared()
        renderJob?.cancel()
        filterThumbJob?.cancel()
        effectThumbJob?.cancel()
        _uiState.value.filterThumbnails.forEach { item ->
            val thumb = item.thumbnail
            if (thumb != null && !thumb.isRecycled) {
                thumb.recycle()
            }
        }
        _uiState.value.effectThumbnails.values.forEach { thumb ->
            if (!thumb.isRecycled) thumb.recycle()
        }
    }
}
