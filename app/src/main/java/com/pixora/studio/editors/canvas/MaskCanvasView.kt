package com.pixora.studio.editors.canvas

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import androidx.core.content.ContextCompat
import com.pixora.studio.R
import com.pixora.studio.editors.effects.MaskRenderer
import com.pixora.studio.models.EffectMaskConfig
import com.pixora.studio.models.MaskGradientMode
import com.pixora.studio.models.MaskPoint
import com.pixora.studio.models.MaskStroke
import com.pixora.studio.models.MaskToolMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.launch
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

class MaskCanvasView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private val density = resources.displayMetrics.density
    private val crosshairHitRadiusPx = max(48f * density, 56f)

    private var imageBounds = RectF()
    private var isMaskPaintingMode = false
    private var isCenterPositionMode = false
    private var lockHorizontalCenter = false

    private var maskConfig = EffectMaskConfig()
    private var maskToolMode = MaskToolMode.BRUSH
    private var brushSizeRatio = 0.08f
    private var brushHardness = 0.65f
    private var brushFlow = 0.85f

    private var fxCenterX = 0.5f
    private var fxCenterY = 0.5f

    private var activeStrokePoints = mutableListOf<MaskPoint>()
    private var lastTouchPxX = -1f
    private var lastTouchPxY = -1f
    private var isPointerDown = false
    private var activePointerId = MotionEvent.INVALID_POINTER_ID
    private var gradStartNorm = MaskPoint(0.2f, 0.2f)
    private var gradEndNorm = MaskPoint(0.8f, 0.8f)

    private var maskPreviewBitmap: Bitmap? = null
    private var lastMaskHash = 0
    private var previewGeneration = 0L
    private var previewJob: Job? = null
    private val previewScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    var onStrokeCommitted: ((MaskStroke) -> Unit)? = null
    var onGradientUpdated: ((MaskGradientMode, Float, Float, Float, Float, Boolean) -> Unit)? = null
    var onCenterPositionChanged: ((Float, Float, Boolean) -> Unit)? = null

    private val previewPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

    private val brushPreviewPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.STROKE
        strokeWidth = 2f * density
    }

    private val liveStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xAAFF525A.toInt()
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }

    private val liveDotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xAAFF525A.toInt()
        style = Paint.Style.FILL
    }

    private val gradientGuidePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.accent_coral)
        style = Paint.Style.STROKE
        strokeWidth = 2f * density
        pathEffect = DashPathEffect(floatArrayOf(8f * density, 5f * density), 0f)
    }

    private val focalHaloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0x66000000
        style = Paint.Style.STROKE
        strokeWidth = 4.5f * density
    }

    private val focalRingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.STROKE
        strokeWidth = 2.2f * density
    }

    private val focalFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.accent_coral)
        style = Paint.Style.FILL
    }

    fun updateImageBounds(bounds: RectF) {
        if (imageBounds != bounds) {
            imageBounds.set(bounds)
            rebuildMaskPreviewBitmap(force = true)
            invalidate()
        }
    }

    fun setMaskState(
        bounds: RectF,
        maskMode: Boolean,
        centerMode: Boolean,
        config: EffectMaskConfig,
        toolMode: MaskToolMode,
        sizeRatio: Float,
        hardness: Float,
        flow: Float,
        centerX: Float,
        centerY: Float,
        lockCenterX: Boolean = false
    ) {
        val boundsChanged = imageBounds != bounds
        imageBounds.set(bounds)
        val prevMaskMode = isMaskPaintingMode
        val prevCenterMode = isCenterPositionMode
        isMaskPaintingMode = maskMode
        isCenterPositionMode = centerMode && !maskMode
        lockHorizontalCenter = lockCenterX
        maskConfig = config
        maskToolMode = toolMode
        brushSizeRatio = sizeRatio.coerceIn(0.02f, 0.25f)
        brushHardness = hardness.coerceIn(0.05f, 1f)
        brushFlow = flow.coerceIn(0.1f, 1f)

        // Avoid fighting an active user drag with stale snapshot values; otherwise sync to state
        if (!isPointerDown || prevMaskMode != isMaskPaintingMode || prevCenterMode != isCenterPositionMode) {
            fxCenterX = (if (lockCenterX) 0.5f else centerX).coerceIn(0f, 1f)
            fxCenterY = centerY.coerceIn(0f, 1f)
        }

        if (!isMaskPaintingMode && !isCenterPositionMode) {
            resetTouchState()
        }

        if (maskMode) {
            rebuildMaskPreviewBitmap(force = boundsChanged)
        } else {
            cancelPreviewAndRecycle()
        }
        invalidate()
    }

    private fun resetTouchState() {
        isPointerDown = false
        activePointerId = MotionEvent.INVALID_POINTER_ID
        lastTouchPxX = -1f
        lastTouchPxY = -1f
        activeStrokePoints.clear()
    }

    private fun rebuildMaskPreviewBitmap(force: Boolean) {
        if (!isMaskPaintingMode || imageBounds.width() < 8f || imageBounds.height() < 8f) {
            cancelPreviewAndRecycle()
            return
        }
        if (!maskConfig.hasActiveMask()) {
            cancelPreviewAndRecycle()
            return
        }
        val hash = maskConfig.hashCode()
        if (!force && hash == lastMaskHash && maskPreviewBitmap?.let { !it.isRecycled } == true) return
        lastMaskHash = hash

        val scale = min(1f, 280f / max(imageBounds.width(), imageBounds.height()))
        val pw = (imageBounds.width() * scale).roundToInt().coerceIn(32, 280)
        val ph = (imageBounds.height() * scale).roundToInt().coerceIn(32, 280)
        val cfgSnapshot = maskConfig
        val gen = ++previewGeneration

        previewJob?.cancel()
        previewJob = previewScope.launch {
            val rendered = runCatching {
                MaskRenderer.renderMaskOverlayPreview(pw, ph, cfgSnapshot)
            }.getOrNull()

            post {
                if (gen != previewGeneration || !isMaskPaintingMode) {
                    if (rendered != null && !rendered.isRecycled) rendered.recycle()
                    return@post
                }
                val old = maskPreviewBitmap
                maskPreviewBitmap = rendered
                if (old != null && old !== rendered && !old.isRecycled) {
                    old.recycle()
                }
                invalidate()
            }
        }
    }

    private fun cancelPreviewAndRecycle() {
        previewGeneration++
        previewJob?.cancel()
        previewJob = null
        lastMaskHash = 0
        recyclePreview()
    }

    private fun recyclePreview() {
        maskPreviewBitmap?.let { if (!it.isRecycled) it.recycle() }
        maskPreviewBitmap = null
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (imageBounds.isEmpty || imageBounds.width() <= 1f || imageBounds.height() <= 1f) return

        if (isMaskPaintingMode) {
            maskPreviewBitmap?.takeIf { !it.isRecycled }?.let { bmp ->
                canvas.drawBitmap(bmp, null, imageBounds, previewPaint)
            }

            if (activeStrokePoints.isNotEmpty() && (maskToolMode == MaskToolMode.BRUSH || maskToolMode == MaskToolMode.ERASER)) {
                val shortSide = min(imageBounds.width(), imageBounds.height())
                val color = if (maskToolMode == MaskToolMode.ERASER) 0x9938BDF8.toInt() else 0xAAFF525A.toInt()
                if (activeStrokePoints.size == 1) {
                    val pt = activeStrokePoints[0]
                    val px = imageBounds.left + pt.x * imageBounds.width()
                    val py = imageBounds.top + pt.y * imageBounds.height()
                    liveDotPaint.color = color
                    canvas.drawCircle(px, py, max(2f, brushSizeRatio * shortSide), liveDotPaint)
                } else {
                    liveStrokePaint.strokeWidth = max(4f, brushSizeRatio * shortSide * 2f)
                    liveStrokePaint.color = color
                    val path = Path()
                    activeStrokePoints.forEachIndexed { idx, pt ->
                        val px = imageBounds.left + pt.x * imageBounds.width()
                        val py = imageBounds.top + pt.y * imageBounds.height()
                        if (idx == 0) path.moveTo(px, py) else path.lineTo(px, py)
                    }
                    canvas.drawPath(path, liveStrokePaint)
                }
            }

            if (isPointerDown && lastTouchPxX >= 0f && (maskToolMode == MaskToolMode.BRUSH || maskToolMode == MaskToolMode.ERASER)) {
                val r = max(4f, brushSizeRatio * min(imageBounds.width(), imageBounds.height()))
                canvas.drawCircle(lastTouchPxX, lastTouchPxY, r, brushPreviewPaint)
            }

            if (maskConfig.gradientMode != MaskGradientMode.NONE || (isPointerDown && (maskToolMode == MaskToolMode.LINEAR_GRADIENT || maskToolMode == MaskToolMode.RADIAL_GRADIENT))) {
                val sPt = if (isPointerDown) gradStartNorm else MaskPoint(maskConfig.gradStartX, maskConfig.gradStartY)
                val ePt = if (isPointerDown) gradEndNorm else MaskPoint(maskConfig.gradEndX, maskConfig.gradEndY)
                val sx = imageBounds.left + sPt.x * imageBounds.width()
                val sy = imageBounds.top + sPt.y * imageBounds.height()
                val ex = imageBounds.left + ePt.x * imageBounds.width()
                val ey = imageBounds.top + ePt.y * imageBounds.height()
                canvas.drawLine(sx, sy, ex, ey, gradientGuidePaint)
                if (maskConfig.gradientMode == MaskGradientMode.RADIAL || maskToolMode == MaskToolMode.RADIAL_GRADIENT) {
                    val r = hypot((ex - sx).toDouble(), (ey - sy).toDouble()).toFloat().coerceAtLeast(8f)
                    canvas.drawCircle(sx, sy, r, gradientGuidePaint)
                }
                canvas.drawCircle(sx, sy, 7f * density, focalFillPaint)
                canvas.drawCircle(sx, sy, 7f * density, focalRingPaint)
                canvas.drawCircle(ex, ey, 6f * density, focalRingPaint)
            }
        } else if (isCenterPositionMode) {
            val cx = imageBounds.left + fxCenterX.coerceIn(0f, 1f) * imageBounds.width()
            val cy = imageBounds.top + fxCenterY.coerceIn(0f, 1f) * imageBounds.height()
            val r = 13f * density
            canvas.drawCircle(cx, cy, r, focalHaloPaint)
            canvas.drawCircle(cx, cy, r, focalRingPaint)
            canvas.drawCircle(cx, cy, 4.5f * density, focalFillPaint)
            canvas.drawLine(cx - r * 1.45f, cy, cx - r * 0.45f, cy, focalHaloPaint)
            canvas.drawLine(cx + r * 0.45f, cy, cx + r * 1.45f, cy, focalHaloPaint)
            canvas.drawLine(cx, cy - r * 1.45f, cx, cy - r * 0.45f, focalHaloPaint)
            canvas.drawLine(cx, cy + r * 0.45f, cx, cy + r * 1.45f, focalHaloPaint)
            canvas.drawLine(cx - r * 1.45f, cy, cx - r * 0.45f, cy, focalRingPaint)
            canvas.drawLine(cx + r * 0.45f, cy, cx + r * 1.45f, cy, focalRingPaint)
            canvas.drawLine(cx, cy - r * 1.45f, cx, cy - r * 0.45f, focalRingPaint)
            canvas.drawLine(cx, cy + r * 0.45f, cx, cy + r * 1.45f, focalRingPaint)
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if ((!isMaskPaintingMode && !isCenterPositionMode) ||
            imageBounds.isEmpty ||
            imageBounds.width() <= 1f ||
            imageBounds.height() <= 1f
        ) {
            if (isPointerDown) {
                resetTouchState()
                parent?.requestDisallowInterceptTouchEvent(false)
            }
            return false
        }

        return if (!isMaskPaintingMode && isCenterPositionMode) {
            handleCenterCrosshairTouch(event)
        } else {
            handleMaskPaintingTouch(event)
        }
    }

    private fun toNormX(x: Float): Float =
        if (lockHorizontalCenter) 0.5f
        else ((x - imageBounds.left) / imageBounds.width().coerceAtLeast(1f)).coerceIn(0f, 1f)

    private fun toNormY(y: Float): Float =
        ((y - imageBounds.top) / imageBounds.height().coerceAtLeast(1f)).coerceIn(0f, 1f)

    private fun handleCenterCrosshairTouch(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val idx = event.actionIndex
                if (idx < 0 || idx >= event.pointerCount) return false
                val x = event.getX(idx)
                val y = event.getY(idx)
                val cx = imageBounds.left + fxCenterX.coerceIn(0f, 1f) * imageBounds.width()
                val cy = imageBounds.top + fxCenterY.coerceIn(0f, 1f) * imageBounds.height()
                val distToHandle = hypot((x - cx).toDouble(), (y - cy).toDouble()).toFloat()

                // Capture touch when grabbing the crosshair handle (>= 48dp target); let outside touches pan/zoom EditorCanvasView
                if (distToHandle > crosshairHitRadiusPx) {
                    return false
                }

                activePointerId = event.getPointerId(idx)
                isPointerDown = true
                parent?.requestDisallowInterceptTouchEvent(true)
                val normX = toNormX(x)
                val normY = toNormY(y)
                fxCenterX = normX
                fxCenterY = normY
                onCenterPositionChanged?.invoke(normX, normY, false)
                invalidate()
                return true
            }

            MotionEvent.ACTION_POINTER_DOWN -> {
                return isPointerDown
            }

            MotionEvent.ACTION_MOVE -> {
                if (!isPointerDown || activePointerId == MotionEvent.INVALID_POINTER_ID) return false
                val pIdx = event.findPointerIndex(activePointerId)
                if (pIdx < 0 || pIdx >= event.pointerCount) return false
                val normX = toNormX(event.getX(pIdx))
                val normY = toNormY(event.getY(pIdx))
                fxCenterX = normX
                fxCenterY = normY
                onCenterPositionChanged?.invoke(normX, normY, false)
                invalidate()
                return true
            }

            MotionEvent.ACTION_POINTER_UP -> {
                if (!isPointerDown || activePointerId == MotionEvent.INVALID_POINTER_ID) return false
                val pIdx = event.actionIndex
                if (pIdx in 0 until event.pointerCount && event.getPointerId(pIdx) == activePointerId) {
                    val normX = toNormX(event.getX(pIdx))
                    val normY = toNormY(event.getY(pIdx))
                    fxCenterX = normX
                    fxCenterY = normY
                    isPointerDown = false
                    activePointerId = MotionEvent.INVALID_POINTER_ID
                    parent?.requestDisallowInterceptTouchEvent(false)
                    onCenterPositionChanged?.invoke(normX, normY, true)
                    invalidate()
                }
                return true
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (!isPointerDown) return false
                val pIdx = if (activePointerId != MotionEvent.INVALID_POINTER_ID) {
                    event.findPointerIndex(activePointerId)
                } else -1
                if (pIdx in 0 until event.pointerCount) {
                    fxCenterX = toNormX(event.getX(pIdx))
                    fxCenterY = toNormY(event.getY(pIdx))
                }
                isPointerDown = false
                activePointerId = MotionEvent.INVALID_POINTER_ID
                parent?.requestDisallowInterceptTouchEvent(false)
                onCenterPositionChanged?.invoke(fxCenterX, fxCenterY, true)
                invalidate()
                return true
            }
        }
        return false
    }

    private fun handleMaskPaintingTouch(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val idx = event.actionIndex
                if (idx < 0 || idx >= event.pointerCount) return false
                val x = event.getX(idx)
                val y = event.getY(idx)
                if (!imageBounds.contains(x, y)) return false

                activePointerId = event.getPointerId(idx)
                isPointerDown = true
                lastTouchPxX = x
                lastTouchPxY = y
                parent?.requestDisallowInterceptTouchEvent(true)

                val normX = ((x - imageBounds.left) / imageBounds.width().coerceAtLeast(1f)).coerceIn(0f, 1f)
                val normY = ((y - imageBounds.top) / imageBounds.height().coerceAtLeast(1f)).coerceIn(0f, 1f)
                when (maskToolMode) {
                    MaskToolMode.BRUSH, MaskToolMode.ERASER -> {
                        activeStrokePoints.clear()
                        activeStrokePoints.add(MaskPoint(normX, normY))
                    }
                    MaskToolMode.LINEAR_GRADIENT, MaskToolMode.RADIAL_GRADIENT -> {
                        gradStartNorm = MaskPoint(normX, normY)
                        gradEndNorm = MaskPoint(normX, normY)
                    }
                }
                invalidate()
                return true
            }

            MotionEvent.ACTION_POINTER_DOWN -> {
                return isPointerDown
            }

            MotionEvent.ACTION_MOVE -> {
                if (!isPointerDown || activePointerId == MotionEvent.INVALID_POINTER_ID) return false
                val pIdx = event.findPointerIndex(activePointerId)
                if (pIdx < 0 || pIdx >= event.pointerCount) return false
                val x = event.getX(pIdx)
                val y = event.getY(pIdx)
                lastTouchPxX = x
                lastTouchPxY = y
                val normX = ((x - imageBounds.left) / imageBounds.width().coerceAtLeast(1f)).coerceIn(0f, 1f)
                val normY = ((y - imageBounds.top) / imageBounds.height().coerceAtLeast(1f)).coerceIn(0f, 1f)
                when (maskToolMode) {
                    MaskToolMode.BRUSH, MaskToolMode.ERASER -> {
                        val last = activeStrokePoints.lastOrNull()
                        if (last == null || hypot((normX - last.x).toDouble(), (normY - last.y).toDouble()) > 0.008) {
                            activeStrokePoints.add(MaskPoint(normX, normY))
                        }
                    }
                    MaskToolMode.LINEAR_GRADIENT, MaskToolMode.RADIAL_GRADIENT -> {
                        gradEndNorm = MaskPoint(normX, normY)
                        val gMode = if (maskToolMode == MaskToolMode.LINEAR_GRADIENT) {
                            MaskGradientMode.LINEAR
                        } else {
                            MaskGradientMode.RADIAL
                        }
                        onGradientUpdated?.invoke(gMode, gradStartNorm.x, gradStartNorm.y, gradEndNorm.x, gradEndNorm.y, false)
                    }
                }
                invalidate()
                return true
            }

            MotionEvent.ACTION_POINTER_UP -> {
                if (!isPointerDown || activePointerId == MotionEvent.INVALID_POINTER_ID) return false
                val pIdx = event.actionIndex
                if (pIdx in 0 until event.pointerCount && event.getPointerId(pIdx) == activePointerId) {
                    commitMaskGestureAt(event.getX(pIdx), event.getY(pIdx))
                }
                return true
            }

            MotionEvent.ACTION_UP -> {
                if (!isPointerDown) return false
                val pIdx = if (activePointerId != MotionEvent.INVALID_POINTER_ID) {
                    event.findPointerIndex(activePointerId)
                } else -1
                val finalX = if (pIdx in 0 until event.pointerCount) event.getX(pIdx) else lastTouchPxX
                val finalY = if (pIdx in 0 until event.pointerCount) event.getY(pIdx) else lastTouchPxY
                commitMaskGestureAt(finalX, finalY)
                return true
            }

            MotionEvent.ACTION_CANCEL -> {
                if (!isPointerDown) return false
                resetTouchState()
                parent?.requestDisallowInterceptTouchEvent(false)
                invalidate()
                return true
            }
        }
        return false
    }

    private fun commitMaskGestureAt(x: Float, y: Float) {
        val normX = if (x >= 0f) {
            ((x - imageBounds.left) / imageBounds.width().coerceAtLeast(1f)).coerceIn(0f, 1f)
        } else {
            gradEndNorm.x
        }
        val normY = if (y >= 0f) {
            ((y - imageBounds.top) / imageBounds.height().coerceAtLeast(1f)).coerceIn(0f, 1f)
        } else {
            gradEndNorm.y
        }
        isPointerDown = false
        activePointerId = MotionEvent.INVALID_POINTER_ID
        lastTouchPxX = -1f
        lastTouchPxY = -1f
        parent?.requestDisallowInterceptTouchEvent(false)

        when (maskToolMode) {
            MaskToolMode.BRUSH, MaskToolMode.ERASER -> {
                if (activeStrokePoints.isNotEmpty()) {
                    val stroke = MaskStroke(
                        points = activeStrokePoints.toList(),
                        isEraser = maskToolMode == MaskToolMode.ERASER,
                        brushSizeRatio = brushSizeRatio,
                        hardness = brushHardness,
                        flow = brushFlow
                    )
                    activeStrokePoints.clear()
                    onStrokeCommitted?.invoke(stroke)
                }
            }
            MaskToolMode.LINEAR_GRADIENT, MaskToolMode.RADIAL_GRADIENT -> {
                gradEndNorm = MaskPoint(normX, normY)
                val gMode = if (maskToolMode == MaskToolMode.LINEAR_GRADIENT) {
                    MaskGradientMode.LINEAR
                } else {
                    MaskGradientMode.RADIAL
                }
                onGradientUpdated?.invoke(gMode, gradStartNorm.x, gradStartNorm.y, gradEndNorm.x, gradEndNorm.y, true)
            }
        }
        invalidate()
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        cancelPreviewAndRecycle()
        previewScope.coroutineContext.cancelChildren()
        resetTouchState()
    }
}
