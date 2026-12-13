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
import android.view.View
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ApplicationProvider
import com.pixora.studio.editors.stickers.StickerAsset
import com.pixora.studio.editors.canvas.CanvasCoordinateMapper
import com.pixora.studio.managers.EditorSessionManager
import com.pixora.studio.exporting.ExportRenderer
import com.pixora.studio.editors.typography.FontManager
import com.pixora.studio.exporting.ImageExportManager
import com.pixora.studio.rendering.ImageRenderPipeline
import com.pixora.studio.editors.canvas.ObjectAlignmentAction
import com.pixora.studio.editors.canvas.ObjectAlignmentManager
import com.pixora.studio.editors.canvas.ObjectTransformManager
import com.pixora.studio.storage.PixoraProjectRepository
import com.pixora.studio.storage.ProjectRecoveryManager
import com.pixora.studio.storage.ProjectShareHelper
import com.pixora.studio.models.EditorSnapshot
import com.pixora.studio.models.EditorToolType
import com.pixora.studio.models.ExportAspectPolicy
import com.pixora.studio.models.ExportFormat
import com.pixora.studio.models.ExportResolutionPreset
import com.pixora.studio.models.ExportSettings
import com.pixora.studio.models.ImageOverlayLayer
import com.pixora.studio.models.PixoraCanvasPreset
import com.pixora.studio.models.PixoraFontRecord
import com.pixora.studio.models.PixoraProjectConfig
import com.pixora.studio.models.PixoraProjectConstants
import com.pixora.studio.models.PixoraProjectDocument
import com.pixora.studio.models.ShapeOverlayLayer
import com.pixora.studio.models.ShapeType
import com.pixora.studio.models.StickerOverlayLayer
import com.pixora.studio.models.TextOverlayLayer
import com.pixora.studio.activities.EditorActivity
import com.pixora.studio.editors.EditorViewModel
import com.pixora.studio.editors.canvas.EditorCanvasView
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
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import kotlin.math.abs
import com.pixora.studio.activities.MainActivity

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PixoraUpdate02VerificationTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        EditorSessionManager.clear()
        EditorSessionManager.setPendingProjectLaunch(null)
        ProjectRecoveryManager.clearDraft(context)
    }

    @After
    fun tearDown() {
        EditorSessionManager.clear()
        EditorSessionManager.setPendingProjectLaunch(null)
        ProjectRecoveryManager.clearDraft(context)
        File(context.filesDir, "pixora_projects").deleteRecursively()
        File(context.filesDir, "custom_fonts").deleteRecursively()
        File(context.cacheDir, "pixora_restored").deleteRecursively()
        File(context.cacheDir, "shared_projects").deleteRecursively()
        File(context.cacheDir, "u2_test_files").deleteRecursively()
    }

    private fun drainMainLooper() {
        val shadow = shadowOf(Looper.getMainLooper())
        repeat(8) {
            shadow.idle()
            shadow.idleFor(Duration.ofMillis(60))
        }
    }

    private fun createTempPngFile(name: String, width: Int, height: Int, color: Int): File {
        val dir = File(context.cacheDir, "u2_test_files").apply { mkdirs() }
        val file = File(dir, "$name.png")
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        Canvas(bmp).drawColor(color)
        FileOutputStream(file).use { out ->
            bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
        }
        bmp.recycle()
        return file
    }

    private fun createTempFontUri(fileName: String = "custom_display.ttf"): Pair<File, Uri> {
        val dir = File(context.cacheDir, "u2_test_files").apply { mkdirs() }
        val fontFile = File(dir, fileName)
        context.resources.openRawResource(R.font.plus_jakarta_sans).use { input ->
            FileOutputStream(fontFile).use { output -> input.copyTo(output) }
        }
        return fontFile to Uri.fromFile(fontFile)
    }

    // =========================================================================
    // TEST A: Empty Project Workflow (No Auto Image Picker, Full Creation Tools)
    // =========================================================================
    @Test
    fun testA_emptyProjectWorkflow_noAutoPickerSupportsDesignAndExport() = runBlocking {
        val mainCtrl = Robolectric.buildActivity(MainActivity::class.java).setup()
        val mainAct = mainCtrl.get()
        drainMainLooper()

        mainAct.findViewById<View>(R.id.btnStartEditing).performClick()
        drainMainLooper()

        // Must NOT launch any external image picker activity automatically
        assertNull(
            "Tapping New Project must open Canvas Setup, not launch an image picker",
            shadowOf(mainAct).nextStartedActivity
        )

        val editorIntent = EditorActivity.createBlankProjectIntent(
            context = context,
            config = PixoraProjectConfig(
                projectName = "Empty Poster",
                canvasWidth = 1080,
                canvasHeight = 1350,
                preset = PixoraCanvasPreset.PORTRAIT_4_5,
                backgroundColor = 0xFF121216.toInt(),
                isTransparentBackground = false
            )
        )
        val editorCtrl = Robolectric.buildActivity(EditorActivity::class.java, editorIntent).setup()
        val editorAct = editorCtrl.get()
        drainMainLooper()

        // Verify empty canvas state opened cleanly with zero started image pickers
        assertNull(shadowOf(editorAct).nextStartedActivity)
        val vm = ViewModelProvider(editorAct)[EditorViewModel::class.java]
        assertTrue(vm.uiState.value.hasImage)
        assertTrue(vm.uiState.value.isBlankProject)
        assertTrue(vm.uiState.value.isEmptyCanvas)
        assertEquals(1080, vm.uiState.value.originalWidth)
        assertEquals(1350, vm.uiState.value.originalHeight)

        // Add Text, Shape, Sticker without ever picking a photo
        vm.selectTool(EditorToolType.TEXT)
        vm.addTextLayer("NO PHOTO DESIGN")
        vm.closeActiveToolPanel(commit = true)

        vm.selectTool(EditorToolType.SHAPE)
        vm.addShapeLayer(ShapeType.ROUNDED_RECT)
        vm.closeActiveToolPanel(commit = true)

        vm.selectTool(EditorToolType.STICKERS)
        vm.addSticker(StickerAsset("star", R.drawable.sticker_star, R.string.sticker_star))
        vm.closeActiveToolPanel(commit = true)

        drainMainLooper()
        val stateAfter = vm.uiState.value
        assertFalse(stateAfter.isEmptyCanvas)
        assertEquals(1, stateAfter.committedSnapshot.textLayers.size)
        assertEquals(1, stateAfter.committedSnapshot.shapeLayers.size)
        assertEquals(1, stateAfter.committedSnapshot.stickerLayers.size)

        val exported = ExportRenderer.renderFullForExport(
            context = context,
            sourceUri = null,
            sourceDrawableRes = null,
            cachedSourceFilePath = null,
            snapshot = stateAfter.committedSnapshot,
            settings = ExportSettings(format = ExportFormat.PNG, preserveTransparency = false),
            isBlankProject = true,
            blankWidth = 1080,
            blankHeight = 1350,
            blankBackgroundColor = 0xFF121216.toInt()
        ).getOrThrow().bitmap

        assertEquals(1080, exported.width)
        assertEquals(1350, exported.height)
        exported.recycle()
    }

    // =========================================================================
    // TEST B: Canvas Coordinate Mapping, Inverse Rotation, Bleed vs Lock & Clipping
    // =========================================================================
    @Test
    fun testB_canvasCoordinatesTransformsRotationBleedAndExportClipping() {
        val docW = 1080
        val docH = 1920
        val viewBounds = RectF(100f, 50f, 640f, 1010f) // exact 9:16 rect on screen

        // Round-trip coordinate conversion
        val docX = 270f
        val docY = 960f
        val normPt = CanvasCoordinateMapper.documentToNormalized(docX, docY, docW, docH)
        assertEquals(0.25f, normPt.x, 0.001f)
        assertEquals(0.50f, normPt.y, 0.001f)

        val screenPt = CanvasCoordinateMapper.normalizedToScreen(normPt.x, normPt.y, viewBounds)
        assertEquals(100f + 540f * 0.25f, screenPt.x, 0.01f)
        assertEquals(50f + 960f * 0.50f, screenPt.y, 0.01f)

        val backNorm = CanvasCoordinateMapper.screenToNormalized(screenPt.x, screenPt.y, viewBounds)
        assertEquals(normPt.x, backNorm.x, 0.001f)
        assertEquals(normPt.y, backNorm.y, 0.001f)

        // Rotated oriented box hit testing (45 degrees)
        assertTrue(
            CanvasCoordinateMapper.isPointInsideOrientedBox(
                px = 370f,
                py = 530f,
                cx = 370f,
                cy = 530f,
                halfWidth = 90f,
                halfHeight = 40f,
                rotationDegrees = 45f,
                slopPx = 0f
            )
        )
        // Corner along unrotated X axis at +105px is outside rotated box
        assertFalse(
            CanvasCoordinateMapper.isPointInsideOrientedBox(
                px = 475f,
                py = 530f,
                cx = 370f,
                cy = 530f,
                halfWidth = 90f,
                halfHeight = 40f,
                rotationDegrees = 45f,
                slopPx = 0f
            )
        )

        // Rotated corner-handle scaling preserves rotated axes cleanly
        val prevRotated = CanvasCoordinateMapper.rotatePoint(370f + 60f, 530f + 60f, 370f, 530f, 30f)
        val curRotated = CanvasCoordinateMapper.rotatePoint(370f + 72f, 530f + 72f, 370f, 530f, 30f)
        val (sx, sy) = CanvasCoordinateMapper.computeOrientedCornerScaleFactors(
            screenPrevX = prevRotated.x,
            screenPrevY = prevRotated.y,
            screenCurX = curRotated.x,
            screenCurY = curRotated.y,
            centerX = 370f,
            centerY = 530f,
            rotationDegrees = 30f,
            aspectLocked = false
        )
        assertTrue("Dragged outward corner must expand X ($sx)", sx > 1.05f)
        assertTrue("Dragged outward corner must expand Y ($sy)", sy > 1.05f)

        // Non-square aspect alignment (9:16): left align keeps layer edge inside canvas
        val imgFile = createTempPngFile("align_box", 400, 400, Color.MAGENTA)
        val snap0 = EditorSnapshot(
            constrainToCanvas = false,
            imageOverlays = listOf(
                ImageOverlayLayer(
                    id = "box1",
                    cachedImagePath = imgFile.absolutePath,
                    x = 0.5f,
                    y = 0.5f,
                    widthRatio = 0.5f, // 50% of shortSide (1080) = 540px = 0.50 of 1080 width
                    heightRatio = 0.5f // 540px = 540/1920 = 0.28125 of 1920 height
                )
            ),
            overlayOrder = listOf("box1")
        )
        val alignedLeft = ObjectAlignmentManager.alignObject(snap0, "box1", ObjectAlignmentAction.ALIGN_LEFT, docW, docH)
        assertEquals(0.27f, alignedLeft.findImageOverlay("box1")!!.x, 0.01f)
        val alignedTop = ObjectAlignmentManager.alignObject(snap0, "box1", ObjectAlignmentAction.ALIGN_TOP, docW, docH)
        assertEquals(0.160625f, alignedTop.findImageOverlay("box1")!!.y, 0.01f)

        // Bleed allowed when constrainToCanvas == false; clamped when constrainToCanvas == true
        val bleedMoved = ObjectTransformManager.moveObject(snap0, "box1", 1.15f, 0.5f, docW, docH)
        assertEquals(1.15f, bleedMoved.findImageOverlay("box1")!!.x, 0.01f)

        val lockedSnap = bleedMoved.copy(constrainToCanvas = true)
        val clampedMoved = ObjectTransformManager.moveObject(lockedSnap, "box1", 1.15f, 0.5f, docW, docH)
        assertEquals(0.75f, clampedMoved.findImageOverlay("box1")!!.x, 0.01f)

        // Zoom/pan on EditorCanvasView NEVER mutates document coordinates
        val canvasView = EditorCanvasView(context)
        val baseBmp = Bitmap.createBitmap(540, 960, Bitmap.Config.ARGB_8888)
        canvasView.setBitmap(baseBmp, docW, docH, resetTransform = true)
        canvasView.layout(0, 0, 800, 1200)
        canvasView.toggleFitOrOriginalZoom()
        assertEquals(1.15f, bleedMoved.findImageOverlay("box1")!!.x, 0.0001f)

        // Render clips overflowing layer strictly to document bounds (1080x1920)
        val docSrc = Bitmap.createBitmap(docW, docH, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.BLACK) }
        val renderedClipped = ImageRenderPipeline.render(
            source = docSrc,
            snapshot = bleedMoved,
            includeCrop = false,
            context = context,
            includeOverlays = true
        )
        assertEquals(docW, renderedClipped.width)
        assertEquals(docH, renderedClipped.height)
        renderedClipped.recycle()
        docSrc.recycle()
        baseBmp.recycle()
    }

    // =========================================================================
    // TEST C: .pxproj Native ZIP Container + Custom Font + Rename/Dup + Zip-Slip
    // =========================================================================
    @Test
    fun testC_pxprojZipRoundTripCustomFontAssetsThumbnailAndZipSlipSecurity() = runBlocking {
        val imgFile = createTempPngFile("pxproj_asset", 320, 240, Color.GREEN)
        val (srcFontFile, fontUri) = createTempFontUri("hero_custom.ttf")
        val importedFont = FontManager.importCustomFont(context, fontUri).getOrThrow()

        val snapshot = EditorSnapshot(
            constrainToCanvas = true,
            imageOverlays = listOf(
                ImageOverlayLayer(
                    id = "img_px",
                    customName = "Overlay Green",
                    cachedImagePath = imgFile.absolutePath,
                    x = 0.45f,
                    y = 0.55f,
                    widthRatio = 0.5f,
                    heightRatio = 0.375f,
                    rotationDegrees = 18f
                )
            ),
            textLayers = listOf(
                TextOverlayLayer(
                    id = "txt_px",
                    text = "PXPROJ V2",
                    fontId = importedFont.id,
                    x = 0.5f,
                    y = 0.2f
                )
            ),
            shapeLayers = listOf(
                ShapeOverlayLayer(id = "shp_px", type = ShapeType.HEXAGON, x = 0.2f, y = 0.8f)
            ),
            stickerLayers = listOf(
                StickerOverlayLayer(id = "stk_px", drawableRes = R.drawable.sticker_crown, x = 0.8f, y = 0.8f)
            ),
            overlayOrder = listOf("img_px", "txt_px", "shp_px", "stk_px")
        )

        val project = PixoraProjectDocument(
            projectId = "proj_pxproj_v2",
            projectName = "Brand Launch",
            projectVersion = PixoraProjectConstants.CURRENT_PROJECT_VERSION,
            isBlankCanvas = true,
            canvasWidth = 1080,
            canvasHeight = 1920,
            canvasBackgroundColor = 0xFF0A0A0C.toInt(),
            isTransparentCanvas = false,
            snapshot = snapshot,
            fontsUsed = listOf(
                PixoraFontRecord(
                    fontId = importedFont.id,
                    displayName = importedFont.displayName,
                    sourceType = "CUSTOM",
                    filePath = importedFont.filePath
                )
            )
        )

        val savedFile = PixoraProjectRepository.saveProjectToWorkspace(context, project, embedLocalAssets = true).getOrThrow()
        assertEquals("pxproj", savedFile.extension.lowercase())
        assertTrue(savedFile.length() > 0L)

        // Inspect real ZIP container structure
        ZipFile(savedFile).use { zf ->
            assertNotNull(zf.getEntry("manifest.json"))
            assertNotNull(zf.getEntry("document.json"))
            assertNotNull(zf.getEntry("preview/thumbnail.png"))
            val entries = zf.entries().toList().map { it.name }
            assertTrue("assets/ folder must embed local image", entries.any { it.startsWith("assets/") })
            assertTrue("fonts/ folder must embed custom font", entries.any { it.startsWith("fonts/") })
        }

        // Verify workspace summary lists thumbnail, size, and .pxproj badge
        val workspaceList = PixoraProjectRepository.listWorkspaceProjects(context)
        assertEquals(1, workspaceList.size)
        val summary = workspaceList.single()
        assertEquals(".pxproj", summary.fileType)
        assertNotNull(summary.thumbnailPath)
        assertTrue(File(summary.thumbnailPath!!).exists())

        // Delete original source image & original custom font file to test portable restoration
        assertTrue(imgFile.delete())
        srcFontFile.delete()
        importedFont.filePath?.let { File(it).delete() }

        val restoredReport = PixoraProjectRepository.loadProjectWithReportFromFile(context, savedFile).getOrThrow()
        assertTrue("Expected zero missing asset warnings: ${restoredReport.warnings}", restoredReport.warnings.isEmpty())
        val restored = restoredReport.document
        assertEquals(2, restored.projectVersion)
        assertEquals(1080, restored.canvasWidth)
        assertEquals(1920, restored.canvasHeight)
        assertTrue(restored.snapshot.constrainToCanvas)
        assertEquals(importedFont.id, restored.snapshot.textLayers.single().fontId)
        assertTrue(File(restored.snapshot.imageOverlays.single().cachedImagePath).exists())
        assertTrue(
            "Custom font must be re-registered in FontManager",
            FontManager.getAllFonts(context).any {
                val p = it.filePath
                it.id == importedFont.id && p != null && File(p).exists()
            }
        )

        // Rename & duplicate workspace project
        val renamedSummary = PixoraProjectRepository.renameWorkspaceProject(context, savedFile.absolutePath, "Brand Launch Final").getOrThrow()
        assertEquals("Brand Launch Final", renamedSummary.projectName)
        val duplicatedFile = PixoraProjectRepository.duplicateWorkspaceProject(context, renamedSummary.filePath).getOrThrow()
        assertTrue(duplicatedFile.exists())
        assertEquals(2, PixoraProjectRepository.listWorkspaceProjects(context).size)

        // Verify Zip-Slip traversal protection rejects malicious ZIPs
        val evilZip = File(context.cacheDir, "u2_test_files/evil.pxproj").apply { parentFile?.mkdirs() }
        ZipOutputStream(FileOutputStream(evilZip)).use { zos ->
            zos.putNextEntry(ZipEntry("../../outside.txt"))
            zos.write("malicious".toByteArray())
            zos.closeEntry()
        }
        val evilResult = PixoraProjectRepository.loadProjectWithReportFromFile(context, evilZip)
        assertTrue("Zip-Slip archive must be rejected", evilResult.isFailure)
        assertTrue(evilResult.exceptionOrNull() is SecurityException)
    }

    // =========================================================================
    // TEST D: Share Project Intent via FileProvider & URI Permissions
    // =========================================================================
    @Test
    fun testD_shareProjectBuildsValidFileProviderActionSendIntent() = runBlocking {
        val project = PixoraProjectDocument(
            projectId = "proj_share_1",
            projectName = "Client Mockup",
            canvasWidth = 1080,
            canvasHeight = 1080
        )
        val shareFile = PixoraProjectRepository.prepareShareableProjectFile(context, project).getOrThrow()
        assertTrue(shareFile.exists() && shareFile.length() > 0L)

        val chooserIntent = ProjectShareHelper.buildShareIntent(context, shareFile, project.projectName)
        assertEquals(Intent.ACTION_CHOOSER, chooserIntent.action)
        @Suppress("DEPRECATION")
        val targetIntent = chooserIntent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
        assertNotNull(targetIntent)
        assertEquals(Intent.ACTION_SEND, targetIntent!!.action)
        assertTrue((targetIntent.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION) != 0)
        assertNotNull(targetIntent.clipData)

        @Suppress("DEPRECATION")
        val streamUri = targetIntent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)
        assertNotNull(streamUri)
        assertEquals("content", streamUri!!.scheme)
        assertEquals("${context.packageName}.fileprovider", streamUri.authority)
    }

    // =========================================================================
    // TEST E: Save to Gallery Image Export (PNG Alpha, JPG, WEBP Dimensions & Bytes)
    // =========================================================================
    @Test
    fun testE_imageExportProducesVerifiedPngJpgAndWebpFiles() = runBlocking {
        val overlayFile = createTempPngFile("export_dot", 200, 200, Color.RED)
        val snapshot = EditorSnapshot(
            imageOverlays = listOf(
                ImageOverlayLayer(
                    id = "img_e",
                    cachedImagePath = overlayFile.absolutePath,
                    x = 0.5f,
                    y = 0.5f,
                    widthRatio = 0.4f,
                    heightRatio = 0.4f
                )
            ),
            overlayOrder = listOf("img_e")
        )
        val outDir = File(context.cacheDir, "u2_test_files/exports").apply { mkdirs() }

        // 1. PNG Transparent Full HD (1920x1080)
        val pngOut = File(outDir, "out_fullhd.png")
        val pngRes = ImageExportManager.exportWithSettings(
            context = context,
            sourceUri = null,
            sourceDrawableRes = null,
            cachedSourceFilePath = null,
            snapshot = snapshot,
            settings = ExportSettings(
                format = ExportFormat.PNG,
                resolutionPreset = ExportResolutionPreset.FULL_HD,
                isLandscapeVariant = true,
                aspectPolicy = ExportAspectPolicy.FIT_CANVAS,
                preserveTransparency = true,
                fileName = "out_fullhd"
            ),
            targetSafUri = Uri.fromFile(pngOut),
            isBlankProject = true,
            blankWidth = 1080,
            blankHeight = 1080,
            blankBackgroundColor = Color.TRANSPARENT
        ).getOrThrow()
        assertEquals(1920, pngRes.width)
        assertEquals(1080, pngRes.height)
        assertTrue(pngOut.length() > 100L)
        val pngBytes = pngOut.readBytes()
        assertEquals(0x89.toByte(), pngBytes[0])
        assertEquals('P'.code.toByte(), pngBytes[1])
        val decodedPng = BitmapFactory.decodeFile(pngOut.absolutePath)
        assertEquals(1920, decodedPng.width)
        assertEquals(1080, decodedPng.height)
        assertEquals(Color.TRANSPARENT, decodedPng.getPixel(5, 5))
        decodedPng.recycle()

        // 2. JPG HD (720x1280)
        val jpgOut = File(outDir, "out_hd.jpg")
        val jpgRes = ImageExportManager.exportWithSettings(
            context = context,
            sourceUri = null,
            sourceDrawableRes = null,
            cachedSourceFilePath = null,
            snapshot = snapshot,
            settings = ExportSettings(
                format = ExportFormat.JPG,
                resolutionPreset = ExportResolutionPreset.HD,
                isLandscapeVariant = false,
                quality = 88,
                aspectPolicy = ExportAspectPolicy.FIT_CANVAS,
                preserveTransparency = false,
                fileName = "out_hd"
            ),
            targetSafUri = Uri.fromFile(jpgOut),
            isBlankProject = true,
            blankWidth = 1080,
            blankHeight = 1080,
            blankBackgroundColor = 0xFF181820.toInt()
        ).getOrThrow()
        assertEquals(1280, jpgRes.width)
        assertEquals(1920, jpgRes.height)
        val jpgBytes = jpgOut.readBytes()
        assertEquals(0xFF.toByte(), jpgBytes[0])
        assertEquals(0xD8.toByte(), jpgBytes[1])
        val decodedJpg = BitmapFactory.decodeFile(jpgOut.absolutePath)
        assertEquals(1280, decodedJpg.width)
        assertEquals(1920, decodedJpg.height)
        decodedJpg.recycle()

        // 3. WEBP Custom (900x1200)
        val webpOut = File(outDir, "out_custom.webp")
        val webpRes = ImageExportManager.exportWithSettings(
            context = context,
            sourceUri = null,
            sourceDrawableRes = null,
            cachedSourceFilePath = null,
            snapshot = snapshot,
            settings = ExportSettings(
                format = ExportFormat.WEBP,
                resolutionPreset = ExportResolutionPreset.CUSTOM,
                customWidth = 900,
                customHeight = 1200,
                lockAspectRatio = false,
                aspectPolicy = ExportAspectPolicy.FIT_CANVAS,
                preserveTransparency = true,
                fileName = "out_custom"
            ),
            targetSafUri = Uri.fromFile(webpOut),
            isBlankProject = true,
            blankWidth = 1080,
            blankHeight = 1080,
            blankBackgroundColor = Color.TRANSPARENT
        ).getOrThrow()
        assertEquals(900, webpRes.width)
        assertEquals(1200, webpRes.height)
        val webpHeader = String(webpOut.readBytes().copyOfRange(0, 12), Charsets.US_ASCII)
        assertTrue("Expected RIFF WEBP header, got $webpHeader", webpHeader.startsWith("RIFF") && webpHeader.endsWith("WEBP"))
        val decodedWebp = BitmapFactory.decodeFile(webpOut.absolutePath)
        assertEquals(900, decodedWebp.width)
        assertEquals(1200, decodedWebp.height)
        decodedWebp.recycle()
    }

    // =========================================================================
    // TEST F: Atomic Auto-Save Draft & Crash/Relaunch Recovery
    // =========================================================================
    @Test
    fun testF_autoSaveAtomicDraftAndRecoveryRestoresFullEditingState() = runBlocking {
        assertFalse(ProjectRecoveryManager.hasRecoverableDraft(context))

        val draftSnap = EditorSnapshot(
            textLayers = listOf(
                TextOverlayLayer(id = "txt_rec", text = "Unsaved Headline", x = 0.5f, y = 0.3f)
            ),
            shapeLayers = listOf(
                ShapeOverlayLayer(id = "shp_rec", type = ShapeType.CIRCLE, x = 0.5f, y = 0.6f)
            ),
            overlayOrder = listOf("shp_rec", "txt_rec")
        )
        val draftDoc = PixoraProjectDocument(
            projectId = "proj_autosave_test",
            projectName = "Draft Cover",
            canvasWidth = 1200,
            canvasHeight = 1500,
            isBlankCanvas = true,
            snapshot = draftSnap
        )

        val savedDraftFile = ProjectRecoveryManager.saveDraftAtomic(context, draftDoc).getOrThrow()
        assertTrue(savedDraftFile.exists() && savedDraftFile.length() > 0L)
        assertTrue(ProjectRecoveryManager.hasRecoverableDraft(context))

        // Simulate clean restart (no active in-memory session)
        EditorSessionManager.clear()
        val peek = ProjectRecoveryManager.peekDraftSummary(context)
        assertNotNull(peek)
        assertEquals("Draft Cover", peek!!.projectName)
        assertEquals(1200, peek.canvasWidth)
        assertEquals(1500, peek.canvasHeight)
        assertEquals(3, peek.layerCount) // 2 overlays + base canvas

        val recovered = ProjectRecoveryManager.loadRecoverableDraft(context).getOrThrow().document
        assertEquals("proj_autosave_test", recovered.projectId)
        assertEquals("Unsaved Headline", recovered.snapshot.textLayers.single().text)
        assertEquals(ShapeType.CIRCLE, recovered.snapshot.shapeLayers.single().type)

        // Discarding clears recoverable state cleanly
        ProjectRecoveryManager.clearDraft(context)
        assertFalse(ProjectRecoveryManager.hasRecoverableDraft(context))
        assertNull(ProjectRecoveryManager.peekDraftSummary(context))
    }
}
