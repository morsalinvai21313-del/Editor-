package com.pixora.studio.editors.stickers

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.RectF
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import android.util.LruCache
import androidx.annotation.DrawableRes
import androidx.core.content.ContextCompat
import androidx.exifinterface.media.ExifInterface
import com.caverock.androidsvg.SVG
import com.pixora.studio.models.StickerFormat
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.util.concurrent.Executors
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

data class ValidatedStickerMeta(
    val format: StickerFormat,
    val width: Int,
    val height: Int,
    val hasAlpha: Boolean,
    val displayName: String,
    val sizeBytes: Long
)

object StickerAssetDecoder {

    private const val ASSET_URI_PREFIX = "asset://"
    private const val MAX_RASTER_BYTES = 24 * 1024 * 1024 // 24 MB guard
    private const val THUMB_SIDE_PX = 160

    private val thumbCache = object : LruCache<String, Bitmap>(6 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }

    private val fullCache = object : LruCache<String, Bitmap>(14 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }

    private val decodeExecutor = Executors.newFixedThreadPool(2)
    private val mainHandler = Handler(Looper.getMainLooper())

    fun clearCaches() {
        thumbCache.evictAll()
        fullCache.evictAll()
    }

    fun detectAndValidateFormat(bytes: ByteArray, fileNameHint: String? = null): Result<StickerFormat> {
        if (bytes.isEmpty()) {
            return Result.failure(IllegalArgumentException("File is empty"))
        }
        if (bytes.size > MAX_RASTER_BYTES) {
            return Result.failure(IllegalArgumentException("File exceeds 24 MB limit"))
        }

        // 1. PNG: 89 50 4E 47 0D 0A 1A 0A
        if (bytes.size >= 8 &&
            bytes[0] == 0x89.toByte() &&
            bytes[1] == 0x50.toByte() &&
            bytes[2] == 0x4E.toByte() &&
            bytes[3] == 0x47.toByte() &&
            bytes[4] == 0x0D.toByte() &&
            bytes[5] == 0x0A.toByte() &&
            bytes[6] == 0x1A.toByte() &&
            bytes[7] == 0x0A.toByte()
        ) {
            return verifyRasterDecodable(bytes, StickerFormat.PNG)
        }

        // 2. WEBP: RIFF....WEBP
        if (bytes.size >= 12 &&
            bytes[0] == 'R'.code.toByte() &&
            bytes[1] == 'I'.code.toByte() &&
            bytes[2] == 'F'.code.toByte() &&
            bytes[3] == 'F'.code.toByte() &&
            bytes[8] == 'W'.code.toByte() &&
            bytes[9] == 'E'.code.toByte() &&
            bytes[10] == 'B'.code.toByte() &&
            bytes[11] == 'P'.code.toByte()
        ) {
            return verifyRasterDecodable(bytes, StickerFormat.WEBP)
        }

        // 3. JPEG: FF D8 FF
        if (bytes.size >= 3 &&
            bytes[0] == 0xFF.toByte() &&
            bytes[1] == 0xD8.toByte() &&
            bytes[2] == 0xFF.toByte()
        ) {
            return verifyRasterDecodable(bytes, StickerFormat.JPEG)
        }

        // 4. SVG: textual XML containing <svg ...> AND parsed cleanly by AndroidSVG
        val prefixLen = min(bytes.size, 4096)
        val header = String(bytes, 0, prefixLen, Charsets.UTF_8).trimStart('\uFEFF', ' ', '\t', '\r', '\n')
        if (header.contains("<svg", ignoreCase = true)) {
            val parsed = runCatching { SVG.getFromInputStream(ByteArrayInputStream(bytes)) }.getOrNull()
            if (parsed != null) {
                return Result.success(StickerFormat.SVG)
            }
            return Result.failure(IllegalArgumentException("Invalid or corrupted SVG markup"))
        }

        val extNote = fileNameHint?.let { " ($it)" }.orEmpty()
        return Result.failure(
            IllegalArgumentException("Unsupported or corrupted image format$extNote. Use valid PNG, WEBP, JPEG, or SVG.")
        )
    }

    private fun verifyRasterDecodable(bytes: ByteArray, format: StickerFormat): Result<StickerFormat> {
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
        return if (opts.outWidth > 0 && opts.outHeight > 0) {
            Result.success(format)
        } else {
            Result.failure(IllegalArgumentException("Corrupted ${format.label} image header"))
        }
    }

    fun inspectAndSaveValidatedSticker(
        context: Context,
        uri: Uri,
        destDir: File,
        stickerId: String
    ): Result<Pair<File, ValidatedStickerMeta>> {
        val rawBytes = runCatching {
            context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                ?: throw IllegalStateException("Cannot read selected file")
        }.getOrElse { return Result.failure(it) }

        val rawName = resolveDisplayName(context, uri)
        return inspectAndSaveBytes(
            bytes = rawBytes,
            rawDisplayName = rawName,
            destDir = destDir,
            stickerId = stickerId
        )
    }

    fun inspectAndSaveValidatedFile(
        sourceFile: File,
        destDir: File,
        stickerId: String
    ): Result<Pair<File, ValidatedStickerMeta>> {
        if (!sourceFile.exists() || !sourceFile.isFile) {
            return Result.failure(IllegalArgumentException("Sticker source file does not exist"))
        }
        val rawBytes = runCatching { sourceFile.readBytes() }.getOrElse { return Result.failure(it) }
        return inspectAndSaveBytes(
            bytes = rawBytes,
            rawDisplayName = sourceFile.name,
            destDir = destDir,
            stickerId = stickerId
        )
    }

    fun inspectAndSaveBytes(
        bytes: ByteArray,
        rawDisplayName: String,
        destDir: File,
        stickerId: String
    ): Result<Pair<File, ValidatedStickerMeta>> {
        val format = detectAndValidateFormat(bytes, rawDisplayName).getOrElse { return Result.failure(it) }
        val meta = extractMetaFromBytes(bytes, format, rawDisplayName).getOrElse { return Result.failure(it) }

        if (!destDir.exists()) destDir.mkdirs()
        val destFile = File(destDir, "$stickerId.${format.extension}")
        runCatching {
            FileOutputStream(destFile).use { it.write(bytes) }
        }.getOrElse { return Result.failure(it) }

        return Result.success(destFile to meta)
    }

    fun extractMetaFromBytes(
        bytes: ByteArray,
        format: StickerFormat,
        rawDisplayName: String
    ): Result<ValidatedStickerMeta> {
        val cleanName = rawDisplayName
            .substringBeforeLast('.')
            .replace('_', ' ')
            .trim()
            .ifBlank { "Custom Sticker" }

        return if (format == StickerFormat.SVG) {
            runCatching {
                val svg = SVG.getFromInputStream(ByteArrayInputStream(bytes))
                val vb = svg.documentViewBox
                val docW = svg.documentWidth.takeIf { it > 1f } ?: vb?.width() ?: 512f
                val docH = svg.documentHeight.takeIf { it > 1f } ?: vb?.height() ?: 512f
                val w = docW.roundToInt().coerceIn(32, 4096)
                val h = docH.roundToInt().coerceIn(32, 4096)
                ValidatedStickerMeta(
                    format = StickerFormat.SVG,
                    width = w,
                    height = h,
                    hasAlpha = true,
                    displayName = cleanName,
                    sizeBytes = bytes.size.toLong()
                )
            }
        } else {
            runCatching {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                var w = bounds.outWidth
                var h = bounds.outHeight
                if (w <= 0 || h <= 0) {
                    throw IllegalArgumentException("Cannot decode ${format.label} bitmap")
                }
                val orientation = readExifOrientation(bytes)
                if (isExifDimensionsSwapped(orientation)) {
                    val tmp = w
                    w = h
                    h = tmp
                }
                val hasAlpha = if (format == StickerFormat.JPEG) {
                    false
                } else {
                    val sample = computeInSampleSize(w, h, 256, 256)
                    val sampleOpts = BitmapFactory.Options().apply {
                        inSampleSize = sample
                        inPreferredConfig = Bitmap.Config.ARGB_8888
                    }
                    val sampled = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, sampleOpts)
                    val alphaDetected = if (sampled != null) {
                        val res = sampled.hasAlpha() || hasAnyTransparentPixel(sampled)
                        sampled.recycle()
                        res
                    } else {
                        true
                    }
                    alphaDetected
                }
                ValidatedStickerMeta(
                    format = format,
                    width = w,
                    height = h,
                    hasAlpha = hasAlpha,
                    displayName = cleanName,
                    sizeBytes = bytes.size.toLong()
                )
            }
        }
    }

    fun generateThumbnailFile(
        context: Context,
        sourceFile: File,
        format: StickerFormat,
        thumbDir: File,
        stickerId: String
    ): File? {
        val bmp = decodeStickerBitmap(
            context = context,
            assetPath = sourceFile.absolutePath,
            drawableRes = 0,
            format = format,
            targetWidth = THUMB_SIDE_PX,
            targetHeight = THUMB_SIDE_PX,
            allowCache = false
        ) ?: return null
        if (!thumbDir.exists()) thumbDir.mkdirs()
        val thumbFile = File(thumbDir, "${stickerId}_thumb.png")
        return runCatching {
            FileOutputStream(thumbFile).use { out ->
                bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
            }
            bmp.recycle()
            thumbCache.remove(thumbKey(sourceFile.absolutePath, 0, THUMB_SIDE_PX))
            thumbFile
        }.getOrNull()
    }

    fun loadThumbnailAsync(
        context: Context,
        assetId: String,
        thumbnailPath: String?,
        assetPath: String?,
        @DrawableRes drawableRes: Int,
        format: StickerFormat,
        targetPx: Int = THUMB_SIDE_PX,
        onLoaded: (String, Bitmap?) -> Unit
    ) {
        val cacheKey = "thumb:$assetId:$targetPx:${thumbnailPath.orEmpty()}:${assetPath.orEmpty()}:$drawableRes"
        thumbCache.get(cacheKey)?.takeIf { !it.isRecycled }?.let { cached ->
            onLoaded(assetId, cached)
            return
        }

        val appCtx = context.applicationContext
        decodeExecutor.execute {
            val thumbFile = thumbnailPath?.let { File(it) }?.takeIf { it.exists() }
            val bmp = if (thumbFile != null) {
                decodeRasterFile(thumbFile.absolutePath, targetPx, targetPx)
            } else {
                decodeStickerBitmap(
                    context = appCtx,
                    assetPath = assetPath,
                    drawableRes = drawableRes,
                    format = format,
                    targetWidth = targetPx,
                    targetHeight = targetPx,
                    allowCache = false
                )
            }
            if (bmp != null && !bmp.isRecycled) {
                thumbCache.put(cacheKey, bmp)
            }
            mainHandler.post {
                onLoaded(assetId, bmp)
            }
        }
    }

    fun decodeStickerBitmap(
        context: Context,
        assetPath: String?,
        @DrawableRes drawableRes: Int,
        format: StickerFormat,
        targetWidth: Int,
        targetHeight: Int,
        allowCache: Boolean = true
    ): Bitmap? {
        val maxLimit = if (allowCache) 2048 else 4096
        val reqW = targetWidth.coerceIn(16, maxLimit)
        val reqH = targetHeight.coerceIn(16, maxLimit)
        val cacheKey = thumbKey(assetPath.orEmpty(), drawableRes, max(reqW, reqH))
        if (allowCache) {
            fullCache.get(cacheKey)?.takeIf { !it.isRecycled }?.let { return it }
        }

        val decoded: Bitmap? = when {
            !assetPath.isNullOrBlank() && format == StickerFormat.SVG -> {
                openAssetOrFileStream(context, assetPath)?.use { stream ->
                    renderSvgToBitmap(stream, reqW, reqH)
                }
            }
            !assetPath.isNullOrBlank() && assetPath.startsWith(ASSET_URI_PREFIX) -> {
                openAssetOrFileStream(context, assetPath)?.use { stream ->
                    val bytes = stream.readBytes()
                    decodeRasterBytes(bytes, reqW, reqH)
                }
            }
            !assetPath.isNullOrBlank() -> {
                decodeRasterFile(assetPath, reqW, reqH)
            }
            drawableRes != 0 -> {
                renderDrawableToBitmap(context, drawableRes, reqW, reqH)
            }
            else -> null
        }

        if (decoded != null && !decoded.isRecycled && allowCache) {
            fullCache.put(cacheKey, decoded)
        }
        return decoded
    }

    private fun openAssetOrFileStream(context: Context, path: String): InputStream? {
        return if (path.startsWith(ASSET_URI_PREFIX)) {
            val rel = path.removePrefix(ASSET_URI_PREFIX)
            runCatching { context.assets.open(rel) }.getOrNull()
        } else {
            val file = File(path)
            if (file.exists()) FileInputStream(file) else null
        }
    }

    private fun renderSvgToBitmap(input: InputStream, reqW: Int, reqH: Int): Bitmap? {
        return runCatching {
            val svg = SVG.getFromInputStream(input)
            val vb = svg.documentViewBox
            val srcW = svg.documentWidth.takeIf { it > 1f } ?: vb?.width() ?: reqW.toFloat()
            val srcH = svg.documentHeight.takeIf { it > 1f } ?: vb?.height() ?: reqH.toFloat()
            if (vb == null && srcW > 0f && srcH > 0f) {
                svg.setDocumentViewBox(0f, 0f, srcW, srcH)
            }
            val aspect = (srcW / srcH).coerceIn(0.1f, 10f)
            val outW: Int
            val outH: Int
            if (reqW / reqH.toFloat() > aspect) {
                outH = reqH.coerceAtLeast(16)
                outW = (outH * aspect).roundToInt().coerceAtLeast(16)
            } else {
                outW = reqW.coerceAtLeast(16)
                outH = (outW / aspect).roundToInt().coerceAtLeast(16)
            }
            svg.documentWidth = outW.toFloat()
            svg.documentHeight = outH.toFloat()

            Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888).also { bmp ->
                val canvas = Canvas(bmp)
                svg.renderToCanvas(canvas, RectF(0f, 0f, outW.toFloat(), outH.toFloat()))
            }
        }.getOrNull()
    }

    private fun decodeRasterFile(path: String, reqW: Int, reqH: Int): Bitmap? {
        val file = File(path)
        if (!file.exists()) return null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

        val orientation = runCatching {
            ExifInterface(path).getAttributeInt(
                ExifInterface.TAG_ORIENTATION,
                ExifInterface.ORIENTATION_NORMAL
            )
        }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)

        val effReqW = if (isExifDimensionsSwapped(orientation)) reqH else reqW
        val effReqH = if (isExifDimensionsSwapped(orientation)) reqW else reqH
        val sample = computeInSampleSize(bounds.outWidth, bounds.outHeight, effReqW, effReqH)
        val opts = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
            inPremultiplied = true
        }
        return runCatching { BitmapFactory.decodeFile(path, opts) }.getOrNull()?.let { bmp ->
            val argb = ensureArgb8888(bmp)
            applyExifOrientation(argb, orientation)
        }
    }

    private fun decodeRasterBytes(bytes: ByteArray, reqW: Int, reqH: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

        val orientation = readExifOrientation(bytes)
        val effReqW = if (isExifDimensionsSwapped(orientation)) reqH else reqW
        val effReqH = if (isExifDimensionsSwapped(orientation)) reqW else reqH
        val sample = computeInSampleSize(bounds.outWidth, bounds.outHeight, effReqW, effReqH)
        val opts = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
            inPremultiplied = true
        }
        return runCatching { BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts) }.getOrNull()?.let { bmp ->
            val argb = ensureArgb8888(bmp)
            applyExifOrientation(argb, orientation)
        }
    }

    private fun readExifOrientation(bytes: ByteArray): Int = runCatching {
        ByteArrayInputStream(bytes).use { stream ->
            ExifInterface(stream).getAttributeInt(
                ExifInterface.TAG_ORIENTATION,
                ExifInterface.ORIENTATION_NORMAL
            )
        }
    }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)

    private fun isExifDimensionsSwapped(orientation: Int): Boolean =
        orientation == ExifInterface.ORIENTATION_ROTATE_90 ||
            orientation == ExifInterface.ORIENTATION_ROTATE_270 ||
            orientation == ExifInterface.ORIENTATION_TRANSPOSE ||
            orientation == ExifInterface.ORIENTATION_TRANSVERSE

    private fun applyExifOrientation(bmp: Bitmap, orientation: Int): Bitmap {
        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.setScale(-1f, 1f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.setRotate(180f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> {
                matrix.setRotate(180f)
                matrix.postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_TRANSPOSE -> {
                matrix.setRotate(90f)
                matrix.postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.setRotate(90f)
            ExifInterface.ORIENTATION_TRANSVERSE -> {
                matrix.setRotate(270f)
                matrix.postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.setRotate(270f)
            else -> return bmp
        }
        val transformed = runCatching {
            Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, matrix, true)
        }.getOrNull() ?: return bmp
        if (transformed !== bmp && !bmp.isRecycled) {
            bmp.recycle()
        }
        return ensureArgb8888(transformed)
    }

    private fun renderDrawableToBitmap(
        context: Context,
        @DrawableRes drawableRes: Int,
        reqW: Int,
        reqH: Int
    ): Bitmap? {
        val drawable = ContextCompat.getDrawable(context, drawableRes)?.mutate() ?: return null
        val w = reqW.coerceIn(16, 4096)
        val h = reqH.coerceIn(16, 4096)
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        drawable.setBounds(0, 0, w, h)
        drawable.draw(canvas)
        return bmp
    }

    private fun ensureArgb8888(bmp: Bitmap): Bitmap {
        if (bmp.config == Bitmap.Config.ARGB_8888) return bmp
        val converted = bmp.copy(Bitmap.Config.ARGB_8888, false)
        bmp.recycle()
        return converted
    }

    private fun computeInSampleSize(srcW: Int, srcH: Int, reqW: Int, reqH: Int): Int {
        var sample = 1
        val targetMax = max(reqW, reqH).coerceAtLeast(16)
        while (max(srcW, srcH) / (sample * 2) >= targetMax) {
            sample *= 2
        }
        return sample
    }

    private fun hasAnyTransparentPixel(bmp: Bitmap): Boolean {
        val w = bmp.width
        val h = bmp.height
        if (w <= 0 || h <= 0) return false
        val stepX = max(1, w / 16)
        val stepY = max(1, h / 16)
        var y = 0
        while (y < h) {
            var x = 0
            while (x < w) {
                if ((bmp.getPixel(x, y) ushr 24) < 255) return true
                x += stepX
            }
            y += stepY
        }
        return false
    }

    private fun resolveDisplayName(context: Context, uri: Uri): String {
        runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) return c.getString(idx).orEmpty()
                }
            }
        }
        return uri.lastPathSegment?.substringAfterLast('/') ?: "sticker"
    }

    private fun thumbKey(path: String, drawableRes: Int, maxDim: Int): String =
        "$path|$drawableRes|$maxDim"
}
