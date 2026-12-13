package com.pixora.studio

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.net.Uri
import android.os.Looper
import android.view.View
import android.widget.ImageView
import android.widget.TextView
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ApplicationProvider
import com.pixora.studio.managers.AppStartupWarmup
import com.pixora.studio.managers.EditorSessionManager
import com.pixora.studio.exporting.ImageExportManager
import com.pixora.studio.importing.ImageLoaderHelper
import com.pixora.studio.rendering.ImageOverlayRenderer
import com.pixora.studio.storage.PixoraProjectRepository
import com.pixora.studio.models.EditorSnapshot
import com.pixora.studio.models.EditorToolType
import com.pixora.studio.models.ExportFormat
import com.pixora.studio.models.PixoraCanvasPreset
import com.pixora.studio.models.PixoraProjectConfig
import com.pixora.studio.models.ShapeType
import com.pixora.studio.activities.EditorActivity
import com.pixora.studio.editors.EditorViewModel
import com.pixora.studio.dialogs.ProjectEntryBottomSheet
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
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
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import com.pixora.studio.activities.MainActivity
import com.pixora.studio.activities.SplashActivity

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class Phase061BugFixesRobolectricTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        EditorSessionManager.clear()
        EditorSessionManager.setPendingProjectLaunch(null)
        ImageOverlayRenderer.clearCache()
        AppStartupWarmup.resetForTest()
    }

    @After
    fun tearDown() {
        EditorSessionManager.clear()
        EditorSessionManager.setPendingProjectLaunch(null)
        ImageOverlayRenderer.clearCache()
        File(context.cacheDir, "pixora_images").deleteRecursively()
        File(context.cacheDir, "pixora_sources").deleteRecursively()
        File(context.cacheDir, "phase061_test").deleteRecursively()
        File(context.filesDir, "pixora_projects").deleteRecursively()
    }

    private fun drainMainLooper(loops: Int = 6) {
        repeat(loops) {
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(120))
            shadowOf(Looper.getMainLooper()).idle()
        }
    }

    private fun waitUntil(timeoutMs: Long = 8000L, condition: () -> Boolean) {
        val deadlineNs = System.nanoTime() + timeoutMs * 1_000_000L
        while (!condition() && System.nanoTime() < deadlineNs) {
            Thread.sleep(25)
            shadowOf(Looper.getMainLooper()).idle()
        }
        assertTrue("Condition timed out after ${timeoutMs}ms", condition())
    }

    /**
     * Generates a synthetic 1080x2400 crisp messaging screenshot with fine 1px rules,
     * small dark English text on light chat bubbles, numbers, and Bengali script.
     */
    private fun createCrispScreenshotFile(
        width: Int = 1080,
        height: Int = 2400,
        fileName: String = "chat_screenshot_1080x2400.png"
    ): Pair<File, Bitmap> {
        val dir = File(context.cacheDir, "phase061_test").apply { if (!exists()) mkdirs() }
        val file = File(dir, fileName)
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.drawColor(Color.WHITE)

        val bubblePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(242, 245, 249)
            style = Paint.Style.FILL
        }
        canvas.drawRoundRect(RectF(60f, 180f, width - 140f, 520f), 28f, 28f, bubblePaint)

        val rulePaint = Paint().apply {
            color = Color.BLACK
            strokeWidth = 1.5f
        }
        canvas.drawLine(80f, 240f, width - 160f, 240f, rulePaint)
        canvas.drawLine(80f, 460f, width - 160f, 460f, rulePaint)

        val smallTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK
            textSize = 26f
        }
        canvas.drawText("12:45 PM • Hey, shipping Pixora v6.1 today! Check 1px clarity.", 92f, 305f, smallTextPaint)
        canvas.drawText("Small metrics: width=1080px, height=2400px, lossless=true", 92f, 365f, smallTextPaint)
        canvas.drawText("বাংলা টেক্সট • অক্ষর পরিষ্কার থাকতে হবে", 92f, 425f, smallTextPaint)

        FileOutputStream(file).use { out ->
            bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
        }
        return file to bmp
    }

    // ------------------------------------------------------------------------
    // BUG FIX 01: Professional Splash Screen
    // ------------------------------------------------------------------------

    @Test
    fun splashActivity_displaysBranding_warmsUpOffMainThread_andNavigatesOnceToMain() {
        val controller = Robolectric.buildActivity(SplashActivity::class.java).setup()
        val splash = controller.get()

        val logo = splash.findViewById<ImageView>(R.id.ivSplashLogo)
        val title = splash.findViewById<TextView>(R.id.tvSplashAppName)
        val progress = splash.findViewById<View>(R.id.splashLoadingIndicator)

        assertNotNull(logo.drawable)
        assertEquals(context.getString(R.string.app_name), title.text.toString())
        assertEquals(View.VISIBLE, progress.visibility)

        waitUntil {
            val next = shadowOf(splash).peekNextStartedActivity()
            next != null && next.component?.className == MainActivity::class.java.name
        }
        assertTrue(AppStartupWarmup.isWarmed)
        assertTrue(splash.isFinishing)
        val firstStartedCount = generateSequence { shadowOf(splash).nextStartedActivity }.count()
        assertEquals(1, firstStartedCount)

        // Warm subsequent launch / configuration change resilience must not crash or duplicate launch
        val secondCtrl = Robolectric.buildActivity(SplashActivity::class.java).setup()
        val warmSplash = secondCtrl.get()
        waitUntil { warmSplash.isFinishing }
        val startedCount = generateSequence { shadowOf(warmSplash).nextStartedActivity }.count()
        assertEquals(1, startedCount)
    }

    // ------------------------------------------------------------------------
    // BUG FIX 02: New Project Creation Flow & Zero Modal Dialogs
    // ------------------------------------------------------------------------

    @Test
    fun mainToNewProjectFlow_entersEditorDirectlyWithTransparentEmptyCanvasAndNoModal() {
        val mainCtrl = Robolectric.buildActivity(MainActivity::class.java).setup()
        val mainActivity = mainCtrl.get()
        drainMainLooper()

        // Step 1: Tap New Project -> opens ProjectEntryBottomSheet directly at Canvas Size Setup
        mainActivity.findViewById<View>(R.id.btnStartEditing).performClick()
        drainMainLooper()

        val sheet = mainActivity.supportFragmentManager.findFragmentByTag(ProjectEntryBottomSheet.TAG)
            as? ProjectEntryBottomSheet
        assertNotNull("Canvas setup bottom sheet must open on New Project tap", sheet)

        val optionsContainer = sheet!!.requireView().findViewById<View>(R.id.projectOptionsContainer)
        val configContainer = sheet.requireView().findViewById<View>(R.id.canvasConfigContainer)
        assertEquals(View.GONE, optionsContainer.visibility)
        assertEquals(View.VISIBLE, configContainer.visibility)

        // Step 2: Confirm canvas creation directly -> opens EditorActivity
        sheet.requireView().findViewById<View>(R.id.btnCreateBlankCanvas).performClick()
        drainMainLooper()

        val launchedIntent = shadowOf(mainActivity).nextStartedActivity
        assertNotNull(launchedIntent)
        assertEquals(EditorActivity::class.java.name, launchedIntent.component?.className)

        // Step 3: Launch EditorActivity directly with custom size 1440x2560 & transparent bg
        val editorIntent = EditorActivity.createBlankProjectIntent(
            context = context,
            config = PixoraProjectConfig(
                projectName = "Direct Flow Canvas",
                canvasWidth = 1440,
                canvasHeight = 2560,
                preset = PixoraCanvasPreset.CUSTOM,
                backgroundColor = Color.TRANSPARENT,
                isTransparentBackground = true
            )
        )
        val editorCtrl = Robolectric.buildActivity(EditorActivity::class.java, editorIntent).setup()
        val editor = editorCtrl.get()
        drainMainLooper()

        // No unwanted empty-activity/import dialog
        val unwantedOverlay = editor.findViewById<View>(R.id.emptyBlankCanvasOverlay)
        assertEquals(View.GONE, unwantedOverlay.visibility)
        assertEquals(View.GONE, editor.findViewById<View>(R.id.emptyPhotoState).visibility)

        val vm = ViewModelProvider(editor)[EditorViewModel::class.java]
        val state = vm.uiState.value
        assertTrue(state.hasImage)
        assertEquals(1440, state.originalWidth)
        assertEquals(2560, state.originalHeight)
        assertTrue(state.isTransparentCanvas)
        assertTrue(state.workingSnapshot.background.isTransparent())
        assertTrue("No auto-created object layers expected", state.workingSnapshot.effectiveOverlayOrder().isEmpty())
        assertTrue(state.workingSnapshot.imageOverlays.isEmpty())

        // User can immediately add Text & Shape independently
        vm.selectTool(EditorToolType.TEXT)
        vm.addTextLayer("Immediate Text")
        vm.closeActiveToolPanel(commit = true)
        vm.selectTool(EditorToolType.SHAPE)
        vm.addShapeLayer(ShapeType.RECTANGLE)
        vm.closeActiveToolPanel(commit = true)
        drainMainLooper()

        assertEquals(1, vm.uiState.value.workingSnapshot.textLayers.size)
        assertEquals(1, vm.uiState.value.workingSnapshot.shapeLayers.size)
        assertEquals(View.GONE, unwantedOverlay.visibility)
    }

    // ------------------------------------------------------------------------
    // BUG FIX 03: Original Image Quality Preservation (Highest Priority)
    // ------------------------------------------------------------------------

    @Test
    fun imageImportAndPreviewRender_preservesExactNative1080x2400ResolutionAndCrispText() {
        val (srcFile, srcBmp) = createCrispScreenshotFile(1080, 2400)
        val srcUri = Uri.fromFile(srcFile)

        try {
            // 1) Verify ImageLoaderHelper.importOverlayImage keeps exact 1080x2400 (no 2048 cap!)
            val imported = runBlocking {
                ImageLoaderHelper.importOverlayImage(context, srcUri)
            }.getOrThrow()
            assertEquals(1080, imported.width)
            assertEquals(2400, imported.height)

            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(imported.cachedPath, bounds)
            assertEquals(1080, bounds.outWidth)
            assertEquals(2400, bounds.outHeight)

            // 2) Verify EditorViewModel.loadNewImage preserves exact 1080x2400 on main image layer
            val editorCtrl = Robolectric.buildActivity(
                EditorActivity::class.java,
                EditorActivity.createUriIntent(context, srcUri)
            ).setup()
            val editor = editorCtrl.get()
            val vm = ViewModelProvider(editor)[EditorViewModel::class.java]
            waitUntil {
                val st = vm.uiState.value
                !st.isLoading && st.hasImage && st.workingSnapshot.imageOverlays.isNotEmpty()
            }

            val st = vm.uiState.value
            assertEquals(1080, st.originalWidth)
            assertEquals(2400, st.originalHeight)
            val layerPath = st.workingSnapshot.imageOverlays.first().cachedImagePath
            val storedBounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(layerPath, storedBounds)
            assertEquals("Stored overlay PNG must preserve native width", 1080, storedBounds.outWidth)
            assertEquals("Stored overlay PNG must preserve native height", 2400, storedBounds.outHeight)

            // 3) Verify interactive editor preview decode (usePreviewCache = true) does NOT downsample 1080x2400!
            val previewBmp = Bitmap.createBitmap(1080, 2400, Bitmap.Config.ARGB_8888)
            ImageOverlayRenderer.drawOverlays(
                context = context,
                canvas = Canvas(previewBmp),
                imageRect = RectF(0f, 0f, 1080f, 2400f),
                snapshot = st.workingSnapshot,
                usePreviewCache = true
            )
            val cachedPreviewRaw = ImageOverlayRenderer.peekCachedRawBitmap(layerPath)
            assertNotNull("Preview layer bitmap should fit inside heap cache", cachedPreviewRaw)
            assertEquals(1080, cachedPreviewRaw!!.width)
            assertEquals(2400, cachedPreviewRaw.height)
            previewBmp.recycle()

            // 4) Verify Full-Res Lossless PNG Export preserves exact dimensions & pixel crispness
            val pngExport = runBlocking {
                ImageExportManager.exportFullResolution(
                    context = context,
                    sourceUri = null,
                    sourceDrawableRes = null,
                    cachedSourceFilePath = null,
                    snapshot = st.workingSnapshot,
                    format = ExportFormat.PNG,
                    quality = 100,
                    rawFileName = "sharp_test_png",
                    isBlankProject = true,
                    blankWidth = 1080,
                    blankHeight = 2400,
                    blankBackgroundColor = Color.TRANSPARENT
                )
            }.getOrThrow()
            assertEquals(1080, pngExport.width)
            assertEquals(2400, pngExport.height)

            val exportedBmp = context.contentResolver.openInputStream(Uri.parse(pngExport.outputUriString))?.use {
                BitmapFactory.decodeStream(it)
            }
            assertNotNull(exportedBmp)
            assertEquals(1080, exportedBmp!!.width)
            assertEquals(2400, exportedBmp.height)

            // Check text band (y = 280..450, x = 90..920) pixel accuracy against original screenshot
            var diffSum = 0L
            var pixelCount = 0
            var darkTextPixelsInExport = 0
            for (y in 280..450 step 2) {
                for (x in 90..920 step 2) {
                    val orig = srcBmp.getPixel(x, y)
                    val exp = exportedBmp.getPixel(x, y)
                    diffSum += abs(Color.red(orig) - Color.red(exp)) +
                        abs(Color.green(orig) - Color.green(exp)) +
                        abs(Color.blue(orig) - Color.blue(exp))
                    pixelCount++
                    if (Color.red(exp) < 50 && Color.green(exp) < 50 && Color.blue(exp) < 50) {
                        darkTextPixelsInExport++
                    }
                }
            }
            val meanChannelError = diffSum.toDouble() / (pixelCount * 3.0)
            assertTrue("Expected dark crisp text pixels in export, got $darkTextPixelsInExport", darkTextPixelsInExport > 100)
            assertTrue("Lossless PNG export mean channel error too high: $meanChannelError", meanChannelError < 1.5)
            exportedBmp.recycle()

            // 5) Verify High-Quality JPEG export works & preserves dimensions
            val jpgExport = runBlocking {
                ImageExportManager.exportFullResolution(
                    context = context,
                    sourceUri = null,
                    sourceDrawableRes = null,
                    cachedSourceFilePath = null,
                    snapshot = st.workingSnapshot,
                    format = ExportFormat.JPG,
                    quality = 95,
                    rawFileName = "sharp_test_jpg",
                    isBlankProject = true,
                    blankWidth = 1080,
                    blankHeight = 2400,
                    blankBackgroundColor = Color.WHITE,
                    solidBackgroundFallbackColor = Color.WHITE
                )
            }.getOrThrow()
            assertEquals(1080, jpgExport.width)
            assertEquals(2400, jpgExport.height)

            // 6) Verify .pxproj save + restore preserves full-res overlay PNG dimensions
            val projectDoc = vm.buildProjectDocument(editor)!!
            val savedFile = runBlocking {
                PixoraProjectRepository.saveProjectToWorkspace(editor, projectDoc, embedLocalAssets = true)
            }.getOrThrow()
            val reloaded = runBlocking {
                PixoraProjectRepository.loadProjectWithReportFromFile(editor, savedFile)
            }.getOrThrow().document
            val reloadedOverlayPath = reloaded.snapshot.imageOverlays.first().cachedImagePath
            val reloadedBounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(reloadedOverlayPath, reloadedBounds)
            assertEquals(1080, reloadedBounds.outWidth)
            assertEquals(2400, reloadedBounds.outHeight)
        } finally {
            if (!srcBmp.isRecycled) srcBmp.recycle()
        }
    }

    @Test
    fun multipleHighResOverlayLayers_renderCleanlyAndKeepIndividualResolutions() {
        val (f1, b1) = createCrispScreenshotFile(1080, 2400, "shot1.png")
        val (f2, b2) = createCrispScreenshotFile(1200, 1800, "shot2.png")
        try {
            val blankIntent = EditorActivity.createBlankProjectIntent(
                context = context,
                config = PixoraProjectConfig(
                    projectName = "Multi Layer",
                    canvasWidth = 1200,
                    canvasHeight = 2400,
                    preset = PixoraCanvasPreset.CUSTOM,
                    backgroundColor = Color.TRANSPARENT,
                    isTransparentBackground = true
                )
            )
            val editorCtrl = Robolectric.buildActivity(EditorActivity::class.java, blankIntent).setup()
            val editor = editorCtrl.get()
            val vm = ViewModelProvider(editor)[EditorViewModel::class.java]
            drainMainLooper()

            var completedCount = -1
            vm.addMultipleImageOverlayLayers(editor, listOf(Uri.fromFile(f1), Uri.fromFile(f2))) {
                completedCount = it
            }
            waitUntil { completedCount == 2 }

            val layers = vm.uiState.value.workingSnapshot.imageOverlays
            assertEquals(2, layers.size)

            val b1Opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(layers[0].cachedImagePath, b1Opts)
            assertEquals(1080, b1Opts.outWidth)
            assertEquals(2400, b1Opts.outHeight)

            val b2Opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(layers[1].cachedImagePath, b2Opts)
            assertEquals(1200, b2Opts.outWidth)
            assertEquals(1800, b2Opts.outHeight)
        } finally {
            if (!b1.isRecycled) b1.recycle()
            if (!b2.isRecycled) b2.recycle()
        }
    }
}
