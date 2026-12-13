package com.pixora.studio

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.os.Looper
import android.view.MotionEvent
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ApplicationProvider
import com.pixora.studio.editors.background.BgRemoverEngine
import com.pixora.studio.editors.background.BgRemoverParams
import com.pixora.studio.managers.EditorSessionManager
import com.pixora.studio.editors.effects.EffectRenderer
import com.pixora.studio.exporting.ExportRenderer
import com.pixora.studio.rendering.ImageOverlayRenderer
import com.pixora.studio.managers.ImageTransformManager
import com.pixora.studio.editors.canvas.ObjectTransformManager
import com.pixora.studio.rendering.OverlayHitBox
import com.pixora.studio.editors.background.RestoreBrushParams
import com.pixora.studio.models.CropAspectRatio
import com.pixora.studio.models.EditorToolType
import com.pixora.studio.models.ExportFormat
import com.pixora.studio.models.ExportSettings
import com.pixora.studio.models.NormalizedRect
import com.pixora.studio.models.PixoraProjectConfig
import com.pixora.studio.models.TransformState
import com.pixora.studio.activities.CustomBgRemoverActivity
import com.pixora.studio.editors.EditorViewModel
import com.pixora.studio.editors.canvas.BgRemoverCanvasView
import com.pixora.studio.editors.canvas.CropOverlayView
import kotlin.concurrent.thread
import kotlin.math.abs
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.io.FileOutputStream
import java.time.Duration

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class Update6CropAndBgRemoverTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        EditorSessionManager.clear()
        ImageOverlayRenderer.clearCache()
        EffectRenderer.clearCache()
    }

    @After
    fun tearDown() {
        EditorSessionManager.clear()
        ImageOverlayRenderer.clearCache()
        EffectRenderer.clearCache()
    }

    private fun drainMainLooper() {
        repeat(6) {
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(120))
            Thread.sleep(20)
        }
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun createTempPngFile(name: String, width: Int = 200, height: Int = 150, draw: (Canvas) -> Unit): File {
        val dir = File(context.cacheDir, "test_update6").apply { mkdirs() }
        val file = File(dir, name)
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        draw(Canvas(bmp))
        FileOutputStream(file).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bmp.recycle()
        return file
    }

    private fun newBlankVm(w: Int = 600, h: Int = 600): EditorViewModel {
        val vm = ViewModelProvider.NewInstanceFactory().create(EditorViewModel::class.java)
        vm.startBlankProject(context, PixoraProjectConfig(canvasWidth = w, canvasHeight = h))
        drainMainLooper()
        return vm
    }

    private fun addImageAndWait(vm: EditorViewModel, file: File): String {
        var done = false
        val beforeCount = vm.uiState.value.workingSnapshot.imageOverlays.size
        vm.addMultipleImageOverlayLayers(context, listOf(android.net.Uri.fromFile(file))) {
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

    @Test
    fun cropTool_resolvesLayer_evictsCacheSafely_andPreservesPreviewOnRotateAndCancel() {
        val vm = newBlankVm(600, 600)
        val fileA = createTempPngFile("crop_a.png", 240, 180) { c -> c.drawColor(Color.RED) }
        val fileB = createTempPngFile("crop_b.png", 180, 180) { c -> c.drawColor(Color.BLUE) }

        val layerAId = addImageAndWait(vm, fileA)
        vm.moveOverlayLayer(layerAId, 0.35f, 0.40f)
        vm.finishOverlayDrag()

        val layerBId = addImageAndWait(vm, fileB)

        // Select layerA, open Crop, clear caches mid-crop to ensure cached LruCache bitmaps never recycle live preview
        vm.selectOverlayLayer(layerAId)
        vm.selectTool(EditorToolType.CROP)
        drainMainLooper()

        val preview1 = vm.uiState.value.cropPreviewBitmap
        assertNotNull("Crop preview bitmap must be built", preview1)
        assertFalse(preview1!!.isRecycled)

        val layerPath = vm.uiState.value.workingSnapshot.findImageOverlay(layerAId)!!.cachedImagePath
        val cachedBeforeClear = ImageOverlayRenderer.peekCachedRawBitmap(layerPath)
        if (cachedBeforeClear != null) {
            assertNotSame("Crop preview must be an independent copy from LruCache", cachedBeforeClear, preview1)
        }

        ImageOverlayRenderer.clearCache()
        assertFalse("Clearing renderer cache must never recycle active crop preview", preview1.isRecycled)

        // Rotate and straighten in Crop without losing scale or crashing
        val initialW = vm.uiState.value.workingSnapshot.findImageOverlay(layerAId)!!.widthRatio
        vm.rotateCropImage(90)
        vm.updateStraightenDegrees(12f)
        drainMainLooper()

        val rotatedPreview = vm.uiState.value.cropPreviewBitmap
        assertNotNull(rotatedPreview)
        assertFalse(rotatedPreview!!.isRecycled)
        assertEquals(
            initialW,
            vm.uiState.value.workingSnapshot.findImageOverlay(layerAId)!!.widthRatio,
            0.001f
        )

        // Cancel must cleanly restore baseline state and leave layerB intact
        vm.closeActiveToolPanel(commit = false)
        drainMainLooper()
        val canceledLayerA = vm.uiState.value.committedSnapshot.findImageOverlay(layerAId)!!
        assertEquals(0f, canceledLayerA.rotationDegrees, 0.01f)
        assertEquals(0f, canceledLayerA.straightenDegrees, 0.01f)
        assertNotNull(vm.uiState.value.committedSnapshot.findImageOverlay(layerBId))

        // Re-open with null selection -> fallback resolves top unlocked raster layer (layerB) without crashing
        vm.deselectOverlayLayer()
        vm.selectTool(EditorToolType.CROP)
        drainMainLooper()
        assertEquals(layerBId, vm.uiState.value.selectedOverlayLayerId)
        assertNotNull(vm.uiState.value.cropPreviewBitmap)
    }

    @Test
    fun cropTool_allAspectRatios_applyAndReCropPreservePositionAndOtherLayers() {
        val vm = newBlankVm(800, 800)
        val fileA = createTempPngFile("ar_a.png", 400, 300) { c -> c.drawColor(Color.GREEN) }
        val fileB = createTempPngFile("ar_b.png", 200, 200) { c -> c.drawColor(Color.YELLOW) }

        val idA = addImageAndWait(vm, fileA)
        vm.moveOverlayLayer(idA, 0.42f, 0.58f)
        vm.finishOverlayDrag()

        val idB = addImageAndWait(vm, fileB)

        vm.selectOverlayLayer(idA)
        vm.selectTool(EditorToolType.CROP)
        drainMainLooper()

        val requiredRatios = listOf(
            CropAspectRatio.FREE,
            CropAspectRatio.ORIGINAL,
            CropAspectRatio.RATIO_1_1,
            CropAspectRatio.RATIO_4_5,
            CropAspectRatio.RATIO_3_4,
            CropAspectRatio.RATIO_16_9
        )
        requiredRatios.forEach { ratio ->
            vm.selectCropAspectRatio(ratio)
            val snap = vm.uiState.value.workingSnapshot
            assertEquals(ratio, snap.transform.aspectRatio)
            val crop = snap.findImageOverlay(idA)!!.cropRect
            assertTrue(crop.width >= 0.05f && crop.height >= 0.05f)
        }

        // Apply custom crop on layerA
        vm.updateCropRect(NormalizedRect(0.25f, 0.25f, 0.75f, 0.75f))
        vm.closeActiveToolPanel(commit = true)
        drainMainLooper()

        val afterA = vm.uiState.value.committedSnapshot.findImageOverlay(idA)!!
        val afterB = vm.uiState.value.committedSnapshot.findImageOverlay(idB)!!
        assertEquals(0.42f, afterA.x, 0.01f)
        assertEquals(0.58f, afterA.y, 0.01f)
        assertEquals(0.25f, afterA.cropRect.left, 0.01f)
        assertEquals(0.75f, afterA.cropRect.right, 0.01f)
        assertTrue("Other image layer crop must remain untouched", afterB.cropRect.isFull())
    }

    @Test
    fun cropOverlayView_handlesCornersAndDelegatesMultiTouchZoomPan() {
        val cropView = CropOverlayView(context)
        val bounds = RectF(100f, 100f, 500f, 500f)
        cropView.setImageBounds(bounds, NormalizedRect(0f, 0f, 1f, 1f))

        var delegatedCount = 0
        cropView.onTransformTouchEvent = {
            delegatedCount++
            true
        }

        // Center touch when full crop -> delegates to canvas zoom/pan instead of trapping touch
        val downCenter = MotionEvent.obtain(0L, 10L, MotionEvent.ACTION_DOWN, 300f, 300f, 0)
        assertTrue(cropView.onTouchEvent(downCenter))
        assertTrue(delegatedCount >= 1)
        downCenter.recycle()

        // Corner handle drag -> captured by CropOverlayView to resize crop rect
        var latestCrop: NormalizedRect? = null
        cropView.onCropChanged = { latestCrop = it }
        val beforeDelegated = delegatedCount
        val downCorner = MotionEvent.obtain(20L, 20L, MotionEvent.ACTION_DOWN, 100f, 100f, 0)
        val moveCorner = MotionEvent.obtain(20L, 35L, MotionEvent.ACTION_MOVE, 180f, 180f, 0)
        val upCorner = MotionEvent.obtain(20L, 45L, MotionEvent.ACTION_UP, 180f, 180f, 0)
        assertTrue(cropView.onTouchEvent(downCorner))
        assertTrue(cropView.onTouchEvent(moveCorner))
        assertTrue(cropView.onTouchEvent(upCorner))
        assertEquals(beforeDelegated, delegatedCount)
        assertNotNull(latestCrop)
        assertTrue(latestCrop!!.left > 0.1f && latestCrop!!.top > 0.1f)
        downCorner.recycle()
        moveCorner.recycle()
        upCorner.recycle()
    }

    @Test
    fun imageTransformManager_tinyAndRecycledBitmaps_doNotThrow() {
        val tiny = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)
        val res = ImageTransformManager.applyTransform(
            tiny,
            TransformState(rotationDegrees = 90, straightenDegrees = 15f, cropRect = NormalizedRect(0.2f, 0.2f, 0.8f, 0.8f))
        )
        assertFalse(res.isRecycled)
        assertTrue(res.width >= 1 && res.height >= 1)

        tiny.recycle()
        val recycledOut = ImageTransformManager.applyTransform(tiny, TransformState(rotationDegrees = 90))
        assertSameOrValid(tiny, recycledOut)
    }

    private fun assertSameOrValid(expected: Bitmap, actual: Bitmap) {
        assertTrue(expected === actual || !actual.isRecycled)
    }

    @Test
    fun bgRemoverEngine_removesMultipleColors_supportsContiguousGlobalAndSlidersAndRestore() {
        // 80x80 test image:
        // Background: White
        // Left square (10..35, 20..60): Red with an isolated White hole (20..25, 35..40) inside it
        // Right top (45..70, 15..35): Blue
        // Right bottom (45..70, 45..65): Green
        // Bottom strip (0..80, 72..80): Black
        val bmp = Bitmap.createBitmap(80, 80, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.drawColor(Color.WHITE)
        val p = Paint()
        p.color = Color.RED
        c.drawRect(10f, 20f, 35f, 60f, p)
        p.color = Color.WHITE
        c.drawRect(20f, 35f, 25f, 40f, p)
        p.color = Color.BLUE
        c.drawRect(45f, 15f, 70f, 35f, p)
        p.color = Color.GREEN
        c.drawRect(45f, 45f, 70f, 65f, p)
        p.color = Color.BLACK
        c.drawRect(0f, 72f, 80f, 80f, p)

        val engine = BgRemoverEngine(bmp)
        bmp.recycle()

        // 1. Sample outer white & remove in Contiguous mode -> outer white transparent, isolated inner white opaque!
        val whiteSample = engine.sampleColorAt(2, 2)
        assertEquals(Color.WHITE, whiteSample)
        val contiguousParams = BgRemoverParams(
            sampledX = 2,
            sampledY = 2,
            targetColor = whiteSample,
            hasSelectedColor = true,
            tolerance = 20f,
            threshold = 80f,
            feather = 0f,
            edgeSmooth = 0f,
            opacity = 100f,
            contiguousMode = true,
            globalColorMode = false
        )
        assertTrue(engine.commitColorRemoval(contiguousParams))
        assertEquals(0, engine.currentAlphaAt(2, 2))
        assertEquals(255, engine.currentAlphaAt(22, 37)) // Isolated white inside red intact!
        assertEquals(255, engine.currentAlphaAt(15, 25)) // Red intact
        assertEquals(255, engine.currentAlphaAt(55, 25)) // Blue intact

        // 2. Undo restores outer white back to 255, Redo removes it again
        assertTrue(engine.undo())
        assertEquals(255, engine.currentAlphaAt(2, 2))
        assertTrue(engine.redo())
        assertEquals(0, engine.currentAlphaAt(2, 2))

        // 3. Global mode removes ALL white including isolated island inside red
        val globalWhiteParams = contiguousParams.copy(contiguousMode = false, globalColorMode = true)
        assertTrue(engine.commitColorRemoval(globalWhiteParams))
        assertEquals(0, engine.currentAlphaAt(22, 37))

        // 4. Multi-color iterative removal: remove Blue & Black too, with Red & Green preserved
        val blueSample = engine.sampleColorAt(55, 25)
        assertTrue(
            engine.commitColorRemoval(
                BgRemoverParams(
                    sampledX = 55,
                    sampledY = 25,
                    targetColor = blueSample,
                    hasSelectedColor = true,
                    tolerance = 18f,
                    threshold = 90f,
                    feather = 0f,
                    edgeSmooth = 0f,
                    opacity = 100f,
                    contiguousMode = true,
                    globalColorMode = false
                )
            )
        )
        assertEquals(0, engine.currentAlphaAt(55, 25))
        assertEquals(255, engine.currentAlphaAt(55, 55)) // Green still intact

        // Opacity = 50% on Black reduces alpha halfway (~128)
        val blackSample = engine.sampleColorAt(10, 76)
        assertTrue(
            engine.commitColorRemoval(
                BgRemoverParams(
                    sampledX = 10,
                    sampledY = 76,
                    targetColor = blackSample,
                    hasSelectedColor = true,
                    tolerance = 15f,
                    threshold = 100f,
                    feather = 0f,
                    edgeSmooth = 0f,
                    opacity = 50f,
                    contiguousMode = true,
                    globalColorMode = false
                )
            )
        )
        val halfAlpha = engine.currentAlphaAt(10, 76)
        assertTrue("Expected partial alpha near 128, got $halfAlpha", halfAlpha in 120..136)

        // 5. Restore brush brings pixels back to opaque
        engine.beginRestoreStroke()
        engine.paintRestoreDab(50f, 20f, 60f, 30f, RestoreBrushParams(sizePx = 20f, hardness = 95f, feather = 5f))
        assertTrue(engine.endRestoreStroke())
        assertTrue("Restore stroke should raise Blue pixel alpha", engine.currentAlphaAt(55, 25) > 200)

        // 6. Reset restores everything to original
        assertTrue(engine.resetAll())
        assertEquals(255, engine.currentAlphaAt(2, 2))
        assertEquals(255, engine.currentAlphaAt(55, 25))
    }

    @Test
    fun customBgRemoverActivity_andEditorLayerIsolationAndTransparentExport() {
        val vm = newBlankVm(400, 400)
        val imgFile1 = createTempPngFile("bgrem_1.png", 120, 120) { c ->
            c.drawColor(Color.WHITE)
            val p = Paint().apply { color = Color.RED }
            c.drawRect(30f, 30f, 90f, 90f, p)
        }
        val imgFile2 = createTempPngFile("bgrem_2.png", 80, 80) { c ->
            c.drawColor(Color.CYAN)
        }

        val layer1Id = addImageAndWait(vm, imgFile1)
        vm.moveOverlayLayer(layer1Id, 0.3f, 0.4f)
        vm.finishOverlayDrag()

        val layer2Id = addImageAndWait(vm, imgFile2)
        val layer2OrigPath = vm.uiState.value.committedSnapshot.findImageOverlay(layer2Id)!!.cachedImagePath

        // Launch CustomBgRemoverActivity for layer1 and verify UI initializes cleanly
        val intent = CustomBgRemoverActivity.createIntent(context, layer1Id, imgFile1.absolutePath)
        val controller = Robolectric.buildActivity(CustomBgRemoverActivity::class.java, intent).setup()
        drainMainLooper()
        val act = controller.get()
        assertNotNull(act.findViewById(R.id.bgRemoverCanvas))
        assertNotNull(act.findViewById(R.id.btnRemoveSelectedColor))
        assertNotNull(act.findViewById(R.id.btnModeRestore))
        assertNotNull(act.findViewById(R.id.btnModeContiguous))
        assertNotNull(act.findViewById(R.id.btnModeGlobalColor))
        controller.pause().stop().destroy()

        // Run BgRemoverEngine to write transparent PNG result and commit strictly to layer1
        val srcBmp = android.graphics.BitmapFactory.decodeFile(imgFile1.absolutePath)!!
        val eng = BgRemoverEngine(srcBmp)
        srcBmp.recycle()
        eng.commitColorRemoval(
            BgRemoverParams(
                sampledX = 2,
                sampledY = 2,
                targetColor = Color.WHITE,
                hasSelectedColor = true,
                tolerance = 25f,
                threshold = 90f,
                feather = 0f,
                edgeSmooth = 0f,
                opacity = 100f,
                contiguousMode = true,
                globalColorMode = false
            )
        )
        val outBmp = eng.buildOutputBitmap()
        val outFile = File(context.cacheDir, "test_update6/bgrem_out_1.png")
        FileOutputStream(outFile).use { outBmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        outBmp.recycle()

        assertTrue(vm.applyCustomBgRemoverResult(layer1Id, outFile.absolutePath))
        drainMainLooper()

        val updatedLayer1 = vm.uiState.value.committedSnapshot.findImageOverlay(layer1Id)!!
        val untouchedLayer2 = vm.uiState.value.committedSnapshot.findImageOverlay(layer2Id)!!
        assertEquals(outFile.absolutePath, updatedLayer1.cachedImagePath)
        assertEquals(0.3f, updatedLayer1.x, 0.01f)
        assertEquals(0.4f, updatedLayer1.y, 0.01f)
        assertEquals(layer2OrigPath, untouchedLayer2.cachedImagePath)

        // Transparent PNG export preserves alpha = 0 on background and removed white corners
        val pngFrame = ExportRenderer.renderFromSourceBitmap(
            context = context,
            sourceBitmap = vm.uiState.value.originalPreviewBitmap!!,
            snapshot = vm.uiState.value.committedSnapshot,
            settings = ExportSettings(format = ExportFormat.PNG, customWidth = 400, customHeight = 400, preserveTransparency = true),
            fullCanvasW = 400,
            fullCanvasH = 400,
            isPreviewOnly = false
        )
        assertEquals("Corner of transparent canvas must have alpha = 0", 0, Color.alpha(pngFrame.bitmap.getPixel(5, 5)))
        pngFrame.bitmap.recycle()

        // JPG export applies solid fallback color (opaque)
        val jpgFrame = ExportRenderer.renderFromSourceBitmap(
            context = context,
            sourceBitmap = vm.uiState.value.originalPreviewBitmap!!,
            snapshot = vm.uiState.value.committedSnapshot,
            settings = ExportSettings(
                format = ExportFormat.JPG,
                customWidth = 400,
                customHeight = 400,
                preserveTransparency = false,
                solidBackgroundFallbackColor = Color.MAGENTA
            ),
            fullCanvasW = 400,
            fullCanvasH = 400,
            isPreviewOnly = false
        )
        assertEquals(Color.MAGENTA, jpgFrame.bitmap.getPixel(5, 5))
        jpgFrame.bitmap.recycle()

        // Main editor Undo/Redo cleanly reverts & re-applies Custom BG Remover change
        vm.undo()
        drainMainLooper()
        assertNotEquals(
            outFile.absolutePath,
            vm.uiState.value.committedSnapshot.findImageOverlay(layer1Id)!!.cachedImagePath
        )
        vm.redo()
        drainMainLooper()
        assertEquals(
            outFile.absolutePath,
            vm.uiState.value.committedSnapshot.findImageOverlay(layer1Id)!!.cachedImagePath
        )
    }

    @Test
    fun removeBgRename_concurrentPreviewAndRapidTouch_doNotCrash() {
        assertEquals("Remove BG", context.getString(R.string.ed_tool_custom_bg_remover))
        assertEquals("Remove BG", context.getString(R.string.bg_rem_title))

        val bmp = Bitmap.createBitmap(180, 180, Bitmap.Config.ARGB_8888)
        Canvas(bmp).apply {
            drawColor(Color.WHITE)
            drawCircle(90f, 90f, 42f, Paint().apply { color = Color.BLUE })
        }
        val engine = BgRemoverEngine(bmp)
        bmp.recycle()

        // Stress computePreviewAlpha concurrently from multiple worker threads (zero ArrayIndexOutOfBounds / NPE)
        val errors = mutableListOf<Throwable>()
        val workers = (0 until 6).map { idx ->
            thread {
                try {
                    repeat(15) { step ->
                        val p = BgRemoverParams(
                            sampledX = (idx * 25 + step) % 180,
                            sampledY = (idx * 20 + step) % 180,
                            targetColor = if (step % 2 == 0) Color.WHITE else Color.BLUE,
                            hasSelectedColor = true,
                            tolerance = 30f + step,
                            feather = 8f,
                            edgeSmooth = 6f,
                            contiguousMode = step % 3 != 0,
                            globalColorMode = step % 3 == 0
                        )
                        val alpha = engine.computePreviewAlpha(p)
                        assertEquals(180 * 180, alpha.size)
                    }
                } catch (t: Throwable) {
                    synchronized(errors) { errors.add(t) }
                }
            }
        }
        workers.forEach { it.join() }
        assertTrue("Expected no concurrent BG remover exceptions, got: $errors", errors.isEmpty())

        // Also dispatch rapid touch drags on CustomBgRemoverActivity canvas
        val imgFile = createTempPngFile("rapid_touch_bg.png", 160, 160) { c ->
            c.drawColor(Color.WHITE)
            c.drawRect(40f, 40f, 120f, 120f, Paint().apply { color = Color.RED })
        }
        val controller = Robolectric.buildActivity(
            CustomBgRemoverActivity::class.java,
            CustomBgRemoverActivity.createIntent(context, "layer_rapid", imgFile.absolutePath)
        ).setup()
        drainMainLooper()
        val act = controller.get()
        val canvasView = act.findViewById<BgRemoverCanvasView>(R.id.bgRemoverCanvas)
        canvasView.measure(
            android.view.View.MeasureSpec.makeMeasureSpec(400, android.view.View.MeasureSpec.EXACTLY),
            android.view.View.MeasureSpec.makeMeasureSpec(400, android.view.View.MeasureSpec.EXACTLY)
        )
        canvasView.layout(0, 0, 400, 400)
        drainMainLooper()

        val down = MotionEvent.obtain(0L, 10L, MotionEvent.ACTION_DOWN, 50f, 50f, 0)
        canvasView.dispatchTouchEvent(down)
        down.recycle()
        for (i in 1..8) {
            val move = MotionEvent.obtain(0L, 10L + i * 8L, MotionEvent.ACTION_MOVE, 50f + i * 25f, 50f + i * 20f, 0)
            canvasView.dispatchTouchEvent(move)
            move.recycle()
        }
        val up = MotionEvent.obtain(0L, 90L, MotionEvent.ACTION_UP, 250f, 210f, 0)
        canvasView.dispatchTouchEvent(up)
        up.recycle()
        drainMainLooper()

        act.findViewById<android.view.View>(R.id.btnRemoveSelectedColor).performClick()
        drainMainLooper()
        controller.pause().stop().destroy()
    }

    @Test
    fun imageGrouping_preservesRelativeLayoutOnEdges_supportsFullResizeRangeAndOrientedSelection() {
        val vm = newBlankVm(600, 600)
        val file1 = createTempPngFile("grp_img1.png", 200, 200) { c -> c.drawColor(Color.RED) }
        val file2 = createTempPngFile("grp_img2.png", 200, 200) { c -> c.drawColor(Color.BLUE) }

        val id1 = addImageAndWait(vm, file1)
        vm.moveOverlayLayer(id1, 0.30f, 0.45f)
        vm.resizeOverlayLayer(id1, 0.55f, 0.55f)
        vm.finishOverlayDrag()

        val id2 = addImageAndWait(vm, file2)
        vm.moveOverlayLayer(id2, 0.65f, 0.55f)
        vm.resizeOverlayLayer(id2, 0.55f, 0.55f)
        vm.finishOverlayDrag()

        val dxBefore = vm.uiState.value.committedSnapshot.findImageOverlay(id2)!!.x -
            vm.uiState.value.committedSnapshot.findImageOverlay(id1)!!.x
        val dyBefore = vm.uiState.value.committedSnapshot.findImageOverlay(id2)!!.y -
            vm.uiState.value.committedSnapshot.findImageOverlay(id1)!!.y

        vm.toggleLayerMultiSelect(id1)
        vm.toggleLayerMultiSelect(id2)
        vm.groupSelectedLayers("Photo Duo")
        val groupId = vm.uiState.value.committedSnapshot.groups.single().id

        // Drag group toward the far right edge -> relative offset between grouped images MUST stay preserved
        vm.moveOverlayLayer(groupId, 0.99f, 0.50f)
        vm.finishOverlayDrag()
        val afterMoveSnap = vm.uiState.value.committedSnapshot
        val dxAfterMove = afterMoveSnap.findImageOverlay(id2)!!.x - afterMoveSnap.findImageOverlay(id1)!!.x
        val dyAfterMove = afterMoveSnap.findImageOverlay(id2)!!.y - afterMoveSnap.findImageOverlay(id1)!!.y
        assertEquals(dxBefore, dxAfterMove, 0.005f)
        assertEquals(dyBefore, dyAfterMove, 0.005f)

        // Move back to center and resize group > 1.5x -> must NOT snap back to 1.35x/1.40x cap
        vm.moveOverlayLayer(groupId, 0.50f, 0.50f)
        vm.finishOverlayDrag()
        val wBeforeScale = vm.uiState.value.committedSnapshot.findImageOverlay(id1)!!.widthRatio
        vm.resizeOverlayLayer(groupId, 1.65f, 1.65f)
        vm.finishOverlayDrag()
        val wAfterScale = vm.uiState.value.committedSnapshot.findImageOverlay(id1)!!.widthRatio
        assertTrue(
            "Group resize 1.65x should scale significantly (>1.45x), was ${wAfterScale / wBeforeScale}",
            (wAfterScale / wBeforeScale) > 1.48f
        )

        // Rotating group preserves relative geometry and computes an oriented selection hitBox
        vm.rotateOverlayLayer(groupId, 35f)
        vm.finishOverlayDrag()
        val rotSnap = vm.uiState.value.committedSnapshot
        assertEquals(35f, rotSnap.findGroup(groupId)!!.rotationDegrees, 0.01f)
        val orientedHit = ImageOverlayRenderer.computeGroupOrientedHitBox(
            snapshot = rotSnap,
            groupId = groupId,
            hitBoxes = listOf(
                OverlayHitBox(id1, RectF(100f, 100f, 220f, 220f), rotationDegrees = 35f),
                OverlayHitBox(id2, RectF(260f, 160f, 380f, 280f), rotationDegrees = 35f)
            )
        )
        assertNotNull(orientedHit)
        assertEquals(35f, orientedHit!!.rotationDegrees, 0.01f)

        // Selecting a group and tapping Crop resolves the top image child inside that group automatically
        vm.selectOverlayLayer(groupId)
        vm.selectTool(EditorToolType.CROP)
        drainMainLooper()
        val cropTarget = vm.uiState.value.selectedOverlayLayerId
        assertTrue(cropTarget == id1 || cropTarget == id2)
        assertNotNull(vm.uiState.value.cropPreviewBitmap)
        vm.closeActiveToolPanel(commit = false)

        // CropOverlayView with emitChange = false must not invoke onCropChanged
        val cropView = CropOverlayView(context)
        cropView.setImageBounds(RectF(0f, 0f, 400f, 400f), NormalizedRect(0.05f, 0.05f, 0.95f, 0.95f))
        var emitted = false
        cropView.onCropChanged = { emitted = true }
        cropView.setAspectRatio(16f / 9f, emitChange = false)
        assertFalse(emitted)

        // Ungroup restores independent layers with preserved size/rotation
        vm.ungroupLayer(groupId)
        assertTrue(vm.uiState.value.committedSnapshot.groups.isEmpty())
        assertTrue(abs(vm.uiState.value.committedSnapshot.findImageOverlay(id1)!!.rotationDegrees - 35f) < 1f)
    }
}
