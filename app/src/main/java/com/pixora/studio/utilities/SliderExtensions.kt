package com.pixora.studio.utilities

import com.google.android.material.slider.Slider
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Safely assigns a value to a Material [Slider], clamping within [Slider.getValueFrom]..[Slider.getValueTo]
 * and snapping to [Slider.getStepSize] when stepped so [BaseSlider.validateValues] never throws
 * IllegalStateException on continuous/floating-point values (e.g. from drag gestures).
 */
fun Slider.setSnappedValue(rawValue: Float) {
    if (!rawValue.isFinite()) return
    val from = valueFrom
    val to = valueTo
    if (to < from) return
    val clamped = rawValue.coerceIn(from, to)
    val step = stepSize
    val snapped = if (step > 0f) {
        val steps = ((clamped - from) / step).roundToInt()
        (from + steps * step).coerceIn(from, to)
    } else {
        clamped
    }
    if (abs(value - snapped) > 0.0001f || value < from || value > to) {
        value = snapped
    }
}
