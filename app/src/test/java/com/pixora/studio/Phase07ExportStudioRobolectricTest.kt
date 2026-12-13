package com.pixora.studio

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.net.Uri
import android.os.Environment
import android.os.Looper
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ApplicationProvider
import com.pixora.studio.activities.CustomBgRemoverActivity
import com.pixora.studio.activities.EditorActivity
import com.pixora.studio.activities.ExportActivity
import com.pixora.studio.activities.MainActivity
import com.pixora.studio.activities.SettingsActivity
import com.pixora.studio.activities.SplashActivity
import com.pixora.studio.editors.EditorViewModel
import com.pixora.studio.exporting.ExportPresetManager
import com.pixora.studio.exporting.ExportRenderer
import com.pixora.studio.exporting.ImageExportManager
import com.pixora.studio.managers.EditorSessionManager
import com.pixora.studio.models.AdjustmentState
import com.pixora.studio.models.BackgroundMode
import com.pixora.studio.models.BackgroundState
import com.pixora.studio.models.EditorSnapshot
import com.pixora.studio.models.EditorToolType
import com.pixora.studio.models.ExportAspectPolicy
import com.pixora.studio.models.ExportFormat
import com.pixora.studio.models.ExportProgress
import com.pixora.studio.models.ExportResolutionPreset
import com.pixora.studio.models.ExportSettings
import com.pixora.studio.models.ExportStage
import com.pixora.studio.models.FilterPreset
import com.pixora.studio.models.FilterState
import com.pixora.studio.models.PixoraCanvasPreset
import com.pixora.studio.models.PixoraProjectConfig
import com.pixora.studio.models.ShapeOverlayLayer
import com.pixora.studio.models.ShapeType
import com.pixora.studio.models.TextOverlayLayer
import com.pixora.studio.storage.ProjectShareHelper
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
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
import java.time.Duration

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class Phase07ExportStudioRobolectricTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        EditorSessionManager.clear()
        context.getSharedPreferences("pixora_export_studio_prefs", Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
    }

    @After
    fun tearDown() {
        EditorSessionManager.clear()
    }

    @Test
    fun `package migration - runtime package, FileProvider authority, and manifest activities resolve under com pixora studio`() {
        assertEquals("com.pixora.studio", context.packageName)
        assertEquals("com.pixora.studio", BuildConfig.APPLICATION_ID)

        val pm = context.packageManager
        val expectedActivities = listOf(
            SplashActivity::class.java,
            MainActivity::class.java,
            EditorActivity::class.java,
            ExportActivity::class.java,
            CustomBgRemoverActivity::class.java,
            SettingsActivity::class.java
        )
        expectedActivities.forEach { actClass ->
            val info = pm.getActivityInfo(ComponentName(context, actClass), 0)
            assertNotNull("Activity not declared in manifest: ${actClass.name}", info)
        }

        val provider = pm.resolveContentProvider("com.pixora.studio.fileprovider", PackageManager.GET_META_DATA)
        assertNotNull("FileProvider must be registered for com.pixora.studio.fileprovider", provider)

        val dummyProj = File(context.cacheDir, "shared_projects").apply { mkdirs() }
            .let { File(it, "test_share.pxproj").apply { writeText("pixora") } }
        val shareChooser = ProjectShareHelper.buildShareIntent(context, dummyProj, "Export Check")
        val targetIntent = shareChooser.getParcelableExtra<android.content.Intent>(android.content.Intent.EXTRA_INTENT)
        val uri = targetIntent?.getParcelableExtra<Uri>(android.content.Intent.EXTRA_STREAM)
        assertEquals("com.pixora.studio.fileprovider", uri?.authority)
        dummyProj.delete()
    }

    @Test
    fun `export PNG preserves genuine alpha transparency, crisp text, and pHYs 300 DPI chunk`() = runBlocking {
        val snapshot = EditorSnapshot(
            background = BackgroundState(mode = BackgroundMode.TRANSPARENT),
            textLayers = listOf(
                TextOverlayLayer(
                    id = "txt_sharp",
                    text = "Pixora Crisp 12pt Export",
                    x = 0.5f,
                    y = 0.5f,
                    fontSizeSp = 18f,
                    colorInt = Color.WHITE
                )
            ),
            shapeLayers = listOf(
                ShapeOverlayLayer(
                    id = "shape_badge",
                    type = ShapeType.ROUNDED_RECT,
                    x = 0.5f,
                    y = 0.25f,
                    widthRatio = 0.25f,
                    heightRatio = 0.14f,
                    fillColor = Color.RED
                )
            )
        )

        val outDir = File(context.cacheDir, "p07_png").apply { mkdirs() }
        val outFile = File(outDir, "transparent_check.png")

        val res = ImageExportManager.exportWithSettings(
            context = context,
            sourceUri = null,
            sourceDrawableRes = null,
            cachedSourceFilePath = null,
            snapshot = snapshot,
            settings = ExportSettings(
                format = ExportFormat.PNG,
                resolutionPreset = ExportResolutionPreset.CUSTOM,
                customWidth = 1024,
                customHeight = 1024,
                lockAspectRatio = false,
                preserveTransparency = true,
                dpi = 300,
                fileName = "transparent_check"
            ),
            targetSafUri = Uri.fromFile(outFile),
            isBlankProject = true,
            blankWidth = 1024,
            blankHeight = 1024,
            blankBackgroundColor = Color.TRANSPARENT
        ).getOrThrow()

        assertEquals(1024, res.width)
        assertEquals(1024, res.height)
        assertTrue(outFile.exists() && outFile.length() > 500L)

        val bytes = outFile.readBytes()
        assertTrue(String(bytes, Charsets.ISO_8859_1).contains("pHYs"))

        val decoded = BitmapFactory.decodeFile(outFile.absolutePath)
        assertEquals(1024, decoded.width)
        assertEquals(1024, decoded.height)
        assertEquals(0, Color.alpha(decoded.getPixel(8, 8)))
        val shapePx = decoded.getPixel(512, 256)
        assertEquals("shapePx=0x${Integer.toHexString(shapePx)}", 255, Color.alpha(shapePx))
        assertTrue(Color.red(shapePx) > 200 && Color.blue(shapePx) < 40)
        decoded.recycle()
    }

    @Test
    fun `export JPG applies solid fallback background color cleanly and respects quality curve`() = runBlocking {
        val snapshot = EditorSnapshot(
            background = BackgroundState(mode = BackgroundMode.TRANSPARENT),
            shapeLayers = listOf(
                ShapeOverlayLayer(
                    id = "s_center",
                    type = ShapeType.CIRCLE,
                    x = 0.5f,
                    y = 0.5f,
                    widthRatio = 0.25f,
                    heightRatio = 0.25f,
                    fillColor = Color.YELLOW
                )
            )
        )
        val outDir = File(context.cacheDir, "p07_jpg").apply { mkdirs() }
        val hiFile = File(outDir, "jpg_hi.jpg")
        val loFile = File(outDir, "jpg_lo.jpg")

        ImageExportManager.exportWithSettings(
            context = context,
            sourceUri = null,
            sourceDrawableRes = null,
            cachedSourceFilePath = null,
            snapshot = snapshot,
            settings = ExportSettings(
                format = ExportFormat.JPG,
                resolutionPreset = ExportResolutionPreset.CUSTOM,
                customWidth = 800,
                customHeight = 800,
                quality = 95,
                preserveTransparency = false,
                solidBackgroundFallbackColor = Color.BLUE,
                fileName = "jpg_hi"
            ),
            targetSafUri = Uri.fromFile(hiFile),
            isBlankProject = true,
            blankWidth = 800,
            blankHeight = 800,
            blankBackgroundColor = Color.TRANSPARENT
        ).getOrThrow()

        ImageExportManager.exportWithSettings(
            context = context,
            sourceUri = null,
            sourceDrawableRes = null,
            cachedSourceFilePath = null,
            snapshot = snapshot,
            settings = ExportSettings(
                format = ExportFormat.JPG,
                resolutionPreset = ExportResolutionPreset.CUSTOM,
                customWidth = 800,
                customHeight = 800,
                quality = 25,
                preserveTransparency = false,
                solidBackgroundFallbackColor = Color.BLUE,
                fileName = "jpg_lo"
            ),
            targetSafUri = Uri.fromFile(loFile),
            isBlankProject = true,
            blankWidth = 800,
            blankHeight = 800,
            blankBackgroundColor = Color.TRANSPARENT
        ).getOrThrow()

        assertTrue("High-quality JPG should be larger than low-quality JPG", hiFile.length() > loFile.length())
        val decoded = BitmapFactory.decodeFile(hiFile.absolutePath)
        val corner = decoded.getPixel(10, 10)
        assertEquals(255, Color.alpha(corner))
        assertTrue(
            "Fallback blue background expected, got 0x${Integer.toHexString(corner)} (${decoded.width}x${decoded.height})",
            Color.blue(corner) > 200 && Color.red(corner) < 40
        )
        val center = decoded.getPixel(400, 400)
        assertTrue(
            "Center yellow circle expected, got 0x${Integer.toHexString(center)}",
            Color.red(center) > 200 && Color.green(center) > 200 && Color.blue(center) < 60
        )
        decoded.recycle()
    }

    @Test
    fun `export WEBP supports lossless and lossy modes with alpha transparency preserved`() = runBlocking {
        val snapshot = EditorSnapshot(
            background = BackgroundState(mode = BackgroundMode.TRANSPARENT),
            shapeLayers = listOf(
                ShapeOverlayLayer(
                    id = "s_webp",
                    type = ShapeType.STAR,
                    x = 0.5f,
                    y = 0.5f,
                    widthRatio = 0.3f,
                    heightRatio = 0.3f,
                    fillColor = Color.GREEN
                )
            )
        )
        val outDir = File(context.cacheDir, "p07_webp").apply { mkdirs() }
        val losslessOut = File(outDir, "webp_lossless.webp")
        val lossyOut = File(outDir, "webp_lossy.webp")

        ImageExportManager.exportWithSettings(
            context = context,
            sourceUri = null,
            sourceDrawableRes = null,
            cachedSourceFilePath = null,
            snapshot = snapshot,
            settings = ExportSettings(
                format = ExportFormat.WEBP,
                resolutionPreset = ExportResolutionPreset.CUSTOM,
                customWidth = 720,
                customHeight = 720,
                quality = 100,
                preserveTransparency = true,
                fileName = "webp_lossless"
            ),
            targetSafUri = Uri.fromFile(losslessOut),
            isBlankProject = true,
            blankWidth = 720,
            blankHeight = 720
        ).getOrThrow()

        ImageExportManager.exportWithSettings(
            context = context,
            sourceUri = null,
            sourceDrawableRes = null,
            cachedSourceFilePath = null,
            snapshot = snapshot,
            settings = ExportSettings(
                format = ExportFormat.WEBP,
                resolutionPreset = ExportResolutionPreset.CUSTOM,
                customWidth = 720,
                customHeight = 720,
                quality = 60,
                preserveTransparency = true,
                fileName = "webp_lossy"
            ),
            targetSafUri = Uri.fromFile(lossyOut),
            isBlankProject = true,
            blankWidth = 720,
            blankHeight = 720
        ).getOrThrow()

        assertTrue(losslessOut.length() > 0L && lossyOut.length() > 0L)
        val decoded = BitmapFactory.decodeFile(losslessOut.absolutePath)
        assertEquals(720, decoded.width)
        assertEquals(0, Color.alpha(decoded.getPixel(5, 5)))
        val starPx = decoded.getPixel(360, 360)
        assertTrue("Center green star pixel expected opaque, got 0x${Integer.toHexString(starPx)}", Color.alpha(starPx) > 200 && Color.green(starPx) > 200)
        decoded.recycle()
    }

    @Test
    fun `resolution presets cover Original, SD, HD, Full HD, 2K, 4K, Custom and validate memory budget`() {
        assertEquals(1600 to 900, ExportPresetManager.resolveOutputDimensions(1600, 900, ExportSettings(resolutionPreset = ExportResolutionPreset.ORIGINAL)))
        assertEquals(700 to 1800, ExportPresetManager.resolveOutputDimensions(1000, 1000, ExportSettings(resolutionPreset = ExportResolutionPreset.SD, isLandscapeVariant = false, aspectPolicy = ExportAspectPolicy.FIT_CANVAS)))
        assertEquals(1280 to 1920, ExportPresetManager.resolveOutputDimensions(1000, 1000, ExportSettings(resolutionPreset = ExportResolutionPreset.HD, isLandscapeVariant = false, aspectPolicy = ExportAspectPolicy.FIT_CANVAS)))
        assertEquals(1920 to 1080, ExportPresetManager.resolveOutputDimensions(1600, 900, ExportSettings(resolutionPreset = ExportResolutionPreset.FULL_HD, isLandscapeVariant = true, aspectPolicy = ExportAspectPolicy.PRESERVE_ASPECT)))
        assertEquals(2560 to 1440, ExportPresetManager.resolveOutputDimensions(1600, 900, ExportSettings(resolutionPreset = ExportResolutionPreset.QHD_2K, isLandscapeVariant = true, aspectPolicy = ExportAspectPolicy.PRESERVE_ASPECT)))
        assertEquals(3840 to 2160, ExportPresetManager.resolveOutputDimensions(1600, 900, ExportSettings(resolutionPreset = ExportResolutionPreset.ULTRA_HD, isLandscapeVariant = true, aspectPolicy = ExportAspectPolicy.PRESERVE_ASPECT)))
        assertEquals(1200 to 675, ExportPresetManager.resolveOutputDimensions(1600, 900, ExportSettings(resolutionPreset = ExportResolutionPreset.CUSTOM, customWidth = 1200, customHeight = 675, aspectPolicy = ExportAspectPolicy.FIT_CANVAS)))

        val mem4k = ExportPresetManager.assessMemoryBudget(3840, 2160, maxHeapBytes = 512L * 1024L * 1024L)
        assertFalse(mem4k.isBlocked)
        assertTrue(mem4k.isHighResolutionWarning)

        val memUnsafe = ExportPresetManager.assessMemoryBudget(9000, 9000, maxHeapBytes = 512L * 1024L * 1024L)
        assertTrue(memUnsafe.isBlocked)
        assertFalse(ExportPresetManager.isValidDimension(32))
        assertFalse(ExportPresetManager.isValidDimension(9000))
        assertTrue(ExportPresetManager.isValidDimension(2560))
    }

    @Test
    fun `2K tiled strip rendering exports multi-layer and multi-effect artwork non-destructively`() = runBlocking {
        val src = Bitmap.createBitmap(800, 450, Bitmap.Config.ARGB_8888).apply {
            eraseColor(0xFF335577.toInt())
        }
        val initialSnapshot = EditorSnapshot(
            adjustments = AdjustmentState(contrast = 15f, saturation = 10f),
            filter = FilterState(preset = FilterPreset.CINEMATIC, intensity = 0.6f),
            background = BackgroundState(mode = BackgroundMode.SOLID, solidColor = 0xFF202530.toInt()),
            shapeLayers = listOf(
                ShapeOverlayLayer(
                    id = "s_multi",
                    type = ShapeType.HEXAGON,
                    x = 0.35f,
                    y = 0.5f,
                    widthRatio = 0.2f,
                    heightRatio = 0.25f,
                    fillColor = Color.MAGENTA
                )
            ),
            textLayers = listOf(
                TextOverlayLayer(
                    id = "t_multi",
                    text = "PIXORA 2K",
                    x = 0.65f,
                    y = 0.5f,
                    fontSizeSp = 36f,
                    colorInt = Color.WHITE
                )
            )
        )

        val frame2k = ExportRenderer.renderFromSourceBitmap(
            context = context,
            sourceBitmap = src,
            snapshot = initialSnapshot,
            settings = ExportSettings(
                format = ExportFormat.PNG,
                resolutionPreset = ExportResolutionPreset.QHD_2K,
                isLandscapeVariant = true,
                aspectPolicy = ExportAspectPolicy.PRESERVE_ASPECT
            ),
            fullCanvasW = 1600,
            fullCanvasH = 900,
            isPreviewOnly = false
        )
        assertEquals(2560, frame2k.bitmap.width)
        assertEquals(1440, frame2k.bitmap.height)
        assertEquals(1, initialSnapshot.shapeLayers.size)
        assertEquals(1, initialSnapshot.textLayers.size)
        assertEquals(BackgroundMode.SOLID, initialSnapshot.background.mode)
        frame2k.bitmap.recycle()
        src.recycle()
    }

    @Test
    fun `sequential Pixora_Design_001 naming avoids filename collisions`() {
        val first = ImageExportManager.nextSequentialFileName(context)
        assertEquals("Pixora_Design_001", first)

        val baseDir = context.getExternalFilesDir(Environment.DIRECTORY_PICTURES) ?: context.filesDir
        val pixoraDir = File(baseDir, "Pixora").apply { mkdirs() }
        val f1 = File(pixoraDir, "Pixora_Design_001.png").apply { writeBytes(byteArrayOf(1, 2, 3)) }
        try {
            val nextSuggested = ImageExportManager.nextSequentialFileName(context)
            assertEquals("Pixora_Design_002", nextSuggested)

            val uniqueForExisting = ImageExportManager.resolveUniqueFileName(
                context = context,
                rawBaseName = "Pixora_Design_001",
                format = ExportFormat.PNG
            )
            assertEquals("Pixora_Design_001_1.png", uniqueForExisting)
        } finally {
            f1.delete()
        }
    }

    @Test
    fun `export reports determinate stages and cancels cleanly without corrupting state or temp files`() = runBlocking {
        val snapshot = EditorSnapshot(
            background = BackgroundState(mode = BackgroundMode.SOLID, solidColor = Color.DKGRAY)
        )
        val outDir = File(context.cacheDir, "p07_progress").apply { mkdirs() }
        val stages = mutableListOf<ExportProgress>()

        val okFile = File(outDir, "progress_ok.png")
        ImageExportManager.exportWithSettings(
            context = context,
            sourceUri = null,
            sourceDrawableRes = null,
            cachedSourceFilePath = null,
            snapshot = snapshot,
            settings = ExportSettings(
                format = ExportFormat.PNG,
                resolutionPreset = ExportResolutionPreset.CUSTOM,
                customWidth = 512,
                customHeight = 512,
                fileName = "progress_ok"
            ),
            targetSafUri = Uri.fromFile(okFile),
            isBlankProject = true,
            blankWidth = 512,
            blankHeight = 512,
            onProgress = { stages.add(it) }
        ).getOrThrow()

        assertTrue(stages.any { it.stage == ExportStage.PREPARING })
        assertTrue(stages.any { it.stage == ExportStage.RENDERING })
        assertTrue(stages.any { it.stage == ExportStage.ENCODING })
        assertTrue(stages.any { it.stage == ExportStage.SAVING && it.percent == 100 })
        assertTrue(stages.zipWithNext().all { (a, b) -> b.percent >= a.percent })

        val cancelTarget = File(outDir, "should_not_exist.png")
        var caughtCancel = false
        val job = launch {
            try {
                ImageExportManager.exportWithSettings(
                    context = context,
                    sourceUri = null,
                    sourceDrawableRes = null,
                    cachedSourceFilePath = null,
                    snapshot = snapshot,
                    settings = ExportSettings(
                        format = ExportFormat.PNG,
                        resolutionPreset = ExportResolutionPreset.QHD_2K,
                        isLandscapeVariant = true,
                        fileName = "cancel_test"
                    ),
                    targetSafUri = Uri.fromFile(cancelTarget),
                    isBlankProject = true,
                    blankWidth = 1080,
                    blankHeight = 1080
                )
            } catch (_: CancellationException) {
                caughtCancel = true
            }
        }
        job.cancel()
        job.join()
        assertTrue(job.isCancelled || caughtCancel)
        val stageDir = File(context.cacheDir, "export_stage")
        val remainingTemp = stageDir.listFiles()?.size ?: 0
        assertEquals(0, remainingTemp)
    }

    @Test
    fun `ExportActivity displays 2K preset, preview badges, and preserves EditorViewModel project history`() {
        val editorIntent = EditorActivity.createBlankProjectIntent(
            context = context,
            config = PixoraProjectConfig(
                projectName = "Export Studio Check",
                canvasWidth = 1080,
                canvasHeight = 1080,
                preset = PixoraCanvasPreset.SQUARE_1_1,
                backgroundColor = Color.TRANSPARENT,
                isTransparentBackground = true
            )
        )
        val editorCtrl = Robolectric.buildActivity(EditorActivity::class.java, editorIntent).setup()
        val editor = editorCtrl.get()
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(120))
        val vm = ViewModelProvider(editor)[EditorViewModel::class.java]
        vm.selectTool(EditorToolType.SHAPE)
        vm.addShapeLayer(ShapeType.CIRCLE)
        vm.closeActiveToolPanel(commit = true)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(120))

        val beforeLayers = vm.uiState.value.workingSnapshot.effectiveOverlayOrder().size
        val beforeCanUndo = vm.uiState.value.canUndo

        val controller = Robolectric.buildActivity(ExportActivity::class.java).setup()
        val activity = controller.get()

        val presetsLayout = activity.findViewById<LinearLayout>(R.id.layoutExportResolutionPresets)
        val presetLabels = (0 until presetsLayout.childCount).map {
            (presetsLayout.getChildAt(it) as TextView).text.toString()
        }
        assertTrue(presetLabels.any { it.contains("2K") })
        assertTrue(presetLabels.any { it.contains("4K") })

        val fileInput = activity.findViewById<EditText>(R.id.etStudioFileName)
        assertEquals("Pixora_Design_001", fileInput.text.toString())

        val fmtBadge = activity.findViewById<TextView>(R.id.tvExportSummaryFormatQuality)
        val alphaBadge = activity.findViewById<TextView>(R.id.tvExportSummaryTransparency)
        assertTrue(fmtBadge.text.toString().contains("PNG"))
        assertEquals(activity.getString(R.string.export_transparency_alpha), alphaBadge.text.toString())

        assertEquals(View.GONE, activity.findViewById<View>(R.id.exportProgressContainer).visibility)

        controller.pause().stop().destroy()

        assertEquals(beforeLayers, vm.uiState.value.workingSnapshot.effectiveOverlayOrder().size)
        assertEquals(beforeCanUndo, vm.uiState.value.canUndo)
        editorCtrl.pause().stop().destroy()
    }
}
