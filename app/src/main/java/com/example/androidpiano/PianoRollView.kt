package com.example.androidpiano

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View

class PianoRollView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    var onGridChanged: (() -> Unit)? = null
    var onBeforeTouchMutate: (() -> Unit)? = null
    var onClipSelectionChanged: ((DawClip?) -> Unit)? = null

    var automationMode = false
        set(value) {
            field = value
            invalidate()
        }
    var playheadBeat: Float = -1f
        set(value) {
            field = value
            invalidate()
        }

    var selectedClipId: Long? = null
        set(value) {
            field = value
            invalidate()
        }

    private var track: DawTrackState? = null
    private val totalSteps = 64 // 4 bars full track view
    private val baseNote = 60   // C4
    private val rows = 13       // C4..C5
    private val keyRulerWidth = 74f

    private val bgPaint = Paint().apply { color = Color.parseColor("#0B0E14") }
    private val selRegionPaint = Paint().apply { color = Color.argb(28, 56, 189, 248) }
    private val rowDarkPaint = Paint().apply { color = Color.parseColor("#111622") }
    private val gridPaint = Paint().apply { color = Color.parseColor("#1E293B"); strokeWidth = 1.5f }
    private val beatPaint = Paint().apply { color = Color.parseColor("#334155"); strokeWidth = 2.5f }
    private val barPaint = Paint().apply { color = Color.parseColor("#64748B"); strokeWidth = 3.5f }
    private val whiteKeyPaint = Paint().apply { color = Color.parseColor("#E2E8F0") }
    private val blackKeyPaint = Paint().apply { color = Color.parseColor("#1E293B") }
    private val keyLabelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 18f }
    private val noteActivePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#38BDF8") }
    private val noteDimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#475569") }
    private val noteTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#0B0E14")
        textSize = 14f
        textAlign = Paint.Align.CENTER
    }
    private val autoPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#F59E0B")
        strokeWidth = 5f
    }
    private val playheadPaint = Paint().apply {
        color = Color.parseColor("#EF4444")
        strokeWidth = 4f
    }

    fun bindTrack(t: DawTrackState, clipId: Long? = null) {
        track = t
        selectedClipId = clipId ?: t.clips.firstOrNull()?.id
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        canvas.drawRect(0f, 0f, w, h, bgPaint)

        val gridLeft = if (automationMode) 0f else keyRulerWidth
        val gridW = (w - gridLeft).coerceAtLeast(1f)
        val cellW = gridW / totalSteps
        val cellH = h / rows

        val t = track
        val selClip = t?.clips?.firstOrNull { it.id == selectedClipId }
        if (selClip != null) {
            val sx = gridLeft + selClip.startStep * cellW
            val ex = gridLeft + (selClip.startStep + selClip.lengthSteps) * cellW
            canvas.drawRect(sx, 0f, ex, h, selRegionPaint)
        }

        if (!automationMode) {
            for (r in 0 until rows) {
                val note = (baseNote + rows - 1) - r
                val top = r * cellH
                val isBlack = isBlackKey(note)
                if (isBlack) {
                    canvas.drawRect(gridLeft, top, w, top + cellH, rowDarkPaint)
                }
                canvas.drawRect(0f, top, keyRulerWidth - 2f, top + cellH - 1f, if (isBlack) blackKeyPaint else whiteKeyPaint)
                keyLabelPaint.color = if (isBlack) Color.WHITE else Color.BLACK
                canvas.drawText(noteName(note), 8f, top + cellH * 0.68f, keyLabelPaint)
            }
        }

        for (s in 0..totalSteps) {
            val x = gridLeft + s * cellW
            val p = when {
                s % 16 == 0 -> barPaint
                s % 4 == 0 -> beatPaint
                else -> gridPaint
            }
            canvas.drawLine(x, 0f, x, h, p)
        }
        for (r in 0..rows) {
            val y = r * cellH
            canvas.drawLine(gridLeft, y, w, y, gridPaint)
        }

        if (t == null) return

        if (!automationMode) {
            // Draw all clips in the whole track: selected clip bright, other clips dimmed
            for (clip in t.clips) {
                val isSel = clip.id == selectedClipId
                val paint = if (isSel) noteActivePaint else noteDimPaint
                for ((relStep, note) in clip.notes) {
                    val globalStep = clip.startStep + relStep
                    val r = (baseNote + rows - 1) - note
                    if (r in 0 until rows && globalStep in 0 until totalSteps) {
                        val left = gridLeft + globalStep * cellW + 1.5f
                        val top = r * cellH + 2.5f
                        canvas.drawRoundRect(left, top, left + cellW - 3f, top + cellH - 5f, 4f, 4f, paint)
                        if (isSel && cellW >= 18f) {
                            canvas.drawText(noteName(note), left + (cellW - 3f) / 2f, top + cellH * 0.62f, noteTextPaint)
                        }
                    }
                }
            }
        } else {
            val lane = t.automationLanes[t.activeAutoParam] ?: emptyMap()
            val pName = AutomationParams.names.getOrElse(t.activeAutoParam) { "Volume" }
            val labelP = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#F59E0B")
                textSize = 24f
            }
            canvas.drawText("Automation: $pName (Tap or drag to draw curve)", 16f, 30f, labelP)

            val sorted = lane.entries.sortedBy { it.key }
            for (i in sorted.indices) {
                val (s, v) = sorted[i]
                val x = gridLeft + (s + 0.5f) * cellW
                val y = (1f - v) * h
                canvas.drawCircle(x, y, 10f, autoPaint)
                if (i > 0) {
                    val (ps, pv) = sorted[i - 1]
                    canvas.drawLine(gridLeft + (ps + 0.5f) * cellW, (1f - pv) * h, x, y, autoPaint)
                }
            }
        }

        if (playheadBeat >= 0f) {
            val stepPos = (playheadBeat / 0.25f) % totalSteps
            val px = gridLeft + stepPos * cellW
            canvas.drawLine(px, 0f, px, h, playheadPaint)
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val t = track ?: return false
        val gridLeft = if (automationMode) 0f else keyRulerWidth
        if (event.x < gridLeft) return true

        val gridW = (width - gridLeft).coerceAtLeast(1f)
        if (event.action == MotionEvent.ACTION_DOWN || (automationMode && event.action == MotionEvent.ACTION_MOVE)) {
            val step = (((event.x - gridLeft) / gridW) * totalSteps).toInt().coerceIn(0, totalSteps - 1)
            if (event.action == MotionEvent.ACTION_DOWN) {
                if (automationMode) {
                    onBeforeTouchMutate?.invoke()
                }
            }
            if (automationMode) {
                val valNorm = (1f - (event.y / height)).coerceIn(0f, 1f)
                val lane = t.automationLanes.getOrPut(t.activeAutoParam) { mutableMapOf() }
                lane[step] = valNorm
            } else {
                val row = ((event.y / height) * rows).toInt().coerceIn(0, rows - 1)
                val note = (baseNote + rows - 1) - row

                // Check if user tapped outside the currently selected clip
                val currentSel = t.clips.firstOrNull { it.id == selectedClipId }
                val clickedClip = t.clips.firstOrNull { step >= it.startStep && step < it.startStep + it.lengthSteps }

                if (clickedClip != null && clickedClip.id != currentSel?.id) {
                    // Selection updates to the clip tapped
                    selectedClipId = clickedClip.id
                    onClipSelectionChanged?.invoke(clickedClip)
                    invalidate()
                    return true
                }

                onBeforeTouchMutate?.invoke()
                val targetClip = clickedClip ?: run {
                    // Tapped outside any clip: create a 1-bar clip at snapped bar and select it
                    val barStart = (step / 16) * 16
                    val newClip = DawClip(System.nanoTime(), barStart, 16)
                    t.clips.add(newClip)
                    selectedClipId = newClip.id
                    onClipSelectionChanged?.invoke(newClip)
                    newClip
                }

                val relStep = step - targetClip.startStep
                val key = Pair(relStep, note)
                if (!targetClip.notes.remove(key)) {
                    targetClip.notes.add(key)
                    AudioEngine.nativePushTrackMidi(t.index, 0x90, note, 105)
                }
            }
            onGridChanged?.invoke()
            invalidate()
            return true
        }
        return super.onTouchEvent(event)
    }

    private fun isBlackKey(n: Int): Boolean = (n % 12) in setOf(1, 3, 6, 8, 10)

    private fun noteName(n: Int): String {
        val names = arrayOf("C", "C#", "D", "D#", "E", "F", "F#", "G", "G#", "A", "A#", "B")
        return "${names[n % 12]}${(n / 12) - 1}"
    }
}
