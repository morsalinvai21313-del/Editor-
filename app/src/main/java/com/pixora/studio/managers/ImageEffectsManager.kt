package com.pixora.studio.managers

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import com.pixora.studio.models.EffectsState
import kotlin.math.roundToInt

object ImageEffectsManager {

    fun applyEffects(bitmap: Bitmap, effects: EffectsState): Bitmap {
        var current = bitmap

        // 1. Blur (fast downscale + multi-pass box blur + smooth upscale)
        if (effects.blur > 0.5f) {
            val blurred = fastBlur(current, effects.blur)
            if (current !== bitmap && current !== blurred) current.recycle()
            current = blurred
        }

        // 2. Soft Glow (bloom screen blend of blurred highlights)
        if (effects.softGlow > 0.5f) {
            val glowed = applySoftGlow(current, effects.softGlow)
            if (current !== bitmap && current !== glowed) current.recycle()
            current = glowed
        }

        // 3. Film Grain (deterministic luminance texture)
        if (effects.grain > 0.5f) {
            if (!current.isMutable) {
                val mutable = current.copy(Bitmap.Config.ARGB_8888, true)
                if (current !== bitmap) current.recycle()
                current = mutable
            }
            applyGrain(current, effects.grain)
        }

        return current
    }

    private fun applySoftGlow(source: Bitmap, strengthPercent: Float): Bitmap {
        val out = source.copy(Bitmap.Config.ARGB_8888, true)
        val bloom = fastBlur(source, 55f)
        val canvas = Canvas(out)
        val alpha = ((strengthPercent / 100f) * 165f).roundToInt().coerceIn(0, 185)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
            this.alpha = alpha
            xfermode = PorterDuffXfermode(PorterDuff.Mode.SCREEN)
        }
        canvas.drawBitmap(bloom, 0f, 0f, paint)
        if (bloom !== source && bloom !== out) bloom.recycle()
        return out
    }

    private fun applyGrain(bitmap: Bitmap, strengthPercent: Float) {
        val w = bitmap.width
        val h = bitmap.height
        val pixels = IntArray(w * h)
        bitmap.getPixels(pixels, 0, w, 0, 0, w, h)

        val amplitude = ((strengthPercent / 100f) * 44f).roundToInt().coerceAtLeast(1)
        val span = amplitude * 2 + 1
        var seed = 0x5F3759DF

        for (i in pixels.indices) {
            seed = seed * 1664525 + 1013904223
            val noise = ((seed ushr 16) % span) - amplitude
            val p = pixels[i]
            val a = (p ushr 24) and 0xFF
            val r = (((p ushr 16) and 0xFF) + noise).coerceIn(0, 255)
            val g = (((p ushr 8) and 0xFF) + noise).coerceIn(0, 255)
            val b = ((p and 0xFF) + noise).coerceIn(0, 255)
            pixels[i] = (a shl 24) or (r shl 16) or (g shl 8) or b
        }
        bitmap.setPixels(pixels, 0, w, 0, 0, w, h)
    }

    private fun fastBlur(source: Bitmap, strengthPercent: Float): Bitmap {
        val norm = (strengthPercent / 100f).coerceIn(0f, 1f)
        if (norm <= 0.005f) return source

        // Scale down proportionally for fast, authentic Gaussian-like blur without RenderScript
        val scaleFactor = (1f - norm * 0.82f).coerceIn(0.14f, 0.9f)
        val smallW = (source.width * scaleFactor).roundToInt().coerceAtLeast(8)
        val smallH = (source.height * scaleFactor).roundToInt().coerceAtLeast(8)

        val small = Bitmap.createScaledBitmap(source, smallW, smallH, true)
        val radius = (1 + (norm * 8f).roundToInt()).coerceIn(1, 10)
        boxBlurInPlace(small, radius)
        boxBlurInPlace(small, radius)

        val result = Bitmap.createScaledBitmap(small, source.width, source.height, true)
        if (small !== result) small.recycle()
        return result
    }

    private fun boxBlurInPlace(bitmap: Bitmap, radius: Int) {
        val w = bitmap.width
        val h = bitmap.height
        val pix = IntArray(w * h)
        val tmp = IntArray(w * h)
        bitmap.getPixels(pix, 0, w, 0, 0, w, h)

        val div = radius * 2 + 1
        // Horizontal pass
        for (y in 0 until h) {
            val row = y * w
            var rSum = 0
            var gSum = 0
            var bSum = 0
            var aSum = 0
            for (i in -radius..radius) {
                val p = pix[row + i.coerceIn(0, w - 1)]
                aSum += (p ushr 24) and 0xFF
                rSum += (p ushr 16) and 0xFF
                gSum += (p ushr 8) and 0xFF
                bSum += p and 0xFF
            }
            for (x in 0 until w) {
                tmp[row + x] = ((aSum / div) shl 24) or
                    ((rSum / div) shl 16) or
                    ((gSum / div) shl 8) or
                    (bSum / div)

                val outP = pix[row + (x - radius).coerceIn(0, w - 1)]
                val inP = pix[row + (x + radius + 1).coerceIn(0, w - 1)]
                aSum += ((inP ushr 24) and 0xFF) - ((outP ushr 24) and 0xFF)
                rSum += ((inP ushr 16) and 0xFF) - ((outP ushr 16) and 0xFF)
                gSum += ((inP ushr 8) and 0xFF) - ((outP ushr 8) and 0xFF)
                bSum += (inP and 0xFF) - (outP and 0xFF)
            }
        }

        // Vertical pass
        for (x in 0 until w) {
            var rSum = 0
            var gSum = 0
            var bSum = 0
            var aSum = 0
            for (i in -radius..radius) {
                val p = tmp[i.coerceIn(0, h - 1) * w + x]
                aSum += (p ushr 24) and 0xFF
                rSum += (p ushr 16) and 0xFF
                gSum += (p ushr 8) and 0xFF
                bSum += p and 0xFF
            }
            for (y in 0 until h) {
                pix[y * w + x] = ((aSum / div) shl 24) or
                    ((rSum / div) shl 16) or
                    ((gSum / div) shl 8) or
                    (bSum / div)

                val outP = tmp[(y - radius).coerceIn(0, h - 1) * w + x]
                val inP = tmp[(y + radius + 1).coerceIn(0, h - 1) * w + x]
                aSum += ((inP ushr 24) and 0xFF) - ((outP ushr 24) and 0xFF)
                rSum += ((inP ushr 16) and 0xFF) - ((outP ushr 16) and 0xFF)
                gSum += ((inP ushr 8) and 0xFF) - ((outP ushr 8) and 0xFF)
                bSum += (inP and 0xFF) - (outP and 0xFF)
            }
        }
        bitmap.setPixels(pix, 0, w, 0, 0, w, h)
    }
}
