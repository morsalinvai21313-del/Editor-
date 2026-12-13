package com.pixora.studio.editors.shapes

import android.graphics.Path
import android.graphics.RectF
import com.pixora.studio.models.ShapeOverlayLayer
import com.pixora.studio.models.ShapeType
import com.pixora.studio.models.TextBackgroundShape
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

object ShapePathBuilder {

    fun buildTextBackgroundPath(
        shape: TextBackgroundShape,
        bounds: RectF,
        cornerRadiusPx: Float
    ): Path {
        val path = Path()
        val w = bounds.width()
        val h = bounds.height()
        val cx = bounds.centerX()
        val cy = bounds.centerY()

        when (shape) {
            TextBackgroundShape.NONE,
            TextBackgroundShape.RECTANGLE -> path.addRect(bounds, Path.Direction.CW)

            TextBackgroundShape.ROUNDED_RECT -> {
                val r = cornerRadiusPx.coerceIn(0f, min(w, h) * 0.5f)
                path.addRoundRect(bounds, r, r, Path.Direction.CW)
            }

            TextBackgroundShape.CIRCLE -> {
                val r = min(w, h) * 0.5f
                path.addCircle(cx, cy, r, Path.Direction.CW)
            }

            TextBackgroundShape.ELLIPSE -> path.addOval(bounds, Path.Direction.CW)

            TextBackgroundShape.CAPSULE -> {
                val r = min(w, h) * 0.5f
                path.addRoundRect(bounds, r, r, Path.Direction.CW)
            }

            TextBackgroundShape.SPEECH_BUBBLE -> {
                val tailH = h * 0.16f
                val bodyBottom = bounds.bottom - tailH
                val r = cornerRadiusPx.coerceIn(6f, min(w, bodyBottom - bounds.top) * 0.4f)
                path.addRoundRect(
                    RectF(bounds.left, bounds.top, bounds.right, bodyBottom),
                    r,
                    r,
                    Path.Direction.CW
                )
                val tail = Path().apply {
                    moveTo(cx - w * 0.08f, bodyBottom - 1f)
                    lineTo(cx - w * 0.14f, bounds.bottom)
                    lineTo(cx + w * 0.06f, bodyBottom - 1f)
                    close()
                }
                path.addPath(tail)
            }

            TextBackgroundShape.BANNER -> {
                val notch = min(w * 0.12f, h * 0.35f)
                path.moveTo(bounds.left, bounds.top)
                path.lineTo(bounds.right, bounds.top)
                path.lineTo(bounds.right - notch, cy)
                path.lineTo(bounds.right, bounds.bottom)
                path.lineTo(bounds.left, bounds.bottom)
                path.lineTo(bounds.left + notch, cy)
                path.close()
            }

            TextBackgroundShape.RIBBON -> {
                val fold = h * 0.18f
                val notch = w * 0.08f
                path.moveTo(bounds.left + notch, bounds.top)
                path.lineTo(bounds.right - notch, bounds.top)
                path.lineTo(bounds.right, bounds.top + fold)
                path.lineTo(bounds.right - notch * 0.6f, cy)
                path.lineTo(bounds.right, bounds.bottom - fold)
                path.lineTo(bounds.right - notch, bounds.bottom)
                path.lineTo(bounds.left + notch, bounds.bottom)
                path.lineTo(bounds.left, bounds.bottom - fold)
                path.lineTo(bounds.left + notch * 0.6f, cy)
                path.lineTo(bounds.left, bounds.top + fold)
                path.close()
            }

            TextBackgroundShape.LABEL -> {
                val tip = min(h * 0.45f, w * 0.22f)
                val r = min(cornerRadiusPx, h * 0.25f)
                path.moveTo(bounds.left + tip, bounds.top)
                path.lineTo(bounds.right - r, bounds.top)
                path.quadTo(bounds.right, bounds.top, bounds.right, bounds.top + r)
                path.lineTo(bounds.right, bounds.bottom - r)
                path.quadTo(bounds.right, bounds.bottom, bounds.right - r, bounds.bottom)
                path.lineTo(bounds.left + tip, bounds.bottom)
                path.lineTo(bounds.left, cy)
                path.close()
            }

            TextBackgroundShape.CUSTOM_BADGE -> {
                addStarPolygon(path, cx, cy, min(w, h) * 0.5f, min(w, h) * 0.42f, points = 12)
            }
        }
        return path
    }

    fun buildShapePath(
        layer: ShapeOverlayLayer,
        bounds: RectF
    ): Path {
        if (layer.useCustomVectorPath && layer.vectorPath != null && layer.vectorPath.subpaths.isNotEmpty()) {
            return VectorPathEngine.buildAndroidPath(layer.vectorPath, bounds)
        }
        return buildPrimitivePath(
            type = layer.type,
            bounds = bounds,
            cornerRadiusRatio = layer.cornerRadiusRatio,
            polygonSides = layer.polygonSides,
            starPoints = layer.starPoints,
            starInnerRadiusRatio = layer.starInnerRadiusRatio
        )
    }

    fun buildShapePath(
        type: ShapeType,
        bounds: RectF,
        cornerRadiusRatio: Float = 0.18f
    ): Path = buildPrimitivePath(type, bounds, cornerRadiusRatio)

    fun buildPrimitivePath(
        type: ShapeType,
        bounds: RectF,
        cornerRadiusRatio: Float = 0.18f,
        polygonSides: Int = 5,
        starPoints: Int = 5,
        starInnerRadiusRatio: Float = 0.44f
    ): Path {
        val path = Path()
        val w = bounds.width()
        val h = bounds.height()
        val cx = bounds.centerX()
        val cy = bounds.centerY()
        val minDim = min(w, h)

        when (type) {
            ShapeType.RECTANGLE,
            ShapeType.SQUARE -> path.addRect(bounds, Path.Direction.CW)

            ShapeType.ROUNDED_RECT -> {
                val r = (minDim * 0.5f * cornerRadiusRatio.coerceIn(0f, 1f))
                path.addRoundRect(bounds, r, r, Path.Direction.CW)
            }

            ShapeType.CIRCLE -> {
                val r = minDim * 0.5f
                path.addCircle(cx, cy, r, Path.Direction.CW)
            }

            ShapeType.ELLIPSE -> path.addOval(bounds, Path.Direction.CW)

            ShapeType.TRIANGLE -> {
                path.moveTo(cx, bounds.top)
                path.lineTo(bounds.right, bounds.bottom)
                path.lineTo(bounds.left, bounds.bottom)
                path.close()
            }

            ShapeType.PENTAGON -> {
                val sides = polygonSides.coerceIn(3, 16)
                addRegularPolygon(path, cx, cy, w * 0.5f, h * 0.5f, sides, -90f)
            }
            ShapeType.HEXAGON -> {
                val sides = if (polygonSides != 5) polygonSides.coerceIn(3, 16) else 6
                addRegularPolygon(path, cx, cy, w * 0.5f, h * 0.5f, sides, -90f)
            }
            ShapeType.OCTAGON -> {
                val sides = if (polygonSides != 5) polygonSides.coerceIn(3, 16) else 8
                val startDeg = if (sides == 8) -67.5f else -90f
                addRegularPolygon(path, cx, cy, w * 0.5f, h * 0.5f, sides, startDeg)
            }

            ShapeType.DIAMOND -> {
                path.moveTo(cx, bounds.top)
                path.lineTo(bounds.right, cy)
                path.lineTo(cx, bounds.bottom)
                path.lineTo(bounds.left, cy)
                path.close()
            }

            ShapeType.PARALLELOGRAM -> {
                val skew = w * 0.22f
                path.moveTo(bounds.left + skew, bounds.top)
                path.lineTo(bounds.right, bounds.top)
                path.lineTo(bounds.right - skew, bounds.bottom)
                path.lineTo(bounds.left, bounds.bottom)
                path.close()
            }

            ShapeType.TRAPEZOID -> {
                val inset = w * 0.18f
                path.moveTo(bounds.left + inset, bounds.top)
                path.lineTo(bounds.right - inset, bounds.top)
                path.lineTo(bounds.right, bounds.bottom)
                path.lineTo(bounds.left, bounds.bottom)
                path.close()
            }

            ShapeType.STAR -> {
                val pts = starPoints.coerceIn(3, 16)
                val outer = minDim * 0.5f
                val inner = outer * starInnerRadiusRatio.coerceIn(0.15f, 0.85f)
                addStarPolygon(path, cx, cy, outer, inner, points = pts)
            }

            ShapeType.HEART -> {
                val topCurve = bounds.top + h * 0.28f
                path.moveTo(cx, bounds.bottom)
                path.cubicTo(
                    bounds.left - w * 0.05f, bounds.top + h * 0.58f,
                    bounds.left, bounds.top + h * 0.05f,
                    cx, topCurve
                )
                path.cubicTo(
                    bounds.right, bounds.top + h * 0.05f,
                    bounds.right + w * 0.05f, bounds.top + h * 0.58f,
                    cx, bounds.bottom
                )
                path.close()
            }

            ShapeType.CLOUD -> {
                path.addCircle(bounds.left + w * 0.28f, bounds.top + h * 0.56f, minDim * 0.28f, Path.Direction.CW)
                path.addCircle(bounds.left + w * 0.45f, bounds.top + h * 0.36f, minDim * 0.34f, Path.Direction.CW)
                path.addCircle(bounds.left + w * 0.68f, bounds.top + h * 0.44f, minDim * 0.29f, Path.Direction.CW)
                path.addRoundRect(
                    RectF(bounds.left + w * 0.14f, bounds.top + h * 0.50f, bounds.right - w * 0.10f, bounds.bottom - h * 0.14f),
                    h * 0.18f,
                    h * 0.18f,
                    Path.Direction.CW
                )
            }

            ShapeType.FLOWER -> {
                val petalDist = minDim * 0.24f
                val petalR = minDim * 0.21f
                for (i in 0 until 6) {
                    val rad = (i * 60.0) * PI / 180.0
                    val px = cx + (petalDist * cos(rad)).toFloat()
                    val py = cy + (petalDist * sin(rad)).toFloat()
                    path.addCircle(px, py, petalR, Path.Direction.CW)
                }
                path.addCircle(cx, cy, minDim * 0.18f, Path.Direction.CW)
            }

            ShapeType.SPEECH_BUBBLE -> {
                val bodyBottom = bounds.bottom - h * 0.20f
                val r = min(w, bodyBottom - bounds.top) * 0.22f
                path.addRoundRect(RectF(bounds.left, bounds.top, bounds.right, bodyBottom), r, r, Path.Direction.CW)
                path.moveTo(bounds.left + w * 0.28f, bodyBottom - 2f)
                path.lineTo(bounds.left + w * 0.20f, bounds.bottom)
                path.lineTo(bounds.left + w * 0.46f, bodyBottom - 2f)
                path.close()
            }

            ShapeType.LIGHTNING -> {
                path.moveTo(cx + w * 0.08f, bounds.top)
                path.lineTo(bounds.left + w * 0.14f, cy + h * 0.04f)
                path.lineTo(cx, cy + h * 0.04f)
                path.lineTo(cx - w * 0.12f, bounds.bottom)
                path.lineTo(bounds.right - w * 0.14f, cy - h * 0.04f)
                path.lineTo(cx, cy - h * 0.04f)
                path.close()
            }

            ShapeType.ARROW -> {
                val headX = bounds.left + w * 0.58f
                val shaftTop = bounds.top + h * 0.26f
                val shaftBottom = bounds.bottom - h * 0.26f
                path.moveTo(bounds.left, shaftTop)
                path.lineTo(headX, shaftTop)
                path.lineTo(headX, bounds.top)
                path.lineTo(bounds.right, cy)
                path.lineTo(headX, bounds.bottom)
                path.lineTo(headX, shaftBottom)
                path.lineTo(bounds.left, shaftBottom)
                path.close()
            }

            ShapeType.RIBBON -> {
                val notch = w * 0.12f
                path.moveTo(bounds.left, bounds.top)
                path.lineTo(bounds.right, bounds.top)
                path.lineTo(bounds.right - notch, cy)
                path.lineTo(bounds.right, bounds.bottom)
                path.lineTo(bounds.left, bounds.bottom)
                path.lineTo(bounds.left + notch, cy)
                path.close()
            }

            ShapeType.BADGE -> {
                addStarPolygon(path, cx, cy, minDim * 0.5f, minDim * 0.41f, points = 12)
            }

            ShapeType.SHIELD -> {
                path.moveTo(cx, bounds.top)
                path.lineTo(bounds.right, bounds.top + h * 0.18f)
                path.lineTo(bounds.right - w * 0.06f, cy + h * 0.10f)
                path.quadTo(bounds.right - w * 0.18f, bounds.bottom - h * 0.12f, cx, bounds.bottom)
                path.quadTo(bounds.left + w * 0.18f, bounds.bottom - h * 0.12f, bounds.left + w * 0.06f, cy + h * 0.10f)
                path.lineTo(bounds.left, bounds.top + h * 0.18f)
                path.close()
            }

            ShapeType.LINE_STRAIGHT,
            ShapeType.LINE_DASHED,
            ShapeType.LINE_DOTTED -> {
                path.moveTo(bounds.left, cy)
                path.lineTo(bounds.right, cy)
            }

            ShapeType.LINE_DOUBLE -> {
                val offset = (h * 0.22f).coerceAtLeast(4f)
                path.moveTo(bounds.left, cy - offset)
                path.lineTo(bounds.right, cy - offset)
                path.moveTo(bounds.left, cy + offset)
                path.lineTo(bounds.right, cy + offset)
            }

            ShapeType.LINE_CURVED -> {
                path.moveTo(bounds.left, cy + h * 0.16f)
                path.quadTo(cx, bounds.top - h * 0.20f, bounds.right, cy + h * 0.16f)
            }
        }

        return path
    }

    private fun addRegularPolygon(
        path: Path,
        cx: Float,
        cy: Float,
        rx: Float,
        ry: Float,
        sides: Int,
        startAngleDeg: Float
    ) {
        for (i in 0 until sides) {
            val deg = startAngleDeg + i * (360f / sides)
            val rad = deg * PI / 180.0
            val px = cx + (rx * cos(rad)).toFloat()
            val py = cy + (ry * sin(rad)).toFloat()
            if (i == 0) path.moveTo(px, py) else path.lineTo(px, py)
        }
        path.close()
    }

    private fun addStarPolygon(
        path: Path,
        cx: Float,
        cy: Float,
        outerR: Float,
        innerR: Float,
        points: Int
    ) {
        val total = points * 2
        for (i in 0 until total) {
            val deg = -90f + i * (360f / total)
            val rad = deg * PI / 180.0
            val r = if (i % 2 == 0) outerR else innerR
            val px = cx + (r * cos(rad)).toFloat()
            val py = cy + (r * sin(rad)).toFloat()
            if (i == 0) path.moveTo(px, py) else path.lineTo(px, py)
        }
        path.close()
    }
}
