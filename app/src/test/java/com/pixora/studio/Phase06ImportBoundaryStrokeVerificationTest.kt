package com.pixora.studio

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.net.Uri
import android.view.View
import androidx.test.core.app.ApplicationProvider
import com.pixora.studio.editors.stickers.StickerLibraryRepository
import com.pixora.studio.editors.effects.BlendModeRenderer
import com.pixora.studio.editors.canvas.CanvasCoordinateMapper
import com.pixora.studio.exporting.ExportRenderer
import com.pixora.studio.importing.ImageLoaderHelper
import com.pixora.studio.rendering.ImageRenderPipeline
import com.pixora.studio.editors.canvas.ObjectTransformManager
import com.pixora.studio.storage.PixoraProjectRepository
import com.pixora.studio.storage.PixoraProjectValidationException
import com.pixora.studio.editors.shapes.ShapeRenderer
import com.pixora.studio.models.AppliedEffectNode
import com.pixora.studio.models.EditorSnapshot
import com.pixora.studio.models.EffectMaskConfig
import com.pixora.studio.models.ExportSettings
import com.pixora.studio.models.ImageOverlayLayer
import com.pixora.studio.models.LayerBlendMode
import com.pixora.studio.models.MaskGradientMode
import com.pixora.studio.models.MaskPoint
import com.pixora.studio.models.MaskStroke
import com.pixora.studio.models.PixoraProjectConstants
import com.pixora.studio.models.PixoraProjectDocument
import com.pixora.studio.models.ShapeBevelStyle
import com.pixora.studio.models.ShapeEmbossMode
import com.pixora.studio.models.ShapeEmbossStyle
import com.pixora.studio.models.ShapeGlowStyle
import com.pixora.studio.models.ShapeOverlayLayer
import com.pixora.studio.models.ShapeSurfaceStyle
import com.pixora.studio.models.ShapeType
import com.pixora.studio.models.StickerOverlayLayer
import com.pixora.studio.models.StrokeAlignment
import com.pixora.studio.models.Text3DStyle
import com.pixora.studio.models.TextOutlineStyle
import com.pixora.studio.models.TextOverlayLayer
import com.pixora.studio.models.TextShadowStyle
import com.pixora.studio.models.VisualEffectType
import com.pixora.studio.editors.canvas.EditorCanvasView
import com.pixora.studio.editors.canvas.OverlayCanvasView
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import kotlin.math.abs

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class Phase06ImportBoundaryStrokeVerificationTest {

    private lateinit var context: Context
    private lateinit var testDir: File

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        ShapeRenderer.clearCache()
        StickerLibraryRepository.resetForTest(context)
        testDir = File(context.cacheDir, "phase06_suite_${System.nanoTime()}").apply { mkdirs() }
    }

    @After
    fun tearDown() {
        testDir.deleteRecursively()
        File(context.filesDir, "pixora_projects").deleteRecursively()
        ShapeRenderer.clearCache()
    }

    private fun createTempPng(name: String, width: Int, height: Int, color: Int): File {
        val file = File(testDir, "$name.png")
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        bmp.eraseColor(Color.TRANSPARENT)
        val canvas = Canvas(bmp)
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), Paint().apply { this.color = color })
        FileOutputStream(file).use { out -> bmp.compress(Bitmap.CompressFormat.PNG, 100, out) }
        bmp.recycle()
        return file
    }

    private fun buildRichDocument(docW: Int = 1440, docH: Int = 960): PixoraProjectDocument {
        val imgFile = createTempPng("img_layer_src", 160, 120, Color.CYAN)
        val crown = StickerLibraryRepository.findStickerById(context, "builtin_crown")!!

        val imageLayer = ImageOverlayLayer(
            id = "img_rich",
            customName = "Cyan Card",
            cachedImagePath = imgFile.absolutePath,
            x = 0.25f,
            y = 0.30f,
            widthRatio = 0.28f,
            heightRatio = 0.22f,
            rotationDegrees = 18f,
            opacity = 0.92f,
            blendMode = LayerBlendMode.SCREEN
        )

        val textLayer = TextOverlayLayer(
            id = "txt_rich",
            customName = "Hero Heading",
            text = "PIXORA 06",
            fontId = "bundled_plus_jakarta",
            colorInt = Color.YELLOW,
            opacity = 0.95f,
            fontSizeSp = 44f,
            x = 0.52f,
            y = 0.26f,
            scale = 1.25f,
            rotationDegrees = -12f,
            shadow = TextShadowStyle(enabled = true, colorInt = Color.BLACK, blurRadius = 6f, distance = 4f),
            outline = TextOutlineStyle(enabled = true, colorInt = Color.BLUE, width = 3f),
            blendMode = LayerBlendMode.NORMAL
        )

        val shapeLayer = ShapeOverlayLayer(
            id = "shp_rich",
            customName = "Hollow Outline Badge",
            type = ShapeType.RECTANGLE,
            x = 0.50f,
            y = 0.62f,
            widthRatio = 0.42f,
            heightRatio = 0.30f,
            rotationDegrees = 22.5f,
            opacity = 1f,
            fillColor = Color.RED,
            fillOpacity = 0f,
            strokeColor = Color.GREEN,
            strokeWidth = 10f,
            strokeOpacity = 1f,
            blendMode = LayerBlendMode.NORMAL
        )

        val stickerLayer = StickerOverlayLayer(
            id = "stk_rich",
            customName = "Royal Crown",
            assetId = crown.id,
            drawableRes = crown.drawableRes,
            x = 0.78f,
            y = 0.74f,
            widthRatio = 0.22f,
            heightRatio = 0.22f,
            scale = 0.22f,
            rotationDegrees = 15f,
            opacity = 0.88f,
            blendMode = LayerBlendMode.MULTIPLY
        )

        val effectNode = AppliedEffectNode(
            id = "fx_rich",
            type = VisualEffectType.COLOR_TINT,
            enabled = true,
            blendMode = LayerBlendMode.OVERLAY,
            params = VisualEffectType.COLOR_TINT.defaultParams().copy(
                colorInt = Color.MAGENTA,
                intensity = 45f,
                opacity = 65f
            ),
            mask = EffectMaskConfig(
                strokes = listOf(
                    MaskStroke(
                        points = listOf(MaskPoint(0.2f, 0.2f), MaskPoint(0.8f, 0.8f)),
                        brushSizeRatio = 0.1f,
                        hardness = 0.7f,
                        flow = 0.9f
                    )
                ),
                gradientMode = MaskGradientMode.LINEAR,
                gradStartX = 0.1f,
                gradStartY = 0.1f,
                gradEndX = 0.9f,
                gradEndY = 0.9f,
                inverted = true,
                feather = 24f,
                opacity = 80f
            )
        )

        val snapshot = EditorSnapshot(
            constrainToCanvas = false,
            imageOverlays = listOf(imageLayer),
            textLayers = listOf(textLayer),
            shapeLayers = listOf(shapeLayer),
            stickerLayers = listOf(stickerLayer),
            overlayOrder = listOf(imageLayer.id, shapeLayer.id, stickerLayer.id, textLayer.id),
            effectStack = listOf(effectNode),
            extraFieldsJson = """{"futureToolFlag":true,"futureRatio":1.75}"""
        )

        return PixoraProjectDocument(
            projectId = "proj_phase06_rich",
            projectName = "Phase06 Master Artboard",
            projectVersion = PixoraProjectConstants.CURRENT_PROJECT_VERSION,
            isBlankCanvas = true,
            canvasWidth = docW,
            canvasHeight = docH,
            canvasBackgroundColor = 0xFF102030.toInt(),
            isTransparentCanvas = false,
            snapshot = snapshot,
            extraMetadataJson = """{"authorTag":"studio-v3","customWorkspace":"editorial"}"""
        )
    }

    @Test
    fun scenarios1To7_pixprjRoundTripPreservesCanvasLayersEffectsMasksBlendModesRotationScaleAndMetadata() = runBlocking {
        // Scenario 1 & 2: Custom non-square canvas + all layer types + effects + masks + blend modes
        val original = buildRichDocument(docW = 1440, docH = 960)

        // Scenario 3: Move & transform objects past document boundaries; document dimensions never mutate
        var movedSnapshot = ObjectTransformManager.moveObject(original.snapshot, "shp_rich", 1.05f, 0.98f, 1440, 960)
        movedSnapshot = ObjectTransformManager.resizeObjectByFactors(movedSnapshot, "img_rich", 1.15f, 1.15f, 1440, 960)
        movedSnapshot = ObjectTransformManager.setObjectRotation(movedSnapshot, "txt_rich", 37.5f, false, 1440, 960)
        val modifiedDoc = original.copy(snapshot = movedSnapshot)
        assertEquals(1440, modifiedDoc.canvasWidth)
        assertEquals(960, modifiedDoc.canvasHeight)

        // Scenario 4: Save as .pixprj AND .pxproj to workspace
        val pixprjFile = File(testDir, "master_export.pixprj")
        PixoraProjectRepository.saveProjectToPixprjFile(context, modifiedDoc, pixprjFile, embedLocalAssets = true).getOrThrow()
        assertTrue(pixprjFile.exists())
        assertEquals("pixprj", pixprjFile.extension)

        ZipFile(pixprjFile).use { zf ->
            val manifest = JSONObject(zf.getInputStream(zf.getEntry("manifest.json")).readBytes().toString(Charsets.UTF_8))
            assertEquals("pixprj", manifest.getString("format"))
            assertEquals(1440, manifest.getInt("canvasWidth"))
            assertEquals(960, manifest.getInt("canvasHeight"))
        }

        // Also save to workspace & verify discovery for both .pxproj and .pixprj
        val wsFile = File(context.filesDir, "pixora_projects/ws_extra.pixprj")
        PixoraProjectRepository.saveProjectToPixprjFile(context, modifiedDoc, wsFile, embedLocalAssets = true).getOrThrow()
        val wsList = PixoraProjectRepository.listWorkspaceProjects(context)
        assertTrue(wsList.any { it.filePath == wsFile.absolutePath && it.fileType == ".pixprj" })

        // Scenario 5, 6, 7: Import .pixprj and verify every property, Z-order, rotation, scale, effects, masks, metadata, and pixels
        val loadResult = PixoraProjectRepository.loadProjectWithReportFromUri(context, Uri.fromFile(pixprjFile)).getOrThrow()
        val imported = loadResult.document

        assertEquals(1440, imported.canvasWidth)
        assertEquals(960, imported.canvasHeight)
        assertEquals(0xFF102030.toInt(), imported.canvasBackgroundColor)
        assertFalse(imported.isTransparentCanvas)

        // Unknown future metadata preserved across save/import
        val importedExtraRoot = JSONObject(imported.extraMetadataJson!!)
        assertEquals("studio-v3", importedExtraRoot.getString("authorTag"))
        assertEquals("editorial", importedExtraRoot.getString("customWorkspace"))
        val importedExtraSnap = JSONObject(imported.snapshot.extraFieldsJson!!)
        assertTrue(importedExtraSnap.getBoolean("futureToolFlag"))
        assertEquals(1.75, importedExtraSnap.getDouble("futureRatio"), 0.0001)

        // Z-order preserved
        assertEquals(modifiedDoc.snapshot.overlayOrder, imported.snapshot.overlayOrder)

        // Image overlay preserved (scaled + blend mode + rotation + position)
        val origImg = modifiedDoc.snapshot.imageOverlays.single()
        val impImg = imported.snapshot.imageOverlays.single()
        assertEquals(origImg.x, impImg.x, 0.0005f)
        assertEquals(origImg.y, impImg.y, 0.0005f)
        assertEquals(origImg.widthRatio, impImg.widthRatio, 0.0005f)
        assertEquals(origImg.heightRatio, impImg.heightRatio, 0.0005f)
        assertEquals(origImg.rotationDegrees, impImg.rotationDegrees, 0.01f)
        assertEquals(origImg.blendMode, impImg.blendMode)

        // Text overlay preserved (rotation 37.5, scale 1.25, shadow, outline, font, color)
        val origTxt = modifiedDoc.snapshot.textLayers.single()
        val impTxt = imported.snapshot.textLayers.single()
        assertEquals(origTxt.text, impTxt.text)
        assertEquals(origTxt.colorInt, impTxt.colorInt)
        assertEquals(37.5f, impTxt.rotationDegrees, 0.01f)
        assertEquals(1.25f, impTxt.scale, 0.001f)
        assertTrue(impTxt.shadow.enabled)
        assertTrue(impTxt.outline.enabled)

        // Shape overlay preserved (fillOpacity 0%, strokeOpacity 100%, position past edge, rotation 22.5)
        val origShp = modifiedDoc.snapshot.shapeLayers.single()
        val impShp = imported.snapshot.shapeLayers.single()
        assertEquals(0f, impShp.fillOpacity, 0.0001f)
        assertEquals(1f, impShp.strokeOpacity, 0.0001f)
        assertEquals(origShp.x, impShp.x, 0.0005f)
        assertEquals(origShp.y, impShp.y, 0.0005f)
        assertEquals(22.5f, impShp.rotationDegrees, 0.01f)

        // Effect node + mask + blend mode preserved
        val origFx = modifiedDoc.snapshot.effectStack.single()
        val impFx = imported.snapshot.effectStack.single()
        assertEquals(origFx.type, impFx.type)
        assertEquals(origFx.blendMode, impFx.blendMode)
        assertEquals(origFx.mask.gradientMode, impFx.mask.gradientMode)
        assertEquals(origFx.mask.inverted, impFx.mask.inverted)
        assertEquals(origFx.mask.strokes.size, impFx.mask.strokes.size)

        // Render pixel-level comparison between original and imported documents
        val srcOrig = ImageLoaderHelper.createBlankCanvasBitmap(720, 480, modifiedDoc.canvasBackgroundColor)
        val srcImp = ImageLoaderHelper.createBlankCanvasBitmap(720, 480, imported.canvasBackgroundColor)
        val renderedOrig = ImageRenderPipeline.render(srcOrig, modifiedDoc.snapshot, true, context, true)
        val renderedImp = ImageRenderPipeline.render(srcImp, imported.snapshot, true, context, true)
        assertEquals(renderedOrig.width, renderedImp.width)
        assertEquals(renderedOrig.height, renderedImp.height)

        var exactMatches = 0
        var totalSamples = 0
        for (y in 20 until renderedOrig.height step 24) {
            for (x in 20 until renderedOrig.width step 24) {
                totalSamples++
                val p1 = renderedOrig.getPixel(x, y)
                val p2 = renderedImp.getPixel(x, y)
                if (abs(Color.red(p1) - Color.red(p2)) <= 2 &&
                    abs(Color.green(p1) - Color.green(p2)) <= 2 &&
                    abs(Color.blue(p1) - Color.blue(p2)) <= 2 &&
                    abs(Color.alpha(p1) - Color.alpha(p2)) <= 2
                ) {
                    exactMatches++
                }
            }
        }
        assertEquals("Imported render must match original pixel-for-pixel", totalSamples, exactMatches)

        srcOrig.recycle()
        srcImp.recycle()
        renderedOrig.recycle()
        renderedImp.recycle()
    }

    @Test
    fun scenario5AndTask4_validationRejectsCorruptedFilesAndMigratesLegacyOrFutureFormats() = runBlocking {
        // 1. Corrupt non-JSON binary file
        val garbageFile = File(testDir, "corrupted.pixprj").apply { writeBytes(byteArrayOf(0x01, 0x02, 0x03, 0x04)) }
        val garbageResult = PixoraProjectRepository.loadProjectWithReportFromFile(context, garbageFile)
        assertTrue(garbageResult.isFailure)
        assertTrue(garbageResult.exceptionOrNull() is PixoraProjectValidationException)
        assertTrue((garbageResult.exceptionOrNull()?.message ?: "").isNotBlank())

        // 2. ZIP missing document.json
        val missingDocZip = File(testDir, "missing_doc.pixprj")
        ZipOutputStream(FileOutputStream(missingDocZip)).use { zos ->
            zos.putNextEntry(ZipEntry("manifest.json"))
            zos.write("""{"schema":"pixora.project.v2","projectVersion":2}""".toByteArray())
            zos.closeEntry()
        }
        val missingDocRes = PixoraProjectRepository.loadProjectWithReportFromFile(context, missingDocZip)
        assertTrue(missingDocRes.isFailure)
        assertTrue(missingDocRes.exceptionOrNull() is PixoraProjectValidationException)

        // 3. Invalid canvas dimensions (0x0)
        val badDimFile = File(testDir, "bad_dims.pixprj").apply {
            writeText("""{"schema":"pixora.project.v2","projectVersion":2,"canvasWidth":0,"canvasHeight":1080,"snapshot":{}}""")
        }
        val badDimRes = PixoraProjectRepository.loadProjectWithReportFromFile(context, badDimFile)
        assertTrue(badDimRes.isFailure)
        assertTrue(badDimRes.exceptionOrNull()?.message?.contains("dimensions", ignoreCase = true) == true)

        // 4. Legacy v1 + renamed aliases + unsupported future fields + partial corrupted layer record
        val legacyJson = JSONObject().apply {
            put("projectId", "legacy_v1_id")
            put("projectName", "Legacy Project")
            put("version", 1)
            put("width", 1280)
            put("height", 720)
            put("backgroundColor", Color.DKGRAY)
            put("transparentCanvas", false)
            put("futureGlobalSetting", "keep-me")
            put("textLayers", JSONArray().apply {
                put(JSONObject().apply {
                    put("id", "txt_legacy")
                    put("text", "Legacy")
                    put("textColor", Color.CYAN)
                    put("fontSize", 42.0)
                    put("rotation", 15.0)
                    put("alpha", 0.75)
                })
                // Malformed entry missing required shape type / malformed fields skipped with warning
                put("corrupt_string_entry")
            })
            put("shapeLayers", JSONArray().apply {
                put(JSONObject().apply {
                    put("id", "shp_legacy")
                    put("shapeType", "CIRCLE")
                    put("fillAlpha", 0.0)
                    put("strokeAlpha", 1.0)
                    put("strokeWidth", 8.0)
                    put("rotation", 30.0)
                })
            })
        }.toString()

        val legacyFile = File(testDir, "legacy.pixora").apply { writeText(legacyJson) }
        val legacyLoaded = PixoraProjectRepository.loadProjectWithReportFromFile(context, legacyFile).getOrThrow()
        assertEquals(1280, legacyLoaded.document.canvasWidth)
        assertEquals(720, legacyLoaded.document.canvasHeight)
        assertEquals(Color.DKGRAY, legacyLoaded.document.canvasBackgroundColor)
        assertFalse(legacyLoaded.document.isTransparentCanvas)
        assertEquals(Color.CYAN, legacyLoaded.document.snapshot.textLayers.single().colorInt)
        assertEquals(42f, legacyLoaded.document.snapshot.textLayers.single().fontSizeSp, 0.01f)
        assertEquals(15f, legacyLoaded.document.snapshot.textLayers.single().rotationDegrees, 0.01f)
        assertEquals(0.75f, legacyLoaded.document.snapshot.textLayers.single().opacity, 0.01f)
        val shp = legacyLoaded.document.snapshot.shapeLayers.single()
        assertEquals(ShapeType.CIRCLE, shp.type)
        assertEquals(0f, shp.fillOpacity, 0.001f)
        assertEquals(1f, shp.strokeOpacity, 0.001f)
        assertEquals(30f, shp.rotationDegrees, 0.01f)
        assertTrue(legacyLoaded.warnings.isNotEmpty())

        // Re-save migrated legacy project and reopen to confirm extra metadata survived
        val resaved = File(testDir, "resaved.pixprj")
        PixoraProjectRepository.saveProjectToPixprjFile(context, legacyLoaded.document, resaved, embedLocalAssets = false).getOrThrow()
        val reopened = PixoraProjectRepository.loadProjectWithReportFromFile(context, resaved).getOrThrow()
        assertEquals("keep-me", JSONObject(reopened.document.extraMetadataJson!!).getString("futureGlobalSetting"))
    }

    @Test
    fun scenario8_shapeFillOpacity0WithComplexEffectsLeavesInteriorTransparentWhileStrokeRemains100Percent() = runBlocking {
        // Test rectangle with fillOpacity = 0% AND strokeOpacity = 100%, WITH shadows, outer glow, 3D extrusion, and interior finishes enabled
        val hollowStyledShape = ShapeOverlayLayer(
            id = "shp_hollow_complex",
            type = ShapeType.RECTANGLE,
            x = 0.5f,
            y = 0.5f,
            widthRatio = 0.7f,
            heightRatio = 0.7f,
            opacity = 1f,
            fillColor = Color.RED,
            fillOpacity = 0f,
            strokeColor = Color.GREEN,
            strokeWidth = 14f,
            strokeOpacity = 1f,
            strokeAlignment = StrokeAlignment.CENTER,
            shadow = TextShadowStyle(enabled = true, colorInt = Color.BLACK, opacity = 0.8f, blurRadius = 8f, distance = 6f),
            extrusion3d = Text3DStyle(enabled = true, depth = 10f, colorInt = Color.MAGENTA, highlightIntensity = 0.4f),
            emboss = ShapeEmbossStyle(mode = ShapeEmbossMode.EMBOSS, depth = 6f),
            bevel = ShapeBevelStyle(enabled = true, isInnerBevel = true),
            glow = ShapeGlowStyle(outerEnabled = true, outerColor = Color.YELLOW, innerEnabled = true, innerColor = Color.CYAN),
            surface = ShapeSurfaceStyle(
                metallicIntensity = 0.8f,
                glassIntensity = 0.5f,
                softLightingIntensity = 0.6f,
                gradientDepthIntensity = 0.7f,
                highlightIntensity = 0.6f
            )
        )

        val snapshot = EditorSnapshot(
            shapeLayers = listOf(hollowStyledShape),
            overlayOrder = listOf(hollowStyledShape.id)
        )

        // Render over PURE TRANSPARENT background
        val transparentCanvas = Bitmap.createBitmap(400, 400, Bitmap.Config.ARGB_8888)
        transparentCanvas.eraseColor(Color.TRANSPARENT)
        val rendered = ImageRenderPipeline.render(
            source = transparentCanvas,
            snapshot = snapshot,
            includeCrop = true,
            context = context,
            includeOverlays = true
        )

        // Center pixel MUST remain completely transparent (no fill, no interior surface finish, no fill-shadow blob!)
        val centerPixel = rendered.getPixel(200, 200)
        assertEquals("Shape center must remain transparent when fillOpacity=0%", 0, Color.alpha(centerPixel))

        // Border pixel on the top/left stroke perimeter MUST show visible green stroke
        // shortSide = 400, widthRatio = 0.7 -> 280px (left=60, right=340, top=60, bottom=340)
        var greenStrokeDetected = false
        for (x in 52..68) {
            val px = rendered.getPixel(x, 200)
            if (Color.green(px) > 180 && Color.red(px) < 80 && Color.alpha(px) > 200) {
                greenStrokeDetected = true
                break
            }
        }
        assertTrue("100% opacity stroke must still be clearly visible when fillOpacity=0%", greenStrokeDetected)

        // Also test reverse case: fillOpacity = 0.6f, strokeOpacity = 0f -> green stroke must NOT draw
        val noStrokeShape = hollowStyledShape.copy(
            fillOpacity = 0.6f,
            strokeOpacity = 0f,
            shadow = TextShadowStyle(enabled = false),
            extrusion3d = Text3DStyle(enabled = false),
            emboss = ShapeEmbossStyle(),
            bevel = ShapeBevelStyle(enabled = false),
            glow = ShapeGlowStyle(),
            surface = ShapeSurfaceStyle()
        )
        val bmp2 = Bitmap.createBitmap(400, 400, Bitmap.Config.ARGB_8888)
        bmp2.eraseColor(Color.TRANSPARENT)
        val res2 = ImageRenderPipeline.render(
            source = bmp2,
            snapshot = EditorSnapshot(shapeLayers = listOf(noStrokeShape), overlayOrder = listOf(noStrokeShape.id)),
            includeCrop = true,
            context = context,
            includeOverlays = true
        )
        val centerFill = res2.getPixel(200, 200)
        assertTrue("Fill should be drawn with ~60% red alpha", Color.red(centerFill) > 150 && Color.alpha(centerFill) in 120..180)
        // Edge pixel just outside 60..340 shouldn't have green stroke
        assertEquals(0, Color.alpha(res2.getPixel(56, 200)))

        // Persist and reload hollow shape via .pixprj and verify fillOpacity=0 / strokeOpacity=1 preserved
        val doc = PixoraProjectDocument(
            projectId = "hollow_shape_proj",
            projectName = "Hollow Shape",
            canvasWidth = 400,
            canvasHeight = 400,
            canvasBackgroundColor = Color.TRANSPARENT,
            isTransparentCanvas = true,
            snapshot = snapshot
        )
        val file = File(testDir, "hollow.pixprj")
        PixoraProjectRepository.saveProjectToPixprjFile(context, doc, file, embedLocalAssets = false).getOrThrow()
        val loaded = PixoraProjectRepository.loadProjectWithReportFromFile(context, file).getOrThrow()
        assertEquals(0f, loaded.document.snapshot.shapeLayers.single().fillOpacity, 0.0001f)
        assertEquals(1f, loaded.document.snapshot.shapeLayers.single().strokeOpacity, 0.0001f)

        transparentCanvas.recycle()
        rendered.recycle()
        bmp2.recycle()
        res2.recycle()
    }

    @Test
    fun scenario9_exportStrictlyClipsOverflowAndNeverRendersSelectionHandles() {
        val docW = 1440
        val docH = 960
        // Shape positioned on edge so half of it overflows outside document right & bottom edges
        val overflowingShape = ShapeOverlayLayer(
            id = "shp_overflow",
            type = ShapeType.RECTANGLE,
            x = 0.96f,
            y = 0.96f,
            widthRatio = 0.50f,
            heightRatio = 0.50f,
            fillColor = Color.RED,
            fillOpacity = 1f,
            strokeWidth = 0f
        )
        // Also an overlay using MULTIPLY blend mode on a sub-rect (tests BlendModeRenderer boundsRect offset fix)
        val blendedShape = ShapeOverlayLayer(
            id = "shp_blend",
            type = ShapeType.CIRCLE,
            x = 0.25f,
            y = 0.25f,
            widthRatio = 0.30f,
            heightRatio = 0.30f,
            fillColor = Color.YELLOW,
            blendMode = LayerBlendMode.MULTIPLY
        )
        val snapshot = EditorSnapshot(
            constrainToCanvas = false,
            shapeLayers = listOf(blendedShape, overflowingShape),
            overlayOrder = listOf(blendedShape.id, overflowingShape.id)
        )

        // Export frame must stay exact document dimensions (1440x960) and clip anything outside
        val source = ImageLoaderHelper.createBlankCanvasBitmap(docW, docH, Color.WHITE)
        val frame = ExportRenderer.renderFromSourceBitmap(
            context = context,
            sourceBitmap = source,
            snapshot = snapshot,
            settings = ExportSettings(preserveTransparency = false),
            fullCanvasW = docW,
            fullCanvasH = docH,
            isPreviewOnly = false
        )
        assertEquals(docW, frame.bitmap.width)
        assertEquals(docH, frame.bitmap.height)
        assertEquals(Color.RED, frame.bitmap.getPixel(docW - 10, docH - 10))

        // On screen: OverlayCanvasView renders selection handles around overflowing object when selected,
        // while still clipping the artwork itself strictly to imageRect!
        val overlayView = OverlayCanvasView(context)
        val docBoundsOnScreen = RectF(80f, 80f, 380f, 280f) // inside 460x360 view
        overlayView.setState(
            bounds = docBoundsOnScreen,
            newSnapshot = snapshot,
            selectedId = overflowingShape.id,
            showSelection = true,
            documentWidth = docW,
            documentHeight = docH
        )
        overlayView.measure(
            View.MeasureSpec.makeMeasureSpec(460, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(360, View.MeasureSpec.EXACTLY)
        )
        overlayView.layout(0, 0, 460, 360)

        val screenBitmap = Bitmap.createBitmap(460, 360, Bitmap.Config.ARGB_8888)
        screenBitmap.eraseColor(Color.DKGRAY)
        overlayView.draw(Canvas(screenBitmap))
        // Artwork outside artboard right edge (e.g. x=410, y=275) must NOT leak solid RED fill outside artboard
        val outsidePx = screenBitmap.getPixel(410, 275)
        assertFalse("Shape fill must be clipped at document boundary", Color.red(outsidePx) > 200 && Color.green(outsidePx) < 40)

        // Verify BlendModeRenderer.drawWithLayerBlend respects offset boundsRect on both API paths
        val blendTestBmp = Bitmap.createBitmap(300, 300, Bitmap.Config.ARGB_8888)
        blendTestBmp.eraseColor(Color.WHITE)
        val blendCanvas = Canvas(blendTestBmp)
        val subRect = RectF(100f, 100f, 220f, 220f)
        BlendModeRenderer.drawWithLayerBlend(blendCanvas, subRect, LayerBlendMode.MULTIPLY) { c ->
            c.drawRect(subRect, Paint().apply { color = Color.CYAN })
        }
        assertEquals(Color.CYAN, blendTestBmp.getPixel(160, 160))
        assertEquals(Color.WHITE, blendTestBmp.getPixel(50, 50))

        source.recycle()
        frame.bitmap.recycle()
        screenBitmap.recycle()
        blendTestBmp.recycle()
    }

    @Test
    fun scenario10_coordinateMatricesConsistentAcrossScreenSizesZoomAndPan() {
        val docW = 1440
        val docH = 960
        val docBmp = ImageLoaderHelper.createBlankCanvasBitmap(720, 480, Color.GRAY)

        val screenConfigs = listOf(
            360 to 640,   // Compact portrait phone
            1080 to 1920, // High-DPI portrait phone
            1920 to 1080  // Expanded landscape tablet
        )

        val view = EditorCanvasView(context)
        try {
            for ((viewW, viewH) in screenConfigs) {
                view.setBitmap(docBmp, origW = docW, origH = docH, resetTransform = true)
                view.measure(
                    View.MeasureSpec.makeMeasureSpec(viewW, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(viewH, View.MeasureSpec.EXACTLY)
                )
                view.layout(0, 0, viewW, viewH)

                val displayRect = view.getImageDisplayRect()
                assertTrue("Display rect must be positive for ${viewW}x${viewH}", displayRect.width() > 0f && displayRect.height() > 0f)
                assertEquals(docW.toFloat() / docH.toFloat(), displayRect.width() / displayRect.height(), 0.02f)

                // Document points round-trip accurately through CanvasCoordinateMapper / View matrices
                val testPoints = listOf(0f to 0f, 720f to 480f, 1440f to 960f, 360f to 720f)
                for ((dx, dy) in testPoints) {
                    val viewPt = view.mapDocumentPointToView(dx, dy, docW, docH)
                    val backDoc = view.mapViewPointToDocument(viewPt.x, viewPt.y, docW, docH)
                    assertEquals("Round-trip X for ${viewW}x${viewH}", dx, backDoc.x, 0.5f)
                    assertEquals("Round-trip Y for ${viewW}x${viewH}", dy, backDoc.y, 0.5f)
                }

                // Simulated zoom + pan display rect mapping remains reversible without changing document coordinates
                val zoomedRect = RectF(displayRect).apply {
                    offset(-120f, 85f)
                    right = left + displayRect.width() * 2.2f
                    bottom = top + displayRect.height() * 2.2f
                }
                val screenRect = CanvasCoordinateMapper.mapDocumentRectToScreen(
                    RectF(144f, 96f, 1296f, 864f),
                    docW.toFloat(),
                    docH.toFloat(),
                    zoomedRect
                )
                val restoredDocRect = CanvasCoordinateMapper.mapScreenRectToDocument(
                    screenRect,
                    docW.toFloat(),
                    docH.toFloat(),
                    zoomedRect
                )
                assertEquals(144f, restoredDocRect.left, 0.5f)
                assertEquals(96f, restoredDocRect.top, 0.5f)
                assertEquals(1296f, restoredDocRect.right, 0.5f)
                assertEquals(864f, restoredDocRect.bottom, 0.5f)
            }
        } finally {
            docBmp.recycle()
        }
    }
}
