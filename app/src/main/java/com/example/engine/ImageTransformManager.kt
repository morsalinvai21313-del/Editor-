package com.example.engine

import android.graphics.Bitmap
import android.graphics.Matrix
import com.example.model.TransformState
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

object ImageTransformManager {

    fun applyOrientation(source: Bitmap, transform: TransformState): Bitmap {
        val rot = ((transform.rotationDegrees % 360) + 360) % 360
        if (rot == 0 && !transform.flipHorizontal && !transform.flipVertical && transform.straightenDegrees == 0f) {
            return source
        }

        val matrix = Matrix()
        if (rot != 0) {
            matrix.postRotate(rot.toFloat())
        }
        val sx = if (transform.flipHorizontal) -1f else 1f
        val sy = if (transform.flipVertical) -1f else 1f
        if (sx != 1f || sy != 1f) {
            matrix.postScale(sx, sy)
        }

        var oriented = if (rot != 0 || sx != 1f || sy != 1f) {
            Bitmap.createBitmap(source, 0, 0, source.width, source.height, matrix, true)
        } else {
            source
        }

        if (abs(transform.straightenDegrees) > 0.05f) {
            val angleRad = Math.toRadians(abs(transform.straightenDegrees).toDouble())
            val w = oriented.width.toFloat()
            val h = oriented.height.toFloat()
            val cosA = cos(angleRad).toFloat()
            val sinA = sin(angleRad).toFloat()
            // Auto-zoom to fill frame without introducing black borders
            val zoomScale = maxOf(
                (w * cosA + h * sinA) / w,
                (w * sinA + h * cosA) / h
            )
            val straightenMatrix = Matrix().apply {
                postRotate(transform.straightenDegrees, w / 2f, h / 2f)
                postScale(zoomScale, zoomScale, w / 2f, h / 2f)
            }
            val rotated = Bitmap.createBitmap(oriented, 0, 0, oriented.width, oriented.height, straightenMatrix, true)
            // Center-crop back to original oriented frame dimensions so corners stay clean
            val cropX = ((rotated.width - oriented.width) / 2).coerceAtLeast(0)
            val cropY = ((rotated.height - oriented.height) / 2).coerceAtLeast(0)
            val cropW = oriented.width.coerceAtMost(rotated.width - cropX)
            val cropH = oriented.height.coerceAtMost(rotated.height - cropY)
            val trimmed = Bitmap.createBitmap(rotated, cropX, cropY, cropW, cropH)
            if (rotated !== trimmed) rotated.recycle()
            if (oriented !== source && oriented !== trimmed) oriented.recycle()
            oriented = trimmed
        }

        return oriented
    }

    fun applyTransform(source: Bitmap, transform: TransformState): Bitmap {
        val oriented = applyOrientation(source, transform)
        if (transform.cropRect.isFull()) return oriented

        val left = (transform.cropRect.left * oriented.width).roundToInt()
            .coerceIn(0, oriented.width - 1)
        val top = (transform.cropRect.top * oriented.height).roundToInt()
            .coerceIn(0, oriented.height - 1)
        val right = (transform.cropRect.right * oriented.width).roundToInt()
            .coerceIn(left + 1, oriented.width)
        val bottom = (transform.cropRect.bottom * oriented.height).roundToInt()
            .coerceIn(top + 1, oriented.height)

        val cropped = Bitmap.createBitmap(oriented, left, top, right - left, bottom - top)
        if (oriented !== source && oriented !== cropped) {
            oriented.recycle()
        }
        return cropped
    }

    fun computeOutputDimensions(
        originalWidth: Int,
        originalHeight: Int,
        transform: TransformState
    ): Pair<Int, Int> {
        val rot = ((transform.rotationDegrees % 360) + 360) % 360
        val orientedW = if (rot == 90 || rot == 270) originalHeight else originalWidth
        val orientedH = if (rot == 90 || rot == 270) originalWidth else originalHeight
        val outW = (orientedW * transform.cropRect.width).roundToInt().coerceAtLeast(1)
        val outH = (orientedH * transform.cropRect.height).roundToInt().coerceAtLeast(1)
        return outW to outH
    }
}
