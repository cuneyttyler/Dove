package com.example.androidpiano

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import android.util.AttributeSet
import android.view.View
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

class WaveformView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    var waveType: Int = 4 // 0..9
        set(v) { field = v; invalidate() }
    var fmAmount: Float = 0.25f
        set(v) { field = v; invalidate() }
    var strokeColor: Int = Color.parseColor("#38BDF8")
        set(v) { field = v; linePaint.color = v; invalidate() }

    private val bgPaint = Paint().apply { color = Color.parseColor("#0B0F17") }
    private val midPaint = Paint().apply { color = Color.parseColor("#1E293B"); strokeWidth = 2f }
    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#38BDF8")
        style = Paint.Style.STROKE
        strokeWidth = 4f
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#94A3B8")
        textSize = 24f
    }
    private val path = Path()
    private val fillPath = Path()

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        fillPaint.shader = LinearGradient(
            0f, 0f, 0f, h.toFloat(),
            Color.argb(70, 56, 189, 248),
            Color.argb(0, 56, 189, 248),
            Shader.TileMode.CLAMP
        )
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        canvas.drawRect(0f, 0f, w, h, bgPaint)
        canvas.drawLine(0f, h / 2f, w, h / 2f, midPaint)

        path.reset()
        fillPath.reset()
        fillPath.moveTo(0f, h / 2f)

        val steps = 120
        for (i in 0..steps) {
            val p = (i.toFloat() / steps) * 2.0 % 1.0 // 2 cycles
            val a = 2.0 * PI * p
            val sample = when (waveType) {
                0 -> sin(a)
                1 -> 1.0 - 4.0 * abs(p - 0.5)
                2 -> 2.0 * p - 1.0
                3 -> if (p < 0.5) 0.85 else -0.85
                4 -> ((2.0 * p - 1.0) + (2.0 * ((p * 1.05 + 0.2) % 1.0) - 1.0) + (2.0 * ((p * 0.95 + 0.5) % 1.0) - 1.0)) / 3.0
                5 -> if (p < 0.3) 0.85 else -0.85
                6 -> sin(a) * 0.5 + sin(a * 3.0) * 0.35 + sin(a * 5.0) * 0.2
                7 -> sin(a + sin(a * 3.5) * (1.2 + fmAmount * 3.0))
                8 -> 0.45 * sin(a) + 0.25 * sin(a * 2.0) + 0.15 * sin(a * 3.0) + 0.1 * sin(a * 4.0)
                else -> sin(sin(a) * (1.5 + fmAmount * 4.0) * 1.57)
            }.toFloat().coerceIn(-1f, 1f)

            val x = (i.toFloat() / steps) * w
            val y = h / 2f - sample * (h * 0.36f)
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
            fillPath.lineTo(x, y)
        }
        fillPath.lineTo(w, h / 2f)
        fillPath.close()

        canvas.drawPath(fillPath, fillPaint)
        canvas.drawPath(path, linePaint)
        val name = SynthPresets.waveNames.getOrElse(waveType) { "Wave" }
        canvas.drawText(name, 12f, 28f, labelPaint)
    }
}
