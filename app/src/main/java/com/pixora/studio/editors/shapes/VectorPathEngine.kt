package com.pixora.studio.editors.shapes

import android.graphics.Matrix
import android.graphics.Path
import android.graphics.PathMeasure
import android.graphics.RectF
import android.os.Build
import com.pixora.studio.models.ShapeBooleanOp
import com.pixora.studio.models.ShapeOverlayLayer
import com.pixora.studio.models.ShapeType
import com.pixora.studio.models.VectorPathData
import com.pixora.studio.models.VectorPoint
import com.pixora.studio.models.VectorPointMode
import com.pixora.studio.models.VectorSubpath
import java.util.UUID
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

object VectorPathEngine {

    fun toNormalizedVectorPath(layer: ShapeOverlayLayer): VectorPathData {
        if (layer.useCustomVectorPath && layer.vectorPath != null && layer.vectorPath.subpaths.isNotEmpty()) {
            return layer.vectorPath
        }
        val unitRect = RectF(0f, 0f, 1f, 1f)
        return when (layer.type) {
            ShapeType.RECTANGLE, ShapeType.SQUARE -> VectorPathData(
                subpaths = listOf(
                    VectorSubpath(
                        points = listOf(
                            VectorPoint(0f, 0f, mode = VectorPointMode.CORNER),
                            VectorPoint(1f, 0f, mode = VectorPointMode.CORNER),
                            VectorPoint(1f, 1f, mode = VectorPointMode.CORNER),
                            VectorPoint(0f, 1f, mode = VectorPointMode.CORNER)
                        ),
                        closed = true
                    )
                )
            )
            ShapeType.TRIANGLE -> VectorPathData(
                subpaths = listOf(
                    VectorSubpath(
                        points = listOf(
                            VectorPoint(0.5f, 0f, mode = VectorPointMode.CORNER),
                            VectorPoint(1f, 1f, mode = VectorPointMode.CORNER),
                            VectorPoint(0f, 1f, mode = VectorPointMode.CORNER)
                        ),
                        closed = true
                    )
                )
            )
            ShapeType.DIAMOND -> VectorPathData(
                subpaths = listOf(
                    VectorSubpath(
                        points = listOf(
                            VectorPoint(0.5f, 0f, mode = VectorPointMode.CORNER),
                            VectorPoint(1f, 0.5f, mode = VectorPointMode.CORNER),
                            VectorPoint(0.5f, 1f, mode = VectorPointMode.CORNER),
                            VectorPoint(0f, 0.5f, mode = VectorPointMode.CORNER)
                        ),
                        closed = true
                    )
                )
            )
            ShapeType.CIRCLE, ShapeType.ELLIPSE -> {
                val k = 0.27614237f
                VectorPathData(
                    subpaths = listOf(
                        VectorSubpath(
                            points = listOf(
                                VectorPoint(0.5f, 0f, -k, 0f, k, 0f, VectorPointMode.SYMMETRIC),
                                VectorPoint(1f, 0.5f, 0f, -k, 0f, k, VectorPointMode.SYMMETRIC),
                                VectorPoint(0.5f, 1f, k, 0f, -k, 0f, VectorPointMode.SYMMETRIC),
                                VectorPoint(0f, 0.5f, 0f, k, 0f, -k, VectorPointMode.SYMMETRIC)
                            ),
                            closed = true
                        )
                    )
                )
            }
            ShapeType.PENTAGON, ShapeType.HEXAGON, ShapeType.OCTAGON -> {
                val defaultSides = when (layer.type) {
                    ShapeType.PENTAGON -> 5
                    ShapeType.HEXAGON -> 6
                    else -> 8
                }
                val sides = layer.polygonSides.takeIf { it >= 3 } ?: defaultSides
                val startDeg = if (sides == 8 && layer.polygonSides == 8) -67.5f else -90f
                val pts = (0 until sides).map { i ->
                    val rad = (startDeg + i * (360f / sides)) * PI / 180.0
                    VectorPoint(
                        x = (0.5f + 0.5f * cos(rad).toFloat()).coerceIn(0f, 1f),
                        y = (0.5f + 0.5f * sin(rad).toFloat()).coerceIn(0f, 1f),
                        mode = VectorPointMode.CORNER
                    )
                }
                VectorPathData(subpaths = listOf(VectorSubpath(points = pts, closed = true)))
            }
            ShapeType.STAR -> {
                val points = layer.starPoints.coerceIn(3, 16)
                val innerR = layer.starInnerRadiusRatio.coerceIn(0.15f, 0.85f) * 0.5f
                val outerR = 0.5f
                val total = points * 2
                val pts = (0 until total).map { i ->
                    val rad = (-90f + i * (360f / total)) * PI / 180.0
                    val r = if (i % 2 == 0) outerR else innerR
                    VectorPoint(
                        x = (0.5f + r * cos(rad).toFloat()).coerceIn(0f, 1f),
                        y = (0.5f + r * sin(rad).toFloat()).coerceIn(0f, 1f),
                        mode = VectorPointMode.CORNER
                    )
                }
                VectorPathData(subpaths = listOf(VectorSubpath(points = pts, closed = true)))
            }
            else -> {
                val path = ShapePathBuilder.buildPrimitivePath(
                    type = layer.type,
                    bounds = unitRect,
                    cornerRadiusRatio = layer.cornerRadiusRatio,
                    polygonSides = layer.polygonSides,
                    starPoints = layer.starPoints,
                    starInnerRadiusRatio = layer.starInnerRadiusRatio
                )
                pathToVectorData(path, unitRect, closedHint = !layer.type.isLine)
            }
        }
    }

    fun buildAndroidPath(data: VectorPathData, bounds: RectF): Path {
        val path = Path()
        val w = bounds.width().coerceAtLeast(1f)
        val h = bounds.height().coerceAtLeast(1f)
        val l = bounds.left
        val t = bounds.top

        data.subpaths.forEach { sub ->
            val pts = sub.points
            if (pts.isEmpty()) return@forEach
            val first = pts.first()
            path.moveTo(l + first.x * w, t + first.y * h)
            if (pts.size == 1) return@forEach

            for (i in 1 until pts.size) {
                val p0 = pts[i - 1]
                val p1 = pts[i]
                addSegment(path, p0, p1, l, t, w, h)
            }
            if (sub.closed) {
                if (pts.size >= 2) {
                    addSegment(path, pts.last(), pts.first(), l, t, w, h)
                }
                path.close()
            }
        }
        return path
    }

    private fun addSegment(
        path: Path,
        p0: VectorPoint,
        p1: VectorPoint,
        l: Float,
        t: Float,
        w: Float,
        h: Float
    ) {
        val hasCurve = abs(p0.outDx) > 1e-4f || abs(p0.outDy) > 1e-4f ||
            abs(p1.inDx) > 1e-4f || abs(p1.inDy) > 1e-4f
        if (hasCurve) {
            path.cubicTo(
                l + (p0.x + p0.outDx) * w,
                t + (p0.y + p0.outDy) * h,
                l + (p1.x + p1.inDx) * w,
                t + (p1.y + p1.inDy) * h,
                l + p1.x * w,
                t + p1.y * h
            )
        } else {
            path.lineTo(l + p1.x * w, t + p1.y * h)
        }
    }

    fun appendPenPoint(
        existing: VectorPathData?,
        normX: Float,
        normY: Float,
        smooth: Boolean = false,
        outDx: Float = 0f,
        outDy: Float = 0f
    ): VectorPathData {
        val clampedX = normX.coerceIn(-0.5f, 1.5f)
        val clampedY = normY.coerceIn(-0.5f, 1.5f)
        val current = existing?.takeIf { it.subpaths.isNotEmpty() }
            ?: VectorPathData(subpaths = listOf(VectorSubpath(points = emptyList(), closed = false)))

        val subpaths = current.subpaths.toMutableList()
        val lastIdx = subpaths.lastIndex
        val active = subpaths[lastIdx]
        val pts = active.points.toMutableList()

        val newPt = if (smooth && pts.isNotEmpty()) {
            val prev = pts.last()
            val dx = (clampedX - prev.x) * 0.25f
            val dy = (clampedY - prev.y) * 0.25f
            pts[pts.lastIndex] = prev.copy(
                mode = VectorPointMode.SMOOTH,
                outDx = if (abs(prev.outDx) < 1e-4f && abs(prev.outDy) < 1e-4f) dx else prev.outDx,
                outDy = if (abs(prev.outDx) < 1e-4f && abs(prev.outDy) < 1e-4f) dy else prev.outDy
            )
            VectorPoint(
                x = clampedX,
                y = clampedY,
                mode = VectorPointMode.SMOOTH,
                inDx = -dx,
                inDy = -dy,
                outDx = outDx,
                outDy = outDy
            )
        } else {
            VectorPoint(
                x = clampedX,
                y = clampedY,
                mode = if (abs(outDx) > 1e-4f || abs(outDy) > 1e-4f) VectorPointMode.SYMMETRIC else VectorPointMode.CORNER,
                inDx = -outDx,
                inDy = -outDy,
                outDx = outDx,
                outDy = outDy
            )
        }
        pts.add(newPt)
        subpaths[lastIdx] = active.copy(points = pts)
        return current.copy(subpaths = subpaths)
    }

    fun appendFreehandPoints(
        rawNormPoints: List<Pair<Float, Float>>,
        simplifyTolerance: Float = 0.014f,
        closed: Boolean = false
    ): VectorPathData {
        if (rawNormPoints.isEmpty()) return VectorPathData()
        if (rawNormPoints.size == 1) {
            val p = rawNormPoints.first()
            return VectorPathData(
                subpaths = listOf(VectorSubpath(listOf(VectorPoint(p.first, p.second)), closed = false))
            )
        }
        val simplified = rdpSimplify(rawNormPoints, simplifyTolerance.coerceIn(0.002f, 0.08f))
        val bezierPoints = smoothPolylineToBezier(simplified, closed)
        return VectorPathData(
            subpaths = listOf(VectorSubpath(points = bezierPoints, closed = closed))
        )
    }

    fun moveVectorPoint(
        data: VectorPathData,
        subpathIdx: Int,
        pointIdx: Int,
        normX: Float,
        normY: Float
    ): VectorPathData {
        val subs = data.subpaths.toMutableList()
        if (subpathIdx !in subs.indices) return data
        val sub = subs[subpathIdx]
        val pts = sub.points.toMutableList()
        if (pointIdx !in pts.indices) return data
        pts[pointIdx] = pts[pointIdx].copy(x = normX.coerceIn(-0.5f, 1.5f), y = normY.coerceIn(-0.5f, 1.5f))
        subs[subpathIdx] = sub.copy(points = pts)
        return data.copy(subpaths = subs)
    }

    fun moveVectorHandle(
        data: VectorPathData,
        subpathIdx: Int,
        pointIdx: Int,
        isOutHandle: Boolean,
        handleAbsX: Float,
        handleAbsY: Float
    ): VectorPathData {
        val subs = data.subpaths.toMutableList()
        if (subpathIdx !in subs.indices) return data
        val sub = subs[subpathIdx]
        val pts = sub.points.toMutableList()
        if (pointIdx !in pts.indices) return data
        val p = pts[pointIdx]
        val dx = (handleAbsX - p.x).coerceIn(-1.2f, 1.2f)
        val dy = (handleAbsY - p.y).coerceIn(-1.2f, 1.2f)
        val updated = when (p.mode) {
            VectorPointMode.CORNER -> {
                if (isOutHandle) p.copy(outDx = dx, outDy = dy) else p.copy(inDx = dx, inDy = dy)
            }
            VectorPointMode.SYMMETRIC -> {
                if (isOutHandle) p.copy(outDx = dx, outDy = dy, inDx = -dx, inDy = -dy)
                else p.copy(inDx = dx, inDy = dy, outDx = -dx, outDy = -dy)
            }
            VectorPointMode.SMOOTH -> {
                val len = hypot(dx.toDouble(), dy.toDouble()).toFloat().coerceAtLeast(1e-4f)
                if (isOutHandle) {
                    val oppLen = hypot(p.inDx.toDouble(), p.inDy.toDouble()).toFloat()
                    p.copy(
                        outDx = dx,
                        outDy = dy,
                        inDx = -dx / len * oppLen,
                        inDy = -dy / len * oppLen
                    )
                } else {
                    val oppLen = hypot(p.outDx.toDouble(), p.outDy.toDouble()).toFloat()
                    p.copy(
                        inDx = dx,
                        inDy = dy,
                        outDx = -dx / len * oppLen,
                        outDy = -dy / len * oppLen
                    )
                }
            }
        }
        pts[pointIdx] = updated
        subs[subpathIdx] = sub.copy(points = pts)
        return data.copy(subpaths = subs)
    }

    fun togglePointMode(
        data: VectorPathData,
        subpathIdx: Int,
        pointIdx: Int
    ): VectorPathData {
        val subs = data.subpaths.toMutableList()
        if (subpathIdx !in subs.indices) return data
        val sub = subs[subpathIdx]
        val pts = sub.points.toMutableList()
        if (pointIdx !in pts.indices) return data
        val p = pts[pointIdx]
        val nextMode = when (p.mode) {
            VectorPointMode.CORNER -> VectorPointMode.SMOOTH
            VectorPointMode.SMOOTH -> VectorPointMode.SYMMETRIC
            VectorPointMode.SYMMETRIC -> VectorPointMode.CORNER
        }
        val nextPt = if (nextMode != VectorPointMode.CORNER &&
            abs(p.inDx) < 1e-4f && abs(p.inDy) < 1e-4f &&
            abs(p.outDx) < 1e-4f && abs(p.outDy) < 1e-4f
        ) {
            p.copy(mode = nextMode, inDx = -0.1f, outDx = 0.1f)
        } else if (nextMode == VectorPointMode.SYMMETRIC) {
            p.copy(mode = nextMode, inDx = -p.outDx, inDy = -p.outDy)
        } else {
            p.copy(mode = nextMode)
        }
        pts[pointIdx] = nextPt
        subs[subpathIdx] = sub.copy(points = pts)
        return data.copy(subpaths = subs)
    }

    fun deleteVectorPoint(
        data: VectorPathData,
        subpathIdx: Int,
        pointIdx: Int
    ): VectorPathData {
        val subs = data.subpaths.toMutableList()
        if (subpathIdx !in subs.indices) return data
        val sub = subs[subpathIdx]
        if (sub.points.size <= 2) return data
        val pts = sub.points.toMutableList()
        if (pointIdx !in pts.indices) return data
        pts.removeAt(pointIdx)
        subs[subpathIdx] = sub.copy(points = pts)
        return data.copy(subpaths = subs)
    }

    fun toggleSubpathClosed(data: VectorPathData, subpathIdx: Int = 0): VectorPathData {
        val subs = data.subpaths.toMutableList()
        if (subpathIdx !in subs.indices) return data
        subs[subpathIdx] = subs[subpathIdx].copy(closed = !subs[subpathIdx].closed)
        return data.copy(subpaths = subs)
    }

    fun applyBooleanOp(
        primary: ShapeOverlayLayer,
        secondary: ShapeOverlayLayer?,
        op: ShapeBooleanOp,
        canvasWidth: Int = 1080,
        canvasHeight: Int = 1080
    ): List<ShapeOverlayLayer> {
        val cw = canvasWidth.coerceAtLeast(100).toFloat()
        val ch = canvasHeight.coerceAtLeast(100).toFloat()
        val shortSide = min(cw, ch)

        val pathA = buildDocumentSpacePath(primary, cw, ch, shortSide)
        if (op == ShapeBooleanOp.SPLIT) {
            val rawContours = mutableListOf<Path>()
            val pm = PathMeasure(pathA, false)
            do {
                val len = pm.length
                if (len > 1f) {
                    val contour = Path()
                    if (pm.getSegment(0f, len, contour, true)) {
                        if (pm.isClosed) contour.close()
                        rawContours.add(contour)
                    }
                }
            } while (pm.nextContour())

            if (rawContours.size <= 1 && secondary != null) {
                val pathB = buildDocumentSpacePath(secondary, cw, ch, shortSide)
                val diff = Path(pathA).apply { op(pathB, Path.Op.DIFFERENCE) }
                val inter = Path(pathA).apply { op(pathB, Path.Op.INTERSECT) }
                val baseName = primary.customName ?: "Shape"
                return listOfNotNull(
                    pathToShapeLayer(diff, primary, cw, ch, shortSide, "$baseName Split A"),
                    pathToShapeLayer(inter, secondary, cw, ch, shortSide, "$baseName Split B")
                )
            }
            val baseName = primary.customName ?: "Shape"
            return rawContours.mapIndexedNotNull { idx, cPath ->
                pathToShapeLayer(cPath, primary, cw, ch, shortSide, "$baseName ${idx + 1}")
            }
        }

        if (secondary == null) return emptyList()
        val pathB = buildDocumentSpacePath(secondary, cw, ch, shortSide)

        val resultPath = Path(pathA)
        when (op) {
            ShapeBooleanOp.UNION -> resultPath.op(pathB, Path.Op.UNION)
            ShapeBooleanOp.SUBTRACT -> resultPath.op(pathB, Path.Op.DIFFERENCE)
            ShapeBooleanOp.INTERSECT -> resultPath.op(pathB, Path.Op.INTERSECT)
            ShapeBooleanOp.EXCLUDE -> resultPath.op(pathB, Path.Op.XOR)
            ShapeBooleanOp.COMBINE -> resultPath.addPath(pathB)
            ShapeBooleanOp.SPLIT -> Unit
        }

        val combinedName = when (op) {
            ShapeBooleanOp.UNION -> "Union Shape"
            ShapeBooleanOp.SUBTRACT -> "Subtracted Shape"
            ShapeBooleanOp.INTERSECT -> "Intersected Shape"
            ShapeBooleanOp.EXCLUDE -> "Excluded Shape"
            ShapeBooleanOp.COMBINE -> "Combined Shape"
            ShapeBooleanOp.SPLIT -> "Split Shape"
        }
        val out = pathToShapeLayer(resultPath, primary, cw, ch, shortSide, combinedName)
        return listOfNotNull(out)
    }

    private fun buildDocumentSpacePath(
        layer: ShapeOverlayLayer,
        cw: Float,
        ch: Float,
        shortSide: Float
    ): Path {
        val cx = layer.x * cw
        val cy = layer.y * ch
        val w = (layer.widthRatio * shortSide).coerceAtLeast(8f)
        val h = (layer.heightRatio * shortSide).coerceAtLeast(8f)
        val bounds = RectF(cx - w * 0.5f, cy - h * 0.5f, cx + w * 0.5f, cy + h * 0.5f)
        val path = ShapePathBuilder.buildShapePath(layer, bounds)
        if (abs(layer.rotationDegrees) > 0.05f) {
            val m = Matrix().apply { setRotate(layer.rotationDegrees, cx, cy) }
            path.transform(m)
        }
        return path
    }

    private fun pathToShapeLayer(
        path: Path,
        template: ShapeOverlayLayer,
        cw: Float,
        ch: Float,
        shortSide: Float,
        label: String
    ): ShapeOverlayLayer? {
        val bounds = RectF()
        path.computeBounds(bounds, true)
        if (bounds.isEmpty || bounds.width() < 2f || bounds.height() < 2f) {
            return null
        }
        val vecData = pathToVectorData(path, bounds, closedHint = true)
        if (vecData.subpaths.isEmpty()) return null
        return template.copy(
            id = "shape_${UUID.randomUUID()}",
            customName = label,
            x = (bounds.centerX() / cw).coerceIn(0.05f, 0.95f),
            y = (bounds.centerY() / ch).coerceIn(0.05f, 0.95f),
            widthRatio = (bounds.width() / shortSide).coerceIn(0.04f, 3.0f),
            heightRatio = (bounds.height() / shortSide).coerceIn(0.04f, 3.0f),
            rotationDegrees = 0f,
            vectorPath = vecData,
            useCustomVectorPath = true,
            isLocked = false,
            parentGroupId = null
        )
    }

    fun pathToVectorData(
        path: Path,
        refBounds: RectF,
        closedHint: Boolean = true
    ): VectorPathData {
        val bw = refBounds.width().coerceAtLeast(1e-3f)
        val bh = refBounds.height().coerceAtLeast(1e-3f)
        val subpaths = mutableListOf<VectorSubpath>()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val approx = runCatching { path.approximate(max(bw, bh) * 0.008f) }.getOrNull()
            if (approx != null && approx.size >= 6) {
                // approx packs [fraction, x, y, fraction, x, y, ...]
                var currentPts = mutableListOf<Pair<Float, Float>>()
                var prevFrac = -1f
                var i = 0
                while (i + 2 < approx.size) {
                    val frac = approx[i]
                    val px = ((approx[i + 1] - refBounds.left) / bw).coerceIn(-0.5f, 1.5f)
                    val py = ((approx[i + 2] - refBounds.top) / bh).coerceIn(-0.5f, 1.5f)
                    if (frac < prevFrac && currentPts.size >= 2) {
                        val simplified = rdpSimplify(currentPts, 0.012f)
                        val isClosed = closedHint || distance(simplified.first(), simplified.last()) < 0.025f
                        val trimmed = if (isClosed && simplified.size > 2 && distance(simplified.first(), simplified.last()) < 0.025f) {
                            simplified.dropLast(1)
                        } else simplified
                        subpaths.add(VectorSubpath(trimmed.map { VectorPoint(it.first, it.second) }, isClosed))
                        currentPts = mutableListOf()
                    }
                    currentPts.add(px to py)
                    prevFrac = frac
                    i += 3
                }
                if (currentPts.size >= 2) {
                    val simplified = rdpSimplify(currentPts, 0.012f)
                    val isClosed = closedHint || distance(simplified.first(), simplified.last()) < 0.025f
                    val trimmed = if (isClosed && simplified.size > 2 && distance(simplified.first(), simplified.last()) < 0.025f) {
                        simplified.dropLast(1)
                    } else simplified
                    subpaths.add(VectorSubpath(trimmed.map { VectorPoint(it.first, it.second) }, isClosed))
                }
                if (subpaths.isNotEmpty()) {
                    return VectorPathData(subpaths)
                }
            }
        }

        // Portable PathMeasure fallback
        val pm = PathMeasure(path, false)
        val pos = FloatArray(2)
        do {
            val len = pm.length
            if (len <= 1e-4f) continue
            val samples = ((len / max(bw, bh)) * 28f).toInt().coerceIn(8, 72)
            val rawPts = mutableListOf<Pair<Float, Float>>()
            for (s in 0..samples) {
                pm.getPosTan((s.toFloat() / samples) * len, pos, null)
                rawPts.add(
                    ((pos[0] - refBounds.left) / bw).coerceIn(-0.5f, 1.5f) to
                        ((pos[1] - refBounds.top) / bh).coerceIn(-0.5f, 1.5f)
                )
            }
            val simplified = rdpSimplify(rawPts, 0.012f)
            val isClosed = pm.isClosed || closedHint
            val trimmed = if (isClosed && simplified.size > 2 && distance(simplified.first(), simplified.last()) < 0.025f) {
                simplified.dropLast(1)
            } else simplified
            if (trimmed.size >= 2) {
                subpaths.add(VectorSubpath(trimmed.map { VectorPoint(it.first, it.second) }, isClosed))
            }
        } while (pm.nextContour())

        return VectorPathData(subpaths)
    }

    private fun rdpSimplify(pts: List<Pair<Float, Float>>, epsilon: Float): List<Pair<Float, Float>> {
        if (pts.size < 3) return pts
        var dMax = 0f
        var index = 0
        val start = pts.first()
        val end = pts.last()
        for (i in 1 until pts.lastIndex) {
            val d = pointLineDistance(pts[i], start, end)
            if (d > dMax) {
                index = i
                dMax = d
            }
        }
        return if (dMax > epsilon) {
            val left = rdpSimplify(pts.subList(0, index + 1), epsilon)
            val right = rdpSimplify(pts.subList(index, pts.size), epsilon)
            left.dropLast(1) + right
        } else {
            listOf(start, end)
        }
    }

    private fun pointLineDistance(p: Pair<Float, Float>, a: Pair<Float, Float>, b: Pair<Float, Float>): Float {
        val dx = b.first - a.first
        val dy = b.second - a.second
        val lenSq = dx * dx + dy * dy
        if (lenSq < 1e-8f) return distance(p, a)
        val t = (((p.first - a.first) * dx + (p.second - a.second) * dy) / lenSq).coerceIn(0f, 1f)
        val projX = a.first + t * dx
        val projY = a.second + t * dy
        return hypot((p.first - projX).toDouble(), (p.second - projY).toDouble()).toFloat()
    }

    private fun distance(a: Pair<Float, Float>, b: Pair<Float, Float>): Float {
        return hypot((a.first - b.first).toDouble(), (a.second - b.second).toDouble()).toFloat()
    }

    private fun smoothPolylineToBezier(pts: List<Pair<Float, Float>>, closed: Boolean): List<VectorPoint> {
        if (pts.size <= 2) {
            return pts.map { VectorPoint(it.first, it.second, mode = VectorPointMode.CORNER) }
        }
        val tension = 0.22f
        val n = pts.size
        return pts.mapIndexed { i, cur ->
            val prev = when {
                i > 0 -> pts[i - 1]
                closed -> pts[n - 1]
                else -> cur
            }
            val next = when {
                i < n - 1 -> pts[i + 1]
                closed -> pts[0]
                else -> cur
            }
            val tx = (next.first - prev.first) * tension
            val ty = (next.second - prev.second) * tension
            VectorPoint(
                x = cur.first,
                y = cur.second,
                mode = if (i == 0 && !closed || i == n - 1 && !closed) VectorPointMode.CORNER else VectorPointMode.SYMMETRIC,
                inDx = if (!closed && i == 0) 0f else -tx,
                inDy = if (!closed && i == 0) 0f else -ty,
                outDx = if (!closed && i == n - 1) 0f else tx,
                outDy = if (!closed && i == n - 1) 0f else ty
            )
        }
    }
}
