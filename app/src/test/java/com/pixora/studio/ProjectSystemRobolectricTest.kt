package com.pixora.studio

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.net.Uri
import android.os.Looper
import android.view.View
import android.widget.TextView
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ApplicationProvider
import com.pixora.studio.managers.EditorSessionManager
import com.pixora.studio.exporting.ExportRenderer
import com.pixora.studio.editors.layers.LayerOperationsManager
import com.pixora.studio.editors.layers.LayerZOrderAction
import com.pixora.studio.editors.canvas.ObjectTransformManager
import com.pixora.studio.storage.PixoraProjectRepository
import com.pixora.studio.models.AppliedEffectNode
import com.pixora.studio.models.EditorSnapshot
import com.pixora.studio.models.EditorToolType
import com.pixora.studio.models.EffectMaskConfig
import com.pixora.studio.models.EffectParams
import com.pixora.studio.models.ExportFormat
import com.pixora.studio.models.ExportSettings
import com.pixora.studio.models.LayerBlendMode
import com.pixora.studio.models.LayerGroup
import com.pixora.studio.models.LayerLockMode
import com.pixora.studio.models.MaskPoint
import com.pixora.studio.models.MaskStroke
import com.pixora.studio.models.PixoraCanvasPreset
import com.pixora.studio.models.PixoraFontRecord
import com.pixora.studio.models.PixoraProjectConfig
import com.pixora.studio.models.PixoraProjectDocument
import com.pixora.studio.models.ShapeOverlayLayer
import com.pixora.studio.models.ShapeType
import com.pixora.studio.models.StickerOverlayLayer
import com.pixora.studio.models.TextOverlayLayer
import com.pixora.studio.models.VisualEffectType
import com.pixora.studio.activities.EditorActivity
import com.pixora.studio.editors.EditorViewModel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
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
import kotlin.math.abs
import com.pixora.studio.activities.MainActivity

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ProjectSystemRobolectricTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        EditorSessionManager.clear()
        EditorSessionManager.setPendingProjectLaunch(null)
    }

    @After
    fun tearDown() {
        EditorSessionManager.clear()
        EditorSessionManager.setPendingProjectLaunch(null)
        File(context.filesDir, "pixora_projects").deleteRecursively()
        File(context.cacheDir, "pixora_images").deleteRecursively()
        File(context.cacheDir, "pixora_restored").deleteRecursively()
        File(context.cacheDir, "test_imports").deleteRecursively()
    }

    private fun createTempPngUri(name: String, width: Int, height: Int, color: Int): Pair<File, Uri> {
        val dir = File(context.cacheDir, "test_imports").apply { mkdirs() }
        val file = File(dir, "$name.png")
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        Canvas(bmp).drawColor(color)
        FileOutputStream(file).use { out ->
            bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
        }
        bmp.recycle()
        return file to Uri.fromFile(file)
    }

    private fun drainMainLooper() {
        val shadow = shadowOf(Looper.getMainLooper())
        repeat(6) {
            shadow.idle()
            shadow.idleFor(Duration.ofMillis(60))
        }
    }

    @Test
    fun blankProject_configuresDimensionsAndEmptyStateLifecycle() {
        val vm = EditorViewModel()
        val config = PixoraProjectConfig(
            projectId = "proj_blank_story",
            projectName = "Story Poster",
            canvasWidth = 1080,
            canvasHeight = 1920,
            preset = PixoraCanvasPreset.STORY_9_16,
            backgroundColor = Color.TRANSPARENT,
            isTransparentBackground = true
        )
        vm.startBlankProject(context, config)
        drainMainLooper()

        val initial = vm.uiState.value
        assertTrue(initial.hasImage)
        assertTrue(initial.isBlankProject)
        assertTrue(initial.isTransparentCanvas)
        assertTrue(initial.isEmptyCanvas)
        assertEquals(1080, initial.originalWidth)
        assertEquals(1920, initial.originalHeight)
        assertEquals("Story Poster", initial.projectName)

        // Updating canvas size & background
        vm.updateBlankCanvasConfig(
            canvasWidth = 1200,
            canvasHeight = 1600,
            backgroundColor = 0xFF101218.toInt(),
            isTransparent = false,
            projectName = "Portrait Board"
        )
        val updated = vm.uiState.value
        assertEquals(1200, updated.originalWidth)
        assertEquals(1600, updated.originalHeight)
        assertFalse(updated.isTransparentCanvas)
        assertEquals("Portrait Board", updated.projectName)
        assertTrue(updated.isEmptyCanvas)

        // Adding a layer clears empty state flag
        vm.selectTool(EditorToolType.TEXT)
        vm.addTextLayer("Headline")
        vm.closeActiveToolPanel(commit = true)
        assertFalse(vm.uiState.value.isEmptyCanvas)
        assertTrue(vm.uiState.value.canUndo)
    }

    @Test
    fun multiImageImport_preservesAspectRatiosPreviousLayersAndAtomicUndo() {
        val vm = EditorViewModel()
        vm.startBlankProject(
            context,
            PixoraProjectConfig(
                projectName = "Collage Board",
                canvasWidth = 1080,
                canvasHeight = 1080,
                backgroundColor = 0xFF0A0A0C.toInt(),
                isTransparentBackground = false
            )
        )
        // Add existing text & shape first
        vm.selectTool(EditorToolType.TEXT)
        vm.addTextLayer("Keep Me")
        vm.closeActiveToolPanel(commit = true)
        val initialTextId = vm.uiState.value.committedSnapshot.textLayers.single().id

        // Import 2 differently proportioned images simultaneously (landscape 2:1 + portrait 1:2)
        val (_, uriLandscape) = createTempPngUri("landscape", 800, 400, Color.RED)
        val (_, uriPortrait) = createTempPngUri("portrait", 400, 800, Color.CYAN)

        var addedCount = 0
        vm.addMultipleImageOverlayLayers(context, listOf(uriLandscape, uriPortrait)) { addedCount = it }
        val deadline = System.currentTimeMillis() + 5000
        while (addedCount == 0 && System.currentTimeMillis() < deadline) {
            Thread.sleep(25)
            drainMainLooper()
        }
        drainMainLooper()

        assertEquals(2, addedCount)
        val snapAfterBatch1 = vm.uiState.value.committedSnapshot
        assertEquals(1, snapAfterBatch1.textLayers.size)
        assertEquals(initialTextId, snapAfterBatch1.textLayers.single().id)
        assertEquals(2, snapAfterBatch1.imageOverlays.size)

        val l0 = snapAfterBatch1.imageOverlays[0]
        val l1 = snapAfterBatch1.imageOverlays[1]
        assertTrue("Landscape aspect must match ~2.0", abs((l0.widthRatio / l0.heightRatio) - 2.0f) < 0.05f)
        assertTrue("Portrait aspect must match ~0.5", abs((l1.widthRatio / l1.heightRatio) - 0.5f) < 0.05f)

        // Sequential import preserves all previous layers
        val (_, uriSquare) = createTempPngUri("square", 600, 600, Color.GREEN)
        var addedBatch2 = 0
        vm.addMultipleImageOverlayLayers(context, listOf(uriSquare)) { addedBatch2 = it }
        val deadline2 = System.currentTimeMillis() + 5000
        while (addedBatch2 == 0 && System.currentTimeMillis() < deadline2) {
            Thread.sleep(25)
            drainMainLooper()
        }
        drainMainLooper()

        assertEquals(1, addedBatch2)
        assertEquals(3, vm.uiState.value.committedSnapshot.imageOverlays.size)
        assertEquals(1, vm.uiState.value.committedSnapshot.textLayers.size)

        // Undo removes latest import cleanly while keeping batch 1 + text
        vm.undo()
        assertEquals(2, vm.uiState.value.committedSnapshot.imageOverlays.size)
        assertEquals(1, vm.uiState.value.committedSnapshot.textLayers.size)
        vm.redo()
        assertEquals(3, vm.uiState.value.committedSnapshot.imageOverlays.size)
    }

    @Test
    fun imageOverlayLayer_supportsIndependentTransformReorderDuplicateLockAndDelete() {
        val (file, _) = createTempPngUri("layer_src", 500, 300, Color.MAGENTA)
        val snap0 = EditorSnapshot(
            constrainToCanvas = false,
            imageOverlays = listOf(
                com.pixora.studio.models.ImageOverlayLayer(
                    id = "img_1",
                    customName = "Photo A",
                    cachedImagePath = file.absolutePath,
                    x = 0.4f,
                    y = 0.4f,
                    widthRatio = 0.6f,
                    heightRatio = 0.36f
                )
            ),
            overlayOrder = listOf("img_1")
        )

        val moved = ObjectTransformManager.moveObject(snap0, "img_1", 0.72f, 0.28f)
        val resized1 = ObjectTransformManager.resizeObjectByFactors(moved, "img_1", 1.38f, 1.38f)
        val resized = ObjectTransformManager.resizeObjectByFactors(resized1, "img_1", 1.38f, 1.38f)
        val rotated = ObjectTransformManager.setObjectRotation(resized, "img_1", 35f, isDelta = false)
        val opacitySnap = ObjectTransformManager.setObjectOpacity(rotated, "img_1", 0.75f)
        val layerAfter = opacitySnap.findImageOverlay("img_1")!!
        assertEquals(0.72f, layerAfter.x, 0.01f)
        assertEquals(0.28f, layerAfter.y, 0.01f)
        assertTrue("Scaled widthRatio can exceed 1.0 safely", layerAfter.widthRatio > 1.0f)
        assertEquals(35f, layerAfter.rotationDegrees, 0.1f)
        assertEquals(0.75f, layerAfter.opacity, 0.01f)

        // Duplicate & reorder
        val (dupSnap, dupId) = LayerOperationsManager.duplicateById(opacitySnap, "img_1")
        assertNotNull(dupId)
        assertEquals(2, dupSnap.imageOverlays.size)
        val reordered = LayerOperationsManager.moveZOrder(dupSnap, "img_1", LayerZOrderAction.BRING_TO_FRONT)
        assertEquals("img_1", reordered.effectiveOverlayOrder().last())

        // Lock blocks move & transform
        val locked = LayerOperationsManager.setLockMode(reordered, "img_1", LayerLockMode.ALL)
        val blockedMove = ObjectTransformManager.moveObject(locked, "img_1", 0.1f, 0.1f)
        assertEquals(0.72f, blockedMove.findImageOverlay("img_1")!!.x, 0.01f)

        // Delete removes target cleanly
        val deleted = LayerOperationsManager.deleteByIds(locked, setOf(dupId!!))
        assertEquals(1, deleted.imageOverlays.size)
    }

    @Test
    fun blankCanvas_exportsCleanlyAtFullResolution() = runBlocking {
        val (file, _) = createTempPngUri("sticker_img", 300, 300, Color.YELLOW)
        val snapshot = EditorSnapshot(
            imageOverlays = listOf(
                com.pixora.studio.models.ImageOverlayLayer(
                    id = "img_export",
                    customName = "Yellow Box",
                    cachedImagePath = file.absolutePath,
                    x = 0.5f,
                    y = 0.5f,
                    widthRatio = 0.5f,
                    heightRatio = 0.5f
                )
            ),
            textLayers = listOf(
                TextOverlayLayer(
                    id = "txt_export",
                    text = "PIXORA",
                    x = 0.5f,
                    y = 0.25f,
                    colorInt = Color.WHITE
                )
            ),
            overlayOrder = listOf("img_export", "txt_export")
        )

        val frameResult = ExportRenderer.renderFullForExport(
            context = context,
            sourceUri = null,
            sourceDrawableRes = null,
            cachedSourceFilePath = null,
            snapshot = snapshot,
            settings = ExportSettings(format = ExportFormat.PNG, preserveTransparency = true),
            isBlankProject = true,
            blankWidth = 1080,
            blankHeight = 1350,
            blankBackgroundColor = Color.TRANSPARENT
        )
        assertTrue(frameResult.isSuccess)
        val rendered = frameResult.getOrThrow().bitmap
        assertEquals(1080, rendered.width)
        assertEquals(1350, rendered.height)
        assertTrue(rendered.hasAlpha())
        // Corner remains transparent, center is painted yellow
        assertEquals(Color.TRANSPARENT, rendered.getPixel(5, 5))
        assertEquals(Color.YELLOW, rendered.getPixel(540, 675))
        rendered.recycle()
    }

    @Test
    fun pixoraProjectRepository_fullRoundTripRestoresAllLayersEffectsAndWorkspace() = runBlocking {
        val (imgFile, _) = createTempPngUri("embedded_photo", 320, 240, Color.BLUE)
        val customPath = imgFile.absolutePath

        val snapshot = EditorSnapshot(
            imageOverlays = listOf(
                com.pixora.studio.models.ImageOverlayLayer(
                    id = "img_a",
                    customName = "Hero Photo",
                    cachedImagePath = customPath,
                    x = 0.52f,
                    y = 0.48f,
                    widthRatio = 0.64f,
                    heightRatio = 0.48f,
                    rotationDegrees = 12f,
                    opacity = 0.9f,
                    blendMode = LayerBlendMode.SCREEN,
                    lockMode = LayerLockMode.POSITION,
                    parentGroupId = "grp_1"
                )
            ),
            textLayers = listOf(
                TextOverlayLayer(
                    id = "txt_a",
                    text = "Pixora Studio",
                    fontId = "bundled_bebas_neue",
                    colorInt = 0xFFFF525A.toInt(),
                    x = 0.5f,
                    y = 0.8f,
                    parentGroupId = "grp_1"
                )
            ),
            shapeLayers = listOf(
                ShapeOverlayLayer(
                    id = "shp_a",
                    type = ShapeType.STAR,
                    fillColor = Color.CYAN,
                    x = 0.25f,
                    y = 0.25f
                )
            ),
            stickerLayers = listOf(
                StickerOverlayLayer(
                    id = "stk_a",
                    drawableRes = R.drawable.sticker_crown,
                    labelRes = R.string.sticker_crown,
                    x = 0.78f,
                    y = 0.22f
                )
            ),
            groups = listOf(
                LayerGroup(id = "grp_1", name = "Title + Photo", opacity = 0.95f)
            ),
            effectStack = listOf(
                AppliedEffectNode(
                    id = "fx_a",
                    type = VisualEffectType.RADIAL_BLUR,
                    blendMode = LayerBlendMode.NORMAL,
                    params = EffectParams(intensity = 65f, radius = 40f, centerX = 0.35f, centerY = 0.65f),
                    mask = EffectMaskConfig(
                        strokes = listOf(MaskStroke(points = listOf(MaskPoint(0.5f, 0.5f)), isEraser = false)),
                        inverted = true,
                        feather = 30f
                    )
                )
            ),
            overlayOrder = listOf("shp_a", "img_a", "txt_a", "stk_a")
        )

        val project = PixoraProjectDocument(
            projectId = "proj_roundtrip_1",
            projectName = "Campaign Poster",
            isBlankCanvas = true,
            canvasWidth = 1080,
            canvasHeight = 1350,
            canvasBackgroundColor = 0xFF141418.toInt(),
            isTransparentCanvas = false,
            snapshot = snapshot,
            fontsUsed = listOf(
                PixoraFontRecord(
                    fontId = "bundled_bebas_neue",
                    displayName = "Bebas Neue",
                    sourceType = "BUNDLED"
                )
            )
        )

        val savedRes = PixoraProjectRepository.saveProjectToWorkspace(context, project, embedLocalAssets = true)
        assertTrue(savedRes.isSuccess)
        val savedFile = savedRes.getOrThrow()
        assertTrue(savedFile.exists())

        // Delete original source image to verify Base64 embeddedAssets recovery
        assertTrue(imgFile.delete())

        val listed = PixoraProjectRepository.listWorkspaceProjects(context)
        assertEquals(1, listed.size)
        assertEquals("Campaign Poster", listed.single().projectName)
        assertEquals(4, listed.single().layerCount) // 4 actual user layers (no uneditable base layer)

        val restoredRes = PixoraProjectRepository.loadProjectFromFile(context, savedFile)
        assertTrue(restoredRes.isSuccess)
        val restored = restoredRes.getOrThrow()
        assertEquals("proj_roundtrip_1", restored.projectId)
        assertEquals(1080, restored.canvasWidth)
        assertEquals(1350, restored.canvasHeight)
        assertEquals(0xFF141418.toInt(), restored.canvasBackgroundColor)
        assertEquals(1, restored.fontsUsed.size)
        assertEquals("bundled_bebas_neue", restored.snapshot.textLayers.single().fontId)
        assertEquals(ShapeType.STAR, restored.snapshot.shapeLayers.single().type)
        assertEquals(1, restored.snapshot.stickerLayers.size)
        assertEquals(1, restored.snapshot.groups.size)
        assertEquals(1, restored.snapshot.effectStack.size)
        assertEquals(0.35f, restored.snapshot.effectStack.single().params.centerX, 0.01f)
        assertTrue(restored.snapshot.effectStack.single().mask.inverted)

        // Embedded image asset must be restored to a readable local file
        val restoredImgPath = restored.snapshot.imageOverlays.single().cachedImagePath
        assertTrue("Restored asset file must exist on disk", File(restoredImgPath).exists())
        assertEquals(listOf("shp_a", "img_a", "txt_a", "stk_a"), restored.snapshot.overlayOrder)

        assertTrue(PixoraProjectRepository.deleteWorkspaceProject(savedFile.absolutePath))
        assertTrue(PixoraProjectRepository.listWorkspaceProjects(context).isEmpty())
    }

    @Test
    fun mainActivityAndEditorActivity_displayNewProjectEntryAndBlankEmptyState() {
        val mainCtrl = Robolectric.buildActivity(MainActivity::class.java).setup()
        val mainAct = mainCtrl.get()
        val ctaContainer = mainAct.findViewById<View>(R.id.btnStartEditing)
        assertNotNull(ctaContainer)
        // Verify "New Project" label replaced old "Start Editing"
        val ctaText = ctaContainer.findViewById<View?>(android.R.id.text1)
        val foundNewProjectText = mainAct.getString(R.string.new_project_cta)
        assertTrue(
            (ctaContainer as android.view.ViewGroup).let { group ->
                (0 until group.childCount).any { idx ->
                    (group.getChildAt(idx) as? TextView)?.text?.toString() == foundNewProjectText
                }
            }
        )

        // Launch EditorActivity with a blank transparent 1080x1350 project
        val intent = EditorActivity.createBlankProjectIntent(
            context = context,
            config = PixoraProjectConfig(
                projectName = "Blank UI Test",
                canvasWidth = 1080,
                canvasHeight = 1350,
                preset = PixoraCanvasPreset.PORTRAIT_4_5,
                backgroundColor = Color.TRANSPARENT,
                isTransparentBackground = true
            )
        )
        val editorCtrl = Robolectric.buildActivity(EditorActivity::class.java, intent).setup()
        val editorAct = editorCtrl.get()
        drainMainLooper()

        val emptyCard = editorAct.findViewById<View>(R.id.emptyBlankCanvasOverlay)
        assertEquals(View.GONE, emptyCard.visibility)

        val vm = ViewModelProvider(editorAct)[EditorViewModel::class.java]
        vm.selectTool(EditorToolType.TEXT)
        vm.addTextLayer("Hello Pixora")
        vm.closeActiveToolPanel(commit = true)
        drainMainLooper()

        assertEquals(View.GONE, emptyCard.visibility)
    }
}
