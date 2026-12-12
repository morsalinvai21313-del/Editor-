package com.example.ui.widgets

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import androidx.core.content.ContextCompat
import com.example.R
import com.example.engine.CanvasCoordinateMapper
import com.example.engine.ImageOverlayRenderer
import com.example.engine.ObjectAlignmentManager
import com.example.engine.ObjectTransformManager
import com.example.engine.OverlayHitBox
import com.example.model.EditorSnapshot
import com.example.model.LayerBlendMode
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.roundToInt

class OverlayCanvasView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private enum class DragHandle {
        NONE,
        MOVE,
        CORNER_TL,
        CORNER_TR,
        CORNER_BL,
        CORNER_BR,
        ROTATE
    }

    private val density = resources.displayMetrics.density
    private val touchSlopPx = 14f * density
    private val handleHitRadiusPx = 26f * density
    private val rotateHandleOffsetPx = 28f * density

    private val selectionPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.accent_coral)
        style = Paint.Style.STROKE
        strokeWidth = 2f * density
        pathEffect = DashPathEffect(floatArrayOf(8f * density, 5f * density), 0f)
    }

    private val lockedSelectionPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFFFB74D.toInt()
        style = Paint.Style.STROKE
        strokeWidth = 2f * density
        pathEffect = DashPathEffect(floatArrayOf(4f * density, 4f * density), 0f)
    }

    private val stemPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.accent_coral)
        style = Paint.Style.STROKE
        strokeWidth = 1.8f * density
    }

    private val handleFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.accent_coral)
        style = Paint.Style.FILL
    }

    private val rotateFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.FILL
    }

    private val handleStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.STROKE
        strokeWidth = 2f * density
    }

    private val rotateStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.accent_coral)
        style = Paint.Style.STROKE
        strokeWidth = 2f * density
    }

    private val guidePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF38BDF8.toInt()
        style = Paint.Style.STROKE
        strokeWidth = 1.5f * density
        pathEffect = DashPathEffect(floatArrayOf(6f * density, 4f * density), 0f)
    }

    private val canvasBoundaryPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0x44FFFFFF
        style = Paint.Style.STROKE
        strokeWidth = 1.2f * density
    }

    private val hudBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xD9121216.toInt()
        style = Paint.Style.FILL
    }

    private val hudTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = 11f * resources.displayMetrics.scaledDensity
        textAlign = Paint.Align.CENTER
    }

    private val loupeFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    private val loupeRingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.STROKE
        strokeWidth = 3f * density
    }

    private var imageRect = RectF()
    private var docWidth: Int = 1080
    private var docHeight: Int = 1080
    private var snapshot = EditorSnapshot()
    private var selectedLayerId: String? = null
    private var showSelectionOutline: Boolean = false
    private var hitBoxes: List<OverlayHitBox> = emptyList()

    private var eyedropperActive: Boolean = false
    private var sampleSourceBitmap: Bitmap? = null
    private var eyedropperTouchX: Float = -1f
    private var eyedropperTouchY: Float = -1f
    private var sampledPreviewColor: Int = Color.WHITE

    private var activeLayerId: String? = null
    private var activeDragHandle: DragHandle = DragHandle.NONE
    private var lastTouchX = 0f
    private var lastTouchY = 0f
    private var handlePrevScreenX = 0f
    private var handlePrevScreenY = 0f
    private var isMultiTouchGesture = false
    private var prevSpan = 0f
    private var prevAngleDeg = 0f
    private var activeGuideNormX: Float? = null
    private var activeGuideNormY: Float? = null
    private var lockNotifiedThisGesture = false

    var onLayerSelected: ((String) -> Unit)? = null
    var onLayerMoved: ((layerId: String, normX: Float, normY: Float) -> Unit)? = null
    var onLayerTransformGesture: ((layerId: String, scaleFactor: Float, deltaRotationDeg: Float) -> Unit)? = null
    var onLayerResized: ((layerId: String, factorX: Float, factorY: Float) -> Unit)? = null
    var onLayerRotated: ((layerId: String, angleDegrees: Float) -> Unit)? = null
    var onLayerDragFinished: (() -> Unit)? = null
    var onLockedLayerTouched: ((String) -> Unit)? = null
    var onColorSampled: ((colorInt: Int, commit: Boolean) -> Unit)? = null

    fun setState(
        bounds: RectF,
        newSnapshot: EditorSnapshot,
        selectedId: String?,
        showSelection: Boolean,
        isEyedropper: Boolean = false,
        bitmapForSampling: Bitmap? = null,
        documentWidth: Int = 1080,
        documentHeight: Int = 1080
    ) {
        imageRect.set(bounds)
        docWidth = documentWidth.coerceAtLeast(1)
        docHeight = documentHeight.coerceAtLeast(1)
        snapshot = newSnapshot
        selectedLayerId = selectedId
        showSelectionOutline = showSelection
        eyedropperActive = isEyedropper
        sampleSourceBitmap = bitmapForSampling
        if (!isEyedropper) {
            eyedropperTouchX = -1f
            eyedropperTouchY = -1f
        }
        invalidate()
    }

    fun updateImageBounds(bounds: RectF) {
        imageRect.set(bounds)
        invalidate()
    }

    private fun resolveSelectionHitBox(targetId: String?): OverlayHitBox? {
        if (targetId == null) return null
        if (snapshot.findGroup(targetId) != null) {
            val union = ImageOverlayRenderer.computeGroupUnionBox(snapshot, targetId, hitBoxes) ?: return null
            return OverlayHitBox(layerId = targetId, bounds = union)
        }
        return hitBoxes.firstOrNull { it.layerId == targetId }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (imageRect.width() <= 1f || imageRect.height() <= 1f) return

        val hasBlendedOverlay = snapshot.effectiveOverlayOrder().any { id ->
            snapshot.isOverlayVisibleInHierarchy(id) &&
                snapshot.getLayerBlendMode(id) != LayerBlendMode.NORMAL
        }
        if (hasBlendedOverlay) {
            sampleSourceBitmap?.takeIf { !it.isRecycled }?.let { backdrop ->
                canvas.drawBitmap(backdrop, null, imageRect, null)
            }
        }

        // Clip overlay artwork strictly to the active document rectangle so no bleed escapes canvas bounds
        canvas.save()
        canvas.clipRect(imageRect)
        hitBoxes = ImageOverlayRenderer.drawOverlays(
            context = context,
            canvas = canvas,
            imageRect = imageRect,
            snapshot = snapshot,
            usePreviewCache = true
        )
        canvas.restore()

        if (snapshot.hasOverlays() && (showSelectionOutline || activeLayerId != null || snapshot.constrainToCanvas)) {
            canvas.drawRect(imageRect, canvasBoundaryPaint)
        }

        // Smart Snapping Guides
        activeGuideNormX?.let { gx ->
            val xPx = imageRect.left + gx * imageRect.width()
            canvas.drawLine(xPx, imageRect.top, xPx, imageRect.bottom, guidePaint)
        }
        activeGuideNormY?.let { gy ->
            val yPx = imageRect.top + gy * imageRect.height()
            canvas.drawLine(imageRect.left, yPx, imageRect.right, yPx, guidePaint)
        }

        if (showSelectionOutline && selectedLayerId != null && !eyedropperActive) {
            val activeHit = resolveSelectionHitBox(selectedLayerId)
            if (activeHit != null && !activeHit.bounds.isEmpty) {
                val lockMode = snapshot.getOverlayLockMode(selectedLayerId)
                val isTransformLocked = lockMode.blocksTransform()
                val cx = activeHit.centerX
                val cy = activeHit.centerY
                val localRect = RectF(
                    cx - activeHit.halfWidth,
                    cy - activeHit.halfHeight,
                    cx + activeHit.halfWidth,
                    cy + activeHit.halfHeight
                )

                canvas.save()
                canvas.rotate(activeHit.rotationDegrees, cx, cy)
                canvas.drawRoundRect(
                    localRect,
                    6f * density,
                    6f * density,
                    if (lockMode.isLocked()) lockedSelectionPaint else selectionPaint
                )

                if (!isTransformLocked) {
                    val hr = 5.5f * density
                    drawCornerHandle(canvas, localRect.left, localRect.top, hr)
                    drawCornerHandle(canvas, localRect.right, localRect.top, hr)
                    drawCornerHandle(canvas, localRect.left, localRect.bottom, hr)
                    drawCornerHandle(canvas, localRect.right, localRect.bottom, hr)

                    val rotX = localRect.centerX()
                    val rotY = localRect.top - rotateHandleOffsetPx
                    canvas.drawLine(localRect.centerX(), localRect.top, rotX, rotY + hr, stemPaint)
                    canvas.drawCircle(rotX, rotY, hr * 1.15f, rotateFillPaint)
                    canvas.drawCircle(rotX, rotY, hr * 1.15f, rotateStrokePaint)

                    if (activeDragHandle == DragHandle.ROTATE) {
                        val deg = ObjectTransformManager.getTransformInfo(
                            snapshot,
                            selectedLayerId,
                            docWidth,
                            docHeight
                        )?.rotationDegrees?.roundToInt() ?: 0
                        val screenKnob = CanvasCoordinateMapper.rotatePoint(
                            rotX,
                            rotY,
                            cx,
                            cy,
                            activeHit.rotationDegrees
                        )
                        canvas.restore()
                        val hudY = (screenKnob.y - 24f * density).coerceAtLeast(18f * density)
                        val hudX = screenKnob.x.coerceIn(28f * density, width - 28f * density)
                        val pillRect = RectF(
                            hudX - 24f * density,
                            hudY - 11f * density,
                            hudX + 24f * density,
                            hudY + 11f * density
                        )
                        canvas.drawRoundRect(pillRect, 10f * density, 10f * density, hudBgPaint)
                        canvas.drawText("${deg}°", hudX, hudY + 4f * density, hudTextPaint)
                    } else {
                        canvas.restore()
                    }
                } else {
                    canvas.restore()
                }
            }
        }

        if (eyedropperActive && eyedropperTouchX >= 0f && eyedropperTouchY >= 0f) {
            val radius = 26f * density
            val cy = (eyedropperTouchY - 52f * density).coerceAtLeast(radius + 8f * density)
            loupeFillPaint.color = sampledPreviewColor
            canvas.drawCircle(eyedropperTouchX, cy, radius, loupeFillPaint)
            canvas.drawCircle(eyedropperTouchX, cy, radius, loupeRingPaint)
            canvas.drawCircle(eyedropperTouchX, eyedropperTouchY, 5f * density, loupeRingPaint)
        }
    }

    private fun drawCornerHandle(canvas: Canvas, cx: Float, cy: Float, r: Float) {
        canvas.drawCircle(cx, cy, r, handleFillPaint)
        canvas.drawCircle(cx, cy, r, handleStrokePaint)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (imageRect.width() <= 1f || imageRect.height() <= 1f) return false

        if (eyedropperActive) {
            return handleEyedropperTouch(event)
        }

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                lockNotifiedThisGesture = false
                activeGuideNormX = null
                activeGuideNormY = null

                // 1. Check active selection transform handles first (inverse-rotated into object space)
                if (showSelectionOutline && selectedLayerId != null) {
                    val selId = selectedLayerId!!
                    val activeHit = resolveSelectionHitBox(selId)
                    if (activeHit != null && !activeHit.bounds.isEmpty) {
                        val handle = hitTestTransformHandle(activeHit, event.x, event.y)
                        if (handle != DragHandle.NONE) {
                            if (snapshot.getOverlayLockMode(selId).blocksTransform()) {
                                onLockedLayerTouched?.invoke(selId)
                                lockNotifiedThisGesture = true
                                activeLayerId = selId
                                activeDragHandle = DragHandle.NONE
                                return true
                            }
                            activeLayerId = selId
                            activeDragHandle = handle
                            lastTouchX = event.x
                            lastTouchY = event.y
                            handlePrevScreenX = event.x
                            handlePrevScreenY = event.y
                            onLayerSelected?.invoke(selId)
                            invalidate()
                            return true
                        }
                    }
                }

                // 2. Check object hitboxes top-to-bottom using oriented hit-testing
                val hit = hitBoxes.asReversed().firstOrNull { box ->
                    CanvasCoordinateMapper.isPointInsideOrientedBox(
                        px = event.x,
                        py = event.y,
                        cx = box.centerX,
                        cy = box.centerY,
                        halfWidth = box.halfWidth,
                        halfHeight = box.halfHeight,
                        rotationDegrees = box.rotationDegrees,
                        slopPx = touchSlopPx
                    )
                } ?: return false

                val parentGroupId = snapshot.getOverlayParentGroupId(hit.layerId)
                val targetId = if (parentGroupId != null && selectedLayerId == parentGroupId) {
                    parentGroupId
                } else {
                    hit.layerId
                }

                activeLayerId = targetId
                activeDragHandle = DragHandle.MOVE
                lastTouchX = event.x
                lastTouchY = event.y
                isMultiTouchGesture = false
                onLayerSelected?.invoke(targetId)
                if (snapshot.getOverlayLockMode(targetId).blocksMove()) {
                    onLockedLayerTouched?.invoke(targetId)
                    lockNotifiedThisGesture = true
                }
                return true
            }

            MotionEvent.ACTION_POINTER_DOWN -> {
                val id = activeLayerId
                if (id != null && event.pointerCount >= 2) {
                    if (snapshot.getOverlayLockMode(id).blocksTransform()) {
                        if (!lockNotifiedThisGesture) {
                            onLockedLayerTouched?.invoke(id)
                            lockNotifiedThisGesture = true
                        }
                        return true
                    }
                    isMultiTouchGesture = true
                    activeDragHandle = DragHandle.NONE
                    prevSpan = pointerSpan(event)
                    prevAngleDeg = pointerAngle(event)
                    return true
                }
            }

            MotionEvent.ACTION_MOVE -> {
                val id = activeLayerId ?: return false
                val lock = snapshot.getOverlayLockMode(id)

                if (isMultiTouchGesture && event.pointerCount >= 2) {
                    if (lock.blocksTransform()) return true
                    val curSpan = pointerSpan(event)
                    val curAngle = pointerAngle(event)
                    val scaleFactor = if (prevSpan > 12f) (curSpan / prevSpan).coerceIn(0.85f, 1.18f) else 1f
                    var dAngle = curAngle - prevAngleDeg
                    if (dAngle > 180f) dAngle -= 360f
                    if (dAngle < -180f) dAngle += 360f
                    prevSpan = curSpan
                    prevAngleDeg = curAngle
                    onLayerTransformGesture?.invoke(id, scaleFactor, dAngle)
                    return true
                }

                val activeHit = resolveSelectionHitBox(id)
                when (activeDragHandle) {
                    DragHandle.ROTATE -> {
                        if (lock.blocksTransform()) return true
                        if (activeHit != null) {
                            val angleRad = atan2(
                                (event.y - activeHit.centerY).toDouble(),
                                (event.x - activeHit.centerX).toDouble()
                            )
                            val deg = ObjectTransformManager.wrapDegrees(Math.toDegrees(angleRad).toFloat() + 90f)
                            onLayerRotated?.invoke(id, deg)
                            invalidate()
                        }
                        return true
                    }

                    DragHandle.CORNER_TL,
                    DragHandle.CORNER_TR,
                    DragHandle.CORNER_BL,
                    DragHandle.CORNER_BR -> {
                        if (lock.blocksTransform()) return true
                        if (activeHit != null) {
                            val (fx, fy) = CanvasCoordinateMapper.computeOrientedCornerScaleFactors(
                                screenPrevX = handlePrevScreenX,
                                screenPrevY = handlePrevScreenY,
                                screenCurX = event.x,
                                screenCurY = event.y,
                                centerX = activeHit.centerX,
                                centerY = activeHit.centerY,
                                rotationDegrees = activeHit.rotationDegrees,
                                aspectLocked = snapshot.isAspectLocked(id)
                            )
                            if (hypot((event.x - activeHit.centerX).toDouble(), (event.y - activeHit.centerY).toDouble()) >= 12.0) {
                                handlePrevScreenX = event.x
                                handlePrevScreenY = event.y
                            }
                            onLayerResized?.invoke(id, fx, fy)
                        }
                        return true
                    }

                    DragHandle.MOVE -> {
                        if (lock.blocksMove()) return true
                        val prevNorm = CanvasCoordinateMapper.screenToNormalized(lastTouchX, lastTouchY, imageRect)
                        val curNorm = CanvasCoordinateMapper.screenToNormalized(event.x, event.y, imageRect)
                        val normDx = curNorm.x - prevNorm.x
                        val normDy = curNorm.y - prevNorm.y
                        lastTouchX = event.x
                        lastTouchY = event.y

                        val info = ObjectTransformManager.getTransformInfo(snapshot, id, docWidth, docHeight)
                            ?: return false
                        val rawX = info.x + normDx
                        val rawY = info.y + normDy
                        val snapped = ObjectAlignmentManager.snapPosition(
                            snapshot = snapshot,
                            movingId = id,
                            rawX = rawX,
                            rawY = rawY,
                            canvasWidth = docWidth,
                            canvasHeight = docHeight
                        )
                        activeGuideNormX = snapped.verticalGuideNormX
                        activeGuideNormY = snapped.horizontalGuideNormY
                        onLayerMoved?.invoke(id, snapped.x, snapped.y)
                        invalidate()
                        return true
                    }

                    DragHandle.NONE -> return true
                }
            }

            MotionEvent.ACTION_POINTER_UP -> {
                if (event.pointerCount <= 2) {
                    isMultiTouchGesture = false
                    val remainingIdx = if (event.actionIndex == 0) 1 else 0
                    if (remainingIdx < event.pointerCount) {
                        lastTouchX = event.getX(remainingIdx)
                        lastTouchY = event.getY(remainingIdx)
                    }
                }
                return activeLayerId != null
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (activeLayerId != null) {
                    val wasLocked = snapshot.getOverlayLockMode(activeLayerId).blocksMove() &&
                        snapshot.getOverlayLockMode(activeLayerId).blocksTransform()
                    activeLayerId = null
                    activeDragHandle = DragHandle.NONE
                    isMultiTouchGesture = false
                    activeGuideNormX = null
                    activeGuideNormY = null
                    lockNotifiedThisGesture = false
                    invalidate()
                    if (!wasLocked) {
                        onLayerDragFinished?.invoke()
                    }
                    return true
                }
            }
        }
        return false
    }

    private fun hitTestTransformHandle(activeHit: OverlayHitBox, screenX: Float, screenY: Float): DragHandle {
        val local = CanvasCoordinateMapper.inverseRotatePoint(
            px = screenX,
            py = screenY,
            cx = activeHit.centerX,
            cy = activeHit.centerY,
            rotationDegrees = activeHit.rotationDegrees
        )
        val left = activeHit.centerX - activeHit.halfWidth
        val right = activeHit.centerX + activeHit.halfWidth
        val top = activeHit.centerY - activeHit.halfHeight
        val bottom = activeHit.centerY + activeHit.halfHeight

        val rotX = activeHit.centerX
        val rotY = top - rotateHandleOffsetPx
        if (hypot((local.x - rotX).toDouble(), (local.y - rotY).toDouble()) <= handleHitRadiusPx) {
            return DragHandle.ROTATE
        }
        if (hypot((local.x - left).toDouble(), (local.y - top).toDouble()) <= handleHitRadiusPx) {
            return DragHandle.CORNER_TL
        }
        if (hypot((local.x - right).toDouble(), (local.y - top).toDouble()) <= handleHitRadiusPx) {
            return DragHandle.CORNER_TR
        }
        if (hypot((local.x - left).toDouble(), (local.y - bottom).toDouble()) <= handleHitRadiusPx) {
            return DragHandle.CORNER_BL
        }
        if (hypot((local.x - right).toDouble(), (local.y - bottom).toDouble()) <= handleHitRadiusPx) {
            return DragHandle.CORNER_BR
        }
        return DragHandle.NONE
    }

    private fun handleEyedropperTouch(event: MotionEvent): Boolean {
        val x = event.x.coerceIn(imageRect.left, imageRect.right)
        val y = event.y.coerceIn(imageRect.top, imageRect.bottom)
        eyedropperTouchX = x
        eyedropperTouchY = y

        val bmp = sampleSourceBitmap
        if (bmp != null && !bmp.isRecycled && imageRect.width() > 1f && imageRect.height() > 1f) {
            val u = ((x - imageRect.left) / imageRect.width()).coerceIn(0f, 1f)
            val v = ((y - imageRect.top) / imageRect.height()).coerceIn(0f, 1f)
            val px = (u * (bmp.width - 1)).roundToInt().coerceIn(0, bmp.width - 1)
            val py = (v * (bmp.height - 1)).roundToInt().coerceIn(0, bmp.height - 1)
            sampledPreviewColor = bmp.getPixel(px, py)
        }

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                onColorSampled?.invoke(sampledPreviewColor, false)
                invalidate()
                return true
            }
            MotionEvent.ACTION_UP -> {
                onColorSampled?.invoke(sampledPreviewColor, true)
                invalidate()
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                invalidate()
                return true
            }
        }
        return true
    }

    private fun pointerSpan(e: MotionEvent): Float {
        return hypot((e.getX(1) - e.getX(0)).toDouble(), (e.getY(1) - e.getY(0)).toDouble()).toFloat()
    }

    private fun pointerAngle(e: MotionEvent): Float {
        val dx = e.getX(1) - e.getX(0)
        val dy = e.getY(1) - e.getY(0)
        return Math.toDegrees(atan2(dy.toDouble(), dx.toDouble())).toFloat()
    }
}
