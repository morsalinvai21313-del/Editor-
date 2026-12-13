package com.pixora.studio.editors.effects

import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.SweepGradient
import com.pixora.studio.models.EffectParams
import com.pixora.studio.models.LayerBlendMode
import com.pixora.studio.models.VisualEffectType
import java.util.Random
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

object LightingEffectEngine {

    /**
     * Generates a dedicated ARGB lighting layer bitmap matching [source] dimensions,
     * which can be blended onto [source] with any [LayerBlendMode], opacity, and mask.
     */
    fun generateLightOverlay(
        source: Bitmap,
        type: VisualEffectType,
        params: EffectParams
    ): Bitmap {
        if (source.isRecycled || source.width <= 0 || source.height <= 0) {
            return Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)
        }
        val w = source.width
        val h = source.height
        val overlay = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(overlay)

        when (type) {
            VisualEffectType.LENS_FLARE -> drawLensFlare(canvas, w, h, params)
            VisualEffectType.LIGHT_RAYS -> drawLightRays(canvas, w, h, params)
            VisualEffectType.NEON_GLOW -> drawNeonEdgeGlow(canvas, source, params)
            VisualEffectType.LIGHT_LEAKS -> drawLightLeaks(canvas, w, h, params)
            VisualEffectType.LIGHTNING_OVERLAY -> drawLightningOverlay(canvas, w, h, params)
            VisualEffectType.GLOW_LINES -> drawGlowLines(canvas, w, h, params)
            VisualEffectType.SOFT_LIGHT -> drawSoftLightBloom(canvas, source, params)
            VisualEffectType.SPOTLIGHT -> drawSpotlight(canvas, w, h, params)
            VisualEffectType.AMBIENT_LIGHTING -> drawAmbientLighting(canvas, w, h, params)
            VisualEffectType.RGB_LIGHTING -> drawRgbLighting(canvas, w, h, params)
            else -> Unit
        }

        // Optional post-blur softness on generated lighting layer
        val blurNorm = (params.blur / 100f).coerceIn(0f, 1f)
        if (blurNorm > 0.15f && type != VisualEffectType.NEON_GLOW && type != VisualEffectType.SOFT_LIGHT) {
            val blurred = BlurEngine.gaussianApproxBitmap(overlay, blurNorm * 0.45f)
            if (!overlay.isRecycled) overlay.recycle()
            return blurred
        }
        return overlay
    }

    fun applyLightingEffect(
        source: Bitmap,
        type: VisualEffectType,
        params: EffectParams,
        blendMode: LayerBlendMode,
        maskAlpha: IntArray?
    ): Bitmap {
        if (source.isRecycled || source.width <= 0 || source.height <= 0) {
            return Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)
        }
        val intensity = (params.intensity / 100f).coerceIn(0f, 1f)
        val opacity = (params.opacity / 100f).coerceIn(0f, 1f)
        val totalStrength = (intensity * opacity).coerceIn(0f, 1f)
        if (totalStrength <= 0.005f) return source.copy(Bitmap.Config.ARGB_8888, true)

        if (type == VisualEffectType.SPOTLIGHT) {
            return applySpotlightComposite(source, params, blendMode, totalStrength, maskAlpha)
        }

        val lightLayer = generateLightOverlay(source, type, params)
        val out = BlendModeRenderer.blendEffectedLayer(
            base = source,
            effected = lightLayer,
            blendMode = blendMode,
            opacity = totalStrength,
            maskAlpha = maskAlpha
        )
        if (!lightLayer.isRecycled) lightLayer.recycle()
        return out
    }

    private fun applySpotlightComposite(
        source: Bitmap,
        params: EffectParams,
        blendMode: LayerBlendMode,
        strength: Float,
        maskAlpha: IntArray?
    ): Bitmap {
        val w = source.width
        val h = source.height
        val darkStage = source.copy(Bitmap.Config.ARGB_8888, true)
        val cx = params.centerX.coerceIn(0f, 1f) * w
        val cy = params.centerY.coerceIn(0f, 1f) * h
        val shortSide = min(w, h).toFloat().coerceAtLeast(16f)
        val coneRadius = ((0.20f + (params.size / 100f) * 0.55f) * shortSide).coerceAtLeast(1f)
        val feather = max(coneRadius * 1.15f, coneRadius * (1.15f + (params.feather / 100f) * 1.4f)).coerceAtLeast(2f)

        // Subtly dim stage outside spotlight cone so spotlight drama pops cleanly
        val shadowOverlay = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val sc = Canvas(shadowOverlay)
        val dimAlpha = (160f * strength).roundToInt().coerceIn(0, 210)
        val bgDim = RadialGradient(
            cx, cy, feather,
            intArrayOf(0x00000000, Color.argb((dimAlpha * 0.45f).roundToInt(), 0, 0, 0), Color.argb(dimAlpha, 0, 0, 0)),
            floatArrayOf(0f, (coneRadius / feather).coerceIn(0.15f, 0.8f), 1f),
            Shader.TileMode.CLAMP
        )
        sc.drawRect(0f, 0f, w.toFloat(), h.toFloat(), Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = bgDim })
        BlendModeRenderer.compositeOnto(darkStage, shadowOverlay, LayerBlendMode.NORMAL, 1f, maskAlpha)
        shadowOverlay.recycle()

        val beam = generateLightOverlay(source, VisualEffectType.SPOTLIGHT, params)
        BlendModeRenderer.compositeOnto(darkStage, beam, blendMode, strength, maskAlpha)
        beam.recycle()
        return darkStage
    }

    private fun drawLensFlare(canvas: Canvas, w: Int, h: Int, params: EffectParams) {
        val cx = params.centerX.coerceIn(0f, 1f) * w
        val cy = params.centerY.coerceIn(0f, 1f) * h
        val shortSide = min(w, h).toFloat().coerceAtLeast(16f)
        val radius = ((0.18f + (params.size / 100f) * 0.52f) * shortSide).coerceAtLeast(4f)
        val baseColor = params.colorInt
        val rgb = baseColor and 0x00FFFFFF

        // 1. Central radial sunburst halo
        val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                cx, cy, radius,
                intArrayOf(
                    Color.WHITE,
                    (0xCC shl 24) or rgb,
                    (0x44 shl 24) or rgb,
                    0x00000000
                ),
                floatArrayOf(0f, 0.14f, 0.46f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawCircle(cx, cy, radius, haloPaint)

        // 2. Anamorphic streak + rotated rays
        canvas.save()
        canvas.translate(cx, cy)
        canvas.rotate(params.angle)
        val streakLen = (radius * 1.9f).coerceAtLeast(4f)
        val streakThick = max(4f, radius * 0.08f)
        val streakPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                -streakLen, 0f, streakLen, 0f,
                intArrayOf(0x00000000, (0x88 shl 24) or rgb, Color.WHITE, (0x88 shl 24) or rgb, 0x00000000),
                floatArrayOf(0f, 0.35f, 0.5f, 0.65f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawOval(RectF(-streakLen, -streakThick, streakLen, streakThick), streakPaint)

        // Diagonal secondary starburst spokes
        val spokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = (0x88 shl 24) or rgb
            strokeWidth = max(2f, radius * 0.025f)
            strokeCap = Paint.Cap.ROUND
            maskFilter = BlurMaskFilter(max(2f, radius * 0.04f), BlurMaskFilter.Blur.NORMAL)
        }
        for (i in 0 until 6) {
            val a = i * 30.0
            val len = radius * if (i % 2 == 0) 0.95f else 0.58f
            val rx = (cos(Math.toRadians(a)) * len).toFloat()
            val ry = (sin(Math.toRadians(a)) * len).toFloat()
            canvas.drawLine(-rx, -ry, rx, ry, spokePaint)
        }
        canvas.restore()

        // 3. Chromatic ghost discs opposite optical axis
        val imgCx = w * 0.5f
        val imgCy = h * 0.5f
        val axisX = imgCx - cx
        val axisY = imgCy - cy
        val ghostStops = floatArrayOf(0.55f, 1.05f, 1.55f, 2.05f)
        val ghostSizes = floatArrayOf(0.11f, 0.18f, 0.08f, 0.24f)
        val ghostColors = intArrayOf(0x6600E5FF, 0x55FF525A, 0x66FFD54F, 0x448B5CF6)
        for (i in ghostStops.indices) {
            val gx = cx + axisX * ghostStops[i]
            val gy = cy + axisY * ghostStops[i]
            val gr = (radius * ghostSizes[i]).coerceAtLeast(1f)
            val gPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = RadialGradient(
                    gx, gy, gr,
                    intArrayOf(ghostColors[i] and 0x44FFFFFF or (ghostColors[i] and 0xFF000000.toInt()), ghostColors[i], 0x00000000),
                    floatArrayOf(0f, 0.72f, 1f),
                    Shader.TileMode.CLAMP
                )
            }
            canvas.drawCircle(gx, gy, gr, gPaint)
        }
    }

    private fun drawLightRays(canvas: Canvas, w: Int, h: Int, params: EffectParams) {
        val cx = params.centerX.coerceIn(0f, 1f) * w
        val cy = params.centerY.coerceIn(0f, 1f) * h
        val maxDiag = hypotSize(w, h)
        val beamLength = maxDiag * (0.55f + (params.size / 100f) * 0.65f)
        val rgb = params.colorInt and 0x00FFFFFF

        val rayCount = 9
        val spreadDeg = 72f
        val baseAngle = params.angle

        for (i in 0 until rayCount) {
            val t = (i.toFloat() / (rayCount - 1)) - 0.5f
            val rayAngle = baseAngle + t * spreadDeg
            val halfCone = (3.5f + ((i % 3) * 1.8f))
            val rad1 = Math.toRadians((rayAngle - halfCone).toDouble())
            val rad2 = Math.toRadians((rayAngle + halfCone).toDouble())

            val p = Path().apply {
                moveTo(cx, cy)
                lineTo(cx + (cos(rad1) * beamLength).toFloat(), cy + (sin(rad1) * beamLength).toFloat())
                lineTo(cx + (cos(rad2) * beamLength).toFloat(), cy + (sin(rad2) * beamLength).toFloat())
                close()
            }
            val midRad = Math.toRadians(rayAngle.toDouble())
            val endX = cx + (cos(midRad) * beamLength).toFloat()
            val endY = cy + (sin(midRad) * beamLength).toFloat()
            val alphaTop = if (i % 2 == 0) 0x88 else 0x55
            val rayPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = LinearGradient(
                    cx, cy, endX, endY,
                    intArrayOf((alphaTop shl 24) or rgb, (0x33 shl 24) or rgb, 0x00000000),
                    floatArrayOf(0f, 0.55f, 1f),
                    Shader.TileMode.CLAMP
                )
                maskFilter = BlurMaskFilter(max(4f, min(w, h) * 0.025f), BlurMaskFilter.Blur.NORMAL)
            }
            canvas.drawPath(p, rayPaint)
        }
    }

    private fun drawNeonEdgeGlow(canvas: Canvas, source: Bitmap, params: EffectParams) {
        val w = source.width
        val h = source.height
        val scale = min(1f, 480f / max(w, h).toFloat())
        val ww = (w * scale).roundToInt().coerceAtLeast(16)
        val wh = (h * scale).roundToInt().coerceAtLeast(16)
        val small = if (ww != w || wh != h) Bitmap.createScaledBitmap(source, ww, wh, true) else source

        val srcPix = IntArray(ww * wh)
        val edgePix = IntArray(ww * wh)
        small.getPixels(srcPix, 0, ww, 0, 0, ww, wh)

        val rgb = params.colorInt and 0x00FFFFFF
        val radiusGain = 0.7f + (params.radius / 100f) * 1.4f

        for (y in 1 until wh - 1) {
            val row = y * ww
            for (x in 1 until ww - 1) {
                val pL = srcPix[row + x - 1]
                val pR = srcPix[row + x + 1]
                val pU = srcPix[row - ww + x]
                val pD = srcPix[row + ww + x]
                val grad =
                    abs(lum(pR) - lum(pL)) +
                        abs(lum(pD) - lum(pU)) +
                        abs(((pR ushr 24) and 0xFF) - ((pL ushr 24) and 0xFF))
                val edgeAlpha = ((grad - 18f) * 2.2f * radiusGain).roundToInt().coerceIn(0, 255)
                if (edgeAlpha > 6) {
                    edgePix[row + x] = (edgeAlpha shl 24) or rgb
                }
            }
        }

        val edgeSmall = Bitmap.createBitmap(ww, wh, Bitmap.Config.ARGB_8888)
        edgeSmall.setPixels(edgePix, 0, ww, 0, 0, ww, wh)
        if (small !== source && !small.isRecycled) small.recycle()

        val fullEdge = if (ww != w || wh != h) {
            Bitmap.createScaledBitmap(edgeSmall, w, h, true).also { edgeSmall.recycle() }
        } else {
            edgeSmall
        }

        val glowNorm = (0.15f + (params.blur / 100f) * 0.45f).coerceIn(0.05f, 0.65f)
        val outerGlow = BlurEngine.gaussianApproxBitmap(fullEdge, glowNorm)

        canvas.drawBitmap(outerGlow, 0f, 0f, Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG))
        // Crisp inner bright neon core tinted toward white
        val corePaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
            alpha = 180
        }
        canvas.drawBitmap(fullEdge, 0f, 0f, corePaint)

        if (!outerGlow.isRecycled) outerGlow.recycle()
        if (!fullEdge.isRecycled) fullEdge.recycle()
    }

    private fun drawLightLeaks(canvas: Canvas, w: Int, h: Int, params: EffectParams) {
        val cx = params.centerX.coerceIn(0f, 1f) * w
        val cy = params.centerY.coerceIn(0f, 1f) * h
        val diag = hypotSize(w, h).coerceAtLeast(16f)
        val leakR = (diag * (0.35f + (params.size / 100f) * 0.50f)).coerceAtLeast(2f)
        val baseRgb = params.colorInt and 0x00FFFFFF
        val secondaryRgb = 0xFF5E4D

        val p1 = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                cx, cy, leakR,
                intArrayOf((0xCC shl 24) or baseRgb, (0x77 shl 24) or secondaryRgb, 0x00000000),
                floatArrayOf(0f, 0.55f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawCircle(cx, cy, leakR, p1)

        // Asymmetric corner warm burn
        val rad = Math.toRadians(params.angle.toDouble())
        val cx2 = (w * 0.5f + cos(rad) * w * 0.45f).toFloat()
        val cy2 = (h * 0.5f + sin(rad) * h * 0.45f).toFloat()
        val leakR2 = (leakR * 0.72f).coerceAtLeast(1f)
        val p2 = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                cx2, cy2, leakR2,
                intArrayOf((0x99 shl 24) or secondaryRgb, (0x33 shl 24) or baseRgb, 0x00000000),
                floatArrayOf(0f, 0.5f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawCircle(cx2, cy2, leakR2, p2)
    }

    private fun drawLightningOverlay(canvas: Canvas, w: Int, h: Int, params: EffectParams) {
        val startX = params.centerX.coerceIn(0f, 1f) * w
        val startY = params.centerY.coerceIn(0f, 1f) * h
        val shortSide = min(w, h).toFloat().coerceAtLeast(16f)
        val reach = shortSide * (0.45f + (params.size / 100f) * 0.65f)
        val rad = Math.toRadians((90f + params.angle * 0.5f).toDouble())
        val endX = startX + (cos(rad) * reach).toFloat()
        val endY = startY + (sin(rad) * reach).toFloat()

        val rng = Random(((params.centerX * 1000).roundToInt() * 31 + (params.centerY * 1000).roundToInt() * 17 + (params.angle * 10).roundToInt()).toLong())
        val mainBolt = buildJaggedPath(startX, startY, endX, endY, shortSide * 0.08f, rng, segments = 14)

        val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = params.colorInt
            strokeWidth = max(4f, shortSide * 0.022f)
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
            maskFilter = BlurMaskFilter(max(6f, shortSide * 0.032f), BlurMaskFilter.Blur.NORMAL)
        }
        val corePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = Color.WHITE
            strokeWidth = max(1.6f, shortSide * 0.006f)
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }

        canvas.drawPath(mainBolt, glowPaint)
        canvas.drawPath(mainBolt, corePaint)

        // Two forked branches
        repeat(2) { idx ->
            val t = if (idx == 0) 0.35f else 0.62f
            val bx = startX + (endX - startX) * t
            val by = startY + (endY - startY) * t
            val bAngle = rad + if (idx == 0) 0.55 else -0.60
            val bLen = reach * 0.45f
            val branch = buildJaggedPath(
                bx, by,
                bx + (cos(bAngle) * bLen).toFloat(),
                by + (sin(bAngle) * bLen).toFloat(),
                shortSide * 0.045f,
                rng,
                segments = 8
            )
            glowPaint.strokeWidth = max(2.5f, shortSide * 0.012f)
            corePaint.strokeWidth = max(1f, shortSide * 0.0035f)
            canvas.drawPath(branch, glowPaint)
            canvas.drawPath(branch, corePaint)
        }
    }

    private fun drawGlowLines(canvas: Canvas, w: Int, h: Int, params: EffectParams) {
        val cx = params.centerX.coerceIn(0f, 1f) * w
        val cy = params.centerY.coerceIn(0f, 1f) * h
        val shortSide = min(w, h).toFloat().coerceAtLeast(16f)
        val span = hypotSize(w, h) * (0.4f + (params.size / 100f) * 0.55f)

        canvas.save()
        canvas.translate(cx, cy)
        canvas.rotate(params.angle)

        val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = params.colorInt
            strokeWidth = max(5f, shortSide * 0.025f)
            strokeCap = Paint.Cap.ROUND
            maskFilter = BlurMaskFilter(max(6f, shortSide * 0.03f), BlurMaskFilter.Blur.NORMAL)
        }
        val corePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = Color.WHITE
            strokeWidth = max(1.8f, shortSide * 0.006f)
            strokeCap = Paint.Cap.ROUND
        }

        val paths = listOf(-0.14f, 0f, 0.14f)
        paths.forEachIndexed { idx, offsetFrac ->
            val oy = shortSide * offsetFrac
            val wave = Path().apply {
                moveTo(-span * 0.5f, oy + shortSide * 0.08f)
                cubicTo(
                    -span * 0.15f, oy - shortSide * (0.20f + idx * 0.04f),
                    span * 0.15f, oy + shortSide * (0.22f - idx * 0.04f),
                    span * 0.5f, oy - shortSide * 0.06f
                )
            }
            glowPaint.alpha = if (idx == 1) 240 else 175
            corePaint.alpha = if (idx == 1) 245 else 160
            canvas.drawPath(wave, glowPaint)
            canvas.drawPath(wave, corePaint)
        }
        canvas.restore()
    }

    private fun drawSoftLightBloom(canvas: Canvas, source: Bitmap, params: EffectParams) {
        val blurred = BlurEngine.gaussianApproxBitmap(source, 0.45f)
        val tintPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
            colorFilter = PorterDuffColorFilter(
                Color.argb(65, Color.red(params.colorInt), Color.green(params.colorInt), Color.blue(params.colorInt)),
                PorterDuff.Mode.SRC_ATOP
            )
            alpha = 200
        }
        canvas.drawBitmap(blurred, 0f, 0f, Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG))
        canvas.drawBitmap(blurred, 0f, 0f, tintPaint)
        if (blurred !== source && !blurred.isRecycled) blurred.recycle()

        // Warm radial lift at (centerX, centerY)
        val cx = params.centerX.coerceIn(0f, 1f) * source.width
        val cy = params.centerY.coerceIn(0f, 1f) * source.height
        val r = (min(source.width, source.height) * (0.25f + (params.size / 100f) * 0.55f)).coerceAtLeast(1f)
        val rgb = params.colorInt and 0x00FFFFFF
        canvas.drawCircle(
            cx, cy, r,
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = RadialGradient(
                    cx, cy, r,
                    intArrayOf((0x88 shl 24) or rgb, 0x00000000),
                    floatArrayOf(0f, 1f),
                    Shader.TileMode.CLAMP
                )
            }
        )
    }

    private fun drawSpotlight(canvas: Canvas, w: Int, h: Int, params: EffectParams) {
        val cx = params.centerX.coerceIn(0f, 1f) * w
        val cy = params.centerY.coerceIn(0f, 1f) * h
        val shortSide = min(w, h).toFloat().coerceAtLeast(16f)
        val radius = ((0.22f + (params.size / 100f) * 0.62f) * shortSide).coerceAtLeast(1f)
        val rgb = params.colorInt and 0x00FFFFFF
        val beamPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                cx, cy, radius,
                intArrayOf((0xBB shl 24) or rgb, (0x55 shl 24) or rgb, 0x00000000),
                floatArrayOf(0f, 0.58f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawCircle(cx, cy, radius, beamPaint)
    }

    private fun drawAmbientLighting(canvas: Canvas, w: Int, h: Int, params: EffectParams) {
        val rgb = params.colorInt and 0x00FFFFFF
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                0f, 0f, w.toFloat().coerceAtLeast(1f), h.toFloat().coerceAtLeast(1f),
                intArrayOf((0xAA shl 24) or rgb, (0x55 shl 24) or rgb, (0x88 shl 24) or rgb),
                floatArrayOf(0f, 0.5f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), p)
    }

    private fun drawRgbLighting(canvas: Canvas, w: Int, h: Int, params: EffectParams) {
        val rad = Math.toRadians(params.angle.toDouble())
        val cx = w * 0.5f
        val cy = h * 0.5f
        val halfSpan = (max(w, h) * (0.4f + (params.size / 100f) * 0.35f)).coerceAtLeast(2f)
        val dx = (cos(rad) * halfSpan).toFloat()
        val dy = (sin(rad) * halfSpan).toFloat()

        val sweepPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                cx - dx, cy - dy, cx + dx, cy + dy,
                intArrayOf(
                    0xB800E5FF.toInt(),
                    Color.argb(110, Color.red(params.colorInt), Color.green(params.colorInt), Color.blue(params.colorInt)),
                    0xB8EC3874.toInt()
                ),
                floatArrayOf(0f, 0.5f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), sweepPaint)

        // Subtle circular rainbow prism ring
        val prism = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            alpha = 85
            shader = SweepGradient(
                cx, cy,
                intArrayOf(0xFF00E5FF.toInt(), 0xFF8B5CF6.toInt(), 0xFFFF525A.toInt(), 0xFFFFD54F.toInt(), 0xFF00E5FF.toInt()),
                null
            )
        }
        canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), prism)
    }

    private fun buildJaggedPath(
        x1: Float, y1: Float,
        x2: Float, y2: Float,
        jitter: Float,
        rng: Random,
        segments: Int
    ): Path {
        val path = Path().apply { moveTo(x1, y1) }
        val dx = x2 - x1
        val dy = y2 - y1
        val len = sqrt(dx * dx + dy * dy).coerceAtLeast(1f)
        val nx = -dy / len
        val ny = dx / len
        for (i in 1 until segments) {
            val t = i.toFloat() / segments.toFloat()
            val disp = (rng.nextFloat() * 2f - 1f) * jitter * sin(t * PI).toFloat()
            path.lineTo(x1 + dx * t + nx * disp, y1 + dy * t + ny * disp)
        }
        path.lineTo(x2, y2)
        return path
    }

    private fun lum(p: Int): Float {
        val r = (p ushr 16) and 0xFF
        val g = (p ushr 8) and 0xFF
        val b = p and 0xFF
        return 0.299f * r + 0.587f * g + 0.114f * b
    }

    private fun hypotSize(w: Int, h: Int): Float =
        sqrt((w.toFloat() * w + h.toFloat() * h))
}
