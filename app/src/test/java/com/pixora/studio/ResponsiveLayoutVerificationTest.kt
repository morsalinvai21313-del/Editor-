package com.pixora.studio

import android.content.Context
import android.content.res.Configuration
import android.graphics.Color
import android.os.Looper
import android.util.DisplayMetrics
import android.view.View
import android.widget.FrameLayout
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ApplicationProvider
import com.pixora.studio.editors.stickers.StickerAsset
import com.pixora.studio.managers.EditorSessionManager
import com.pixora.studio.editors.effects.EffectRenderer
import com.pixora.studio.models.EditorToolType
import com.pixora.studio.models.PixoraProjectConfig
import com.pixora.studio.models.ShapeType
import com.pixora.studio.activities.EditorActivity
import com.pixora.studio.editors.EditorViewModel
import com.pixora.studio.activities.ExportActivity
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.Duration

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ResponsiveLayoutVerificationTest {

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
        repeat(6) {
            shadow.idle()
            shadow.idleFor(Duration.ofMillis(30))
        }
    }

    private fun measureAndLayoutActivity(activity: android.app.Activity, widthDp: Int, heightDp: Int) {
        val density = activity.resources.displayMetrics.density
        val widthPx = (widthDp * density).toInt().coerceAtLeast(320)
        val heightPx = (heightDp * density).toInt().coerceAtLeast(320)
        val root = activity.findViewById<View>(android.R.id.content)
        root.measure(
            View.MeasureSpec.makeMeasureSpec(widthPx, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(heightPx, View.MeasureSpec.EXACTLY)
        )
        root.layout(0, 0, widthPx, heightPx)
    }

    private fun assertEditorPanelsResponsive(
        qualifiers: String,
        widthDp: Int,
        heightDp: Int,
        fontScale: Float = 1.0f
    ) {
        RuntimeEnvironment.setQualifiers(qualifiers)
        val config = Configuration(context.resources.configuration).apply {
            this.fontScale = fontScale
        }
        @Suppress("DEPRECATION")
        context.resources.updateConfiguration(config, context.resources.displayMetrics)

        val intent = EditorActivity.createBlankProjectIntent(
            context = context,
            config = PixoraProjectConfig(
                projectName = "Responsive Check",
                canvasWidth = 1080,
                canvasHeight = 1080,
                backgroundColor = Color.TRANSPARENT,
                isTransparentBackground = true
            )
        )
        val controller = Robolectric.buildActivity(EditorActivity::class.java, intent).setup()
        val activity = controller.get()
        activity.resources.configuration.fontScale = fontScale
        @Suppress("DEPRECATION")
        activity.resources.updateConfiguration(activity.resources.configuration, activity.resources.displayMetrics)
        drainMainLooper()

        val vm = ViewModelProvider(activity)[EditorViewModel::class.java]
        vm.addTextLayer("Sample")
        vm.addShapeLayer(ShapeType.CIRCLE)
        vm.addSticker(StickerAsset("star", R.drawable.sticker_star, R.string.sticker_star))
        vm.closeActiveToolPanel(commit = true)
        drainMainLooper()

        val topBar = activity.findViewById<View>(R.id.editorTopToolbar)
        val dock = activity.findViewById<View>(R.id.bottomDockContainer)
        val panelContainer = activity.findViewById<FrameLayout>(R.id.panelContainer)

        val toolButtonsMap: Map<EditorToolType, Pair<Int, Int>> = mapOf(
            EditorToolType.ADJUST to (R.id.btnAdjustCancel to R.id.btnAdjustApply),
            EditorToolType.FILTERS to (R.id.btnFiltersCancel to R.id.btnFiltersApply),
            EditorToolType.EFFECTS to (R.id.btnEffectsCancel to R.id.btnEffectsApply),
            EditorToolType.BLUR to (R.id.btnBlurCancel to R.id.btnBlurApply),
            EditorToolType.CROP to (R.id.btnCropCancel to R.id.btnCropApply),
            EditorToolType.ROTATE to (R.id.btnRotateFlipCancel to R.id.btnRotateFlipApply),
            EditorToolType.BACKGROUND to (R.id.btnBgCancel to R.id.btnBgApply),
            EditorToolType.TEXT to (R.id.btnTextCancel to R.id.btnTextApply),
            EditorToolType.SHAPE to (R.id.btnShapeCancel to R.id.btnShapeApply),
            EditorToolType.STICKERS to (R.id.btnStickersCancel to R.id.btnStickersApply),
            EditorToolType.TRANSFORM to (R.id.btnTransformCancel to R.id.btnTransformApply),
            EditorToolType.IMAGE_SHADOW to (R.id.btnImgShadowCancel to R.id.btnImgShadowApply),
            EditorToolType.LAYERS to (R.id.btnLayersCancel to R.id.btnLayersApply),
            EditorToolType.MORE to (R.id.btnMoreClose to R.id.btnMoreImportImages)
        )

        toolButtonsMap.forEach { (tool, btnPair) ->
            vm.selectTool(tool)
            drainMainLooper()
            measureAndLayoutActivity(activity, widthDp, heightDp)

            assertEquals("panelContainer must be visible for $tool", View.VISIBLE, panelContainer.visibility)
            assertTrue(
                "[$qualifiers font=$fontScale $tool] panelContainer.top (${panelContainer.top}) overlapped topBar.bottom (${topBar.bottom})",
                panelContainer.top >= topBar.bottom
            )
            assertTrue(
                "[$qualifiers font=$fontScale $tool] panelContainer.bottom (${panelContainer.bottom}) overlapped dock.top (${dock.top})",
                panelContainer.bottom <= dock.top
            )

            val cancelBtn = activity.findViewById<View>(btnPair.first)
            val applyBtn = activity.findViewById<View>(btnPair.second)
            listOf(cancelBtn, applyBtn).forEach { btn ->
                assertEquals("Button must be visible for $tool ($qualifiers)", View.VISIBLE, btn.visibility)
                assertTrue("Button width must be > 0 for $tool ($qualifiers)", btn.width > 0)
                assertTrue("Button height must be > 0 for $tool ($qualifiers)", btn.height > 0)
                val panelLoc = IntArray(2)
                val btnLoc = IntArray(2)
                panelContainer.getLocationInWindow(panelLoc)
                btn.getLocationInWindow(btnLoc)
                assertTrue(
                    "[$qualifiers font=$fontScale $tool] Button bottom (${btnLoc[1] + btn.height}) clipped outside panelContainer (${panelLoc[1] + panelContainer.height})",
                    btnLoc[1] + btn.height <= panelLoc[1] + panelContainer.height + 2
                )
                assertTrue(
                    "[$qualifiers font=$fontScale $tool] Button right (${btnLoc[0] + btn.width}) clipped outside panelContainer (${panelLoc[0] + panelContainer.width})",
                    btnLoc[0] + btn.width <= panelLoc[0] + panelContainer.width + 2
                )
            }
        }
    }

    @Test
    fun editorPanels_compactNarrowPortrait_320x480_noClippingOrOverlap() {
        assertEditorPanelsResponsive("w320dp-h480dp-port", widthDp = 320, heightDp = 480)
    }

    @Test
    fun editorPanels_standardPortrait_360x640_noClippingOrOverlap() {
        assertEditorPanelsResponsive("w360dp-h640dp-port", widthDp = 360, heightDp = 640)
    }

    @Test
    fun editorPanels_landscapePhone_640x360_noClippingOrOverlap() {
        assertEditorPanelsResponsive("w640dp-h360dp-land", widthDp = 640, heightDp = 360)
    }

    @Test
    fun editorPanels_tablet_800x1280_noClippingOrOverlap() {
        assertEditorPanelsResponsive("w800dp-h1280dp-port", widthDp = 800, heightDp = 1280)
    }

    @Test
    fun editorPanels_largeFontScale135_narrowPortrait_noClippingOrOverlap() {
        assertEditorPanelsResponsive("w320dp-h480dp-port", widthDp = 320, heightDp = 480, fontScale = 1.35f)
    }

    @Test
    fun exportActivity_compactNarrowAndLargeFont_actionButtonsFitCleanly() {
        RuntimeEnvironment.setQualifiers("w320dp-h480dp-port")
        val vm = EditorViewModel().apply {
            startBlankProject(context, PixoraProjectConfig(canvasWidth = 600, canvasHeight = 600, isTransparentBackground = true))
            addShapeLayer(ShapeType.STAR)
            closeActiveToolPanel(commit = true)
        }
        val intent = ExportActivity.createIntent(
            context = context,
            selectedLayerId = null
        )
        val controller = Robolectric.buildActivity(ExportActivity::class.java, intent).setup()
        val activity = controller.get()
        activity.resources.configuration.fontScale = 1.35f
        @Suppress("DEPRECATION")
        activity.resources.updateConfiguration(activity.resources.configuration, activity.resources.displayMetrics)
        drainMainLooper()

        measureAndLayoutActivity(activity, widthDp = 320, heightDp = 480)
        val topBar = activity.findViewById<View>(R.id.exportTopBar)
        val bottomBar = activity.findViewById<View>(R.id.exportBottomActions)
        val saveFolder = activity.findViewById<View>(R.id.btnExportSaveFolder)
        val saveGallery = activity.findViewById<View>(R.id.btnExportSaveGallery)

        assertTrue("Export bottom bar must not overlap top bar", bottomBar.top >= topBar.bottom)
        assertTrue("Save Folder button must have positive size", saveFolder.width > 0 && saveFolder.height > 0)
        assertTrue("Save Gallery button must have positive size", saveGallery.width > 0 && saveGallery.height > 0)
    }
}
