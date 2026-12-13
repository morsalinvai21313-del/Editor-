package com.pixora.studio.editors.shapes

import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import com.pixora.studio.models.ShapeEmbossMode
import com.pixora.studio.models.ShapeOverlayLayer
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import com.pixora.studio.editors.background.GradientShaderBuilder
import com.pixora.studio.managers.ColorStudioManager

object ShapeEffectRenderer {

    private fun isOpenVector(layer: ShapeOverlayLayer): Boolean =
        layer.type.isLine ||
            (layer.useCustomVectorPath && layer.vectorPath != null && layer.vectorPath.subpaths.all { !it.closed })

    fun drawOuterGlow(
        canvas: Canvas,
        path: Path,
        unitScale: Float,
        layer: ShapeOverlayLayer
    ) {
        val g = layer.glow
        if (!g.outerEnabled || g.outerOpacity <= 0.01f) return
        val isOpen = isOpenVector(layer)
        val strokePx = if (isOpen) max(layer.strokeWidth * unitScale, 4f) else layer.strokeWidth * unitScale
        val effFillOpacity = (layer.opacity * layer.fillOpacity).coerceIn(0f, 1f)
        val effStrokeOpacity = (layer.opacity * layer.strokeOpacity).coerceIn(0f, 1f)
        val hasVisibleFill = !isOpen && effFillOpacity > 0.005f
        val hasVisibleStroke = (isOpen || strokePx > 0.3f) && effStrokeOpacity > 0.005f
        if (!hasVisibleFill && !hasVisibleStroke) return

        val strokeOnly = !hasVisibleFill && hasVisibleStroke
        val effectiveOpacity = if (hasVisibleFill) effFillOpacity else effStrokeOpacity
        val radiusPx = (g.outerRadius * unitScale).coerceAtLeast(1.2f)
        val alpha = (g.outerOpacity * g.outerIntensity * effectiveOpacity).coerceIn(0.05f, 1f)
        val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = ColorStudioManager.withAlpha(g.outerColor, alpha)
            style = if (strokeOnly) Paint.Style.STROKE else Paint.Style.FILL_AND_STROKE
            strokeWidth = if (strokeOnly) max(strokePx, 2f) + radiusPx * 0.45f else radiusPx * 0.35f
            strokeJoin = Paint.Join.ROUND
            strokeCap = Paint.Cap.ROUND
            maskFilter = BlurMaskFilter(radiusPx, BlurMaskFilter.Blur.OUTER)
        }
        if (strokeOnly) {
            GradientShaderBuilder.applyStrokeStyle(glowPaint, layer.strokeStyle, glowPaint.strokeWidth)
        }
        canvas.drawPath(path, glowPaint)

        // Soft inner halo around edge
        val haloPaint = Paint(glowPaint).apply {
            color = ColorStudioManager.withAlpha(g.outerColor, (alpha * 0.55f).coerceIn(0f, 1f))
            maskFilter = BlurMaskFilter((radiusPx * 0.5f).coerceAtLeast(1f), BlurMaskFilter.Blur.NORMAL)
        }
        canvas.drawPath(path, haloPaint)
    }

    fun drawOuterBevelAndShadow(
        canvas: Canvas,
        path: Path,
        unitScale: Float,
        layer: ShapeOverlayLayer
    ) {
        val isOpen = isOpenVector(layer)
        val strokePx = if (isOpen) max(layer.strokeWidth * unitScale, 4f) else layer.strokeWidth * unitScale
        val effFillOpacity = (layer.opacity * layer.fillOpacity).coerceIn(0f, 1f)
        val effStrokeOpacity = (layer.opacity * layer.strokeOpacity).coerceIn(0f, 1f)
        val hasVisibleFill = !isOpen && effFillOpacity > 0.005f
        val hasVisibleStroke = (isOpen || strokePx > 0.3f) && effStrokeOpacity > 0.005f
        if (!hasVisibleFill && !hasVisibleStroke) return
        val effectiveOpacity = if (hasVisibleFill) effFillOpacity else effStrokeOpacity

        // Outer Bevel (renders sculpted 3D bevel collar outside shape contour before main fill)
        val bevel = layer.bevel
        if (bevel.enabled && !bevel.isInnerBevel && !isOpen) {
            val rad = layer.emboss.lightDirectionDegrees * (PI / 180.0)
            val lx = cos(rad).toFloat()
            val ly = sin(rad).toFloat()
            val sizePx = (bevel.bevelSize * unitScale).coerceAtLeast(1.5f)
            val depthPx = (bevel.bevelDepth * unitScale * 0.5f).coerceAtLeast(1f)

            val hiPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = sizePx
                strokeJoin = Paint.Join.ROUND
                color = ColorStudioManager.withAlpha(
                    layer.emboss.highlightColor,
                    (bevel.highlightIntensity * effectiveOpacity).coerceIn(0.05f, 1f)
                )
                maskFilter = BlurMaskFilter((depthPx * 0.6f).coerceAtLeast(0.8f), BlurMaskFilter.Blur.NORMAL)
            }
            canvas.save()
            canvas.translate(-lx * depthPx, -ly * depthPx)
            canvas.drawPath(path, hiPaint)
            canvas.restore()

            val shPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = sizePx
                strokeJoin = Paint.Join.ROUND
                color = ColorStudioManager.withAlpha(
                    layer.emboss.shadowColor,
                    (bevel.shadowIntensity * effectiveOpacity).coerceIn(0.05f, 1f)
                )
                maskFilter = BlurMaskFilter((depthPx * 0.6f).coerceAtLeast(0.8f), BlurMaskFilter.Blur.NORMAL)
            }
            canvas.save()
            canvas.translate(lx * depthPx, ly * depthPx)
            canvas.drawPath(path, shPaint)
            canvas.restore()
        }

        // Emboss OUTER_SHADOW mode
        if (layer.emboss.mode == ShapeEmbossMode.OUTER_SHADOW) {
            val strokeOnly = !hasVisibleFill && hasVisibleStroke
            val rad = layer.emboss.lightDirectionDegrees * (PI / 180.0)
            val stepPx = (layer.emboss.depth * unitScale * 0.7f).coerceAtLeast(1f)
            val dx = -cos(rad).toFloat() * stepPx
            val dy = -sin(rad).toFloat() * stepPx
            val outPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = if (strokeOnly) Paint.Style.STROKE else Paint.Style.FILL
                strokeWidth = max(strokePx, 2f)
                color = ColorStudioManager.withAlpha(
                    layer.emboss.shadowColor,
                    (layer.emboss.lightIntensity * effectiveOpacity).coerceIn(0.1f, 1f)
                )
                maskFilter = BlurMaskFilter((stepPx * 1.1f).coerceAtLeast(1f), BlurMaskFilter.Blur.OUTER)
            }
            if (strokeOnly) {
                GradientShaderBuilder.applyStrokeStyle(outPaint, layer.strokeStyle, outPaint.strokeWidth)
            }
            canvas.save()
            canvas.translate(dx, dy)
            canvas.drawPath(path, outPaint)
            canvas.restore()
        }
    }

    fun draw3DExtrusion(
        canvas: Canvas,
        path: Path,
        unitScale: Float,
        layer: ShapeOverlayLayer
    ) {
        val ext = layer.extrusion3d
        if (!ext.enabled || ext.depth <= 0.5f) return

        val isOpen = isOpenVector(layer)
        val strokePx = if (isOpen) max(layer.strokeWidth * unitScale, 4f) else layer.strokeWidth * unitScale
        val effFillOpacity = (layer.opacity * layer.fillOpacity).coerceIn(0f, 1f)
        val effStrokeOpacity = (layer.opacity * layer.strokeOpacity).coerceIn(0f, 1f)
        val hasVisibleFill = !isOpen && effFillOpacity > 0.005f
        val hasVisibleStroke = (isOpen || strokePx > 0.3f) && effStrokeOpacity > 0.005f
        if (!hasVisibleFill && !hasVisibleStroke) return

        val strokeOnly = !hasVisibleFill && hasVisibleStroke
        val effectiveOpacity = if (hasVisibleFill) effFillOpacity else effStrokeOpacity

        val rad = ext.angleDegrees * (PI / 180.0)
        val dirX = cos(rad).toFloat()
        val dirY = sin(rad).toFloat()
        val depthPx = (ext.depth * unitScale).coerceIn(1f, 80f)
        val steps = depthPx.roundToInt().coerceIn(3, 28)
        val lineStroke = max(strokePx, 4f)

        // 3D floor shadow
        if (ext.shadowEnabled && ext.shadowDepth > 0.5f) {
            val sdPx = ext.shadowDepth * unitScale
            val sPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = if (strokeOnly) Paint.Style.STROKE else Paint.Style.FILL
                strokeWidth = lineStroke
                color = ColorStudioManager.withAlpha(0xAA000000.toInt(), effectiveOpacity * 0.72f)
                maskFilter = BlurMaskFilter((sdPx * 0.65f).coerceAtLeast(1f), BlurMaskFilter.Blur.NORMAL)
            }
            if (strokeOnly) GradientShaderBuilder.applyStrokeStyle(sPaint, layer.strokeStyle, lineStroke)
            canvas.save()
            canvas.translate(dirX * (depthPx + sdPx * 0.65f), dirY * (depthPx + sdPx * 0.65f))
            canvas.drawPath(path, sPaint)
            canvas.restore()
        }

        // Stepped directional extrusion with directional depth shading
        val extPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = if (strokeOnly) Paint.Style.STROKE else Paint.Style.FILL
            strokeWidth = lineStroke
        }
        if (strokeOnly) GradientShaderBuilder.applyStrokeStyle(extPaint, layer.strokeStyle, lineStroke)

        for (i in steps downTo 1) {
            val t = i.toFloat() / steps.toFloat()
            val shade = darkenColor(ext.colorInt, 0.68f + 0.32f * (1f - t))
            extPaint.color = ColorStudioManager.withAlpha(shade, effectiveOpacity)
            canvas.save()
            canvas.translate(dirX * depthPx * t, dirY * depthPx * t)
            canvas.drawPath(path, extPaint)
            canvas.restore()
        }

        // Specular 3D rim highlight
        if (ext.highlightIntensity > 0.02f) {
            val hiPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = if (strokeOnly) Paint.Style.STROKE else Paint.Style.FILL
                strokeWidth = lineStroke
                color = ColorStudioManager.withAlpha(
                    ext.highlightColor,
                    (ext.highlightIntensity * effectiveOpacity).coerceIn(0f, 1f)
                )
            }
            if (strokeOnly) GradientShaderBuilder.applyStrokeStyle(hiPaint, layer.strokeStyle, lineStroke)
            canvas.save()
            canvas.translate(-dirX * unitScale * 1.5f, -dirY * unitScale * 1.5f)
            canvas.drawPath(path, hiPaint)
            canvas.restore()
        }
    }

    fun drawInteriorSurfaceAndReliefEffects(
        canvas: Canvas,
        path: Path,
        bounds: RectF,
        unitScale: Float,
        layer: ShapeOverlayLayer
    ) {
        val effFillOpacity = (layer.opacity * layer.fillOpacity).coerceIn(0f, 1f)
        if (isOpenVector(layer) || effFillOpacity <= 0.005f) return
        val s = layer.surface
        val hasEmbossInterior = layer.emboss.mode != ShapeEmbossMode.NONE &&
            layer.emboss.mode != ShapeEmbossMode.OUTER_SHADOW
        val hasInnerShadow = layer.innerShadow.enabled
        val hasInnerBevel = layer.bevel.enabled && layer.bevel.isInnerBevel
        val hasInnerGlow = layer.glow.innerEnabled && layer.glow.innerOpacity > 0.01f
        val hasSurfaceFinish = s.metallicIntensity > 0.02f ||
            s.glassIntensity > 0.02f ||
            s.softLightingIntensity > 0.02f ||
            s.gradientDepthIntensity > 0.02f ||
            s.highlightIntensity > 0.02f

        if (!hasEmbossInterior && !hasInnerShadow && !hasInnerBevel && !hasInnerGlow && !hasSurfaceFinish) return

        // Clip interior overlays cleanly to the shape silhouette using a saveLayer + mask
        canvas.save()
        canvas.clipPath(path)

        val dirRad = s.directionalLightDegrees * (PI / 180.0)
        val dx = cos(dirRad).toFloat()
        val dy = sin(dirRad).toFloat()

        // A. Gradient Depth (3D spherical/directional shading across shape face)
        if (s.gradientDepthIntensity > 0.02f) {
            val gi = (s.gradientDepthIntensity * effFillOpacity).coerceIn(0f, 1f)
            val startColor = ColorStudioManager.withAlpha(s.highlightColor, gi * 0.42f)
            val endColor = ColorStudioManager.withAlpha(Color.BLACK, gi * 0.48f)
            val gradPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = LinearGradient(
                    bounds.centerX() - dx * bounds.width() * 0.55f,
                    bounds.centerY() - dy * bounds.height() * 0.55f,
                    bounds.centerX() + dx * bounds.width() * 0.55f,
                    bounds.centerY() + dy * bounds.height() * 0.55f,
                    startColor,
                    endColor,
                    Shader.TileMode.CLAMP
                )
            }
            canvas.drawPath(path, gradPaint)
        }

        // B. Soft Lighting (radial ambient light cone offset toward light direction)
        if (s.softLightingIntensity > 0.02f) {
            val si = (s.softLightingIntensity * effFillOpacity).coerceIn(0f, 1f)
            val lightX = bounds.centerX() - dx * bounds.width() * 0.25f
            val lightY = bounds.centerY() - dy * bounds.height() * 0.25f
            val r = max(bounds.width(), bounds.height()) * 0.72f
            val softPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = RadialGradient(
                    lightX,
                    lightY,
                    r.coerceAtLeast(8f),
                    intArrayOf(
                        ColorStudioManager.withAlpha(s.highlightColor, si * 0.55f),
                        ColorStudioManager.withAlpha(s.highlightColor, si * 0.15f),
                        Color.TRANSPARENT
                    ),
                    floatArrayOf(0f, 0.55f, 1f),
                    Shader.TileMode.CLAMP
                )
            }
            canvas.drawPath(path, softPaint)
        }

        // C. Metallic Effect (anisotropic multi-band specular reflection + contrast)
        if (s.metallicIntensity > 0.02f) {
            val mi = (s.metallicIntensity * effFillOpacity).coerceIn(0f, 1f)
            val metalMatrix = Matrix().apply {
                setRotate(s.directionalLightDegrees + 25f, bounds.centerX(), bounds.centerY())
            }
            val metalShader = LinearGradient(
                bounds.left,
                bounds.top,
                bounds.right,
                bounds.bottom,
                intArrayOf(
                    ColorStudioManager.withAlpha(Color.BLACK, mi * 0.30f),
                    ColorStudioManager.withAlpha(Color.WHITE, mi * 0.65f),
                    ColorStudioManager.withAlpha(Color.DKGRAY, mi * 0.25f),
                    ColorStudioManager.withAlpha(Color.WHITE, mi * 0.80f),
                    ColorStudioManager.withAlpha(Color.BLACK, mi * 0.35f)
                ),
                floatArrayOf(0f, 0.26f, 0.50f, 0.72f, 1f),
                Shader.TileMode.CLAMP
            ).apply { setLocalMatrix(metalMatrix) }
            val metalPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = metalShader }
            canvas.drawPath(path, metalPaint)
        }

        // D. Glass Effect (frosted surface sheen + top crescent specular reflection + crisp edge)
        if (s.glassIntensity > 0.02f) {
            val gl = (s.glassIntensity * effFillOpacity).coerceIn(0f, 1f)
            val glassShade = LinearGradient(
                bounds.left,
                bounds.top,
                bounds.left,
                bounds.bottom,
                intArrayOf(
                    ColorStudioManager.withAlpha(Color.WHITE, gl * 0.52f),
                    ColorStudioManager.withAlpha(Color.WHITE, gl * 0.08f),
                    ColorStudioManager.withAlpha(0xFF90CAF9.toInt(), gl * 0.24f)
                ),
                floatArrayOf(0f, 0.52f, 1f),
                Shader.TileMode.CLAMP
            )
            canvas.drawPath(path, Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = glassShade })

            // Specular upper glass reflection oval
            val reflRect = RectF(
                bounds.left + bounds.width() * 0.12f,
                bounds.top + bounds.height() * 0.06f,
                bounds.right - bounds.width() * 0.12f,
                bounds.top + bounds.height() * 0.42f
            )
            val reflPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = LinearGradient(
                    reflRect.left,
                    reflRect.top,
                    reflRect.left,
                    reflRect.bottom,
                    ColorStudioManager.withAlpha(Color.WHITE, gl * 0.68f),
                    Color.TRANSPARENT,
                    Shader.TileMode.CLAMP
                )
            }
            canvas.drawOval(reflRect, reflPaint)

            // Crisp frosted inner rim
            val glassRim = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = (3f * unitScale).coerceAtLeast(1.5f)
                color = ColorStudioManager.withAlpha(Color.WHITE, gl * 0.75f)
            }
            canvas.drawPath(path, glassRim)
        }

        // E. Directional Highlight Rim
        if (s.highlightIntensity > 0.02f) {
            val hiAlpha = (s.highlightIntensity * effFillOpacity).coerceIn(0f, 1f)
            val rimStroke = (4.5f * unitScale).coerceAtLeast(2f)
            val hiRim = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = rimStroke
                color = ColorStudioManager.withAlpha(s.highlightColor, hiAlpha)
                maskFilter = BlurMaskFilter((2f * unitScale).coerceAtLeast(0.8f), BlurMaskFilter.Blur.NORMAL)
            }
            canvas.save()
            canvas.translate(dx * rimStroke * 0.45f, dy * rimStroke * 0.45f)
            canvas.drawPath(path, hiRim)
            canvas.restore()
        }

        // F. Inner Glow
        if (hasInnerGlow) {
            val ig = layer.glow
            drawSilhouetteInnerGlow(canvas, path, bounds, unitScale, effFillOpacity, ig.innerColor, ig.innerRadius, ig.innerIntensity * ig.innerOpacity)
        }

        // G. Emboss / Engrave / Inner Shadow / Bevel relief pass via alpha silhouette
        if (hasEmbossInterior || hasInnerBevel || hasInnerShadow) {
            drawSilhouetteRelief(canvas, path, bounds, unitScale, layer, effFillOpacity, hasInnerBevel, hasInnerShadow)
        }

        canvas.restore()
    }

    private fun drawSilhouetteInnerGlow(
        canvas: Canvas,
        path: Path,
        bounds: RectF,
        unitScale: Float,
        layerOpacity: Float,
        glowColor: Int,
        radius: Float,
        strength: Float
    ) {
        val w = bounds.width().roundToInt().coerceIn(24, 1400)
        val h = bounds.height().roundToInt().coerceIn(24, 1400)
        val blurPx = (radius * unitScale).coerceAtLeast(1.5f)
        val alpha = (strength * layerOpacity).coerceIn(0.05f, 1f)

        val strokeGlow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = blurPx * 1.4f
            strokeJoin = Paint.Join.ROUND
            color = ColorStudioManager.withAlpha(glowColor, alpha)
            maskFilter = BlurMaskFilter(blurPx, BlurMaskFilter.Blur.NORMAL)
        }
        // Because canvas is already clipped to `path`, drawing blurred stroke along `path` yields true inner glow!
        if (w > 0 && h > 0) {
            canvas.drawPath(path, strokeGlow)
        }
    }

    private fun drawSilhouetteRelief(
        canvas: Canvas,
        path: Path,
        bounds: RectF,
        unitScale: Float,
        layer: ShapeOverlayLayer,
        effFillOpacity: Float,
        includeInnerBevel: Boolean,
        includeInnerShadow: Boolean = false
    ) {
        val w = (bounds.width() + 24f).roundToInt().coerceIn(32, 1400)
        val h = (bounds.height() + 24f).roundToInt().coerceIn(32, 1400)
        val scratch = runCatching { Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888) }.getOrNull() ?: return
        val reliefBmp = runCatching { Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888) }.getOrNull()
        if (reliefBmp == null) {
            scratch.recycle()
            return
        }

        val sCanvas = Canvas(scratch)
        sCanvas.translate(w / 2f - bounds.centerX(), h / 2f - bounds.centerY())
        sCanvas.drawPath(path, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; style = Paint.Style.FILL })

        val rCanvas = Canvas(reliefBmp)
        val em = layer.emboss
        val bevel = layer.bevel

        // Emboss / Engrave / Inner Shadow / Bevel mode
        if (em.mode != ShapeEmbossMode.NONE && em.mode != ShapeEmbossMode.OUTER_SHADOW) {
            val rad = em.lightDirectionDegrees * (PI / 180.0)
            val sign = if (em.mode == ShapeEmbossMode.ENGRAVE || em.mode == ShapeEmbossMode.INNER_SHADOW) -1f else 1f
            val stepPx = (em.depth * unitScale * 0.7f).coerceAtLeast(1.2f)
            val lx = cos(rad).toFloat() * stepPx * sign
            val ly = sin(rad).toFloat() * stepPx * sign

            val reliefAlpha = (em.lightIntensity * em.reliefStrength * effFillOpacity).coerceIn(0.08f, 1f)
            val shadowAlpha = (reliefAlpha * (0.65f + em.surfaceContrast * 0.35f)).coerceIn(0.08f, 1f)
            val blurPx = (stepPx * (1.2f - em.surfaceContrast * 0.55f)).coerceAtLeast(0.8f)

            if (em.mode != ShapeEmbossMode.INNER_SHADOW) {
                paintDirectionalReliefEdge(rCanvas, scratch, w, h, -lx, -ly, em.highlightColor, reliefAlpha, blurPx)
            }
            paintDirectionalReliefEdge(rCanvas, scratch, w, h, lx, ly, em.shadowColor, shadowAlpha, blurPx)
        }

        // Dedicated Inner Shadow
        if (includeInnerShadow) {
            val ish = layer.innerShadow
            val rad = ish.angleDegrees * (PI / 180.0)
            val dx = (cos(rad).toFloat() * ish.distance + ish.offsetX) * unitScale
            val dy = (sin(rad).toFloat() * ish.distance + ish.offsetY) * unitScale
            val blurPx = (ish.blurRadius * unitScale).coerceAtLeast(0.8f)
            paintDirectionalReliefEdge(
                rCanvas, scratch, w, h,
                dx, dy,
                ish.colorInt,
                (ish.opacity * effFillOpacity).coerceIn(0.05f, 1f),
                blurPx
            )
        }

        // Dedicated Inner Bevel pass (can stack with Emboss or stand alone)
        if (includeInnerBevel) {
            val rad = em.lightDirectionDegrees * (PI / 180.0)
            val sizePx = (bevel.bevelSize * unitScale * 0.65f).coerceAtLeast(1.2f)
            val lx = cos(rad).toFloat() * sizePx
            val ly = sin(rad).toFloat() * sizePx
            val blurPx = (bevel.bevelDepth * unitScale * 0.5f).coerceAtLeast(0.8f)

            paintDirectionalReliefEdge(
                rCanvas, scratch, w, h,
                -lx, -ly,
                em.highlightColor,
                (bevel.highlightIntensity * effFillOpacity).coerceIn(0.05f, 1f),
                blurPx
            )
            paintDirectionalReliefEdge(
                rCanvas, scratch, w, h,
                lx, ly,
                em.shadowColor,
                (bevel.shadowIntensity * effFillOpacity).coerceIn(0.05f, 1f),
                blurPx
            )
        }

        // Clip strictly to shape silhouette
        val clipMask = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN)
        }
        rCanvas.drawBitmap(scratch, 0f, 0f, clipMask)
        canvas.drawBitmap(
            reliefBmp,
            bounds.centerX() - w / 2f,
            bounds.centerY() - h / 2f,
            Paint(Paint.ANTI_ALIAS_FLAG)
        )

        reliefBmp.recycle()
        scratch.recycle()
    }

    private fun paintDirectionalReliefEdge(
        targetCanvas: Canvas,
        silhouette: Bitmap,
        w: Int,
        h: Int,
        dx: Float,
        dy: Float,
        tintColor: Int,
        alpha: Float,
        blurPx: Float
    ) {
        val layer = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val lc = Canvas(layer)
        lc.drawBitmap(silhouette, 0f, 0f, null)
        val cutPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_OUT)
        }
        lc.drawBitmap(silhouette, dx, dy, cutPaint)
        val tintPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = ColorStudioManager.withAlpha(tintColor, alpha)
            xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_IN)
        }
        lc.drawRect(0f, 0f, w.toFloat(), h.toFloat(), tintPaint)

        val blurPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            maskFilter = BlurMaskFilter(blurPx, BlurMaskFilter.Blur.NORMAL)
        }
        targetCanvas.drawBitmap(layer, 0f, 0f, blurPaint)
        layer.recycle()
    }

    private fun darkenColor(color: Int, factor: Float): Int {
        val r = (ColorStudioManager.red(color) * factor).roundToInt().coerceIn(0, 255)
        val g = (ColorStudioManager.green(color) * factor).roundToInt().coerceIn(0, 255)
        val b = (ColorStudioManager.blue(color) * factor).roundToInt().coerceIn(0, 255)
        return ColorStudioManager.argb(ColorStudioManager.alpha(color), r, g, b)
    }
}
