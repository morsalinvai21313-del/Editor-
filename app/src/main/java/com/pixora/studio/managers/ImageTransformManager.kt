package com.pixora.studio.managers

import android.graphics.Bitmap
import android.graphics.Matrix
import com.pixora.studio.models.TransformState
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

object ImageTransformManager {

    fun applyOrientation(source: Bitmap, transform: TransformState): Bitmap {
        if (source.isRecycled || source.width <= 0 || source.height <= 0) return source
        val rot = ((transform.rotationDegrees % 360) + 360) % 360
        if (rot == 0 && !transform.flipHorizontal && !transform.flipVertical && abs(transform.straightenDegrees) <= 0.05f) {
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
            runCatching {
                Bitmap.createBitmap(source, 0, 0, source.width, source.height, matrix, true)
            }.getOrNull() ?: source
        } else {
            source
        }

        if (abs(transform.straightenDegrees) > 0.05f && oriented.width > 1 && oriented.height > 1) {
            val angleRad = Math.toRadians(abs(transform.straightenDegrees).toDouble())
            val w = oriented.width.toFloat()
            val h = oriented.height.toFloat()
            val cosA = cos(angleRad).toFloat()
            val sinA = sin(angleRad).toFloat()
            // Auto-zoom to fill frame without introducing black borders
            val zoomScale = maxOf(
                (w * cosA + h * sinA) / w,
                (w * sinA + h * cosA) / h
            ).coerceIn(1f, 3f)
            val straightenMatrix = Matrix().apply {
                postRotate(transform.straightenDegrees, w / 2f, h / 2f)
                postScale(zoomScale, zoomScale, w / 2f, h / 2f)
            }
            val rotated = runCatching {
                Bitmap.createBitmap(oriented, 0, 0, oriented.width, oriented.height, straightenMatrix, true)
            }.getOrNull()
            if (rotated != null && !rotated.isRecycled) {
                // Center-crop back to original oriented frame dimensions so corners stay clean
                val cropX = ((rotated.width - oriented.width) / 2).coerceAtLeast(0)
                val cropY = ((rotated.height - oriented.height) / 2).coerceAtLeast(0)
                val cropW = oriented.width.coerceAtMost(rotated.width - cropX).coerceAtLeast(1)
                val cropH = oriented.height.coerceAtMost(rotated.height - cropY).coerceAtLeast(1)
                val trimmed = runCatching {
                    Bitmap.createBitmap(rotated, cropX, cropY, cropW, cropH)
                }.getOrNull()
                if (trimmed != null) {
                    if (rotated !== trimmed && !rotated.isRecycled) rotated.recycle()
                    if (oriented !== source && oriented !== trimmed && !oriented.isRecycled) oriented.recycle()
                    oriented = trimmed
                } else if (rotated !== oriented && !rotated.isRecycled) {
                    rotated.recycle()
                }
            }
        }

        return oriented
    }

    fun applyTransform(source: Bitmap, transform: TransformState): Bitmap {
        if (source.isRecycled || source.width <= 0 || source.height <= 0) return source
        val oriented = applyOrientation(source, transform)
        if (transform.cropRect.isFull() || oriented.width <= 1 || oriented.height <= 1) return oriented

        val left = (transform.cropRect.left.coerceIn(0f, 0.99f) * oriented.width).roundToInt()
            .coerceIn(0, oriented.width - 1)
        val top = (transform.cropRect.top.coerceIn(0f, 0.99f) * oriented.height).roundToInt()
            .coerceIn(0, oriented.height - 1)
        val right = (transform.cropRect.right.coerceIn(0.01f, 1f) * oriented.width).roundToInt()
            .coerceIn(left + 1, oriented.width)
        val bottom = (transform.cropRect.bottom.coerceIn(0.01f, 1f) * oriented.height).roundToInt()
            .coerceIn(top + 1, oriented.height)
        val cropW = (right - left).coerceAtLeast(1)
        val cropH = (bottom - top).coerceAtLeast(1)

        val cropped = runCatching {
            Bitmap.createBitmap(oriented, left, top, cropW, cropH)
        }.getOrNull() ?: return oriented
        if (oriented !== source && oriented !== cropped && !oriented.isRecycled) {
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
