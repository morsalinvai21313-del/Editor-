package com.pixora.studio.editors

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.net.Uri
import androidx.annotation.DrawableRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.pixora.studio.R
import com.pixora.studio.editors.background.BackgroundAssetItem
import com.pixora.studio.editors.background.BackgroundCatalog
import com.pixora.studio.editors.stickers.StickerAsset
import com.pixora.studio.editors.stickers.StickerLibraryRepository
import com.pixora.studio.managers.ColorStudioManager
import com.pixora.studio.managers.EditorHistoryManager
import com.pixora.studio.managers.EditorSessionManager
import com.pixora.studio.editors.typography.FontDescriptor
import com.pixora.studio.editors.typography.FontFilterTab
import com.pixora.studio.editors.typography.FontManager
import com.pixora.studio.managers.ImageAdjustmentManager
import com.pixora.studio.exporting.ImageExportManager
import com.pixora.studio.managers.ImageFilterManager
import com.pixora.studio.importing.ImageLoaderHelper
import com.pixora.studio.rendering.ImageOverlayRenderer
import com.pixora.studio.importing.ImagePermissionException
import com.pixora.studio.rendering.ImageRenderPipeline
import com.pixora.studio.managers.ImageTransformManager
import com.pixora.studio.editors.layers.LayerOperationsManager
import com.pixora.studio.editors.layers.LayerZOrderAction
import com.pixora.studio.editors.canvas.MultiObjectTransformEngine
import com.pixora.studio.editors.canvas.ObjectAlignmentAction
import com.pixora.studio.editors.canvas.ObjectAlignmentManager
import com.pixora.studio.editors.canvas.ObjectTransformInfo
import com.pixora.studio.editors.canvas.ObjectTransformManager
import com.pixora.studio.storage.PixoraProjectRepository
import com.pixora.studio.editors.shapes.SvgVectorCodec
import com.pixora.studio.editors.shapes.VectorPathEngine
import com.pixora.studio.models.AdjustmentState
import com.pixora.studio.models.AdjustmentType
import com.pixora.studio.models.AppliedEffectNode
import com.pixora.studio.models.BackgroundGradientPreset
import com.pixora.studio.models.BackgroundGradientStop
import com.pixora.studio.models.BackgroundGradientType
import com.pixora.studio.models.BackgroundMode
import com.pixora.studio.models.BackgroundScaleMode
import com.pixora.studio.models.BackgroundState
import com.pixora.studio.models.BackgroundTextureConfig
import com.pixora.studio.models.CanvasGuide
import com.pixora.studio.models.ContextualToolbarResolver
import com.pixora.studio.models.CropAspectRatio
import com.pixora.studio.models.CustomFilterPreset
import com.pixora.studio.models.EditorDocument
import com.pixora.studio.models.EditorLayerItem
import com.pixora.studio.models.EditorSnapshot
import com.pixora.studio.models.EditorToolType
import com.pixora.studio.models.GridSettings
import com.pixora.studio.models.GuideOrientation
import com.pixora.studio.models.RulerGuideSettings
import com.pixora.studio.models.SnapSettings
import com.pixora.studio.models.ResolvedContextualToolbar
import com.pixora.studio.models.EffectMaskConfig
import com.pixora.studio.models.EffectParams
import com.pixora.studio.models.EffectType
import com.pixora.studio.models.EffectsState
import com.pixora.studio.models.ExportFormat
import com.pixora.studio.models.ExportResult
import com.pixora.studio.models.FilterPreset
import com.pixora.studio.models.FilterState
import com.pixora.studio.models.FramePresetDefinition
import com.pixora.studio.models.GradientType
import com.pixora.studio.models.ImageOverlayLayer
import com.pixora.studio.models.LayerBlendMode
import com.pixora.studio.models.LayerGroup
import com.pixora.studio.models.LayerLockMode
import com.pixora.studio.models.MaskGradientMode
import com.pixora.studio.models.MaskStroke
import com.pixora.studio.models.MaskToolMode
import com.pixora.studio.models.MergedOverlayLayer
import com.pixora.studio.models.NormalizedRect
import com.pixora.studio.models.OutlinePlacement
import com.pixora.studio.models.PixoraProjectConfig
import com.pixora.studio.models.PixoraProjectDocument
import com.pixora.studio.models.SavedBackgroundPreset
import com.pixora.studio.models.ShapeBooleanOp
import com.pixora.studio.models.ShapeEmbossStyle
import com.pixora.studio.models.ShapeGlowStyle
import com.pixora.studio.models.ShapeOverlayLayer
import com.pixora.studio.models.ShapeType
import com.pixora.studio.models.StickerColorAdjustment
import com.pixora.studio.models.StickerFrameStyle
import com.pixora.studio.models.StickerLibraryAsset
import com.pixora.studio.models.StickerOverlayLayer
import com.pixora.studio.models.StrokeAlignment
import com.pixora.studio.models.Text3DStyle
import com.pixora.studio.models.TextAlignOption
import com.pixora.studio.models.TextBackgroundStyle
import com.pixora.studio.models.TextCurveStyle
import com.pixora.studio.models.TextEmbossStyle
import com.pixora.studio.models.TextGlowStyle
import com.pixora.studio.models.TextGradientConfig
import com.pixora.studio.models.TextOutlineStyle
import com.pixora.studio.models.TextOverlayLayer
import com.pixora.studio.models.TextPathPoint
import com.pixora.studio.models.TextShadowMode
import com.pixora.studio.models.TextShadowStyle
import com.pixora.studio.models.TextStrokeLayer
import com.pixora.studio.models.TextTransformMode
import com.pixora.studio.models.TextVerticalAlign
import com.pixora.studio.models.TransformState
import com.pixora.studio.models.VectorToolMode
import com.pixora.studio.models.VisualEffectCategory
import com.pixora.studio.models.VisualEffectType
import com.pixora.studio.managers.EffectHistoryManager
import com.pixora.studio.editors.effects.EffectRenderer
import com.pixora.studio.adapters.FilterPreviewItem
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
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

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
    val cropPreviewBitmap: Bitmap? = null,
    val activeTool: EditorToolType? = null,
    val selectedAdjustment: AdjustmentType = AdjustmentType.BRIGHTNESS,
    val selectedEffect: EffectType = EffectType.BLUR,
    val selectedOverlayLayerId: String? = null,
    val selectedLayerIds: Set<String> = emptySet(),
    val isMultiSelectMode: Boolean = false,
    val selectedGuideId: String? = null,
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
    val customFilterPresets: List<CustomFilterPreset> = emptyList(),
    val activeEffectNodeId: String? = null,
    val fxTargetLayerId: String? = null,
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
        get() = hasImage &&
            isBlankProject &&
            !workingSnapshot.hasOverlays()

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

    fun hasEditableRasterSelection(): Boolean {
        val id = selectedOverlayLayerId ?: return false
        if (workingSnapshot.getOverlayLockMode(id).blocksEdit()) return false
        return workingSnapshot.findImageOverlay(id) != null || workingSnapshot.findMergedLayer(id) != null
    }

    fun selectedImageOrMergedAdjustments(): AdjustmentState? {
        val id = selectedOverlayLayerId ?: return null
        return workingSnapshot.findImageOverlay(id)?.adjustments
            ?: workingSnapshot.findMergedLayer(id)?.adjustments
    }

    fun selectedImageOrMergedFilter(): FilterState? {
        val id = selectedOverlayLayerId ?: return null
        return workingSnapshot.findImageOverlay(id)?.filter
            ?: workingSnapshot.findMergedLayer(id)?.filter
    }

    fun selectedImageOrMergedCropAndStraighten(): Pair<NormalizedRect, Float>? {
        val id = selectedOverlayLayerId ?: return null
        workingSnapshot.findImageOverlay(id)?.let { return it.cropRect to it.straightenDegrees }
        workingSnapshot.findMergedLayer(id)?.let { return it.cropRect to it.straightenDegrees }
        return null
    }

    fun selectedImageOrMergedShadow(): TextShadowStyle? {
        val id = selectedOverlayLayerId ?: return null
        return workingSnapshot.findImageOverlay(id)?.shadow
            ?: workingSnapshot.findMergedLayer(id)?.shadow
    }

    fun selectedRotateFlipInfo(): Triple<Float, Boolean, Boolean>? {
        fun leafFlipState(id: String): Pair<Boolean, Boolean>? {
            workingSnapshot.findImageOverlay(id)?.let { return it.flipHorizontal to it.flipVertical }
            workingSnapshot.findMergedLayer(id)?.let { return it.flipHorizontal to it.flipVertical }
            workingSnapshot.findStickerLayer(id)?.let { return it.flipHorizontal to it.flipVertical }
            workingSnapshot.findTextLayer(id)?.let { return it.flipHorizontal to it.flipVertical }
            workingSnapshot.findShapeLayer(id)?.let { return it.flipHorizontal to it.flipVertical }
            return null
        }

        val validMulti = validMultiSelectionIds()
        if (validMulti.size >= 2) {
            val leaves = MultiObjectTransformEngine.expandToLeafOverlayIds(workingSnapshot, validMulti)
            val flipStates = leaves.mapNotNull { leafFlipState(it) }
            if (flipStates.isEmpty()) return null
            return Triple(0f, flipStates.all { it.first }, flipStates.all { it.second })
        }

        val id = selectedOverlayLayerId ?: return null
        workingSnapshot.findGroup(id)?.let { grp ->
            val leaves = workingSnapshot.getGroupChildIds(grp.id)
            val flipStates = leaves.mapNotNull { leafFlipState(it) }
            val allH = flipStates.isNotEmpty() && flipStates.all { it.first }
            val allV = flipStates.isNotEmpty() && flipStates.all { it.second }
            return Triple(grp.rotationDegrees, allH, allV)
        }
        workingSnapshot.findImageOverlay(id)?.let { return Triple(it.rotationDegrees, it.flipHorizontal, it.flipVertical) }
        workingSnapshot.findMergedLayer(id)?.let { return Triple(it.rotationDegrees, it.flipHorizontal, it.flipVertical) }
        workingSnapshot.findStickerLayer(id)?.let { return Triple(it.rotationDegrees, it.flipHorizontal, it.flipVertical) }
        workingSnapshot.findTextLayer(id)?.let { return Triple(it.rotationDegrees, it.flipHorizontal, it.flipVertical) }
        workingSnapshot.findShapeLayer(id)?.let { return Triple(it.rotationDegrees, it.flipHorizontal, it.flipVertical) }
        return null
    }

    fun resolvedContextualToolbar(): ResolvedContextualToolbar =
        ContextualToolbarResolver.resolve(this)

    fun activeEffectNode(): AppliedEffectNode? =
        workingSnapshot.effectStack.firstOrNull { it.id == activeEffectNodeId }

    fun validMultiSelectionIds(): Set<String> =
        selectedLayerIds.filter { workingSnapshot.hasOverlayOrGroupId(it) }.toSet()

    fun selectedTransformTargetId(): String? {
        val validMulti = validMultiSelectionIds()
        if (validMulti.size >= 2) return validMulti.first()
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

    fun selectedTransformInfo(): ObjectTransformInfo? {
        val cw = originalWidth.takeIf { it > 0 } ?: 1080
        val ch = originalHeight.takeIf { it > 0 } ?: 1080
        val validMulti = validMultiSelectionIds()
        if (validMulti.size >= 2) {
            return MultiObjectTransformEngine.getSelectionTransformInfo(workingSnapshot, validMulti, cw, ch)
        }
        val id = selectedOverlayLayerId ?: return null
        return ObjectTransformManager.getTransformInfo(workingSnapshot, id, cw, ch)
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
    private var cropPreviewJob: Job? = null
    private var filterThumbJob: Job? = null
    private var effectThumbJob: Job? = null
    private var autoSaveJob: Job? = null
    private var appContextRef: Context? = null
    private var lastThumbnailKey: String? = null
    private var panelBaselineSnapshot: EditorSnapshot = EditorSnapshot()
    private var directDragBaselineSnapshot: EditorSnapshot? = null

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
            val appCtx = context.applicationContext
            val result = ImageLoaderHelper.loadOriginalResolutionData(appCtx, uri, drawableRes)
            result.onSuccess { loaded ->
                val imgPath = withContext(Dispatchers.IO) {
                    val path = ImageLoaderHelper.cacheBitmapAsOverlayPng(appCtx, loaded.previewBitmap)
                    if (!loaded.previewBitmap.isRecycled) {
                        loaded.previewBitmap.recycle()
                    }
                    path
                }
                val docBitmap = ImageLoaderHelper.createBlankCanvasBitmap(
                    targetWidth = loaded.originalWidth,
                    targetHeight = loaded.originalHeight,
                    backgroundColor = Color.TRANSPARENT
                )
                val initialLayers = if (imgPath != null) {
                    val shortSide = min(loaded.originalWidth, loaded.originalHeight).toFloat().coerceAtLeast(1f)
                    listOf(
                        ImageOverlayLayer(
                            id = "img_${UUID.randomUUID()}",
                            customName = "Photo",
                            cachedImagePath = imgPath,
                            x = 0.5f,
                            y = 0.5f,
                            widthRatio = (loaded.originalWidth.toFloat() / shortSide).coerceIn(0.06f, 4f),
                            heightRatio = (loaded.originalHeight.toFloat() / shortSide).coerceIn(0.06f, 4f),
                            aspectLocked = true
                        )
                    )
                } else {
                    emptyList()
                }
                val initialSnap = EditorSnapshot(
                    background = BackgroundState(mode = BackgroundMode.TRANSPARENT, solidColor = Color.TRANSPARENT),
                    imageOverlays = initialLayers,
                    overlayOrder = initialLayers.map { it.id }
                )
                val doc = EditorSessionManager.startNewDocument(
                    sourceUri = null,
                    sourceDrawableRes = null,
                    cachedSourceFilePath = null,
                    originalWidth = loaded.originalWidth,
                    originalHeight = loaded.originalHeight,
                    hasAlpha = true,
                    previewBitmap = docBitmap,
                    projectName = "Photo Project",
                    initialSnapshot = initialSnap,
                    isBlankProject = true,
                    canvasBackgroundColor = Color.TRANSPARENT,
                    isTransparentCanvas = true,
                    openedOriginUri = uri,
                    openedOriginDrawableRes = drawableRes
                )
                sourceUri = null
                sourceDrawableRes = null
                cachedSourceFilePath = doc.cachedSourceFilePath
                historyManager = doc.historyManager
                panelBaselineSnapshot = doc.snapshot
                val firstLayerId = initialLayers.firstOrNull()?.id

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
                        selectedOverlayLayerId = firstLayerId,
                        fxTargetLayerId = firstLayerId,
                        selectedLayerIds = emptySet(),
                        canUndo = false,
                        canRedo = false,
                        isExportedClean = true,
                        customFilterPresets = ImageFilterManager.getCustomPresets(appCtx)
                    )
                }
                refreshThumbnailsForSelection(force = true)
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
        val appCtx = context.applicationContext
        appContextRef = appCtx
        ColorStudioManager.ensureLoaded(appCtx)
        FontManager.ensureLoaded(appCtx)
        StickerLibraryRepository.ensureLoaded(appCtx)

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
                fxTargetLayerId = null,
                selectedLayerIds = emptySet(),
                activeEffectNodeId = null,
                activeTool = null,
                isEyedropperActive = false,
                isMaskEditing = false,
                canUndo = false,
                canRedo = false,
                isExportedClean = true,
                customFilterPresets = ImageFilterManager.getCustomPresets(appCtx)
            )
        }
        refreshThumbnailsForSelection(force = true)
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
        refreshThumbnailsForSelection(force = true)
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

            val firstSel = doc.snapshot.effectiveOverlayOrder().lastOrNull()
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
                    selectedOverlayLayerId = firstSel,
                    fxTargetLayerId = firstSel,
                    selectedLayerIds = emptySet(),
                    activeEffectNodeId = doc.snapshot.effectStack.lastOrNull()?.id,
                    canUndo = false,
                    canRedo = false,
                    isExportedClean = true,
                    customFilterPresets = ImageFilterManager.getCustomPresets(appCtx)
                )
            }
            refreshThumbnailsForSelection(force = true)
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
            val preservedSel = it.selectedOverlayLayerId?.takeIf { id -> doc.snapshot.hasOverlayOrGroupId(id) }
                ?: doc.snapshot.effectiveOverlayOrder().lastOrNull()
            val preservedFx = it.fxTargetLayerId?.takeIf { id -> doc.snapshot.hasOverlayOrGroupId(id) }
                ?: preservedSel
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
                selectedOverlayLayerId = preservedSel,
                fxTargetLayerId = preservedFx,
                canUndo = historyManager.canUndo(),
                canRedo = historyManager.canRedo(),
                isExportedClean = doc.isExportedClean,
                customFilterPresets = ImageFilterManager.getCustomPresets(appContextRef)
            )
        }
        refreshThumbnailsForSelection(force = true)
        scheduleRender(immediate = true)
        if (initialTool != null) {
            selectTool(initialTool)
        }
    }

    private fun resolveValidTargetLayerId(state: EditorUiState, snap: EditorSnapshot): String? {
        val sel = state.selectedOverlayLayerId
        if (sel != null && snap.hasOverlayOrGroupId(sel) && !snap.getOverlayLockMode(sel).blocksEdit()) {
            return sel
        }
        val fx = state.fxTargetLayerId
        if (fx != null && snap.hasOverlayOrGroupId(fx) && !snap.getOverlayLockMode(fx).blocksEdit()) {
            return fx
        }
        return sel?.takeIf { snap.hasOverlayOrGroupId(it) }
            ?: fx?.takeIf { snap.hasOverlayOrGroupId(it) }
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
                val resolvedTarget = resolveValidTargetLayerId(_uiState.value, currentCommitted)
                val blurNode = state.activeEffectNodeId
                    ?.let { id ->
                        currentCommitted.effectStack.firstOrNull {
                            it.id == id &&
                                it.type.category == VisualEffectCategory.BLUR &&
                                (resolvedTarget == null || it.targetLayerId == resolvedTarget)
                        }
                    }
                    ?: resolvedTarget?.let { tId ->
                        currentCommitted.effectStack.lastOrNull { fx ->
                            fx.targetLayerId == tId && fx.type.category == VisualEffectCategory.BLUR
                        }
                    }
                _uiState.update {
                    it.copy(
                        activeTool = EditorToolType.BLUR,
                        selectedEffect = EffectType.BLUR,
                        effectBrowseCategory = VisualEffectCategory.BLUR,
                        fxTargetLayerId = resolvedTarget,
                        activeEffectNodeId = blurNode?.id,
                        isMaskEditing = false,
                        isEyedropperActive = false,
                        workingSnapshot = currentCommitted
                    )
                }
            }
            EditorToolType.EFFECTS -> {
                val resolvedTarget = resolveValidTargetLayerId(_uiState.value, currentCommitted)
                val preserved = state.activeEffectNodeId
                    ?.let { id -> currentCommitted.effectStack.firstOrNull { it.id == id } }
                    ?.takeIf {
                        currentCommitted.hasOverlayOrGroupId(it.targetLayerId) &&
                            (resolvedTarget == null || it.targetLayerId == resolvedTarget)
                    }
                    ?: resolvedTarget?.let { tId -> currentCommitted.effectStack.lastOrNull { it.targetLayerId == tId } }
                _uiState.update {
                    it.copy(
                        activeTool = EditorToolType.EFFECTS,
                        effectBrowseCategory = null,
                        fxTargetLayerId = preserved?.targetLayerId ?: resolvedTarget,
                        activeEffectNodeId = preserved?.id,
                        isMaskEditing = false,
                        isEyedropperActive = false,
                        workingSnapshot = currentCommitted
                    )
                }
                refreshThumbnailsForSelection()
            }
            EditorToolType.CROP -> {
                val selectedGroupChildren = state.selectedOverlayLayerId
                    ?.takeIf { currentCommitted.findGroup(it) != null }
                    ?.let { gid -> currentCommitted.getGroupChildIds(gid).toSet() }
                val targetRasterId = state.selectedOverlayLayerId?.takeIf {
                    currentCommitted.findImageOverlay(it) != null || currentCommitted.findMergedLayer(it) != null
                } ?: selectedGroupChildren?.let { children ->
                    currentCommitted.effectiveOverlayOrder().asReversed().firstOrNull { id ->
                        id in children &&
                            (currentCommitted.findImageOverlay(id) != null || currentCommitted.findMergedLayer(id) != null) &&
                            !currentCommitted.getOverlayLockMode(id).blocksEdit()
                    } ?: currentCommitted.effectiveOverlayOrder().asReversed().firstOrNull { id ->
                        id in children &&
                            (currentCommitted.findImageOverlay(id) != null || currentCommitted.findMergedLayer(id) != null)
                    }
                } ?: currentCommitted.effectiveOverlayOrder().asReversed().firstOrNull { id ->
                    (currentCommitted.findImageOverlay(id) != null || currentCommitted.findMergedLayer(id) != null) &&
                        !currentCommitted.getOverlayLockMode(id).blocksEdit()
                } ?: currentCommitted.effectiveOverlayOrder().asReversed().firstOrNull { id ->
                    currentCommitted.findImageOverlay(id) != null || currentCommitted.findMergedLayer(id) != null
                }
                _uiState.update {
                    it.copy(
                        activeTool = EditorToolType.CROP,
                        selectedOverlayLayerId = targetRasterId ?: it.selectedOverlayLayerId,
                        cropPreviewBitmap = null,
                        isEyedropperActive = false,
                        workingSnapshot = currentCommitted
                    )
                }
                refreshCropPreviewBitmap()
                scheduleRender(immediate = true)
            }
            EditorToolType.TEXT -> {
                // Part 1 & 2: Opening Text Studio must NEVER auto-create a layer.
                val preservedTextId = state.selectedOverlayLayerId
                    ?.takeIf { currentCommitted.findTextLayer(it) != null }
                    ?: currentCommitted.textLayers.lastOrNull()?.id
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
                val firstStickerId = state.selectedOverlayLayerId
                    ?.takeIf { currentCommitted.findStickerLayer(it) != null }
                    ?: currentCommitted.stickerLayers.lastOrNull()?.id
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
                val multiValid = state.selectedLayerIds.filter { currentCommitted.hasOverlayOrGroupId(it) }.toSet()
                val curSel = state.selectedOverlayLayerId
                val validTarget = when {
                    multiValid.size >= 2 -> curSel?.takeIf { it in multiValid } ?: multiValid.first()
                    curSel != null && ObjectTransformManager.getTransformInfo(currentCommitted, curSel) != null -> curSel
                    else -> currentCommitted.effectiveOverlayOrder().lastOrNull()
                }
                _uiState.update {
                    it.copy(
                        activeTool = EditorToolType.TRANSFORM,
                        isEyedropperActive = false,
                        vectorToolMode = VectorToolMode.NONE,
                        selectedOverlayLayerId = validTarget,
                        selectedLayerIds = if (multiValid.size >= 2) multiValid else it.selectedLayerIds,
                        workingSnapshot = currentCommitted
                    )
                }
            }
            EditorToolType.ALIGN_DISTRIBUTE -> {
                val multiValid = state.selectedLayerIds.filter { currentCommitted.hasOverlayOrGroupId(it) }.toSet()
                val curSel = state.selectedOverlayLayerId
                val validTarget = when {
                    multiValid.size >= 2 -> curSel?.takeIf { it in multiValid } ?: multiValid.first()
                    curSel != null && currentCommitted.hasOverlayOrGroupId(curSel) -> curSel
                    else -> currentCommitted.effectiveOverlayOrder().lastOrNull()
                }
                _uiState.update {
                    it.copy(
                        activeTool = EditorToolType.ALIGN_DISTRIBUTE,
                        isEyedropperActive = false,
                        vectorToolMode = VectorToolMode.NONE,
                        selectedOverlayLayerId = validTarget,
                        selectedLayerIds = if (multiValid.size >= 2) multiValid else it.selectedLayerIds,
                        workingSnapshot = currentCommitted
                    )
                }
            }
            EditorToolType.CANVAS_GUIDES -> {
                _uiState.update {
                    it.copy(
                        activeTool = EditorToolType.CANVAS_GUIDES,
                        isEyedropperActive = false,
                        vectorToolMode = VectorToolMode.NONE,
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
                if (tool == EditorToolType.FILTERS) {
                    refreshThumbnailsForSelection()
                }
            }
        }
    }

    fun closeActiveToolPanel(commit: Boolean) {
        val state = _uiState.value
        val active = state.activeTool ?: return

        if (commit) {
            var updated = state.workingSnapshot
            if (active == EditorToolType.CROP) {
                updated = applyProportionalCropDimensions(panelBaselineSnapshot, updated, state.selectedOverlayLayerId, state)
            }
            if (updated != panelBaselineSnapshot) {
                historyManager.recordState(panelBaselineSnapshot, updated)
                EditorSessionManager.updateActiveSnapshot(updated, markDirty = true)
            }
            val nextTargetFxId = state.fxTargetLayerId?.takeIf { fid -> updated.hasOverlayOrGroupId(fid) }
                ?: state.selectedOverlayLayerId?.takeIf { sid -> updated.hasOverlayOrGroupId(sid) }
            val preservedActiveId = state.activeEffectNodeId
                ?.takeIf { id ->
                    updated.effectStack.any {
                        it.id == id && (nextTargetFxId == null || it.targetLayerId == nextTargetFxId)
                    }
                }
                ?: nextTargetFxId?.let { tid -> updated.effectStack.lastOrNull { it.targetLayerId == tid }?.id }
            val nextTransparent = updated.background.isTransparent()
            val nextBgColor = if (updated.background.mode == BackgroundMode.SOLID ||
                updated.background.mode == BackgroundMode.CUSTOM_COLOR
            ) {
                updated.background.solidColor
            } else {
                Color.TRANSPARENT
            }
            _uiState.update {
                it.copy(
                    activeTool = null,
                    isEyedropperActive = false,
                    isMaskEditing = false,
                    vectorToolMode = VectorToolMode.NONE,
                    selectedVectorPointIndex = null,
                    cropPreviewBitmap = null,
                    committedSnapshot = updated,
                    workingSnapshot = updated,
                    activeEffectNodeId = preservedActiveId,
                    fxTargetLayerId = nextTargetFxId,
                    isTransparentCanvas = nextTransparent,
                    canvasBackgroundColor = nextBgColor,
                    hasAlpha = nextTransparent,
                    canUndo = historyManager.canUndo(),
                    canRedo = historyManager.canRedo(),
                    isExportedClean = if (updated != panelBaselineSnapshot) false else it.isExportedClean
                )
            }
            if (updated != panelBaselineSnapshot) {
                scheduleAutoSaveDraft()
                if (active == EditorToolType.CROP || active == EditorToolType.ADJUST || active == EditorToolType.FILTERS) {
                    refreshThumbnailsForSelection(force = true)
                }
            }
        } else {
            val baseTargetFxId = state.fxTargetLayerId?.takeIf { fid -> panelBaselineSnapshot.hasOverlayOrGroupId(fid) }
                ?: state.selectedOverlayLayerId?.takeIf { sid -> panelBaselineSnapshot.hasOverlayOrGroupId(sid) }
            val preservedActiveId = state.activeEffectNodeId
                ?.takeIf { id ->
                    panelBaselineSnapshot.effectStack.any {
                        it.id == id && (baseTargetFxId == null || it.targetLayerId == baseTargetFxId)
                    }
                }
                ?: baseTargetFxId?.let { tid -> panelBaselineSnapshot.effectStack.lastOrNull { it.targetLayerId == tid }?.id }
            val baseBg = panelBaselineSnapshot.background
            val baseTransparent = baseBg.isTransparent()
            val baseBgColor = if (baseBg.mode == BackgroundMode.SOLID || baseBg.mode == BackgroundMode.CUSTOM_COLOR) {
                baseBg.solidColor
            } else {
                Color.TRANSPARENT
            }
            _uiState.update {
                it.copy(
                    activeTool = null,
                    isEyedropperActive = false,
                    isMaskEditing = false,
                    vectorToolMode = VectorToolMode.NONE,
                    selectedVectorPointIndex = null,
                    cropPreviewBitmap = null,
                    workingSnapshot = panelBaselineSnapshot,
                    committedSnapshot = panelBaselineSnapshot,
                    activeEffectNodeId = preservedActiveId,
                    fxTargetLayerId = baseTargetFxId,
                    isTransparentCanvas = baseTransparent,
                    canvasBackgroundColor = baseBgColor,
                    hasAlpha = baseTransparent
                )
            }
        }

        if (active == EditorToolType.CROP || active == EditorToolType.BACKGROUND || !commit) {
            scheduleRender(immediate = true)
        }
    }

    private fun revertPendingWorkingStateSilently() {
        val active = _uiState.value.activeTool
        val baseBg = panelBaselineSnapshot.background
        val baseTransparent = baseBg.isTransparent()
        val baseBgColor = if (baseBg.mode == BackgroundMode.SOLID || baseBg.mode == BackgroundMode.CUSTOM_COLOR) {
            baseBg.solidColor
        } else {
            Color.TRANSPARENT
        }
        _uiState.update {
            val baseTargetFxId = it.fxTargetLayerId?.takeIf { fid -> panelBaselineSnapshot.hasOverlayOrGroupId(fid) }
                ?: it.selectedOverlayLayerId?.takeIf { sid -> panelBaselineSnapshot.hasOverlayOrGroupId(sid) }
            it.copy(
                activeTool = null,
                isEyedropperActive = false,
                isMaskEditing = false,
                vectorToolMode = VectorToolMode.NONE,
                selectedVectorPointIndex = null,
                cropPreviewBitmap = null,
                workingSnapshot = panelBaselineSnapshot,
                committedSnapshot = panelBaselineSnapshot,
                fxTargetLayerId = baseTargetFxId,
                activeEffectNodeId = baseTargetFxId?.let { tid ->
                    panelBaselineSnapshot.effectStack.lastOrNull { fx -> fx.targetLayerId == tid }?.id
                },
                isTransparentCanvas = baseTransparent,
                canvasBackgroundColor = baseBgColor,
                hasAlpha = baseTransparent
            )
        }
        if (active == EditorToolType.CROP || active == EditorToolType.BACKGROUND) {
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
        directDragBaselineSnapshot = null
        EditorSessionManager.updateActiveSnapshot(prev, markDirty = prev.hasChanges())
        _uiState.update { state ->
            val currentSel = state.selectedOverlayLayerId?.takeIf { prev.hasOverlayOrGroupId(it) }
            val currentMulti = state.selectedLayerIds.filter { prev.hasOverlayOrGroupId(it) }.toSet()
            val (validSel, validMulti) = if (currentSel == null && currentMulti.isEmpty()) {
                val restoredGroupId = prev.groups.lastOrNull { g ->
                    g.parentGroupId == null && currentCommitted.findGroup(g.id) == null
                }?.id ?: prev.groups.lastOrNull { g ->
                    currentCommitted.findGroup(g.id) == null
                }?.id
                val restoredLeafIds = prev.effectiveOverlayOrder().filter { id ->
                    !currentCommitted.hasOverlayOrGroupId(id)
                }
                when {
                    restoredGroupId != null -> restoredGroupId to emptySet()
                    restoredLeafIds.size == 1 -> restoredLeafIds.first() to emptySet()
                    restoredLeafIds.size >= 2 -> null to restoredLeafIds.toSet()
                    else -> null to emptySet()
                }
            } else {
                currentSel to currentMulti
            }
            val validFx = state.activeEffectNodeId?.takeIf { id -> prev.effectStack.any { it.id == id } }
                ?: prev.effectStack.lastOrNull()?.id
            val nextTransparent = prev.background.isTransparent()
            val nextBgColor = if (prev.background.mode == BackgroundMode.SOLID ||
                prev.background.mode == BackgroundMode.CUSTOM_COLOR
            ) prev.background.solidColor else Color.TRANSPARENT
            state.copy(
                committedSnapshot = prev,
                workingSnapshot = prev,
                selectedOverlayLayerId = validSel,
                fxTargetLayerId = validSel ?: state.fxTargetLayerId?.takeIf { prev.hasOverlayOrGroupId(it) },
                selectedLayerIds = validMulti,
                activeEffectNodeId = validFx,
                isTransparentCanvas = nextTransparent,
                canvasBackgroundColor = nextBgColor,
                hasAlpha = nextTransparent,
                isMaskEditing = false,
                canUndo = historyManager.canUndo(),
                canRedo = historyManager.canRedo(),
                isExportedClean = !prev.hasChanges()
            )
        }
        refreshThumbnailsForSelection()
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
        directDragBaselineSnapshot = null
        EditorSessionManager.updateActiveSnapshot(next, markDirty = true)
        _uiState.update { state ->
            val currentSel = state.selectedOverlayLayerId?.takeIf { next.hasOverlayOrGroupId(it) }
            val currentMulti = state.selectedLayerIds.filter { next.hasOverlayOrGroupId(it) }.toSet()
            val (validSel, validMulti) = if (currentSel == null && currentMulti.isEmpty()) {
                val restoredGroupId = next.groups.lastOrNull { g ->
                    g.parentGroupId == null && currentCommitted.findGroup(g.id) == null
                }?.id ?: next.groups.lastOrNull { g ->
                    currentCommitted.findGroup(g.id) == null
                }?.id
                val restoredLeafIds = next.effectiveOverlayOrder().filter { id ->
                    !currentCommitted.hasOverlayOrGroupId(id)
                }
                when {
                    restoredGroupId != null -> restoredGroupId to emptySet()
                    restoredLeafIds.size == 1 -> restoredLeafIds.first() to emptySet()
                    restoredLeafIds.size >= 2 -> null to restoredLeafIds.toSet()
                    else -> null to emptySet()
                }
            } else {
                currentSel to currentMulti
            }
            val validFx = state.activeEffectNodeId?.takeIf { id -> next.effectStack.any { it.id == id } }
                ?: next.effectStack.lastOrNull()?.id
            val nextTransparent = next.background.isTransparent()
            val nextBgColor = if (next.background.mode == BackgroundMode.SOLID ||
                next.background.mode == BackgroundMode.CUSTOM_COLOR
            ) next.background.solidColor else Color.TRANSPARENT
            state.copy(
                committedSnapshot = next,
                workingSnapshot = next,
                selectedOverlayLayerId = validSel,
                fxTargetLayerId = validSel ?: state.fxTargetLayerId?.takeIf { next.hasOverlayOrGroupId(it) },
                selectedLayerIds = validMulti,
                activeEffectNodeId = validFx,
                isTransparentCanvas = nextTransparent,
                canvasBackgroundColor = nextBgColor,
                hasAlpha = nextTransparent,
                isMaskEditing = false,
                canUndo = historyManager.canUndo(),
                canRedo = historyManager.canRedo(),
                isExportedClean = false
            )
        }
        refreshThumbnailsForSelection()
        scheduleRender(immediate = true)
        scheduleAutoSaveDraft()
    }

    fun resetAllEdits() {
        val current = _uiState.value.committedSnapshot
        val clean = EditorSnapshot(background = BackgroundState(mode = BackgroundMode.TRANSPARENT, solidColor = Color.TRANSPARENT))
        if (current != clean) {
            historyManager.recordState(current, clean)
            EditorSessionManager.updateActiveSnapshot(clean, markDirty = false)
        }
        panelBaselineSnapshot = clean
        directDragBaselineSnapshot = null
        _uiState.update {
            it.copy(
                activeTool = null,
                isEyedropperActive = false,
                selectedOverlayLayerId = null,
                fxTargetLayerId = null,
                selectedLayerIds = emptySet(),
                activeEffectNodeId = null,
                cropPreviewBitmap = null,
                isTransparentCanvas = true,
                canvasBackgroundColor = Color.TRANSPARENT,
                hasAlpha = true,
                committedSnapshot = clean,
                workingSnapshot = clean,
                canUndo = historyManager.canUndo(),
                canRedo = historyManager.canRedo(),
                isExportedClean = true
            )
        }
        refreshThumbnailsForSelection(force = true)
        scheduleRender(immediate = true)
    }

    fun setComparingBefore(comparing: Boolean) {
        _uiState.update { it.copy(isComparingBefore = comparing) }
    }

    fun getBeforeComparisonSnapshot(): EditorSnapshot {
        val state = _uiState.value
        val snap = state.workingSnapshot
        if (state.activeTool != null && panelBaselineSnapshot != snap) {
            return panelBaselineSnapshot
        }
        val targetId = state.selectedOverlayLayerId
        val resetAll = targetId == null || (snap.findImageOverlay(targetId) == null && snap.findMergedLayer(targetId) == null)
        return snap.copy(
            imageOverlays = snap.imageOverlays.map { img ->
                if (resetAll || img.id == targetId) {
                    img.copy(
                        adjustments = AdjustmentState(),
                        filter = FilterState(),
                        cropRect = NormalizedRect(),
                        straightenDegrees = 0f,
                        shadow = TextShadowStyle(enabled = false)
                    )
                } else img
            },
            mergedLayers = snap.mergedLayers.map { m ->
                if (resetAll || m.id == targetId) {
                    m.copy(
                        adjustments = AdjustmentState(),
                        filter = FilterState(),
                        cropRect = NormalizedRect(),
                        straightenDegrees = 0f,
                        shadow = TextShadowStyle(enabled = false)
                    )
                } else m
            },
            effectStack = if (targetId != null && !resetAll) {
                snap.effectStack.filterNot { it.targetLayerId == targetId }
            } else {
                emptyList()
            }
        )
    }

    // --- Per-Layer Raster Helpers (Part 6 & Part 8) ---

    private inline fun updateSelectedRasterLayer(
        crossinline transformImage: (ImageOverlayLayer) -> ImageOverlayLayer,
        crossinline transformMerged: (MergedOverlayLayer) -> MergedOverlayLayer
    ): Boolean {
        var applied = false
        _uiState.update { state ->
            val targetId = state.selectedOverlayLayerId ?: return@update state
            if (state.workingSnapshot.getOverlayLockMode(targetId).blocksEdit()) return@update state
            val snap = state.workingSnapshot
            when {
                snap.findImageOverlay(targetId) != null -> {
                    applied = true
                    state.copy(
                        workingSnapshot = snap.copy(
                            imageOverlays = snap.imageOverlays.map {
                                if (it.id == targetId) transformImage(it) else it
                            }
                        )
                    )
                }
                snap.findMergedLayer(targetId) != null -> {
                    applied = true
                    state.copy(
                        workingSnapshot = snap.copy(
                            mergedLayers = snap.mergedLayers.map {
                                if (it.id == targetId) transformMerged(it) else it
                            }
                        )
                    )
                }
                else -> state
            }
        }
        return applied
    }

    // --- Adjustments ---

    fun selectAdjustmentType(type: AdjustmentType) {
        _uiState.update { it.copy(selectedAdjustment = type) }
    }

    fun updateAdjustmentValue(value: Float) {
        val type = _uiState.value.selectedAdjustment
        val updated = updateSelectedRasterLayer(
            transformImage = { it.copy(adjustments = it.adjustments.withValue(type, value)) },
            transformMerged = { it.copy(adjustments = it.adjustments.withValue(type, value)) }
        )
        if (updated) {
            commitWorkingIfIdle()
            bumpStudioRefresh()
        }
    }

    fun resetCurrentAdjustment() {
        updateAdjustmentValue(_uiState.value.selectedAdjustment.defaultValue)
    }

    fun resetAllAdjustments() {
        val updated = updateSelectedRasterLayer(
            transformImage = { it.copy(adjustments = AdjustmentState()) },
            transformMerged = { it.copy(adjustments = AdjustmentState()) }
        )
        if (updated) {
            commitWorkingIfIdle()
            bumpStudioRefresh()
        }
    }

    // --- Crop & Straighten ---

    fun cropQuarterTurnsForSelectedLayer(
        snap: EditorSnapshot = _uiState.value.workingSnapshot,
        targetId: String? = _uiState.value.selectedOverlayLayerId
    ): Int {
        if (targetId == null) return 0
        val rot = snap.findImageOverlay(targetId)?.rotationDegrees
            ?: snap.findMergedLayer(targetId)?.rotationDegrees
            ?: 0f
        return (((rot / 90f).roundToInt() * 90) % 360 + 360) % 360
    }

    private fun rawToDisplayCropRect(raw: NormalizedRect, quarterTurns: Int): NormalizedRect {
        return when (((quarterTurns % 360) + 360) % 360) {
            90 -> NormalizedRect(1f - raw.bottom, raw.left, 1f - raw.top, raw.right)
            180 -> NormalizedRect(1f - raw.right, 1f - raw.bottom, 1f - raw.left, 1f - raw.top)
            270 -> NormalizedRect(raw.top, 1f - raw.right, raw.bottom, 1f - raw.left)
            else -> raw
        }
    }

    private fun displayToRawCropRect(disp: NormalizedRect, quarterTurns: Int): NormalizedRect {
        return when (((quarterTurns % 360) + 360) % 360) {
            90 -> NormalizedRect(disp.top, 1f - disp.right, disp.bottom, 1f - disp.left)
            180 -> NormalizedRect(1f - disp.right, 1f - disp.bottom, 1f - disp.left, 1f - disp.top)
            270 -> NormalizedRect(1f - disp.bottom, disp.left, 1f - disp.top, disp.right)
            else -> disp
        }
    }

    fun getDisplayCropRectForSelectedLayer(): NormalizedRect {
        val state = _uiState.value
        val raw = state.selectedImageOrMergedCropAndStraighten()?.first ?: return NormalizedRect()
        return rawToDisplayCropRect(raw, cropQuarterTurnsForSelectedLayer(state.workingSnapshot, state.selectedOverlayLayerId))
    }

    fun updateCropRectFromDisplay(displayRect: NormalizedRect) {
        val turns = cropQuarterTurnsForSelectedLayer()
        updateCropRect(displayToRawCropRect(displayRect, turns))
    }

    fun rotateCropImage(deltaDegrees: Int) {
        val updated = updateSelectedRasterLayer(
            transformImage = { it.copy(rotationDegrees = ObjectTransformManager.wrapDegrees(it.rotationDegrees + deltaDegrees)) },
            transformMerged = { it.copy(rotationDegrees = ObjectTransformManager.wrapDegrees(it.rotationDegrees + deltaDegrees)) }
        )
        if (updated) {
            refreshCropPreviewBitmap()
            commitWorkingIfIdle()
            bumpStudioRefresh()
        }
    }

    fun selectCropAspectRatio(ratio: CropAspectRatio) {
        _uiState.update { state ->
            val targetId = state.selectedOverlayLayerId ?: return@update state
            val snap = state.workingSnapshot
            if (snap.getOverlayLockMode(targetId).blocksEdit()) return@update state
            if (snap.findImageOverlay(targetId) == null && snap.findMergedLayer(targetId) == null) return@update state

            val resolvedRatio = when {
                ratio == CropAspectRatio.ORIGINAL -> {
                    val bmp = state.cropPreviewBitmap
                    if (bmp != null && bmp.height > 0) bmp.width.toFloat() / bmp.height.toFloat() else null
                }
                else -> ratio.ratio
            }
            val displayRect = if (ratio == CropAspectRatio.FREE || ratio == CropAspectRatio.ORIGINAL) {
                NormalizedRect()
            } else if (resolvedRatio != null && resolvedRatio > 0f) {
                val previewBmp = state.cropPreviewBitmap
                val imgAspect = if (previewBmp != null && previewBmp.height > 0) {
                    previewBmp.width.toFloat() / previewBmp.height.toFloat()
                } else 1f
                // Compute normalized rect whose visual pixel ratio (w*imgW)/(h*imgH) equals resolvedRatio
                val normRatio = (resolvedRatio / imgAspect).coerceIn(0.08f, 12f)
                val w: Float
                val h: Float
                if (normRatio >= 1f) {
                    w = 0.90f
                    h = (w / normRatio).coerceIn(0.08f, 0.90f)
                } else {
                    h = 0.90f
                    w = (h * normRatio).coerceIn(0.08f, 0.90f)
                }
                NormalizedRect(0.5f - w * 0.5f, 0.5f - h * 0.5f, 0.5f + w * 0.5f, 0.5f + h * 0.5f)
            } else {
                NormalizedRect()
            }
            val turns = cropQuarterTurnsForSelectedLayer(snap, targetId)
            val nextRect = displayToRawCropRect(displayRect, turns)
            val nextTransform = snap.transform.copy(aspectRatio = ratio)
            val nextSnap = snap.copy(
                transform = nextTransform,
                imageOverlays = snap.imageOverlays.map { if (it.id == targetId) it.copy(cropRect = nextRect) else it },
                mergedLayers = snap.mergedLayers.map { if (it.id == targetId) it.copy(cropRect = nextRect) else it }
            )
            state.copy(workingSnapshot = nextSnap)
        }
        commitWorkingIfIdle()
        bumpStudioRefresh()
    }

    fun updateCropRect(rect: NormalizedRect) {
        val updated = updateSelectedRasterLayer(
            transformImage = { it.copy(cropRect = rect) },
            transformMerged = { it.copy(cropRect = rect) }
        )
        if (updated) {
            commitWorkingIfIdle()
            bumpStudioRefresh()
        }
    }

    fun updateStraightenDegrees(degrees: Float) {
        val clamped = degrees.coerceIn(-45f, 45f)
        val updated = updateSelectedRasterLayer(
            transformImage = { it.copy(straightenDegrees = clamped) },
            transformMerged = { it.copy(straightenDegrees = clamped) }
        )
        if (updated) {
            refreshCropPreviewBitmap()
            commitWorkingIfIdle()
            bumpStudioRefresh()
        }
    }

    fun resetCropAndStraighten() {
        val updated = updateSelectedRasterLayer(
            transformImage = { it.copy(straightenDegrees = 0f, cropRect = NormalizedRect()) },
            transformMerged = { it.copy(straightenDegrees = 0f, cropRect = NormalizedRect()) }
        )
        if (updated) {
            _uiState.update { state ->
                state.copy(workingSnapshot = state.workingSnapshot.copy(transform = state.workingSnapshot.transform.copy(aspectRatio = CropAspectRatio.FREE)))
            }
            refreshCropPreviewBitmap()
            commitWorkingIfIdle()
            bumpStudioRefresh()
        }
    }

    // --- Rotate & Flip (Strictly Selected Unlocked Layer) ---

    fun rotateBy(deltaDegrees: Int) {
        _uiState.update { state ->
            val cw = effectiveDocWidth(state)
            val ch = effectiveDocHeight(state)
            val validMulti = state.validMultiSelectionIds()
            if (validMulti.size >= 2) {
                val info = MultiObjectTransformEngine.getSelectionTransformInfo(state.workingSnapshot, validMulti, cw, ch)
                    ?: return@update state
                val nextSnap = MultiObjectTransformEngine.rotateSelectionAroundPivot(
                    snapshot = state.workingSnapshot,
                    selectedIds = validMulti,
                    deltaDegrees = deltaDegrees.toFloat(),
                    pivotX = info.x,
                    pivotY = info.y,
                    canvasWidth = cw,
                    canvasHeight = ch
                )
                return@update state.copy(workingSnapshot = nextSnap)
            }
            val targetId = state.selectedOverlayLayerId ?: return@update state
            if (!state.workingSnapshot.hasOverlayOrGroupId(targetId)) return@update state
            if (state.workingSnapshot.getOverlayLockMode(targetId).blocksTransform()) return@update state
            val nextSnap = ObjectTransformManager.setObjectRotation(
                snapshot = state.workingSnapshot,
                targetId = targetId,
                angleDegrees = deltaDegrees.toFloat(),
                isDelta = true,
                canvasWidth = cw,
                canvasHeight = ch
            )
            state.copy(workingSnapshot = nextSnap)
        }
        commitWorkingIfIdle()
        bumpStudioRefresh()
    }

    fun toggleFlipHorizontal() {
        _uiState.update { state ->
            val targets = state.validMultiSelectionIds().ifEmpty { setOfNotNull(state.selectedOverlayLayerId) }
            if (targets.isEmpty()) return@update state
            val nextSnap = MultiObjectTransformEngine.flipSelection(
                snapshot = state.workingSnapshot,
                selectedIds = targets,
                horizontal = true,
                vertical = false,
                canvasWidth = effectiveDocWidth(state),
                canvasHeight = effectiveDocHeight(state)
            )
            state.copy(workingSnapshot = nextSnap)
        }
        commitWorkingIfIdle()
        bumpStudioRefresh()
    }

    fun toggleFlipVertical() {
        _uiState.update { state ->
            val targets = state.validMultiSelectionIds().ifEmpty { setOfNotNull(state.selectedOverlayLayerId) }
            if (targets.isEmpty()) return@update state
            val nextSnap = MultiObjectTransformEngine.flipSelection(
                snapshot = state.workingSnapshot,
                selectedIds = targets,
                horizontal = false,
                vertical = true,
                canvasWidth = effectiveDocWidth(state),
                canvasHeight = effectiveDocHeight(state)
            )
            state.copy(workingSnapshot = nextSnap)
        }
        commitWorkingIfIdle()
        bumpStudioRefresh()
    }

    fun resetOrientation() {
        _uiState.update { state ->
            val snap = state.workingSnapshot
            val validMulti = state.validMultiSelectionIds()
            val cw = effectiveDocWidth(state)
            val ch = effectiveDocHeight(state)
            val targets = validMulti.ifEmpty { setOfNotNull(state.selectedOverlayLayerId) }
            if (targets.isEmpty()) return@update state

            val expandedLeaves = MultiObjectTransformEngine.expandToLeafOverlayIds(snap, targets)
                .filter { !snap.getOverlayLockMode(it).blocksTransform() }
                .toSet()
            val targetGroupIds = (targets.filter { snap.findGroup(it) != null } +
                targets.flatMap { MultiObjectTransformEngine.collectDescendantGroupIds(snap, it) }).toSet()

            val rotatedZero = if (targets.size == 1) {
                val singleId = targets.first()
                if (snap.getOverlayLockMode(singleId).blocksTransform()) return@update state
                ObjectTransformManager.setObjectRotation(snap, singleId, 0f, isDelta = false, cw, ch)
            } else {
                snap
            }

            val clearAll = expandedLeaves
            val nextSnap = rotatedZero.copy(
                groups = rotatedZero.groups.map {
                    if (it.id in targetGroupIds && !rotatedZero.getOverlayLockMode(it.id).blocksTransform()) {
                        it.copy(rotationDegrees = 0f)
                    } else it
                },
                imageOverlays = rotatedZero.imageOverlays.map {
                    if (it.id in clearAll) {
                        it.copy(rotationDegrees = 0f, flipHorizontal = false, flipVertical = false)
                    } else it
                },
                mergedLayers = rotatedZero.mergedLayers.map {
                    if (it.id in clearAll) {
                        it.copy(rotationDegrees = 0f, flipHorizontal = false, flipVertical = false)
                    } else it
                },
                stickerLayers = rotatedZero.stickerLayers.map {
                    if (it.id in clearAll) {
                        it.copy(rotationDegrees = 0f, flipHorizontal = false, flipVertical = false)
                    } else it
                },
                textLayers = rotatedZero.textLayers.map {
                    if (it.id in clearAll) {
                        it.copy(rotationDegrees = 0f, flipHorizontal = false, flipVertical = false)
                    } else it
                },
                shapeLayers = rotatedZero.shapeLayers.map {
                    if (it.id in clearAll) {
                        it.copy(rotationDegrees = 0f, flipHorizontal = false, flipVertical = false)
                    } else it
                }
            )
            state.copy(workingSnapshot = nextSnap)
        }
        commitWorkingIfIdle()
        bumpStudioRefresh()
    }

    // --- Filters & Custom Filter Presets ---

    fun selectFilterPreset(preset: FilterPreset) {
        val updated = updateSelectedRasterLayer(
            transformImage = { layer ->
                val curIntensity = if (preset == FilterPreset.ORIGINAL) 100f
                else if (layer.filter.intensity <= 0f) 100f
                else layer.filter.intensity
                layer.copy(
                    filter = layer.filter.copy(
                        preset = preset,
                        intensity = curIntensity,
                        customPresetId = if (preset == FilterPreset.CUSTOM) layer.filter.customPresetId else null,
                        customMatrix = if (preset == FilterPreset.CUSTOM) layer.filter.customMatrix else null
                    )
                )
            },
            transformMerged = { layer ->
                val curIntensity = if (preset == FilterPreset.ORIGINAL) 100f
                else if (layer.filter.intensity <= 0f) 100f
                else layer.filter.intensity
                layer.copy(
                    filter = layer.filter.copy(
                        preset = preset,
                        intensity = curIntensity,
                        customPresetId = if (preset == FilterPreset.CUSTOM) layer.filter.customPresetId else null,
                        customMatrix = if (preset == FilterPreset.CUSTOM) layer.filter.customMatrix else null
                    )
                )
            }
        )
        if (updated) {
            commitWorkingIfIdle()
            bumpStudioRefresh()
        }
    }

    fun updateFilterIntensity(intensity: Float) {
        val clamped = intensity.coerceIn(0f, 100f)
        val updated = updateSelectedRasterLayer(
            transformImage = { it.copy(filter = it.filter.copy(intensity = clamped)) },
            transformMerged = { it.copy(filter = it.filter.copy(intensity = clamped)) }
        )
        if (updated) {
            commitWorkingIfIdle()
            bumpStudioRefresh()
        }
    }

    fun saveCustomFilterPreset(context: Context?, name: String): CustomFilterPreset {
        val appCtx = context?.applicationContext ?: appContextRef
        val curFilter = _uiState.value.selectedImageOrMergedFilter() ?: FilterState()
        val matrix = (ImageFilterManager.buildFilterColorMatrix(curFilter)
            ?: android.graphics.ColorMatrix()).array.toList()
        val saved = ImageFilterManager.saveCustomPreset(appCtx, name, matrix)
        _uiState.update { it.copy(customFilterPresets = ImageFilterManager.getCustomPresets(appCtx)) }
        applyCustomFilterPreset(saved)
        return saved
    }

    fun applyCustomFilterPreset(preset: CustomFilterPreset) {
        val updated = updateSelectedRasterLayer(
            transformImage = { layer ->
                layer.copy(
                    filter = FilterState(
                        preset = FilterPreset.CUSTOM,
                        intensity = if (layer.filter.intensity <= 0f) 100f else layer.filter.intensity,
                        customPresetId = preset.id,
                        customMatrix = preset.matrixValues
                    )
                )
            },
            transformMerged = { layer ->
                layer.copy(
                    filter = FilterState(
                        preset = FilterPreset.CUSTOM,
                        intensity = if (layer.filter.intensity <= 0f) 100f else layer.filter.intensity,
                        customPresetId = preset.id,
                        customMatrix = preset.matrixValues
                    )
                )
            }
        )
        if (updated) {
            commitWorkingIfIdle()
            bumpStudioRefresh()
        }
    }

    fun deleteCustomFilterPreset(context: Context?, presetId: String) {
        val appCtx = context?.applicationContext ?: appContextRef
        ImageFilterManager.deleteCustomPreset(appCtx, presetId)
        _uiState.update { it.copy(customFilterPresets = ImageFilterManager.getCustomPresets(appCtx)) }
    }

    fun resetFilters() {
        val updated = updateSelectedRasterLayer(
            transformImage = { it.copy(filter = FilterState()) },
            transformMerged = { it.copy(filter = FilterState()) }
        )
        if (updated) {
            commitWorkingIfIdle()
            bumpStudioRefresh()
        }
    }

    // --- Effects Studio, Blur Studio & Visual FX Engine (Strictly Target Selected Layer) ---

    fun selectEffectType(type: EffectType) {
        _uiState.update { it.copy(selectedEffect = type) }
    }

    fun updateEffectIntensity(value: Float) {
        updateActiveEffectParams(immediate = false) { it.copy(intensity = value.coerceIn(0f, 100f)) }
    }

    fun resetAllEffects() {
        _uiState.update { state ->
            val targetId = state.fxTargetLayerId ?: state.selectedOverlayLayerId
            val nextStack = if (targetId != null) {
                state.workingSnapshot.effectStack.filterNot { it.targetLayerId == targetId }
            } else {
                emptyList()
            }
            state.copy(
                activeEffectNodeId = null,
                isMaskEditing = false,
                workingSnapshot = state.workingSnapshot.copy(
                    effects = EffectsState(),
                    effectStack = nextStack
                ),
                studioRefreshTick = state.studioRefreshTick + 1
            )
        }
        commitWorkingIfIdle()
    }

    fun setEffectBrowseCategory(category: VisualEffectCategory?) {
        _uiState.update { it.copy(effectBrowseCategory = category) }
    }

    fun selectEffectTargetLayer(layerId: String?) {
        val snap = _uiState.value.workingSnapshot
        val validTarget = layerId?.takeIf { snap.hasOverlayOrGroupId(it) }
        _uiState.update {
            it.copy(
                fxTargetLayerId = validTarget,
                selectedOverlayLayerId = validTarget ?: it.selectedOverlayLayerId,
                activeEffectNodeId = validTarget?.let { t -> snap.effectStack.lastOrNull { fx -> fx.targetLayerId == t }?.id }
            )
        }
    }

    fun openEffectsForLayer(layerId: String) {
        val state = _uiState.value
        if (state.activeTool != null && state.activeTool != EditorToolType.EFFECTS) {
            closeActiveToolPanel(commit = true)
        }
        val currentCommitted = _uiState.value.committedSnapshot
        panelBaselineSnapshot = currentCommitted
        val target = layerId.takeIf { currentCommitted.hasOverlayOrGroupId(it) }
        _uiState.update {
            it.copy(
                activeTool = EditorToolType.EFFECTS,
                effectBrowseCategory = null,
                selectedOverlayLayerId = target ?: it.selectedOverlayLayerId,
                fxTargetLayerId = target,
                activeEffectNodeId = target?.let { t -> currentCommitted.effectStack.lastOrNull { fx -> fx.targetLayerId == t }?.id },
                isMaskEditing = false,
                isEyedropperActive = false,
                workingSnapshot = currentCommitted
            )
        }
    }

    fun selectOrCreateBlurNode(context: Context?, blurType: VisualEffectType): Boolean {
        if (blurType.category != VisualEffectCategory.BLUR) return false
        val state = _uiState.value
        val snap = state.workingSnapshot
        val targetId = state.fxTargetLayerId?.takeIf { snap.hasOverlayOrGroupId(it) }
            ?: state.selectedOverlayLayerId?.takeIf { snap.hasOverlayOrGroupId(it) }
            ?: return false
        if (snap.getOverlayLockMode(targetId).blocksEdit()) return false
        if (!isEffectCompatibleWithTarget(blurType, targetId)) return false

        if (context != null) {
            EffectHistoryManager.recordRecent(context, blurType)
        }

        val existingForTarget = state.activeEffectNodeId
            ?.let { id -> snap.effectStack.firstOrNull { it.id == id && it.targetLayerId == targetId && it.type.category == VisualEffectCategory.BLUR } }
            ?: snap.effectStack.lastOrNull { it.targetLayerId == targetId && it.type.category == VisualEffectCategory.BLUR }

        if (existingForTarget != null) {
            val nextNode = if (existingForTarget.type == blurType) {
                existingForTarget.copy(enabled = true)
            } else {
                val freshDefaults = blurType.defaultParams()
                existingForTarget.copy(
                    type = blurType,
                    enabled = true,
                    params = freshDefaults.copy(
                        radius = existingForTarget.params.radius,
                        intensity = existingForTarget.params.intensity,
                        opacity = existingForTarget.params.opacity
                    )
                )
            }
            _uiState.update { st ->
                st.copy(
                    fxTargetLayerId = targetId,
                    activeEffectNodeId = nextNode.id,
                    workingSnapshot = st.workingSnapshot.copy(
                        effectStack = st.workingSnapshot.effectStack.map { if (it.id == nextNode.id) nextNode else it }
                    ),
                    studioRefreshTick = st.studioRefreshTick + 1
                )
            }
            commitWorkingIfIdle()
            return true
        }

        val node = AppliedEffectNode(
            type = blurType,
            targetLayerId = targetId
        )
        _uiState.update { st ->
            st.copy(
                fxTargetLayerId = targetId,
                activeEffectNodeId = node.id,
                workingSnapshot = st.workingSnapshot.copy(
                    effectStack = st.workingSnapshot.effectStack + node
                ),
                studioRefreshTick = st.studioRefreshTick + 1
            )
        }
        commitWorkingIfIdle()
        return true
    }

    fun clearTargetBlurEffects() {
        _uiState.update { st ->
            val targetId = st.fxTargetLayerId ?: st.selectedOverlayLayerId
            val nextStack = if (targetId != null) {
                st.workingSnapshot.effectStack.filterNot {
                    it.targetLayerId == targetId && it.type.category == VisualEffectCategory.BLUR
                }
            } else {
                st.workingSnapshot.effectStack.filterNot { it.type.category == VisualEffectCategory.BLUR }
            }
            val nextActive = if (st.activeEffectNodeId != null && nextStack.none { it.id == st.activeEffectNodeId }) {
                targetId?.let { tid -> nextStack.lastOrNull { it.targetLayerId == tid }?.id }
            } else {
                st.activeEffectNodeId
            }
            st.copy(
                activeEffectNodeId = nextActive,
                workingSnapshot = st.workingSnapshot.copy(effectStack = nextStack),
                studioRefreshTick = st.studioRefreshTick + 1
            )
        }
        commitWorkingIfIdle()
    }

    fun isEffectCompatibleWithTarget(type: VisualEffectType, targetLayerId: String?): Boolean {
        if (targetLayerId.isNullOrBlank()) return false
        val snap = _uiState.value.workingSnapshot
        if (!snap.hasOverlayOrGroupId(targetLayerId)) return false
        if (snap.getOverlayLockMode(targetLayerId).blocksEdit()) return false
        if (type.supportsOverlayTargets) return true
        val isVectorOverlay = snap.findTextLayer(targetLayerId) != null ||
            snap.findShapeLayer(targetLayerId) != null ||
            targetLayerId.startsWith("text_") ||
            targetLayerId.startsWith("shape_")
        return !isVectorOverlay
    }

    fun addEffectNode(context: Context?, type: VisualEffectType): Boolean {
        val state = _uiState.value
        val snap = state.workingSnapshot
        val targetId = state.fxTargetLayerId?.takeIf { snap.hasOverlayOrGroupId(it) }
            ?: state.selectedOverlayLayerId?.takeIf { snap.hasOverlayOrGroupId(it) }
            ?: return false
        if (snap.getOverlayLockMode(targetId).blocksEdit()) return false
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
                fxTargetLayerId = targetId,
                activeEffectNodeId = node.id,
                isMaskEditing = false,
                studioRefreshTick = st.studioRefreshTick + 1,
                workingSnapshot = st.workingSnapshot.copy(
                    effectStack = st.workingSnapshot.effectStack + node
                )
            )
        }
        commitWorkingIfIdle(selectedOverlayId = targetId)
        return true
    }

    fun selectActiveEffectNode(nodeId: String) {
        _uiState.update { st ->
            val node = st.workingSnapshot.effectStack.firstOrNull { it.id == nodeId } ?: return@update st
            st.copy(
                activeEffectNodeId = node.id,
                fxTargetLayerId = node.targetLayerId.takeIf { st.workingSnapshot.hasOverlayOrGroupId(it) }
            )
        }
    }

    fun toggleEffectNodeEnabled(nodeId: String) {
        _uiState.update { st ->
            val nextStack = st.workingSnapshot.effectStack.map { node ->
                if (node.id == nodeId) node.copy(enabled = !node.enabled) else node
            }
            st.copy(workingSnapshot = st.workingSnapshot.copy(effectStack = nextStack))
        }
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
    }

    fun removeEffectNode(nodeId: String) {
        _uiState.update { st ->
            val targetId = st.fxTargetLayerId ?: st.selectedOverlayLayerId
            val nextStack = st.workingSnapshot.effectStack.filterNot { it.id == nodeId }
            val nextActive = if (st.activeEffectNodeId == nodeId) {
                targetId?.let { tid -> nextStack.lastOrNull { it.targetLayerId == tid }?.id }
            } else {
                st.activeEffectNodeId
            }
            st.copy(
                activeEffectNodeId = nextActive,
                isMaskEditing = if (nextActive == null) false else st.isMaskEditing,
                workingSnapshot = st.workingSnapshot.copy(effectStack = nextStack)
            )
        }
    }

    fun moveEffectOrder(nodeId: String, moveUp: Boolean) {
        _uiState.update { st ->
            val list = st.workingSnapshot.effectStack.toMutableList()
            val idx = list.indexOfFirst { it.id == nodeId }
            if (idx < 0) return@update st
            val targetIdx = if (moveUp) idx - 1 else idx + 1
            if (targetIdx !in list.indices) return@update st
            val item = list.removeAt(idx)
            list.add(targetIdx, item)
            st.copy(workingSnapshot = st.workingSnapshot.copy(effectStack = list))
        }
    }

    fun resetActiveEffectNode() {
        val active = _uiState.value.activeEffectNode() ?: return
        _uiState.update { st ->
            val nextStack = st.workingSnapshot.effectStack.map { node ->
                if (node.id == active.id) node.withReset() else node
            }
            st.copy(workingSnapshot = st.workingSnapshot.copy(effectStack = nextStack))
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
    }

    fun updateActiveEffectBlendMode(blendMode: LayerBlendMode) {
        val active = _uiState.value.activeEffectNode() ?: return
        _uiState.update { st ->
            val nextStack = st.workingSnapshot.effectStack.map { node ->
                if (node.id == active.id) node.copy(blendMode = blendMode) else node
            }
            st.copy(workingSnapshot = st.workingSnapshot.copy(effectStack = nextStack))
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
        createNewTextLayer(text)
    }

    fun createNewTextLayer(text: String = appContextRef?.getString(R.string.text_default_sample) ?: "New Text"): TextOverlayLayer? {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return null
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
                fxTargetLayerId = newLayer.id,
                selectedLayerIds = emptySet(),
                isMultiSelectMode = false,
                workingSnapshot = nextSnap,
                studioRefreshTick = state.studioRefreshTick + 1
            )
        }
        commitWorkingIfIdle(selectedOverlayId = createdLayer?.id)
        return createdLayer
    }

    fun duplicateSelectedText() {
        val src = _uiState.value.selectedTextLayer() ?: return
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
                fxTargetLayerId = copyLayer.id,
                selectedLayerIds = emptySet(),
                isMultiSelectMode = false,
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
                TextTransformMode.ARC_UP, TextTransformMode.CURVED -> com.pixora.studio.models.TextCurveMode.ARC_UP
                TextTransformMode.ARC_DOWN -> com.pixora.studio.models.TextCurveMode.ARC_DOWN
                TextTransformMode.CIRCULAR -> com.pixora.studio.models.TextCurveMode.CIRCLE
                TextTransformMode.WAVE -> com.pixora.studio.models.TextCurveMode.WAVE
                else -> com.pixora.studio.models.TextCurveMode.NONE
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
                com.pixora.studio.models.TextCurveMode.ARC_UP -> TextTransformMode.ARC_UP
                com.pixora.studio.models.TextCurveMode.ARC_DOWN -> TextTransformMode.ARC_DOWN
                com.pixora.studio.models.TextCurveMode.CIRCLE -> TextTransformMode.CIRCULAR
                com.pixora.studio.models.TextCurveMode.WAVE -> TextTransformMode.WAVE
                com.pixora.studio.models.TextCurveMode.NONE -> if (layer.transformMode in listOf(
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
        _uiState.update { state ->
            val nextSnap = LayerOperationsManager.deleteByIds(state.workingSnapshot, setOf(targetId))
            val nextSel = nextSnap.textLayers.lastOrNull()?.id
            val nextFxTarget = if (state.fxTargetLayerId == targetId) nextSel else state.fxTargetLayerId
            val nextActiveFx = state.activeEffectNodeId?.takeIf { id ->
                nextSnap.effectStack.any { it.id == id }
            }
            state.copy(
                selectedOverlayLayerId = nextSel,
                fxTargetLayerId = nextFxTarget,
                selectedLayerIds = state.selectedLayerIds - targetId,
                activeEffectNodeId = nextActiveFx,
                workingSnapshot = nextSnap
            )
        }
    }

    private inline fun updateSelectedText(transform: (TextOverlayLayer) -> TextOverlayLayer) {
        val targetId = _uiState.value.selectedOverlayLayerId ?: return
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
        val currentShapes = _uiState.value.workingSnapshot.shapeLayers
        val offsetIndex = currentShapes.size % 4
        val seq = currentShapes.count { it.type == type } + 1
        val shapeLabel = appContextRef?.getString(type.labelRes)
            ?: type.name.lowercase().replace('_', ' ').split(' ')
                .joinToString(" ") { w -> w.replaceFirstChar(Char::titlecase) }
        val autoName = if (seq == 1) {
            "Shape — $shapeLabel"
        } else {
            "Shape — $shapeLabel %02d".format(java.util.Locale.US, seq)
        }
        val newLayer = ShapeOverlayLayer(
            id = "shape_${UUID.randomUUID()}",
            customName = autoName,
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
                fxTargetLayerId = newLayer.id,
                selectedLayerIds = emptySet(),
                isMultiSelectMode = false,
                vectorToolMode = VectorToolMode.NONE,
                selectedVectorPointIndex = null,
                workingSnapshot = nextSnap
            )
        }
        commitWorkingIfIdle(selectedOverlayId = newLayer.id)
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
                fxTargetLayerId = copyLayer.id,
                selectedLayerIds = emptySet(),
                isMultiSelectMode = false,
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
                    fxTargetLayerId = newLayer.id,
                    selectedLayerIds = emptySet(),
                    isMultiSelectMode = false,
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
                fxTargetLayerId = newLayer.id,
                selectedLayerIds = emptySet(),
                isMultiSelectMode = false,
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
            val nextSnap = LayerOperationsManager.deleteByIds(state.workingSnapshot, setOf(targetId))
            val nextSel = nextSnap.shapeLayers.lastOrNull()?.id
            val nextFxTarget = if (state.fxTargetLayerId == targetId) nextSel else state.fxTargetLayerId
            val nextActiveFx = state.activeEffectNodeId?.takeIf { id ->
                nextSnap.effectStack.any { it.id == id }
            }
            state.copy(
                selectedOverlayLayerId = nextSel,
                fxTargetLayerId = nextFxTarget,
                selectedLayerIds = state.selectedLayerIds - targetId,
                activeEffectNodeId = nextActiveFx,
                selectedVectorPointIndex = null,
                workingSnapshot = nextSnap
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
        val existingStickers = _uiState.value.workingSnapshot.stickerLayers
        val offsetIndex = existingStickers.size % 4
        val seq = existingStickers.count { it.labelRes == asset.labelRes } + 1
        val baseLabel = if (asset.labelRes != 0) {
            appContextRef?.getString(asset.labelRes) ?: "Sticker"
        } else {
            "Sticker"
        }
        val autoName = if (seq == 1) {
            "Sticker — $baseLabel"
        } else {
            "Sticker — $baseLabel %02d".format(java.util.Locale.US, seq)
        }
        val newLayer = StickerOverlayLayer(
            id = "sticker_${UUID.randomUUID()}",
            customName = autoName,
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
                fxTargetLayerId = newLayer.id,
                selectedLayerIds = emptySet(),
                isMultiSelectMode = false,
                workingSnapshot = bounded
            )
        }
        commitWorkingIfIdle(selectedOverlayId = newLayer.id)
    }

    fun duplicateSelectedSticker() {
        val src = _uiState.value.selectedStickerLayer() ?: return
        val copyLayer = src.copy(
            id = "sticker_${UUID.randomUUID()}",
            x = src.x + 0.05f,
            y = src.y + 0.05f,
            isLocked = false,
            lockMode = LayerLockMode.NONE,
            parentGroupId = null
        )
        insertStickerLayer(copyLayer)
    }

    fun replaceSelectedStickerAsset(context: Context, asset: StickerLibraryAsset): Boolean {
        val targetId = _uiState.value.selectedOverlayLayerId ?: return false
        val existing = _uiState.value.workingSnapshot.findStickerLayer(targetId) ?: return false
        if (_uiState.value.workingSnapshot.getOverlayLockMode(targetId).blocksEdit()) return false

        StickerLibraryRepository.recordUsage(context, asset.id)
        val baseSize = existing.scale.coerceIn(0.05f, 1.50f)
        val aspect = if (asset.heightPx > 0) {
            (asset.widthPx.toFloat() / asset.heightPx.toFloat()).coerceIn(0.35f, 2.8f)
        } else 1f
        val wRatio: Float
        val hRatio: Float
        if (aspect >= 1f) {
            wRatio = baseSize
            hRatio = (baseSize / aspect).coerceIn(0.05f, 2.0f)
        } else {
            hRatio = baseSize
            wRatio = (baseSize * aspect).coerceIn(0.05f, 2.0f)
        }

        val hadDefaultName = existing.customName.isNullOrBlank() ||
            existing.assetId != null ||
            existing.labelRes != 0
        val nextName = if (hadDefaultName) asset.name else existing.customName

        _uiState.update { state ->
            val nextStickers = state.workingSnapshot.stickerLayers.map { st ->
                if (st.id == targetId) {
                    st.copy(
                        customName = nextName,
                        assetId = asset.id,
                        assetPath = asset.filePath,
                        assetFormat = asset.format,
                        drawableRes = asset.drawableRes,
                        labelRes = 0,
                        widthRatio = wRatio,
                        heightRatio = hRatio
                    )
                } else st
            }
            val bounded = ObjectTransformManager.enforceCanvasBoundary(
                state.workingSnapshot.copy(stickerLayers = nextStickers),
                targetId,
                effectiveDocWidth(state),
                effectiveDocHeight(state)
            )
            state.copy(
                workingSnapshot = bounded,
                studioRefreshTick = state.studioRefreshTick + 1
            )
        }
        commitWorkingIfIdle(selectedOverlayId = targetId)
        return true
    }

    fun updateSelectedImageShadow(transform: (TextShadowStyle) -> TextShadowStyle) {
        val targetId = _uiState.value.selectedOverlayLayerId ?: return
        _uiState.update { state ->
            if (state.workingSnapshot.getOverlayLockMode(targetId).blocksEdit()) return@update state
            val snap = state.workingSnapshot
            val nextSnap = when {
                snap.findImageOverlay(targetId) != null -> snap.copy(
                    imageOverlays = snap.imageOverlays.map {
                        if (it.id == targetId) it.copy(shadow = transform(it.shadow)) else it
                    }
                )
                snap.findMergedLayer(targetId) != null -> snap.copy(
                    mergedLayers = snap.mergedLayers.map {
                        if (it.id == targetId) it.copy(shadow = transform(it.shadow)) else it
                    }
                )
                else -> snap
            }
            state.copy(workingSnapshot = nextSnap)
        }
        commitWorkingIfIdle(selectedOverlayId = targetId)
    }

    fun copySelectedObject(): String? {
        val stateBefore = _uiState.value
        val validMulti = stateBefore.validMultiSelectionIds()
        if (validMulti.size >= 2) {
            if (stateBefore.activeTool != null && stateBefore.workingSnapshot != panelBaselineSnapshot) {
                val committed = stateBefore.workingSnapshot
                historyManager.recordState(panelBaselineSnapshot, committed)
                EditorSessionManager.updateActiveSnapshot(committed, markDirty = true)
                panelBaselineSnapshot = committed
            }
            val cw = effectiveDocWidth(stateBefore)
            val ch = effectiveDocHeight(stateBefore)
            var currentSnap = stateBefore.workingSnapshot
            val createdIds = linkedSetOf<String>()
            MultiObjectTransformEngine.resolveTopLevelUnits(currentSnap, validMulti).forEach { unitId ->
                val (next, newId) = LayerOperationsManager.duplicateById(currentSnap, unitId, cw, ch)
                currentSnap = next
                if (newId != null) createdIds.add(newId)
            }
            if (createdIds.isEmpty()) return null
            commitLayerSnapshot(
                nextSnap = currentSnap,
                selectedOverlayId = createdIds.lastOrNull(),
                selectedLayerIds = createdIds,
                needsBitmapRender = false
            )
            return createdIds.lastOrNull()
        }
        val targetId = stateBefore.selectedOverlayLayerId ?: return null
        if (stateBefore.activeTool != null && stateBefore.workingSnapshot != panelBaselineSnapshot) {
            val committed = stateBefore.workingSnapshot
            historyManager.recordState(panelBaselineSnapshot, committed)
            EditorSessionManager.updateActiveSnapshot(committed, markDirty = true)
            panelBaselineSnapshot = committed
            _uiState.update {
                it.copy(
                    committedSnapshot = committed,
                    canUndo = historyManager.canUndo(),
                    canRedo = historyManager.canRedo()
                )
            }
        }
        val state = _uiState.value
        val (nextSnap, newId) = LayerOperationsManager.duplicateById(
            snapshot = state.workingSnapshot,
            id = targetId,
            canvasWidth = effectiveDocWidth(state),
            canvasHeight = effectiveDocHeight(state)
        )
        if (newId == null) return null
        commitLayerSnapshot(
            nextSnap = nextSnap,
            selectedOverlayId = newId,
            needsBitmapRender = false
        )
        return newId
    }

    fun deleteSelectedObject(): Boolean {
        val state = _uiState.value
        val validMulti = state.validMultiSelectionIds()
        val targets = if (validMulti.size >= 2) {
            validMulti
        } else {
            val targetId = state.selectedOverlayLayerId ?: return false
            if (!state.workingSnapshot.hasOverlayOrGroupId(targetId)) return false
            setOf(targetId)
        }

        val nextSnap = LayerOperationsManager.deleteByIds(state.workingSnapshot, targets)
        val base = state.committedSnapshot
        if (nextSnap != base) {
            historyManager.recordState(base, nextSnap)
            EditorSessionManager.updateActiveSnapshot(nextSnap, markDirty = nextSnap.hasChanges())
        }
        panelBaselineSnapshot = nextSnap
        val keepLayersOpen = state.activeTool == EditorToolType.LAYERS
        _uiState.update { cur ->
            cur.copy(
                activeTool = if (keepLayersOpen) EditorToolType.LAYERS else null,
                isEyedropperActive = false,
                isMaskEditing = false,
                vectorToolMode = VectorToolMode.NONE,
                selectedVectorPointIndex = null,
                workingSnapshot = nextSnap,
                committedSnapshot = nextSnap,
                selectedOverlayLayerId = null,
                fxTargetLayerId = null,
                selectedLayerIds = emptySet(),
                activeEffectNodeId = cur.activeEffectNodeId?.takeIf { id ->
                    nextSnap.effectStack.any { it.id == id }
                },
                canUndo = historyManager.canUndo(),
                canRedo = historyManager.canRedo(),
                isExportedClean = if (nextSnap != base) false else cur.isExportedClean
            )
        }
        if (nextSnap != base) {
            scheduleAutoSaveDraft()
        }
        return true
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

    fun updateSelectedStickerColorAdjustment(transform: (StickerColorAdjustment) -> StickerColorAdjustment) =
        updateSelectedSticker { it.copy(colorAdjustment = transform(it.colorAdjustment)) }

    fun resetSelectedStickerColorAdjustment() =
        updateSelectedSticker { it.copy(colorAdjustment = StickerColorAdjustment()) }

    fun setSelectedStickerShadowMode(mode: TextShadowMode) {
        updateSelectedStickerShadow {
            it.copy(
                enabled = true,
                mode = mode,
                innerEnabled = (mode == TextShadowMode.INNER)
            )
        }
    }

    fun setSelectedStickerShadowOpacity(opacity: Float) {
        val clamped = opacity.coerceIn(0.05f, 1f)
        updateSelectedStickerShadow { it.copy(enabled = true, opacity = clamped) }
    }

    fun setSelectedStickerShadowAngle(angleDegrees: Float) {
        val wrapped = ((angleDegrees % 360f) + 360f) % 360f
        updateSelectedStickerShadow { it.copy(enabled = true, angleDegrees = wrapped) }
    }

    fun setSelectedStickerOutlinePlacement(placement: OutlinePlacement) {
        updateSelectedStickerOutline { it.copy(enabled = true, placement = placement) }
    }

    fun toggleSelectedStickerOutlineRounded() {
        updateSelectedStickerOutline { it.copy(enabled = true, roundedEdges = !it.roundedEdges) }
    }

    fun toggleSelectedStickerOutlineGradient() {
        updateSelectedStickerOutline {
            val nextGrad = !it.useGradient
            val cols = if (it.gradient.colors.size >= 2) it.gradient.colors else listOf(it.colorInt, 0xFF38BDF8.toInt())
            it.copy(
                enabled = true,
                useGradient = nextGrad,
                gradient = it.gradient.copy(enabled = nextGrad, colors = cols)
            )
        }
    }

    fun setSelectedStickerOutlineGradientColor(index: Int, colorInt: Int) {
        updateSelectedStickerOutline {
            val curCols = if (it.gradient.colors.size >= 2) it.gradient.colors.toMutableList()
            else mutableListOf(it.colorInt, 0xFF38BDF8.toInt())
            val safeIdx = index.coerceIn(0, curCols.lastIndex)
            curCols[safeIdx] = colorInt
            it.copy(
                enabled = true,
                useGradient = true,
                colorInt = if (safeIdx == 0) colorInt else it.colorInt,
                gradient = it.gradient.copy(enabled = true, colors = curCols)
            )
        }
    }

    fun addSelectedStickerOutlineExtraLayer(colorInt: Int = 0xFF38BDF8.toInt(), width: Float = 5f) {
        updateSelectedStickerOutline {
            val nextExtra = it.extraStrokes + TextStrokeLayer(colorInt = colorInt, width = width.coerceIn(1f, 24f))
            it.copy(enabled = true, extraStrokes = nextExtra)
        }
    }

    fun clearSelectedStickerOutlineExtraLayers() {
        updateSelectedStickerOutline { it.copy(extraStrokes = emptyList()) }
    }

    fun toggleSelectedStickerDualGlow() {
        updateSelectedStickerGlow {
            val nextDual = !it.secondaryOuterEnabled
            it.copy(
                outerEnabled = if (nextDual) true else it.outerEnabled,
                secondaryOuterEnabled = nextDual
            )
        }
    }

    fun setSelectedStickerDualGlowColor(colorInt: Int) {
        updateSelectedStickerGlow {
            it.copy(outerEnabled = true, secondaryOuterEnabled = true, secondaryOuterColor = colorInt)
        }
    }

    fun addFramePresetLayer(preset: FramePresetDefinition) {
        val offsetIndex = _uiState.value.workingSnapshot.stickerLayers.size % 3
        val frameStyle = StickerFrameStyle(
            category = preset.category,
            presetId = preset.id,
            primaryColor = preset.defaultPrimaryColor,
            secondaryColor = preset.defaultSecondaryColor,
            thicknessPx = preset.defaultThicknessPx,
            cornerRadiusDp = preset.defaultCornerRadiusDp
        )
        val newLayer = StickerOverlayLayer(
            id = "frame_${UUID.randomUUID()}",
            customName = "Frame: ${preset.name}",
            x = (0.5f + offsetIndex * 0.015f).coerceIn(0.2f, 0.8f),
            y = (0.5f + offsetIndex * 0.015f).coerceIn(0.2f, 0.8f),
            scale = 0.78f,
            widthRatio = 0.78f,
            heightRatio = 0.78f,
            frameStyle = frameStyle
        )
        insertStickerLayer(newLayer)
        bumpStudioRefresh()
    }

    fun updateSelectedFrameStyle(transform: (StickerFrameStyle) -> StickerFrameStyle) {
        updateSelectedSticker { st ->
            val current = st.frameStyle ?: return@updateSelectedSticker st
            st.copy(frameStyle = transform(current))
        }
    }

    fun deleteSelectedSticker() {
        val targetId = _uiState.value.selectedOverlayLayerId ?: return
        _uiState.update { state ->
            val nextSnap = LayerOperationsManager.deleteByIds(state.workingSnapshot, setOf(targetId))
            val nextSel = nextSnap.stickerLayers.lastOrNull()?.id
            val nextFxTarget = if (state.fxTargetLayerId == targetId) nextSel else state.fxTargetLayerId
            val nextActiveFx = state.activeEffectNodeId?.takeIf { id ->
                nextSnap.effectStack.any { it.id == id }
            }
            state.copy(
                selectedOverlayLayerId = nextSel,
                fxTargetLayerId = nextFxTarget,
                selectedLayerIds = state.selectedLayerIds - targetId,
                activeEffectNodeId = nextActiveFx,
                workingSnapshot = nextSnap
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
        val curState = _uiState.value
        val active = curState.activeTool
        val snap = curState.workingSnapshot
        val incompatiblePanel = when (active) {
            EditorToolType.TEXT -> snap.findTextLayer(layerId) == null
            EditorToolType.SHAPE -> snap.findShapeLayer(layerId) == null
            EditorToolType.STICKERS -> snap.findStickerLayer(layerId) == null
            EditorToolType.ADJUST,
            EditorToolType.CROP,
            EditorToolType.FILTERS,
            EditorToolType.IMAGE_SHADOW ->
                snap.findImageOverlay(layerId) == null && snap.findMergedLayer(layerId) == null
            else -> false
        }
        if (incompatiblePanel) {
            closeActiveToolPanel(commit = true)
        } else if (_uiState.value.activeTool == null) {
            directDragBaselineSnapshot = _uiState.value.committedSnapshot
        }
        _uiState.update {
            it.copy(
                selectedOverlayLayerId = layerId,
                fxTargetLayerId = layerId,
                selectedLayerIds = if (it.isMultiSelectMode) it.selectedLayerIds else emptySet()
            )
        }
        refreshThumbnailsForSelection()
        if (_uiState.value.activeTool == EditorToolType.CROP) {
            _uiState.update { it.copy(cropPreviewBitmap = null) }
            refreshCropPreviewBitmap()
        }
    }

    fun deselectOverlayLayer() {
        val state = _uiState.value
        if (state.isMaskEditing || state.isEyedropperActive || state.vectorToolMode != VectorToolMode.NONE) {
            return
        }
        val active = state.activeTool
        if (active != null && active !in setOf(
                EditorToolType.BACKGROUND,
                EditorToolType.LAYERS,
                EditorToolType.MORE,
                EditorToolType.CANVAS_GUIDES
            )
        ) {
            closeActiveToolPanel(commit = true)
        }
        _uiState.update { cur ->
            if (cur.selectedOverlayLayerId == null && cur.fxTargetLayerId == null && cur.selectedLayerIds.isEmpty()) cur
            else cur.copy(selectedOverlayLayerId = null, fxTargetLayerId = null, selectedLayerIds = emptySet())
        }
    }

    fun toggleMultiSelectMode() {
        setMultiSelectMode(!_uiState.value.isMultiSelectMode)
    }

    fun setMultiSelectMode(enabled: Boolean) {
        _uiState.update { state ->
            val nextMulti = if (enabled) {
                val valid = state.validMultiSelectionIds()
                if (valid.isNotEmpty()) valid
                else state.selectedOverlayLayerId?.takeIf { state.workingSnapshot.hasOverlayOrGroupId(it) }
                    ?.let { setOf(it) } ?: emptySet()
            } else {
                state.selectedLayerIds
            }
            state.copy(isMultiSelectMode = enabled, selectedLayerIds = nextMulti)
        }
    }

    fun setMultiSelectedLayerIds(ids: Set<String>, primaryId: String? = null) {
        _uiState.update { state ->
            val valid = ids.filter { state.workingSnapshot.hasOverlayOrGroupId(it) }.toSet()
            val nextPrimary = primaryId?.takeIf { it in valid }
                ?: state.selectedOverlayLayerId?.takeIf { it in valid }
                ?: valid.lastOrNull()
            if (state.activeTool == null) {
                directDragBaselineSnapshot = state.committedSnapshot
            }
            state.copy(
                selectedLayerIds = valid,
                selectedOverlayLayerId = nextPrimary,
                fxTargetLayerId = nextPrimary
            )
        }
    }

    fun selectAllOverlays() {
        val state = _uiState.value
        val snap = state.workingSnapshot
        val topUnits = snap.effectiveOverlayOrder().map { id ->
            snap.getRootAncestorGroupId(id) ?: id
        }.toSet()
        setMultiSelectedLayerIds(topUnits, topUnits.lastOrNull())
    }

    fun clearSelection() {
        _uiState.update {
            it.copy(
                selectedOverlayLayerId = null,
                fxTargetLayerId = null,
                selectedLayerIds = emptySet(),
                isMultiSelectMode = false
            )
        }
    }

    fun moveMultiSelectionByDelta(dxNorm: Float, dyNorm: Float) {
        _uiState.update { state ->
            val multi = state.validMultiSelectionIds()
            if (multi.isEmpty()) return@update state
            val next = MultiObjectTransformEngine.moveSelectionByDelta(
                snapshot = state.workingSnapshot,
                selectedIds = multi,
                rawDx = dxNorm,
                rawDy = dyNorm,
                canvasWidth = effectiveDocWidth(state),
                canvasHeight = effectiveDocHeight(state)
            )
            state.copy(workingSnapshot = next)
        }
    }

    fun resizeMultiSelectionAroundPivot(factorX: Float, factorY: Float, pivotX: Float, pivotY: Float) {
        _uiState.update { state ->
            val multi = state.validMultiSelectionIds()
            if (multi.isEmpty()) return@update state
            val next = MultiObjectTransformEngine.resizeSelectionAroundPivot(
                snapshot = state.workingSnapshot,
                selectedIds = multi,
                factorX = factorX,
                factorY = factorY,
                pivotX = pivotX,
                pivotY = pivotY,
                canvasWidth = effectiveDocWidth(state),
                canvasHeight = effectiveDocHeight(state)
            )
            state.copy(workingSnapshot = next)
        }
    }

    fun rotateMultiSelectionAroundPivot(deltaDeg: Float, pivotX: Float, pivotY: Float) {
        _uiState.update { state ->
            val multi = state.validMultiSelectionIds()
            if (multi.isEmpty()) return@update state
            val next = MultiObjectTransformEngine.rotateSelectionAroundPivot(
                snapshot = state.workingSnapshot,
                selectedIds = multi,
                deltaDegrees = deltaDeg,
                pivotX = pivotX,
                pivotY = pivotY,
                canvasWidth = effectiveDocWidth(state),
                canvasHeight = effectiveDocHeight(state)
            )
            state.copy(workingSnapshot = next)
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
        val stateCur = _uiState.value
        val validMulti = stateCur.validMultiSelectionIds()
        if (validMulti.size >= 2) {
            val leaves = MultiObjectTransformEngine.expandToLeafOverlayIds(stateCur.workingSnapshot, validMulti)
            _uiState.update { state ->
                var snap = state.workingSnapshot
                leaves.forEach { leafId ->
                    snap = ObjectTransformManager.setAspectLocked(snap, leafId, locked)
                }
                state.copy(workingSnapshot = snap)
            }
            return
        }
        val id = stateCur.selectedTransformTargetId() ?: return
        _uiState.update { state ->
            state.copy(workingSnapshot = ObjectTransformManager.setAspectLocked(state.workingSnapshot, id, locked))
        }
        commitWorkingIfIdle()
    }

    fun setTransformScale(scale: Float) {
        val stateCur = _uiState.value
        val validMulti = stateCur.validMultiSelectionIds()
        if (validMulti.size >= 2) {
            val curInfo = stateCur.selectedTransformInfo() ?: return
            val factor = (scale / curInfo.scale.coerceAtLeast(0.05f)).coerceIn(0.15f, 4.0f)
            _uiState.update { state ->
                state.copy(
                    workingSnapshot = MultiObjectTransformEngine.resizeSelectionAroundPivot(
                        snapshot = state.workingSnapshot,
                        selectedIds = validMulti,
                        factorX = factor,
                        factorY = factor,
                        pivotX = curInfo.x,
                        pivotY = curInfo.y,
                        canvasWidth = effectiveDocWidth(state),
                        canvasHeight = effectiveDocHeight(state)
                    )
                )
            }
            commitWorkingIfIdle()
            return
        }
        val id = stateCur.selectedTransformTargetId() ?: return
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
        commitWorkingIfIdle()
    }

    fun setTransformWidthRatio(widthRatio: Float) {
        val stateCur = _uiState.value
        val validMulti = stateCur.validMultiSelectionIds()
        if (validMulti.size >= 2) {
            val curInfo = stateCur.selectedTransformInfo() ?: return
            val fx = (widthRatio / curInfo.widthRatio.coerceAtLeast(0.02f)).coerceIn(0.15f, 4.0f)
            val fy = if (curInfo.aspectLocked) fx else 1f
            _uiState.update { state ->
                state.copy(
                    workingSnapshot = MultiObjectTransformEngine.resizeSelectionAroundPivot(
                        snapshot = state.workingSnapshot,
                        selectedIds = validMulti,
                        factorX = fx,
                        factorY = fy,
                        pivotX = curInfo.x,
                        pivotY = curInfo.y,
                        canvasWidth = effectiveDocWidth(state),
                        canvasHeight = effectiveDocHeight(state)
                    )
                )
            }
            return
        }
        val id = stateCur.selectedTransformTargetId() ?: return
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
        val stateCur = _uiState.value
        val validMulti = stateCur.validMultiSelectionIds()
        if (validMulti.size >= 2) {
            val curInfo = stateCur.selectedTransformInfo() ?: return
            val fy = (heightRatio / curInfo.heightRatio.coerceAtLeast(0.02f)).coerceIn(0.15f, 4.0f)
            val fx = if (curInfo.aspectLocked) fy else 1f
            _uiState.update { state ->
                state.copy(
                    workingSnapshot = MultiObjectTransformEngine.resizeSelectionAroundPivot(
                        snapshot = state.workingSnapshot,
                        selectedIds = validMulti,
                        factorX = fx,
                        factorY = fy,
                        pivotX = curInfo.x,
                        pivotY = curInfo.y,
                        canvasWidth = effectiveDocWidth(state),
                        canvasHeight = effectiveDocHeight(state)
                    )
                )
            }
            commitWorkingIfIdle()
            return
        }
        val id = stateCur.selectedTransformTargetId() ?: return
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
        commitWorkingIfIdle()
    }

    fun setTransformPositionXY(xNorm: Float?, yNorm: Float?) {
        val stateCur = _uiState.value
        val cw = effectiveDocWidth(stateCur)
        val ch = effectiveDocHeight(stateCur)
        val validMulti = stateCur.validMultiSelectionIds()
        if (validMulti.size >= 2) {
            val curInfo = MultiObjectTransformEngine.getSelectionTransformInfo(stateCur.workingSnapshot, validMulti, cw, ch)
                ?: return
            _uiState.update { state ->
                state.copy(
                    workingSnapshot = MultiObjectTransformEngine.moveSelectionToCenter(
                        snapshot = state.workingSnapshot,
                        selectedIds = validMulti,
                        targetCenterX = xNorm ?: curInfo.x,
                        targetCenterY = yNorm ?: curInfo.y,
                        canvasWidth = cw,
                        canvasHeight = ch
                    )
                )
            }
            commitWorkingIfIdle()
            return
        }
        val id = stateCur.selectedTransformTargetId() ?: return
        val info = ObjectTransformManager.getTransformInfo(stateCur.workingSnapshot, id, cw, ch) ?: return
        _uiState.update { state ->
            state.copy(
                workingSnapshot = ObjectTransformManager.moveObject(
                    snapshot = state.workingSnapshot,
                    targetId = id,
                    newX = xNorm ?: info.x,
                    newY = yNorm ?: info.y,
                    canvasWidth = cw,
                    canvasHeight = ch
                )
            )
        }
        commitWorkingIfIdle()
    }

    fun setTransformSizePx(widthPx: Float?, heightPx: Float?) {
        val stateCur = _uiState.value
        val cw = effectiveDocWidth(stateCur)
        val ch = effectiveDocHeight(stateCur)
        val shortSide = min(cw, ch).toFloat().coerceAtLeast(1f)
        val wRatio = widthPx?.let { (it / shortSide).coerceIn(0.02f, 4.0f) }
        val hRatio = heightPx?.let { (it / shortSide).coerceIn(0.02f, 4.0f) }

        val validMulti = stateCur.validMultiSelectionIds()
        if (validMulti.size >= 2) {
            val curInfo = stateCur.selectedTransformInfo() ?: return
            val fx = wRatio?.let { (it / curInfo.widthRatio.coerceAtLeast(0.02f)).coerceIn(0.15f, 4.0f) } ?: 1f
            val fy = hRatio?.let { (it / curInfo.heightRatio.coerceAtLeast(0.02f)).coerceIn(0.15f, 4.0f) }
                ?: if (wRatio != null && curInfo.aspectLocked) fx else 1f
            val finalFx = if (wRatio == null && hRatio != null && curInfo.aspectLocked) fy else fx
            _uiState.update { state ->
                state.copy(
                    workingSnapshot = MultiObjectTransformEngine.resizeSelectionAroundPivot(
                        snapshot = state.workingSnapshot,
                        selectedIds = validMulti,
                        factorX = finalFx,
                        factorY = fy,
                        pivotX = curInfo.x,
                        pivotY = curInfo.y,
                        canvasWidth = cw,
                        canvasHeight = ch
                    )
                )
            }
            commitWorkingIfIdle()
            return
        }
        val id = stateCur.selectedTransformTargetId() ?: return
        val info = ObjectTransformManager.getTransformInfo(stateCur.workingSnapshot, id, cw, ch) ?: return
        _uiState.update { state ->
            val updated = if (info.isGroup) {
                val factor = when {
                    wRatio != null -> (wRatio / info.widthRatio.coerceAtLeast(0.02f)).coerceIn(0.15f, 4.0f)
                    hRatio != null -> (hRatio / info.heightRatio.coerceAtLeast(0.02f)).coerceIn(0.15f, 4.0f)
                    else -> 1f
                }
                ObjectTransformManager.resizeObjectByFactors(state.workingSnapshot, id, factor, factor, cw, ch)
            } else {
                ObjectTransformManager.setObjectWidthHeight(state.workingSnapshot, id, wRatio, hRatio, cw, ch)
            }
            state.copy(workingSnapshot = updated)
        }
        commitWorkingIfIdle()
    }

    fun setTransformRotation(degrees: Float, isDelta: Boolean = false) {
        val stateCur = _uiState.value
        val validMulti = stateCur.validMultiSelectionIds()
        if (validMulti.size >= 2) {
            val curInfo = stateCur.selectedTransformInfo() ?: return
            val cw = effectiveDocWidth(stateCur)
            val ch = effectiveDocHeight(stateCur)
            val delta = if (isDelta) degrees else degrees - curInfo.rotationDegrees
            _uiState.update { state ->
                state.copy(
                    workingSnapshot = MultiObjectTransformEngine.rotateSelectionAroundPivot(
                        snapshot = state.workingSnapshot,
                        selectedIds = validMulti,
                        deltaDegrees = delta,
                        pivotX = curInfo.x,
                        pivotY = curInfo.y,
                        canvasWidth = cw,
                        canvasHeight = ch
                    )
                )
            }
            commitWorkingIfIdle()
            return
        }
        val id = stateCur.selectedTransformTargetId() ?: return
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
        commitWorkingIfIdle()
    }

    fun setTransformFlip(horizontal: Boolean, vertical: Boolean) {
        val stateCur = _uiState.value
        val targets = stateCur.validMultiSelectionIds().ifEmpty {
            setOfNotNull(stateCur.selectedTransformTargetId())
        }
        if (targets.isEmpty()) return
        _uiState.update { state ->
            state.copy(
                workingSnapshot = MultiObjectTransformEngine.flipSelection(
                    snapshot = state.workingSnapshot,
                    selectedIds = targets,
                    horizontal = horizontal,
                    vertical = vertical,
                    canvasWidth = effectiveDocWidth(state),
                    canvasHeight = effectiveDocHeight(state)
                )
            )
        }
        commitWorkingIfIdle()
    }

    fun resetSelectedTransform() {
        val stateCur = _uiState.value
        val targets = stateCur.validMultiSelectionIds().ifEmpty {
            setOfNotNull(stateCur.selectedTransformTargetId())
        }
        if (targets.isEmpty()) return
        _uiState.update { state ->
            state.copy(
                workingSnapshot = MultiObjectTransformEngine.resetTransform(state.workingSnapshot, targets)
            )
        }
        commitWorkingIfIdle()
    }

    fun setTransformOpacity(opacity: Float) {
        val stateCur = _uiState.value
        val validMulti = stateCur.validMultiSelectionIds()
        if (validMulti.size >= 2) {
            val units = MultiObjectTransformEngine.resolveTopLevelUnits(stateCur.workingSnapshot, validMulti)
            _uiState.update { state ->
                var snap = state.workingSnapshot
                units.forEach { uid ->
                    snap = ObjectTransformManager.setObjectOpacity(snap, uid, opacity)
                }
                state.copy(workingSnapshot = snap)
            }
            return
        }
        val id = stateCur.selectedTransformTargetId() ?: return
        _uiState.update { state ->
            state.copy(workingSnapshot = ObjectTransformManager.setObjectOpacity(state.workingSnapshot, id, opacity))
        }
    }

    fun nudgeSelectedTransformObject(dx: Float, dy: Float) {
        val stateCur = _uiState.value
        val validMulti = stateCur.validMultiSelectionIds()
        if (validMulti.size >= 2) {
            moveMultiSelectionByDelta(dx, dy)
            commitWorkingIfIdle()
            return
        }
        val id = stateCur.selectedTransformTargetId() ?: return
        _uiState.update { state ->
            val cw = effectiveDocWidth(state)
            val ch = effectiveDocHeight(state)
            val info = ObjectTransformManager.getTransformInfo(state.workingSnapshot, id, cw, ch) ?: return@update state
            state.copy(workingSnapshot = ObjectTransformManager.moveObject(state.workingSnapshot, id, info.x + dx, info.y + dy, cw, ch))
        }
        commitWorkingIfIdle()
    }

    fun alignSelectedObject(action: ObjectAlignmentAction) {
        val stateCur = _uiState.value
        val targets = stateCur.validMultiSelectionIds().ifEmpty {
            setOfNotNull(stateCur.selectedTransformTargetId())
        }
        if (targets.isEmpty()) return
        _uiState.update { state ->
            state.copy(
                workingSnapshot = ObjectAlignmentManager.alignOrDistributeSelection(
                    snapshot = state.workingSnapshot,
                    selectedIds = targets,
                    action = action,
                    canvasWidth = effectiveDocWidth(state),
                    canvasHeight = effectiveDocHeight(state)
                )
            )
        }
        commitWorkingIfIdle()
    }

    fun toggleSnappingEnabled() {
        _uiState.update { state ->
            val nextEnabled = !state.workingSnapshot.snappingEnabled
            state.copy(
                workingSnapshot = state.workingSnapshot.copy(
                    snappingEnabled = nextEnabled,
                    snapSettings = state.workingSnapshot.snapSettings.copy(snapEnabled = nextEnabled)
                )
            )
        }
        commitWorkingIfIdle()
    }

    fun toggleSnapToObjects() {
        _uiState.update { state ->
            val cfg = state.workingSnapshot.snapSettings
            state.copy(workingSnapshot = state.workingSnapshot.copy(snapSettings = cfg.copy(snapToObjects = !cfg.snapToObjects)))
        }
        commitWorkingIfIdle()
    }

    fun toggleSnapToGrid() {
        _uiState.update { state ->
            val next = !state.workingSnapshot.gridSettings.snapToGrid
            state.copy(
                workingSnapshot = state.workingSnapshot.copy(
                    gridSettings = state.workingSnapshot.gridSettings.copy(snapToGrid = next),
                    snapSettings = state.workingSnapshot.snapSettings.copy(snapToGrid = next)
                )
            )
        }
        commitWorkingIfIdle()
    }

    fun toggleSnapToGuides() {
        _uiState.update { state ->
            val next = !state.workingSnapshot.rulerSettings.snapToGuides
            state.copy(
                workingSnapshot = state.workingSnapshot.copy(
                    rulerSettings = state.workingSnapshot.rulerSettings.copy(snapToGuides = next),
                    snapSettings = state.workingSnapshot.snapSettings.copy(snapToGuides = next)
                )
            )
        }
        commitWorkingIfIdle()
    }

    fun toggleSnapToCanvasCenter() {
        _uiState.update { state ->
            val cfg = state.workingSnapshot.snapSettings
            state.copy(workingSnapshot = state.workingSnapshot.copy(snapSettings = cfg.copy(snapToCanvasCenter = !cfg.snapToCanvasCenter)))
        }
        commitWorkingIfIdle()
    }

    fun toggleDistanceIndicators() {
        _uiState.update { state ->
            val cfg = state.workingSnapshot.snapSettings
            state.copy(workingSnapshot = state.workingSnapshot.copy(snapSettings = cfg.copy(showDistanceIndicators = !cfg.showDistanceIndicators)))
        }
        commitWorkingIfIdle()
    }

    fun setSnapSensitivityPx(sensitivityPx: Float) {
        val clamped = sensitivityPx.coerceIn(4f, 48f)
        _uiState.update { state ->
            state.copy(
                workingSnapshot = state.workingSnapshot.copy(
                    snapSettings = state.workingSnapshot.snapSettings.copy(sensitivityPx = clamped)
                )
            )
        }
    }

    fun toggleRulers() {
        _uiState.update { state ->
            val rs = state.workingSnapshot.rulerSettings
            state.copy(workingSnapshot = state.workingSnapshot.copy(rulerSettings = rs.copy(showRulers = !rs.showRulers)))
        }
        commitWorkingIfIdle()
    }

    fun toggleGuides() {
        _uiState.update { state ->
            val rs = state.workingSnapshot.rulerSettings
            state.copy(workingSnapshot = state.workingSnapshot.copy(rulerSettings = rs.copy(showGuides = !rs.showGuides)))
        }
        commitWorkingIfIdle()
    }

    fun toggleLockGuides() {
        _uiState.update { state ->
            val rs = state.workingSnapshot.rulerSettings
            state.copy(workingSnapshot = state.workingSnapshot.copy(rulerSettings = rs.copy(lockGuides = !rs.lockGuides)))
        }
        commitWorkingIfIdle()
    }

    fun toggleGrid() {
        _uiState.update { state ->
            val gs = state.workingSnapshot.gridSettings
            state.copy(workingSnapshot = state.workingSnapshot.copy(gridSettings = gs.copy(showGrid = !gs.showGrid)))
        }
        commitWorkingIfIdle()
    }

    fun setGridSpacingPx(spacingPx: Float) {
        val clamped = spacingPx.coerceIn(8f, 512f)
        _uiState.update { state ->
            val gs = state.workingSnapshot.gridSettings
            state.copy(workingSnapshot = state.workingSnapshot.copy(gridSettings = gs.copy(gridSpacingPx = clamped)))
        }
    }

    fun addGuide(orientation: GuideOrientation, normPos: Float, isCenter: Boolean = false): String {
        val newId = "guide_${UUID.randomUUID()}"
        val guide = CanvasGuide(
            id = newId,
            orientation = orientation,
            normPosition = normPos.coerceIn(0f, 1f),
            isCenterGuide = isCenter
        )
        _uiState.update { state ->
            val rs = state.workingSnapshot.rulerSettings
            state.copy(
                selectedGuideId = newId,
                workingSnapshot = state.workingSnapshot.copy(
                    guides = state.workingSnapshot.guides + guide,
                    rulerSettings = rs.copy(showGuides = true)
                )
            )
        }
        commitWorkingIfIdle()
        return newId
    }

    fun moveGuide(guideId: String, normPos: Float, commit: Boolean = false) {
        val clamped = normPos.coerceIn(0f, 1f)
        _uiState.update { state ->
            if (state.activeTool == null && directDragBaselineSnapshot == null) {
                directDragBaselineSnapshot = state.committedSnapshot
            }
            val nextGuides = state.workingSnapshot.guides.map { g ->
                if (g.id == guideId && !g.isLocked && !state.workingSnapshot.rulerSettings.lockGuides) {
                    g.copy(normPosition = clamped)
                } else g
            }
            state.copy(
                selectedGuideId = guideId,
                workingSnapshot = state.workingSnapshot.copy(guides = nextGuides)
            )
        }
        if (commit) {
            finishOverlayDrag()
        }
    }

    fun deleteGuide(guideId: String) {
        _uiState.update { state ->
            state.copy(
                selectedGuideId = if (state.selectedGuideId == guideId) null else state.selectedGuideId,
                workingSnapshot = state.workingSnapshot.copy(
                    guides = state.workingSnapshot.guides.filterNot { it.id == guideId }
                )
            )
        }
        commitWorkingIfIdle()
    }

    fun toggleGuideLock(guideId: String) {
        _uiState.update { state ->
            state.copy(
                workingSnapshot = state.workingSnapshot.copy(
                    guides = state.workingSnapshot.guides.map { g ->
                        if (g.id == guideId) g.copy(isLocked = !g.isLocked) else g
                    }
                )
            )
        }
        commitWorkingIfIdle()
    }

    fun addCenterGuides() {
        _uiState.update { state ->
            val existing = state.workingSnapshot.guides
            val hasCenterH = existing.any { it.orientation == GuideOrientation.HORIZONTAL && kotlin.math.abs(it.normPosition - 0.5f) < 0.002f }
            val hasCenterV = existing.any { it.orientation == GuideOrientation.VERTICAL && kotlin.math.abs(it.normPosition - 0.5f) < 0.002f }
            val added = buildList {
                if (!hasCenterV) add(CanvasGuide(id = "guide_center_v_${UUID.randomUUID()}", orientation = GuideOrientation.VERTICAL, normPosition = 0.5f, isCenterGuide = true))
                if (!hasCenterH) add(CanvasGuide(id = "guide_center_h_${UUID.randomUUID()}", orientation = GuideOrientation.HORIZONTAL, normPosition = 0.5f, isCenterGuide = true))
            }
            state.copy(
                workingSnapshot = state.workingSnapshot.copy(
                    guides = existing + added,
                    rulerSettings = state.workingSnapshot.rulerSettings.copy(showGuides = true)
                )
            )
        }
        commitWorkingIfIdle()
    }

    fun clearAllGuides() {
        _uiState.update { state ->
            state.copy(
                selectedGuideId = null,
                workingSnapshot = state.workingSnapshot.copy(guides = emptyList())
            )
        }
        commitWorkingIfIdle()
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
            com.pixora.studio.storage.ProjectRecoveryManager.clearDraft(ctx)
        }
    }

    fun scheduleAutoSaveDraft() {
        val ctx = appContextRef ?: return
        val proj = buildProjectDocument(ctx) ?: return
        if (!_uiState.value.hasUnsavedChanges) return
        autoSaveJob?.cancel()
        autoSaveJob = viewModelScope.launch {
            delay(1200)
            com.pixora.studio.storage.ProjectRecoveryManager.saveDraftAtomicAsync(ctx, proj)
        }
    }

    fun flushAutoSaveDraft(context: Context? = null) {
        val ctx = context?.applicationContext ?: appContextRef ?: return
        val state = _uiState.value
        if (!state.hasImage || !state.hasUnsavedChanges) return
        val proj = buildProjectDocument(ctx) ?: return
        autoSaveJob?.cancel()
        viewModelScope.launch {
            com.pixora.studio.storage.ProjectRecoveryManager.saveDraftAtomicAsync(ctx, proj)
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

    // --- Background Studio (Phase 06: Transparent, Solid, Multi-stop Gradients, Scenes, Textures, Saved Presets, Framing & Blur) ---

    fun setBackgroundNone() {
        setBackgroundTransparent()
    }

    fun setBackgroundTransparent() {
        _uiState.update { state ->
            state.copy(
                isTransparentCanvas = true,
                canvasBackgroundColor = Color.TRANSPARENT,
                hasAlpha = true,
                workingSnapshot = state.workingSnapshot.copy(
                    background = BackgroundState(
                        mode = BackgroundMode.TRANSPARENT,
                        solidColor = Color.TRANSPARENT,
                        paddingPercent = state.workingSnapshot.background.paddingPercent,
                        isVisible = true
                    )
                )
            )
        }
        scheduleRender(immediate = true)
    }

    fun setBackgroundSolid(colorInt: Int) {
        applySolidOrCustomBackground(colorInt, isCustom = false, recordRecent = true)
    }

    fun setBackgroundCustomColor(colorInt: Int) {
        applySolidOrCustomBackground(colorInt, isCustom = true, recordRecent = true)
    }

    private fun applySolidOrCustomBackground(
        colorInt: Int,
        isCustom: Boolean,
        recordRecent: Boolean = true
    ) {
        if (recordRecent && Color.alpha(colorInt) > 0) {
            ColorStudioManager.recordRecentColor(appContextRef, colorInt)
        }
        _uiState.update { state ->
            val currentBg = state.workingSnapshot.background
            val isTrans = Color.alpha(colorInt) == 0 && (currentBg.textureConfig == null || currentBg.textureConfig.opacity <= 0.01f)
            val nextBg = currentBg.copy(
                mode = when {
                    Color.alpha(colorInt) == 0 -> BackgroundMode.TRANSPARENT
                    isCustom -> BackgroundMode.CUSTOM_COLOR
                    else -> BackgroundMode.SOLID
                },
                solidColor = colorInt,
                isVisible = true
            )
            state.copy(
                isTransparentCanvas = nextBg.isTransparent(),
                canvasBackgroundColor = colorInt,
                hasAlpha = nextBg.isTransparent(),
                workingSnapshot = state.workingSnapshot.copy(background = nextBg),
                studioRefreshTick = if (recordRecent) state.studioRefreshTick + 1 else state.studioRefreshTick
            )
        }
        scheduleRender(immediate = true)
    }

    fun setBackgroundGradient(preset: BackgroundGradientPreset) {
        _uiState.update { state ->
            val currentBg = state.workingSnapshot.background
            val nextBg = currentBg.copy(
                mode = BackgroundMode.GRADIENT,
                gradientPreset = preset,
                useCustomGradient = false,
                gradientStops = listOf(
                    BackgroundGradientStop(preset.startColor, 0f),
                    BackgroundGradientStop(preset.endColor, 1f)
                ),
                isVisible = true
            )
            state.copy(
                isTransparentCanvas = nextBg.isTransparent(),
                canvasBackgroundColor = preset.startColor,
                hasAlpha = nextBg.isTransparent(),
                workingSnapshot = state.workingSnapshot.copy(background = nextBg)
            )
        }
        scheduleRender(immediate = true)
    }

    fun setBackgroundCustomGradient(startColor: Int, endColor: Int, angleDegrees: Float = 45f) {
        _uiState.update { state ->
            val currentBg = state.workingSnapshot.background
            val stops = listOf(
                BackgroundGradientStop(startColor, 0f),
                BackgroundGradientStop(endColor, 1f)
            )
            val nextBg = currentBg.copy(
                mode = BackgroundMode.GRADIENT,
                useCustomGradient = true,
                customGradientStartColor = startColor,
                customGradientEndColor = endColor,
                customGradientAngle = angleDegrees,
                gradientStops = stops,
                isVisible = true
            )
            state.copy(
                isTransparentCanvas = nextBg.isTransparent(),
                canvasBackgroundColor = startColor,
                hasAlpha = nextBg.isTransparent(),
                workingSnapshot = state.workingSnapshot.copy(background = nextBg)
            )
        }
        scheduleRender(immediate = true)
    }

    fun setBackgroundGradientConfig(
        type: BackgroundGradientType? = null,
        stops: List<BackgroundGradientStop>? = null,
        angleDegrees: Float? = null,
        centerX: Float? = null,
        centerY: Float? = null,
        scale: Float? = null,
        immediate: Boolean = true
    ) {
        _uiState.update { state ->
            val cur = state.workingSnapshot.background
            val resolvedStops = (stops ?: cur.effectiveGradientStops())
                .sortedBy { it.position }
                .map { BackgroundGradientStop(it.colorInt, it.position.coerceIn(0f, 1f)) }
            val nextBg = cur.copy(
                mode = BackgroundMode.GRADIENT,
                useCustomGradient = true,
                gradientType = type ?: cur.gradientType,
                gradientStops = resolvedStops,
                customGradientStartColor = resolvedStops.firstOrNull()?.colorInt ?: cur.customGradientStartColor,
                customGradientEndColor = resolvedStops.lastOrNull()?.colorInt ?: cur.customGradientEndColor,
                customGradientAngle = angleDegrees?.coerceIn(0f, 360f) ?: cur.customGradientAngle,
                gradientCenterX = centerX?.coerceIn(0f, 1f) ?: cur.gradientCenterX,
                gradientCenterY = centerY?.coerceIn(0f, 1f) ?: cur.gradientCenterY,
                gradientScale = scale?.coerceIn(0.25f, 3.0f) ?: cur.gradientScale,
                isVisible = true
            )
            state.copy(
                isTransparentCanvas = nextBg.isTransparent(),
                canvasBackgroundColor = nextBg.customGradientStartColor,
                hasAlpha = nextBg.isTransparent(),
                workingSnapshot = state.workingSnapshot.copy(background = nextBg)
            )
        }
        scheduleRender(immediate = immediate)
    }

    fun setBackgroundSceneOrTextureAsset(context: Context, asset: BackgroundAssetItem) {
        appContextRef = context.applicationContext
        _uiState.update { state ->
            val cur = state.workingSnapshot.background
            val nextBg = if (asset.isTexture) {
                val baseMode = if (cur.mode == BackgroundMode.NONE) BackgroundMode.TRANSPARENT else cur.mode
                cur.copy(
                    mode = baseMode,
                    isVisible = true,
                    textureConfig = BackgroundTextureConfig(
                        textureId = asset.id,
                        scale = cur.textureConfig?.scale ?: 1f,
                        offsetX = 0f,
                        offsetY = 0f,
                        rotationDegrees = 0f,
                        opacity = cur.textureConfig?.opacity?.takeIf { it > 0.05f } ?: 0.85f,
                        tintColor = cur.textureConfig?.tintColor ?: Color.TRANSPARENT
                    )
                )
            } else {
                cur.copy(
                    mode = BackgroundMode.IMAGE,
                    builtinAssetId = asset.id,
                    imageUriString = null,
                    cachedImagePath = null,
                    textureConfig = null,
                    imageZoom = 1f,
                    imageOffsetX = 0f,
                    imageOffsetY = 0f,
                    imageRotation = 0f,
                    imageFlipH = false,
                    imageFlipV = false,
                    isVisible = true
                )
            }
            state.copy(
                isTransparentCanvas = nextBg.isTransparent(),
                hasAlpha = nextBg.isTransparent(),
                workingSnapshot = state.workingSnapshot.copy(background = nextBg)
            )
        }
        scheduleRender(immediate = true)
    }

    fun updateBackgroundTexture(
        immediate: Boolean = false,
        transform: (BackgroundTextureConfig) -> BackgroundTextureConfig
    ) {
        _uiState.update { state ->
            val cur = state.workingSnapshot.background
            val existing = cur.textureConfig ?: return@update state
            val nextBg = cur.copy(textureConfig = transform(existing))
            state.copy(
                isTransparentCanvas = nextBg.isTransparent(),
                hasAlpha = nextBg.isTransparent(),
                workingSnapshot = state.workingSnapshot.copy(background = nextBg)
            )
        }
        scheduleRender(immediate = immediate)
    }

    fun clearBackgroundTexture() {
        _uiState.update { state ->
            val cur = state.workingSnapshot.background
            val nextBg = cur.copy(textureConfig = null)
            state.copy(
                isTransparentCanvas = nextBg.isTransparent(),
                hasAlpha = nextBg.isTransparent(),
                workingSnapshot = state.workingSnapshot.copy(background = nextBg)
            )
        }
        scheduleRender(immediate = true)
    }

    fun updateBackgroundState(
        immediate: Boolean = false,
        transform: (BackgroundState) -> BackgroundState
    ) {
        _uiState.update { state ->
            val nextBg = transform(state.workingSnapshot.background)
            state.copy(
                isTransparentCanvas = nextBg.isTransparent(),
                hasAlpha = nextBg.isTransparent(),
                workingSnapshot = state.workingSnapshot.copy(background = nextBg)
            )
        }
        scheduleRender(immediate = immediate)
    }

    fun updateBackgroundOpacity(opacity: Float, immediate: Boolean = false) {
        updateBackgroundState(immediate = immediate) { bg ->
            bg.copy(opacity = opacity.coerceIn(0f, 1f))
        }
    }

    fun updateBackgroundBlur(radius: Float, immediate: Boolean = false) {
        updateBackgroundState(immediate = immediate) { bg ->
            bg.copy(blurRadius = radius.coerceIn(0f, 25f))
        }
    }

    fun resetBackgroundBlur() {
        updateBackgroundState(immediate = true) { bg ->
            bg.copy(blurRadius = 0f)
        }
    }

    fun setBackgroundImageUri(context: Context, uri: Uri) {
        appContextRef = context.applicationContext
        viewModelScope.launch {
            val cached = ImageLoaderHelper.cacheBackgroundUri(context.applicationContext, uri)
            cached.onSuccess { path ->
                _uiState.update { state ->
                    val currentBg = state.workingSnapshot.background
                    val nextBg = currentBg.copy(
                        mode = BackgroundMode.IMAGE,
                        imageUriString = uri.toString(),
                        cachedImagePath = path,
                        builtinAssetId = null,
                        imageZoom = 1f,
                        imageOffsetX = 0f,
                        imageOffsetY = 0f,
                        imageRotation = 0f,
                        imageFlipH = false,
                        imageFlipV = false,
                        isVisible = true
                    )
                    state.copy(
                        isTransparentCanvas = false,
                        hasAlpha = false,
                        workingSnapshot = state.workingSnapshot.copy(background = nextBg)
                    )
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

    fun saveCurrentBackgroundPreset(context: Context, name: String): SavedBackgroundPreset? {
        val currentBg = _uiState.value.workingSnapshot.background
        val saved = ColorStudioManager.saveBackgroundPreset(context, name, currentBg)
        bumpStudioRefresh()
        return saved
    }

    fun applySavedBackgroundPreset(preset: SavedBackgroundPreset) {
        _uiState.update { state ->
            val nextBg = preset.state.copy(isVisible = true)
            val nextColor = if (nextBg.mode == BackgroundMode.SOLID || nextBg.mode == BackgroundMode.CUSTOM_COLOR) {
                nextBg.solidColor
            } else {
                Color.TRANSPARENT
            }
            state.copy(
                isTransparentCanvas = nextBg.isTransparent(),
                canvasBackgroundColor = nextColor,
                hasAlpha = nextBg.isTransparent(),
                workingSnapshot = state.workingSnapshot.copy(background = nextBg)
            )
        }
        scheduleRender(immediate = true)
    }

    fun deleteSavedBackgroundPreset(context: Context, presetId: String) {
        ColorStudioManager.deleteBackgroundPreset(context, presetId)
        bumpStudioRefresh()
    }

    // --- Enhanced Phase 05 / 05.1 Layers System ---

    private fun commitWorkingIfIdle(
        selectedOverlayId: String? = _uiState.value.selectedOverlayLayerId,
        needsBitmapRender: Boolean = false
    ) {
        val state = _uiState.value
        if (state.activeTool != null) return
        val nextSnap = state.workingSnapshot
        if (nextSnap == state.committedSnapshot) return
        commitLayerSnapshot(
            nextSnap = nextSnap,
            selectedOverlayId = selectedOverlayId,
            needsBitmapRender = needsBitmapRender
        )
    }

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
        directDragBaselineSnapshot = null
        val nextTransparent = nextSnap.background.isTransparent()
        val nextBgColor = if (nextSnap.background.mode == BackgroundMode.SOLID ||
            nextSnap.background.mode == BackgroundMode.CUSTOM_COLOR
        ) {
            nextSnap.background.solidColor
        } else {
            Color.TRANSPARENT
        }
        _uiState.update { state ->
            state.copy(
                workingSnapshot = nextSnap,
                committedSnapshot = nextSnap,
                selectedOverlayLayerId = selectedOverlayId,
                fxTargetLayerId = selectedOverlayId?.takeIf { nextSnap.hasOverlayOrGroupId(it) },
                selectedLayerIds = selectedLayerIds,
                isTransparentCanvas = nextTransparent,
                canvasBackgroundColor = nextBgColor,
                hasAlpha = nextTransparent,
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
        selectOverlayLayer(item.id)
        _uiState.update {
            it.copy(rangeAnchorLayerId = item.id)
        }
    }

    fun toggleLayerMultiSelect(layerId: String) {
        if (!_uiState.value.workingSnapshot.hasOverlayOrGroupId(layerId)) return
        _uiState.update { state ->
            val next = state.selectedLayerIds.toMutableSet()
            if (layerId in next) next.remove(layerId) else next.add(layerId)
            state.copy(
                selectedOverlayLayerId = layerId,
                fxTargetLayerId = layerId,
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
            val orderedUi = state.workingSnapshot.buildOrderedLayers(
                state.originalWidth,
                state.originalHeight,
                includeBackgroundLayer = false
            ).map { it.id }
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
                val cleanLabel = imported.displayName.takeIf { it.isNotBlank() }
                    ?: "Image %02d".format(java.util.Locale.US, layerNum)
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
            refreshThumbnailsForSelection()
            _uiState.update { it.copy(isComparingBefore = false) }
            onComplete?.invoke(newLayers.size)
        }
    }

    fun toggleLayerVisibility(item: EditorLayerItem) {
        val nextSnap = LayerOperationsManager.toggleVisibility(_uiState.value.workingSnapshot, item.id)
        val isBg = item.id == EditorLayerItem.LAYER_BACKGROUND_ID
        commitLayerSnapshot(nextSnap = nextSnap, needsBitmapRender = isBg)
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
        commitLayerSnapshot(nextSnap = nextSnap, needsBitmapRender = false)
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

    fun duplicateSelectedLayers() {
        val state = _uiState.value
        val targetIds = if (state.selectedLayerIds.isNotEmpty()) {
            state.selectedLayerIds
        } else {
            setOfNotNull(state.selectedOverlayLayerId)
        }
        if (targetIds.isEmpty()) return
        var currentSnap = state.workingSnapshot
        val createdIds = linkedSetOf<String>()
        val docW = effectiveDocWidth(state)
        val docH = effectiveDocHeight(state)
        MultiObjectTransformEngine.resolveTopLevelUnits(currentSnap, targetIds).forEach { id ->
            val (next, newId) = LayerOperationsManager.duplicateById(currentSnap, id, docW, docH)
            currentSnap = next
            if (newId != null) createdIds.add(newId)
        }
        if (currentSnap == state.workingSnapshot || createdIds.isEmpty()) return
        commitLayerSnapshot(
            nextSnap = currentSnap,
            selectedOverlayId = createdIds.lastOrNull() ?: state.selectedOverlayLayerId,
            selectedLayerIds = if (createdIds.size >= 2) createdIds else emptySet()
        )
    }

    fun groupSelectedLayers(groupName: String? = null) {
        val state = _uiState.value
        val valid = state.validMultiSelectionIds()
        val ids = if (valid.size >= 2) valid else return
        val label = groupName?.takeIf { it.isNotBlank() }
            ?: "Group — %02d".format(java.util.Locale.US, state.workingSnapshot.groups.size + 1)
        val (nextSnap, groupId) = LayerOperationsManager.groupSelectedLayers(state.workingSnapshot, ids, label)
        if (groupId == null) return
        commitLayerSnapshot(
            nextSnap = nextSnap,
            selectedOverlayId = groupId,
            selectedLayerIds = emptySet()
        )
        _uiState.update { it.copy(isMultiSelectMode = false) }
    }

    fun ungroupLayer(groupId: String) {
        val snap = _uiState.value.workingSnapshot
        val directChildGroups = snap.getGroupDirectChildGroupIds(groupId)
        val directChildLeaves = snap.effectiveOverlayOrder().filter { snap.getOverlayParentGroupId(it) == groupId }
        val restored = (directChildGroups + directChildLeaves).toSet()
        val nextSnap = LayerOperationsManager.ungroup(snap, groupId)
        val nextPrimary = restored.lastOrNull()
        commitLayerSnapshot(
            nextSnap = nextSnap,
            selectedOverlayId = nextPrimary,
            selectedLayerIds = if (restored.size >= 2) restored else emptySet()
        )
    }

    fun ungroupSelected(): Boolean {
        val state = _uiState.value
        val snap = state.workingSnapshot
        val targetGroupId = state.selectedOverlayLayerId?.takeIf { snap.findGroup(it) != null }
            ?: state.selectedLayerIds.firstOrNull { snap.findGroup(it) != null }
            ?: state.selectedOverlayLayerId?.let { snap.getOverlayParentGroupId(it) }
            ?: return false
        ungroupLayer(targetGroupId)
        return true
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
        val nextSnap = LayerOperationsManager.deleteByIds(state.workingSnapshot, setOf(layerId))
        val nextSel = if (state.selectedOverlayLayerId == layerId) nextSnap.effectiveOverlayOrder().lastOrNull() else state.selectedOverlayLayerId
        val isBg = layerId == EditorLayerItem.LAYER_BACKGROUND_ID
        commitLayerSnapshot(
            nextSnap = nextSnap,
            selectedOverlayId = nextSel,
            selectedLayerIds = state.selectedLayerIds - layerId,
            needsBitmapRender = isBg
        )
        refreshThumbnailsForSelection()
    }

    fun deleteSelectedLayersBatch() {
        val state = _uiState.value
        val targetIds = if (state.selectedLayerIds.isNotEmpty()) {
            state.selectedLayerIds
        } else {
            setOfNotNull(state.selectedOverlayLayerId)
        }
        if (targetIds.isEmpty()) return
        val nextSnap = LayerOperationsManager.deleteByIds(state.workingSnapshot, targetIds)
        val remainingSel = state.selectedOverlayLayerId?.takeIf { it !in targetIds }
            ?: nextSnap.effectiveOverlayOrder().lastOrNull()
        val includesBg = EditorLayerItem.LAYER_BACKGROUND_ID in targetIds
        commitLayerSnapshot(
            nextSnap = nextSnap,
            selectedOverlayId = remainingSel,
            selectedLayerIds = emptySet(),
            needsBitmapRender = includesBg
        )
        refreshThumbnailsForSelection()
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
        if (targetIds.size < 2 || !state.hasImage) {
            onComplete?.invoke(false)
            return
        }
        val docW = effectiveDocWidth(state)
        val docH = effectiveDocHeight(state)

        viewModelScope.launch {
            val nextSnap = withContext(Dispatchers.Default) {
                LayerOperationsManager.mergeSelectedLayers(
                    context = context.applicationContext,
                    snapshot = snap,
                    selectedIds = targetIds,
                    canvasWidth = docW,
                    canvasHeight = docH,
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
                        backgroundColor = Color.TRANSPARENT,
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
            val newMergedId = flattenedSnap.mergedLayers.lastOrNull()?.id
            commitLayerSnapshot(
                nextSnap = flattenedSnap,
                selectedOverlayId = newMergedId,
                selectedLayerIds = emptySet(),
                needsBitmapRender = true
            )
            _uiState.update {
                it.copy(
                    isTransparentCanvas = true,
                    canvasBackgroundColor = Color.TRANSPARENT,
                    hasAlpha = true
                )
            }
            onComplete?.invoke(true)
        }
    }

    fun exportSingleSelectedLayer(
        context: Context,
        layerId: String,
        fileName: String,
        format: ExportFormat = ExportFormat.PNG,
        quality: Int = 100,
        solidFallbackColor: Int = Color.WHITE
    ) {
        val state = _uiState.value
        _uiState.update { it.copy(exportStatus = ExportStatus.Exporting) }
        viewModelScope.launch {
            val res = ImageExportManager.exportSingleLayer(
                context = context.applicationContext,
                snapshot = state.workingSnapshot,
                layerId = layerId,
                rawFileName = fileName,
                format = format,
                quality = quality,
                solidFallbackColor = solidFallbackColor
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
        fileName: String,
        solidBackgroundFallbackColor: Int = Color.WHITE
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
                blankBackgroundColor = state.canvasBackgroundColor,
                solidBackgroundFallbackColor = solidBackgroundFallbackColor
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

    // --- Crop, Thumbnail & Render Helpers ---

    private val pendingBgRemoverTargets =
        java.util.concurrent.ConcurrentHashMap<String, LayerOperationsManager.RasterizedBgRemoverTarget>()

    fun prepareLayerForBgRemover(
        context: Context,
        layerId: String
    ): LayerOperationsManager.RasterizedBgRemoverTarget? {
        if (layerId.isBlank()) return null
        val state = _uiState.value
        val snap = state.workingSnapshot
        if (snap.getOverlayLockMode(layerId).blocksEdit()) return null
        val prepared = LayerOperationsManager.rasterizeSingleOverlayForBgRemover(
            context = context.applicationContext,
            snapshot = snap,
            layerId = layerId,
            canvasWidth = effectiveDocWidth(state),
            canvasHeight = effectiveDocHeight(state)
        ) ?: return null
        pendingBgRemoverTargets[layerId] = prepared
        return prepared
    }

    fun applyCustomBgRemoverResult(layerId: String, newPngPath: String): Boolean {
        if (layerId.isBlank() || newPngPath.isBlank() || !File(newPngPath).exists()) return false
        val state = _uiState.value
        val before = state.committedSnapshot
        if (before.getOverlayLockMode(layerId).blocksEdit()) return false

        val cachedGeom = pendingBgRemoverTargets.remove(layerId)
        var oldPath: String? = null
        val after = when {
            before.findImageOverlay(layerId) != null -> before.copy(
                imageOverlays = before.imageOverlays.map { layer ->
                    if (layer.id == layerId) {
                        oldPath = layer.cachedImagePath
                        layer.copy(cachedImagePath = newPngPath)
                    } else {
                        layer
                    }
                }
            )
            before.findMergedLayer(layerId) != null -> before.copy(
                mergedLayers = before.mergedLayers.map { layer ->
                    if (layer.id == layerId) {
                        oldPath = layer.bakedPngPath
                        layer.copy(bakedPngPath = newPngPath)
                    } else {
                        layer
                    }
                }
            )
            before.findShapeLayer(layerId) != null -> {
                val shape = before.findShapeLayer(layerId)!!
                val merged = MergedOverlayLayer(
                    id = layerId,
                    customName = cachedGeom?.displayName ?: shape.customName ?: "Cutout Shape",
                    bakedPngPath = newPngPath,
                    x = cachedGeom?.centerNormX ?: shape.x,
                    y = cachedGeom?.centerNormY ?: shape.y,
                    widthRatio = cachedGeom?.widthRatio ?: shape.widthRatio,
                    heightRatio = cachedGeom?.heightRatio ?: shape.heightRatio,
                    rotationDegrees = 0f,
                    opacity = cachedGeom?.opacity ?: shape.opacity,
                    blendMode = cachedGeom?.blendMode ?: shape.blendMode,
                    isVisible = cachedGeom?.isVisible ?: shape.isVisible,
                    isLocked = shape.isLocked,
                    lockMode = shape.lockMode,
                    parentGroupId = shape.parentGroupId
                )
                before.copy(
                    shapeLayers = before.shapeLayers.filterNot { it.id == layerId },
                    mergedLayers = before.mergedLayers + merged,
                    effectStack = before.effectStack.filterNot { it.targetLayerId == layerId }
                )
            }
            before.findStickerLayer(layerId) != null -> {
                val sticker = before.findStickerLayer(layerId)!!
                val merged = MergedOverlayLayer(
                    id = layerId,
                    customName = cachedGeom?.displayName ?: sticker.customName ?: "Cutout Sticker",
                    bakedPngPath = newPngPath,
                    x = cachedGeom?.centerNormX ?: sticker.x,
                    y = cachedGeom?.centerNormY ?: sticker.y,
                    widthRatio = cachedGeom?.widthRatio ?: sticker.widthRatio,
                    heightRatio = cachedGeom?.heightRatio ?: sticker.heightRatio,
                    rotationDegrees = 0f,
                    opacity = cachedGeom?.opacity ?: sticker.opacity,
                    blendMode = cachedGeom?.blendMode ?: sticker.blendMode,
                    isVisible = cachedGeom?.isVisible ?: sticker.isVisible,
                    isLocked = sticker.isLocked,
                    lockMode = sticker.lockMode,
                    parentGroupId = sticker.parentGroupId
                )
                before.copy(
                    stickerLayers = before.stickerLayers.filterNot { it.id == layerId },
                    mergedLayers = before.mergedLayers + merged,
                    effectStack = before.effectStack.filterNot { it.targetLayerId == layerId }
                )
            }
            before.findTextLayer(layerId) != null -> {
                val textLayer = before.findTextLayer(layerId)!!
                val fallbackDim = (textLayer.scale * 0.35f).coerceIn(0.15f, 1.5f)
                val merged = MergedOverlayLayer(
                    id = layerId,
                    customName = cachedGeom?.displayName ?: textLayer.customName ?: textLayer.text.take(20),
                    bakedPngPath = newPngPath,
                    x = cachedGeom?.centerNormX ?: textLayer.x,
                    y = cachedGeom?.centerNormY ?: textLayer.y,
                    widthRatio = cachedGeom?.widthRatio ?: fallbackDim,
                    heightRatio = cachedGeom?.heightRatio ?: fallbackDim,
                    rotationDegrees = 0f,
                    opacity = cachedGeom?.opacity ?: textLayer.opacity,
                    blendMode = cachedGeom?.blendMode ?: textLayer.blendMode,
                    isVisible = cachedGeom?.isVisible ?: textLayer.isVisible,
                    isLocked = textLayer.isLocked,
                    lockMode = textLayer.lockMode,
                    parentGroupId = textLayer.parentGroupId
                )
                before.copy(
                    textLayers = before.textLayers.filterNot { it.id == layerId },
                    mergedLayers = before.mergedLayers + merged,
                    effectStack = before.effectStack.filterNot { it.targetLayerId == layerId }
                )
            }
            else -> return false
        }

        if (before == after) return false
        oldPath?.let { ImageOverlayRenderer.evictPathCache(it) }
        ImageOverlayRenderer.evictPathCache(newPngPath)

        historyManager.recordState(before, after)
        EditorSessionManager.updateActiveSnapshot(after, markDirty = true)
        panelBaselineSnapshot = after
        directDragBaselineSnapshot = null
        _uiState.update { cur ->
            cur.copy(
                committedSnapshot = after,
                workingSnapshot = after,
                selectedOverlayLayerId = layerId,
                fxTargetLayerId = layerId,
                canUndo = historyManager.canUndo(),
                canRedo = historyManager.canRedo(),
                isExportedClean = false
            )
        }
        refreshThumbnailsForSelection(force = true)
        scheduleRender(immediate = true)
        scheduleAutoSaveDraft()
        return true
    }

    private fun applyProportionalCropDimensions(
        baseline: EditorSnapshot,
        updated: EditorSnapshot,
        targetId: String?,
        @Suppress("UNUSED_PARAMETER") state: EditorUiState
    ): EditorSnapshot {
        if (targetId == null) return updated
        val oldImg = baseline.findImageOverlay(targetId)
        val curImg = updated.findImageOverlay(targetId)
        if (oldImg != null && curImg != null && oldImg.cropRect != curImg.cropRect) {
            val scaleX = curImg.cropRect.width / oldImg.cropRect.width.coerceAtLeast(0.05f)
            val scaleY = curImg.cropRect.height / oldImg.cropRect.height.coerceAtLeast(0.05f)
            var nextW = oldImg.widthRatio * scaleX
            var nextH = oldImg.heightRatio * scaleY
            val minDim = min(nextW, nextH)
            if (minDim < 0.06f && minDim > 0f) {
                val boost = 0.06f / minDim
                nextW *= boost
                nextH *= boost
            }
            val resizedLayer = curImg.copy(
                widthRatio = nextW.coerceIn(0.06f, 4f),
                heightRatio = nextH.coerceIn(0.06f, 4f)
            )
            return updated.copy(
                imageOverlays = updated.imageOverlays.map { if (it.id == targetId) resizedLayer else it }
            )
        }
        val oldMerged = baseline.findMergedLayer(targetId)
        val curMerged = updated.findMergedLayer(targetId)
        if (oldMerged != null && curMerged != null && oldMerged.cropRect != curMerged.cropRect) {
            val scaleX = curMerged.cropRect.width / oldMerged.cropRect.width.coerceAtLeast(0.05f)
            val scaleY = curMerged.cropRect.height / oldMerged.cropRect.height.coerceAtLeast(0.05f)
            var nextW = oldMerged.widthRatio * scaleX
            var nextH = oldMerged.heightRatio * scaleY
            val minDim = min(nextW, nextH)
            if (minDim < 0.06f && minDim > 0f) {
                val boost = 0.06f / minDim
                nextW *= boost
                nextH *= boost
            }
            val resizedLayer = curMerged.copy(
                widthRatio = nextW.coerceIn(0.06f, 4f),
                heightRatio = nextH.coerceIn(0.06f, 4f)
            )
            return updated.copy(
                mergedLayers = updated.mergedLayers.map { if (it.id == targetId) resizedLayer else it }
            )
        }
        return updated
    }

    private fun refreshCropPreviewBitmap() {
        val state = _uiState.value
        if (state.activeTool != EditorToolType.CROP) return
        val targetId = state.selectedOverlayLayerId ?: return
        val snap = state.workingSnapshot
        val imgLayer = snap.findImageOverlay(targetId)
        val mergedLayer = snap.findMergedLayer(targetId)
        val initialPath = imgLayer?.cachedImagePath ?: mergedLayer?.bakedPngPath
        val hasExistingPath = !initialPath.isNullOrBlank() && File(initialPath).exists()

        val turns = cropQuarterTurnsForSelectedLayer(snap, targetId)
        val straighten = imgLayer?.straightenDegrees ?: mergedLayer?.straightenDegrees ?: 0f
        val flipH = imgLayer?.flipHorizontal ?: mergedLayer?.flipHorizontal ?: false
        val flipV = imgLayer?.flipVertical ?: mergedLayer?.flipVertical ?: false
        val adj = imgLayer?.adjustments ?: mergedLayer?.adjustments ?: AdjustmentState()
        val flt = imgLayer?.filter ?: mergedLayer?.filter ?: FilterState()

        val cachedRaw = if (hasExistingPath) {
            ImageOverlayRenderer.peekCachedRawBitmap(initialPath!!)?.takeIf { !it.isRecycled }
        } else null
        val filterMatrix = ImageFilterManager.buildFilterColorMatrix(flt)
        val needsColor = !adj.isDefault() || filterMatrix != null || adj.vignette > 0.5f
        val transform = TransformState(
            rotationDegrees = turns,
            straightenDegrees = straighten,
            flipHorizontal = flipH,
            flipVertical = flipV,
            cropRect = NormalizedRect()
        )

        // Synchronous fast path: ALWAYS return an independent bitmap copy (never share LruCache reference)
        if (cachedRaw != null && !needsColor) {
            cropPreviewJob?.cancel()
            val builtSync = if (transform.isDefault()) {
                runCatching { cachedRaw.copy(Bitmap.Config.ARGB_8888, false) }.getOrNull()
            } else {
                val transformed = ImageTransformManager.applyTransform(cachedRaw, transform)
                if (transformed === cachedRaw) {
                    runCatching { cachedRaw.copy(Bitmap.Config.ARGB_8888, false) }.getOrNull()
                } else {
                    transformed
                }
            }
            if (builtSync != null && !builtSync.isRecycled) {
                _uiState.update { it.copy(cropPreviewBitmap = builtSync) }
                return
            }
        }

        cropPreviewJob?.cancel()
        cropPreviewJob = viewModelScope.launch {
            var newlyRecoveredPath: String? = null
            val built = withContext(Dispatchers.IO) {
                val resolvedPath = if (hasExistingPath) {
                    initialPath!!
                } else {
                    recoverLayerPathFromSessionOrigin()?.also { newlyRecoveredPath = it } ?: return@withContext null
                }
                val freshRaw = if (cachedRaw == null || cachedRaw.isRecycled) {
                    decodeSampledBitmapFromFile(resolvedPath, maxSide = 2560)
                } else null
                val raw = cachedRaw?.takeIf { !it.isRecycled } ?: freshRaw ?: return@withContext null
                val transformed = if (!transform.isDefault()) {
                    ImageTransformManager.applyTransform(raw, transform)
                } else {
                    raw
                }
                val finalBmp = if (needsColor) {
                    val out = ImageAdjustmentManager.applyAdjustments(
                        source = transformed,
                        adj = adj,
                        extraColorMatrix = filterMatrix,
                        totalVignette = adj.vignette
                    )
                    if (transformed !== raw && transformed !== out && !transformed.isRecycled) {
                        transformed.recycle()
                    }
                    out
                } else if (transformed === cachedRaw) {
                    runCatching { cachedRaw.copy(Bitmap.Config.ARGB_8888, false) }.getOrNull() ?: transformed
                } else {
                    transformed
                }
                if (freshRaw != null && freshRaw !== finalBmp && !freshRaw.isRecycled) {
                    freshRaw.recycle()
                }
                finalBmp
            }
            val recovered = newlyRecoveredPath
            if (!recovered.isNullOrBlank()) {
                _uiState.update { cur ->
                    val patchedWork = cur.workingSnapshot.copy(
                        imageOverlays = cur.workingSnapshot.imageOverlays.map {
                            if (it.id == targetId && (it.cachedImagePath.isBlank() || !File(it.cachedImagePath).exists())) {
                                it.copy(cachedImagePath = recovered)
                            } else it
                        }
                    )
                    val patchedCommit = cur.committedSnapshot.copy(
                        imageOverlays = cur.committedSnapshot.imageOverlays.map {
                            if (it.id == targetId && (it.cachedImagePath.isBlank() || !File(it.cachedImagePath).exists())) {
                                it.copy(cachedImagePath = recovered)
                            } else it
                        }
                    )
                    cur.copy(
                        workingSnapshot = patchedWork,
                        committedSnapshot = patchedCommit,
                        cropPreviewBitmap = if (cur.activeTool == EditorToolType.CROP) built else cur.cropPreviewBitmap
                    )
                }
                if (_uiState.value.activeTool != EditorToolType.CROP && built != null && built !== cachedRaw && !built.isRecycled) {
                    built.recycle()
                }
            } else if (_uiState.value.activeTool == EditorToolType.CROP) {
                _uiState.update { it.copy(cropPreviewBitmap = built) }
            } else if (built != null && built !== cachedRaw && !built.isRecycled) {
                built.recycle()
            }
        }
    }

    private fun recoverLayerPathFromSessionOrigin(): String? {
        val ctx = appContextRef ?: return null
        val doc = EditorSessionManager.getActiveDocument() ?: return null
        val loaded = ImageLoaderHelper.loadOriginalResolutionDataSync(
            context = ctx,
            uri = doc.openedOriginUri,
            drawableRes = doc.openedOriginDrawableRes,
            cachedFilePath = doc.cachedSourceFilePath
        ).getOrNull() ?: return null
        val pngPath = ImageLoaderHelper.cacheBitmapAsOverlayPng(ctx, loaded.previewBitmap)
        if (!loaded.previewBitmap.isRecycled) loaded.previewBitmap.recycle()
        return pngPath
    }

    private fun decodeSampledBitmapFromFile(path: String, maxSide: Int): Bitmap? {
        if (path.isBlank()) return null
        val f = File(path)
        if (!f.exists()) return null
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, opts)
        if (opts.outWidth <= 0 || opts.outHeight <= 0) return null
        val largest = max(opts.outWidth, opts.outHeight)
        var sample = 1
        while (largest / (sample * 2) >= maxSide) {
            sample *= 2
        }
        var decoded: Bitmap? = null
        repeat(3) {
            try {
                val dec = BitmapFactory.Options().apply {
                    inSampleSize = sample
                    inPreferredConfig = Bitmap.Config.ARGB_8888
                }
                decoded = BitmapFactory.decodeFile(path, dec)
                if (decoded != null) return@repeat
            } catch (_: OutOfMemoryError) {
                sample *= 2
            }
        }
        return decoded
    }

    fun renderTargetLayerPreviewBitmap(context: Context, maxSide: Int = 380): Bitmap? {
        val state = _uiState.value
        val snap = state.workingSnapshot
        val targetId = state.fxTargetLayerId ?: state.selectedOverlayLayerId
            ?: snap.imageOverlays.lastOrNull()?.id
            ?: snap.mergedLayers.lastOrNull()?.id
            ?: return null
        val img = snap.findImageOverlay(targetId)
        val merged = snap.findMergedLayer(targetId)
        val path = img?.cachedImagePath ?: merged?.bakedPngPath
        if (!path.isNullOrBlank()) {
            val cached = ImageOverlayRenderer.peekCachedRawBitmap(path)?.takeIf { !it.isRecycled }
            val fresh = if (cached == null) decodeSampledBitmapFromFile(path, maxSide) else null
            val raw = cached ?: fresh
            if (raw != null && !raw.isRecycled) {
                val cropRect = img?.cropRect ?: merged?.cropRect ?: NormalizedRect()
                val straighten = img?.straightenDegrees ?: merged?.straightenDegrees ?: 0f
                val flipH = img?.flipHorizontal ?: merged?.flipHorizontal ?: false
                val flipV = img?.flipVertical ?: merged?.flipVertical ?: false
                val tr = TransformState(
                    straightenDegrees = straighten,
                    flipHorizontal = flipH,
                    flipVertical = flipV,
                    cropRect = cropRect
                )
                val cropped = if (!tr.isDefault()) ImageTransformManager.applyTransform(raw, tr) else raw
                val scale = min(1f, maxSide.toFloat() / max(cropped.width, cropped.height).toFloat().coerceAtLeast(1f))
                val sw = (cropped.width * scale).roundToInt().coerceAtLeast(32)
                val sh = (cropped.height * scale).roundToInt().coerceAtLeast(32)
                val scaled = Bitmap.createScaledBitmap(cropped, sw, sh, true)
                if (cropped !== raw && cropped !== scaled && !cropped.isRecycled) cropped.recycle()
                if (fresh != null && fresh !== scaled && !fresh.isRecycled) fresh.recycle()
                return scaled
            }
        }
        return ImageOverlayRenderer.renderSingleLayerToBitmap(context.applicationContext, snap, targetId, maxSide)
    }

    fun refreshThumbnailsForSelection(force: Boolean = false) {
        val state = _uiState.value
        val snap = state.workingSnapshot
        val rasterId = state.selectedOverlayLayerId?.takeIf {
            snap.findImageOverlay(it) != null || snap.findMergedLayer(it) != null
        } ?: state.fxTargetLayerId?.takeIf {
            snap.findImageOverlay(it) != null || snap.findMergedLayer(it) != null
        } ?: snap.imageOverlays.lastOrNull()?.id ?: snap.mergedLayers.lastOrNull()?.id

        val fxLayerId = state.fxTargetLayerId ?: state.selectedOverlayLayerId ?: rasterId
        val img = snap.findImageOverlay(rasterId)
        val merged = snap.findMergedLayer(rasterId)
        val rasterPath = img?.cachedImagePath ?: merged?.bakedPngPath ?: ""
        val cropKey = img?.cropRect?.hashCode() ?: merged?.cropRect?.hashCode() ?: 0
        val newKey = "$rasterId|$fxLayerId|$rasterPath|$cropKey"
        if (!force && newKey == lastThumbnailKey && state.filterThumbnails.isNotEmpty() && state.effectThumbnails.isNotEmpty()) {
            return
        }
        lastThumbnailKey = newKey

        val fallbackPreview = state.originalPreviewBitmap
        val appCtx = appContextRef

        filterThumbJob?.cancel()
        effectThumbJob?.cancel()
        filterThumbJob = viewModelScope.launch {
            val baseSample = withContext(Dispatchers.Default) {
                var bmp: Bitmap? = null
                if (rasterPath.isNotBlank()) {
                    val raw = decodeSampledBitmapFromFile(rasterPath, maxSide = 160)
                    if (raw != null && !raw.isRecycled) {
                        val crop = img?.cropRect ?: merged?.cropRect ?: NormalizedRect()
                        val flipH = img?.flipHorizontal ?: merged?.flipHorizontal ?: false
                        val flipV = img?.flipVertical ?: merged?.flipVertical ?: false
                        val tr = TransformState(flipHorizontal = flipH, flipVertical = flipV, cropRect = crop)
                        val transformed = if (!tr.isDefault()) ImageTransformManager.applyTransform(raw, tr) else raw
                        val sq = Bitmap.createScaledBitmap(transformed, 96, 96, true)
                        if (transformed !== raw && !transformed.isRecycled) transformed.recycle()
                        if (raw !== sq && !raw.isRecycled) raw.recycle()
                        bmp = sq
                    }
                }
                if (bmp == null || !hasAnyOpaquePixel(bmp)) {
                    if (bmp != null && !bmp.isRecycled) bmp.recycle()
                    val renderedTarget = if (appCtx != null && fxLayerId != null) {
                        ImageOverlayRenderer.renderSingleLayerToBitmap(appCtx, snap, fxLayerId, 160)
                    } else null
                    if (renderedTarget != null && !renderedTarget.isRecycled && hasAnyOpaquePixel(renderedTarget)) {
                        val sq = Bitmap.createScaledBitmap(renderedTarget, 96, 96, true)
                        if (renderedTarget !== sq && !renderedTarget.isRecycled) renderedTarget.recycle()
                        bmp = sq
                    } else {
                        if (renderedTarget != null && !renderedTarget.isRecycled) renderedTarget.recycle()
                        bmp = if (fallbackPreview != null && !fallbackPreview.isRecycled && !EffectRenderer.isBlankOrUniform(fallbackPreview)) {
                            Bitmap.createScaledBitmap(fallbackPreview, 96, 96, true)
                        } else {
                            EffectRenderer.createSamplePreviewBitmap(96, 96)
                        }
                    }
                }
                bmp
            }
            if (baseSample.isRecycled) return@launch

            val filterThumbs = withContext(Dispatchers.Default) {
                FilterPreset.entries.map { preset ->
                    FilterPreviewItem(
                        preset = preset,
                        thumbnail = if (!baseSample.isRecycled) ImageFilterManager.generateThumbnail(baseSample, preset) else null
                    )
                }
            }
            val effectBase = withContext(Dispatchers.Default) {
                if (!baseSample.isRecycled) Bitmap.createScaledBitmap(baseSample, 84, 84, true) else null
            }
            val effectMap = withContext(Dispatchers.Default) {
                val map = linkedMapOf<VisualEffectType, Bitmap>()
                if (effectBase != null && !effectBase.isRecycled) {
                    VisualEffectType.entries.forEach { fx ->
                        map[fx] = EffectRenderer.generateEffectThumbnail(effectBase, fx)
                    }
                }
                map
            }
            if (!baseSample.isRecycled) baseSample.recycle()
            if (effectBase != null && !effectBase.isRecycled) effectBase.recycle()

            _uiState.update {
                it.copy(
                    filterThumbnails = filterThumbs,
                    effectThumbnails = effectMap
                )
            }
        }
    }

    private fun hasAnyOpaquePixel(bmp: Bitmap): Boolean {
        if (bmp.isRecycled || bmp.width <= 0 || bmp.height <= 0) return false
        for (ry in 0 until 5) {
            val y = ((ry + 0.5f) / 5f * bmp.height).toInt().coerceIn(0, bmp.height - 1)
            for (rx in 0 until 5) {
                val x = ((rx + 0.5f) / 5f * bmp.width).toInt().coerceIn(0, bmp.width - 1)
                if (Color.alpha(bmp.getPixel(x, y)) > 8) return true
            }
        }
        return false
    }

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
                    context = appContextRef,
                    includeOverlays = false
                )
            }
            val nextTransparent = snapshotToRender.background.isTransparent()
            val nextBgColor = if (snapshotToRender.background.mode == BackgroundMode.SOLID ||
                snapshotToRender.background.mode == BackgroundMode.CUSTOM_COLOR
            ) {
                snapshotToRender.background.solidColor
            } else {
                Color.TRANSPARENT
            }
            _uiState.update {
                it.copy(
                    renderedBitmap = rendered,
                    isTransparentCanvas = nextTransparent,
                    canvasBackgroundColor = nextBgColor,
                    hasAlpha = nextTransparent
                )
            }
        }
    }

    private fun generateFilterThumbnails(preview: Bitmap) {
        if (preview.isRecycled) return
        val safeCopy = runCatching {
            if (EffectRenderer.isBlankOrUniform(preview)) {
                EffectRenderer.createSamplePreviewBitmap(96, 96)
            } else {
                Bitmap.createScaledBitmap(preview, 96, 96, true)
            }
        }.getOrNull() ?: return
        filterThumbJob?.cancel()
        filterThumbJob = viewModelScope.launch(Dispatchers.Default) {
            try {
                val thumbs = FilterPreset.entries.map { preset ->
                    FilterPreviewItem(
                        preset = preset,
                        thumbnail = if (!safeCopy.isRecycled) ImageFilterManager.generateThumbnail(safeCopy, preset) else null
                    )
                }
                _uiState.update { it.copy(filterThumbnails = thumbs) }
            } finally {
                if (!safeCopy.isRecycled) safeCopy.recycle()
            }
        }
    }

    private fun generateEffectThumbnails(preview: Bitmap) {
        if (preview.isRecycled) return
        val safeCopy = runCatching {
            if (EffectRenderer.isBlankOrUniform(preview)) {
                EffectRenderer.createSamplePreviewBitmap(84, 84)
            } else {
                Bitmap.createScaledBitmap(preview, 84, 84, true)
            }
        }.getOrNull() ?: return
        effectThumbJob?.cancel()
        effectThumbJob = viewModelScope.launch(Dispatchers.Default) {
            try {
                val map = linkedMapOf<VisualEffectType, Bitmap>()
                VisualEffectType.entries.forEach { fx ->
                    if (!safeCopy.isRecycled) {
                        map[fx] = EffectRenderer.generateEffectThumbnail(safeCopy, fx)
                    }
                }
                _uiState.update { it.copy(effectThumbnails = map) }
            } finally {
                if (!safeCopy.isRecycled) safeCopy.recycle()
            }
        }
    }

    override fun onCleared() {
        super.onCleared()
        renderJob?.cancel()
        cropPreviewJob?.cancel()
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
