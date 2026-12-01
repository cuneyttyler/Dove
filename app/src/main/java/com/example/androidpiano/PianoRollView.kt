package com.example.androidpiano

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.Handler
import android.os.Looper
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
    var onLongTapMenuRequested: ((viewX: Float, viewY: Float, tappedStep: Int) -> Unit)? = null

    var gridSteps: Int = 1 // 1=1/16, 2=1/8, 4=1/4, 8=1/2, 16=1 Bar
        set(value) {
            field = value.coerceIn(1, 16)
            invalidate()
        }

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

    private val selectedNotes = mutableSetOf<Pair<Long, Pair<Int, Int>>>()
    private val previewHandler = Handler(Looper.getMainLooper())
    private val previewOffRunnables = mutableMapOf<Pair<Int, Int>, Runnable>()

    private enum class DragMode { NONE, MOVE, RESIZE_START, RESIZE_END }
    private data class DragNoteSnapshot(
        val clip: DawClip,
        val origKey: Pair<Int, Int>,
        val origLen: Int
    )
    private var candidateDragMode = DragMode.NONE
    private var activeDragMode = DragMode.NONE
    private var candidateClip: DawClip? = null
    private var candidateKey: Pair<Int, Int>? = null
    private var dragDownX = 0f
    private var dragDownY = 0f
    private var dragDownStep = 0
    private var dragDownNote = 60
    private var dragSnapshots: List<DragNoteSnapshot> = emptyList()
    private var currentActiveKeys: MutableList<Pair<DawClip, Pair<Int, Int>>> = mutableListOf()

    private fun previewNote(trackIdx: Int, midiNote: Int) {
        val key = Pair(trackIdx, midiNote)
        previewOffRunnables.remove(key)?.let { previewHandler.removeCallbacks(it) }
        AudioEngine.nativePushTrackMidi(trackIdx, 0x90, midiNote, 105)
        val offTask = Runnable {
            AudioEngine.nativePushTrackMidi(trackIdx, 0x80, midiNote, 0)
            previewOffRunnables.remove(key)
        }
        previewOffRunnables[key] = offTask
        previewHandler.postDelayed(offTask, 6000L)
    }

    fun getSelectedNoteItems(): List<Triple<DawClip, Pair<Int, Int>, Int>> {
        val t = track ?: return emptyList()
        val out = mutableListOf<Triple<DawClip, Pair<Int, Int>, Int>>()
        for (clip in t.clips) {
            for (k in clip.notes) {
                if (Pair(clip.id, k) in selectedNotes) {
                    out.add(Triple(clip, k, (clip.noteLengths[k] ?: 1).coerceAtLeast(1)))
                }
            }
        }
        return out
    }

    fun setSelectedNoteIds(ids: Collection<Pair<Long, Pair<Int, Int>>>) {
        selectedNotes.clear()
        selectedNotes.addAll(ids)
        invalidate()
    }

    fun clearSelectedNotes() {
        selectedNotes.clear()
        invalidate()
    }

    fun selectAllInCurrentClip() {
        val clip = track?.clips?.firstOrNull { it.id == selectedClipId } ?: return
        selectedNotes.clear()
        for (k in clip.notes) selectedNotes.add(Pair(clip.id, k))
        invalidate()
    }

    fun deleteSelectedNotes(): Boolean {
        val t = track ?: return false
        if (selectedNotes.isEmpty()) return false
        onBeforeTouchMutate?.invoke()
        for (clip in t.clips) {
            val toRemove = clip.notes.filter { Pair(clip.id, it) in selectedNotes }
            for (k in toRemove) {
                clip.notes.remove(k)
                clip.noteLengths.remove(k)
            }
        }
        selectedNotes.clear()
        onGridChanged?.invoke()
        invalidate()
        return true
    }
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
                s % gridSteps == 0 && s % 4 == 0 -> beatPaint
                s % gridSteps == 0 -> gridPaint
                else -> continue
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
                            val isSelNote = Pair(clip.id, Pair(relStep, note)) in selectedNotes
                            if (isSelNote) {
                                canvas.drawRoundRect(drawLeft, top, right, bottom, 4f, 4f, noteSelBorderPaint)
                                canvas.drawRoundRect(drawLeft + 1f, top + 4f, (drawLeft + 6f).coerceAtMost(right), bottom - 4f, 2f, 2f, resizeHandlePaint)
                                canvas.drawRoundRect((right - 6f).coerceAtLeast(drawLeft), top + 4f, right - 1f, bottom - 4f, 2f, 2f, resizeHandlePaint)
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

    private fun findNoteHitWithEdge(x: Float, y: Float): Triple<DawClip, Pair<Int, Int>, DragMode>? {
        val t = track ?: return null
        ensureScrollYInitialized()
        val cellH = rowHeightPx()
        val row = ((y + scrollY) / cellH).toInt().coerceIn(0, totalRows - 1)
        val note = maxMidi - row
        val gridLeft = keyRulerWidth
        if (x < gridLeft) return null
        val cellW = cellWidthPx()

        // First pass: exact interior hit so adjacent notes never get shadowed by overhang
        for (clip in t.clips) {
            for ((ns, nn) in clip.notes) {
                if (nn != note) continue
                val len = (clip.noteLengths[Pair(ns, nn)] ?: 1).coerceAtLeast(1)
                val left = gridLeft + (clip.startStep + ns) * cellW - scrollX
                val right = left + len * cellW
                if (x in left..right) {
                    val edgeW = minOf((right - left) * 0.25f, 12f).coerceAtLeast(4f)
                    val mode = when {
                        x <= left + edgeW -> DragMode.RESIZE_START
                        x >= right - edgeW -> DragMode.RESIZE_END
                        else -> DragMode.MOVE
                    }
                    return Triple(clip, Pair(ns, nn), mode)
                }
            }
        }
        // Second pass: small side handle overhang outside note bounds
        for (clip in t.clips) {
            for ((ns, nn) in clip.notes) {
                if (nn != note) continue
                val len = (clip.noteLengths[Pair(ns, nn)] ?: 1).coerceAtLeast(1)
                val left = gridLeft + (clip.startStep + ns) * cellW - scrollX
                val right = left + len * cellW
                if (x in (left - 16f)..left) return Triple(clip, Pair(ns, nn), DragMode.RESIZE_START)
                if (x in right..(right + 16f)) return Triple(clip, Pair(ns, nn), DragMode.RESIZE_END)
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
            previewNote(t.index, note)
            return
        }

        // Single tap on an existing note toggles its selection (selects unselected, deselects selected)
        val hit = findNoteHitWithEdge(x, y)
        if (hit != null) {
            val (clip, key, _) = hit
            val noteId = Pair(clip.id, key)
            if (noteId in selectedNotes) {
                selectedNotes.remove(noteId)
            } else {
                selectedClipId = clip.id
                selectedNotes.add(noteId)
                onClipSelectionChanged?.invoke(clip)
                previewNote(t.index, key.second)
            }
            invalidate()
            return
        }

        val cellW = cellWidthPx()
        val rawStep = (((x - gridLeft) + scrollX) / cellW).toInt().coerceAtLeast(0)
        val step = (rawStep / gridSteps) * gridSteps
        val currentSel = t.clips.firstOrNull { it.id == selectedClipId }
        val clickedClip = t.clips.firstOrNull { step >= it.startStep && step < it.startStep + it.lengthSteps }

        if (clickedClip != null && clickedClip.id != currentSel?.id) {
            selectedClipId = clickedClip.id
            selectedNotes.clear()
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
        targetClip.noteLengths[key] = gridSteps.coerceAtLeast(1)
        selectedNotes.clear()
        selectedNotes.add(Pair(targetClip.id, key))
        previewNote(t.index, note)
        onGridChanged?.invoke()
        invalidate()
    }

    private fun handleDoubleTapRemove(x: Float, y: Float) {
        val hit = findNoteHitWithEdge(x, y) ?: return
        val (clip, key, _) = hit
        onBeforeTouchMutate?.invoke()
        clip.notes.remove(key)
        clip.noteLengths.remove(key)
        selectedNotes.remove(Pair(clip.id, key))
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

        override fun onLongPress(e: MotionEvent) {
            if (automationMode || activeDragMode != DragMode.NONE) return
            val hit = findNoteHitWithEdge(e.x, e.y)
            if (hit != null) {
                val (clip, key, _) = hit
                selectedClipId = clip.id
                selectedNotes.add(Pair(clip.id, key))
                onClipSelectionChanged?.invoke(clip)
                invalidate()
            }
            val cellW = cellWidthPx()
            val tappedStep = ((((e.x - keyRulerWidth).coerceAtLeast(0f)) + scrollX) / cellW).toInt().coerceAtLeast(0)
            onLongTapMenuRequested?.invoke(e.x, e.y, (tappedStep / gridSteps) * gridSteps)
        }

        override fun onScroll(e1: MotionEvent?, e2: MotionEvent, distanceX: Float, distanceY: Float): Boolean {
            if (automationMode || activeDragMode != DragMode.NONE) return false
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
            val cellH = rowHeightPx()
            val gridLeft = keyRulerWidth
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    activeDragMode = DragMode.NONE
                    candidateDragMode = DragMode.NONE
                    candidateClip = null
                    candidateKey = null
                    val hit = findNoteHitWithEdge(event.x, event.y)
                    if (hit != null) {
                        val (clip, key, hitMode) = hit
                        candidateClip = clip
                        candidateKey = key
                        candidateDragMode = hitMode
                        dragDownX = event.x
                        dragDownY = event.y
                        dragDownStep = (((event.x - gridLeft) + scrollX) / cellW).toInt().coerceAtLeast(0)
                        dragDownNote = maxMidi - ((event.y + scrollY) / cellH).toInt().coerceIn(0, totalRows - 1)
                    }
                }
                MotionEvent.ACTION_MOVE -> {
                    val cClip = candidateClip
                    val cKey = candidateKey
                    if (cClip != null && cKey != null && candidateDragMode != DragMode.NONE) {
                        val dist = kotlin.math.hypot(event.x - dragDownX, event.y - dragDownY)
                        if (activeDragMode == DragMode.NONE && dist > 10f) {
                            activeDragMode = candidateDragMode
                            onBeforeTouchMutate?.invoke()
                            selectedClipId = cClip.id
                            val clickedId = Pair(cClip.id, cKey)
                            if (clickedId !in selectedNotes) {
                                selectedNotes.add(clickedId)
                            }
                            val items = getSelectedNoteItems()
                            dragSnapshots = items.map { DragNoteSnapshot(it.first, it.second, it.third) }
                            currentActiveKeys = items.map { it.first to it.second }.toMutableList()
                            parent?.requestDisallowInterceptTouchEvent(true)
                        }
                        if (activeDragMode == DragMode.RESIZE_END) {
                            val stepAtFinger = (((event.x - gridLeft) + scrollX) / cellW).toInt()
                            val deltaSteps = stepAtFinger - dragDownStep
                            val snappedDelta = Math.round(deltaSteps.toFloat() / gridSteps) * gridSteps
                            for (snap in dragSnapshots) {
                                val newLen = (snap.origLen + snappedDelta).coerceAtLeast(1)
                                snap.clip.noteLengths[snap.origKey] = newLen
                                val neededLen = ((snap.origKey.first + newLen + 15) / 16) * 16
                                if (neededLen > snap.clip.lengthSteps) snap.clip.lengthSteps = neededLen
                            }
                            invalidate()
                            return true
                        } else if (activeDragMode == DragMode.RESIZE_START) {
                            val stepAtFinger = (((event.x - gridLeft) + scrollX) / cellW).toInt()
                            val deltaSteps = stepAtFinger - dragDownStep
                            val snappedDelta = Math.round(deltaSteps.toFloat() / gridSteps) * gridSteps

                            for ((clip, curKey) in currentActiveKeys) {
                                clip.notes.remove(curKey)
                                clip.noteLengths.remove(curKey)
                            }
                            val nextActive = mutableListOf<Pair<DawClip, Pair<Int, Int>>>()
                            selectedNotes.clear()
                            for (snap in dragSnapshots) {
                                val origEnd = snap.origKey.first + snap.origLen
                                val newRel = (snap.origKey.first + snappedDelta).coerceIn(0, origEnd - 1)
                                val newLen = (origEnd - newRel).coerceAtLeast(1)
                                val nk = Pair(newRel, snap.origKey.second)
                                snap.clip.notes.add(nk)
                                snap.clip.noteLengths[nk] = newLen
                                nextActive.add(snap.clip to nk)
                                selectedNotes.add(Pair(snap.clip.id, nk))
                            }
                            currentActiveKeys = nextActive
                            invalidate()
                            return true
                        } else if (activeDragMode == DragMode.MOVE) {
                            val curStep = (((event.x - gridLeft) + scrollX) / cellW).toInt()
                            val curNote = maxMidi - ((event.y + scrollY) / cellH).toInt().coerceIn(0, totalRows - 1)
                            val rawDStep = curStep - dragDownStep
                            var dStep = Math.round(rawDStep.toFloat() / gridSteps) * gridSteps
                            var dPitch = curNote - dragDownNote

                            for (snap in dragSnapshots) {
                                if (snap.origKey.first + dStep < 0) dStep = -snap.origKey.first
                                val np = snap.origKey.second + dPitch
                                if (np < minMidi) dPitch += (minMidi - np)
                                if (np > maxMidi) dPitch -= (np - maxMidi)
                            }

                            for ((clip, curKey) in currentActiveKeys) {
                                clip.notes.remove(curKey)
                                clip.noteLengths.remove(curKey)
                            }
                            val nextActive = mutableListOf<Pair<DawClip, Pair<Int, Int>>>()
                            selectedNotes.clear()
                            for (snap in dragSnapshots) {
                                val newRel = (snap.origKey.first + dStep).coerceAtLeast(0)
                                val newNote = (snap.origKey.second + dPitch).coerceIn(minMidi, maxMidi)
                                val nk = Pair(newRel, newNote)
                                snap.clip.notes.add(nk)
                                snap.clip.noteLengths[nk] = snap.origLen
                                val neededLen = ((newRel + snap.origLen + 15) / 16) * 16
                                if (neededLen > snap.clip.lengthSteps) snap.clip.lengthSteps = neededLen
                                nextActive.add(snap.clip to nk)
                                selectedNotes.add(Pair(snap.clip.id, nk))
                            }
                            currentActiveKeys = nextActive
                            invalidate()
                            return true
                        }
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (activeDragMode != DragMode.NONE) {
                        activeDragMode = DragMode.NONE
                        candidateDragMode = DragMode.NONE
                        candidateClip = null
                        candidateKey = null
                        dragSnapshots = emptyList()
                        currentActiveKeys.clear()
                        parent?.requestDisallowInterceptTouchEvent(false)
                        onGridChanged?.invoke()
                        invalidate()
                        return true
                    }
                    candidateDragMode = DragMode.NONE
                    candidateClip = null
                    candidateKey = null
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
