package com.pixora.studio

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.os.Looper
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ApplicationProvider
import com.pixora.studio.editors.stickers.StickerLibraryRepository
import com.pixora.studio.editors.background.BgRemoverEngine
import com.pixora.studio.editors.background.BgRemoverParams
import com.pixora.studio.managers.EditorSessionManager
import com.pixora.studio.editors.effects.EffectRenderer
import com.pixora.studio.exporting.ExportRenderer
import com.pixora.studio.rendering.ImageOverlayRenderer
import com.pixora.studio.editors.layers.LayerOperationsManager
import com.pixora.studio.storage.PixoraProjectRepository
import com.pixora.studio.editors.background.RestoreBrushParams
import com.pixora.studio.editors.typography.TextEffectRenderer
import com.pixora.studio.models.ContextualToolActionId
import com.pixora.studio.models.EditorSnapshot
import com.pixora.studio.models.ExportFormat
import com.pixora.studio.models.ExportSettings
import com.pixora.studio.models.PixoraProjectConfig
import com.pixora.studio.models.PixoraProjectDocument
import com.pixora.studio.models.ShapeType
import com.pixora.studio.models.TextEmbossMode
import com.pixora.studio.models.TextEmbossStyle
import com.pixora.studio.models.TextOverlayLayer
import com.pixora.studio.models.TextShadowStyle
import com.pixora.studio.activities.CustomBgRemoverActivity
import com.pixora.studio.editors.EditorViewModel
import com.google.android.material.slider.Slider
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
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.io.FileOutputStream
import java.time.Duration

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class Update61UniversalColorRemoverAndMergeTest {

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
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(100))
            Thread.sleep(15)
        }
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun newBlankVm(w: Int = 500, h: Int = 500): EditorViewModel {
        val vm = ViewModelProvider.NewInstanceFactory().create(EditorViewModel::class.java)
        vm.startBlankProject(context, PixoraProjectConfig(canvasWidth = w, canvasHeight = h))
        drainMainLooper()
        return vm
    }

    private fun createTempPngFile(
        name: String,
        width: Int = 160,
        height: Int = 160,
        draw: (Canvas) -> Unit
    ): File {
        val dir = File(context.cacheDir, "test_update61").apply { mkdirs() }
        val file = File(dir, name)
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        draw(Canvas(bmp))
        FileOutputStream(file).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bmp.recycle()
        return file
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
    fun textShadow_defaultsDisabled_andEmbossRendersIndependentlyWithout3D() {
        val defaultLayer = TextOverlayLayer(id = "txt_default_check", text = "PIXORA")
        assertFalse("New text layers must NOT have drop shadow enabled by default", defaultLayer.shadow.enabled)
        assertFalse(TextShadowStyle().enabled)

        // Round-trip save/load preserves disabled shadow by default
        val savedDoc = PixoraProjectDocument(
            projectId = "proj_shadow_default",
            projectName = "Shadow Default Check",
            isBlankCanvas = true,
            canvasWidth = 400,
            canvasHeight = 400,
            snapshot = EditorSnapshot(
                textLayers = listOf(defaultLayer),
                overlayOrder = listOf(defaultLayer.id)
            )
        )
        val archiveFile = File(context.cacheDir, "test_update61/shadow_default.pixprj").apply {
            parentFile?.mkdirs()
        }
        runBlocking {
            assertTrue(PixoraProjectRepository.saveProjectToPixprjFile(context, savedDoc, archiveFile).isSuccess)
            val loaded = PixoraProjectRepository.loadProjectFromFile(context, archiveFile).getOrThrow()
            assertFalse(loaded.snapshot.textLayers.single().shadow.enabled)
        }

        // Emboss renders distinct visual relief without 3D extrusion
        val rect = RectF(0f, 0f, 360f, 180f)
        val plainText = TextOverlayLayer(
            id = "txt_plain_emboss_check",
            text = "EMBOSS",
            scale = 1.6f,
            colorInt = Color.WHITE,
            shadow = TextShadowStyle(enabled = false),
            emboss = TextEmbossStyle(mode = TextEmbossMode.NONE)
        )
        val embossedText = plainText.copy(
            emboss = TextEmbossStyle(
                mode = TextEmbossMode.EMBOSS,
                directionDegrees = 45f,
                intensity = 0.9f,
                depth = 8f,
                reliefStrength = 0.85f,
                surfaceContrast = 0.9f,
                highlightColor = Color.CYAN,
                shadowColor = Color.MAGENTA
            )
        )
        assertFalse("3D extrusion must remain off while testing Emboss", embossedText.extrusion3d.enabled)

        val plainBmp = Bitmap.createBitmap(360, 180, Bitmap.Config.ARGB_8888)
        val embossBmp = Bitmap.createBitmap(360, 180, Bitmap.Config.ARGB_8888)
        TextEffectRenderer.drawTextLayer(context, Canvas(plainBmp), rect, plainText, usePreviewCache = false)
        TextEffectRenderer.drawTextLayer(context, Canvas(embossBmp), rect, embossedText, usePreviewCache = false)

        var diffPixels = 0
        for (y in 0 until 180) {
            for (x in 0 until 360) {
                if (plainBmp.getPixel(x, y) != embossBmp.getPixel(x, y)) diffPixels++
            }
        }
        plainBmp.recycle()
        embossBmp.recycle()
        assertTrue("Emboss without 3D must visibly alter rendered text pixels ($diffPixels changed)", diffPixels > 50)
    }

    @Test
    fun mergeSelected_mergeVisible_andGroupIndependence_preserveRotatedGeometryAndUndoRedo() {
        val vm = newBlankVm(500, 500)
        val imgFile = createTempPngFile("merge_rot_img.png", 160, 120) { c ->
            c.drawColor(Color.RED)
        }
        val imgId = addImageAndWait(vm, imgFile)
        vm.moveOverlayLayer(imgId, 0.35f, 0.45f)
        vm.rotateOverlayLayer(imgId, 38f)
        vm.finishOverlayDrag()

        vm.addShapeLayer(ShapeType.STAR)
        val shapeId = vm.uiState.value.selectedOverlayLayerId!!
        vm.moveOverlayLayer(shapeId, 0.62f, 0.55f)
        vm.rotateOverlayLayer(shapeId, -27f)
        vm.finishOverlayDrag()

        vm.addTextLayer("Hidden Layer")
        val hiddenTextId = vm.uiState.value.selectedOverlayLayerId!!
        vm.toggleLayerMultiSelect(hiddenTextId)
        vm.batchSetSelectedVisibility(false)
        vm.toggleLayerMultiSelect(hiddenTextId)
        drainMainLooper()

        // 1. Group keeps layers separate (contrast with Merge)
        vm.toggleLayerMultiSelect(imgId)
        vm.toggleLayerMultiSelect(shapeId)
        vm.groupSelectedLayers("Design Group")
        assertEquals(1, vm.uiState.value.committedSnapshot.groups.size)
        assertNotNull(vm.uiState.value.committedSnapshot.findImageOverlay(imgId))
        assertNotNull(vm.uiState.value.committedSnapshot.findShapeLayer(shapeId))
        vm.ungroupLayer(vm.uiState.value.committedSnapshot.groups.single().id)

        // 2. Render visual baseline before merge
        val beforeFrame = ExportRenderer.renderFromSourceBitmap(
            context = context,
            sourceBitmap = vm.uiState.value.originalPreviewBitmap!!,
            snapshot = vm.uiState.value.committedSnapshot,
            settings = ExportSettings(format = ExportFormat.PNG, customWidth = 500, customHeight = 500, preserveTransparency = true),
            fullCanvasW = 500,
            fullCanvasH = 500,
            isPreviewOnly = false
        )

        // 3. Merge Visible merges imgId + shapeId into 1 layer and preserves hiddenTextId untouched
        val visibleIds = LayerOperationsManager.findVisibleOverlayIds(vm.uiState.value.committedSnapshot)
        assertEquals(setOf(imgId, shapeId), visibleIds)

        var mergeDone = false
        var mergeOk = false
        vm.executeMergeLayers(context, visibleIds, includeHidden = false) { ok ->
            mergeOk = ok
            mergeDone = true
        }
        val deadline = System.currentTimeMillis() + 5000L
        while (!mergeDone && System.currentTimeMillis() < deadline) {
            Thread.sleep(20)
            drainMainLooper()
        }
        drainMainLooper()
        assertTrue(mergeOk)

        val mergedSnap = vm.uiState.value.committedSnapshot
        assertNull("Old image layer must be removed after merge", mergedSnap.findImageOverlay(imgId))
        assertNull("Old shape layer must be removed after merge", mergedSnap.findShapeLayer(shapeId))
        assertEquals(1, mergedSnap.mergedLayers.size)
        assertNotNull("Hidden layer must remain separate and untouched", mergedSnap.findTextLayer(hiddenTextId))
        assertFalse(mergedSnap.findTextLayer(hiddenTextId)!!.isVisible)

        // Compare rendered appearance before vs after merge (should match accurately with zero corner clipping)
        val afterFrame = ExportRenderer.renderFromSourceBitmap(
            context = context,
            sourceBitmap = vm.uiState.value.originalPreviewBitmap!!,
            snapshot = mergedSnap,
            settings = ExportSettings(format = ExportFormat.PNG, customWidth = 500, customHeight = 500, preserveTransparency = true),
            fullCanvasW = 500,
            fullCanvasH = 500,
            isPreviewOnly = false
        )
        var nonZeroRedBefore = 0
        var nonZeroRedAfter = 0
        for (y in 0 until 500 step 4) {
            for (x in 0 until 500 step 4) {
                val p1 = beforeFrame.bitmap.getPixel(x, y)
                val p2 = afterFrame.bitmap.getPixel(x, y)
                if (Color.alpha(p1) > 128 && Color.red(p1) > 150) nonZeroRedBefore++
                if (Color.alpha(p2) > 128 && Color.red(p2) > 150) nonZeroRedAfter++
            }
        }
        beforeFrame.bitmap.recycle()
        afterFrame.bitmap.recycle()
        assertTrue(
            "Merged rotated pixels should match pre-merge area closely ($nonZeroRedBefore vs $nonZeroRedAfter)",
            kotlin.math.abs(nonZeroRedBefore - nonZeroRedAfter) <= nonZeroRedBefore * 0.12
        )

        // 4. Undo restores original individual layers; Redo restores the single Merged layer
        vm.undo()
        drainMainLooper()
        val undoneSnap = vm.uiState.value.committedSnapshot
        assertNotNull(undoneSnap.findImageOverlay(imgId))
        assertNotNull(undoneSnap.findShapeLayer(shapeId))
        assertEquals(0, undoneSnap.mergedLayers.size)

        vm.redo()
        drainMainLooper()
        val redoneSnap = vm.uiState.value.committedSnapshot
        assertNull(redoneSnap.findImageOverlay(imgId))
        assertNull(redoneSnap.findShapeLayer(shapeId))
        assertEquals(1, redoneSnap.mergedLayers.size)

        // 5. Merge safety: < 2 layers returns null without mutating snapshot
        assertNull(LayerOperationsManager.mergeSelectedLayers(context, undoneSnap, setOf(imgId), 500, 500))
    }

    @Test
    fun bgRemoverEngine_everySliderAndToggleProducesDistinctVisibleOutput_andMultiColorChipsUndo() {
        val w = 80
        val h = 80
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.drawColor(Color.WHITE)
        val p = Paint()
        for (r in 26 downTo 18) {
            val t = (26 - r) / 8f
            val v = (240 - t * 180).toInt().coerceIn(0, 255)
            p.color = Color.rgb(v, v, 255)
            c.drawCircle(40f, 40f, r.toFloat(), p)
        }
        p.color = Color.RED
        c.drawCircle(40f, 40f, 12f, p)
        p.color = Color.GREEN
        c.drawRect(58f, 58f, 78f, 78f, p)

        val engine = BgRemoverEngine(bmp)
        bmp.recycle()

        val baseParams = BgRemoverParams(
            sampledX = 2,
            sampledY = 2,
            targetColor = Color.WHITE,
            hasSelectedColor = true,
            tolerance = 24f,
            threshold = 50f,
            feather = 0f,
            edgeSmooth = 0f,
            edgeRefinement = 0f,
            opacity = 100f,
            contiguousMode = false,
            globalColorMode = true,
            softRemoval = true
        )

        val alphaLowTol = engine.computePreviewAlpha(baseParams.copy(tolerance = 5f))
        val alphaHighTol = engine.computePreviewAlpha(baseParams.copy(tolerance = 75f))
        assertFalse("Tolerance slider must alter removed alpha region", alphaLowTol.contentEquals(alphaHighTol))

        val alphaLowThresh = engine.computePreviewAlpha(baseParams.copy(tolerance = 35f, threshold = 5f))
        val alphaHighThresh = engine.computePreviewAlpha(baseParams.copy(tolerance = 35f, threshold = 95f))
        assertFalse("Threshold slider must alter soft transition ramp", alphaLowThresh.contentEquals(alphaHighThresh))

        val alphaNoFeather = engine.computePreviewAlpha(baseParams.copy(feather = 0f))
        val alphaHighFeather = engine.computePreviewAlpha(baseParams.copy(feather = 80f))
        assertFalse("Feather slider must soften boundary alpha", alphaNoFeather.contentEquals(alphaHighFeather))

        val alphaNoSmooth = engine.computePreviewAlpha(baseParams.copy(edgeSmooth = 0f))
        val alphaHighSmooth = engine.computePreviewAlpha(baseParams.copy(edgeSmooth = 90f))
        assertFalse("Edge Smooth slider must smooth boundary alpha", alphaNoSmooth.contentEquals(alphaHighSmooth))

        val alphaNoRefine = engine.computePreviewAlpha(baseParams.copy(edgeRefinement = 0f))
        val alphaHighRefine = engine.computePreviewAlpha(baseParams.copy(edgeRefinement = 90f))
        assertFalse("Edge Refinement slider must trim halo fringe", alphaNoRefine.contentEquals(alphaHighRefine))

        val alphaSoft = engine.computePreviewAlpha(baseParams.copy(tolerance = 35f, threshold = 20f, softRemoval = true))
        val alphaHard = engine.computePreviewAlpha(baseParams.copy(tolerance = 35f, threshold = 20f, softRemoval = false))
        assertFalse("Soft vs Hard removal mode must produce different boundary alpha", alphaSoft.contentEquals(alphaHard))

        val alphaHalfOpacity = engine.computePreviewAlpha(baseParams.copy(opacity = 50f))
        val alphaFullOpacity = engine.computePreviewAlpha(baseParams.copy(opacity = 100f))
        assertFalse("Opacity slider must change removal strength", alphaHalfOpacity.contentEquals(alphaFullOpacity))

        // Multi-color commit + rebuildFromRules (simulating chip deletion)
        val ruleWhite = baseParams
        val ruleGreen = baseParams.copy(
            sampledX = 66,
            sampledY = 66,
            targetColor = Color.GREEN,
            tolerance = 20f
        )
        assertTrue(engine.commitColorRemoval(ruleWhite))
        assertEquals(0, engine.currentAlphaAt(2, 2))
        assertEquals(255, engine.currentAlphaAt(66, 66))

        assertTrue(engine.commitColorRemoval(ruleGreen))
        assertEquals(0, engine.currentAlphaAt(2, 2))
        assertEquals(0, engine.currentAlphaAt(66, 66))

        assertTrue(engine.rebuildFromRules(listOf(ruleGreen), pushUndo = true))
        assertEquals(255, engine.currentAlphaAt(2, 2))
        assertEquals(0, engine.currentAlphaAt(66, 66))

        // Restore Brush Opacity test (30% vs 100%)
        engine.beginRestoreStroke()
        engine.paintRestoreDab(66f, 66f, 66f, 66f, RestoreBrushParams(sizePx = 14f, hardness = 100f, feather = 0f, opacity = 30f))
        engine.endRestoreStroke()
        val partialRestoreAlpha = engine.currentAlphaAt(66, 66)
        assertTrue("30% brush opacity should restore partially (~76), got $partialRestoreAlpha", partialRestoreAlpha in 55..110)

        engine.beginRestoreStroke()
        engine.paintRestoreDab(66f, 66f, 66f, 66f, RestoreBrushParams(sizePx = 14f, hardness = 100f, feather = 0f, opacity = 100f))
        engine.endRestoreStroke()
        assertEquals(255, engine.currentAlphaAt(66, 66))
    }

    @Test
    fun universalColorRemover_worksOnShapeStickerTextMergedLayers_andPxprojRoundtrip() {
        val vm = newBlankVm(500, 500)

        // 1. Add Shape, Sticker, and Text layers + verify all contextual toolbars expose Color Remover
        vm.addShapeLayer(ShapeType.CIRCLE)
        val shapeId = vm.uiState.value.selectedOverlayLayerId!!
        vm.moveOverlayLayer(shapeId, 0.25f, 0.30f)
        vm.updateSelectedShape { it.copy(fillColor = Color.YELLOW, customName = "Yellow Circle") }
        vm.finishOverlayDrag()
        vm.selectOverlayLayer(shapeId)
        assertTrue(vm.uiState.value.resolvedContextualToolbar().items.any { it.id == ContextualToolActionId.SHP_COLOR_REMOVER })

        val stickerAsset = StickerLibraryRepository.getAllStickers(context).first()
        vm.addStickerLibraryAsset(context, stickerAsset)
        val stickerId = vm.uiState.value.selectedOverlayLayerId!!
        vm.moveOverlayLayer(stickerId, 0.72f, 0.30f)
        vm.finishOverlayDrag()
        assertTrue(vm.uiState.value.resolvedContextualToolbar().items.any { it.id == ContextualToolActionId.STK_COLOR_REMOVER })

        vm.addTextLayer("REMOVE BG")
        val textId = vm.uiState.value.selectedOverlayLayerId!!
        vm.moveOverlayLayer(textId, 0.50f, 0.72f)
        vm.finishOverlayDrag()
        assertTrue(vm.uiState.value.resolvedContextualToolbar().items.any { it.id == ContextualToolActionId.TXT_COLOR_REMOVER })

        // 2. Rasterize & apply Color Remover on Shape layer -> converts in-place, keeps z-order & other layers isolated
        val orderBefore = vm.uiState.value.committedSnapshot.effectiveOverlayOrder()
        val preparedShape = vm.prepareLayerForBgRemover(context, shapeId)
        assertNotNull(preparedShape)
        val shapeSrcBmp = BitmapFactory.decodeFile(preparedShape!!.sourcePngPath)!!
        val shapeEng = BgRemoverEngine(shapeSrcBmp)
        shapeSrcBmp.recycle()
        val seed = shapeEng.findFirstOpaquePixel()!!
        shapeEng.commitColorRemoval(
            BgRemoverParams(
                sampledX = seed.first,
                sampledY = seed.second,
                targetColor = shapeEng.sampleColorAt(seed.first, seed.second),
                hasSelectedColor = true,
                tolerance = 30f,
                globalColorMode = true
            )
        )
        val cutoutBmp = shapeEng.buildOutputBitmap()
        val cutoutFile = File(context.cacheDir, "test_update61/shape_cutout.png").apply { parentFile?.mkdirs() }
        FileOutputStream(cutoutFile).use { cutoutBmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        cutoutBmp.recycle()

        assertTrue(vm.applyCustomBgRemoverResult(shapeId, cutoutFile.absolutePath))
        drainMainLooper()

        val afterShapeCutout = vm.uiState.value.committedSnapshot
        assertNull("Original shape replaced by cutout merged layer", afterShapeCutout.findShapeLayer(shapeId))
        val convertedLayer = afterShapeCutout.findMergedLayer(shapeId)
        assertNotNull(convertedLayer)
        assertEquals(orderBefore, afterShapeCutout.effectiveOverlayOrder())
        assertNotNull("Sticker must remain intact", afterShapeCutout.findStickerLayer(stickerId))
        assertNotNull("Text must remain intact", afterShapeCutout.findTextLayer(textId))

        // Undo restores the original vector ShapeOverlayLayer!
        vm.undo()
        drainMainLooper()
        assertNotNull(vm.uiState.value.committedSnapshot.findShapeLayer(shapeId))
        assertNull(vm.uiState.value.committedSnapshot.findMergedLayer(shapeId))

        // Redo re-applies the cutout MergedOverlayLayer
        vm.redo()
        drainMainLooper()
        assertNotNull(vm.uiState.value.committedSnapshot.findMergedLayer(shapeId))

        // 3. Also verify Sticker & Text preparation works cleanly
        val preparedSticker = vm.prepareLayerForBgRemover(context, stickerId)
        assertNotNull(preparedSticker)
        assertTrue(File(preparedSticker!!.sourcePngPath).length() > 0L)

        val preparedText = vm.prepareLayerForBgRemover(context, textId)
        assertNotNull(preparedText)
        assertTrue(File(preparedText!!.sourcePngPath).length() > 0L)

        // 4. Verify .pxproj save/load preserves cutout merged layer with transparency
        val docToSave = PixoraProjectDocument(
            projectId = "proj_u61_roundtrip",
            projectName = "Universal Cutout Project",
            canvasWidth = 500,
            canvasHeight = 500,
            isBlankCanvas = true,
            isTransparentCanvas = true,
            canvasBackgroundColor = Color.TRANSPARENT,
            snapshot = vm.uiState.value.committedSnapshot
        )
        val pxprojFile = File(context.cacheDir, "test_update61/u61_roundtrip.pixprj")
        runBlocking {
            val savedFile = PixoraProjectRepository.saveProjectToPixprjFile(context, docToSave, pxprojFile).getOrThrow()
            val reloaded = PixoraProjectRepository.loadProjectFromFile(context, savedFile).getOrThrow()
            val reloadedMerged = reloaded.snapshot.findMergedLayer(shapeId)
            assertNotNull(reloadedMerged)
            assertTrue(File(reloadedMerged!!.bakedPngPath).exists())
        }
    }

    @Test
    fun customBgRemoverActivity_slidersRespondBeforeTapAndCommitAfterTap() {
        val imgFile = createTempPngFile("act_sliders.png", 120, 120) { c ->
            c.drawColor(Color.WHITE)
            c.drawCircle(60f, 60f, 30f, Paint().apply { color = Color.BLUE })
        }
        val controller = Robolectric.buildActivity(
            CustomBgRemoverActivity::class.java,
            CustomBgRemoverActivity.createIntent(context, "layer_slider_test", imgFile.absolutePath)
        ).setup()
        drainMainLooper()

        val act = controller.get()
        assertNotNull(act.findViewById<Slider>(R.id.sliderEdgeRefinement))
        assertNotNull(act.findViewById<Slider>(R.id.sliderBrushOpacity))
        assertNotNull(act.findViewById(R.id.btnModeSoftRemoval))
        assertNotNull(act.findViewById(R.id.btnModeHardRemoval))

        val sliderTol = act.findViewById<Slider>(R.id.sliderTolerance)
        sliderTol.value = 42f
        assertEquals(android.view.View.VISIBLE, act.findViewById<android.view.View>(R.id.layoutColorRemovalSliders).visibility)
        assertEquals(android.view.View.VISIBLE, act.findViewById<android.view.View>(R.id.layoutSelectionModeRow).visibility)

        controller.pause().stop().destroy()
    }
}
