package com.pixora.studio.exporting

import com.pixora.studio.models.ExportAspectPolicy
import com.pixora.studio.models.ExportFormat
import com.pixora.studio.models.ExportMemoryAssessment
import com.pixora.studio.models.ExportResolutionPreset
import com.pixora.studio.models.ExportSettings
import java.util.Locale
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

object ExportPresetManager {

    const val MIN_EXPORT_DIM = 64
    const val MAX_EXPORT_DIM = 8192
    const val MAX_EXPORT_PIXELS = 67_108_864L // 8192 x 8192
    const val TILED_COMPOSITING_THRESHOLD_PIXELS = 8_000_000L // > ~8MP (2K/4K/8K)

    fun isValidDimension(value: Int?): Boolean {
        return value != null && value in MIN_EXPORT_DIM..MAX_EXPORT_DIM
    }

    fun assessMemoryBudget(
        width: Int,
        height: Int,
        maxHeapBytes: Long = Runtime.getRuntime().maxMemory()
    ): ExportMemoryAssessment {
        val safeW = width.coerceAtLeast(1)
        val safeH = height.coerceAtLeast(1)
        val pixels = safeW.toLong() * safeH.toLong()
        // 4 bytes/px output buffer + working tile/pipeline headroom (~2.2x)
        val estimatedPeakBytes = (pixels * 4L * 22L) / 10L
        val estimatedPeakMb = (estimatedPeakBytes / (1024L * 1024L)).coerceAtLeast(1L)
        val safeBudgetBytes = ((maxHeapBytes.coerceAtLeast(128L * 1024L * 1024L)) * 85L) / 100L

        val blocked = safeW > MAX_EXPORT_DIM ||
            safeH > MAX_EXPORT_DIM ||
            pixels > MAX_EXPORT_PIXELS ||
            estimatedPeakBytes > safeBudgetBytes
        val highResWarning = !blocked && pixels >= TILED_COMPOSITING_THRESHOLD_PIXELS

        return ExportMemoryAssessment(
            width = safeW,
            height = safeH,
            estimatedPeakMb = estimatedPeakMb,
            isBlocked = blocked,
            isHighResolutionWarning = highResWarning
        )
    }

    fun presetBox(
        preset: ExportResolutionPreset,
        canvasW: Int,
        canvasH: Int,
        customW: Int,
        customH: Int,
        landscapeVariant: Boolean
    ): Pair<Int, Int> {
        val safeW = canvasW.coerceAtLeast(1)
        val safeH = canvasH.coerceAtLeast(1)
        return when (preset) {
            ExportResolutionPreset.ORIGINAL -> safeW to safeH
            ExportResolutionPreset.CUSTOM ->
                customW.coerceIn(MIN_EXPORT_DIM, MAX_EXPORT_DIM) to
                    customH.coerceIn(MIN_EXPORT_DIM, MAX_EXPORT_DIM)
            else -> {
                val baseW = preset.baseWidth
                val baseH = preset.baseHeight
                val small = min(baseW, baseH)
                val large = max(baseW, baseH)
                if (landscapeVariant) large to small else small to large
            }
        }
    }

    fun resolveOutputDimensions(
        canvasW: Int,
        canvasH: Int,
        settings: ExportSettings
    ): Pair<Int, Int> {
        val safeCanvasW = canvasW.coerceAtLeast(1)
        val safeCanvasH = canvasH.coerceAtLeast(1)
        if (settings.resolutionPreset == ExportResolutionPreset.ORIGINAL) {
            return safeCanvasW to safeCanvasH
        }

        val (boxW, boxH) = presetBox(
            preset = settings.resolutionPreset,
            canvasW = safeCanvasW,
            canvasH = safeCanvasH,
            customW = settings.customWidth,
            customH = settings.customHeight,
            landscapeVariant = settings.isLandscapeVariant
        )

        return when (settings.aspectPolicy) {
            ExportAspectPolicy.PRESERVE_ASPECT -> {
                // Fit canvas inside requested box WITHOUT distortion or padding, preserving canvas AR
                val scale = min(boxW.toFloat() / safeCanvasW, boxH.toFloat() / safeCanvasH)
                val outW = (safeCanvasW * scale).roundToInt().coerceIn(MIN_EXPORT_DIM, MAX_EXPORT_DIM)
                val outH = (safeCanvasH * scale).roundToInt().coerceIn(MIN_EXPORT_DIM, MAX_EXPORT_DIM)
                outW to outH
            }
            ExportAspectPolicy.FIT_CANVAS,
            ExportAspectPolicy.CROP_TO_FILL -> {
                // Exact requested preset dimensions; composition is fitted (letterboxed) or center-cropped without distortion
                boxW to boxH
            }
        }
    }

    fun estimateFileSizeBytes(
        width: Int,
        height: Int,
        format: ExportFormat,
        quality: Int,
        preserveTransparency: Boolean
    ): Long {
        val pixels = width.toLong().coerceAtLeast(1L) * height.toLong().coerceAtLeast(1L)
        return when (format) {
            ExportFormat.PNG -> {
                val bpp = if (preserveTransparency) 1.35 else 1.15
                (pixels * bpp).toLong().coerceAtLeast(2048L)
            }
            ExportFormat.JPG -> {
                val q = quality.coerceIn(10, 100) / 100.0
                val bpp = 0.08 + 0.52 * (q * q)
                (pixels * bpp).toLong().coerceAtLeast(1024L)
            }
            ExportFormat.WEBP -> {
                if (quality >= 100) {
                    val bpp = if (preserveTransparency) 1.05 else 0.90
                    (pixels * bpp).toLong().coerceAtLeast(1536L)
                } else {
                    val q = quality.coerceIn(10, 100) / 100.0
                    val bpp = 0.05 + 0.38 * (q * q)
                    (pixels * bpp).toLong().coerceAtLeast(1024L)
                }
            }
        }
    }

    fun formatByteSize(bytes: Long): String {
        val safe = bytes.coerceAtLeast(0L)
        return when {
            safe < 1024L -> "$safe B"
            safe < 1024L * 1024L -> String.format(Locale.US, "%.1f KB", safe / 1024.0)
            else -> String.format(Locale.US, "%.2f MB", safe / (1024.0 * 1024.0))
        }
    }
}

