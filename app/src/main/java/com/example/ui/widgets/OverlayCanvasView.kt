package com.example.ui.widgets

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
import com.example.R
import com.example.engine.CanvasCoordinateMapper
import com.example.engine.ImageOverlayRenderer
import com.example.engine.ObjectAlignmentManager
import com.example.engine.ObjectTransformManager
import com.example.engine.OverlayHitBox
import com.example.engine.VectorPathEngine
import com.example.model.EditorSnapshot
import com.example.model.LayerBlendMode
import com.example.model.VectorPointMode
import com.example.model.VectorToolMode
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.min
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
        ROTATE,
        VECTOR_NODE,
        VECTOR_HANDLE_IN,
        VECTOR_HANDLE_OUT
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

    private val vectorHandleLinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF38BDF8.toInt()
        style = Paint.Style.STROKE
        strokeWidth = 1.6f * density
    }

    private val vectorNodeFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.FILL
    }

    private val vectorNodeSelectedFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.accent_coral)
        style = Paint.Style.FILL
    }

    private val vectorNodeStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF38BDF8.toInt()
        style = Paint.Style.STROKE
        strokeWidth = 2f * density
    }

    private val freehandPreviewPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF38BDF8.toInt()
        style = Paint.Style.STROKE
        strokeWidth = 3f * density
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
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

    private var vectorToolMode: VectorToolMode = VectorToolMode.NONE
    private var selectedVectorSubpathIdx: Int = 0
    private var selectedVectorPointIdx: Int? = null
    private var activeVectorSubpathIdx: Int = 0
    private var activeVectorPointIdx: Int = -1
    private val freehandStrokeDocNorm = mutableListOf<Pair<Float, Float>>()
    private val freehandPreviewPath = Path()
    private var lastVectorTapTimeMs = 0L
    private var lastVectorTapPointIdx = -1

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

    private var hasPendingGestureChanges = false
    private var gestureMoved = false
    private var pendingMoveNormX = 0f
    private var pendingMoveNormY = 0f
    private var gestureRotated = false
    private var pendingRotateDeg = 0f
    private var gestureResized = false
    private var resizeStartWidthPx = 0f
    private var resizeStartHeightPx = 0f
    private var resizeStartGroupScale = 0f
    private var gesturePinched = false
    private var pinchStartWidthPx = 0f
    private var pinchStartGroupScale = 0f
    private var pinchStartRotationDeg = 0f

    var onLayerSelected: ((String) -> Unit)? = null
    var onLayerMoved: ((layerId: String, normX: Float, normY: Float) -> Unit)? = null
    var onLayerTransformGesture: ((layerId: String, scaleFactor: Float, deltaRotationDeg: Float) -> Unit)? = null
    var onLayerResized: ((layerId: String, factorX: Float, factorY: Float) -> Unit)? = null
    var onLayerRotated: ((layerId: String, angleDegrees: Float) -> Unit)? = null
    var onLayerDragFinished: (() -> Unit)? = null
    var onLockedLayerTouched: ((String) -> Unit)? = null
    var onColorSampled: ((colorInt: Int, commit: Boolean) -> Unit)? = null

    // Vector Shape Studio interactive callbacks
    var onVectorPenPointAdded: ((docNormX: Float, docNormY: Float, isBezier: Boolean) -> Unit)? = null
    var onVectorFreehandStroke: ((docNormPoints: List<Pair<Float, Float>>) -> Unit)? = null
    var onVectorNodeSelected: ((subpathIdx: Int, pointIdx: Int) -> Unit)? = null
    var onVectorNodeMoved: ((subpathIdx: Int, pointIdx: Int, shapeNormX: Float, shapeNormY: Float) -> Unit)? = null
    var onVectorHandleMoved: ((subpathIdx: Int, pointIdx: Int, isOutHandle: Boolean, shapeNormX: Float, shapeNormY: Float) -> Unit)? = null
    var onVectorNodeDoubleTapped: ((subpathIdx: Int, pointIdx: Int) -> Unit)? = null

    fun setState(
        bounds: RectF,
        newSnapshot: EditorSnapshot,
        selectedId: String?,
        showSelection: Boolean,
        isEyedropper: Boolean = false,
        bitmapForSampling: Bitmap? = null,
        documentWidth: Int = 1080,
        documentHeight: Int = 1080,
        activeVectorToolMode: VectorToolMode = VectorToolMode.NONE,
        activeVectorSubpathIndex: Int = 0,
        activeVectorPointIndex: Int? = null
    ) {
        val effW = documentWidth.coerceAtLeast(1)
        val effH = documentHeight.coerceAtLeast(1)
        val sameBounds = imageRect == bounds
        val sameSnapshot = hasPendingGestureChanges && activeLayerId != null || snapshot == newSnapshot
        if (sameBounds &&
            sameSnapshot &&
            selectedLayerId == selectedId &&
            showSelectionOutline == showSelection &&
            eyedropperActive == isEyedropper &&
            sampleSourceBitmap === bitmapForSampling &&
            docWidth == effW &&
            docHeight == effH &&
            vectorToolMode == activeVectorToolMode &&
            selectedVectorSubpathIdx == activeVectorSubpathIndex &&
            selectedVectorPointIdx == activeVectorPointIndex
        ) {
            return
        }
        imageRect.set(bounds)
        docWidth = effW
        docHeight = effH
        if (!hasPendingGestureChanges || activeLayerId == null) {
            snapshot = newSnapshot
        }
        selectedLayerId = selectedId
        showSelectionOutline = showSelection
        eyedropperActive = isEyedropper
        sampleSourceBitmap = bitmapForSampling
        vectorToolMode = activeVectorToolMode
        selectedVectorSubpathIdx = activeVectorSubpathIndex
        selectedVectorPointIdx = activeVectorPointIndex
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
            return ImageOverlayRenderer.computeGroupOrientedHitBox(snapshot, targetId, hitBoxes)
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

        canvas.save()
        canvas.clipRect(imageRect)
        if (hasBlendedOverlay) {
            sampleSourceBitmap?.takeIf { !it.isRecycled }?.let { backdrop ->
                canvas.drawBitmap(backdrop, null, imageRect, null)
            }
        }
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

        activeGuideNormX?.let { gx ->
            val xPx = imageRect.left + gx * imageRect.width()
            canvas.drawLine(xPx, imageRect.top, xPx, imageRect.bottom, guidePaint)
        }
        activeGuideNormY?.let { gy ->
            val yPx = imageRect.top + gy * imageRect.height()
            canvas.drawLine(imageRect.left, yPx, imageRect.right, yPx, guidePaint)
        }

        // Render live freehand preview stroke when drawing
        if (vectorToolMode == VectorToolMode.FREEHAND && !freehandPreviewPath.isEmpty) {
            canvas.drawPath(freehandPreviewPath, freehandPreviewPaint)
        }

        if (showSelectionOutline && selectedLayerId != null && !eyedropperActive) {
            val activeHit = resolveSelectionHitBox(selectedLayerId)
            val selShape = snapshot.findShapeLayer(selectedLayerId)
            if (vectorToolMode == VectorToolMode.NODE_EDIT && selShape != null) {
                drawVectorNodeOverlay(canvas, selShape)
            } else if (activeHit != null && !activeHit.bounds.isEmpty) {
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

    private fun computeShapeScreenRect(shape: com.example.model.ShapeOverlayLayer): RectF {
        val shortSide = min(imageRect.width(), imageRect.height())
        val cx = imageRect.left + shape.x * imageRect.width()
        val cy = imageRect.top + shape.y * imageRect.height()
        val w = (shape.widthRatio * shortSide).coerceAtLeast(16f)
        val h = (shape.heightRatio * shortSide).coerceAtLeast(12f)
        return RectF(cx - w * 0.5f, cy - h * 0.5f, cx + w * 0.5f, cy + h * 0.5f)
    }

    private fun shapeNormToScreen(
        rect: RectF,
        rotationDeg: Float,
        nx: Float,
        ny: Float
    ): android.graphics.PointF {
        val px = rect.left + nx * rect.width()
        val py = rect.top + ny * rect.height()
        return CanvasCoordinateMapper.rotatePoint(px, py, rect.centerX(), rect.centerY(), rotationDeg)
    }

    private fun screenToShapeNorm(
        rect: RectF,
        rotationDeg: Float,
        sx: Float,
        sy: Float
    ): Pair<Float, Float> {
        val unrot = CanvasCoordinateMapper.inverseRotatePoint(sx, sy, rect.centerX(), rect.centerY(), rotationDeg)
        val nx = (unrot.x - rect.left) / rect.width().coerceAtLeast(1f)
        val ny = (unrot.y - rect.top) / rect.height().coerceAtLeast(1f)
        return nx to ny
    }

    private fun drawVectorNodeOverlay(canvas: Canvas, shape: com.example.model.ShapeOverlayLayer) {
        val rect = computeShapeScreenRect(shape)
        val vec = VectorPathEngine.toNormalizedVectorPath(shape)
        canvas.save()
        canvas.rotate(shape.rotationDegrees, rect.centerX(), rect.centerY())
        canvas.drawRect(rect, selectionPaint)
        canvas.restore()

        val nodeRadius = 6f * density
        val handleRadius = 4.5f * density

        vec.subpaths.forEachIndexed { sIdx, sub ->
            sub.points.forEachIndexed { pIdx, pt ->
                val anchor = shapeNormToScreen(rect, shape.rotationDegrees, pt.x, pt.y)
                if (kotlin.math.abs(pt.inDx) > 1e-4f || kotlin.math.abs(pt.inDy) > 1e-4f) {
                    val hIn = shapeNormToScreen(rect, shape.rotationDegrees, pt.x + pt.inDx, pt.y + pt.inDy)
                    canvas.drawLine(anchor.x, anchor.y, hIn.x, hIn.y, vectorHandleLinePaint)
                    canvas.drawCircle(hIn.x, hIn.y, handleRadius, vectorNodeFillPaint)
                    canvas.drawCircle(hIn.x, hIn.y, handleRadius, vectorHandleLinePaint)
                }
                if (kotlin.math.abs(pt.outDx) > 1e-4f || kotlin.math.abs(pt.outDy) > 1e-4f) {
                    val hOut = shapeNormToScreen(rect, shape.rotationDegrees, pt.x + pt.outDx, pt.y + pt.outDy)
                    canvas.drawLine(anchor.x, anchor.y, hOut.x, hOut.y, vectorHandleLinePaint)
                    canvas.drawCircle(hOut.x, hOut.y, handleRadius, vectorNodeFillPaint)
                    canvas.drawCircle(hOut.x, hOut.y, handleRadius, vectorHandleLinePaint)
                }

                val isSelected = sIdx == selectedVectorSubpathIdx && pIdx == selectedVectorPointIdx
                val fillP = if (isSelected) vectorNodeSelectedFillPaint else vectorNodeFillPaint
                if (pt.mode == VectorPointMode.CORNER) {
                    canvas.drawRect(
                        anchor.x - nodeRadius,
                        anchor.y - nodeRadius,
                        anchor.x + nodeRadius,
                        anchor.y + nodeRadius,
                        fillP
                    )
                    canvas.drawRect(
                        anchor.x - nodeRadius,
                        anchor.y - nodeRadius,
                        anchor.x + nodeRadius,
                        anchor.y + nodeRadius,
                        vectorNodeStrokePaint
                    )
                } else {
                    canvas.drawCircle(anchor.x, anchor.y, nodeRadius, fillP)
                    canvas.drawCircle(anchor.x, anchor.y, nodeRadius, vectorNodeStrokePaint)
                }
            }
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

        if (vectorToolMode == VectorToolMode.PEN || vectorToolMode == VectorToolMode.BEZIER) {
            if (event.actionMasked == MotionEvent.ACTION_DOWN) {
                val norm = CanvasCoordinateMapper.screenToNormalized(event.x, event.y, imageRect)
                onVectorPenPointAdded?.invoke(
                    norm.x.coerceIn(0.02f, 0.98f),
                    norm.y.coerceIn(0.02f, 0.98f),
                    vectorToolMode == VectorToolMode.BEZIER
                )
                return true
            }
            return true
        }

        if (vectorToolMode == VectorToolMode.FREEHAND) {
            val norm = CanvasCoordinateMapper.screenToNormalized(event.x, event.y, imageRect)
            val nx = norm.x.coerceIn(0.02f, 0.98f)
            val ny = norm.y.coerceIn(0.02f, 0.98f)
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    freehandStrokeDocNorm.clear()
                    freehandPreviewPath.reset()
                    freehandStrokeDocNorm.add(nx to ny)
                    freehandPreviewPath.moveTo(event.x, event.y)
                    invalidate()
                    return true
                }
                MotionEvent.ACTION_MOVE -> {
                    freehandStrokeDocNorm.add(nx to ny)
                    freehandPreviewPath.lineTo(event.x, event.y)
                    invalidate()
                    return true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (freehandStrokeDocNorm.size >= 2) {
                        onVectorFreehandStroke?.invoke(freehandStrokeDocNorm.toList())
                    }
                    freehandStrokeDocNorm.clear()
                    freehandPreviewPath.reset()
                    invalidate()
                    return true
                }
            }
            return true
        }

        if (vectorToolMode == VectorToolMode.NODE_EDIT && selectedLayerId != null) {
            val shape = snapshot.findShapeLayer(selectedLayerId)
            if (shape != null) {
                val handled = handleVectorNodeEditTouch(event, shape)
                if (handled) return true
            }
        }

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                lockNotifiedThisGesture = false
                activeGuideNormX = null
                activeGuideNormY = null
                resetPendingGestureTracking()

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
                            captureResizeStart(selId)
                            onLayerSelected?.invoke(selId)
                            invalidate()
                            return true
                        }
                    }
                }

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
                val selectedParentGroupId = selectedLayerId?.let { snapshot.getOverlayParentGroupId(it) }
                val targetId = if (parentGroupId != null && selectedParentGroupId != parentGroupId) {
                    parentGroupId
                } else {
                    hit.layerId
                }

                activeLayerId = targetId
                selectedLayerId = targetId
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
                    flushPendingSingleFingerGesture(id)
                    isMultiTouchGesture = true
                    activeDragHandle = DragHandle.NONE
                    prevSpan = pointerSpan(event)
                    prevAngleDeg = pointerAngle(event)
                    capturePinchStart(id)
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

                    val scaled = ObjectTransformManager.resizeObjectByFactors(
                        snapshot = snapshot,
                        targetId = id,
                        scaleFactorX = scaleFactor,
                        scaleFactorY = scaleFactor,
                        canvasWidth = docWidth,
                        canvasHeight = docHeight
                    )
                    snapshot = ObjectTransformManager.setObjectRotation(
                        snapshot = scaled,
                        targetId = id,
                        angleDegrees = dAngle,
                        isDelta = true,
                        canvasWidth = docWidth,
                        canvasHeight = docHeight
                    )
                    gesturePinched = true
                    hasPendingGestureChanges = true
                    invalidate()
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
                            snapshot = ObjectTransformManager.setObjectRotation(
                                snapshot = snapshot,
                                targetId = id,
                                angleDegrees = deg,
                                isDelta = false,
                                canvasWidth = docWidth,
                                canvasHeight = docHeight
                            )
                            gestureRotated = true
                            pendingRotateDeg = deg
                            hasPendingGestureChanges = true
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
                            snapshot = ObjectTransformManager.resizeObjectByFactors(
                                snapshot = snapshot,
                                targetId = id,
                                scaleFactorX = fx,
                                scaleFactorY = fy,
                                canvasWidth = docWidth,
                                canvasHeight = docHeight
                            )
                            gestureResized = true
                            hasPendingGestureChanges = true
                            invalidate()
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
                        snapshot = ObjectTransformManager.moveObject(
                            snapshot = snapshot,
                            targetId = id,
                            newX = snapped.x,
                            newY = snapped.y,
                            canvasWidth = docWidth,
                            canvasHeight = docHeight
                        )
                        gestureMoved = true
                        pendingMoveNormX = snapped.x
                        pendingMoveNormY = snapped.y
                        hasPendingGestureChanges = true
                        invalidate()
                        return true
                    }

                    else -> return true
                }
            }

            MotionEvent.ACTION_POINTER_UP -> {
                val id = activeLayerId
                if (event.pointerCount <= 2) {
                    if (id != null && gesturePinched) {
                        flushPendingPinchGesture(id)
                    }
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
                val id = activeLayerId
                if (id != null) {
                    val wasLocked = snapshot.getOverlayLockMode(id).blocksMove() &&
                        snapshot.getOverlayLockMode(id).blocksTransform()
                    flushPendingSingleFingerGesture(id)
                    flushPendingPinchGesture(id)
                    resetPendingGestureTracking()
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

    private fun captureResizeStart(layerId: String) {
        val info = ObjectTransformManager.getTransformInfo(snapshot, layerId, docWidth, docHeight)
        resizeStartWidthPx = info?.widthRatio ?: 0f
        resizeStartHeightPx = info?.heightRatio ?: 0f
        resizeStartGroupScale = if (info?.isGroup == true) info.scale else 0f
    }

    private fun capturePinchStart(layerId: String) {
        val info = ObjectTransformManager.getTransformInfo(snapshot, layerId, docWidth, docHeight)
        pinchStartWidthPx = info?.widthRatio ?: 0f
        pinchStartGroupScale = if (info?.isGroup == true) info.scale else 0f
        pinchStartRotationDeg = info?.rotationDegrees ?: 0f
    }

    private fun flushPendingSingleFingerGesture(layerId: String) {
        if (gestureMoved) {
            gestureMoved = false
            onLayerMoved?.invoke(layerId, pendingMoveNormX, pendingMoveNormY)
        }
        if (gestureRotated) {
            gestureRotated = false
            onLayerRotated?.invoke(layerId, pendingRotateDeg)
        }
        if (gestureResized) {
            gestureResized = false
            val endInfo = ObjectTransformManager.getTransformInfo(snapshot, layerId, docWidth, docHeight)
            if (endInfo != null) {
                if (endInfo.isGroup && resizeStartGroupScale > 0.0001f) {
                    val sf = (endInfo.scale / resizeStartGroupScale).coerceIn(0.05f, 20f)
                    onLayerResized?.invoke(layerId, sf, sf)
                } else if (resizeStartWidthPx > 0.0001f && resizeStartHeightPx > 0.0001f) {
                    val fx = (endInfo.widthRatio / resizeStartWidthPx).coerceIn(0.05f, 20f)
                    val fy = (endInfo.heightRatio / resizeStartHeightPx).coerceIn(0.05f, 20f)
                    onLayerResized?.invoke(layerId, fx, fy)
                }
            }
        }
        hasPendingGestureChanges = gesturePinched
    }

    private fun flushPendingPinchGesture(layerId: String) {
        if (gesturePinched) {
            gesturePinched = false
            val endInfo = ObjectTransformManager.getTransformInfo(snapshot, layerId, docWidth, docHeight)
            if (endInfo != null) {
                val sf = if (endInfo.isGroup && pinchStartGroupScale > 0.0001f) {
                    (endInfo.scale / pinchStartGroupScale).coerceIn(0.05f, 20f)
                } else if (pinchStartWidthPx > 0.0001f) {
                    (endInfo.widthRatio / pinchStartWidthPx).coerceIn(0.05f, 20f)
                } else {
                    1f
                }
                var dRot = endInfo.rotationDegrees - pinchStartRotationDeg
                if (dRot > 180f) dRot -= 360f
                if (dRot < -180f) dRot += 360f
                onLayerTransformGesture?.invoke(layerId, sf, dRot)
            }
        }
        hasPendingGestureChanges = gestureMoved || gestureRotated || gestureResized
    }

    private fun resetPendingGestureTracking() {
        hasPendingGestureChanges = false
        gestureMoved = false
        gestureRotated = false
        gestureResized = false
        gesturePinched = false
        resizeStartWidthPx = 0f
        resizeStartHeightPx = 0f
        resizeStartGroupScale = 0f
        pinchStartWidthPx = 0f
        pinchStartGroupScale = 0f
        pinchStartRotationDeg = 0f
    }

    private fun handleVectorNodeEditTouch(
        event: MotionEvent,
        shape: com.example.model.ShapeOverlayLayer
    ): Boolean {
        val rect = computeShapeScreenRect(shape)
        val vec = VectorPathEngine.toNormalizedVectorPath(shape)

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                vec.subpaths.forEachIndexed { sIdx, sub ->
                    sub.points.forEachIndexed { pIdx, pt ->
                        if (kotlin.math.abs(pt.inDx) > 1e-4f || kotlin.math.abs(pt.inDy) > 1e-4f) {
                            val hIn = shapeNormToScreen(rect, shape.rotationDegrees, pt.x + pt.inDx, pt.y + pt.inDy)
                            if (hypot((event.x - hIn.x).toDouble(), (event.y - hIn.y).toDouble()) <= handleHitRadiusPx) {
                                activeDragHandle = DragHandle.VECTOR_HANDLE_IN
                                activeVectorSubpathIdx = sIdx
                                activeVectorPointIdx = pIdx
                                selectedVectorSubpathIdx = sIdx
                                selectedVectorPointIdx = pIdx
                                onVectorNodeSelected?.invoke(sIdx, pIdx)
                                invalidate()
                                return true
                            }
                        }
                        if (kotlin.math.abs(pt.outDx) > 1e-4f || kotlin.math.abs(pt.outDy) > 1e-4f) {
                            val hOut = shapeNormToScreen(rect, shape.rotationDegrees, pt.x + pt.outDx, pt.y + pt.outDy)
                            if (hypot((event.x - hOut.x).toDouble(), (event.y - hOut.y).toDouble()) <= handleHitRadiusPx) {
                                activeDragHandle = DragHandle.VECTOR_HANDLE_OUT
                                activeVectorSubpathIdx = sIdx
                                activeVectorPointIdx = pIdx
                                selectedVectorSubpathIdx = sIdx
                                selectedVectorPointIdx = pIdx
                                onVectorNodeSelected?.invoke(sIdx, pIdx)
                                invalidate()
                                return true
                            }
                        }
                        val anchor = shapeNormToScreen(rect, shape.rotationDegrees, pt.x, pt.y)
                        if (hypot((event.x - anchor.x).toDouble(), (event.y - anchor.y).toDouble()) <= handleHitRadiusPx) {
                            val now = System.currentTimeMillis()
                            if (lastVectorTapPointIdx == pIdx && now - lastVectorTapTimeMs < 350L) {
                                onVectorNodeDoubleTapped?.invoke(sIdx, pIdx)
                                lastVectorTapPointIdx = -1
                                return true
                            }
                            lastVectorTapTimeMs = now
                            lastVectorTapPointIdx = pIdx
                            activeDragHandle = DragHandle.VECTOR_NODE
                            activeVectorSubpathIdx = sIdx
                            activeVectorPointIdx = pIdx
                            selectedVectorSubpathIdx = sIdx
                            selectedVectorPointIdx = pIdx
                            onVectorNodeSelected?.invoke(sIdx, pIdx)
                            invalidate()
                            return true
                        }
                    }
                }
                return false
            }
            MotionEvent.ACTION_MOVE -> {
                if (activeVectorPointIdx >= 0 &&
                    (activeDragHandle == DragHandle.VECTOR_NODE ||
                        activeDragHandle == DragHandle.VECTOR_HANDLE_IN ||
                        activeDragHandle == DragHandle.VECTOR_HANDLE_OUT)
                ) {
                    val (nx, ny) = screenToShapeNorm(rect, shape.rotationDegrees, event.x, event.y)
                    when (activeDragHandle) {
                        DragHandle.VECTOR_NODE ->
                            onVectorNodeMoved?.invoke(activeVectorSubpathIdx, activeVectorPointIdx, nx, ny)
                        DragHandle.VECTOR_HANDLE_IN ->
                            onVectorHandleMoved?.invoke(activeVectorSubpathIdx, activeVectorPointIdx, false, nx, ny)
                        DragHandle.VECTOR_HANDLE_OUT ->
                            onVectorHandleMoved?.invoke(activeVectorSubpathIdx, activeVectorPointIdx, true, nx, ny)
                        else -> Unit
                    }
                    return true
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (activeDragHandle == DragHandle.VECTOR_NODE ||
                    activeDragHandle == DragHandle.VECTOR_HANDLE_IN ||
                    activeDragHandle == DragHandle.VECTOR_HANDLE_OUT
                ) {
                    activeDragHandle = DragHandle.NONE
                    activeVectorPointIdx = -1
                    onLayerDragFinished?.invoke()
                    invalidate()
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
