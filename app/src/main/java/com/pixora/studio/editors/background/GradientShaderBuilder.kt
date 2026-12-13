package com.pixora.studio.editors.background

import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.SweepGradient
import com.pixora.studio.models.GradientType
import com.pixora.studio.models.StrokeStyleMode
import com.pixora.studio.models.TextGradientConfig
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin
import com.pixora.studio.managers.ColorStudioManager

object GradientShaderBuilder {

    fun buildShader(
        config: TextGradientConfig,
        bounds: RectF,
        alphaScale: Float = 1f
    ): Shader {
        val rawColors = config.normalizedColors()
        val colors = if (alphaScale < 0.999f) {
            IntArray(rawColors.size) { i -> ColorStudioManager.withAlpha(rawColors[i], alphaScale) }
        } else {
            rawColors
        }
        val stops = config.normalizedStops(colors.size)

        val w = max(bounds.width(), 1f)
        val h = max(bounds.height(), 1f)
        val cx = bounds.left + w * config.centerX.coerceIn(0f, 1f)
        val cy = bounds.top + h * config.centerY.coerceIn(0f, 1f)

        return when (config.effectiveGradientType()) {
            GradientType.RADIAL -> {
                val radius = (max(w, h) * 0.65f).coerceAtLeast(4f)
                RadialGradient(cx, cy, radius, colors, stops, Shader.TileMode.CLAMP)
            }
            GradientType.SWEEP -> {
                val sweep = SweepGradient(cx, cy, colors, stops)
                if (kotlin.math.abs(config.angleDegrees) > 0.1f) {
                    val m = Matrix().apply { setRotate(config.angleDegrees, cx, cy) }
                    sweep.setLocalMatrix(m)
                }
                sweep
            }
            GradientType.LINEAR -> {
                val rad = config.angleDegrees * (PI / 180.0)
                val dx = cos(rad).toFloat()
                val dy = sin(rad).toFloat()
                val halfSpan = (max(w, h) * 0.55f).coerceAtLeast(2f)
                LinearGradient(
                    cx - dx * halfSpan,
                    cy - dy * halfSpan,
                    cx + dx * halfSpan,
                    cy + dy * halfSpan,
                    colors,
                    stops,
                    Shader.TileMode.CLAMP
                )
            }
        }
    }

    fun applyStrokeStyle(paint: Paint, mode: StrokeStyleMode, strokeWidth: Float) {
        val w = strokeWidth.coerceAtLeast(2f)
        paint.pathEffect = when (mode) {
            StrokeStyleMode.SOLID -> null
            StrokeStyleMode.DASHED -> DashPathEffect(floatArrayOf(w * 3.2f, w * 2.0f), 0f)
            StrokeStyleMode.DOTTED -> DashPathEffect(floatArrayOf(w * 0.9f, w * 1.9f), 0f)
        }
        paint.strokeCap = if (mode == StrokeStyleMode.DOTTED) Paint.Cap.ROUND else Paint.Cap.SQUARE
        paint.strokeJoin = Paint.Join.ROUND
    }
}
