package com.pixora.studio

import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.RectF
import android.net.Uri
import android.view.LayoutInflater
import android.view.View
import androidx.appcompat.view.ContextThemeWrapper
import androidx.test.core.app.ApplicationProvider
import com.pixora.studio.databinding.ActivityEditorBinding
import com.pixora.studio.databinding.ActivityMainBinding
import com.pixora.studio.databinding.DialogSaveProjectBinding
import com.pixora.studio.databinding.PanelShapeStudioBinding
import com.pixora.studio.databinding.PanelTextBinding
import com.pixora.studio.editors.canvas.CanvasCoordinateMapper
import com.pixora.studio.editors.typography.FontManager
import com.pixora.studio.storage.PixoraProjectRepository
import com.pixora.studio.editors.shapes.ShapePathBuilder
import com.pixora.studio.editors.shapes.ShapeRenderer
import com.pixora.studio.editors.shapes.SvgVectorCodec
import com.pixora.studio.editors.typography.TextEffectRenderer
import com.pixora.studio.models.EditorToolType
import com.pixora.studio.models.GradientType
import com.pixora.studio.models.PixoraProjectConfig
import com.pixora.studio.models.ShapeBooleanOp
import com.pixora.studio.models.ShapeOverlayLayer
import com.pixora.studio.models.ShapeType
import com.pixora.studio.models.StrokeAlignment
import com.pixora.studio.models.Text3DStyle
import com.pixora.studio.models.TextAlignOption
import com.pixora.studio.models.TextBackgroundShape
import com.pixora.studio.models.TextBackgroundStyle
import com.pixora.studio.models.TextEmbossMode
import com.pixora.studio.models.TextEmbossStyle
import com.pixora.studio.models.TextGlowStyle
import com.pixora.studio.models.TextGradientConfig
import com.pixora.studio.models.TextOutlineStyle
import com.pixora.studio.models.TextOverlayLayer
import com.pixora.studio.models.TextPathPoint
import com.pixora.studio.models.TextShadowMode
import com.pixora.studio.models.TextShadowStyle
import com.pixora.studio.models.TextStrokeLayer
import com.pixora.studio.models.TextTransformMode
import com.pixora.studio.models.TextVerticalAlign
import com.pixora.studio.models.VectorPointMode
import com.pixora.studio.models.VectorToolMode
import com.pixora.studio.editors.EditorViewModel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import com.pixora.studio.activities.MainActivity

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class Phase07TypographyResponsiveVectorTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        context.getSharedPreferences("pixora_font_manager", Context.MODE_PRIVATE)
            .edit().clear().commit()
        FontManager.resetForTest()
    }

    @After
    fun tearDown() {
        File(context.filesDir, "custom_fonts").deleteRecursively()
        File(context.filesDir, "pixora_projects").deleteRecursively()
        File(context.cacheDir, "phase07_tests").deleteRecursively()
    }

    private fun newProjectVm(w: Int = 1080, h: Int = 1080): EditorViewModel {
        return EditorViewModel().apply {
            startBlankProject(
                context = context,
                config = PixoraProjectConfig(
                    projectName = "Phase07 Test",
                    canvasWidth = w,
                    canvasHeight = h,
                    backgroundColor = 0xFF141824.toInt(),
                    isTransparentBackground = false
                )
            )
        }
    }

    private fun hasNonTransparentPixels(bmp: Bitmap): Boolean {
        val pixels = IntArray(bmp.width * bmp.height)
        bmp.getPixels(pixels, 0, bmp.width, 0, 0, bmp.width, bmp.height)
        return pixels.any { Color.alpha(it) > 8 }
    }

    @Test
    fun part1_textSelectionWorkflow_preventsDuplicateAndIsolatesIndependentLayers() {
        val vm = newProjectVm()

        // Tapping Text when no text layer exists must NOT auto-create a layer; only explicit creation adds one
        vm.selectTool(EditorToolType.TEXT)
        assertEquals(0, vm.uiState.value.workingSnapshot.textLayers.size)
        val first = vm.createNewTextLayer("First Headline")!!
        assertEquals(1, vm.uiState.value.workingSnapshot.textLayers.size)
        val firstId = vm.uiState.value.selectedOverlayLayerId!!
        assertEquals(first.id, firstId)
        vm.updateSelectedTextContent("First Headline")
        vm.updateSelectedTextColor(context, Color.YELLOW, recordRecent = false)
        vm.updateSelectedTextFont(context, "sys_serif")
        vm.updateSelectedTextSize(42f)
        vm.updateSelectedTextRotation(25f)
        vm.closeActiveToolPanel(commit = true)

        // Switching to another tool and returning to TEXT while first layer is selected edits it without creating a duplicate
        vm.selectTool(EditorToolType.ADJUST)
        vm.closeActiveToolPanel(commit = false)
        vm.selectTool(EditorToolType.TEXT)
        assertEquals(1, vm.uiState.value.workingSnapshot.textLayers.size)
        assertEquals(firstId, vm.uiState.value.selectedOverlayLayerId)
        assertEquals("First Headline", vm.uiState.value.selectedTextLayer()?.text)

        // Tapping + NEW TEXT always creates an independent second text layer
        val second = vm.createNewTextLayer("Second Subtitle")
        assertNotNull(second)
        assertEquals(2, vm.uiState.value.workingSnapshot.textLayers.size)
        val secondId = second!!.id
        assertNotEquals(firstId, secondId)
        assertEquals(secondId, vm.uiState.value.selectedOverlayLayerId)

        // Modifying second layer must NEVER mutate first layer properties
        vm.updateSelectedTextColor(context, Color.CYAN, recordRecent = false)
        vm.updateSelectedTextFont(context, "sys_mono")
        vm.updateSelectedTextSize(18f)
        vm.updateSelectedTextRotation(135f)
        vm.updateSelectedTextTransformMode(TextTransformMode.CIRCULAR)
        vm.updateSelectedTextLetterSpacing(0.25f)
        vm.updateSelectedTextLineSpacing(1.6f)
        vm.updateSelectedTextPadding(20f)
        vm.updateSelectedTextOpacity(0.55f)
        vm.updateSelectedTextScaleXY(1.4f, 0.75f)
        vm.closeActiveToolPanel(commit = true)

        val snap = vm.uiState.value.committedSnapshot
        val layer1 = snap.findTextLayer(firstId)!!
        val layer2 = snap.findTextLayer(secondId)!!

        assertEquals("First Headline", layer1.text)
        assertEquals(Color.YELLOW, layer1.colorInt)
        assertEquals("sys_serif", layer1.fontId)
        assertEquals(42f, layer1.fontSizeSp, 0.01f)
        assertEquals(25f, layer1.rotationDegrees, 0.01f)
        assertEquals(TextTransformMode.NORMAL, layer1.transformMode)
        assertEquals(1f, layer1.curve.scaleX, 0.01f)
        assertEquals(1f, layer1.curve.scaleY, 0.01f)

        assertEquals("Second Subtitle", layer2.text)
        assertEquals(Color.CYAN, layer2.colorInt)
        assertEquals("sys_mono", layer2.fontId)
        assertEquals(18f, layer2.fontSizeSp, 0.01f)
        assertEquals(135f, layer2.rotationDegrees, 0.01f)
        assertEquals(TextTransformMode.CIRCULAR, layer2.transformMode)
        assertEquals(0.25f, layer2.letterSpacing, 0.01f)
        assertEquals(1.6f, layer2.lineSpacingMult, 0.01f)
        assertEquals(20f, layer2.paddingDp, 0.01f)
        assertEquals(0.55f, layer2.opacity, 0.01f)
        assertEquals(1.4f, layer2.curve.scaleX, 0.01f)
        assertEquals(0.75f, layer2.curve.scaleY, 0.01f)
    }

    @Test
    fun part2and3_typographyEngine_shapingAllTransformModesStylingAndRotationScaleWork() {
        val bengali = "বাংলাদেশ যুক্তাক্ষর ক্ত ক্ষ ত্র শ্রেণী প্রীতি"
        val clusters = TextEffectRenderer.splitGraphemeClusters(bengali)
        // Grapheme clusters must preserve combined conjuncts/matras rather than naively splitting every char
        assertTrue(clusters.isNotEmpty())
        assertTrue(clusters.size < bengali.length)

        val rect = RectF(0f, 0f, 360f, 360f)
        TextTransformMode.entries.forEachIndexed { idx, mode ->
            val layer = TextOverlayLayer(
                id = "txt_mode_$idx",
                text = if (idx % 2 == 0) bengali else "PIXORA\nTYPO",
                fontSizeSp = 28f,
                colorInt = Color.WHITE,
                gradient = TextGradientConfig(
                    enabled = idx % 2 == 1,
                    gradientType = GradientType.SWEEP,
                    colors = listOf(Color.RED, Color.YELLOW, Color.MAGENTA)
                ),
                alignment = TextAlignOption.CENTER,
                verticalAlignment = TextVerticalAlign.entries[idx % TextVerticalAlign.entries.size],
                paddingDp = 8f,
                boxWidthRatio = 0.72f,
                boxHeightRatio = 0.35f,
                rotationDegrees = (idx * 37f) % 360f,
                perspectiveX = if (mode == TextTransformMode.PERSPECTIVE) 22f else 0f,
                perspectiveY = if (mode == TextTransformMode.PERSPECTIVE) -16f else 0f,
                transformMode = mode,
                customPathPoints = if (mode == TextTransformMode.PATH) {
                    listOf(
                        TextPathPoint(-0.4f, 0.1f),
                        TextPathPoint(-0.15f, -0.15f),
                        TextPathPoint(0.15f, 0.15f),
                        TextPathPoint(0.4f, -0.1f)
                    )
                } else emptyList(),
                background = TextBackgroundStyle(
                    shape = TextBackgroundShape.ROUNDED_RECT,
                    useGradient = true,
                    gradient = TextGradientConfig(
                        enabled = true,
                        gradientType = GradientType.LINEAR,
                        colors = listOf(0xFF1E293B.toInt(), 0xFF334155.toInt())
                    )
                ),
                shadow = TextShadowStyle(
                    enabled = true,
                    mode = TextShadowMode.entries[idx % TextShadowMode.entries.size],
                    innerEnabled = true,
                    innerColorInt = Color.BLUE,
                    innerBlurRadius = 5f,
                    innerDistance = 3f
                ),
                extrusion3d = Text3DStyle(enabled = idx == 0, depth = 8f, colorInt = 0xFF7F1D1D.toInt()),
                emboss = TextEmbossStyle(mode = if (idx == 1) TextEmbossMode.BEVEL else TextEmbossMode.NONE),
                outline = TextOutlineStyle(
                    enabled = true,
                    colorInt = Color.BLACK,
                    width = 3f,
                    extraStrokes = listOf(TextStrokeLayer(colorInt = Color.GREEN, width = 2f))
                ),
                glow = TextGlowStyle(enabled = idx == 2, colorInt = Color.CYAN, radius = 10f),
                curve = com.pixora.studio.models.TextCurveStyle(scaleX = 1.25f, scaleY = 0.85f)
            )

            val bmp = Bitmap.createBitmap(360, 360, Bitmap.Config.ARGB_8888)
            bmp.eraseColor(Color.TRANSPARENT)
            val bounds = TextEffectRenderer.drawTextLayer(
                context = context,
                canvas = Canvas(bmp),
                imageRect = rect,
                layer = layer,
                usePreviewCache = false
            )
            assertFalse("Bounds must not be empty for $mode", bounds.isEmpty)
            assertTrue("Rendered pixels must exist for $mode", hasNonTransparentPixels(bmp))
            bmp.recycle()
        }

        // Verify zoomed/panned canvas coordinate round-trip preserves exact hit-testing point
        val zoomedRect = RectF(-420f, -180f, 2460f, 1440f)
        val normPt = 0.62f to 0.38f
        val screenPt = CanvasCoordinateMapper.normalizedToScreen(normPt.first, normPt.second, zoomedRect)
        val roundTrip = CanvasCoordinateMapper.screenToNormalized(screenPt.x, screenPt.y, zoomedRect)
        assertEquals(normPt.first, roundTrip.x, 0.0005f)
        assertEquals(normPt.second, roundTrip.y, 0.0005f)
    }

    @Test
    fun part2D_multiFontImportAndPxprojRoundTrip_preservesCustomFontsAndNewTextProps() = runBlocking {
        // Copy bundled ttf resource to two separate temp .ttf files and import both
        val tmpDir = File(context.cacheDir, "phase07_tests").apply { mkdirs() }
        val fontFileA = File(tmpDir, "BengaliDisplayOne.ttf")
        val fontFileB = File(tmpDir, "LatinSerifTwo.ttf")
        context.resources.openRawResource(R.font.plus_jakarta_sans).use { inp ->
            fontFileA.outputStream().use { out -> inp.copyTo(out) }
        }
        context.resources.openRawResource(R.font.inter).use { inp ->
            fontFileB.outputStream().use { out -> inp.copyTo(out) }
        }

        val descA = FontManager.importCustomFont(context, Uri.fromFile(fontFileA)).getOrThrow()
        val descB = FontManager.importCustomFont(context, Uri.fromFile(fontFileB)).getOrThrow()
        assertNotEquals(descA.id, descB.id)
        val allFonts = FontManager.getAllFonts(context)
        assertTrue(allFonts.any { it.id == descA.id })
        assertTrue(allFonts.any { it.id == descB.id })

        val vm = newProjectVm()
        vm.selectTool(EditorToolType.TEXT)
        vm.createNewTextLayer("বাংলা কাস্টম ফন্ট")
        vm.updateSelectedTextContent("বাংলা কাস্টম ফন্ট")
        vm.updateSelectedTextFont(context, descA.id)
        vm.updateSelectedTextTransformMode(TextTransformMode.PATH)
        vm.updateSelectedTextCustomPath(listOf(TextPathPoint(-0.4f, 0f), TextPathPoint(0.4f, 0.1f)))
        vm.updateSelectedTextVerticalAlign(TextVerticalAlign.BOTTOM)
        vm.updateSelectedTextPadding(14f)
        vm.updateSelectedTextBoxWidth(0.8f)
        vm.updateSelectedTextBoxHeight(0.4f)
        vm.updateSelectedTextOutline { it.copy(enabled = true, extraStrokes = listOf(TextStrokeLayer(Color.RED, 4f))) }

        val layer2 = vm.createNewTextLayer("Second English Layer")!!
        vm.updateSelectedTextFont(context, descB.id)
        vm.updateSelectedTextTransformMode(TextTransformMode.PERSPECTIVE)
        vm.updateSelectedTextPerspective(18f, -12f)
        vm.closeActiveToolPanel(commit = true)

        val doc = vm.buildProjectDocument(context)!!
        val saved = PixoraProjectRepository.saveProjectToWorkspace(context, doc, embedLocalAssets = true).getOrThrow()

        // Reset custom fonts in memory and remove temp files before reloading from .pxproj bundle
        File(context.filesDir, "custom_fonts").deleteRecursively()
        FontManager.resetForTest()
        context.getSharedPreferences("pixora_font_manager", Context.MODE_PRIVATE).edit().clear().commit()

        val loaded = PixoraProjectRepository.loadProjectFromFile(context, saved).getOrThrow()
        assertEquals(2, loaded.snapshot.textLayers.size)
        val l1 = loaded.snapshot.textLayers[0]
        val l2 = loaded.snapshot.textLayers[1]
        assertEquals(descA.id, l1.fontId)
        assertEquals(TextTransformMode.PATH, l1.transformMode)
        assertEquals(2, l1.customPathPoints.size)
        assertEquals(TextVerticalAlign.BOTTOM, l1.verticalAlignment)
        assertEquals(14f, l1.paddingDp, 0.01f)
        assertEquals(0.8f, l1.boxWidthRatio, 0.01f)
        assertEquals(0.4f, l1.boxHeightRatio, 0.01f)
        assertEquals(1, l1.outline.extraStrokes.size)

        assertEquals(layer2.id, l2.id)
        assertEquals(descB.id, l2.fontId)
        assertEquals(TextTransformMode.PERSPECTIVE, l2.transformMode)
        assertEquals(18f, l2.perspectiveX, 0.01f)
        assertEquals(-12f, l2.perspectiveY, 0.01f)
        assertTrue(FontManager.getAllFonts(context).any { it.id == descA.id })
        assertTrue(FontManager.getAllFonts(context).any { it.id == descB.id })
    }

    @Test
    fun part4_responsiveUi_noClippingAcrossNarrowLandscapeAndLargeFontScale() {
        val configs = listOf(
            Triple(320, 560, 1.0f),   // small portrait phone
            Triple(411, 891, 1.45f),  // large font scale phone
            Triple(640, 360, 1.0f)    // landscape phone
        )
        configs.forEach { (wDp, hDp, fontScale) ->
            val cfg = Configuration(context.resources.configuration).apply {
                screenWidthDp = wDp
                screenHeightDp = hDp
                this.fontScale = fontScale
            }
            val resCtx = context.createConfigurationContext(cfg)
            val themed = ContextThemeWrapper(resCtx, R.style.Theme_Pixora)
            val density = themed.resources.displayMetrics.density
            val wPx = (wDp * density).toInt()
            val hPx = (hDp * density).toInt()
            val inflater = LayoutInflater.from(themed)

            // 1. MainActivity header controls must stay inside screen bounds
            val mainBinding = ActivityMainBinding.inflate(inflater)
            mainBinding.root.measure(
                View.MeasureSpec.makeMeasureSpec(wPx, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(hPx, View.MeasureSpec.EXACTLY)
            )
            mainBinding.root.layout(0, 0, wPx, hPx)
            listOf(mainBinding.tvBrandName, mainBinding.btnPro, mainBinding.btnNotifications, mainBinding.btnSettings).forEach { v ->
                assertTrue("Main view ${v.id} width > 0 on ${wDp}x$hDp", v.width > 0)
                val loc = IntArray(2)
                v.getLocationInWindow(loc)
                assertTrue("Main view ${v.id} clipped right at ${wDp}dp", loc[0] + v.width <= wPx + 1)
            }

            // 2. EditorActivity toolbar must never clip Export or Back
            val editorBinding = ActivityEditorBinding.inflate(inflater)
            editorBinding.root.measure(
                View.MeasureSpec.makeMeasureSpec(wPx, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(hPx, View.MeasureSpec.EXACTLY)
            )
            editorBinding.root.layout(0, 0, wPx, hPx)
            listOf(editorBinding.btnEditorBack, editorBinding.tvZoomBadge, editorBinding.btnExport).forEach { v ->
                assertTrue("Editor view ${v.id} width > 0", v.width > 0)
                val loc = IntArray(2)
                v.getLocationInWindow(loc)
                assertTrue("Editor view ${v.id} clipped right at ${wDp}dp", loc[0] + v.width <= wPx + 1)
            }

            // 3. Text & Shape Studio panels + Save Dialog must lay out without clipping
            val textPanel = PanelTextBinding.inflate(inflater)
            textPanel.root.measure(
                View.MeasureSpec.makeMeasureSpec(wPx, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
            )
            textPanel.root.layout(0, 0, wPx, textPanel.root.measuredHeight)
            assertTrue(textPanel.btnAddText.right <= wPx + 1)
            assertTrue(textPanel.btnTextApply.right <= wPx + 1)

            val shapePanel = PanelShapeStudioBinding.inflate(inflater)
            shapePanel.root.measure(
                View.MeasureSpec.makeMeasureSpec(wPx, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
            )
            shapePanel.root.layout(0, 0, wPx, shapePanel.root.measuredHeight)
            assertTrue(shapePanel.btnShapeApply.right <= wPx + 1)

            val saveDlg = DialogSaveProjectBinding.inflate(inflater)
            val dlgW = (wPx * 0.9f).toInt().coerceAtLeast((280 * density).toInt())
            saveDlg.root.measure(
                View.MeasureSpec.makeMeasureSpec(dlgW, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
            )
            saveDlg.root.layout(0, 0, dlgW, saveDlg.root.measuredHeight)
            assertTrue(saveDlg.btnSaveProjectConfirm.right <= dlgW + 1)
        }
    }

    @Test
    fun part5and6_vectorShapeStudio_parametricPenNodeBooleanSvgGroupAndPxprojRoundTrip() = runBlocking {
        // 1. Parametric Polygon & Star geometry + ShapeRenderer gradient/blur/strokeAlignment/innerShadow
        val polyLayer = ShapeOverlayLayer(
            id = "poly_1",
            type = ShapeType.PENTAGON,
            polygonSides = 7,
            x = 0.45f,
            y = 0.5f,
            widthRatio = 0.35f,
            heightRatio = 0.35f,
            useGradient = true,
            gradient = TextGradientConfig(
                enabled = true,
                gradientType = GradientType.RADIAL,
                colors = listOf(Color.MAGENTA, Color.BLUE)
            ),
            fillOpacity = 0.85f,
            strokeWidth = 6f,
            strokeUseGradient = true,
            strokeGradient = TextGradientConfig(
                enabled = true,
                gradientType = GradientType.SWEEP,
                colors = listOf(Color.YELLOW, Color.GREEN)
            ),
            strokeAlignment = StrokeAlignment.OUTSIDE,
            strokeOpacity = 0.9f,
            blurRadius = 6f,
            innerShadow = TextShadowStyle(enabled = true, mode = TextShadowMode.INNER, colorInt = Color.BLACK, blurRadius = 8f)
        )
        val starLayer = ShapeOverlayLayer(
            id = "star_1",
            type = ShapeType.STAR,
            starPoints = 8,
            starInnerRadiusRatio = 0.35f,
            x = 0.55f,
            y = 0.5f,
            widthRatio = 0.35f,
            heightRatio = 0.35f,
            strokeAlignment = StrokeAlignment.INSIDE,
            strokeWidth = 4f
        )
        assertFalse(ShapePathBuilder.buildShapePath(polyLayer, RectF(0f, 0f, 200f, 200f)).isEmpty)
        assertFalse(ShapePathBuilder.buildShapePath(starLayer, RectF(0f, 0f, 200f, 200f)).isEmpty)

        val renderBmp = Bitmap.createBitmap(320, 320, Bitmap.Config.ARGB_8888)
        renderBmp.eraseColor(Color.TRANSPARENT)
        val renderCanvas = Canvas(renderBmp)
        ShapeRenderer.drawShapeLayer(renderCanvas, RectF(0f, 0f, 320f, 320f), polyLayer, usePreviewCache = false)
        ShapeRenderer.drawShapeLayer(renderCanvas, RectF(0f, 0f, 320f, 320f), starLayer, usePreviewCache = false)
        assertTrue(hasNonTransparentPixels(renderBmp))
        renderBmp.recycle()

        // 2. ViewModel Pen / Bezier / Freehand / Node Edit / Boolean Ops / SVG / Group / Ungroup / .pxproj
        val vm = newProjectVm()
        vm.selectTool(EditorToolType.SHAPE)
        vm.setVectorToolMode(VectorToolMode.PEN)
        vm.startOrAppendVectorPenPoint(0.25f, 0.25f, isBezier = false)
        vm.startOrAppendVectorPenPoint(0.75f, 0.25f, isBezier = true)
        vm.startOrAppendVectorPenPoint(0.50f, 0.75f, isBezier = true)
        vm.toggleSelectedVectorClosed()
        val penShape = vm.uiState.value.selectedShapeLayer()!!
        assertTrue(penShape.useCustomVectorPath)
        assertEquals(3, penShape.vectorPath!!.subpaths.first().points.size)
        assertTrue(penShape.vectorPath.subpaths.first().closed)

        vm.setVectorToolMode(VectorToolMode.NODE_EDIT)
        vm.selectVectorNode(0, 1)
        vm.moveVectorNode(0, 1, 0.85f, 0.35f)
        vm.moveVectorHandle(0, 1, isOutHandle = true, shapeNormX = 0.95f, shapeNormY = 0.45f)
        vm.toggleVectorNodeMode(0, 1)
        val editedPt = vm.uiState.value.selectedShapeLayer()!!.vectorPath!!.subpaths[0].points[1]
        assertEquals(0.85f, editedPt.x, 0.01f)
        assertNotEquals(VectorPointMode.CORNER, editedPt.mode)
        vm.selectVectorNode(0, 2)
        vm.deleteSelectedVectorNode()
        assertEquals(2, vm.uiState.value.selectedShapeLayer()!!.vectorPath!!.subpaths[0].points.size)

        // Delete one node on a 4-point shape
        vm.addVectorFreehandStroke(listOf(0.2f to 0.3f, 0.4f to 0.4f, 0.6f to 0.25f, 0.8f to 0.6f))
        assertTrue(vm.uiState.value.workingSnapshot.shapeLayers.size >= 2)

        // Boolean UNION combines two shapes into one custom vector path shape
        assertTrue(vm.applyBooleanOperation(ShapeBooleanOp.UNION))
        assertTrue(vm.uiState.value.selectedShapeLayer()!!.useCustomVectorPath)

        // SVG Import & Export round-trip
        val svgSample = """
            <svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 200 200">
              <circle cx="80" cy="80" r="40" fill="#FF525A" stroke="#FFFFFF" stroke-width="4" />
              <path d="M 110 40 L 180 40 L 150 150 Z" fill="#38BDF8" />
            </svg>
        """.trimIndent()
        val importedCount = vm.importSvgVectorShapes(svgSample).getOrThrow()
        assertEquals(2, importedCount)
        val exportedSvg = vm.exportSvgVectorDocument()
        assertTrue(exportedSvg.contains("<svg"))
        assertTrue(exportedSvg.contains("<path"))

        // Group & Ungroup shapes
        assertTrue(vm.groupActiveOrAdjacentShapes())
        assertTrue(vm.uiState.value.workingSnapshot.groups.isNotEmpty())
        assertTrue(vm.ungroupActiveShapeGroup())
        assertTrue(vm.uiState.value.workingSnapshot.groups.isEmpty())

        // .pxproj save and load preserves custom vector paths + parametric shape properties
        vm.updateSelectedShape {
            it.copy(
                polygonSides = 9,
                strokeAlignment = StrokeAlignment.OUTSIDE,
                blurRadius = 7.5f,
                fillOpacity = 0.72f
            )
        }
        vm.closeActiveToolPanel(commit = true)
        val doc = vm.buildProjectDocument(context)!!
        val saved = PixoraProjectRepository.saveProjectToWorkspace(context, doc, embedLocalAssets = true).getOrThrow()
        val reloaded = PixoraProjectRepository.loadProjectFromFile(context, saved).getOrThrow()
        val reloadedTopShape = reloaded.snapshot.shapeLayers.last()
        assertTrue(reloadedTopShape.useCustomVectorPath)
        assertNotNull(reloadedTopShape.vectorPath)
        assertEquals(9, reloadedTopShape.polygonSides)
        assertEquals(StrokeAlignment.OUTSIDE, reloadedTopShape.strokeAlignment)
        assertEquals(7.5f, reloadedTopShape.blurRadius, 0.01f)
        assertEquals(0.72f, reloadedTopShape.fillOpacity, 0.01f)

        val decodedSvgFromReopen = SvgVectorCodec.exportSvg(reloaded.snapshot.shapeLayers, reloaded.canvasWidth, reloaded.canvasHeight)
        assertTrue(decodedSvgFromReopen.contains("</svg>"))
    }
}
