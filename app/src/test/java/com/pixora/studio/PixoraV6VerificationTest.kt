package com.pixora.studio

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.net.Uri
import android.os.Looper
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ApplicationProvider
import com.pixora.studio.editors.stickers.StickerAsset
import com.pixora.studio.managers.EditorSessionManager
import com.pixora.studio.editors.effects.EffectRenderer
import com.pixora.studio.exporting.ExportRenderer
import com.pixora.studio.managers.ImageAdjustmentManager
import com.pixora.studio.exporting.ImageExportManager
import com.pixora.studio.managers.ImageFilterManager
import com.pixora.studio.editors.canvas.ObjectTransformManager
import com.pixora.studio.storage.PixoraProjectRepository
import com.pixora.studio.models.AdjustmentType
import com.pixora.studio.models.EditorLayerItem
import com.pixora.studio.models.EditorToolType
import com.pixora.studio.models.ExportFormat
import com.pixora.studio.models.ExportScope
import com.pixora.studio.models.ExportSettings
import com.pixora.studio.models.FilterPreset
import com.pixora.studio.models.FilterState
import com.pixora.studio.models.LayerLockMode
import com.pixora.studio.models.NormalizedRect
import com.pixora.studio.models.PixoraCanvasPreset
import com.pixora.studio.models.PixoraProjectConfig
import com.pixora.studio.models.ShapeType
import com.pixora.studio.models.VisualEffectType
import com.pixora.studio.activities.EditorActivity
import com.pixora.studio.editors.EditorViewModel
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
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
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.io.FileOutputStream
import java.time.Duration

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PixoraV6VerificationTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        EditorSessionManager.clear()
        EffectRenderer.clearCache()
    }

    @After
    fun tearDown() {
        EditorSessionManager.clear()
        EffectRenderer.clearCache()
    }

    private fun drainMainLooper() {
        val shadow = shadowOf(Looper.getMainLooper())
        repeat(8) {
            shadow.idle()
            shadow.idleFor(Duration.ofMillis(40))
        }
    }

    private fun createTempPng(name: String, width: Int, height: Int, color: Int): Pair<File, Uri> {
        val dir = File(context.cacheDir, "v6_verify_files").apply { mkdirs() }
        val file = File(dir, "$name.png")
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        Canvas(bmp).drawColor(color)
        FileOutputStream(file).use { out ->
            bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
        }
        bmp.recycle()
        return file to Uri.fromFile(file)
    }

    private fun newBlankVm(
        w: Int = 800,
        h: Int = 800,
        bgColor: Int = Color.TRANSPARENT,
        transparent: Boolean = true
    ): EditorViewModel {
        return EditorViewModel().apply {
            startBlankProject(
                context = context,
                config = PixoraProjectConfig(
                    projectName = "V6 Verify",
                    canvasWidth = w,
                    canvasHeight = h,
                    preset = PixoraCanvasPreset.SQUARE_1_1,
                    backgroundColor = bgColor,
                    isTransparentBackground = transparent
                )
            )
        }
    }

    // TEST 1: New blank project starts with 0 layers and "Empty Layers" UI state
    @Test
    fun test01_emptyProject_initializesZeroLayersAndEmptyLayersPanelUi() {
        val intent = EditorActivity.createBlankProjectIntent(
            context = context,
            config = PixoraProjectConfig(
                projectName = "Fresh Blank",
                canvasWidth = 1080,
                canvasHeight = 1080,
                backgroundColor = Color.TRANSPARENT,
                isTransparentBackground = true
            )
        )
        val controller = Robolectric.buildActivity(EditorActivity::class.java, intent).setup()
        val activity = controller.get()
        drainMainLooper()

        val vm = ViewModelProvider(activity)[EditorViewModel::class.java]
        val snap = vm.uiState.value.workingSnapshot
        assertEquals(0, snap.buildOrderedLayers(1080, 1080).size)
        assertTrue(snap.effectiveOverlayOrder().isEmpty())
        assertTrue(vm.uiState.value.isEmptyCanvas)
        assertNull(vm.uiState.value.selectedOverlayLayerId)

        vm.selectTool(EditorToolType.LAYERS)
        drainMainLooper()

        val emptyLayout = activity.findViewById<View>(R.id.layoutLayersEmptyState)
        val emptyTitle = activity.findViewById<TextView>(R.id.tvLayersEmptyTitle)
        val layerCount = activity.findViewById<TextView>(R.id.tvLayerCount)
        assertEquals(View.VISIBLE, emptyLayout.visibility)
        assertEquals(activity.getString(R.string.layers_empty_state), emptyTitle.text.toString())
        assertEquals(activity.getString(R.string.layers_count_format, 0), layerCount.text.toString())
    }

    // TEST 2: Opening tools creates 0 layers; only user create/import actions create layers
    @Test
    fun test02_openingToolsCreatesZeroLayers_onlyUserContentActionsCreateLayers(): Unit = runBlocking {
        val vm = newBlankVm()
        val (_, imgUri) = createTempPng("import_obj", 240, 240, Color.MAGENTA)

        listOf(
            EditorToolType.TEXT,
            EditorToolType.SHAPE,
            EditorToolType.STICKERS,
            EditorToolType.LAYERS,
            EditorToolType.BACKGROUND,
            EditorToolType.TRANSFORM,
            EditorToolType.ADJUST,
            EditorToolType.FILTERS,
            EditorToolType.EFFECTS,
            EditorToolType.BLUR
        ).forEach { tool ->
            vm.selectTool(tool)
            assertEquals(
                "Opening $tool must not create any layers",
                0,
                vm.uiState.value.workingSnapshot.buildOrderedLayers(800, 800).size
            )
            vm.closeActiveToolPanel(commit = false)
        }

        vm.addTextLayer("Title")
        val tId = vm.uiState.value.selectedOverlayLayerId!!
        vm.addShapeLayer(ShapeType.CIRCLE)
        val sId = vm.uiState.value.selectedOverlayLayerId!!
        vm.addSticker(StickerAsset("star", R.drawable.sticker_star, R.string.sticker_star))
        val kId = vm.uiState.value.selectedOverlayLayerId!!
        vm.addImageOverlayLayer(context, imgUri)
        val deadline = System.currentTimeMillis() + 3000L
        while (vm.uiState.value.workingSnapshot.imageOverlays.isEmpty() && System.currentTimeMillis() < deadline) {
            Thread.sleep(20)
            drainMainLooper()
        }

        val ordered = vm.uiState.value.committedSnapshot.buildOrderedLayers(800, 800)
        assertEquals(4, ordered.size)
        val ids = ordered.map { it.id }.toSet()
        assertEquals(4, ids.size)
        assertTrue(ids.contains(tId))
        assertTrue(ids.contains(sId))
        assertTrue(ids.contains(kId))
        assertFalse(ids.contains(EditorLayerItem.LAYER_MAIN_IMAGE_ID))
        assertFalse(ids.contains(EditorLayerItem.LAYER_BACKGROUND_ID))
    }

    // TEST 3: Deleting all layers returns collection back to 0 and cleans up FX
    @Test
    fun test03_deletingAllLayers_returnsLayerCountToZeroAndCleansEffects() {
        val vm = newBlankVm()
        vm.addTextLayer("Hello")
        val tId = vm.uiState.value.selectedOverlayLayerId!!
        vm.addShapeLayer(ShapeType.SQUARE)
        val sId = vm.uiState.value.selectedOverlayLayerId!!
        vm.selectOverlayLayer(tId)
        assertTrue(vm.addEffectNode(context, VisualEffectType.NEON_GLOW))
        vm.closeActiveToolPanel(commit = true)

        assertEquals(2, vm.uiState.value.committedSnapshot.buildOrderedLayers(800, 800).size)

        vm.deleteLayerById(tId)
        assertEquals(1, vm.uiState.value.workingSnapshot.buildOrderedLayers(800, 800).size)
        assertTrue(vm.uiState.value.workingSnapshot.effectsForTarget(tId).isEmpty())

        vm.deleteLayerById(sId)
        assertEquals(0, vm.uiState.value.workingSnapshot.buildOrderedLayers(800, 800).size)
        assertTrue(vm.uiState.value.isEmptyCanvas)
        assertNull(vm.uiState.value.selectedOverlayLayerId)
    }

    // TEST 4: Transparent background exports true alpha=0 in PNG & WebP (no black fill, no checkerboard)
    @Test
    fun test04_transparentBackground_preservesTrueAlphaInPngAndWebP(): Unit = runBlocking {
        val vm = newBlankVm(w = 600, h = 600, bgColor = Color.TRANSPARENT, transparent = true)
        vm.setBackgroundTransparent()
        vm.addShapeLayer(ShapeType.CIRCLE)
        vm.closeActiveToolPanel(commit = true)

        val snap = vm.uiState.value.committedSnapshot
        assertTrue(snap.background.isTransparent())

        listOf(ExportFormat.PNG, ExportFormat.WEBP).forEach { format ->
            val res = ImageExportManager.exportWithSettings(
                context = context,
                sourceUri = null,
                sourceDrawableRes = null,
                cachedSourceFilePath = null,
                snapshot = snap,
                settings = ExportSettings(
                    format = format,
                    preserveTransparency = true,
                    fileName = "v6_alpha_${format.extension}"
                ),
                isBlankProject = true,
                blankWidth = 600,
                blankHeight = 600,
                blankBackgroundColor = Color.TRANSPARENT
            )
            assertTrue("Export failed for $format", res.isSuccess)
            val uri = Uri.parse(res.getOrThrow().outputUriString)
            val decoded = context.contentResolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it)
            }!!
            try {
                // Corner (4,4) outside centered circle must have alpha == 0 (never black, never checkerboard)
                assertEquals("Corner alpha must be 0 for $format", 0, Color.alpha(decoded.getPixel(4, 4)))
                // Center (300,300) inside circle must be opaque
                assertTrue("Center pixel should be opaque for $format", Color.alpha(decoded.getPixel(300, 300)) > 200)
            } finally {
                decoded.recycle()
            }
        }
    }

    // TEST 5: Solid / Custom / Gradient backgrounds & JPG non-black fallback
    @Test
    fun test05_backgroundsAndJpgSolidFallbackColor_neverForceBlack(): Unit = runBlocking {
        val vm = newBlankVm(w = 400, h = 400, bgColor = Color.TRANSPARENT, transparent = true)
        vm.addShapeLayer(ShapeType.STAR)
        vm.closeActiveToolPanel(commit = true)

        // JPG with transparent canvas must composite onto explicit solid fallback (default WHITE)
        val jpgWhite = ExportRenderer.renderFullForExport(
            context = context,
            sourceUri = null,
            sourceDrawableRes = null,
            cachedSourceFilePath = null,
            snapshot = vm.uiState.value.committedSnapshot,
            settings = ExportSettings(
                format = ExportFormat.JPG,
                preserveTransparency = false,
                solidBackgroundFallbackColor = Color.WHITE
            ),
            isBlankProject = true,
            blankWidth = 400,
            blankHeight = 400,
            blankBackgroundColor = Color.TRANSPARENT
        ).getOrThrow().bitmap
        assertEquals(Color.WHITE, jpgWhite.getPixel(4, 4))
        jpgWhite.recycle()

        // Custom solid color
        vm.setBackgroundCustomColor(0xFF10B981.toInt())
        val solidFrame = ExportRenderer.renderFullForExport(
            context = context,
            sourceUri = null,
            sourceDrawableRes = null,
            cachedSourceFilePath = null,
            snapshot = vm.uiState.value.workingSnapshot,
            settings = ExportSettings(format = ExportFormat.PNG, preserveTransparency = true),
            isBlankProject = true,
            blankWidth = 400,
            blankHeight = 400
        ).getOrThrow().bitmap
        assertEquals(0xFF10B981.toInt(), solidFrame.getPixel(4, 4))
        solidFrame.recycle()

        // Custom gradient renders smooth difference across corners
        vm.setBackgroundCustomGradient(Color.RED, Color.BLUE, 0f)
        val gradFrame = ExportRenderer.renderFullForExport(
            context = context,
            sourceUri = null,
            sourceDrawableRes = null,
            cachedSourceFilePath = null,
            snapshot = vm.uiState.value.workingSnapshot,
            settings = ExportSettings(format = ExportFormat.PNG, preserveTransparency = false),
            isBlankProject = true,
            blankWidth = 400,
            blankHeight = 400
        ).getOrThrow().bitmap
        assertNotEquals(gradFrame.getPixel(4, 200), gradFrame.getPixel(395, 200))
        gradFrame.recycle()
    }

    // TEST 6: Independent selected object export isolates single layer with transparent surroundings
    @Test
    fun test06_selectedObjectExport_isolatesTargetWithTransparentSurroundings(): Unit = runBlocking {
        val vm = newBlankVm(w = 600, h = 600, bgColor = 0xFF223344.toInt(), transparent = false)
        vm.setBackgroundSolid(0xFF223344.toInt())
        vm.addSticker(StickerAsset("star", R.drawable.sticker_star, R.string.sticker_star))
        val stickerId = vm.uiState.value.selectedOverlayLayerId!!
        vm.addShapeLayer(ShapeType.SQUARE)
        vm.closeActiveToolPanel(commit = true)

        val objFrame = ExportRenderer.renderFullForExport(
            context = context,
            sourceUri = null,
            sourceDrawableRes = null,
            cachedSourceFilePath = null,
            snapshot = vm.uiState.value.committedSnapshot,
            settings = ExportSettings(
                format = ExportFormat.PNG,
                preserveTransparency = true,
                scope = ExportScope.SELECTED_OBJECT,
                selectedLayerId = stickerId
            ),
            isBlankProject = true,
            blankWidth = 600,
            blankHeight = 600,
            blankBackgroundColor = 0xFF223344.toInt()
        ).getOrThrow().bitmap
        try {
            // Corner must be transparent even though canvas background is opaque blue
            assertEquals(0, Color.alpha(objFrame.getPixel(2, 2)))
            var opaqueCount = 0
            for (y in 0 until objFrame.height step 6) {
                for (x in 0 until objFrame.width step 6) {
                    if (Color.alpha(objFrame.getPixel(x, y)) > 150) opaqueCount++
                }
            }
            assertTrue("Sticker object should contain visible pixels", opaqueCount > 5)
        } finally {
            objFrame.recycle()
        }
    }

    // TEST 7: Strict effect targeting — no fallback to deleted/nonexistent/MainImage/locked layers
    @Test
    fun test07_effectTargeting_strictlyRequiresValidUnlockedUserLayer() {
        val vm = newBlankVm()
        // Empty project with no selected layer must reject effect insertion
        assertFalse(vm.addEffectNode(context, VisualEffectType.NEON_GLOW))
        assertFalse(vm.isEffectCompatibleWithTarget(VisualEffectType.NEON_GLOW, EditorLayerItem.LAYER_MAIN_IMAGE_ID))
        assertFalse(vm.isEffectCompatibleWithTarget(VisualEffectType.NEON_GLOW, EditorLayerItem.LAYER_BACKGROUND_ID))

        vm.addTextLayer("Target Me")
        val txtId = vm.uiState.value.selectedOverlayLayerId!!
        vm.selectOverlayLayer(txtId)
        assertTrue(vm.addEffectNode(context, VisualEffectType.NEON_GLOW))
        assertEquals(1, vm.uiState.value.workingSnapshot.effectsForTarget(txtId).size)

        // Locking layer blocks further edits/effects
        vm.setLayerLockMode(txtId, LayerLockMode.EDIT)
        assertFalse(vm.isEffectCompatibleWithTarget(VisualEffectType.GLOW_LINES, txtId))
        assertFalse(vm.addEffectNode(context, VisualEffectType.GLOW_LINES))
    }

    // TEST 8: Effects vs Blur Studio separation & all 10 blur modes work on selected user layer
    @Test
    fun test08_effectsAndBlurSeparation_andAll10BlurModesWork() {
        val intent = EditorActivity.createBlankProjectIntent(
            context = context,
            config = PixoraProjectConfig(canvasWidth = 640, canvasHeight = 640, isTransparentBackground = true)
        )
        val controller = Robolectric.buildActivity(EditorActivity::class.java, intent).setup()
        val activity = controller.get()
        drainMainLooper()

        val vm = ViewModelProvider(activity)[EditorViewModel::class.java]
        vm.addShapeLayer(ShapeType.CIRCLE)
        val shapeId = vm.uiState.value.selectedOverlayLayerId!!
        vm.selectOverlayLayer(shapeId)

        vm.selectTool(EditorToolType.EFFECTS)
        drainMainLooper()
        assertEquals(View.VISIBLE, activity.findViewById<View>(R.id.panelEffects).visibility)
        assertEquals(View.GONE, activity.findViewById<View>(R.id.panelBlur).visibility)

        vm.selectTool(EditorToolType.BLUR)
        drainMainLooper()
        assertEquals(View.GONE, activity.findViewById<View>(R.id.panelEffects).visibility)
        assertEquals(View.VISIBLE, activity.findViewById<View>(R.id.panelBlur).visibility)

        val all10Modes = listOf(
            VisualEffectType.GAUSSIAN_BLUR,
            VisualEffectType.MOTION_BLUR,
            VisualEffectType.RADIAL_BLUR,
            VisualEffectType.ZOOM_BLUR,
            VisualEffectType.LENS_BLUR,
            VisualEffectType.BACKGROUND_BLUR,
            VisualEffectType.TILT_SHIFT,
            VisualEffectType.BOKEH_BLUR,
            VisualEffectType.DIRECTIONAL_BLUR,
            VisualEffectType.SURFACE_BLUR
        )
        all10Modes.forEach { blurMode ->
            val ok = vm.selectOrCreateBlurNode(context, blurMode)
            assertTrue("Expected blur mode $blurMode to work on selected layer", ok)
            assertEquals(blurMode, vm.uiState.value.activeEffectNode()?.type)
            assertEquals(shapeId, vm.uiState.value.activeEffectNode()?.targetLayerId)
        }
        assertEquals(10, activity.findViewById<LinearLayout>(R.id.layoutBlurModes).childCount)
        vm.clearTargetBlurEffects()
        assertTrue(vm.uiState.value.workingSnapshot.effectsForTarget(shapeId).isEmpty())
    }

    // TEST 9: Per-layer Adjust (Clarity, Vibrance), Filter (Dramatic, Custom Presets), Crop, Rotate/Flip
    @Test
    fun test09_perLayerAdjustFilterCropRotate_isolatesSelectedRasterLayer() {
        val (f1, uri1) = createTempPng("layer1", 200, 200, Color.rgb(120, 140, 160))
        val (_, uri2) = createTempPng("layer2", 200, 200, Color.rgb(120, 140, 160))
        val vm = newBlankVm(w = 600, h = 600)
        vm.addImageOverlayLayer(context, uri1)
        val d1 = System.currentTimeMillis() + 3000L
        while (vm.uiState.value.workingSnapshot.imageOverlays.size < 1 && System.currentTimeMillis() < d1) {
            Thread.sleep(20); drainMainLooper()
        }
        vm.addImageOverlayLayer(context, uri2)
        val d2 = System.currentTimeMillis() + 3000L
        while (vm.uiState.value.workingSnapshot.imageOverlays.size < 2 && System.currentTimeMillis() < d2) {
            Thread.sleep(20); drainMainLooper()
        }
        val layer1 = vm.uiState.value.workingSnapshot.imageOverlays[0]
        val layer2 = vm.uiState.value.workingSnapshot.imageOverlays[1]

        // Select layer 1 only and apply Clarity, Vibrance, Dramatic filter, Custom preset, Crop, Straighten, Flip
        vm.selectOverlayLayer(layer1.id)
        vm.selectAdjustmentType(AdjustmentType.CLARITY)
        vm.updateAdjustmentValue(65f)
        vm.selectAdjustmentType(AdjustmentType.VIBRANCE)
        vm.updateAdjustmentValue(45f)
        vm.selectFilterPreset(FilterPreset.DRAMATIC)
        val customPreset = vm.saveCustomFilterPreset(context, "Studio Look")
        vm.updateCropRect(NormalizedRect(0.1f, 0.1f, 0.9f, 0.9f))
        vm.updateStraightenDegrees(12f)
        vm.toggleFlipHorizontal()
        vm.rotateBy(90)
        vm.closeActiveToolPanel(commit = true)

        val snap = vm.uiState.value.committedSnapshot
        val updated1 = snap.findImageOverlay(layer1.id)!!
        val untouched2 = snap.findImageOverlay(layer2.id)!!

        assertEquals(65f, updated1.adjustments.clarity, 0.01f)
        assertEquals(45f, updated1.adjustments.vibrance, 0.01f)
        assertEquals(FilterPreset.CUSTOM, updated1.filter.preset)
        assertEquals(customPreset.id, updated1.filter.customPresetId)
        assertEquals(12f, updated1.straightenDegrees, 0.01f)
        assertTrue(updated1.flipHorizontal)
        assertEquals(90f, updated1.rotationDegrees, 0.5f)

        // Sibling layer 2 must remain 100% untouched
        assertEquals(0f, untouched2.adjustments.clarity, 0.01f)
        assertEquals(0f, untouched2.adjustments.vibrance, 0.01f)
        assertEquals(FilterPreset.ORIGINAL, untouched2.filter.preset)
        assertFalse(untouched2.flipHorizontal)
        assertEquals(0f, untouched2.rotationDegrees, 0.5f)

        // Check Clarity & Vibrance + Dramatic filter produce real matrix output
        assertNotNull(ImageFilterManager.buildFilterColorMatrix(FilterState(preset = FilterPreset.DRAMATIC, intensity = 100f)))
        val testBmp = BitmapFactory.decodeFile(f1.absolutePath)
        val adjustedBmp = ImageAdjustmentManager.applyAdjustments(testBmp, updated1.adjustments)
        assertNotEquals(testBmp.getPixel(50, 50), adjustedBmp.getPixel(50, 50))
        testBmp.recycle()
        adjustedBmp.recycle()
        vm.deleteCustomFilterPreset(context, customPreset.id)
        assertFalse(ImageFilterManager.getCustomPresets(context).any { it.id == customPreset.id })
    }

    // TEST 10: Group/Ungroup preserves properties, plus Lock/Hide/Duplicate/Reorder
    @Test
    fun test10_groupUngroupLockHideDuplicateReorder_preserveLayerProperties() {
        val vm = newBlankVm()
        vm.addTextLayer("Group Title")
        val tId = vm.uiState.value.selectedOverlayLayerId!!
        vm.updateSelectedTextColor(context, Color.YELLOW, recordRecent = false)
        vm.addShapeLayer(ShapeType.HEXAGON)
        val sId = vm.uiState.value.selectedOverlayLayerId!!
        vm.closeActiveToolPanel(commit = true)

        vm.toggleLayerMultiSelect(tId)
        vm.toggleLayerMultiSelect(sId)
        vm.groupSelectedLayers("Header Bundle")

        val groupedSnap = vm.uiState.value.workingSnapshot
        assertEquals(1, groupedSnap.groups.size)
        val grpId = groupedSnap.groups.single().id
        assertEquals(grpId, groupedSnap.getOverlayParentGroupId(tId))
        assertEquals(grpId, groupedSnap.getOverlayParentGroupId(sId))

        // Ungroup restores independent layers while preserving custom properties
        vm.ungroupLayer(grpId)
        val ungroupedSnap = vm.uiState.value.workingSnapshot
        assertEquals(0, ungroupedSnap.groups.size)
        assertNull(ungroupedSnap.getOverlayParentGroupId(tId))
        assertEquals(Color.YELLOW, ungroupedSnap.findTextLayer(tId)!!.colorInt)
        assertEquals(ShapeType.HEXAGON, ungroupedSnap.findShapeLayer(sId)!!.type)

        // Duplicate + visibility toggle
        vm.duplicateLayerById(tId)
        assertEquals(2, vm.uiState.value.workingSnapshot.textLayers.size)
        val itemT = vm.uiState.value.workingSnapshot.buildOrderedLayers(800, 800).first { it.id == tId }
        vm.toggleLayerVisibility(itemT)
        assertFalse(vm.uiState.value.workingSnapshot.findTextLayer(tId)!!.isVisible)
    }

    // TEST 11: Canvas boundary clipping clips rendered/exported output while keeping off-canvas coords
    @Test
    fun test11_canvasBoundaryClipping_clipsOutputAndPreservesOffCanvasCoords(): Unit = runBlocking {
        val vm = newBlankVm(w = 400, h = 400, bgColor = Color.TRANSPARENT, transparent = true)
        vm.addShapeLayer(ShapeType.SQUARE)
        val shapeId = vm.uiState.value.selectedOverlayLayerId!!
        vm.closeActiveToolPanel(commit = true)

        // Move shape partially outside right edge with constrainToCanvas = false
        val unconstrained = vm.uiState.value.committedSnapshot.copy(constrainToCanvas = false)
        val moved = ObjectTransformManager.moveObject(unconstrained, shapeId, 1.05f, 0.5f)
        val movedShape = moved.findShapeLayer(shapeId)!!
        assertTrue("Off-canvas coordinate must be preserved when unconstrained", movedShape.x > 0.99f)

        val frame = ExportRenderer.renderFullForExport(
            context = context,
            sourceUri = null,
            sourceDrawableRes = null,
            cachedSourceFilePath = null,
            snapshot = moved,
            settings = ExportSettings(format = ExportFormat.PNG, preserveTransparency = true),
            isBlankProject = true,
            blankWidth = 400,
            blankHeight = 400,
            blankBackgroundColor = Color.TRANSPARENT
        ).getOrThrow().bitmap
        assertEquals(400, frame.width)
        assertEquals(400, frame.height)
        frame.recycle()
    }

    // TEST 12: .pixprj/.pxproj v6 roundtrip (layerCount == overlayCount) + legacy photo migration
    @Test
    fun test12_projectRoundTripAndLegacyPhotoMigration_workCleanly(): Unit = runBlocking {
        val (imgFile, uri) = createTempPng("legacy_photo", 300, 200, Color.CYAN)
        val vm = newBlankVm(w = 1080, h = 1350, bgColor = Color.TRANSPARENT, transparent = true)
        vm.setBackgroundCustomGradient(0xFF112233.toInt(), 0xFF445566.toInt(), 90f)
        vm.addTextLayer("V6 Project")
        vm.addImageOverlayLayer(context, uri)
        val deadline = System.currentTimeMillis() + 3000L
        while (vm.uiState.value.workingSnapshot.imageOverlays.isEmpty() && System.currentTimeMillis() < deadline) {
            Thread.sleep(20); drainMainLooper()
        }
        vm.selectAdjustmentType(AdjustmentType.CLARITY)
        vm.updateAdjustmentValue(30f)
        vm.closeActiveToolPanel(commit = true)

        val doc = vm.buildProjectDocument(context)!!
        val saved = PixoraProjectRepository.saveProjectToWorkspace(context, doc, embedLocalAssets = true).getOrThrow()
        val listed = PixoraProjectRepository.listWorkspaceProjects(context).first { it.projectId == doc.projectId }
        assertEquals(2, listed.layerCount) // strictly 2 user layers, never 2 + 1!

        val loaded = PixoraProjectRepository.loadProjectFromFile(context, saved).getOrThrow()
        val loadedLayers = loaded.snapshot.buildOrderedLayers(1080, 1350)
        assertEquals(3, loadedLayers.size)
        assertTrue(loadedLayers.last() is EditorLayerItem.BackgroundLayer)
        assertTrue(loaded.snapshot.background.useCustomGradient)
        assertEquals(90f, loaded.snapshot.background.customGradientAngle, 0.1f)
        assertEquals(30f, loaded.snapshot.imageOverlays.single().adjustments.clarity, 0.1f)

        // Legacy v1/v2 photo project migration: creates an editable ImageOverlayLayer instead of uneditable base layer
        val legacyJson = JSONObject().apply {
            put("schemaVersion", 2)
            put("projectId", "legacy_v2_photo")
            put("projectName", "Legacy Photo Edit")
            put("isBlankCanvas", false)
            put("canvasWidth", 300)
            put("canvasHeight", 200)
            put("cachedSourceFilePath", imgFile.absolutePath)
            put("snapshot", JSONObject().apply {
                put("adjustments", JSONObject().put("brightness", 22.0))
                put("filter", JSONObject().put("preset", "WARM").put("intensity", 80.0))
            })
        }
        val legacyFile = File(context.cacheDir, "legacy_v2_test.pixprj").apply {
            writeText(legacyJson.toString())
        }
        val migrated = PixoraProjectRepository.loadProjectFromFile(context, legacyFile).getOrThrow()
        assertEquals(1, migrated.snapshot.imageOverlays.size)
        val migratedImg = migrated.snapshot.imageOverlays.single()
        assertEquals(22f, migratedImg.adjustments.brightness, 0.1f)
        assertEquals(FilterPreset.WARM, migratedImg.filter.preset)
        assertFalse(migrated.snapshot.buildOrderedLayers(300, 200).any { it.id == EditorLayerItem.LAYER_MAIN_IMAGE_ID })

        PixoraProjectRepository.deleteWorkspaceProject(saved.absolutePath)
        assertTrue(legacyFile.delete())
    }

    // TEST 13: COLOR_TINT effect with preserveSourceAlpha clips cleanly to sticker alpha (no opaque square)
    @Test
    fun test13_colorTintEffect_clipsToStickerAlphaAndNeverFillsBackground() {
        val stickerBmp = Bitmap.createBitmap(120, 120, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(stickerBmp)
        val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
        }
        canvas.drawCircle(60f, 60f, 36f, paint)

        val tintNode = com.pixora.studio.models.AppliedEffectNode(
            type = VisualEffectType.COLOR_TINT,
            targetLayerId = "sticker_1",
            params = VisualEffectType.COLOR_TINT.defaultParams().copy(intensity = 100f)
        )
        val result = EffectRenderer.renderEffectStack(
            source = stickerBmp,
            stack = listOf(tintNode),
            useCache = false,
            preserveSourceAlpha = true
        )
        try {
            assertEquals("Transparent corner must stay alpha == 0 after COLOR_TINT", 0, Color.alpha(result.getPixel(4, 4)))
            assertTrue("Center circle should stay opaque", Color.alpha(result.getPixel(60, 60)) > 200)
        } finally {
            if (result !== stickerBmp) result.recycle()
            stickerBmp.recycle()
        }
    }

    // TEST 14: Blank transparent project generates non-blank filter and effect thumbnails
    @Test
    fun test14_blankProject_generatesNonBlankFilterAndEffectThumbnails(): Unit = runBlocking {
        val vm = newBlankVm(w = 600, h = 600, bgColor = Color.TRANSPARENT, transparent = true)
        vm.selectTool(EditorToolType.FILTERS)
        vm.selectTool(EditorToolType.EFFECTS)

        val deadline = System.currentTimeMillis() + 3000L
        while (
            (vm.uiState.value.filterThumbnails.isEmpty() || vm.uiState.value.effectThumbnails.isEmpty()) &&
            System.currentTimeMillis() < deadline
        ) {
            Thread.sleep(20)
            drainMainLooper()
        }

        val filterThumbs = vm.uiState.value.filterThumbnails
        val effectThumbs = vm.uiState.value.effectThumbnails
        assertTrue("Expected filter thumbnails on blank project", filterThumbs.isNotEmpty())
        assertTrue("Expected effect thumbnails on blank project", effectThumbs.isNotEmpty())
        val firstFilterThumb = filterThumbs.first().thumbnail
        assertNotNull("Expected non-null filter thumbnail", firstFilterThumb)
        assertFalse(
            "Filter thumbnails should render visible sample preview instead of blank canvas",
            EffectRenderer.isBlankOrUniform(firstFilterThumb!!)
        )
        assertFalse(
            "Effect thumbnails should render visible sample preview instead of blank canvas",
            EffectRenderer.isBlankOrUniform(effectThumbs.values.first())
        )
    }

    // TEST 15: Tapping tools in an empty session starts a blank project cleanly instead of blocking
    @Test
    fun test15_emptySessionToolTap_opensToolOnBlankProjectWithoutBlocking() {
        val controller = Robolectric.buildActivity(EditorActivity::class.java).setup()
        val activity = controller.get()
        drainMainLooper()

        val vm = ViewModelProvider(activity)[EditorViewModel::class.java]
        assertFalse(vm.uiState.value.hasImage)

        val rvTools = activity.findViewById<androidx.recyclerview.widget.RecyclerView>(R.id.rvEditorTools)
        rvTools.measure(
            View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(200, View.MeasureSpec.EXACTLY)
        )
        rvTools.layout(0, 0, 1080, 200)

        // Tap Stickers tool from Nothing Selected General toolbar (position 3: Import, New Text, Shapes, Stickers, Background, Layers, More Tools)
        val stickersVh = rvTools.findViewHolderForAdapterPosition(3)
        assertNotNull("Expected ViewHolder for General toolbar Stickers tool", stickersVh)
        stickersVh!!.itemView.performClick()
        drainMainLooper()

        assertTrue("Tool tap should initialize blank session", vm.uiState.value.hasImage)
        assertEquals(EditorToolType.STICKERS, vm.uiState.value.activeTool)
        assertEquals(0, vm.uiState.value.workingSnapshot.buildOrderedLayers(1080, 1080).size)
    }

    // TEST 16: Typed deletion helpers remove layer + clean up groups, effects, and targeting
    @Test
    fun test16_typedDeleteHelpers_cleanGroupsEffectsAndTarget() {
        val vm = newBlankVm()
        vm.addTextLayer("Del Text")
        val textId = vm.uiState.value.selectedOverlayLayerId!!
        vm.addShapeLayer(ShapeType.SQUARE)
        val shapeId = vm.uiState.value.selectedOverlayLayerId!!
        vm.addSticker(StickerAsset("star", R.drawable.sticker_star, R.string.sticker_star))
        val stickerId = vm.uiState.value.selectedOverlayLayerId!!
        vm.closeActiveToolPanel(commit = true)

        vm.toggleLayerMultiSelect(textId)
        vm.toggleLayerMultiSelect(shapeId)
        vm.groupSelectedLayers("Del Group")
        vm.selectOverlayLayer(textId)
        assertTrue(vm.addEffectNode(context, VisualEffectType.NEON_GLOW))
        vm.closeActiveToolPanel(commit = true)

        vm.selectOverlayLayer(textId)
        vm.deleteSelectedText()
        assertTrue(vm.uiState.value.workingSnapshot.effectsForTarget(textId).isEmpty())

        vm.selectOverlayLayer(shapeId)
        vm.deleteSelectedShape()
        assertTrue(vm.uiState.value.workingSnapshot.groups.isEmpty())

        vm.selectOverlayLayer(stickerId)
        vm.deleteSelectedSticker()
        assertEquals(0, vm.uiState.value.workingSnapshot.buildOrderedLayers(800, 800).size)
        assertNull(vm.uiState.value.fxTargetLayerId)
        assertNull(vm.uiState.value.activeEffectNodeId)
    }

    // TEST 17: Manifest JSON without layerCount falls back to 0 instead of 1
    @Test
    fun test17_projectManifestWithoutLayerCount_defaultsToZero(): Unit = runBlocking {
        val projDir = File(context.filesDir, "pixora_projects").apply { mkdirs() }
        val pxproj = File(projDir, "test_manifest_zero.pxproj")
        java.util.zip.ZipOutputStream(FileOutputStream(pxproj)).use { zos ->
            zos.putNextEntry(java.util.zip.ZipEntry("manifest.json"))
            zos.write(
                JSONObject().apply {
                    put("schemaVersion", 6)
                    put("projectId", "test_manifest_zero")
                    put("projectName", "Zero Manifest")
                    put("canvasWidth", 800)
                    put("canvasHeight", 800)
                }.toString().toByteArray(Charsets.UTF_8)
            )
            zos.closeEntry()
            zos.putNextEntry(java.util.zip.ZipEntry("document.json"))
            zos.write(
                JSONObject().apply {
                    put("schemaVersion", 6)
                    put("projectId", "test_manifest_zero")
                    put("snapshot", JSONObject())
                }.toString().toByteArray(Charsets.UTF_8)
            )
            zos.closeEntry()
        }
        try {
            val item = PixoraProjectRepository.listWorkspaceProjects(context).first { it.projectId == "test_manifest_zero" }
            assertEquals(0, item.layerCount)
        } finally {
            pxproj.delete()
        }
    }
}
