package com.example.engine

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.util.Base64
import com.example.model.AdjustmentState
import com.example.model.AppliedEffectNode
import com.example.model.BackgroundGradientPreset
import com.example.model.BackgroundMode
import com.example.model.BackgroundState
import com.example.model.CanvasGuide
import com.example.model.CropAspectRatio
import com.example.model.EditorDocument
import com.example.model.EditorSnapshot
import com.example.model.EffectMaskConfig
import com.example.model.EffectParams
import com.example.model.EffectsState
import com.example.model.FilterPreset
import com.example.model.FilterState
import com.example.model.FrameCategory
import com.example.model.GradientType
import com.example.model.GridSettings
import com.example.model.GuideOrientation
import com.example.model.ImageOverlayLayer
import com.example.model.LayerBlendMode
import com.example.model.LayerGroup
import com.example.model.LayerLockMode
import com.example.model.MaskGradientMode
import com.example.model.MaskPoint
import com.example.model.MaskStroke
import com.example.model.MergedOverlayLayer
import com.example.model.NormalizedRect
import com.example.model.OutlinePlacement
import com.example.model.PixoraFontRecord
import com.example.model.PixoraProjectConstants
import com.example.model.PixoraProjectDocument
import com.example.model.PixoraProjectLoadResult
import com.example.model.PixoraProjectSummary
import com.example.model.RulerGuideSettings
import com.example.model.ShapeBevelStyle
import com.example.model.ShapeEmbossMode
import com.example.model.ShapeEmbossStyle
import com.example.model.ShapeGlowStyle
import com.example.model.ShapeOverlayLayer
import com.example.model.ShapeSurfaceStyle
import com.example.model.ShapeType
import com.example.model.SnapSettings
import com.example.model.StickerColorAdjustment
import com.example.model.StickerFormat
import com.example.model.StickerFrameStyle
import com.example.model.StickerOverlayLayer
import com.example.model.StrokeAlignment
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
import com.example.model.TextPathPoint
import com.example.model.TextShadowMode
import com.example.model.TextShadowStyle
import com.example.model.TextStrokeLayer
import com.example.model.TextTransformMode
import com.example.model.TextVerticalAlign
import com.example.model.TransformState
import com.example.model.VectorPathData
import com.example.model.VectorPoint
import com.example.model.VectorPointMode
import com.example.model.VectorSubpath
import com.example.model.VisualEffectType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipException
import java.util.zip.ZipFile
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

class PixoraProjectValidationException(
    message: String,
    cause: Throwable? = null
) : IllegalArgumentException(message, cause)

object PixoraProjectRepository {

    private const val PROJECTS_DIR_NAME = "pixora_projects"
    private const val THUMBS_DIR_NAME = "thumbs"
    private const val RESTORED_ASSETS_DIR = "pixora_restored"
    private const val SHARED_PROJECTS_DIR = "shared_projects"

    private const val ENTRY_MANIFEST = "manifest.json"
    private const val ENTRY_DOCUMENT = "document.json"
    private const val ENTRY_PREVIEW_THUMB = "preview/thumbnail.png"
    private const val DIR_ASSETS = "assets/"
    private const val DIR_FONTS = "fonts/"
    private const val THUMB_MAX_DIM = 480
    private const val MAX_EMBEDDED_ASSET_BYTES = 24L * 1024L * 1024L

    private val KNOWN_ROOT_KEYS = setOf(
        "schema", "format", "projectId", "projectName", "projectVersion", "version",
        "isBlankCanvas", "canvasWidth", "width", "canvasHeight", "height",
        "canvasBackgroundColor", "backgroundColor", "isTransparentCanvas", "transparentCanvas",
        "sourceUriString", "sourceDrawableRes", "cachedSourceFilePath",
        "createdAtMillis", "updatedAtMillis", "fontsUsed", "snapshot",
        "assetEntries", "fontEntries", "embeddedAssets"
    )

    private val KNOWN_SNAPSHOT_KEYS = setOf(
        "transform", "adjustments", "filter", "effects", "effectStack", "background",
        "imageLayerVisible", "imageLayerBlendMode", "imageLayerLockMode", "backgroundLockMode",
        "snappingEnabled", "constrainToCanvas", "flattenedImagePath",
        "guides", "rulerSettings", "gridSettings", "snapSettings",
        "textLayers", "shapeLayers", "stickerLayers", "imageOverlays", "mergedLayers",
        "groups", "overlayOrder"
    )

    private val SNAPSHOT_ARRAY_KEYS = listOf(
        "effectStack", "textLayers", "shapeLayers", "stickerLayers",
        "imageOverlays", "mergedLayers", "groups", "overlayOrder"
    )

    fun fromEditorDocument(
        context: Context?,
        doc: EditorDocument,
        snapshot: EditorSnapshot = doc.snapshot
    ): PixoraProjectDocument {
        val usedFontIds = snapshot.textLayers.map { it.fontId }.distinct()
        val fontMap = FontManager.getAllFonts(context).associateBy { it.id }
        val fontsUsed = usedFontIds.map { fid ->
            val desc = fontMap[fid]
            PixoraFontRecord(
                fontId = fid,
                displayName = desc?.displayName ?: fid,
                sourceType = desc?.sourceType?.name ?: "SYSTEM",
                filePath = desc?.filePath
            )
        }
        val isBgTransparent = snapshot.background.isTransparent()
        val resolvedBgColor = when {
            snapshot.background.mode == BackgroundMode.SOLID ||
                snapshot.background.mode == BackgroundMode.CUSTOM_COLOR -> snapshot.background.solidColor
            isBgTransparent -> Color.TRANSPARENT
            else -> doc.canvasBackgroundColor
        }
        return PixoraProjectDocument(
            projectId = doc.projectId,
            projectName = doc.projectName,
            projectVersion = PixoraProjectConstants.CURRENT_PROJECT_VERSION,
            isBlankCanvas = doc.isBlankProject,
            canvasWidth = doc.originalWidth.coerceAtLeast(1),
            canvasHeight = doc.originalHeight.coerceAtLeast(1),
            canvasBackgroundColor = resolvedBgColor,
            isTransparentCanvas = isBgTransparent,
            sourceUriString = doc.sourceUri?.toString(),
            sourceDrawableRes = doc.sourceDrawableRes,
            cachedSourceFilePath = doc.cachedSourceFilePath,
            snapshot = snapshot,
            fontsUsed = fontsUsed,
            createdAtMillis = doc.createdAtMillis,
            updatedAtMillis = System.currentTimeMillis()
        )
    }

    suspend fun saveProjectToWorkspace(
        context: Context,
        project: PixoraProjectDocument,
        embedLocalAssets: Boolean = true
    ): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            val dir = workspaceDir(context)
            val safeId = sanitizeId(project.projectId)
            val file = File(dir, "$safeId.${PixoraProjectConstants.PROJECT_FILE_EXTENSION}")
            val thumbBytes = writeProjectArchiveToFile(
                context = context,
                project = project,
                targetFile = file,
                embedLocalAssets = embedLocalAssets
            )
            if (thumbBytes != null && thumbBytes.isNotEmpty()) {
                writeCachedWorkspaceThumb(context, safeId, thumbBytes)
            }
            // Clean up legacy .pixora file with the same projectId so workspace lists remain unified
            val legacyFile = File(dir, "$safeId.${PixoraProjectConstants.LEGACY_FILE_EXTENSION}")
            if (legacyFile.exists()) {
                legacyFile.delete()
            }
            file
        }
    }

    suspend fun saveProjectToPixprjFile(
        context: Context,
        project: PixoraProjectDocument,
        targetFile: File,
        embedLocalAssets: Boolean = true
    ): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            val resolvedTarget = if (targetFile.extension.equals(PixoraProjectConstants.PIXPRJ_FILE_EXTENSION, ignoreCase = true)) {
                targetFile
            } else {
                File(
                    targetFile.parentFile ?: context.filesDir,
                    "${targetFile.nameWithoutExtension.ifBlank { sanitizeId(project.projectId) }}.${PixoraProjectConstants.PIXPRJ_FILE_EXTENSION}"
                )
            }
            writeProjectArchiveToFile(
                context = context,
                project = project,
                targetFile = resolvedTarget,
                embedLocalAssets = embedLocalAssets
            )
            resolvedTarget
        }
    }

    suspend fun saveProjectToFile(
        context: Context,
        project: PixoraProjectDocument,
        targetFile: File,
        embedLocalAssets: Boolean = true
    ): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            writeProjectArchiveToFile(
                context = context,
                project = project,
                targetFile = targetFile,
                embedLocalAssets = embedLocalAssets
            )
            targetFile
        }
    }

    suspend fun saveProjectToUri(
        context: Context,
        uri: Uri,
        project: PixoraProjectDocument
    ): Result<Uri> = withContext(Dispatchers.IO) {
        runCatching {
            val workspaceFile = saveProjectToWorkspace(context, project, embedLocalAssets = true).getOrThrow()
            check(workspaceFile.exists() && workspaceFile.length() > 0L) {
                "Verified project archive is missing or empty"
            }
            val copied = context.contentResolver.openOutputStream(uri, "wt")?.use { out ->
                FileInputStream(workspaceFile).use { input ->
                    val n = input.copyTo(out)
                    out.flush()
                    n
                }
            } ?: throw IllegalStateException("Unable to open project destination")
            check(copied > 0L) { "Zero bytes written to project file" }
            uri
        }
    }

    suspend fun prepareShareableProjectFile(
        context: Context,
        project: PixoraProjectDocument
    ): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            val shareDir = File(context.cacheDir, SHARED_PROJECTS_DIR).apply { if (!exists()) mkdirs() }
            val safeName = sanitizeExportFileName(project.projectName).ifBlank { "pixora_project" }
            val shareFile = File(shareDir, "$safeName.${PixoraProjectConstants.PROJECT_FILE_EXTENSION}")
            writePxprojArchiveToFile(
                context = context,
                project = project,
                targetFile = shareFile,
                embedLocalAssets = true
            )
            shareFile
        }
    }

    suspend fun prepareShareableFromWorkspace(
        context: Context,
        workspaceFilePath: String,
        projectName: String
    ): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            val src = File(workspaceFilePath)
            require(src.exists() && src.length() > 0L) { "Project file not found" }
            val shareDir = File(context.cacheDir, SHARED_PROJECTS_DIR).apply { if (!exists()) mkdirs() }
            val safeName = sanitizeExportFileName(projectName).ifBlank { "pixora_project" }
            val outExt = if (src.extension.equals(PixoraProjectConstants.PIXPRJ_FILE_EXTENSION, ignoreCase = true)) {
                PixoraProjectConstants.PIXPRJ_FILE_EXTENSION
            } else {
                PixoraProjectConstants.PROJECT_FILE_EXTENSION
            }
            val dest = File(shareDir, "$safeName.$outExt")
            if (isZipArchive(src)) {
                src.copyTo(dest, overwrite = true)
            } else {
                // Upgrade legacy .pixora on the fly to shareable project archive
                val loaded = loadProjectWithReportFromFile(context, src).getOrThrow()
                writeProjectArchiveToFile(context, loaded.document, dest, embedLocalAssets = true)
            }
            check(dest.exists() && dest.length() > 0L) { "Unable to prepare shareable .$outExt" }
            dest
        }
    }

    suspend fun loadProjectWithReportFromUri(
        context: Context,
        uri: Uri
    ): Result<PixoraProjectLoadResult> = withContext(Dispatchers.IO) {
        runCatching {
            val tempDir = File(context.cacheDir, "pxproj_import_tmp").apply { if (!exists()) mkdirs() }
            val tempFile = File(tempDir, "import_${UUID.randomUUID()}.pixprj")
            try {
                val copied = context.contentResolver.openInputStream(uri)?.use { input ->
                    FileOutputStream(tempFile).use { out ->
                        val n = input.copyTo(out)
                        out.flush()
                        n
                    }
                } ?: throw PixoraProjectValidationException("Unable to read selected project file.")
                if (copied <= 0L || tempFile.length() <= 0L) {
                    throw PixoraProjectValidationException("Selected project file is empty.")
                }
                loadProjectWithReportFromFileInternal(context, tempFile)
            } finally {
                tempFile.delete()
            }
        }
    }

    suspend fun loadProjectWithReportFromFile(
        context: Context,
        file: File
    ): Result<PixoraProjectLoadResult> = withContext(Dispatchers.IO) {
        runCatching {
            loadProjectWithReportFromFileInternal(context, file)
        }
    }

    suspend fun loadProjectFromUri(
        context: Context,
        uri: Uri
    ): Result<PixoraProjectDocument> = loadProjectWithReportFromUri(context, uri).map { it.document }

    suspend fun loadProjectFromFile(
        context: Context,
        file: File
    ): Result<PixoraProjectDocument> = loadProjectWithReportFromFile(context, file).map { it.document }

    suspend fun listWorkspaceProjects(context: Context): List<PixoraProjectSummary> = withContext(Dispatchers.IO) {
        val dir = File(context.filesDir, PROJECTS_DIR_NAME)
        if (!dir.exists()) return@withContext emptyList()
        val files = dir.listFiles { f ->
            f.isFile && f.extension.lowercase() in PixoraProjectConstants.SUPPORTED_PROJECT_EXTENSIONS
        } ?: return@withContext emptyList()

        val summaries = mutableMapOf<String, PixoraProjectSummary>()
        files.sortedByDescending { f ->
            when (f.extension.lowercase()) {
                PixoraProjectConstants.PROJECT_FILE_EXTENSION -> 3
                PixoraProjectConstants.PIXPRJ_FILE_EXTENSION -> 2
                else -> 1
            }
        }.forEach { file ->
            val summary = readSummaryFromFile(context, file) ?: return@forEach
            if (!summaries.containsKey(summary.projectId)) {
                summaries[summary.projectId] = summary
            }
        }
        summaries.values.sortedByDescending { it.updatedAtMillis }
    }

    suspend fun renameWorkspaceProject(
        context: Context,
        filePath: String,
        newName: String
    ): Result<PixoraProjectSummary> = withContext(Dispatchers.IO) {
        runCatching {
            val cleaned = newName.trim()
            require(cleaned.isNotEmpty()) { "Project name cannot be empty" }
            val file = File(filePath)
            require(file.exists()) { "Project file not found" }
            val loaded = loadProjectWithReportFromFileInternal(context, file)
            val updated = loaded.document.copy(
                projectName = cleaned,
                updatedAtMillis = System.currentTimeMillis()
            )
            val outFile = saveProjectToWorkspace(context, updated, embedLocalAssets = true).getOrThrow()
            readSummaryFromFile(context, outFile)
                ?: throw IllegalStateException("Failed to read renamed project")
        }
    }

    suspend fun duplicateWorkspaceProject(
        context: Context,
        filePath: String
    ): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            val file = File(filePath)
            require(file.exists()) { "Project file not found" }
            val loaded = loadProjectWithReportFromFileInternal(context, file)
            val now = System.currentTimeMillis()
            val copyDoc = loaded.document.copy(
                projectId = "proj_${UUID.randomUUID()}",
                projectName = "${loaded.document.projectName} Copy",
                createdAtMillis = now,
                updatedAtMillis = now
            )
            saveProjectToWorkspace(context, copyDoc, embedLocalAssets = true).getOrThrow()
        }
    }

    fun deleteWorkspaceProject(filePath: String): Boolean {
        return runCatching {
            val f = File(filePath)
            val parent = f.parentFile
            if (parent != null) {
                val safeId = sanitizeId(f.nameWithoutExtension)
                File(File(parent, THUMBS_DIR_NAME), "$safeId.png").delete()
            }
            f.delete()
        }.getOrDefault(false)
    }

    fun renderProjectThumbnailBytes(
        context: Context,
        project: PixoraProjectDocument,
        maxDimension: Int = THUMB_MAX_DIM
    ): ByteArray? = runCatching {
        val srcBitmap = if (project.isBlankCanvas &&
            project.sourceUriString == null &&
            (project.sourceDrawableRes == null || project.sourceDrawableRes == 0) &&
            project.cachedSourceFilePath.isNullOrBlank()
        ) {
            ImageLoaderHelper.createBlankCanvasBitmap(
                targetWidth = project.canvasWidth,
                targetHeight = project.canvasHeight,
                backgroundColor = project.canvasBackgroundColor,
                maxDimCap = maxDimension
            )
        } else {
            val uri = project.sourceUriString?.let { runCatching { Uri.parse(it) }.getOrNull() }
            val loaded = ImageLoaderHelper.loadPreviewSync(
                context = context,
                uri = uri,
                drawableRes = project.sourceDrawableRes,
                cachedFilePath = project.cachedSourceFilePath
            ).getOrNull()
            loaded?.previewBitmap ?: ImageLoaderHelper.createBlankCanvasBitmap(
                targetWidth = project.canvasWidth,
                targetHeight = project.canvasHeight,
                backgroundColor = project.canvasBackgroundColor,
                maxDimCap = maxDimension
            )
        }

        val rendered = try {
            ImageRenderPipeline.render(
                source = srcBitmap,
                snapshot = project.snapshot,
                includeCrop = true,
                context = context,
                includeOverlays = true
            )
        } finally {
            if (!srcBitmap.isRecycled) srcBitmap.recycle()
        }

        val scaled = try {
            val maxSide = max(rendered.width, rendered.height)
            if (maxSide > maxDimension) {
                val ratio = maxDimension.toFloat() / maxSide.toFloat()
                val tw = (rendered.width * ratio).roundToInt().coerceAtLeast(32)
                val th = (rendered.height * ratio).roundToInt().coerceAtLeast(32)
                Bitmap.createScaledBitmap(rendered, tw, th, true)
            } else {
                rendered
            }
        } catch (oom: OutOfMemoryError) {
            rendered
        }

        try {
            ByteArrayOutputStream().use { baos ->
                scaled.compress(Bitmap.CompressFormat.PNG, 92, baos)
                baos.toByteArray()
            }
        } finally {
            if (scaled !== rendered && !scaled.isRecycled) scaled.recycle()
            if (!rendered.isRecycled) rendered.recycle()
        }
    }.getOrNull()

    fun writePxprojArchiveToFile(
        context: Context,
        project: PixoraProjectDocument,
        targetFile: File,
        embedLocalAssets: Boolean = true
    ): ByteArray? = writeProjectArchiveToFile(
        context = context,
        project = project,
        targetFile = targetFile,
        embedLocalAssets = embedLocalAssets
    )

    fun writeProjectArchiveToFile(
        context: Context,
        project: PixoraProjectDocument,
        targetFile: File,
        embedLocalAssets: Boolean = true
    ): ByteArray? {
        val parent = targetFile.parentFile
        if (parent != null && !parent.exists()) {
            parent.mkdirs()
        }
        val tmpFile = File(parent ?: context.cacheDir, "${targetFile.name}.${UUID.randomUUID()}.tmp")

        val assetPathMap = linkedMapOf<String, String>() // originalPath -> zipEntryName
        val assetSourceFiles = linkedMapOf<String, File>() // zipEntryName -> sourceFile
        if (embedLocalAssets) {
            collectAssetCandidatePaths(project).forEachIndexed { idx, rawPath ->
                val f = File(rawPath)
                if (f.exists() && f.isFile && f.length() in 1L..MAX_EMBEDDED_ASSET_BYTES) {
                    val ext = f.extension.ifBlank { "bin" }.lowercase().take(8)
                    val entryName = "${DIR_ASSETS}asset_${idx}_${sanitizeId(f.nameWithoutExtension).take(24)}.$ext"
                    assetPathMap[rawPath] = entryName
                    assetSourceFiles[entryName] = f
                }
            }
        }

        val fontPathMap = linkedMapOf<String, String>() // fontId -> zipEntryName
        val fontSourceFiles = linkedMapOf<String, File>()
        if (embedLocalAssets) {
            val allFonts = FontManager.getAllFonts(context).associateBy { it.id }
            val records = (project.fontsUsed + project.snapshot.textLayers.mapNotNull { tl ->
                allFonts[tl.fontId]?.let {
                    PixoraFontRecord(it.id, it.displayName, it.sourceType.name, it.filePath)
                }
            }).distinctBy { it.fontId }
            records.forEachIndexed { idx, rec ->
                val rawPath = rec.filePath ?: allFonts[rec.fontId]?.filePath
                if (!rawPath.isNullOrBlank()) {
                    val f = File(rawPath)
                    if (f.exists() && f.isFile && f.length() in 1L..MAX_EMBEDDED_ASSET_BYTES) {
                        val ext = f.extension.ifBlank { "ttf" }.lowercase().let { if (it == "otf") "otf" else "ttf" }
                        val entryName = "${DIR_FONTS}font_${idx}_${sanitizeId(rec.fontId).take(28)}.$ext"
                        fontPathMap[rec.fontId] = entryName
                        fontSourceFiles[entryName] = f
                    }
                }
            }
        }

        val thumbBytes = renderProjectThumbnailBytes(context, project)

        val overlayCount = project.snapshot.effectiveOverlayOrder().size
        val archiveFormat = when (targetFile.extension.lowercase()) {
            PixoraProjectConstants.PIXPRJ_FILE_EXTENSION -> PixoraProjectConstants.PIXPRJ_FILE_EXTENSION
            else -> PixoraProjectConstants.PROJECT_FILE_EXTENSION
        }
        val manifestJson = JSONObject().apply {
            put("schema", PixoraProjectConstants.SCHEMA_ID)
            put("format", archiveFormat)
            put("projectVersion", project.projectVersion)
            put("projectId", project.projectId)
            put("projectName", project.projectName)
            put("isBlankCanvas", project.isBlankCanvas)
            put("canvasWidth", project.canvasWidth)
            put("canvasHeight", project.canvasHeight)
            put("canvasBackgroundColor", project.canvasBackgroundColor)
            put("isTransparentCanvas", project.isTransparentCanvas)
            put("layerCount", overlayCount)
            put("createdAtMillis", project.createdAtMillis)
            put("updatedAtMillis", project.updatedAtMillis)
            put("hasThumbnail", thumbBytes != null && thumbBytes.isNotEmpty())
            put("assetCount", assetSourceFiles.size)
            put("fontCount", fontSourceFiles.size)
        }.toString(2)

        val documentJson = serializeDocumentJsonObject(
            project = project,
            embedBase64Assets = false,
            zipAssetMap = assetPathMap,
            zipFontMap = fontPathMap
        ).toString()

        try {
            ZipOutputStream(FileOutputStream(tmpFile)).use { zos ->
                writeZipTextEntry(zos, ENTRY_MANIFEST, manifestJson)
                writeZipTextEntry(zos, ENTRY_DOCUMENT, documentJson)

                if (thumbBytes != null && thumbBytes.isNotEmpty()) {
                    zos.putNextEntry(ZipEntry(ENTRY_PREVIEW_THUMB))
                    zos.write(thumbBytes)
                    zos.closeEntry()
                }

                assetSourceFiles.forEach { (entryName, srcFile) ->
                    zos.putNextEntry(ZipEntry(entryName))
                    FileInputStream(srcFile).use { input -> input.copyTo(zos) }
                    zos.closeEntry()
                }

                fontSourceFiles.forEach { (entryName, srcFile) ->
                    zos.putNextEntry(ZipEntry(entryName))
                    FileInputStream(srcFile).use { input -> input.copyTo(zos) }
                    zos.closeEntry()
                }
                zos.finish()
            }

            // Verify written ZIP archive before atomic swap
            check(tmpFile.exists() && tmpFile.length() > 0L) { "Temporary project archive is empty" }
            ZipFile(tmpFile).use { zf ->
                checkNotNull(zf.getEntry(ENTRY_MANIFEST)) { "Missing manifest.json in .pxproj" }
                checkNotNull(zf.getEntry(ENTRY_DOCUMENT)) { "Missing document.json in .pxproj" }
            }

            if (targetFile.exists()) {
                targetFile.delete()
            }
            if (!tmpFile.renameTo(targetFile)) {
                tmpFile.copyTo(targetFile, overwrite = true)
                tmpFile.delete()
            }
            check(targetFile.exists() && targetFile.length() > 0L) { "Project archive write verification failed" }
        } catch (t: Throwable) {
            tmpFile.delete()
            throw t
        }
        return thumbBytes
    }

    private fun loadProjectWithReportFromFileInternal(
        context: Context,
        file: File
    ): PixoraProjectLoadResult {
        if (!file.exists() || !file.isFile || file.length() <= 0L) {
            throw PixoraProjectValidationException("Project file does not exist or is empty.")
        }
        val restoreRoot = File(context.cacheDir, "$RESTORED_ASSETS_DIR/${UUID.randomUUID()}")
        return if (isZipArchive(file)) {
            readPxprojArchive(context, file, restoreRoot)
        } else {
            val raw = runCatching { file.readText(Charsets.UTF_8) }
                .getOrElse { e -> throw PixoraProjectValidationException("Unable to read project file.", e) }
            val warnings = mutableListOf<String>()
            val doc = deserializeFromJsonInternal(
                jsonString = raw,
                restoreAssetsDir = restoreRoot,
                isArchiveDocument = false,
                warningsOut = warnings
            )
            warnings.addAll(collectMissingAssetWarnings(doc))
            PixoraProjectLoadResult(doc, warnings.distinct())
        }
    }

    private fun readPxprojArchive(
        context: Context,
        zipFile: File,
        restoreRoot: File
    ): PixoraProjectLoadResult {
        if (!restoreRoot.exists()) restoreRoot.mkdirs()
        val canonicalRoot = restoreRoot.canonicalPath + File.separator

        var documentJsonText: String? = null
        var manifestJsonText: String? = null
        val extractedEntries = mutableMapOf<String, File>()

        try {
            ZipInputStream(BufferedInputStream(FileInputStream(zipFile))).use { zis ->
                var entry = zis.nextEntry
                var entryCount = 0
                while (entry != null) {
                    entryCount++
                    val entryName = entry.name
                    if (entryName.contains("..")) {
                        throw SecurityException("Blocked unsafe zip entry path: $entryName")
                    }
                    val outTarget = File(restoreRoot, entryName)
                    if (!outTarget.canonicalPath.startsWith(canonicalRoot)) {
                        throw SecurityException("Zip-Slip path traversal detected: $entryName")
                    }

                    if (!entry.isDirectory) {
                        when (entryName) {
                            ENTRY_MANIFEST -> {
                                manifestJsonText = zis.readBytes().toString(Charsets.UTF_8)
                            }
                            ENTRY_DOCUMENT -> {
                                documentJsonText = zis.readBytes().toString(Charsets.UTF_8)
                            }
                            else -> {
                                outTarget.parentFile?.let { if (!it.exists()) it.mkdirs() }
                                FileOutputStream(outTarget).use { out ->
                                    zis.copyTo(out)
                                    out.flush()
                                }
                                extractedEntries[entryName] = outTarget
                            }
                        }
                    }
                    zis.closeEntry()
                    entry = zis.nextEntry
                }
                if (entryCount == 0) {
                    throw PixoraProjectValidationException("Corrupted project archive: file contains no archive entries.")
                }
            }
        } catch (sec: SecurityException) {
            throw sec
        } catch (valEx: PixoraProjectValidationException) {
            throw valEx
        } catch (e: ZipException) {
            throw PixoraProjectValidationException("Corrupted project archive: invalid ZIP container (${e.message}).", e)
        } catch (e: IOException) {
            throw PixoraProjectValidationException("Corrupted or truncated project archive (${e.message}).", e)
        }

        val docJson = documentJsonText?.takeIf { it.isNotBlank() }
            ?: throw PixoraProjectValidationException("Invalid project archive: missing $ENTRY_DOCUMENT.")

        manifestJsonText?.takeIf { it.isNotBlank() }?.let { rawManifest ->
            val mo = try {
                JSONObject(rawManifest)
            } catch (e: JSONException) {
                throw PixoraProjectValidationException("Corrupted project archive: malformed $ENTRY_MANIFEST.", e)
            }
            val mSchema = mo.optString("schema", "")
            if (mSchema.isNotBlank() && !mSchema.startsWith("pixora.project")) {
                throw PixoraProjectValidationException("Unsupported project schema in manifest: $mSchema")
            }
            val mVer = if (mo.has("projectVersion")) mo.optInt("projectVersion", 0) else 1
            if (mVer < PixoraProjectConstants.MIN_SUPPORTED_PROJECT_VERSION) {
                throw PixoraProjectValidationException("Unsupported project version in manifest: v$mVer")
            }
        }

        val warnings = mutableListOf<String>()
        val root = parseAndValidateDocumentRoot(docJson, isArchiveDocument = true, warningsOut = warnings)

        // Map original asset paths -> extracted files inside restoreRoot
        val restoredPathMap = mutableMapOf<String, String>()
        root.optJSONObject("assetEntries")?.let { mapObj ->
            val keys = mapObj.keys()
            while (keys.hasNext()) {
                val origPath = keys.next()
                val zipEntryName = mapObj.optString(origPath, "")
                val extracted = extractedEntries[zipEntryName]
                if (extracted != null && extracted.exists() && extracted.length() > 0L) {
                    restoredPathMap[origPath] = extracted.absolutePath
                } else if (File(origPath).exists()) {
                    restoredPathMap[origPath] = origPath
                }
            }
        }

        // Restore custom fonts via FontManager keeping exact fontIds
        val fontEntryMap = mutableMapOf<String, File>()
        root.optJSONObject("fontEntries")?.let { fMap ->
            val keys = fMap.keys()
            while (keys.hasNext()) {
                val fontId = keys.next()
                val entryName = fMap.optString(fontId, "")
                extractedEntries[entryName]?.let { fontEntryMap[fontId] = it }
            }
        }

        val rawFonts = deserializeFonts(root.optJSONArray("fontsUsed"), restoredPathMap)
        val resolvedFonts = rawFonts.map { record ->
            if (record.sourceType == "CUSTOM") {
                val candidateFile = fontEntryMap[record.fontId]
                    ?: record.filePath?.let(::File)?.takeIf { it.exists() && it.length() > 0L }
                if (candidateFile != null) {
                    val registered = FontManager.registerRestoredCustomFont(
                        context = context,
                        fontId = record.fontId,
                        displayName = record.displayName,
                        sourceFontFile = candidateFile
                    )
                    if (registered != null) {
                        record.copy(filePath = registered.filePath)
                    } else {
                        warnings.add("Custom font '${record.displayName}' could not be loaded; fallback font used.")
                        record
                    }
                } else {
                    val existsInManager = FontManager.getAllFonts(context).any { it.id == record.fontId }
                    if (!existsInManager) {
                        warnings.add("Missing custom font '${record.displayName}'; fallback font used.")
                    }
                    record
                }
            } else {
                record
            }
        }

        val document = buildDocumentFromValidatedRoot(
            root = root,
            restoredPathMap = restoredPathMap,
            resolvedFonts = resolvedFonts,
            warningsOut = warnings,
            context = context
        )

        // Persist extracted thumbnail in workspace thumb cache if this project lives in workspace
        extractedEntries[ENTRY_PREVIEW_THUMB]?.let { thumbFile ->
            if (thumbFile.exists() && thumbFile.length() > 0L) {
                runCatching {
                    writeCachedWorkspaceThumb(context, sanitizeId(document.projectId), thumbFile.readBytes())
                }
            }
        }

        warnings.addAll(collectMissingAssetWarnings(document))
        return PixoraProjectLoadResult(document, warnings.distinct())
    }

    private fun collectMissingAssetWarnings(doc: PixoraProjectDocument): List<String> {
        val warnings = mutableListOf<String>()
        if (!doc.isBlankCanvas &&
            (doc.sourceDrawableRes == null || doc.sourceDrawableRes == 0) &&
            doc.cachedSourceFilePath?.let { !File(it).exists() } == true &&
            doc.sourceUriString.isNullOrBlank()
        ) {
            warnings.add("Base background image asset is missing.")
        }
        doc.snapshot.imageOverlays.forEach { img ->
            if (img.cachedImagePath.isBlank() || !File(img.cachedImagePath).exists()) {
                warnings.add("Missing image layer asset: ${img.customName ?: img.id}")
            }
        }
        doc.snapshot.mergedLayers.forEach { merged ->
            if (merged.bakedPngPath.isBlank() || !File(merged.bakedPngPath).exists()) {
                warnings.add("Missing merged layer asset: ${merged.customName}")
            }
        }
        doc.snapshot.stickerLayers.forEach { stk ->
            if (!stk.assetPath.isNullOrBlank() && !File(stk.assetPath).exists()) {
                warnings.add("Missing custom sticker asset: ${stk.customName ?: stk.id}")
            }
        }
        return warnings
    }

    private fun readSummaryFromFile(context: Context, file: File): PixoraProjectSummary? = runCatching {
        if (isZipArchive(file)) {
            ZipFile(file).use { zf ->
                val manifestEntry = zf.getEntry(ENTRY_MANIFEST)
                val docEntry = zf.getEntry(ENTRY_DOCUMENT)
                val manifestObj = manifestEntry?.let {
                    zf.getInputStream(it).use { s -> JSONObject(s.readBytes().toString(Charsets.UTF_8)) }
                }
                val docObj = if (manifestObj == null && docEntry != null) {
                    zf.getInputStream(docEntry).use { s -> JSONObject(s.readBytes().toString(Charsets.UTF_8)) }
                } else {
                    null
                }
                val src = manifestObj ?: docObj ?: return@runCatching null
                val projectId = src.optString("projectId", file.nameWithoutExtension)
                val safeId = sanitizeId(projectId)
                var thumbPath = cachedWorkspaceThumbFile(context, safeId).takeIf { it.exists() && it.length() > 0L }?.absolutePath
                if (thumbPath == null) {
                    val thumbEntry = zf.getEntry(ENTRY_PREVIEW_THUMB)
                    if (thumbEntry != null) {
                        val bytes = zf.getInputStream(thumbEntry).use { it.readBytes() }
                        if (bytes.isNotEmpty()) {
                            thumbPath = writeCachedWorkspaceThumb(context, safeId, bytes).absolutePath
                        }
                    }
                }
                val layerCount = if (manifestObj != null && manifestObj.has("layerCount")) {
                    manifestObj.optInt("layerCount", 0)
                } else {
                    val snapObj = docObj?.optJSONObject("snapshot")
                    countSnapshotLayers(snapObj)
                }
                val updatedAt = src.optLong("updatedAtMillis", file.lastModified())
                PixoraProjectSummary(
                    projectId = projectId,
                    projectName = src.optString("projectName", "Pixora Project"),
                    filePath = file.absolutePath,
                    canvasWidth = src.optInt("canvasWidth", 1080),
                    canvasHeight = src.optInt("canvasHeight", 1080),
                    layerCount = layerCount,
                    isBlankCanvas = src.optBoolean("isBlankCanvas", true),
                    updatedAtMillis = updatedAt,
                    createdAtMillis = src.optLong("createdAtMillis", updatedAt),
                    thumbnailPath = thumbPath,
                    fileType = ".${file.extension.lowercase()}",
                    fileSizeBytes = file.length()
                )
            }
        } else {
            val root = JSONObject(file.readText(Charsets.UTF_8))
            val updatedAt = root.optLong("updatedAtMillis", file.lastModified())
            PixoraProjectSummary(
                projectId = root.optString("projectId", file.nameWithoutExtension),
                projectName = root.optString("projectName", "Pixora Project"),
                filePath = file.absolutePath,
                canvasWidth = root.optInt("canvasWidth", 1080),
                canvasHeight = root.optInt("canvasHeight", 1080),
                layerCount = countSnapshotLayers(root.optJSONObject("snapshot")),
                isBlankCanvas = root.optBoolean("isBlankCanvas", true),
                updatedAtMillis = updatedAt,
                createdAtMillis = root.optLong("createdAtMillis", updatedAt),
                thumbnailPath = null,
                fileType = ".${file.extension.lowercase()}",
                fileSizeBytes = file.length()
            )
        }
    }.getOrNull()

    private fun countSnapshotLayers(snapObj: JSONObject?): Int {
        val overlayCount = snapObj?.optJSONArray("overlayOrder")?.length()
            ?: (
                (snapObj?.optJSONArray("imageOverlays")?.length() ?: 0) +
                    (snapObj?.optJSONArray("textLayers")?.length() ?: 0) +
                    (snapObj?.optJSONArray("shapeLayers")?.length() ?: 0) +
                    (snapObj?.optJSONArray("stickerLayers")?.length() ?: 0) +
                    (snapObj?.optJSONArray("mergedLayers")?.length() ?: 0)
                )
        return overlayCount
    }

    private fun writeZipTextEntry(zos: ZipOutputStream, entryName: String, content: String) {
        zos.putNextEntry(ZipEntry(entryName))
        zos.write(content.toByteArray(Charsets.UTF_8))
        zos.closeEntry()
    }

    private fun isZipArchive(file: File): Boolean = runCatching {
        if (!file.exists() || file.length() < 4L) return@runCatching false
        FileInputStream(file).use { fis ->
            val hdr = ByteArray(4)
            val n = fis.read(hdr)
            n == 4 && hdr[0] == 0x50.toByte() && hdr[1] == 0x4B.toByte()
        }
    }.getOrDefault(false)

    private fun workspaceDir(context: Context): File =
        File(context.filesDir, PROJECTS_DIR_NAME).apply { if (!exists()) mkdirs() }

    private fun cachedWorkspaceThumbFile(context: Context, safeProjectId: String): File {
        val thumbsDir = File(workspaceDir(context), THUMBS_DIR_NAME).apply { if (!exists()) mkdirs() }
        return File(thumbsDir, "$safeProjectId.png")
    }

    private fun writeCachedWorkspaceThumb(context: Context, safeProjectId: String, bytes: ByteArray): File {
        val thumbFile = cachedWorkspaceThumbFile(context, safeProjectId)
        FileOutputStream(thumbFile).use { out ->
            out.write(bytes)
            out.flush()
        }
        return thumbFile
    }

    private fun sanitizeId(raw: String): String =
        raw.replace(Regex("[^a-zA-Z0-9._-]"), "_").ifBlank { "proj" }

    private fun sanitizeExportFileName(raw: String): String =
        raw.trim()
            .replace(Regex("[^a-zA-Z0-9._-]"), "_")
            .removeSuffix(".${PixoraProjectConstants.PROJECT_FILE_EXTENSION}")
            .removeSuffix(".${PixoraProjectConstants.PIXPRJ_FILE_EXTENSION}")
            .removeSuffix(".${PixoraProjectConstants.LEGACY_FILE_EXTENSION}")

    fun serializeToJson(
        project: PixoraProjectDocument,
        embedLocalAssets: Boolean = false
    ): String {
        return serializeDocumentJsonObject(
            project = project,
            embedBase64Assets = embedLocalAssets,
            zipAssetMap = null,
            zipFontMap = null
        ).toString()
    }

    private fun serializeDocumentJsonObject(
        project: PixoraProjectDocument,
        embedBase64Assets: Boolean,
        zipAssetMap: Map<String, String>?,
        zipFontMap: Map<String, String>?
    ): JSONObject = JSONObject().apply {
        mergeExtraFields(this, project.extraMetadataJson, excludedKeys = KNOWN_ROOT_KEYS)
        put("schema", PixoraProjectConstants.SCHEMA_ID)
        put("projectId", project.projectId)
        put("projectName", project.projectName)
        put("projectVersion", project.projectVersion)
        put("isBlankCanvas", project.isBlankCanvas)
        put("canvasWidth", project.canvasWidth)
        put("canvasHeight", project.canvasHeight)
        put("canvasBackgroundColor", project.canvasBackgroundColor)
        put("isTransparentCanvas", project.isTransparentCanvas)
        if (project.sourceUriString != null) put("sourceUriString", project.sourceUriString)
        if (project.sourceDrawableRes != null) put("sourceDrawableRes", project.sourceDrawableRes)
        if (project.cachedSourceFilePath != null) put("cachedSourceFilePath", project.cachedSourceFilePath)
        put("createdAtMillis", project.createdAtMillis)
        put("updatedAtMillis", project.updatedAtMillis)
        put("fontsUsed", serializeFonts(project.fontsUsed))
        put("snapshot", serializeSnapshot(project.snapshot))
        if (!zipAssetMap.isNullOrEmpty()) {
            put("assetEntries", JSONObject().apply {
                zipAssetMap.forEach { (origPath, entryName) -> put(origPath, entryName) }
            })
        }
        if (!zipFontMap.isNullOrEmpty()) {
            put("fontEntries", JSONObject().apply {
                zipFontMap.forEach { (fontId, entryName) -> put(fontId, entryName) }
            })
        }
        if (embedBase64Assets) {
            put("embeddedAssets", collectEmbeddedAssets(project))
        }
    }

    fun deserializeFromJson(
        jsonString: String,
        restoreAssetsDir: File? = null
    ): PixoraProjectDocument = deserializeFromJsonInternal(
        jsonString = jsonString,
        restoreAssetsDir = restoreAssetsDir,
        isArchiveDocument = false,
        warningsOut = mutableListOf()
    )

    private fun deserializeFromJsonInternal(
        jsonString: String,
        restoreAssetsDir: File?,
        isArchiveDocument: Boolean,
        warningsOut: MutableList<String>
    ): PixoraProjectDocument {
        val root = parseAndValidateDocumentRoot(jsonString, isArchiveDocument, warningsOut)

        val restoredPathMap = mutableMapOf<String, String>()
        if (restoreAssetsDir != null) {
            val embedded = root.optJSONObject("embeddedAssets")
            if (embedded != null) {
                if (!restoreAssetsDir.exists()) restoreAssetsDir.mkdirs()
                val keys = embedded.keys()
                while (keys.hasNext()) {
                    val originalPath = keys.next()
                    val existing = File(originalPath)
                    if (existing.exists() && existing.length() > 0L) {
                        restoredPathMap[originalPath] = existing.absolutePath
                    } else {
                        val b64 = embedded.optString(originalPath, "")
                        if (b64.isNotBlank()) {
                            runCatching {
                                val bytes = Base64.decode(b64, Base64.NO_WRAP)
                                val ext = File(originalPath).extension.ifBlank { "bin" }
                                val outFile = File(restoreAssetsDir, "asset_${originalPath.hashCode().toUInt()}.$ext")
                                outFile.writeBytes(bytes)
                                restoredPathMap[originalPath] = outFile.absolutePath
                            }
                        }
                    }
                }
            }
        }

        val fonts = deserializeFonts(root.optJSONArray("fontsUsed"), restoredPathMap)
        return buildDocumentFromValidatedRoot(
            root = root,
            restoredPathMap = restoredPathMap,
            resolvedFonts = fonts,
            warningsOut = warningsOut
        )
    }

    private fun parseAndValidateDocumentRoot(
        jsonString: String,
        isArchiveDocument: Boolean,
        warningsOut: MutableList<String>
    ): JSONObject {
        val trimmed = jsonString.trim()
        if (!trimmed.startsWith("{")) {
            throw PixoraProjectValidationException("Corrupted or unsupported project file format (expected Pixora project JSON/archive).")
        }
        val root = try {
            JSONObject(trimmed)
        } catch (e: JSONException) {
            throw PixoraProjectValidationException("Corrupted project file: malformed JSON (${e.message}).", e)
        }

        val schema = root.optString("schema", "")
        if (schema.isNotBlank() && !schema.startsWith("pixora.project")) {
            throw PixoraProjectValidationException("Unsupported project schema: $schema")
        }

        val hasVersion = root.has("projectVersion") || root.has("version")
        val version = when {
            root.has("projectVersion") -> root.optInt("projectVersion", -1)
            root.has("version") -> root.optInt("version", -1)
            else -> PixoraProjectConstants.MIN_SUPPORTED_PROJECT_VERSION
        }
        if (hasVersion && version < PixoraProjectConstants.MIN_SUPPORTED_PROJECT_VERSION) {
            throw PixoraProjectValidationException("Unsupported project version: v$version")
        }
        if (version > PixoraProjectConstants.CURRENT_PROJECT_VERSION) {
            warningsOut.add("Project was saved with newer schema v$version; unsupported properties preserved.")
        }

        val widthKey = when {
            root.has("canvasWidth") -> "canvasWidth"
            root.has("width") -> "width"
            else -> null
        }
        val heightKey = when {
            root.has("canvasHeight") -> "canvasHeight"
            root.has("height") -> "height"
            else -> null
        }
        if (widthKey == null || heightKey == null) {
            throw PixoraProjectValidationException("Invalid project file: missing canvasWidth/canvasHeight metadata.")
        }
        val rawW = root.optInt(widthKey, -1)
        val rawH = root.optInt(heightKey, -1)
        if (rawW < PixoraProjectConstants.MIN_CANVAS_DIMENSION ||
            rawW > PixoraProjectConstants.MAX_CANVAS_DIMENSION ||
            rawH < PixoraProjectConstants.MIN_CANVAS_DIMENSION ||
            rawH > PixoraProjectConstants.MAX_CANVAS_DIMENSION
        ) {
            throw PixoraProjectValidationException("Invalid canvas dimensions (${rawW}x${rawH}) in project file.")
        }

        if (root.has("snapshot")) {
            val snapObj = root.optJSONObject("snapshot")
                ?: throw PixoraProjectValidationException("Corrupted project file: 'snapshot' must be a JSON object.")
            SNAPSHOT_ARRAY_KEYS.forEach { key ->
                if (snapObj.has(key) && !snapObj.isNull(key) && snapObj.optJSONArray(key) == null) {
                    throw PixoraProjectValidationException("Corrupted layer collection '$key' in project file.")
                }
            }
        } else if (isArchiveDocument || schema == PixoraProjectConstants.SCHEMA_ID) {
            throw PixoraProjectValidationException("Invalid project file: missing required 'snapshot' object.")
        } else {
            val hasV1Content = root.has("projectId") || root.has("textLayers") || root.has("shapeLayers")
            if (!hasV1Content) {
                throw PixoraProjectValidationException("Invalid or incomplete project file: missing snapshot data.")
            }
        }

        return root
    }

    private fun buildDocumentFromValidatedRoot(
        root: JSONObject,
        restoredPathMap: Map<String, String>,
        resolvedFonts: List<PixoraFontRecord>,
        warningsOut: MutableList<String>,
        context: Context? = null
    ): PixoraProjectDocument {
        val cachedSource = root.optString("cachedSourceFilePath", "").ifBlank { null }?.let {
            restoredPathMap[it] ?: it
        }
        val sourceUriString = root.optString("sourceUriString", "").ifBlank { null }
        val sourceDrawableRes = if (root.has("sourceDrawableRes")) root.optInt("sourceDrawableRes") else null
        val snapJson = root.optJSONObject("snapshot") ?: root
        val rawSnapshot = deserializeSnapshot(snapJson, restoredPathMap, warningsOut)
        val rawIsBlankCanvas = root.optBoolean("isBlankCanvas", true)
        val resolvedWidth = if (root.has("canvasWidth")) root.optInt("canvasWidth") else root.optInt("width")
        val resolvedHeight = if (root.has("canvasHeight")) root.optInt("canvasHeight") else root.optInt("height")
        val resolvedVersion = when {
            root.has("projectVersion") -> root.optInt("projectVersion", PixoraProjectConstants.CURRENT_PROJECT_VERSION)
            root.has("version") -> root.optInt("version", PixoraProjectConstants.MIN_SUPPORTED_PROJECT_VERSION)
            else -> PixoraProjectConstants.MIN_SUPPORTED_PROJECT_VERSION
        }
        val bgColor = when {
            root.has("canvasBackgroundColor") -> root.optInt("canvasBackgroundColor", Color.TRANSPARENT)
            root.has("backgroundColor") -> root.optInt("backgroundColor", Color.TRANSPARENT)
            else -> Color.TRANSPARENT
        }
        val isTransparent = when {
            rawSnapshot.background.hasExplicitFill() -> rawSnapshot.background.isTransparent()
            root.has("isTransparentCanvas") -> root.optBoolean("isTransparentCanvas", Color.alpha(bgColor) == 0)
            root.has("transparentCanvas") -> root.optBoolean("transparentCanvas", Color.alpha(bgColor) == 0)
            else -> Color.alpha(bgColor) == 0
        }
        val extraRoot = extractExtraFieldsJson(root, KNOWN_ROOT_KEYS)

        // V6 migration: convert legacy photo-base projects into a canvas + editable ImageOverlayLayer.
        val hasLegacyPhotoSource = !rawIsBlankCanvas &&
            rawSnapshot.imageOverlays.isEmpty() &&
            rawSnapshot.mergedLayers.isEmpty() &&
            ((cachedSource != null && File(cachedSource).exists()) ||
                (context != null && ((sourceDrawableRes != null && sourceDrawableRes != 0) || !sourceUriString.isNullOrBlank())))

        var finalSnapshot = rawSnapshot
        var finalIsBlank = rawIsBlankCanvas
        var finalSourceUri = sourceUriString
        var finalSourceDrawable = sourceDrawableRes
        var finalCachedSource = cachedSource

        if (hasLegacyPhotoSource) {
            val resolvedLegacyPath = cachedSource?.takeIf { File(it).exists() } ?: if (context != null) {
                runCatching {
                    val uri = sourceUriString?.let { Uri.parse(it) }
                    val loaded = ImageLoaderHelper.loadPreviewSync(
                        context = context,
                        uri = uri,
                        drawableRes = sourceDrawableRes,
                        cachedFilePath = null
                    ).getOrNull()
                    loaded?.previewBitmap?.let { bmp ->
                        try {
                            ImageLoaderHelper.cacheBitmapAsOverlayPng(context, bmp)
                        } finally {
                            if (!bmp.isRecycled) bmp.recycle()
                        }
                    }
                }.getOrNull()
            } else {
                null
            }

            if (!resolvedLegacyPath.isNullOrBlank()) {
                val migratedId = "img_migrated_${UUID.randomUUID().toString().take(8)}"
                val migratedOverlay = ImageOverlayLayer(
                    id = migratedId,
                    customName = "Photo",
                    cachedImagePath = resolvedLegacyPath,
                    x = 0.5f,
                    y = 0.5f,
                    widthRatio = 1f,
                    heightRatio = 1f,
                    rotationDegrees = rawSnapshot.transform.rotationDegrees.toFloat(),
                    opacity = 1f,
                    blendMode = rawSnapshot.imageLayerBlendMode,
                    aspectLocked = true,
                    isVisible = rawSnapshot.imageLayerVisible,
                    lockMode = LayerLockMode.NONE,
                    adjustments = rawSnapshot.adjustments,
                    filter = rawSnapshot.filter,
                    cropRect = rawSnapshot.transform.cropRect,
                    straightenDegrees = rawSnapshot.transform.straightenDegrees,
                    flipHorizontal = rawSnapshot.transform.flipHorizontal,
                    flipVertical = rawSnapshot.transform.flipVertical
                )
                val migratedEffects = rawSnapshot.effectStack.map { node ->
                    if (node.targetLayerId == com.example.model.EditorLayerItem.LAYER_MAIN_IMAGE_ID || node.targetLayerId.isBlank()) {
                        node.copy(targetLayerId = migratedId)
                    } else {
                        node
                    }
                }
                val baseOrder = rawSnapshot.effectiveOverlayOrder()
                finalSnapshot = rawSnapshot.copy(
                    transform = TransformState(),
                    adjustments = AdjustmentState(),
                    filter = FilterState(),
                    effectStack = migratedEffects,
                    imageOverlays = listOf(migratedOverlay) + rawSnapshot.imageOverlays,
                    overlayOrder = listOf(migratedId) + baseOrder
                )
                finalIsBlank = true
                finalSourceUri = null
                finalSourceDrawable = null
                finalCachedSource = null
            }
        }

        return PixoraProjectDocument(
            projectId = root.optString("projectId", "").ifBlank { "proj_${UUID.randomUUID()}" },
            projectName = root.optString("projectName", "").ifBlank { "Imported Project" },
            projectVersion = resolvedVersion,
            isBlankCanvas = finalIsBlank,
            canvasWidth = resolvedWidth.coerceIn(
                PixoraProjectConstants.MIN_CANVAS_DIMENSION,
                PixoraProjectConstants.MAX_CANVAS_DIMENSION
            ),
            canvasHeight = resolvedHeight.coerceIn(
                PixoraProjectConstants.MIN_CANVAS_DIMENSION,
                PixoraProjectConstants.MAX_CANVAS_DIMENSION
            ),
            canvasBackgroundColor = bgColor,
            isTransparentCanvas = isTransparent,
            sourceUriString = finalSourceUri,
            sourceDrawableRes = finalSourceDrawable,
            cachedSourceFilePath = finalCachedSource,
            snapshot = finalSnapshot,
            fontsUsed = resolvedFonts,
            createdAtMillis = root.optLong("createdAtMillis", System.currentTimeMillis()),
            updatedAtMillis = root.optLong("updatedAtMillis", System.currentTimeMillis()),
            extraMetadataJson = extraRoot
        )
    }

    private fun extractExtraFieldsJson(source: JSONObject, knownKeys: Set<String>): String? {
        val extras = JSONObject()
        val keys = source.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            if (k !in knownKeys && !source.isNull(k)) {
                extras.put(k, source.get(k))
            }
        }
        return if (extras.length() > 0) extras.toString() else null
    }

    private fun mergeExtraFields(target: JSONObject, extraJson: String?, excludedKeys: Set<String>) {
        if (extraJson.isNullOrBlank()) return
        runCatching {
            val extras = JSONObject(extraJson)
            val keys = extras.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                if (k !in excludedKeys && !extras.isNull(k)) {
                    target.put(k, extras.get(k))
                }
            }
        }
    }

    private fun collectAssetCandidatePaths(project: PixoraProjectDocument): Set<String> {
        val candidatePaths = linkedSetOf<String>()
        project.cachedSourceFilePath?.let { if (it.isNotBlank()) candidatePaths.add(it) }
        project.snapshot.flattenedImagePath?.let { if (it.isNotBlank()) candidatePaths.add(it) }
        project.snapshot.background.cachedImagePath?.let { if (it.isNotBlank()) candidatePaths.add(it) }
        project.snapshot.imageOverlays.forEach { if (it.cachedImagePath.isNotBlank()) candidatePaths.add(it.cachedImagePath) }
        project.snapshot.mergedLayers.forEach { if (it.bakedPngPath.isNotBlank()) candidatePaths.add(it.bakedPngPath) }
        project.snapshot.stickerLayers.forEach { it.assetPath?.let { p -> if (p.isNotBlank()) candidatePaths.add(p) } }
        return candidatePaths
    }

    private fun collectEmbeddedAssets(project: PixoraProjectDocument): JSONObject {
        val out = JSONObject()
        val candidatePaths = collectAssetCandidatePaths(project).toMutableSet()
        project.fontsUsed.forEach { it.filePath?.let { p -> if (p.isNotBlank()) candidatePaths.add(p) } }

        candidatePaths.forEach { path ->
            if (path.isBlank()) return@forEach
            val file = File(path)
            if (file.exists() && file.isFile && file.length() in 1L..MAX_EMBEDDED_ASSET_BYTES) {
                runCatching {
                    val encoded = Base64.encodeToString(file.readBytes(), Base64.NO_WRAP)
                    out.put(path, encoded)
                }
            }
        }
        return out
    }

    private fun serializeFonts(fonts: List<PixoraFontRecord>): JSONArray = JSONArray().apply {
        fonts.forEach { f ->
            put(
                JSONObject().apply {
                    put("fontId", f.fontId)
                    put("displayName", f.displayName)
                    put("sourceType", f.sourceType)
                    if (f.filePath != null) put("filePath", f.filePath)
                }
            )
        }
    }

    private fun deserializeFonts(arr: JSONArray?, restoredMap: Map<String, String>): List<PixoraFontRecord> {
        if (arr == null) return emptyList()
        return buildList {
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val fp = o.optString("filePath", "").ifBlank { null }?.let { restoredMap[it] ?: it }
                add(
                    PixoraFontRecord(
                        fontId = o.optString("fontId", "bundled_plus_jakarta"),
                        displayName = o.optString("displayName", "Plus Jakarta Sans"),
                        sourceType = o.optString("sourceType", "BUNDLED"),
                        filePath = fp
                    )
                )
            }
        }
    }

    private fun serializeSnapshot(s: EditorSnapshot): JSONObject = JSONObject().apply {
        mergeExtraFields(this, s.extraFieldsJson, excludedKeys = KNOWN_SNAPSHOT_KEYS)
        put("transform", serializeTransform(s.transform))
        put("adjustments", serializeAdjustments(s.adjustments))
        put("filter", serializeFilter(s.filter))
        put("effects", JSONObject().apply {
            put("blur", s.effects.blur.toDouble())
            put("vignette", s.effects.vignette.toDouble())
            put("grain", s.effects.grain.toDouble())
            put("softGlow", s.effects.softGlow.toDouble())
        })
        put("effectStack", JSONArray().apply {
            s.effectStack.forEach { put(serializeEffectNode(it)) }
        })
        put("background", JSONObject().apply {
            put("mode", s.background.mode.name)
            put("solidColor", s.background.solidColor)
            put("gradientPreset", s.background.gradientPreset.name)
            put("useCustomGradient", s.background.useCustomGradient)
            put("customGradientStartColor", s.background.customGradientStartColor)
            put("customGradientEndColor", s.background.customGradientEndColor)
            put("customGradientAngle", s.background.customGradientAngle.toDouble())
            if (s.background.imageUriString != null) put("imageUriString", s.background.imageUriString)
            if (s.background.cachedImagePath != null) put("cachedImagePath", s.background.cachedImagePath)
            put("paddingPercent", s.background.paddingPercent.toDouble())
            put("isVisible", s.background.isVisible)
        })
        put("imageLayerVisible", s.imageLayerVisible)
        put("imageLayerBlendMode", s.imageLayerBlendMode.name)
        put("imageLayerLockMode", s.imageLayerLockMode.name)
        put("backgroundLockMode", s.backgroundLockMode.name)
        put("snappingEnabled", s.snappingEnabled)
        put("constrainToCanvas", s.constrainToCanvas)
        put("guides", JSONArray().apply {
            s.guides.forEach { g ->
                put(JSONObject().apply {
                    put("id", g.id)
                    put("orientation", g.orientation.name)
                    put("normPosition", g.normPosition.toDouble())
                    put("isLocked", g.isLocked)
                    put("isCenterGuide", g.isCenterGuide)
                })
            }
        })
        put("rulerSettings", JSONObject().apply {
            put("showRulers", s.rulerSettings.showRulers)
            put("showGuides", s.rulerSettings.showGuides)
            put("lockGuides", s.rulerSettings.lockGuides)
            put("snapToGuides", s.rulerSettings.snapToGuides)
        })
        put("gridSettings", JSONObject().apply {
            put("showGrid", s.gridSettings.showGrid)
            put("gridSpacingPx", s.gridSettings.gridSpacingPx.toDouble())
            put("snapToGrid", s.gridSettings.snapToGrid)
        })
        put("snapSettings", JSONObject().apply {
            put("snapEnabled", s.snapSettings.snapEnabled)
            put("snapToObjects", s.snapSettings.snapToObjects)
            put("snapToGrid", s.snapSettings.snapToGrid)
            put("snapToCanvasCenter", s.snapSettings.snapToCanvasCenter)
            put("snapToGuides", s.snapSettings.snapToGuides)
            put("sensitivityPx", s.snapSettings.sensitivityPx.toDouble())
            put("showDistanceIndicators", s.snapSettings.showDistanceIndicators)
        })
        if (s.flattenedImagePath != null) put("flattenedImagePath", s.flattenedImagePath)

        put("textLayers", JSONArray().apply { s.textLayers.forEach { put(serializeTextLayer(it)) } })
        put("shapeLayers", JSONArray().apply { s.shapeLayers.forEach { put(serializeShapeLayer(it)) } })
        put("stickerLayers", JSONArray().apply { s.stickerLayers.forEach { put(serializeStickerLayer(it)) } })
        put("imageOverlays", JSONArray().apply { s.imageOverlays.forEach { put(serializeImageOverlay(it)) } })
        put("mergedLayers", JSONArray().apply { s.mergedLayers.forEach { put(serializeMergedLayer(it)) } })
        put("groups", JSONArray().apply { s.groups.forEach { put(serializeGroup(it)) } })
        put("overlayOrder", JSONArray().apply { s.overlayOrder.forEach { put(it) } })
    }

    private fun deserializeSnapshot(
        o: JSONObject,
        restoredMap: Map<String, String>,
        warningsOut: MutableList<String> = mutableListOf()
    ): EditorSnapshot {
        val bgObj = o.optJSONObject("background") ?: JSONObject()
        val bgCached = bgObj.optString("cachedImagePath", "").ifBlank { null }?.let { restoredMap[it] ?: it }

        fun <T> readLayerArray(key: String, parser: (JSONObject) -> T): List<T> {
            val arr = o.optJSONArray(key) ?: return emptyList()
            return buildList {
                for (i in 0 until arr.length()) {
                    val elem = arr.optJSONObject(i)
                    if (elem == null) {
                        warningsOut.add("Skipped invalid entry #$i in $key.")
                        continue
                    }
                    runCatching { parser(elem) }
                        .onSuccess { add(it) }
                        .onFailure { warningsOut.add("Skipped malformed layer #$i in $key.") }
                }
            }
        }

        return EditorSnapshot(
            transform = deserializeTransform(o.optJSONObject("transform")),
            adjustments = deserializeAdjustments(o.optJSONObject("adjustments")),
            filter = deserializeFilter(o.optJSONObject("filter")),
            effects = o.optJSONObject("effects")?.let { ef ->
                EffectsState(
                    blur = ef.optDouble("blur", 0.0).toFloat(),
                    vignette = ef.optDouble("vignette", 0.0).toFloat(),
                    grain = ef.optDouble("grain", 0.0).toFloat(),
                    softGlow = ef.optDouble("softGlow", 0.0).toFloat()
                )
            } ?: EffectsState(),
            effectStack = readLayerArray("effectStack") { deserializeEffectNode(it) },
            background = BackgroundState(
                mode = enumOrDefault(bgObj.optString("mode"), BackgroundMode.TRANSPARENT),
                solidColor = bgObj.optInt("solidColor", Color.TRANSPARENT),
                gradientPreset = enumOrDefault(bgObj.optString("gradientPreset"), BackgroundGradientPreset.CORAL_SUNSET),
                useCustomGradient = bgObj.optBoolean("useCustomGradient", false),
                customGradientStartColor = bgObj.optInt("customGradientStartColor", 0xFFFF5E4D.toInt()),
                customGradientEndColor = bgObj.optInt("customGradientEndColor", 0xFF8B5CF6.toInt()),
                customGradientAngle = bgObj.optDouble("customGradientAngle", 45.0).toFloat(),
                imageUriString = bgObj.optString("imageUriString", "").ifBlank { null },
                cachedImagePath = bgCached,
                paddingPercent = bgObj.optDouble("paddingPercent", 0.0).toFloat(),
                isVisible = bgObj.optBoolean("isVisible", true)
            ),
            imageLayerVisible = o.optBoolean("imageLayerVisible", true),
            imageLayerBlendMode = enumOrDefault(o.optString("imageLayerBlendMode"), LayerBlendMode.NORMAL),
            imageLayerLockMode = enumOrDefault(o.optString("imageLayerLockMode"), LayerLockMode.ALL),
            backgroundLockMode = enumOrDefault(o.optString("backgroundLockMode"), LayerLockMode.NONE),
            textLayers = readLayerArray("textLayers") { deserializeTextLayer(it) },
            shapeLayers = readLayerArray("shapeLayers") { deserializeShapeLayer(it) },
            stickerLayers = readLayerArray("stickerLayers") { deserializeStickerLayer(it, restoredMap) },
            imageOverlays = readLayerArray("imageOverlays") { deserializeImageOverlay(it, restoredMap) },
            mergedLayers = readLayerArray("mergedLayers") { deserializeMergedLayer(it, restoredMap) },
            groups = readLayerArray("groups") { deserializeGroup(it) },
            overlayOrder = o.optJSONArray("overlayOrder")?.let { arr ->
                buildList {
                    for (i in 0 until arr.length()) add(arr.optString(i))
                }.filter { it.isNotBlank() }
            } ?: emptyList(),
            snappingEnabled = o.optBoolean("snappingEnabled", true),
            constrainToCanvas = o.optBoolean("constrainToCanvas", true),
            guides = readLayerArray("guides") { go ->
                CanvasGuide(
                    id = go.optString("id", "guide_${UUID.randomUUID()}"),
                    orientation = enumOrDefault(go.optString("orientation"), GuideOrientation.HORIZONTAL),
                    normPosition = go.optDouble("normPosition", 0.5).toFloat().coerceIn(0f, 1f),
                    isLocked = go.optBoolean("isLocked", false),
                    isCenterGuide = go.optBoolean("isCenterGuide", false)
                )
            },
            rulerSettings = o.optJSONObject("rulerSettings")?.let { ro ->
                RulerGuideSettings(
                    showRulers = ro.optBoolean("showRulers", true),
                    showGuides = ro.optBoolean("showGuides", true),
                    lockGuides = ro.optBoolean("lockGuides", false),
                    snapToGuides = ro.optBoolean("snapToGuides", true)
                )
            } ?: RulerGuideSettings(),
            gridSettings = o.optJSONObject("gridSettings")?.let { gr ->
                GridSettings(
                    showGrid = gr.optBoolean("showGrid", false),
                    gridSpacingPx = gr.optDouble("gridSpacingPx", 64.0).toFloat().coerceIn(8f, 512f),
                    snapToGrid = gr.optBoolean("snapToGrid", false)
                )
            } ?: GridSettings(),
            snapSettings = o.optJSONObject("snapSettings")?.let { ss ->
                SnapSettings(
                    snapEnabled = ss.optBoolean("snapEnabled", o.optBoolean("snappingEnabled", true)),
                    snapToObjects = ss.optBoolean("snapToObjects", true),
                    snapToGrid = ss.optBoolean("snapToGrid", false),
                    snapToCanvasCenter = ss.optBoolean("snapToCanvasCenter", true),
                    snapToGuides = ss.optBoolean("snapToGuides", true),
                    sensitivityPx = ss.optDouble("sensitivityPx", 18.0).toFloat().coerceIn(4f, 64f),
                    showDistanceIndicators = ss.optBoolean("showDistanceIndicators", true)
                )
            } ?: SnapSettings(snapEnabled = o.optBoolean("snappingEnabled", true)),
            flattenedImagePath = o.optString("flattenedImagePath", "").ifBlank { null }?.let { restoredMap[it] ?: it },
            extraFieldsJson = extractExtraFieldsJson(o, KNOWN_SNAPSHOT_KEYS)
        )
    }

    private fun serializeTransform(t: TransformState): JSONObject = JSONObject().apply {
        put("rotationDegrees", t.rotationDegrees)
        put("straightenDegrees", t.straightenDegrees.toDouble())
        put("flipHorizontal", t.flipHorizontal)
        put("flipVertical", t.flipVertical)
        put("cropLeft", t.cropRect.left.toDouble())
        put("cropTop", t.cropRect.top.toDouble())
        put("cropRight", t.cropRect.right.toDouble())
        put("cropBottom", t.cropRect.bottom.toDouble())
        put("aspectRatio", t.aspectRatio.name)
    }

    private fun deserializeTransform(o: JSONObject?): TransformState {
        if (o == null) return TransformState()
        return TransformState(
            rotationDegrees = o.optInt("rotationDegrees", 0),
            straightenDegrees = o.optDouble("straightenDegrees", 0.0).toFloat(),
            flipHorizontal = o.optBoolean("flipHorizontal", false),
            flipVertical = o.optBoolean("flipVertical", false),
            cropRect = NormalizedRect(
                left = o.optDouble("cropLeft", 0.0).toFloat(),
                top = o.optDouble("cropTop", 0.0).toFloat(),
                right = o.optDouble("cropRight", 1.0).toFloat(),
                bottom = o.optDouble("cropBottom", 1.0).toFloat()
            ),
            aspectRatio = enumOrDefault(o.optString("aspectRatio"), CropAspectRatio.FREE)
        )
    }

    private fun serializeAdjustments(a: AdjustmentState): JSONObject = JSONObject().apply {
        put("brightness", a.brightness.toDouble())
        put("contrast", a.contrast.toDouble())
        put("saturation", a.saturation.toDouble())
        put("temperature", a.temperature.toDouble())
        put("tint", a.tint.toDouble())
        put("exposure", a.exposure.toDouble())
        put("highlights", a.highlights.toDouble())
        put("shadows", a.shadows.toDouble())
        put("sharpness", a.sharpness.toDouble())
        put("clarity", a.clarity.toDouble())
        put("vibrance", a.vibrance.toDouble())
        put("vignette", a.vignette.toDouble())
    }

    private fun deserializeAdjustments(o: JSONObject?): AdjustmentState {
        if (o == null) return AdjustmentState()
        return AdjustmentState(
            brightness = o.optDouble("brightness", 0.0).toFloat(),
            contrast = o.optDouble("contrast", 0.0).toFloat(),
            saturation = o.optDouble("saturation", 0.0).toFloat(),
            temperature = o.optDouble("temperature", 0.0).toFloat(),
            tint = o.optDouble("tint", 0.0).toFloat(),
            exposure = o.optDouble("exposure", 0.0).toFloat(),
            highlights = o.optDouble("highlights", 0.0).toFloat(),
            shadows = o.optDouble("shadows", 0.0).toFloat(),
            sharpness = o.optDouble("sharpness", 0.0).toFloat(),
            clarity = o.optDouble("clarity", 0.0).toFloat(),
            vibrance = o.optDouble("vibrance", 0.0).toFloat(),
            vignette = o.optDouble("vignette", 0.0).toFloat()
        )
    }

    private fun serializeFilter(f: FilterState): JSONObject = JSONObject().apply {
        put("preset", f.preset.name)
        put("intensity", f.intensity.toDouble())
        if (f.customPresetId != null) put("customPresetId", f.customPresetId)
        f.customMatrix?.let { matrix ->
            put("customMatrix", JSONArray().apply { matrix.forEach { put(it.toDouble()) } })
        }
    }

    private fun deserializeFilter(o: JSONObject?): FilterState {
        if (o == null) return FilterState()
        val matrix = o.optJSONArray("customMatrix")?.let { arr ->
            if (arr.length() == 20) {
                buildList<Float> {
                    for (i in 0 until arr.length()) add(arr.optDouble(i, 0.0).toFloat())
                }
            } else null
        }
        return FilterState(
            preset = enumOrDefault(o.optString("preset"), FilterPreset.ORIGINAL),
            intensity = o.optDouble("intensity", 100.0).toFloat(),
            customPresetId = o.optString("customPresetId", "").ifBlank { null },
            customMatrix = matrix
        )
    }

    private fun serializeEffectNode(n: AppliedEffectNode): JSONObject = JSONObject().apply {
        put("id", n.id)
        put("type", n.type.name)
        put("enabled", n.enabled)
        put("blendMode", n.blendMode.name)
        put("targetLayerId", n.targetLayerId)
        put("params", JSONObject().apply {
            val p = n.params
            put("intensity", p.intensity.toDouble())
            put("opacity", p.opacity.toDouble())
            put("radius", p.radius.toDouble())
            put("distance", p.distance.toDouble())
            put("angle", p.angle.toDouble())
            put("strength", p.strength.toDouble())
            put("feather", p.feather.toDouble())
            put("threshold", p.threshold.toDouble())
            put("maskRefinement", p.maskRefinement.toDouble())
            put("centerX", p.centerX.toDouble())
            put("centerY", p.centerY.toDouble())
            put("size", p.size.toDouble())
            put("blur", p.blur.toDouble())
            put("colorInt", p.colorInt)
            put("temperature", p.temperature.toDouble())
            put("tint", p.tint.toDouble())
            put("exposure", p.exposure.toDouble())
            put("contrast", p.contrast.toDouble())
            put("highlights", p.highlights.toDouble())
            put("shadows", p.shadows.toDouble())
            put("saturation", p.saturation.toDouble())
            put("vibrance", p.vibrance.toDouble())
            put("roundness", p.roundness.toDouble())
            put("redOffset", p.redOffset.toDouble())
            put("greenOffset", p.greenOffset.toDouble())
            put("blueOffset", p.blueOffset.toDouble())
            put("fade", p.fade.toDouble())
        })
        put("mask", JSONObject().apply {
            val m = n.mask
            put("gradientMode", m.gradientMode.name)
            put("gradStartX", m.gradStartX.toDouble())
            put("gradStartY", m.gradStartY.toDouble())
            put("gradEndX", m.gradEndX.toDouble())
            put("gradEndY", m.gradEndY.toDouble())
            put("inverted", m.inverted)
            put("feather", m.feather.toDouble())
            put("opacity", m.opacity.toDouble())
            put("strokes", JSONArray().apply {
                m.strokes.forEach { st ->
                    put(JSONObject().apply {
                        put("isEraser", st.isEraser)
                        put("brushSizeRatio", st.brushSizeRatio.toDouble())
                        put("hardness", st.hardness.toDouble())
                        put("flow", st.flow.toDouble())
                        put("points", JSONArray().apply {
                            st.points.forEach { pt ->
                                put(JSONObject().apply {
                                    put("x", pt.x.toDouble())
                                    put("y", pt.y.toDouble())
                                })
                            }
                        })
                    })
                }
            })
        })
    }

    private fun deserializeEffectNode(o: JSONObject): AppliedEffectNode {
        val fxType = enumOrDefault(o.optString("type"), VisualEffectType.GAUSSIAN_BLUR)
        val po = o.optJSONObject("params")
        val defaults = fxType.defaultParams()
        val params = if (po == null) defaults else EffectParams(
            intensity = po.optDouble("intensity", defaults.intensity.toDouble()).toFloat(),
            opacity = po.optDouble("opacity", defaults.opacity.toDouble()).toFloat(),
            radius = po.optDouble("radius", defaults.radius.toDouble()).toFloat(),
            distance = po.optDouble("distance", defaults.distance.toDouble()).toFloat(),
            angle = po.optDouble("angle", defaults.angle.toDouble()).toFloat(),
            strength = po.optDouble("strength", defaults.strength.toDouble()).toFloat(),
            feather = po.optDouble("feather", defaults.feather.toDouble()).toFloat(),
            threshold = po.optDouble("threshold", defaults.threshold.toDouble()).toFloat(),
            maskRefinement = po.optDouble("maskRefinement", defaults.maskRefinement.toDouble()).toFloat(),
            centerX = po.optDouble("centerX", defaults.centerX.toDouble()).toFloat(),
            centerY = po.optDouble("centerY", defaults.centerY.toDouble()).toFloat(),
            size = po.optDouble("size", defaults.size.toDouble()).toFloat(),
            blur = po.optDouble("blur", defaults.blur.toDouble()).toFloat(),
            colorInt = po.optInt("colorInt", defaults.colorInt),
            temperature = po.optDouble("temperature", defaults.temperature.toDouble()).toFloat(),
            tint = po.optDouble("tint", defaults.tint.toDouble()).toFloat(),
            exposure = po.optDouble("exposure", defaults.exposure.toDouble()).toFloat(),
            contrast = po.optDouble("contrast", defaults.contrast.toDouble()).toFloat(),
            highlights = po.optDouble("highlights", defaults.highlights.toDouble()).toFloat(),
            shadows = po.optDouble("shadows", defaults.shadows.toDouble()).toFloat(),
            saturation = po.optDouble("saturation", defaults.saturation.toDouble()).toFloat(),
            vibrance = po.optDouble("vibrance", defaults.vibrance.toDouble()).toFloat(),
            roundness = po.optDouble("roundness", defaults.roundness.toDouble()).toFloat(),
            redOffset = po.optDouble("redOffset", defaults.redOffset.toDouble()).toFloat(),
            greenOffset = po.optDouble("greenOffset", defaults.greenOffset.toDouble()).toFloat(),
            blueOffset = po.optDouble("blueOffset", defaults.blueOffset.toDouble()).toFloat(),
            fade = po.optDouble("fade", defaults.fade.toDouble()).toFloat()
        )
        val mo = o.optJSONObject("mask")
        val mask = if (mo == null) EffectMaskConfig() else EffectMaskConfig(
            strokes = mo.optJSONArray("strokes")?.let { arr ->
                buildList {
                    for (i in 0 until arr.length()) {
                        val so = arr.optJSONObject(i) ?: continue
                        val pts = so.optJSONArray("points")?.let { pa ->
                            buildList {
                                for (j in 0 until pa.length()) {
                                    val pt = pa.optJSONObject(j) ?: continue
                                    add(MaskPoint(pt.optDouble("x", 0.5).toFloat(), pt.optDouble("y", 0.5).toFloat()))
                                }
                            }
                        } ?: emptyList()
                        add(
                            MaskStroke(
                                points = pts,
                                isEraser = so.optBoolean("isEraser", false),
                                brushSizeRatio = so.optDouble("brushSizeRatio", 0.08).toFloat(),
                                hardness = so.optDouble("hardness", 0.65).toFloat(),
                                flow = so.optDouble("flow", 0.85).toFloat()
                            )
                        )
                    }
                }
            } ?: emptyList(),
            gradientMode = enumOrDefault(mo.optString("gradientMode"), MaskGradientMode.NONE),
            gradStartX = mo.optDouble("gradStartX", 0.2).toFloat(),
            gradStartY = mo.optDouble("gradStartY", 0.2).toFloat(),
            gradEndX = mo.optDouble("gradEndX", 0.8).toFloat(),
            gradEndY = mo.optDouble("gradEndY", 0.8).toFloat(),
            inverted = mo.optBoolean("inverted", false),
            feather = mo.optDouble("feather", 20.0).toFloat(),
            opacity = mo.optDouble("opacity", 100.0).toFloat()
        )

        return AppliedEffectNode(
            id = o.optString("id", "fx_${UUID.randomUUID()}"),
            type = fxType,
            enabled = o.optBoolean("enabled", true),
            blendMode = enumOrDefault(o.optString("blendMode"), fxType.defaultBlendMode),
            targetLayerId = o.optString("targetLayerId", ""),
            params = params,
            mask = mask
        )
    }

    private fun serializeImageOverlay(l: ImageOverlayLayer): JSONObject = JSONObject().apply {
        put("id", l.id)
        if (l.customName != null) put("customName", l.customName)
        put("cachedImagePath", l.cachedImagePath)
        put("x", l.x.toDouble())
        put("y", l.y.toDouble())
        put("widthRatio", l.widthRatio.toDouble())
        put("heightRatio", l.heightRatio.toDouble())
        put("rotationDegrees", l.rotationDegrees.toDouble())
        put("opacity", l.opacity.toDouble())
        put("blendMode", l.blendMode.name)
        put("aspectLocked", l.aspectLocked)
        put("isVisible", l.isVisible)
        put("lockMode", l.lockMode.name)
        if (l.parentGroupId != null) put("parentGroupId", l.parentGroupId)
        put("adjustments", serializeAdjustments(l.adjustments))
        put("filter", serializeFilter(l.filter))
        put("cropLeft", l.cropRect.left.toDouble())
        put("cropTop", l.cropRect.top.toDouble())
        put("cropRight", l.cropRect.right.toDouble())
        put("cropBottom", l.cropRect.bottom.toDouble())
        put("straightenDegrees", l.straightenDegrees.toDouble())
        put("flipHorizontal", l.flipHorizontal)
        put("flipVertical", l.flipVertical)
        put("shadow", serializeShadow(l.shadow))
    }

    private fun deserializeImageOverlay(o: JSONObject, restoredMap: Map<String, String>): ImageOverlayLayer {
        val rawPath = o.optString("cachedImagePath", "")
        return ImageOverlayLayer(
            id = o.optString("id", "img_${UUID.randomUUID()}"),
            customName = o.optString("customName", "").ifBlank { null },
            cachedImagePath = restoredMap[rawPath] ?: rawPath,
            x = o.optDouble("x", 0.5).toFloat(),
            y = o.optDouble("y", 0.5).toFloat(),
            widthRatio = o.optDouble("widthRatio", 0.42).toFloat(),
            heightRatio = o.optDouble("heightRatio", 0.42).toFloat(),
            rotationDegrees = when {
                o.has("rotationDegrees") -> o.optDouble("rotationDegrees", 0.0).toFloat()
                o.has("rotation") -> o.optDouble("rotation", 0.0).toFloat()
                else -> 0f
            },
            opacity = when {
                o.has("opacity") -> o.optDouble("opacity", 1.0).toFloat()
                o.has("alpha") -> o.optDouble("alpha", 1.0).toFloat()
                else -> 1f
            },
            blendMode = enumOrDefault(o.optString("blendMode"), LayerBlendMode.NORMAL),
            aspectLocked = o.optBoolean("aspectLocked", true),
            isVisible = o.optBoolean("isVisible", true),
            lockMode = enumOrDefault(o.optString("lockMode"), LayerLockMode.NONE),
            parentGroupId = o.optString("parentGroupId", "").ifBlank { null },
            adjustments = deserializeAdjustments(o.optJSONObject("adjustments")),
            filter = deserializeFilter(o.optJSONObject("filter")),
            cropRect = NormalizedRect(
                left = o.optDouble("cropLeft", 0.0).toFloat(),
                top = o.optDouble("cropTop", 0.0).toFloat(),
                right = o.optDouble("cropRight", 1.0).toFloat(),
                bottom = o.optDouble("cropBottom", 1.0).toFloat()
            ),
            straightenDegrees = o.optDouble("straightenDegrees", 0.0).toFloat(),
            flipHorizontal = o.optBoolean("flipHorizontal", false),
            flipVertical = o.optBoolean("flipVertical", false),
            shadow = deserializeShadow(o.optJSONObject("shadow"), defaultEnabled = false)
        )
    }

    private fun serializeMergedLayer(l: MergedOverlayLayer): JSONObject = JSONObject().apply {
        put("id", l.id)
        put("customName", l.customName)
        put("bakedPngPath", l.bakedPngPath)
        put("x", l.x.toDouble())
        put("y", l.y.toDouble())
        put("widthRatio", l.widthRatio.toDouble())
        put("heightRatio", l.heightRatio.toDouble())
        put("rotationDegrees", l.rotationDegrees.toDouble())
        put("opacity", l.opacity.toDouble())
        put("blendMode", l.blendMode.name)
        put("aspectLocked", l.aspectLocked)
        put("isVisible", l.isVisible)
        put("isLocked", l.isLocked)
        put("lockMode", l.lockMode.name)
        if (l.parentGroupId != null) put("parentGroupId", l.parentGroupId)
        put("adjustments", serializeAdjustments(l.adjustments))
        put("filter", serializeFilter(l.filter))
        put("cropLeft", l.cropRect.left.toDouble())
        put("cropTop", l.cropRect.top.toDouble())
        put("cropRight", l.cropRect.right.toDouble())
        put("cropBottom", l.cropRect.bottom.toDouble())
        put("straightenDegrees", l.straightenDegrees.toDouble())
        put("flipHorizontal", l.flipHorizontal)
        put("flipVertical", l.flipVertical)
        put("shadow", serializeShadow(l.shadow))
    }

    private fun deserializeMergedLayer(o: JSONObject, restoredMap: Map<String, String>): MergedOverlayLayer {
        val rawPath = o.optString("bakedPngPath", "")
        return MergedOverlayLayer(
            id = o.optString("id", "merged_${UUID.randomUUID()}"),
            customName = o.optString("customName", "Merged Layer"),
            bakedPngPath = restoredMap[rawPath] ?: rawPath,
            x = o.optDouble("x", 0.5).toFloat(),
            y = o.optDouble("y", 0.5).toFloat(),
            widthRatio = o.optDouble("widthRatio", 1.0).toFloat(),
            heightRatio = o.optDouble("heightRatio", 1.0).toFloat(),
            rotationDegrees = o.optDouble("rotationDegrees", 0.0).toFloat(),
            opacity = o.optDouble("opacity", 1.0).toFloat(),
            blendMode = enumOrDefault(o.optString("blendMode"), LayerBlendMode.NORMAL),
            aspectLocked = o.optBoolean("aspectLocked", true),
            isVisible = o.optBoolean("isVisible", true),
            isLocked = o.optBoolean("isLocked", false),
            lockMode = enumOrDefault(o.optString("lockMode"), LayerLockMode.NONE),
            parentGroupId = o.optString("parentGroupId", "").ifBlank { null },
            adjustments = deserializeAdjustments(o.optJSONObject("adjustments")),
            filter = deserializeFilter(o.optJSONObject("filter")),
            cropRect = NormalizedRect(
                left = o.optDouble("cropLeft", 0.0).toFloat(),
                top = o.optDouble("cropTop", 0.0).toFloat(),
                right = o.optDouble("cropRight", 1.0).toFloat(),
                bottom = o.optDouble("cropBottom", 1.0).toFloat()
            ),
            straightenDegrees = o.optDouble("straightenDegrees", 0.0).toFloat(),
            flipHorizontal = o.optBoolean("flipHorizontal", false),
            flipVertical = o.optBoolean("flipVertical", false),
            shadow = deserializeShadow(o.optJSONObject("shadow"), defaultEnabled = false)
        )
    }

    private fun serializeGroup(g: LayerGroup): JSONObject = JSONObject().apply {
        put("id", g.id)
        put("name", g.name)
        put("isVisible", g.isVisible)
        put("lockMode", g.lockMode.name)
        put("opacity", g.opacity.toDouble())
        put("isCollapsed", g.isCollapsed)
        put("scale", g.scale.toDouble())
        put("rotationDegrees", g.rotationDegrees.toDouble())
        if (g.parentGroupId != null) put("parentGroupId", g.parentGroupId)
    }

    private fun deserializeGroup(o: JSONObject): LayerGroup = LayerGroup(
        id = o.optString("id", "group_${UUID.randomUUID()}"),
        name = o.optString("name", "Group"),
        isVisible = o.optBoolean("isVisible", true),
        lockMode = enumOrDefault(o.optString("lockMode"), LayerLockMode.NONE),
        opacity = o.optDouble("opacity", 1.0).toFloat(),
        isCollapsed = o.optBoolean("isCollapsed", false),
        scale = o.optDouble("scale", 1.0).toFloat(),
        rotationDegrees = o.optDouble("rotationDegrees", 0.0).toFloat(),
        parentGroupId = o.optString("parentGroupId", "").ifBlank { null }
    )

    private fun serializeTextLayer(l: TextOverlayLayer): JSONObject = JSONObject().apply {
        put("id", l.id)
        if (l.customName != null) put("customName", l.customName)
        put("text", l.text)
        put("fontId", l.fontId)
        put("colorInt", l.colorInt)
        put("opacity", l.opacity.toDouble())
        put("gradient", serializeGradient(l.gradient))
        put("fontSizeSp", l.fontSizeSp.toDouble())
        put("isBold", l.isBold)
        put("isItalic", l.isItalic)
        put("isUnderline", l.isUnderline)
        put("letterSpacing", l.letterSpacing.toDouble())
        put("lineSpacingMult", l.lineSpacingMult.toDouble())
        put("alignment", l.alignment.name)
        put("x", l.x.toDouble())
        put("y", l.y.toDouble())
        put("scale", l.scale.toDouble())
        put("rotationDegrees", l.rotationDegrees.toDouble())
        put("flipHorizontal", l.flipHorizontal)
        put("flipVertical", l.flipVertical)
        put("background", JSONObject().apply {
            val b = l.background
            put("shape", b.shape.name)
            put("solidColor", b.solidColor)
            put("useGradient", b.useGradient)
            put("gradient", serializeGradient(b.gradient))
            put("opacity", b.opacity.toDouble())
            put("cornerRadiusDp", b.cornerRadiusDp.toDouble())
            put("paddingDp", b.paddingDp.toDouble())
            put("rotationOffsetDegrees", b.rotationOffsetDegrees.toDouble())
            put("borderColor", b.borderColor)
            put("borderWidth", b.borderWidth.toDouble())
            put("borderStyle", b.borderStyle.name)
            put("shadowEnabled", b.shadowEnabled)
            put("shadowColor", b.shadowColor)
            put("shadowBlur", b.shadowBlur.toDouble())
        })
        put("shadow", serializeShadow(l.shadow))
        put("extrusion3d", serialize3d(l.extrusion3d))
        put("emboss", JSONObject().apply {
            val e = l.emboss
            put("mode", e.mode.name)
            put("highlightColor", e.highlightColor)
            put("shadowColor", e.shadowColor)
            put("intensity", e.intensity.toDouble())
            put("directionDegrees", e.directionDegrees.toDouble())
            put("depth", e.depth.toDouble())
            put("reliefStrength", e.reliefStrength.toDouble())
            put("surfaceContrast", e.surfaceContrast.toDouble())
        })
        put("outline", serializeOutline(l.outline))
        put("glow", JSONObject().apply {
            val g = l.glow
            put("enabled", g.enabled)
            put("colorInt", g.colorInt)
            put("intensity", g.intensity.toDouble())
            put("radius", g.radius.toDouble())
            put("opacity", g.opacity.toDouble())
            put("isOuterGlow", g.isOuterGlow)
            put("isSoftGlow", g.isSoftGlow)
        })
        put("curve", JSONObject().apply {
            val c = l.curve
            put("mode", c.mode.name)
            put("curvature", c.curvature.toDouble())
            put("scaleX", c.scaleX.toDouble())
            put("scaleY", c.scaleY.toDouble())
        })
        put("blendMode", l.blendMode.name)
        put("isVisible", l.isVisible)
        put("isLocked", l.isLocked)
        put("lockMode", l.lockMode.name)
        put("aspectLocked", l.aspectLocked)
        if (l.parentGroupId != null) put("parentGroupId", l.parentGroupId)
        put("transformMode", l.transformMode.name)
        put("verticalAlignment", l.verticalAlignment.name)
        put("paddingDp", l.paddingDp.toDouble())
        put("boxWidthRatio", l.boxWidthRatio.toDouble())
        put("boxHeightRatio", l.boxHeightRatio.toDouble())
        put("perspectiveX", l.perspectiveX.toDouble())
        put("perspectiveY", l.perspectiveY.toDouble())
        put("customPathPoints", JSONArray().apply {
            l.customPathPoints.forEach { pt ->
                put(JSONObject().apply {
                    put("x", pt.x.toDouble())
                    put("y", pt.y.toDouble())
                })
            }
        })
    }

    private fun deserializeTextLayer(o: JSONObject): TextOverlayLayer {
        val bo = o.optJSONObject("background")
        val eo = o.optJSONObject("emboss")
        val go = o.optJSONObject("glow")
        val co = o.optJSONObject("curve")
        return TextOverlayLayer(
            id = o.optString("id", "text_${UUID.randomUUID()}"),
            customName = o.optString("customName", "").ifBlank { null },
            text = o.optString("text", "Pixora"),
            fontId = o.optString("fontId", "bundled_plus_jakarta"),
            colorInt = if (o.has("colorInt")) o.optInt("colorInt", Color.WHITE) else o.optInt("textColor", Color.WHITE),
            opacity = when {
                o.has("opacity") -> o.optDouble("opacity", 1.0).toFloat()
                o.has("alpha") -> o.optDouble("alpha", 1.0).toFloat()
                else -> 1f
            },
            gradient = deserializeGradient(o.optJSONObject("gradient")),
            fontSizeSp = when {
                o.has("fontSizeSp") -> o.optDouble("fontSizeSp", 32.0).toFloat()
                o.has("fontSize") -> o.optDouble("fontSize", 32.0).toFloat()
                else -> 32f
            },
            isBold = o.optBoolean("isBold", true),
            isItalic = o.optBoolean("isItalic", false),
            isUnderline = o.optBoolean("isUnderline", false),
            letterSpacing = o.optDouble("letterSpacing", 0.0).toFloat(),
            lineSpacingMult = when {
                o.has("lineSpacingMult") -> o.optDouble("lineSpacingMult", 1.1).toFloat()
                o.has("lineSpacing") -> o.optDouble("lineSpacing", 1.1).toFloat()
                else -> 1.1f
            },
            alignment = enumOrDefault(o.optString("alignment"), TextAlignOption.CENTER),
            x = o.optDouble("x", 0.5).toFloat(),
            y = o.optDouble("y", 0.5).toFloat(),
            scale = o.optDouble("scale", 1.0).toFloat(),
            rotationDegrees = when {
                o.has("rotationDegrees") -> o.optDouble("rotationDegrees", 0.0).toFloat()
                o.has("rotation") -> o.optDouble("rotation", 0.0).toFloat()
                else -> 0f
            },
            flipHorizontal = o.optBoolean("flipHorizontal", false),
            flipVertical = o.optBoolean("flipVertical", false),
            background = if (bo == null) TextBackgroundStyle() else TextBackgroundStyle(
                shape = enumOrDefault(bo.optString("shape"), TextBackgroundShape.NONE),
                solidColor = bo.optInt("solidColor", 0xCC121214.toInt()),
                useGradient = bo.optBoolean("useGradient", false),
                gradient = deserializeGradient(bo.optJSONObject("gradient")),
                opacity = bo.optDouble("opacity", 1.0).toFloat(),
                cornerRadiusDp = bo.optDouble("cornerRadiusDp", 14.0).toFloat(),
                paddingDp = bo.optDouble("paddingDp", 14.0).toFloat(),
                rotationOffsetDegrees = bo.optDouble("rotationOffsetDegrees", 0.0).toFloat(),
                borderColor = bo.optInt("borderColor", Color.WHITE),
                borderWidth = bo.optDouble("borderWidth", 0.0).toFloat(),
                borderStyle = enumOrDefault(bo.optString("borderStyle"), StrokeStyleMode.SOLID),
                shadowEnabled = bo.optBoolean("shadowEnabled", false),
                shadowColor = bo.optInt("shadowColor", 0xAA000000.toInt()),
                shadowBlur = bo.optDouble("shadowBlur", 10.0).toFloat()
            ),
            shadow = deserializeShadow(o.optJSONObject("shadow"), defaultEnabled = false),
            extrusion3d = deserialize3d(o.optJSONObject("extrusion3d")),
            emboss = if (eo == null) TextEmbossStyle() else TextEmbossStyle(
                mode = enumOrDefault(eo.optString("mode"), TextEmbossMode.NONE),
                highlightColor = eo.optInt("highlightColor", Color.WHITE),
                shadowColor = eo.optInt("shadowColor", Color.BLACK),
                intensity = eo.optDouble("intensity", 0.7).toFloat(),
                directionDegrees = eo.optDouble("directionDegrees", 315.0).toFloat(),
                depth = eo.optDouble("depth", 5.0).toFloat(),
                reliefStrength = eo.optDouble("reliefStrength", 0.75).toFloat(),
                surfaceContrast = eo.optDouble("surfaceContrast", 0.6).toFloat()
            ),
            outline = deserializeOutline(o.optJSONObject("outline")),
            glow = if (go == null) TextGlowStyle() else TextGlowStyle(
                enabled = go.optBoolean("enabled", false),
                colorInt = go.optInt("colorInt", 0xFFFF525A.toInt()),
                intensity = go.optDouble("intensity", 0.8).toFloat(),
                radius = go.optDouble("radius", 14.0).toFloat(),
                opacity = go.optDouble("opacity", 0.85).toFloat(),
                isOuterGlow = go.optBoolean("isOuterGlow", true),
                isSoftGlow = go.optBoolean("isSoftGlow", true)
            ),
            curve = if (co == null) TextCurveStyle() else TextCurveStyle(
                mode = enumOrDefault(co.optString("mode"), TextCurveMode.NONE),
                curvature = co.optDouble("curvature", 45.0).toFloat(),
                scaleX = co.optDouble("scaleX", 1.0).toFloat(),
                scaleY = co.optDouble("scaleY", 1.0).toFloat()
            ),
            blendMode = enumOrDefault(o.optString("blendMode"), LayerBlendMode.NORMAL),
            isVisible = o.optBoolean("isVisible", true),
            isLocked = o.optBoolean("isLocked", false),
            lockMode = enumOrDefault(o.optString("lockMode"), LayerLockMode.NONE),
            aspectLocked = o.optBoolean("aspectLocked", true),
            parentGroupId = o.optString("parentGroupId", "").ifBlank { null },
            transformMode = enumOrDefault(o.optString("transformMode"), TextTransformMode.NORMAL),
            verticalAlignment = enumOrDefault(o.optString("verticalAlignment"), TextVerticalAlign.CENTER),
            paddingDp = o.optDouble("paddingDp", 0.0).toFloat(),
            boxWidthRatio = o.optDouble("boxWidthRatio", 0.0).toFloat(),
            boxHeightRatio = o.optDouble("boxHeightRatio", 0.0).toFloat(),
            perspectiveX = o.optDouble("perspectiveX", 0.0).toFloat(),
            perspectiveY = o.optDouble("perspectiveY", 0.0).toFloat(),
            customPathPoints = o.optJSONArray("customPathPoints")?.let { arr ->
                buildList {
                    for (i in 0 until arr.length()) {
                        val pt = arr.optJSONObject(i) ?: continue
                        add(TextPathPoint(pt.optDouble("x", 0.0).toFloat(), pt.optDouble("y", 0.0).toFloat()))
                    }
                }
            } ?: emptyList()
        )
    }

    private fun serializeShapeLayer(l: ShapeOverlayLayer): JSONObject = JSONObject().apply {
        put("id", l.id)
        if (l.customName != null) put("customName", l.customName)
        put("type", l.type.name)
        put("x", l.x.toDouble())
        put("y", l.y.toDouble())
        put("widthRatio", l.widthRatio.toDouble())
        put("heightRatio", l.heightRatio.toDouble())
        put("rotationDegrees", l.rotationDegrees.toDouble())
        put("flipHorizontal", l.flipHorizontal)
        put("flipVertical", l.flipVertical)
        put("opacity", l.opacity.toDouble())
        put("aspectLocked", l.aspectLocked)
        put("fillColor", l.fillColor)
        put("useGradient", l.useGradient)
        put("gradient", serializeGradient(l.gradient))
        put("strokeColor", l.strokeColor)
        put("strokeWidth", l.strokeWidth.toDouble())
        put("strokeStyle", l.strokeStyle.name)
        put("cornerRadiusRatio", l.cornerRadiusRatio.toDouble())
        put("shadow", serializeShadow(l.shadow))
        put("extrusion3d", serialize3d(l.extrusion3d))
        put("emboss", serializeShapeEmboss(l.emboss))
        put("bevel", JSONObject().apply {
            put("enabled", l.bevel.enabled)
            put("isInnerBevel", l.bevel.isInnerBevel)
            put("bevelSize", l.bevel.bevelSize.toDouble())
            put("bevelDepth", l.bevel.bevelDepth.toDouble())
            put("highlightIntensity", l.bevel.highlightIntensity.toDouble())
            put("shadowIntensity", l.bevel.shadowIntensity.toDouble())
        })
        put("glow", serializeShapeGlow(l.glow))
        put("surface", JSONObject().apply {
            put("metallicIntensity", l.surface.metallicIntensity.toDouble())
            put("glassIntensity", l.surface.glassIntensity.toDouble())
            put("softLightingIntensity", l.surface.softLightingIntensity.toDouble())
            put("gradientDepthIntensity", l.surface.gradientDepthIntensity.toDouble())
            put("highlightIntensity", l.surface.highlightIntensity.toDouble())
            put("highlightColor", l.surface.highlightColor)
            put("directionalLightDegrees", l.surface.directionalLightDegrees.toDouble())
        })
        put("blendMode", l.blendMode.name)
        put("isVisible", l.isVisible)
        put("lockMode", l.lockMode.name)
        put("isLocked", l.isLocked)
        if (l.parentGroupId != null) put("parentGroupId", l.parentGroupId)
        put("polygonSides", l.polygonSides)
        put("starPoints", l.starPoints)
        put("starInnerRadiusRatio", l.starInnerRadiusRatio.toDouble())
        put("fillOpacity", l.fillOpacity.toDouble())
        put("strokeOpacity", l.strokeOpacity.toDouble())
        put("strokeAlignment", l.strokeAlignment.name)
        put("strokeUseGradient", l.strokeUseGradient)
        put("strokeGradient", serializeGradient(l.strokeGradient))
        put("blurRadius", l.blurRadius.toDouble())
        put("innerShadow", serializeShadow(l.innerShadow))
        put("useCustomVectorPath", l.useCustomVectorPath)
        if (l.svgSourceTag != null) put("svgSourceTag", l.svgSourceTag)
        l.vectorPath?.let { put("vectorPath", serializeVectorPath(it)) }
    }

    private fun deserializeShapeLayer(o: JSONObject): ShapeOverlayLayer {
        val rawType = o.optString("type", "").ifBlank { o.optString("shapeType", "") }
        val type = enumOrDefault(rawType, ShapeType.RECTANGLE)
        val bv = o.optJSONObject("bevel")
        val sf = o.optJSONObject("surface")
        val resolvedFillOpacity = when {
            o.has("fillOpacity") -> o.optDouble("fillOpacity", 1.0).toFloat()
            o.has("fillAlpha") -> o.optDouble("fillAlpha", 1.0).toFloat()
            else -> 1f
        }.coerceIn(0f, 1f)
        val resolvedStrokeOpacity = when {
            o.has("strokeOpacity") -> o.optDouble("strokeOpacity", 1.0).toFloat()
            o.has("strokeAlpha") -> o.optDouble("strokeAlpha", 1.0).toFloat()
            else -> 1f
        }.coerceIn(0f, 1f)
        return ShapeOverlayLayer(
            id = o.optString("id", "shape_${UUID.randomUUID()}"),
            customName = o.optString("customName", "").ifBlank { null },
            type = type,
            x = o.optDouble("x", 0.5).toFloat(),
            y = o.optDouble("y", 0.5).toFloat(),
            widthRatio = o.optDouble("widthRatio", type.defaultWidthRatio.toDouble()).toFloat(),
            heightRatio = o.optDouble("heightRatio", type.defaultHeightRatio.toDouble()).toFloat(),
            rotationDegrees = when {
                o.has("rotationDegrees") -> o.optDouble("rotationDegrees", 0.0).toFloat()
                o.has("rotation") -> o.optDouble("rotation", 0.0).toFloat()
                else -> 0f
            },
            flipHorizontal = o.optBoolean("flipHorizontal", false),
            flipVertical = o.optBoolean("flipVertical", false),
            opacity = when {
                o.has("opacity") -> o.optDouble("opacity", 1.0).toFloat()
                o.has("alpha") -> o.optDouble("alpha", 1.0).toFloat()
                else -> 1f
            }.coerceIn(0f, 1f),
            aspectLocked = o.optBoolean("aspectLocked", true),
            fillColor = o.optInt("fillColor", 0xFFFF525A.toInt()),
            useGradient = o.optBoolean("useGradient", false),
            gradient = deserializeGradient(o.optJSONObject("gradient")),
            strokeColor = o.optInt("strokeColor", Color.WHITE),
            strokeWidth = o.optDouble("strokeWidth", 0.0).toFloat(),
            strokeStyle = enumOrDefault(o.optString("strokeStyle"), StrokeStyleMode.SOLID),
            cornerRadiusRatio = o.optDouble("cornerRadiusRatio", 0.18).toFloat(),
            shadow = deserializeShadow(o.optJSONObject("shadow"), defaultEnabled = false),
            extrusion3d = deserialize3d(o.optJSONObject("extrusion3d")),
            emboss = deserializeShapeEmboss(o.optJSONObject("emboss")),
            bevel = if (bv == null) ShapeBevelStyle() else ShapeBevelStyle(
                enabled = bv.optBoolean("enabled", false),
                isInnerBevel = bv.optBoolean("isInnerBevel", true),
                bevelSize = bv.optDouble("bevelSize", 8.0).toFloat(),
                bevelDepth = bv.optDouble("bevelDepth", 6.0).toFloat(),
                highlightIntensity = bv.optDouble("highlightIntensity", 0.8).toFloat(),
                shadowIntensity = bv.optDouble("shadowIntensity", 0.75).toFloat()
            ),
            glow = deserializeShapeGlow(o.optJSONObject("glow")),
            surface = if (sf == null) ShapeSurfaceStyle() else ShapeSurfaceStyle(
                metallicIntensity = sf.optDouble("metallicIntensity", 0.0).toFloat(),
                glassIntensity = sf.optDouble("glassIntensity", 0.0).toFloat(),
                softLightingIntensity = sf.optDouble("softLightingIntensity", 0.0).toFloat(),
                gradientDepthIntensity = sf.optDouble("gradientDepthIntensity", 0.0).toFloat(),
                highlightIntensity = sf.optDouble("highlightIntensity", 0.0).toFloat(),
                highlightColor = sf.optInt("highlightColor", Color.WHITE),
                directionalLightDegrees = sf.optDouble("directionalLightDegrees", 315.0).toFloat()
            ),
            blendMode = enumOrDefault(o.optString("blendMode"), LayerBlendMode.NORMAL),
            isVisible = o.optBoolean("isVisible", true),
            lockMode = enumOrDefault(o.optString("lockMode"), LayerLockMode.NONE),
            isLocked = o.optBoolean("isLocked", false),
            parentGroupId = o.optString("parentGroupId", "").ifBlank { null },
            polygonSides = o.optInt("polygonSides", 6).coerceIn(3, 16),
            starPoints = o.optInt("starPoints", 5).coerceIn(3, 16),
            starInnerRadiusRatio = o.optDouble("starInnerRadiusRatio", 0.44).toFloat(),
            fillOpacity = resolvedFillOpacity,
            strokeOpacity = resolvedStrokeOpacity,
            strokeAlignment = enumOrDefault(o.optString("strokeAlignment"), StrokeAlignment.CENTER),
            strokeUseGradient = o.optBoolean("strokeUseGradient", false),
            strokeGradient = deserializeGradient(o.optJSONObject("strokeGradient")),
            blurRadius = o.optDouble("blurRadius", 0.0).toFloat(),
            innerShadow = deserializeShadow(o.optJSONObject("innerShadow"), defaultEnabled = false)
                .copy(mode = TextShadowMode.INNER),
            vectorPath = deserializeVectorPath(o.optJSONObject("vectorPath")),
            useCustomVectorPath = o.optBoolean("useCustomVectorPath", false),
            svgSourceTag = o.optString("svgSourceTag", "").ifBlank { null }
        )
    }

    private fun serializeVectorPath(vp: VectorPathData): JSONObject = JSONObject().apply {
        put("fillRuleEvenOdd", vp.fillRuleEvenOdd)
        put("subpaths", JSONArray().apply {
            vp.subpaths.forEach { sp ->
                put(JSONObject().apply {
                    put("closed", sp.closed)
                    put("points", JSONArray().apply {
                        sp.points.forEach { pt ->
                            put(JSONObject().apply {
                                put("x", pt.x.toDouble())
                                put("y", pt.y.toDouble())
                                put("inDx", pt.inDx.toDouble())
                                put("inDy", pt.inDy.toDouble())
                                put("outDx", pt.outDx.toDouble())
                                put("outDy", pt.outDy.toDouble())
                                put("mode", pt.mode.name)
                            })
                        }
                    })
                })
            }
        })
    }

    private fun deserializeVectorPath(o: JSONObject?): VectorPathData? {
        if (o == null) return null
        val spArr = o.optJSONArray("subpaths") ?: return null
        val subpaths = buildList {
            for (i in 0 until spArr.length()) {
                val spObj = spArr.optJSONObject(i) ?: continue
                val ptsArr = spObj.optJSONArray("points")
                val points = if (ptsArr == null) emptyList() else buildList {
                    for (j in 0 until ptsArr.length()) {
                        val ptObj = ptsArr.optJSONObject(j) ?: continue
                        add(
                            VectorPoint(
                                x = ptObj.optDouble("x", 0.0).toFloat(),
                                y = ptObj.optDouble("y", 0.0).toFloat(),
                                inDx = ptObj.optDouble("inDx", 0.0).toFloat(),
                                inDy = ptObj.optDouble("inDy", 0.0).toFloat(),
                                outDx = ptObj.optDouble("outDx", 0.0).toFloat(),
                                outDy = ptObj.optDouble("outDy", 0.0).toFloat(),
                                mode = enumOrDefault(ptObj.optString("mode"), VectorPointMode.CORNER)
                            )
                        )
                    }
                }
                add(VectorSubpath(points = points, closed = spObj.optBoolean("closed", true)))
            }
        }
        return VectorPathData(subpaths = subpaths, fillRuleEvenOdd = o.optBoolean("fillRuleEvenOdd", false))
    }

    private fun serializeStickerLayer(l: StickerOverlayLayer): JSONObject = JSONObject().apply {
        put("id", l.id)
        if (l.customName != null) put("customName", l.customName)
        if (l.assetId != null) put("assetId", l.assetId)
        if (l.assetPath != null) put("assetPath", l.assetPath)
        put("assetFormat", l.assetFormat.name)
        put("drawableRes", l.drawableRes)
        put("labelRes", l.labelRes)
        put("x", l.x.toDouble())
        put("y", l.y.toDouble())
        put("scale", l.scale.toDouble())
        put("widthRatio", l.widthRatio.toDouble())
        put("heightRatio", l.heightRatio.toDouble())
        put("rotationDegrees", l.rotationDegrees.toDouble())
        put("flipHorizontal", l.flipHorizontal)
        put("flipVertical", l.flipVertical)
        put("opacity", l.opacity.toDouble())
        put("aspectLocked", l.aspectLocked)
        put("shadow", serializeShadow(l.shadow))
        put("glow", serializeShapeGlow(l.glow))
        put("outline", serializeOutline(l.outline))
        put("emboss", serializeShapeEmboss(l.emboss))
        put("extrusion3d", serialize3d(l.extrusion3d))
        put("blurRadius", l.blurRadius.toDouble())
        put("colorAdjustment", JSONObject().apply {
            put("tintColor", l.colorAdjustment.tintColor)
            put("tintIntensity", l.colorAdjustment.tintIntensity.toDouble())
            put("brightness", l.colorAdjustment.brightness.toDouble())
            put("contrast", l.colorAdjustment.contrast.toDouble())
            put("saturation", l.colorAdjustment.saturation.toDouble())
        })
        l.frameStyle?.let { f ->
            put("frameStyle", JSONObject().apply {
                put("category", f.category.name)
                put("presetId", f.presetId)
                put("primaryColor", f.primaryColor)
                put("secondaryColor", f.secondaryColor)
                put("thicknessPx", f.thicknessPx.toDouble())
                put("cornerRadiusDp", f.cornerRadiusDp.toDouble())
            })
        }
        put("blendMode", l.blendMode.name)
        put("isVisible", l.isVisible)
        put("isLocked", l.isLocked)
        put("lockMode", l.lockMode.name)
        if (l.parentGroupId != null) put("parentGroupId", l.parentGroupId)
    }

    private fun deserializeStickerLayer(o: JSONObject, restoredMap: Map<String, String>): StickerOverlayLayer {
        val rawPath = o.optString("assetPath", "").ifBlank { null }
        val ca = o.optJSONObject("colorAdjustment")
        val fs = o.optJSONObject("frameStyle")
        return StickerOverlayLayer(
            id = o.optString("id", "sticker_${UUID.randomUUID()}"),
            customName = o.optString("customName", "").ifBlank { null },
            assetId = o.optString("assetId", "").ifBlank { null },
            assetPath = rawPath?.let { restoredMap[it] ?: it },
            assetFormat = enumOrDefault(o.optString("assetFormat"), StickerFormat.VECTOR_DRAWABLE),
            drawableRes = o.optInt("drawableRes", 0),
            labelRes = o.optInt("labelRes", 0),
            x = o.optDouble("x", 0.5).toFloat(),
            y = o.optDouble("y", 0.5).toFloat(),
            scale = o.optDouble("scale", 0.22).toFloat(),
            widthRatio = o.optDouble("widthRatio", 0.22).toFloat(),
            heightRatio = o.optDouble("heightRatio", 0.22).toFloat(),
            rotationDegrees = when {
                o.has("rotationDegrees") -> o.optDouble("rotationDegrees", 0.0).toFloat()
                o.has("rotation") -> o.optDouble("rotation", 0.0).toFloat()
                else -> 0f
            },
            flipHorizontal = o.optBoolean("flipHorizontal", false),
            flipVertical = o.optBoolean("flipVertical", false),
            opacity = when {
                o.has("opacity") -> o.optDouble("opacity", 1.0).toFloat()
                o.has("alpha") -> o.optDouble("alpha", 1.0).toFloat()
                else -> 1f
            },
            aspectLocked = o.optBoolean("aspectLocked", true),
            shadow = deserializeShadow(o.optJSONObject("shadow"), defaultEnabled = false),
            glow = deserializeShapeGlow(o.optJSONObject("glow")),
            outline = deserializeOutline(o.optJSONObject("outline")),
            emboss = deserializeShapeEmboss(o.optJSONObject("emboss")),
            extrusion3d = deserialize3d(o.optJSONObject("extrusion3d")),
            blurRadius = o.optDouble("blurRadius", 0.0).toFloat(),
            colorAdjustment = if (ca == null) StickerColorAdjustment() else StickerColorAdjustment(
                tintColor = ca.optInt("tintColor", 0xFFFF525A.toInt()),
                tintIntensity = ca.optDouble("tintIntensity", 0.0).toFloat(),
                brightness = ca.optDouble("brightness", 0.0).toFloat(),
                contrast = ca.optDouble("contrast", 0.0).toFloat(),
                saturation = ca.optDouble("saturation", 0.0).toFloat()
            ),
            frameStyle = if (fs == null) null else StickerFrameStyle(
                category = enumOrDefault(fs.optString("category"), FrameCategory.MINIMAL),
                presetId = fs.optString("presetId", "frame_minimal_clean"),
                primaryColor = fs.optInt("primaryColor", Color.WHITE),
                secondaryColor = fs.optInt("secondaryColor", 0xFFFF525A.toInt()),
                thicknessPx = fs.optDouble("thicknessPx", 12.0).toFloat(),
                cornerRadiusDp = fs.optDouble("cornerRadiusDp", 18.0).toFloat()
            ),
            blendMode = enumOrDefault(o.optString("blendMode"), LayerBlendMode.NORMAL),
            isVisible = o.optBoolean("isVisible", true),
            isLocked = o.optBoolean("isLocked", false),
            lockMode = enumOrDefault(o.optString("lockMode"), LayerLockMode.NONE),
            parentGroupId = o.optString("parentGroupId", "").ifBlank { null }
        )
    }

    private fun serializeGradient(g: TextGradientConfig): JSONObject = JSONObject().apply {
        put("enabled", g.enabled)
        put("isRadial", g.isRadial || g.effectiveGradientType() == GradientType.RADIAL)
        put("gradientType", g.effectiveGradientType().name)
        put("colors", JSONArray().apply { g.colors.forEach { put(it) } })
        put("stops", JSONArray().apply { g.stops.forEach { put(it.toDouble()) } })
        put("angleDegrees", g.angleDegrees.toDouble())
        put("centerX", g.centerX.toDouble())
        put("centerY", g.centerY.toDouble())
    }

    private fun deserializeGradient(o: JSONObject?): TextGradientConfig {
        if (o == null) return TextGradientConfig()
        val colors = o.optJSONArray("colors")?.let { a ->
            buildList { for (i in 0 until a.length()) add(a.optInt(i)) }
        }?.takeIf { it.isNotEmpty() } ?: listOf(0xFFFF5E4D.toInt(), 0xFFEC3874.toInt())
        val stops = o.optJSONArray("stops")?.let { a ->
            buildList { for (i in 0 until a.length()) add(a.optDouble(i).toFloat()) }
        }?.takeIf { it.isNotEmpty() } ?: listOf(0f, 1f)
        val isRadial = o.optBoolean("isRadial", false)
        val gradType = enumOrDefault(
            o.optString("gradientType"),
            if (isRadial) GradientType.RADIAL else GradientType.LINEAR
        )
        return TextGradientConfig(
            enabled = o.optBoolean("enabled", false),
            isRadial = isRadial || gradType == GradientType.RADIAL,
            colors = colors,
            stops = stops,
            angleDegrees = o.optDouble("angleDegrees", 0.0).toFloat(),
            centerX = o.optDouble("centerX", 0.5).toFloat(),
            centerY = o.optDouble("centerY", 0.5).toFloat(),
            gradientType = gradType
        )
    }

    private fun serializeShadow(s: TextShadowStyle): JSONObject = JSONObject().apply {
        put("enabled", s.enabled)
        put("colorInt", s.colorInt)
        put("opacity", s.opacity.toDouble())
        put("blurRadius", s.blurRadius.toDouble())
        put("distance", s.distance.toDouble())
        put("angleDegrees", s.angleDegrees.toDouble())
        put("offsetX", s.offsetX.toDouble())
        put("offsetY", s.offsetY.toDouble())
        put("spread", s.spread.toDouble())
        put("mode", s.mode.name)
        put("innerEnabled", s.innerEnabled)
        put("innerColorInt", s.innerColorInt)
        put("innerBlurRadius", s.innerBlurRadius.toDouble())
        put("innerDistance", s.innerDistance.toDouble())
    }

    private fun deserializeShadow(o: JSONObject?, defaultEnabled: Boolean): TextShadowStyle {
        if (o == null) return TextShadowStyle(enabled = defaultEnabled)
        return TextShadowStyle(
            enabled = o.optBoolean("enabled", defaultEnabled),
            colorInt = o.optInt("colorInt", 0xAA000000.toInt()),
            opacity = o.optDouble("opacity", 0.72).toFloat(),
            blurRadius = o.optDouble("blurRadius", 8.0).toFloat(),
            distance = o.optDouble("distance", 5.0).toFloat(),
            angleDegrees = o.optDouble("angleDegrees", 45.0).toFloat(),
            offsetX = o.optDouble("offsetX", 0.0).toFloat(),
            offsetY = o.optDouble("offsetY", 0.0).toFloat(),
            spread = o.optDouble("spread", 0.0).toFloat(),
            mode = enumOrDefault(o.optString("mode"), TextShadowMode.SOFT_OUTER),
            innerEnabled = o.optBoolean("innerEnabled", false),
            innerColorInt = o.optInt("innerColorInt", 0xAA000000.toInt()),
            innerBlurRadius = o.optDouble("innerBlurRadius", 6.0).toFloat(),
            innerDistance = o.optDouble("innerDistance", 3.0).toFloat()
        )
    }

    private fun serialize3d(s: Text3DStyle): JSONObject = JSONObject().apply {
        put("enabled", s.enabled)
        put("depth", s.depth.toDouble())
        put("colorInt", s.colorInt)
        put("angleDegrees", s.angleDegrees.toDouble())
        put("shadowEnabled", s.shadowEnabled)
        put("shadowDepth", s.shadowDepth.toDouble())
        put("highlightColor", s.highlightColor)
        put("highlightIntensity", s.highlightIntensity.toDouble())
        put("perspectiveX", s.perspectiveX.toDouble())
        put("perspectiveY", s.perspectiveY.toDouble())
    }

    private fun deserialize3d(o: JSONObject?): Text3DStyle {
        if (o == null) return Text3DStyle()
        return Text3DStyle(
            enabled = o.optBoolean("enabled", false),
            depth = o.optDouble("depth", 12.0).toFloat(),
            colorInt = o.optInt("colorInt", 0xFF7A1C38.toInt()),
            angleDegrees = o.optDouble("angleDegrees", 45.0).toFloat(),
            shadowEnabled = o.optBoolean("shadowEnabled", true),
            shadowDepth = o.optDouble("shadowDepth", 10.0).toFloat(),
            highlightColor = o.optInt("highlightColor", Color.WHITE),
            highlightIntensity = o.optDouble("highlightIntensity", 0.35).toFloat(),
            perspectiveX = o.optDouble("perspectiveX", 0.0).toFloat(),
            perspectiveY = o.optDouble("perspectiveY", 0.0).toFloat()
        )
    }

    private fun serializeOutline(s: TextOutlineStyle): JSONObject = JSONObject().apply {
        put("enabled", s.enabled)
        put("colorInt", s.colorInt)
        put("width", s.width.toDouble())
        put("useGradient", s.useGradient)
        put("gradient", serializeGradient(s.gradient))
        put("placement", s.placement.name)
        put("roundedEdges", s.roundedEdges)
        put("extraStrokes", JSONArray().apply {
            s.extraStrokes.forEach { st ->
                put(JSONObject().apply {
                    put("colorInt", st.colorInt)
                    put("width", st.width.toDouble())
                    put("useGradient", st.useGradient)
                    put("gradient", serializeGradient(st.gradient))
                })
            }
        })
    }

    private fun deserializeOutline(o: JSONObject?): TextOutlineStyle {
        if (o == null) return TextOutlineStyle()
        val extraStrokes = o.optJSONArray("extraStrokes")?.let { arr ->
            buildList {
                for (i in 0 until arr.length()) {
                    val st = arr.optJSONObject(i) ?: continue
                    add(
                        TextStrokeLayer(
                            colorInt = st.optInt("colorInt", Color.BLACK),
                            width = st.optDouble("width", 3.0).toFloat(),
                            useGradient = st.optBoolean("useGradient", false),
                            gradient = deserializeGradient(st.optJSONObject("gradient"))
                        )
                    )
                }
            }
        } ?: emptyList()
        return TextOutlineStyle(
            enabled = o.optBoolean("enabled", false),
            colorInt = o.optInt("colorInt", Color.BLACK),
            width = o.optDouble("width", 4.0).toFloat(),
            useGradient = o.optBoolean("useGradient", false),
            gradient = deserializeGradient(o.optJSONObject("gradient")),
            extraStrokes = extraStrokes,
            placement = enumOrDefault(o.optString("placement"), OutlinePlacement.OUTER),
            roundedEdges = o.optBoolean("roundedEdges", true)
        )
    }

    private fun serializeShapeEmboss(s: ShapeEmbossStyle): JSONObject = JSONObject().apply {
        put("mode", s.mode.name)
        put("depth", s.depth.toDouble())
        put("highlightColor", s.highlightColor)
        put("shadowColor", s.shadowColor)
        put("lightDirectionDegrees", s.lightDirectionDegrees.toDouble())
        put("lightIntensity", s.lightIntensity.toDouble())
        put("surfaceContrast", s.surfaceContrast.toDouble())
        put("reliefStrength", s.reliefStrength.toDouble())
    }

    private fun deserializeShapeEmboss(o: JSONObject?): ShapeEmbossStyle {
        if (o == null) return ShapeEmbossStyle()
        return ShapeEmbossStyle(
            mode = enumOrDefault(o.optString("mode"), ShapeEmbossMode.NONE),
            depth = o.optDouble("depth", 6.0).toFloat(),
            highlightColor = o.optInt("highlightColor", Color.WHITE),
            shadowColor = o.optInt("shadowColor", Color.BLACK),
            lightDirectionDegrees = o.optDouble("lightDirectionDegrees", 315.0).toFloat(),
            lightIntensity = o.optDouble("lightIntensity", 0.75).toFloat(),
            surfaceContrast = o.optDouble("surfaceContrast", 0.65).toFloat(),
            reliefStrength = o.optDouble("reliefStrength", 0.80).toFloat()
        )
    }

    private fun serializeShapeGlow(s: ShapeGlowStyle): JSONObject = JSONObject().apply {
        put("outerEnabled", s.outerEnabled)
        put("outerColor", s.outerColor)
        put("outerRadius", s.outerRadius.toDouble())
        put("outerIntensity", s.outerIntensity.toDouble())
        put("outerOpacity", s.outerOpacity.toDouble())
        put("innerEnabled", s.innerEnabled)
        put("innerColor", s.innerColor)
        put("innerRadius", s.innerRadius.toDouble())
        put("innerIntensity", s.innerIntensity.toDouble())
        put("innerOpacity", s.innerOpacity.toDouble())
        put("secondaryOuterEnabled", s.secondaryOuterEnabled)
        put("secondaryOuterColor", s.secondaryOuterColor)
    }

    private fun deserializeShapeGlow(o: JSONObject?): ShapeGlowStyle {
        if (o == null) return ShapeGlowStyle()
        return ShapeGlowStyle(
            outerEnabled = o.optBoolean("outerEnabled", false),
            outerColor = o.optInt("outerColor", 0xFFFF525A.toInt()),
            outerRadius = o.optDouble("outerRadius", 14.0).toFloat(),
            outerIntensity = o.optDouble("outerIntensity", 0.80).toFloat(),
            outerOpacity = o.optDouble("outerOpacity", 0.85).toFloat(),
            innerEnabled = o.optBoolean("innerEnabled", false),
            innerColor = o.optInt("innerColor", Color.WHITE),
            innerRadius = o.optDouble("innerRadius", 10.0).toFloat(),
            innerIntensity = o.optDouble("innerIntensity", 0.70).toFloat(),
            innerOpacity = o.optDouble("innerOpacity", 0.80).toFloat(),
            secondaryOuterEnabled = o.optBoolean("secondaryOuterEnabled", false),
            secondaryOuterColor = o.optInt("secondaryOuterColor", 0xFF38BDF8.toInt())
        )
    }

    private inline fun <reified T : Enum<T>> enumOrDefault(raw: String?, fallback: T): T {
        if (raw.isNullOrBlank()) return fallback
        return runCatching { enumValueOf<T>(raw) }.getOrDefault(fallback)
    }
}
