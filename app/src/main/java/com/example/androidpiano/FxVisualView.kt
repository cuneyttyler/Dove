package com.example.androidpiano

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.util.AttributeSet
import android.view.View
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.tanh

class FxVisualView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    var fxType: DawFx = DawFx.NONE
        set(v) { field = v; invalidate() }
    var params: FloatArray = FloatArray(8) { 0.5f }
        set(v) { field = v; invalidate() }

    private val bgPaint = Paint().apply { color = Color.parseColor("#0B0F17") }
    private val gridPaint = Paint().apply { color = Color.parseColor("#1E293B"); strokeWidth = 2f }
    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#38BDF8")
        style = Paint.Style.STROKE
        strokeWidth = 4f
    }
    private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#F59E0B") }
    private val path = Path()

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        canvas.drawRect(0f, 0f, w, h, bgPaint)
        canvas.drawLine(0f, h / 2f, w, h / 2f, gridPaint)
        canvas.drawLine(w / 2f, 0f, w / 2f, h, gridPaint)

        when (fxType) {
            DawFx.VERB -> { // Decay envelope bars
                val room = 0.2f + params[0] * 0.8f
                val damp = params[1]
                val bars = 18
                val bw = (w - 20f) / bars
                for (i in 0 until bars) {
                    val t = i.toFloat() / bars
                    val amp = exp(-t * (4.5f - room * 3.2f) * (1f + damp)) * (0.6f + params[3] * 0.4f)
                    val bh = amp * (h * 0.8f)
                    canvas.drawRect(10f + i * bw, h - 10f - bh, 10f + i * bw + bw * 0.65f, h - 10f, barPaint)
                }
            }
            DawFx.ECHO -> { // Stereo echo taps
                val taps = 6
                val timeNorm = if (params[6] >= 0.75f) (1f - params[7]) else params[0]
                val spacing = (0.12f + timeNorm * 0.14f) * w
                val fb = 0.35f + params[1] * 0.6f
                var amp = 0.85f
                for (i in 0 until taps) {
                    val x = 16f + i * spacing
                    if (x > w - 10f) break
                    val bh = amp * (h * 0.8f)
                    canvas.drawRect(x, h - 10f - bh, x + 12f, h - 10f, barPaint)
                    amp *= fb
                }
            }
            DawFx.COMP -> { // Transfer curve
                val thresh = params[0]
                val ratio = 1f + params[1] * 7f
                path.reset()
                path.moveTo(10f, h - 10f)
                val tx = 10f + thresh * (w - 20f)
                val ty = h - 10f - thresh * (h - 20f)
                path.lineTo(tx, ty)
                val endY = ty - ((1f - thresh) / ratio) * (h - 20f)
                path.lineTo(w - 10f, endY)
                canvas.drawPath(path, linePaint)
            }
            DawFx.EQ -> { // 4-band curve
                val centers = floatArrayOf(0.12f, 0.36f, 0.64f, 0.88f)
                path.reset()
                val steps = 70
                for (i in 0..steps) {
                    val xN = i.toFloat() / steps
                    var gain = 0f
                    for (b in 0..3) {
                        val db = (params[b] - 0.5f) * 2f
                        gain += db * exp(-((xN - centers[b]) * 6.5f).pow(2))
                    }
                    val y = (h / 2f - gain * h * 0.25f).coerceIn(10f, h - 10f)
                    if (i == 0) path.moveTo(xN * w, y) else path.lineTo(xN * w, y)
                }
                canvas.drawPath(path, linePaint)
            }
            DawFx.CHORUS, DawFx.FLANGER -> {
                val rateNorm = if (params[6] >= 0.75f) params[7] else params[0]
                val cycles = 1.5f + rateNorm * 4f
                path.reset()
                for (i in 0..80) {
                    val xN = i / 80f
                    val y = h / 2f - sin(xN * cycles * 2 * PI).toFloat() * (0.2f + params[1] * 0.7f) * (h * 0.4f)
                    if (i == 0) path.moveTo(xN * w, y) else path.lineTo(xN * w, y)
                }
                canvas.drawPath(path, linePaint)
            }
            DawFx.DRIVE -> {
                val drv = 1f + params[0] * 8f
                path.reset()
                for (i in 0..60) {
                    val xN = (i / 60f) * 2f - 1f
                    val yN = tanh(xN * drv)
                    val x = (i / 60f) * w
                    val y = h / 2f - yN * (h * 0.42f)
                    if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
                }
                canvas.drawPath(path, linePaint)
            }
            DawFx.NONE -> {}
        }
    }
}
