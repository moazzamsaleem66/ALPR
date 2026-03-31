package com.example.alpr

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View

class PlateOverlayView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    private var detectionRect: RectF? = null
    private var focused: Boolean = false

    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 6f
    }

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    fun setDetection(rect: RectF?, isFocused: Boolean) {
        detectionRect = rect
        focused = isFocused
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val rect = detectionRect ?: return

        val strokeColor = if (focused) Color.parseColor("#3DDC84") else Color.parseColor("#FFC107")
        val fillColor = if (focused) Color.parseColor("#333DDC84") else Color.parseColor("#33FFC107")
        strokePaint.color = strokeColor
        fillPaint.color = fillColor

        canvas.drawRoundRect(rect, 14f, 14f, fillPaint)
        canvas.drawRoundRect(rect, 14f, 14f, strokePaint)
    }
}
