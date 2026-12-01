package com.example.androidpiano

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.util.AttributeSet
import android.view.GestureDetector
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
            if (followPlayhead && value >= 0f && width > 0) {
                val gridLeft = if (automationMode) 0f else keyRulerWidth
                val gridW = (width - gridLeft).coerceAtLeast(1f)
                val cellW = (gridW / 64f).coerceAtLeast(18f)
                val px = (value / 0.25f) * cellW - scrollX
                if (px > gridW * 0.8f || px < 0f) {
                    scrollX = ((value / 0.25f) * cellW - gridW * 0.65f).coerceAtLeast(0f)
                }
            }
            invalidate()
        }
    var followPlayhead: Boolean = false

    var selectedClipId: Long? = null
        set(value) {
            field = value
            invalidate()
        }

    private var track: DawTrackState? = null
    private var scrollX = 0f
    private var scrollY = -1f
    private val minMidi = 24     // C1
    private val maxMidi = 108    // C8
    private val totalRows = maxMidi - minMidi + 1 // 85 keys across 7 octaves
    private val visibleRows = 13 // ~1 octave visible cleanly at a time
    private val keyRulerWidth = 74f

    private fun rowHeightPx(): Float = (height.toFloat() / visibleRows).coerceAtLeast(32f)

    private fun ensureScrollYInitialized() {
        val rowH = rowHeightPx()
        val maxScrollY = (totalRows * rowH - height.toFloat()).coerceAtLeast(0f)
        if (scrollY < 0f) {
            // Default view shows C4..C5 (row for note 72 = C5 at top)
            scrollY = ((maxMidi - 72) * rowH).coerceIn(0f, maxScrollY)
        } else {
            scrollY = scrollY.coerceIn(0f, maxScrollY)
        }
    }

    private fun currentTotalSteps(): Int {
        val t = track
        val maxClipEnd = t?.clips?.maxOfOrNull { it.startStep + it.lengthSteps } ?: 64
        val playStep = if (playheadBeat >= 0f) (playheadBeat / 0.25f).toInt() + 16 else 64
        val rawMax = maxOf(64, maxClipEnd, playStep)
        return ((rawMax + 15) / 16) * 16
    }

    private fun cellWidthPx(): Float {
        val gridLeft = if (automationMode) 0f else keyRulerWidth
        val gridW = (width - gridLeft).coerceAtLeast(1f)
        return (gridW / 64f).coerceAtLeast(18f)
    }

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
    private val noteSelBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#F59E0B")
        style = Paint.Style.STROKE
        strokeWidth = 4f
    }
    private val resizeHandlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }

    private var selectedNote: Pair<Long, Pair<Int, Int>>? = null
    private var resizeCandidateClip: DawClip? = null
    private var resizeCandidateKey: Pair<Int, Int>? = null
    private var resizeDownX = 0f
    private var isResizingNote = false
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
        val targetId = clipId ?: t.clips.firstOrNull()?.id
        selectedClipId = targetId
        val sel = t.clips.firstOrNull { it.id == targetId }
        if (sel != null && width > 0) {
            val gridW = (width - keyRulerWidth).coerceAtLeast(1f)
            val cw = (gridW / 64f).coerceAtLeast(18f)
            val sx = sel.startStep * cw
            val ex = (sel.startStep + sel.lengthSteps) * cw
            if (sx < scrollX || ex > scrollX + gridW) {
                scrollX = sx.coerceAtLeast(0f)
            }
            if (sel.notes.isNotEmpty() && height > 0) {
                val avgNote = sel.notes.map { it.second }.average().toInt().coerceIn(minMidi, maxMidi)
                val rowH = rowHeightPx()
                val maxSY = (totalRows * rowH - height.toFloat()).coerceAtLeast(0f)
                val targetY = ((maxMidi - (avgNote + 5)).coerceAtLeast(0) * rowH).coerceIn(0f, maxSY)
                if (scrollY < 0f || ((maxMidi - avgNote) * rowH !in scrollY..(scrollY + height))) {
                    scrollY = targetY
                }
            }
        }
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        canvas.drawRect(0f, 0f, w, h, bgPaint)

        val gridLeft = if (automationMode) 0f else keyRulerWidth
        val cellW = cellWidthPx()
        ensureScrollYInitialized()
        val cellH = rowHeightPx()

        val t = track
        val selClip = t?.clips?.firstOrNull { it.id == selectedClipId }
        if (selClip != null) {
            val sx = (gridLeft + selClip.startStep * cellW - scrollX).coerceAtLeast(gridLeft)
            val ex = (gridLeft + (selClip.startStep + selClip.lengthSteps) * cellW - scrollX).coerceAtMost(w)
            if (ex > sx) canvas.drawRect(sx, 0f, ex, h, selRegionPaint)
        }

        val firstVisRow = ((scrollY / cellH).toInt() - 1).coerceIn(0, totalRows - 1)
        val lastVisRow = (((scrollY + h) / cellH).toInt() + 1).coerceIn(0, totalRows - 1)

        if (!automationMode) {
            for (r in firstVisRow..lastVisRow) {
                val note = maxMidi - r
                val top = r * cellH - scrollY
                val isBlack = isBlackKey(note)
                if (isBlack) {
                    canvas.drawRect(gridLeft, top, w, top + cellH, rowDarkPaint)
                }
                canvas.drawLine(gridLeft, top + cellH, w, top + cellH, if (note % 12 == 0) beatPaint else gridPaint)
            }
        } else {
            val autoCellH = h / visibleRows
            for (r in 0..visibleRows) {
                val y = r * autoCellH
                canvas.drawLine(gridLeft, y, w, y, gridPaint)
            }
        }

        val firstVisStep = ((scrollX / cellW).toInt() - 1).coerceAtLeast(0)
        val lastVisStep = ((scrollX + (w - gridLeft)) / cellW).toInt() + 2
        for (s in firstVisStep..lastVisStep) {
            val x = gridLeft + s * cellW - scrollX
            if (x < gridLeft - 1f || x > w + 1f) continue
            val p = when {
                s % 16 == 0 -> barPaint
                s % 4 == 0 -> beatPaint
                else -> gridPaint
            }
            canvas.drawLine(x, 0f, x, h, p)
        }

        if (t != null) {
            if (!automationMode) {
                // Draw all clips in the whole track: selected clip bright, other clips dimmed
                for (clip in t.clips) {
                    val isSel = clip.id == selectedClipId
                    val paint = if (isSel) noteActivePaint else noteDimPaint
                    for ((relStep, note) in clip.notes) {
                        val globalStep = clip.startStep + relStep
                        val lenSteps = (clip.noteLengths[Pair(relStep, note)] ?: 1).coerceAtLeast(1)
                        val r = maxMidi - note
                        if (r in 0 until totalRows) {
                            val left = gridLeft + globalStep * cellW - scrollX + 1.5f
                            val noteW = (lenSteps * cellW - 3f).coerceAtLeast(cellW - 3f)
                            val right = left + noteW
                            val top = r * cellH - scrollY + 2.5f
                            val bottom = top + cellH - 5f
                            if (right < gridLeft || left > w || bottom < 0f || top > h) continue
                            val drawLeft = left.coerceAtLeast(gridLeft)
                            canvas.drawRoundRect(drawLeft, top, right, bottom, 4f, 4f, paint)
                            val isSelNote = selectedNote == Pair(clip.id, Pair(relStep, note))
                            if (isSelNote) {
                                canvas.drawRoundRect(drawLeft, top, right, bottom, 4f, 4f, noteSelBorderPaint)
                                canvas.drawRoundRect((right - 7f).coerceAtLeast(drawLeft), top + 4f, right - 1f, bottom - 4f, 2f, 2f, resizeHandlePaint)
                            }
                            if (isSel && cellW >= 18f && drawLeft + 24f <= right) {
                                canvas.drawText(noteName(note), (drawLeft + right) / 2f, top + cellH * 0.62f, noteTextPaint)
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
                    val x = gridLeft + (s + 0.5f) * cellW - scrollX
                    val y = (1f - v) * h
                    canvas.drawCircle(x, y, 10f, autoPaint)
                    if (i > 0) {
                        val (ps, pv) = sorted[i - 1]
                        canvas.drawLine(gridLeft + (ps + 0.5f) * cellW - scrollX, (1f - pv) * h, x, y, autoPaint)
                    }
                }
            }
        }

        if (playheadBeat >= 0f) {
            val px = gridLeft + (playheadBeat / 0.25f) * cellW - scrollX
            if (px in gridLeft..w) {
                canvas.drawLine(px, 0f, px, h, playheadPaint)
            }
        }

        // Draw fixed Piano key ruler last across visible octaves
        if (!automationMode) {
            for (r in firstVisRow..lastVisRow) {
                val note = maxMidi - r
                val top = r * cellH - scrollY
                val isBlack = isBlackKey(note)
                canvas.drawRect(0f, top, keyRulerWidth - 2f, top + cellH - 1f, if (isBlack) blackKeyPaint else whiteKeyPaint)
                keyLabelPaint.color = when {
                    note % 12 == 0 -> Color.parseColor("#1D4ED8")
                    isBlack -> Color.WHITE
                    else -> Color.BLACK
                }
                canvas.drawText(noteName(note), 8f, top + cellH * 0.68f, keyLabelPaint)
            }
        }
    }

    private fun findNoteHit(x: Float, y: Float, includeRightHandleMargin: Boolean = false): Pair<DawClip, Pair<Int, Int>>? {
        val t = track ?: return null
        ensureScrollYInitialized()
        val cellH = rowHeightPx()
        val row = ((y + scrollY) / cellH).toInt().coerceIn(0, totalRows - 1)
        val note = maxMidi - row
        val gridLeft = keyRulerWidth
        if (x < gridLeft) return null
        val cellW = cellWidthPx()
        for (clip in t.clips) {
            for ((ns, nn) in clip.notes) {
                if (nn != note) continue
                val len = (clip.noteLengths[Pair(ns, nn)] ?: 1).coerceAtLeast(1)
                val left = gridLeft + (clip.startStep + ns) * cellW - scrollX
                val right = left + len * cellW
                val extra = if (includeRightHandleMargin) 28f else 4f
                if (x in (left - 4f)..(right + extra)) {
                    return Pair(clip, Pair(ns, nn))
                }
            }
        }
        return null
    }

    private fun handleSingleTapNote(x: Float, y: Float) {
        val t = track ?: return
        ensureScrollYInitialized()
        val cellH = rowHeightPx()
        val row = ((y + scrollY) / cellH).toInt().coerceIn(0, totalRows - 1)
        val note = maxMidi - row

        val gridLeft = keyRulerWidth
        if (x < gridLeft) {
            AudioEngine.nativePushTrackMidi(t.index, 0x90, note, 105)
            return
        }

        // Single tap on an existing note selects it (and selects its clip) without deleting it
        val hit = findNoteHit(x, y, includeRightHandleMargin = false)
        if (hit != null) {
            val (clip, key) = hit
            selectedClipId = clip.id
            selectedNote = Pair(clip.id, key)
            onClipSelectionChanged?.invoke(clip)
            AudioEngine.nativePushTrackMidi(t.index, 0x90, key.second, 105)
            invalidate()
            return
        }

        val cellW = cellWidthPx()
        val step = (((x - gridLeft) + scrollX) / cellW).toInt().coerceAtLeast(0)
        val currentSel = t.clips.firstOrNull { it.id == selectedClipId }
        val clickedClip = t.clips.firstOrNull { step >= it.startStep && step < it.startStep + it.lengthSteps }

        if (clickedClip != null && clickedClip.id != currentSel?.id) {
            selectedClipId = clickedClip.id
            selectedNote = null
            onClipSelectionChanged?.invoke(clickedClip)
            invalidate()
            return
        }

        onBeforeTouchMutate?.invoke()
        val targetClip = clickedClip ?: run {
            val barStart = (step / 16) * 16
            val newClip = DawClip(System.nanoTime(), barStart, 16)
            t.clips.add(newClip)
            selectedClipId = newClip.id
            onClipSelectionChanged?.invoke(newClip)
            newClip
        }

        val relStep = step - targetClip.startStep
        val key = Pair(relStep, note)
        targetClip.notes.add(key)
        targetClip.noteLengths[key] = 1
        selectedNote = Pair(targetClip.id, key)
        AudioEngine.nativePushTrackMidi(t.index, 0x90, note, 105)
        onGridChanged?.invoke()
        invalidate()
    }

    private fun handleDoubleTapRemove(x: Float, y: Float) {
        val hit = findNoteHit(x, y, includeRightHandleMargin = false) ?: return
        val (clip, key) = hit
        onBeforeTouchMutate?.invoke()
        clip.notes.remove(key)
        clip.noteLengths.remove(key)
        if (selectedNote == Pair(clip.id, key)) selectedNote = null
        onGridChanged?.invoke()
        invalidate()
    }

    private val noteGestureDetector = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent): Boolean = true

        override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
            if (!automationMode) {
                handleSingleTapNote(e.x, e.y)
            }
            return true
        }

        override fun onDoubleTap(e: MotionEvent): Boolean {
            if (!automationMode) {
                handleDoubleTapRemove(e.x, e.y)
            }
            return true
        }

        override fun onScroll(e1: MotionEvent?, e2: MotionEvent, distanceX: Float, distanceY: Float): Boolean {
            if (automationMode || isResizingNote) return false
            ensureScrollYInitialized()
            val maxSY = (totalRows * rowHeightPx() - height.toFloat()).coerceAtLeast(0f)
            scrollX = (scrollX + distanceX).coerceAtLeast(0f)
            scrollY = (scrollY + distanceY).coerceIn(0f, maxSY)
            invalidate()
            return true
        }
    })

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val t = track ?: return false
        if (!automationMode) {
            val cellW = cellWidthPx()
            val gridLeft = keyRulerWidth
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    isResizingNote = false
                    resizeCandidateClip = null
                    resizeCandidateKey = null
                    val hit = findNoteHit(event.x, event.y, includeRightHandleMargin = true)
                    if (hit != null) {
                        val (clip, key) = hit
                        val len = (clip.noteLengths[key] ?: 1).coerceAtLeast(1)
                        val rightPx = gridLeft + (clip.startStep + key.first + len) * cellW - scrollX
                        val isAlreadySel = selectedNote == Pair(clip.id, key)
                        val nearRightEdge = event.x in (rightPx - 24f)..(rightPx + 28f)
                        if (isAlreadySel || nearRightEdge) {
                            resizeCandidateClip = clip
                            resizeCandidateKey = key
                            resizeDownX = event.x
                        }
                    }
                }
                MotionEvent.ACTION_MOVE -> {
                    val cClip = resizeCandidateClip
                    val cKey = resizeCandidateKey
                    if (cClip != null && cKey != null) {
                        if (!isResizingNote && kotlin.math.abs(event.x - resizeDownX) > 10f) {
                            isResizingNote = true
                            onBeforeTouchMutate?.invoke()
                            selectedNote = Pair(cClip.id, cKey)
                            selectedClipId = cClip.id
                            parent?.requestDisallowInterceptTouchEvent(true)
                        }
                        if (isResizingNote) {
                            val stepAtFinger = (((event.x - gridLeft) + scrollX) / cellW).toInt()
                            val newLen = (stepAtFinger - (cClip.startStep + cKey.first) + 1).coerceAtLeast(1)
                            cClip.noteLengths[cKey] = newLen
                            val neededLen = ((cKey.first + newLen + 15) / 16) * 16
                            if (neededLen > cClip.lengthSteps) cClip.lengthSteps = neededLen
                            invalidate()
                            return true
                        }
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (isResizingNote) {
                        isResizingNote = false
                        resizeCandidateClip = null
                        resizeCandidateKey = null
                        parent?.requestDisallowInterceptTouchEvent(false)
                        onGridChanged?.invoke()
                        invalidate()
                        return true
                    }
                    resizeCandidateClip = null
                    resizeCandidateKey = null
                }
            }
            return noteGestureDetector.onTouchEvent(event)
        }

        val cellW = cellWidthPx()
        if (event.action == MotionEvent.ACTION_DOWN || event.action == MotionEvent.ACTION_MOVE) {
            val step = ((event.x + scrollX) / cellW).toInt().coerceAtLeast(0)
            if (event.action == MotionEvent.ACTION_DOWN) {
                onBeforeTouchMutate?.invoke()
            }
            val valNorm = (1f - (event.y / height)).coerceIn(0f, 1f)
            val lane = t.automationLanes.getOrPut(t.activeAutoParam) { mutableMapOf() }
            lane[step] = valNorm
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
