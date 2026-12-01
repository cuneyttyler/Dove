package com.example.androidpiano

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.util.AttributeSet
import android.view.View
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

class LfoView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    var lfoWave: Int = 0
        set(v) { field = v; invalidate() }
    var rate: Float = 0.25f
        set(v) { field = v; invalidate() }
    var amount: Float = 1.0f
        set(v) { field = v; invalidate() }
    var syncEnabled: Boolean = false
        set(v) { field = v; invalidate() }
    var syncRateIdx: Int = 4
        set(v) { field = v; invalidate() }
    var title: String = "LFO 1"
        set(v) { field = v; invalidate() }

    private val bgPaint = Paint().apply { color = Color.parseColor("#0B0F17") }
    private val midPaint = Paint().apply { color = Color.parseColor("#1E293B"); strokeWidth = 2f }
    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#A855F7")
        style = Paint.Style.STROKE
        strokeWidth = 4f
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#CBD5E1")
        textSize = 22f
    }
    private val path = Path()

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        canvas.drawRect(0f, 0f, w, h, bgPaint)
        canvas.drawLine(0f, h / 2f, w, h / 2f, midPaint)

        val cycles = if (syncEnabled) {
            1f + (syncRateIdx.coerceIn(0, 7) * 0.75f)
        } else {
            1.5f + rate * 5f
        }
        val ampScale = amount.coerceIn(0f, 1f)
        val steps = 100
        path.reset()
        for (i in 0..steps) {
            val p = ((i.toFloat() / steps) * cycles) % 1.0f
            val s = when (lfoWave) {
                0 -> sin(2.0 * PI * p).toFloat()
                1 -> 1f - 4f * abs(p - 0.5f)
                2 -> 2f * p - 1f
                3 -> if (p < 0.5f) 0.9f else -0.9f
                else -> (((i / 8) * 37) % 11) / 5.5f - 1f
            }
            val x = (i.toFloat() / steps) * w
            val y = h / 2f - s * ampScale * (h * 0.34f)
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        canvas.drawPath(path, linePaint)
        val wName = SynthPresets.lfoWaves.getOrElse(lfoWave) { "Sine" }
        val rateText = if (syncEnabled) {
            SynthPresets.syncRateNames.getOrElse(syncRateIdx) { "1/4" }
        } else {
            String.format("%.1f Hz", 0.1f + rate * 18f)
        }
        val amtPct = (ampScale * 100f).toInt()
        canvas.drawText("$title • $wName ($rateText, $amtPct%)", 10f, 26f, textPaint)
    }
}
