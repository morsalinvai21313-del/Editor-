package com.pixora.studio.editors.canvas

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.util.AttributeSet
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import androidx.core.content.ContextCompat
import com.pixora.studio.R
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.roundToInt

enum class BgRemoverInteractionMode {
    EYEDROPPER,
    RESTORE,
    ZOOM_PAN
}

class BgRemoverCanvasView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private var previewBitmap: Bitmap? = null
    private var fitScale = 1f
    private var zoomFactor = 1f
    private var panX = 0f
    private var panY = 0f

    var interactionMode: BgRemoverInteractionMode = BgRemoverInteractionMode.EYEDROPPER
        set(value) {
            field = value
            invalidate()
        }

    var restoreBrushSizePx: Float = 44f
        set(value) {
            field = value
            invalidate()
        }

    var sampledPixelX: Int = -1
    var sampledPixelY: Int = -1
    var sampledColor: Int = Color.WHITE

    var onPixelSampled: ((px: Int, py: Int, commit: Boolean) -> Unit)? = null
    var onRestoreStrokeStarted: (() -> Unit)? = null
    var onRestoreStrokeMove: ((fromPx: Float, fromPy: Float, toPx: Float, toPy: Float) -> Unit)? = null
    var onRestoreStrokeEnded: (() -> Unit)? = null
    var onZoomChanged: ((zoomPercent: Int) -> Unit)? = null

    private val density = resources.displayMetrics.density
    private val drawMatrix = Matrix()
    private val displayRect = RectF()
    private val bitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

    private val checkerPaint: Paint by lazy {
        val cellPx = (10f * density).roundToInt().coerceIn(8, 28)
        val tile = Bitmap.createBitmap(cellPx * 2, cellPx * 2, Bitmap.Config.ARGB_8888)
        val c = Canvas(tile)
        val light = Paint().apply { color = 0xFF2D2D36.toInt() }
        val dark = Paint().apply { color = 0xFF1B1B22.toInt() }
        c.drawRect(0f, 0f, (cellPx * 2).toFloat(), (cellPx * 2).toFloat(), dark)
        c.drawRect(0f, 0f, cellPx.toFloat(), cellPx.toFloat(), light)
        c.drawRect(cellPx.toFloat(), cellPx.toFloat(), (cellPx * 2).toFloat(), (cellPx * 2).toFloat(), light)
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = BitmapShader(tile, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)
        }
    }

    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.25f * density
        color = 0xFF4A4A58.toInt()
    }

    private val reticleRingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2.5f * density
        color = Color.WHITE
    }

    private val reticleOuterPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 4.5f * density
        color = 0xAA000000.toInt()
    }

    private val reticleFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    private val brushRingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2f * density
        color = ContextCompat.getColor(context, R.color.accent_coral)
    }

    private var isMultiTouch = false
    private var isRestoring = false
    private var lastBmpX = 0f
    private var lastBmpY = 0f
    private var brushCursorViewX = -1f
    private var brushCursorViewY = -1f
    private var showEyedropperLoupe = false
    private var loupeViewX = -1f
    private var loupeViewY = -1f
    private var lastSampledX = -1
    private var lastSampledY = -1

    private val scaleDetector = ScaleGestureDetector(
        context,
        object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScale(detector: ScaleGestureDetector): Boolean {
                val bmp = previewBitmap ?: return false
                if (bmp.isRecycled) return false
                val prev = zoomFactor
                val next = (zoomFactor * detector.scaleFactor).coerceIn(0.75f, 8f)
                val ratio = next / prev
                val cx = width / 2f
                val cy = height / 2f
                panX = (panX - (detector.focusX - cx)) * ratio + (detector.focusX - cx)
                panY = (panY - (detector.focusY - cy)) * ratio + (detector.focusY - cy)
                zoomFactor = next
                clampPan()
                invalidate()
                onZoomChanged?.invoke((zoomFactor * 100f).roundToInt())
                return true
            }
        }
    )

    private val panGestureDetector = GestureDetector(
        context,
        object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent): Boolean = previewBitmap != null

            override fun onScroll(
                e1: MotionEvent?,
                e2: MotionEvent,
                distanceX: Float,
                distanceY: Float
            ): Boolean {
                if (interactionMode != BgRemoverInteractionMode.ZOOM_PAN && !isMultiTouch) return false
                panX -= distanceX
                panY -= distanceY
                clampPan()
                invalidate()
                return true
            }

            override fun onDoubleTap(e: MotionEvent): Boolean {
                if (previewBitmap == null) return false
                if (abs(zoomFactor - 1f) < 0.08f) {
                    val target = 2.5f
                    val cx = width / 2f
                    val cy = height / 2f
                    panX = -(e.x - cx) * (target - 1f)
                    panY = -(e.y - cy) * (target - 1f)
                    zoomFactor = target
                } else {
                    zoomFactor = 1f
                    panX = 0f
                    panY = 0f
                }
                clampPan()
                invalidate()
                onZoomChanged?.invoke((zoomFactor * 100f).roundToInt())
                return true
            }
        }
    )

    fun setPreviewBitmap(bmp: Bitmap?, resetView: Boolean = false) {
        val sizeChanged = previewBitmap == null ||
            bmp == null ||
            previewBitmap!!.isRecycled ||
            bmp.isRecycled ||
            previewBitmap!!.width != bmp.width ||
            previewBitmap!!.height != bmp.height
        previewBitmap = bmp
        if (resetView || sizeChanged) {
            recomputeFitScale()
            zoomFactor = 1f
            panX = 0f
            panY = 0f
            onZoomChanged?.invoke(100)
        }
        invalidate()
    }

    fun fitToScreen() {
        recomputeFitScale()
        zoomFactor = 1f
        panX = 0f
        panY = 0f
        invalidate()
        onZoomChanged?.invoke(100)
    }

    fun updateSampleMarker(px: Int, py: Int, color: Int) {
        sampledPixelX = px
        sampledPixelY = py
        sampledColor = color
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        recomputeFitScale()
        clampPan()
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        val bmp = previewBitmap?.takeIf { !it.isRecycled } ?: return false

        scaleDetector.onTouchEvent(event)
        if (event.pointerCount >= 2 || isMultiTouch) {
            if (isRestoring) {
                isRestoring = false
                brushCursorViewX = -1f
                brushCursorViewY = -1f
                onRestoreStrokeEnded?.invoke()
            }
            showEyedropperLoupe = false
            isMultiTouch = event.actionMasked != MotionEvent.ACTION_UP &&
                event.actionMasked != MotionEvent.ACTION_CANCEL
            panGestureDetector.onTouchEvent(event)
            if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) {
                isMultiTouch = false
            }
            return true
        }

        if (interactionMode == BgRemoverInteractionMode.ZOOM_PAN) {
            return panGestureDetector.onTouchEvent(event) || true
        }

        computeDisplayRect(bmp)
        when (interactionMode) {
            BgRemoverInteractionMode.EYEDROPPER -> {
                val (px, py) = mapViewToBitmapInt(event.x, event.y, bmp)
                loupeViewX = event.x.coerceIn(displayRect.left, displayRect.right)
                loupeViewY = event.y.coerceIn(displayRect.top, displayRect.bottom)
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        showEyedropperLoupe = true
                        lastSampledX = px
                        lastSampledY = py
                        onPixelSampled?.invoke(px, py, false)
                        invalidate()
                        return true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        showEyedropperLoupe = true
                        if (px != lastSampledX || py != lastSampledY) {
                            lastSampledX = px
                            lastSampledY = py
                            onPixelSampled?.invoke(px, py, false)
                        }
                        invalidate()
                        return true
                    }
                    MotionEvent.ACTION_UP -> {
                        showEyedropperLoupe = false
                        lastSampledX = -1
                        lastSampledY = -1
                        onPixelSampled?.invoke(px, py, true)
                        invalidate()
                        return true
                    }
                    MotionEvent.ACTION_CANCEL -> {
                        showEyedropperLoupe = false
                        lastSampledX = -1
                        lastSampledY = -1
                        invalidate()
                        return true
                    }
                }
            }
            BgRemoverInteractionMode.RESTORE -> {
                val (bx, by) = mapViewToBitmapFloat(event.x, event.y, bmp)
                brushCursorViewX = event.x
                brushCursorViewY = event.y
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        isRestoring = true
                        lastBmpX = bx
                        lastBmpY = by
                        onRestoreStrokeStarted?.invoke()
                        onRestoreStrokeMove?.invoke(bx, by, bx, by)
                        invalidate()
                        return true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        if (isRestoring) {
                            onRestoreStrokeMove?.invoke(lastBmpX, lastBmpY, bx, by)
                            lastBmpX = bx
                            lastBmpY = by
                            invalidate()
                        }
                        return true
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        if (isRestoring) {
                            isRestoring = false
                            onRestoreStrokeEnded?.invoke()
                        }
                        brushCursorViewX = -1f
                        brushCursorViewY = -1f
                        invalidate()
                        return true
                    }
                }
            }
            BgRemoverInteractionMode.ZOOM_PAN -> Unit
        }
        return super.onTouchEvent(event)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val bmp = previewBitmap ?: return
        if (bmp.isRecycled || width <= 0 || height <= 0) return

        val totalScale = fitScale * zoomFactor
        computeDisplayRect(bmp)

        canvas.drawRect(displayRect, checkerPaint)
        drawMatrix.reset()
        drawMatrix.postScale(totalScale, totalScale)
        drawMatrix.postTranslate(displayRect.left, displayRect.top)
        canvas.drawBitmap(bmp, drawMatrix, bitmapPaint)
        canvas.drawRect(displayRect, borderPaint)

        // Draw sampled color reticle on image
        if (sampledPixelX in 0 until bmp.width && sampledPixelY in 0 until bmp.height) {
            val sx = displayRect.left + (sampledPixelX + 0.5f) * totalScale
            val sy = displayRect.top + (sampledPixelY + 0.5f) * totalScale
            val r = 9f * density
            reticleFillPaint.color = sampledColor
            canvas.drawCircle(sx, sy, r, reticleOuterPaint)
            canvas.drawCircle(sx, sy, r, reticleFillPaint)
            canvas.drawCircle(sx, sy, r, reticleRingPaint)
        }

        // Draw floating loupe while scrubbing eyedropper
        if (showEyedropperLoupe && loupeViewX >= 0f && loupeViewY >= 0f) {
            val lr = 24f * density
            val cy = (loupeViewY - 54f * density).coerceAtLeast(lr + 8f * density)
            reticleFillPaint.color = sampledColor
            canvas.drawCircle(loupeViewX, cy, lr, reticleOuterPaint)
            canvas.drawCircle(loupeViewX, cy, lr, reticleFillPaint)
            canvas.drawCircle(loupeViewX, cy, lr, reticleRingPaint)
        }

        // Draw restore brush circle
        if (interactionMode == BgRemoverInteractionMode.RESTORE && brushCursorViewX >= 0f && brushCursorViewY >= 0f) {
            val viewRadius = (restoreBrushSizePx * 0.5f * totalScale).coerceAtLeast(6f * density)
            canvas.drawCircle(brushCursorViewX, brushCursorViewY, viewRadius, reticleOuterPaint)
            canvas.drawCircle(brushCursorViewX, brushCursorViewY, viewRadius, brushRingPaint)
        }
    }

    private fun computeDisplayRect(bmp: Bitmap) {
        val totalScale = fitScale * zoomFactor
        val dispW = bmp.width * totalScale
        val dispH = bmp.height * totalScale
        val left = (width - dispW) / 2f + panX
        val top = (height - dispH) / 2f + panY
        displayRect.set(left, top, left + dispW, top + dispH)
    }

    private fun mapViewToBitmapInt(vx: Float, vy: Float, bmp: Bitmap): Pair<Int, Int> {
        val (fx, fy) = mapViewToBitmapFloat(vx, vy, bmp)
        return fx.roundToInt().coerceIn(0, bmp.width - 1) to fy.roundToInt().coerceIn(0, bmp.height - 1)
    }

    private fun mapViewToBitmapFloat(vx: Float, vy: Float, bmp: Bitmap): Pair<Float, Float> {
        val w = displayRect.width().coerceAtLeast(1f)
        val h = displayRect.height().coerceAtLeast(1f)
        val u = ((vx - displayRect.left) / w).coerceIn(0f, 1f)
        val v = ((vy - displayRect.top) / h).coerceIn(0f, 1f)
        return (u * (bmp.width - 1)) to (v * (bmp.height - 1))
    }

    private fun recomputeFitScale() {
        val bmp = previewBitmap ?: return
        if (bmp.isRecycled || width <= 0 || height <= 0 || bmp.width <= 0 || bmp.height <= 0) return
        val padding = 16f * density
        val availW = (width - padding).coerceAtLeast(1f)
        val availH = (height - padding).coerceAtLeast(1f)
        fitScale = min(availW / bmp.width.toFloat(), availH / bmp.height.toFloat())
    }

    private fun clampPan() {
        val bmp = previewBitmap ?: return
        if (bmp.isRecycled || width <= 0 || height <= 0) return
        val totalScale = fitScale * zoomFactor
        val dispW = bmp.width * totalScale
        val dispH = bmp.height * totalScale
        val overflowX = ((dispW - width) / 2f).coerceAtLeast(0f) + 64f * density
        val overflowY = ((dispH - height) / 2f).coerceAtLeast(0f) + 64f * density
        panX = panX.coerceIn(-overflowX, overflowX)
        panY = panY.coerceIn(-overflowY, overflowY)
    }
}
