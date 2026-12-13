package com.example.engine

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import android.util.LruCache
import com.example.data.BackgroundCatalog
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.random.Random

object BackgroundAssetRenderer {

    private val bitmapCache = object : LruCache<String, Bitmap>(32 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }

    fun clearCache() {
        bitmapCache.evictAll()
    }

    fun getOrRenderAssetBitmap(
        context: Context?,
        assetId: String,
        targetWidth: Int,
        targetHeight: Int
    ): Bitmap? {
        val bucketW = targetWidth.coerceIn(96, 1440).let { ((it + 63) / 64) * 64 }
        val bucketH = targetHeight.coerceIn(96, 1440).let { ((it + 63) / 64) * 64 }
        val key = "$assetId:${bucketW}x${bucketH}"
        bitmapCache.get(key)?.takeIf { !it.isRecycled }?.let { return it }

        val item = BackgroundCatalog.findById(assetId)
        val generated = when {
            item != null && item.drawableRes != 0 && context != null -> {
                decodeDrawableSampled(context, item.drawableRes, max(bucketW, bucketH))
            }
            item != null && item.isTexture -> {
                renderProceduralTexture(assetId, bucketW, bucketH)
            }
            assetId.startsWith("tex_") -> {
                renderProceduralTexture(assetId, bucketW, bucketH)
            }
            else -> {
                renderProceduralScene(assetId, bucketW, bucketH)
            }
        }
        if (generated != null) {
            bitmapCache.put(key, generated)
        }
        return generated
    }

    private fun decodeDrawableSampled(context: Context, drawableRes: Int, maxDim: Int): Bitmap? {
        return runCatching {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeResource(context.resources, drawableRes, bounds)
            var sample = 1
            val largest = max(bounds.outWidth, bounds.outHeight)
            while (largest > 0 && largest / sample > maxDim * 2) {
                sample *= 2
            }
            val opts = BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            val raw = BitmapFactory.decodeResource(context.resources, drawableRes, opts) ?: return null
            val rawMax = max(raw.width, raw.height)
            if (rawMax > maxDim) {
                val scale = maxDim.toFloat() / rawMax.toFloat()
                val scaled = Bitmap.createScaledBitmap(
                    raw,
                    (raw.width * scale).roundToInt().coerceAtLeast(1),
                    (raw.height * scale).roundToInt().coerceAtLeast(1),
                    true
                )
                if (scaled !== raw && !raw.isRecycled) raw.recycle()
                scaled
            } else {
                raw
            }
        }.getOrNull()
    }

    private fun renderProceduralScene(assetId: String, width: Int, height: Int): Bitmap {
        val w = width.coerceAtLeast(96)
        val h = height.coerceAtLeast(96)
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val wf = w.toFloat()
        val hf = h.toFloat()

        when (assetId) {
            "proc_sky_sunrise" -> {
                drawVerticalGradient(canvas, wf, hf, intArrayOf(0xFF283593.toInt(), 0xFF7E57C2.toInt(), 0xFFFF8A65.toInt(), 0xFFFFE082.toInt()))
                drawSoftSun(canvas, wf * 0.72f, hf * 0.62f, min(wf, hf) * 0.35f, 0xFFFFF59D.toInt())
                drawCloudLayer(canvas, wf, hf, 0.42f, 0x55FFF3E0, seed = 11)
                drawCloudLayer(canvas, wf, hf, 0.72f, 0x66FFCCBC, seed = 22)
            }
            "proc_sky_aurora" -> {
                drawVerticalGradient(canvas, wf, hf, intArrayOf(0xFF070B1E.toInt(), 0xFF0E2A47.toInt(), 0xFF103E53.toInt(), 0xFF0B132B.toInt()))
                drawAuroraRibbon(canvas, wf, hf, 0.25f, 0x8838F9D7.toInt(), 0x8843E97B.toInt())
                drawAuroraRibbon(canvas, wf, hf, 0.42f, 0x668B5CF6.toInt(), 0x664FC3F7.toInt())
                drawStars(canvas, wf, hf, seed = 41, count = 90)
                drawHillSilhouette(canvas, wf, hf, 0.80f, 0xFF050814.toInt(), amplitude = 0.08f, freq = 2.1f)
            }
            "proc_sky_twilight" -> {
                drawVerticalGradient(canvas, wf, hf, intArrayOf(0xFF0F1028.toInt(), 0xFF23255D.toInt(), 0xFF4A3B7A.toInt(), 0xFF7A4B7B.toInt()))
                drawStars(canvas, wf, hf, seed = 73, count = 110)
                drawSoftSun(canvas, wf * 0.26f, hf * 0.26f, min(wf, hf) * 0.16f, 0xFFE8EAF6.toInt())
                drawCloudLayer(canvas, wf, hf, 0.65f, 0x33CE93D8, seed = 88)
            }
            "proc_landscape_alpine" -> {
                drawVerticalGradient(canvas, wf, hf, intArrayOf(0xFF1E3C72.toInt(), 0xFF2A5298.toInt(), 0xFF8EC5FC.toInt(), 0xFFE0C3FC.toInt()))
                drawSoftSun(canvas, wf * 0.28f, hf * 0.24f, min(wf, hf) * 0.28f, 0xFFFFF8E1.toInt())
                drawMountainRange(canvas, wf, hf, baseY = 0.56f, peakH = 0.26f, color = 0xFF4A6FA5.toInt(), seed = 5)
                drawMountainRange(canvas, wf, hf, baseY = 0.68f, peakH = 0.22f, color = 0xFF2C4875.toInt(), seed = 9)
                drawHillSilhouette(canvas, wf, hf, 0.78f, 0xFF1B304D.toInt(), amplitude = 0.06f, freq = 3.2f)
            }
            "proc_nature_sunset_hills" -> {
                drawVerticalGradient(canvas, wf, hf, intArrayOf(0xFF3E2723.toInt(), 0xFFC65D3B.toInt(), 0xFFFFA726.toInt(), 0xFFFFE082.toInt()))
                drawSoftSun(canvas, wf * 0.5f, hf * 0.45f, min(wf, hf) * 0.32f, 0xFFFFF59D.toInt())
                drawHillSilhouette(canvas, wf, hf, 0.58f, 0xFF7A4B2E.toInt(), amplitude = 0.09f, freq = 1.9f)
                drawHillSilhouette(canvas, wf, hf, 0.71f, 0xFF4F6F3A.toInt(), amplitude = 0.08f, freq = 2.6f)
                drawHillSilhouette(canvas, wf, hf, 0.83f, 0xFF2B4A27.toInt(), amplitude = 0.07f, freq = 3.1f)
            }
            "proc_beach_lagoon" -> {
                drawVerticalGradient(canvas, wf, hf, intArrayOf(0xFF1A2A6C.toInt(), 0xFFB21F1F.toInt(), 0xFFFDBB2D.toInt()), endFraction = 0.58f)
                drawSoftSun(canvas, wf * 0.5f, hf * 0.52f, min(wf, hf) * 0.28f, 0xFFFFF176.toInt())
                val seaPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    shader = LinearGradient(0f, hf * 0.55f, 0f, hf, intArrayOf(0xFF006994.toInt(), 0xFF00A8B5.toInt(), 0xFFF3D5A5.toInt()), floatArrayOf(0f, 0.68f, 1f), Shader.TileMode.CLAMP)
                }
                canvas.drawRect(0f, hf * 0.55f, wf, hf, seaPaint)
                drawWaterRipples(canvas, wf, hf)
            }
            "proc_village_dusk" -> {
                drawVerticalGradient(canvas, wf, hf, intArrayOf(0xFF23253A.toInt(), 0xFF5B3F6B.toInt(), 0xFFD97862.toInt(), 0xFFF3B778.toInt()))
                drawHillSilhouette(canvas, wf, hf, 0.64f, 0xFF2C2638.toInt(), amplitude = 0.08f, freq = 2.2f)
                drawHillSilhouette(canvas, wf, hf, 0.77f, 0xFF1D1A29.toInt(), amplitude = 0.05f, freq = 3.0f)
                // Warm cottage window glow accents
                val glow = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFCC66.toInt() }
                for (i in 0..4) {
                    val cx = wf * (0.22f + i * 0.14f)
                    val cy = hf * (0.72f + (i % 2) * 0.04f)
                    canvas.drawRect(cx - wf * 0.03f, cy - hf * 0.04f, cx + wf * 0.03f, cy + hf * 0.02f, Paint().apply { color = 0xFF15121D.toInt() })
                    canvas.drawRect(cx - wf * 0.01f, cy - hf * 0.02f, cx + wf * 0.01f, cy, glow)
                }
            }
            "proc_forest_mist" -> {
                drawVerticalGradient(canvas, wf, hf, intArrayOf(0xFF162B24.toInt(), 0xFF2A4D3E.toInt(), 0xFF567D6B.toInt(), 0xFFA3C1AD.toInt()))
                drawPineLayer(canvas, wf, hf, 0.55f, 0xFF355C4B.toInt(), seed = 3, count = 18)
                drawPineLayer(canvas, wf, hf, 0.70f, 0xFF1E3F31.toInt(), seed = 7, count = 14)
                drawPineLayer(canvas, wf, hf, 0.85f, 0xFF0E241C.toInt(), seed = 13, count = 11)
            }
            "proc_city_neon" -> {
                drawVerticalGradient(canvas, wf, hf, intArrayOf(0xFF0D0821.toInt(), 0xFF1C1046.toInt(), 0xFF421C6D.toInt(), 0xFFEC3874.toInt()))
                drawCityBuildings(canvas, wf, hf)
            }
            else -> {
                drawVerticalGradient(canvas, wf, hf, intArrayOf(0xFF1F2436.toInt(), 0xFF3B496C.toInt(), 0xFF7B8FA1.toInt()))
            }
        }
        return bmp
    }

    private fun renderProceduralTexture(textureId: String, width: Int, height: Int): Bitmap {
        val w = width.coerceAtLeast(96)
        val h = height.coerceAtLeast(96)
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val wf = w.toFloat()
        val hf = h.toFloat()
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)

        when (textureId) {
            "tex_linen_weave" -> {
                canvas.drawColor(0xFFECE7DF.toInt())
                val step = max(6f, min(wf, hf) / 64f)
                paint.strokeWidth = max(1f, step * 0.25f)
                var x = 0f
                while (x < wf) {
                    paint.color = 0x1C5D534A
                    canvas.drawLine(x, 0f, x, hf, paint)
                    x += step
                }
                var y = 0f
                while (y < hf) {
                    paint.color = 0x185D534A
                    canvas.drawLine(0f, y, wf, y, paint)
                    y += step
                }
            }
            "tex_craft_paper" -> {
                canvas.drawColor(0xFFD9C3A5.toInt())
                val rnd = Random(101)
                val dots = (w * h / 45).coerceIn(200, 4000)
                paint.style = Paint.Style.FILL
                for (i in 0 until dots) {
                    paint.color = if (i % 2 == 0) 0x1A6B4F2A else 0x18FFF7EB
                    canvas.drawCircle(rnd.nextFloat() * wf, rnd.nextFloat() * hf, rnd.nextFloat() * 2.2f + 0.6f, paint)
                }
            }
            "tex_subtle_grid" -> {
                canvas.drawColor(0xFF181C26.toInt())
                val step = max(16f, min(wf, hf) / 14f)
                paint.strokeWidth = 1.5f
                paint.color = 0x2E90CAF9
                var x = 0f
                while (x <= wf) {
                    canvas.drawLine(x, 0f, x, hf, paint)
                    x += step
                }
                var y = 0f
                while (y <= hf) {
                    canvas.drawLine(0f, y, wf, y, paint)
                    y += step
                }
            }
            "tex_polka_dots" -> {
                canvas.drawColor(0xFF212432.toInt())
                val step = max(18f, min(wf, hf) / 10f)
                val r = step * 0.22f
                paint.style = Paint.Style.FILL
                paint.color = 0x44FF5E7E
                var row = 0
                var y = step * 0.5f
                while (y < hf + step) {
                    var x = if (row % 2 == 0) step * 0.5f else step
                    while (x < wf + step) {
                        canvas.drawCircle(x, y, r, paint)
                        x += step
                    }
                    row++
                    y += step
                }
            }
            "tex_marble_veins" -> {
                drawVerticalGradient(canvas, wf, hf, intArrayOf(0xFFF4F5F7.toInt(), 0xFFE3E7ED.toInt(), 0xFFF0F2F5.toInt()))
                paint.style = Paint.Style.STROKE
                val rnd = Random(303)
                for (v in 0..8) {
                    paint.color = if (v % 3 == 0) 0x3378909C else 0x2290A4AE
                    paint.strokeWidth = max(1.5f, min(wf, hf) * (0.004f + rnd.nextFloat() * 0.006f))
                    val path = Path()
                    var cx = 0f
                    var cy = hf * (0.1f + v * 0.1f)
                    path.moveTo(cx, cy)
                    val segments = 8
                    for (s in 1..segments) {
                        cx = wf * (s.toFloat() / segments)
                        cy += (rnd.nextFloat() - 0.5f) * hf * 0.14f
                        path.lineTo(cx, cy)
                    }
                    canvas.drawPath(path, paint)
                }
            }
            "tex_diagonal_stripe" -> {
                canvas.drawColor(0xFF1F2330.toInt())
                val step = max(14f, min(wf, hf) / 14f)
                paint.strokeWidth = step * 0.42f
                paint.color = 0x28FFFFFF
                val span = wf + hf
                var d = -hf
                while (d < span) {
                    canvas.drawLine(d, 0f, d + hf, hf, paint)
                    d += step
                }
            }
            else -> { // tex_brush_grain
                canvas.drawColor(0xFF282B36.toInt())
                val rnd = Random(505)
                paint.strokeWidth = 2f
                for (i in 0..600) {
                    paint.color = if (i % 2 == 0) 0x16FFFFFF else 0x18000000
                    val sx = rnd.nextFloat() * wf
                    val sy = rnd.nextFloat() * hf
                    val len = min(wf, hf) * (0.04f + rnd.nextFloat() * 0.08f)
                    canvas.drawLine(sx, sy, sx + len, sy + len * 0.25f, paint)
                }
            }
        }
        return bmp
    }

    private fun drawVerticalGradient(canvas: Canvas, w: Float, h: Float, colors: IntArray, endFraction: Float = 1f) {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(0f, 0f, 0f, h * endFraction, colors, null, Shader.TileMode.CLAMP)
        }
        canvas.drawRect(0f, 0f, w, h, paint)
    }

    private fun drawSoftSun(canvas: Canvas, cx: Float, cy: Float, radius: Float, color: Int) {
        val transparent = color and 0x00FFFFFF
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(cx, cy, radius.coerceAtLeast(8f), intArrayOf(color, Color.argb(110, Color.red(color), Color.green(color), Color.blue(color)), transparent), floatArrayOf(0f, 0.4f, 1f), Shader.TileMode.CLAMP)
        }
        canvas.drawCircle(cx, cy, radius, paint)
    }

    private fun drawCloudLayer(canvas: Canvas, w: Float, h: Float, yFrac: Float, color: Int, seed: Int) {
        val rnd = Random(seed)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color }
        for (i in 0..7) {
            val cx = w * rnd.nextFloat()
            val cy = h * (yFrac + (rnd.nextFloat() - 0.5f) * 0.14f)
            val rx = w * (0.12f + rnd.nextFloat() * 0.14f)
            val ry = h * (0.04f + rnd.nextFloat() * 0.04f)
            canvas.drawOval(cx - rx, cy - ry, cx + rx, cy + ry, paint)
        }
    }

    private fun drawAuroraRibbon(canvas: Canvas, w: Float, h: Float, yFrac: Float, colorA: Int, colorB: Int) {
        val path = Path()
        val baseY = h * yFrac
        path.moveTo(0f, baseY)
        val steps = 20
        for (i in 0..steps) {
            val t = i.toFloat() / steps
            val y = baseY + sin(t * PI * 2.2).toFloat() * h * 0.08f
            path.lineTo(w * t, y)
        }
        for (i in steps downTo 0) {
            val t = i.toFloat() / steps
            val y = baseY + h * 0.22f + cos(t * PI * 2.0).toFloat() * h * 0.06f
            path.lineTo(w * t, y)
        }
        path.close()
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(0f, baseY - h * 0.08f, w, baseY + h * 0.24f, colorA, colorB, Shader.TileMode.CLAMP)
        }
        canvas.drawPath(path, paint)
    }

    private fun drawStars(canvas: Canvas, w: Float, h: Float, seed: Int, count: Int) {
        val rnd = Random(seed)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        for (i in 0 until count) {
            val alpha = 110 + rnd.nextInt(145)
            paint.color = Color.argb(alpha, 255, 255, 255)
            canvas.drawCircle(rnd.nextFloat() * w, rnd.nextFloat() * h * 0.72f, 0.9f + rnd.nextFloat() * 1.8f, paint)
        }
    }

    private fun drawHillSilhouette(canvas: Canvas, w: Float, h: Float, baseY: Float, color: Int, amplitude: Float, freq: Float) {
        val path = Path()
        path.moveTo(0f, h)
        val steps = 28
        for (i in 0..steps) {
            val t = i.toFloat() / steps
            val y = h * (baseY + sin(t * PI * freq).toFloat() * amplitude)
            path.lineTo(w * t, y)
        }
        path.lineTo(w, h)
        path.close()
        canvas.drawPath(path, Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color })
    }

    private fun drawMountainRange(canvas: Canvas, w: Float, h: Float, baseY: Float, peakH: Float, color: Int, seed: Int) {
        val rnd = Random(seed)
        val path = Path()
        path.moveTo(0f, h)
        val peaks = 7
        for (i in 0..peaks) {
            val t = i.toFloat() / peaks
            val offset = if (i % 2 == 1) -h * peakH * (0.5f + rnd.nextFloat() * 0.5f) else 0f
            path.lineTo(w * t, h * baseY + offset)
        }
        path.lineTo(w, h)
        path.close()
        canvas.drawPath(path, Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color })
    }

    private fun drawWaterRipples(canvas: Canvas, w: Float, h: Float) {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0x55FFF59D
            strokeWidth = max(1.5f, h * 0.004f)
        }
        for (i in 0..10) {
            val y = h * (0.59f + i * 0.032f)
            val halfSpan = w * (0.18f - i * 0.01f).coerceAtLeast(0.03f)
            canvas.drawLine(w * 0.5f - halfSpan, y, w * 0.5f + halfSpan, y, paint)
        }
    }

    private fun drawPineLayer(canvas: Canvas, w: Float, h: Float, baseY: Float, color: Int, seed: Int, count: Int) {
        val rnd = Random(seed)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color }
        canvas.drawRect(0f, h * baseY, w, h, paint)
        for (i in 0..count) {
            val cx = w * (i.toFloat() / count)
            val treeH = h * (0.12f + rnd.nextFloat() * 0.14f)
            val treeW = w / count * 1.4f
            val topY = h * baseY - treeH
            val path = Path().apply {
                moveTo(cx, topY)
                lineTo(cx - treeW * 0.5f, h * baseY + 4f)
                lineTo(cx + treeW * 0.5f, h * baseY + 4f)
                close()
            }
            canvas.drawPath(path, paint)
        }
    }

    private fun drawCityBuildings(canvas: Canvas, w: Float, h: Float) {
        val rnd = Random(91)
        val bodyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF0A0918.toInt() }
        val winPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xCCFFD166.toInt() }
        val cols = 12
        val bw = w / cols
        for (i in 0 until cols) {
            val bh = h * (0.25f + rnd.nextFloat() * 0.35f)
            val left = i * bw
            val top = h - bh
            canvas.drawRect(left + 1f, top, left + bw - 1f, h, bodyPaint)
            val rows = 6
            for (r in 1..rows) {
                for (c in 0..1) {
                    if (rnd.nextBoolean()) {
                        val wx = left + bw * (0.25f + c * 0.35f)
                        val wy = top + r * (bh / (rows + 2))
                        canvas.drawRect(wx, wy, wx + bw * 0.18f, wy + bh * 0.04f, winPaint)
                    }
                }
            }
        }
    }
}
