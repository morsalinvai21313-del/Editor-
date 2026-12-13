package com.pixora.studio.managers

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import com.pixora.studio.models.AdjustmentState
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.pow

object ImageAdjustmentManager {

    fun buildColorMatrix(adj: AdjustmentState): ColorMatrix {
        val matrix = ColorMatrix()

        // 1. Exposure (EV gain multiplier)
        if (adj.exposure != 0f) {
            val evScale = 2f.pow(adj.exposure / 100f)
            val expMatrix = ColorMatrix(
                floatArrayOf(
                    evScale, 0f, 0f, 0f, 0f,
                    0f, evScale, 0f, 0f, 0f,
                    0f, 0f, evScale, 0f, 0f,
                    0f, 0f, 0f, 1f, 0f
                )
            )
            matrix.postConcat(expMatrix)
        }

        // 2. Contrast (scale around 128)
        if (adj.contrast != 0f) {
            val scale = if (adj.contrast >= 0f) {
                1f + (adj.contrast / 100f) * 0.9f
            } else {
                1f + (adj.contrast / 100f) * 0.65f
            }
            val translate = (-0.5f * scale + 0.5f) * 255f
            val contrastMatrix = ColorMatrix(
                floatArrayOf(
                    scale, 0f, 0f, 0f, translate,
                    0f, scale, 0f, 0f, translate,
                    0f, 0f, scale, 0f, translate,
                    0f, 0f, 0f, 1f, 0f
                )
            )
            matrix.postConcat(contrastMatrix)
        }

        // 3. Brightness (additive luminance shift)
        if (adj.brightness != 0f) {
            val shift = (adj.brightness / 100f) * 85f
            val brightMatrix = ColorMatrix(
                floatArrayOf(
                    1f, 0f, 0f, 0f, shift,
                    0f, 1f, 0f, 0f, shift,
                    0f, 0f, 1f, 0f, shift,
                    0f, 0f, 0f, 1f, 0f
                )
            )
            matrix.postConcat(brightMatrix)
        }

        // 4. Saturation
        if (adj.saturation != 0f) {
            val sat = (1f + adj.saturation / 100f).coerceIn(0f, 2.2f)
            val satMatrix = ColorMatrix().apply { setSaturation(sat) }
            matrix.postConcat(satMatrix)
        }

        // 5. Temperature (warm R+/B- vs cool R-/B+) & Tint (G+ vs M+)
        if (adj.temperature != 0f || adj.tint != 0f) {
            val tempShift = (adj.temperature / 100f) * 28f
            val tintShift = (adj.tint / 100f) * 24f
            val wbMatrix = ColorMatrix(
                floatArrayOf(
                    1f, 0f, 0f, 0f, tempShift - tintShift * 0.35f,
                    0f, 1f, 0f, 0f, tintShift,
                    0f, 0f, 1f, 0f, -tempShift - tintShift * 0.35f,
                    0f, 0f, 0f, 1f, 0f
                )
            )
            matrix.postConcat(wbMatrix)
        }

        return matrix
    }

    fun applyAdjustments(
        source: Bitmap,
        adj: AdjustmentState,
        extraColorMatrix: ColorMatrix? = null,
        totalVignette: Float = adj.vignette
    ): Bitmap {
        val width = source.width
        val height = source.height
        val output = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(output)

        val combined = buildColorMatrix(adj)
        if (extraColorMatrix != null) {
            combined.postConcat(extraColorMatrix)
        }

        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
            colorFilter = ColorMatrixColorFilter(combined)
        }
        canvas.drawBitmap(source, 0f, 0f, paint)

        // Highlights & Shadows tonal curve LUT pass
        if (abs(adj.highlights) > 0.5f || abs(adj.shadows) > 0.5f) {
            applyHighlightsAndShadows(output, adj.highlights, adj.shadows)
        }

        // Vibrance selective chroma pass
        if (abs(adj.vibrance) > 0.5f) {
            applyVibrance(output, adj.vibrance / 100f)
        }

        // Clarity local midtone contrast pass
        if (abs(adj.clarity) > 0.5f) {
            applyClarity(output, adj.clarity / 100f)
        }

        // Sharpness 3x3 convolution pass
        if (adj.sharpness > 0.5f) {
            applySharpness(output, adj.sharpness / 100f)
        }

        // Radial Vignette pass
        if (totalVignette > 0.5f) {
            drawVignette(canvas, width, height, totalVignette)
        }

        return output
    }

    private fun applyVibrance(bitmap: Bitmap, amount: Float) {
        val w = bitmap.width
        val h = bitmap.height
        val pixels = IntArray(w * h)
        bitmap.getPixels(pixels, 0, w, 0, 0, w, h)
        val strength = amount.coerceIn(-1f, 1f) * 0.85f
        for (i in pixels.indices) {
            val p = pixels[i]
            val a = (p ushr 24) and 0xFF
            if (a == 0) continue
            val r = (p ushr 16) and 0xFF
            val g = (p ushr 8) and 0xFF
            val b = p and 0xFF
            val maxC = max(r, max(g, b))
            val minC = minOf(r, g, b)
            val sat = if (maxC == 0) 0f else (maxC - minC) / 255f
            val avg = (r + g + b) / 3f
            val amt = strength * (1f - sat)
            val nr = (r + (r - avg) * amt).toInt().coerceIn(0, 255)
            val ng = (g + (g - avg) * amt).toInt().coerceIn(0, 255)
            val nb = (b + (b - avg) * amt).toInt().coerceIn(0, 255)
            pixels[i] = (a shl 24) or (nr shl 16) or (ng shl 8) or nb
        }
        bitmap.setPixels(pixels, 0, w, 0, 0, w, h)
    }

    private fun applyClarity(bitmap: Bitmap, amount: Float) {
        val w = bitmap.width
        val h = bitmap.height
        if (w < 3 || h < 3) return
        val src = IntArray(w * h)
        val dst = IntArray(w * h)
        bitmap.getPixels(src, 0, w, 0, 0, w, h)
        src.copyInto(dst)
        val k = amount.coerceIn(-1f, 1f) * 0.75f
        for (y in 1 until h - 1) {
            val rowOffset = y * w
            for (x in 1 until w - 1) {
                val idx = rowOffset + x
                val c = src[idx]
                val a = (c ushr 24) and 0xFF
                if (a == 0) continue
                val cr = (c ushr 16) and 0xFF
                val cg = (c ushr 8) and 0xFF
                val cb = c and 0xFF

                val lum = (0.299f * cr + 0.587f * cg + 0.114f * cb) / 255f
                val midWeight = 1f - abs(lum - 0.5f) * 1.6f
                if (midWeight <= 0.05f) continue

                val up = src[idx - w]
                val down = src[idx + w]
                val left = src[idx - 1]
                val right = src[idx + 1]
                val ul = src[idx - w - 1]
                val ur = src[idx - w + 1]
                val dl = src[idx + w - 1]
                val dr = src[idx + w + 1]

                val avgR = (((up ushr 16) and 0xFF) + ((down ushr 16) and 0xFF) +
                    ((left ushr 16) and 0xFF) + ((right ushr 16) and 0xFF) +
                    ((ul ushr 16) and 0xFF) + ((ur ushr 16) and 0xFF) +
                    ((dl ushr 16) and 0xFF) + ((dr ushr 16) and 0xFF)) / 8f
                val avgG = (((up ushr 8) and 0xFF) + ((down ushr 8) and 0xFF) +
                    ((left ushr 8) and 0xFF) + ((right ushr 8) and 0xFF) +
                    ((ul ushr 8) and 0xFF) + ((ur ushr 8) and 0xFF) +
                    ((dl ushr 8) and 0xFF) + ((dr ushr 8) and 0xFF)) / 8f
                val avgB = ((up and 0xFF) + (down and 0xFF) +
                    (left and 0xFF) + (right and 0xFF) +
                    (ul and 0xFF) + (ur and 0xFF) +
                    (dl and 0xFF) + (dr and 0xFF)) / 8f

                val gain = k * midWeight
                val nr = (cr + (cr - avgR) * gain).toInt().coerceIn(0, 255)
                val ng = (cg + (cg - avgG) * gain).toInt().coerceIn(0, 255)
                val nb = (cb + (cb - avgB) * gain).toInt().coerceIn(0, 255)
                dst[idx] = (a shl 24) or (nr shl 16) or (ng shl 8) or nb
            }
        }
        bitmap.setPixels(dst, 0, w, 0, 0, w, h)
    }

    fun drawVignette(canvas: Canvas, width: Int, height: Int, strengthPercent: Float) {
        val strength = (strengthPercent / 100f).coerceIn(0f, 1f)
        if (strength <= 0.005f) return
        val cx = width / 2f
        val cy = height / 2f
        val radius = max(width, height) * 0.75f
        val edgeAlpha = (strength * 225).toInt().coerceIn(0, 235)
        val midAlpha = (strength * 75).toInt().coerceIn(0, 120)
        val shader = RadialGradient(
            cx,
            cy,
            radius,
            intArrayOf(
                0x00000000,
                0x00000000,
                (midAlpha shl 24),
                (edgeAlpha shl 24)
            ),
            floatArrayOf(0f, 0.48f, 0.78f, 1f),
            Shader.TileMode.CLAMP
        )
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.shader = shader }
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), paint)
    }

    private fun applyHighlightsAndShadows(bitmap: Bitmap, highlights: Float, shadows: Float) {
        val w = bitmap.width
        val h = bitmap.height
        val pixels = IntArray(w * h)
        bitmap.getPixels(pixels, 0, w, 0, 0, w, h)

        val shadowGain = (shadows / 100f) * 65f
        val highlightGain = (highlights / 100f) * 65f

        val lut = IntArray(256)
        for (i in 0..255) {
            val norm = i / 255f
            val shadowWeight = (1f - norm) * (1f - norm)
            val highlightWeight = norm * norm
            val adjusted = i + shadowGain * shadowWeight + highlightGain * highlightWeight
            lut[i] = adjusted.toInt().coerceIn(0, 255)
        }

        for (i in pixels.indices) {
            val p = pixels[i]
            val a = (p ushr 24) and 0xFF
            val r = lut[(p ushr 16) and 0xFF]
            val g = lut[(p ushr 8) and 0xFF]
            val b = lut[p and 0xFF]
            pixels[i] = (a shl 24) or (r shl 16) or (g shl 8) or b
        }

        bitmap.setPixels(pixels, 0, w, 0, 0, w, h)
    }

    private fun applySharpness(bitmap: Bitmap, amount: Float) {
        val w = bitmap.width
        val h = bitmap.height
        if (w < 3 || h < 3) return
        val src = IntArray(w * h)
        val dst = IntArray(w * h)
        bitmap.getPixels(src, 0, w, 0, 0, w, h)
        src.copyInto(dst)

        val k = amount.coerceIn(0f, 1f) * 1.15f
        for (y in 1 until h - 1) {
            val rowOffset = y * w
            for (x in 1 until w - 1) {
                val idx = rowOffset + x
                val c = src[idx]
                val up = src[idx - w]
                val down = src[idx + w]
                val left = src[idx - 1]
                val right = src[idx + 1]

                val a = (c ushr 24) and 0xFF
                val cr = (c ushr 16) and 0xFF
                val cg = (c ushr 8) and 0xFF
                val cb = c and 0xFF

                val avgR = (((up ushr 16) and 0xFF) + ((down ushr 16) and 0xFF) +
                    ((left ushr 16) and 0xFF) + ((right ushr 16) and 0xFF)) shr 2
                val avgG = (((up ushr 8) and 0xFF) + ((down ushr 8) and 0xFF) +
                    ((left ushr 8) and 0xFF) + ((right ushr 8) and 0xFF)) shr 2
                val avgB = ((up and 0xFF) + (down and 0xFF) +
                    (left and 0xFF) + (right and 0xFF)) shr 2

                val nr = (cr + (cr - avgR) * k).toInt().coerceIn(0, 255)
                val ng = (cg + (cg - avgG) * k).toInt().coerceIn(0, 255)
                val nb = (cb + (cb - avgB) * k).toInt().coerceIn(0, 255)
                dst[idx] = (a shl 24) or (nr shl 16) or (ng shl 8) or nb
            }
        }
        bitmap.setPixels(dst, 0, w, 0, 0, w, h)
    }
}
