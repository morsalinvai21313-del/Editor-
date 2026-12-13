package com.pixora.studio.editors.effects

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import com.pixora.studio.models.EffectParams
import com.pixora.studio.models.LayerBlendMode
import com.pixora.studio.models.VisualEffectType
import java.util.Random
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

object ColorGradingEngine {

    fun applyCinematicEffect(
        source: Bitmap,
        type: VisualEffectType,
        params: EffectParams,
        blendMode: LayerBlendMode
    ): Bitmap {
        if (source.isRecycled || source.width <= 0 || source.height <= 0) {
            return Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)
        }
        return when (type) {
            VisualEffectType.CINEMATIC_COLOR_GRADING -> applyColorGrading(source, params)
            VisualEffectType.RGB_SPLIT -> applyRgbSplit(source, params)
            VisualEffectType.GLITCH -> applyGlitch(source, params)
            VisualEffectType.DOUBLE_EXPOSURE -> applyDoubleExposure(source, params, blendMode)
            VisualEffectType.FILM_GRAIN -> applyFilmGrain(source, params)
            VisualEffectType.VINTAGE -> applyVintage(source, params)
            VisualEffectType.RETRO -> applyRetro(source, params)
            VisualEffectType.VIGNETTE -> applyVignette(source, params)
            VisualEffectType.CHROMATIC_ABERRATION -> applyChromaticAberration(source, params)
            VisualEffectType.NOISE -> applyNoise(source, params)
            VisualEffectType.COLOR_TINT -> applyColorTint(source, params, blendMode)
            VisualEffectType.FADE -> applyFade(source, params)
            else -> source.copy(Bitmap.Config.ARGB_8888, true)
        }
    }

    /**
     * 1. CINEMATIC COLOR GRADING — 8-channel real color pipeline:
     * Temperature, Tint, Exposure, Contrast, Highlights, Shadows, Saturation, Vibrance.
     */
    fun applyColorGrading(source: Bitmap, params: EffectParams): Bitmap {
        val intensity = (params.intensity / 100f).coerceIn(0f, 1f)
        if (intensity <= 0.005f) return source.copy(Bitmap.Config.ARGB_8888, true)

        val w = source.width
        val h = source.height
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val stripRows = max(1, (262_144 / w).coerceIn(1, h))
        val pix = IntArray(w * stripRows)

        val temp = (params.temperature / 100f).coerceIn(-1f, 1f) * 42f * intensity
        val tint = (params.tint / 100f).coerceIn(-1f, 1f) * 32f * intensity
        val expGain = 2f.pow((params.exposure / 100f).coerceIn(-1f, 1f) * 1.4f * intensity)
        val contrastSlope = 1f + (params.contrast / 100f).coerceIn(-1f, 1f) * 0.68f * intensity
        val hiShift = (params.highlights / 100f).coerceIn(-1f, 1f) * 65f * intensity
        val shShift = (params.shadows / 100f).coerceIn(-1f, 1f) * 65f * intensity
        val satGain = 1f + (params.saturation / 100f).coerceIn(-1f, 1f) * intensity
        val vibStrength = (params.vibrance / 100f).coerceIn(-1f, 1f) * 0.85f * intensity

        var startY = 0
        while (startY < h) {
            val rows = min(stripRows, h - startY)
            val count = rows * w
            source.getPixels(pix, 0, w, 0, startY, w, rows)

            for (i in 0 until count) {
                val p = pix[i]
                val a = (p ushr 24) and 0xFF
                if (a == 0) continue

                var r = ((p ushr 16) and 0xFF).toFloat()
                var g = ((p ushr 8) and 0xFF).toFloat()
                var b = (p and 0xFF).toFloat()

                // White balance + Exposure
                r = (r + temp + tint * 0.35f) * expGain
                g = (g - tint * 0.65f) * expGain
                b = (b - temp + tint * 0.35f) * expGain

                // Tone-curve Highlights & Shadows separation
                val lum = (0.299f * r + 0.587f * g + 0.114f * b).coerceIn(0f, 255f) / 255f
                val shadowWeight = (1f - lum) * (1f - lum)
                val hiWeight = lum * lum
                val toneDelta = shShift * shadowWeight + hiShift * hiWeight
                r += toneDelta
                g += toneDelta
                b += toneDelta

                // Pivot Contrast around 128
                r = (r - 127.5f) * contrastSlope + 127.5f
                g = (g - 127.5f) * contrastSlope + 127.5f
                b = (b - 127.5f) * contrastSlope + 127.5f

                // Saturation + Adaptive Vibrance (protects already-saturated skin/reds)
                val lumaAfter = 0.299f * r + 0.587f * g + 0.114f * b
                val maxC = max(r, max(g, b))
                val minC = min(r, min(g, b))
                val chroma = ((maxC - minC) / 255f).coerceIn(0f, 1f)
                val adaptiveGain = satGain + vibStrength * (1f - chroma)

                r = lumaAfter + (r - lumaAfter) * adaptiveGain
                g = lumaAfter + (g - lumaAfter) * adaptiveGain
                b = lumaAfter + (b - lumaAfter) * adaptiveGain

                pix[i] = (a shl 24) or
                    (r.roundToInt().coerceIn(0, 255) shl 16) or
                    (g.roundToInt().coerceIn(0, 255) shl 8) or
                    b.roundToInt().coerceIn(0, 255)
            }
            out.setPixels(pix, 0, w, 0, startY, w, rows)
            startY += rows
        }
        return out
    }

    /**
     * 2. RGB SPLIT — Directional channel displacement along [params.angle].
     */
    fun applyRgbSplit(source: Bitmap, params: EffectParams): Bitmap {
        val intensity = (params.intensity / 100f).coerceIn(0f, 1f)
        if (intensity <= 0.005f) return source.copy(Bitmap.Config.ARGB_8888, true)

        val w = source.width
        val h = source.height
        val scale = max(1f, min(w, h) / 480f)
        val rad = Math.toRadians(params.angle.toDouble())
        val ux = cos(rad).toFloat()
        val uy = sin(rad).toFloat()

        val rOff = params.redOffset * scale * intensity
        val gOff = params.greenOffset * scale * intensity
        val bOff = params.blueOffset * scale * intensity

        val rx = (ux * rOff).roundToInt()
        val ry = (uy * rOff).roundToInt()
        val gx = (ux * gOff).roundToInt()
        val gy = (uy * gOff).roundToInt()
        val bx = (ux * bOff).roundToInt()
        val by = (uy * bOff).roundToInt()

        val minDy = min(0, min(ry, min(gy, by)))
        val maxDy = max(0, max(ry, max(gy, by)))

        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val stripRows = max(1, (262_144 / w).coerceIn(1, h))
        val winCapacity = (stripRows + (maxDy - minDy)).coerceAtLeast(1)
        val srcWin = IntArray(w * winCapacity)
        val dstStrip = IntArray(w * stripRows)

        var startY = 0
        while (startY < h) {
            val rows = min(stripRows, h - startY)
            val srcTop = (startY + minDy).coerceIn(0, h - 1)
            val srcBottom = (startY + rows - 1 + maxDy).coerceIn(srcTop, h - 1)
            val srcRows = srcBottom - srcTop + 1
            source.getPixels(srcWin, 0, w, 0, srcTop, w, srcRows)

            for (localY in 0 until rows) {
                val y = startY + localY
                val dstRow = localY * w
                val baseRow = (y - srcTop) * w
                val yR = ((y + ry).coerceIn(srcTop, srcBottom) - srcTop) * w
                val yG = ((y + gy).coerceIn(srcTop, srcBottom) - srcTop) * w
                val yB = ((y + by).coerceIn(srcTop, srcBottom) - srcTop) * w
                for (x in 0 until w) {
                    val orig = srcWin[baseRow + x]
                    val a = (orig ushr 24) and 0xFF
                    if (a == 0) {
                        dstStrip[dstRow + x] = 0
                        continue
                    }
                    val pr = srcWin[yR + (x + rx).coerceIn(0, w - 1)]
                    val pg = srcWin[yG + (x + gx).coerceIn(0, w - 1)]
                    val pb = srcWin[yB + (x + bx).coerceIn(0, w - 1)]
                    val r = (pr ushr 16) and 0xFF
                    val g = (pg ushr 8) and 0xFF
                    val b = pb and 0xFF
                    dstStrip[dstRow + x] = (a shl 24) or (r shl 16) or (g shl 8) or b
                }
            }
            out.setPixels(dstStrip, 0, w, 0, startY, w, rows)
            startY += rows
        }
        return out
    }

    /**
     * 3. GLITCH — Deterministic scanline slices + horizontal chromatic channel tearing.
     */
    fun applyGlitch(source: Bitmap, params: EffectParams): Bitmap {
        val intensity = (params.intensity / 100f).coerceIn(0f, 1f)
        if (intensity <= 0.005f) return source.copy(Bitmap.Config.ARGB_8888, true)

        val w = source.width
        val h = source.height
        val distNorm = (params.distance / 100f).coerceIn(0f, 1f)

        val rng = Random(4201L + (params.size.roundToInt() * 13L))
        val bandHeightBase = max(3, ((0.015f + (params.size / 100f) * 0.055f) * h).roundToInt())
        val maxShift = if (distNorm <= 0.005f) 0 else max(2, (distNorm * 0.09f * w * intensity).roundToInt())
        val rgbSep = if (maxShift <= 0) 0 else max(1, (maxShift * 0.45f).roundToInt())

        val rowShift = IntArray(h)
        val rowGlitch = BooleanArray(h)
        var yPtr = 0
        while (yPtr < h) {
            val sliceH = max(2, (bandHeightBase * (0.4f + rng.nextFloat() * 1.3f)).roundToInt())
            val active = rng.nextFloat() < (0.22f + 0.48f * intensity)
            val shift = if (active && maxShift > 0) (rng.nextInt(maxShift * 2 + 1) - maxShift) else 0
            val endY = min(h, yPtr + sliceH)
            for (yy in yPtr until endY) {
                rowShift[yy] = shift
                rowGlitch[yy] = active
            }
            yPtr = endY
        }

        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val stripRows = max(1, (262_144 / w).coerceIn(1, h))
        val srcStrip = IntArray(w * stripRows)
        val dstStrip = IntArray(w * stripRows)

        var startY = 0
        while (startY < h) {
            val rows = min(stripRows, h - startY)
            source.getPixels(srcStrip, 0, w, 0, startY, w, rows)
            for (localY in 0 until rows) {
                val y = startY + localY
                val row = localY * w
                val shift = rowShift[y]
                val active = rowGlitch[y]
                val scanDarken = if (y % 4 == 0 && active) 0.88f else 1f
                for (x in 0 until w) {
                    val base = srcStrip[row + x]
                    val a = (base ushr 24) and 0xFF
                    if (a == 0) {
                        dstStrip[row + x] = 0
                        continue
                    }
                    if (!active) {
                        dstStrip[row + x] = base
                        continue
                    }
                    val sx = (x + shift).coerceIn(0, w - 1)
                    val rx = (sx + rgbSep).coerceIn(0, w - 1)
                    val bx = (sx - rgbSep).coerceIn(0, w - 1)
                    val pr = srcStrip[row + rx]
                    val pg = srcStrip[row + sx]
                    val pb = srcStrip[row + bx]
                    val r = (((pr ushr 16) and 0xFF) * scanDarken).roundToInt().coerceIn(0, 255)
                    val g = (((pg ushr 8) and 0xFF) * scanDarken).roundToInt().coerceIn(0, 255)
                    val b = ((pb and 0xFF) * scanDarken).roundToInt().coerceIn(0, 255)
                    dstStrip[row + x] = (a shl 24) or (r shl 16) or (g shl 8) or b
                }
            }
            out.setPixels(dstStrip, 0, w, 0, startY, w, rows)
            startY += rows
        }
        return out
    }

    /**
     * 4. DOUBLE EXPOSURE — Transformed ghost exposure blended via [blendMode].
     */
    fun applyDoubleExposure(
        source: Bitmap,
        params: EffectParams,
        blendMode: LayerBlendMode
    ): Bitmap {
        val intensity = (params.intensity / 100f).coerceIn(0f, 1f)
        if (intensity <= 0.005f) return source.copy(Bitmap.Config.ARGB_8888, true)

        val w = source.width
        val h = source.height
        val ghost = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(ghost)
        val scale = 0.88f + (params.size / 100f) * 0.45f
        val dx = (params.centerX - 0.5f) * w * 0.75f
        val dy = (params.centerY - 0.5f) * h * 0.75f
        val m = Matrix().apply {
            postScale(scale, scale, w * 0.5f, h * 0.5f)
            postRotate(params.angle, w * 0.5f, h * 0.5f)
            postTranslate(dx, dy)
        }
        c.drawBitmap(source, m, Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG))

        val out = BlendModeRenderer.blendEffectedLayer(
            base = source,
            effected = ghost,
            blendMode = blendMode,
            opacity = intensity,
            maskAlpha = null
        )
        if (!ghost.isRecycled) ghost.recycle()
        return out
    }

    /**
     * 5. FILM GRAIN — Deterministic multi-scale organic grain with adjustable grain [params.size] & [params.contrast].
     */
    fun applyFilmGrain(source: Bitmap, params: EffectParams): Bitmap {
        val intensity = (params.intensity / 100f).coerceIn(0f, 1f)
        if (intensity <= 0.005f) return source.copy(Bitmap.Config.ARGB_8888, true)

        val w = source.width
        val h = source.height
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val stripRows = max(1, (262_144 / w).coerceIn(1, h))
        val pix = IntArray(w * stripRows)

        val grainCell = max(1, (1 + (params.size / 100f) * 2.5f).roundToInt())
        val gridW = (w + grainCell - 1) / grainCell
        val gridH = (h + grainCell - 1) / grainCell
        val rng = Random(9187L)
        val grainRow = FloatArray(gridW)
        var currentCellY = -1

        val amp = 46f * intensity
        val cBoost = 1f + (params.contrast / 100f) * 0.25f * intensity

        var startY = 0
        while (startY < h) {
            val rows = min(stripRows, h - startY)
            source.getPixels(pix, 0, w, 0, startY, w, rows)
            for (localY in 0 until rows) {
                val y = startY + localY
                val cellY = (y / grainCell).coerceAtMost(gridH - 1)
                while (currentCellY < cellY) {
                    currentCellY++
                    for (gx in 0 until gridW) {
                        grainRow[gx] = (rng.nextGaussian().toFloat() * 0.5f).coerceIn(-1.5f, 1.5f)
                    }
                }
                val row = localY * w
                for (x in 0 until w) {
                    val p = pix[row + x]
                    val a = (p ushr 24) and 0xFF
                    if (a == 0) continue

                    val gVal = grainRow[(x / grainCell).coerceAtMost(gridW - 1)] * amp
                    var r = ((p ushr 16) and 0xFF).toFloat()
                    var g = ((p ushr 8) and 0xFF).toFloat()
                    var b = (p and 0xFF).toFloat()

                    r = (r - 128f) * cBoost + 128f + gVal * 1.05f
                    g = (g - 128f) * cBoost + 128f + gVal
                    b = (b - 128f) * cBoost + 128f + gVal * 0.92f

                    pix[row + x] = (a shl 24) or
                        (r.roundToInt().coerceIn(0, 255) shl 16) or
                        (g.roundToInt().coerceIn(0, 255) shl 8) or
                        b.roundToInt().coerceIn(0, 255)
                }
            }
            out.setPixels(pix, 0, w, 0, startY, w, rows)
            startY += rows
        }
        return out
    }

    /**
     * 6. VINTAGE — Warm amber patina, matte shadow fade, and gentle vignette depth.
     */
    fun applyVintage(source: Bitmap, params: EffectParams): Bitmap {
        val intensity = (params.intensity / 100f).coerceIn(0f, 1f)
        if (intensity <= 0.005f) return source.copy(Bitmap.Config.ARGB_8888, true)

        val w = source.width
        val h = source.height
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val stripRows = max(1, (262_144 / w).coerceIn(1, h))
        val pix = IntArray(w * stripRows)

        val fadeLift = (params.fade / 100f) * 34f * intensity
        val warmth = (0.4f + (params.temperature / 100f) * 0.6f).coerceIn(-0.4f, 1.4f)
        val cornerStrength = (params.strength / 100f) * 0.45f * intensity
        val halfW = (w * 0.5f).coerceAtLeast(1f)
        val halfH = (h * 0.5f).coerceAtLeast(1f)

        var startY = 0
        while (startY < h) {
            val rows = min(stripRows, h - startY)
            source.getPixels(pix, 0, w, 0, startY, w, rows)
            for (localY in 0 until rows) {
                val y = startY + localY
                val ny = (y - halfH) / halfH
                val row = localY * w
                for (x in 0 until w) {
                    val p = pix[row + x]
                    val a = (p ushr 24) and 0xFF
                    if (a == 0) continue

                    val nx = (x - halfW) / halfW
                    val distSq = (nx * nx + ny * ny) * 0.5f
                    val vig = (1f - cornerStrength * distSq).coerceIn(0.35f, 1f)

                    val or = ((p ushr 16) and 0xFF).toFloat()
                    val og = ((p ushr 8) and 0xFF).toFloat()
                    val ob = (p and 0xFF).toFloat()

                    val sr = or * 0.86f + og * 0.24f + ob * 0.06f + 18f * warmth
                    val sg = or * 0.12f + og * 0.82f + ob * 0.08f + 8f * warmth
                    val sb = or * 0.04f + og * 0.14f + ob * 0.68f - 12f * warmth

                    val r = (or + (sr - or) * intensity) * 0.90f + fadeLift
                    val g = (og + (sg - og) * intensity) * 0.90f + fadeLift * 0.92f
                    val b = (ob + (sb - ob) * intensity) * 0.88f + fadeLift * 0.85f

                    pix[row + x] = (a shl 24) or
                        ((r * vig).roundToInt().coerceIn(0, 255) shl 16) or
                        ((g * vig).roundToInt().coerceIn(0, 255) shl 8) or
                        (b * vig).roundToInt().coerceIn(0, 255)
                }
            }
            out.setPixels(pix, 0, w, 0, startY, w, rows)
            startY += rows
        }
        return out
    }

    /**
     * 7. RETRO — Cross-processed cyan/teal shadows, warm golden highlights, fade, and subtle scanlines.
     */
    fun applyRetro(source: Bitmap, params: EffectParams): Bitmap {
        val intensity = (params.intensity / 100f).coerceIn(0f, 1f)
        if (intensity <= 0.005f) return source.copy(Bitmap.Config.ARGB_8888, true)

        val w = source.width
        val h = source.height
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val stripRows = max(1, (262_144 / w).coerceIn(1, h))
        val pix = IntArray(w * stripRows)

        val satAdj = 1f + (params.saturation / 100f) * 0.65f * intensity
        val fadeLift = (params.fade / 100f) * 28f * intensity
        val contrastMul = 1f + (params.contrast / 100f) * 0.45f * intensity

        var startY = 0
        while (startY < h) {
            val rows = min(stripRows, h - startY)
            source.getPixels(pix, 0, w, 0, startY, w, rows)
            for (localY in 0 until rows) {
                val y = startY + localY
                val row = localY * w
                val scanMul = if (y % 4 == 0) 1f - 0.06f * intensity else 1f
                for (x in 0 until w) {
                    val p = pix[row + x]
                    val a = (p ushr 24) and 0xFF
                    if (a == 0) continue

                    var r = ((p ushr 16) and 0xFF).toFloat()
                    var g = ((p ushr 8) and 0xFF).toFloat()
                    var b = (p and 0xFF).toFloat()

                    val lum = (0.299f * r + 0.587f * g + 0.114f * b) / 255f
                    val shadowW = 1f - lum
                    val hiW = lum

                    r = r + (hiW * 28f - shadowW * 16f) * intensity
                    g = g + (shadowW * 12f + hiW * 6f) * intensity
                    b = b + (shadowW * 26f - hiW * 22f) * intensity

                    r = (r - 127.5f) * contrastMul + 127.5f + fadeLift
                    g = (g - 127.5f) * contrastMul + 127.5f + fadeLift
                    b = (b - 127.5f) * contrastMul + 127.5f + fadeLift

                    val luma = 0.299f * r + 0.587f * g + 0.114f * b
                    r = (luma + (r - luma) * satAdj) * scanMul
                    g = (luma + (g - luma) * satAdj) * scanMul
                    b = (luma + (b - luma) * satAdj) * scanMul

                    pix[row + x] = (a shl 24) or
                        (r.roundToInt().coerceIn(0, 255) shl 16) or
                        (g.roundToInt().coerceIn(0, 255) shl 8) or
                        b.roundToInt().coerceIn(0, 255)
                }
            }
            out.setPixels(pix, 0, w, 0, startY, w, rows)
            startY += rows
        }
        return out
    }

    /**
     * 8. VIGNETTE — Custom tinted vignette with configurable [params.strength], [params.radius],
     * [params.feather], [params.roundness], and [params.colorInt].
     */
    fun applyVignette(source: Bitmap, params: EffectParams): Bitmap {
        val strength = (params.strength / 100f).coerceIn(0f, 1f)
        if (strength <= 0.005f) return source.copy(Bitmap.Config.ARGB_8888, true)

        val w = source.width
        val h = source.height
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val stripRows = max(1, (262_144 / w).coerceIn(1, h))
        val pix = IntArray(w * stripRows)

        val halfW = (w * 0.5f).coerceAtLeast(1f)
        val halfH = (h * 0.5f).coerceAtLeast(1f)
        val clearRadius = 0.22f + (params.radius / 100f) * 0.65f
        val featherSpan = max(0.12f, 0.18f + (params.feather / 100f) * 0.65f)
        val roundExp = 2f + ((100f - params.roundness.coerceIn(0f, 100f)) / 100f) * 2.5f

        val vr = Color.red(params.colorInt).toFloat()
        val vg = Color.green(params.colorInt).toFloat()
        val vb = Color.blue(params.colorInt).toFloat()

        var startY = 0
        while (startY < h) {
            val rows = min(stripRows, h - startY)
            source.getPixels(pix, 0, w, 0, startY, w, rows)
            for (localY in 0 until rows) {
                val y = startY + localY
                val ay = abs((y - halfH) / halfH).toDouble().pow(roundExp.toDouble()).toFloat()
                val row = localY * w
                for (x in 0 until w) {
                    val p = pix[row + x]
                    val a = (p ushr 24) and 0xFF
                    if (a == 0) continue

                    val ax = abs((x - halfW) / halfW).toDouble().pow(roundExp.toDouble()).toFloat()
                    val dist = (ax + ay).toDouble().pow((1.0 / roundExp)).toFloat()
                    val t = ((dist - clearRadius) / featherSpan).coerceIn(0f, 1f)
                    val smooth = t * t * (3f - 2f * t) * strength
                    if (smooth <= 0.002f) continue

                    val r = ((p ushr 16) and 0xFF).toFloat()
                    val g = ((p ushr 8) and 0xFF).toFloat()
                    val b = (p and 0xFF).toFloat()

                    val nr = (r + (vr - r) * smooth).roundToInt().coerceIn(0, 255)
                    val ng = (g + (vg - g) * smooth).roundToInt().coerceIn(0, 255)
                    val nb = (b + (vb - b) * smooth).roundToInt().coerceIn(0, 255)
                    pix[row + x] = (a shl 24) or (nr shl 16) or (ng shl 8) or nb
                }
            }
            out.setPixels(pix, 0, w, 0, startY, w, rows)
            startY += rows
        }
        return out
    }

    /**
     * 9. CHROMATIC ABERRATION — Radial optical dispersion shifting Red outward and Blue inward outside clear core [params.radius].
     */
    fun applyChromaticAberration(source: Bitmap, params: EffectParams): Bitmap {
        val intensity = (params.intensity / 100f).coerceIn(0f, 1f)
        if (intensity <= 0.005f) return source.copy(Bitmap.Config.ARGB_8888, true)

        val w = source.width
        val h = source.height
        val cx = w * 0.5f
        val cy = h * 0.5f
        val maxD = hypot(cx.toDouble(), cy.toDouble()).toFloat().coerceAtLeast(1f)
        val clearR = (params.radius / 100f) * 0.55f * maxD
        val maxFringePx = min(w, h) * 0.028f * intensity
        val rSign = (params.redOffset / 25f).coerceIn(-2f, 2f)
        val bSign = (params.blueOffset / 25f).coerceIn(-2f, 2f)
        val padY = kotlin.math.ceil((maxFringePx * max(abs(rSign), abs(bSign))).toDouble()).toInt().coerceIn(0, h)

        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val stripRows = max(1, (262_144 / w).coerceIn(1, h))
        val winCapacity = (stripRows + padY * 2).coerceAtLeast(1)
        val srcWin = IntArray(w * winCapacity)
        val dstStrip = IntArray(w * stripRows)

        var startY = 0
        while (startY < h) {
            val rows = min(stripRows, h - startY)
            val srcTop = (startY - padY).coerceIn(0, h - 1)
            val srcBottom = (startY + rows - 1 + padY).coerceIn(srcTop, h - 1)
            val srcRows = srcBottom - srcTop + 1
            source.getPixels(srcWin, 0, w, 0, srcTop, w, srcRows)

            for (localY in 0 until rows) {
                val y = startY + localY
                val dstRow = localY * w
                val baseRow = (y - srcTop) * w
                val vy = y - cy
                for (x in 0 until w) {
                    val base = srcWin[baseRow + x]
                    val a = (base ushr 24) and 0xFF
                    if (a == 0) {
                        dstStrip[dstRow + x] = 0
                        continue
                    }

                    val vx = x - cx
                    val d = hypot(vx.toDouble(), vy.toDouble()).toFloat()
                    if (d <= clearR || d <= 0.001f) {
                        dstStrip[dstRow + x] = base
                        continue
                    }
                    val normFalloff = ((d - clearR) / max(1f, maxD - clearR)).coerceIn(0f, 1f)
                    val ux = vx / d
                    val uy = vy / d
                    val shiftR = normFalloff * maxFringePx * rSign
                    val shiftB = normFalloff * maxFringePx * bSign

                    val rSx = (x + ux * shiftR).roundToInt().coerceIn(0, w - 1)
                    val rSy = ((y + uy * shiftR).roundToInt().coerceIn(srcTop, srcBottom) - srcTop)
                    val bSx = (x + ux * shiftB).roundToInt().coerceIn(0, w - 1)
                    val bSy = ((y + uy * shiftB).roundToInt().coerceIn(srcTop, srcBottom) - srcTop)

                    val r = (srcWin[rSy * w + rSx] ushr 16) and 0xFF
                    val g = (base ushr 8) and 0xFF
                    val b = srcWin[bSy * w + bSx] and 0xFF
                    dstStrip[dstRow + x] = (a shl 24) or (r shl 16) or (g shl 8) or b
                }
            }
            out.setPixels(dstStrip, 0, w, 0, startY, w, rows)
            startY += rows
        }
        return out
    }

    /**
     * 10. NOISE — Fine pixel noise with adjustable chroma color vs monochrome via [params.saturation].
     */
    fun applyNoise(source: Bitmap, params: EffectParams): Bitmap {
        val intensity = (params.intensity / 100f).coerceIn(0f, 1f)
        if (intensity <= 0.005f) return source.copy(Bitmap.Config.ARGB_8888, true)

        val w = source.width
        val h = source.height
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val stripRows = max(1, (262_144 / w).coerceIn(1, h))
        val pix = IntArray(w * stripRows)

        val colorWeight = ((params.saturation + 100f) / 200f).coerceIn(0f, 1f)
        val amp = 56f * intensity
        val rng = Random(31337L)

        var startY = 0
        while (startY < h) {
            val rows = min(stripRows, h - startY)
            val count = rows * w
            source.getPixels(pix, 0, w, 0, startY, w, rows)
            for (i in 0 until count) {
                val p = pix[i]
                val a = (p ushr 24) and 0xFF
                if (a == 0) continue

                val mono = (rng.nextFloat() * 2f - 1f) * amp
                val nr = mono + ((rng.nextFloat() * 2f - 1f) * amp - mono) * colorWeight
                val ng = mono + ((rng.nextFloat() * 2f - 1f) * amp - mono) * colorWeight
                val nb = mono + ((rng.nextFloat() * 2f - 1f) * amp - mono) * colorWeight

                val r = (((p ushr 16) and 0xFF) + nr).roundToInt().coerceIn(0, 255)
                val g = (((p ushr 8) and 0xFF) + ng).roundToInt().coerceIn(0, 255)
                val b = ((p and 0xFF) + nb).roundToInt().coerceIn(0, 255)
                pix[i] = (a shl 24) or (r shl 16) or (g shl 8) or b
            }
            out.setPixels(pix, 0, w, 0, startY, w, rows)
            startY += rows
        }
        return out
    }

    /**
     * 11. COLOR TINT — Custom wash of [params.colorInt] composited via [blendMode].
     */
    fun applyColorTint(
        source: Bitmap,
        params: EffectParams,
        blendMode: LayerBlendMode
    ): Bitmap {
        val intensity = (params.intensity / 100f).coerceIn(0f, 1f)
        if (intensity <= 0.005f) return source.copy(Bitmap.Config.ARGB_8888, true)

        val wash = Bitmap.createBitmap(source.width, source.height, Bitmap.Config.ARGB_8888)
        wash.eraseColor(params.colorInt or (0xFF shl 24))
        val out = BlendModeRenderer.blendEffectedLayer(
            base = source,
            effected = wash,
            blendMode = blendMode,
            opacity = intensity,
            maskAlpha = null
        )
        wash.recycle()
        return out
    }

    /**
     * 12. FADE — Matte black lift + contrast rolloff.
     */
    fun applyFade(source: Bitmap, params: EffectParams): Bitmap {
        val intensity = (params.intensity / 100f).coerceIn(0f, 1f)
        val fadeAmt = (params.fade / 100f).coerceIn(0f, 1f)
        if (intensity <= 0.005f || fadeAmt <= 0.005f) return source.copy(Bitmap.Config.ARGB_8888, true)

        val w = source.width
        val h = source.height
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val stripRows = max(1, (262_144 / w).coerceIn(1, h))
        val pix = IntArray(w * stripRows)

        val blackFloor = 58f * fadeAmt * intensity
        val slopeAdj = (1f - 0.28f * fadeAmt * intensity + (params.contrast / 100f) * 0.25f * intensity).coerceIn(0.45f, 1.4f)

        var startY = 0
        while (startY < h) {
            val rows = min(stripRows, h - startY)
            val count = rows * w
            source.getPixels(pix, 0, w, 0, startY, w, rows)
            for (i in 0 until count) {
                val p = pix[i]
                val a = (p ushr 24) and 0xFF
                if (a == 0) continue

                val r = (blackFloor + ((p ushr 16) and 0xFF) * slopeAdj).roundToInt().coerceIn(0, 255)
                val g = (blackFloor + ((p ushr 8) and 0xFF) * slopeAdj).roundToInt().coerceIn(0, 255)
                val b = (blackFloor + (p and 0xFF) * slopeAdj).roundToInt().coerceIn(0, 255)
                pix[i] = (a shl 24) or (r shl 16) or (g shl 8) or b
            }
            out.setPixels(pix, 0, w, 0, startY, w, rows)
            startY += rows
        }
        return out
    }
}
