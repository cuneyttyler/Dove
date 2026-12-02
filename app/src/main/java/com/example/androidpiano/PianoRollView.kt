package com.example.androidpiano

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.os.Handler
import android.os.Looper
import android.util.AttributeSet
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import kotlin.math.pow

class PianoRollView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    var onGridChanged: (() -> Unit)? = null
    var onBeforeTouchMutate: (() -> Unit)? = null
    var onClipSelectionChanged: ((DawClip?) -> Unit)? = null
    var onLongTapMenuRequested: ((viewX: Float, viewY: Float, tappedStep: Int) -> Unit)? = null
    var onPlayheadSeek: ((beat: Float) -> Unit)? = null
    var onRangeChanged: ((startStep: Int, endStep: Int) -> Unit)? = null

    var rangeStartStep: Int = 0
        set(v) { field = v.coerceIn(0, (rangeEndStep - 4).coerceAtLeast(0)); invalidate() }
    var rangeEndStep: Int = 64
        set(v) { field = v.coerceAtLeast(rangeStartStep + 4); invalidate() }

    var gridSteps: Int = 1 // 1=1/16, 2=1/8, 4=1/4, 8=1/2, 16=1 Bar
        set(value) {
            field = value.coerceIn(1, 16)
            invalidate()
        }
    var useSnap: Boolean = true
        set(value) {
            field = value
            invalidate()
        }
    var boxSelectMode: Boolean = false
        set(value) {
            field = value
            if (!value) {
                marqueeActive = false
                marqueeDrawing = false
            }
            invalidate()
        }

    var automationMode = false
        set(value) {
            field = value
            activeAutoEditStep = null
            autoDragNodeOrigStep = null
            autoDragMoved = false
            invalidate()
        }
    var autoDrawMode = false
        set(value) {
            field = value
            activeAutoEditStep = null
            autoDragNodeOrigStep = null
            autoDragMoved = false
            invalidate()
        }
    var playheadBeat: Float = -1f
        set(value) {
            field = value
            if (followPlayhead && value >= 0f && width > 0) {
                val gridLeft = gridLeftPx()
                val gridW = (width - gridLeft).coerceAtLeast(1f)
                val cellW = cellWidthPx()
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
    private var zoomXFactor = 1.0f
    var onZoomChanged: (() -> Unit)? = null
    private val minMidi = 24     // C1
    private val maxMidi = 108    // C8
    private val totalRows = maxMidi - minMidi + 1 // 85 keys across 7 octaves
    private val visibleRows = 13 // ~1 octave visible cleanly at a time
    private val keyRulerWidth = 74f
    private val autoRulerWidth = 96f
    private val headerH = 44f

    private fun gridLeftPx(): Float = if (automationMode) autoRulerWidth else keyRulerWidth
    private var draggingRangeMarker = 0 // 0=none, 1=start, 2=end
    private var headerTouchActive = false
    private var headerDownX = 0f
    private var didDragRangeMarker = false

    private fun rowHeightPx(): Float = ((height - headerH).coerceAtLeast(1f) / visibleRows).coerceAtLeast(32f)

    private fun ensureScrollYInitialized() {
        val rowH = rowHeightPx()
        val gridH = (height - headerH).coerceAtLeast(1f)
        val maxScrollY = (totalRows * rowH - gridH).coerceAtLeast(0f)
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

    fun getZoomXFactor(): Float = zoomXFactor

    fun setZoomXFactor(z: Float) {
        zoomXFactor = z.coerceIn(0.18f, 3.5f)
        invalidate()
    }

    fun zoomBy(factor: Float) {
        val oldCellW = cellWidthPx()
        zoomXFactor = (zoomXFactor * factor).coerceIn(0.18f, 3.5f)
        val newCellW = cellWidthPx()
        if (oldCellW > 0f) {
            scrollX = (scrollX * (newCellW / oldCellW)).coerceAtLeast(0f)
        }
        invalidate()
        onZoomChanged?.invoke()
    }

    private fun cellWidthPx(): Float {
        val gridLeft = gridLeftPx()
        val gridW = (width - gridLeft).coerceAtLeast(1f)
        return ((gridW / 64f) * zoomXFactor).coerceAtLeast(4f)
    }

    private val scaleDetector = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(detector: ScaleGestureDetector): Boolean {
            zoomBy(detector.scaleFactor)
            return true
        }
    })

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
    private val noteMutedPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#334155") }
    private val noteMutedStrikePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#94A3B8")
        strokeWidth = 2f
    }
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
        val origLen: Int,
        val origMuted: Boolean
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
    private var touchDownX = 0f
    private var touchDownY = 0f
    private var touchMovedPastSlop = false
    private var pendingScrollClipId: Long? = null
    private var isTwoFingerPanning = false
    private var prevTwoFingerX = 0f
    private var prevTwoFingerY = 0f
    private var marqueeActive = false
    private var marqueeDrawing = false
    private var autoPanPrevX = 0f
    private var autoDragNodeOrigStep: Int? = null
    private var activeAutoEditStep: Int? = null
    private var autoDragStartX = 0f
    private var autoDragStartY = 0f
    private var autoDragMoved = false
    private var autoDragUndoPushed = false
    private val autoCurvePath = Path()
    private val autoFillPath = Path()
    private val autoFillPaint = Paint().apply {
        color = Color.argb(46, 245, 158, 11)
        style = Paint.Style.FILL
    }
    private val autoCurvePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#F59E0B")
        style = Paint.Style.STROKE
        strokeWidth = 4.5f
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val autoTailPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(120, 245, 158, 11)
        style = Paint.Style.STROKE
        strokeWidth = 3f
    }
    private val autoNodeBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.STROKE
        strokeWidth = 3f
    }
    private val autoAxisTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#94A3B8")
        textSize = 18f
        textAlign = Paint.Align.RIGHT
    }
    private val autoTooltipBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#0F172A")
    }
    private val autoTooltipTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#FDE68A")
        textSize = 20f
        textAlign = Paint.Align.CENTER
    }
    private var marqueeStartX = 0f
    private var marqueeStartY = 0f
    private var marqueeCurX = 0f
    private var marqueeCurY = 0f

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
                clip.mutedNotes.remove(k)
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
    private val headerPaint = Paint().apply { color = Color.parseColor("#131822") }
    private val headerBorderPaint = Paint().apply { color = Color.parseColor("#334155"); strokeWidth = 2f }
    private val headerTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#94A3B8"); textSize = 20f }
    private val rangeSpanPaint = Paint().apply { color = Color.argb(55, 56, 189, 248) }
    private val startMarkerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#38BDF8"); strokeWidth = 3f }
    private val endMarkerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#F59E0B"); strokeWidth = 3f }
    private val markerTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#0B0E14")
        textSize = 18f
        isFakeBoldText = true
    }
    private val marqueeFillPaint = Paint().apply { color = Color.argb(48, 56, 189, 248) }
    private val marqueeBorderPaint = Paint().apply {
        color = Color.parseColor("#38BDF8")
        style = Paint.Style.STROKE
        strokeWidth = 3f
    }

    private fun applyScrollToClip(clip: DawClip) {
        val cellW = cellWidthPx()
        scrollX = (clip.startStep * cellW).coerceAtLeast(0f)
        if (clip.notes.isNotEmpty() && height > headerH) {
            val avgNote = clip.notes.map { it.second }.average().toInt().coerceIn(minMidi, maxMidi)
            val rowH = rowHeightPx()
            val gridH = (height - headerH).coerceAtLeast(1f)
            val maxSY = (totalRows * rowH - gridH).coerceAtLeast(0f)
            scrollY = ((maxMidi - (avgNote + 5)).coerceAtLeast(0) * rowH).coerceIn(0f, maxSY)
        }
    }

    fun scrollToSelectedClip() {
        val t = track ?: return
        val targetId = selectedClipId ?: t.clips.firstOrNull()?.id ?: return
        val sel = t.clips.firstOrNull { it.id == targetId } ?: return
        if (visibility == View.VISIBLE && width > 0 && height > headerH) {
            applyScrollToClip(sel)
            pendingScrollClipId = null
            invalidate()
        } else {
            pendingScrollClipId = targetId
        }
    }

    fun bindTrack(t: DawTrackState, clipId: Long? = null, preserveViewport: Boolean = false) {
        track = t
        val targetId = clipId ?: t.clips.firstOrNull()?.id
        selectedClipId = targetId
        if (!preserveViewport) {
            pendingScrollClipId = targetId
            val sel = t.clips.firstOrNull { it.id == targetId }
            if (sel != null && visibility == View.VISIBLE && width > 0 && height > headerH) {
                applyScrollToClip(sel)
                pendingScrollClipId = null
            }
        } else {
            pendingScrollClipId = null
        }
        invalidate()
    }

    private fun autoUnitTag(paramId: Int): String = when (paramId) {
        0 -> "dB"
        1 -> "PAN"
        2, 8 -> "Hz"
        else -> "%"
    }

    private fun formatAutoValue(paramId: Int, norm: Float): String {
        val v = norm.coerceIn(0f, 1f)
        return when (paramId) {
            0 -> {
                val gain = v * 3.0f
                if (gain <= 0.001f) "-∞ dB"
                else {
                    val db = 20f * kotlin.math.log10(gain)
                    when {
                        kotlin.math.abs(db) < 0.08f -> "0.0 dB"
                        db > 0f -> String.format(java.util.Locale.US, "+%.1fdB", db)
                        else -> String.format(java.util.Locale.US, "%.1fdB", db)
                    }
                }
            }
            1 -> {
                val pct = kotlin.math.round((v * 2f - 1f) * 100f).toInt().coerceIn(-100, 100)
                when {
                    pct == 0 -> "C"
                    pct < 0 -> "L${-pct}"
                    else -> "R$pct"
                }
            }
            2 -> {
                val fc = 60f + v.toDouble().pow(2.6).toFloat() * 16500f
                if (fc >= 1000f) String.format(java.util.Locale.US, "%.1fk", fc / 1000f)
                else "${fc.toInt()}Hz"
            }
            8 -> {
                val hz = 0.1f + v * 18.0f
                String.format(java.util.Locale.US, "%.1fHz", hz)
            }
            else -> "${(v * 100f).toInt()}%"
        }
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        canvas.drawRect(0f, 0f, w, h, bgPaint)

        val gridLeft = gridLeftPx()
        val cellW = cellWidthPx()
        ensureScrollYInitialized()
        val cellH = rowHeightPx()
        val gridH = (h - headerH).coerceAtLeast(1f)

        val t = track
        pendingScrollClipId?.let { pid ->
            if (w > 0f && h > headerH) {
                t?.clips?.firstOrNull { it.id == pid }?.let { applyScrollToClip(it) }
                pendingScrollClipId = null
            }
        }

        canvas.save()
        canvas.clipRect(gridLeft, headerH, w, h)

        val selClip = t?.clips?.firstOrNull { it.id == selectedClipId }
        if (selClip != null) {
            val sx = (gridLeft + selClip.startStep * cellW - scrollX).coerceAtLeast(gridLeft)
            val ex = (gridLeft + (selClip.startStep + selClip.lengthSteps) * cellW - scrollX).coerceAtMost(w)
            if (ex > sx) canvas.drawRect(sx, headerH, ex, h, selRegionPaint)
        }

        val firstVisRow = ((scrollY / cellH).toInt() - 1).coerceIn(0, totalRows - 1)
        val lastVisRow = (((scrollY + gridH) / cellH).toInt() + 1).coerceIn(0, totalRows - 1)

        if (!automationMode) {
            for (r in firstVisRow..lastVisRow) {
                val note = maxMidi - r
                val top = headerH + r * cellH - scrollY
                val isBlack = isBlackKey(note)
                if (isBlack) {
                    canvas.drawRect(gridLeft, top, w, top + cellH, rowDarkPaint)
                }
                canvas.drawLine(gridLeft, top + cellH, w, top + cellH, if (note % 12 == 0) beatPaint else gridPaint)
            }
        } else {
            val pid = t?.activeAutoParam ?: 0
            val guideMarks = if (pid == 0) listOf(1.0f, 0.75f, 0.5f, 1f / 3f, 0.16f, 0.0f) else listOf(1.0f, 0.75f, 0.5f, 0.25f, 0.0f)
            for (gm in guideMarks) {
                val gy = headerH + (1f - gm) * gridH
                val isRef = (pid == 0 && kotlin.math.abs(gm - 1f / 3f) < 0.02f) || (pid == 1 && gm == 0.5f)
                canvas.drawLine(gridLeft, gy, w, gy, if (isRef) endMarkerPaint.apply { alpha = 100 } else gridPaint)
                if (isRef) endMarkerPaint.alpha = 255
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
            canvas.drawLine(x, headerH, x, h, p)
        }

        if (t != null) {
            if (!automationMode) {
                // Draw all clips in the whole track: selected clip bright, other clips dimmed
                for (clip in t.clips) {
                    val isSel = clip.id == selectedClipId
                    for ((relStep, note) in clip.notes) {
                        val globalStep = clip.startStep + relStep
                        val key = Pair(relStep, note)
                        val isMutedNote = clip.muted || key in clip.mutedNotes
                        val paint = when {
                            isMutedNote -> noteMutedPaint
                            isSel -> noteActivePaint
                            else -> noteDimPaint
                        }
                        val lenSteps = (clip.noteLengths[key] ?: 1).coerceAtLeast(1)
                        val r = maxMidi - note
                        if (r in 0 until totalRows) {
                            val left = gridLeft + globalStep * cellW - scrollX + 1.5f
                            val noteW = (lenSteps * cellW - 3f).coerceAtLeast(cellW - 3f)
                            val right = left + noteW
                            val top = headerH + r * cellH - scrollY + 2.5f
                            val bottom = top + cellH - 5f
                            if (right < gridLeft || left > w || bottom < headerH || top > h) continue
                            val drawLeft = left.coerceAtLeast(gridLeft)
                            canvas.drawRoundRect(drawLeft, top, right, bottom, 4f, 4f, paint)
                            if (isMutedNote) {
                                val midY = (top + bottom) * 0.5f
                                canvas.drawLine(drawLeft + 3f, midY, (right - 3f).coerceAtLeast(drawLeft + 3f), midY, noteMutedStrikePaint)
                            }
                            val isSelNote = Pair(clip.id, key) in selectedNotes
                            if (isSelNote) {
                                canvas.drawRoundRect(drawLeft, top, right, bottom, 4f, 4f, noteSelBorderPaint)
                                canvas.drawRoundRect(drawLeft + 1f, top + 4f, (drawLeft + 6f).coerceAtMost(right), bottom - 4f, 2f, 2f, resizeHandlePaint)
                                canvas.drawRoundRect((right - 6f).coerceAtLeast(drawLeft), top + 4f, right - 1f, bottom - 4f, 2f, 2f, resizeHandlePaint)
                            }
                            if (isSel && cellW >= 18f && drawLeft + 24f <= right) {
                                noteTextPaint.color = if (isMutedNote) Color.parseColor("#CBD5E1") else Color.parseColor("#0B0E14")
                                canvas.drawText(noteName(note), (drawLeft + right) / 2f, top + cellH * 0.62f, noteTextPaint)
                            }
                        }
                    }
                }
            } else {
                val lane = t.automationLanes[t.activeAutoParam] ?: emptyMap()
                val pName = AutomationParams.names.getOrElse(t.activeAutoParam) { "Volume" }
                val modeHint = if (autoDrawMode) "Draw ON: Tap/drag to draw • Tap node to remove" else "Pan mode: Drag to scroll • Tap Pencil icon to draw"
                val labelP = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.parseColor("#F59E0B")
                    textSize = 22f
                }
                canvas.drawText("Automation: $pName • $modeHint", gridLeft + 14f, headerH + 28f, labelP)

                val sorted = lane.entries.sortedBy { it.key }
                if (sorted.isNotEmpty()) {
                    val firstPt = sorted.first()
                    val firstX = gridLeft + (firstPt.key + 0.5f) * cellW - scrollX
                    val firstY = headerH + (1f - firstPt.value) * gridH
                    if (firstX > gridLeft) {
                        canvas.drawLine(gridLeft, firstY, firstX, firstY, autoTailPaint)
                    }

                    autoCurvePath.reset()
                    autoFillPath.reset()
                    autoCurvePath.moveTo(firstX, firstY)
                    autoFillPath.moveTo(firstX, h)
                    autoFillPath.lineTo(firstX, firstY)

                    for (i in 0 until sorted.size - 1) {
                        val (s0, v0) = sorted[i]
                        val (s1, v1) = sorted[i + 1]
                        val x0 = gridLeft + (s0 + 0.5f) * cellW - scrollX
                        val x1 = gridLeft + (s1 + 0.5f) * cellW - scrollX
                        val segs = 16
                        for (k in 1..segs) {
                            val u = k / segs.toFloat()
                            val smoothT = 0.5f - 0.5f * kotlin.math.cos(u * kotlin.math.PI).toFloat()
                            val sx = x0 + u * (x1 - x0)
                            val sv = v0 + smoothT * (v1 - v0)
                            val sy = headerH + (1f - sv) * gridH
                            autoCurvePath.lineTo(sx, sy)
                            autoFillPath.lineTo(sx, sy)
                        }
                    }

                    val lastPt = sorted.last()
                    val lastX = gridLeft + (lastPt.key + 0.5f) * cellW - scrollX
                    val lastY = headerH + (1f - lastPt.value) * gridH
                    autoFillPath.lineTo(lastX, h)
                    autoFillPath.close()

                    canvas.drawPath(autoFillPath, autoFillPaint)
                    canvas.drawPath(autoCurvePath, autoCurvePaint)
                    if (lastX < w) {
                        canvas.drawLine(lastX, lastY, w, lastY, autoTailPaint)
                    }

                    for ((s, v) in sorted) {
                        val x = gridLeft + (s + 0.5f) * cellW - scrollX
                        val y = headerH + (1f - v) * gridH
                        if (x < gridLeft - 24f || x > w + 24f) continue
                        val isActive = s == activeAutoEditStep
                        canvas.drawCircle(x, y, if (isActive) 15f else 11f, autoPaint)
                        canvas.drawCircle(x, y, if (isActive) 15f else 11f, autoNodeBorderPaint)
                        if (isActive) {
                            val tip = formatAutoValue(t.activeAutoParam, v)
                            val ty = if (y > headerH + 46f) y - 24f else y + 38f
                            canvas.drawRoundRect(x - 48f, ty - 22f, x + 48f, ty + 8f, 8f, 8f, autoTooltipBgPaint)
                            canvas.drawText(tip, x, ty - 1f, autoTooltipTextPaint)
                        }
                    }
                }
            }
        }
        canvas.restore()

        // Draw fixed left ruler (Piano Keys OR Automation Unit Axis)
        canvas.save()
        canvas.clipRect(0f, headerH, gridLeft, h)
        if (!automationMode) {
            for (r in firstVisRow..lastVisRow) {
                val note = maxMidi - r
                val top = headerH + r * cellH - scrollY
                val isBlack = isBlackKey(note)
                canvas.drawRect(0f, top, keyRulerWidth - 2f, top + cellH - 1f, if (isBlack) blackKeyPaint else whiteKeyPaint)
                keyLabelPaint.color = when {
                    note % 12 == 0 -> Color.parseColor("#1D4ED8")
                    isBlack -> Color.WHITE
                    else -> Color.BLACK
                }
                canvas.drawText(noteName(note), 8f, top + cellH * 0.68f, keyLabelPaint)
            }
        } else {
            canvas.drawRect(0f, headerH, gridLeft - 2f, h, rowDarkPaint)
            canvas.drawLine(gridLeft - 2f, headerH, gridLeft - 2f, h, headerBorderPaint)
            val pid = t?.activeAutoParam ?: 0
            val marks = if (pid == 0) listOf(1.0f, 0.75f, 0.5f, 1f / 3f, 0.16f, 0.0f) else listOf(1.0f, 0.75f, 0.5f, 0.25f, 0.0f)
            for (m in marks) {
                val rawY = headerH + (1f - m) * gridH
                val labelY = rawY.coerceIn(headerH + 22f, h - 8f)
                val isRef = (pid == 0 && kotlin.math.abs(m - 1f / 3f) < 0.02f) || (pid == 1 && m == 0.5f)
                autoAxisTextPaint.color = if (isRef) Color.parseColor("#F59E0B") else Color.parseColor("#94A3B8")
                canvas.drawText(formatAutoValue(pid, m), gridLeft - 10f, labelY + 6f, autoAxisTextPaint)
            }
        }
        canvas.restore()

        // Top Timer Ruler
        canvas.drawRect(0f, 0f, w, headerH, headerPaint)
        canvas.drawRect(0f, 0f, gridLeft - 2f, headerH, rowDarkPaint)
        canvas.drawText(if (automationMode) autoUnitTag(t?.activeAutoParam ?: 0) else "TIME", 10f, 29f, headerTextPaint)
        canvas.save()
        canvas.clipRect(gridLeft, 0f, w, headerH)
        val rStartX = gridLeft + rangeStartStep * cellW - scrollX
        val rEndX = gridLeft + rangeEndStep * cellW - scrollX
        canvas.drawRect(rStartX.coerceIn(gridLeft, w), 0f, rEndX.coerceIn(gridLeft, w), 12f, rangeSpanPaint)

        val barW = cellW * 16f
        val barLabelStep = when {
            barW < 36f -> 4
            barW < 64f -> 2
            else -> 1
        }
        for (s in firstVisStep..lastVisStep) {
            val x = gridLeft + s * cellW - scrollX
            if (x < gridLeft - 60f || x > w + 20f) continue
            if (s % 16 == 0) {
                canvas.drawLine(x, 0f, x, headerH, barPaint)
                if ((s / 16) % barLabelStep == 0) {
                    canvas.drawText("${(s / 16) + 1}", x + 6f, 30f, headerTextPaint)
                }
            } else if (s % 4 == 0 && barW >= 40f) {
                canvas.drawLine(x, headerH * 0.55f, x, headerH, beatPaint)
            }
        }
        if (rStartX in (gridLeft - 30f)..(w + 30f)) {
            canvas.drawLine(rStartX, 0f, rStartX, headerH, startMarkerPaint)
            canvas.drawRoundRect(rStartX, 2f, rStartX + 26f, 24f, 4f, 4f, startMarkerPaint)
            canvas.drawText("S", rStartX + 7f, 19f, markerTextPaint)
        }
        if (rEndX in (gridLeft - 30f)..(w + 30f)) {
            canvas.drawLine(rEndX, 0f, rEndX, headerH, endMarkerPaint)
            canvas.drawRoundRect(rEndX - 26f, 2f, rEndX, 24f, 4f, 4f, endMarkerPaint)
            canvas.drawText("E", rEndX - 19f, 19f, markerTextPaint)
        }
        canvas.restore()
        canvas.drawLine(0f, headerH, w, headerH, headerBorderPaint)

        // Start / End lines across body + Playhead
        if (rStartX in gridLeft..w) canvas.drawLine(rStartX, headerH, rStartX, h, startMarkerPaint)
        if (rEndX in gridLeft..w) canvas.drawLine(rEndX, headerH, rEndX, h, endMarkerPaint)
        if (playheadBeat >= 0f) {
            val px = gridLeft + (playheadBeat / 0.25f) * cellW - scrollX
            if (px in gridLeft..w) {
                canvas.drawLine(px, 0f, px, h, playheadPaint)
                canvas.drawRect(px - 6f, 0f, px + 6f, 10f, playheadPaint)
            }
        }
        if (marqueeDrawing) {
            val ml = maxOf(gridLeft, minOf(marqueeStartX, marqueeCurX))
            val mt = maxOf(headerH, minOf(marqueeStartY, marqueeCurY))
            val mr = maxOf(gridLeft, maxOf(marqueeStartX, marqueeCurX))
            val mb = maxOf(headerH, maxOf(marqueeStartY, marqueeCurY))
            canvas.drawRect(ml, mt, mr, mb, marqueeFillPaint)
            canvas.drawRect(ml, mt, mr, mb, marqueeBorderPaint)
        }
    }

    private fun findNoteHitWithEdge(x: Float, y: Float): Triple<DawClip, Pair<Int, Int>, DragMode>? {
        if (y < headerH) return null
        val t = track ?: return null
        ensureScrollYInitialized()
        val cellH = rowHeightPx()
        val row = ((y - headerH + scrollY) / cellH).toInt().coerceIn(0, totalRows - 1)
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

    private val multiTapDetector = MultiTapDetector(
        onSingleTap = { x, y -> if (!automationMode) handleSingleTapNote(x, y) },
        onDoubleTap = { x, y -> if (!automationMode) handleDoubleTapNote(x, y) },
        onTripleTap = null
    )

    override fun onDetachedFromWindow() {
        multiTapDetector.cancel()
        super.onDetachedFromWindow()
    }

    private fun handleSingleTapNote(x: Float, y: Float) {
        if (y < headerH) return
        val t = track ?: return
        ensureScrollYInitialized()
        val cellH = rowHeightPx()
        val row = ((y - headerH + scrollY) / cellH).toInt().coerceIn(0, totalRows - 1)
        val note = maxMidi - row

        val gridLeft = keyRulerWidth
        if (x < gridLeft) {
            previewNote(t.index, note)
            return
        }

        // Single tap on an existing note replaces previous selection (or deselects if it was the only selected note)
        val hit = findNoteHitWithEdge(x, y)
        if (hit != null) {
            val (clip, key, _) = hit
            val noteId = Pair(clip.id, key)
            if (selectedNotes.size == 1 && noteId in selectedNotes) {
                selectedNotes.remove(noteId)
            } else {
                selectedNotes.clear()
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
        val step = if (useSnap) (rawStep / gridSteps) * gridSteps else rawStep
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
        targetClip.noteLengths[key] = if (useSnap) gridSteps.coerceAtLeast(1) else 1
        selectedNotes.clear()
        selectedNotes.add(Pair(targetClip.id, key))
        previewNote(t.index, note)
        onGridChanged?.invoke()
        invalidate()
    }

    private fun handleDoubleTapNote(x: Float, y: Float) {
        if (y < headerH || x < keyRulerWidth) return
        val t = track ?: return
        val hit = findNoteHitWithEdge(x, y)
        if (hit == null) {
            selectedNotes.clear()
            invalidate()
            return
        }
        val (clip, key, _) = hit
        val noteId = Pair(clip.id, key)
        if (noteId in selectedNotes) {
            onBeforeTouchMutate?.invoke()
            clip.notes.remove(key)
            clip.noteLengths.remove(key)
            clip.mutedNotes.remove(key)
            selectedNotes.remove(noteId)
            onGridChanged?.invoke()
        } else {
            selectedClipId = clip.id
            selectedNotes.add(noteId)
            onClipSelectionChanged?.invoke(clip)
            previewNote(t.index, key.second)
        }
        invalidate()
    }

    private val noteGestureDetector = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent): Boolean = true

        override fun onLongPress(e: MotionEvent) {
            if (automationMode || activeDragMode != DragMode.NONE || headerTouchActive || touchMovedPastSlop || e.y < headerH) return
            openNotesContextMenuAt(e.x, e.y)
        }

        override fun onScroll(e1: MotionEvent?, e2: MotionEvent, distanceX: Float, distanceY: Float): Boolean {
            if (automationMode || isTwoFingerPanning || marqueeActive || marqueeDrawing || activeDragMode != DragMode.NONE || headerTouchActive) return false
            ensureScrollYInitialized()
            val maxSY = (totalRows * rowHeightPx() - (height - headerH).coerceAtLeast(1f)).coerceAtLeast(0f)
            if ((e1?.x ?: 0f) >= keyRulerWidth) {
                scrollX = (scrollX + distanceX).coerceAtLeast(0f)
            }
            scrollY = (scrollY + distanceY).coerceIn(0f, maxSY)
            invalidate()
            return true
        }
    })

    private fun openNotesContextMenuAt(x: Float, y: Float) {
        if (automationMode || y < headerH) return
        multiTapDetector.cancel()
        val hit = findNoteHitWithEdge(x, y)
        if (hit != null) {
            val (clip, key, _) = hit
            selectedClipId = clip.id
            selectedNotes.add(Pair(clip.id, key))
            onClipSelectionChanged?.invoke(clip)
            invalidate()
        }
        val cellW = cellWidthPx()
        val tappedStep = ((((x - keyRulerWidth).coerceAtLeast(0f)) + scrollX) / cellW).toInt().coerceAtLeast(0)
        onLongTapMenuRequested?.invoke(x, y, if (useSnap) (tappedStep / gridSteps) * gridSteps else tappedStep)
    }

    private fun handleTimerTouchEvent(event: MotionEvent, gridLeft: Float, cellW: Float): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (event.y <= headerH + 14f && event.x >= gridLeft - 12f) {
                    val sX = gridLeft + rangeStartStep * cellW - scrollX
                    val eX = gridLeft + rangeEndStep * cellW - scrollX
                    val hitStart = event.x in (sX - 18f)..(sX + 36f)
                    val hitEnd = event.x in (eX - 36f)..(eX + 18f)
                    draggingRangeMarker = when {
                        hitStart && hitEnd -> if (kotlin.math.abs(event.x - sX) <= kotlin.math.abs(event.x - eX)) 1 else 2
                        hitStart -> 1
                        hitEnd -> 2
                        else -> 0
                    }
                    headerTouchActive = true
                    headerDownX = event.x
                    didDragRangeMarker = false
                    parent?.requestDisallowInterceptTouchEvent(true)
                    return true
                }
            }
            MotionEvent.ACTION_MOVE -> {
                if (headerTouchActive) {
                    if (draggingRangeMarker != 0) {
                        if (!didDragRangeMarker && kotlin.math.abs(event.x - headerDownX) > 8f) {
                            didDragRangeMarker = true
                            onBeforeTouchMutate?.invoke()
                        }
                        if (didDragRangeMarker) {
                            val rawStep = ((event.x - gridLeft + scrollX) / cellW)
                            val step = if (useSnap) (kotlin.math.round(rawStep / 4f) * 4).toInt().coerceAtLeast(0) else kotlin.math.round(rawStep).toInt().coerceAtLeast(0)
                            if (draggingRangeMarker == 1) {
                                rangeStartStep = step.coerceIn(0, rangeEndStep - 4)
                            } else {
                                rangeEndStep = step.coerceAtLeast(rangeStartStep + 4)
                            }
                            invalidate()
                        }
                    }
                    return true
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (headerTouchActive) {
                    val wasDrag = didDragRangeMarker
                    val wasMarker = draggingRangeMarker
                    headerTouchActive = false
                    draggingRangeMarker = 0
                    didDragRangeMarker = false
                    parent?.requestDisallowInterceptTouchEvent(false)
                    if (wasDrag && wasMarker != 0) {
                        onRangeChanged?.invoke(rangeStartStep, rangeEndStep)
                    } else if (event.actionMasked == MotionEvent.ACTION_UP) {
                        val clickedStep = kotlin.math.round(((event.x - gridLeft).coerceAtLeast(0f) + scrollX) / cellW).toInt().coerceAtLeast(0)
                        val clickedBeat = clickedStep * 0.25f
                        playheadBeat = clickedBeat
                        onPlayheadSeek?.invoke(clickedBeat)
                    }
                    invalidate()
                    return true
                }
            }
        }
        return false
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        scaleDetector.onTouchEvent(event)
        if (event.pointerCount >= 2) {
            multiTapDetector.cancel()
            activeDragMode = DragMode.NONE
            candidateDragMode = DragMode.NONE
            candidateClip = null
            candidateKey = null
            headerTouchActive = false
            draggingRangeMarker = 0
            marqueeActive = false
            marqueeDrawing = false
            val midX = (event.getX(0) + event.getX(1)) * 0.5f
            val midY = (event.getY(0) + event.getY(1)) * 0.5f
            if (!isTwoFingerPanning) {
                isTwoFingerPanning = true
                prevTwoFingerX = midX
                prevTwoFingerY = midY
            } else if (event.actionMasked == MotionEvent.ACTION_MOVE) {
                ensureScrollYInitialized()
                val maxSY = (totalRows * rowHeightPx() - (height - headerH).coerceAtLeast(1f)).coerceAtLeast(0f)
                scrollX = (scrollX - (midX - prevTwoFingerX)).coerceAtLeast(0f)
                scrollY = (scrollY - (midY - prevTwoFingerY)).coerceIn(0f, maxSY)
                prevTwoFingerX = midX
                prevTwoFingerY = midY
                invalidate()
            }
            return true
        }
        val t = track ?: return false
        val gridLeft = gridLeftPx()
        val cellW = cellWidthPx()
        if (handleTimerTouchEvent(event, gridLeft, cellW)) {
            multiTapDetector.cancel()
            return true
        }
        if (!automationMode) {
            val cellH = rowHeightPx()
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    if ((event.buttonState and MotionEvent.BUTTON_SECONDARY) != 0) {
                        openNotesContextMenuAt(event.x, event.y)
                        return true
                    }
                    isTwoFingerPanning = false
                    activeDragMode = DragMode.NONE
                    candidateDragMode = DragMode.NONE
                    candidateClip = null
                    candidateKey = null
                    marqueeActive = false
                    marqueeDrawing = false
                    touchDownX = event.x
                    touchDownY = event.y
                    touchMovedPastSlop = false
                    noteGestureDetector.setIsLongpressEnabled(true)
                    multiTapDetector.onDown(event.x, event.y)
                    val hit = findNoteHitWithEdge(event.x, event.y)
                    if (hit != null) {
                        val (clip, key, hitMode) = hit
                        candidateClip = clip
                        candidateKey = key
                        candidateDragMode = hitMode
                        dragDownX = event.x
                        dragDownY = event.y
                        dragDownStep = (((event.x - gridLeft) + scrollX) / cellW).toInt().coerceAtLeast(0)
                        dragDownNote = maxMidi - ((event.y - headerH + scrollY) / cellH).toInt().coerceIn(0, totalRows - 1)
                    } else if (boxSelectMode && multiTapDetector.currentTapCount() <= 1 && event.x >= gridLeft && event.y > headerH) {
                        marqueeActive = true
                        marqueeStartX = event.x
                        marqueeStartY = event.y
                        marqueeCurX = event.x
                        marqueeCurY = event.y
                    }
                }
                MotionEvent.ACTION_MOVE -> {
                    if (kotlin.math.hypot(event.x - touchDownX, event.y - touchDownY) > 8f) {
                        touchMovedPastSlop = true
                        noteGestureDetector.setIsLongpressEnabled(false)
                        multiTapDetector.onMovePastSlop()
                    }
                    if (marqueeActive) {
                        val dist = kotlin.math.hypot(event.x - marqueeStartX, event.y - marqueeStartY)
                        if (!marqueeDrawing && dist > 10f) {
                            marqueeDrawing = true
                            parent?.requestDisallowInterceptTouchEvent(true)
                        }
                        if (marqueeDrawing) {
                            marqueeCurX = event.x
                            marqueeCurY = event.y
                            val ml = maxOf(gridLeft, minOf(marqueeStartX, marqueeCurX))
                            val mr = maxOf(gridLeft, maxOf(marqueeStartX, marqueeCurX))
                            val mt = maxOf(headerH, minOf(marqueeStartY, marqueeCurY))
                            val mb = maxOf(headerH, maxOf(marqueeStartY, marqueeCurY))
                            selectedNotes.clear()
                            var lastClip: DawClip? = null
                            for (clip in t.clips) {
                                for ((relStep, note) in clip.notes) {
                                    val lenSteps = (clip.noteLengths[Pair(relStep, note)] ?: 1).coerceAtLeast(1)
                                    val r = maxMidi - note
                                    if (r !in 0 until totalRows) continue
                                    val nLeft = gridLeft + (clip.startStep + relStep) * cellW - scrollX + 1.5f
                                    val nRight = nLeft + (lenSteps * cellW - 3f).coerceAtLeast(cellW - 3f)
                                    val nTop = headerH + r * cellH - scrollY + 2.5f
                                    val nBot = nTop + cellH - 5f
                                    if (nRight >= ml && nLeft <= mr && nBot >= mt && nTop <= mb) {
                                        selectedNotes.add(Pair(clip.id, Pair(relStep, note)))
                                        lastClip = clip
                                    }
                                }
                            }
                            if (lastClip != null) selectedClipId = lastClip.id
                            invalidate()
                            return true
                        }
                    }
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
                            dragSnapshots = items.map { DragNoteSnapshot(it.first, it.second, it.third, it.second in it.first.mutedNotes) }
                            currentActiveKeys = items.map { it.first to it.second }.toMutableList()
                            parent?.requestDisallowInterceptTouchEvent(true)
                        }
                        if (activeDragMode == DragMode.RESIZE_END) {
                            val stepAtFinger = (((event.x - gridLeft) + scrollX) / cellW).toInt()
                            val deltaSteps = stepAtFinger - dragDownStep
                            val snapUnit = if (useSnap) gridSteps else 1
                            val snappedDelta = Math.round(deltaSteps.toFloat() / snapUnit) * snapUnit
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
                            val snapUnit = if (useSnap) gridSteps else 1
                            val snappedDelta = Math.round(deltaSteps.toFloat() / snapUnit) * snapUnit

                            for ((clip, curKey) in currentActiveKeys) {
                                clip.notes.remove(curKey)
                                clip.noteLengths.remove(curKey)
                                clip.mutedNotes.remove(curKey)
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
                                if (snap.origMuted) snap.clip.mutedNotes.add(nk)
                                nextActive.add(snap.clip to nk)
                                selectedNotes.add(Pair(snap.clip.id, nk))
                            }
                            currentActiveKeys = nextActive
                            invalidate()
                            return true
                        } else if (activeDragMode == DragMode.MOVE) {
                            val curStep = (((event.x - gridLeft) + scrollX) / cellW).toInt()
                            val curNote = maxMidi - ((event.y - headerH + scrollY) / cellH).toInt().coerceIn(0, totalRows - 1)
                            val rawDStep = curStep - dragDownStep
                            val snapUnit = if (useSnap) gridSteps else 1
                            var dStep = Math.round(rawDStep.toFloat() / snapUnit) * snapUnit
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
                                clip.mutedNotes.remove(curKey)
                            }
                            val nextActive = mutableListOf<Pair<DawClip, Pair<Int, Int>>>()
                            selectedNotes.clear()
                            for (snap in dragSnapshots) {
                                val newRel = (snap.origKey.first + dStep).coerceAtLeast(0)
                                val newNote = (snap.origKey.second + dPitch).coerceIn(minMidi, maxMidi)
                                val nk = Pair(newRel, newNote)
                                snap.clip.notes.add(nk)
                                snap.clip.noteLengths[nk] = snap.origLen
                                if (snap.origMuted) snap.clip.mutedNotes.add(nk)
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
                    isTwoFingerPanning = false
                    if (marqueeDrawing) {
                        multiTapDetector.cancel()
                        marqueeActive = false
                        marqueeDrawing = false
                        parent?.requestDisallowInterceptTouchEvent(false)
                        val selClip = t.clips.firstOrNull { it.id == selectedClipId }
                        onClipSelectionChanged?.invoke(selClip)
                        invalidate()
                        return true
                    }
                    marqueeActive = false
                    if (activeDragMode != DragMode.NONE) {
                        multiTapDetector.cancel()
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
                    if (event.actionMasked == MotionEvent.ACTION_UP) {
                        multiTapDetector.onUp(event.x, event.y)
                    } else {
                        multiTapDetector.cancel()
                    }
                }
            }
            return noteGestureDetector.onTouchEvent(event)
        }

        // Automation mode touch handling: Navigate when Draw OFF, Draw/Edit/Click-to-remove when Draw ON
        val gridH = (height - headerH).coerceAtLeast(1f)
        val lane = t.automationLanes.getOrPut(t.activeAutoParam) { mutableMapOf() }
        if (!autoDrawMode) {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    autoPanPrevX = event.x
                    parent?.requestDisallowInterceptTouchEvent(true)
                    return true
                }
                MotionEvent.ACTION_MOVE -> {
                    scrollX = (scrollX - (event.x - autoPanPrevX)).coerceAtLeast(0f)
                    autoPanPrevX = event.x
                    invalidate()
                    return true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    parent?.requestDisallowInterceptTouchEvent(false)
                    return true
                }
            }
            return super.onTouchEvent(event)
        }

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (event.x < gridLeft || event.y <= headerH) return false
                parent?.requestDisallowInterceptTouchEvent(true)
                val hitEntry = lane.entries.minByOrNull { (s, v) ->
                    val nx = gridLeft + (s + 0.5f) * cellW - scrollX
                    val ny = headerH + (1f - v) * gridH
                    kotlin.math.hypot(nx - event.x, ny - event.y)
                }?.takeIf { (s, v) ->
                    val nx = gridLeft + (s + 0.5f) * cellW - scrollX
                    val ny = headerH + (1f - v) * gridH
                    kotlin.math.hypot(nx - event.x, ny - event.y) <= 32f
                }

                if (hitEntry != null) {
                    autoDragNodeOrigStep = hitEntry.key
                    activeAutoEditStep = hitEntry.key
                    autoDragStartX = event.x
                    autoDragStartY = event.y
                    autoDragMoved = false
                    autoDragUndoPushed = false
                    invalidate()
                } else {
                    autoDragNodeOrigStep = null
                    autoDragUndoPushed = true
                    onBeforeTouchMutate?.invoke()
                    val step = (((event.x - gridLeft) + scrollX) / cellW).toInt().coerceAtLeast(0)
                    val valNorm = (1f - ((event.y - headerH) / gridH)).coerceIn(0f, 1f)
                    lane[step] = valNorm
                    activeAutoEditStep = step
                    autoDragMoved = true
                    onGridChanged?.invoke()
                    invalidate()
                }
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                val valNorm = (1f - ((event.y - headerH) / gridH)).coerceIn(0f, 1f)
                val curStep = (((event.x - gridLeft).coerceAtLeast(0f) + scrollX) / cellW).toInt().coerceAtLeast(0)
                if (autoDragNodeOrigStep != null) {
                    if (!autoDragMoved && kotlin.math.hypot(event.x - autoDragStartX, event.y - autoDragStartY) > 10f) {
                        autoDragMoved = true
                        if (!autoDragUndoPushed) {
                            autoDragUndoPushed = true
                            onBeforeTouchMutate?.invoke()
                        }
                    }
                    if (autoDragMoved) {
                        activeAutoEditStep?.let { oldStep ->
                            if (oldStep != curStep) lane.remove(oldStep)
                        }
                        lane[curStep] = valNorm
                        activeAutoEditStep = curStep
                        onGridChanged?.invoke()
                        invalidate()
                    }
                } else if (autoDragMoved) {
                    lane[curStep] = valNorm
                    activeAutoEditStep = curStep
                    onGridChanged?.invoke()
                    invalidate()
                }
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (event.actionMasked == MotionEvent.ACTION_UP && autoDragNodeOrigStep != null && !autoDragMoved) {
                    onBeforeTouchMutate?.invoke()
                    lane.remove(autoDragNodeOrigStep)
                    onGridChanged?.invoke()
                }
                autoDragNodeOrigStep = null
                activeAutoEditStep = null
                autoDragMoved = false
                autoDragUndoPushed = false
                parent?.requestDisallowInterceptTouchEvent(false)
                invalidate()
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    private fun isBlackKey(n: Int): Boolean = (n % 12) in setOf(1, 3, 6, 8, 10)

    private fun noteName(n: Int): String {
        val names = arrayOf("C", "C#", "D", "D#", "E", "F", "F#", "G", "G#", "A", "A#", "B")
        return "${names[n % 12]}${(n / 12) - 1}"
    }
}
