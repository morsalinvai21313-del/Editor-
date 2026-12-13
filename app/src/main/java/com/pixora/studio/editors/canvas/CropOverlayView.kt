package com.pixora.studio.editors.canvas

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import com.pixora.studio.R
import com.pixora.studio.models.NormalizedRect
import kotlin.math.abs
import kotlin.math.min

class CropOverlayView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private enum class DragMode {
        NONE, MOVE, TOP_LEFT, TOP_RIGHT, BOTTOM_LEFT, BOTTOM_RIGHT, LEFT, TOP, RIGHT, BOTTOM
    }

    private val density = resources.displayMetrics.density
    private val minCropPx = 64f * density
    private val hitSlop = 28f * density
    private val handleLen = 20f * density

    private val maskPaint = Paint().apply {
        color = Color.argb(155, 5, 5, 5)
        style = Paint.Style.FILL
    }
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.STROKE
        strokeWidth = 1.5f * density
    }
    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(105, 255, 255, 255)
        style = Paint.Style.STROKE
        strokeWidth = 1f * density
    }
    private val handlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = context.getColor(R.color.accent_coral)
        style = Paint.Style.STROKE
        strokeWidth = 3.2f * density
        strokeCap = Paint.Cap.ROUND
    }

    private val imageBounds = RectF()
    private val cropRect = RectF()
    private var aspectRatio: Float? = null
    private var dragMode = DragMode.NONE
    private var lastX = 0f
    private var lastY = 0f
    private var downTimeMs = 0L
    private var downX = 0f
    private var downY = 0f
    private var delegatingToTransform = false

    var onCropChanged: ((NormalizedRect) -> Unit)? = null
    var onTransformTouchEvent: ((MotionEvent) -> Boolean)? = null

    fun setImageBounds(
        bounds: RectF,
        normalizedCrop: NormalizedRect = NormalizedRect(),
        targetAspectRatio: Float? = aspectRatio
    ) {
        val aspectChanged = aspectRatio != targetAspectRatio
        aspectRatio = targetAspectRatio
        val boundsChanged = abs(imageBounds.left - bounds.left) > 0.5f ||
            abs(imageBounds.top - bounds.top) > 0.5f ||
            abs(imageBounds.right - bounds.right) > 0.5f ||
            abs(imageBounds.bottom - bounds.bottom) > 0.5f

        if (dragMode != DragMode.NONE && !boundsChanged) {
            return
        }
        val curNorm = if (imageBounds.width() > 0f && imageBounds.height() > 0f) getNormalizedCrop() else null
        val cropChangedExternally = curNorm == null ||
            abs(curNorm.left - normalizedCrop.left) > 0.004f ||
            abs(curNorm.top - normalizedCrop.top) > 0.004f ||
            abs(curNorm.right - normalizedCrop.right) > 0.004f ||
            abs(curNorm.bottom - normalizedCrop.bottom) > 0.004f

        if (!boundsChanged && !cropChangedExternally && !aspectChanged) {
            return
        }

        imageBounds.set(bounds)
        if (bounds.width() > 0f && bounds.height() > 0f) {
            cropRect.set(
                bounds.left + normalizedCrop.left * bounds.width(),
                bounds.top + normalizedCrop.top * bounds.height(),
                bounds.left + normalizedCrop.right * bounds.width(),
                bounds.top + normalizedCrop.bottom * bounds.height()
            )
            clampCropRect()
        }
        invalidate()
    }

    fun setAspectRatio(ratio: Float?, emitChange: Boolean = true) {
        aspectRatio = ratio?.takeIf { it > 0.01f }
        val activeRatio = aspectRatio
        if (activeRatio != null && imageBounds.width() > 0f && imageBounds.height() > 0f) {
            val cx = cropRect.centerX()
            val cy = cropRect.centerY()
            val maxW = imageBounds.width()
            val maxH = imageBounds.height()
            var targetW = cropRect.width().coerceAtLeast(minCropPx)
            var targetH = targetW / activeRatio
            if (targetH > maxH) {
                targetH = maxH
                targetW = targetH * activeRatio
            }
            if (targetW > maxW) {
                targetW = maxW
                targetH = targetW / activeRatio
            }
            cropRect.set(
                cx - targetW / 2f,
                cy - targetH / 2f,
                cx + targetW / 2f,
                cy + targetH / 2f
            )
            clampCropRect()
            invalidate()
            if (emitChange) {
                onCropChanged?.invoke(getNormalizedCrop())
            }
        }
    }

    fun resetCrop() {
        aspectRatio = null
        cropRect.set(imageBounds)
        invalidate()
        onCropChanged?.invoke(getNormalizedCrop())
    }

    fun getNormalizedCrop(): NormalizedRect {
        if (imageBounds.width() <= 0f || imageBounds.height() <= 0f) return NormalizedRect()
        val l = ((cropRect.left - imageBounds.left) / imageBounds.width()).coerceIn(0f, 0.95f)
        val t = ((cropRect.top - imageBounds.top) / imageBounds.height()).coerceIn(0f, 0.95f)
        val r = ((cropRect.right - imageBounds.left) / imageBounds.width()).coerceIn(l + 0.05f, 1f)
        val b = ((cropRect.bottom - imageBounds.top) / imageBounds.height()).coerceIn(t + 0.05f, 1f)
        return NormalizedRect(l, t, r, b)
    }

    private fun isFullCropSelection(): Boolean {
        if (imageBounds.width() <= 0f || imageBounds.height() <= 0f) return true
        return abs(cropRect.left - imageBounds.left) <= 3f &&
            abs(cropRect.top - imageBounds.top) <= 3f &&
            abs(cropRect.right - imageBounds.right) <= 3f &&
            abs(cropRect.bottom - imageBounds.bottom) <= 3f
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (imageBounds.width() <= 0f || imageBounds.height() <= 0f) {
            return onTransformTouchEvent?.invoke(event) ?: false
        }
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                delegatingToTransform = false
                downTimeMs = event.downTime
                downX = event.x
                downY = event.y
                lastX = event.x
                lastY = event.y

                val candidate = detectDragMode(event.x, event.y)
                // If user touches center while crop rect covers full image (not grabbing handles),
                // let canvas pan/double-tap handle it; handles still take top priority!
                if (candidate == DragMode.NONE || (candidate == DragMode.MOVE && isFullCropSelection())) {
                    dragMode = DragMode.NONE
                    val delegated = onTransformTouchEvent?.invoke(event) ?: false
                    delegatingToTransform = delegated
                    return delegated
                }
                dragMode = candidate
                return true
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                if (event.pointerCount >= 2 && !delegatingToTransform && onTransformTouchEvent != null) {
                    // Hand off seamlessly to EditorCanvasView for two-finger zoom & pan
                    dragMode = DragMode.NONE
                    delegatingToTransform = true
                    val syntheticDown = MotionEvent.obtain(
                        downTimeMs,
                        event.eventTime,
                        MotionEvent.ACTION_DOWN,
                        downX,
                        downY,
                        0
                    )
                    onTransformTouchEvent?.invoke(syntheticDown)
                    syntheticDown.recycle()
                    onTransformTouchEvent?.invoke(event)
                    return true
                }
                if (delegatingToTransform) {
                    return onTransformTouchEvent?.invoke(event) ?: true
                }
            }
            MotionEvent.ACTION_MOVE -> {
                if (delegatingToTransform) {
                    return onTransformTouchEvent?.invoke(event) ?: true
                }
                if (dragMode == DragMode.NONE) return false
                val dx = event.x - lastX
                val dy = event.y - lastY
                lastX = event.x
                lastY = event.y
                applyDrag(dx, dy)
                invalidate()
                onCropChanged?.invoke(getNormalizedCrop())
                return true
            }
            MotionEvent.ACTION_POINTER_UP -> {
                if (delegatingToTransform) {
                    return onTransformTouchEvent?.invoke(event) ?: true
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (delegatingToTransform) {
                    val res = onTransformTouchEvent?.invoke(event) ?: true
                    delegatingToTransform = false
                    dragMode = DragMode.NONE
                    return res
                }
                val wasActive = dragMode != DragMode.NONE
                dragMode = DragMode.NONE
                return wasActive
            }
        }
        return if (delegatingToTransform) {
            onTransformTouchEvent?.invoke(event) ?: true
        } else {
            super.onTouchEvent(event)
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (imageBounds.width() <= 0f || cropRect.width() <= 0f) return

        // Darkened outer mask around crop rect
        canvas.drawRect(imageBounds.left, imageBounds.top, imageBounds.right, cropRect.top, maskPaint)
        canvas.drawRect(imageBounds.left, cropRect.bottom, imageBounds.right, imageBounds.bottom, maskPaint)
        canvas.drawRect(imageBounds.left, cropRect.top, cropRect.left, cropRect.bottom, maskPaint)
        canvas.drawRect(cropRect.right, cropRect.top, imageBounds.right, cropRect.bottom, maskPaint)

        // Rule of thirds grid
        val thirdW = cropRect.width() / 3f
        val thirdH = cropRect.height() / 3f
        canvas.drawLine(cropRect.left + thirdW, cropRect.top, cropRect.left + thirdW, cropRect.bottom, gridPaint)
        canvas.drawLine(cropRect.left + thirdW * 2f, cropRect.top, cropRect.left + thirdW * 2f, cropRect.bottom, gridPaint)
        canvas.drawLine(cropRect.left, cropRect.top + thirdH, cropRect.right, cropRect.top + thirdH, gridPaint)
        canvas.drawLine(cropRect.left, cropRect.top + thirdH * 2f, cropRect.right, cropRect.top + thirdH * 2f, gridPaint)

        // Crisp border
        canvas.drawRect(cropRect, borderPaint)

        // Coral L-shaped corner handles
        val l = cropRect.left
        val t = cropRect.top
        val r = cropRect.right
        val b = cropRect.bottom
        val hLen = min(handleLen, min(cropRect.width(), cropRect.height()) * 0.35f)

        // Top-left
        canvas.drawLine(l, t, l + hLen, t, handlePaint)
        canvas.drawLine(l, t, l, t + hLen, handlePaint)
        // Top-right
        canvas.drawLine(r - hLen, t, r, t, handlePaint)
        canvas.drawLine(r, t, r, t + hLen, handlePaint)
        // Bottom-left
        canvas.drawLine(l, b - hLen, l, b, handlePaint)
        canvas.drawLine(l, b, l + hLen, b, handlePaint)
        // Bottom-right
        canvas.drawLine(r - hLen, b, r, b, handlePaint)
        canvas.drawLine(r, b - hLen, r, b, handlePaint)
    }

    private fun detectDragMode(x: Float, y: Float): DragMode {
        val nearL = abs(x - cropRect.left) <= hitSlop
        val nearR = abs(x - cropRect.right) <= hitSlop
        val nearT = abs(y - cropRect.top) <= hitSlop
        val nearB = abs(y - cropRect.bottom) <= hitSlop

        return when {
            nearL && nearT -> DragMode.TOP_LEFT
            nearR && nearT -> DragMode.TOP_RIGHT
            nearL && nearB -> DragMode.BOTTOM_LEFT
            nearR && nearB -> DragMode.BOTTOM_RIGHT
            nearL && y in cropRect.top..cropRect.bottom -> DragMode.LEFT
            nearR && y in cropRect.top..cropRect.bottom -> DragMode.RIGHT
            nearT && x in cropRect.left..cropRect.right -> DragMode.TOP
            nearB && x in cropRect.left..cropRect.right -> DragMode.BOTTOM
            cropRect.contains(x, y) -> DragMode.MOVE
            else -> DragMode.NONE
        }
    }

    private fun applyDrag(dx: Float, dy: Float) {
        if (dragMode == DragMode.MOVE) {
            val w = cropRect.width()
            val h = cropRect.height()
            val newL = (cropRect.left + dx).coerceIn(imageBounds.left, imageBounds.right - w)
            val newT = (cropRect.top + dy).coerceIn(imageBounds.top, imageBounds.bottom - h)
            cropRect.set(newL, newT, newL + w, newT + h)
            return
        }

        val ratio = aspectRatio
        when (dragMode) {
            DragMode.LEFT -> cropRect.left = (cropRect.left + dx).coerceIn(imageBounds.left, cropRect.right - minCropPx)
            DragMode.RIGHT -> cropRect.right = (cropRect.right + dx).coerceIn(cropRect.left + minCropPx, imageBounds.right)
            DragMode.TOP -> cropRect.top = (cropRect.top + dy).coerceIn(imageBounds.top, cropRect.bottom - minCropPx)
            DragMode.BOTTOM -> cropRect.bottom = (cropRect.bottom + dy).coerceIn(cropRect.top + minCropPx, imageBounds.bottom)
            DragMode.TOP_LEFT -> {
                cropRect.left = (cropRect.left + dx).coerceIn(imageBounds.left, cropRect.right - minCropPx)
                cropRect.top = (cropRect.top + dy).coerceIn(imageBounds.top, cropRect.bottom - minCropPx)
            }
            DragMode.TOP_RIGHT -> {
                cropRect.right = (cropRect.right + dx).coerceIn(cropRect.left + minCropPx, imageBounds.right)
                cropRect.top = (cropRect.top + dy).coerceIn(imageBounds.top, cropRect.bottom - minCropPx)
            }
            DragMode.BOTTOM_LEFT -> {
                cropRect.left = (cropRect.left + dx).coerceIn(imageBounds.left, cropRect.right - minCropPx)
                cropRect.bottom = (cropRect.bottom + dy).coerceIn(cropRect.top + minCropPx, imageBounds.bottom)
            }
            DragMode.BOTTOM_RIGHT -> {
                cropRect.right = (cropRect.right + dx).coerceIn(cropRect.left + minCropPx, imageBounds.right)
                cropRect.bottom = (cropRect.bottom + dy).coerceIn(cropRect.top + minCropPx, imageBounds.bottom)
            }
            else -> {}
        }

        if (ratio != null) {
            enforceRatioAfterDrag(ratio)
        }
    }

    private fun enforceRatioAfterDrag(ratio: Float) {
        var w = cropRect.width().coerceAtLeast(minCropPx)
        var h = w / ratio
        if (h < minCropPx) {
            h = minCropPx
            w = h * ratio
        }
        when (dragMode) {
            DragMode.TOP_LEFT, DragMode.LEFT, DragMode.TOP -> {
                val anchorR = cropRect.right
                val anchorB = cropRect.bottom
                if (anchorR - w < imageBounds.left) {
                    w = anchorR - imageBounds.left
                    h = w / ratio
                }
                if (anchorB - h < imageBounds.top) {
                    h = anchorB - imageBounds.top
                    w = h * ratio
                }
                cropRect.set(anchorR - w, anchorB - h, anchorR, anchorB)
            }
            DragMode.TOP_RIGHT -> {
                val anchorL = cropRect.left
                val anchorB = cropRect.bottom
                if (anchorL + w > imageBounds.right) {
                    w = imageBounds.right - anchorL
                    h = w / ratio
                }
                if (anchorB - h < imageBounds.top) {
                    h = anchorB - imageBounds.top
                    w = h * ratio
                }
                cropRect.set(anchorL, anchorB - h, anchorL + w, anchorB)
            }
            DragMode.BOTTOM_LEFT -> {
                val anchorR = cropRect.right
                val anchorT = cropRect.top
                if (anchorR - w < imageBounds.left) {
                    w = anchorR - imageBounds.left
                    h = w / ratio
                }
                if (anchorT + h > imageBounds.bottom) {
                    h = imageBounds.bottom - anchorT
                    w = h * ratio
                }
                cropRect.set(anchorR - w, anchorT, anchorR, anchorT + h)
            }
            else -> {
                val anchorL = cropRect.left
                val anchorT = cropRect.top
                if (anchorL + w > imageBounds.right) {
                    w = imageBounds.right - anchorL
                    h = w / ratio
                }
                if (anchorT + h > imageBounds.bottom) {
                    h = imageBounds.bottom - anchorT
                    w = h * ratio
                }
                cropRect.set(anchorL, anchorT, anchorL + w, anchorT + h)
            }
        }
    }

    private fun clampCropRect() {
        if (imageBounds.width() <= 0f || imageBounds.height() <= 0f) return
        val w = cropRect.width().coerceIn(minCropPx.coerceAtMost(imageBounds.width()), imageBounds.width())
        val h = cropRect.height().coerceIn(minCropPx.coerceAtMost(imageBounds.height()), imageBounds.height())
        val l = cropRect.left.coerceIn(imageBounds.left, imageBounds.right - w)
        val t = cropRect.top.coerceIn(imageBounds.top, imageBounds.bottom - h)
        cropRect.set(l, t, l + w, t + h)
    }
}
