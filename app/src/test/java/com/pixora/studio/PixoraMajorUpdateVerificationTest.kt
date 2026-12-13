package com.pixora.studio

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.RectF
import android.net.Uri
import android.os.Looper
import android.view.MotionEvent
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ApplicationProvider
import com.pixora.studio.editors.stickers.StickerCatalog
import com.pixora.studio.managers.EditorSessionManager
import com.pixora.studio.editors.effects.EffectRenderer
import com.pixora.studio.exporting.ExportRenderer
import com.pixora.studio.rendering.ImageOverlayRenderer
import com.pixora.studio.storage.PixoraProjectRepository
import com.pixora.studio.models.AdjustmentType
import com.pixora.studio.models.AppliedEffectNode
import com.pixora.studio.models.BackgroundGradientPreset
import com.pixora.studio.models.CropAspectRatio
import com.pixora.studio.models.EditorLayerItem
import com.pixora.studio.models.EditorSnapshot
import com.pixora.studio.models.EditorToolType
import com.pixora.studio.models.ExportFormat
import com.pixora.studio.models.ExportSettings
import com.pixora.studio.models.FilterPreset
import com.pixora.studio.models.LayerLockMode
import com.pixora.studio.models.NormalizedRect
import com.pixora.studio.models.PixoraProjectConfig
import com.pixora.studio.models.ShapeOverlayLayer
import com.pixora.studio.models.ShapeType
import com.pixora.studio.models.TextOverlayLayer
import com.pixora.studio.models.VisualEffectType
import com.pixora.studio.activities.EditorActivity
import com.pixora.studio.editors.EditorViewModel
import com.pixora.studio.editors.canvas.EditorCanvasView
import com.pixora.studio.editors.canvas.OverlayCanvasView
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.io.FileOutputStream
import java.time.Duration

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PixoraMajorUpdateVerificationTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        EditorSessionManager.clear()
        EffectRenderer.clearCache()
        ImageOverlayRenderer.clearCache()
    }

    @After
    fun tearDown() {
        EditorSessionManager.clear()
        EffectRenderer.clearCache()
        ImageOverlayRenderer.clearCache()
    }

    private fun drainMainLooper() {
        val shadow = Shadows.shadowOf(Looper.getMainLooper())
        repeat(6) {
            shadow.idle()
            shadow.idleFor(Duration.ofMillis(30))
        }
    }

    private fun createTestPng(name: String, width: Int, height: Int, color: Int): File {
        val file = File(context.cacheDir, "${name}_${System.nanoTime()}.png")
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        bmp.eraseColor(color)
        FileOutputStream(file).use { out ->
            bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
        }
        bmp.recycle()
        return file
    }

    private fun newBlankTransparentVm(w: Int = 800, h: Int = 600): EditorViewModel {
        val vm = EditorViewModel()
        vm.startBlankProject(
            context = context,
            config = PixoraProjectConfig(
                canvasWidth = w,
                canvasHeight = h,
                backgroundColor = Color.TRANSPARENT,
                isTransparentBackground = true
            )
        )
        drainMainLooper()
        return vm
    }

    private fun addImageLayerAndWait(vm: EditorViewModel, file: File): String {
        val beforeCount = vm.uiState.value.workingSnapshot.imageOverlays.size
        vm.addImageOverlayLayer(context, Uri.fromFile(file))
        val deadline = System.currentTimeMillis() + 5000L
        while (vm.uiState.value.workingSnapshot.imageOverlays.size <= beforeCount &&
            System.currentTimeMillis() < deadline
        ) {
            Thread.sleep(20)
            drainMainLooper()
        }
        drainMainLooper()
        return vm.uiState.value.workingSnapshot.imageOverlays.last().id
    }

    // 1. Crop opens showing exact selected image + supports 9:16 + -90/+90 rotate + straighten
    @Test
    fun test01_cropDisplaysExactSelectedImageAndSupports916And90DegRotation() {
        val vm = newBlankTransparentVm(900, 900)
        val greenFile = createTestPng("crop_green", 320, 240, Color.GREEN)
        val imgId = addImageLayerAndWait(vm, greenFile)
        vm.selectOverlayLayer(imgId)

        vm.selectTool(EditorToolType.CROP)
        val deadline = System.currentTimeMillis() + 5000L
        while (vm.uiState.value.cropPreviewBitmap == null && System.currentTimeMillis() < deadline) {
            Thread.sleep(20)
            drainMainLooper()
        }
        val cropBmp = vm.uiState.value.cropPreviewBitmap
        assertNotNull("Crop workspace must populate exact selected image preview", cropBmp)
        assertEquals(Color.GREEN, cropBmp!!.getPixel(cropBmp.width / 2, cropBmp.height / 2))

        vm.selectCropAspectRatio(CropAspectRatio.RATIO_9_16)
        assertEquals(CropAspectRatio.RATIO_9_16, vm.uiState.value.workingSnapshot.transform.aspectRatio)
        val dispRect = vm.getDisplayCropRectForSelectedLayer()
        assertTrue(dispRect.width < 1f)

        vm.rotateCropImage(90)
        Thread.sleep(50)
        drainMainLooper()
        assertEquals(90f, vm.uiState.value.workingSnapshot.findImageOverlay(imgId)!!.rotationDegrees, 0.1f)

        vm.updateStraightenDegrees(15f)
        assertEquals(15f, vm.uiState.value.workingSnapshot.findImageOverlay(imgId)!!.straightenDegrees, 0.1f)

        vm.resetCropAndStraighten()
        val resetImg = vm.uiState.value.workingSnapshot.findImageOverlay(imgId)!!
        assertEquals(NormalizedRect(), resetImg.cropRect)
        assertEquals(0f, resetImg.straightenDegrees, 0.01f)
    }

    // 2. Crop Apply affects ONLY selected image proportionally without distorting it or modifying other layers
    @Test
    fun test02_cropApplyCropsOnlySelectedLayerProportionallyWithoutAffectingOthers() {
        val vm = newBlankTransparentVm(1000, 800)
        val imgFileA = createTestPng("crop_a", 400, 400, Color.RED)
        val imgFileB = createTestPng("crop_b", 300, 200, Color.BLUE)
        val idA = addImageLayerAndWait(vm, imgFileA)
        val idB = addImageLayerAndWait(vm, imgFileB)
        vm.addTextLayer("Untouched Text")
        vm.closeActiveToolPanel(commit = true)

        val beforeB = vm.uiState.value.workingSnapshot.findImageOverlay(idB)!!
        val beforeText = vm.uiState.value.workingSnapshot.textLayers.single()
        val beforeA = vm.uiState.value.workingSnapshot.findImageOverlay(idA)!!

        vm.selectOverlayLayer(idA)
        vm.selectTool(EditorToolType.CROP)
        vm.updateCropRectFromDisplay(NormalizedRect(0.25f, 0f, 0.75f, 1f)) // half width, full height
        vm.closeActiveToolPanel(commit = true)
        drainMainLooper()

        val afterA = vm.uiState.value.workingSnapshot.findImageOverlay(idA)!!
        val afterB = vm.uiState.value.workingSnapshot.findImageOverlay(idB)!!
        val afterText = vm.uiState.value.workingSnapshot.textLayers.single()

        assertEquals(0.5f, afterA.cropRect.width, 0.02f)
        assertEquals(1.0f, afterA.cropRect.height, 0.02f)
        // Layer dimensions scaled proportionally (half width, same height -> no stretching!)
        assertEquals(beforeA.widthRatio * 0.5f, afterA.widthRatio, 0.03f)
        assertEquals(beforeA.heightRatio, afterA.heightRatio, 0.03f)

        // Other layers untouched + canvas dimensions intact
        assertEquals(beforeB, afterB)
        assertEquals(beforeText, afterText)
        assertEquals(1000 to 800, vm.uiState.value.outputDimensions())
    }

    // 3. Crop Cancel restores unmodified layer state
    @Test
    fun test03_cropCancelRestoresOriginalLayerState() {
        val vm = newBlankTransparentVm(800, 800)
        val imgFile = createTestPng("crop_cancel", 400, 300, Color.MAGENTA)
        val imgId = addImageLayerAndWait(vm, imgFile)
        val baseline = vm.uiState.value.workingSnapshot.findImageOverlay(imgId)!!

        vm.selectOverlayLayer(imgId)
        vm.selectTool(EditorToolType.CROP)
        vm.updateCropRectFromDisplay(NormalizedRect(0.1f, 0.2f, 0.8f, 0.9f))
        vm.updateStraightenDegrees(22f)
        vm.rotateCropImage(-90)
        vm.closeActiveToolPanel(commit = false)
        drainMainLooper()

        assertEquals(baseline, vm.uiState.value.workingSnapshot.findImageOverlay(imgId))
        assertNull(vm.uiState.value.cropPreviewBitmap)
    }

    // 4. New transparent workspace has checkerboard, 0 layers initially, and independent canvas dimensions
    @Test
    fun test04_newTransparentProjectHasCheckerboardAndZeroInitialLayers() {
        val controller = Robolectric.buildActivity(EditorActivity::class.java, Intent()).setup()
        val activity = controller.get()
        drainMainLooper()

        val activityVm = ViewModelProvider(activity)[EditorViewModel::class.java]
        activityVm.startBlankProject(context, PixoraProjectConfig(canvasWidth = 1080, canvasHeight = 1350))
        drainMainLooper()

        val state = activityVm.uiState.value
        assertTrue(state.isTransparentCanvas)
        assertEquals(0, state.workingSnapshot.buildOrderedLayers(1080, 1350).size)
        assertEquals(1080 to 1350, state.outputDimensions())

        val canvasView = activity.findViewById<EditorCanvasView>(R.id.editorCanvas)
        assertTrue(canvasView.showTransparentCheckerboard)
    }

    // 5. Explicit BackgroundLayer controls (Solid/Gradient/Image create layer; hide, lock, duplicate, delete to Transparent)
    @Test
    fun test05_explicitBackgroundLayerSupportsHideLockDuplicateDeleteToTransparent() {
        val vm = newBlankTransparentVm(600, 600)
        assertEquals(0, vm.uiState.value.workingSnapshot.buildOrderedLayers(600, 600).size)

        vm.selectTool(EditorToolType.BACKGROUND)
        vm.setBackgroundGradient(BackgroundGradientPreset.CORAL_SUNSET)
        vm.closeActiveToolPanel(commit = true)
        drainMainLooper()

        val bgLayer = vm.uiState.value.workingSnapshot.buildOrderedLayers(600, 600).single()
        assertTrue(bgLayer is EditorLayerItem.BackgroundLayer)
        assertEquals(LayerLockMode.NONE, bgLayer.lockMode)

        // Toggle lock
        vm.setLayerLockMode(EditorLayerItem.LAYER_BACKGROUND_ID, LayerLockMode.ALL)
        assertEquals(LayerLockMode.ALL, vm.uiState.value.workingSnapshot.backgroundLockMode)
        vm.setLayerLockMode(EditorLayerItem.LAYER_BACKGROUND_ID, LayerLockMode.NONE)

        // Hide -> checkerboard transparency restores while config remains
        vm.toggleLayerVisibility(bgLayer)
        assertFalse(vm.uiState.value.workingSnapshot.background.isVisible)
        assertTrue(vm.uiState.value.workingSnapshot.background.isTransparent())
        val hiddenBgLayer = vm.uiState.value.workingSnapshot.buildOrderedLayers(600, 600).single()
        vm.toggleLayerVisibility(hiddenBgLayer)
        assertTrue(vm.uiState.value.workingSnapshot.background.isVisible)

        // Duplicate BackgroundLayer -> creates a movable shape layer clone
        vm.duplicateLayerById(EditorLayerItem.LAYER_BACKGROUND_ID)
        assertEquals(1, vm.uiState.value.workingSnapshot.shapeLayers.size)
        assertEquals(2, vm.uiState.value.workingSnapshot.buildOrderedLayers(600, 600).size)

        // Delete BackgroundLayer -> reverts to TRANSPARENT, leaving only user's duplicated shape
        vm.deleteLayerById(EditorLayerItem.LAYER_BACKGROUND_ID)
        drainMainLooper()
        assertTrue(vm.uiState.value.isTransparentCanvas)
        assertEquals(1, vm.uiState.value.workingSnapshot.buildOrderedLayers(600, 600).size)
        assertTrue(vm.uiState.value.workingSnapshot.buildOrderedLayers(600, 600).single() is EditorLayerItem.ShapeLayer)
    }

    // 6. Transparent PNG export preserves real alpha = 0 without checkerboard or synthetic background
    @Test
    fun test06_transparentPngExportPreservesTrueTransparency() = runBlocking {
        val vm = newBlankTransparentVm(300, 300)
        val dotFile = createTestPng("red_dot", 60, 60, Color.RED)
        val id = addImageLayerAndWait(vm, dotFile)
        vm.resizeOverlayLayer(id, 0.3f, 0.3f)
        vm.finishOverlayDrag()

        val exportedBmp = ExportRenderer.renderFullForExport(
            context = context,
            sourceUri = null,
            sourceDrawableRes = null,
            cachedSourceFilePath = null,
            snapshot = vm.uiState.value.committedSnapshot,
            settings = ExportSettings(format = ExportFormat.PNG, preserveTransparency = true),
            isBlankProject = true,
            blankWidth = 300,
            blankHeight = 300,
            blankBackgroundColor = Color.TRANSPARENT
        ).getOrThrow().bitmap

        assertEquals(0, Color.alpha(exportedBmp.getPixel(4, 4)))
        assertEquals(0, Color.alpha(exportedBmp.getPixel(295, 295)))
        assertEquals(Color.RED, exportedBmp.getPixel(150, 150))

        val outFile = File(context.cacheDir, "transparent_export_${System.nanoTime()}.png")
        FileOutputStream(outFile).use { out ->
            exportedBmp.compress(Bitmap.CompressFormat.PNG, 100, out)
        }
        val reloaded = BitmapFactory.decodeFile(outFile.absolutePath)
        assertEquals(0, Color.alpha(reloaded.getPixel(4, 4)))
        exportedBmp.recycle()
        reloaded.recycle()
    }

    // 7. Layer management across Text, Shape, Sticker, and Image layers works cleanly back to 0 layers
    @Test
    fun test07_layerManagementAddsAndDeletesAllLayerTypesCleanly() {
        val vm = newBlankTransparentVm(800, 800)
        val imgFile = createTestPng("layer_img", 100, 100, Color.CYAN)
        val imgId = addImageLayerAndWait(vm, imgFile)

        vm.addTextLayer("Hello")
        val textId = vm.uiState.value.selectedOverlayLayerId!!
        vm.addShapeLayer(ShapeType.ROUNDED_RECT)
        val shapeId = vm.uiState.value.selectedOverlayLayerId!!
        vm.addSticker(StickerCatalog.getStickers().first())
        val stickerId = vm.uiState.value.selectedOverlayLayerId!!
        vm.closeActiveToolPanel(commit = true)

        assertEquals(4, vm.uiState.value.workingSnapshot.buildOrderedLayers(800, 800).size)

        vm.renameLayerById(textId, "Title Layer")
        assertEquals("Title Layer", vm.uiState.value.workingSnapshot.findTextLayer(textId)!!.customName)

        vm.deleteLayerById(stickerId)
        vm.deleteLayerById(shapeId)
        vm.deleteLayerById(textId)
        vm.deleteLayerById(imgId)
        assertEquals(0, vm.uiState.value.workingSnapshot.buildOrderedLayers(800, 800).size)
    }

    // 8. Filter and Effect preview thumbnails match active selected layer (and switch between layers)
    @Test
    fun test08_filterAndEffectThumbnailsMatchSelectedImageLayerAndSwitchCleanly() {
        val vm = newBlankTransparentVm(600, 600)
        val blueFile = createTestPng("thumb_blue", 120, 120, Color.BLUE)
        val yellowFile = createTestPng("thumb_yellow", 120, 120, Color.YELLOW)
        val blueId = addImageLayerAndWait(vm, blueFile)
        val yellowId = addImageLayerAndWait(vm, yellowFile)

        vm.selectOverlayLayer(blueId)
        vm.refreshThumbnailsForSelection(force = true)
        val d1 = System.currentTimeMillis() + 5000L
        while (System.currentTimeMillis() < d1) {
            Thread.sleep(25)
            drainMainLooper()
            val thumb = vm.uiState.value.filterThumbnails.firstOrNull { it.preset == FilterPreset.ORIGINAL }?.thumbnail
            if (thumb != null && !thumb.isRecycled && Color.blue(thumb.getPixel(48, 48)) > 200 && Color.red(thumb.getPixel(48, 48)) < 50) {
                break
            }
        }
        val blueThumb = vm.uiState.value.filterThumbnails.first { it.preset == FilterPreset.ORIGINAL }.thumbnail!!
        assertTrue(Color.blue(blueThumb.getPixel(48, 48)) > 200)
        assertTrue(Color.red(blueThumb.getPixel(48, 48)) < 50)

        vm.selectOverlayLayer(yellowId)
        vm.refreshThumbnailsForSelection(force = true)
        val d2 = System.currentTimeMillis() + 5000L
        while (System.currentTimeMillis() < d2) {
            Thread.sleep(25)
            drainMainLooper()
            val thumb = vm.uiState.value.filterThumbnails.firstOrNull { it.preset == FilterPreset.ORIGINAL }?.thumbnail
            if (thumb != null && !thumb.isRecycled && Color.red(thumb.getPixel(48, 48)) > 200 && Color.blue(thumb.getPixel(48, 48)) < 50) {
                break
            }
        }
        val yellowThumb = vm.uiState.value.filterThumbnails.first { it.preset == FilterPreset.ORIGINAL }.thumbnail!!
        assertTrue(Color.red(yellowThumb.getPixel(48, 48)) > 200)
        assertTrue(Color.green(yellowThumb.getPixel(48, 48)) > 200)
        assertTrue(Color.blue(yellowThumb.getPixel(48, 48)) < 50)

        val fxYellowThumb = vm.uiState.value.effectThumbnails.values.first()
        assertFalse(fxYellowThumb.isRecycled)
    }

    // 9. Before/After comparison keeps overlays intact cleanly without wiping them
    @Test
    fun test09_beforeAfterComparisonPreservesOverlaysAndStripsEdits() {
        val vm = newBlankTransparentVm(800, 800)
        val imgFile = createTestPng("cmp_img", 200, 200, Color.GREEN)
        val imgId = addImageLayerAndWait(vm, imgFile)
        vm.selectOverlayLayer(imgId)
        vm.selectTool(EditorToolType.FILTERS)
        vm.selectFilterPreset(FilterPreset.WARM)
        vm.closeActiveToolPanel(commit = true)
        vm.selectTool(EditorToolType.ADJUST)
        vm.selectAdjustmentType(AdjustmentType.BRIGHTNESS)
        vm.updateAdjustmentValue(35f)
        vm.closeActiveToolPanel(commit = true)
        vm.addTextLayer("Overlay Text")
        vm.closeActiveToolPanel(commit = true)

        val beforeSnap = vm.getBeforeComparisonSnapshot()
        assertEquals(1, beforeSnap.textLayers.size)
        assertEquals(1, beforeSnap.imageOverlays.size)
        assertEquals(FilterPreset.ORIGINAL, beforeSnap.imageOverlays.single().filter.preset)
        assertEquals(0f, beforeSnap.imageOverlays.single().adjustments.brightness, 0.01f)
    }

    // 10. OverlayCanvasView executes smooth local gestures on ACTION_MOVE and commits once on ACTION_UP
    @Test
    fun test10_overlayCanvasSmoothLocalGestureCommitsOnActionUpOnly() {
        val overlayView = OverlayCanvasView(context)
        val layer = TextOverlayLayer(id = "txt_drag", text = "Drag Me", x = 0.5f, y = 0.5f)
        val snap = EditorSnapshot(textLayers = listOf(layer), overlayOrder = listOf("txt_drag"))
        val bounds = RectF(0f, 0f, 800f, 800f)

        var moveCallbacks = 0
        var lastMovedX = 0f
        var lastMovedY = 0f
        var dragFinishedCallbacks = 0

        overlayView.onLayerMoved = { _, nx, ny ->
            moveCallbacks++
            lastMovedX = nx
            lastMovedY = ny
        }
        overlayView.onLayerDragFinished = { dragFinishedCallbacks++ }

        overlayView.layout(0, 0, 800, 800)
        overlayView.setState(bounds, snap, selectedId = "txt_drag", showSelection = true)
        val dummyBmp = Bitmap.createBitmap(800, 800, Bitmap.Config.ARGB_8888)
        overlayView.draw(Canvas(dummyBmp))
        dummyBmp.recycle()

        val down = MotionEvent.obtain(0L, 0L, MotionEvent.ACTION_DOWN, 400f, 400f, 0)
        assertTrue(overlayView.onTouchEvent(down))
        down.recycle()

        for (step in 1..4) {
            val move = MotionEvent.obtain(0L, step * 16L, MotionEvent.ACTION_MOVE, 400f + step * 24f, 400f + step * 24f, 0)
            assertTrue(overlayView.onTouchEvent(move))
            move.recycle()
        }
        assertEquals("Zero ViewModel callbacks during smooth ACTION_MOVE", 0, moveCallbacks)
        assertEquals(0, dragFinishedCallbacks)

        val up = MotionEvent.obtain(0L, 100L, MotionEvent.ACTION_UP, 496f, 496f, 0)
        assertTrue(overlayView.onTouchEvent(up))
        up.recycle()

        assertEquals(1, moveCallbacks)
        assertEquals(1, dragFinishedCallbacks)
        assertTrue(lastMovedX > 0.55f)
        assertTrue(lastMovedY > 0.55f)
    }

    // 11. FX cache invariance: moving and rotating a shape with NEON_GLOW renders reliably without recycling live bitmaps
    @Test
    fun test11_fxOverlayRenderingWorksAcrossMoveAndRotateWithoutCrash() {
        val shape = ShapeOverlayLayer(id = "fx_shape", type = ShapeType.CIRCLE, x = 0.3f, y = 0.3f)
        val fx = AppliedEffectNode(type = VisualEffectType.NEON_GLOW, targetLayerId = "fx_shape")
        val snap1 = EditorSnapshot(shapeLayers = listOf(shape), overlayOrder = listOf("fx_shape"), effectStack = listOf(fx))
        val snap2 = snap1.copy(shapeLayers = listOf(shape.copy(x = 0.7f, y = 0.6f, rotationDegrees = 45f)))

        val out1 = Bitmap.createBitmap(400, 400, Bitmap.Config.ARGB_8888)
        val out2 = Bitmap.createBitmap(400, 400, Bitmap.Config.ARGB_8888)
        val boxes1 = ImageOverlayRenderer.drawOverlays(context, Canvas(out1), RectF(0f, 0f, 400f, 400f), snap1, usePreviewCache = true)
        val boxes2 = ImageOverlayRenderer.drawOverlays(context, Canvas(out2), RectF(0f, 0f, 400f, 400f), snap2, usePreviewCache = true)

        assertEquals(1, boxes1.size)
        assertEquals(1, boxes2.size)
        assertTrue(boxes2.single().centerX > boxes1.single().centerX)
        assertEquals(45f, boxes2.single().rotationDegrees, 0.1f)
        out1.recycle()
        out2.recycle()
    }

    // 12. Save and reopen project preserves transparent workspace, layers, crop, and explicit BackgroundLayer
    @Test
    fun test12_saveAndReopenPreservesTransparentWorkspaceLayersAndCrop() = runBlocking {
        val vm = newBlankTransparentVm(700, 500)
        val imgFile = createTestPng("save_crop", 240, 240, Color.YELLOW)
        val imgId = addImageLayerAndWait(vm, imgFile)
        vm.selectOverlayLayer(imgId)
        vm.selectTool(EditorToolType.CROP)
        vm.updateCropRectFromDisplay(NormalizedRect(0.2f, 0.2f, 0.8f, 0.8f))
        vm.closeActiveToolPanel(commit = true)

        val doc = vm.buildProjectDocument(context)!!
        val outFile = File(context.cacheDir, "major_update_roundtrip_${System.nanoTime()}.pxprj")
        assertTrue(PixoraProjectRepository.saveProjectToUri(context, Uri.fromFile(outFile), doc).isSuccess)

        val loadedDoc = PixoraProjectRepository.loadProjectFromFile(context, outFile).getOrThrow()
        assertTrue(loadedDoc.isTransparentCanvas)
        assertTrue(loadedDoc.snapshot.background.isTransparent())
        assertEquals(1, loadedDoc.snapshot.buildOrderedLayers(700, 500).size)
        assertEquals(0.6f, loadedDoc.snapshot.imageOverlays.single().cropRect.width, 0.02f)

        // Also test saving with explicit solid background -> BackgroundLayer persists cleanly
        vm.selectTool(EditorToolType.BACKGROUND)
        vm.setBackgroundSolid(Color.DKGRAY)
        vm.closeActiveToolPanel(commit = true)
        val docWithBg = vm.buildProjectDocument(context)!!
        val outFile2 = File(context.cacheDir, "major_update_bg_${System.nanoTime()}.pxprj")
        assertTrue(PixoraProjectRepository.saveProjectToUri(context, Uri.fromFile(outFile2), docWithBg).isSuccess)
        val loadedBg = PixoraProjectRepository.loadProjectFromFile(context, outFile2).getOrThrow()
        assertFalse(loadedBg.isTransparentCanvas)
        assertEquals(2, loadedBg.snapshot.buildOrderedLayers(700, 500).size)
        assertTrue(loadedBg.snapshot.buildOrderedLayers(700, 500).last() is EditorLayerItem.BackgroundLayer)
    }
}
