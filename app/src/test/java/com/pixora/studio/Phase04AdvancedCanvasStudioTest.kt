package com.pixora.studio

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.RectF
import android.net.Uri
import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.widget.EditText
import android.widget.TextView
import androidx.lifecycle.ViewModelProvider
import androidx.recyclerview.widget.RecyclerView
import androidx.test.core.app.ApplicationProvider
import com.pixora.studio.managers.EditorSessionManager
import com.pixora.studio.editors.effects.EffectRenderer
import com.pixora.studio.exporting.ExportRenderer
import com.pixora.studio.editors.layers.LayerOperationsManager
import com.pixora.studio.editors.layers.LayerZOrderAction
import com.pixora.studio.editors.canvas.ObjectAlignmentAction
import com.pixora.studio.editors.canvas.ObjectAlignmentManager
import com.pixora.studio.storage.PixoraProjectRepository
import com.pixora.studio.editors.canvas.SmartSnappingEngine
import com.pixora.studio.models.EditorToolType
import com.pixora.studio.models.ExportFormat
import com.pixora.studio.models.ExportScope
import com.pixora.studio.models.ExportSettings
import com.pixora.studio.models.GuideOrientation
import com.pixora.studio.models.PixoraProjectConfig
import com.pixora.studio.models.ShapeType
import com.pixora.studio.models.SmartGuideKind
import com.pixora.studio.editors.stickers.StickerAsset
import com.pixora.studio.models.ToolbarContextMode
import com.pixora.studio.activities.EditorActivity
import com.pixora.studio.editors.EditorViewModel
import com.pixora.studio.adapters.LayerAdapter
import com.pixora.studio.editors.canvas.OverlayCanvasView
import com.pixora.studio.editors.canvas.RulerGuidesOverlayView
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
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.io.FileOutputStream
import java.time.Duration
import kotlin.math.abs

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class Phase04AdvancedCanvasStudioTest {

    private lateinit var context: Context
    private val activeControllers = mutableListOf<ActivityController<EditorActivity>>()

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        EditorSessionManager.clear()
        EffectRenderer.clearCache()
    }

    @After
    fun tearDown() {
        activeControllers.forEach { ctrl ->
            runCatching { ctrl.pause().stop().destroy() }
        }
        activeControllers.clear()
        EditorSessionManager.clear()
        EffectRenderer.clearCache()
    }

    private fun drainMainLooper() {
        val shadow = shadowOf(Looper.getMainLooper())
        repeat(8) {
            shadow.idle()
            shadow.idleFor(Duration.ofMillis(25))
        }
    }

    private fun launchEditor(
        w: Int = 1000,
        h: Int = 1000,
        transparent: Boolean = false
    ): Pair<EditorActivity, EditorViewModel> {
        val config = PixoraProjectConfig(
            projectName = "Phase04 Studio Test",
            canvasWidth = w,
            canvasHeight = h,
            backgroundColor = if (transparent) Color.TRANSPARENT else Color.WHITE,
            isTransparentBackground = transparent
        )
        val intent = EditorActivity.createBlankProjectIntent(context, config)
        val controller = Robolectric.buildActivity(EditorActivity::class.java, intent).setup()
        activeControllers.add(controller)
        val activity = controller.get()
        val vm = ViewModelProvider(activity)[EditorViewModel::class.java]
        val deadline = System.currentTimeMillis() + 5000L
        while (!vm.uiState.value.hasImage && System.currentTimeMillis() < deadline) {
            Thread.sleep(15)
            drainMainLooper()
        }
        drainMainLooper()
        return activity to vm
    }

    private fun importBitmapOverlay(vm: EditorViewModel, width: Int, height: Int, color: Int): String {
        val f = File(context.cacheDir, "p04_import_${System.nanoTime()}.png")
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).apply { eraseColor(color) }
        FileOutputStream(f).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bmp.recycle()
        val countBefore = vm.uiState.value.workingSnapshot.imageOverlays.size
        var done = false
        vm.addMultipleImageOverlayLayers(context, listOf(Uri.fromFile(f))) { done = true }
        val deadline = System.currentTimeMillis() + 5000L
        while ((!done || vm.uiState.value.workingSnapshot.imageOverlays.size <= countBefore) &&
            System.currentTimeMillis() < deadline
        ) {
            Thread.sleep(15)
            drainMainLooper()
        }
        drainMainLooper()
        return vm.uiState.value.workingSnapshot.imageOverlays.last().id
    }

    private fun touchEvent(action: Int, x: Float, y: Float, downTime: Long): MotionEvent {
        return MotionEvent.obtain(
            downTime,
            SystemClock.uptimeMillis(),
            action,
            x,
            y,
            0
        )
    }

    // TEST 01: Smart Alignment, Grid Right/Bottom Snapping & Smooth Non-Sticky Sequential Touch Drag
    @Test
    fun test01_smartSnappingEdgesEqualSpacingGridAndSmoothNonStickyDrag() {
        val (activity, vm) = launchEditor(1000, 1000)

        vm.addShapeLayer(ShapeType.SQUARE)
        vm.setTransformPositionXY(0.20f, 0.30f)
        vm.setTransformSizePx(100f, 100f)

        vm.addShapeLayer(ShapeType.SQUARE)
        vm.setTransformPositionXY(0.45f, 0.30f)
        vm.setTransformSizePx(100f, 100f)

        vm.addShapeLayer(ShapeType.SQUARE)
        val idC = vm.uiState.value.selectedOverlayLayerId!!
        vm.setTransformPositionXY(0.75f, 0.70f)
        vm.setTransformSizePx(100f, 100f)
        drainMainLooper()

        val snap = vm.uiState.value.workingSnapshot
        val boundsC = SmartSnappingEngine.computeObjectBoundsNorm(snap, idC, 1000, 1000)!!

        // 1. Canvas center + horizontal object center alignment + distance indicator
        val centerSnap = SmartSnappingEngine.snapBounds(
            snapshot = snap,
            movingHalfW = boundsC.halfW,
            movingHalfH = boundsC.halfH,
            rawCenterX = 0.506f,
            rawCenterY = 0.305f,
            excludedLeafIds = setOf(idC),
            canvasWidth = 1000,
            canvasHeight = 1000
        )
        assertEquals(0.500f, centerSnap.x, 0.001f)
        assertEquals(0.300f, centerSnap.y, 0.001f)
        assertTrue(centerSnap.guideLines.any { it.kind == SmartGuideKind.CANVAS_CENTER })
        assertTrue(centerSnap.guideLines.any { it.kind == SmartGuideKind.OBJECT_CENTER })
        assertTrue(centerSnap.distanceBadges.isNotEmpty())

        // 2. Equal spacing triplet [A(0.20), B(0.45), C(0.70)]
        val equalSnap = SmartSnappingEngine.snapBounds(
            snapshot = snap,
            movingHalfW = boundsC.halfW,
            movingHalfH = boundsC.halfH,
            rawCenterX = 0.704f,
            rawCenterY = 0.300f,
            excludedLeafIds = setOf(idC),
            canvasWidth = 1000,
            canvasHeight = 1000
        )
        assertEquals(0.700f, equalSnap.x, 0.002f)
        assertTrue(equalSnap.guideLines.any { it.kind == SmartGuideKind.EQUAL_SPACING })
        assertTrue(equalSnap.distanceBadges.any { it.isEqualSpacing })

        // 3. Snap to grid checks right/bottom edges cleanly
        vm.toggleSnapToObjects()
        vm.toggleSnapToCanvasCenter()
        vm.setGridSpacingPx(100f)
        vm.toggleSnapToGrid()
        drainMainLooper()
        val gridSnap = SmartSnappingEngine.snapBounds(
            snapshot = vm.uiState.value.workingSnapshot,
            movingHalfW = 0.05f,
            movingHalfH = 0.05f,
            rawCenterX = 0.752f, // right edge = 0.802 -> snaps to 0.800 -> center = 0.750
            rawCenterY = 0.853f, // bottom edge = 0.903 -> snaps to 0.900 -> center = 0.850
            excludedLeafIds = setOf(idC),
            canvasWidth = 1000,
            canvasHeight = 1000
        )
        assertEquals(0.750f, gridSnap.x, 0.002f)
        assertEquals(0.850f, gridSnap.y, 0.002f)
        assertTrue(gridSnap.guideLines.any { it.kind == SmartGuideKind.GRID_LINE })

        // 4. Real smooth sequential touch drag on OverlayCanvasView: slow 4px steps break past center snap!
        vm.toggleSnapToGrid()
        vm.toggleSnapToCanvasCenter()
        vm.toggleSnapToObjects()
        vm.setSnapSensitivityPx(14f)
        vm.selectOverlayLayer(idC)
        vm.setTransformPositionXY(0.495f, 0.500f)
        drainMainLooper()

        val overlayView = activity.findViewById<OverlayCanvasView>(R.id.overlayCanvas)
        overlayView.measure(
            View.MeasureSpec.makeMeasureSpec(1000, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(1000, View.MeasureSpec.EXACTLY)
        )
        overlayView.layout(0, 0, 1000, 1000)
        overlayView.onLayerMoved = { lid, nx, ny -> vm.moveOverlayLayer(lid, nx, ny) }
        overlayView.onLayerDragFinished = { vm.finishOverlayDrag() }
        overlayView.setState(
            bounds = RectF(0f, 0f, 1000f, 1000f),
            newSnapshot = vm.uiState.value.workingSnapshot,
            selectedId = idC,
            showSelection = true,
            documentWidth = 1000,
            documentHeight = 1000
        )
        overlayView.draw(Canvas(Bitmap.createBitmap(1000, 1000, Bitmap.Config.ARGB_8888)))

        val t0 = SystemClock.uptimeMillis()
        overlayView.onTouchEvent(touchEvent(MotionEvent.ACTION_DOWN, 495f, 500f, t0))
        // Drag right in tiny 4px increments for 10 steps (+40px total) -> previously trapped at 500px forever!
        var x = 495f
        repeat(10) {
            x += 4f
            overlayView.onTouchEvent(touchEvent(MotionEvent.ACTION_MOVE, x, 500f, t0))
        }
        overlayView.onTouchEvent(touchEvent(MotionEvent.ACTION_UP, x, 500f, t0))
        drainMainLooper()

        val draggedShape = vm.uiState.value.workingSnapshot.findShapeLayer(idC)!!
        assertTrue("Expected non-sticky drag to break free past 0.530, got ${draggedShape.x}", draggedShape.x >= 0.530f)

        // Master snap off
        vm.toggleSnappingEnabled()
        val rawNoSnap = SmartSnappingEngine.snapBounds(
            snapshot = vm.uiState.value.workingSnapshot,
            movingHalfW = boundsC.halfW,
            movingHalfH = boundsC.halfH,
            rawCenterX = 0.505f,
            rawCenterY = 0.505f,
            excludedLeafIds = setOf(idC),
            canvasWidth = 1000,
            canvasHeight = 1000
        )
        assertEquals(0.505f, rawNoSnap.x, 0.0001f)
        assertTrue(rawNoSnap.guideLines.isEmpty())
    }

    // TEST 02: Professional Ruler & Guides System with Zoom/Pan Accuracy, Drag Create/Move/Delete, Lock & Grid
    @Test
    fun test02_rulerGuidesZoomPanCreateMoveDeleteLockAndGrid() {
        val (activity, vm) = launchEditor(1000, 1000)

        val rulerView = activity.findViewById<RulerGuidesOverlayView>(R.id.rulerGuidesOverlay)
        rulerView.measure(
            View.MeasureSpec.makeMeasureSpec(1000, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(1000, View.MeasureSpec.EXACTLY)
        )
        rulerView.layout(0, 0, 1000, 1000)

        assertTrue(vm.uiState.value.workingSnapshot.rulerSettings.showRulers)
        vm.toggleRulers()
        assertFalse(vm.uiState.value.workingSnapshot.rulerSettings.showRulers)
        vm.toggleRulers()
        vm.toggleGrid()
        vm.setGridSpacingPx(50f)
        drainMainLooper()
        assertTrue(vm.uiState.value.workingSnapshot.rulerSettings.showRulers)
        assertTrue(vm.uiState.value.workingSnapshot.gridSettings.showGrid)
        assertEquals(50f, vm.uiState.value.workingSnapshot.gridSettings.gridSpacingPx, 0.1f)

        // Simulated 2.5x Zoom & Pan: document RectF = (-500, -250, 2000, 2250) -> 2500x2500px
        val zoomedRect = RectF(-500f, -250f, 2000f, 2250f)
        rulerView.setState(
            bounds = zoomedRect,
            documentWidth = 1000,
            documentHeight = 1000,
            guides = vm.uiState.value.workingSnapshot.guides,
            rulerSettings = vm.uiState.value.workingSnapshot.rulerSettings,
            gridSettings = vm.uiState.value.workingSnapshot.gridSettings,
            interactive = true
        )

        // Drag from top ruler (y=6) down to screen y=750 -> norm = (750 - (-250)) / 2500 = 0.40f
        val t0 = SystemClock.uptimeMillis()
        assertTrue(rulerView.onTouchEvent(touchEvent(MotionEvent.ACTION_DOWN, 400f, 6f, t0)))
        assertTrue(rulerView.onTouchEvent(touchEvent(MotionEvent.ACTION_MOVE, 400f, 750f, t0)))
        assertTrue(rulerView.onTouchEvent(touchEvent(MotionEvent.ACTION_UP, 400f, 750f, t0)))
        drainMainLooper()

        assertEquals(1, vm.uiState.value.workingSnapshot.guides.size)
        val createdGuide = vm.uiState.value.workingSnapshot.guides.first()
        assertEquals(GuideOrientation.HORIZONTAL, createdGuide.orientation)
        assertEquals(0.40f, createdGuide.normPosition, 0.01f)

        // Move existing guide to screen y=1000 -> norm = (1000 - (-250)) / 2500 = 0.50f
        rulerView.setState(
            bounds = zoomedRect,
            documentWidth = 1000,
            documentHeight = 1000,
            guides = vm.uiState.value.workingSnapshot.guides,
            rulerSettings = vm.uiState.value.workingSnapshot.rulerSettings,
            gridSettings = vm.uiState.value.workingSnapshot.gridSettings,
            interactive = true
        )
        val t1 = SystemClock.uptimeMillis()
        assertTrue(rulerView.onTouchEvent(touchEvent(MotionEvent.ACTION_DOWN, 400f, 750f, t1)))
        assertTrue(rulerView.onTouchEvent(touchEvent(MotionEvent.ACTION_MOVE, 400f, 1000f, t1)))
        assertTrue(rulerView.onTouchEvent(touchEvent(MotionEvent.ACTION_UP, 400f, 1000f, t1)))
        drainMainLooper()
        assertEquals(0.50f, vm.uiState.value.workingSnapshot.guides.first().normPosition, 0.01f)

        // Lock guides -> dragging guide returns false and position stays 0.50f
        vm.toggleLockGuides()
        drainMainLooper()
        rulerView.setState(
            bounds = zoomedRect,
            documentWidth = 1000,
            documentHeight = 1000,
            guides = vm.uiState.value.workingSnapshot.guides,
            rulerSettings = vm.uiState.value.workingSnapshot.rulerSettings,
            gridSettings = vm.uiState.value.workingSnapshot.gridSettings,
            interactive = true
        )
        assertFalse(rulerView.onTouchEvent(touchEvent(MotionEvent.ACTION_DOWN, 400f, 1000f, SystemClock.uptimeMillis())))

        // Unlock & drag onto top ruler (y=5) -> deletes guide!
        vm.toggleLockGuides()
        drainMainLooper()
        rulerView.setState(
            bounds = zoomedRect,
            documentWidth = 1000,
            documentHeight = 1000,
            guides = vm.uiState.value.workingSnapshot.guides,
            rulerSettings = vm.uiState.value.workingSnapshot.rulerSettings,
            gridSettings = vm.uiState.value.workingSnapshot.gridSettings,
            interactive = true
        )
        val t2 = SystemClock.uptimeMillis()
        assertTrue(rulerView.onTouchEvent(touchEvent(MotionEvent.ACTION_DOWN, 400f, 1000f, t2)))
        assertTrue(rulerView.onTouchEvent(touchEvent(MotionEvent.ACTION_MOVE, 400f, 5f, t2)))
        assertTrue(rulerView.onTouchEvent(touchEvent(MotionEvent.ACTION_UP, 400f, 5f, t2)))
        drainMainLooper()
        assertTrue(vm.uiState.value.workingSnapshot.guides.isEmpty())

        // Center guides
        vm.addCenterGuides()
        assertEquals(2, vm.uiState.value.workingSnapshot.guides.size)
        assertTrue(vm.uiState.value.workingSnapshot.guides.all { abs(it.normPosition - 0.5f) < 0.001f })
        rulerView.draw(Canvas(Bitmap.createBitmap(1000, 1000, Bitmap.Config.ARGB_8888)))
    }

    // TEST 03: Advanced Transform Controls Across All Supported Object Types + Non-Destructive Image Quality
    @Test
    fun test03_transformControlsAllObjectTypesAndNonDestructiveBitmapQuality() {
        val (activity, vm) = launchEditor(1000, 1000)

        val imgId = importBitmapOverlay(vm, 400, 200, Color.MAGENTA)
        val imgBefore = vm.uiState.value.workingSnapshot.findImageOverlay(imgId)!!
        val originalPath = imgBefore.cachedImagePath

        vm.selectOverlayLayer(imgId)
        vm.selectTool(EditorToolType.TRANSFORM)
        drainMainLooper()

        vm.setTransformPositionXY(0.35f, 0.45f)
        vm.setTransformAspectLocked(false)
        vm.setTransformSizePx(300f, 150f)
        vm.setTransformRotation(45f, isDelta = false)
        vm.setTransformFlip(horizontal = true, vertical = false)
        vm.nudgeSelectedTransformObject(0.01f, -0.02f)
        drainMainLooper()

        val imgAfter = vm.uiState.value.workingSnapshot.findImageOverlay(imgId)!!
        assertEquals(originalPath, imgAfter.cachedImagePath)
        val decodedDisk = BitmapFactory.decodeFile(imgAfter.cachedImagePath)
        assertEquals(400, decodedDisk.width)
        assertEquals(200, decodedDisk.height)
        assertEquals(0.36f, imgAfter.x, 0.005f)
        assertEquals(0.43f, imgAfter.y, 0.005f)
        assertEquals(0.30f, imgAfter.widthRatio, 0.005f)
        assertEquals(0.15f, imgAfter.heightRatio, 0.005f)
        assertEquals(45f, imgAfter.rotationDegrees, 0.1f)
        assertTrue(imgAfter.flipHorizontal)

        vm.closeActiveToolPanel(commit = true)

        // Verify Text, Shape, Sticker transform controls & Reset Transform
        vm.addTextLayer("Studio Text")
        val textId = vm.uiState.value.selectedOverlayLayerId!!
        vm.addShapeLayer(ShapeType.SQUARE)
        val shapeId = vm.uiState.value.selectedOverlayLayerId!!
        vm.addSticker(StickerAsset("star", R.drawable.sticker_star, R.string.sticker_star))
        val stickerId = vm.uiState.value.selectedOverlayLayerId!!

        listOf(textId, shapeId, stickerId).forEach { id ->
            vm.selectOverlayLayer(id)
            vm.setTransformPositionXY(0.35f, 0.75f)
            vm.setTransformRotation(-30f, isDelta = false)
            vm.setTransformFlip(horizontal = true, vertical = true)
            val info = vm.uiState.value.selectedTransformInfo()!!
            assertEquals(0.35f, info.x, 0.005f)
            assertEquals(-30f, info.rotationDegrees, 0.5f)
            vm.resetSelectedTransform()
            val resetInfo = vm.uiState.value.selectedTransformInfo()!!
            assertEquals(0f, resetInfo.rotationDegrees, 0.1f)
        }

        // Verify EditText fields inside TransformPanel reflect active selection accurately
        vm.selectOverlayLayer(shapeId)
        vm.selectTool(EditorToolType.TRANSFORM)
        vm.setTransformPositionXY(0.64f, 0.28f)
        drainMainLooper()
        assertEquals("640", activity.findViewById<EditText>(R.id.etTransformX).text.toString())
        assertEquals("280", activity.findViewById<EditText>(R.id.etTransformY).text.toString())
        vm.closeActiveToolPanel(commit = true)
    }

    // TEST 04: 5-Object Multi-Select System, Marquee, Relative Transforms, Duplicate & Delete without Layer Creation
    @Test
    fun test04_fiveObjectMultiSelectMarqueeRelativeTransformsDuplicateAndDelete() {
        val (activity, vm) = launchEditor(1000, 1000)

        val ids = (0 until 5).map { i ->
            vm.addShapeLayer(ShapeType.SQUARE)
            val id = vm.uiState.value.selectedOverlayLayerId!!
            vm.setTransformPositionXY(0.15f + i * 0.15f, 0.20f + i * 0.10f)
            vm.setTransformSizePx(60f, 60f)
            id
        }
        drainMainLooper()

        // Individual add/remove
        vm.toggleMultiSelectMode()
        vm.setMultiSelectedLayerIds(setOf(ids[0], ids[1]))
        vm.toggleLayerMultiSelect(ids[2])
        vm.toggleLayerMultiSelect(ids[3])
        vm.toggleLayerMultiSelect(ids[4])
        assertEquals(5, vm.uiState.value.validMultiSelectionIds().size)
        vm.toggleLayerMultiSelect(ids[4])
        assertEquals(4, vm.uiState.value.validMultiSelectionIds().size)

        // Marquee Drag Selecting All 5
        vm.clearSelection()
        vm.toggleMultiSelectMode()
        val overlayView = activity.findViewById<OverlayCanvasView>(R.id.overlayCanvas)
        overlayView.measure(
            View.MeasureSpec.makeMeasureSpec(1000, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(1000, View.MeasureSpec.EXACTLY)
        )
        overlayView.layout(0, 0, 1000, 1000)
        var marqueeResult: Set<String> = emptySet()
        overlayView.onMultiSelectionChanged = { selected ->
            marqueeResult = selected
            vm.setMultiSelectedLayerIds(selected)
        }
        overlayView.setState(
            bounds = RectF(0f, 0f, 1000f, 1000f),
            newSnapshot = vm.uiState.value.workingSnapshot,
            selectedId = null,
            showSelection = true,
            documentWidth = 1000,
            documentHeight = 1000,
            multiSelectMode = true
        )
        overlayView.draw(Canvas(Bitmap.createBitmap(1000, 1000, Bitmap.Config.ARGB_8888)))
        val t0 = SystemClock.uptimeMillis()
        overlayView.onTouchEvent(touchEvent(MotionEvent.ACTION_DOWN, 50f, 50f, t0))
        overlayView.onTouchEvent(touchEvent(MotionEvent.ACTION_MOVE, 920f, 800f, t0))
        overlayView.onTouchEvent(touchEvent(MotionEvent.ACTION_UP, 920f, 800f, t0))
        drainMainLooper()
        assertEquals(5, marqueeResult.size)

        // Move 5 together -> relative dx/dy preserved & zero groups created
        vm.moveMultiSelectionByDelta(0.05f, -0.05f)
        val afterMove0 = vm.uiState.value.workingSnapshot.findShapeLayer(ids[0])!!
        val afterMove4 = vm.uiState.value.workingSnapshot.findShapeLayer(ids[4])!!
        assertEquals(0.20f, afterMove0.x, 0.005f)
        assertEquals(0.15f, afterMove0.y, 0.005f)
        assertEquals(0.80f, afterMove4.x, 0.005f)
        assertEquals(0.55f, afterMove4.y, 0.005f)
        assertTrue("Multi-select must NOT create a group layer", vm.uiState.value.workingSnapshot.groups.isEmpty())

        // Resize 5 together
        val infoBeforeResize = vm.uiState.value.selectedTransformInfo()!!
        vm.resizeMultiSelectionAroundPivot(1.2f, 1.2f, infoBeforeResize.x, infoBeforeResize.y)
        val resized0 = vm.uiState.value.workingSnapshot.findShapeLayer(ids[0])!!
        assertEquals(0.072f, resized0.widthRatio, 0.005f)

        // Rotate 5 together -> all 5 rotate +90 around combined pivot
        val infoBeforeRot = vm.uiState.value.selectedTransformInfo()!!
        vm.rotateMultiSelectionAroundPivot(90f, infoBeforeRot.x, infoBeforeRot.y)
        ids.forEach { id ->
            val rot = vm.uiState.value.workingSnapshot.findShapeLayer(id)!!.rotationDegrees
            assertEquals(90f, ((rot % 360f) + 360f) % 360f, 0.5f)
        }
        vm.finishOverlayDrag()

        // Duplicate all 5 & verify new 5 copies are selected, then delete them cleanly
        vm.duplicateSelectedLayers()
        assertEquals(10, vm.uiState.value.workingSnapshot.shapeLayers.size)
        assertEquals(5, vm.uiState.value.validMultiSelectionIds().size)
        vm.deleteSelectedObject()
        assertEquals(5, vm.uiState.value.workingSnapshot.shapeLayers.size)
    }

    // TEST 05: Logical Group & Nested Group vs Destructive Merge + Hierarchy + Undoable Ungroup
    @Test
    fun test05_nestedGroupHierarchyDuplicateZOrderUngroupVsMerge() {
        val (activity, vm) = launchEditor(1000, 1000)

        vm.addShapeLayer(ShapeType.SQUARE)
        val s1 = vm.uiState.value.selectedOverlayLayerId!!
        vm.setTransformPositionXY(0.25f, 0.25f)
        vm.updateSelectedShape { it.copy(fillColor = Color.RED) }

        vm.addShapeLayer(ShapeType.CIRCLE)
        val s2 = vm.uiState.value.selectedOverlayLayerId!!
        vm.setTransformPositionXY(0.45f, 0.45f)
        vm.updateSelectedShape { it.copy(fillColor = Color.GREEN) }

        vm.addTextLayer("Inner Label")
        val t1 = vm.uiState.value.selectedOverlayLayerId!!
        vm.setTransformPositionXY(0.65f, 0.65f)
        drainMainLooper()

        // Create inner GroupB = (s2, t1)
        vm.setMultiSelectedLayerIds(setOf(s2, t1))
        vm.groupSelectedLayers("GroupB")
        val groupBId = vm.uiState.value.selectedOverlayLayerId!!
        assertNotNull(vm.uiState.value.workingSnapshot.findGroup(groupBId))

        // Create outer GroupA = (s1, GroupB)
        vm.setMultiSelectedLayerIds(setOf(s1, groupBId))
        vm.groupSelectedLayers("GroupA")
        val groupAId = vm.uiState.value.selectedOverlayLayerId!!
        drainMainLooper()
        assertEquals(ToolbarContextMode.GROUP, vm.uiState.value.resolvedContextualToolbar().contextMode)

        // Layers panel displays hierarchy with progressive nested indentation
        vm.selectTool(EditorToolType.LAYERS)
        drainMainLooper()
        val rvLayers = activity.findViewById<RecyclerView>(R.id.rvLayers)
        val adapter = rvLayers.adapter as LayerAdapter
        val ordered = vm.uiState.value.workingSnapshot.buildOrderedLayers(1000, 1000)
        assertEquals(6, ordered.size)
        val s2ItemPos = ordered.indexOfFirst { it.id == s2 }
        assertTrue(s2ItemPos >= 0)
        val vh = adapter.onCreateViewHolder(rvLayers, 0)
        adapter.onBindViewHolder(vh, s2ItemPos)
        assertEquals(View.VISIBLE, vh.itemView.findViewById<View>(R.id.viewGroupIndent).visibility)
        assertTrue(vh.itemView.findViewById<View>(R.id.viewGroupIndent).layoutParams.width > 16)
        vm.closeActiveToolPanel(commit = true)

        // Rotate nested GroupA -> updates both GroupA, nested GroupB, and all 3 leaves!
        vm.selectOverlayLayer(groupAId)
        vm.setTransformPositionXY(0.55f, 0.55f)
        vm.setTransformRotation(45f, isDelta = false)
        drainMainLooper()
        val snapRot = vm.uiState.value.workingSnapshot
        assertEquals(45f, snapRot.findGroup(groupAId)!!.rotationDegrees, 0.2f)
        assertEquals(45f, snapRot.findGroup(groupBId)!!.rotationDegrees, 0.2f)
        assertEquals(45f, snapRot.findShapeLayer(s1)!!.rotationDegrees, 0.2f)
        assertEquals(45f, snapRot.findTextLayer(t1)!!.rotationDegrees, 0.2f)

        // Duplicate nested GroupA -> preserves nested subgroup structure cleanly
        val (dupSnap, dupGroupAId) = LayerOperationsManager.duplicateById(snapRot, groupAId, 1000, 1000)
        assertNotNull(dupGroupAId)
        assertEquals(4, dupSnap.groups.size)
        assertEquals(1, dupSnap.getGroupDirectChildGroupIds(dupGroupAId!!).size)

        // Z-order move on nested GroupA moves all 3 descendant leaves cleanly
        vm.addShapeLayer(ShapeType.DIAMOND)
        val topStandalone = vm.uiState.value.selectedOverlayLayerId!!
        val zMoved = LayerOperationsManager.moveZOrder(vm.uiState.value.workingSnapshot, groupAId, LayerZOrderAction.BRING_TO_FRONT)
        val finalOrder = zMoved.effectiveOverlayOrder()
        assertEquals(topStandalone, finalOrder.first())

        // Ungroup GroupA restores s1 & GroupB preserving exact position, rotation, and colors
        vm.selectOverlayLayer(groupAId)
        val s1BeforeUngroup = vm.uiState.value.workingSnapshot.findShapeLayer(s1)!!
        assertTrue(vm.ungroupSelected())
        val s1AfterUngroup = vm.uiState.value.workingSnapshot.findShapeLayer(s1)!!
        assertEquals(s1BeforeUngroup.x, s1AfterUngroup.x, 0.0001f)
        assertEquals(s1BeforeUngroup.y, s1AfterUngroup.y, 0.0001f)
        assertEquals(s1BeforeUngroup.rotationDegrees, s1AfterUngroup.rotationDegrees, 0.1f)
        assertEquals(Color.RED, s1AfterUngroup.fillColor)
        assertNull(s1AfterUngroup.parentGroupId)
        assertNotNull(vm.uiState.value.workingSnapshot.findGroup(groupBId))

        // Contrast Merge (flattened bitmap) vs Group (logical container)
        runBlocking {
            val mergedSnap = LayerOperationsManager.mergeSelectedLayers(
                context = context,
                snapshot = vm.uiState.value.workingSnapshot,
                selectedIds = setOf(s1, groupBId),
                canvasWidth = 512,
                canvasHeight = 512
            )
            assertNotNull(mergedSnap)
            assertEquals(1, mergedSnap!!.mergedLayers.size)
            assertEquals(0, mergedSnap.groups.size)
            assertEquals(1, mergedSnap.shapeLayers.size)
            assertEquals(0, mergedSnap.textLayers.size)
        }
    }

    // TEST 06: Alignment & Distribution Panel Actions + Enabled/Disabled Button States
    @Test
    fun test06_alignmentDistributionAndButtonEnabledStates() {
        val (activity, vm) = launchEditor(1000, 1000)

        vm.selectTool(EditorToolType.ALIGN_DISTRIBUTE)
        drainMainLooper()
        val alignPanel = activity.findViewById<View>(R.id.panelAlignDistribute)
        val btnAlignLeft = alignPanel.findViewById<TextView>(R.id.btnAlignLeft)
        val btnDistH = alignPanel.findViewById<TextView>(R.id.btnDistributeH)
        val btnEqV = alignPanel.findViewById<TextView>(R.id.btnEqualSpaceV)
        assertFalse(btnAlignLeft.isEnabled)
        assertFalse(btnDistH.isEnabled)
        assertFalse(btnEqV.isEnabled)
        vm.closeActiveToolPanel(commit = true)

        vm.addShapeLayer(ShapeType.SQUARE)
        val a = vm.uiState.value.selectedOverlayLayerId!!
        vm.setTransformPositionXY(0.15f, 0.25f)
        vm.setTransformSizePx(100f, 100f)

        vm.addShapeLayer(ShapeType.SQUARE)
        val b = vm.uiState.value.selectedOverlayLayerId!!
        vm.setTransformPositionXY(0.45f, 0.50f)
        vm.setTransformSizePx(200f, 100f)

        vm.addShapeLayer(ShapeType.SQUARE)
        val c = vm.uiState.value.selectedOverlayLayerId!!
        vm.setTransformPositionXY(0.85f, 0.80f)
        vm.setTransformSizePx(100f, 100f)

        // 1 selection -> align enabled, distribute disabled
        vm.selectOverlayLayer(a)
        vm.selectTool(EditorToolType.ALIGN_DISTRIBUTE)
        drainMainLooper()
        assertTrue(btnAlignLeft.isEnabled)
        assertFalse(btnDistH.isEnabled)

        // 2 selections -> align enabled, distribute still disabled (< 3)
        vm.setMultiSelectedLayerIds(setOf(a, b))
        drainMainLooper()
        assertTrue(btnAlignLeft.isEnabled)
        assertFalse(btnDistH.isEnabled)

        // 3 selections -> BOTH align & distribute enabled!
        vm.setMultiSelectedLayerIds(setOf(a, b, c))
        drainMainLooper()
        assertTrue(btnAlignLeft.isEnabled)
        assertTrue(btnDistH.isEnabled)
        assertTrue(btnEqV.isEnabled)
        vm.closeActiveToolPanel(commit = true)

        // Equal Horizontal Spacing across unequal widths -> equal gap 0.20 -> b center = 0.50!
        vm.alignSelectedObject(ObjectAlignmentAction.EQUAL_SPACE_HORIZONTAL)
        val bAfterEq = vm.uiState.value.workingSnapshot.findShapeLayer(b)!!
        assertEquals(0.50f, bAfterEq.x, 0.005f)

        // Align Top -> all 3 tops align
        vm.alignSelectedObject(ObjectAlignmentAction.ALIGN_TOP)
        assertEquals(0.25f, vm.uiState.value.workingSnapshot.findShapeLayer(c)!!.y, 0.005f)

        // Center Canvas -> combined bounds centered at (0.50, 0.50)
        vm.alignSelectedObject(ObjectAlignmentAction.CENTER_CANVAS)
        val centerInfo = vm.uiState.value.selectedTransformInfo()!!
        assertEquals(0.50f, centerInfo.x, 0.005f)
        assertEquals(0.50f, centerInfo.y, 0.005f)

        // Distribute Vertically
        val distSnap = ObjectAlignmentManager.alignOrDistributeSelection(
            snapshot = vm.uiState.value.workingSnapshot.copy(
                shapeLayers = vm.uiState.value.workingSnapshot.shapeLayers.map {
                    when (it.id) {
                        a -> it.copy(y = 0.20f)
                        b -> it.copy(y = 0.30f)
                        else -> it.copy(y = 0.80f)
                    }
                }
            ),
            selectedIds = setOf(a, b, c),
            action = ObjectAlignmentAction.DISTRIBUTE_VERTICAL,
            canvasWidth = 1000,
            canvasHeight = 1000
        )
        assertEquals(0.50f, distSnap.findShapeLayer(b)!!.y, 0.005f)
    }

    // TEST 07: Contextual Toolbar Modes Across All Selection Types
    @Test
    fun test07_contextualToolbarModesSwitchCleanly() {
        val (activity, vm) = launchEditor(1000, 1000)

        assertEquals(ToolbarContextMode.GENERAL, vm.uiState.value.resolvedContextualToolbar().contextMode)

        vm.addTextLayer("Hi")
        val textId = vm.uiState.value.selectedOverlayLayerId!!
        assertEquals(ToolbarContextMode.TEXT, vm.uiState.value.resolvedContextualToolbar().contextMode)

        vm.addShapeLayer(ShapeType.SQUARE)
        val shapeId = vm.uiState.value.selectedOverlayLayerId!!
        assertEquals(ToolbarContextMode.SHAPE, vm.uiState.value.resolvedContextualToolbar().contextMode)

        vm.addSticker(StickerAsset("star", R.drawable.sticker_star, R.string.sticker_star))
        val stickerId = vm.uiState.value.selectedOverlayLayerId!!
        assertEquals(ToolbarContextMode.STICKER, vm.uiState.value.resolvedContextualToolbar().contextMode)

        val imgId = importBitmapOverlay(vm, 200, 200, Color.CYAN)
        vm.selectOverlayLayer(imgId)
        assertEquals(ToolbarContextMode.IMAGE, vm.uiState.value.resolvedContextualToolbar().contextMode)

        vm.setMultiSelectedLayerIds(setOf(textId, shapeId))
        assertEquals(ToolbarContextMode.MULTI_SELECT, vm.uiState.value.resolvedContextualToolbar().contextMode)

        vm.groupSelectedLayers("G1")
        assertEquals(ToolbarContextMode.GROUP, vm.uiState.value.resolvedContextualToolbar().contextMode)

        vm.selectOverlayLayer(stickerId)
        vm.selectTool(EditorToolType.TRANSFORM)
        drainMainLooper()
        assertEquals(View.VISIBLE, activity.findViewById<View>(R.id.panelTransform).visibility)
        vm.closeActiveToolPanel(commit = true)
    }

    // TEST 08: Undo/Redo Single-Step Atomicity for Every Transform, Guide, Group, Align & Batch Action
    @Test
    fun test08_undoRedoAtomicityForAllPhase04Operations() {
        val (_, vm) = launchEditor(1000, 1000)

        vm.addShapeLayer(ShapeType.SQUARE)
        val id1 = vm.uiState.value.selectedOverlayLayerId!!
        vm.setTransformPositionXY(0.20f, 0.20f)
        vm.addShapeLayer(ShapeType.CIRCLE)
        val id2 = vm.uiState.value.selectedOverlayLayerId!!
        vm.setTransformPositionXY(0.60f, 0.60f)

        // 1. Transform Panel Cancel reverts all mid-panel edits
        vm.selectOverlayLayer(id1)
        vm.selectTool(EditorToolType.TRANSFORM)
        vm.setTransformRotation(77f, isDelta = false)
        vm.setTransformScale(1.8f)
        vm.closeActiveToolPanel(commit = false)
        assertEquals(0f, vm.uiState.value.workingSnapshot.findShapeLayer(id1)!!.rotationDegrees, 0.1f)

        // 2. Transform Panel Apply produces exactly 1 undo step
        vm.selectTool(EditorToolType.TRANSFORM)
        vm.setTransformRotation(60f, isDelta = false)
        vm.setTransformFlip(true, false)
        vm.closeActiveToolPanel(commit = true)
        assertEquals(60f, vm.uiState.value.workingSnapshot.findShapeLayer(id1)!!.rotationDegrees, 0.1f)
        vm.undo()
        assertEquals(0f, vm.uiState.value.workingSnapshot.findShapeLayer(id1)!!.rotationDegrees, 0.1f)
        vm.redo()
        assertEquals(60f, vm.uiState.value.workingSnapshot.findShapeLayer(id1)!!.rotationDegrees, 0.1f)

        // 3. Guide Add / Move / Delete each commit 1 atomic undo step
        val gid = vm.addGuide(GuideOrientation.VERTICAL, 0.25f)
        assertEquals(1, vm.uiState.value.workingSnapshot.guides.size)
        vm.moveGuide(gid, 0.40f, commit = false)
        vm.moveGuide(gid, 0.65f, commit = true)
        assertEquals(0.65f, vm.uiState.value.workingSnapshot.guides.first().normPosition, 0.001f)
        vm.undo() // single undo reverts entire guide drag back to 0.25f!
        assertEquals(0.25f, vm.uiState.value.workingSnapshot.guides.first().normPosition, 0.001f)
        vm.deleteGuide(gid)
        assertTrue(vm.uiState.value.workingSnapshot.guides.isEmpty())
        vm.undo()
        assertEquals(1, vm.uiState.value.workingSnapshot.guides.size)

        // 4. Group -> Align -> Undo/Redo
        vm.setMultiSelectedLayerIds(setOf(id1, id2))
        vm.groupSelectedLayers("UndoGroup")
        val groupId = vm.uiState.value.selectedOverlayLayerId!!
        vm.undo()
        assertTrue(vm.uiState.value.workingSnapshot.groups.isEmpty())
        vm.redo()
        assertNotNull(vm.uiState.value.workingSnapshot.findGroup(groupId))

        vm.alignSelectedObject(ObjectAlignmentAction.CENTER_CANVAS)
        assertEquals(0.50f, vm.uiState.value.selectedTransformInfo()!!.x, 0.005f)
        vm.undo()
        assertNotEquals(0.50f, vm.uiState.value.workingSnapshot.findShapeLayer(id1)!!.x, 0.01f)
    }

    // TEST 09: Empty Transparent Canvas Compatibility (No Image Import Required, Alpha Preserved)
    @Test
    fun test09_emptyTransparentCanvasWithOverlaysAndGuides() {
        val (_, vm) = launchEditor(800, 600, transparent = true)
        assertTrue(vm.uiState.value.hasImage)
        assertTrue(vm.uiState.value.isBlankProject)
        assertTrue(vm.uiState.value.isTransparentCanvas)
        assertFalse(vm.uiState.value.workingSnapshot.background.hasExplicitFill())
        assertTrue(vm.uiState.value.workingSnapshot.buildOrderedLayers(800, 600).isEmpty())

        vm.toggleRulers()
        vm.addCenterGuides()
        vm.addShapeLayer(ShapeType.CIRCLE)
        vm.setTransformPositionXY(0.50f, 0.50f)
        vm.setTransformSizePx(150f, 150f)
        drainMainLooper()

        assertTrue(vm.uiState.value.isTransparentCanvas)
        assertEquals(1, vm.uiState.value.workingSnapshot.shapeLayers.size)
        assertEquals(2, vm.uiState.value.workingSnapshot.guides.size)
    }

    // TEST 10: Export Accuracy & Quality (Alpha Preserved, Transforms & Groups Applied, Guides/Rulers Excluded)
    @Test
    fun test10_exportExcludesGuidesRulersHandlesAndPreservesAlphaAndTransforms() {
        val (_, vm) = launchEditor(600, 600, transparent = true)

        vm.toggleRulers()
        vm.toggleGrid()
        vm.addCenterGuides()

        vm.addShapeLayer(ShapeType.SQUARE)
        vm.updateSelectedShape { it.copy(fillColor = Color.BLUE) }
        vm.setTransformPositionXY(0.50f, 0.50f)
        vm.setTransformSizePx(180f, 180f)
        vm.setTransformRotation(45f, isDelta = false)

        val baseTransparent = Bitmap.createBitmap(600, 600, Bitmap.Config.ARGB_8888)
        baseTransparent.eraseColor(Color.TRANSPARENT)

        val exportedFrame = ExportRenderer.renderFromSourceBitmap(
            context = context,
            sourceBitmap = baseTransparent,
            snapshot = vm.uiState.value.committedSnapshot,
            settings = ExportSettings(format = ExportFormat.PNG, scope = ExportScope.CANVAS, quality = 100),
            fullCanvasW = 600,
            fullCanvasH = 600,
            isPreviewOnly = false
        )
        val exported = exportedFrame.bitmap
        assertEquals(600, exported.width)
        assertEquals(600, exported.height)
        assertEquals(0, Color.alpha(exported.getPixel(5, 5)))
        assertEquals(0, Color.alpha(exported.getPixel(300, 5)))
        assertEquals(Color.BLUE, exported.getPixel(300, 300))
        exported.recycle()
        baseTransparent.recycle()
    }

    // TEST 11: Project Save / Close / Reopen Roundtrip (.pxproj) Preserves All Phase 04 Studio State
    @Test
    fun test11_projectSaveCloseReopenPreservesGroupsTransformsGuidesAndGridSettings() {
        val (_, vm) = launchEditor(1080, 1080, transparent = true)

        vm.toggleRulers() // toggles default true -> false to verify non-default roundtrip!
        vm.toggleGrid()
        vm.setGridSpacingPx(64f)
        vm.setSnapSensitivityPx(18f)
        vm.addGuide(GuideOrientation.VERTICAL, 0.33f)
        vm.addGuide(GuideOrientation.HORIZONTAL, 0.67f)

        vm.addShapeLayer(ShapeType.SQUARE)
        val id1 = vm.uiState.value.selectedOverlayLayerId!!
        vm.setTransformPositionXY(0.28f, 0.42f)
        vm.setTransformRotation(25f, isDelta = false)

        vm.addTextLayer("Saved Group Text")
        val id2 = vm.uiState.value.selectedOverlayLayerId!!
        vm.setMultiSelectedLayerIds(setOf(id1, id2))
        vm.groupSelectedLayers("SavedGroup")
        val grpId = vm.uiState.value.selectedOverlayLayerId!!
        drainMainLooper()

        val projDoc = vm.buildProjectDocument(context)!!
        val outFile = File(context.cacheDir, "phase04_roundtrip.pxproj")
        runBlocking {
            val saved = PixoraProjectRepository.saveProjectToFile(context, projDoc, outFile)
            assertTrue(saved.isSuccess)
            EditorSessionManager.clear()
            val loaded = PixoraProjectRepository.loadProjectWithReportFromFile(context, outFile)
            assertTrue(loaded.isSuccess)
            val snap = loaded.getOrThrow().document.snapshot

            assertTrue(snap.background.isTransparent())
            assertFalse(snap.rulerSettings.showRulers)
            assertTrue(snap.gridSettings.showGrid)
            assertEquals(64f, snap.gridSettings.gridSpacingPx, 0.1f)
            assertEquals(18f, snap.snapSettings.sensitivityPx, 0.1f)
            assertEquals(2, snap.guides.size)
            assertEquals(1, snap.groups.size)
            assertEquals("SavedGroup", snap.findGroup(grpId)?.name)
            val restoredShape = snap.findShapeLayer(id1)!!
            assertEquals(0.28f, restoredShape.x, 0.005f)
            assertEquals(0.42f, restoredShape.y, 0.005f)
            assertEquals(25f, restoredShape.rotationDegrees, 0.1f)
            assertEquals(grpId, restoredShape.parentGroupId)
        }
        outFile.delete()
    }

    // TEST 12: Stress & Performance (32 Overlays Multi-Drag, Rotate, Resize, Guides & Export)
    @Test
    fun test12_stress32OverlaysSmoothInteractionZoomPanAndRender() {
        val (activity, vm) = launchEditor(1000, 1000, transparent = true)

        repeat(32) { idx ->
            vm.addShapeLayer(if (idx % 2 == 0) ShapeType.SQUARE else ShapeType.CIRCLE)
            val col = idx % 8
            val row = idx / 8
            vm.setTransformPositionXY(0.10f + col * 0.11f, 0.15f + row * 0.20f)
            vm.setTransformSizePx(48f, 48f)
        }
        drainMainLooper()
        assertEquals(32, vm.uiState.value.workingSnapshot.shapeLayers.size)

        vm.selectAllOverlays()
        assertEquals(32, vm.uiState.value.validMultiSelectionIds().size)

        val overlayView = activity.findViewById<OverlayCanvasView>(R.id.overlayCanvas)
        overlayView.measure(
            View.MeasureSpec.makeMeasureSpec(1000, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(1000, View.MeasureSpec.EXACTLY)
        )
        overlayView.layout(0, 0, 1000, 1000)
        overlayView.onMultiMoved = { dx, dy -> vm.moveMultiSelectionByDelta(dx, dy) }
        overlayView.onLayerDragFinished = { vm.finishOverlayDrag() }
        overlayView.setState(
            bounds = RectF(-200f, -200f, 1800f, 1800f), // zoomed 2x!
            newSnapshot = vm.uiState.value.workingSnapshot,
            selectedId = vm.uiState.value.selectedOverlayLayerId,
            showSelection = true,
            documentWidth = 1000,
            documentHeight = 1000,
            multiSelectedIds = vm.uiState.value.validMultiSelectionIds(),
            multiSelectMode = true
        )

        val canvasBmp = Bitmap.createBitmap(1000, 1000, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(canvasBmp)
        overlayView.draw(canvas)

        val t0 = SystemClock.uptimeMillis()
        overlayView.onTouchEvent(touchEvent(MotionEvent.ACTION_DOWN, 500f, 500f, t0))
        repeat(15) { step ->
            overlayView.onTouchEvent(touchEvent(MotionEvent.ACTION_MOVE, 500f + step * 6f, 500f + step * 4f, t0))
            overlayView.draw(canvas)
        }
        overlayView.onTouchEvent(touchEvent(MotionEvent.ACTION_UP, 590f, 560f, t0))
        drainMainLooper()

        val info = vm.uiState.value.selectedTransformInfo()!!
        vm.rotateMultiSelectionAroundPivot(15f, info.x, info.y)
        vm.resizeMultiSelectionAroundPivot(1.1f, 1.1f, info.x, info.y)
        vm.finishOverlayDrag()

        val src = Bitmap.createBitmap(1000, 1000, Bitmap.Config.ARGB_8888)
        val renderedFrame = ExportRenderer.renderFromSourceBitmap(
            context = context,
            sourceBitmap = src,
            snapshot = vm.uiState.value.committedSnapshot,
            settings = ExportSettings(format = ExportFormat.PNG, scope = ExportScope.CANVAS, quality = 100),
            fullCanvasW = 1000,
            fullCanvasH = 1000,
            isPreviewOnly = false
        )
        assertEquals(1000, renderedFrame.bitmap.width)
        assertEquals(1000, renderedFrame.bitmap.height)
        renderedFrame.bitmap.recycle()
        src.recycle()
    }
}
