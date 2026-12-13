package com.pixora.studio.importing

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import androidx.annotation.DrawableRes
import androidx.exifinterface.media.ExifInterface
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.util.UUID
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

class ImagePermissionException(message: String, cause: Throwable? = null) : Exception(message, cause)
class ImageDecodeException(message: String, cause: Throwable? = null) : Exception(message, cause)

data class LoadedImageData(
    val previewBitmap: Bitmap,
    val originalWidth: Int,
    val originalHeight: Int,
    val hasAlpha: Boolean,
    val cachedSourceFilePath: String?
)

data class ImportedOverlayImage(
    val cachedPath: String,
    val width: Int,
    val height: Int,
    val hasAlpha: Boolean,
    val displayName: String
)

object ImageLoaderHelper {

    private const val PREVIEW_MAX_DIM = 2560
    private const val FULL_RES_FALLBACK_CAPS = 4096

    fun createBlankCanvasBitmap(
        targetWidth: Int,
        targetHeight: Int,
        backgroundColor: Int,
        maxDimCap: Int? = PREVIEW_MAX_DIM
    ): Bitmap {
        val safeW = targetWidth.coerceIn(64, 8192)
        val safeH = targetHeight.coerceIn(64, 8192)
        val (bmpW, bmpH) = if (maxDimCap != null && max(safeW, safeH) > maxDimCap) {
            val scale = maxDimCap.toFloat() / max(safeW, safeH).toFloat()
            (safeW * scale).roundToInt().coerceAtLeast(64) to
                (safeH * scale).roundToInt().coerceAtLeast(64)
        } else {
            safeW to safeH
        }
        val bitmap = Bitmap.createBitmap(bmpW, bmpH, Bitmap.Config.ARGB_8888)
        if (Color.alpha(backgroundColor) > 0) {
            Canvas(bitmap).drawColor(backgroundColor)
        }
        return bitmap
    }

    suspend fun importOverlayImage(
        context: Context,
        uri: Uri
    ): Result<ImportedOverlayImage> = withContext(Dispatchers.IO) {
        runCatching {
            val loaded = loadOriginalResolutionDataSync(
                context = context,
                uri = uri,
                drawableRes = null,
                cachedFilePath = null
            ).getOrThrow()
            val bmp = loaded.previewBitmap
            try {
                val dir = File(context.cacheDir, "pixora_images").apply { if (!exists()) mkdirs() }
                val outFile = File(dir, "img_${UUID.randomUUID()}.png")
                FileOutputStream(outFile).use { out ->
                    if (!bmp.compress(Bitmap.CompressFormat.PNG, 100, out)) {
                        throw ImageDecodeException("Failed to cache imported image layer")
                    }
                }
                val displayName = resolveDisplayName(context, uri)
                ImportedOverlayImage(
                    cachedPath = outFile.absolutePath,
                    width = bmp.width,
                    height = bmp.height,
                    hasAlpha = bmp.hasAlpha(),
                    displayName = displayName
                )
            } finally {
                if (!bmp.isRecycled) bmp.recycle()
            }
        }
    }

    fun cacheBitmapAsOverlayPng(context: Context, bitmap: Bitmap): String? {
        if (bitmap.isRecycled) return null
        return runCatching {
            val dir = File(context.cacheDir, "pixora_images").apply { if (!exists()) mkdirs() }
            val outFile = File(dir, "img_${UUID.randomUUID()}.png")
            FileOutputStream(outFile).use { out ->
                if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)) {
                    throw ImageDecodeException("Failed to cache overlay image")
                }
            }
            outFile.absolutePath
        }.getOrNull()
    }

    private fun resolveDisplayName(context: Context, uri: Uri): String {
        val raw = runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0 && c.moveToFirst()) c.getString(idx) else null
            }
        }.getOrNull()
        val candidate = raw ?: uri.lastPathSegment ?: "Image Layer"
        return candidate.substringBeforeLast('.').takeIf { it.isNotBlank() } ?: "Image Layer"
    }

    fun loadPreviewSync(
        context: Context,
        uri: Uri?,
        @DrawableRes drawableRes: Int?,
        cachedFilePath: String? = null
    ): Result<LoadedImageData> = runCatching {
        when {
            uri != null -> loadFromUriWithCache(context, uri, cachedFilePath, PREVIEW_MAX_DIM)
            cachedFilePath != null && File(cachedFilePath).exists() ->
                loadFromFile(File(cachedFilePath), PREVIEW_MAX_DIM)
            drawableRes != null && drawableRes != 0 ->
                loadFromDrawable(context, drawableRes, PREVIEW_MAX_DIM)
            else -> throw ImageDecodeException("No image source specified")
        }
    }

    suspend fun loadPreview(
        context: Context,
        uri: Uri?,
        @DrawableRes drawableRes: Int?,
        cachedFilePath: String? = null
    ): Result<LoadedImageData> = withContext(Dispatchers.IO) {
        loadPreviewSync(context, uri, drawableRes, cachedFilePath)
    }

    suspend fun loadOriginalResolutionData(
        context: Context,
        uri: Uri?,
        @DrawableRes drawableRes: Int?,
        cachedFilePath: String? = null
    ): Result<LoadedImageData> = withContext(Dispatchers.IO) {
        loadOriginalResolutionDataSync(context, uri, drawableRes, cachedFilePath)
    }

    fun loadOriginalResolutionDataSync(
        context: Context,
        uri: Uri?,
        @DrawableRes drawableRes: Int?,
        cachedFilePath: String? = null
    ): Result<LoadedImageData> = runCatching {
        val caps: Array<Int?> = arrayOf(null, FULL_RES_FALLBACK_CAPS, 3072, 2048)
        var lastErr: Throwable? = null
        var resolvedCachePath: String? = cachedFilePath
        for (maxDim in caps) {
            try {
                return@runCatching when {
                    uri != null -> loadFromUriWithCache(context, uri, resolvedCachePath, maxDimension = maxDim).also {
                        if (resolvedCachePath == null) resolvedCachePath = it.cachedSourceFilePath
                    }
                    resolvedCachePath != null && File(resolvedCachePath!!).exists() ->
                        loadFromFile(File(resolvedCachePath!!), maxDimension = maxDim)
                    drawableRes != null && drawableRes != 0 ->
                        loadFromDrawable(context, drawableRes, maxDimension = maxDim)
                    else -> throw ImageDecodeException("No image source specified")
                }
            } catch (oom: OutOfMemoryError) {
                lastErr = oom
            } catch (e: ImageDecodeException) {
                if (e.cause is OutOfMemoryError) {
                    lastErr = e
                } else {
                    throw e
                }
            }
        }
        throw ImageDecodeException("Image exceeds available memory", lastErr)
    }

    suspend fun loadFullResolution(
        context: Context,
        uri: Uri?,
        @DrawableRes drawableRes: Int?,
        cachedFilePath: String? = null
    ): Result<Bitmap> = withContext(Dispatchers.IO) {
        loadOriginalResolutionDataSync(context, uri, drawableRes, cachedFilePath).map { it.previewBitmap }
    }

    suspend fun cacheBackgroundUri(
        context: Context,
        uri: Uri
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val cached = copyUriToCacheFile(context, uri, prefix = "bg")
                ?: throw ImagePermissionException("Unable to read background image URI")
            // Validate decodability before accepting
            loadFromFile(cached, maxDimension = 1024).previewBitmap.recycle()
            cached.absolutePath
        }
    }

    fun decodeCachedBackgroundSync(path: String?, targetWidth: Int, targetHeight: Int): Bitmap? {
        if (path.isNullOrBlank()) return null
        val file = File(path)
        if (!file.exists()) return null
        val maxDim = max(targetWidth, targetHeight).coerceIn(256, 4096)
        return runCatching { loadFromFile(file, maxDim).previewBitmap }.getOrNull()
    }

    private fun loadFromUriWithCache(
        context: Context,
        uri: Uri,
        existingCachePath: String?,
        maxDimension: Int?
    ): LoadedImageData {
        // Persist a private read-only cache copy on preview load so temporary Photo Picker grants
        // cannot break later full-resolution exports or activity recreations.
        val cachedFile = existingCachePath?.let(::File)?.takeIf { it.exists() && it.length() > 0L }
            ?: copyUriToCacheFile(context, uri, prefix = "doc")

        // Prefer ImageDecoder on Android 9+ (API 28+) for reliable JPEG/PNG/WEBP/HEIC + EXIF + alpha
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val decodedByApi28 = runCatching {
                decodeWithImageDecoderUri(context, uri, maxDimension, cachedFile?.absolutePath)
            }.getOrNull()
            if (decodedByApi28 != null) return decodedByApi28
        }

        // Fallback 1: Decode directly from cached local file (immune to non-seekable content:// streams)
        if (cachedFile != null && cachedFile.exists() && cachedFile.length() > 0L) {
            val fromCache = runCatching {
                loadFromFile(cachedFile, maxDimension)
            }.getOrNull()
            if (fromCache != null) return fromCache
        }

        // Fallback 2: ParcelFileDescriptor + BitmapFactory
        val fromPfd = runCatching {
            decodeWithParcelFileDescriptor(context, uri, maxDimension, cachedFile?.absolutePath)
        }.getOrNull()
        if (fromPfd != null) return fromPfd

        // Fallback 3: InputStream + BitmapFactory
        val mime = runCatching { context.contentResolver.getType(uri) }.getOrNull() ?: "unknown"
        return try {
            decodeWithInputStream(context, uri, maxDimension, cachedFile?.absolutePath)
        } catch (sec: SecurityException) {
            throw ImagePermissionException("URI read permission denied", sec)
        } catch (oom: OutOfMemoryError) {
            throw ImageDecodeException("Image exceeds available memory", oom)
        } catch (e: Exception) {
            throw ImageDecodeException("Unsupported or unreadable image ($mime): ${e.message}", e)
        }
    }

    private fun copyUriToCacheFile(context: Context, uri: Uri, prefix: String): File? {
        return try {
            val dir = File(context.cacheDir, "pixora_sources").apply { if (!exists()) mkdirs() }
            val safeName = "${prefix}_${uri.toString().hashCode().toUInt()}_${UUID.randomUUID().toString().take(8)}.img"
            val outFile = File(dir, safeName)
            context.contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(outFile).use { output ->
                    input.copyTo(output, bufferSize = 16 * 1024)
                }
            } ?: return null
            if (outFile.length() > 0L) outFile else null
        } catch (_: Exception) {
            null
        }
    }

    private fun decodeWithImageDecoderUri(
        context: Context,
        uri: Uri,
        maxDimension: Int?,
        cachedPath: String?
    ): LoadedImageData {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) {
            throw IllegalStateException("ImageDecoder requires API 28")
        }
        val source = try {
            ImageDecoder.createSource(context.contentResolver, uri)
        } catch (e: Exception) {
            val file = cachedPath?.let(::File)?.takeIf { it.exists() } ?: throw e
            ImageDecoder.createSource(file)
        }
        return decodeImageDecoderSource(source, maxDimension, cachedPath)
    }

    private fun loadFromFile(file: File, maxDimension: Int?): LoadedImageData {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val api28 = runCatching {
                val source = ImageDecoder.createSource(file)
                decodeImageDecoderSource(source, maxDimension, file.absolutePath)
            }.getOrNull()
            if (api28 != null) return api28
        }

        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
            throw ImageDecodeException("Invalid image dimensions in file")
        }

        val exifOrientation = runCatching {
            ExifInterface(file.absolutePath).getAttributeInt(
                ExifInterface.TAG_ORIENTATION,
                ExifInterface.ORIENTATION_NORMAL
            )
        }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)

        var sample = if (maxDimension != null) {
            computeInSampleSize(bounds.outWidth, bounds.outHeight, maxDimension)
        } else {
            1
        }
        var decoded: Bitmap? = null
        repeat(3) {
            try {
                val opts = BitmapFactory.Options().apply {
                    inSampleSize = sample
                    inPreferredConfig = Bitmap.Config.ARGB_8888
                    inMutable = true
                }
                decoded = BitmapFactory.decodeFile(file.absolutePath, opts)
                if (decoded != null) return@repeat
            } catch (_: OutOfMemoryError) {
                sample *= 2
            }
        }
        val raw = decoded ?: throw ImageDecodeException("Failed to decode image file")
        val oriented = ensureSoftwareArgb8888(applyExifOrientation(raw, exifOrientation))
        val (origW, origH) = computeOrientedDimensions(bounds.outWidth, bounds.outHeight, exifOrientation)
        val finalBitmap = if (maxDimension != null) scaleDownIfNeeded(oriented, maxDimension) else oriented
        return LoadedImageData(
            previewBitmap = finalBitmap,
            originalWidth = origW,
            originalHeight = origH,
            hasAlpha = finalBitmap.hasAlpha(),
            cachedSourceFilePath = file.absolutePath
        )
    }

    private fun decodeImageDecoderSource(
        source: ImageDecoder.Source,
        maxDimension: Int?,
        cachedPath: String?
    ): LoadedImageData {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) {
            throw IllegalStateException("Requires API 28")
        }
        var originalW = 0
        var originalH = 0
        val bitmap = ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
            originalW = info.size.width
            originalH = info.size.height
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            decoder.isMutableRequired = true
            if (maxDimension != null && max(originalW, originalH) > maxDimension) {
                val ratio = maxDimension.toFloat() / max(originalW, originalH).toFloat()
                val targetW = (originalW * ratio).roundToInt().coerceAtLeast(1)
                val targetH = (originalH * ratio).roundToInt().coerceAtLeast(1)
                decoder.setTargetSize(targetW, targetH)
            }
        }
        val softwareBitmap = ensureSoftwareArgb8888(bitmap)
        return LoadedImageData(
            previewBitmap = softwareBitmap,
            originalWidth = originalW.coerceAtLeast(softwareBitmap.width),
            originalHeight = originalH.coerceAtLeast(softwareBitmap.height),
            hasAlpha = softwareBitmap.hasAlpha(),
            cachedSourceFilePath = cachedPath
        )
    }

    private fun decodeWithParcelFileDescriptor(
        context: Context,
        uri: Uri,
        maxDimension: Int?,
        cachedPath: String?
    ): LoadedImageData {
        val resolver = context.contentResolver
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openFileDescriptor(uri, "r")?.use { pfd ->
            BitmapFactory.decodeFileDescriptor(pfd.fileDescriptor, null, bounds)
        } ?: throw ImageDecodeException("Unable to open file descriptor")

        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
            throw ImageDecodeException("Invalid image bounds")
        }

        val exifOrientation = runCatching {
            resolver.openFileDescriptor(uri, "r")?.use { pfd ->
                ExifInterface(pfd.fileDescriptor).getAttributeInt(
                    ExifInterface.TAG_ORIENTATION,
                    ExifInterface.ORIENTATION_NORMAL
                )
            } ?: ExifInterface.ORIENTATION_NORMAL
        }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)

        var sample = if (maxDimension != null) {
            computeInSampleSize(bounds.outWidth, bounds.outHeight, maxDimension)
        } else {
            1
        }
        var decoded: Bitmap? = null
        repeat(3) {
            try {
                val opts = BitmapFactory.Options().apply {
                    inSampleSize = sample
                    inPreferredConfig = Bitmap.Config.ARGB_8888
                    inMutable = true
                }
                decoded = resolver.openFileDescriptor(uri, "r")?.use { pfd ->
                    BitmapFactory.decodeFileDescriptor(pfd.fileDescriptor, null, opts)
                }
                if (decoded != null) return@repeat
            } catch (_: OutOfMemoryError) {
                sample *= 2
            }
        }
        val raw = decoded ?: throw ImageDecodeException("BitmapFactory descriptor decode returned null")
        val oriented = ensureSoftwareArgb8888(applyExifOrientation(raw, exifOrientation))
        val (origW, origH) = computeOrientedDimensions(bounds.outWidth, bounds.outHeight, exifOrientation)
        val finalBitmap = if (maxDimension != null) scaleDownIfNeeded(oriented, maxDimension) else oriented
        return LoadedImageData(
            previewBitmap = finalBitmap,
            originalWidth = origW,
            originalHeight = origH,
            hasAlpha = finalBitmap.hasAlpha(),
            cachedSourceFilePath = cachedPath
        )
    }

    private fun decodeWithInputStream(
        context: Context,
        uri: Uri,
        maxDimension: Int?,
        cachedPath: String?
    ): LoadedImageData {
        val resolver = context.contentResolver
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri)?.use { stream ->
            BitmapFactory.decodeStream(stream, null, bounds)
        } ?: throw ImagePermissionException("Unable to open image stream")

        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
            throw ImageDecodeException("Unsupported or corrupted image format")
        }

        val exifOrientation = runCatching {
            resolver.openInputStream(uri)?.use { stream ->
                ExifInterface(stream).getAttributeInt(
                    ExifInterface.TAG_ORIENTATION,
                    ExifInterface.ORIENTATION_NORMAL
                )
            } ?: ExifInterface.ORIENTATION_NORMAL
        }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)

        var sample = if (maxDimension != null) {
            computeInSampleSize(bounds.outWidth, bounds.outHeight, maxDimension)
        } else {
            1
        }
        var decoded: Bitmap? = null
        repeat(3) {
            try {
                val opts = BitmapFactory.Options().apply {
                    inSampleSize = sample
                    inPreferredConfig = Bitmap.Config.ARGB_8888
                    inMutable = true
                }
                decoded = resolver.openInputStream(uri)?.use { stream ->
                    BitmapFactory.decodeStream(stream, null, opts)
                }
                if (decoded != null) return@repeat
            } catch (_: OutOfMemoryError) {
                sample *= 2
            }
        }
        val raw = decoded ?: throw ImageDecodeException("Failed to decode bitmap stream")
        val oriented = ensureSoftwareArgb8888(applyExifOrientation(raw, exifOrientation))
        val (origW, origH) = computeOrientedDimensions(bounds.outWidth, bounds.outHeight, exifOrientation)
        val finalBitmap = if (maxDimension != null) scaleDownIfNeeded(oriented, maxDimension) else oriented
        return LoadedImageData(
            previewBitmap = finalBitmap,
            originalWidth = origW,
            originalHeight = origH,
            hasAlpha = finalBitmap.hasAlpha(),
            cachedSourceFilePath = cachedPath
        )
    }

    private fun loadFromDrawable(
        context: Context,
        @DrawableRes drawableRes: Int,
        maxDimension: Int?
    ): LoadedImageData {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeResource(context.resources, drawableRes, bounds)
        var sampleSize = if (maxDimension != null && bounds.outWidth > 0) {
            computeInSampleSize(bounds.outWidth, bounds.outHeight, maxDimension)
        } else {
            1
        }
        var decoded: Bitmap? = null
        repeat(3) {
            try {
                val opts = BitmapFactory.Options().apply {
                    inSampleSize = sampleSize
                    inPreferredConfig = Bitmap.Config.ARGB_8888
                    inMutable = true
                }
                decoded = BitmapFactory.decodeResource(context.resources, drawableRes, opts)
                if (decoded != null) return@repeat
            } catch (_: OutOfMemoryError) {
                sampleSize *= 2
            }
        }
        val raw = decoded ?: throw ImageDecodeException("Failed to decode sample asset")
        val ensured = ensureSoftwareArgb8888(raw)
        val finalBitmap = if (maxDimension != null) scaleDownIfNeeded(ensured, maxDimension) else ensured
        return LoadedImageData(
            previewBitmap = finalBitmap,
            originalWidth = bounds.outWidth.coerceAtLeast(finalBitmap.width),
            originalHeight = bounds.outHeight.coerceAtLeast(finalBitmap.height),
            hasAlpha = finalBitmap.hasAlpha(),
            cachedSourceFilePath = null
        )
    }

    private fun ensureSoftwareArgb8888(bitmap: Bitmap): Bitmap {
        val isHardware = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            bitmap.config == Bitmap.Config.HARDWARE
        if (!isHardware && bitmap.config == Bitmap.Config.ARGB_8888 && bitmap.isMutable) {
            return bitmap
        }
        val copy = bitmap.copy(Bitmap.Config.ARGB_8888, true)
        if (copy !== bitmap && !bitmap.isRecycled) {
            bitmap.recycle()
        }
        return copy
    }

    private fun computeInSampleSize(width: Int, height: Int, maxDim: Int): Int {
        var sample = 1
        val largest = max(width, height)
        while (largest / sample > maxDim * 2) {
            sample *= 2
        }
        return sample
    }

    private fun scaleDownIfNeeded(bitmap: Bitmap, maxDim: Int): Bitmap {
        val largest = max(bitmap.width, bitmap.height)
        if (largest <= maxDim) return bitmap
        val ratio = maxDim.toFloat() / largest.toFloat()
        val targetW = (bitmap.width * ratio).roundToInt().coerceAtLeast(1)
        val targetH = (bitmap.height * ratio).roundToInt().coerceAtLeast(1)
        val scaled = Bitmap.createScaledBitmap(bitmap, targetW, targetH, true)
        if (scaled !== bitmap) bitmap.recycle()
        return scaled
    }

    private fun computeOrientedDimensions(width: Int, height: Int, orientation: Int): Pair<Int, Int> {
        return when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90,
            ExifInterface.ORIENTATION_ROTATE_270,
            ExifInterface.ORIENTATION_TRANSPOSE,
            ExifInterface.ORIENTATION_TRANSVERSE -> height to width
            else -> width to height
        }
    }

    private fun applyExifOrientation(bitmap: Bitmap, orientation: Int): Bitmap {
        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.setScale(-1f, 1f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.setRotate(180f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.setScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> {
                matrix.setRotate(90f)
                matrix.postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.setRotate(90f)
            ExifInterface.ORIENTATION_TRANSVERSE -> {
                matrix.setRotate(-90f)
                matrix.postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.setRotate(-90f)
            else -> return bitmap
        }
        val transformed = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
        if (transformed !== bitmap) bitmap.recycle()
        return transformed
    }
}
