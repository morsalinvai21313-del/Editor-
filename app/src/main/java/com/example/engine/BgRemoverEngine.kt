package com.example.engine

import android.graphics.Bitmap
import android.graphics.Color
import kotlin.math.ceil
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

data class BgRemoverParams(
    val sampledX: Int = -1,
    val sampledY: Int = -1,
    val targetColor: Int = Color.WHITE,
    val hasSelectedColor: Boolean = false,
    val tolerance: Float = 24f,
    val threshold: Float = 45f,
    val feather: Float = 18f,
    val edgeSmooth: Float = 25f,
    val opacity: Float = 100f,
    val contiguousMode: Boolean = true,
    val globalColorMode: Boolean = false
)

data class RestoreBrushParams(
    val sizePx: Float = 44f,
    val hardness: Float = 75f,
    val feather: Float = 25f
)

class BgRemoverEngine(sourceBitmap: Bitmap) {

    val width: Int = sourceBitmap.width.coerceAtLeast(1)
    val height: Int = sourceBitmap.height.coerceAtLeast(1)
    private val pixelCount: Int = width * height
    private val lock = Any()

    private val origPixels: IntArray = IntArray(pixelCount)
    private val origAlpha: IntArray = IntArray(pixelCount)
    private var baseAlpha: ByteArray = ByteArray(pixelCount)
    private var renderBuffer: IntArray = IntArray(pixelCount)
    private val bfsQueue: IntArray = IntArray(pixelCount)
    private val visitedMask: ByteArray = ByteArray(pixelCount)
    private val dilatedMask: ByteArray = ByteArray(pixelCount)

    private val undoStack = ArrayDeque<ByteArray>()
    private val redoStack = ArrayDeque<ByteArray>()
    private var activeRestoreSnapshot: ByteArray? = null

    init {
        val safeBmp = if (sourceBitmap.config == Bitmap.Config.ARGB_8888 && !sourceBitmap.isRecycled) {
            sourceBitmap
        } else {
            sourceBitmap.copy(Bitmap.Config.ARGB_8888, false)
        }
        safeBmp.getPixels(origPixels, 0, width, 0, 0, width, height)
        if (safeBmp !== sourceBitmap && !safeBmp.isRecycled) {
            safeBmp.recycle()
        }
        for (i in 0 until pixelCount) {
            val a = (origPixels[i] ushr 24) and 0xFF
            origAlpha[i] = a
            baseAlpha[i] = a.toByte()
        }
    }

    fun canUndo(): Boolean = synchronized(lock) { undoStack.isNotEmpty() }

    fun canRedo(): Boolean = synchronized(lock) { redoStack.isNotEmpty() }

    fun sampleColorAt(px: Int, py: Int): Int = synchronized(lock) {
        val cx = px.coerceIn(0, width - 1)
        val cy = py.coerceIn(0, height - 1)
        val idx = cy * width + cx
        val rgb = origPixels[idx] and 0x00FFFFFF
        (0xFF shl 24) or rgb
    }

    fun computePreviewAlpha(
        params: BgRemoverParams,
        isCancelled: () -> Boolean = { false }
    ): ByteArray = synchronized(lock) {
        if (!params.hasSelectedColor || isCancelled()) {
            return@synchronized baseAlpha.copyOf()
        }
        val tol = params.tolerance.coerceIn(0f, 100f)
        val featherBand = params.feather.coerceIn(0f, 100f) * 0.45f
        val maxSearchDist = tol + featherBand
        val thresholdRatio = (params.threshold.coerceIn(0f, 100f) / 100f)
        val coreDist = tol * thresholdRatio
        val opacityFactor = (params.opacity.coerceIn(0f, 100f) / 100f)
        if (opacityFactor <= 0.001f) {
            return@synchronized baseAlpha.copyOf()
        }

        val tr = Color.red(params.targetColor)
        val tg = Color.green(params.targetColor)
        val tb = Color.blue(params.targetColor)

        val useContiguous = params.contiguousMode &&
            params.sampledX in 0 until width &&
            params.sampledY in 0 until height
        val useGlobal = params.globalColorMode || !useContiguous

        visitedMask.fill(0)

        if (useContiguous) {
            val seedIdx = params.sampledY * width + params.sampledX
            val seedA = baseAlpha[seedIdx].toInt() and 0xFF
            if (seedA <= 0 && !useGlobal) {
                return@synchronized baseAlpha.copyOf()
            }
            if (seedA > 0) {
                var head = 0
                var tail = 0
                bfsQueue[tail++] = seedIdx
                visitedMask[seedIdx] = 1

                while (head < tail) {
                    if ((head and 0x7FF) == 0 && isCancelled()) {
                        return@synchronized baseAlpha.copyOf()
                    }
                    val idx = bfsQueue[head++]
                    val x = idx % width
                    val y = idx / width

                    if (x > 0) {
                        val n = idx - 1
                        if (visitedMask[n] == 0.toByte() && (baseAlpha[n].toInt() and 0xFF) > 0 &&
                            perceptualColorDistance(origPixels[n], tr, tg, tb) <= tol
                        ) {
                            visitedMask[n] = 1
                            if (tail < pixelCount) bfsQueue[tail++] = n
                        }
                    }
                    if (x + 1 < width) {
                        val n = idx + 1
                        if (visitedMask[n] == 0.toByte() && (baseAlpha[n].toInt() and 0xFF) > 0 &&
                            perceptualColorDistance(origPixels[n], tr, tg, tb) <= tol
                        ) {
                            visitedMask[n] = 1
                            if (tail < pixelCount) bfsQueue[tail++] = n
                        }
                    }
                    if (y > 0) {
                        val n = idx - width
                        if (visitedMask[n] == 0.toByte() && (baseAlpha[n].toInt() and 0xFF) > 0 &&
                            perceptualColorDistance(origPixels[n], tr, tg, tb) <= tol
                        ) {
                            visitedMask[n] = 1
                            if (tail < pixelCount) bfsQueue[tail++] = n
                        }
                    }
                    if (y + 1 < height) {
                        val n = idx + width
                        if (visitedMask[n] == 0.toByte() && (baseAlpha[n].toInt() and 0xFF) > 0 &&
                            perceptualColorDistance(origPixels[n], tr, tg, tb) <= tol
                        ) {
                            visitedMask[n] = 1
                            if (tail < pixelCount) bfsQueue[tail++] = n
                        }
                    }
                }
            }

            if (featherBand > 0.5f && !useGlobal) {
                val dilateSteps = ceil((params.feather / 25f).toDouble()).toInt().coerceIn(1, 4)
                repeat(dilateSteps) {
                    if (isCancelled()) return@synchronized baseAlpha.copyOf()
                    System.arraycopy(visitedMask, 0, dilatedMask, 0, pixelCount)
                    for (y in 0 until height) {
                        val rowOffset = y * width
                        for (x in 0 until width) {
                            val idx = rowOffset + x
                            if (visitedMask[idx] != 0.toByte()) continue
                            val hasVisitedNeighbor =
                                (x > 0 && visitedMask[idx - 1] != 0.toByte()) ||
                                    (x + 1 < width && visitedMask[idx + 1] != 0.toByte()) ||
                                    (y > 0 && visitedMask[idx - width] != 0.toByte()) ||
                                    (y + 1 < height && visitedMask[idx + width] != 0.toByte())
                            if (hasVisitedNeighbor) {
                                val dist = perceptualColorDistance(origPixels[idx], tr, tg, tb)
                                if (dist <= maxSearchDist) {
                                    dilatedMask[idx] = 1
                                }
                            }
                        }
                    }
                    System.arraycopy(dilatedMask, 0, visitedMask, 0, pixelCount)
                }
            }
        }

        if (isCancelled()) return@synchronized baseAlpha.copyOf()

        val outAlpha = baseAlpha.copyOf()
        val rampSpan = (maxSearchDist - coreDist).coerceAtLeast(0.01f)

        for (i in 0 until pixelCount) {
            if ((i and 0xFFF) == 0 && isCancelled()) {
                return@synchronized baseAlpha.copyOf()
            }
            val curA = baseAlpha[i].toInt() and 0xFF
            if (curA == 0) continue

            val dist = perceptualColorDistance(origPixels[i], tr, tg, tb)
            val matchesGlobal = useGlobal && dist <= maxSearchDist
            val matchesContiguous = useContiguous && visitedMask[i] != 0.toByte() && dist <= maxSearchDist
            if (!matchesGlobal && !matchesContiguous) continue

            val removalRatio = when {
                dist <= coreDist -> 1f
                dist >= maxSearchDist -> 0f
                else -> {
                    val t = ((dist - coreDist) / rampSpan).coerceIn(0f, 1f)
                    // Smoothstep falloff
                    1f - (t * t * (3f - 2f * t))
                }
            }
            val effCut = (removalRatio * opacityFactor).coerceIn(0f, 1f)
            val nextA = (curA * (1f - effCut)).roundToInt().coerceIn(0, 255)
            outAlpha[i] = nextA.toByte()
        }

        if (params.edgeSmooth > 1f && !isCancelled()) {
            applyEdgeSmoothing(outAlpha, baseAlpha, (params.edgeSmooth / 100f) * 0.85f)
        }

        outAlpha
    }

    fun commitColorRemoval(params: BgRemoverParams): Boolean = synchronized(lock) {
        if (!params.hasSelectedColor) return@synchronized false
        val next = computePreviewAlpha(params)
        if (next.contentEquals(baseAlpha)) return@synchronized false
        pushUndoState(baseAlpha.copyOf())
        baseAlpha = next
        true
    }

    fun beginRestoreStroke() = synchronized(lock) {
        activeRestoreSnapshot = baseAlpha.copyOf()
    }

    fun paintRestoreDab(
        fromX: Float,
        fromY: Float,
        toX: Float,
        toY: Float,
        brush: RestoreBrushParams
    ): Boolean = synchronized(lock) {
        val radius = (brush.sizePx * 0.5f).coerceIn(2f, max(width, height).toFloat())
        val distTotal = hypot((toX - fromX).toDouble(), (toY - fromY).toDouble()).toFloat()
        val stepPx = max(1f, radius * 0.30f)
        val steps = max(1, ceil((distTotal / stepPx).toDouble()).toInt())

        val hardFrac = (brush.hardness / 100f).coerceIn(0.05f, 0.98f)
        val featherScale = 1f - (brush.feather / 100f).coerceIn(0f, 1f) * 0.55f
        val innerRadiusRatio = (hardFrac * featherScale).coerceIn(0.02f, 0.96f)

        var anyChanged = false
        for (s in 0..steps) {
            val t = if (steps == 0) 0f else s.toFloat() / steps.toFloat()
            val cx = fromX + (toX - fromX) * t
            val cy = fromY + (toY - fromY) * t

            val minX = (cx - radius).toInt().coerceIn(0, width - 1)
            val maxX = ceil((cx + radius).toDouble()).toInt().coerceIn(0, width - 1)
            val minY = (cy - radius).toInt().coerceIn(0, height - 1)
            val maxY = ceil((cy + radius).toDouble()).toInt().coerceIn(0, height - 1)

            for (y in minY..maxY) {
                val dy = y - cy
                val rowOff = y * width
                for (x in minX..maxX) {
                    val d = hypot((x - cx).toDouble(), dy.toDouble()).toFloat()
                    if (d > radius) continue
                    val normD = d / radius
                    val strength = if (normD <= innerRadiusRatio) {
                        1f
                    } else {
                        val f = ((normD - innerRadiusRatio) / (1f - innerRadiusRatio).coerceAtLeast(0.01f)).coerceIn(0f, 1f)
                        1f - (f * f * (3f - 2f * f))
                    }
                    val idx = rowOff + x
                    val curA = baseAlpha[idx].toInt() and 0xFF
                    val targetA = origAlpha[idx]
                    if (curA < targetA) {
                        val nextA = (curA + (targetA - curA) * strength).roundToInt().coerceIn(curA, targetA)
                        if (nextA != curA) {
                            baseAlpha[idx] = nextA.toByte()
                            anyChanged = true
                        }
                    }
                }
            }
        }
        anyChanged
    }

    fun endRestoreStroke(): Boolean = synchronized(lock) {
        val snap = activeRestoreSnapshot ?: return@synchronized false
        activeRestoreSnapshot = null
        if (!snap.contentEquals(baseAlpha)) {
            pushUndoState(snap)
            return@synchronized true
        }
        false
    }

    fun undo(): Boolean = synchronized(lock) {
        if (undoStack.isEmpty()) return@synchronized false
        redoStack.addLast(baseAlpha.copyOf())
        baseAlpha = undoStack.removeLast()
        true
    }

    fun redo(): Boolean = synchronized(lock) {
        if (redoStack.isEmpty()) return@synchronized false
        undoStack.addLast(baseAlpha.copyOf())
        baseAlpha = redoStack.removeLast()
        true
    }

    fun resetAll(): Boolean = synchronized(lock) {
        var changed = false
        for (i in 0 until pixelCount) {
            val oa = origAlpha[i].toByte()
            if (baseAlpha[i] != oa) changed = true
        }
        if (!changed) return@synchronized false
        pushUndoState(baseAlpha.copyOf())
        for (i in 0 until pixelCount) {
            baseAlpha[i] = origAlpha[i].toByte()
        }
        true
    }

    fun renderIntoBitmap(dest: Bitmap, alphaSource: ByteArray? = null) = synchronized(lock) {
        if (dest.isRecycled || dest.width != width || dest.height != height) return@synchronized
        val srcAlpha = alphaSource ?: baseAlpha
        for (i in 0 until pixelCount) {
            val a = srcAlpha[i].toInt() and 0xFF
            val rgb = if (a == 0) 0 else (origPixels[i] and 0x00FFFFFF)
            renderBuffer[i] = (a shl 24) or rgb
        }
        dest.setPixels(renderBuffer, 0, width, 0, 0, width, height)
    }

    fun buildOutputBitmap(alphaSource: ByteArray? = null): Bitmap = synchronized(lock) {
        val out = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        renderIntoBitmap(out, alphaSource)
        out
    }

    fun currentAlphaAt(px: Int, py: Int): Int = synchronized(lock) {
        val cx = px.coerceIn(0, width - 1)
        val cy = py.coerceIn(0, height - 1)
        baseAlpha[cy * width + cx].toInt() and 0xFF
    }

    private fun pushUndoState(snapshot: ByteArray) {
        if (undoStack.size >= MAX_UNDO_STEPS) {
            undoStack.removeFirst()
        }
        undoStack.addLast(snapshot)
        redoStack.clear()
    }

    private fun applyEdgeSmoothing(
        alpha: ByteArray,
        beforeAlpha: ByteArray,
        weight: Float
    ) {
        if (width < 3 || height < 3 || weight <= 0.01f) return
        System.arraycopy(alpha, 0, dilatedMask, 0, pixelCount)
        for (y in 1 until height - 1) {
            val rowOff = y * width
            for (x in 1 until width - 1) {
                val idx = rowOff + x
                val c = dilatedMask[idx].toInt() and 0xFF
                val origC = beforeAlpha[idx].toInt() and 0xFF
                // Smooth only near cutout boundaries to keep interior & hair crisp
                val l = dilatedMask[idx - 1].toInt() and 0xFF
                val r = dilatedMask[idx + 1].toInt() and 0xFF
                val u = dilatedMask[idx - width].toInt() and 0xFF
                val d = dilatedMask[idx + width].toInt() and 0xFF
                val minN = min(min(l, r), min(u, d))
                val maxN = max(max(l, r), max(u, d))
                if (maxN - minN < 12 && c == origC) continue

                val ul = dilatedMask[idx - width - 1].toInt() and 0xFF
                val ur = dilatedMask[idx - width + 1].toInt() and 0xFF
                val dl = dilatedMask[idx + width - 1].toInt() and 0xFF
                val dr = dilatedMask[idx + width + 1].toInt() and 0xFF
                val avg = (c * 4 + (l + r + u + d) * 2 + (ul + ur + dl + dr)) / 16f
                val blended = (c + (avg - c) * weight).roundToInt().coerceIn(0, origC)
                alpha[idx] = blended.toByte()
            }
        }
    }

    private fun perceptualColorDistance(argb: Int, tr: Int, tg: Int, tb: Int): Float {
        val r = (argb ushr 16) and 0xFF
        val g = (argb ushr 8) and 0xFF
        val b = argb and 0xFF
        val dr = r - tr
        val dg = g - tg
        val db = b - tb
        val rMean = (r + tr) * 0.5f
        val d2 = (2f + rMean / 256f) * dr * dr + 4f * dg * dg + (2f + (255f - rMean) / 256f) * db * db
        return (sqrt(d2) / MAX_PERCEPTUAL_DIST) * 100f
    }

    companion object {
        private const val MAX_UNDO_STEPS = 12
        private const val MAX_PERCEPTUAL_DIST = 765f // sqrt(9 * 255^2)
    }
}
