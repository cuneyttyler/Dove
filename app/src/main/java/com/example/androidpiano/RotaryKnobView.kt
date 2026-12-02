package com.example.androidpiano

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.View
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

class RotaryKnobView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    var label: String = "Param"
        set(v) { field = v; invalidate() }
    var value: Float = 0.5f
        set(v) { field = v.coerceIn(0f, 1f); invalidate() }
    var defaultValue: Float = 0.5f
    var accentColor: Int = Color.parseColor("#38BDF8")
        set(v) { field = v; arcPaint.color = v; invalidate() }
    var modBadge: String? = null
        set(v) { field = v; invalidate() }

    var onValueChanged: ((Float) -> Unit)? = null
    var onDragStart: (() -> Unit)? = null
    var onLongTap: ((View) -> Unit)? = null

    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#1E293B")
        style = Paint.Style.STROKE
        strokeWidth = 8f
        strokeCap = Paint.Cap.ROUND
    }
    private val arcPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#38BDF8")
        style = Paint.Style.STROKE
        strokeWidth = 8f
        strokeCap = Paint.Cap.ROUND
    }
    private val bodyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#0F172A")
        style = Paint.Style.FILL
    }
    private val pointerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        strokeWidth = 4f
        strokeCap = Paint.Cap.ROUND
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#CBD5E1")
        textSize = 22f
        textAlign = Paint.Align.CENTER
    }
    private val valPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#F59E0B")
        textSize = 20f
        textAlign = Paint.Align.CENTER
    }
    private val badgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#F59E0B")
        textSize = 18f
        textAlign = Paint.Align.CENTER
    }

    private val arcRect = RectF()
    private var dragStartX = 0f
    private var dragStartY = 0f
    private var dragStartVal = 0f
    private var dragStartedEmitted = false
    private var dragMoved = false
    private var justResetOnDoubleTap = false

    private val gestureDetector: GestureDetector = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onLongPress(e: MotionEvent) {
            if (!dragMoved && !dragStartedEmitted && !justResetOnDoubleTap) {
                onLongTap?.invoke(this@RotaryKnobView)
            }
        }

        override fun onDoubleTap(e: MotionEvent): Boolean {
            justResetOnDoubleTap = true
            dragMoved = true
            dragStartedEmitted = true
            onDragStart?.invoke()
            value = defaultValue.coerceIn(0f, 1f)
            onValueChanged?.invoke(value)
            return true
        }
    })

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec).coerceAtLeast(110)
        setMeasuredDimension(if (MeasureSpec.getMode(widthMeasureSpec) == MeasureSpec.EXACTLY) w else 120, 136)
    }

    override fun onDraw(canvas: Canvas) {
        val cx = width / 2f
        val radius = min(width, height - 42) * 0.36f
        val cy = radius + 16f

        arcRect.set(cx - radius, cy - radius, cx + radius, cy + radius)
        canvas.drawArc(arcRect, 135f, 270f, false, trackPaint)
        canvas.drawArc(arcRect, 135f, 270f * value, false, arcPaint)
        canvas.drawCircle(cx, cy, radius * 0.72f, bodyPaint)

        val angleDeg = 135f + 270f * value
        val rad = Math.toRadians(angleDeg.toDouble())
        val px = cx + cos(rad).toFloat() * (radius * 0.65f)
        val py = cy + sin(rad).toFloat() * (radius * 0.65f)
        canvas.drawLine(cx, cy, px, py, pointerPaint)

        canvas.drawText("${(value * 100).toInt()}%", cx, cy + radius + 20f, valPaint)
        canvas.drawText(label, cx, cy + radius + 42f, textPaint)
        modBadge?.let {
            canvas.drawText(it, cx, 16f, badgePaint)
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                dragStartX = event.x
                dragStartY = event.y
                dragStartVal = value
                dragStartedEmitted = false
                dragMoved = false
                justResetOnDoubleTap = false
                gestureDetector.setIsLongpressEnabled(true)
                gestureDetector.onTouchEvent(event)
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (justResetOnDoubleTap) return true
                if (kotlin.math.abs(event.y - dragStartY) > 6f || kotlin.math.abs(event.x - dragStartX) > 6f) {
                    dragMoved = true
                    gestureDetector.setIsLongpressEnabled(false)
                }
                val dy = dragStartY - event.y
                val newVal = (dragStartVal + dy / 180f).coerceIn(0f, 1f)
                if (newVal != value) {
                    if (!dragStartedEmitted) {
                        dragStartedEmitted = true
                        dragMoved = true
                        gestureDetector.setIsLongpressEnabled(false)
                        onDragStart?.invoke()
                    }
                    value = newVal
                    onValueChanged?.invoke(value)
                }
                if (!dragMoved && !dragStartedEmitted) {
                    gestureDetector.onTouchEvent(event)
                }
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                gestureDetector.onTouchEvent(event)
                parent?.requestDisallowInterceptTouchEvent(false)
            }
        }
        return super.onTouchEvent(event)
    }
}
