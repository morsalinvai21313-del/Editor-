package com.pixora.studio.editors.canvas

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View
import com.pixora.studio.editors.background.GradientShaderBuilder
import com.pixora.studio.editors.shapes.ShapePathBuilder
import com.pixora.studio.models.ShapeType
import com.pixora.studio.models.StrokeStyleMode

class ShapePreviewView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private var shapeType: ShapeType = ShapeType.RECTANGLE
    private var tintColor: Int = Color.WHITE
    private val density = resources.displayMetrics.density

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2.5f * density
    }

    fun setShape(type: ShapeType, color: Int) {
        shapeType = type
        tintColor = color
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val pad = 4f * density
        if (width <= pad * 2 || height <= pad * 2) return
        val bounds = RectF(pad, pad, width - pad, height - pad)
        val path = ShapePathBuilder.buildShapePath(shapeType, bounds, 0.22f)
        if (shapeType.isLine) {
            strokePaint.color = tintColor
            val style = when (shapeType) {
                ShapeType.LINE_DASHED -> StrokeStyleMode.DASHED
                ShapeType.LINE_DOTTED -> StrokeStyleMode.DOTTED
                else -> StrokeStyleMode.SOLID
            }
            GradientShaderBuilder.applyStrokeStyle(strokePaint, style, 2.5f * density)
            canvas.drawPath(path, strokePaint)
        } else {
            fillPaint.color = tintColor
            canvas.drawPath(path, fillPaint)
        }
    }
}
