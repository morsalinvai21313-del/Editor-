package com.pixora.studio.editors.canvas

import android.graphics.Matrix
import android.graphics.PointF
import android.graphics.RectF
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.sin

object CanvasCoordinateMapper {

    fun buildDocumentToViewMatrix(
        docWidth: Float,
        docHeight: Float,
        viewImageRect: RectF
    ): Matrix {
        val matrix = Matrix()
        if (docWidth <= 0f || docHeight <= 0f || viewImageRect.width() <= 0f || viewImageRect.height() <= 0f) {
            return matrix
        }
        val sx = viewImageRect.width() / docWidth
        val sy = viewImageRect.height() / docHeight
        matrix.postScale(sx, sy)
        matrix.postTranslate(viewImageRect.left, viewImageRect.top)
        return matrix
    }

    fun buildViewToDocumentMatrix(
        docWidth: Float,
        docHeight: Float,
        viewImageRect: RectF
    ): Matrix {
        val forward = buildDocumentToViewMatrix(docWidth, docHeight, viewImageRect)
        val inverse = Matrix()
        forward.invert(inverse)
        return inverse
    }

    fun mapDocumentPointToScreen(
        docX: Float,
        docY: Float,
        docWidth: Float,
        docHeight: Float,
        viewImageRect: RectF
    ): PointF {
        val pt = floatArrayOf(docX, docY)
        buildDocumentToViewMatrix(docWidth, docHeight, viewImageRect).mapPoints(pt)
        return PointF(pt[0], pt[1])
    }

    fun mapScreenPointToDocument(
        screenX: Float,
        screenY: Float,
        docWidth: Float,
        docHeight: Float,
        viewImageRect: RectF
    ): PointF {
        val pt = floatArrayOf(screenX, screenY)
        buildViewToDocumentMatrix(docWidth, docHeight, viewImageRect).mapPoints(pt)
        return PointF(pt[0], pt[1])
    }

    fun mapDocumentRectToScreen(
        docRect: RectF,
        docWidth: Float,
        docHeight: Float,
        viewImageRect: RectF
    ): RectF {
        val mapped = RectF()
        buildDocumentToViewMatrix(docWidth, docHeight, viewImageRect).mapRect(mapped, docRect)
        return mapped
    }

    fun mapScreenRectToDocument(
        screenRect: RectF,
        docWidth: Float,
        docHeight: Float,
        viewImageRect: RectF
    ): RectF {
        val mapped = RectF()
        buildViewToDocumentMatrix(docWidth, docHeight, viewImageRect).mapRect(mapped, screenRect)
        return mapped
    }

    fun screenToNormalized(screenX: Float, screenY: Float, viewImageRect: RectF): PointF {
        val w = viewImageRect.width().coerceAtLeast(1f)
        val h = viewImageRect.height().coerceAtLeast(1f)
        return PointF(
            (screenX - viewImageRect.left) / w,
            (screenY - viewImageRect.top) / h
        )
    }

    fun normalizedToScreen(normX: Float, normY: Float, viewImageRect: RectF): PointF {
        return PointF(
            viewImageRect.left + normX * viewImageRect.width(),
            viewImageRect.top + normY * viewImageRect.height()
        )
    }

    fun documentToNormalized(docX: Float, docY: Float, docWidth: Int, docHeight: Int): PointF {
        return PointF(
            docX / docWidth.coerceAtLeast(1).toFloat(),
            docY / docHeight.coerceAtLeast(1).toFloat()
        )
    }

    fun normalizedToDocument(normX: Float, normY: Float, docWidth: Int, docHeight: Int): PointF {
        return PointF(
            normX * docWidth.coerceAtLeast(1).toFloat(),
            normY * docHeight.coerceAtLeast(1).toFloat()
        )
    }

    fun shortSideRatioToNormalizedSpan(
        widthRatio: Float,
        heightRatio: Float,
        canvasWidth: Int,
        canvasHeight: Int
    ): Pair<Float, Float> {
        val cw = canvasWidth.coerceAtLeast(1).toFloat()
        val ch = canvasHeight.coerceAtLeast(1).toFloat()
        val shortSide = min(cw, ch)
        return (widthRatio * shortSide) / cw to (heightRatio * shortSide) / ch
    }

    fun computeRotatedAabbHalfNorm(
        widthRatio: Float,
        heightRatio: Float,
        rotationDegrees: Float,
        canvasWidth: Int,
        canvasHeight: Int
    ): Pair<Float, Float> {
        val cw = canvasWidth.coerceAtLeast(1).toFloat()
        val ch = canvasHeight.coerceAtLeast(1).toFloat()
        val shortSide = min(cw, ch)
        val halfDocW = widthRatio * shortSide * 0.5f
        val halfDocH = heightRatio * shortSide * 0.5f
        val rad = Math.toRadians(rotationDegrees.toDouble())
        val cosA = abs(cos(rad)).toFloat()
        val sinA = abs(sin(rad)).toFloat()
        val rotHalfW = halfDocW * cosA + halfDocH * sinA
        val rotHalfH = halfDocW * sinA + halfDocH * cosA
        return (rotHalfW / cw) to (rotHalfH / ch)
    }

    fun computeMaxFitScaleForCanvas(
        widthRatio: Float,
        heightRatio: Float,
        rotationDegrees: Float,
        canvasWidth: Int,
        canvasHeight: Int,
        marginFraction: Float = 1.0f
    ): Float {
        val (halfNormW, halfNormH) = computeRotatedAabbHalfNorm(
            widthRatio = widthRatio,
            heightRatio = heightRatio,
            rotationDegrees = rotationDegrees,
            canvasWidth = canvasWidth,
            canvasHeight = canvasHeight
        )
        val maxHalf = 0.5f * marginFraction.coerceIn(0.5f, 1.0f)
        val scaleX = if (halfNormW > maxHalf) maxHalf / halfNormW.coerceAtLeast(1e-5f) else 1f
        val scaleY = if (halfNormH > maxHalf) maxHalf / halfNormH.coerceAtLeast(1e-5f) else 1f
        return min(1f, min(scaleX, scaleY))
    }

    fun inverseRotatePoint(
        px: Float,
        py: Float,
        cx: Float,
        cy: Float,
        rotationDegrees: Float
    ): PointF {
        if (abs(rotationDegrees) < 0.001f) return PointF(px, py)
        val rad = Math.toRadians(-rotationDegrees.toDouble())
        val cosA = cos(rad).toFloat()
        val sinA = sin(rad).toFloat()
        val dx = px - cx
        val dy = py - cy
        return PointF(
            cx + dx * cosA - dy * sinA,
            cy + dx * sinA + dy * cosA
        )
    }

    fun rotatePoint(
        px: Float,
        py: Float,
        cx: Float,
        cy: Float,
        rotationDegrees: Float
    ): PointF {
        if (abs(rotationDegrees) < 0.001f) return PointF(px, py)
        val rad = Math.toRadians(rotationDegrees.toDouble())
        val cosA = cos(rad).toFloat()
        val sinA = sin(rad).toFloat()
        val dx = px - cx
        val dy = py - cy
        return PointF(
            cx + dx * cosA - dy * sinA,
            cy + dx * sinA + dy * cosA
        )
    }

    fun isPointInsideOrientedBox(
        px: Float,
        py: Float,
        cx: Float,
        cy: Float,
        halfWidth: Float,
        halfHeight: Float,
        rotationDegrees: Float,
        slopPx: Float = 0f
    ): Boolean {
        val local = inverseRotatePoint(px, py, cx, cy, rotationDegrees)
        return abs(local.x - cx) <= (halfWidth + slopPx) &&
            abs(local.y - cy) <= (halfHeight + slopPx)
    }

    fun computeOrientedCornerScaleFactors(
        screenPrevX: Float,
        screenPrevY: Float,
        screenCurX: Float,
        screenCurY: Float,
        centerX: Float,
        centerY: Float,
        rotationDegrees: Float,
        aspectLocked: Boolean
    ): Pair<Float, Float> {
        val localPrev = inverseRotatePoint(screenPrevX, screenPrevY, centerX, centerY, rotationDegrees)
        val localCur = inverseRotatePoint(screenCurX, screenCurY, centerX, centerY, rotationDegrees)

        val prevDx = (localPrev.x - centerX)
        val prevDy = (localPrev.y - centerY)
        val curDx = (localCur.x - centerX)
        val curDy = (localCur.y - centerY)

        val prevDist = hypot(prevDx.toDouble(), prevDy.toDouble()).toFloat().coerceAtLeast(12f)
        val curDist = hypot(curDx.toDouble(), curDy.toDouble()).toFloat().coerceAtLeast(12f)
        val uniform = (curDist / prevDist).coerceIn(0.80f, 1.25f)

        return if (aspectLocked) {
            uniform to uniform
        } else {
            val fx = (abs(curDx) / abs(prevDx).coerceAtLeast(12f)).coerceIn(0.80f, 1.25f)
            val fy = (abs(curDy) / abs(prevDy).coerceAtLeast(12f)).coerceIn(0.80f, 1.25f)
            fx to fy
        }
    }

    fun computeOrientedBoxCorners(
        cx: Float,
        cy: Float,
        halfWidth: Float,
        halfHeight: Float,
        rotationDegrees: Float
    ): List<PointF> = listOf(
        rotatePoint(cx - halfWidth, cy - halfHeight, cx, cy, rotationDegrees),
        rotatePoint(cx + halfWidth, cy - halfHeight, cx, cy, rotationDegrees),
        rotatePoint(cx + halfWidth, cy + halfHeight, cx, cy, rotationDegrees),
        rotatePoint(cx - halfWidth, cy + halfHeight, cx, cy, rotationDegrees)
    )
}
