package com.pixora.studio

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import com.pixora.studio.editors.background.BackgroundCatalog
import com.pixora.studio.editors.background.ScenicCategory
import com.pixora.studio.editors.stickers.StickerCatalog
import com.pixora.studio.editors.background.BackgroundAssetRenderer
import com.pixora.studio.managers.ColorStudioManager
import com.pixora.studio.managers.EditorSessionManager
import com.pixora.studio.exporting.ExportRenderer
import com.pixora.studio.rendering.ImageRenderPipeline
import com.pixora.studio.editors.layers.LayerOperationsManager
import com.pixora.studio.rendering.LayerThumbnailRenderer
import com.pixora.studio.editors.layers.LayerZOrderAction
import com.pixora.studio.storage.PixoraProjectRepository
import com.pixora.studio.models.BackgroundGradientStop
import com.pixora.studio.models.BackgroundGradientType
import com.pixora.studio.models.BackgroundMode
import com.pixora.studio.models.BackgroundScaleMode
import com.pixora.studio.models.BackgroundTextureConfig
import com.pixora.studio.models.EditorLayerItem
import com.pixora.studio.models.EditorSnapshot
import com.pixora.studio.models.ExportFormat
import com.pixora.studio.models.ExportScope
import com.pixora.studio.models.ExportSettings
import com.pixora.studio.models.ImageOverlayLayer
import com.pixora.studio.models.LayerLockMode
import com.pixora.studio.models.PixoraCanvasPreset
import com.pixora.studio.models.PixoraProjectConfig
import com.pixora.studio.models.ShapeType
import com.pixora.studio.editors.EditorViewModel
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
class Phase06LayerAndBackgroundStudioTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        context.getSharedPreferences("pixora_color_studio", Context.MODE_PRIVATE)
            .edit().clear().commit()
        BackgroundAssetRenderer.clearCache()
        LayerThumbnailRenderer.clearCache()
        EditorSessionManager.clear()
    }

    @After
    fun tearDown() {
        BackgroundAssetRenderer.clearCache()
        LayerThumbnailRenderer.clearCache()
        EditorSessionManager.clear()
        File(context.cacheDir, "phase06_test").deleteRecursively()
        File(context.filesDir, "pixora_projects").deleteRecursively()
    }

    private fun startBlankVm(
        w: Int = 512,
        h: Int = 512,
        bgColor: Int = Color.TRANSPARENT,
        transparent: Boolean = true
    ): EditorViewModel {
        val vm = EditorViewModel()
        vm.startBlankProject(
            context,
            PixoraProjectConfig(
                projectName = "Phase06 Test",
                canvasWidth = w,
                canvasHeight = h,
                preset = PixoraCanvasPreset.SQUARE_1_1,
                backgroundColor = bgColor,
                isTransparentBackground = transparent
            )
        )
        return vm
    }

    private fun drainMainLooper() {
        val shadow = shadowOf(Looper.getMainLooper())
        repeat(10) {
            shadow.idleFor(Duration.ofMillis(120))
        }
    }

    private fun addImagesAndWait(vm: EditorViewModel, files: List<File>) {
        var done = false
        val beforeCount = vm.uiState.value.workingSnapshot.imageOverlays.size
        vm.addMultipleImageOverlayLayers(context, files.map { android.net.Uri.fromFile(it) }) {
            done = true
        }
        val deadline = System.currentTimeMillis() + 6000L
        while ((!done || vm.uiState.value.workingSnapshot.imageOverlays.size < beforeCount + files.size) &&
            System.currentTimeMillis() < deadline
        ) {
            Thread.sleep(20)
            drainMainLooper()
        }
        drainMainLooper()
    }

    private fun createSolidPngFile(name: String, color: Int, w: Int = 120, h: Int = 120): File {
        val dir = File(context.cacheDir, "phase06_test").apply { mkdirs() }
        val file = File(dir, name)
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        Canvas(bmp).drawColor(color)
        FileOutputStream(file).use { out ->
            bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
        }
        bmp.recycle()
        return file
    }

    private fun createSubjectWithSolidBgPngFile(name: String, bgColor: Int, fgColor: Int): File {
        val dir = File(context.cacheDir, "phase06_test").apply { mkdirs() }
        val file = File(dir, name)
        val bmp = Bitmap.createBitmap(160, 160, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.drawColor(bgColor)
        val p = Paint().apply { color = fgColor }
        canvas.drawCircle(80f, 80f, 40f, p)
        FileOutputStream(file).use { out ->
            bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
        }
        bmp.recycle()
        return file
    }

    private fun sampleBitmapDigest(bmp: Bitmap): Long {
        var acc = 0L
        val stepX = (bmp.width / 8).coerceAtLeast(1)
        val stepY = (bmp.height / 8).coerceAtLeast(1)
        var y = 0
        while (y < bmp.height) {
            var x = 0
            while (x < bmp.width) {
                acc = acc * 31L + bmp.getPixel(x, y).toLong()
                x += stepX
            }
            y += stepY
        }
        return acc
    }

    // -------------------------------------------------------------------------
    // PART A — ADVANCED VISUAL LAYER MANAGER
    // -------------------------------------------------------------------------

    @Test
    fun visualLayerManager_generatesDistinctThumbnailsAndExcludesBackgroundLayer() {
        val vm = startBlankVm()
        val imgFile = createSolidPngFile("photo_a.png", Color.RED)
        addImagesAndWait(vm, listOf(imgFile))

        vm.createNewTextLayer("Hero Title")
        vm.addShapeLayer(ShapeType.STAR)
        vm.addSticker(StickerCatalog.getStickers().first())
        drainMainLooper()

        val snap = vm.uiState.value.workingSnapshot
        val items = snap.buildOrderedLayers(512, 512, includeBackgroundLayer = false)

        // Canvas background MUST NOT appear in the layer manager list
        assertFalse(items.any { it is EditorLayerItem.BackgroundLayer })
        assertEquals(4, items.size)

        // Generate real 96x96 thumbnails and verify every object type produces a distinct visual bitmap
        val digests = items.map { item ->
            val thumb = LayerThumbnailRenderer.getOrRenderThumbnail(context, item, snap, sizePx = 96)
            assertEquals(96, thumb.width)
            assertEquals(96, thumb.height)
            sampleBitmapDigest(thumb)
        }.toSet()
        assertEquals("Each distinct layer type must render a distinct visual thumbnail", 4, digests.size)
    }

    @Test
    fun visualLayerManager_sequentialAutoNamingAndNonDestructiveRename() {
        val vm = startBlankVm()
        val f1 = createSolidPngFile("p1.png", Color.BLUE)
        val f2 = createSolidPngFile("p2.png", Color.GREEN)
        addImagesAndWait(vm, listOf(f1, f2))

        vm.addShapeLayer(ShapeType.RECTANGLE)
        vm.addShapeLayer(ShapeType.CIRCLE)
        val stickerAsset = StickerCatalog.getStickers().first()
        vm.addSticker(stickerAsset)
        vm.addSticker(stickerAsset)
        val txt = vm.createNewTextLayer("Summer Vibes")!!

        val snap = vm.uiState.value.workingSnapshot
        assertEquals(2, snap.imageOverlays.size)
        assertTrue(snap.imageOverlays[0].customName!!.startsWith("p1"))
        assertTrue(snap.imageOverlays[1].customName!!.startsWith("p2"))
        assertTrue(snap.shapeLayers[0].customName!!.startsWith("Shape"))
        assertTrue(snap.shapeLayers[1].customName!!.startsWith("Shape"))
        assertTrue(snap.stickerLayers[0].customName!!.startsWith("Sticker —"))
        assertTrue(snap.stickerLayers[1].customName!!.endsWith("02"))

        // Manual rename must NOT modify the text layer's actual canvas text content
        val txtItem = snap.buildOrderedLayers(512, 512, includeBackgroundLayer = false)
            .first { it.id == txt.id }
        vm.renameLayer(txtItem, "Headline Banner")
        val updatedTxt = vm.uiState.value.workingSnapshot.findTextLayer(txt.id)!!
        assertEquals("Headline Banner", updatedTxt.customName)
        assertEquals("Summer Vibes", updatedTxt.text)
    }

    @Test
    fun visualLayerManager_singleDeleteLeavesMultiSelectedSiblingsIntactAndUndoRestores() {
        val vm = startBlankVm()
        vm.createNewTextLayer("One")
        vm.createNewTextLayer("Two")
        vm.createNewTextLayer("Three")
        vm.addShapeLayer(ShapeType.CIRCLE)
        vm.addSticker(StickerCatalog.getStickers().first())

        val allIds = vm.uiState.value.workingSnapshot.effectiveOverlayOrder()
        assertEquals(5, allIds.size)

        // Multi-select 3 layers simultaneously
        vm.setMultiSelectedLayerIds(setOf(allIds[0], allIds[1], allIds[2]))

        // Single delete of ONLY allIds[1] (simulating "Delete Only This Layer")
        vm.deleteLayerById(allIds[1])
        val afterSingle = vm.uiState.value.workingSnapshot
        assertNull(afterSingle.findTextLayer(allIds[1]))
        assertNotNull(afterSingle.findTextLayer(allIds[0]))
        assertNotNull(afterSingle.findTextLayer(allIds[2]))
        assertEquals(4, afterSingle.effectiveOverlayOrder().size)

        // Undo restores the deleted layer cleanly
        vm.undo()
        assertEquals(5, vm.uiState.value.workingSnapshot.effectiveOverlayOrder().size)
        assertNotNull(vm.uiState.value.workingSnapshot.findTextLayer(allIds[1]))

        // Batch delete removes selected IDs cleanly
        vm.setMultiSelectedLayerIds(setOf(allIds[0], allIds[2]))
        vm.deleteSelectedLayersBatch()
        val afterBatch = vm.uiState.value.workingSnapshot
        assertNull(afterBatch.findTextLayer(allIds[0]))
        assertNull(afterBatch.findTextLayer(allIds[2]))
        assertEquals(3, afterBatch.effectiveOverlayOrder().size)
    }

    @Test
    fun visualLayerManager_selectionSyncLockHideDuplicateZOrderAndGroup() {
        val vm = startBlankVm()
        val t1 = vm.createNewTextLayer("Layer A")!!
        val t2 = vm.createNewTextLayer("Layer B")!!

        // Select Layer A from panel -> syncs canvas selection without touching background
        val itemA = vm.uiState.value.workingSnapshot.buildOrderedLayers(512, 512, includeBackgroundLayer = false)
            .first { it.id == t1.id }
        vm.selectLayerFromPanel(itemA)
        assertEquals(t1.id, vm.uiState.value.selectedOverlayLayerId)
        assertEquals(BackgroundMode.TRANSPARENT, vm.uiState.value.workingSnapshot.background.mode)

        // Duplicate, lock, hide, Z-order
        vm.duplicateLayerById(t1.id)
        assertEquals(3, vm.uiState.value.workingSnapshot.textLayers.size)

        vm.setLayerLockMode(t2.id, LayerLockMode.EDIT)
        assertEquals(LayerLockMode.EDIT, vm.uiState.value.workingSnapshot.getOverlayLockMode(t2.id))

        vm.toggleLayerVisibility(itemA)
        assertFalse(vm.uiState.value.workingSnapshot.findTextLayer(t1.id)!!.isVisible)

        vm.moveLayerZOrder(t1.id, LayerZOrderAction.BRING_TO_FRONT)
        assertEquals(t1.id, vm.uiState.value.workingSnapshot.effectiveOverlayOrder().last())

        // Group preserves editable children inside group thumbnail & tree
        vm.setMultiSelectedLayerIds(setOf(t1.id, t2.id))
        vm.groupSelectedLayers()
        val snapWithGroup = vm.uiState.value.workingSnapshot
        assertEquals(1, snapWithGroup.groups.size)
        val groupItem = snapWithGroup.buildOrderedLayers(512, 512, includeBackgroundLayer = false)
            .first { it is EditorLayerItem.GroupLayer }
        val groupThumb = LayerThumbnailRenderer.getOrRenderThumbnail(context, groupItem, snapWithGroup, 96)
        assertEquals(96, groupThumb.width)
    }

    // -------------------------------------------------------------------------
    // PARTS B, C, D — PROFESSIONAL BACKGROUND STUDIO
    // -------------------------------------------------------------------------

    @Test
    fun backgroundStudio_multiStopGradientsScenicCategoriesAndTexturesRenderDistinctly() {
        val base = Bitmap.createBitmap(240, 240, Bitmap.Config.ARGB_8888)

        // Verify all 7 scenic categories exist in BackgroundCatalog and decode/render cleanly
        val expectedCategories = listOf(
            ScenicCategory.NATURE,
            ScenicCategory.VILLAGE,
            ScenicCategory.CITY,
            ScenicCategory.FOREST,
            ScenicCategory.LANDSCAPE,
            ScenicCategory.SKY_CLOUDS,
            ScenicCategory.BEACH_SEA
        )
        expectedCategories.forEach { cat ->
            val assets = BackgroundCatalog.filterScenes(cat)
            assertTrue("Expected assets for category $cat", assets.isNotEmpty())
            val bmp = BackgroundAssetRenderer.getOrRenderAssetBitmap(context, assets.first().id, 240, 240)
            assertNotNull("Expected rendered bitmap for ${assets.first().id}", bmp)
            assertTrue(bmp!!.width > 0 && bmp.height > 0)
        }

        // Verify all 7 procedural textures render distinctly
        assertEquals(7, BackgroundCatalog.textureAssets.size)
        val texDigests = BackgroundCatalog.textureAssets.map { tex ->
            val texBmp = BackgroundAssetRenderer.getOrRenderAssetBitmap(context, tex.id, 240, 240)
            assertNotNull(texBmp)
            sampleBitmapDigest(texBmp!!)
        }.toSet()
        assertEquals(7, texDigests.size)

        // Multi-stop Linear vs Radial vs Angular gradients render distinct images
        val stops = listOf(
            BackgroundGradientStop(Color.RED, 0f),
            BackgroundGradientStop(Color.YELLOW, 0.5f),
            BackgroundGradientStop(Color.BLUE, 1f)
        )
        val linearSnap = EditorSnapshot().copy(
            background = com.pixora.studio.models.BackgroundState(
                mode = BackgroundMode.GRADIENT,
                useCustomGradient = true,
                gradientType = BackgroundGradientType.LINEAR,
                gradientStops = stops,
                customGradientAngle = 35f
            )
        )
        val radialSnap = linearSnap.copy(
            background = linearSnap.background.copy(gradientType = BackgroundGradientType.RADIAL)
        )
        val angularSnap = linearSnap.copy(
            background = linearSnap.background.copy(gradientType = BackgroundGradientType.ANGULAR)
        )
        val linBmp = ImageRenderPipeline.render(base, linearSnap, context = context, includeOverlays = false)
        val radBmp = ImageRenderPipeline.render(base, radialSnap, context = context, includeOverlays = false)
        val angBmp = ImageRenderPipeline.render(base, angularSnap, context = context, includeOverlays = false)

        assertNotEquals(sampleBitmapDigest(linBmp), sampleBitmapDigest(radBmp))
        assertNotEquals(sampleBitmapDigest(radBmp), sampleBitmapDigest(angBmp))

        // Texture transform + tint changes rendered background
        val texSnap = EditorSnapshot().copy(
            background = com.pixora.studio.models.BackgroundState(
                mode = BackgroundMode.SOLID,
                solidColor = Color.WHITE,
                textureConfig = BackgroundTextureConfig(
                    textureId = "tex_subtle_grid",
                    scale = 1.6f,
                    offsetX = 0.2f,
                    offsetY = -0.15f,
                    rotationDegrees = 25f,
                    opacity = 0.85f,
                    tintColor = Color.MAGENTA
                )
            )
        )
        val texOut = ImageRenderPipeline.render(base, texSnap, context = context, includeOverlays = false)
        assertNotEquals(Color.WHITE, texOut.getPixel(120, 120))
    }

    @Test
    fun backgroundStudio_imageFramingAndBackgroundOnlyBlurLeaveForegroundSharp() {
        val vm = startBlankVm(w = 320, h = 320, transparent = false, bgColor = Color.BLACK)
        // Add a crisp red foreground overlay box in center
        val fgFile = createSolidPngFile("fg_box.png", Color.RED, 100, 100)
        addImagesAndWait(vm, listOf(fgFile))

        // Apply scenic background with FIT/FILL + framing + blur
        val scene = BackgroundCatalog.scenicAssets.first { it.category == ScenicCategory.NATURE }
        vm.setBackgroundSceneOrTextureAsset(context, scene)
        vm.updateBackgroundState(immediate = true) {
            it.copy(
                scaleMode = BackgroundScaleMode.FILL,
                imageZoom = 1.35f,
                imageBrightness = 12f,
                imageContrast = 15f
            )
        }
        vm.updateBackgroundBlur(18f, immediate = true)
        drainMainLooper()

        assertEquals(18f, vm.uiState.value.workingSnapshot.background.blurRadius, 0.01f)

        val base = Bitmap.createBitmap(320, 320, Bitmap.Config.ARGB_8888)
        val renderedBlurred = ImageRenderPipeline.render(
            base,
            vm.uiState.value.workingSnapshot,
            context = context,
            includeOverlays = true
        )
        // Foreground overlay center must remain crisp bright red (not blurred out with green meadow)
        val centerPixel = renderedBlurred.getPixel(160, 160)
        assertTrue("Foreground center should stay crisp red", Color.red(centerPixel) > 220 && Color.green(centerPixel) < 40)

        // Reset blur works cleanly
        vm.resetBackgroundBlur()
        assertEquals(0f, vm.uiState.value.workingSnapshot.background.blurRadius, 0.01f)
    }

    @Test
    fun backgroundStudio_saveAndApplyCustomBackgroundPresetsAndFavoriteColors() {
        ColorStudioManager.toggleFavoriteColor(context, 0xFF00BFA5.toInt())
        assertTrue(ColorStudioManager.isFavoriteColor(context, 0xFF00BFA5.toInt()))

        val vm = startBlankVm()
        val stops = listOf(
            BackgroundGradientStop(0xFF1A237E.toInt(), 0f),
            BackgroundGradientStop(0xFFE91E63.toInt(), 1f)
        )
        vm.setBackgroundGradientConfig(BackgroundGradientType.RADIAL, stops, angleDegrees = 0f, centerX = 0.35f, centerY = 0.65f, scale = 1.4f)
        vm.updateBackgroundBlur(9f, immediate = true)

        val saved = vm.saveCurrentBackgroundPreset(context, "Midnight Radial")
        assertNotNull(saved)

        // Switch away to transparent, then apply saved preset back
        vm.setBackgroundTransparent()
        assertTrue(vm.uiState.value.workingSnapshot.background.isTransparent())

        vm.applySavedBackgroundPreset(saved!!)
        val restored = vm.uiState.value.workingSnapshot.background
        assertEquals(BackgroundMode.GRADIENT, restored.mode)
        assertEquals(BackgroundGradientType.RADIAL, restored.gradientType)
        assertEquals(9f, restored.blurRadius, 0.01f)
        assertEquals(0.35f, restored.gradientCenterX, 0.01f)
    }

    // -------------------------------------------------------------------------
    // PARTS E, F, G, H — PHOTO BG REPLACE, EXPORT ALPHA/JPEG, SERIALIZATION, UNDO
    // -------------------------------------------------------------------------

    @Test
    fun photoBgReplacement_updatesOnlyTargetLayerAndPreservesOtherLayers() {
        val vm = startBlankVm(w = 400, h = 400)
        val photoFile = createSubjectWithSolidBgPngFile("portrait.png", Color.GREEN, Color.BLUE)
        val sticker = StickerCatalog.getStickers().first()
        addImagesAndWait(vm, listOf(photoFile))
        vm.addSticker(sticker)
        drainMainLooper()

        val snapBefore = vm.uiState.value.workingSnapshot
        val photoLayerId = snapBefore.imageOverlays.first().id
        val stickerId = snapBefore.stickerLayers.first().id

        // Simulate isolated cutout PNG produced by CustomBgRemoverActivity for ONLY photoLayerId
        val cutoutFile = createSubjectWithSolidBgPngFile("cutout_portrait.png", Color.TRANSPARENT, Color.BLUE)
        assertTrue(vm.applyCustomBgRemoverResult(photoLayerId, cutoutFile.absolutePath))

        // Replace backdrop with City night scene
        val cityScene = BackgroundCatalog.scenicAssets.first { it.category == ScenicCategory.CITY }
        vm.setBackgroundSceneOrTextureAsset(context, cityScene)
        drainMainLooper()

        val snapAfter = vm.uiState.value.workingSnapshot
        assertEquals(cutoutFile.absolutePath, snapAfter.findImageOverlay(photoLayerId)!!.cachedImagePath)
        assertNotNull(snapAfter.findStickerLayer(stickerId))
        assertEquals(cityScene.id, snapAfter.background.builtinAssetId)
    }

    @Test
    fun exportTransparencyAndJpegFallbackPlusProjectSerializationRoundTrip() {
        val vm = startBlankVm(w = 300, h = 300, transparent = true)
        vm.addShapeLayer(ShapeType.CIRCLE)
        drainMainLooper()

        val sourceBmp = Bitmap.createBitmap(300, 300, Bitmap.Config.ARGB_8888)
        val snap = vm.uiState.value.workingSnapshot

        // 1. PNG preserves transparent corner alpha = 0
        val pngFrame = ExportRenderer.renderFromSourceBitmap(
            context = context,
            sourceBitmap = sourceBmp,
            snapshot = snap,
            settings = ExportSettings(
                format = ExportFormat.PNG,
                scope = ExportScope.CANVAS,
                preserveTransparency = true
            ),
            fullCanvasW = 300,
            fullCanvasH = 300,
            isPreviewOnly = false
        )
        assertEquals("PNG transparent canvas corner must have alpha = 0", 0, Color.alpha(pngFrame.bitmap.getPixel(5, 5)))

        // 2. JPEG applies user-selected fallback solid color on transparent canvas
        val jpgFrame = ExportRenderer.renderFromSourceBitmap(
            context = context,
            sourceBitmap = sourceBmp,
            snapshot = snap,
            settings = ExportSettings(
                format = ExportFormat.JPG,
                scope = ExportScope.CANVAS,
                preserveTransparency = false,
                solidBackgroundFallbackColor = Color.CYAN
            ),
            fullCanvasW = 300,
            fullCanvasH = 300,
            isPreviewOnly = false
        )
        val jpgCorner = jpgFrame.bitmap.getPixel(5, 5)
        assertEquals(255, Color.alpha(jpgCorner))
        assertEquals(Color.CYAN, jpgCorner)

        // 3. Serialization (.pxproj) round-trip preserves Phase 06 BackgroundState & custom layer names
        vm.setBackgroundSceneOrTextureAsset(context, BackgroundCatalog.textureAssets.first())
        vm.updateBackgroundTexture(immediate = true) {
            it.copy(scale = 1.75f, rotationDegrees = 40f, tintColor = Color.YELLOW)
        }
        vm.updateBackgroundBlur(11f, immediate = true)
        val shapeItem = vm.uiState.value.workingSnapshot.buildOrderedLayers(300, 300, includeBackgroundLayer = false).first()
        vm.renameLayer(shapeItem, "Badge Circle")

        val projectDoc = vm.buildProjectDocument(context)!!
        val outPxProj = File(context.cacheDir, "phase06_test/roundtrip.pxproj").apply { parentFile?.mkdirs() }
        val saveRes = kotlinx.coroutines.runBlocking {
            PixoraProjectRepository.saveProjectToUri(context, android.net.Uri.fromFile(outPxProj), projectDoc)
        }
        assertTrue(saveRes.isSuccess)

        val loadRes = kotlinx.coroutines.runBlocking {
            PixoraProjectRepository.loadProjectFromFile(context, outPxProj)
        }
        assertTrue(loadRes.isSuccess)
        val loadedDoc = loadRes.getOrThrow()
        assertEquals(1.75f, loadedDoc.snapshot.background.textureConfig!!.scale, 0.01f)
        assertEquals(11f, loadedDoc.snapshot.background.blurRadius, 0.01f)
        assertEquals("Badge Circle", loadedDoc.snapshot.shapeLayers.first().customName)
    }
}
