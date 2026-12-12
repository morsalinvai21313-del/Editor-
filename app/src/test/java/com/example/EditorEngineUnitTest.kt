package com.example

import android.graphics.Color
import com.example.data.StickerCatalog
import com.example.engine.ColorStudioManager
import com.example.engine.EditorHistoryManager
import com.example.engine.EditorSessionManager
import com.example.engine.FontFilterTab
import com.example.engine.FontManager
import com.example.engine.ImageTransformManager
import com.example.model.AdjustmentState
import com.example.model.AdjustmentType
import com.example.model.BackgroundGradientPreset
import com.example.model.BackgroundMode
import com.example.model.BackgroundState
import com.example.model.CropAspectRatio
import com.example.model.EditorLayerItem
import com.example.model.EditorSnapshot
import com.example.model.EditorToolType
import com.example.model.EffectType
import com.example.model.EffectsState
import com.example.model.FilterPreset
import com.example.model.FilterState
import com.example.model.MergedOverlayLayer
import com.example.model.NormalizedRect
import com.example.model.ShapeCategory
import com.example.model.ShapeOverlayLayer
import com.example.model.ShapeType
import com.example.model.StickerOverlayLayer
import com.example.model.StrokeStyleMode
import com.example.model.Text3DStyle
import com.example.model.TextAlignOption
import com.example.model.TextBackgroundShape
import com.example.model.TextBackgroundStyle
import com.example.model.TextCurveMode
import com.example.model.TextCurveStyle
import com.example.model.TextEmbossMode
import com.example.model.TextEmbossStyle
import com.example.model.TextGlowStyle
import com.example.model.TextGradientConfig
import com.example.model.TextOutlineStyle
import com.example.model.TextOverlayLayer
import com.example.model.TextShadowStyle
import com.example.model.TransformState
import com.example.ui.editor.EditorActivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EditorEngineUnitTest {

    @Test
    fun historyManager_sharedUndoRedoAcrossAllTools_worksCorrectly() {
        val history = EditorHistoryManager(maxHistory = 20)
        val s0 = EditorSnapshot()
        val sCrop = s0.copy(
            transform = TransformState(
                rotationDegrees = 90,
                flipHorizontal = true,
                cropRect = NormalizedRect(0.1f, 0.1f, 0.9f, 0.9f),
                aspectRatio = CropAspectRatio.RATIO_1_1
            )
        )
        val sAdj = sCrop.copy(adjustments = AdjustmentState(brightness = 25f, contrast = 15f))
        val sFilter = sAdj.copy(filter = FilterState(preset = FilterPreset.WARM, intensity = 80f))
        val textLayer = TextOverlayLayer(id = "t1", text = "Pixora", colorInt = Color.WHITE)
        val shapeLayer = ShapeOverlayLayer(id = "sh1", type = ShapeType.STAR)
        val stickerLayer = StickerOverlayLayer(
            id = "st1",
            drawableRes = R.drawable.sticker_sparkle,
            labelRes = R.string.sticker_sparkle
        )
        val sOverlay = sFilter.copy(
            textLayers = listOf(textLayer),
            shapeLayers = listOf(shapeLayer),
            stickerLayers = listOf(stickerLayer),
            overlayOrder = listOf("sh1", "t1", "st1")
        )

        assertFalse(history.canUndo())
        assertFalse(history.canRedo())

        history.recordState(s0, sCrop)
        history.recordState(sCrop, sAdj)
        history.recordState(sAdj, sFilter)
        history.recordState(sFilter, sOverlay)

        assertTrue(history.canUndo())
        assertEquals(sFilter, history.undo(sOverlay))
        assertEquals(sAdj, history.undo(sFilter))
        assertEquals(sCrop, history.undo(sAdj))
        assertEquals(s0, history.undo(sCrop))
        assertNull(history.undo(s0))

        assertTrue(history.canRedo())
        assertEquals(sCrop, history.redo(s0))
        assertEquals(sAdj, history.redo(sCrop))
        assertEquals(sFilter, history.redo(sAdj))
        assertEquals(sOverlay, history.redo(sFilter))
        assertFalse(history.canRedo())
    }

    @Test
    fun historyManager_clearsRedoBranchOnNewEdit() {
        val history = EditorHistoryManager(maxHistory = 10)
        val s0 = EditorSnapshot()
        val s1 = s0.copy(adjustments = AdjustmentState(brightness = 20f))
        val s2 = s1.copy(effects = EffectsState(blur = 45f))

        history.recordState(s0, s1)
        val back = history.undo(s1)!!
        assertTrue(history.canRedo())

        history.recordState(back, s2)
        assertFalse(history.canRedo())
        assertEquals(s0, history.undo(s2))
    }

    @Test
    fun adjustmentAndEffectsStates_clampValuesAndTrackChanges() {
        val base = EditorSnapshot()
        assertFalse(base.hasChanges())

        val clampedAdj = base.adjustments.withValue(AdjustmentType.BRIGHTNESS, 150f)
        assertEquals(100f, clampedAdj.brightness, 0.001f)
        val clampedSharpness = clampedAdj.withValue(AdjustmentType.SHARPNESS, -20f)
        assertEquals(0f, clampedSharpness.sharpness, 0.001f)

        val clampedEffect = base.effects.withValue(EffectType.GRAIN, 250f)
        assertEquals(100f, clampedEffect.grain, 0.001f)

        assertTrue(base.copy(adjustments = clampedAdj).hasChanges())
        assertTrue(base.copy(effects = clampedEffect).hasChanges())
        assertTrue(base.copy(filter = FilterState(FilterPreset.CINEMATIC, 50f)).hasChanges())
        assertFalse(base.copy(filter = FilterState(FilterPreset.CINEMATIC, 0f)).hasChanges())
    }

    @Test
    fun textShapeStickerMergedAndBackground_buildRealLayerStackAndLocks() {
        val text = TextOverlayLayer(
            id = "text_1",
            customName = "Title",
            text = "Hello",
            colorInt = Color.YELLOW,
            fontSizeSp = 36f,
            isBold = true,
            isItalic = true,
            isUnderline = true,
            letterSpacing = 0.08f,
            lineSpacingMult = 1.25f,
            alignment = TextAlignOption.LEFT,
            isLocked = true
        )
        val shape = ShapeOverlayLayer(
            id = "shape_1",
            customName = "Star Badge",
            type = ShapeType.STAR,
            strokeWidth = 4f,
            strokeStyle = StrokeStyleMode.DASHED
        )
        val sticker = StickerOverlayLayer(
            id = "sticker_1",
            drawableRes = R.drawable.sticker_crown,
            labelRes = R.string.sticker_crown,
            scale = 0.30f,
            rotationDegrees = 15f
        )
        val merged = MergedOverlayLayer(
            id = "merged_1",
            customName = "Merged Overlay",
            bakedPngPath = "/tmp/merged.png"
        )
        val bg = BackgroundState(
            mode = BackgroundMode.GRADIENT,
            gradientPreset = BackgroundGradientPreset.CORAL_SUNSET,
            paddingPercent = 8f
        )

        val snapshot = EditorSnapshot(
            background = bg,
            textLayers = listOf(text),
            shapeLayers = listOf(shape),
            stickerLayers = listOf(sticker),
            mergedLayers = listOf(merged),
            overlayOrder = listOf("merged_1", "text_1", "shape_1", "sticker_1")
        )

        assertTrue(snapshot.hasChanges())
        assertTrue(snapshot.hasOverlays())
        assertTrue(snapshot.isOverlayLocked("text_1"))
        assertFalse(snapshot.isOverlayLocked("shape_1"))

        val layers = snapshot.buildOrderedLayers(width = 1920, height = 1080)
        assertEquals(6, layers.size)
        // Top-most overlay first, down to Main Image, then Background at bottom
        assertTrue(layers[0] is EditorLayerItem.StickerLayer)
        assertTrue(layers[1] is EditorLayerItem.ShapeLayer)
        assertTrue(layers[2] is EditorLayerItem.TextLayer)
        assertTrue(layers[3] is EditorLayerItem.MergedLayer)
        assertTrue(layers[4] is EditorLayerItem.ImageLayer)
        assertTrue(layers[5] is EditorLayerItem.BackgroundLayer)
        assertTrue(layers[2].isLocked)
        assertFalse(layers[1].isLocked)
    }

    @Test
    fun transformDimensions_accountForRotationAndCrop() {
        val full = TransformState()
        assertEquals(4000 to 3000, ImageTransformManager.computeOutputDimensions(4000, 3000, full))

        val rot90 = TransformState(rotationDegrees = 90)
        assertEquals(3000 to 4000, ImageTransformManager.computeOutputDimensions(4000, 3000, rot90))

        val rot180 = TransformState(rotationDegrees = 180)
        assertEquals(4000 to 3000, ImageTransformManager.computeOutputDimensions(4000, 3000, rot180))

        val rot270CropHalf = TransformState(
            rotationDegrees = 270,
            cropRect = NormalizedRect(left = 0.25f, top = 0.25f, right = 0.75f, bottom = 0.75f)
        )
        assertEquals(1500 to 2000, ImageTransformManager.computeOutputDimensions(4000, 3000, rot270CropHalf))
    }

    @Test
    fun stickerCatalog_andToolMapper_provideExpectedAssets() {
        assertEquals(12, StickerCatalog.getStickers().size)
        assertTrue(StickerCatalog.getTextColors().size >= 6)
        assertTrue(StickerCatalog.getSolidBackgroundColors().size >= 6)

        assertEquals(EditorToolType.CROP, EditorActivity.mapToEditorTool("crop"))
        assertEquals(EditorToolType.CROP, EditorActivity.mapToEditorTool("resize"))
        assertEquals(EditorToolType.ADJUST, EditorActivity.mapToEditorTool("enhance"))
        assertEquals(EditorToolType.FILTERS, EditorActivity.mapToEditorTool("filters"))
        assertEquals(EditorToolType.EFFECTS, EditorActivity.mapToEditorTool("effects"))
        assertEquals(EditorToolType.BLUR, EditorActivity.mapToEditorTool("blur_bg"))
        assertEquals(EditorToolType.TEXT, EditorActivity.mapToEditorTool("text"))
        assertEquals(EditorToolType.SHAPE, EditorActivity.mapToEditorTool("shape"))
        assertEquals(EditorToolType.SHAPE, EditorActivity.mapToEditorTool("shapes"))
        assertEquals(EditorToolType.STICKERS, EditorActivity.mapToEditorTool("stickers"))
        assertEquals(EditorToolType.BACKGROUND, EditorActivity.mapToEditorTool("remove_bg"))
        assertEquals(EditorToolType.LAYERS, EditorActivity.mapToEditorTool("layers"))
        assertNull(EditorSessionManager.getActiveDocument())
    }

    @Test
    fun colorStudioManager_handlesHexHsvPaletteAndGradients() {
        val coral = 0xFFFF525A.toInt()
        assertEquals(coral, ColorStudioManager.parseHexColor("#FF525A"))
        assertEquals(coral, ColorStudioManager.parseHexColor("FFFF525A"))
        assertEquals("#FF525A", ColorStudioManager.formatHexColor(coral, includeAlpha = false))
        assertEquals("#FFFF525A", ColorStudioManager.formatHexColor(coral, includeAlpha = true))
        assertNull(ColorStudioManager.parseHexColor("#123"))

        val hsv = ColorStudioManager.rgbToHsv(coral)
        val roundTrip = ColorStudioManager.hsvToColorInt(hsv[0], hsv[1], hsv[2], alphaByte = 255)
        assertTrue(kotlin.math.abs(ColorStudioManager.red(roundTrip) - ColorStudioManager.red(coral)) <= 2)
        assertTrue(kotlin.math.abs(ColorStudioManager.green(roundTrip) - ColorStudioManager.green(coral)) <= 2)
        assertTrue(kotlin.math.abs(ColorStudioManager.blue(roundTrip) - ColorStudioManager.blue(coral)) <= 2)

        val semi = ColorStudioManager.withAlpha(coral, 0.5f)
        assertTrue(ColorStudioManager.alpha(semi) in 127..128)

        ColorStudioManager.recordRecentColor(null, 0xFF4FC3F7.toInt())
        assertEquals(0xFF4FC3F7.toInt(), ColorStudioManager.getRecentColors().first())

        ColorStudioManager.saveColorToPalette(null, 0xFF00E5FF.toInt())
        assertEquals(0xFF00E5FF.toInt(), ColorStudioManager.getSavedColors().first())

        val grad = TextGradientConfig(
            enabled = true,
            isRadial = true,
            colors = listOf(0xFFFF0000.toInt(), 0xFF00FF00.toInt(), 0xFF0000FF.toInt()),
            stops = listOf(0f, 0.6f, 1f),
            angleDegrees = 135f
        )
        ColorStudioManager.saveGradient(null, grad)
        assertEquals(grad, ColorStudioManager.getSavedGradients().first())
        assertEquals(3, grad.normalizedColors().size)
        val normStops = grad.normalizedStops(3)
        assertNotNull(normStops)
        assertEquals(0.6f, normStops!![1], 0.001f)
    }

    @Test
    fun fontManager_andTextModels_coverSearchFiltersAndAllEffects() {
        val all = FontManager.getAllFonts(null)
        assertEquals(10, all.size)

        FontManager.recordRecent(null, "sys_mono")
        assertEquals("sys_mono", FontManager.getRecentIds().first())

        val wasFav = FontManager.isFavorite("sys_mono")
        FontManager.toggleFavorite(null, "sys_mono")
        assertEquals(!wasFav, FontManager.isFavorite("sys_mono"))
        FontManager.toggleFavorite(null, "sys_mono")

        val searchResults = FontManager.filterFonts(all, "serif", FontFilterTab.ALL)
        assertTrue(searchResults.any { it.id == "sys_serif" })
        val recentResults = FontManager.filterFonts(all, "", FontFilterTab.RECENT)
        assertEquals("sys_mono", recentResults.first().id)

        // Verify all 11 background modes (NONE + 10 shapes), 6 emboss modes, 5 curve modes
        assertEquals(11, TextBackgroundShape.values().size)
        assertEquals(6, TextEmbossMode.values().size)
        assertEquals(5, TextCurveMode.values().size)

        val richText = TextOverlayLayer(
            id = "rich_1",
            text = "3D STUDIO",
            background = TextBackgroundStyle(
                shape = TextBackgroundShape.SPEECH_BUBBLE,
                borderStyle = StrokeStyleMode.DOTTED,
                borderWidth = 3f,
                shadowEnabled = true
            ),
            shadow = TextShadowStyle(enabled = true, distance = 8f, angleDegrees = 135f, blurRadius = 12f),
            extrusion3d = Text3DStyle(enabled = true, depth = 16f, perspectiveX = 0.4f, perspectiveY = -0.3f),
            emboss = TextEmbossStyle(mode = TextEmbossMode.BEVEL, depth = 7f, reliefStrength = 0.9f),
            outline = TextOutlineStyle(enabled = true, width = 5f, useGradient = true),
            glow = TextGlowStyle(enabled = true, radius = 18f, isOuterGlow = true, isSoftGlow = true),
            curve = TextCurveStyle(mode = TextCurveMode.WAVE, curvature = 60f, scaleX = 1.2f, scaleY = 0.9f)
        )
        assertEquals(TextBackgroundShape.SPEECH_BUBBLE, richText.background.shape)
        assertEquals(TextEmbossMode.BEVEL, richText.emboss.mode)
        assertEquals(TextCurveMode.WAVE, richText.curve.mode)
    }

    @Test
    fun shapeModels_provideAllCategoriesAndProperties() {
        val allShapes = ShapeType.values().toList()
        assertEquals(27, allShapes.size)
        assertEquals(6, allShapes.count { it.category == ShapeCategory.BASIC })
        assertEquals(6, allShapes.count { it.category == ShapeCategory.GEOMETRIC })
        assertEquals(10, allShapes.count { it.category == ShapeCategory.DECORATIVE })
        assertEquals(5, allShapes.count { it.category == ShapeCategory.LINES })

        val lineShape = ShapeOverlayLayer(id = "line_1", type = ShapeType.LINE_DASHED)
        assertEquals(StrokeStyleMode.DASHED, lineShape.strokeStyle)
        assertTrue(lineShape.strokeWidth > 0f)

        val dottedLine = ShapeOverlayLayer(id = "line_2", type = ShapeType.LINE_DOTTED)
        assertEquals(StrokeStyleMode.DOTTED, dottedLine.strokeStyle)
    }

    @Test
    fun shapeEffects_supportEmbossBevelGlowAndSurfaceStyles() {
        val advanced = ShapeOverlayLayer(
            id = "fx_1",
            type = ShapeType.HEXAGON,
            emboss = com.example.model.ShapeEmbossStyle(
                mode = com.example.model.ShapeEmbossMode.EMBOSS,
                depth = 10f,
                lightDirectionDegrees = 315f,
                lightIntensity = 0.85f,
                reliefStrength = 0.9f
            ),
            bevel = com.example.model.ShapeBevelStyle(
                enabled = true,
                isInnerBevel = false,
                bevelSize = 12f,
                bevelDepth = 8f
            ),
            glow = com.example.model.ShapeGlowStyle(
                outerEnabled = true,
                outerRadius = 20f,
                innerEnabled = true,
                innerRadius = 12f
            ),
            surface = com.example.model.ShapeSurfaceStyle(
                metallicIntensity = 0.7f,
                glassIntensity = 0.35f,
                softLightingIntensity = 0.5f,
                gradientDepthIntensity = 0.6f,
                highlightIntensity = 0.8f
            ),
            extrusion3d = Text3DStyle(enabled = true, depth = 18f, perspectiveX = 12f)
        )
        assertEquals(6, com.example.model.ShapeEmbossMode.entries.size)
        assertEquals(com.example.model.ShapeEmbossMode.EMBOSS, advanced.emboss.mode)
        assertTrue(advanced.bevel.enabled)
        assertFalse(advanced.bevel.isInnerBevel)
        assertTrue(advanced.glow.outerEnabled && advanced.glow.innerEnabled)
        assertEquals(0.7f, advanced.surface.metallicIntensity, 0.001f)
        assertEquals(12f, advanced.extrusion3d.perspectiveX, 0.001f)
    }

    @Test
    fun layerOperationsManager_groupingZOrderLocksAndReorderWorkCleanly() {
        val sh = ShapeOverlayLayer(id = "s1", type = ShapeType.STAR)
        val txt = TextOverlayLayer(id = "t1", text = "Header")
        val img = com.example.model.ImageOverlayLayer(id = "i1", cachedImagePath = "/tmp/a.png")
        val snap = EditorSnapshot(
            shapeLayers = listOf(sh),
            textLayers = listOf(txt),
            imageOverlays = listOf(img),
            overlayOrder = listOf("s1", "t1", "i1")
        )

        // Group two selected overlays
        val (grouped, groupId) = com.example.engine.LayerOperationsManager.groupSelectedLayers(
            snap,
            setOf("s1", "t1"),
            "Hero Group"
        )
        assertNotNull(groupId)
        assertEquals(1, grouped.groups.size)
        assertEquals(2, grouped.getGroupChildIds(groupId!!).size)
        assertEquals(groupId, grouped.getOverlayParentGroupId("s1"))

        // Granular locks
        val posLocked = com.example.engine.LayerOperationsManager.setLockMode(
            grouped,
            "s1",
            com.example.model.LayerLockMode.POSITION
        )
        assertTrue(posLocked.getOverlayLockMode("s1").blocksMove())
        assertFalse(posLocked.getOverlayLockMode("s1").blocksTransform())
        assertFalse(posLocked.getOverlayLockMode("s1").blocksEdit())

        val transformLocked = com.example.engine.LayerOperationsManager.setLockMode(
            grouped,
            "t1",
            com.example.model.LayerLockMode.TRANSFORM
        )
        assertTrue(transformLocked.getOverlayLockMode("t1").blocksMove())
        assertTrue(transformLocked.getOverlayLockMode("t1").blocksTransform())
        assertFalse(transformLocked.getOverlayLockMode("t1").blocksEdit())

        // Group lock inheritance
        val groupAllLocked = com.example.engine.LayerOperationsManager.setLockMode(
            grouped,
            groupId,
            com.example.model.LayerLockMode.ALL
        )
        assertEquals(com.example.model.LayerLockMode.ALL, groupAllLocked.getOverlayLockMode("s1"))

        // Z-order and drag reorder
        val frontMoved = com.example.engine.LayerOperationsManager.moveZOrder(
            snap,
            "s1",
            com.example.engine.LayerZOrderAction.BRING_TO_FRONT
        )
        assertEquals(listOf("t1", "i1", "s1"), frontMoved.effectiveOverlayOrder())

        val reordered = com.example.engine.LayerOperationsManager.reorderFromTopDownUiList(
            snap,
            listOf("t1", "s1", "i1")
        )
        assertEquals(listOf("i1", "s1", "t1"), reordered.effectiveOverlayOrder())

        // Duplicate & Ungroup & Delete
        val (duped, dupGroupId) = com.example.engine.LayerOperationsManager.duplicateById(grouped, groupId)
        assertNotNull(dupGroupId)
        assertEquals(2, duped.groups.size)

        val ungrouped = com.example.engine.LayerOperationsManager.ungroup(grouped, groupId)
        assertEquals(0, ungrouped.groups.size)
        assertNull(ungrouped.getOverlayParentGroupId("s1"))

        val deleted = com.example.engine.LayerOperationsManager.deleteByIds(grouped, setOf(groupId))
        assertEquals(0, deleted.groups.size)
        assertEquals(1, deleted.effectiveOverlayOrder().size)
    }

    @Test
    fun objectTransformAndAlignment_respectAspectRatioLocksAndSmartSnapping() {
        val sh = ShapeOverlayLayer(
            id = "sh1",
            type = ShapeType.RECTANGLE,
            x = 0.49f,
            y = 0.505f,
            widthRatio = 0.30f,
            heightRatio = 0.20f,
            aspectLocked = true
        )
        val snap = EditorSnapshot(
            shapeLayers = listOf(sh),
            overlayOrder = listOf("sh1"),
            snappingEnabled = true
        )

        // Smart snap near canvas center (0.5, 0.5)
        val snapped = com.example.engine.ObjectAlignmentManager.snapPosition(snap, "sh1", 0.492f, 0.506f)
        assertEquals(0.5f, snapped.x, 0.0001f)
        assertEquals(0.5f, snapped.y, 0.0001f)
        assertNotNull(snapped.verticalGuideNormX)
        assertNotNull(snapped.horizontalGuideNormY)

        // Disabled snapping passes raw coordinate through
        val noSnap = snap.copy(snappingEnabled = false)
        val unsnapped = com.example.engine.ObjectAlignmentManager.snapPosition(noSnap, "sh1", 0.492f, 0.506f)
        assertEquals(0.492f, unsnapped.x, 0.0001f)
        assertNull(unsnapped.verticalGuideNormX)

        // Aspect locked resize keeps ratio
        val resizedUniform = com.example.engine.ObjectTransformManager.resizeObjectByFactors(snap, "sh1", 1.2f, 0.8f)
        val shUniform = resizedUniform.findShapeLayer("sh1")!!
        assertEquals(0.36f, shUniform.widthRatio, 0.002f)
        assertEquals(0.24f, shUniform.heightRatio, 0.002f)

        // Free resize changes X and Y independently
        val freeSnap = com.example.engine.ObjectTransformManager.setAspectLocked(snap, "sh1", false)
        val resizedFree = com.example.engine.ObjectTransformManager.resizeObjectByFactors(freeSnap, "sh1", 1.2f, 0.8f)
        val shFree = resizedFree.findShapeLayer("sh1")!!
        assertEquals(0.36f, shFree.widthRatio, 0.002f)
        assertEquals(0.16f, shFree.heightRatio, 0.002f)

        // Lock POSITION blocks movement but allows rotation
        val posLockedSnap = com.example.engine.LayerOperationsManager.setLockMode(
            snap,
            "sh1",
            com.example.model.LayerLockMode.POSITION
        )
        val blockedMove = com.example.engine.ObjectTransformManager.moveObject(posLockedSnap, "sh1", 0.2f, 0.2f)
        assertEquals(0.49f, blockedMove.findShapeLayer("sh1")!!.x, 0.0001f)
        val allowedRotate = com.example.engine.ObjectTransformManager.setObjectRotation(posLockedSnap, "sh1", 45f)
        assertEquals(45f, allowedRotate.findShapeLayer("sh1")!!.rotationDegrees, 0.001f)

        // Alignment to left edge (halfW=0.15 + 0.02 margin = 0.17f) & center canvas
        val leftAligned = com.example.engine.ObjectAlignmentManager.alignObject(
            snap,
            "sh1",
            com.example.engine.ObjectAlignmentAction.ALIGN_LEFT
        )
        assertEquals(0.17f, leftAligned.findShapeLayer("sh1")!!.x, 0.005f)
        val centerAligned = com.example.engine.ObjectAlignmentManager.alignObject(
            leftAligned,
            "sh1",
            com.example.engine.ObjectAlignmentAction.CENTER_CANVAS
        )
        assertEquals(0.5f, centerAligned.findShapeLayer("sh1")!!.x, 0.005f)
        assertEquals(0.5f, centerAligned.findShapeLayer("sh1")!!.y, 0.005f)

        // Shared Undo/Redo after transform & grouping
        val history = EditorHistoryManager(maxHistory = 10)
        history.recordState(snap, allowedRotate)
        assertEquals(snap, history.undo(allowedRotate))
        assertEquals(allowedRotate, history.redo(snap))
    }

    @Test
    fun exportPresetManager_calculatesAllPresetDimensionsFramingAndSizes() {
        val original = com.example.model.ExportSettings(
            resolutionPreset = com.example.model.ExportResolutionPreset.ORIGINAL
        )
        assertEquals(2000 to 1000, com.example.engine.ExportPresetManager.resolveOutputDimensions(2000, 1000, original))

        val sdPortrait = com.example.model.ExportSettings(
            resolutionPreset = com.example.model.ExportResolutionPreset.SD,
            isLandscapeVariant = false,
            aspectPolicy = com.example.model.ExportAspectPolicy.FIT_CANVAS
        )
        assertEquals(700 to 1800, com.example.engine.ExportPresetManager.resolveOutputDimensions(2000, 1000, sdPortrait))

        val uhdLandscape = com.example.model.ExportSettings(
            resolutionPreset = com.example.model.ExportResolutionPreset.ULTRA_HD,
            isLandscapeVariant = true,
            aspectPolicy = com.example.model.ExportAspectPolicy.CROP_TO_FILL
        )
        assertEquals(3840 to 2160, com.example.engine.ExportPresetManager.resolveOutputDimensions(2000, 1000, uhdLandscape))

        val hdPreserve = com.example.model.ExportSettings(
            resolutionPreset = com.example.model.ExportResolutionPreset.HD,
            isLandscapeVariant = false,
            aspectPolicy = com.example.model.ExportAspectPolicy.PRESERVE_ASPECT
        )
        assertEquals(1280 to 640, com.example.engine.ExportPresetManager.resolveOutputDimensions(2000, 1000, hdPreserve))

        val bytesJpgHigh = com.example.engine.ExportPresetManager.estimateFileSizeBytes(
            width = 1920,
            height = 1080,
            format = com.example.model.ExportFormat.JPG,
            quality = 90,
            preserveTransparency = false
        )
        val bytesJpgLow = com.example.engine.ExportPresetManager.estimateFileSizeBytes(
            width = 1920,
            height = 1080,
            format = com.example.model.ExportFormat.JPG,
            quality = 40,
            preserveTransparency = false
        )
        assertTrue(bytesJpgHigh > bytesJpgLow)
        assertTrue(com.example.engine.ExportPresetManager.formatByteSize(bytesJpgHigh).endsWith("KB") ||
            com.example.engine.ExportPresetManager.formatByteSize(bytesJpgHigh).endsWith("MB"))
    }
}


