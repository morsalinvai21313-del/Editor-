package com.pixora.studio

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.RectF
import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.widget.EditText
import android.widget.TextView
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ApplicationProvider
import com.pixora.studio.managers.EditorSessionManager
import com.pixora.studio.editors.effects.EffectRenderer
import com.pixora.studio.exporting.ExportRenderer
import com.pixora.studio.editors.canvas.MultiObjectTransformEngine
import com.pixora.studio.editors.canvas.ObjectAlignmentAction
import com.pixora.studio.editors.canvas.ObjectAlignmentManager
import com.pixora.studio.editors.canvas.ObjectTransformManager
import com.pixora.studio.storage.PixoraProjectRepository
import com.pixora.studio.editors.canvas.SmartSnappingEngine
import com.pixora.studio.models.BackgroundMode
import com.pixora.studio.models.BackgroundState
import com.pixora.studio.models.CanvasGuide
import com.pixora.studio.models.ContextualToolActionId
import com.pixora.studio.models.ContextualToolbarResolver
import com.pixora.studio.models.EditorSnapshot
import com.pixora.studio.models.EditorToolType
import com.pixora.studio.models.ExportFormat
import com.pixora.studio.models.ExportScope
import com.pixora.studio.models.ExportSettings
import com.pixora.studio.models.GridSettings
import com.pixora.studio.models.GuideOrientation
import com.pixora.studio.models.LayerLockMode
import com.pixora.studio.models.PixoraProjectConfig
import com.pixora.studio.models.RulerGuideSettings
import com.pixora.studio.models.ShapeType
import com.pixora.studio.models.SmartGuideKind
import com.pixora.studio.models.SnapSettings
import com.pixora.studio.models.ToolbarContextMode
import com.pixora.studio.activities.EditorActivity
import com.pixora.studio.editors.EditorViewModel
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
import java.time.Duration
import kotlin.math.abs

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class Phase03CanvasStudioTest {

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

    private fun launchBlankEditor(w: Int = 1080, h: Int = 1080): Pair<EditorActivity, EditorViewModel> {
        val config = PixoraProjectConfig(
            projectName = "Phase03 Studio Test",
            canvasWidth = w,
            canvasHeight = h,
            backgroundColor = Color.WHITE,
            isTransparentBackground = false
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
        assertTrue("Blank project should initialize", vm.uiState.value.hasImage)
        return activity to vm
    }

    // TEST 01: Smart Alignment & Snapping (Canvas Center, Object-to-Object Edge/Center, Equal Spacing, Grid Snap & Toggles)
    @Test
    fun test01_smartSnappingDetectsCenterObjectEdgesEqualSpacingAndToggles() {
        val (_, vm) = launchBlankEditor(1000, 1000)

        // Add 3 equal shapes cleanly spaced
        vm.addShapeLayer(ShapeType.SQUARE)
        val s1 = vm.uiState.value.selectedOverlayLayerId!!
        vm.addShapeLayer(ShapeType.SQUARE)
        val s2 = vm.uiState.value.selectedOverlayLayerId!!
        vm.addShapeLayer(ShapeType.SQUARE)
        val s3 = vm.uiState.value.selectedOverlayLayerId!!

        // Set sizes to 100x100 px (0.10 of 1000px)
        vm.selectOverlayLayer(s1)
        vm.setTransformSizePx(100f, 100f)
        vm.setTransformPositionXY(0.20f, 0.50f)

        vm.selectOverlayLayer(s2)
        vm.setTransformSizePx(100f, 100f)
        vm.setTransformPositionXY(0.45f, 0.50f)

        vm.selectOverlayLayer(s3)
        vm.setTransformSizePx(100f, 100f)
        // Expected equal spacing center for s3 is 0.70f (gap between 0.20..0.45 is 0.25 center-to-center; edge gap = 0.15)
        vm.setTransformPositionXY(0.694f, 0.494f)

        val snapNow = vm.uiState.value.workingSnapshot
        val s3Bounds = SmartSnappingEngine.computeObjectBoundsNorm(snapNow, s3, 1000, 1000)!!

        // 1A. Snap enabled -> snaps Y to 0.50 (canvas center & neighbor center) and X to 0.70 (equal spacing!)
        val snapped = SmartSnappingEngine.snapBounds(
            snapshot = snapNow,
            movingHalfW = s3Bounds.halfW,
            movingHalfH = s3Bounds.halfH,
            rawCenterX = 0.694f,
            rawCenterY = 0.494f,
            excludedLeafIds = setOf(s3),
            canvasWidth = 1000,
            canvasHeight = 1000
        )
        assertEquals(0.70f, snapped.x, 0.005f)
        assertEquals(0.50f, snapped.y, 0.005f)
        assertTrue(snapped.guideLines.isNotEmpty())
        assertTrue(snapped.distanceBadges.any { it.isEqualSpacing })

        // 1B. Canvas center snap when near center (0.503, 0.504)
        val centerSnap = SmartSnappingEngine.snapBounds(
            snapshot = snapNow,
            movingHalfW = 0.05f,
            movingHalfH = 0.05f,
            rawCenterX = 0.503f,
            rawCenterY = 0.504f,
            excludedLeafIds = setOf(s1, s2, s3),
            canvasWidth = 1000,
            canvasHeight = 1000
        )
        assertEquals(0.50f, centerSnap.x, 0.001f)
        assertEquals(0.50f, centerSnap.y, 0.001f)
        assertTrue(centerSnap.guideLines.any { it.kind == SmartGuideKind.CANVAS_CENTER })

        // 1C. Independent Snap OFF disables snapping & returns zero guides
        vm.toggleSnappingEnabled()
        val disabledSnap = SmartSnappingEngine.snapBounds(
            snapshot = vm.uiState.value.workingSnapshot,
            movingHalfW = 0.05f,
            movingHalfH = 0.05f,
            rawCenterX = 0.503f,
            rawCenterY = 0.504f,
            excludedLeafIds = emptySet(),
            canvasWidth = 1000,
            canvasHeight = 1000
        )
        assertEquals(0.503f, disabledSnap.x, 0.0001f)
        assertEquals(0.504f, disabledSnap.y, 0.0001f)
        assertTrue(disabledSnap.guideLines.isEmpty())

        // 1D. Re-enable master snap, turn OFF object snap, turn ON grid snap (100px spacing)
        vm.toggleSnappingEnabled()
        vm.toggleSnapToObjects()
        vm.setGridSpacingPx(100f)
        vm.toggleSnapToGrid()

        val gridSnapped = SmartSnappingEngine.snapBounds(
            snapshot = vm.uiState.value.workingSnapshot,
            movingHalfW = 0.05f,
            movingHalfH = 0.05f,
            rawCenterX = 0.346f, // left edge = 0.296 -> snaps to 0.300 grid line -> center 0.350
            rawCenterY = 0.246f, // top edge = 0.196 -> snaps to 0.200 grid line -> center 0.250
            excludedLeafIds = setOf(s3),
            canvasWidth = 1000,
            canvasHeight = 1000
        )
        assertEquals(0.35f, gridSnapped.x, 0.005f)
        assertEquals(0.25f, gridSnapped.y, 0.005f)
    }

    // TEST 02: Rulers & Guides (Create/Move/Lock/Delete via Touch, Center Guides, Export Exclusion, .pxproj Roundtrip)
    @Test
    fun test02_rulersGuidesDragCreateLockDeleteExportExclusionAndProjectPersistence() {
        val (activity, vm) = launchBlankEditor(1000, 1000)

        // Add center guides & verify
        vm.addCenterGuides()
        assertEquals(2, vm.uiState.value.workingSnapshot.guides.size)
        assertTrue(vm.uiState.value.workingSnapshot.guides.any { it.orientation == GuideOrientation.VERTICAL && abs(it.normPosition - 0.5f) < 0.002f })
        assertTrue(vm.uiState.value.workingSnapshot.guides.any { it.orientation == GuideOrientation.HORIZONTAL && abs(it.normPosition - 0.5f) < 0.002f })

        // Test RulerGuidesOverlayView touch drag from top ruler -> creates Horizontal guide
        val rulerView = activity.findViewById<RulerGuidesOverlayView>(R.id.rulerGuidesOverlay)
        rulerView.measure(
            View.MeasureSpec.makeMeasureSpec(800, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(800, View.MeasureSpec.EXACTLY)
        )
        rulerView.layout(0, 0, 800, 800)
        rulerView.setState(
            bounds = RectF(100f, 100f, 700f, 700f),
            documentWidth = 1000,
            documentHeight = 1000,
            guides = vm.uiState.value.workingSnapshot.guides,
            rulerSettings = RulerGuideSettings(showRulers = true, showGuides = true),
            gridSettings = GridSettings(showGrid = true, gridSpacingPx = 50f),
            interactive = true
        )

        val now = SystemClock.uptimeMillis()
        rulerView.dispatchTouchEvent(MotionEvent.obtain(now, now, MotionEvent.ACTION_DOWN, 300f, 10f, 0))
        rulerView.dispatchTouchEvent(MotionEvent.obtain(now, now + 10, MotionEvent.ACTION_MOVE, 300f, 250f, 0))
        rulerView.dispatchTouchEvent(MotionEvent.obtain(now, now + 20, MotionEvent.ACTION_UP, 300f, 250f, 0))
        drainMainLooper()

        assertEquals(3, vm.uiState.value.workingSnapshot.guides.size)
        val createdGuide = vm.uiState.value.workingSnapshot.guides.last()
        assertEquals(GuideOrientation.HORIZONTAL, createdGuide.orientation)
        assertEquals(0.25f, createdGuide.normPosition, 0.01f)

        // Lock that guide -> moveGuide should NOT mutate it
        vm.toggleGuideLock(createdGuide.id)
        vm.moveGuide(createdGuide.id, 0.80f, commit = true)
        assertEquals(0.25f, vm.uiState.value.workingSnapshot.guides.last().normPosition, 0.01f)

        // Unlock & move -> moves cleanly
        vm.toggleGuideLock(createdGuide.id)
        vm.moveGuide(createdGuide.id, 0.75f, commit = true)
        assertEquals(0.75f, vm.uiState.value.workingSnapshot.guides.last().normPosition, 0.01f)

        // EXPORT EXCLUSION CHECK:
        // Enable grid, rulers, and guides; export white 1000x1000 canvas -> exported pixels at guide lines (500, 500) must remain pure white!
        val srcBmp = Bitmap.createBitmap(400, 400, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.WHITE) }
        val snapWithGuides = vm.uiState.value.workingSnapshot.copy(
            background = BackgroundState(mode = BackgroundMode.SOLID, solidColor = Color.WHITE),
            gridSettings = GridSettings(showGrid = true, gridSpacingPx = 50f, snapToGrid = true),
            rulerSettings = RulerGuideSettings(showRulers = true, showGuides = true)
        )
        val exported = ExportRenderer.renderFromSourceBitmap(
            context = context,
            sourceBitmap = srcBmp,
            snapshot = snapWithGuides,
            settings = ExportSettings(format = ExportFormat.PNG, scope = ExportScope.CANVAS),
            fullCanvasW = 400,
            fullCanvasH = 400,
            isPreviewOnly = false
        )
        srcBmp.recycle()
        assertEquals(Color.WHITE, exported.bitmap.getPixel(200, 200))
        assertEquals(Color.WHITE, exported.bitmap.getPixel(200, 300))
        assertEquals(Color.WHITE, exported.bitmap.getPixel(50, 50))
        exported.bitmap.recycle()

        // .PXPROJ ROUNDTRIP & CANVAS GUIDES UI PANEL CHECK:
        vm.selectTool(EditorToolType.CANVAS_GUIDES)
        drainMainLooper()
        activity.findViewById<View>(R.id.btnToggleGrid).performClick()
        vm.setGridSpacingPx(48f)
        vm.setSnapSensitivityPx(28f)
        drainMainLooper()
        assertEquals("3 guides", activity.findViewById<TextView>(R.id.tvGuidesCountBadge).text.toString())
        vm.closeActiveToolPanel(commit = true)
        val doc = vm.buildProjectDocument(context)!!
        val outFile = File(context.cacheDir, "phase03_roundtrip.pxproj")
        runBlocking {
            val saved = PixoraProjectRepository.saveProjectToFile(context, doc, outFile)
            assertTrue(saved.isSuccess)
            val loaded = PixoraProjectRepository.loadProjectWithReportFromFile(context, outFile)
            assertTrue(loaded.isSuccess)
            val restoredSnap = loaded.getOrThrow().document.snapshot
            assertEquals(3, restoredSnap.guides.size)
            assertEquals(48f, restoredSnap.gridSettings.gridSpacingPx, 0.1f)
            assertTrue(restoredSnap.gridSettings.showGrid)
            assertEquals(28f, restoredSnap.snapSettings.sensitivityPx, 0.1f)
        }
        outFile.delete()
    }

    // TEST 03 & TEST 04: Advanced Transform Controls Across Text, Shape, Sticker & Transform UI Panel
    @Test
    fun test03_04_advancedTransformControlsAndNumericPanel() {
        val (activity, vm) = launchBlankEditor(1000, 1000)

        vm.addTextLayer("Studio Text")
        val textId = vm.uiState.value.selectedOverlayLayerId!!
        vm.addShapeLayer(ShapeType.DIAMOND)
        val shapeId = vm.uiState.value.selectedOverlayLayerId!!

        // Flip Horizontal & Vertical on Shape and Text
        vm.selectOverlayLayer(shapeId)
        vm.setTransformFlip(horizontal = true, vertical = false)
        assertTrue(vm.uiState.value.workingSnapshot.findShapeLayer(shapeId)!!.flipHorizontal)

        vm.selectOverlayLayer(textId)
        vm.setTransformFlip(horizontal = false, vertical = true)
        assertTrue(vm.uiState.value.workingSnapshot.findTextLayer(textId)!!.flipVertical)

        // Exact X/Y Position, W/H Size, Rotation, Reset via ViewModel + Transform UI Panel
        vm.selectOverlayLayer(shapeId)
        vm.selectTool(EditorToolType.TRANSFORM)
        drainMainLooper()

        vm.setTransformPositionXY(0.30f, 0.60f)
        // Shape defaults to aspectLocked = true, so setting width=240 scales uniformly to 240x240
        vm.setTransformSizePx(240f, 160f)
        drainMainLooper()

        val etX = activity.findViewById<EditText>(R.id.etTransformX)
        val etY = activity.findViewById<EditText>(R.id.etTransformY)
        val etW = activity.findViewById<EditText>(R.id.etTransformW)
        val etH = activity.findViewById<EditText>(R.id.etTransformH)
        assertEquals("300", etX.text.toString())
        assertEquals("600", etY.text.toString())
        assertEquals("240", etW.text.toString())
        assertEquals("240", etH.text.toString())

        // Unlock aspect ratio -> independent W/H sizing works cleanly (240x160)
        vm.setTransformAspectLocked(false)
        vm.setTransformSizePx(240f, 160f)
        vm.setTransformRotation(35f, isDelta = false)
        drainMainLooper()
        assertEquals("240", etW.text.toString())
        assertEquals("160", etH.text.toString())

        // Fine 1px vs 10px Nudge Toggle button
        val btnNudgeRight = activity.findViewById<TextView>(R.id.btnNudgeRight)
        val btnStepToggle = activity.findViewById<TextView>(R.id.btnNudgeStepToggle)
        btnNudgeRight.performClick()
        drainMainLooper()
        assertEquals("301", etX.text.toString())

        btnStepToggle.performClick() // switches to 10 px
        btnNudgeRight.performClick()
        drainMainLooper()
        assertEquals("311", etX.text.toString())

        // Reset Transform resets rotation & flip
        activity.findViewById<View>(R.id.btnTransformResetAll).performClick()
        drainMainLooper()
        val resetShape = vm.uiState.value.workingSnapshot.findShapeLayer(shapeId)!!
        assertEquals(0f, resetShape.rotationDegrees, 0.1f)
        assertFalse(resetShape.flipHorizontal)
        assertFalse(resetShape.flipVertical)

        vm.closeActiveToolPanel(commit = true)
    }

    // TEST 05 & TEST 06: Multi-Select System + Marquee Selection + Combined Move/Resize/Rotate/Duplicate/Delete
    @Test
    fun test05_06_multiSelectCombinedTransformsDuplicateDeleteAndMarquee() {
        val (activity, vm) = launchBlankEditor(1000, 1000)

        vm.addShapeLayer(ShapeType.SQUARE)
        val id1 = vm.uiState.value.selectedOverlayLayerId!!
        vm.setTransformPositionXY(0.30f, 0.30f)

        vm.addShapeLayer(ShapeType.CIRCLE)
        val id2 = vm.uiState.value.selectedOverlayLayerId!!
        vm.setTransformPositionXY(0.60f, 0.60f)

        // Toggle multi-select and select both
        vm.toggleMultiSelectMode()
        assertTrue(vm.uiState.value.isMultiSelectMode)
        vm.setMultiSelectedLayerIds(setOf(id1, id2))
        drainMainLooper()

        assertEquals(ToolbarContextMode.MULTI_SELECT, vm.uiState.value.resolvedContextualToolbar().contextMode)

        // Move together by (+0.10, +0.05) -> relative separation (0.30, 0.30) preserved!
        vm.moveMultiSelectionByDelta(0.10f, 0.05f)
        val s1AfterMove = vm.uiState.value.workingSnapshot.findShapeLayer(id1)!!
        val s2AfterMove = vm.uiState.value.workingSnapshot.findShapeLayer(id2)!!
        assertEquals(0.40f, s1AfterMove.x, 0.005f)
        assertEquals(0.35f, s1AfterMove.y, 0.005f)
        assertEquals(0.70f, s2AfterMove.x, 0.005f)
        assertEquals(0.65f, s2AfterMove.y, 0.005f)

        // Rotate together around center -> both rotate and orbit pivot cleanly
        val infoBeforeRot = vm.uiState.value.selectedTransformInfo()!!
        vm.rotateMultiSelectionAroundPivot(90f, infoBeforeRot.x, infoBeforeRot.y)
        val s1Rot = vm.uiState.value.workingSnapshot.findShapeLayer(id1)!!
        assertEquals(90f, ((s1Rot.rotationDegrees % 360f) + 360f) % 360f, 0.5f)

        // Resize together around center -> both shapes grow
        val wBefore = s1Rot.widthRatio
        vm.resizeMultiSelectionAroundPivot(1.5f, 1.5f, infoBeforeRot.x, infoBeforeRot.y)
        val s1Resized = vm.uiState.value.workingSnapshot.findShapeLayer(id1)!!
        assertTrue(s1Resized.widthRatio > wBefore * 1.3f)

        // Finish gesture so history is recorded
        vm.finishOverlayDrag()
        assertTrue(vm.uiState.value.canUndo)

        // Duplicate multi-selection -> increases overlay count by 2
        val countBeforeDup = vm.uiState.value.workingSnapshot.shapeLayers.size
        vm.copySelectedObject()
        assertEquals(countBeforeDup + 2, vm.uiState.value.workingSnapshot.shapeLayers.size)

        // Delete multi-selection (the duplicated pair) -> restores count
        vm.deleteSelectedObject()
        assertEquals(countBeforeDup, vm.uiState.value.workingSnapshot.shapeLayers.size)

        // Select All & Clear Selection
        vm.selectAllOverlays()
        assertEquals(2, vm.uiState.value.validMultiSelectionIds().size)
        vm.clearSelection()
        assertTrue(vm.uiState.value.validMultiSelectionIds().isEmpty())
        assertNull(vm.uiState.value.selectedOverlayLayerId)
        assertFalse(vm.uiState.value.isMultiSelectMode)

        // Verify OverlayCanvasView marquee drag selects overlays inside dragged rectangle
        val overlayView = activity.findViewById<OverlayCanvasView>(R.id.overlayCanvas)
        overlayView.measure(
            View.MeasureSpec.makeMeasureSpec(1000, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(1000, View.MeasureSpec.EXACTLY)
        )
        overlayView.layout(0, 0, 1000, 1000)
        overlayView.setState(
            bounds = RectF(0f, 0f, 1000f, 1000f),
            newSnapshot = vm.uiState.value.workingSnapshot,
            selectedId = null,
            showSelection = true,
            isEyedropper = false,
            bitmapForSampling = null,
            documentWidth = 1000,
            documentHeight = 1000,
            multiSelectedIds = emptySet(),
            multiSelectMode = true
        )
        overlayView.draw(Canvas(Bitmap.createBitmap(1000, 1000, Bitmap.Config.ARGB_8888)))
        vm.toggleMultiSelectMode()
        drainMainLooper()

        val down = SystemClock.uptimeMillis()
        overlayView.dispatchTouchEvent(MotionEvent.obtain(down, down, MotionEvent.ACTION_DOWN, 10f, 10f, 0))
        overlayView.dispatchTouchEvent(MotionEvent.obtain(down, down + 15, MotionEvent.ACTION_MOVE, 990f, 990f, 0))
        overlayView.dispatchTouchEvent(MotionEvent.obtain(down, down + 30, MotionEvent.ACTION_UP, 990f, 990f, 0))
        drainMainLooper()

        assertEquals(2, vm.uiState.value.validMultiSelectionIds().size)
    }

    // TEST 07: Group & Nested Group & Ungroup Preserving Offsets + Single Undo/Redo Step
    @Test
    fun test07_groupNestedGroupUngroupAndSingleUndoRedo() {
        val (_, vm) = launchBlankEditor(1000, 1000)

        vm.addShapeLayer(ShapeType.SQUARE)
        val a = vm.uiState.value.selectedOverlayLayerId!!
        vm.setTransformPositionXY(0.25f, 0.50f)

        vm.addShapeLayer(ShapeType.CIRCLE)
        val b = vm.uiState.value.selectedOverlayLayerId!!
        vm.setTransformPositionXY(0.45f, 0.50f)

        vm.addTextLayer("Outside")
        val c = vm.uiState.value.selectedOverlayLayerId!!
        vm.setTransformPositionXY(0.75f, 0.50f)

        // Group A + B -> Group 1
        vm.setMultiSelectedLayerIds(setOf(a, b))
        vm.groupSelectedLayers("Inner Group")
        val g1 = vm.uiState.value.selectedOverlayLayerId!!
        assertNotNull(vm.uiState.value.workingSnapshot.findGroup(g1))
        assertEquals(ToolbarContextMode.GROUP, vm.uiState.value.resolvedContextualToolbar().contextMode)
        assertEquals(g1, vm.uiState.value.workingSnapshot.getOverlayParentGroupId(a))
        assertEquals(g1, vm.uiState.value.workingSnapshot.getOverlayParentGroupId(b))

        // Nest Group 1 + C -> Outer Group 2
        vm.setMultiSelectedLayerIds(setOf(g1, c))
        vm.groupSelectedLayers("Outer Group")
        val g2 = vm.uiState.value.selectedOverlayLayerId!!
        val g1Inside = vm.uiState.value.workingSnapshot.findGroup(g1)!!
        assertEquals(g2, g1Inside.parentGroupId)

        // Move Outer Group 2 -> moves A, B, and C equally
        val axBefore = vm.uiState.value.workingSnapshot.findShapeLayer(a)!!.x
        val cxBefore = vm.uiState.value.workingSnapshot.findTextLayer(c)!!.x
        vm.moveOverlayLayer(g2, 0.60f, 0.60f)
        vm.finishOverlayDrag()
        val axAfter = vm.uiState.value.workingSnapshot.findShapeLayer(a)!!.x
        val cxAfter = vm.uiState.value.workingSnapshot.findTextLayer(c)!!.x
        assertEquals(axAfter - axBefore, cxAfter - cxBefore, 0.002f)

        // Undo Outer Group move in a single step
        vm.undo()
        assertEquals(axBefore, vm.uiState.value.workingSnapshot.findShapeLayer(a)!!.x, 0.002f)

        // Ungroup Outer Group 2 -> restores Group 1 (still intact!) and Text C
        vm.selectOverlayLayer(g2)
        assertTrue(vm.ungroupSelected())
        assertNull(vm.uiState.value.workingSnapshot.findGroup(g2))
        assertNotNull(vm.uiState.value.workingSnapshot.findGroup(g1))
        assertNull(vm.uiState.value.workingSnapshot.findGroup(g1)!!.parentGroupId)
        assertNull(vm.uiState.value.workingSnapshot.getOverlayParentGroupId(c))
        assertEquals(g1, vm.uiState.value.workingSnapshot.getOverlayParentGroupId(a))

        // Ungroup Inner Group 1 -> restores A & B separately
        vm.selectOverlayLayer(g1)
        assertTrue(vm.ungroupSelected())
        assertNull(vm.uiState.value.workingSnapshot.findGroup(g1))
        assertNull(vm.uiState.value.workingSnapshot.getOverlayParentGroupId(a))
        assertNull(vm.uiState.value.workingSnapshot.getOverlayParentGroupId(b))
    }

    // TEST 08 & TEST 09: Alignment, Distribution, Equal Spacing & Panel Enable/Disable State + Toolbars
    @Test
    fun test08_09_alignDistributeEqualSpaceButtonStatesAndToolbars() {
        val (activity, vm) = launchBlankEditor(1000, 1000)

        vm.addShapeLayer(ShapeType.SQUARE)
        val s1 = vm.uiState.value.selectedOverlayLayerId!!
        vm.setTransformSizePx(80f, 80f)
        vm.setTransformPositionXY(0.15f, 0.20f)

        vm.addShapeLayer(ShapeType.SQUARE)
        val s2 = vm.uiState.value.selectedOverlayLayerId!!
        vm.setTransformSizePx(140f, 80f)
        vm.setTransformPositionXY(0.32f, 0.50f)

        // With 2 items selected, opening Align & Distribute must DISABLE Distribute / Equal Space buttons
        vm.setMultiSelectedLayerIds(setOf(s1, s2))
        vm.selectTool(EditorToolType.ALIGN_DISTRIBUTE)
        drainMainLooper()

        val alignPanel = activity.findViewById<View>(R.id.panelAlignDistribute)
        val distHBtn = alignPanel.findViewById<View>(R.id.btnDistributeH)
        val eqSpaceHBtn = alignPanel.findViewById<View>(R.id.btnEqualSpaceH)
        assertFalse("Distribute H must be disabled when < 3 selected", distHBtn.isEnabled)
        assertFalse("Equal Space H must be disabled when < 3 selected", eqSpaceHBtn.isEnabled)
        vm.closeActiveToolPanel(commit = true)

        // Add 3rd shape -> Distribute / Equal Space must ENABLE
        vm.addShapeLayer(ShapeType.SQUARE)
        val s3 = vm.uiState.value.selectedOverlayLayerId!!
        vm.setTransformSizePx(100f, 80f)
        vm.setTransformPositionXY(0.85f, 0.70f)

        vm.setMultiSelectedLayerIds(setOf(s1, s2, s3))
        vm.selectTool(EditorToolType.ALIGN_DISTRIBUTE)
        drainMainLooper()
        assertTrue("Distribute H must be enabled when >= 3 selected", distHBtn.isEnabled)
        assertTrue("Equal Space H must be enabled when >= 3 selected", eqSpaceHBtn.isEnabled)

        // Align Top -> all 3 align top edge together while keeping width/height intact
        alignPanel.findViewById<View>(R.id.btnAlignTop).performClick()
        drainMainLooper()
        val snapTop = vm.uiState.value.workingSnapshot
        assertEquals(
            SmartSnappingEngine.computeObjectBoundsNorm(snapTop, s1, 1000, 1000)!!.top,
            SmartSnappingEngine.computeObjectBoundsNorm(snapTop, s3, 1000, 1000)!!.top,
            0.003f
        )

        // Distribute Horizontally -> centers equally spaced between s1 and s3, preserving widths!
        distHBtn.performClick()
        drainMainLooper()
        val snapDist = vm.uiState.value.workingSnapshot
        val c1 = snapDist.findShapeLayer(s1)!!.x
        val c2 = snapDist.findShapeLayer(s2)!!.x
        val c3 = snapDist.findShapeLayer(s3)!!.x
        assertEquals((c1 + c3) * 0.5f, c2, 0.004f)
        assertEquals(0.08f, snapDist.findShapeLayer(s1)!!.widthRatio, 0.001f)
        assertEquals(0.14f, snapDist.findShapeLayer(s2)!!.widthRatio, 0.001f)
        assertEquals(0.10f, snapDist.findShapeLayer(s3)!!.widthRatio, 0.001f)

        // Equal Space Horizontally -> gaps (s2.left - s1.right) == (s3.left - s2.right)
        eqSpaceHBtn.performClick()
        drainMainLooper()
        val snapGap = vm.uiState.value.workingSnapshot
        val b1 = SmartSnappingEngine.computeObjectBoundsNorm(snapGap, s1, 1000, 1000)!!
        val b2 = SmartSnappingEngine.computeObjectBoundsNorm(snapGap, s2, 1000, 1000)!!
        val b3 = SmartSnappingEngine.computeObjectBoundsNorm(snapGap, s3, 1000, 1000)!!
        val gap12 = b2.left - b1.right
        val gap23 = b3.left - b2.right
        assertEquals(gap12, gap23, 0.004f)
        assertNotEquals(0f, gap12)

        vm.closeActiveToolPanel(commit = true)

        // Verify Canvas Quick Studio Strip & More Tools buttons wire directly to live ViewModel
        val snapBeforeQuick = vm.uiState.value.workingSnapshot.snappingEnabled
        activity.findViewById<View>(R.id.btnQuickSnap).performClick()
        drainMainLooper()
        assertNotEquals(snapBeforeQuick, vm.uiState.value.workingSnapshot.snappingEnabled)

        activity.findViewById<View>(R.id.btnMoreAlignDistribute).performClick()
        drainMainLooper()
        assertEquals(EditorToolType.ALIGN_DISTRIBUTE, vm.uiState.value.activeTool)
        vm.closeActiveToolPanel(commit = true)

        // Verify ContextualToolbarResolver modes stay intact & accurate
        vm.deselectOverlayLayer()
        assertEquals(ToolbarContextMode.GENERAL, vm.uiState.value.resolvedContextualToolbar().contextMode)
        vm.selectOverlayLayer(s1)
        assertEquals(ToolbarContextMode.SHAPE, vm.uiState.value.resolvedContextualToolbar().contextMode)

        // Verify MULTI_SELECT contextual items
        vm.setMultiSelectedLayerIds(setOf(s1, s2))
        val multiResolved = vm.uiState.value.resolvedContextualToolbar()
        assertEquals(ToolbarContextMode.MULTI_SELECT, multiResolved.contextMode)
        assertTrue(multiResolved.items.any { it.id == ContextualToolActionId.MULTI_GROUP })
        assertTrue(multiResolved.items.any { it.id == ContextualToolActionId.MULTI_ALIGN })
        assertTrue(multiResolved.items.any { it.id == ContextualToolActionId.MULTI_DISTRIBUTE })
        assertTrue(multiResolved.items.any { it.id == ContextualToolActionId.MULTI_TRANSFORM })
    }
}
