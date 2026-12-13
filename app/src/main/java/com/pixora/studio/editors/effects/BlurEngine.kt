package com.pixora.studio.editors.effects

import android.graphics.Bitmap
import com.pixora.studio.models.EffectParams
import com.pixora.studio.models.VisualEffectType
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

object BlurEngine {

    fun applyBlurEffect(
        source: Bitmap,
        type: VisualEffectType,
        params: EffectParams
    ): Bitmap {
        if (source.isRecycled || source.width <= 0 || source.height <= 0) {
            return Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)
        }
        return when (type) {
            VisualEffectType.GAUSSIAN_BLUR -> applyGaussianBlur(source, params)
            VisualEffectType.MOTION_BLUR -> applyMotionBlur(source, params)
            VisualEffectType.RADIAL_BLUR -> applyRadialBlur(source, params)
            VisualEffectType.ZOOM_BLUR -> applyZoomBlur(source, params)
            VisualEffectType.LENS_BLUR -> applyLensBlur(source, params)
            VisualEffectType.BACKGROUND_BLUR -> applyBackgroundBlur(source, params)
            VisualEffectType.TILT_SHIFT -> applyTiltShift(source, params)
            VisualEffectType.BOKEH_BLUR -> applyBokehBlur(source, params)
            VisualEffectType.DIRECTIONAL_BLUR -> applyDirectionalBlur(source, params)
            VisualEffectType.SURFACE_BLUR -> applySurfaceBlur(source, params)
            else -> source.copy(Bitmap.Config.ARGB_8888, true)
        }
    }

    /**
     * 1. GAUSSIAN BLUR — 3-pass separable box blur approximating true Gaussian kernel,
     * with resolution-independent downscale acceleration for large radii.
     */
    fun applyGaussianBlur(source: Bitmap, params: EffectParams): Bitmap {
        val intensity = (params.intensity / 100f).coerceIn(0f, 1f)
        val radiusNorm = (params.radius / 100f).coerceIn(0f, 1f)
        val eff = (radiusNorm * (0.35f + 0.65f * intensity)).coerceIn(0f, 1f)
        if (eff <= 0.01f) return source.copy(Bitmap.Config.ARGB_8888, true)

        val blurred = gaussianApproxBitmap(source, eff)
        return if (intensity >= 0.99f) {
            blurred
        } else {
            val mixed = mixBitmaps(source, blurred, intensity)
            if (blurred !== source && !blurred.isRecycled) blurred.recycle()
            mixed
        }
    }

    fun gaussianApproxBitmap(source: Bitmap, normStrength: Float): Bitmap {
        if (source.isRecycled || source.width <= 0 || source.height <= 0) {
            return Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)
        }
        val norm = normStrength.coerceIn(0f, 1f)
        if (norm <= 0.005f) return source.copy(Bitmap.Config.ARGB_8888, true)

        val shortSide = min(source.width, source.height).toFloat().coerceAtLeast(16f)
        val maxWorkSide = (720f * (1f - norm * 0.62f)).coerceIn(160f, 720f)
        val scale = min(1f, maxWorkSide / max(source.width, source.height).toFloat())
        val workW = (source.width * scale).roundToInt().coerceAtLeast(12)
        val workH = (source.height * scale).roundToInt().coerceAtLeast(12)

        val work = if (workW != source.width || workH != source.height) {
            Bitmap.createScaledBitmap(source, workW, workH, true)
        } else {
            source.copy(Bitmap.Config.ARGB_8888, true)
        }

        val radius = (1 + (norm * min(workW, workH) * 0.055f).roundToInt()).coerceIn(1, 18)
        // 3 separable passes converge to an accurate Gaussian convolution bell curve
        boxBlurInPlace(work, radius)
        boxBlurInPlace(work, radius)
        boxBlurInPlace(work, max(1, radius / 2))

        val result = if (work.width != source.width || work.height != source.height) {
            Bitmap.createScaledBitmap(work, source.width, source.height, true).also {
                if (!work.isRecycled) work.recycle()
            }
        } else {
            work
        }
        return result
    }

    /**
     * 2. MOTION BLUR — 1D vector kernel convolution along [params.angle] scaled by [params.distance] and [params.strength].
     */
    fun applyMotionBlur(source: Bitmap, params: EffectParams): Bitmap {
        val strength = (params.strength / 100f).coerceIn(0f, 1f)
        val distNorm = (params.distance / 100f).coerceIn(0f, 1f)
        if (strength <= 0.01f || distNorm <= 0.01f) return source.copy(Bitmap.Config.ARGB_8888, true)

        val w = source.width
        val h = source.height
        val shortSide = min(w, h).toFloat().coerceAtLeast(16f)
        val workScale = min(1f, 640f / max(w, h).toFloat())
        val ww = (w * workScale).roundToInt().coerceAtLeast(16)
        val wh = (h * workScale).roundToInt().coerceAtLeast(16)
        val work = if (ww != w || wh != h) Bitmap.createScaledBitmap(source, ww, wh, true) else source

        val srcPix = IntArray(ww * wh)
        val dstPix = IntArray(ww * wh)
        work.getPixels(srcPix, 0, ww, 0, 0, ww, wh)

        val rad = Math.toRadians(params.angle.toDouble())
        val dx = cos(rad).toFloat()
        val dy = sin(rad).toFloat()
        val spanPx = max(2f, distNorm * min(ww, wh) * 0.14f)
        val halfSteps = (spanPx / 2f).roundToInt().coerceIn(3, 18)
        val count = halfSteps * 2 + 1

        for (y in 0 until wh) {
            val rowOffset = y * ww
            for (x in 0 until ww) {
                var aSum = 0f
                var rSum = 0f
                var gSum = 0f
                var bSum = 0f
                var wSum = 0f
                for (s in -halfSteps..halfSteps) {
                    val t = s.toFloat() / halfSteps.toFloat()
                    val weight = 1f - 0.45f * abs(t)
                    val sx = (x + t * spanPx * 0.5f * dx).roundToInt().coerceIn(0, ww - 1)
                    val sy = (y + t * spanPx * 0.5f * dy).roundToInt().coerceIn(0, wh - 1)
                    val p = srcPix[sy * ww + sx]
                    aSum += ((p ushr 24) and 0xFF) * weight
                    rSum += ((p ushr 16) and 0xFF) * weight
                    gSum += ((p ushr 8) and 0xFF) * weight
                    bSum += (p and 0xFF) * weight
                    wSum += weight
                }
                val orig = srcPix[rowOffset + x]
                val oa = (orig ushr 24) and 0xFF
                val or = (orig ushr 16) and 0xFF
                val og = (orig ushr 8) and 0xFF
                val ob = orig and 0xFF

                val ba = (aSum / wSum)
                val br = (rSum / wSum)
                val bg = (gSum / wSum)
                val bb = (bSum / wSum)

                val na = (oa + (ba - oa) * strength).roundToInt().coerceIn(0, 255)
                val nr = (or + (br - or) * strength).roundToInt().coerceIn(0, 255)
                val ng = (og + (bg - og) * strength).roundToInt().coerceIn(0, 255)
                val nb = (ob + (bb - ob) * strength).roundToInt().coerceIn(0, 255)
                dstPix[rowOffset + x] = (na shl 24) or (nr shl 16) or (ng shl 8) or nb
            }
        }

        val outWork = Bitmap.createBitmap(ww, wh, Bitmap.Config.ARGB_8888)
        outWork.setPixels(dstPix, 0, ww, 0, 0, ww, wh)
        if (work !== source && !work.isRecycled) work.recycle()

        return if (ww != w || wh != h) {
            Bitmap.createScaledBitmap(outWork, w, h, true).also { outWork.recycle() }
        } else {
            outWork
        }
    }

    /**
     * 3. RADIAL BLUR — Rotational spin blur centered at (centerX, centerY) preserving inner clear radius.
     */
    fun applyRadialBlur(source: Bitmap, params: EffectParams): Bitmap {
        val amount = (params.strength / 100f).coerceIn(0f, 1f)
        if (amount <= 0.01f) return source.copy(Bitmap.Config.ARGB_8888, true)

        val w = source.width
        val h = source.height
        val workScale = min(1f, 520f / max(w, h).toFloat())
        val ww = (w * workScale).roundToInt().coerceAtLeast(16)
        val wh = (h * workScale).roundToInt().coerceAtLeast(16)
        val work = if (ww != w || wh != h) Bitmap.createScaledBitmap(source, ww, wh, true) else source

        val srcPix = IntArray(ww * wh)
        val dstPix = IntArray(ww * wh)
        work.getPixels(srcPix, 0, ww, 0, 0, ww, wh)

        val cx = params.centerX.coerceIn(0f, 1f) * ww
        val cy = params.centerY.coerceIn(0f, 1f) * wh
        val maxDist = hypot(max(cx, ww - cx).toDouble(), max(cy, wh - cy).toDouble()).toFloat().coerceAtLeast(1f)
        val clearR = (params.radius / 100f) * maxDist * 0.45f
        val maxSpinRad = amount * 0.34f
        val samples = 11

        for (y in 0 until wh) {
            val rowOffset = y * ww
            val vy = y - cy
            for (x in 0 until ww) {
                val vx = x - cx
                val dist = hypot(vx.toDouble(), vy.toDouble()).toFloat()
                if (dist <= clearR) {
                    dstPix[rowOffset + x] = srcPix[rowOffset + x]
                    continue
                }
                val falloff = ((dist - clearR) / max(1f, maxDist - clearR)).coerceIn(0f, 1f)
                val arc = maxSpinRad * falloff
                var aSum = 0
                var rSum = 0
                var gSum = 0
                var bSum = 0
                val half = samples / 2
                for (s in -half..half) {
                    val theta = (s.toFloat() / half.toFloat()) * arc
                    val ct = cos(theta)
                    val st = sin(theta)
                    val sx = (cx + vx * ct - vy * st).roundToInt().coerceIn(0, ww - 1)
                    val sy = (cy + vx * st + vy * ct).roundToInt().coerceIn(0, wh - 1)
                    val p = srcPix[sy * ww + sx]
                    aSum += (p ushr 24) and 0xFF
                    rSum += (p ushr 16) and 0xFF
                    gSum += (p ushr 8) and 0xFF
                    bSum += p and 0xFF
                }
                dstPix[rowOffset + x] =
                    ((aSum / samples) shl 24) or
                        ((rSum / samples) shl 16) or
                        ((gSum / samples) shl 8) or
                        (bSum / samples)
            }
        }

        val outWork = Bitmap.createBitmap(ww, wh, Bitmap.Config.ARGB_8888)
        outWork.setPixels(dstPix, 0, ww, 0, 0, ww, wh)
        if (work !== source && !work.isRecycled) work.recycle()

        return if (ww != w || wh != h) {
            Bitmap.createScaledBitmap(outWork, w, h, true).also { outWork.recycle() }
        } else {
            outWork
        }
    }

    /**
     * 4. ZOOM BLUR — Radial streaks radiating from (centerX, centerY) proportional to [params.distance] and [params.intensity].
     */
    fun applyZoomBlur(source: Bitmap, params: EffectParams): Bitmap {
        val intensity = (params.intensity / 100f).coerceIn(0f, 1f)
        val distNorm = (params.distance / 100f).coerceIn(0f, 1f)
        if (intensity <= 0.01f || distNorm <= 0.01f) return source.copy(Bitmap.Config.ARGB_8888, true)

        val w = source.width
        val h = source.height
        val workScale = min(1f, 540f / max(w, h).toFloat())
        val ww = (w * workScale).roundToInt().coerceAtLeast(16)
        val wh = (h * workScale).roundToInt().coerceAtLeast(16)
        val work = if (ww != w || wh != h) Bitmap.createScaledBitmap(source, ww, wh, true) else source

        val srcPix = IntArray(ww * wh)
        val dstPix = IntArray(ww * wh)
        work.getPixels(srcPix, 0, ww, 0, 0, ww, wh)

        val cx = params.centerX.coerceIn(0f, 1f) * ww
        val cy = params.centerY.coerceIn(0f, 1f) * wh
        val zoomSpan = distNorm * intensity * 0.24f
        val samples = 12

        for (y in 0 until wh) {
            val rowOffset = y * ww
            val vy = y - cy
            for (x in 0 until ww) {
                val vx = x - cx
                var aSum = 0f
                var rSum = 0f
                var gSum = 0f
                var bSum = 0f
                var wSum = 0f
                for (i in 0 until samples) {
                    val t = i.toFloat() / (samples - 1).toFloat()
                    val scale = 1f - t * zoomSpan
                    val weight = 1f - 0.5f * t
                    val sx = (cx + vx * scale).roundToInt().coerceIn(0, ww - 1)
                    val sy = (cy + vy * scale).roundToInt().coerceIn(0, wh - 1)
                    val p = srcPix[sy * ww + sx]
                    aSum += ((p ushr 24) and 0xFF) * weight
                    rSum += ((p ushr 16) and 0xFF) * weight
                    gSum += ((p ushr 8) and 0xFF) * weight
                    bSum += (p and 0xFF) * weight
                    wSum += weight
                }
                dstPix[rowOffset + x] =
                    ((aSum / wSum).roundToInt().coerceIn(0, 255) shl 24) or
                        ((rSum / wSum).roundToInt().coerceIn(0, 255) shl 16) or
                        ((gSum / wSum).roundToInt().coerceIn(0, 255) shl 8) or
                        (bSum / wSum).roundToInt().coerceIn(0, 255)
            }
        }

        val outWork = Bitmap.createBitmap(ww, wh, Bitmap.Config.ARGB_8888)
        outWork.setPixels(dstPix, 0, ww, 0, 0, ww, wh)
        if (work !== source && !work.isRecycled) work.recycle()

        return if (ww != w || wh != h) {
            Bitmap.createScaledBitmap(outWork, w, h, true).also { outWork.recycle() }
        } else {
            outWork
        }
    }

    /**
     * 5. LENS BLUR — Aperture disc blur with optical highlight emphasis.
     */
    fun applyLensBlur(source: Bitmap, params: EffectParams): Bitmap {
        return applyOpticalDiscBlur(
            source = source,
            radiusNorm = (params.radius / 100f).coerceIn(0f, 1f),
            intensity = (params.intensity / 100f).coerceIn(0f, 1f),
            thresholdNorm = (params.threshold / 100f).coerceIn(0f, 1f),
            highlightBoost = 0.55f
        )
    }

    /**
     * 8. BOKEH BLUR — Strong optical bokeh discs blooming bright specular highlights above [params.threshold].
     */
    fun applyBokehBlur(source: Bitmap, params: EffectParams): Bitmap {
        return applyOpticalDiscBlur(
            source = source,
            radiusNorm = (params.radius / 100f).coerceIn(0f, 1f),
            intensity = (params.intensity / 100f).coerceIn(0f, 1f),
            thresholdNorm = (params.threshold / 100f).coerceIn(0f, 1f),
            highlightBoost = 1.65f
        )
    }

    private fun applyOpticalDiscBlur(
        source: Bitmap,
        radiusNorm: Float,
        intensity: Float,
        thresholdNorm: Float,
        highlightBoost: Float
    ): Bitmap {
        if (radiusNorm <= 0.01f || intensity <= 0.01f) return source.copy(Bitmap.Config.ARGB_8888, true)

        val w = source.width
        val h = source.height
        val workScale = min(1f, 380f / max(w, h).toFloat())
        val ww = (w * workScale).roundToInt().coerceAtLeast(16)
        val wh = (h * workScale).roundToInt().coerceAtLeast(16)
        val work = if (ww != w || wh != h) Bitmap.createScaledBitmap(source, ww, wh, true) else source

        val srcPix = IntArray(ww * wh)
        val dstPix = IntArray(ww * wh)
        work.getPixels(srcPix, 0, ww, 0, 0, ww, wh)

        val rPx = (1 + (radiusNorm * min(ww, wh) * 0.04f).roundToInt()).coerceIn(2, 9)
        // Build circular aperture offsets (sampled on stride 2 when large for speed)
        val offsetsX = mutableListOf<Int>()
        val offsetsY = mutableListOf<Int>()
        val stride = if (rPx >= 7) 2 else 1
        var dy = -rPx
        while (dy <= rPx) {
            var dx = -rPx
            while (dx <= rPx) {
                if (dx * dx + dy * dy <= rPx * rPx) {
                    offsetsX.add(dx)
                    offsetsY.add(dy)
                }
                dx += stride
            }
            dy += stride
        }
        val tapCount = offsetsX.size
        val lumThresh = 120f + thresholdNorm * 120f

        for (y in 0 until wh) {
            val rowOffset = y * ww
            for (x in 0 until ww) {
                var aSum = 0f
                var rSum = 0f
                var gSum = 0f
                var bSum = 0f
                var wSum = 0f
                for (k in 0 until tapCount) {
                    val sx = (x + offsetsX[k]).coerceIn(0, ww - 1)
                    val sy = (y + offsetsY[k]).coerceIn(0, wh - 1)
                    val p = srcPix[sy * ww + sx]
                    val pr = (p ushr 16) and 0xFF
                    val pg = (p ushr 8) and 0xFF
                    val pb = p and 0xFF
                    val pa = (p ushr 24) and 0xFF
                    val lum = 0.299f * pr + 0.587f * pg + 0.114f * pb
                    val weight = if (lum > lumThresh) {
                        1f + ((lum - lumThresh) / (256f - lumThresh)) * highlightBoost * 3.2f
                    } else 1f
                    aSum += pa * weight
                    rSum += pr * weight
                    gSum += pg * weight
                    bSum += pb * weight
                    wSum += weight
                }
                val orig = srcPix[rowOffset + x]
                val oa = (orig ushr 24) and 0xFF
                val or = (orig ushr 16) and 0xFF
                val og = (orig ushr 8) and 0xFF
                val ob = orig and 0xFF

                val na = (oa + (aSum / wSum - oa) * intensity).roundToInt().coerceIn(0, 255)
                val nr = (or + (rSum / wSum - or) * intensity).roundToInt().coerceIn(0, 255)
                val ng = (og + (gSum / wSum - og) * intensity).roundToInt().coerceIn(0, 255)
                val nb = (ob + (bSum / wSum - ob) * intensity).roundToInt().coerceIn(0, 255)
                dstPix[rowOffset + x] = (na shl 24) or (nr shl 16) or (ng shl 8) or nb
            }
        }

        val outWork = Bitmap.createBitmap(ww, wh, Bitmap.Config.ARGB_8888)
        outWork.setPixels(dstPix, 0, ww, 0, 0, ww, wh)
        if (work !== source && !work.isRecycled) work.recycle()

        return if (ww != w || wh != h) {
            Bitmap.createScaledBitmap(outWork, w, h, true).also { outWork.recycle() }
        } else {
            outWork
        }
    }

    /**
     * 6. BACKGROUND BLUR — Feathered subject/focal depth separation around (centerX, centerY)
     * with [params.radius] sharp subject zone, [params.feather], and [params.maskRefinement] edge sharpness.
     */
    fun applyBackgroundBlur(source: Bitmap, params: EffectParams): Bitmap {
        val strength = (params.strength / 100f).coerceIn(0f, 1f)
        if (strength <= 0.01f) return source.copy(Bitmap.Config.ARGB_8888, true)

        val blurred = gaussianApproxBitmap(source, strength)
        val w = source.width
        val h = source.height
        val baseRow = IntArray(w)
        val blurRow = IntArray(w)

        val cx = params.centerX.coerceIn(0f, 1f) * w
        val cy = params.centerY.coerceIn(0f, 1f) * h
        val shortSide = min(w, h).toFloat().coerceAtLeast(1f)
        val sharpR = (0.12f + (params.radius / 100f) * 0.34f) * shortSide
        val featherBand = max(12f, ((1f - (params.maskRefinement / 100f) * 0.65f) * (0.08f + (params.feather / 100f) * 0.38f)) * shortSide)

        for (y in 0 until h) {
            source.getPixels(baseRow, 0, w, 0, y, w, 1)
            blurred.getPixels(blurRow, 0, w, 0, y, w, 1)
            val dy = (y - cy) * 0.85f // slightly vertical portrait oval
            var rowDirty = false
            for (x in 0 until w) {
                val dx = x - cx
                val dist = hypot(dx.toDouble(), dy.toDouble()).toFloat()
                val t = ((dist - sharpR) / featherBand).coerceIn(0f, 1f)
                val smooth = t * t * (3f - 2f * t)
                if (smooth <= 0.002f) {
                    rowDirty = true // needs source pixel restored into blurred row
                } else if (smooth < 0.998f) {
                    baseRow[x] = lerpPixel(baseRow[x], blurRow[x], smooth)
                    rowDirty = true
                } else {
                    baseRow[x] = blurRow[x]
                }
            }
            if (rowDirty) {
                blurred.setPixels(baseRow, 0, w, 0, y, w, 1)
            }
        }
        return blurred
    }

    /**
     * 7. TILT SHIFT — Angled miniature focus plane across (centerY, angle) with crisp core and feathered blur bands.
     */
    fun applyTiltShift(source: Bitmap, params: EffectParams): Bitmap {
        val strength = (params.strength / 100f).coerceIn(0f, 1f)
        if (strength <= 0.01f) return source.copy(Bitmap.Config.ARGB_8888, true)

        val blurred = gaussianApproxBitmap(source, strength)
        val w = source.width
        val h = source.height
        val baseRow = IntArray(w)
        val blurRow = IntArray(w)

        val cx = w * 0.5f
        val cy = params.centerY.coerceIn(0.05f, 0.95f) * h
        val rad = Math.toRadians(params.angle.toDouble())
        val nx = -sin(rad).toFloat()
        val ny = cos(rad).toFloat()
        val shortSide = min(w, h).toFloat().coerceAtLeast(1f)
        val clearHalfBand = (0.05f + (params.radius / 100f) * 0.22f) * shortSide
        val featherBand = max(10f, (0.06f + (params.feather / 100f) * 0.30f) * shortSide)

        for (y in 0 until h) {
            source.getPixels(baseRow, 0, w, 0, y, w, 1)
            blurred.getPixels(blurRow, 0, w, 0, y, w, 1)
            val vy = y - cy
            var rowDirty = false
            for (x in 0 until w) {
                val vx = x - cx
                val planeDist = abs(vx * nx + vy * ny)
                val t = ((planeDist - clearHalfBand) / featherBand).coerceIn(0f, 1f)
                val smooth = t * t * (3f - 2f * t)
                if (smooth <= 0.002f) {
                    rowDirty = true // needs source pixel restored into blurred row
                } else if (smooth < 0.998f) {
                    baseRow[x] = lerpPixel(baseRow[x], blurRow[x], smooth)
                    rowDirty = true
                } else {
                    baseRow[x] = blurRow[x]
                }
            }
            if (rowDirty) {
                blurred.setPixels(baseRow, 0, w, 0, y, w, 1)
            }
        }
        return blurred
    }

    /**
     * 9. DIRECTIONAL BLUR — Anisotropic directional smoothing (smoother & broader than streaks of motion blur).
     */
    fun applyDirectionalBlur(source: Bitmap, params: EffectParams): Bitmap {
        val motion = applyMotionBlur(source, params)
        val soft = applyGaussianBlur(motion, params.copy(radius = params.distance * 0.35f, intensity = params.strength * 0.65f))
        if (motion !== source && motion !== soft && !motion.isRecycled) motion.recycle()
        return soft
    }

    /**
     * 10. SURFACE BLUR — Fast edge-preserving bilateral blur ([params.radius], [params.threshold], [params.strength]).
     */
    fun applySurfaceBlur(source: Bitmap, params: EffectParams): Bitmap {
        val strength = (params.strength / 100f).coerceIn(0f, 1f)
        if (strength <= 0.01f) return source.copy(Bitmap.Config.ARGB_8888, true)

        val w = source.width
        val h = source.height
        val workScale = min(1f, 440f / max(w, h).toFloat())
        val ww = (w * workScale).roundToInt().coerceAtLeast(16)
        val wh = (h * workScale).roundToInt().coerceAtLeast(16)
        val work = if (ww != w || wh != h) Bitmap.createScaledBitmap(source, ww, wh, true) else source

        val srcPix = IntArray(ww * wh)
        val dstPix = IntArray(ww * wh)
        work.getPixels(srcPix, 0, ww, 0, 0, ww, wh)

        val rPx = (1 + ((params.radius / 100f) * 5f).roundToInt()).coerceIn(1, 6)
        val colorThresh = 12f + (params.threshold / 100f) * 85f

        for (y in 0 until wh) {
            val rowOffset = y * ww
            for (x in 0 until ww) {
                val center = srcPix[rowOffset + x]
                val ca = (center ushr 24) and 0xFF
                val cr = (center ushr 16) and 0xFF
                val cg = (center ushr 8) and 0xFF
                val cb = center and 0xFF

                var aSum = 0f
                var rSum = 0f
                var gSum = 0f
                var bSum = 0f
                var wSum = 0f

                for (dy in -rPx..rPx) {
                    val sy = (y + dy).coerceIn(0, wh - 1)
                    val sRow = sy * ww
                    for (dx in -rPx..rPx) {
                        val sx = (x + dx).coerceIn(0, ww - 1)
                        val p = srcPix[sRow + sx]
                        val pr = (p ushr 16) and 0xFF
                        val pg = (p ushr 8) and 0xFF
                        val pb = p and 0xFF
                        val diff = (abs(pr - cr) + abs(pg - cg) + abs(pb - cb)) / 3f
                        if (diff > colorThresh * 1.4f) continue
                        val weight = (1f - (diff / (colorThresh * 1.4f))).coerceIn(0.05f, 1f)
                        aSum += ((p ushr 24) and 0xFF) * weight
                        rSum += pr * weight
                        gSum += pg * weight
                        bSum += pb * weight
                        wSum += weight
                    }
                }

                if (wSum <= 0.001f) {
                    dstPix[rowOffset + x] = center
                } else {
                    val sa = (aSum / wSum)
                    val sr = (rSum / wSum)
                    val sg = (gSum / wSum)
                    val sb = (bSum / wSum)
                    dstPix[rowOffset + x] =
                        ((ca + (sa - ca) * strength).roundToInt().coerceIn(0, 255) shl 24) or
                            ((cr + (sr - cr) * strength).roundToInt().coerceIn(0, 255) shl 16) or
                            ((cg + (sg - cg) * strength).roundToInt().coerceIn(0, 255) shl 8) or
                            (cb + (sb - cb) * strength).roundToInt().coerceIn(0, 255)
                }
            }
        }

        val outWork = Bitmap.createBitmap(ww, wh, Bitmap.Config.ARGB_8888)
        outWork.setPixels(dstPix, 0, ww, 0, 0, ww, wh)
        if (work !== source && !work.isRecycled) work.recycle()

        return if (ww != w || wh != h) {
            Bitmap.createScaledBitmap(outWork, w, h, true).also { outWork.recycle() }
        } else {
            outWork
        }
    }

    fun mixBitmaps(a: Bitmap, b: Bitmap, t: Float): Bitmap {
        if (a.isRecycled || a.width <= 0 || a.height <= 0) {
            return Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)
        }
        val ratio = t.coerceIn(0f, 1f)
        val w = a.width
        val h = a.height
        val scaledB = if (b.isRecycled) a else if (b.width != w || b.height != h) Bitmap.createScaledBitmap(b, w, h, true) else b
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val pa = IntArray(w)
        val pb = IntArray(w)
        for (y in 0 until h) {
            a.getPixels(pa, 0, w, 0, y, w, 1)
            scaledB.getPixels(pb, 0, w, 0, y, w, 1)
            for (x in 0 until w) {
                pa[x] = lerpPixel(pa[x], pb[x], ratio)
            }
            out.setPixels(pa, 0, w, 0, y, w, 1)
        }
        if (scaledB !== b && scaledB !== a && !scaledB.isRecycled) scaledB.recycle()
        return out
    }

    private fun lerpPixel(p1: Int, p2: Int, t: Float): Int {
        val a1 = (p1 ushr 24) and 0xFF
        val r1 = (p1 ushr 16) and 0xFF
        val g1 = (p1 ushr 8) and 0xFF
        val b1 = p1 and 0xFF

        val a2 = (p2 ushr 24) and 0xFF
        val r2 = (p2 ushr 16) and 0xFF
        val g2 = (p2 ushr 8) and 0xFF
        val b2 = p2 and 0xFF

        val a = (a1 + (a2 - a1) * t).roundToInt().coerceIn(0, 255)
        val r = (r1 + (r2 - r1) * t).roundToInt().coerceIn(0, 255)
        val g = (g1 + (g2 - g1) * t).roundToInt().coerceIn(0, 255)
        val b = (b1 + (b2 - b1) * t).roundToInt().coerceIn(0, 255)
        return (a shl 24) or (r shl 16) or (g shl 8) or b
    }

    private fun boxBlurInPlace(bitmap: Bitmap, radius: Int) {
        if (bitmap.isRecycled || radius <= 0) return
        val w = bitmap.width
        val h = bitmap.height
        if (w <= 0 || h <= 0) return
        val pix = IntArray(w * h)
        val tmp = IntArray(w * h)
        bitmap.getPixels(pix, 0, w, 0, 0, w, h)

        val div = radius * 2 + 1
        for (y in 0 until h) {
            val row = y * w
            var aSum = 0
            var rSum = 0
            var gSum = 0
            var bSum = 0
            for (i in -radius..radius) {
                val p = pix[row + i.coerceIn(0, w - 1)]
                aSum += (p ushr 24) and 0xFF
                rSum += (p ushr 16) and 0xFF
                gSum += (p ushr 8) and 0xFF
                bSum += p and 0xFF
            }
            for (x in 0 until w) {
                tmp[row + x] =
                    ((aSum / div) shl 24) or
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

        for (x in 0 until w) {
            var aSum = 0
            var rSum = 0
            var gSum = 0
            var bSum = 0
            for (i in -radius..radius) {
                val p = tmp[i.coerceIn(0, h - 1) * w + x]
                aSum += (p ushr 24) and 0xFF
                rSum += (p ushr 16) and 0xFF
                gSum += (p ushr 8) and 0xFF
                bSum += p and 0xFF
            }
            for (y in 0 until h) {
                pix[y * w + x] =
                    ((aSum / div) shl 24) or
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
