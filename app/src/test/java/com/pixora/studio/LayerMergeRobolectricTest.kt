package com.pixora.studio

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import androidx.test.core.app.ApplicationProvider
import com.pixora.studio.managers.EditorHistoryManager
import com.pixora.studio.exporting.ExportRenderer
import com.pixora.studio.rendering.ImageRenderPipeline
import com.pixora.studio.editors.layers.LayerOperationsManager
import com.pixora.studio.editors.canvas.ObjectTransformManager
import com.pixora.studio.models.AdjustmentState
import com.pixora.studio.models.BackgroundMode
import com.pixora.studio.models.BackgroundState
import com.pixora.studio.models.EditorLayerItem
import com.pixora.studio.models.EditorSnapshot
import com.pixora.studio.models.ExportAspectPolicy
import com.pixora.studio.models.ExportFormat
import com.pixora.studio.models.ExportSettings
import com.pixora.studio.models.FilterPreset
import com.pixora.studio.models.FilterState
import com.pixora.studio.models.LayerLockMode
import com.pixora.studio.models.ShapeOverlayLayer
import com.pixora.studio.models.ShapeType
import com.pixora.studio.models.StickerOverlayLayer
import com.pixora.studio.models.TextOverlayLayer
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
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LayerMergeRobolectricTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
    }

    private fun sixLayerSnapshot(): EditorSnapshot {
        val l1 = ShapeOverlayLayer(
            id = "L1", customName = "Layer 01", type = ShapeType.CIRCLE,
            x = 0.25f, y = 0.25f, widthRatio = 0.25f, heightRatio = 0.25f, fillColor = Color.RED
        )
        val l2 = TextOverlayLayer(
            id = "L2", customName = "Layer 02", text = "Keep Two",
            x = 0.50f, y = 0.25f, colorInt = Color.BLUE
        )
        val l3 = ShapeOverlayLayer(
            id = "L3", customName = "Layer 03", type = ShapeType.STAR,
            x = 0.75f, y = 0.30f, widthRatio = 0.22f, heightRatio = 0.22f, fillColor = Color.GREEN
        )
        val l4 = StickerOverlayLayer(
            id = "L4", customName = "Layer 04",
            drawableRes = R.drawable.sticker_crown, labelRes = R.string.sticker_crown,
            x = 0.30f, y = 0.70f, widthRatio = 0.20f, heightRatio = 0.20f, scale = 0.20f
        )
        val l5 = TextOverlayLayer(
            id = "L5", customName = "Layer 05", text = "Keep Five",
            x = 0.50f, y = 0.75f, colorInt = Color.YELLOW
        )
        val l6 = ShapeOverlayLayer(
            id = "L6", customName = "Layer 06", type = ShapeType.HEXAGON,
            x = 0.75f, y = 0.75f, widthRatio = 0.22f, heightRatio = 0.22f, fillColor = Color.CYAN
        )
        return EditorSnapshot(
            shapeLayers = listOf(l1, l3, l6),
            textLayers = listOf(l2, l5),
            stickerLayers = listOf(l4),
            overlayOrder = listOf("L1", "L2", "L3", "L4", "L5", "L6")
        )
    }

    @Test
    fun mergeTwoLayers_replacesOriginalTwoWithSingleMergedLayer() {
        val snap = sixLayerSnapshot()
        val merged = LayerOperationsManager.mergeSelectedLayers(
            context = context,
            snapshot = snap,
            selectedIds = setOf("L1", "L3"),
            canvasWidth = 1080,
            canvasHeight = 1080
        )!!

        assertEquals(1, merged.mergedLayers.size)
        val mergedId = merged.mergedLayers.first().id
        assertEquals(listOf(mergedId, "L2", "L4", "L5", "L6"), merged.effectiveOverlayOrder())
        assertNull(merged.findShapeLayer("L1"))
        assertNull(merged.findShapeLayer("L3"))
        assertNotNull(merged.findShapeLayer("L6"))
        assertNotNull(merged.findTextLayer("L2"))
        assertNotNull(merged.findTextLayer("L5"))
    }

    @Test
    fun mergeFourNonConsecutiveLayers_removesSelectedPreservesUnselectedAndLowestOrder() {
        val snap = sixLayerSnapshot()
        // Select L1, L3, L4, L6; keep L2 and L5 unselected
        val merged = LayerOperationsManager.mergeSelectedLayers(
            context = context,
            snapshot = snap,
            selectedIds = setOf("L1", "L3", "L4", "L6"),
            canvasWidth = 1920,
            canvasHeight = 1080
        )!!

        // Zero duplicates, exactly 1 merged layer, 2 unselected layers untouched
        assertEquals(1, merged.mergedLayers.size)
        assertEquals(0, merged.shapeLayers.size)
        assertEquals(0, merged.stickerLayers.size)
        assertEquals(2, merged.textLayers.size)
        assertNotNull(merged.findTextLayer("L2"))
        assertNotNull(merged.findTextLayer("L5"))

        val mergedId = merged.mergedLayers.first().id
        // Lowest stacking index was L1 (index 0), L2 & L5 retain relative order
        assertEquals(listOf(mergedId, "L2", "L5"), merged.effectiveOverlayOrder())

        // Verify wide 16:9 ratio was NOT distorted by narrow ratio clamping
        val mergedLayer = merged.mergedLayers.first()
        assertTrue(mergedLayer.widthRatio > 0.5f)
        val pngFile = File(mergedLayer.bakedPngPath)
        assertTrue(pngFile.exists())
        val decoded = BitmapFactory.decodeFile(pngFile.absolutePath)
        assertNotNull(decoded)
        assertTrue(decoded.width > 100 && decoded.height > 100)
        // Center gap between corner overlays must remain transparent, while shape/sticker pixels must be opaque
        assertEquals(0, Color.alpha(decoded.getPixel(decoded.width / 2, decoded.height / 2)))
        var hasRenderedPixels = false
        for (y in 0 until decoded.height step 8) {
            for (x in 0 until decoded.width step 8) {
                if (Color.alpha(decoded.getPixel(x, y)) > 200) {
                    hasRenderedPixels = true
                    break
                }
            }
            if (hasRenderedPixels) break
        }
        assertTrue(hasRenderedPixels)
        decoded.recycle()

        // Verify buildOrderedLayers shows only the 3 remaining user layers (L5, L2, Merged)
        val orderedUi = merged.buildOrderedLayers(1920, 1080)
        assertEquals(3, orderedUi.size)
        assertTrue(orderedUi[2] is EditorLayerItem.MergedLayer)
    }

    @Test
    fun mergeMiddleSelectedLayers_placesMergedAtLowestSelectedIndex() {
        val snap = sixLayerSnapshot()
        // L2 and L4 selected; L1 is below L2, L3 is between L2 and L4
        val merged = LayerOperationsManager.mergeSelectedLayers(
            context = context,
            snapshot = snap,
            selectedIds = setOf("L2", "L4"),
            canvasWidth = 1000,
            canvasHeight = 1000
        )!!

        val mergedId = merged.mergedLayers.single().id
        assertEquals(listOf("L1", mergedId, "L3", "L5", "L6"), merged.effectiveOverlayOrder())
    }

    @Test
    fun lockedAndHiddenValidation_detectsAndFiltersSafely() {
        val base = sixLayerSnapshot()
        val withLockedAndHidden = LayerOperationsManager.setLockMode(base, "L3", LayerLockMode.ALL)
            .let { LayerOperationsManager.toggleVisibility(it, "L4") }

        val analysis = LayerOperationsManager.analyzeMergeSelection(
            withLockedAndHidden,
            setOf("L1", "L3", "L4", "L6")
        )
        assertEquals(setOf("L1", "L3", "L4", "L6"), analysis.allExpandedIds)
        assertEquals(setOf("L3"), analysis.lockedIds)
        assertEquals(setOf("L1", "L4", "L6"), analysis.unlockedIds)
        assertEquals(setOf("L4"), analysis.unlockedHiddenIds)
        assertEquals(setOf("L1", "L6"), analysis.unlockedVisibleIds)

        // Skipping hidden keeps L4 untouched while merging L1 & L6
        val mergedSkipHidden = LayerOperationsManager.mergeSelectedLayers(
            context = context,
            snapshot = withLockedAndHidden,
            selectedIds = analysis.unlockedIds,
            canvasWidth = 800,
            canvasHeight = 800,
            includeHiddenSelected = false
        )!!
        assertNotNull(mergedSkipHidden.findShapeLayer("L3")) // Locked layer untouched
        assertNotNull(mergedSkipHidden.findStickerLayer("L4")) // Hidden layer untouched
        assertNull(mergedSkipHidden.findShapeLayer("L1"))
        assertNull(mergedSkipHidden.findShapeLayer("L6"))
    }

    @Test
    fun undoRedo_restoresAndReappliesMergeAndOpacity() {
        val snap = sixLayerSnapshot()
        val history = EditorHistoryManager(maxHistory = 20)

        val merged = LayerOperationsManager.mergeSelectedLayers(
            context = context,
            snapshot = snap,
            selectedIds = setOf("L1", "L3", "L4", "L6"),
            canvasWidth = 1000,
            canvasHeight = 1000
        )!!
        history.recordState(snap, merged)

        // Merged layer supports opacity mutation + undo/redo
        val mergedId = merged.mergedLayers.single().id
        val faded = ObjectTransformManager.setObjectOpacity(merged, mergedId, 0.45f)
        assertEquals(0.45f, ObjectTransformManager.getObjectOpacity(faded, mergedId), 0.001f)
        history.recordState(merged, faded)

        // Undo opacity -> Undo merge -> original 6 layers restored cleanly
        val afterUndoOpacity = history.undo(faded)!!
        assertEquals(1.0f, ObjectTransformManager.getObjectOpacity(afterUndoOpacity, mergedId), 0.001f)

        val afterUndoMerge = history.undo(afterUndoOpacity)!!
        assertEquals(0, afterUndoMerge.mergedLayers.size)
        assertEquals(listOf("L1", "L2", "L3", "L4", "L5", "L6"), afterUndoMerge.effectiveOverlayOrder())
        assertEquals(3, afterUndoMerge.shapeLayers.size)
        assertEquals(2, afterUndoMerge.textLayers.size)
        assertEquals(1, afterUndoMerge.stickerLayers.size)

        // Redo brings merged layer back and removes original layers
        val afterRedoMerge = history.redo(afterUndoMerge)!!
        assertEquals(1, afterRedoMerge.mergedLayers.size)
        assertEquals(listOf(mergedId, "L2", "L5"), afterRedoMerge.effectiveOverlayOrder())
    }

    @Test
    fun mergeDownAndMergeVisible_behaveAccurately() {
        val base = sixLayerSnapshot()
        // Hide L2 and L5
        val snap = LayerOperationsManager.batchSetVisibility(base, setOf("L2", "L5"), visible = false)

        // Bottom-most L1 cannot Merge Down
        assertNull(LayerOperationsManager.computeMergeDownPair(snap, "L1"))

        // L3 merges down with L2
        val downPair = LayerOperationsManager.computeMergeDownPair(snap, "L3")
        assertEquals(setOf("L2", "L3"), downPair)
        val mergedDown = LayerOperationsManager.mergeSelectedLayers(
            context = context,
            snapshot = snap,
            selectedIds = downPair!!,
            canvasWidth = 800,
            canvasHeight = 800,
            includeHiddenSelected = true
        )!!
        assertNull(mergedDown.findTextLayer("L2"))
        assertNull(mergedDown.findShapeLayer("L3"))
        assertEquals(5, mergedDown.effectiveOverlayOrder().size)

        // Merge Visible merges ONLY L1, L3, L4, L6 while keeping hidden L2 and L5 untouched
        val visibleIds = LayerOperationsManager.findVisibleOverlayIds(snap)
        assertEquals(setOf("L1", "L3", "L4", "L6"), visibleIds)
        val mergedVisible = LayerOperationsManager.mergeSelectedLayers(
            context = context,
            snapshot = snap,
            selectedIds = visibleIds,
            canvasWidth = 800,
            canvasHeight = 800,
            includeHiddenSelected = false
        )!!
        assertEquals(3, mergedVisible.effectiveOverlayOrder().size)
        assertNotNull(mergedVisible.findTextLayer("L2"))
        assertNotNull(mergedVisible.findTextLayer("L5"))
    }

    @Test
    fun batchLockVisibilityAndGroupTransform_workCorrectly() {
        val snap = sixLayerSnapshot()
        val batchLocked = LayerOperationsManager.batchSetLockMode(snap, setOf("L1", "L2", "L4"), LayerLockMode.ALL)
        assertTrue(batchLocked.getOverlayLockMode("L1").isLocked())
        assertTrue(batchLocked.getOverlayLockMode("L2").isLocked())
        assertTrue(batchLocked.getOverlayLockMode("L4").isLocked())
        assertFalse(batchLocked.getOverlayLockMode("L3").isLocked())

        val (grouped, groupId) = LayerOperationsManager.groupSelectedLayers(snap, setOf("L1", "L3"), "Shapes")
        assertNotNull(groupId)
        val gid = groupId!!
        val beforeL1 = grouped.findShapeLayer("L1")!!
        val movedGroup = ObjectTransformManager.moveObject(grouped, gid, 0.55f, 0.40f)
        val afterL1 = movedGroup.findShapeLayer("L1")!!
        assertTrue(afterL1.x != beforeL1.x || afterL1.y != beforeL1.y)

        val ungrouped = LayerOperationsManager.ungroup(movedGroup, gid)
        assertEquals(0, ungrouped.groups.size)
        assertNull(ungrouped.getOverlayParentGroupId("L1"))
        assertNotNull(ungrouped.findShapeLayer("L1"))
        assertNotNull(ungrouped.findShapeLayer("L3"))
    }

    @Test
    fun flattenImage_preservesUndoAndRendersCleanlyForExport() {
        val source = Bitmap.createBitmap(640, 480, Bitmap.Config.ARGB_8888)
        source.eraseColor(Color.DKGRAY)

        val snap = sixLayerSnapshot().copy(
            adjustments = AdjustmentState(brightness = 15f),
            filter = FilterState(preset = FilterPreset.WARM, intensity = 50f),
            background = BackgroundState(mode = BackgroundMode.SOLID, solidColor = Color.BLACK, paddingPercent = 5f)
        )

        val flattened = LayerOperationsManager.flattenProjectSnapshot(context, snap, source)!!
        assertEquals(1, flattened.mergedLayers.size)
        val flattenedLayer = flattened.mergedLayers.single()
        assertTrue(File(flattenedLayer.bakedPngPath).exists())
        assertTrue(flattened.adjustments.isDefault())
        assertTrue(flattened.filter.isDefault())
        assertTrue(flattened.background.isDefault())
        assertEquals(1, flattened.buildOrderedLayers(640, 480).size)
        assertTrue(flattened.buildOrderedLayers(640, 480).first() is EditorLayerItem.MergedLayer)

        // Render & Export from flattened snapshot
        val rendered = ImageRenderPipeline.render(source, flattened, includeCrop = true, context = context, includeOverlays = true)
        assertEquals(640, rendered.width)
        assertEquals(480, rendered.height)
        val exportFrame = ExportRenderer.renderFromSourceBitmap(
            context = context,
            sourceBitmap = source,
            snapshot = flattened,
            settings = ExportSettings(format = ExportFormat.PNG, aspectPolicy = ExportAspectPolicy.PRESERVE_ASPECT),
            fullCanvasW = 640,
            fullCanvasH = 480,
            isPreviewOnly = false
        )
        assertEquals(640, exportFrame.bitmap.width)
        assertEquals(480, exportFrame.bitmap.height)

        // Undo restores all original 6 overlays + filter + background
        val history = EditorHistoryManager()
        history.recordState(snap, flattened)
        val undone = history.undo(flattened)!!
        assertNull(undone.flattenedImagePath)
        assertEquals(6, undone.effectiveOverlayOrder().size)
        assertEquals(FilterPreset.WARM, undone.filter.preset)

        rendered.recycle()
        exportFrame.bitmap.recycle()
        source.recycle()
    }
}
