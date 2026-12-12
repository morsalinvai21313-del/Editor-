package com.example.engine

import com.example.model.ExportAspectPolicy
import com.example.model.ExportFormat
import com.example.model.ExportResolutionPreset
import com.example.model.ExportSettings
import java.util.Locale
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

object ExportPresetManager {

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
            ExportResolutionPreset.CUSTOM -> customW.coerceIn(64, 8192) to customH.coerceIn(64, 8192)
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
                val outW = (safeCanvasW * scale).roundToInt().coerceIn(64, 8192)
                val outH = (safeCanvasH * scale).roundToInt().coerceIn(64, 8192)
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
                val q = quality.coerceIn(10, 100) / 100.0
                val bpp = 0.05 + 0.38 * (q * q)
                (pixels * bpp).toLong().coerceAtLeast(1024L)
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
