package com.pixora.studio

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.os.Looper
import android.view.LayoutInflater
import android.view.View
import androidx.appcompat.view.ContextThemeWrapper
import androidx.test.core.app.ApplicationProvider
import com.pixora.studio.editors.stickers.StickerLibraryRepository
import com.pixora.studio.databinding.DialogSaveProjectBinding
import com.pixora.studio.editors.canvas.CanvasCoordinateMapper
import com.pixora.studio.importing.ImageLoaderHelper
import com.pixora.studio.rendering.ImageRenderPipeline
import com.pixora.studio.editors.canvas.ObjectAlignmentAction
import com.pixora.studio.editors.canvas.ObjectAlignmentManager
import com.pixora.studio.editors.canvas.ObjectTransformManager
import com.pixora.studio.storage.PixoraProjectRepository
import com.pixora.studio.editors.stickers.StickerRenderer
import com.pixora.studio.models.EditorSnapshot
import com.pixora.studio.models.ImageOverlayLayer
import com.pixora.studio.models.LayerBlendMode
import com.pixora.studio.models.PixoraProjectDocument
import com.pixora.studio.models.ShapeOverlayLayer
import com.pixora.studio.models.ShapeType
import com.pixora.studio.models.StickerFilterTab
import com.pixora.studio.models.StickerOverlayLayer
import com.pixora.studio.models.TextOverlayLayer
import com.pixora.studio.editors.EditorViewModel
import com.pixora.studio.editors.canvas.OverlayCanvasView
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.io.FileOutputStream
import java.time.Duration
import kotlin.math.abs

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class Phase06AndCanvasFixesVerificationTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        context.getSharedPreferences("pixora_sticker_studio", Context.MODE_PRIVATE)
            .edit().clear().commit()
        StickerLibraryRepository.resetForTest(context)
    }

    @After
    fun tearDown() {
        File(context.cacheDir, "phase06_tests").deleteRecursively()
        File(context.filesDir, "pixora_projects").deleteRecursively()
    }

    private fun drainMainLooper() {
        val shadow = shadowOf(Looper.getMainLooper())
        repeat(4) {
            shadow.idle()
            shadow.idleFor(Duration.ofMillis(30))
        }
    }

    private fun createTempPng(name: String, width: Int, height: Int, color: Int): File {
        val dir = File(context.cacheDir, "phase06_tests").apply { mkdirs() }
        val file = File(dir, "$name.png")
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        bmp.eraseColor(Color.TRANSPARENT)
        val c = Canvas(bmp)
        c.drawCircle(width * 0.5f, height * 0.5f, width * 0.35f, Paint().apply { this.color = color })
        FileOutputStream(file).use { out -> bmp.compress(Bitmap.CompressFormat.PNG, 100, out) }
        bmp.recycle()
        return file
    }

    @Test
    fun partA_1920x1080CanvasBoundary_containsAllLayerTypesDuringMoveResizeRotateAndOversizedScale() {
        val docW = 1920
        val docH = 1080
        val imgFile = createTempPng("overlay_src", 300, 200, Color.CYAN)

        val imageLayer = ImageOverlayLayer(
            id = "img_1",
            cachedImagePath = imgFile.absolutePath,
            x = 0.5f,
            y = 0.5f,
            widthRatio = 0.45f,
            heightRatio = 0.3f
        )
        val textLayer = TextOverlayLayer(
            id = "txt_1",
            text = "PIXORA 1920x1080",
            x = 0.5f,
            y = 0.5f,
            fontSizeSp = 48f
        )
        val shapeLayer = ShapeOverlayLayer(
            id = "shp_1",
            type = ShapeType.RECTANGLE,
            x = 0.5f,
            y = 0.5f,
            widthRatio = 0.6f,
            heightRatio = 0.25f
        )
        val crown = StickerLibraryRepository.findStickerById(context, "builtin_crown")!!
        val stickerLayer = StickerOverlayLayer(
            id = "stk_1",
            assetId = crown.id,
            drawableRes = crown.drawableRes,
            x = 0.5f,
            y = 0.5f,
            widthRatio = 0.35f,
            heightRatio = 0.35f,
            scale = 0.35f
        )

        var snapshot = EditorSnapshot(
            constrainToCanvas = true,
            imageOverlays = listOf(imageLayer),
            textLayers = listOf(textLayer),
            shapeLayers = listOf(shapeLayer),
            stickerLayers = listOf(stickerLayer),
            overlayOrder = listOf(imageLayer.id, textLayer.id, shapeLayer.id, stickerLayer.id)
        )

        val ids = listOf(imageLayer.id, textLayer.id, shapeLayer.id, stickerLayer.id)

        // 1. Extreme drags past all 4 edges must keep rotated AABB inside [0, 1] x [0, 1]
        val corners = listOf(-3f to -3f, 4f to -2f, -2f to 4f, 5f to 5f)
        for (id in ids) {
            for ((tx, ty) in corners) {
                snapshot = ObjectTransformManager.moveObject(snapshot, id, tx, ty, docW, docH)
                val info = ObjectTransformManager.getTransformInfo(snapshot, id, docW, docH)!!
                val (halfW, halfH) = CanvasCoordinateMapper.computeRotatedAabbHalfNorm(
                    widthRatio = info.widthRatio,
                    heightRatio = info.heightRatio,
                    rotationDegrees = info.rotationDegrees,
                    canvasWidth = docW,
                    canvasHeight = docH
                )
                assertTrue("$id left bound must stay >= 0", info.x - halfW >= -0.002f)
                assertTrue("$id right bound must stay <= 1", info.x + halfW <= 1.002f)
                assertTrue("$id top bound must stay >= 0", info.y - halfH >= -0.002f)
                assertTrue("$id bottom bound must stay <= 1", info.y + halfH <= 1.002f)
            }
        }

        // 2. Oversized scale up must auto-constrain within canvas dimensions
        snapshot = ObjectTransformManager.resizeObjectByFactors(snapshot, shapeLayer.id, 15f, 15f, docW, docH)
        val resizedShape = ObjectTransformManager.getTransformInfo(snapshot, shapeLayer.id, docW, docH)!!
        val (rHalfW, rHalfH) = CanvasCoordinateMapper.computeRotatedAabbHalfNorm(
            resizedShape.widthRatio, resizedShape.heightRatio, resizedShape.rotationDegrees, docW, docH
        )
        assertTrue("Oversized shape width must fit in canvas", rHalfW <= 0.501f)
        assertTrue("Oversized shape height must fit in canvas", rHalfH <= 0.501f)

        // 3. Rotating a wide layer at an edge must shift inward and fit within document
        snapshot = ObjectTransformManager.setObjectWidthHeight(snapshot, stickerLayer.id, 0.7f, 0.2f, docW, docH)
        snapshot = ObjectTransformManager.moveObject(snapshot, stickerLayer.id, 0.99f, 0.99f, docW, docH)
        snapshot = ObjectTransformManager.setObjectRotation(snapshot, stickerLayer.id, 45f, false, docW, docH)
        val rotInfo = ObjectTransformManager.getTransformInfo(snapshot, stickerLayer.id, docW, docH)!!
        val (rotHW, rotHH) = CanvasCoordinateMapper.computeRotatedAabbHalfNorm(
            rotInfo.widthRatio, rotInfo.heightRatio, rotInfo.rotationDegrees, docW, docH
        )
        assertTrue("Rotated sticker right <= 1", rotInfo.x + rotHW <= 1.002f)
        assertTrue("Rotated sticker bottom <= 1", rotInfo.y + rotHH <= 1.002f)

        // 4. Alignment with rotation respects edge safe margin and stays strictly inside canvas
        snapshot = ObjectAlignmentManager.alignObject(snapshot, stickerLayer.id, ObjectAlignmentAction.ALIGN_LEFT, docW, docH)
        val alignedInfo = ObjectTransformManager.getTransformInfo(snapshot, stickerLayer.id, docW, docH)!!
        val (aHW, _) = CanvasCoordinateMapper.computeRotatedAabbHalfNorm(
            alignedInfo.widthRatio, alignedInfo.heightRatio, alignedInfo.rotationDegrees, docW, docH
        )
        assertEquals(aHW + 0.02f, alignedInfo.x, 0.005f)
        assertTrue(alignedInfo.x - aHW >= 0f)
    }

    @Test
    fun partA_documentClipping_clipsCanvasAndExportArtworkToDocumentBounds() {
        // Test OverlayCanvasView strictly clips overlay artwork to imageRect even if an object sits on an edge
        val overlayView = OverlayCanvasView(context)
        val docW = 400
        val docH = 225
        val viewRect = RectF(50f, 50f, 350f, 218f) // doc sits inside 400x300 outer canvas
        val redShape = ShapeOverlayLayer(
            id = "shp_edge",
            type = ShapeType.RECTANGLE,
            x = 0.02f,
            y = 0.5f,
            widthRatio = 0.5f,
            heightRatio = 0.5f,
            fillColor = Color.RED,
            opacity = 1f
        )
        val unclippedSnapshot = EditorSnapshot(
            constrainToCanvas = false,
            shapeLayers = listOf(redShape),
            overlayOrder = listOf(redShape.id)
        )
        overlayView.setState(
            bounds = viewRect,
            newSnapshot = unclippedSnapshot,
            selectedId = null,
            showSelection = false,
            documentWidth = docW,
            documentHeight = docH
        )
        overlayView.measure(
            View.MeasureSpec.makeMeasureSpec(400, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(300, View.MeasureSpec.EXACTLY)
        )
        overlayView.layout(0, 0, 400, 300)

        val drawn = Bitmap.createBitmap(400, 300, Bitmap.Config.ARGB_8888)
        drawn.eraseColor(Color.WHITE)
        overlayView.draw(Canvas(drawn))

        // Outside the left edge of imageRect (x=25 < viewRect.left=50) must stay untouched WHITE
        assertEquals(Color.WHITE, drawn.getPixel(25, 134))
        // Inside imageRect where the shape overlaps (x=65, y=134) must draw RED
        assertEquals(Color.RED, drawn.getPixel(65, 134))
        drawn.recycle()

        // Also test full export/render pipeline respects exact document canvas size
        val blankDoc = ImageLoaderHelper.createBlankCanvasBitmap(640, 360, Color.DKGRAY)
        val rendered = ImageRenderPipeline.render(
            source = blankDoc,
            snapshot = unclippedSnapshot,
            includeCrop = true,
            context = context,
            includeOverlays = true
        )
        assertEquals(640, rendered.width)
        assertEquals(360, rendered.height)
        blankDoc.recycle()
        rendered.recycle()
    }

    @Test
    fun partA_pxprojRoundTrip_preservesBlurConstrainAndDocumentCoordinates() = runBlocking {
        val vm = EditorViewModel()
        vm.startBlankProject(
            context = context,
            config = com.pixora.studio.models.PixoraProjectConfig(
                projectName = "Boundary Test 16x9",
                canvasWidth = 1920,
                canvasHeight = 1080,
                backgroundColor = 0xFF101014.toInt(),
                isTransparentBackground = false
            )
        )
        val star = StickerLibraryRepository.findStickerById(context, "builtin_star")!!
        vm.selectTool(com.pixora.studio.models.EditorToolType.STICKERS)
        vm.addStickerLibraryAsset(context, star)
        vm.updateSelectedStickerBlur(14f)
        vm.setSelectedStickerBlendMode(LayerBlendMode.SCREEN)
        vm.nudgeSelectedSticker(0.15f, -0.10f)
        vm.closeActiveToolPanel(commit = true)

        vm.selectTool(com.pixora.studio.models.EditorToolType.TEXT)
        vm.addTextLayer("Corner Safe")
        vm.closeActiveToolPanel(commit = true)
        vm.moveOverlayLayer(vm.uiState.value.selectedOverlayLayerId!!, 0.99f, 0.99f)
        vm.finishOverlayDrag()

        val docBeforeSave = vm.buildProjectDocument(context)!!
        val savedSnap = docBeforeSave.snapshot
        assertTrue(savedSnap.constrainToCanvas)
        val stBefore = savedSnap.stickerLayers.first()
        assertEquals(14f, stBefore.blurRadius, 0.01f)
        assertEquals(LayerBlendMode.SCREEN, savedSnap.getLayerBlendMode(stBefore.id))

        val saveRes = PixoraProjectRepository.saveProjectToWorkspace(context, docBeforeSave, embedLocalAssets = true)
        assertTrue(saveRes.isSuccess)
        val savedFile = saveRes.getOrThrow()

        val loadRes = PixoraProjectRepository.loadProjectFromFile(context, savedFile)
        assertTrue(loadRes.isSuccess)
        val loadedDoc = loadRes.getOrThrow()
        assertEquals(1920, loadedDoc.canvasWidth)
        assertEquals(1080, loadedDoc.canvasHeight)
        assertTrue(loadedDoc.snapshot.constrainToCanvas)
        val stAfter = loadedDoc.snapshot.stickerLayers.first()
        assertEquals(stBefore.x, stAfter.x, 0.0005f)
        assertEquals(stBefore.y, stAfter.y, 0.0005f)
        assertEquals(14f, stAfter.blurRadius, 0.01f)
        assertEquals(LayerBlendMode.SCREEN, loadedDoc.snapshot.getLayerBlendMode(stAfter.id))
    }

    @Test
    @Config(qualifiers = "w320dp-h560dp-mdpi")
    fun partA_saveProjectDialog_responsiveAt320dpWithNoHorizontalButtonClipping() {
        val themedContext = ContextThemeWrapper(context, R.style.Theme_Pixora)
        val dlgBinding = DialogSaveProjectBinding.inflate(LayoutInflater.from(themedContext))
        dlgBinding.etSaveProjectName.setText("Long Commercial Poster Name Test")
        val density = themedContext.resources.displayMetrics.density
        val dialogWidthPx = (296f * density).toInt() // narrow alert dialog inside 320dp screen

        dlgBinding.root.measure(
            View.MeasureSpec.makeMeasureSpec(dialogWidthPx, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        )
        dlgBinding.root.layout(0, 0, dlgBinding.root.measuredWidth, dlgBinding.root.measuredHeight)

        val saveBtn = dlgBinding.btnSaveProjectConfirm
        val shareBtn = dlgBinding.btnSaveDialogShare
        val cancelBtn = dlgBinding.btnSaveProjectCancel

        listOf(saveBtn, shareBtn, cancelBtn).forEach { btn ->
            assertEquals(View.VISIBLE, btn.visibility)
            assertTrue("Button ${btn.text} width must be positive", btn.width > 0)
            assertTrue("Button ${btn.text} height must be >= 48dp", btn.height >= (48f * density).toInt() - 1)
            val loc = IntArray(2)
            btn.getLocationInWindow(loc)
            assertTrue("Button ${btn.text} must start >= 0", loc[0] >= 0)
            assertTrue(
                "Button ${btn.text} right (${loc[0] + btn.width}) must fit inside dialog ($dialogWidthPx)",
                loc[0] + btn.width <= dialogWidthPx
            )
        }
        assertFalse(
            "Save button must never extend beyond root width",
            saveBtn.right > dlgBinding.root.width
        )
    }

    @Test
    fun partB_stickerStudio_requestedCategoriesBlurAndNudgeAlignWorkEndToEnd() {
        // Verify every requested category/filter produces stickers
        val requestedCategoryIds = listOf(
            "emoji", "symbols", "decorative", "flowers", "hearts", "stars",
            "arrows", "frames", "borders", "light_effects", "neon",
            "gaming", "social_media", "abstract", "nature", "custom_collections"
        )
        requestedCategoryIds.forEach { catId ->
            val items = StickerLibraryRepository.searchStickers(context, categoryId = catId)
            assertTrue("Requested category $catId must contain stickers", items.isNotEmpty())
        }
        assertTrue(StickerLibraryRepository.searchStickers(context, tab = StickerFilterTab.POPULAR).isNotEmpty())
        assertTrue(StickerLibraryRepository.searchStickers(context, tab = StickerFilterTab.RECENTLY_ADDED).isNotEmpty())

        // Verify ViewModel nudge, align, blend mode, and blur render
        val vm = EditorViewModel()
        val neonArrow = StickerLibraryRepository.findStickerById(context, "builtin_arrow_neon")!!
        vm.addStickerLibraryAsset(context, neonArrow)
        val initialX = vm.uiState.value.selectedStickerLayer()!!.x

        vm.nudgeSelectedSticker(-0.05f, 0f)
        assertTrue(abs(vm.uiState.value.selectedStickerLayer()!!.x - (initialX - 0.05f)) < 0.01f)

        vm.alignSelectedSticker(ObjectAlignmentAction.CENTER_CANVAS)
        assertEquals(0.5f, vm.uiState.value.selectedStickerLayer()!!.x, 0.01f)
        assertEquals(0.5f, vm.uiState.value.selectedStickerLayer()!!.y, 0.01f)

        vm.updateSelectedStickerBlur(10f)
        vm.setSelectedStickerBlendMode(LayerBlendMode.MULTIPLY)
        val blurredLayer = vm.uiState.value.selectedStickerLayer()!!
        assertEquals(10f, blurredLayer.blurRadius, 0.01f)
        assertEquals(LayerBlendMode.MULTIPLY, vm.uiState.value.workingSnapshot.getLayerBlendMode(blurredLayer.id))

        val renderBmp = Bitmap.createBitmap(320, 320, Bitmap.Config.ARGB_8888)
        renderBmp.eraseColor(Color.TRANSPARENT)
        val box = StickerRenderer.drawStickerLayer(
            context = context,
            canvas = Canvas(renderBmp),
            imageRect = RectF(0f, 0f, 320f, 320f),
            layer = blurredLayer.copy(widthRatio = 0.5f, heightRatio = 0.5f),
            usePreviewCache = false
        )
        assertFalse(box.isEmpty)
        renderBmp.recycle()
    }
}
