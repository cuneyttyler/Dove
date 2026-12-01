package com.example.androidpiano

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View

class EnvelopeView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    var attack = 0.05f
    var decay = 0.25f
    var sustain = 0.7f
    var release = 0.3f
    var title = "Envelope"
    var strokeColor = Color.parseColor("#10B981")
        set(v) { field = v; linePaint.color = v; invalidate() }

    var onAdsrChanged: ((a: Float, d: Float, s: Float, r: Float) -> Unit)? = null
    var onDragStart: (() -> Unit)? = null

    private val bgPaint = Paint().apply { color = Color.parseColor("#0B0F17") }
    private val gridPaint = Paint().apply { color = Color.parseColor("#1E293B"); strokeWidth = 2f }
    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#38BDF8")
        style = Paint.Style.STROKE
        strokeWidth = 4f
    }
    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#F59E0B") }
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#94A3B8"); textSize = 20f }
    private val path = Path()
    private var draggingNode = -1 // 0=A, 1=D/S, 2=R
    private var dragStartedEmitted = false

    fun setAdsr(a: Float, d: Float, s: Float, r: Float) {
        attack = a.coerceIn(0f, 1f)
        decay = d.coerceIn(0f, 1f)
        sustain = s.coerceIn(0f, 1f)
        release = r.coerceIn(0f, 1f)
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        canvas.drawRect(0f, 0f, w, h, bgPaint)
        canvas.drawLine(0f, h / 2f, w, h / 2f, gridPaint)

        val pad = 14f
        val usableW = w - pad * 2
        val usableH = h - pad * 2

        val x0 = pad
        val y0 = h - pad
        val xA = x0 + (0.04f + attack * 0.26f) * usableW
        val yA = pad
        val xD = xA + (0.05f + decay * 0.25f) * usableW
        val yS = y0 - sustain * usableH
        val xS = xD + usableW * 0.16f
        val xR = (xS + (0.05f + release * 0.25f) * usableW).coerceAtMost(w - pad)

        path.reset()
        path.moveTo(x0, y0)
        path.lineTo(xA, yA)
        path.lineTo(xD, yS)
        path.lineTo(xS, yS)
        path.lineTo(xR, y0)

        canvas.drawPath(path, linePaint)
        canvas.drawCircle(xA, yA, 9f, dotPaint)
        canvas.drawCircle(xD, yS, 9f, dotPaint)
        canvas.drawCircle(xR, y0, 9f, dotPaint)
        canvas.drawText(title, 10f, 24f, labelPaint)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val w = width.toFloat()
        val h = height.toFloat()
        val pad = 14f
        val usableW = (w - pad * 2).coerceAtLeast(1f)
        val usableH = (h - pad * 2).coerceAtLeast(1f)

        when (event.action) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                val xNorm = ((event.x - pad) / usableW).coerceIn(0f, 1f)
                dragStartedEmitted = false
                draggingNode = when {
                    xNorm < 0.30f -> 0
                    xNorm < 0.65f -> 1
                    else -> 2
                }
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (!dragStartedEmitted) {
                    dragStartedEmitted = true
                    onDragStart?.invoke()
                }
                val xNorm = ((event.x - pad) / usableW).coerceIn(0f, 1f)
                val yNorm = (1f - (event.y - pad) / usableH).coerceIn(0f, 1f)
                when (draggingNode) {
                    0 -> attack = (xNorm / 0.30f).coerceIn(0f, 1f)
                    1 -> {
                        decay = ((xNorm - 0.30f) / 0.30f).coerceIn(0f, 1f)
                        sustain = yNorm
                    }
                    2 -> release = ((xNorm - 0.65f) / 0.35f).coerceIn(0f, 1f)
                }
                onAdsrChanged?.invoke(attack, decay, sustain, release)
                invalidate()
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                draggingNode = -1
                parent?.requestDisallowInterceptTouchEvent(false)
            }
        }
        return super.onTouchEvent(event)
    }
}
