package com.example.engine

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import com.example.model.FilterPreset
import com.example.model.FilterState

object ImageFilterManager {

    private val identityArray = floatArrayOf(
        1f, 0f, 0f, 0f, 0f,
        0f, 1f, 0f, 0f, 0f,
        0f, 0f, 1f, 0f, 0f,
        0f, 0f, 0f, 1f, 0f
    )

    fun buildFilterColorMatrix(filter: FilterState): ColorMatrix? {
        val t = (filter.intensity / 100f).coerceIn(0f, 1f)
        if (filter.preset == FilterPreset.ORIGINAL || t <= 0.005f) return null

        val target = getPresetMatrix(filter.preset).array
        val blended = FloatArray(20)
        for (i in 0 until 20) {
            blended[i] = identityArray[i] + (target[i] - identityArray[i]) * t
        }
        return ColorMatrix(blended)
    }

    fun generateThumbnail(source: Bitmap, preset: FilterPreset): Bitmap {
        val thumbSize = 144
        val scaled = Bitmap.createScaledBitmap(source, thumbSize, thumbSize, true)
        if (preset == FilterPreset.ORIGINAL) return scaled

        val out = Bitmap.createBitmap(thumbSize, thumbSize, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val matrix = getPresetMatrix(preset)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
            colorFilter = ColorMatrixColorFilter(matrix)
        }
        canvas.drawBitmap(scaled, 0f, 0f, paint)
        if (scaled !== source && scaled !== out) scaled.recycle()
        return out
    }

    private fun getPresetMatrix(preset: FilterPreset): ColorMatrix = when (preset) {
        FilterPreset.ORIGINAL -> ColorMatrix()

        FilterPreset.WARM -> ColorMatrix(
            floatArrayOf(
                1.12f, 0.02f, 0f, 0f, 10f,
                0f, 1.03f, 0f, 0f, 4f,
                0f, 0f, 0.86f, 0f, -8f,
                0f, 0f, 0f, 1f, 0f
            )
        )

        FilterPreset.COOL -> ColorMatrix(
            floatArrayOf(
                0.88f, 0f, 0.04f, 0f, -6f,
                0f, 1.02f, 0.03f, 0f, 2f,
                0f, 0.04f, 1.15f, 0f, 12f,
                0f, 0f, 0f, 1f, 0f
            )
        )

        FilterPreset.VINTAGE -> ColorMatrix(
            floatArrayOf(
                0.92f, 0.12f, 0.05f, 0f, 14f,
                0.04f, 0.88f, 0.06f, 0f, 10f,
                0.02f, 0.08f, 0.70f, 0f, 16f,
                0f, 0f, 0f, 1f, 0f
            )
        )

        FilterPreset.CINEMATIC -> ColorMatrix(
            floatArrayOf(
                1.14f, -0.04f, -0.02f, 0f, -6f,
                0.02f, 1.06f, -0.02f, 0f, -4f,
                -0.02f, 0.05f, 1.10f, 0f, 6f,
                0f, 0f, 0f, 1f, 0f
            )
        )

        FilterPreset.BW -> ColorMatrix().apply {
            setSaturation(0f)
            postConcat(
                ColorMatrix(
                    floatArrayOf(
                        1.18f, 0f, 0f, 0f, -18f,
                        0f, 1.18f, 0f, 0f, -18f,
                        0f, 0f, 1.18f, 0f, -18f,
                        0f, 0f, 0f, 1f, 0f
                    )
                )
            )
        }

        FilterPreset.SOFT -> ColorMatrix(
            floatArrayOf(
                0.94f, 0.04f, 0.02f, 0f, 14f,
                0.02f, 0.94f, 0.02f, 0f, 12f,
                0.02f, 0.02f, 0.96f, 0f, 14f,
                0f, 0f, 0f, 1f, 0f
            )
        )

        FilterPreset.PORTRAIT -> ColorMatrix(
            floatArrayOf(
                1.08f, 0.03f, 0f, 0f, 8f,
                0.01f, 1.03f, 0.01f, 0f, 5f,
                0f, 0f, 0.96f, 0f, 2f,
                0f, 0f, 0f, 1f, 0f
            )
        )

        FilterPreset.NATURAL -> ColorMatrix().apply {
            setSaturation(1.16f)
            postConcat(
                ColorMatrix(
                    floatArrayOf(
                        1.05f, 0f, 0f, 0f, -4f,
                        0f, 1.05f, 0f, 0f, -4f,
                        0f, 0f, 1.05f, 0f, -4f,
                        0f, 0f, 0f, 1f, 0f
                    )
                )
            )
        }
    }
}
