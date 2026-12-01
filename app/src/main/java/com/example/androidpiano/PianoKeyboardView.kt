package com.example.androidpiano

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import kotlin.math.roundToInt

class PianoKeyboardView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    companion object {
        const val MIN_NOTE = 21  // A0
        const val MAX_NOTE = 108 // C8
        const val TOTAL_WHITE_KEYS = 52

        fun isBlackKey(note: Int): Boolean = when (note % 12) {
            1, 3, 6, 8, 10 -> true
            else -> false
        }

        fun noteName(note: Int): String {
            val names = arrayOf("C", "C#", "D", "D#", "E", "F", "F#", "G", "G#", "A", "A#", "B")
            val octave = (note / 12) - 1
            return "${names[note % 12]}$octave"
        }

        private fun blackKeyOffsetFraction(note: Int): Float = when (note % 12) {
            1 -> -0.10f  // C#
            3 -> +0.10f  // D#
            6 -> -0.12f  // F#
            8 -> 0.00f   // G#
            10 -> +0.12f // A#
            else -> 0f
        }
    }

    var onTouchNote: ((note: Int, velocity: Int, isOn: Boolean) -> Unit)? = null
    var onViewportChanged: ((scrollWhiteOffset: Float, visibleWhiteKeys: Int) -> Unit)? = null

    var showLabels: Boolean = true
        set(value) {
            field = value
            invalidate()
        }

    var visibleWhiteKeys: Int = TOTAL_WHITE_KEYS
        set(value) {
            field = value.coerceIn(14, TOTAL_WHITE_KEYS)
            scrollWhiteOffset = scrollWhiteOffset.coerceIn(0f, (TOTAL_WHITE_KEYS - field).toFloat())
            rebuildKeyRects()
            invalidate()
            onViewportChanged?.invoke(scrollWhiteOffset, field)
        }

    var scrollWhiteOffset: Float = 0f
        set(value) {
            val maxOff = (TOTAL_WHITE_KEYS - visibleWhiteKeys).coerceAtLeast(0).toFloat()
            val clamped = value.coerceIn(0f, maxOff)
            if (field != clamped) {
                field = clamped
                rebuildKeyRects()
                invalidate()
                onViewportChanged?.invoke(field, visibleWhiteKeys)
            }
        }

    private val midiHeld = BooleanArray(128)
    private val touchHeld = BooleanArray(128)
    private val sustainedHeld = BooleanArray(128)
    private var sustainPedalDown = false

    private val pointerToNote = mutableMapOf<Int, Int>()

    private data class KeyRect(val note: Int, val isBlack: Boolean, val rect: RectF, val whiteIdx: Int)
    private val keys = mutableListOf<KeyRect>()

    private val whitePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#F4F6F9") }
    private val whiteMidiPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#4FC3F7") }
    private val whiteTouchPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#FFD54F") }
    private val whiteSustainPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#B2EBF2") }

    private val blackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#181B22") }
    private val blackMidiPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#0288D1") }
    private val blackTouchPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#F57C00") }
    private val blackSustainPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#00838F") }

    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#8A92A0")
        style = Paint.Style.STROKE
        strokeWidth = 1.5f
    }

    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#4A5160")
        textAlign = Paint.Align.CENTER
        textSize = 20f
    }

    private val middleCPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#1976D2")
        textAlign = Paint.Align.CENTER
        textSize = 21f
        isFakeBoldText = true
    }

    fun setMidiNoteState(note: Int, isOn: Boolean) {
        if (note !in 0..127) return
        midiHeld[note] = isOn
        if (!isOn && sustainPedalDown) {
            sustainedHeld[note] = true
        } else if (isOn) {
            sustainedHeld[note] = false
            ensureNoteVisible(note)
        } else {
            sustainedHeld[note] = false
        }
        invalidate()
    }

    fun setSustainPedal(down: Boolean) {
        sustainPedalDown = down
        if (!down) {
            sustainedHeld.fill(false)
        }
        invalidate()
    }

    fun clearAllVisuals() {
        midiHeld.fill(false)
        touchHeld.fill(false)
        sustainedHeld.fill(false)
        sustainPedalDown = false
        invalidate()
    }

    fun ensureNoteVisible(note: Int) {
        if (visibleWhiteKeys >= TOTAL_WHITE_KEYS) return
        val clamped = note.coerceIn(MIN_NOTE, MAX_NOTE)
        var wIdx = 0
        for (n in MIN_NOTE until clamped) {
            if (!isBlackKey(n)) wIdx++
        }
        if (wIdx < scrollWhiteOffset + 1f) {
            scrollWhiteOffset = (wIdx - 2f).coerceAtLeast(0f)
        } else if (wIdx >= scrollWhiteOffset + visibleWhiteKeys - 2f) {
            scrollWhiteOffset = (wIdx - visibleWhiteKeys + 3f)
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        rebuildKeyRects()
    }

    private fun rebuildKeyRects() {
        keys.clear()
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val whiteWidth = w / visibleWhiteKeys.toFloat()
        val blackWidth = whiteWidth * 0.58f
        val blackHeight = h * 0.61f

        var whiteIdx = 0
        for (note in MIN_NOTE..MAX_NOTE) {
            if (!isBlackKey(note)) {
                val left = (whiteIdx - scrollWhiteOffset) * whiteWidth
                keys.add(KeyRect(note, false, RectF(left, 0f, left + whiteWidth, h), whiteIdx))
                whiteIdx++
            }
        }

        whiteIdx = 0
        for (note in MIN_NOTE..MAX_NOTE) {
            if (!isBlackKey(note)) {
                whiteIdx++
            } else {
                val borderX = (whiteIdx - scrollWhiteOffset) * whiteWidth
                val centerX = borderX + blackKeyOffsetFraction(note) * whiteWidth
                keys.add(
                    KeyRect(
                        note,
                        true,
                        RectF(centerX - blackWidth / 2f, 0f, centerX + blackWidth / 2f, blackHeight),
                        whiteIdx
                    )
                )
            }
        }

        labelPaint.textSize = (whiteWidth * 0.34f).coerceIn(12f, 24f)
        middleCPaint.textSize = (whiteWidth * 0.36f).coerceIn(13f, 26f)
    }

    override fun onDraw(canvas: Canvas) {
        val h = height.toFloat()
        // White keys
        for (k in keys) {
            if (k.isBlack) continue
            if (k.rect.right < 0f || k.rect.left > width) continue
            val p = when {
                touchHeld[k.note] -> whiteTouchPaint
                midiHeld[k.note] -> whiteMidiPaint
                sustainedHeld[k.note] -> whiteSustainPaint
                else -> whitePaint
            }
            canvas.drawRect(k.rect, p)
            canvas.drawRect(k.rect, borderPaint)

            if (showLabels && (k.note % 12 == 0 || k.note == MIN_NOTE)) {
                val lbl = noteName(k.note)
                val paint = if (k.note == 60) middleCPaint else labelPaint
                canvas.drawText(lbl, k.rect.centerX(), h - 14f, paint)
            }
        }

        // Black keys
        for (k in keys) {
            if (!k.isBlack) continue
            if (k.rect.right < 0f || k.rect.left > width) continue
            val p = when {
                touchHeld[k.note] -> blackTouchPaint
                midiHeld[k.note] -> blackMidiPaint
                sustainedHeld[k.note] -> blackSustainPaint
                else -> blackPaint
            }
            canvas.drawRoundRect(k.rect, 5f, 5f, p)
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
                    val vel = velocityFromY(event.getY(idx))
                    if (!touchHeld[note]) {
                        touchHeld[note] = true
                        sustainedHeld[note] = false
                        onTouchNote?.invoke(note, vel, true)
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
                            releaseTouchNote(oldNote, pid)
                        }
                        if (newNote != null) {
                            pointerToNote[pid] = newNote
                            val vel = velocityFromY(event.getY(p))
                            if (!touchHeld[newNote]) {
                                touchHeld[newNote] = true
                                sustainedHeld[newNote] = false
                                onTouchNote?.invoke(newNote, vel, true)
                            }
                        } else {
                            pointerToNote.remove(pid)
                        }
                        invalidate()
                    }
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP, MotionEvent.ACTION_CANCEL -> {
                val oldNote = pointerToNote.remove(pointerId)
                if (oldNote != null) {
                    releaseTouchNote(oldNote, pointerId)
                    invalidate()
                }
            }
        }
        return true
    }

    private fun releaseTouchNote(note: Int, excludedPid: Int) {
        val stillHeldByOtherPointer = pointerToNote.any { (pid, n) -> pid != excludedPid && n == note }
        if (!stillHeldByOtherPointer && touchHeld[note]) {
            touchHeld[note] = false
            if (sustainPedalDown) {
                sustainedHeld[note] = true
            }
            onTouchNote?.invoke(note, 0, false)
        }
    }

    private fun velocityFromY(y: Float): Int {
        val ratio = (y / height.toFloat().coerceAtLeast(1f)).coerceIn(0f, 1f)
        return (58 + ratio * 64).roundToInt().coerceIn(1, 127)
    }

    private fun findNoteAt(x: Float, y: Float): Int? {
        for (i in keys.indices.reversed()) {
            val k = keys[i]
            if (k.rect.contains(x, y)) return k.note
        }
        return null
    }
}
