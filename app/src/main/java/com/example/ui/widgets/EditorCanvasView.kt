package com.example.ui.widgets

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.util.AttributeSet
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import com.example.engine.CanvasCoordinateMapper
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.roundToInt

class EditorCanvasView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private var bitmap: Bitmap? = null
    private var originalWidth: Int = 0
    private var originalHeight: Int = 0

    private val drawMatrix = Matrix()
    private val bitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val canvasDisplayRect = RectF()
    private val checkerPaint: Paint by lazy {
        val cellPx = (10f * resources.displayMetrics.density).roundToInt().coerceIn(8, 28)
        val tile = Bitmap.createBitmap(cellPx * 2, cellPx * 2, Bitmap.Config.ARGB_8888)
        val c = Canvas(tile)
        val light = Paint().apply { color = 0xFF282830.toInt() }
        val dark = Paint().apply { color = 0xFF1B1B22.toInt() }
        c.drawRect(0f, 0f, (cellPx * 2).toFloat(), (cellPx * 2).toFloat(), dark)
        c.drawRect(0f, 0f, cellPx.toFloat(), cellPx.toFloat(), light)
        c.drawRect(cellPx.toFloat(), cellPx.toFloat(), (cellPx * 2).toFloat(), (cellPx * 2).toFloat(), light)
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = BitmapShader(tile, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)
        }
    }
    private val frameBorderPaint: Paint by lazy {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = (1.25f * resources.displayMetrics.density).coerceAtLeast(1f)
            color = 0xFF4A4A58.toInt()
        }
    }

    private var fitScale = 1f
    private var currentZoomFactor = 1f // 1f = Fit-to-Screen
    private var panX = 0f
    private var panY = 0f

    var showTransparentCheckerboard: Boolean = false
        set(value) {
            if (field != value) {
                field = value
                invalidate()
            }
        }

    var drawCanvasFrame: Boolean = false
        set(value) {
            if (field != value) {
                field = value
                invalidate()
            }
        }

    var gesturesEnabled: Boolean = true
    var onZoomChanged: ((zoomPercent: Int, isFit: Boolean) -> Unit)? = null
    var onImageBoundsUpdated: ((RectF) -> Unit)? = null
    var onEmptyCanvasTapped: (() -> Unit)? = null

    private val scaleDetector = ScaleGestureDetector(
        context,
        object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScale(detector: ScaleGestureDetector): Boolean {
                if (!gesturesEnabled || bitmap == null) return false
                val prevFactor = currentZoomFactor
                val nextFactor = (currentZoomFactor * detector.scaleFactor).coerceIn(0.65f, 6.0f)
                val ratio = nextFactor / prevFactor
                val cx = width / 2f
                val cy = height / 2f
                panX = (panX - (detector.focusX - cx)) * ratio + (detector.focusX - cx)
                panY = (panY - (detector.focusY - cy)) * ratio + (detector.focusY - cy)
                currentZoomFactor = nextFactor
                clampPan()
                invalidate()
                notifyZoom()
                onImageBoundsUpdated?.invoke(getImageDisplayRect())
                return true
            }
        }
    )

    private val gestureDetector = GestureDetector(
        context,
        object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent): Boolean {
                return gesturesEnabled && bitmap != null
            }

            override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
                if (!gesturesEnabled || bitmap == null) return false
                onEmptyCanvasTapped?.invoke()
                return true
            }

            override fun onScroll(
                e1: MotionEvent?,
                e2: MotionEvent,
                distanceX: Float,
                distanceY: Float
            ): Boolean {
                if (!gesturesEnabled || bitmap == null || scaleDetector.isInProgress) return false
                panX -= distanceX
                panY -= distanceY
                clampPan()
                invalidate()
                onImageBoundsUpdated?.invoke(getImageDisplayRect())
                return true
            }

            override fun onDoubleTap(e: MotionEvent): Boolean {
                if (!gesturesEnabled || bitmap == null) return false
                if (abs(currentZoomFactor - 1f) < 0.08f) {
                    val target = 2.4f
                    val cx = width / 2f
                    val cy = height / 2f
                    panX = -(e.x - cx) * (target - 1f)
                    panY = -(e.y - cy) * (target - 1f)
                    currentZoomFactor = target
                } else {
                    currentZoomFactor = 1f
                    panX = 0f
                    panY = 0f
                }
                clampPan()
                invalidate()
                notifyZoom()
                onImageBoundsUpdated?.invoke(getImageDisplayRect())
                return true
            }
        }
    )

    fun setBitmap(newBitmap: Bitmap?, origW: Int = 0, origH: Int = 0, resetTransform: Boolean = false) {
        val currentBmp = bitmap
        val prevOrigW = originalWidth
        val prevOrigH = originalHeight
        if (origW > 0 && origH > 0) {
            originalWidth = origW
            originalHeight = origH
        }
        val origDimsUnchanged = prevOrigW == originalWidth && prevOrigH == originalHeight
        if (!resetTransform && currentBmp === newBitmap && origDimsUnchanged &&
            (currentBmp == null || !currentBmp.isRecycled)
        ) {
            return
        }
        val sizeChanged = currentBmp == null ||
            currentBmp.isRecycled ||
            newBitmap == null ||
            newBitmap.isRecycled ||
            currentBmp.width != newBitmap.width ||
            currentBmp.height != newBitmap.height
        bitmap = newBitmap
        if (resetTransform || sizeChanged) {
            recomputeFitScale()
            currentZoomFactor = 1f
            panX = 0f
            panY = 0f
            notifyZoom()
        } else {
            recomputeFitScale()
            clampPan()
        }
        invalidate()
        if (width > 0 && height > 0) {
            onImageBoundsUpdated?.invoke(getImageDisplayRect())
        } else {
            post { onImageBoundsUpdated?.invoke(getImageDisplayRect()) }
        }
    }

    fun fitToScreen() {
        recomputeFitScale()
        currentZoomFactor = 1f
        panX = 0f
        panY = 0f
        invalidate()
        notifyZoom()
        onImageBoundsUpdated?.invoke(getImageDisplayRect())
    }

    fun toggleFitOrOriginalZoom() {
        val bmp = bitmap?.takeIf { !it.isRecycled } ?: return
        if (abs(currentZoomFactor - 1f) > 0.08f) {
            fitToScreen()
        } else {
            val targetOrigW = if (originalWidth > 0) originalWidth else bmp.width
            val scaleFor100 = (targetOrigW.toFloat() / bmp.width.coerceAtLeast(1).toFloat()) / fitScale.coerceAtLeast(0.01f)
            currentZoomFactor = scaleFor100.coerceIn(1.25f, 5.0f)
            panX = 0f
            panY = 0f
            clampPan()
            invalidate()
            notifyZoom()
            onImageBoundsUpdated?.invoke(getImageDisplayRect())
        }
    }

    fun getImageDisplayRect(): RectF {
        val bmp = bitmap ?: return RectF()
        if (bmp.isRecycled || width <= 0 || height <= 0 || bmp.width <= 0 || bmp.height <= 0) {
            return RectF()
        }
        val totalScale = fitScale * currentZoomFactor
        val dispW = bmp.width * totalScale
        val dispH = bmp.height * totalScale
        val left = (width - dispW) / 2f + panX
        val top = (height - dispH) / 2f + panY
        return RectF(left, top, left + dispW, top + dispH)
    }

    fun getDocumentToViewMatrix(docWidth: Int = originalWidth, docHeight: Int = originalHeight): Matrix {
        val w = docWidth.coerceAtLeast(1).toFloat()
        val h = docHeight.coerceAtLeast(1).toFloat()
        return CanvasCoordinateMapper.buildDocumentToViewMatrix(w, h, getImageDisplayRect())
    }

    fun getViewToDocumentMatrix(docWidth: Int = originalWidth, docHeight: Int = originalHeight): Matrix {
        val w = docWidth.coerceAtLeast(1).toFloat()
        val h = docHeight.coerceAtLeast(1).toFloat()
        return CanvasCoordinateMapper.buildViewToDocumentMatrix(w, h, getImageDisplayRect())
    }

    fun mapDocumentPointToView(
        docX: Float,
        docY: Float,
        docWidth: Int = originalWidth,
        docHeight: Int = originalHeight
    ): android.graphics.PointF {
        return CanvasCoordinateMapper.mapDocumentPointToScreen(
            docX = docX,
            docY = docY,
            docWidth = docWidth.coerceAtLeast(1).toFloat(),
            docHeight = docHeight.coerceAtLeast(1).toFloat(),
            viewImageRect = getImageDisplayRect()
        )
    }

    fun mapViewPointToDocument(
        viewX: Float,
        viewY: Float,
        docWidth: Int = originalWidth,
        docHeight: Int = originalHeight
    ): android.graphics.PointF {
        return CanvasCoordinateMapper.mapScreenPointToDocument(
            screenX = viewX,
            screenY = viewY,
            docWidth = docWidth.coerceAtLeast(1).toFloat(),
            docHeight = docHeight.coerceAtLeast(1).toFloat(),
            viewImageRect = getImageDisplayRect()
        )
    }

    fun getCurrentZoomFactor(): Float = currentZoomFactor

    fun getCurrentPanOffset(): Pair<Float, Float> = panX to panY

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        recomputeFitScale()
        clampPan()
        notifyZoom()
        if (w > 0 && h > 0) {
            onImageBoundsUpdated?.invoke(getImageDisplayRect())
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        val bmp = bitmap
        if (!gesturesEnabled || bmp == null || bmp.isRecycled) return false
        val scaleHandled = scaleDetector.onTouchEvent(event)
        val gestureHandled = gestureDetector.onTouchEvent(event)
        return scaleHandled || gestureHandled || super.onTouchEvent(event)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val bmp = bitmap ?: return
        if (bmp.isRecycled || width <= 0 || height <= 0) return

        val totalScale = fitScale * currentZoomFactor
        val dispW = bmp.width * totalScale
        val dispH = bmp.height * totalScale
        val left = (width - dispW) / 2f + panX
        val top = (height - dispH) / 2f + panY

        canvasDisplayRect.set(left, top, left + dispW, top + dispH)
        if (showTransparentCheckerboard) {
            canvas.drawRect(canvasDisplayRect, checkerPaint)
        }

        drawMatrix.reset()
        drawMatrix.postScale(totalScale, totalScale)
        drawMatrix.postTranslate(left, top)
        canvas.drawBitmap(bmp, drawMatrix, bitmapPaint)

        if (drawCanvasFrame || showTransparentCheckerboard) {
            canvas.drawRect(canvasDisplayRect, frameBorderPaint)
        }
    }

    private fun recomputeFitScale() {
        val bmp = bitmap ?: return
        if (bmp.isRecycled || width <= 0 || height <= 0 || bmp.width <= 0 || bmp.height <= 0) return
        val padding = resources.displayMetrics.density * 16f
        val availW = (width - padding).coerceAtLeast(1f)
        val availH = (height - padding).coerceAtLeast(1f)
        fitScale = min(availW / bmp.width.toFloat(), availH / bmp.height.toFloat())
    }

    private fun clampPan() {
        val bmp = bitmap ?: return
        if (bmp.isRecycled || width <= 0 || height <= 0) return
        val totalScale = fitScale * currentZoomFactor
        val dispW = bmp.width * totalScale
        val dispH = bmp.height * totalScale
        val overflowX = ((dispW - width) / 2f).coerceAtLeast(0f)
        val overflowY = ((dispH - height) / 2f).coerceAtLeast(0f)
        val workspacePad = if (currentZoomFactor > 1.02f) 48f * resources.displayMetrics.density else 0f
        val maxPanX = overflowX + workspacePad
        val maxPanY = overflowY + workspacePad
        panX = panX.coerceIn(-maxPanX, maxPanX)
        panY = panY.coerceIn(-maxPanY, maxPanY)
    }

    private fun notifyZoom() {
        val isFit = abs(currentZoomFactor - 1f) < 0.05f
        val percent = (currentZoomFactor * 100f).roundToInt().coerceAtLeast(10)
        onZoomChanged?.invoke(percent, isFit)
    }
}
