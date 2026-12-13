package com.pixora.studio

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.os.Looper
import androidx.exifinterface.media.ExifInterface
import androidx.test.core.app.ApplicationProvider
import com.pixora.studio.editors.stickers.StickerLibraryRepository
import com.pixora.studio.managers.EditorSessionManager
import com.pixora.studio.exporting.ExportRenderer
import com.pixora.studio.editors.stickers.FrameOverlayRenderer
import com.pixora.studio.editors.layers.LayerOperationsManager
import com.pixora.studio.editors.layers.LayerZOrderAction
import com.pixora.studio.editors.canvas.ObjectAlignmentAction
import com.pixora.studio.storage.PixoraProjectRepository
import com.pixora.studio.editors.stickers.StickerAssetDecoder
import com.pixora.studio.editors.stickers.StickerRenderer
import com.pixora.studio.models.ContextualToolActionId
import com.pixora.studio.models.ContextualToolbarResolver
import com.pixora.studio.models.EditorSnapshot
import com.pixora.studio.models.EditorToolType
import com.pixora.studio.models.ExportAspectPolicy
import com.pixora.studio.models.ExportFormat
import com.pixora.studio.models.ExportSettings
import com.pixora.studio.models.FrameCategory
import com.pixora.studio.models.GuideOrientation
import com.pixora.studio.models.LayerLockMode
import com.pixora.studio.models.OutlinePlacement
import com.pixora.studio.models.PixoraCanvasPreset
import com.pixora.studio.models.PixoraProjectConfig
import com.pixora.studio.models.ShapeEmbossMode
import com.pixora.studio.models.StickerColorAdjustment
import com.pixora.studio.models.StickerFilterTab
import com.pixora.studio.models.StickerFormat
import com.pixora.studio.models.StickerFrameStyle
import com.pixora.studio.models.StickerOverlayLayer
import com.pixora.studio.models.StickerSemanticSearchProvider
import com.pixora.studio.models.Text3DStyle
import com.pixora.studio.models.TextGradientConfig
import com.pixora.studio.models.TextOutlineStyle
import com.pixora.studio.models.TextShadowMode
import com.pixora.studio.models.TextStrokeLayer
import com.pixora.studio.models.ToolbarContextMode
import com.pixora.studio.editors.EditorViewModel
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
class Phase05StickerGraphicsStudioTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        context.getSharedPreferences("pixora_sticker_studio", Context.MODE_PRIVATE)
            .edit().clear().commit()
        StickerLibraryRepository.semanticSearchProvider = null
        StickerLibraryRepository.resetForTest(context)
        StickerAssetDecoder.clearCaches()
        FrameOverlayRenderer.clearCaches()
        StickerRenderer.clearCache()
        EditorSessionManager.clear()
    }

    @After
    fun tearDown() {
        StickerLibraryRepository.semanticSearchProvider = null
        StickerAssetDecoder.clearCaches()
        FrameOverlayRenderer.clearCaches()
        StickerRenderer.clearCache()
        EditorSessionManager.clear()
        File(context.filesDir, "imported_stickers").deleteRecursively()
        File(context.filesDir, "sticker_thumbs").deleteRecursively()
        File(context.filesDir, "pixora_projects").deleteRecursively()
        File(context.cacheDir, "phase05_test").deleteRecursively()
    }

    private fun startEmptyBlankViewModel(w: Int = 600, h: Int = 600): EditorViewModel {
        val vm = EditorViewModel()
        vm.startBlankProject(
            context,
            PixoraProjectConfig(
                projectName = "Phase05 Studio",
                canvasWidth = w,
                canvasHeight = h,
                preset = PixoraCanvasPreset.SQUARE_1_1,
                backgroundColor = Color.TRANSPARENT,
                isTransparentBackground = true
            )
        )
        return vm
    }

    private fun drainMainLooper() {
        val shadow = shadowOf(Looper.getMainLooper())
        repeat(6) {
            shadow.idle()
            shadow.idleFor(Duration.ofMillis(50))
        }
    }

    private fun createCircleAlphaPngFile(name: String, width: Int = 160, height: Int = 160, color: Int = Color.CYAN): File {
        val dir = File(context.cacheDir, "phase05_test").apply { mkdirs() }
        val file = File(dir, "$name.png")
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        bmp.eraseColor(Color.TRANSPARENT)
        val c = Canvas(bmp)
        c.drawCircle(width * 0.5f, height * 0.5f, width * 0.25f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = color
        })
        FileOutputStream(file).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bmp.recycle()
        return file
    }

    // ------------------------------------------------------------------------
    // TEST 1: 14 Studio Collections, 24 Catalog Categories, Search, History, Semantic Hook
    // ------------------------------------------------------------------------
    @Test
    fun test01_libraryCategoriesStudioCollectionsSearchRecentAndSemanticHook() {
        val categories = StickerLibraryRepository.getCategories(context)
        assertEquals(24, categories.size)

        val studioCollections = StickerLibraryRepository.getStudioCategories(context)
        assertEquals(14, studioCollections.size)
        studioCollections.forEach { collection ->
            val items = StickerLibraryRepository.searchStickers(
                context = context,
                studioCollectionId = collection.id
            )
            assertTrue("Studio collection '${collection.name}' should contain >= 1 sticker", items.isNotEmpty())
        }

        // Verify newly added Islamic, Birthday, Typography, Pro Design categories match
        val islamic = StickerLibraryRepository.searchStickers(context, studioCollectionId = "studio_islamic")
        assertTrue(islamic.any { it.id.contains("islamic") || "islamic" in it.tags })

        val birthday = StickerLibraryRepository.searchStickers(context, studioCollectionId = "studio_birthday")
        assertTrue(birthday.any { it.id.contains("bday") || "birthday" in it.tags })

        val typography = StickerLibraryRepository.searchStickers(context, studioCollectionId = "studio_typography")
        assertTrue(typography.any { it.id.contains("typo") || "typography" in it.tags })

        // Search + Recent Searches persistence
        StickerLibraryRepository.recordSearchQuery(context, "lantern")
        StickerLibraryRepository.recordSearchQuery(context, "neon")
        assertEquals(listOf("neon", "lantern"), StickerLibraryRepository.getRecentSearches(context))

        StickerLibraryRepository.resetForTest(context)
        assertEquals(listOf("neon", "lantern"), StickerLibraryRepository.getRecentSearches(context))

        StickerLibraryRepository.clearRecentSearches(context)
        assertTrue(StickerLibraryRepository.getRecentSearches(context).isEmpty())

        // Suggestions & empty state
        assertTrue(StickerLibraryRepository.getSearchSuggestions(context).isNotEmpty())
        assertTrue(StickerLibraryRepository.searchStickers(context, query = "xyznonexistent999").isEmpty())

        // Semantic search hook extension point
        StickerLibraryRepository.semanticSearchProvider = StickerSemanticSearchProvider { query, sticker, _ ->
            if (query == "crescent moon vibes" && sticker.id == "builtin_islamic_crescent") 1f else 0f
        }
        val semanticHits = StickerLibraryRepository.searchStickers(context, query = "crescent moon vibes")
        assertTrue(semanticHits.any { it.id == "builtin_islamic_crescent" })

        // Favorites & usage tracking
        val target = StickerLibraryRepository.findStickerById(context, "builtin_islamic_crescent")!!
        StickerLibraryRepository.toggleFavorite(context, target.id)
        assertTrue(StickerLibraryRepository.getFavorites(context).any { it.id == target.id })
        StickerLibraryRepository.recordUsage(context, target.id)
        assertTrue(StickerLibraryRepository.getRecentlyUsed(context).any { it.id == target.id })
    }

    // ------------------------------------------------------------------------
    // TEST 2: Custom PNG/WEBP/JPEG/SVG Import, EXIF Orientation, Multi-Graphic Layers
    // ------------------------------------------------------------------------
    @Test
    fun test02_customImportFormatsExifAlphaAndIndependentMultiLayers() {
        val dir = File(context.cacheDir, "phase05_test").apply { mkdirs() }

        // Transparent PNG + SVG + WEBP + EXIF-rotated JPEG
        val pngFile = createCircleAlphaPngFile("custom_badge", 180, 120, Color.MAGENTA)

        val svgFile = File(dir, "vector_emblem.svg").apply {
            writeText(
                """<svg xmlns="http://www.w3.org/2000/svg" width="120" height="80" viewBox="0 0 120 80">
                    <rect x="8" y="8" width="104" height="64" rx="12" fill="#38BDF8"/>
                </svg>""".trimIndent()
            )
        }

        val jpgFile = File(dir, "rotated_photo.jpg")
        val jpgBmp = Bitmap.createBitmap(160, 90, Bitmap.Config.ARGB_8888)
        jpgBmp.eraseColor(Color.YELLOW)
        FileOutputStream(jpgFile).use { jpgBmp.compress(Bitmap.CompressFormat.JPEG, 95, it) }
        jpgBmp.recycle()
        val exif = ExifInterface(jpgFile.absolutePath)
        exif.setAttribute(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_ROTATE_90.toString())
        exif.saveAttributes()

        val impPng = StickerLibraryRepository.importStickerFromFile(context, pngFile).getOrThrow()
        val impSvg = StickerLibraryRepository.importStickerFromFile(context, svgFile).getOrThrow()
        val impJpg = StickerLibraryRepository.importStickerFromFile(context, jpgFile).getOrThrow()

        assertEquals(StickerFormat.PNG, impPng.format)
        assertTrue(impPng.hasTransparency)
        assertEquals(180, impPng.widthPx)
        assertEquals(120, impPng.heightPx)

        assertEquals(StickerFormat.SVG, impSvg.format)

        // EXIF ROTATE_90 swaps 160x90 -> 90x160!
        assertEquals(StickerFormat.JPEG, impJpg.format)
        assertEquals(90, impJpg.widthPx)
        assertEquals(160, impJpg.heightPx)

        val decodedJpg = StickerAssetDecoder.decodeStickerBitmap(
            context = context,
            assetPath = impJpg.filePath,
            drawableRes = 0,
            format = impJpg.format,
            targetWidth = 180,
            targetHeight = 320,
            allowCache = false
        )!!
        assertTrue("Decoded EXIF rotated JPEG must be portrait (height > width)", decodedJpg.height > decodedJpg.width)

        // Multi-graphic import on blank empty canvas creates independent editable layers, zero background layer
        val vm = startEmptyBlankViewModel()
        assertEquals(0, vm.uiState.value.workingSnapshot.stickerLayers.size)
        vm.addStickerLibraryAsset(context, impPng)
        vm.addStickerLibraryAsset(context, impSvg)
        vm.addStickerLibraryAsset(context, impJpg)

        val state = vm.uiState.value
        assertTrue(state.isTransparentCanvas)
        assertEquals(3, state.workingSnapshot.stickerLayers.size)
        assertEquals(0, state.workingSnapshot.imageOverlays.size)
        assertEquals(3, state.workingSnapshot.effectiveOverlayOrder().size)
        assertEquals(impJpg.id, state.workingSnapshot.stickerLayers[2].assetId)
    }

    // ------------------------------------------------------------------------
    // TEST 3: Contextual Toolbar Automatic Switching to Sticker Editing Mode
    // ------------------------------------------------------------------------
    @Test
    fun test03_contextualToolbarSwitchesToStickerModeWithoutTextOrImageControls() {
        val vm = startEmptyBlankViewModel()
        val asset = StickerLibraryRepository.findStickerById(context, "builtin_crown")!!
        vm.addStickerLibraryAsset(context, asset)

        val resolved = ContextualToolbarResolver.resolve(vm.uiState.value)
        assertEquals(ToolbarContextMode.STICKER, resolved.contextMode)

        val ids = resolved.items.map { it.id }.toSet()
        assertTrue(ContextualToolActionId.STK_TRANSFORM in ids)
        assertTrue(ContextualToolActionId.STK_RESIZE in ids)
        assertTrue(ContextualToolActionId.STK_ROTATE in ids)
        assertTrue(ContextualToolActionId.STK_FLIP in ids)
        assertTrue(ContextualToolActionId.STK_OPACITY in ids)
        assertTrue(ContextualToolActionId.STK_COLOR_ADJUST in ids)
        assertTrue(ContextualToolActionId.STK_STROKE in ids)
        assertTrue(ContextualToolActionId.STK_SHADOW in ids)
        assertTrue(ContextualToolActionId.STK_GLOW in ids)
        assertTrue(ContextualToolActionId.STK_BLUR in ids)
        assertTrue(ContextualToolActionId.STK_3D in ids)
        assertTrue(ContextualToolActionId.STK_REPLACE in ids)
        assertTrue(ContextualToolActionId.STK_COLOR_REMOVER in ids)
        assertTrue(ContextualToolActionId.COMMON_COPY in ids)
        assertTrue(ContextualToolActionId.COMMON_DELETE in ids)

        // Ensure no image editing or typography actions bleed into Sticker Mode
        assertFalse(ids.any { it.name.startsWith("TXT_") || it.name.startsWith("IMG_") })
    }

    // ------------------------------------------------------------------------
    // TEST 4: Sticker Transform Controls + Lock Enforcement
    // ------------------------------------------------------------------------
    @Test
    fun test04_stickerTransformResizeRotateFlipOpacityAndLock() {
        val vm = startEmptyBlankViewModel()
        val asset = StickerLibraryRepository.findStickerById(context, "builtin_trophy")!!
        vm.addStickerLibraryAsset(context, asset)

        val initial = vm.uiState.value.selectedStickerLayer()!!
        vm.nudgeSelectedSticker(0.08f, -0.05f)
        vm.updateSelectedStickerScale(45f)
        vm.updateSelectedStickerRotation(35f)
        vm.toggleSelectedStickerFlipH()
        vm.toggleSelectedStickerFlipV()
        vm.updateSelectedStickerOpacity(62f)

        val edited = vm.uiState.value.selectedStickerLayer()!!
        assertNotEquals(initial.x, edited.x, 0.001f)
        assertEquals(0.45f, edited.scale, 0.01f)
        assertEquals(35f, edited.rotationDegrees, 0.5f)
        assertTrue(edited.flipHorizontal)
        assertTrue(edited.flipVertical)
        assertEquals(0.62f, edited.opacity, 0.02f)

        vm.alignSelectedSticker(ObjectAlignmentAction.CENTER_CANVAS)
        val centered = vm.uiState.value.selectedStickerLayer()!!
        assertEquals(0.5f, centered.x, 0.02f)
        assertEquals(0.5f, centered.y, 0.02f)

        // Lock blocks subsequent edits
        vm.toggleSelectedStickerLock()
        assertTrue(vm.uiState.value.workingSnapshot.getOverlayLockMode(centered.id).isLocked())
        vm.updateSelectedStickerRotation(120f)
        vm.updateSelectedStickerOpacity(20f)
        val stillLocked = vm.uiState.value.selectedStickerLayer()!!
        assertEquals(35f, stillLocked.rotationDegrees, 0.5f)
        assertEquals(0.62f, stillLocked.opacity, 0.02f)
    }

    // ------------------------------------------------------------------------
    // TEST 5: Alpha-Contour Outline Engine (Outer, Inner, Both, Multi-Layer, Gradient, Sharp/Rounded)
    // ------------------------------------------------------------------------
    @Test
    fun test05_outlineEngineFollowsAlphaBoundaryAndSupportsAllModes() {
        val circlePng = createCircleAlphaPngFile("outline_circle", 160, 160, Color.CYAN)
        val imp = StickerLibraryRepository.importStickerFromFile(context, circlePng).getOrThrow()

        fun renderOutline(outline: TextOutlineStyle): Bitmap {
            val out = Bitmap.createBitmap(260, 260, Bitmap.Config.ARGB_8888)
            out.eraseColor(Color.TRANSPARENT)
            val canvas = Canvas(out)
            val layer = StickerOverlayLayer(
                id = "st_outline",
                assetId = imp.id,
                assetPath = imp.filePath,
                assetFormat = imp.format,
                x = 0.5f,
                y = 0.5f,
                scale = 0.5f,
                widthRatio = 0.5f,
                heightRatio = 0.5f,
                outline = outline
            )
            StickerRenderer.drawStickerLayer(
                context = context,
                canvas = canvas,
                imageRect = RectF(0f, 0f, 260f, 260f),
                layer = layer,
                usePreviewCache = false
            )
            return out
        }

        // Radius of drawn circle = 130 * 0.25 = ~32.5px around (130, 130)
        // Outer outline + extra multi-layer stroke should color pixels near radius ~37px,
        // while corner (4, 4) of the bounding box MUST stay completely transparent (never a box border!)
        val outerMultiBmp = renderOutline(
            TextOutlineStyle(
                enabled = true,
                colorInt = Color.RED,
                width = 8f,
                placement = OutlinePlacement.OUTER,
                roundedEdges = true,
                extraStrokes = listOf(TextStrokeLayer(colorInt = Color.YELLOW, width = 6f))
            )
        )
        assertEquals("Corner outside alpha boundary must remain transparent", 0, Color.alpha(outerMultiBmp.getPixel(5, 5)))
        val boundingCornerX = 130 - 60 // inside rect corner, outside circle
        val boundingCornerY = 130 - 60
        assertEquals("Bounding-rect corner outside circle must stay transparent", 0, Color.alpha(outerMultiBmp.getPixel(boundingCornerX, boundingCornerY)))
        assertTrue("Edge immediately outside circle must receive outline stroke", Color.alpha(outerMultiBmp.getPixel(130 + 36, 130)) > 120)

        // Inner outline does NOT grow past original radius, draws inside silhouette edge
        val innerBmp = renderOutline(
            TextOutlineStyle(
                enabled = true,
                colorInt = Color.GREEN,
                width = 8f,
                placement = OutlinePlacement.INNER,
                roundedEdges = false
            )
        )
        assertEquals("Inner outline must stay transparent outside edge", 0, Color.alpha(innerBmp.getPixel(130 + 44, 130)))
        val innerEdgePixel = innerBmp.getPixel(130 + 29, 130)
        assertTrue("Inner edge pixel should have strong green outline", Color.green(innerEdgePixel) > Color.red(innerEdgePixel))

        // Gradient Outline (Top/Left vs Bottom/Right differ) & BOTH placement
        val gradBothBmp = renderOutline(
            TextOutlineStyle(
                enabled = true,
                colorInt = Color.RED,
                width = 8f,
                useGradient = true,
                gradient = TextGradientConfig(enabled = true, colors = listOf(Color.RED, Color.BLUE)),
                placement = OutlinePlacement.BOTH,
                roundedEdges = true
            )
        )
        val leftOutlinePx = gradBothBmp.getPixel(130 - 36, 130)
        val rightOutlinePx = gradBothBmp.getPixel(130 + 36, 130)
        assertTrue(Color.alpha(leftOutlinePx) > 100 && Color.alpha(rightOutlinePx) > 100)
        assertNotEquals("Gradient outline endpoints should produce distinct hues", leftOutlinePx, rightOutlinePx)
    }

    // ------------------------------------------------------------------------
    // TEST 6: Sticker Effects Engine + Live Preview + Atomic Undo/Redo
    // ------------------------------------------------------------------------
    @Test
    fun test06_stickerEffectsShadowGlowBlurColorEmboss3DAndAtomicUndo() {
        val circlePng = createCircleAlphaPngFile("fx_circle", 140, 140, Color.WHITE)
        val imp = StickerLibraryRepository.importStickerFromFile(context, circlePng).getOrThrow()

        val vm = startEmptyBlankViewModel()
        vm.addStickerLibraryAsset(context, imp)
        vm.selectTool(EditorToolType.STICKERS)

        // Modify live preview inside open tool panel
        vm.setSelectedStickerShadowMode(TextShadowMode.HARD_OUTER)
        vm.setSelectedStickerShadowOpacity(0.9f)
        vm.setSelectedStickerShadowAngle(135f)
        vm.toggleSelectedStickerDualGlow()
        vm.setSelectedStickerDualGlowColor(Color.GREEN)
        vm.updateSelectedStickerBlur(4f)
        vm.updateSelectedStickerColorAdjustment {
            it.copy(tintColor = 0xFFFF4081.toInt(), tintIntensity = 0.8f, brightness = 12f, contrast = 18f, saturation = 25f)
        }
        vm.updateSelectedStickerEmboss { it.copy(mode = ShapeEmbossMode.EMBOSS, depth = 7f) }
        vm.updateSelectedSticker3D { Text3DStyle(enabled = true, depth = 8f) }

        val previewLayer = vm.uiState.value.selectedStickerLayer()!!
        assertTrue(previewLayer.shadow.enabled)
        assertEquals(TextShadowMode.HARD_OUTER, previewLayer.shadow.mode)
        assertTrue(previewLayer.glow.secondaryOuterEnabled)
        assertFalse(previewLayer.colorAdjustment.isDefault())

        // Cancel discards all live preview modifications cleanly
        vm.closeActiveToolPanel(commit = false)
        val discarded = vm.uiState.value.selectedStickerLayer()!!
        assertFalse(discarded.shadow.enabled)
        assertFalse(discarded.glow.secondaryOuterEnabled)
        assertTrue(discarded.colorAdjustment.isDefault())

        // Re-open, apply effects, commit -> 1 atomic undo step!
        vm.selectTool(EditorToolType.STICKERS)
        vm.setSelectedStickerShadowMode(TextShadowMode.INNER)
        vm.toggleSelectedStickerDualGlow()
        vm.setSelectedStickerDualGlowColor(Color.MAGENTA)
        vm.updateSelectedStickerColorAdjustment {
            it.copy(tintColor = Color.BLUE, tintIntensity = 0.75f, contrast = 20f)
        }
        vm.closeActiveToolPanel(commit = true)

        val committed = vm.uiState.value.selectedStickerLayer()!!
        assertTrue(committed.shadow.enabled && committed.shadow.innerEnabled)
        assertTrue(committed.glow.secondaryOuterEnabled)
        assertEquals(Color.MAGENTA, committed.glow.secondaryOuterColor)

        // Render and verify outer transparent corners remain transparent (alpha preserved)
        val bmp = Bitmap.createBitmap(220, 220, Bitmap.Config.ARGB_8888)
        bmp.eraseColor(Color.TRANSPARENT)
        StickerRenderer.drawStickerLayer(context, Canvas(bmp), RectF(0f, 0f, 220f, 220f), committed, usePreviewCache = false)
        assertEquals(0, Color.alpha(bmp.getPixel(2, 2)))
        val cx = (committed.x * 220f).toInt()
        val cy = (committed.y * 220f).toInt()
        assertTrue(Color.alpha(bmp.getPixel(cx, cy)) > 200)

        // Single undo reverts entire committed effect batch
        assertTrue(vm.uiState.value.canUndo)
        vm.undo()
        val afterUndo = vm.uiState.value.selectedStickerLayer()!!
        assertFalse(afterUndo.shadow.enabled)
        assertFalse(afterUndo.glow.secondaryOuterEnabled)
        assertTrue(afterUndo.colorAdjustment.isDefault())

        assertTrue(vm.uiState.value.canRedo)
        vm.redo()
        val afterRedo = vm.uiState.value.selectedStickerLayer()!!
        assertTrue(afterRedo.shadow.enabled)
        assertTrue(afterRedo.glow.secondaryOuterEnabled)
    }

    // ------------------------------------------------------------------------
    // TEST 7: Professional Frames & Borders Studio (8 Categories, 24 Presets, Transparent Cutout)
    // ------------------------------------------------------------------------
    @Test
    fun test07_framesStudioAllCategoriesPresetsTransparentInteriorAndEditableProperties() {
        val categories = FrameCategory.entries
        assertEquals(8, categories.size)
        categories.forEach { cat ->
            val presets = StickerLibraryRepository.getFramePresets(cat)
            assertTrue("FrameCategory $cat must have >= 1 preset", presets.isNotEmpty())
        }
        assertEquals(24, StickerLibraryRepository.getFramePresets(null).size)

        val vm = startEmptyBlankViewModel()
        val neonPreset = StickerLibraryRepository.getFramePresets(FrameCategory.NEON).first()
        vm.addFramePresetLayer(neonPreset)

        val frameLayer = vm.uiState.value.selectedStickerLayer()!!
        val frameStyle = frameLayer.frameStyle!!
        assertEquals(FrameCategory.NEON, frameStyle.category)

        // Interior of rendered frame MUST remain completely transparent
        val frameBmp = FrameOverlayRenderer.renderFrameBitmap(frameStyle, 240, 240, allowCache = false)
        assertEquals("Center of frame must be transparent", 0, Color.alpha(frameBmp.getPixel(120, 120)))
        assertEquals("Interior quadrant must be transparent", 0, Color.alpha(frameBmp.getPixel(90, 90)))

        // Border perimeter pixels should have non-zero alpha
        val borderHasInk = (4..40).any { offset -> Color.alpha(frameBmp.getPixel(120, offset)) > 100 }
        assertTrue("Frame border edge must contain opaque strokes", borderHasInk)

        // Live edit frame colors, thickness, corner radius
        vm.updateSelectedFrameStyle {
            it.copy(
                primaryColor = Color.YELLOW,
                secondaryColor = Color.CYAN,
                thicknessPx = 20f,
                cornerRadiusDp = 28f
            )
        }
        val updatedFrame = vm.uiState.value.selectedStickerLayer()!!.frameStyle!!
        assertEquals(Color.YELLOW, updatedFrame.primaryColor)
        assertEquals(Color.CYAN, updatedFrame.secondaryColor)
        assertEquals(20f, updatedFrame.thicknessPx, 0.01f)
        assertEquals(28f, updatedFrame.cornerRadiusDp, 0.01f)
    }

    // ------------------------------------------------------------------------
    // TEST 8: Sticker Pack Manager (CRUD + Export/Import Standalone JSON with Custom PNG)
    // ------------------------------------------------------------------------
    @Test
    fun test08_stickerPackManagerCrudAndStandaloneExportImportRoundtrip() {
        val customPng = createCircleAlphaPngFile("pack_icon", 100, 100, Color.GREEN)
        val importedAsset = StickerLibraryRepository.importStickerFromFile(context, customPng).getOrThrow()

        val pack = StickerLibraryRepository.createPack(context, "Creator Gold", listOf("builtin_crown", importedAsset.id))!!
        assertTrue(StickerLibraryRepository.renamePack(context, pack.id, "Creator Platinum"))

        val dup = StickerLibraryRepository.duplicatePack(context, pack.id)
        assertNotNull(dup)
        assertEquals(2, dup!!.stickerIds.size)

        // Reorder within pack
        assertTrue(StickerLibraryRepository.moveStickerInPack(context, pack.id, importedAsset.id, -1))
        val reordered = StickerLibraryRepository.getPackById(context, pack.id)!!
        assertEquals(listOf(importedAsset.id, "builtin_crown"), reordered.stickerIds)

        // Export pack file
        val exportFile = File(context.cacheDir, "phase05_test/creator_platinum.pxpack.json")
        val exportedResult = StickerLibraryRepository.exportPackToFile(context, pack.id, exportFile)
        assertTrue(exportedResult.isSuccess)
        assertTrue(exportFile.exists() && exportFile.length() > 100)

        // Wipe local library + delete original custom asset, then re-import standalone pack file!
        StickerLibraryRepository.deletePack(context, pack.id)
        StickerLibraryRepository.deletePack(context, dup.id)
        StickerLibraryRepository.deleteImportedSticker(context, importedAsset.id)
        StickerLibraryRepository.resetForTest(context)

        val importedPack = StickerLibraryRepository.importPackFromFile(context, exportFile).getOrThrow()
        assertTrue(importedPack.name.contains("Creator Platinum"))
        assertEquals(2, importedPack.stickerIds.size)

        val restoredStickers = StickerLibraryRepository.getPackStickers(context, importedPack.id)
        assertEquals(2, restoredStickers.size)
        val restoredCustom = restoredStickers.first { it.isImported }
        assertNotNull(restoredCustom.filePath)
        assertTrue(File(restoredCustom.filePath!!).exists())

        val decodedRestored = StickerAssetDecoder.decodeStickerBitmap(
            context = context,
            assetPath = restoredCustom.filePath,
            drawableRes = 0,
            format = restoredCustom.format,
            targetWidth = 100,
            targetHeight = 100,
            allowCache = false
        )
        assertNotNull(decodedRestored)
        assertTrue(Color.alpha(decodedRestored!!.getPixel(50, 50)) > 200)
    }

    // ------------------------------------------------------------------------
    // TEST 9: Layer & Object System Integration (Visibility, Rename, Z-Order, Multi-Select, Group, Merge)
    // ------------------------------------------------------------------------
    @Test
    fun test09_layerIntegrationVisibilityRenameZOrderGroupUngroupAndMerge() = runBlocking {
        val vm = startEmptyBlankViewModel()
        val s1Asset = StickerLibraryRepository.findStickerById(context, "builtin_crown")!!
        val s2Asset = StickerLibraryRepository.findStickerById(context, "builtin_islamic_lantern")!!
        vm.addStickerLibraryAsset(context, s1Asset)
        vm.addStickerLibraryAsset(context, s2Asset)

        // Blank empty canvas still has zero auto background layer
        assertTrue(vm.uiState.value.isTransparentCanvas)
        assertEquals(0, vm.uiState.value.workingSnapshot.imageOverlays.size)

        val id1 = vm.uiState.value.workingSnapshot.stickerLayers[0].id
        val id2 = vm.uiState.value.workingSnapshot.stickerLayers[1].id

        vm.renameLayerById(id1, "Hero Crown")
        assertEquals("Hero Crown", vm.uiState.value.workingSnapshot.findStickerLayer(id1)?.customName)

        // Move Z-Order
        vm.moveLayerZOrder(id1, LayerZOrderAction.BRING_TO_FRONT)
        assertEquals(id1, vm.uiState.value.workingSnapshot.effectiveOverlayOrder().last())

        // Duplicate & Delete
        vm.selectOverlayLayer(id2)
        vm.duplicateSelectedSticker()
        assertEquals(3, vm.uiState.value.workingSnapshot.stickerLayers.size)
        vm.deleteSelectedSticker()
        assertEquals(2, vm.uiState.value.workingSnapshot.stickerLayers.size)

        // Multi-Select -> Group -> Ungroup -> Merge
        vm.setMultiSelectedLayerIds(setOf(id1, id2), primaryId = id1)
        assertEquals(ToolbarContextMode.MULTI_SELECT, ContextualToolbarResolver.resolve(vm.uiState.value).contextMode)
        vm.groupSelectedLayers("Badge Cluster")
        val groupId = vm.uiState.value.selectedOverlayLayerId!!
        assertNotNull(vm.uiState.value.workingSnapshot.findGroup(groupId))
        assertEquals(ToolbarContextMode.GROUP, ContextualToolbarResolver.resolve(vm.uiState.value).contextMode)

        assertTrue(vm.ungroupSelected())
        assertNull(vm.uiState.value.workingSnapshot.findGroup(groupId))

        // Merge stickers into single non-destructive merged raster layer
        val mergedSnap = LayerOperationsManager.mergeSelectedLayers(
            context = context,
            snapshot = vm.uiState.value.workingSnapshot,
            selectedIds = setOf(id1, id2),
            canvasWidth = 600,
            canvasHeight = 600,
            includeHiddenSelected = false,
            customMergedName = "Merged Duo"
        )
        assertNotNull(mergedSnap)
        assertEquals(1, mergedSnap!!.mergedLayers.size)
        assertEquals(0, mergedSnap.stickerLayers.size)
    }

    // ------------------------------------------------------------------------
    // TEST 10: Export Alpha Preservation, Guide Exclusion & .pxproj Full Roundtrip
    // ------------------------------------------------------------------------
    @Test
    fun test10_exportPreservesAlphaExcludesGuidesAndPxprojRoundtripMatchesAllFields() = runBlocking {
        val customPng = createCircleAlphaPngFile("proj_sticker", 120, 120, Color.MAGENTA)
        val imp = StickerLibraryRepository.importStickerFromFile(context, customPng).getOrThrow()

        val vm = startEmptyBlankViewModel(480, 480)
        vm.addStickerLibraryAsset(context, imp)
        vm.updateSelectedStickerOutline {
            TextOutlineStyle(
                enabled = true,
                colorInt = Color.YELLOW,
                width = 6f,
                placement = OutlinePlacement.BOTH,
                roundedEdges = false,
                useGradient = true,
                gradient = TextGradientConfig(enabled = true, colors = listOf(Color.YELLOW, Color.CYAN)),
                extraStrokes = listOf(TextStrokeLayer(colorInt = Color.WHITE, width = 3f))
            )
        }
        vm.toggleSelectedStickerDualGlow()
        vm.setSelectedStickerDualGlowColor(Color.GREEN)
        vm.updateSelectedStickerColorAdjustment {
            it.copy(tintColor = 0xFF38BDF8.toInt(), tintIntensity = 0.45f, brightness = 10f, contrast = 15f, saturation = 12f)
        }

        val framePreset = StickerLibraryRepository.getFramePresets(FrameCategory.DECORATIVE).first()
        vm.addFramePresetLayer(framePreset)
        vm.updateSelectedFrameStyle {
            it.copy(primaryColor = 0xFFFACC15.toInt(), secondaryColor = 0xFFEF4444.toInt(), thicknessPx = 15f, cornerRadiusDp = 12f)
        }

        // Add editor guides (must NOT be rendered in export!)
        vm.toggleRulers()
        vm.addGuide(GuideOrientation.HORIZONTAL, 0.05f, isCenter = false)

        val snap = vm.uiState.value.committedSnapshot
        val blankSrc = vm.uiState.value.originalPreviewBitmap!!
        val exported = ExportRenderer.renderFromSourceBitmap(
            context = context,
            sourceBitmap = blankSrc,
            snapshot = snap,
            settings = ExportSettings(
                format = ExportFormat.PNG,
                preserveTransparency = true,
                aspectPolicy = ExportAspectPolicy.PRESERVE_ASPECT
            ),
            fullCanvasW = 480,
            fullCanvasH = 480,
            isPreviewOnly = false
        )
        // Edge strip outside sticker/frame (guide sits near y=0.05 -> y=24px) must remain transparent, not drawn as a guide line
        assertEquals("Export must preserve transparent alpha background and exclude guides", 0, Color.alpha(exported.bitmap.getPixel(240, 24)))
        assertTrue("Sticker center in export must be opaque", Color.alpha(exported.bitmap.getPixel(240, 240)) > 200)

        // Full .pxproj save -> load roundtrip
        val projDoc = vm.buildProjectDocument(context)!!
        val pxprojFile = File(context.cacheDir, "phase05_test/studio_phase05.pxproj")
        val saveRes = PixoraProjectRepository.saveProjectToFile(context, projDoc, pxprojFile, embedLocalAssets = true)
        assertTrue("saveProjectToFile failed: ${saveRes.exceptionOrNull()}", saveRes.isSuccess)

        val loaded = PixoraProjectRepository.loadProjectWithReportFromFile(context, pxprojFile).getOrThrow().document
        assertEquals(2, loaded.snapshot.stickerLayers.size)

        val loadedSticker = loaded.snapshot.stickerLayers[0]
        assertEquals(OutlinePlacement.BOTH, loadedSticker.outline.placement)
        assertFalse(loadedSticker.outline.roundedEdges)
        assertTrue(loadedSticker.outline.useGradient)
        assertEquals(1, loadedSticker.outline.extraStrokes.size)
        assertTrue(loadedSticker.glow.secondaryOuterEnabled)
        assertEquals(Color.GREEN, loadedSticker.glow.secondaryOuterColor)
        assertEquals(0.45f, loadedSticker.colorAdjustment.tintIntensity, 0.01f)
        assertEquals(15f, loadedSticker.colorAdjustment.contrast, 0.01f)

        val loadedFrame = loaded.snapshot.stickerLayers[1]
        val loadedFrameStyle = loadedFrame.frameStyle!!
        assertEquals(FrameCategory.DECORATIVE, loadedFrameStyle.category)
        assertEquals(0xFFFACC15.toInt(), loadedFrameStyle.primaryColor)
        assertEquals(15f, loadedFrameStyle.thicknessPx, 0.01f)
    }

    // ------------------------------------------------------------------------
    // TEST 11: Performance & Memory Cache Isolation Stress Test
    // ------------------------------------------------------------------------
    @Test
    fun test11_performanceMultiStickerCanvasRenderingAndCacheIsolation() {
        val asset = StickerLibraryRepository.findStickerById(context, "builtin_crown")!!
        val outBmp = Bitmap.createBitmap(512, 512, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(outBmp)
        val rect = RectF(0f, 0f, 512f, 512f)

        for (i in 0 until 25) {
            val layer = StickerOverlayLayer(
                id = "stress_$i",
                assetId = asset.id,
                drawableRes = asset.drawableRes,
                assetFormat = asset.format,
                x = 0.15f + (i % 5) * 0.17f,
                y = 0.15f + (i / 5) * 0.17f,
                scale = 0.18f,
                widthRatio = 0.18f,
                heightRatio = 0.18f,
                outline = TextOutlineStyle(enabled = i % 2 == 0, colorInt = Color.YELLOW, width = 4f),
                colorAdjustment = if (i % 3 == 0) StickerColorAdjustment(tintIntensity = 0.4f, tintColor = Color.CYAN) else StickerColorAdjustment()
            )
            val bounds = StickerRenderer.drawStickerLayer(context, canvas, rect, layer, usePreviewCache = true)
            assertFalse(bounds.isEmpty)
        }

        // Cache reset must leave rendering functional afterward
        StickerAssetDecoder.clearCaches()
        FrameOverlayRenderer.clearCaches()
        StickerRenderer.clearCache()

        val frame = StickerFrameStyle(category = FrameCategory.GAMING, presetId = "frame_gaming_hud")
        val afterClear = FrameOverlayRenderer.renderFrameBitmap(frame, 180, 180, allowCache = true)
        assertEquals(180, afterClear.width)
        outBmp.recycle()
    }
}
