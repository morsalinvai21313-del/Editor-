package com.example.engine

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.annotation.DrawableRes
import androidx.exifinterface.media.ExifInterface
import com.example.model.EditorSnapshot
import com.example.model.ExportFormat
import com.example.model.ExportResult
import com.example.model.ExportSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.CRC32
import kotlin.math.roundToInt

data class ExportPreviewPayload(
    val previewBitmap: Bitmap,
    val outputWidth: Int,
    val outputHeight: Int,
    val estimatedBytes: Long
)

object ImageExportManager {

    fun defaultFileName(): String {
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        return "PIXORA_$stamp"
    }

    suspend fun generateLivePreview(
        context: Context,
        previewSourceBitmap: Bitmap,
        snapshot: EditorSnapshot,
        settings: ExportSettings,
        fullCanvasW: Int,
        fullCanvasH: Int
    ): ExportPreviewPayload = withContext(Dispatchers.Default) {
        val frame = ExportRenderer.renderFromSourceBitmap(
            context = context,
            sourceBitmap = previewSourceBitmap,
            snapshot = snapshot,
            settings = settings,
            fullCanvasW = fullCanvasW,
            fullCanvasH = fullCanvasH,
            isPreviewOnly = true
        )
        val estBytes = ExportPresetManager.estimateFileSizeBytes(
            width = frame.targetWidth,
            height = frame.targetHeight,
            format = settings.format,
            quality = settings.quality,
            preserveTransparency = settings.preserveTransparency
        )
        ExportPreviewPayload(
            previewBitmap = frame.bitmap,
            outputWidth = frame.targetWidth,
            outputHeight = frame.targetHeight,
            estimatedBytes = estBytes
        )
    }

    suspend fun exportFullResolution(
        context: Context,
        sourceUri: Uri?,
        @DrawableRes sourceDrawableRes: Int?,
        cachedSourceFilePath: String?,
        snapshot: EditorSnapshot,
        format: ExportFormat,
        quality: Int,
        rawFileName: String,
        isBlankProject: Boolean = false,
        blankWidth: Int = 1080,
        blankHeight: Int = 1080,
        blankBackgroundColor: Int = android.graphics.Color.TRANSPARENT,
        solidBackgroundFallbackColor: Int = android.graphics.Color.WHITE
    ): Result<ExportResult> {
        return exportWithSettings(
            context = context,
            sourceUri = sourceUri,
            sourceDrawableRes = sourceDrawableRes,
            cachedSourceFilePath = cachedSourceFilePath,
            snapshot = snapshot,
            settings = ExportSettings(
                format = format,
                quality = quality,
                fileName = rawFileName,
                preserveTransparency = format != ExportFormat.JPG &&
                    (snapshot.background.isTransparent() || (isBlankProject && android.graphics.Color.alpha(blankBackgroundColor) == 0)),
                solidBackgroundFallbackColor = solidBackgroundFallbackColor
            ),
            targetSafUri = null,
            isBlankProject = isBlankProject,
            blankWidth = blankWidth,
            blankHeight = blankHeight,
            blankBackgroundColor = blankBackgroundColor
        )
    }

    suspend fun exportWithSettings(
        context: Context,
        sourceUri: Uri?,
        @DrawableRes sourceDrawableRes: Int?,
        cachedSourceFilePath: String?,
        snapshot: EditorSnapshot,
        settings: ExportSettings,
        targetSafUri: Uri? = null,
        isBlankProject: Boolean = false,
        blankWidth: Int = 1080,
        blankHeight: Int = 1080,
        blankBackgroundColor: Int = android.graphics.Color.TRANSPARENT
    ): Result<ExportResult> = withContext(Dispatchers.IO) {
        runCatching {
            val frame = ExportRenderer.renderFullForExport(
                context = context,
                sourceUri = sourceUri,
                sourceDrawableRes = sourceDrawableRes,
                cachedSourceFilePath = cachedSourceFilePath,
                snapshot = snapshot,
                settings = settings,
                isBlankProject = isBlankProject,
                blankWidth = blankWidth,
                blankHeight = blankHeight,
                blankBackgroundColor = blankBackgroundColor
            ).getOrThrow()

            val bitmap = frame.bitmap
            try {
                val safeBaseName = sanitizeFileName(settings.fileName).ifBlank { defaultFileName() }
                val finalFileName = "$safeBaseName.${settings.format.extension}"
                val effectiveQuality = if (settings.format == ExportFormat.PNG) 100 else settings.quality.coerceIn(10, 100)
                val compressFormat = resolveCompressFormat(settings.format, effectiveQuality)

                // Stage into temp file first so we can write accurate DPI metadata and obtain exact byte size
                val tempDir = File(context.cacheDir, "export_stage").apply { if (!exists()) mkdirs() }
                val tempFile = File(tempDir, finalFileName)
                try {
                    FileOutputStream(tempFile).use { out ->
                        if (!bitmap.compress(compressFormat, effectiveQuality, out)) {
                            throw IllegalStateException("Bitmap compression failed")
                        }
                        out.flush()
                    }
                    check(tempFile.exists() && tempFile.length() > 0L) {
                        "Exported image file is empty"
                    }

                    writeDpiMetadata(tempFile, settings.format, settings.dpi)
                    val stagedBytes = tempFile.length()
                    check(stagedBytes > 0L) { "Exported image file verification failed" }

                    val outUri = if (targetSafUri != null) {
                        val copied = context.contentResolver.openOutputStream(targetSafUri, "wt")?.use { out ->
                            tempFile.inputStream().use { input ->
                                val n = input.copyTo(out)
                                out.flush()
                                n
                            }
                        } ?: throw IllegalStateException("Unable to open destination folder URI")
                        check(copied > 0L) { "Export wrote zero bytes to destination" }
                        targetSafUri
                    } else {
                        saveFileToMediaStoreOrAppPictures(
                            context = context,
                            sourceFile = tempFile,
                            fileName = finalFileName,
                            mimeType = settings.format.mimeType
                        )
                    }

                    ExportResult(
                        fileName = finalFileName,
                        width = bitmap.width,
                        height = bitmap.height,
                        outputUriString = outUri.toString(),
                        fileSizeBytes = stagedBytes
                    )
                } finally {
                    tempFile.delete()
                }
            } finally {
                if (!bitmap.isRecycled) {
                    bitmap.recycle()
                }
            }
        }
    }

    suspend fun exportSingleLayer(
        context: Context,
        snapshot: EditorSnapshot,
        layerId: String,
        rawFileName: String,
        format: ExportFormat = ExportFormat.PNG,
        quality: Int = 100,
        solidFallbackColor: Int = android.graphics.Color.WHITE,
        targetSafUri: Uri? = null
    ): Result<ExportResult> = withContext(Dispatchers.IO) {
        runCatching {
            val rawBmp = ImageOverlayRenderer.renderSingleLayerToBitmap(
                context = context,
                snapshot = snapshot,
                layerId = layerId,
                canvasShortSide = 4096
            ) ?: throw IllegalStateException("Layer has no visible pixels to export")

            val exportBmp = if (format == ExportFormat.JPG) {
                val opaque = Bitmap.createBitmap(rawBmp.width, rawBmp.height, Bitmap.Config.ARGB_8888)
                val c = android.graphics.Canvas(opaque)
                c.drawColor(
                    android.graphics.Color.rgb(
                        android.graphics.Color.red(solidFallbackColor),
                        android.graphics.Color.green(solidFallbackColor),
                        android.graphics.Color.blue(solidFallbackColor)
                    )
                )
                c.drawBitmap(rawBmp, 0f, 0f, null)
                rawBmp.recycle()
                opaque
            } else {
                rawBmp
            }

            try {
                val safeBase = sanitizeFileName(rawFileName).ifBlank { "${defaultFileName()}_layer" }
                val finalFileName = "$safeBase.${format.extension}"
                val effQuality = if (format == ExportFormat.PNG) 100 else quality.coerceIn(10, 100)
                val compressFormat = resolveCompressFormat(format, effQuality)
                val tempDir = File(context.cacheDir, "export_stage").apply { if (!exists()) mkdirs() }
                val tempFile = File(tempDir, finalFileName)
                try {
                    FileOutputStream(tempFile).use { out ->
                        if (!exportBmp.compress(compressFormat, effQuality, out)) {
                            throw IllegalStateException("Layer bitmap compression failed")
                        }
                        out.flush()
                    }
                    writeDpiMetadata(tempFile, format, 300)
                    val outUri = if (targetSafUri != null) {
                        context.contentResolver.openOutputStream(targetSafUri, "wt")?.use { out ->
                            tempFile.inputStream().use { input -> input.copyTo(out); out.flush() }
                        } ?: throw IllegalStateException("Unable to open destination URI")
                        targetSafUri
                    } else {
                        saveFileToMediaStoreOrAppPictures(
                            context = context,
                            sourceFile = tempFile,
                            fileName = finalFileName,
                            mimeType = format.mimeType
                        )
                    }
                    ExportResult(
                        fileName = finalFileName,
                        width = exportBmp.width,
                        height = exportBmp.height,
                        outputUriString = outUri.toString(),
                        fileSizeBytes = tempFile.length()
                    )
                } finally {
                    tempFile.delete()
                }
            } finally {
                if (!exportBmp.isRecycled) exportBmp.recycle()
            }
        }
    }

    private fun resolveCompressFormat(format: ExportFormat, quality: Int = 92): Bitmap.CompressFormat = when (format) {
        ExportFormat.PNG -> Bitmap.CompressFormat.PNG
        ExportFormat.JPG -> Bitmap.CompressFormat.JPEG
        ExportFormat.WEBP -> {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                if (quality >= 100) Bitmap.CompressFormat.WEBP_LOSSLESS else Bitmap.CompressFormat.WEBP_LOSSY
            } else {
                @Suppress("DEPRECATION")
                Bitmap.CompressFormat.WEBP
            }
        }
    }

    private fun writeDpiMetadata(file: File, format: ExportFormat, dpi: Int) {
        val safeDpi = dpi.coerceIn(72, 600)
        when (format) {
            ExportFormat.PNG -> writePngPhysDpi(file, safeDpi)
            ExportFormat.JPG, ExportFormat.WEBP -> runCatching {
                val exif = ExifInterface(file.absolutePath)
                exif.setAttribute(ExifInterface.TAG_X_RESOLUTION, "$safeDpi/1")
                exif.setAttribute(ExifInterface.TAG_Y_RESOLUTION, "$safeDpi/1")
                exif.setAttribute(ExifInterface.TAG_RESOLUTION_UNIT, ExifInterface.RESOLUTION_UNIT_INCHES.toString())
                exif.setAttribute(ExifInterface.TAG_SOFTWARE, "Pixora Studio")
                exif.saveAttributes()
            }
        }
    }

    /**
     * Inserts or updates the standard PNG `pHYs` chunk after `IHDR` with exact pixels-per-meter for DPI.
     */
    private fun writePngPhysDpi(file: File, dpi: Int) {
        runCatching {
            val bytes = file.readBytes()
            if (bytes.size < 33) return
            // PNG signature (8) + IHDR chunk (4 len + 4 type + 13 data + 4 crc = 25) = 33
            val insertOffset = 33
            val ppm = (dpi / 0.0254).roundToInt()

            val payload = ByteArray(9)
            payload[0] = ((ppm ushr 24) and 0xFF).toByte()
            payload[1] = ((ppm ushr 16) and 0xFF).toByte()
            payload[2] = ((ppm ushr 8) and 0xFF).toByte()
            payload[3] = (ppm and 0xFF).toByte()
            payload[4] = payload[0]
            payload[5] = payload[1]
            payload[6] = payload[2]
            payload[7] = payload[3]
            payload[8] = 1 // meter unit

            val type = byteArrayOf('p'.code.toByte(), 'H'.code.toByte(), 'Y'.code.toByte(), 's'.code.toByte())
            val crc = CRC32().apply {
                update(type)
                update(payload)
            }.value

            val out = ByteArrayOutputStream(bytes.size + 21)
            out.write(bytes, 0, insertOffset)
            // Length = 9
            out.write(0); out.write(0); out.write(0); out.write(9)
            out.write(type)
            out.write(payload)
            out.write(((crc ushr 24) and 0xFF).toInt())
            out.write(((crc ushr 16) and 0xFF).toInt())
            out.write(((crc ushr 8) and 0xFF).toInt())
            out.write((crc and 0xFF).toInt())
            out.write(bytes, insertOffset, bytes.size - insertOffset)
            file.writeBytes(out.toByteArray())
        }
    }

    private fun saveFileToMediaStoreOrAppPictures(
        context: Context,
        sourceFile: File,
        fileName: String,
        mimeType: String
    ): Uri {
        val resolver = context.contentResolver
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, fileName)
                put(MediaStore.Images.Media.MIME_TYPE, mimeType)
                put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/Pixora")
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
            val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                ?: throw IllegalStateException("MediaStore could not create output entry")
            try {
                resolver.openOutputStream(uri)?.use { out ->
                    sourceFile.inputStream().use { input -> input.copyTo(out) }
                } ?: throw IllegalStateException("Unable to open MediaStore output stream")

                values.clear()
                values.put(MediaStore.Images.Media.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
                return uri
            } catch (e: Exception) {
                resolver.delete(uri, null, null)
                throw e
            }
        } else {
            val baseDir = context.getExternalFilesDir(Environment.DIRECTORY_PICTURES) ?: context.filesDir
            val pixoraDir = File(baseDir, "Pixora").apply { if (!exists()) mkdirs() }
            val outFile = File(pixoraDir, fileName)
            sourceFile.copyTo(outFile, overwrite = true)
            MediaScannerConnection.scanFile(
                context,
                arrayOf(outFile.absolutePath),
                arrayOf(mimeType),
                null
            )
            return Uri.fromFile(outFile)
        }
    }

    fun sanitizeFileName(raw: String): String {
        return raw.trim()
            .replace(Regex("[^a-zA-Z0-9._-]"), "_")
            .removeSuffix(".png")
            .removeSuffix(".jpg")
            .removeSuffix(".jpeg")
            .removeSuffix(".webp")
    }
}
