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

/**
 * Studio vertical channel fader with dB scale markings, unity (0 dB) tick,
 * and smooth touch drag tracking.
 */
class VerticalFaderView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    var norm: Float = 0.75f
        set(v) {
            field = v.coerceIn(0f, 1f)
            invalidate()
        }

    var accentColor: Int = Color.parseColor("#38BDF8")
        set(v) {
            field = v
            fillPaint.color = v
            thumbAccentPaint.color = v
            invalidate()
        }

    /** Normalized position corresponding to 0.0 dB unity gain. */
    var unityNorm: Float = 0.75f
        set(v) {
            field = v.coerceIn(0f, 1f)
            invalidate()
        }

    var defaultNorm: Float = 0.75f

    var onDragStart: (() -> Unit)? = null
    var onValueChanged: ((Float) -> Unit)? = null
    var onDragEnd: (() -> Unit)? = null

    private var dragging = false
    private var justDoubleTapped = false

    private val gestureDetector = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDoubleTap(e: MotionEvent): Boolean {
            justDoubleTapped = true
            dragging = false
            onDragStart?.invoke()
            norm = defaultNorm.coerceIn(0f, 1f)
            onValueChanged?.invoke(norm)
            onDragEnd?.invoke()
            parent?.requestDisallowInterceptTouchEvent(false)
            return true
        }
    })

    private val slotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#0B0F17")
        style = Paint.Style.FILL
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#38BDF8")
        style = Paint.Style.FILL
    }
    private val tickPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#334155")
        strokeWidth = 2f
    }
    private val unityTickPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#F59E0B")
        strokeWidth = 3f
    }
    private val tickTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#64748B")
        textSize = 18f
        textAlign = Paint.Align.RIGHT
    }
    private val thumbPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#E2E8F0")
        style = Paint.Style.FILL
    }
    private val thumbBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#0F172A")
        style = Paint.Style.STROKE
        strokeWidth = 2f
    }
    private val thumbAccentPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#38BDF8")
        strokeWidth = 3f
    }
    private val rectTmp = RectF()

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val padTop = 18f
        val padBottom = 18f
        val trackH = (h - padTop - padBottom).coerceAtLeast(24f)
        val cx = w * 0.62f

        // dB scale ticks to the left of fader groove
        val marks = listOf(
            1.0f to "+9",
            unityNorm to "0",
            0.57f to "-12",
            0.38f to "-24",
            0.19f to "-48",
            0.0f to "-∞"
        )
        for ((mNorm, label) in marks) {
            val ty = padTop + (1f - mNorm) * trackH
            val p = if (label == "0") unityTickPaint else tickPaint
            canvas.drawLine(cx - 26f, ty, cx - 10f, ty, p)
            tickTextPaint.color = if (label == "0") Color.parseColor("#F59E0B") else Color.parseColor("#64748B")
            canvas.drawText(label, cx - 30f, ty + 6f, tickTextPaint)
        }

        // Track slot
        rectTmp.set(cx - 5f, padTop, cx + 5f, padTop + trackH)
        canvas.drawRoundRect(rectTmp, 5f, 5f, slotPaint)

        // Active fill up to thumb
        val thumbY = padTop + (1f - norm) * trackH
        rectTmp.set(cx - 4f, thumbY, cx + 4f, padTop + trackH)
        canvas.drawRoundRect(rectTmp, 4f, 4f, fillPaint)

        // Unity tick on right too
        val uy = padTop + (1f - unityNorm) * trackH
        canvas.drawLine(cx + 10f, uy, cx + 22f, uy, unityTickPaint)

        // Fader cap
        val capHalfW = 22f
        val capHalfH = 12f
        rectTmp.set(cx - capHalfW, thumbY - capHalfH, cx + capHalfW, thumbY + capHalfH)
        canvas.drawRoundRect(rectTmp, 6f, 6f, thumbPaint)
        canvas.drawRoundRect(rectTmp, 6f, 6f, thumbBorderPaint)
        canvas.drawLine(cx - capHalfW + 4f, thumbY, cx + capHalfW - 4f, thumbY, thumbAccentPaint)
    }

    private fun updateFromY(y: Float) {
        val padTop = 18f
        val padBottom = 18f
        val trackH = (height - padTop - padBottom).coerceAtLeast(24f)
        val newNorm = (1f - ((y - padTop) / trackH)).coerceIn(0f, 1f)
        if (newNorm != norm) {
            norm = newNorm
            onValueChanged?.invoke(norm)
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                justDoubleTapped = false
                gestureDetector.onTouchEvent(event)
                if (justDoubleTapped) return true
                dragging = true
                parent?.requestDisallowInterceptTouchEvent(true)
                onDragStart?.invoke()
                updateFromY(event.y)
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (justDoubleTapped) return true
                if (dragging) {
                    updateFromY(event.y)
                    return true
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                gestureDetector.onTouchEvent(event)
                if (justDoubleTapped) {
                    justDoubleTapped = false
                    return true
                }
                if (dragging) {
                    dragging = false
                    parent?.requestDisallowInterceptTouchEvent(false)
                    onDragEnd?.invoke()
                    return true
                }
            }
        }
        return super.onTouchEvent(event)
    }
}
