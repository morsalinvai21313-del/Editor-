package com.pixora.studio.editors.shapes

import android.graphics.Color
import android.graphics.RectF
import android.util.Xml
import com.pixora.studio.models.GradientType
import com.pixora.studio.models.ShapeOverlayLayer
import com.pixora.studio.models.ShapeType
import com.pixora.studio.models.StrokeStyleMode
import com.pixora.studio.models.TextGradientConfig
import com.pixora.studio.models.VectorPathData
import com.pixora.studio.models.VectorPoint
import com.pixora.studio.models.VectorPointMode
import com.pixora.studio.models.VectorSubpath
import org.xmlpull.v1.XmlPullParser
import java.io.StringReader
import java.util.Locale
import java.util.UUID
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

object SvgVectorCodec {

    private data class RawSvgShape(
        val name: String,
        val pathData: VectorPathData,
        val rawBounds: RectF,
        val fillColor: Int,
        val fillOpacity: Float,
        val strokeColor: Int,
        val strokeWidth: Float,
        val strokeOpacity: Float,
        val strokeStyle: StrokeStyleMode,
        val overallOpacity: Float
    )

    fun importSvg(svgContent: String): Result<List<ShapeOverlayLayer>> {
        return runCatching {
            val trimmed = svgContent.trim()
            require(trimmed.isNotEmpty() && trimmed.contains("<svg", ignoreCase = true)) {
                "Invalid SVG content"
            }

            val parser = Xml.newPullParser()
            parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
            parser.setInput(StringReader(trimmed))

            var viewBox = RectF(0f, 0f, 100f, 100f)
            var hasViewBox = false
            val rawShapes = mutableListOf<RawSvgShape>()

            var event = parser.eventType
            while (event != XmlPullParser.END_DOCUMENT) {
                if (event == XmlPullParser.START_TAG) {
                    val tag = parser.name?.lowercase(Locale.US) ?: ""
                    when (tag) {
                        "svg" -> {
                            val vb = parser.getAttributeValue(null, "viewBox")
                            if (!vb.isNullOrBlank()) {
                                val nums = extractNumbers(vb)
                                if (nums.size >= 4 && nums[2] > 0f && nums[3] > 0f) {
                                    viewBox = RectF(nums[0], nums[1], nums[0] + nums[2], nums[1] + nums[3])
                                    hasViewBox = true
                                }
                            }
                            if (!hasViewBox) {
                                val wAttr = parseLength(parser.getAttributeValue(null, "width")) ?: 100f
                                val hAttr = parseLength(parser.getAttributeValue(null, "height")) ?: 100f
                                viewBox = RectF(0f, 0f, max(wAttr, 1f), max(hAttr, 1f))
                            }
                        }
                        "path" -> {
                            val d = parser.getAttributeValue(null, "d") ?: ""
                            if (d.isNotBlank()) {
                                val parsed = parsePathAttribute(d)
                                if (parsed.isNotEmpty()) {
                                    rawShapes.add(buildRawShape(parser, "SVG Path", parsed))
                                }
                            }
                        }
                        "rect" -> {
                            val x = parseLength(parser.getAttributeValue(null, "x")) ?: 0f
                            val y = parseLength(parser.getAttributeValue(null, "y")) ?: 0f
                            val w = parseLength(parser.getAttributeValue(null, "width")) ?: 0f
                            val h = parseLength(parser.getAttributeValue(null, "height")) ?: 0f
                            if (w > 0f && h > 0f) {
                                val sub = VectorSubpath(
                                    points = listOf(
                                        VectorPoint(x, y),
                                        VectorPoint(x + w, y),
                                        VectorPoint(x + w, y + h),
                                        VectorPoint(x, y + h)
                                    ),
                                    closed = true
                                )
                                rawShapes.add(buildRawShape(parser, "SVG Rect", listOf(sub)))
                            }
                        }
                        "circle" -> {
                            val cx = parseLength(parser.getAttributeValue(null, "cx")) ?: 0f
                            val cy = parseLength(parser.getAttributeValue(null, "cy")) ?: 0f
                            val r = parseLength(parser.getAttributeValue(null, "r")) ?: 0f
                            if (r > 0f) {
                                val k = r * 0.55228475f
                                val sub = VectorSubpath(
                                    points = listOf(
                                        VectorPoint(cx, cy - r, -k, 0f, k, 0f, VectorPointMode.SYMMETRIC),
                                        VectorPoint(cx + r, cy, 0f, -k, 0f, k, VectorPointMode.SYMMETRIC),
                                        VectorPoint(cx, cy + r, k, 0f, -k, 0f, VectorPointMode.SYMMETRIC),
                                        VectorPoint(cx - r, cy, 0f, k, 0f, -k, VectorPointMode.SYMMETRIC)
                                    ),
                                    closed = true
                                )
                                rawShapes.add(buildRawShape(parser, "SVG Circle", listOf(sub)))
                            }
                        }
                        "ellipse" -> {
                            val cx = parseLength(parser.getAttributeValue(null, "cx")) ?: 0f
                            val cy = parseLength(parser.getAttributeValue(null, "cy")) ?: 0f
                            val rx = parseLength(parser.getAttributeValue(null, "rx")) ?: 0f
                            val ry = parseLength(parser.getAttributeValue(null, "ry")) ?: 0f
                            if (rx > 0f && ry > 0f) {
                                val kx = rx * 0.55228475f
                                val ky = ry * 0.55228475f
                                val sub = VectorSubpath(
                                    points = listOf(
                                        VectorPoint(cx, cy - ry, -kx, 0f, kx, 0f, VectorPointMode.SYMMETRIC),
                                        VectorPoint(cx + rx, cy, 0f, -ky, 0f, ky, VectorPointMode.SYMMETRIC),
                                        VectorPoint(cx, cy + ry, kx, 0f, -kx, 0f, VectorPointMode.SYMMETRIC),
                                        VectorPoint(cx - rx, cy, 0f, ky, 0f, -ky, VectorPointMode.SYMMETRIC)
                                    ),
                                    closed = true
                                )
                                rawShapes.add(buildRawShape(parser, "SVG Ellipse", listOf(sub)))
                            }
                        }
                        "polygon", "polyline" -> {
                            val ptsStr = parser.getAttributeValue(null, "points") ?: ""
                            val nums = extractNumbers(ptsStr)
                            val pts = mutableListOf<VectorPoint>()
                            var i = 0
                            while (i + 1 < nums.size) {
                                pts.add(VectorPoint(nums[i], nums[i + 1]))
                                i += 2
                            }
                            if (pts.size >= 2) {
                                val sub = VectorSubpath(points = pts, closed = tag == "polygon")
                                rawShapes.add(buildRawShape(parser, "SVG Polygon", listOf(sub)))
                            }
                        }
                        "line" -> {
                            val x1 = parseLength(parser.getAttributeValue(null, "x1")) ?: 0f
                            val y1 = parseLength(parser.getAttributeValue(null, "y1")) ?: 0f
                            val x2 = parseLength(parser.getAttributeValue(null, "x2")) ?: 0f
                            val y2 = parseLength(parser.getAttributeValue(null, "y2")) ?: 0f
                            val sub = VectorSubpath(
                                points = listOf(VectorPoint(x1, y1), VectorPoint(x2, y2)),
                                closed = false
                            )
                            rawShapes.add(buildRawShape(parser, "SVG Line", listOf(sub)))
                        }
                    }
                }
                event = parser.next()
            }

            require(rawShapes.isNotEmpty()) { "No drawable vector shapes found in SVG" }

            val vbW = viewBox.width().coerceAtLeast(1f)
            val vbH = viewBox.height().coerceAtLeast(1f)
            val vbMin = min(vbW, vbH)

            rawShapes.mapIndexed { idx, raw ->
                val b = raw.rawBounds
                val bw = b.width().coerceAtLeast(1e-3f)
                val bh = b.height().coerceAtLeast(1e-3f)
                val normalizedSubs = raw.pathData.subpaths.map { sub ->
                    sub.copy(
                        points = sub.points.map { p ->
                            VectorPoint(
                                x = ((p.x - b.left) / bw).coerceIn(-0.5f, 1.5f),
                                y = ((p.y - b.top) / bh).coerceIn(-0.5f, 1.5f),
                                mode = p.mode,
                                inDx = (p.inDx / bw).coerceIn(-2f, 2f),
                                inDy = (p.inDy / bh).coerceIn(-2f, 2f),
                                outDx = (p.outDx / bw).coerceIn(-2f, 2f),
                                outDy = (p.outDy / bh).coerceIn(-2f, 2f)
                            )
                        }
                    )
                }

                val centerX = ((b.centerX() - viewBox.left) / vbW).coerceIn(0.05f, 0.95f)
                val centerY = ((b.centerY() - viewBox.top) / vbH).coerceIn(0.05f, 0.95f)
                val widthRatio = ((bw / vbMin) * 0.72f).coerceIn(0.06f, 1.8f)
                val heightRatio = ((bh / vbMin) * 0.72f).coerceIn(0.06f, 1.8f)
                val isOpenLine = normalizedSubs.all { !it.closed }

                ShapeOverlayLayer(
                    id = "shape_${UUID.randomUUID()}",
                    customName = "${raw.name} ${idx + 1}",
                    type = if (isOpenLine) ShapeType.LINE_STRAIGHT else ShapeType.RECTANGLE,
                    x = centerX,
                    y = centerY,
                    widthRatio = widthRatio,
                    heightRatio = heightRatio,
                    fillColor = raw.fillColor,
                    fillOpacity = if (isOpenLine) 0f else raw.fillOpacity,
                    opacity = raw.overallOpacity,
                    strokeColor = raw.strokeColor,
                    strokeWidth = raw.strokeWidth.coerceIn(0f, 36f),
                    strokeOpacity = raw.strokeOpacity,
                    strokeStyle = raw.strokeStyle,
                    vectorPath = VectorPathData(subpaths = normalizedSubs),
                    useCustomVectorPath = true,
                    svgSourceTag = "svg"
                )
            }
        }
    }

    fun exportSvg(
        shapes: List<ShapeOverlayLayer>,
        canvasWidth: Int = 1080,
        canvasHeight: Int = 1080
    ): String {
        val cw = canvasWidth.coerceAtLeast(100)
        val ch = canvasHeight.coerceAtLeast(100)
        val shortSide = min(cw, ch).toFloat()
        val sb = StringBuilder()
        sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n")
        sb.append("<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"$cw\" height=\"$ch\" viewBox=\"0 0 $cw $ch\">\n")

        val defs = StringBuilder()
        val body = StringBuilder()

        shapes.filter { it.isVisible }.forEachIndexed { index, layer ->
            val cx = layer.x * cw
            val cy = layer.y * ch
            val w = (layer.widthRatio * shortSide).coerceAtLeast(8f)
            val h = (layer.heightRatio * shortSide).coerceAtLeast(8f)
            val bounds = RectF(cx - w * 0.5f, cy - h * 0.5f, cx + w * 0.5f, cy + h * 0.5f)
            val vecData = VectorPathEngine.toNormalizedVectorPath(layer)
            val dAttr = buildSvgPathDataString(vecData, bounds)
            if (dAttr.isBlank()) return@forEachIndexed

            val fillAttr: String
            if (layer.type.isLine || layer.fillOpacity <= 0.01f) {
                fillAttr = "none"
            } else if (layer.useGradient) {
                val gradId = "grad_fill_$index"
                defs.append(buildGradientDef(gradId, layer.gradient))
                fillAttr = "url(#$gradId)"
            } else {
                fillAttr = colorToHexRgb(layer.fillColor)
            }

            val strokeAttr: String
            if (layer.strokeWidth <= 0.1f && !layer.type.isLine) {
                strokeAttr = "none"
            } else if (layer.strokeUseGradient) {
                val sGradId = "grad_stroke_$index"
                defs.append(buildGradientDef(sGradId, layer.strokeGradient))
                strokeAttr = "url(#$sGradId)"
            } else if (layer.type.isLine && layer.useGradient) {
                val lGradId = "grad_line_$index"
                defs.append(buildGradientDef(lGradId, layer.gradient))
                strokeAttr = "url(#$lGradId)"
            } else if (layer.type.isLine) {
                strokeAttr = colorToHexRgb(layer.fillColor)
            } else {
                strokeAttr = colorToHexRgb(layer.strokeColor)
            }

            val effStrokeW = if (layer.type.isLine) max(layer.strokeWidth, 4f) else layer.strokeWidth
            val dashAttr = when (layer.strokeStyle) {
                StrokeStyleMode.SOLID -> ""
                StrokeStyleMode.DASHED -> " stroke-dasharray=\"${fmt(effStrokeW * 3.2f)} ${fmt(effStrokeW * 2.0f)}\""
                StrokeStyleMode.DOTTED -> " stroke-dasharray=\"${fmt(effStrokeW * 0.9f)} ${fmt(effStrokeW * 1.9f)}\" stroke-linecap=\"round\""
            }
            val rotAttr = if (abs(layer.rotationDegrees) > 0.05f) {
                " transform=\"rotate(${fmt(layer.rotationDegrees)} ${fmt(cx)} ${fmt(cy)})\""
            } else ""

            val fillOpacity = (Color.alpha(layer.fillColor) / 255f) * layer.fillOpacity
            val strokeOpacity = (Color.alpha(layer.strokeColor) / 255f) * layer.strokeOpacity

            body.append("  <path d=\"$dAttr\" fill=\"$fillAttr\" fill-opacity=\"${fmt(fillOpacity)}\" ")
            body.append("stroke=\"$strokeAttr\" stroke-width=\"${fmt(effStrokeW)}\" stroke-opacity=\"${fmt(strokeOpacity)}\"")
            body.append(" opacity=\"${fmt(layer.opacity)}\"$dashAttr$rotAttr />\n")
        }

        if (defs.isNotEmpty()) {
            sb.append("  <defs>\n").append(defs).append("  </defs>\n")
        }
        sb.append(body)
        sb.append("</svg>\n")
        return sb.toString()
    }

    private fun buildGradientDef(id: String, cfg: TextGradientConfig): String {
        val colors = cfg.normalizedColors()
        val stops = cfg.normalizedStops(colors.size)
        val sb = StringBuilder()
        if (cfg.effectiveGradientType() == GradientType.RADIAL) {
            sb.append("    <radialGradient id=\"$id\" cx=\"${fmt(cfg.centerX * 100f)}%\" cy=\"${fmt(cfg.centerY * 100f)}%\" r=\"65%\">\n")
        } else {
            val rad = cfg.angleDegrees * PI / 180.0
            val dx = (cos(rad) * 50.0).toFloat()
            val dy = (sin(rad) * 50.0).toFloat()
            sb.append("    <linearGradient id=\"$id\" x1=\"${fmt(50f - dx)}%\" y1=\"${fmt(50f - dy)}%\" x2=\"${fmt(50f + dx)}%\" y2=\"${fmt(50f + dy)}%\">\n")
        }
        colors.forEachIndexed { idx, col ->
            val offset = stops?.getOrNull(idx) ?: (idx.toFloat() / max(1, colors.size - 1))
            val op = Color.alpha(col) / 255f
            sb.append("      <stop offset=\"${fmt(offset * 100f)}%\" stop-color=\"${colorToHexRgb(col)}\" stop-opacity=\"${fmt(op)}\" />\n")
        }
        if (cfg.effectiveGradientType() == GradientType.RADIAL) {
            sb.append("    </radialGradient>\n")
        } else {
            sb.append("    </linearGradient>\n")
        }
        return sb.toString()
    }

    private fun buildSvgPathDataString(data: VectorPathData, bounds: RectF): String {
        val w = bounds.width().coerceAtLeast(1f)
        val h = bounds.height().coerceAtLeast(1f)
        val l = bounds.left
        val t = bounds.top
        val sb = StringBuilder()

        data.subpaths.forEach { sub ->
            val pts = sub.points
            if (pts.isEmpty()) return@forEach
            val first = pts.first()
            sb.append("M ").append(fmt(l + first.x * w)).append(' ').append(fmt(t + first.y * h)).append(' ')
            for (i in 1 until pts.size) {
                appendSvgSegment(sb, pts[i - 1], pts[i], l, t, w, h)
            }
            if (sub.closed) {
                if (pts.size >= 2) {
                    val last = pts.last()
                    val hasCurve = abs(last.outDx) > 1e-4f || abs(last.outDy) > 1e-4f ||
                        abs(first.inDx) > 1e-4f || abs(first.inDy) > 1e-4f
                    if (hasCurve) {
                        appendSvgSegment(sb, last, first, l, t, w, h)
                    }
                }
                sb.append("Z ")
            }
        }
        return sb.toString().trim()
    }

    private fun appendSvgSegment(
        sb: StringBuilder,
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
            sb.append("C ")
                .append(fmt(l + (p0.x + p0.outDx) * w)).append(' ')
                .append(fmt(t + (p0.y + p0.outDy) * h)).append(' ')
                .append(fmt(l + (p1.x + p1.inDx) * w)).append(' ')
                .append(fmt(t + (p1.y + p1.inDy) * h)).append(' ')
                .append(fmt(l + p1.x * w)).append(' ')
                .append(fmt(t + p1.y * h)).append(' ')
        } else {
            sb.append("L ").append(fmt(l + p1.x * w)).append(' ').append(fmt(t + p1.y * h)).append(' ')
        }
    }

    private fun buildRawShape(
        parser: XmlPullParser,
        name: String,
        subpaths: List<VectorSubpath>
    ): RawSvgShape {
        val styleAttr = parser.getAttributeValue(null, "style") ?: ""
        val fillStr = extractStyleOrAttr(parser, styleAttr, "fill")
        val strokeStr = extractStyleOrAttr(parser, styleAttr, "stroke")
        val fillOpStr = extractStyleOrAttr(parser, styleAttr, "fill-opacity")
        val strokeOpStr = extractStyleOrAttr(parser, styleAttr, "stroke-opacity")
        val opacityStr = extractStyleOrAttr(parser, styleAttr, "opacity")
        val strokeWStr = extractStyleOrAttr(parser, styleAttr, "stroke-width")
        val dashStr = extractStyleOrAttr(parser, styleAttr, "stroke-dasharray")

        val hasFillNone = fillStr.equals("none", ignoreCase = true) || fillStr.equals("transparent", ignoreCase = true)
        val fillColor = if (hasFillNone) Color.TRANSPARENT else parseSvgColor(fillStr, 0xFF38BDF8.toInt())
        val fillOpacity = if (hasFillNone) 0f else (fillOpStr?.toFloatOrNull() ?: 1f).coerceIn(0f, 1f)
        val hasStroke = !strokeStr.isNullOrBlank() && !strokeStr.equals("none", ignoreCase = true)
        val strokeColor = if (hasStroke) parseSvgColor(strokeStr, Color.WHITE) else Color.WHITE
        val strokeWidth = if (hasStroke) (parseLength(strokeWStr) ?: 2f) else 0f
        val strokeOpacity = (strokeOpStr?.toFloatOrNull() ?: 1f).coerceIn(0f, 1f)
        val overallOpacity = (opacityStr?.toFloatOrNull() ?: 1f).coerceIn(0.05f, 1f)
        val strokeStyle = when {
            dashStr.isNullOrBlank() || dashStr.equals("none", ignoreCase = true) -> StrokeStyleMode.SOLID
            else -> {
                val nums = extractNumbers(dashStr)
                if (nums.isNotEmpty() && nums[0] <= max(strokeWidth, 2f) * 1.4f) StrokeStyleMode.DOTTED else StrokeStyleMode.DASHED
            }
        }

        var minX = Float.POSITIVE_INFINITY
        var minY = Float.POSITIVE_INFINITY
        var maxX = Float.NEGATIVE_INFINITY
        var maxY = Float.NEGATIVE_INFINITY
        subpaths.forEach { sub ->
            sub.points.forEach { p ->
                minX = min(minX, p.x)
                minY = min(minY, p.y)
                maxX = max(maxX, p.x)
                maxY = max(maxY, p.y)
            }
        }
        if (!minX.isFinite()) {
            minX = 0f; minY = 0f; maxX = 1f; maxY = 1f
        }
        return RawSvgShape(
            name = name,
            pathData = VectorPathData(subpaths),
            rawBounds = RectF(minX, minY, max(maxX, minX + 1f), max(maxY, minY + 1f)),
            fillColor = fillColor,
            fillOpacity = fillOpacity,
            strokeColor = strokeColor,
            strokeWidth = strokeWidth,
            strokeOpacity = strokeOpacity,
            strokeStyle = strokeStyle,
            overallOpacity = overallOpacity
        )
    }

    private fun extractStyleOrAttr(parser: XmlPullParser, styleAttr: String, key: String): String? {
        if (styleAttr.isNotBlank()) {
            styleAttr.split(";").forEach { decl ->
                val parts = decl.split(":")
                if (parts.size == 2 && parts[0].trim().equals(key, ignoreCase = true)) {
                    return parts[1].trim()
                }
            }
        }
        return parser.getAttributeValue(null, key)
    }

    internal fun parsePathAttribute(d: String): List<VectorSubpath> {
        val tokens = tokenizePath(d)
        val subpaths = mutableListOf<VectorSubpath>()
        var currentPoints = mutableListOf<VectorPoint>()
        var curX = 0f
        var curY = 0f
        var startX = 0f
        var startY = 0f
        var lastCtrlX = 0f
        var lastCtrlY = 0f
        var lastCmd = ' '
        var idx = 0

        fun finishSubpath(closed: Boolean) {
            if (currentPoints.isNotEmpty()) {
                val clean = if (closed && currentPoints.size >= 2 &&
                    abs(currentPoints.last().x - currentPoints.first().x) < 1e-3f &&
                    abs(currentPoints.last().y - currentPoints.first().y) < 1e-3f
                ) {
                    val last = currentPoints.last()
                    val first = currentPoints.first()
                    currentPoints[0] = first.copy(inDx = last.inDx, inDy = last.inDy)
                    currentPoints.dropLast(1)
                } else {
                    currentPoints
                }
                subpaths.add(VectorSubpath(clean, closed))
                currentPoints = mutableListOf()
            }
        }

        fun hasNum(): Boolean = idx < tokens.size && tokens[idx].toFloatOrNull() != null
        fun nextNum(): Float = tokens[idx++].toFloat()

        while (idx < tokens.size) {
            val tok = tokens[idx]
            val cmd: Char
            if (tok.length == 1 && tok[0].isLetter()) {
                cmd = tok[0]
                idx++
            } else {
                cmd = when (lastCmd) {
                    'M' -> 'L'
                    'm' -> 'l'
                    else -> lastCmd
                }
            }
            if (cmd == ' ') break

            when (cmd) {
                'M', 'm' -> {
                    finishSubpath(closed = false)
                    var firstInMove = true
                    while (hasNum()) {
                        val x = nextNum() + if (cmd == 'm') curX else 0f
                        val y = if (hasNum()) nextNum() + if (cmd == 'm') curY else 0f else curY
                        if (firstInMove) {
                            curX = x; curY = y; startX = x; startY = y
                            currentPoints.add(VectorPoint(curX, curY))
                            firstInMove = false
                        } else {
                            curX = x; curY = y
                            currentPoints.add(VectorPoint(curX, curY))
                        }
                    }
                    lastCmd = cmd
                }
                'L', 'l' -> {
                    while (hasNum()) {
                        val x = nextNum() + if (cmd == 'l') curX else 0f
                        val y = if (hasNum()) nextNum() + if (cmd == 'l') curY else 0f else curY
                        curX = x; curY = y
                        currentPoints.add(VectorPoint(curX, curY))
                    }
                    lastCmd = cmd
                }
                'H', 'h' -> {
                    while (hasNum()) {
                        val x = nextNum() + if (cmd == 'h') curX else 0f
                        curX = x
                        currentPoints.add(VectorPoint(curX, curY))
                    }
                    lastCmd = cmd
                }
                'V', 'v' -> {
                    while (hasNum()) {
                        val y = nextNum() + if (cmd == 'v') curY else 0f
                        curY = y
                        currentPoints.add(VectorPoint(curX, curY))
                    }
                    lastCmd = cmd
                }
                'C', 'c' -> {
                    while (hasNum()) {
                        val relX = if (cmd == 'c') curX else 0f
                        val relY = if (cmd == 'c') curY else 0f
                        val c1x = nextNum() + relX
                        val c1y = if (hasNum()) nextNum() + relY else curY
                        val c2x = if (hasNum()) nextNum() + relX else c1x
                        val c2y = if (hasNum()) nextNum() + relY else c1y
                        val x = if (hasNum()) nextNum() + relX else c2x
                        val y = if (hasNum()) nextNum() + relY else c2y

                        if (currentPoints.isNotEmpty()) {
                            val prev = currentPoints.last()
                            currentPoints[currentPoints.lastIndex] = prev.copy(
                                mode = VectorPointMode.SMOOTH,
                                outDx = c1x - prev.x,
                                outDy = c1y - prev.y
                            )
                        } else {
                            currentPoints.add(VectorPoint(curX, curY, 0f, 0f, c1x - curX, c1y - curY, VectorPointMode.SMOOTH))
                        }
                        currentPoints.add(
                            VectorPoint(
                                x = x,
                                y = y,
                                mode = VectorPointMode.SMOOTH,
                                inDx = c2x - x,
                                inDy = c2y - y
                            )
                        )
                        lastCtrlX = c2x
                        lastCtrlY = c2y
                        curX = x
                        curY = y
                    }
                    lastCmd = cmd
                }
                'S', 's' -> {
                    while (hasNum()) {
                        val relX = if (cmd == 's') curX else 0f
                        val relY = if (cmd == 's') curY else 0f
                        val c1x = if (lastCmd in listOf('C', 'c', 'S', 's')) 2f * curX - lastCtrlX else curX
                        val c1y = if (lastCmd in listOf('C', 'c', 'S', 's')) 2f * curY - lastCtrlY else curY
                        val c2x = nextNum() + relX
                        val c2y = if (hasNum()) nextNum() + relY else curY
                        val x = if (hasNum()) nextNum() + relX else c2x
                        val y = if (hasNum()) nextNum() + relY else c2y
                        if (currentPoints.isNotEmpty()) {
                            val prev = currentPoints.last()
                            currentPoints[currentPoints.lastIndex] = prev.copy(
                                mode = VectorPointMode.SMOOTH,
                                outDx = c1x - prev.x,
                                outDy = c1y - prev.y
                            )
                        }
                        currentPoints.add(VectorPoint(x, y, c2x - x, c2y - y, mode = VectorPointMode.SMOOTH))
                        lastCtrlX = c2x; lastCtrlY = c2y; curX = x; curY = y
                    }
                    lastCmd = cmd
                }
                'Q', 'q' -> {
                    while (hasNum()) {
                        val relX = if (cmd == 'q') curX else 0f
                        val relY = if (cmd == 'q') curY else 0f
                        val qx = nextNum() + relX
                        val qy = if (hasNum()) nextNum() + relY else curY
                        val x = if (hasNum()) nextNum() + relX else qx
                        val y = if (hasNum()) nextNum() + relY else qy
                        val c1x = curX + (2f / 3f) * (qx - curX)
                        val c1y = curY + (2f / 3f) * (qy - curY)
                        val c2x = x + (2f / 3f) * (qx - x)
                        val c2y = y + (2f / 3f) * (qy - y)
                        if (currentPoints.isNotEmpty()) {
                            val prev = currentPoints.last()
                            currentPoints[currentPoints.lastIndex] = prev.copy(
                                mode = VectorPointMode.SMOOTH,
                                outDx = c1x - prev.x,
                                outDy = c1y - prev.y
                            )
                        }
                        currentPoints.add(VectorPoint(x, y, c2x - x, c2y - y, mode = VectorPointMode.SMOOTH))
                        lastCtrlX = qx; lastCtrlY = qy; curX = x; curY = y
                    }
                    lastCmd = cmd
                }
                'T', 't' -> {
                    while (hasNum()) {
                        val relX = if (cmd == 't') curX else 0f
                        val relY = if (cmd == 't') curY else 0f
                        val qx = if (lastCmd in listOf('Q', 'q', 'T', 't')) 2f * curX - lastCtrlX else curX
                        val qy = if (lastCmd in listOf('Q', 'q', 'T', 't')) 2f * curY - lastCtrlY else curY
                        val x = nextNum() + relX
                        val y = if (hasNum()) nextNum() + relY else curY
                        val c1x = curX + (2f / 3f) * (qx - curX)
                        val c1y = curY + (2f / 3f) * (qy - curY)
                        val c2x = x + (2f / 3f) * (qx - x)
                        val c2y = y + (2f / 3f) * (qy - y)
                        if (currentPoints.isNotEmpty()) {
                            val prev = currentPoints.last()
                            currentPoints[currentPoints.lastIndex] = prev.copy(
                                mode = VectorPointMode.SMOOTH,
                                outDx = c1x - prev.x,
                                outDy = c1y - prev.y
                            )
                        }
                        currentPoints.add(VectorPoint(x, y, c2x - x, c2y - y, mode = VectorPointMode.SMOOTH))
                        lastCtrlX = qx; lastCtrlY = qy; curX = x; curY = y
                    }
                    lastCmd = cmd
                }
                'A', 'a' -> {
                    while (hasNum()) {
                        val rx = nextNum()
                        val ry = if (hasNum()) nextNum() else rx
                        val xRot = if (hasNum()) nextNum() else 0f
                        val largeArc = if (hasNum()) nextNum() != 0f else false
                        val sweep = if (hasNum()) nextNum() != 0f else false
                        val relX = if (cmd == 'a') curX else 0f
                        val relY = if (cmd == 'a') curY else 0f
                        val x = if (hasNum()) nextNum() + relX else curX
                        val y = if (hasNum()) nextNum() + relY else curY
                        val arcPts = approximateArcPoints(curX, curY, rx, ry, xRot, largeArc, sweep, x, y)
                        currentPoints.addAll(arcPts)
                        curX = x; curY = y
                    }
                    lastCmd = cmd
                }
                'Z', 'z' -> {
                    finishSubpath(closed = true)
                    curX = startX
                    curY = startY
                    lastCmd = cmd
                }
                else -> idx++
            }
        }
        finishSubpath(closed = false)
        return subpaths
    }

    private fun approximateArcPoints(
        x0: Float,
        y0: Float,
        rxIn: Float,
        ryIn: Float,
        angleDeg: Float,
        largeArc: Boolean,
        sweep: Boolean,
        x: Float,
        y: Float
    ): List<VectorPoint> {
        if (rxIn <= 1e-4f || ryIn <= 1e-4f) return listOf(VectorPoint(x, y))
        val dx2 = (x0 - x) / 2.0
        val dy2 = (y0 - y) / 2.0
        val rad = Math.toRadians((angleDeg % 360f).toDouble())
        val cosA = cos(rad)
        val sinA = sin(rad)
        val x1 = cosA * dx2 + sinA * dy2
        val y1 = -sinA * dx2 + cosA * dy2
        var rx = abs(rxIn.toDouble())
        var ry = abs(ryIn.toDouble())
        val check = (x1 * x1) / (rx * rx) + (y1 * y1) / (ry * ry)
        if (check > 1.0) {
            val s = sqrt(check)
            rx *= s
            ry *= s
        }
        val sign = if (largeArc == sweep) -1.0 else 1.0
        val sq = max(0.0, ((rx * rx * ry * ry - rx * rx * y1 * y1 - ry * ry * x1 * x1) / (rx * rx * y1 * y1 + ry * ry * x1 * x1)))
        val coef = sign * sqrt(sq)
        val cx1 = coef * ((rx * y1) / ry)
        val cy1 = coef * (-(ry * x1) / rx)
        val cx = (x0 + x) / 2.0 + cosA * cx1 - sinA * cy1
        val cy = (y0 + y) / 2.0 + sinA * cx1 + cosA * cy1
        val ux = (x1 - cx1) / rx
        val uy = (y1 - cy1) / ry
        val vx = (-x1 - cx1) / rx
        val vy = (-y1 - cy1) / ry
        val startAngle = kotlin.math.atan2(uy, ux)
        val dot = (ux * vx + uy * vy) / (sqrt(ux * ux + uy * uy) * sqrt(vx * vx + vy * vy))
        var dTheta = acos(dot.coerceIn(-1.0, 1.0))
        if (ux * vy - uy * vx < 0) dTheta = -dTheta
        if (!sweep && dTheta > 0) dTheta -= 2 * PI
        if (sweep && dTheta < 0) dTheta += 2 * PI
        val steps = max(4, ceil(abs(dTheta) / (PI / 6.0)).toInt())
        val out = mutableListOf<VectorPoint>()
        for (i in 1..steps) {
            val th = startAngle + dTheta * (i.toDouble() / steps)
            val px = cx + cosA * rx * cos(th) - sinA * ry * sin(th)
            val py = cy + sinA * rx * cos(th) + cosA * ry * sin(th)
            out.add(VectorPoint(px.toFloat(), py.toFloat()))
        }
        return out
    }

    private fun tokenizePath(d: String): List<String> {
        val tokens = mutableListOf<String>()
        val sb = StringBuilder()
        var i = 0
        while (i < d.length) {
            val ch = d[i]
            when {
                ch.isLetter() && ch != 'e' && ch != 'E' -> {
                    if (sb.isNotEmpty()) { tokens.add(sb.toString()); sb.clear() }
                    tokens.add(ch.toString())
                }
                ch == ',' || ch.isWhitespace() -> {
                    if (sb.isNotEmpty()) { tokens.add(sb.toString()); sb.clear() }
                }
                ch == '-' || ch == '+' -> {
                    val prevIsExp = sb.isNotEmpty() && (sb.last() == 'e' || sb.last() == 'E')
                    if (!prevIsExp && sb.isNotEmpty()) {
                        tokens.add(sb.toString()); sb.clear()
                    }
                    sb.append(ch)
                }
                ch == '.' && sb.contains('.') -> {
                    tokens.add(sb.toString()); sb.clear()
                    sb.append(ch)
                }
                else -> sb.append(ch)
            }
            i++
        }
        if (sb.isNotEmpty()) tokens.add(sb.toString())
        return tokens
    }

    private fun extractNumbers(raw: String): List<Float> {
        val list = mutableListOf<Float>()
        Regex("-?\\d*\\.?\\d+(?:[eE][+-]?\\d+)?").findAll(raw).forEach { m ->
            m.value.toFloatOrNull()?.let { list.add(it) }
        }
        return list
    }

    private fun parseLength(raw: String?): Float? {
        if (raw.isNullOrBlank()) return null
        return Regex("-?\\d*\\.?\\d+").find(raw)?.value?.toFloatOrNull()
    }

    private fun parseSvgColor(raw: String?, fallback: Int): Int {
        val s = raw?.trim()?.lowercase(Locale.US) ?: return fallback
        return when (s) {
            "", "currentcolor" -> fallback
            "black" -> Color.BLACK
            "white" -> Color.WHITE
            "red" -> Color.RED
            "green" -> Color.GREEN
            "blue" -> Color.BLUE
            "yellow" -> Color.YELLOW
            "cyan" -> Color.CYAN
            "magenta" -> Color.MAGENTA
            "gray", "grey" -> Color.GRAY
            "orange" -> 0xFFFF9800.toInt()
            "purple" -> 0xFF9C27B0.toInt()
            "pink" -> 0xFFE91E63.toInt()
            else -> runCatching {
                if (s.startsWith("#") && s.length == 4) {
                    val r = s[1].toString().repeat(2)
                    val g = s[2].toString().repeat(2)
                    val b = s[3].toString().repeat(2)
                    Color.parseColor("#$r$g$b")
                } else if (s.startsWith("rgb(")) {
                    val nums = extractNumbers(s)
                    if (nums.size >= 3) Color.rgb(nums[0].toInt().coerceIn(0, 255), nums[1].toInt().coerceIn(0, 255), nums[2].toInt().coerceIn(0, 255))
                    else fallback
                } else {
                    Color.parseColor(s)
                }
            }.getOrDefault(fallback)
        }
    }

    private fun colorToHexRgb(color: Int): String {
        return String.format(Locale.US, "#%06X", color and 0xFFFFFF)
    }

    private fun fmt(v: Float): String {
        return String.format(Locale.US, "%.2f", v)
    }
}
