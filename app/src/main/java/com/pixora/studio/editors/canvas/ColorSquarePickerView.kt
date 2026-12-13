package com.pixora.studio.editors.canvas

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ComposeShader
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.RectF
import android.graphics.Shader
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import com.pixora.studio.managers.ColorStudioManager

class ColorSquarePickerView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private var hue: Float = 0f
    private var sat: Float = 1f
    private var value: Float = 1f

    private val density = resources.displayMetrics.density
    private val squareRect = RectF()
    private val hueRect = RectF()

    private val squarePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val huePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val selectorOuterPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.STROKE
        strokeWidth = 2.5f * density
    }
    private val selectorInnerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.BLACK
        style = Paint.Style.STROKE
        strokeWidth = 1f * density
    }

    private var activeDragZone = 0 // 1 = square, 2 = hue

    var onColorChanged: ((Int) -> Unit)? = null

    fun setColor(colorInt: Int) {
        val hsv = ColorStudioManager.rgbToHsv(colorInt)
        hue = hsv[0]
        sat = hsv[1]
        value = hsv[2]
        rebuildShaders()
        invalidate()
    }

    fun getCurrentColor(): Int = ColorStudioManager.hsvToColorInt(hue, sat, value)

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        val pad = 8f * density
        val hueBarH = 26f * density
        val gap = 12f * density
        squareRect.set(pad, pad, w - pad, (h - pad - hueBarH - gap).coerceAtLeast(pad + 60f))
        hueRect.set(pad, squareRect.bottom + gap, w - pad, h - pad)
        rebuildShaders()
    }

    private fun rebuildShaders() {
        if (squareRect.width() <= 1f || hueRect.width() <= 1f) return
        val pureHue = ColorStudioManager.hsvToColorInt(hue, 1f, 1f)
        val satShader = LinearGradient(
            squareRect.left, squareRect.top, squareRect.right, squareRect.top,
            Color.WHITE, pureHue, Shader.TileMode.CLAMP
        )
        val valShader = LinearGradient(
            squareRect.left, squareRect.top, squareRect.left, squareRect.bottom,
            Color.TRANSPARENT, Color.BLACK, Shader.TileMode.CLAMP
        )
        squarePaint.shader = ComposeShader(satShader, valShader, PorterDuff.Mode.DARKEN)

        val hueColors = intArrayOf(
            Color.RED, Color.YELLOW, Color.GREEN, Color.CYAN, Color.BLUE, Color.MAGENTA, Color.RED
        )
        huePaint.shader = LinearGradient(
            hueRect.left, hueRect.top, hueRect.right, hueRect.top,
            hueColors, null, Shader.TileMode.CLAMP
        )
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (squareRect.width() <= 1f) return

        canvas.drawRoundRect(squareRect, 10f * density, 10f * density, squarePaint)
        canvas.drawRoundRect(hueRect, 10f * density, 10f * density, huePaint)

        val sx = squareRect.left + sat * squareRect.width()
        val sy = squareRect.top + (1f - value) * squareRect.height()
        canvas.drawCircle(sx, sy, 8f * density, selectorOuterPaint)
        canvas.drawCircle(sx, sy, 6.5f * density, selectorInnerPaint)

        val hx = hueRect.left + (hue / 360f) * hueRect.width()
        val hy = hueRect.centerY()
        canvas.drawCircle(hx, hy, 9f * density, selectorOuterPaint)
        canvas.drawCircle(hx, hy, 7.5f * density, selectorInnerPaint)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                activeDragZone = when {
                    event.y <= squareRect.bottom + 8f * density -> 1
                    else -> 2
                }
                parent?.requestDisallowInterceptTouchEvent(true)
                updateFromTouch(event.x, event.y)
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                updateFromTouch(event.x, event.y)
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                activeDragZone = 0
                parent?.requestDisallowInterceptTouchEvent(false)
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    private fun updateFromTouch(x: Float, y: Float) {
        if (activeDragZone == 1 && squareRect.width() > 1f) {
            sat = ((x - squareRect.left) / squareRect.width()).coerceIn(0f, 1f)
            value = 1f - ((y - squareRect.top) / squareRect.height()).coerceIn(0f, 1f)
        } else if (activeDragZone == 2 && hueRect.width() > 1f) {
            hue = (((x - hueRect.left) / hueRect.width()).coerceIn(0f, 1f) * 360f)
            rebuildShaders()
        }
        invalidate()
        onColorChanged?.invoke(getCurrentColor())
    }
}
