package com.pixora.studio.editors.canvas

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import com.pixora.studio.models.CanvasGuide
import com.pixora.studio.models.GridSettings
import com.pixora.studio.models.GuideOrientation
import com.pixora.studio.models.RulerGuideSettings
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt

class RulerGuidesOverlayView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private val density = resources.displayMetrics.density
    private val scaledDensity = resources.displayMetrics.scaledDensity
    private val rulerThicknessPx = 22f * density
    private val guideHitSlopPx = 14f * density

    private val rulerBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xE614141A.toInt()
        style = Paint.Style.FILL
    }
    private val rulerBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF2D2D38.toInt()
        style = Paint.Style.STROKE
        strokeWidth = 1f * density
    }
    private val rulerTickPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF9E9EAC.toInt()
        style = Paint.Style.STROKE
        strokeWidth = 1f * density
    }
    private val rulerLabelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFD4D4DF.toInt()
        textSize = 8.5f * scaledDensity
        textAlign = Paint.Align.LEFT
    }
    private val cornerTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF9E9EAC.toInt()
        textSize = 8.5f * scaledDensity
        textAlign = Paint.Align.CENTER
    }
    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0x2EFFFFFF
        style = Paint.Style.STROKE
        strokeWidth = 1f
    }
    private val guideNormalPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xCC38BDF8.toInt()
        style = Paint.Style.STROKE
        strokeWidth = 1.4f * density
        pathEffect = DashPathEffect(floatArrayOf(6f * density, 4f * density), 0f)
    }
    private val guideCenterPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xCCA78BFA.toInt()
        style = Paint.Style.STROKE
        strokeWidth = 1.4f * density
        pathEffect = DashPathEffect(floatArrayOf(8f * density, 4f * density), 0f)
    }
    private val guideLockedPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xCCFFB74D.toInt()
        style = Paint.Style.STROKE
        strokeWidth = 1.4f * density
        pathEffect = DashPathEffect(floatArrayOf(3f * density, 3f * density), 0f)
    }
    private val guideActivePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFFF6E6E.toInt()
        style = Paint.Style.STROKE
        strokeWidth = 2f * density
    }
    private val guideNormalActivePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF38BDF8.toInt()
        style = Paint.Style.STROKE
        strokeWidth = 2f * density
    }
    private val pillBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xE614141A.toInt()
        style = Paint.Style.FILL
    }
    private val deletePillBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xE6DC2626.toInt()
        style = Paint.Style.FILL
    }
    private val pillTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = 10.5f * scaledDensity
        textAlign = Paint.Align.CENTER
    }

    private val imageRect = RectF()
    private val tempRect = RectF()
    private var docWidth: Int = 1080
    private var docHeight: Int = 1080
    private var guides: List<CanvasGuide> = emptyList()
    private var rulerSettings = RulerGuideSettings()
    private var gridSettings = GridSettings()
    private var isInteractive: Boolean = true

    private var dragMode = DragMode.NONE
    private var draggingGuideId: String? = null
    private var draggingOrientation: GuideOrientation = GuideOrientation.HORIZONTAL
    private var draggingNormPos: Float = 0.5f
    private var pendingDelete: Boolean = false

    private enum class DragMode {
        NONE,
        CREATE_FROM_RULER,
        MOVE_EXISTING
    }

    var onGuideCreated: ((orientation: GuideOrientation, normPos: Float) -> Unit)? = null
    var onGuideMoved: ((guideId: String, normPos: Float, commit: Boolean) -> Unit)? = null
    var onGuideDeleted: ((guideId: String) -> Unit)? = null

    fun setState(
        bounds: RectF,
        documentWidth: Int,
        documentHeight: Int,
        guides: List<CanvasGuide>,
        rulerSettings: RulerGuideSettings,
        gridSettings: GridSettings,
        interactive: Boolean = true
    ) {
        val effW = documentWidth.coerceAtLeast(1)
        val effH = documentHeight.coerceAtLeast(1)
        if (imageRect == bounds &&
            docWidth == effW &&
            docHeight == effH &&
            this.guides == guides &&
            this.rulerSettings == rulerSettings &&
            this.gridSettings == gridSettings &&
            this.isInteractive == interactive
        ) {
            return
        }
        imageRect.set(bounds)
        docWidth = effW
        docHeight = effH
        this.guides = guides
        this.rulerSettings = rulerSettings
        this.gridSettings = gridSettings
        this.isInteractive = interactive
        invalidate()
    }

    fun updateImageBounds(bounds: RectF) {
        if (imageRect == bounds) return
        imageRect.set(bounds)
        invalidate()
    }

    fun getRulerInsetPx(): Float = if (rulerSettings.showRulers) rulerThicknessPx else 0f

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (imageRect.width() <= 1f || imageRect.height() <= 1f) return

        // 1. Grid (clipped to document bounds)
        if (gridSettings.showGrid) {
            drawGrid(canvas)
        }

        // 2. Guides
        if (rulerSettings.showGuides) {
            drawGuides(canvas)
        }

        // 3. Rulers
        if (rulerSettings.showRulers) {
            drawRulers(canvas)
        }

        // 4. Drag HUD Pill
        if (dragMode != DragMode.NONE) {
            drawActiveGuideHud(canvas)
        }
    }

    private fun drawGrid(canvas: Canvas) {
        val spacingPx = gridSettings.gridSpacingPx.coerceIn(8f, 512f)
        val scaleX = imageRect.width() / docWidth.toFloat()
        val scaleY = imageRect.height() / docHeight.toFloat()
        val stepScreenX = spacingPx * scaleX
        val stepScreenY = spacingPx * scaleY
        if (stepScreenX < 4f || stepScreenY < 4f) return

        canvas.save()
        canvas.clipRect(imageRect)
        var gx = spacingPx
        while (gx < docWidth) {
            val sx = imageRect.left + gx * scaleX
            canvas.drawLine(sx, imageRect.top, sx, imageRect.bottom, gridPaint)
            gx += spacingPx
        }
        var gy = spacingPx
        while (gy < docHeight) {
            val sy = imageRect.top + gy * scaleY
            canvas.drawLine(imageRect.left, sy, imageRect.right, sy, gridPaint)
            gy += spacingPx
        }
        canvas.restore()
    }

    private fun drawGuides(canvas: Canvas) {
        val startX = if (rulerSettings.showRulers) rulerThicknessPx else 0f
        val startY = if (rulerSettings.showRulers) rulerThicknessPx else 0f

        guides.forEach { g ->
            val isDraggingThis = dragMode == DragMode.MOVE_EXISTING && draggingGuideId == g.id
            val norm = if (isDraggingThis) draggingNormPos else g.clampedPosition
            val paint = when {
                isDraggingThis && pendingDelete -> guideActivePaint
                isDraggingThis -> guideNormalActivePaint
                g.isLocked || rulerSettings.lockGuides -> guideLockedPaint
                g.isCenterGuide -> guideCenterPaint
                else -> guideNormalPaint
            }
            if (g.orientation == GuideOrientation.VERTICAL) {
                val sx = imageRect.left + norm * imageRect.width()
                canvas.drawLine(sx, startY, sx, height.toFloat(), paint)
            } else {
                val sy = imageRect.top + norm * imageRect.height()
                canvas.drawLine(startX, sy, width.toFloat(), sy, paint)
            }
        }

        if (dragMode == DragMode.CREATE_FROM_RULER && !pendingDelete) {
            if (draggingOrientation == GuideOrientation.VERTICAL) {
                val sx = imageRect.left + draggingNormPos * imageRect.width()
                canvas.drawLine(sx, startY, sx, height.toFloat(), guideNormalActivePaint)
            } else {
                val sy = imageRect.top + draggingNormPos * imageRect.height()
                canvas.drawLine(startX, sy, width.toFloat(), sy, guideNormalActivePaint)
            }
        }
    }

    private fun drawRulers(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= rulerThicknessPx || h <= rulerThicknessPx) return

        // Top horizontal ruler
        canvas.drawRect(rulerThicknessPx, 0f, w, rulerThicknessPx, rulerBgPaint)
        canvas.drawLine(rulerThicknessPx, rulerThicknessPx, w, rulerThicknessPx, rulerBorderPaint)

        // Left vertical ruler
        canvas.drawRect(0f, rulerThicknessPx, rulerThicknessPx, h, rulerBgPaint)
        canvas.drawLine(rulerThicknessPx, rulerThicknessPx, rulerThicknessPx, h, rulerBorderPaint)

        // Corner box ("px")
        canvas.drawRect(0f, 0f, rulerThicknessPx, rulerThicknessPx, rulerBgPaint)
        canvas.drawLine(rulerThicknessPx, 0f, rulerThicknessPx, rulerThicknessPx, rulerBorderPaint)
        canvas.drawLine(0f, rulerThicknessPx, rulerThicknessPx, rulerThicknessPx, rulerBorderPaint)
        canvas.drawText("px", rulerThicknessPx * 0.5f, rulerThicknessPx * 0.68f, cornerTextPaint)

        // Horizontal ruler ticks
        val pxPerDocX = imageRect.width() / docWidth.toFloat()
        if (pxPerDocX > 0.01f) {
            val majorStep = chooseMajorTickStep(pxPerDocX)
            val minorStep = (majorStep / 5f).coerceAtLeast(2f)
            val minDocX = floor(((rulerThicknessPx - imageRect.left) / pxPerDocX) / minorStep) * minorStep
            val maxDocX = ceil(((w - imageRect.left) / pxPerDocX) / minorStep) * minorStep
            canvas.save()
            canvas.clipRect(rulerThicknessPx, 0f, w, rulerThicknessPx)
            var tickX = minDocX
            while (tickX <= maxDocX) {
                val sx = imageRect.left + tickX * pxPerDocX
                val isMajor = abs((tickX / majorStep) - (tickX / majorStep).roundToInt()) < 0.01f
                val tickH = if (isMajor) rulerThicknessPx * 0.52f else rulerThicknessPx * 0.24f
                canvas.drawLine(sx, rulerThicknessPx - tickH, sx, rulerThicknessPx, rulerTickPaint)
                if (isMajor) {
                    canvas.drawText(tickX.roundToInt().toString(), sx + 2f * density, rulerThicknessPx * 0.44f, rulerLabelPaint)
                }
                tickX += minorStep
            }
            canvas.restore()
        }

        // Vertical ruler ticks
        val pxPerDocY = imageRect.height() / docHeight.toFloat()
        if (pxPerDocY > 0.01f) {
            val majorStep = chooseMajorTickStep(pxPerDocY)
            val minorStep = (majorStep / 5f).coerceAtLeast(2f)
            val minDocY = floor(((rulerThicknessPx - imageRect.top) / pxPerDocY) / minorStep) * minorStep
            val maxDocY = ceil(((h - imageRect.top) / pxPerDocY) / minorStep) * minorStep
            canvas.save()
            canvas.clipRect(0f, rulerThicknessPx, rulerThicknessPx, h)
            var tickY = minDocY
            while (tickY <= maxDocY) {
                val sy = imageRect.top + tickY * pxPerDocY
                val isMajor = abs((tickY / majorStep) - (tickY / majorStep).roundToInt()) < 0.01f
                val tickW = if (isMajor) rulerThicknessPx * 0.52f else rulerThicknessPx * 0.24f
                canvas.drawLine(rulerThicknessPx - tickW, sy, rulerThicknessPx, sy, rulerTickPaint)
                if (isMajor) {
                    canvas.save()
                    canvas.rotate(-90f, rulerThicknessPx * 0.44f, sy - 2f * density)
                    canvas.drawText(tickY.roundToInt().toString(), rulerThicknessPx * 0.44f, sy - 2f * density, rulerLabelPaint)
                    canvas.restore()
                }
                tickY += minorStep
            }
            canvas.restore()
        }
    }

    private fun drawActiveGuideHud(canvas: Canvas) {
        val label = if (pendingDelete) {
            "Release to Delete"
        } else if (draggingOrientation == GuideOrientation.VERTICAL) {
            "X: ${(draggingNormPos * docWidth).roundToInt()} px"
        } else {
            "Y: ${(draggingNormPos * docHeight).roundToInt()} px"
        }
        val pillW = (pillTextPaint.measureText(label) + 18f * density).coerceAtLeast(62f * density)
        val pillH = 22f * density
        val cx = (width * 0.5f).coerceIn(pillW * 0.5f + 8f, width - pillW * 0.5f - 8f)
        val cy = (rulerThicknessPx + 18f * density).coerceAtMost(height - pillH)
        tempRect.set(cx - pillW * 0.5f, cy - pillH * 0.5f, cx + pillW * 0.5f, cy + pillH * 0.5f)
        canvas.drawRoundRect(tempRect, 11f * density, 11f * density, if (pendingDelete) deletePillBgPaint else pillBgPaint)
        canvas.drawText(label, cx, cy + 3.5f * density, pillTextPaint)
    }

    private fun chooseMajorTickStep(pxPerDocPx: Float): Float {
        val minSpacingPx = 46f * density
        val candidates = floatArrayOf(10f, 20f, 25f, 50f, 100f, 200f, 250f, 500f, 1000f, 2000f)
        for (step in candidates) {
            if (step * pxPerDocPx >= minSpacingPx) return step
        }
        return 2000f
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!isInteractive || imageRect.width() <= 1f || imageRect.height() <= 1f) return false

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                dragMode = DragMode.NONE
                draggingGuideId = null
                pendingDelete = false

                // 1. Drag from top ruler -> Horizontal Guide
                if (rulerSettings.showRulers && event.y <= rulerThicknessPx && event.x > rulerThicknessPx) {
                    dragMode = DragMode.CREATE_FROM_RULER
                    draggingOrientation = GuideOrientation.HORIZONTAL
                    draggingNormPos = ((event.y - imageRect.top) / imageRect.height()).coerceIn(0f, 1f)
                    pendingDelete = true
                    invalidate()
                    return true
                }

                // 2. Drag from left ruler -> Vertical Guide
                if (rulerSettings.showRulers && event.x <= rulerThicknessPx && event.y > rulerThicknessPx) {
                    dragMode = DragMode.CREATE_FROM_RULER
                    draggingOrientation = GuideOrientation.VERTICAL
                    draggingNormPos = ((event.x - imageRect.left) / imageRect.width()).coerceIn(0f, 1f)
                    pendingDelete = true
                    invalidate()
                    return true
                }

                // 3. Hit-test existing unlocked guides
                if (rulerSettings.showGuides && !rulerSettings.lockGuides) {
                    val hit = guides.lastOrNull { g ->
                        if (g.isLocked) return@lastOrNull false
                        if (g.orientation == GuideOrientation.VERTICAL) {
                            val gx = imageRect.left + g.clampedPosition * imageRect.width()
                            abs(event.x - gx) <= guideHitSlopPx
                        } else {
                            val gy = imageRect.top + g.clampedPosition * imageRect.height()
                            abs(event.y - gy) <= guideHitSlopPx
                        }
                    }
                    if (hit != null) {
                        dragMode = DragMode.MOVE_EXISTING
                        draggingGuideId = hit.id
                        draggingOrientation = hit.orientation
                        draggingNormPos = hit.clampedPosition
                        pendingDelete = false
                        invalidate()
                        return true
                    }
                }
                return false
            }

            MotionEvent.ACTION_MOVE -> {
                if (dragMode == DragMode.NONE) return false
                val rulerEdge = if (rulerSettings.showRulers) rulerThicknessPx else 0f
                if (draggingOrientation == GuideOrientation.HORIZONTAL) {
                    pendingDelete = rulerSettings.showRulers && event.y < rulerEdge
                    draggingNormPos = ((event.y - imageRect.top) / imageRect.height()).coerceIn(0f, 1f)
                } else {
                    pendingDelete = rulerSettings.showRulers && event.x < rulerEdge
                    draggingNormPos = ((event.x - imageRect.left) / imageRect.width()).coerceIn(0f, 1f)
                }
                if (dragMode == DragMode.MOVE_EXISTING && !pendingDelete) {
                    draggingGuideId?.let { gid -> onGuideMoved?.invoke(gid, draggingNormPos, false) }
                }
                invalidate()
                return true
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (dragMode == DragMode.NONE) return false
                val mode = dragMode
                val gid = draggingGuideId
                val orientation = draggingOrientation
                val pos = draggingNormPos
                val del = pendingDelete
                dragMode = DragMode.NONE
                draggingGuideId = null
                pendingDelete = false
                invalidate()

                val isUp = event.actionMasked == MotionEvent.ACTION_UP
                when (mode) {
                    DragMode.CREATE_FROM_RULER -> {
                        if (isUp && !del) {
                            onGuideCreated?.invoke(orientation, pos)
                        }
                    }
                    DragMode.MOVE_EXISTING -> {
                        if (gid != null) {
                            if (isUp && del) {
                                onGuideDeleted?.invoke(gid)
                            } else {
                                onGuideMoved?.invoke(gid, pos, true)
                            }
                        }
                    }
                    DragMode.NONE -> Unit
                }
                return true
            }
        }
        return false
    }
}
