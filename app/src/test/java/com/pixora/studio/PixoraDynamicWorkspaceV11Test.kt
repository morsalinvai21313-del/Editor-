package com.pixora.studio

import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Looper
import android.view.View
import android.widget.TextView
import androidx.lifecycle.ViewModelProvider
import androidx.recyclerview.widget.RecyclerView
import androidx.test.core.app.ApplicationProvider
import com.pixora.studio.editors.stickers.StickerLibraryRepository
import com.pixora.studio.managers.EditorSessionManager
import com.pixora.studio.editors.effects.EffectRenderer
import com.pixora.studio.exporting.ExportRenderer
import com.pixora.studio.storage.PixoraProjectRepository
import com.pixora.studio.models.AdjustmentType
import com.pixora.studio.models.BackgroundGradientPreset
import com.pixora.studio.models.ContextualToolActionId
import com.pixora.studio.models.ContextualToolbarResolver
import com.pixora.studio.models.EditorLayerItem
import com.pixora.studio.models.EditorToolType
import com.pixora.studio.models.ExportFormat
import com.pixora.studio.models.ExportScope
import com.pixora.studio.models.ExportSettings
import com.pixora.studio.models.FilterPreset
import com.pixora.studio.models.PixoraProjectConfig
import com.pixora.studio.models.ShapeType
import com.pixora.studio.models.TextAlignOption
import com.pixora.studio.models.TextShadowStyle
import com.pixora.studio.models.ToolbarContextMode
import com.pixora.studio.models.VisualEffectType
import com.pixora.studio.activities.EditorActivity
import com.pixora.studio.editors.EditorViewModel
import com.pixora.studio.adapters.EditorToolAdapter
import com.pixora.studio.editors.canvas.EditorCanvasView
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.io.FileOutputStream
import java.time.Duration

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PixoraDynamicWorkspaceV11Test {

    private lateinit var context: Context
    private val activeControllers = mutableListOf<ActivityController<EditorActivity>>()

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        EditorSessionManager.clear()
        EffectRenderer.clearCache()
    }

    @After
    fun tearDown() {
        activeControllers.forEach { ctrl ->
            runCatching { ctrl.pause().stop().destroy() }
        }
        activeControllers.clear()
        EditorSessionManager.clear()
        EffectRenderer.clearCache()
    }

    private fun drainMainLooper() {
        val shadow = shadowOf(Looper.getMainLooper())
        repeat(8) {
            shadow.idle()
            shadow.idleFor(Duration.ofMillis(30))
        }
    }

    private fun createTempPngFile(name: String, color: Int, w: Int = 180, h: Int = 140): File {
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        Canvas(bmp).drawColor(color)
        val f = File(context.cacheDir, name)
        FileOutputStream(f).use { out ->
            bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
        }
        bmp.recycle()
        return f
    }

    private fun addImageAndWait(vm: EditorViewModel, file: File): String {
        var done = false
        val beforeCount = vm.uiState.value.workingSnapshot.imageOverlays.size
        vm.addMultipleImageOverlayLayers(context, listOf(Uri.fromFile(file))) {
            done = true
        }
        val deadline = System.currentTimeMillis() + 5000L
        while ((!done || vm.uiState.value.workingSnapshot.imageOverlays.size <= beforeCount) &&
            System.currentTimeMillis() < deadline
        ) {
            Thread.sleep(20)
            drainMainLooper()
        }
        drainMainLooper()
        return vm.uiState.value.selectedOverlayLayerId!!
    }

    private fun buildBlankEditorActivity(
        width: Int = 600,
        height: Int = 600,
        bgColor: Int = Color.TRANSPARENT,
        transparent: Boolean = true
    ): Pair<EditorActivity, EditorViewModel> {
        val intent = EditorActivity.createBlankProjectIntent(
            context = context,
            config = PixoraProjectConfig(
                projectName = "Workspace V1.1",
                canvasWidth = width,
                canvasHeight = height,
                backgroundColor = bgColor,
                isTransparentBackground = transparent
            )
        )
        val controller = Robolectric.buildActivity(EditorActivity::class.java, intent).setup()
        activeControllers += controller
        val activity = controller.get()
        drainMainLooper()
        val vm = ViewModelProvider(activity)[EditorViewModel::class.java]
        return activity to vm
    }

    private fun newBlankVm(
        width: Int = 600,
        height: Int = 600,
        bgColor: Int = Color.TRANSPARENT,
        transparent: Boolean = true
    ): EditorViewModel {
        val vm = EditorViewModel()
        vm.startBlankProject(
            context = context,
            config = PixoraProjectConfig(
                projectName = "V1.1 Blank",
                canvasWidth = width,
                canvasHeight = height,
                backgroundColor = bgColor,
                isTransparentBackground = transparent
            )
        )
        drainMainLooper()
        return vm
    }

    // Scenario 1: Create new empty project -> layer count 0, Empty Layers message, General toolbar (7 exact tools)
    @Test
    fun scenario01_emptyProject_showsZeroLayersEmptyStateAndGeneralToolbar() {
        val (activity, vm) = buildBlankEditorActivity()

        assertEquals(0, vm.uiState.value.workingSnapshot.buildOrderedLayers(600, 600).size)
        val resolved = vm.uiState.value.resolvedContextualToolbar()
        assertEquals(ToolbarContextMode.GENERAL, resolved.contextMode)
        assertEquals(
            listOf(
                ContextualToolActionId.GEN_IMPORT,
                ContextualToolActionId.GEN_NEW_TEXT,
                ContextualToolActionId.GEN_SHAPES,
                ContextualToolActionId.GEN_STICKERS,
                ContextualToolActionId.GEN_BACKGROUND,
                ContextualToolActionId.GEN_LAYERS,
                ContextualToolActionId.GEN_MORE_TOOLS
            ),
            resolved.items.map { it.id }
        )

        val rvTools = activity.findViewById<RecyclerView>(R.id.rvEditorTools)
        val adapter = rvTools.adapter as EditorToolAdapter
        assertEquals(7, adapter.itemCount)

        // Open Layers panel and assert Empty Layers UI state
        vm.selectTool(EditorToolType.LAYERS)
        drainMainLooper()
        val emptyLayout = activity.findViewById<View>(R.id.layoutLayersEmptyState)
        val tvLayersEmpty = activity.findViewById<TextView>(R.id.tvLayersEmptyTitle)
        assertEquals(View.VISIBLE, emptyLayout.visibility)
        assertEquals(context.getString(R.string.layers_empty_state), tvLayersEmpty.text.toString())
    }

    // Scenario 2: Add text -> selects text, displays exact 18-item Text toolbar, upper Duplicate/Delete removed
    @Test
    fun scenario02_addText_displaysTextContextualToolbarAndNoUpperDuplicateDelete() {
        val (activity, vm) = buildBlankEditorActivity()
        vm.addTextLayer("Studio Heading")
        drainMainLooper()

        val resolved = vm.uiState.value.resolvedContextualToolbar()
        assertEquals(ToolbarContextMode.TEXT, resolved.contextMode)
        assertEquals(
            listOf(
                ContextualToolActionId.TXT_NEW_TEXT,
                ContextualToolActionId.TXT_EDIT_TEXT,
                ContextualToolActionId.TXT_FONT,
                ContextualToolActionId.TXT_SIZE,
                ContextualToolActionId.TXT_COLOR,
                ContextualToolActionId.TXT_GRADIENT,
                ContextualToolActionId.TXT_BACKGROUND,
                ContextualToolActionId.TXT_STROKE,
                ContextualToolActionId.TXT_SHADOW,
                ContextualToolActionId.TXT_3D,
                ContextualToolActionId.TXT_EMBOSS,
                ContextualToolActionId.TXT_EXTRUDE,
                ContextualToolActionId.TXT_ALIGNMENT,
                ContextualToolActionId.TXT_SPACING,
                ContextualToolActionId.TXT_ROTATION,
                ContextualToolActionId.TXT_OPACITY,
                ContextualToolActionId.TXT_COLOR_REMOVER,
                ContextualToolActionId.COMMON_COPY,
                ContextualToolActionId.COMMON_DELETE
            ),
            resolved.items.map { it.id }
        )
        assertEquals(0, context.resources.getIdentifier("btnDuplicateText", "id", context.packageName))
        assertEquals(0, context.resources.getIdentifier("btnDeleteText", "id", context.packageName))
        assertNotNull(activity.findViewById<View>(R.id.btnAddText))
        assertNotNull(activity.findViewById<View>(R.id.btnEditText))
    }

    // Scenario 3: Add shape -> selects shape, displays exact 15-item Shape toolbar, upper Duplicate/Delete removed
    @Test
    fun scenario03_addShape_displaysShapeContextualToolbarAndNoUpperDuplicateDelete() {
        val (activity, vm) = buildBlankEditorActivity()
        vm.addShapeLayer(ShapeType.HEXAGON)
        drainMainLooper()

        val resolved = vm.uiState.value.resolvedContextualToolbar()
        assertEquals(ToolbarContextMode.SHAPE, resolved.contextMode)
        assertEquals(
            listOf(
                ContextualToolActionId.SHP_SHAPE,
                ContextualToolActionId.SHP_FILL,
                ContextualToolActionId.SHP_GRADIENT,
                ContextualToolActionId.SHP_STROKE,
                ContextualToolActionId.SHP_STROKE_WIDTH,
                ContextualToolActionId.SHP_OPACITY,
                ContextualToolActionId.SHP_SHADOW,
                ContextualToolActionId.SHP_SHADOW_COLOR,
                ContextualToolActionId.SHP_EMBOSS,
                ContextualToolActionId.SHP_3D_DEPTH,
                ContextualToolActionId.SHP_EXTRUDE,
                ContextualToolActionId.SHP_ROTATION,
                ContextualToolActionId.SHP_SIZE_POSITION,
                ContextualToolActionId.SHP_COLOR_REMOVER,
                ContextualToolActionId.COMMON_COPY,
                ContextualToolActionId.COMMON_DELETE
            ),
            resolved.items.map { it.id }
        )
        assertEquals(0, context.resources.getIdentifier("btnShapeDuplicate", "id", context.packageName))
        assertEquals(0, context.resources.getIdentifier("btnShapeDelete", "id", context.packageName))
        assertNotNull(activity.findViewById<View>(R.id.headerShapeStudio))
    }

    // Scenario 4: Add sticker -> displays exact 11-item Sticker toolbar, upper Duplicate/Delete removed, Replace works
    @Test
    fun scenario04_addSticker_displaysStickerToolbar_andReplacePreservesProperties() {
        val (activity, vm) = buildBlankEditorActivity()
        val catalog = StickerLibraryRepository.getAllStickers(context)
        assertTrue("Catalog must contain at least 2 stickers", catalog.size >= 2)
        val firstSticker = catalog[0]
        val replacementSticker = catalog[1]

        vm.addStickerLibraryAsset(context, firstSticker)
        vm.updateSelectedStickerScale(48f)
        vm.updateSelectedStickerRotation(25f)
        vm.updateSelectedStickerOpacity(75f)
        vm.toggleSelectedStickerFlipH()
        vm.updateSelectedStickerShadow { it.copy(enabled = true, blurRadius = 14f, colorInt = Color.MAGENTA) }
        vm.closeActiveToolPanel(commit = true)
        drainMainLooper()

        val resolved = vm.uiState.value.resolvedContextualToolbar()
        assertEquals(ToolbarContextMode.STICKER, resolved.contextMode)
        assertEquals(
            listOf(
                ContextualToolActionId.STK_TRANSFORM,
                ContextualToolActionId.STK_RESIZE,
                ContextualToolActionId.STK_ROTATE,
                ContextualToolActionId.STK_FLIP,
                ContextualToolActionId.STK_OPACITY,
                ContextualToolActionId.STK_COLOR_ADJUST,
                ContextualToolActionId.STK_STROKE,
                ContextualToolActionId.STK_SHADOW,
                ContextualToolActionId.STK_GLOW,
                ContextualToolActionId.STK_BLUR,
                ContextualToolActionId.STK_3D,
                ContextualToolActionId.STK_REPLACE,
                ContextualToolActionId.STK_COLOR_REMOVER,
                ContextualToolActionId.COMMON_COPY,
                ContextualToolActionId.COMMON_DELETE
            ),
            resolved.items.map { it.id }
        )
        assertEquals(0, context.resources.getIdentifier("btnStickerDuplicate", "id", context.packageName))
        assertEquals(0, context.resources.getIdentifier("btnDeleteSticker", "id", context.packageName))
        assertNotNull(activity.findViewById<View>(R.id.tvStickerReplaceBanner))

        // Replace sticker asset while keeping transforms & shadow
        val layerIdBefore = vm.uiState.value.selectedOverlayLayerId!!
        assertTrue(vm.replaceSelectedStickerAsset(context, replacementSticker))
        val replaced = vm.uiState.value.workingSnapshot.findStickerLayer(layerIdBefore)!!
        assertEquals(replacementSticker.id, replaced.assetId)
        assertEquals(0.48f, replaced.scale, 0.01f)
        assertEquals(25f, replaced.rotationDegrees, 0.1f)
        assertEquals(0.75f, replaced.opacity, 0.01f)
        assertTrue(replaced.flipHorizontal)
        assertTrue(replaced.shadow.enabled)
        assertEquals(Color.MAGENTA, replaced.shadow.colorInt)
    }

    // Scenario 5: Import image -> selects image, displays exact 13-item Image toolbar, Image Shadow renders
    @Test
    fun scenario05_importImage_displaysImageToolbarAndImageShadowWorks() {
        val vm = newBlankVm(width = 400, height = 400)
        val imgFile = createTempPngFile("v11_img.png", Color.RED, 160, 120)
        val imgId = addImageAndWait(vm, imgFile)

        val resolved = vm.uiState.value.resolvedContextualToolbar()
        assertEquals(ToolbarContextMode.IMAGE, resolved.contextMode)
        assertEquals(
            listOf(
                ContextualToolActionId.IMG_ADJUST,
                ContextualToolActionId.IMG_CROP,
                ContextualToolActionId.IMG_ROTATE,
                ContextualToolActionId.IMG_FLIP,
                ContextualToolActionId.IMG_RESIZE,
                ContextualToolActionId.IMG_FILTERS,
                ContextualToolActionId.IMG_EFFECTS,
                ContextualToolActionId.IMG_BLUR,
                ContextualToolActionId.IMG_OPACITY,
                ContextualToolActionId.IMG_SHADOW,
                ContextualToolActionId.IMG_TRANSFORM,
                ContextualToolActionId.IMG_CUSTOM_BG_REMOVER,
                ContextualToolActionId.COMMON_COPY,
                ContextualToolActionId.COMMON_DELETE
            ),
            resolved.items.map { it.id }
        )

        vm.selectTool(EditorToolType.IMAGE_SHADOW)
        vm.updateSelectedImageShadow {
            TextShadowStyle(enabled = true, blurRadius = 16f, distance = 12f, angleDegrees = 45f, colorInt = Color.BLUE)
        }
        vm.closeActiveToolPanel(commit = true)
        drainMainLooper()

        val shadow = vm.uiState.value.workingSnapshot.findImageOverlay(imgId)!!.shadow
        assertTrue(shadow.enabled)
        assertEquals(Color.BLUE, shadow.colorInt)

        val frame = ExportRenderer.renderFromSourceBitmap(
            context = context,
            sourceBitmap = vm.uiState.value.originalPreviewBitmap!!,
            snapshot = vm.uiState.value.committedSnapshot,
            settings = ExportSettings(
                format = ExportFormat.PNG,
                customWidth = 400,
                customHeight = 400,
                scope = ExportScope.CANVAS
            ),
            fullCanvasW = 400,
            fullCanvasH = 400,
            isPreviewOnly = false
        )
        val exported = frame.bitmap
        var nonTransparentPixels = 0
        for (y in 0 until exported.height) {
            for (x in 0 until exported.width) {
                if (Color.alpha(exported.getPixel(x, y)) > 0) nonTransparentPixels++
            }
        }
        assertTrue(nonTransparentPixels > 0)
        assertEquals("Empty corner outside image & shadow must stay alpha 0", 0, Color.alpha(exported.getPixel(0, 0)))
        exported.recycle()
    }

    // Scenario 6: Switch between objects (canvas tap & Layers panel tap) -> instant contextual toolbar switching
    @Test
    fun scenario06_switchBetweenObjects_updatesToolbarImmediatelyViaCanvasAndLayersPanel() {
        val (activity, vm) = buildBlankEditorActivity()
        val imgFile = createTempPngFile("v11_switch.png", Color.GREEN)
        val imgId = addImageAndWait(vm, imgFile)

        vm.addTextLayer("Switch Text")
        val textId = vm.uiState.value.selectedOverlayLayerId!!
        vm.addShapeLayer(ShapeType.STAR)
        val shapeId = vm.uiState.value.selectedOverlayLayerId!!
        vm.closeActiveToolPanel(commit = true)

        val rvTools = activity.findViewById<RecyclerView>(R.id.rvEditorTools)
        val adapter = rvTools.adapter as EditorToolAdapter

        // Select Text via canvas tap -> Text toolbar + closes incompatible panels cleanly
        vm.selectTool(EditorToolType.SHAPE)
        vm.selectOverlayLayer(textId)
        drainMainLooper()
        assertEquals(ToolbarContextMode.TEXT, vm.uiState.value.resolvedContextualToolbar().contextMode)
        assertNull("Incompatible Shape panel must close when tapping Text layer", vm.uiState.value.activeTool)
        assertEquals(ContextualToolbarResolver.textTools, adapter.currentItems())

        // Open Layers panel and tap Image layer -> Image toolbar + Layers stays open
        vm.selectTool(EditorToolType.LAYERS)
        drainMainLooper()
        val imageLayerItem = vm.uiState.value.workingSnapshot.buildOrderedLayers(600, 600).first { it.id == imgId }
        vm.selectLayerFromPanel(imageLayerItem)
        drainMainLooper()
        assertEquals(ToolbarContextMode.IMAGE, vm.uiState.value.resolvedContextualToolbar().contextMode)
        assertEquals(EditorToolType.LAYERS, vm.uiState.value.activeTool)
        assertEquals(ContextualToolbarResolver.imageTools, adapter.currentItems())

        // Select Shape layer -> Shape toolbar
        val shapeLayerItem = vm.uiState.value.workingSnapshot.buildOrderedLayers(600, 600).first { it.id == shapeId }
        vm.selectLayerFromPanel(shapeLayerItem)
        drainMainLooper()
        assertEquals(ToolbarContextMode.SHAPE, vm.uiState.value.resolvedContextualToolbar().contextMode)
        assertEquals(ContextualToolbarResolver.shapeTools, adapter.currentItems())
    }

    // Scenario 7: Tap empty canvas -> deselects active object and restores General toolbar
    @Test
    fun scenario07_tapEmptyCanvas_restoresGeneralToolbar() {
        val (activity, vm) = buildBlankEditorActivity()
        vm.addTextLayer("Selected Title")
        assertEquals(ToolbarContextMode.TEXT, vm.uiState.value.resolvedContextualToolbar().contextMode)

        vm.deselectOverlayLayer()
        drainMainLooper()

        assertNull(vm.uiState.value.selectedOverlayLayerId)
        assertNull(vm.uiState.value.activeTool)
        assertEquals(ToolbarContextMode.GENERAL, vm.uiState.value.resolvedContextualToolbar().contextMode)
        val adapter = activity.findViewById<RecyclerView>(R.id.rvEditorTools).adapter as EditorToolAdapter
        assertEquals(ContextualToolbarResolver.generalTools, adapter.currentItems())
    }

    // Scenario 8: Copy on Image, Text, Shape, and Sticker -> independent offset duplicate, original intact, undo/redo
    @Test
    fun scenario08_copySelectedObject_worksForAllTypesPreservingPropertiesAndUndoRedo() {
        val vm = newBlankVm()
        val imgFile = createTempPngFile("v11_copy.png", Color.YELLOW)
        val imgId = addImageAndWait(vm, imgFile)
        vm.updateSelectedImageShadow { TextShadowStyle(enabled = true, blurRadius = 15f, colorInt = Color.RED) }
        vm.closeActiveToolPanel(commit = true)
        val copyImgId = vm.copySelectedObject()!!
        val origImg = vm.uiState.value.workingSnapshot.findImageOverlay(imgId)!!
        val dupImg = vm.uiState.value.workingSnapshot.findImageOverlay(copyImgId)!!
        assertNotEquals(origImg.id, dupImg.id)
        assertNotEquals(origImg.x, dupImg.x)
        assertEquals(Color.RED, dupImg.shadow.colorInt)

        // Text copy
        vm.addTextLayer("Copy Me")
        val txtId = vm.uiState.value.selectedOverlayLayerId!!
        vm.updateSelectedTextSize(54f)
        vm.updateSelectedTextColor(context, Color.CYAN)
        vm.closeActiveToolPanel(commit = true)
        val copyTxtId = vm.copySelectedObject()!!
        val dupTxt = vm.uiState.value.workingSnapshot.findTextLayer(copyTxtId)!!
        assertEquals("Copy Me", dupTxt.text)
        assertEquals(54f, dupTxt.fontSizeSp, 0.1f)
        assertEquals(Color.CYAN, dupTxt.colorInt)
        assertNotEquals(vm.uiState.value.workingSnapshot.findTextLayer(txtId)!!.x, dupTxt.x)

        // Shape copy
        vm.addShapeLayer(ShapeType.DIAMOND)
        vm.updateSelectedShape { it.copy(fillColor = Color.GREEN, rotationDegrees = 35f) }
        vm.closeActiveToolPanel(commit = true)
        val copyShpId = vm.copySelectedObject()!!
        val dupShp = vm.uiState.value.workingSnapshot.findShapeLayer(copyShpId)!!
        assertEquals(Color.GREEN, dupShp.fillColor)
        assertEquals(35f, dupShp.rotationDegrees, 0.1f)

        // Sticker copy
        val stickerAsset = StickerLibraryRepository.getAllStickers(context).first()
        vm.addStickerLibraryAsset(context, stickerAsset)
        val stkId = vm.uiState.value.selectedOverlayLayerId!!
        vm.updateSelectedStickerOpacity(60f)
        vm.closeActiveToolPanel(commit = true)
        val copyStkId = vm.copySelectedObject()!!
        val dupStk = vm.uiState.value.workingSnapshot.findStickerLayer(copyStkId)!!
        assertEquals(0.60f, dupStk.opacity, 0.01f)
        assertNotEquals(stkId, dupStk.id)
        assertEquals(8, vm.uiState.value.workingSnapshot.buildOrderedLayers(600, 600).size)

        // Undo removes sticker copy, original remains; redo restores sticker copy
        vm.undo()
        assertNull(vm.uiState.value.workingSnapshot.findStickerLayer(copyStkId))
        assertNotNull(vm.uiState.value.workingSnapshot.findStickerLayer(stkId))
        vm.redo()
        assertNotNull(vm.uiState.value.workingSnapshot.findStickerLayer(copyStkId))
    }

    // Scenario 9: Delete on Image, Text, Shape, Sticker -> removes only selected, updates layers, restores General toolbar, undo/redo
    @Test
    fun scenario09_deleteSelectedObject_removesOnlySelectedRestoresGeneralToolbarAndUndoRedo() {
        val vm = newBlankVm()
        val imgFile = createTempPngFile("v11_del.png", Color.MAGENTA)
        val imgId = addImageAndWait(vm, imgFile)

        vm.addTextLayer("Delete Me")
        val txtId = vm.uiState.value.selectedOverlayLayerId!!
        vm.addShapeLayer(ShapeType.CIRCLE)
        val shpId = vm.uiState.value.selectedOverlayLayerId!!
        val stickerAsset = StickerLibraryRepository.getAllStickers(context).first()
        vm.addStickerLibraryAsset(context, stickerAsset)
        val stkId = vm.uiState.value.selectedOverlayLayerId!!
        vm.closeActiveToolPanel(commit = true)

        assertEquals(4, vm.uiState.value.workingSnapshot.buildOrderedLayers(600, 600).size)

        // Delete sticker
        vm.selectOverlayLayer(stkId)
        assertTrue(vm.deleteSelectedObject())
        assertNull(vm.uiState.value.workingSnapshot.findStickerLayer(stkId))
        assertEquals(ToolbarContextMode.GENERAL, vm.uiState.value.resolvedContextualToolbar().contextMode)
        assertEquals(3, vm.uiState.value.workingSnapshot.buildOrderedLayers(600, 600).size)

        // Delete shape
        vm.selectOverlayLayer(shpId)
        assertTrue(vm.deleteSelectedObject())
        assertNull(vm.uiState.value.workingSnapshot.findShapeLayer(shpId))

        // Delete text
        vm.selectOverlayLayer(txtId)
        assertTrue(vm.deleteSelectedObject())
        assertNull(vm.uiState.value.workingSnapshot.findTextLayer(txtId))

        // Delete image -> count hits 0
        vm.selectOverlayLayer(imgId)
        assertTrue(vm.deleteSelectedObject())
        assertNull(vm.uiState.value.workingSnapshot.findImageOverlay(imgId))
        assertEquals(0, vm.uiState.value.workingSnapshot.buildOrderedLayers(600, 600).size)
        assertEquals(ToolbarContextMode.GENERAL, vm.uiState.value.resolvedContextualToolbar().contextMode)

        // Undo restores deleted image
        vm.undo()
        assertNotNull(vm.uiState.value.workingSnapshot.findImageOverlay(imgId))
        assertEquals(1, vm.uiState.value.workingSnapshot.buildOrderedLayers(600, 600).size)
        vm.redo()
        assertEquals(0, vm.uiState.value.workingSnapshot.buildOrderedLayers(600, 600).size)
    }

    // Scenario 10: Transparent background -> checkerboard in preview, zero extra layers
    @Test
    fun scenario10_transparentBackground_enablesCheckerboardWithZeroLayers() {
        val (activity, vm) = buildBlankEditorActivity(transparent = true)
        vm.selectTool(EditorToolType.BACKGROUND)
        vm.setBackgroundSolid(Color.DKGRAY)
        vm.setBackgroundTransparent()
        vm.closeActiveToolPanel(commit = true)
        drainMainLooper()

        assertTrue(vm.uiState.value.isTransparentCanvas)
        assertEquals(0, vm.uiState.value.workingSnapshot.buildOrderedLayers(600, 600).size)
        val canvasView = activity.findViewById<EditorCanvasView>(R.id.editorCanvas)
        assertTrue("Editor preview must display checkerboard on transparent canvas", canvasView.showTransparentCheckerboard)
    }

    // Scenario 11: Solid color / gradient / image background -> controllable BackgroundLayer; deleting resets to Transparent (0 layers)
    @Test
    fun scenario11_backgroundModes_createControllableBackgroundLayer() {
        val vm = newBlankVm(bgColor = Color.TRANSPARENT, transparent = true)
        assertEquals(0, vm.uiState.value.workingSnapshot.buildOrderedLayers(600, 600).size)

        vm.selectTool(EditorToolType.BACKGROUND)
        vm.setBackgroundSolid(Color.BLUE)
        vm.closeActiveToolPanel(commit = true)
        assertEquals(1, vm.uiState.value.workingSnapshot.buildOrderedLayers(600, 600).size)
        assertTrue(vm.uiState.value.workingSnapshot.buildOrderedLayers(600, 600).single() is EditorLayerItem.BackgroundLayer)
        assertFalse(vm.uiState.value.isTransparentCanvas)

        vm.selectTool(EditorToolType.BACKGROUND)
        vm.setBackgroundGradient(BackgroundGradientPreset.CORAL_SUNSET)
        vm.closeActiveToolPanel(commit = true)
        assertEquals(1, vm.uiState.value.workingSnapshot.buildOrderedLayers(600, 600).size)
        assertTrue(vm.uiState.value.workingSnapshot.buildOrderedLayers(600, 600).single() is EditorLayerItem.BackgroundLayer)

        val bgFile = createTempPngFile("v11_bg.png", Color.GRAY)
        vm.selectTool(EditorToolType.BACKGROUND)
        vm.setBackgroundImageUri(context, Uri.fromFile(bgFile))
        val deadline = System.currentTimeMillis() + 3000L
        while (vm.uiState.value.workingSnapshot.background.imageUriString == null &&
            System.currentTimeMillis() < deadline
        ) {
            Thread.sleep(20)
            drainMainLooper()
        }
        vm.closeActiveToolPanel(commit = true)
        assertEquals(1, vm.uiState.value.workingSnapshot.buildOrderedLayers(600, 600).size)

        // Deleting explicit BackgroundLayer returns workspace to Transparent with 0 layers
        vm.deleteLayerById(EditorLayerItem.LAYER_BACKGROUND_ID)
        drainMainLooper()
        assertEquals(0, vm.uiState.value.workingSnapshot.buildOrderedLayers(600, 600).size)
        assertTrue(vm.uiState.value.isTransparentCanvas)
    }

    // Scenario 12: Save .pxprj -> reopen -> preserves layers, transparency, image shadows, and contextual toolbars
    @Test
    fun scenario12_saveAndReopenProject_preservesLayersShadowsTransparencyAndToolbars() = runBlocking {
        val vm1 = newBlankVm(width = 500, height = 500, transparent = true)
        val imgFile = createTempPngFile("v11_proj_img.png", Color.RED)
        val imgId = addImageAndWait(vm1, imgFile)
        vm1.updateSelectedImageShadow {
            TextShadowStyle(enabled = true, blurRadius = 18f, distance = 10f, angleDegrees = 60f, colorInt = Color.BLACK)
        }
        vm1.addTextLayer("Saved Label")
        val txtId = vm1.uiState.value.selectedOverlayLayerId!!
        vm1.closeActiveToolPanel(commit = true)

        val doc = vm1.buildProjectDocument(context)!!
        val outFile = File(context.cacheDir, "v11_project_roundtrip.pxprj")
        val uri = Uri.fromFile(outFile)
        val saveRes = PixoraProjectRepository.saveProjectToUri(context, uri, doc)
        assertTrue(saveRes.isSuccess)

        val loadRes = PixoraProjectRepository.loadProjectWithReportFromFile(context, outFile)
        assertTrue(loadRes.isSuccess)
        val reopenedDoc = loadRes.getOrThrow().document

        val vm2 = EditorViewModel()
        vm2.loadPixoraProject(context, reopenedDoc)
        val deadline = System.currentTimeMillis() + 5000L
        while (!vm2.uiState.value.hasImage && System.currentTimeMillis() < deadline) {
            Thread.sleep(20)
            drainMainLooper()
        }
        drainMainLooper()

        assertTrue(vm2.uiState.value.isTransparentCanvas)
        assertEquals(2, vm2.uiState.value.workingSnapshot.buildOrderedLayers(500, 500).size)
        val restoredShadow = vm2.uiState.value.workingSnapshot.findImageOverlay(imgId)!!.shadow
        assertTrue(restoredShadow.enabled)
        assertEquals(18f, restoredShadow.blurRadius, 0.1f)

        vm2.selectOverlayLayer(imgId)
        assertEquals(ToolbarContextMode.IMAGE, vm2.uiState.value.resolvedContextualToolbar().contextMode)
        vm2.selectOverlayLayer(txtId)
        assertEquals(ToolbarContextMode.TEXT, vm2.uiState.value.resolvedContextualToolbar().contextMode)
        vm2.deselectOverlayLayer()
        assertEquals(ToolbarContextMode.GENERAL, vm2.uiState.value.resolvedContextualToolbar().contextMode)
    }

    // Scenario 13: Export PNG & WebP -> alpha=0 transparency outside objects, no black bg, no checkerboard; JPG -> solid fallback
    @Test
    fun scenario13_exportPngAndWebpPreserveTransparency_whileJpgFlattensSolidBackground() {
        val vm = newBlankVm(width = 300, height = 300, transparent = true)
        vm.addShapeLayer(ShapeType.CIRCLE)
        vm.closeActiveToolPanel(commit = true)

        val base = vm.uiState.value.originalPreviewBitmap!!

        // PNG
        val pngFrame = ExportRenderer.renderFromSourceBitmap(
            context = context,
            sourceBitmap = base,
            snapshot = vm.uiState.value.committedSnapshot,
            settings = ExportSettings(format = ExportFormat.PNG, customWidth = 300, customHeight = 300, scope = ExportScope.CANVAS),
            fullCanvasW = 300,
            fullCanvasH = 300,
            isPreviewOnly = false
        )
        val pngFile = File(context.cacheDir, "v11_alpha_test.png")
        FileOutputStream(pngFile).use { pngFrame.bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        pngFrame.bitmap.recycle()
        val pngBmp = BitmapFactory.decodeFile(pngFile.absolutePath)
        assertEquals(0, Color.alpha(pngBmp.getPixel(2, 2)))
        assertEquals(0, Color.alpha(pngBmp.getPixel(297, 297)))
        assertTrue(Color.alpha(pngBmp.getPixel(150, 150)) > 0)
        pngBmp.recycle()

        // WebP
        val webpFrame = ExportRenderer.renderFromSourceBitmap(
            context = context,
            sourceBitmap = base,
            snapshot = vm.uiState.value.committedSnapshot,
            settings = ExportSettings(format = ExportFormat.WEBP, customWidth = 300, customHeight = 300, scope = ExportScope.CANVAS),
            fullCanvasW = 300,
            fullCanvasH = 300,
            isPreviewOnly = false
        )
        val webpFile = File(context.cacheDir, "v11_alpha_test.webp")
        val webpFormat = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Bitmap.CompressFormat.WEBP_LOSSLESS
        } else {
            @Suppress("DEPRECATION")
            Bitmap.CompressFormat.WEBP
        }
        FileOutputStream(webpFile).use { webpFrame.bitmap.compress(webpFormat, 100, it) }
        webpFrame.bitmap.recycle()
        val webpBmp = BitmapFactory.decodeFile(webpFile.absolutePath)
        assertEquals(0, Color.alpha(webpBmp.getPixel(2, 2)))
        assertTrue(Color.alpha(webpBmp.getPixel(150, 150)) > 0)
        webpBmp.recycle()

        // JPG solid fallback
        val jpgFrame = ExportRenderer.renderFromSourceBitmap(
            context = context,
            sourceBitmap = base,
            snapshot = vm.uiState.value.committedSnapshot,
            settings = ExportSettings(
                format = ExportFormat.JPG,
                customWidth = 300,
                customHeight = 300,
                solidBackgroundFallbackColor = Color.WHITE,
                scope = ExportScope.CANVAS
            ),
            fullCanvasW = 300,
            fullCanvasH = 300,
            isPreviewOnly = false
        )
        val jpgFile = File(context.cacheDir, "v11_solid_test.jpg")
        FileOutputStream(jpgFile).use { jpgFrame.bitmap.compress(Bitmap.CompressFormat.JPEG, 92, it) }
        jpgFrame.bitmap.recycle()
        val jpgBmp = BitmapFactory.decodeFile(jpgFile.absolutePath)
        assertEquals(255, Color.alpha(jpgBmp.getPixel(2, 2)))
        assertTrue(Color.red(jpgBmp.getPixel(2, 2)) > 245 && Color.blue(jpgBmp.getPixel(2, 2)) > 245)
        jpgBmp.recycle()
    }

    // Scenario 14: Adjustments, Filters, Blur, and Shadow apply strictly to selected image only
    @Test
    fun scenario14_imageEditsAndEffectsApplyOnlyToSelectedImageLayer() {
        val vm = newBlankVm()
        val imgFile1 = createTempPngFile("v11_iso1.png", Color.RED)
        val imgFile2 = createTempPngFile("v11_iso2.png", Color.BLUE)
        val img1 = addImageAndWait(vm, imgFile1)
        val img2 = addImageAndWait(vm, imgFile2)

        // Edit only img1
        vm.selectOverlayLayer(img1)
        vm.selectTool(EditorToolType.ADJUST)
        vm.selectAdjustmentType(AdjustmentType.BRIGHTNESS)
        vm.updateAdjustmentValue(45f)
        vm.closeActiveToolPanel(commit = true)

        vm.selectTool(EditorToolType.FILTERS)
        vm.selectFilterPreset(FilterPreset.BW)
        vm.closeActiveToolPanel(commit = true)

        vm.selectTool(EditorToolType.EFFECTS)
        vm.addEffectNode(context, VisualEffectType.GAUSSIAN_BLUR)
        vm.closeActiveToolPanel(commit = true)

        val l1 = vm.uiState.value.workingSnapshot.findImageOverlay(img1)!!
        val l2 = vm.uiState.value.workingSnapshot.findImageOverlay(img2)!!
        assertEquals(45f, l1.adjustments.brightness, 0.1f)
        assertEquals(FilterPreset.BW, l1.filter.preset)
        assertEquals(1, vm.uiState.value.workingSnapshot.effectsForTarget(img1).size)

        assertEquals(0f, l2.adjustments.brightness, 0.1f)
        assertEquals(FilterPreset.ORIGINAL, l2.filter.preset)
        assertTrue(vm.uiState.value.workingSnapshot.effectsForTarget(img2).isEmpty())
    }

    // Scenario 15: Tapping New Text from Text contextual toolbar creates a brand new text layer
    @Test
    fun scenario15_newTextAction_createsIndependentNewTextLayerAndPreservesExisting() {
        val vm = newBlankVm()
        vm.addTextLayer("First Layer")
        val firstId = vm.uiState.value.selectedOverlayLayerId!!
        vm.updateSelectedTextAlignment(TextAlignOption.LEFT)
        vm.closeActiveToolPanel(commit = true)

        vm.createNewTextLayer("Second Layer")
        val secondId = vm.uiState.value.selectedOverlayLayerId!!

        assertNotEquals(firstId, secondId)
        assertEquals(2, vm.uiState.value.workingSnapshot.textLayers.size)
        assertEquals("First Layer", vm.uiState.value.workingSnapshot.findTextLayer(firstId)?.text)
        assertEquals("Second Layer", vm.uiState.value.workingSnapshot.findTextLayer(secondId)?.text)
    }

    // Responsive contextual bottom toolbar verification across narrow, standard, landscape, tablet & large font
    @Test
    fun responsiveContextualToolbar_noClippedLabelsOrTouchTargetsAcrossScreenSizes() {
        val configs = listOf(
            Triple("w320dp-h568dp-port", 320, 568) to 1.0f,
            Triple("w360dp-h800dp-port", 360, 800) to 1.0f,
            Triple("w640dp-h360dp-land", 640, 360) to 1.0f,
            Triple("w800dp-h1280dp-port", 800, 1280) to 1.0f,
            Triple("w320dp-h568dp-port", 320, 568) to 1.35f
        )

        configs.forEach { (dims, fontScale) ->
            val (qualifiers, wDp, hDp) = dims
            RuntimeEnvironment.setQualifiers(qualifiers)
            val cfg = Configuration(context.resources.configuration).apply { this.fontScale = fontScale }
            @Suppress("DEPRECATION")
            context.resources.updateConfiguration(cfg, context.resources.displayMetrics)

            val intent = EditorActivity.createBlankProjectIntent(
                context = context,
                config = PixoraProjectConfig(
                    projectName = "Resp V1.1",
                    canvasWidth = 400,
                    canvasHeight = 400,
                    backgroundColor = Color.TRANSPARENT,
                    isTransparentBackground = true
                )
            )
            val ctrl = Robolectric.buildActivity(EditorActivity::class.java, intent).setup()
            try {
                val activity = ctrl.get()
                activity.resources.configuration.fontScale = fontScale
                @Suppress("DEPRECATION")
                activity.resources.updateConfiguration(activity.resources.configuration, activity.resources.displayMetrics)
                val vm = ViewModelProvider(activity)[EditorViewModel::class.java]
                vm.addShapeLayer(ShapeType.ROUNDED_RECT) // Has long labels like "Stroke Width", "Size/Position"
                vm.closeActiveToolPanel(commit = true)
                drainMainLooper()

                val density = activity.resources.displayMetrics.density
                val wPx = (wDp * density).toInt()
                val hPx = (hDp * density).toInt()
                val root = activity.findViewById<View>(android.R.id.content)
                root.measure(
                    View.MeasureSpec.makeMeasureSpec(wPx, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(hPx, View.MeasureSpec.EXACTLY)
                )
                root.layout(0, 0, wPx, hPx)

                val dock = activity.findViewById<View>(R.id.bottomDockContainer)
                val rvTools = activity.findViewById<RecyclerView>(R.id.rvEditorTools)
                assertTrue("Dock must be visible ($qualifiers)", dock.visibility == View.VISIBLE && dock.height > 0)
                assertTrue("Dock bottom (${dock.bottom}) exceeds root height ($hPx)", dock.bottom <= hPx + 2)

                val minTouchPx = (48 * density).toInt()
                val childCount = rvTools.childCount
                assertTrue("Expected rendered contextual tool tiles ($qualifiers)", childCount > 0)
                for (i in 0 until childCount) {
                    val tile = rvTools.getChildAt(i)
                    val tvLabel = tile.findViewById<TextView>(R.id.tvEditorToolLabel)
                    assertTrue("Tile height (${tile.height}) >= 48dp ($minTouchPx) for $qualifiers", tile.height >= minTouchPx)
                    assertEquals("Label must not truncate with ellipsis ($qualifiers)", 0, tvLabel.layout?.getEllipsisCount(0) ?: 0)
                }

                // Copy & Delete must be present at the end of the contextual list
                val adapter = rvTools.adapter as EditorToolAdapter
                val ids = adapter.currentItems().map { it.id }
                assertTrue(ContextualToolActionId.COMMON_COPY in ids)
                assertTrue(ContextualToolActionId.COMMON_DELETE in ids)
            } finally {
                runCatching { ctrl.pause().stop().destroy() }
            }
        }
    }
}
