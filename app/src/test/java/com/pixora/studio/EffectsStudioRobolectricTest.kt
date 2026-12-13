package com.pixora.studio

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import androidx.test.core.app.ApplicationProvider
import com.pixora.studio.editors.effects.BlendModeRenderer
import com.pixora.studio.editors.effects.BlurEngine
import com.pixora.studio.editors.effects.ColorGradingEngine
import com.pixora.studio.managers.EditorHistoryManager
import com.pixora.studio.managers.EffectBrowseFilterTab
import com.pixora.studio.managers.EffectHistoryManager
import com.pixora.studio.editors.effects.EffectRenderer
import com.pixora.studio.exporting.ExportRenderer
import com.pixora.studio.rendering.ImageRenderPipeline
import com.pixora.studio.editors.layers.LayerOperationsManager
import com.pixora.studio.editors.effects.LightingEffectEngine
import com.pixora.studio.editors.effects.MaskRenderer
import com.pixora.studio.models.AppliedEffectNode
import com.pixora.studio.models.EditorLayerItem
import com.pixora.studio.models.EditorSnapshot
import com.pixora.studio.models.EffectMaskConfig
import com.pixora.studio.models.EffectParams
import com.pixora.studio.models.ExportAspectPolicy
import com.pixora.studio.models.ExportFormat
import com.pixora.studio.models.ExportSettings
import com.pixora.studio.models.LayerBlendMode
import com.pixora.studio.models.MaskGradientMode
import com.pixora.studio.models.MaskPoint
import com.pixora.studio.models.MaskStroke
import com.pixora.studio.models.ShapeOverlayLayer
import com.pixora.studio.models.ShapeType
import com.pixora.studio.models.TextOverlayLayer
import com.pixora.studio.models.VisualEffectCategory
import com.pixora.studio.models.VisualEffectType
import com.pixora.studio.editors.EditorViewModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.math.abs

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class EffectsStudioRobolectricTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        context.getSharedPreferences("pixora_effects_studio", Context.MODE_PRIVATE)
            .edit().clear().commit()
        EffectRenderer.clearCache()
    }

    private fun createDetailedSceneBitmap(w: Int = 240, h: Int = 180): Bitmap {
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = android.graphics.LinearGradient(
                0f, 0f, w.toFloat(), h.toFloat(),
                intArrayOf(Color.rgb(24, 34, 58), Color.rgb(65, 92, 130), Color.rgb(120, 78, 96)),
                null,
                android.graphics.Shader.TileMode.CLAMP
            )
        }
        c.drawRect(0f, 0f, w.toFloat(), h.toFloat(), bgPaint)

        // Subtle fine skin/surface variation (12-18 intensity delta) so surface blur visibly smooths it
        val dotPaint = Paint()
        for (y in 0 until h step 3) {
            for (x in 0 until w step 3) {
                val delta = if (((x + y) and 1) == 0) 14 else -14
                dotPaint.color = Color.argb(55, (140 + delta), (110 + delta), (130 + delta))
                c.drawPoint(x.toFloat(), y.toFloat(), dotPaint)
            }
        }

        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        // High-contrast vertical & diagonal structures + bright light highlights
        p.color = Color.rgb(235, 90, 75)
        c.drawRect(w * 0.1f, h * 0.15f, w * 0.42f, h * 0.85f, p)

        p.color = Color.rgb(65, 200, 230)
        c.drawCircle(w * 0.5f, h * 0.5f, minOf(w, h) * 0.24f, p)

        p.color = Color.WHITE
        c.drawCircle(w * 0.72f, h * 0.28f, minOf(w, h) * 0.10f, p)

        p.color = Color.rgb(250, 210, 60)
        p.strokeWidth = 6f
        c.drawLine(w * 0.05f, h * 0.9f, w * 0.95f, h * 0.1f, p)
        return bmp
    }

    private fun meanAbsPixelDiff(a: Bitmap, b: Bitmap): Double {
        assertEquals(a.width, b.width)
        assertEquals(a.height, b.height)
        val w = a.width
        val h = a.height
        val pa = IntArray(w * h)
        val pb = IntArray(w * h)
        a.getPixels(pa, 0, w, 0, 0, w, h)
        b.getPixels(pb, 0, w, 0, 0, w, h)
        var sum = 0L
        for (i in pa.indices) {
            sum += abs(Color.red(pa[i]) - Color.red(pb[i])) +
                abs(Color.green(pa[i]) - Color.green(pb[i])) +
                abs(Color.blue(pa[i]) - Color.blue(pb[i]))
        }
        return sum.toDouble() / (pa.size * 3.0)
    }

    @Test
    fun all10BlurEffects_executeAndTransformPixelsDistinctly() {
        val src = createDetailedSceneBitmap(200, 150)
        val blurTypes = VisualEffectType.entries.filter { it.category == VisualEffectCategory.BLUR }
        assertEquals(10, blurTypes.size)

        blurTypes.forEach { type ->
            val params = type.defaultParams().copy(intensity = 82f, strength = 82f, radius = 48f, distance = 45f)
            val out = BlurEngine.applyBlurEffect(src, type, params)
            assertEquals("${type.name} width", src.width, out.width)
            assertEquals("${type.name} height", src.height, out.height)
            val diff = meanAbsPixelDiff(src, out)
            assertTrue("Expected ${type.name} to modify pixels (diff=$diff)", diff > 0.6)
            out.recycle()
        }

        // Spatial accuracy checks:
        // 1) Background Blur keeps center sharper than outer corner
        val checker = Bitmap.createBitmap(180, 180, Bitmap.Config.ARGB_8888)
        for (y in 0 until 180) {
            for (x in 0 until 180) {
                val sharp = if ((x / 4 + y / 4) % 2 == 0) Color.WHITE else Color.rgb(20, 20, 40)
                checker.setPixel(x, y, sharp)
            }
        }
        val bgBlurOut = BlurEngine.applyBlurEffect(
            checker,
            VisualEffectType.BACKGROUND_BLUR,
            EffectParams(strength = 85f, radius = 60f, feather = 25f, centerX = 0.5f, centerY = 0.5f)
        )
        // Outer corner should deviate meaningfully from crisp checker, center remains near original
        val cornerBefore = checker.getPixel(4, 4)
        val cornerAfter = bgBlurOut.getPixel(4, 4)
        val cornerDiff = abs(Color.red(cornerBefore) - Color.red(cornerAfter))
        val centerBefore = checker.getPixel(90, 90)
        val centerAfter = bgBlurOut.getPixel(90, 90)
        val centerDiff = abs(Color.red(centerBefore) - Color.red(centerAfter))
        assertTrue("Background blur corner should soften strongly (cornerDiff=$cornerDiff, centerDiff=$centerDiff)", cornerDiff > centerDiff)
        bgBlurOut.recycle()

        // 2) Tilt Shift keeps focal band sharp while blurring top/bottom edges
        val tiltOut = BlurEngine.applyBlurEffect(
            checker,
            VisualEffectType.TILT_SHIFT,
            EffectParams(strength = 85f, radius = 20f, feather = 15f, angle = 0f, centerY = 0.5f)
        )
        val topDiff = abs(Color.red(checker.getPixel(90, 6)) - Color.red(tiltOut.getPixel(90, 6)))
        val bandDiff = abs(Color.red(checker.getPixel(90, 90)) - Color.red(tiltOut.getPixel(90, 90)))
        assertTrue("Tilt-shift top should blur more than center band (topDiff=$topDiff, bandDiff=$bandDiff)", topDiff > bandDiff)
        tiltOut.recycle()
        checker.recycle()
        src.recycle()
    }

    @Test
    fun all10LightingEffects_executeAndCompositeCleanly() {
        val src = createDetailedSceneBitmap(200, 150)
        val lightTypes = VisualEffectType.entries.filter { it.category == VisualEffectCategory.LIGHTING }
        assertEquals(10, lightTypes.size)

        lightTypes.forEach { type ->
            val node = AppliedEffectNode(
                type = type,
                params = type.defaultParams().copy(intensity = 85f, opacity = 100f)
            )
            val out = EffectRenderer.applySingleEffect(src, node)
            assertEquals(src.width, out.width)
            assertEquals(src.height, out.height)
            val diff = meanAbsPixelDiff(src, out)
            assertTrue("Expected lighting FX ${type.name} to modify pixels (diff=$diff)", diff > 0.8)
            out.recycle()
        }
        src.recycle()
    }

    @Test
    fun all12CinematicEffects_executeAndColorGradeAccurately() {
        val src = createDetailedSceneBitmap(200, 150)
        val cineTypes = VisualEffectType.entries.filter { it.category == VisualEffectCategory.CINEMATIC }
        assertEquals(12, cineTypes.size)

        cineTypes.forEach { type ->
            val node = AppliedEffectNode(
                type = type,
                params = type.defaultParams().copy(intensity = 85f, opacity = 100f)
            )
            val out = EffectRenderer.applySingleEffect(src, node)
            assertEquals(src.width, out.width)
            assertEquals(src.height, out.height)
            val diff = meanAbsPixelDiff(src, out)
            assertTrue("Expected cinematic FX ${type.name} to modify pixels (diff=$diff)", diff > 0.8)
            out.recycle()
        }

        // Verify RGB split shifts red vs blue pixels spatially across a white bar
        val bar = Bitmap.createBitmap(120, 60, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.BLACK)
            val c = Canvas(this)
            c.drawRect(50f, 10f, 70f, 50f, Paint().apply { color = Color.WHITE })
        }
        val splitOut = ColorGradingEngine.applyCinematicEffect(
            bar,
            VisualEffectType.RGB_SPLIT,
            EffectParams(intensity = 100f, redOffset = 25f, greenOffset = 0f, blueOffset = -25f, angle = 0f),
            LayerBlendMode.NORMAL
        )
        val leftFringe = splitOut.getPixel(45, 30)
        val rightFringe = splitOut.getPixel(75, 30)
        assertTrue("Left fringe should contain shifted channel != right fringe", Color.blue(leftFringe) != Color.blue(rightFringe) || Color.red(leftFringe) != Color.red(rightFringe))
        splitOut.recycle()
        bar.recycle()
        src.recycle()
    }

    @Test
    fun all12BlendModes_produceExpectedCompositingMath() {
        assertEquals(12, LayerBlendMode.entries.size)
        val base = Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.rgb(180, 120, 60))
        }
        val top = Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.rgb(100, 200, 160))
        }

        val results = mutableMapOf<LayerBlendMode, Int>()
        LayerBlendMode.entries.forEach { mode ->
            val canvasBmp = base.copy(Bitmap.Config.ARGB_8888, true)
            BlendModeRenderer.compositeOnto(canvasBmp, top, mode, opacity = 1f)
            val px = canvasBmp.getPixel(2, 2)
            results[mode] = px
            canvasBmp.recycle()
        }

        // Spot check canonical Photoshop blend modes:
        // NORMAL -> top pixel
        assertEquals(Color.rgb(100, 200, 160), results[LayerBlendMode.NORMAL])
        // MULTIPLY -> darker than both (180*100/255 ≈ 71)
        val mul = results[LayerBlendMode.MULTIPLY]!!
        assertTrue(Color.red(mul) in 68..74)
        // SCREEN -> brighter than both (1 - (1-0.706)*(1-0.392) ≈ 209)
        val scr = results[LayerBlendMode.SCREEN]!!
        assertTrue(Color.red(scr) > 190)
        // DARKEN -> min channels (100, 120, 60)
        assertEquals(Color.rgb(100, 120, 60), results[LayerBlendMode.DARKEN])
        // LIGHTEN -> max channels (180, 200, 160)
        assertEquals(Color.rgb(180, 200, 160), results[LayerBlendMode.LIGHTEN])
        // DIFFERENCE -> |b - s| = (80, 80, 100)
        assertEquals(Color.rgb(80, 80, 100), results[LayerBlendMode.DIFFERENCE])

        base.recycle()
        top.recycle()
    }

    @Test
    fun maskEngine_brushEraserGradientsAndInvert_isolateEffectCleanly() {
        val src = Bitmap.createBitmap(160, 160, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.rgb(60, 80, 100))
        }

        // Brush stroke paints only top-left corner, leaving bottom-right untouched
        val brushMask = EffectMaskConfig(
            strokes = listOf(
                MaskStroke(
                    points = listOf(MaskPoint(0.15f, 0.15f), MaskPoint(0.25f, 0.25f)),
                    isEraser = false,
                    brushSizeRatio = 0.12f,
                    hardness = 0.9f,
                    flow = 1f
                )
            ),
            feather = 0f,
            opacity = 100f
        )
        val tintNode = AppliedEffectNode(
            type = VisualEffectType.COLOR_TINT,
            blendMode = LayerBlendMode.NORMAL,
            params = EffectParams(intensity = 100f, opacity = 100f, colorInt = Color.rgb(255, 60, 60)),
            mask = brushMask
        )
        val maskedOut = EffectRenderer.applySingleEffect(src, tintNode)
        val insideStroke = maskedOut.getPixel(28, 28)
        val outsideStroke = maskedOut.getPixel(140, 140)
        assertTrue("Painted mask pixel should turn warmer/redder", Color.red(insideStroke) > 120)
        assertEquals("Unmasked pixel must remain original color", Color.rgb(60, 80, 100), outsideStroke)
        maskedOut.recycle()

        // Inverted mask flips behavior: stroke area stays original while outside receives FX
        val invertedOut = EffectRenderer.applySingleEffect(src, tintNode.copy(mask = brushMask.copy(inverted = true)))
        assertTrue("Outside area should receive tint when inverted", Color.red(invertedOut.getPixel(140, 140)) > 120)
        assertTrue("Erased/painted inner pixel stays closer to source", Color.red(invertedOut.getPixel(28, 28)) < 100)
        invertedOut.recycle()

        // Linear gradient & Radial gradient produce smooth alpha transitions (0..255)
        val linAlpha = MaskRenderer.renderMaskAlpha(
            100,
            100,
            EffectMaskConfig(
                gradientMode = MaskGradientMode.LINEAR,
                gradStartX = 0f,
                gradStartY = 0.5f,
                gradEndX = 1f,
                gradEndY = 0.5f,
                feather = 10f
            )
        )
        assertNotNull(linAlpha)
        assertTrue(linAlpha!![50 * 100 + 5] > 200)
        assertTrue(linAlpha[50 * 100 + 95] < 50)

        val radAlpha = MaskRenderer.renderMaskAlpha(
            100,
            100,
            EffectMaskConfig(
                gradientMode = MaskGradientMode.RADIAL,
                gradStartX = 0.5f,
                gradStartY = 0.5f,
                gradEndX = 0.85f,
                gradEndY = 0.5f,
                feather = 10f
            )
        )
        assertNotNull(radAlpha)
        assertTrue(radAlpha!![50 * 100 + 50] > 200)
        assertTrue(radAlpha[2 * 100 + 2] < 30)

        // Mask stroke scales proportionally to high-res export dimensions
        val highResAlpha = MaskRenderer.renderMaskAlpha(1600, 1600, brushMask)
        assertNotNull(highResAlpha)
        assertTrue(highResAlpha!![(0.20f * 1600).toInt() * 1600 + (0.20f * 1600).toInt()] > 180)
        assertEquals(0, highResAlpha[(0.90f * 1600).toInt() * 1600 + (0.90f * 1600).toInt()])

        src.recycle()
    }

    @Test
    fun stackLayerTargetingBlendModesUndoRedoAndFullResExport_workEndToEnd() {
        val base = createDetailedSceneBitmap(320, 240)
        val textId = "text_fx_1"
        val shapeId = "shape_fx_1"
        val vm = EditorViewModel()

        // Snapshot with Main Image FX + Overlay Text + Overlay Shape + Blend Modes
        val mainGlow = AppliedEffectNode(
            id = "fx_main_1",
            type = VisualEffectType.VIGNETTE,
            targetLayerId = EditorLayerItem.LAYER_MAIN_IMAGE_ID
        )
        val textGlow = AppliedEffectNode(
            id = "fx_text_1",
            type = VisualEffectType.NEON_GLOW,
            targetLayerId = textId
        )
        val snap = EditorSnapshot(
            textLayers = listOf(
                TextOverlayLayer(
                    id = textId,
                    text = "PIXORA",
                    colorInt = Color.WHITE,
                    blendMode = LayerBlendMode.SCREEN
                )
            ),
            shapeLayers = listOf(
                ShapeOverlayLayer(
                    id = shapeId,
                    type = ShapeType.CIRCLE,
                    fillColor = Color.rgb(255, 82, 90),
                    blendMode = LayerBlendMode.MULTIPLY
                )
            ),
            overlayOrder = listOf(textId, shapeId),
            effectStack = listOf(mainGlow, textGlow),
            imageLayerBlendMode = LayerBlendMode.NORMAL
        )

        // Verify effect compatibility rules on ViewModel using actual user layers (no LAYER_MAIN_IMAGE_ID fallback)
        vm.startBlankProject(context, com.pixora.studio.models.PixoraProjectConfig(canvasWidth = 320, canvasHeight = 240))
        vm.addTextLayer("PIXORA")
        val addedTextId = vm.uiState.value.selectedOverlayLayerId!!
        vm.addShapeLayer(ShapeType.CIRCLE)
        val addedShapeId = vm.uiState.value.selectedOverlayLayerId!!
        assertTrue(vm.isEffectCompatibleWithTarget(VisualEffectType.NEON_GLOW, addedTextId))
        assertTrue(vm.isEffectCompatibleWithTarget(VisualEffectType.GAUSSIAN_BLUR, addedShapeId))
        assertTrue(vm.isEffectCompatibleWithTarget(VisualEffectType.BACKGROUND_BLUR, addedTextId))
        assertTrue(vm.isEffectCompatibleWithTarget(VisualEffectType.TILT_SHIFT, addedShapeId))
        vm.setLayerLockMode(addedTextId, com.pixora.studio.models.LayerLockMode.EDIT)
        assertFalse(vm.isEffectCompatibleWithTarget(VisualEffectType.BACKGROUND_BLUR, addedTextId))
        assertFalse(vm.isEffectCompatibleWithTarget(VisualEffectType.BACKGROUND_BLUR, EditorLayerItem.LAYER_MAIN_IMAGE_ID))
        assertFalse(vm.isEffectCompatibleWithTarget(VisualEffectType.NEON_GLOW, "nonexistent_layer"))

        // History manager records & restores FX stack + layer blend modes cleanly
        val history = EditorHistoryManager()
        val clean = EditorSnapshot()
        history.recordState(clean, snap)
        assertEquals(clean, history.undo(snap))
        assertEquals(snap, history.redo(clean))

        // LayerOperationsManager removes orphaned FX when a layer is deleted
        val afterDelete = LayerOperationsManager.deleteByIds(snap, setOf(textId))
        assertTrue(afterDelete.effectsForTarget(textId).isEmpty())
        assertEquals(1, afterDelete.effectStack.size)

        // Pipeline & full-res ExportRenderer execute full stack + layer blend modes without crashing
        val pipelineOut = ImageRenderPipeline.render(
            source = base,
            snapshot = snap,
            includeCrop = true,
            context = context,
            includeOverlays = true
        )
        assertEquals(320, pipelineOut.width)
        assertEquals(240, pipelineOut.height)

        val exported = ExportRenderer.renderFromSourceBitmap(
            context = context,
            sourceBitmap = base,
            snapshot = snap,
            settings = ExportSettings(format = ExportFormat.PNG, aspectPolicy = ExportAspectPolicy.PRESERVE_ASPECT),
            fullCanvasW = 320,
            fullCanvasH = 240,
            isPreviewOnly = false
        )
        assertEquals(320, exported.bitmap.width)
        assertEquals(240, exported.bitmap.height)
        assertTrue(meanAbsPixelDiff(base, exported.bitmap) > 2.0)

        pipelineOut.recycle()
        exported.bitmap.recycle()
        base.recycle()
    }

    @Test
    fun effectHistoryManager_persistsSearchRecentsAndFavorites() {
        assertEquals(32, VisualEffectType.entries.size)

        EffectHistoryManager.recordRecent(context, VisualEffectType.LENS_FLARE)
        EffectHistoryManager.recordRecent(context, VisualEffectType.MOTION_BLUR)
        val recents = EffectHistoryManager.getRecentTypes(context)
        assertEquals(listOf(VisualEffectType.MOTION_BLUR, VisualEffectType.LENS_FLARE), recents)

        assertTrue(EffectHistoryManager.toggleFavorite(context, VisualEffectType.NEON_GLOW))
        val favResults = EffectHistoryManager.queryEffects(
            context = context,
            query = "",
            category = null,
            filterTab = EffectBrowseFilterTab.FAVORITES
        )
        assertEquals(listOf(VisualEffectType.NEON_GLOW), favResults)

        val blurSearch = EffectHistoryManager.queryEffects(
            context = context,
            query = "tilt",
            category = VisualEffectCategory.BLUR,
            filterTab = EffectBrowseFilterTab.ALL
        )
        assertEquals(listOf(VisualEffectType.TILT_SHIFT), blurSearch)
    }

    @Test
    fun largeResolutionImage_processesStackSafelyWithoutOom() {
        val large = createDetailedSceneBitmap(2400, 1600)
        val stack = listOf(
            AppliedEffectNode(type = VisualEffectType.GAUSSIAN_BLUR, params = EffectParams(radius = 28f, intensity = 50f)),
            AppliedEffectNode(type = VisualEffectType.LENS_FLARE, params = VisualEffectType.LENS_FLARE.defaultParams()),
            AppliedEffectNode(type = VisualEffectType.CINEMATIC_COLOR_GRADING, params = VisualEffectType.CINEMATIC_COLOR_GRADING.defaultParams())
        )
        val out = EffectRenderer.renderEffectStack(large, stack, useCache = false)
        assertEquals(2400, out.width)
        assertEquals(1600, out.height)
        out.recycle()
        large.recycle()
    }
}
