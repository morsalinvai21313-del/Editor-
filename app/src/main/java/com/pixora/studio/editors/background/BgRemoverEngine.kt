package com.pixora.studio.editors.background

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
    val tolerance: Float = 28f,
    val threshold: Float = 50f,
    val feather: Float = 22f,
    val edgeSmooth: Float = 30f,
    val edgeRefinement: Float = 0f,
    val opacity: Float = 100f,
    val contiguousMode: Boolean = true,
    val globalColorMode: Boolean = false,
    val softRemoval: Boolean = true
)

data class RestoreBrushParams(
    val sizePx: Float = 44f,
    val hardness: Float = 75f,
    val feather: Float = 25f,
    val opacity: Float = 100f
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
    private val workBufA: IntArray = IntArray(pixelCount)
    private val workBufB: IntArray = IntArray(pixelCount)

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

    fun findFirstOpaquePixel(): Pair<Int, Int>? = synchronized(lock) {
        for (y in 0 until height) {
            val rowOff = y * width
            for (x in 0 until width) {
                if ((baseAlpha[rowOff + x].toInt() and 0xFF) > 10) {
                    return@synchronized x to y
                }
            }
        }
        null
    }

    fun sampleColorAt(px: Int, py: Int): Int = synchronized(lock) {
        val cx = px.coerceIn(0, width - 1)
        val cy = py.coerceIn(0, height - 1)
        val idx = cy * width + cx
        val rgb = origPixels[idx] and 0x00FFFFFF
        (0xFF shl 24) or rgb
    }

    fun snapshotBaseAlpha(): ByteArray = synchronized(lock) { baseAlpha.copyOf() }

    fun restoreSnapshotSilent(alpha: ByteArray) = synchronized(lock) {
        if (alpha.size == pixelCount) {
            baseAlpha = alpha.copyOf()
        }
    }

    fun replaceCommitFromBaseline(baselineAlpha: ByteArray, params: BgRemoverParams): Boolean = synchronized(lock) {
        if (baselineAlpha.size != pixelCount || !params.hasSelectedColor) return@synchronized false
        val savedBase = baseAlpha
        baseAlpha = baselineAlpha.copyOf()
        val next = computePreviewAlpha(params)
        baseAlpha = next
        if (undoStack.isEmpty()) {
            pushUndoState(baselineAlpha.copyOf())
        }
        !next.contentEquals(savedBase)
    }

    fun rebuildFromRules(rules: List<BgRemoverParams>, pushUndo: Boolean = true): Boolean = synchronized(lock) {
        val prev = baseAlpha.copyOf()
        val rebuilt = ByteArray(pixelCount) { idx -> origAlpha[idx].toByte() }
        if (rules.isEmpty()) {
            baseAlpha = rebuilt
            if (pushUndo && !rebuilt.contentEquals(prev)) {
                pushUndoState(prev)
                return@synchronized true
            }
            return@synchronized !rebuilt.contentEquals(prev)
        }
        baseAlpha = rebuilt
        for (rule in rules) {
            if (!rule.hasSelectedColor) continue
            baseAlpha = computePreviewAlpha(rule)
        }
        val changed = !baseAlpha.contentEquals(prev)
        if (pushUndo && changed) {
            pushUndoState(prev)
        }
        changed
    }

    fun computePreviewAlpha(
        params: BgRemoverParams,
        isCancelled: () -> Boolean = { false }
    ): ByteArray = synchronized(lock) {
        if (!params.hasSelectedColor || isCancelled()) {
            return@synchronized baseAlpha.copyOf()
        }
        val tol = params.tolerance.coerceIn(0f, 100f)
        val thresholdRatio = params.threshold.coerceIn(0f, 100f) / 100f
        val opacityFactor = params.opacity.coerceIn(0f, 100f) / 100f
        if (opacityFactor <= 0.001f) {
            return@synchronized baseAlpha.copyOf()
        }

        // In Soft mode, Threshold governs the transition ramp hardness (low threshold = wide soft ramp).
        // In Hard mode, Threshold shifts the crisp cutoff sensitivity cleanly.
        val maxSearchDist = if (params.softRemoval) {
            val softTail = (1f - thresholdRatio) * (4f + tol * 0.45f) + (params.feather.coerceIn(0f, 100f) * 0.25f)
            (tol + softTail).coerceIn(1f, 125f)
        } else {
            (tol * (0.65f + thresholdRatio * 0.55f)).coerceIn(0.5f, 115f)
        }
        val coreDist = if (params.softRemoval) {
            tol * (0.15f + thresholdRatio * 0.85f)
        } else {
            maxSearchDist
        }

        val tr = Color.red(params.targetColor)
        val tg = Color.green(params.targetColor)
        val tb = Color.blue(params.targetColor)

        val useContiguous = params.contiguousMode &&
            params.sampledX in 0 until width &&
            params.sampledY in 0 until height
        val useGlobal = params.globalColorMode || !useContiguous

        visitedMask.fill(0)

        if (useContiguous && !useGlobal) {
            val seedIdx = params.sampledY * width + params.sampledX
            val seedA = baseAlpha[seedIdx].toInt() and 0xFF
            if (seedA <= 0) {
                return@synchronized baseAlpha.copyOf()
            }
            val bfsThreshold = maxSearchDist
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
                        perceptualColorDistance(origPixels[n], tr, tg, tb) <= bfsThreshold
                    ) {
                        visitedMask[n] = 1
                        if (tail < pixelCount) bfsQueue[tail++] = n
                    }
                }
                if (x + 1 < width) {
                    val n = idx + 1
                    if (visitedMask[n] == 0.toByte() && (baseAlpha[n].toInt() and 0xFF) > 0 &&
                        perceptualColorDistance(origPixels[n], tr, tg, tb) <= bfsThreshold
                    ) {
                        visitedMask[n] = 1
                        if (tail < pixelCount) bfsQueue[tail++] = n
                    }
                }
                if (y > 0) {
                    val n = idx - width
                    if (visitedMask[n] == 0.toByte() && (baseAlpha[n].toInt() and 0xFF) > 0 &&
                        perceptualColorDistance(origPixels[n], tr, tg, tb) <= bfsThreshold
                    ) {
                        visitedMask[n] = 1
                        if (tail < pixelCount) bfsQueue[tail++] = n
                    }
                }
                if (y + 1 < height) {
                    val n = idx + width
                    if (visitedMask[n] == 0.toByte() && (baseAlpha[n].toInt() and 0xFF) > 0 &&
                        perceptualColorDistance(origPixels[n], tr, tg, tb) <= bfsThreshold
                    ) {
                        visitedMask[n] = 1
                        if (tail < pixelCount) bfsQueue[tail++] = n
                    }
                }
            }
        }

        if (isCancelled()) return@synchronized baseAlpha.copyOf()

        val outAlpha = baseAlpha.copyOf()
        val rampSpan = (maxSearchDist - coreDist).coerceAtLeast(0.01f)
        var anyRemoved = false

        for (i in 0 until pixelCount) {
            if ((i and 0xFFF) == 0 && isCancelled()) {
                return@synchronized baseAlpha.copyOf()
            }
            val curA = baseAlpha[i].toInt() and 0xFF
            if (curA == 0) continue

            val dist = perceptualColorDistance(origPixels[i], tr, tg, tb)
            val matchesGlobal = useGlobal && dist <= maxSearchDist
            val matchesContiguous = useContiguous && !useGlobal && visitedMask[i] != 0.toByte()
            if (!matchesGlobal && !matchesContiguous) continue

            val removalRatio = if (!params.softRemoval) {
                if (dist <= maxSearchDist) 1f else 0f
            } else {
                when {
                    dist <= coreDist -> 1f
                    dist >= maxSearchDist -> 0f
                    else -> {
                        val t = ((dist - coreDist) / rampSpan).coerceIn(0f, 1f)
                        1f - (t * t * (3f - 2f * t))
                    }
                }
            }
            if (removalRatio > 0f) {
                val effCut = (removalRatio * opacityFactor).coerceIn(0f, 1f)
                val nextA = (curA * (1f - effCut)).roundToInt().coerceIn(0, 255)
                if (nextA < curA) {
                    outAlpha[i] = nextA.toByte()
                    dilatedMask[i] = 1
                    anyRemoved = true
                } else {
                    dilatedMask[i] = 0
                }
            } else {
                dilatedMask[i] = 0
            }
        }

        if (!anyRemoved) {
            dilatedMask.fill(0)
            return@synchronized outAlpha
        }

        // Spatial Feather: fast O(W*H) separable box blur around cutout boundaries
        if (params.feather > 0.5f && !isCancelled()) {
            val maxFeatherRadius = (min(width, height) * 0.045f).roundToInt().coerceIn(3, 22)
            val radius = ((params.feather / 100f) * maxFeatherRadius).roundToInt().coerceAtLeast(1)
            applySpatialBoundaryFeather(outAlpha, baseAlpha, dilatedMask, radius, params.opacity)
        }

        // Edge Refinement: contracts and cleans lingering semi-transparent fringe halos
        if (params.edgeRefinement > 1f && !isCancelled()) {
            val refineStrength = (params.edgeRefinement / 100f).coerceIn(0f, 1f)
            applyEdgeRefinement(outAlpha, baseAlpha, refineStrength)
        }

        // Edge Smooth: multi-pass anisotropic boundary anti-aliasing
        if (params.edgeSmooth > 1f && !isCancelled()) {
            val normSmooth = (params.edgeSmooth / 100f).coerceIn(0f, 1f)
            val passes = (1 + (normSmooth * 2f).roundToInt()).coerceIn(1, 3)
            val weight = (0.35f + normSmooth * 0.6f).coerceIn(0.1f, 0.95f)
            repeat(passes) {
                if (!isCancelled()) {
                    applyEdgeSmoothing(outAlpha, baseAlpha, weight)
                }
            }
        }

        dilatedMask.fill(0)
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
        val steps = if (distTotal < 0.001f) 0 else max(1, ceil((distTotal / stepPx).toDouble()).toInt())

        val hardFrac = (brush.hardness / 100f).coerceIn(0.05f, 0.98f)
        val featherScale = 1f - (brush.feather / 100f).coerceIn(0f, 1f) * 0.55f
        val innerRadiusRatio = (hardFrac * featherScale).coerceIn(0.02f, 0.96f)
        val opacityScale = (brush.opacity / 100f).coerceIn(0.05f, 1f)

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
                    val strength = (if (normD <= innerRadiusRatio) {
                        1f
                    } else {
                        val f = ((normD - innerRadiusRatio) / (1f - innerRadiusRatio).coerceAtLeast(0.01f)).coerceIn(0f, 1f)
                        1f - (f * f * (3f - 2f * f))
                    }) * opacityScale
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

    private fun applySpatialBoundaryFeather(
        alpha: ByteArray,
        beforeAlpha: ByteArray,
        removedFlag: ByteArray,
        radius: Int,
        opacityPct: Float
    ) {
        if (width < 3 || height < 3 || radius < 1) return
        val opFactor = (opacityPct / 100f).coerceIn(0f, 1f)
        // Compute 2-pass sliding-window average of both current alpha and removed-region density
        // so distant untouched opaque pixels are never softened, while cutout edges get smooth halo fade.
        val winSize = radius * 2 + 1

        // Horizontal pass: alpha -> workBufA, removedFlag*255 -> renderBuffer (temp)
        for (y in 0 until height) {
            val rowOff = y * width
            var sumA = 0
            var sumR = 0
            for (k in -radius..radius) {
                val sx = k.coerceIn(0, width - 1)
                val sIdx = rowOff + sx
                sumA += alpha[sIdx].toInt() and 0xFF
                sumR += if (removedFlag[sIdx] != 0.toByte()) 255 else 0
            }
            for (x in 0 until width) {
                val idx = rowOff + x
                workBufA[idx] = sumA / winSize
                renderBuffer[idx] = sumR / winSize
                val outX = (x - radius).coerceIn(0, width - 1)
                val inX = (x + radius + 1).coerceIn(0, width - 1)
                val outIdx = rowOff + outX
                val inIdx = rowOff + inX
                sumA += (alpha[inIdx].toInt() and 0xFF) - (alpha[outIdx].toInt() and 0xFF)
                sumR += (if (removedFlag[inIdx] != 0.toByte()) 255 else 0) - (if (removedFlag[outIdx] != 0.toByte()) 255 else 0)
            }
        }

        // Vertical pass
        for (x in 0 until width) {
            var sumA = 0
            var sumR = 0
            for (k in -radius..radius) {
                val sy = k.coerceIn(0, height - 1)
                val sIdx = sy * width + x
                sumA += workBufA[sIdx]
                sumR += renderBuffer[sIdx]
            }
            for (y in 0 until height) {
                val idx = y * width + x
                val blurredA = sumA / winSize
                val maskDensity = (sumR / winSize) / 255f
                if (maskDensity > 0.01f) {
                    val curA = alpha[idx].toInt() and 0xFF
                    val origA = beforeAlpha[idx].toInt() and 0xFF
                    // Blend blurred edge cleanly using mask proximity (and never raise above baseAlpha)
                    val targetA = (curA + (blurredA - curA) * opFactor * min(1f, maskDensity * 2.2f))
                        .roundToInt()
                        .coerceIn(0, origA)
                    alpha[idx] = targetA.toByte()
                }
                val outY = (y - radius).coerceIn(0, height - 1)
                val inY = (y + radius + 1).coerceIn(0, height - 1)
                val outIdx = outY * width + x
                val inIdx = inY * width + x
                sumA += workBufA[inIdx] - workBufA[outIdx]
                sumR += renderBuffer[inIdx] - renderBuffer[outIdx]
            }
        }
    }

    private fun applyEdgeRefinement(
        alpha: ByteArray,
        beforeAlpha: ByteArray,
        strength: Float
    ) {
        if (width < 3 || height < 3 || strength <= 0.01f) return
        val passes = if (strength >= 0.65f) 2 else 1
        repeat(passes) {
            for (i in 0 until pixelCount) {
                workBufB[i] = alpha[i].toInt() and 0xFF
            }
            for (y in 1 until height - 1) {
                val rowOff = y * width
                for (x in 1 until width - 1) {
                    val idx = rowOff + x
                    val c = workBufB[idx]
                    val origC = beforeAlpha[idx].toInt() and 0xFF
                    if (c == 0) continue
                    val l = workBufB[idx - 1]
                    val r = workBufB[idx + 1]
                    val u = workBufB[idx - width]
                    val d = workBufB[idx + width]
                    val minN = min(min(l, r), min(u, d))
                    if (minN < c) {
                        // Trim anti-aliased fringe halo proportional to refinement strength
                        val refined = (c - (c - minN) * (strength * 0.55f)).roundToInt().coerceIn(0, origC)
                        alpha[idx] = (if (refined < 18 && minN == 0) 0 else refined).toByte()
                    }
                }
            }
        }
    }

    private fun applyEdgeSmoothing(
        alpha: ByteArray,
        beforeAlpha: ByteArray,
        weight: Float
    ) {
        if (width < 3 || height < 3 || weight <= 0.01f) return
        for (i in 0 until pixelCount) {
            workBufB[i] = alpha[i].toInt() and 0xFF
        }
        for (y in 1 until height - 1) {
            val rowOff = y * width
            for (x in 1 until width - 1) {
                val idx = rowOff + x
                val c = workBufB[idx]
                val origC = beforeAlpha[idx].toInt() and 0xFF
                val l = workBufB[idx - 1]
                val r = workBufB[idx + 1]
                val u = workBufB[idx - width]
                val d = workBufB[idx + width]
                val minN = min(min(l, r), min(u, d))
                val maxN = max(max(l, r), max(u, d))
                if (maxN - minN < 8 && c == origC) continue

                val ul = workBufB[idx - width - 1]
                val ur = workBufB[idx - width + 1]
                val dl = workBufB[idx + width - 1]
                val dr = workBufB[idx + width + 1]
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
