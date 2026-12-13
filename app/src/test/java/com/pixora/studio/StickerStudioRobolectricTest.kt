package com.pixora.studio

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import androidx.test.core.app.ApplicationProvider
import com.pixora.studio.editors.stickers.StickerLibraryRepository
import com.pixora.studio.managers.EditorHistoryManager
import com.pixora.studio.exporting.ExportRenderer
import com.pixora.studio.editors.layers.LayerOperationsManager
import com.pixora.studio.editors.canvas.ObjectTransformManager
import com.pixora.studio.editors.stickers.StickerAssetDecoder
import com.pixora.studio.editors.stickers.StickerRenderer
import com.pixora.studio.models.EditorSnapshot
import com.pixora.studio.models.ExportAspectPolicy
import com.pixora.studio.models.ExportFormat
import com.pixora.studio.models.ExportSettings
import com.pixora.studio.models.LayerLockMode
import com.pixora.studio.models.ShapeEmbossMode
import com.pixora.studio.models.ShapeEmbossStyle
import com.pixora.studio.models.ShapeGlowStyle
import com.pixora.studio.models.StickerFilterTab
import com.pixora.studio.models.StickerFormat
import com.pixora.studio.models.StickerOverlayLayer
import com.pixora.studio.models.Text3DStyle
import com.pixora.studio.models.TextOutlineStyle
import com.pixora.studio.models.TextShadowStyle
import com.pixora.studio.editors.EditorViewModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayOutputStream
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class StickerStudioRobolectricTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        context.getSharedPreferences("pixora_sticker_studio", Context.MODE_PRIVATE)
            .edit().clear().commit()
        StickerLibraryRepository.resetForTest(context)
    }

    @Test
    fun catalog_loadsAll24CategoriesAndSupportsSearchAndFilters() {
        val categories = StickerLibraryRepository.getCategories(context)
        assertEquals(24, categories.size)
        val expectedIds = setOf(
            "gaming", "dragons", "wings", "fire", "lightning",
            "neon", "flowers", "hearts", "stars", "crowns",
            "smoke", "light_effects", "abstract", "3d_elements", "decorative_borders",
            "social_media", "emoji", "symbols", "frames", "custom_collections",
            "arrows", "decorative", "borders", "nature"
        )
        assertEquals(expectedIds, categories.map { it.id }.toSet())

        // Every category has at least 1 sticker asset resolving to a drawable
        categories.forEach { cat ->
            val items = StickerLibraryRepository.searchStickers(context, categoryId = cat.id)
            assertTrue("Category ${cat.id} should have >= 1 sticker", items.isNotEmpty())
            items.forEach { item ->
                assertTrue(item.drawableRes != 0 || item.filePath != null)
            }
        }

        // Popular & Recently Added tabs work cleanly
        val popular = StickerLibraryRepository.searchStickers(context, tab = StickerFilterTab.POPULAR)
        assertTrue(popular.isNotEmpty())
        val recentAdded = StickerLibraryRepository.searchStickers(context, tab = StickerFilterTab.RECENTLY_ADDED)
        assertTrue(recentAdded.isNotEmpty())

        // Search by name, tag, and category name
        val dragonHits = StickerLibraryRepository.searchStickers(context, query = "dragon")
        assertTrue(dragonHits.any { it.categoryId == "dragons" })

        val cyberpunkHits = StickerLibraryRepository.searchStickers(context, query = "cyberpunk")
        assertTrue(cyberpunkHits.any { it.id == "builtin_neon_eye" })

        val emptyHits = StickerLibraryRepository.searchStickers(context, query = "zzznomatch999")
        assertTrue(emptyHits.isEmpty())
        assertTrue(StickerLibraryRepository.getSearchSuggestions(context).isNotEmpty())
    }

    @Test
    fun import_validatesPngWebpJpegSvgPreservesAlphaAndRejectsFakeFiles() {
        val tempDir = File(context.cacheDir, "sticker_test_inputs").apply { mkdirs() }

        // 1. Transparent PNG (transparent corner, opaque center circle)
        val alphaBmp = Bitmap.createBitmap(120, 80, Bitmap.Config.ARGB_8888)
        alphaBmp.eraseColor(Color.TRANSPARENT)
        val canvas = Canvas(alphaBmp)
        canvas.drawCircle(60f, 40f, 24f, Paint().apply { color = Color.MAGENTA })
        val pngFile = File(tempDir, "badge_alpha.png")
        pngFile.outputStream().use { alphaBmp.compress(Bitmap.CompressFormat.PNG, 100, it) }

        val pngResult = StickerLibraryRepository.importStickerFromFile(context, pngFile)
        assertTrue(pngResult.isSuccess)
        val pngAsset = pngResult.getOrThrow()
        assertEquals(StickerFormat.PNG, pngAsset.format)
        assertTrue(pngAsset.hasTransparency)
        assertEquals(120, pngAsset.widthPx)
        assertEquals(80, pngAsset.heightPx)
        assertNotNull(pngAsset.thumbnailPath)
        assertTrue(File(pngAsset.thumbnailPath!!).exists())

        // Verify decoded imported PNG keeps corner transparent (alpha == 0) & center opaque
        val decodedPng = StickerAssetDecoder.decodeStickerBitmap(
            context, pngAsset.filePath, 0, pngAsset.format, 120, 80, allowCache = false
        )!!
        assertEquals(0, Color.alpha(decodedPng.getPixel(2, 2)))
        assertTrue(Color.alpha(decodedPng.getPixel(60, 40)) > 200)
        decodedPng.recycle()

        // 2. WEBP
        val webpFile = File(tempDir, "star_badge.webp")
        webpFile.outputStream().use { alphaBmp.compress(Bitmap.CompressFormat.WEBP_LOSSLESS, 100, it) }
        val webpRes = StickerLibraryRepository.importStickerFromFile(context, webpFile)
        assertTrue(webpRes.isSuccess)
        assertEquals(StickerFormat.WEBP, webpRes.getOrThrow().format)

        // 3. JPEG
        val jpgFile = File(tempDir, "photo_sticker.jpg")
        jpgFile.outputStream().use { alphaBmp.compress(Bitmap.CompressFormat.JPEG, 90, it) }
        alphaBmp.recycle()
        val jpgRes = StickerLibraryRepository.importStickerFromFile(context, jpgFile)
        assertTrue(jpgRes.isSuccess)
        assertEquals(StickerFormat.JPEG, jpgRes.getOrThrow().format)

        // 4. SVG
        val svgFile = File(tempDir, "vector_star.svg")
        svgFile.writeText(
            """<svg xmlns="http://www.w3.org/2000/svg" width="128" height="128" viewBox="0 0 128 128">
               <circle cx="64" cy="64" r="44" fill="#00E5FF"/>
               </svg>"""
        )
        val svgRes = StickerLibraryRepository.importStickerFromFile(context, svgFile)
        assertTrue(svgRes.isSuccess)
        val svgAsset = svgRes.getOrThrow()
        assertEquals(StickerFormat.SVG, svgAsset.format)
        assertTrue(svgAsset.hasTransparency)
        val decodedSvg = StickerAssetDecoder.decodeStickerBitmap(
            context, svgAsset.filePath, 0, StickerFormat.SVG, 128, 128, allowCache = false
        )!!
        assertEquals(0, Color.alpha(decodedSvg.getPixel(2, 2)))
        assertTrue(Color.alpha(decodedSvg.getPixel(64, 64)) > 200)
        decodedSvg.recycle()

        // 5. Renamed plain text file disguised as .png MUST be strictly rejected
        val fakePng = File(tempDir, "not_actually_image.png")
        fakePng.writeText("Hello this is plain text masquerading as a PNG file")
        val fakeRes = StickerLibraryRepository.importStickerFromFile(context, fakePng)
        assertTrue(fakeRes.isFailure)

        // 6. Rename & Delete imported sticker
        assertTrue(StickerLibraryRepository.renameImportedSticker(context, pngAsset.id, "Neon Circle"))
        assertEquals("Neon Circle", StickerLibraryRepository.findStickerById(context, pngAsset.id)?.name)
        assertTrue(StickerLibraryRepository.deleteImportedSticker(context, pngAsset.id))
        assertNull(StickerLibraryRepository.findStickerById(context, pngAsset.id))
    }

    @Test
    fun favoritesRecentsAndPacks_persistAcrossSimulatedRestart() {
        val star = StickerLibraryRepository.findStickerById(context, "builtin_star")!!
        val crown = StickerLibraryRepository.findStickerById(context, "builtin_crown")!!
        val flame = StickerLibraryRepository.findStickerById(context, "builtin_fire")!!

        assertTrue(StickerLibraryRepository.toggleFavorite(context, star.id))
        assertTrue(StickerLibraryRepository.toggleFavorite(context, crown.id))
        StickerLibraryRepository.recordUsage(context, flame.id)
        StickerLibraryRepository.recordUsage(context, star.id)
        StickerLibraryRepository.recordUsage(context, star.id)

        val pack = StickerLibraryRepository.createPack(context, "Esports FX", listOf(flame.id, star.id))!!
        assertTrue(StickerLibraryRepository.addStickerToPack(context, pack.id, crown.id))
        assertTrue(StickerLibraryRepository.moveStickerInPack(context, pack.id, crown.id, -1))
        val reordered = StickerLibraryRepository.getPackById(context, pack.id)!!
        assertEquals(listOf(flame.id, crown.id, star.id), reordered.stickerIds)

        val dupPack = StickerLibraryRepository.duplicatePack(context, pack.id)!!
        assertTrue(StickerLibraryRepository.renamePack(context, dupPack.id, "Royals FX"))
        assertTrue(StickerLibraryRepository.removeStickerFromPack(context, dupPack.id, flame.id))

        // Search by pack name finds pack stickers
        val packSearch = StickerLibraryRepository.searchStickers(context, query = "Royals FX")
        assertTrue(packSearch.any { it.id == crown.id })

        // Simulate complete cold app restart
        StickerLibraryRepository.resetForTest(context)

        val favs = StickerLibraryRepository.getFavorites(context).map { it.id }
        assertTrue(star.id in favs && crown.id in favs)
        val recents = StickerLibraryRepository.getRecentlyUsed(context).map { it.id }
        assertEquals(star.id, recents.first())
        assertEquals(2, StickerLibraryRepository.getUsageCount(context, star.id))

        val loadedPack = StickerLibraryRepository.getPackById(context, pack.id)!!
        assertEquals(listOf(flame.id, crown.id, star.id), loadedPack.stickerIds)
        val loadedDup = StickerLibraryRepository.getPackById(context, dupPack.id)!!
        assertEquals("Royals FX", loadedDup.name)
        assertEquals(setOf(star.id, crown.id), loadedDup.stickerIds.toSet())

        // Delete pack persists
        assertTrue(StickerLibraryRepository.deletePack(context, pack.id))
        StickerLibraryRepository.resetForTest(context)
        assertNull(StickerLibraryRepository.getPackById(context, pack.id))
    }

    @Test
    fun canvasIntegration_effectsFlipsLockDuplicateUndoRedoMergeAndExport() {
        val vm = EditorViewModel()
        val tempFile = File(context.cacheDir, "sticker_svg_canvas.svg")
        tempFile.writeText(
            """<svg xmlns="http://www.w3.org/2000/svg" width="120" height="60" viewBox="0 0 120 60">
               <rect x="10" y="10" width="100" height="40" rx="12" fill="#FF525A"/>
               </svg>"""
        )
        val importedSvg = StickerLibraryRepository.importStickerFromFile(context, tempFile).getOrThrow()

        // 1. Add sticker to ViewModel & check non-square aspect preserved
        vm.addStickerLibraryAsset(context, importedSvg)
        var layer = vm.uiState.value.selectedStickerLayer()!!
        assertEquals("sticker svg canvas", layer.customName)
        assertTrue(layer.widthRatio > layer.heightRatio)

        // 2. Flip H & V, Shadow, Glow, Outline, Emboss, 3D, Opacity
        vm.toggleSelectedStickerFlipH()
        vm.toggleSelectedStickerFlipV()
        vm.updateSelectedStickerOpacity(85f)
        vm.updateSelectedStickerShadow { it.copy(enabled = true, blurRadius = 10f, distance = 8f) }
        vm.updateSelectedStickerGlow { it.copy(outerEnabled = true, outerColor = Color.CYAN, outerRadius = 14f) }
        vm.updateSelectedStickerOutline { it.copy(enabled = true, colorInt = Color.WHITE, width = 5f) }
        vm.updateSelectedStickerEmboss { it.copy(mode = ShapeEmbossMode.BEVEL, depth = 6f) }
        vm.updateSelectedSticker3D { it.copy(enabled = true, depth = 10f, colorInt = Color.BLUE) }

        layer = vm.uiState.value.selectedStickerLayer()!!
        assertTrue(layer.flipHorizontal && layer.flipVertical)
        assertEquals(0.85f, layer.opacity, 0.01f)
        assertTrue(layer.shadow.enabled && layer.glow.outerEnabled && layer.outline.enabled)
        assertEquals(ShapeEmbossMode.BEVEL, layer.emboss.mode)
        assertTrue(layer.extrusion3d.enabled)

        // 3. Resize & Rotate via ObjectTransformManager
        val resizedSnap = ObjectTransformManager.resizeObjectByFactors(vm.uiState.value.workingSnapshot, layer.id, 1.25f, 1.25f)
        assertTrue(resizedSnap.findStickerLayer(layer.id)!!.widthRatio > layer.widthRatio)
        val rotatedSnap = ObjectTransformManager.setObjectRotation(resizedSnap, layer.id, 35f)
        assertEquals(35f, rotatedSnap.findStickerLayer(layer.id)!!.rotationDegrees, 0.01f)

        // 4. Lock blocks move/transform/edit
        vm.toggleSelectedStickerLock()
        val lockedId = vm.uiState.value.selectedOverlayLayerId!!
        val lockedSnap = vm.uiState.value.workingSnapshot
        assertTrue(lockedSnap.getOverlayLockMode(lockedId).blocksTransform())
        val afterBlockedMove = ObjectTransformManager.moveObject(lockedSnap, lockedId, 0.1f, 0.1f)
        assertEquals(lockedSnap.findStickerLayer(lockedId)!!.x, afterBlockedMove.findStickerLayer(lockedId)!!.x, 0.0001f)

        // 5. Duplicate creates unlocked copy with identical effects & Undo/Redo works
        vm.duplicateSelectedSticker()
        val dupLayer = vm.uiState.value.selectedStickerLayer()!!
        assertFalse(dupLayer.id == lockedId)
        assertFalse(dupLayer.isLocked)
        assertTrue(dupLayer.shadow.enabled && dupLayer.outline.enabled && dupLayer.extrusion3d.enabled)

        val history = EditorHistoryManager()
        val before = EditorSnapshot()
        val after = vm.uiState.value.workingSnapshot
        history.recordState(before, after)
        assertEquals(before, history.undo(after))
        assertEquals(after, history.redo(before))

        // 6. Native render test: StickerRenderer draws non-transparent pixels onto Canvas
        val canvasBmp = Bitmap.createBitmap(400, 400, Bitmap.Config.ARGB_8888)
        canvasBmp.eraseColor(Color.TRANSPARENT)
        val box = StickerRenderer.drawStickerLayer(
            context = context,
            canvas = Canvas(canvasBmp),
            imageRect = RectF(0f, 0f, 400f, 400f),
            layer = dupLayer.copy(x = 0.5f, y = 0.5f, widthRatio = 0.5f, heightRatio = 0.25f),
            usePreviewCache = false
        )
        assertFalse(box.isEmpty)
        var nonTransparentPixels = 0
        for (y in 120..280 step 4) {
            for (x in 80..320 step 4) {
                if (Color.alpha(canvasBmp.getPixel(x, y)) > 50) nonTransparentPixels++
            }
        }
        assertTrue("Sticker with effects should render visible pixels", nonTransparentPixels > 20)
        canvasBmp.recycle()

        // 7. Full-resolution Export + Merge Selected Layers with both bundled & imported SVG sticker
        val crownAsset = StickerLibraryRepository.findStickerById(context, "builtin_crown")!!
        val bundledLayer = StickerOverlayLayer(
            id = "st_crown",
            customName = crownAsset.name,
            assetId = crownAsset.id,
            drawableRes = crownAsset.drawableRes,
            x = 0.25f, y = 0.25f, widthRatio = 0.2f, heightRatio = 0.2f, scale = 0.2f
        )
        val exportSnap = EditorSnapshot(
            stickerLayers = listOf(bundledLayer, dupLayer.copy(x = 0.7f, y = 0.7f)),
            overlayOrder = listOf("st_crown", dupLayer.id)
        )
        val bgSource = Bitmap.createBitmap(640, 640, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.DKGRAY) }
        val exported = ExportRenderer.renderFromSourceBitmap(
            context = context,
            sourceBitmap = bgSource,
            snapshot = exportSnap,
            settings = ExportSettings(format = ExportFormat.PNG, aspectPolicy = ExportAspectPolicy.PRESERVE_ASPECT),
            fullCanvasW = 640,
            fullCanvasH = 640,
            isPreviewOnly = false
        )
        assertEquals(640, exported.bitmap.width)
        assertEquals(640, exported.bitmap.height)
        exported.bitmap.recycle()

        val merged = LayerOperationsManager.mergeSelectedLayers(
            context = context,
            snapshot = exportSnap,
            selectedIds = setOf("st_crown", dupLayer.id),
            canvasWidth = 640,
            canvasHeight = 640
        )
        assertNotNull(merged)
        assertEquals(1, merged!!.mergedLayers.size)
        assertEquals(0, merged.stickerLayers.size)
        assertTrue(File(merged.mergedLayers.first().bakedPngPath).exists())
        bgSource.recycle()
    }
}
