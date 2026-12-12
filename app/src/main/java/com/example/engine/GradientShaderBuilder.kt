package com.example.engine

import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import com.example.model.StrokeStyleMode
import com.example.model.TextGradientConfig
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin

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

        return if (config.isRadial) {
            val cx = bounds.left + w * config.centerX.coerceIn(0f, 1f)
            val cy = bounds.top + h * config.centerY.coerceIn(0f, 1f)
            val radius = (max(w, h) * 0.65f).coerceAtLeast(4f)
            RadialGradient(cx, cy, radius, colors, stops, Shader.TileMode.CLAMP)
        } else {
            val rad = config.angleDegrees * (PI / 180.0)
            val dx = cos(rad).toFloat()
            val dy = sin(rad).toFloat()
            val cx = bounds.left + w * config.centerX.coerceIn(0f, 1f)
            val cy = bounds.top + h * config.centerY.coerceIn(0f, 1f)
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
