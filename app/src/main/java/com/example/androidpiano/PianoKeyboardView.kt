package com.example.androidpiano

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View

class PianoKeyboardView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    var onNoteEvent: ((note: Int, isOn: Boolean) -> Unit)? = null

    private val startNote = 36 // C2
    private val endNote = 96   // C7

    private val whitePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    private val whitePressedPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#90CAF9") }
    private val blackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#1E1E1E") }
    private val blackPressedPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#1976D2") }
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#B0B0B0")
        style = Paint.Style.STROKE
        strokeWidth = 2f
    }

    private data class KeyRect(val note: Int, val isBlack: Boolean, val rect: RectF)

    private val keys = mutableListOf<KeyRect>()
    private val pressedNotes = mutableSetOf<Int>()
    private val pointerToNote = mutableMapOf<Int, Int>()

    fun setExternalNoteState(note: Int, isOn: Boolean) {
        if (isOn) pressedNotes.add(note) else pressedNotes.remove(note)
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        keys.clear()
        val whiteCount = (startNote..endNote).count { !isBlackKey(it) }
        if (whiteCount == 0) return

        val whiteWidth = w.toFloat() / whiteCount
        val blackWidth = whiteWidth * 0.62f
        val blackHeight = h * 0.62f

        var whiteIndex = 0
        for (note in startNote..endNote) {
            if (!isBlackKey(note)) {
                val left = whiteIndex * whiteWidth
                keys.add(KeyRect(note, false, RectF(left, 0f, left + whiteWidth, h.toFloat())))
                whiteIndex++
            }
        }

        whiteIndex = 0
        for (note in startNote..endNote) {
            if (!isBlackKey(note)) {
                whiteIndex++
            } else {
                val centerX = whiteIndex * whiteWidth
                keys.add(KeyRect(note, true, RectF(centerX - blackWidth / 2f, 0f, centerX + blackWidth / 2f, blackHeight)))
            }
        }
    }

    override fun onDraw(canvas: Canvas) {
        for (key in keys) {
            if (!key.isBlack) {
                val p = if (pressedNotes.contains(key.note)) whitePressedPaint else whitePaint
                canvas.drawRect(key.rect, p)
                canvas.drawRect(key.rect, borderPaint)
            }
        }
        for (key in keys) {
            if (key.isBlack) {
                val p = if (pressedNotes.contains(key.note)) blackPressedPaint else blackPaint
                canvas.drawRoundRect(key.rect, 6f, 6f, p)
            }
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val action = event.actionMasked
        val idx = event.actionIndex
        val pointerId = event.getPointerId(idx)

        when (action) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                val note = findNoteAt(event.getX(idx), event.getY(idx))
                if (note != null) {
                    pointerToNote[pointerId] = note
                    if (pressedNotes.add(note)) {
                        onNoteEvent?.invoke(note, true)
                        invalidate()
                    }
                }
            }
            MotionEvent.ACTION_MOVE -> {
                for (p in 0 until event.pointerCount) {
                    val pid = event.getPointerId(p)
                    val newNote = findNoteAt(event.getX(p), event.getY(p))
                    val oldNote = pointerToNote[pid]
                    if (newNote != oldNote) {
                        if (oldNote != null) {
                            pressedNotes.remove(oldNote)
                            onNoteEvent?.invoke(oldNote, false)
                        }
                        if (newNote != null) {
                            pointerToNote[pid] = newNote
                            pressedNotes.add(newNote)
                            onNoteEvent?.invoke(newNote, true)
                        } else {
                            pointerToNote.remove(pid)
                        }
                        invalidate()
                    }
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP, MotionEvent.ACTION_CANCEL -> {
                val oldNote = pointerToNote.remove(pointerId)
                if (oldNote != null && pressedNotes.remove(oldNote)) {
                    onNoteEvent?.invoke(oldNote, false)
                    invalidate()
                }
            }
        }
        return true
    }

    private fun findNoteAt(x: Float, y: Float): Int? {
        for (i in keys.indices.reversed()) {
            val k = keys[i]
            if (k.rect.contains(x, y)) return k.note
        }
        return null
    }

    private fun isBlackKey(note: Int): Boolean {
        return when (note % 12) {
            1, 3, 6, 8, 10 -> true
            else -> false
        }
    }
}
