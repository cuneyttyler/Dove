package com.example.androidpiano

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View

class OverviewStripView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    var onSeekWhiteOffset: ((Float) -> Unit)? = null

    private var scrollWhiteOffset = 0f
    private var visibleWhiteKeys = PianoKeyboardView.TOTAL_WHITE_KEYS

    private val activeNotes = BooleanArray(128)

    private val bgPaint = Paint().apply { color = Color.parseColor("#181C24") }
    private val whitePaint = Paint().apply { color = Color.parseColor("#CBD2DE") }
    private val activeWhitePaint = Paint().apply { color = Color.parseColor("#4FC3F7") }
    private val blackPaint = Paint().apply { color = Color.parseColor("#242A36") }
    private val activeBlackPaint = Paint().apply { color = Color.parseColor("#0288D1") }
    private val viewportPaint = Paint().apply {
        color = Color.parseColor("#FFB74D")
        style = Paint.Style.STROKE
        strokeWidth = 3f
    }

    fun setViewport(scrollOffset: Float, visibleWhites: Int) {
        scrollWhiteOffset = scrollOffset
        visibleWhiteKeys = visibleWhites
        invalidate()
    }

    fun setNoteActive(note: Int, isOn: Boolean) {
        if (note in 0..127) {
            activeNotes[note] = isOn
            invalidate()
        }
    }

    fun clearAll() {
        activeNotes.fill(false)
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        canvas.drawRect(0f, 0f, w, h, bgPaint)
        val whiteW = w / PianoKeyboardView.TOTAL_WHITE_KEYS.toFloat()

        var whiteIdx = 0
        for (note in PianoKeyboardView.MIN_NOTE..PianoKeyboardView.MAX_NOTE) {
            if (!PianoKeyboardView.isBlackKey(note)) {
                val left = whiteIdx * whiteW
                val p = if (activeNotes[note]) activeWhitePaint else whitePaint
                canvas.drawRect(left + 0.5f, 2f, left + whiteW - 0.5f, h - 2f, p)
                whiteIdx++
            }
        }

        whiteIdx = 0
        for (note in PianoKeyboardView.MIN_NOTE..PianoKeyboardView.MAX_NOTE) {
            if (!PianoKeyboardView.isBlackKey(note)) {
                whiteIdx++
            } else {
                val cx = whiteIdx * whiteW
                val bw = whiteW * 0.6f
                val p = if (activeNotes[note]) activeBlackPaint else blackPaint
                canvas.drawRect(cx - bw / 2f, 2f, cx + bw / 2f, h * 0.6f, p)
            }
        }

        if (visibleWhiteKeys < PianoKeyboardView.TOTAL_WHITE_KEYS) {
            val left = scrollWhiteOffset * whiteW
            val right = (scrollWhiteOffset + visibleWhiteKeys) * whiteW
            canvas.drawRect(RectF(left, 1.5f, right, h - 1.5f), viewportPaint)
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (visibleWhiteKeys >= PianoKeyboardView.TOTAL_WHITE_KEYS) return false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                val whiteW = width.toFloat() / PianoKeyboardView.TOTAL_WHITE_KEYS.toFloat()
                val targetCenter = event.x / whiteW
                val newOffset = targetCenter - visibleWhiteKeys / 2f
                onSeekWhiteOffset?.invoke(newOffset)
                return true
            }
        }
        return super.onTouchEvent(event)
    }
}
