package com.pixora.studio

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ApplicationProvider
import com.pixora.studio.managers.EditorSessionManager
import com.pixora.studio.editors.effects.EffectRenderer
import com.pixora.studio.rendering.ImageRenderPipeline
import com.pixora.studio.editors.effects.MaskRenderer
import com.pixora.studio.models.AppliedEffectNode
import com.pixora.studio.models.EditorLayerItem
import com.pixora.studio.models.EditorSnapshot
import com.pixora.studio.models.EditorToolType
import com.pixora.studio.models.EffectMaskConfig
import com.pixora.studio.models.EffectParams
import com.pixora.studio.models.LayerBlendMode
import com.pixora.studio.models.MaskGradientMode
import com.pixora.studio.models.MaskPoint
import com.pixora.studio.models.MaskStroke
import com.pixora.studio.models.MaskToolMode
import com.pixora.studio.models.VisualEffectType
import com.pixora.studio.activities.EditorActivity
import com.pixora.studio.editors.EditorViewModel
import com.pixora.studio.utilities.setSnappedValue
import com.pixora.studio.editors.canvas.EditorCanvasView
import com.pixora.studio.editors.canvas.MaskCanvasView
import com.google.android.material.slider.Slider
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
import java.time.Duration
import kotlin.math.abs

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class Phase071EffectsRegressionRobolectricTest {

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

    private fun launchEditorWithSample(initialTool: EditorToolType? = EditorToolType.BLUR): Triple<EditorActivity, EditorViewModel, () -> Unit> {
        val intent = EditorActivity.createDrawableIntent(
            context = context,
            drawableRes = R.drawable.img_sample_landscape_1796997606409,
            initialTool = initialTool
        )
        val controller = Robolectric.buildActivity(EditorActivity::class.java, intent).setup()
        val activity = controller.get()
        val root = activity.findViewById<View>(R.id.editorRoot)
        val editorCanvas = activity.findViewById<EditorCanvasView>(R.id.editorCanvas)
        val frameBitmap = Bitmap.createBitmap(1080, 1920, Bitmap.Config.ARGB_8888)
        val frameCanvas = Canvas(frameBitmap)

        fun pumpFrame() {
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(40))
            root.measure(
                View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(1920, View.MeasureSpec.EXACTLY)
            )
            root.layout(0, 0, 1080, 1920)
            root.draw(frameCanvas)
        }

        val deadline = System.currentTimeMillis() + 10_000L
        val vm = ViewModelProvider(activity)[EditorViewModel::class.java]
        while (System.currentTimeMillis() < deadline) {
            pumpFrame()
            if (vm.uiState.value.hasImage && !editorCanvas.getImageDisplayRect().isEmpty) {
                break
            }
        }
        assertTrue("Expected image loaded in EditorActivity", vm.uiState.value.hasImage)
        return Triple(activity, vm, ::pumpFrame)
    }

    @Test
    fun radialBlurCrosshair_dragMultiTouchZoomPanReopenAndPreserveCenter() {
        val (activity, vm, pumpFrame) = launchEditorWithSample(EditorToolType.BLUR)
        val editorCanvas = activity.findViewById<EditorCanvasView>(R.id.editorCanvas)
        val maskCanvas = activity.findViewById<MaskCanvasView>(R.id.maskCanvas)

        vm.addEffectNode(activity, VisualEffectType.RADIAL_BLUR)
        repeat(5) { pumpFrame() }

        val initialBounds = editorCanvas.getImageDisplayRect()
        assertFalse("Image bounds should be non-empty", initialBounds.isEmpty)
        assertEquals(View.VISIBLE, maskCanvas.visibility)

        // 1. Touch near initial center (0.5, 0.5) inside 48dp handle and drag to fractional normalized coordinates
        val startX = initialBounds.left + initialBounds.width() * 0.505f
        val startY = initialBounds.top + initialBounds.height() * 0.495f
        val now = SystemClock.uptimeMillis()

        val down = MotionEvent.obtain(now, now, MotionEvent.ACTION_DOWN, startX, startY, 0)
        assertTrue("Expected crosshair DOWN to be captured", maskCanvas.onTouchEvent(down))
        pumpFrame()

        val drag1X = initialBounds.left + initialBounds.width() * 0.6342f
        val drag1Y = initialBounds.top + initialBounds.height() * 0.3718f
        val move1 = MotionEvent.obtain(now, now + 16, MotionEvent.ACTION_MOVE, drag1X, drag1Y, 0)
        assertTrue(maskCanvas.dispatchTouchEvent(move1))
        pumpFrame()

        // 2. Simulate accidental second finger touch & lift during drag (previously unsafe without pointerId tracking)
        val ptrDown = MotionEvent.obtain(
            now, now + 24,
            MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
            2,
            arrayOf(
                MotionEvent.PointerProperties().apply { id = 0 },
                MotionEvent.PointerProperties().apply { id = 1 }
            ),
            arrayOf(
                MotionEvent.PointerCoords().apply { x = drag1X; y = drag1Y },
                MotionEvent.PointerCoords().apply { x = 10f; y = 10f }
            ),
            0, 0, 1f, 1f, 0, 0, 0, 0
        )
        assertTrue(maskCanvas.onTouchEvent(ptrDown))
        val ptrUp = MotionEvent.obtain(
            now, now + 32,
            MotionEvent.ACTION_POINTER_UP or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
            2,
            arrayOf(
                MotionEvent.PointerProperties().apply { id = 0 },
                MotionEvent.PointerProperties().apply { id = 1 }
            ),
            arrayOf(
                MotionEvent.PointerCoords().apply { x = drag1X; y = drag1Y },
                MotionEvent.PointerCoords().apply { x = 10f; y = 10f }
            ),
            0, 0, 1f, 1f, 0, 0, 0, 0
        )
        assertTrue(maskCanvas.onTouchEvent(ptrUp))
        pumpFrame()

        // 3. Release primary pointer cleanly without crash
        val up1 = MotionEvent.obtain(now, now + 48, MotionEvent.ACTION_UP, drag1X, drag1Y, 0)
        assertTrue(maskCanvas.dispatchTouchEvent(up1))
        repeat(4) { pumpFrame() }

        val afterUp1 = vm.uiState.value.activeEffectNode()!!
        assertEquals(0.6342f, afterUp1.params.centerX, 0.015f)
        assertEquals(0.3718f, afterUp1.params.centerY, 0.015f)

        // Verify Center X and Center Y sliders updated cleanly in Blur Studio without crash
        val paramsContainer = activity.findViewById<LinearLayout>(R.id.layoutBlurParamsContainer)
        val sliders = (0 until paramsContainer.childCount).mapNotNull { idx ->
            val row = paramsContainer.getChildAt(idx) as? LinearLayout
            (0 until (row?.childCount ?: 0)).firstNotNullOfOrNull { c -> row?.getChildAt(c) as? Slider }
        }
        assertEquals(5, sliders.size)
        assertEquals(63f, sliders[2].value, 1.5f)
        assertEquals(37f, sliders[3].value, 1.5f)

        // 4. Touch far away from crosshair -> MaskCanvasView must NOT swallow it so EditorCanvasView can zoom/pan
        val farDown = MotionEvent.obtain(now + 100, now + 100, MotionEvent.ACTION_DOWN, 2f, 2f, 0)
        assertFalse("Outside touches should pass through to EditorCanvasView", maskCanvas.onTouchEvent(farDown))
        farDown.recycle()

        // 5. Zoom and resize bounds -> drag crosshair cleanly using updated zoomed image coordinates
        editorCanvas.toggleFitOrOriginalZoom()
        pumpFrame()
        val zoomedBounds = editorCanvas.getImageDisplayRect()
        assertTrue("Zoomed image bounds must be wider than fit bounds", zoomedBounds.width() > initialBounds.width())

        val grabZoomX = zoomedBounds.left + zoomedBounds.width() * afterUp1.params.centerX
        val grabZoomY = zoomedBounds.top + zoomedBounds.height() * afterUp1.params.centerY
        val targetZoomX = zoomedBounds.left + zoomedBounds.width() * 0.2512f
        val targetZoomY = zoomedBounds.top + zoomedBounds.height() * 0.7845f

        val zDown = MotionEvent.obtain(now + 200, now + 200, MotionEvent.ACTION_DOWN, grabZoomX, grabZoomY, 0)
        assertTrue("Expected crosshair capture at zoomed coords", maskCanvas.onTouchEvent(zDown))
        val zMove = MotionEvent.obtain(now + 200, now + 220, MotionEvent.ACTION_MOVE, targetZoomX, targetZoomY, 0)
        assertTrue(maskCanvas.onTouchEvent(zMove))
        val zUp = MotionEvent.obtain(now + 200, now + 240, MotionEvent.ACTION_UP, targetZoomX, targetZoomY, 0)
        assertTrue(maskCanvas.onTouchEvent(zUp))
        repeat(4) { pumpFrame() }

        val afterZoomedDrag = vm.uiState.value.activeEffectNode()!!
        assertEquals(0.2512f, afterZoomedDrag.params.centerX, 0.015f)
        assertEquals(0.7845f, afterZoomedDrag.params.centerY, 0.015f)

        // 6. Apply, close panel, reopen Blur tool, and confirm saved center position is preserved
        activity.findViewById<View>(R.id.btnBlurApply).performClick()
        pumpFrame()
        assertEquals(null, vm.uiState.value.activeTool)

        vm.selectTool(EditorToolType.BLUR)
        pumpFrame()
        val reopened = vm.uiState.value.activeEffectNode()!!
        assertEquals(VisualEffectType.RADIAL_BLUR, reopened.type)
        assertEquals(0.2512f, reopened.params.centerX, 0.015f)
        assertEquals(0.7845f, reopened.params.centerY, 0.015f)

        listOf(down, move1, ptrDown, ptrUp, up1, zDown, zMove, zUp).forEach { it.recycle() }
    }

    @Test
    fun verifyMaterialSliderBehaviorOnFractionalValue() {
        val themedCtx = android.view.ContextThemeWrapper(context, R.style.Theme_Pixora)
        val slider = Slider(themedCtx).apply {
            valueFrom = 0f
            valueTo = 100f
            stepSize = 1f
        }
        slider.setSnappedValue(51.37f)
        slider.setSnappedValue(Float.NaN)
        slider.setSnappedValue(999f)
        slider.setSnappedValue(-50f)
        assertEquals(0f, slider.value, 0.01f)
        slider.measure(
            View.MeasureSpec.makeMeasureSpec(500, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(100, View.MeasureSpec.EXACTLY)
        )
        slider.layout(0, 0, 500, 100)
        val bmp = Bitmap.createBitmap(500, 100, Bitmap.Config.ARGB_8888)
        slider.draw(Canvas(bmp))
        bmp.recycle()
    }

    @Test
    fun all32Effects_minDefaultMaxAndTinyBitmap_nonDestructiveAndCrashFree() {
        val source = Bitmap.createBitmap(96, 72, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(source)
        canvas.drawColor(Color.rgb(40, 90, 160))
        canvas.drawCircle(48f, 36f, 22f, android.graphics.Paint().apply { color = Color.rgb(250, 210, 90) })
        val origPixels = IntArray(source.width * source.height)
        source.getPixels(origPixels, 0, source.width, 0, 0, source.width, source.height)

        val tiny = Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.rgb(120, 180, 220))
        }

        val minParams = EffectParams(
            intensity = 0f, opacity = 0f, radius = 0f, distance = 0f, angle = -180f,
            strength = 0f, feather = 0f, threshold = 0f, maskRefinement = 0f,
            centerX = 0f, centerY = 0f, size = 0f, blur = 0f,
            temperature = -100f, tint = -100f, exposure = -100f, contrast = -100f,
            highlights = -100f, shadows = -100f, saturation = -100f, vibrance = -100f,
            roundness = 0f, redOffset = -50f, greenOffset = -50f, blueOffset = -50f, fade = 0f
        )
        val maxParams = EffectParams(
            intensity = 100f, opacity = 100f, radius = 100f, distance = 100f, angle = 180f,
            strength = 100f, feather = 100f, threshold = 100f, maskRefinement = 100f,
            centerX = 1f, centerY = 1f, size = 100f, blur = 100f,
            temperature = 100f, tint = 100f, exposure = 100f, contrast = 100f,
            highlights = 100f, shadows = 100f, saturation = 100f, vibrance = 100f,
            roundness = 100f, redOffset = 50f, greenOffset = 50f, blueOffset = 50f, fade = 100f
        )

        VisualEffectType.entries.forEach { type ->
            listOf(minParams, type.defaultParams(), maxParams).forEachIndexed { idx, p ->
                val blend = if (idx == 2) LayerBlendMode.COLOR_DODGE else type.defaultBlendMode
                val node = AppliedEffectNode(id = "test_${type.name}_$idx", type = type, params = p, blendMode = blend)

                val out = EffectRenderer.applySingleEffect(source, node, preserveSourceAlpha = false)
                assertFalse("${type.name} returned recycled bitmap", out.isRecycled)
                assertEquals("${type.name} width mismatch", source.width, out.width)
                assertEquals("${type.name} height mismatch", source.height, out.height)
                out.recycle()

                val tinyOut = EffectRenderer.applySingleEffect(tiny, node, preserveSourceAlpha = true)
                assertFalse("${type.name} tiny returned recycled bitmap", tinyOut.isRecycled)
                assertEquals(4, tinyOut.width)
                assertEquals(4, tinyOut.height)
                tinyOut.recycle()
            }
        }

        // Verify original image bitmap pixels were NEVER mutated
        val afterPixels = IntArray(source.width * source.height)
        source.getPixels(afterPixels, 0, source.width, 0, 0, source.width, source.height)
        assertTrue("Original bitmap mutated by effects!", origPixels.contentEquals(afterPixels))

        tiny.recycle()
        source.recycle()
    }

    @Test
    fun maskEditor_brushEraserGradientInvertSaveAndRestoreFlow() {
        val (activity, vm, pumpFrame) = launchEditorWithSample(EditorToolType.EFFECTS)
        val editorCanvas = activity.findViewById<EditorCanvasView>(R.id.editorCanvas)
        val maskCanvas = activity.findViewById<MaskCanvasView>(R.id.maskCanvas)
        val tabs = activity.findViewById<LinearLayout>(R.id.layoutFxStudioTabs)

        vm.addEffectNode(activity, VisualEffectType.GAUSSIAN_BLUR)
        pumpFrame()
        tabs.getChildAt(3).performClick() // MASK tab
        repeat(4) { pumpFrame() }

        assertTrue(vm.uiState.value.isMaskEditing)
        assertEquals(View.VISIBLE, activity.findViewById<View>(R.id.tvMaskModeBadge).visibility)
        val bounds = editorCanvas.getImageDisplayRect()

        // Configure Brush Size, Hardness, Flow, Feather, Opacity
        vm.setMaskBrushConfig(sizeRatio = 0.14f, hardness = 0.35f, flow = 0.75f)
        vm.updateActiveEffectMask(immediate = true) { it.copy(feather = 45f, opacity = 82f) }
        pumpFrame()

        // 1. Brush stroke
        val now = SystemClock.uptimeMillis()
        val bx1 = bounds.left + bounds.width() * 0.25f
        val by1 = bounds.top + bounds.height() * 0.30f
        val bx2 = bounds.left + bounds.width() * 0.75f
        val by2 = bounds.top + bounds.height() * 0.70f
        maskCanvas.onTouchEvent(MotionEvent.obtain(now, now, MotionEvent.ACTION_DOWN, bx1, by1, 0))
        maskCanvas.onTouchEvent(MotionEvent.obtain(now, now + 15, MotionEvent.ACTION_MOVE, bx2, by2, 0))
        maskCanvas.onTouchEvent(MotionEvent.obtain(now, now + 30, MotionEvent.ACTION_UP, bx2, by2, 0))
        pumpFrame()

        // 2. Single-tap dot with Eraser
        vm.setMaskToolMode(MaskToolMode.ERASER)
        pumpFrame()
        val tapX = bounds.centerX()
        val tapY = bounds.centerY()
        maskCanvas.onTouchEvent(MotionEvent.obtain(now + 60, now + 60, MotionEvent.ACTION_DOWN, tapX, tapY, 0))
        maskCanvas.onTouchEvent(MotionEvent.obtain(now + 60, now + 80, MotionEvent.ACTION_UP, tapX, tapY, 0))
        pumpFrame()

        // 3. Linear gradient + Invert toggle
        vm.setMaskToolMode(MaskToolMode.LINEAR_GRADIENT)
        pumpFrame()
        maskCanvas.onTouchEvent(MotionEvent.obtain(now + 120, now + 120, MotionEvent.ACTION_DOWN, bx1, by1, 0))
        maskCanvas.onTouchEvent(MotionEvent.obtain(now + 120, now + 140, MotionEvent.ACTION_MOVE, bx2, by2, 0))
        maskCanvas.onTouchEvent(MotionEvent.obtain(now + 120, now + 160, MotionEvent.ACTION_UP, bx2, by2, 0))
        activity.findViewById<View>(R.id.btnMaskInvert).performClick()
        repeat(6) { pumpFrame() }

        // Save mask -> Apply Effects -> Reopen Effects/Mask and verify state persisted!
        activity.findViewById<View>(R.id.btnMaskDone).performClick()
        pumpFrame()
        assertFalse(vm.uiState.value.isMaskEditing)

        activity.findViewById<View>(R.id.btnEffectsApply).performClick()
        pumpFrame()

        vm.selectTool(EditorToolType.EFFECTS)
        pumpFrame()
        val restoredMask = vm.uiState.value.activeEffectNode()!!.mask
        assertEquals(2, restoredMask.strokes.size)
        assertFalse(restoredMask.strokes[0].isEraser)
        assertTrue(restoredMask.strokes[1].isEraser)
        assertEquals(1, restoredMask.strokes[1].points.size)
        assertEquals(MaskGradientMode.LINEAR, restoredMask.gradientMode)
        assertTrue(restoredMask.inverted)
        assertEquals(45f, restoredMask.feather, 0.5f)
        assertEquals(82f, restoredMask.opacity, 0.5f)

        // Verify MaskRenderer overlay preview works with active mask
        val overlayBmp = MaskRenderer.renderMaskOverlayPreview(200, 150, restoredMask)
        assertNotNull(overlayBmp)
        overlayBmp!!.recycle()
    }

    @Test
    fun effectStackLifecycle_beforeAfterComparison_andUndoRedoHistory() {
        val (activity, vm, pumpFrame) = launchEditorWithSample(EditorToolType.EFFECTS)
        val btnBeforeAfter = activity.findViewById<View>(R.id.btnFxCompareHold)
        val badge = activity.findViewById<TextView>(R.id.tvBeforeAfterBadge)
        val editorCanvas = activity.findViewById<EditorCanvasView>(R.id.editorCanvas)

        // Add two stacked effects and customize
        vm.addEffectNode(activity, VisualEffectType.VIGNETTE)
        val fx1Id = vm.uiState.value.activeEffectNodeId!!
        vm.addEffectNode(activity, VisualEffectType.CINEMATIC_COLOR_GRADING)
        val fx2Id = vm.uiState.value.activeEffectNodeId!!
        vm.updateActiveEffectParams(immediate = true) { it.copy(temperature = 45f, contrast = 30f) }
        repeat(6) { pumpFrame() }

        // Hold Before/After -> verify comparing mode shows originalPreviewBitmap and hides crosshair
        val now = SystemClock.uptimeMillis()
        btnBeforeAfter.dispatchTouchEvent(MotionEvent.obtain(now, now, MotionEvent.ACTION_DOWN, 10f, 10f, 0))
        pumpFrame()
        assertTrue(vm.uiState.value.isComparingBefore)
        assertEquals(View.VISIBLE, badge.visibility)
        assertEquals(View.GONE, activity.findViewById<View>(R.id.maskCanvas).visibility)

        btnBeforeAfter.dispatchTouchEvent(MotionEvent.obtain(now, now + 50, MotionEvent.ACTION_UP, 10f, 10f, 0))
        pumpFrame()
        assertFalse(vm.uiState.value.isComparingBefore)
        assertEquals(View.GONE, badge.visibility)

        // Reorder, Toggle Enable/Disable, Apply -> Undo -> Redo
        vm.moveEffectOrder(fx2Id, moveUp = true)
        assertEquals(fx2Id, vm.uiState.value.workingSnapshot.effectStack.first().id)
        vm.toggleEffectNodeEnabled(fx1Id)
        assertFalse(vm.uiState.value.workingSnapshot.effectStack.first { it.id == fx1Id }.enabled)

        activity.findViewById<View>(R.id.btnEffectsApply).performClick()
        repeat(4) { pumpFrame() }

        assertEquals(2, vm.uiState.value.committedSnapshot.effectStack.size)
        assertTrue(vm.uiState.value.canUndo)

        // Add another effect then Cancel -> must discard uncommitted edit
        vm.selectTool(EditorToolType.EFFECTS)
        pumpFrame()
        vm.addEffectNode(activity, VisualEffectType.GLITCH)
        assertEquals(3, vm.uiState.value.workingSnapshot.effectStack.size)
        activity.findViewById<View>(R.id.btnEffectsCancel).performClick()
        pumpFrame()
        assertEquals(2, vm.uiState.value.committedSnapshot.effectStack.size)

        // Undo -> stack back to 0 -> Redo -> stack back to 2 with exact params
        vm.undo()
        repeat(4) { pumpFrame() }
        assertEquals(0, vm.uiState.value.committedSnapshot.effectStack.size)
        assertTrue(vm.uiState.value.canRedo)

        vm.redo()
        repeat(4) { pumpFrame() }
        assertEquals(2, vm.uiState.value.committedSnapshot.effectStack.size)
        assertEquals(fx2Id, vm.uiState.value.committedSnapshot.effectStack.first().id)
        assertEquals(45f, vm.uiState.value.committedSnapshot.effectStack.first().params.temperature, 0.1f)
        assertFalse(vm.uiState.value.committedSnapshot.effectStack[1].enabled)
        assertFalse(editorCanvas.getImageDisplayRect().isEmpty)
    }

    @Test
    fun samsungGalaxyM13_highRes12MpStackRender_noOomCrash() {
        // Simulates 12MP export pass using chunked/strip pipelines
        val bmp12Mp = Bitmap.createBitmap(4000, 3000, Bitmap.Config.ARGB_8888)
        bmp12Mp.eraseColor(Color.rgb(75, 110, 145))

        val stack = listOf(
            AppliedEffectNode(
                id = "m13_bg",
                type = VisualEffectType.BACKGROUND_BLUR,
                params = VisualEffectType.BACKGROUND_BLUR.defaultParams().copy(strength = 75f)
            ),
            AppliedEffectNode(
                id = "m13_cg",
                type = VisualEffectType.CINEMATIC_COLOR_GRADING,
                params = VisualEffectType.CINEMATIC_COLOR_GRADING.defaultParams()
            ),
            AppliedEffectNode(
                id = "m13_ca",
                type = VisualEffectType.CHROMATIC_ABERRATION,
                params = VisualEffectType.CHROMATIC_ABERRATION.defaultParams()
            ),
            AppliedEffectNode(
                id = "m13_vig",
                type = VisualEffectType.VIGNETTE,
                params = VisualEffectType.VIGNETTE.defaultParams()
            ),
            AppliedEffectNode(
                id = "m13_flare",
                type = VisualEffectType.LENS_FLARE,
                blendMode = LayerBlendMode.SCREEN,
                params = VisualEffectType.LENS_FLARE.defaultParams()
            )
        )

        val out = EffectRenderer.renderEffectStack(
            source = bmp12Mp,
            stack = stack,
            useCache = false,
            preserveSourceAlpha = false
        )
        assertFalse(out.isRecycled)
        assertEquals(4000, out.width)
        assertEquals(3000, out.height)
        out.recycle()
        bmp12Mp.recycle()
    }
}
