package com.example.androidpiano

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import kotlin.math.exp
import kotlin.math.pow

class FilterCurveView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    var filterModel = 1 // 0..9
        set(v) { field = v; invalidate() }
    var cutoff = 0.72f
        set(v) { field = v.coerceIn(0.02f, 0.99f); invalidate() }
    var resonance = 0.28f
        set(v) { field = v.coerceIn(0f, 0.96f); invalidate() }
    var onFilterChanged: ((cutoff: Float, resonance: Float) -> Unit)? = null

    private val bgPaint = Paint().apply { color = Color.parseColor("#0D111A") }
    private val gridPaint = Paint().apply { color = Color.parseColor("#1E293B"); strokeWidth = 2f }
    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#38BDF8")
        style = Paint.Style.STROKE
        strokeWidth = 5f
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val handlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#F59E0B") }

    private val curvePath = Path()
    private val fillPath = Path()

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        fillPaint.shader = LinearGradient(
            0f, 0f, 0f, h.toFloat(),
            Color.argb(90, 56, 189, 248),
            Color.argb(0, 56, 189, 248),
            Shader.TileMode.CLAMP
        )
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        canvas.drawRect(0f, 0f, w, h, bgPaint)

        for (i in 1..4) {
            canvas.drawLine(w * i / 5f, 0f, w * i / 5f, h, gridPaint)
        }
        for (i in 1..3) {
            canvas.drawLine(0f, h * i / 4f, w, h * i / 4f, gridPaint)
        }

        curvePath.reset()
        fillPath.reset()

        val steps = 80
        val baseY = h * 0.45f
        val resPeak = resonance * (h * 0.35f)
        val slope = when (filterModel) {
            1, 3, 6 -> 16f // 24dB / Acid
            else -> 9f
        }

        fillPath.moveTo(0f, h)
        for (i in 0..steps) {
            val xNorm = i.toFloat() / steps
            val x = xNorm * w
            val diff = xNorm - cutoff

            var gain = when (filterModel) {
                0, 1, 6, 7 -> { // LowPass variants
                    if (diff <= 0f) 1f else (1f / (1f + (diff * slope).pow(2)))
                }
                2, 3 -> { // HighPass variants
                    if (diff >= 0f) 1f else (1f / (1f + (-diff * slope).pow(2)))
                }
                4, 8 -> { // BandPass / Formant
                    exp(-((diff * 9f).pow(2)))
                }
                5 -> { // Notch
                    1f - 0.85f * exp(-((diff * 14f).pow(2)))
                }
                else -> { // Airy Shelf
                    if (diff >= 0f) 1.25f else 0.85f
                }
            }

            val resBump = exp(-((diff * 18f).pow(2))) * resPeak
            val y = (h * 0.88f - gain * baseY - resBump).coerceIn(10f, h - 8f)

            if (i == 0) curvePath.moveTo(x, y) else curvePath.lineTo(x, y)
            fillPath.lineTo(x, y)
        }
        fillPath.lineTo(w, h)
        fillPath.close()

        canvas.drawPath(fillPath, fillPaint)
        canvas.drawPath(curvePath, linePaint)

        val hx = cutoff * w
        val hy = (h * 0.88f - baseY - resPeak).coerceIn(14f, h - 14f)
        canvas.drawCircle(hx, hy, 12f, handlePaint)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.action == MotionEvent.ACTION_DOWN || event.action == MotionEvent.ACTION_MOVE) {
            cutoff = (event.x / width).coerceIn(0.02f, 0.99f)
            resonance = (1f - (event.y / height)).coerceIn(0f, 0.96f)
            onFilterChanged?.invoke(cutoff, resonance)
            invalidate()
            return true
        }
        return super.onTouchEvent(event)
    }
}
