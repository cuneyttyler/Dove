package com.example.androidpiano

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View

class ArrangementView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    var tracks: List<DawTrackState> = emptyList()
        set(v) { field = v; invalidate() }
    var selectedPos: Int = 0
        set(v) { field = v; invalidate() }
    var selectedClipId: Long? = null
        set(v) { field = v; invalidate() }
    val selectedClipIds: MutableSet<Long> = mutableSetOf()

    fun setSingleClipSelection(id: Long?) {
        selectedClipIds.clear()
        if (id != null) selectedClipIds.add(id)
        selectedClipId = id
        invalidate()
    }

    fun getSelectedClipItems(): List<Pair<Int, DawClip>> {
        val out = mutableListOf<Pair<Int, DawClip>>()
        tracks.forEachIndexed { pos, t ->
            for (c in t.clips) {
                if (c.id in selectedClipIds || (selectedClipIds.isEmpty() && c.id == selectedClipId)) {
                    out.add(pos to c)
                }
            }
        }
        return out
    }
    var playheadBeat: Float = 0f
        set(v) {
            field = v
            if (followPlayhead && width > 0) {
                val px = (v / 4f) * barWidthPx - scrollX
                if (px > width * 0.78f || px < 0f) {
                    scrollX = ((v / 4f) * barWidthPx - width * 0.65f).coerceAtLeast(0f)
                }
            }
            invalidate()
        }
    var followPlayhead: Boolean = false
    var gridStepSize: Int = 16 // 4=1/4 bar, 8=1/2 bar, 16=1 bar, 32=2 bars
        set(v) { field = v.coerceIn(4, 32); invalidate() }
    var useSnap: Boolean = true
        set(v) { field = v; invalidate() }
    var boxSelectMode: Boolean = false
        set(v) {
            field = v
            if (!v) {
                marqueeActive = false
                marqueeDrawing = false
            }
            invalidate()
        }
    var rangeStartStep: Int = 0
        set(v) { field = v.coerceIn(0, (rangeEndStep - 4).coerceAtLeast(0)); invalidate() }
    var rangeEndStep: Int = 64
        set(v) { field = v.coerceAtLeast(rangeStartStep + 4); invalidate() }

    var onSelectionChanged: ((trackPos: Int, clip: DawClip?) -> Unit)? = null
    var onClipOpenRequested: ((trackPos: Int, clip: DawClip) -> Unit)? = null
    var onCreateClipRequested: ((trackPos: Int, startStep: Int, lengthSteps: Int) -> DawClip?)? = null
    var onClipLongPressed: ((trackPos: Int, clip: DawClip, touchX: Float, touchY: Float, splitStep: Int) -> Unit)? = null
    var onEmptyLongPressed: ((trackPos: Int, snappedStep: Int, touchX: Float, touchY: Float) -> Unit)? = null
    var onRangeChanged: ((startStep: Int, endStep: Int) -> Unit)? = null
    var onPlayheadSeek: ((beat: Float) -> Unit)? = null
    var onClipsModified: ((touchedTrackIndices: Set<Int>) -> Unit)? = null
    var onBeforeMutate: (() -> Unit)? = null
    var onZoomChanged: (() -> Unit)? = null

    private val headerH = 44f
    private var barWidthPx = 210f
    private var rowHeightPx = 124f
    private var scrollX = 0f
    private var scrollY = 0f

    private var prevTwoFingerX = 0f
    private var prevTwoFingerY = 0f
    private var isTwoFingerPanning = false
    private var draggingRangeMarker = 0 // 0=none, 1=start, 2=end
    private var headerTouchActive = false
    private var headerDownX = 0f
    private var didDragRangeMarker = false

    private enum class ClipDragMode { NONE, MOVE, RESIZE_START, RESIZE_END }
    private data class ClipDragSnapshot(
        val trackPos: Int,
        val track: DawTrackState,
        val clip: DawClip,
        val origStart: Int,
        val origLen: Int,
        val origNotes: Set<Pair<Int, Int>>,
        val origNoteLengths: Map<Pair<Int, Int>, Int>,
        val origMutedNotes: Set<Pair<Int, Int>>
    )
    private var candClipDragMode = ClipDragMode.NONE
    private var activeClipDragMode = ClipDragMode.NONE
    private var candDragClip: DawClip? = null
    private var clipDragDownX = 0f
    private var clipDragDownY = 0f
    private var clipDragDownStep = 0
    private var clipDragSnapshots: List<ClipDragSnapshot> = emptyList()
    private var touchDownX = 0f
    private var touchDownY = 0f
    private var touchMovedPastSlop = false
    private var marqueeActive = false
    private var marqueeDrawing = false
    private var marqueeStartX = 0f
    private var marqueeStartY = 0f
    private var marqueeCurX = 0f
    private var marqueeCurY = 0f
    private val clipHandlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }

    private val bgPaint = Paint().apply { color = Color.parseColor("#0B0E14") }
    private val headerPaint = Paint().apply { color = Color.parseColor("#131822") }
    private val rowSelPaint = Paint().apply { color = Color.parseColor("#162032") }
    private val barLinePaint = Paint().apply { color = Color.parseColor("#334155"); strokeWidth = 2.5f }
    private val subGridPaint = Paint().apply { color = Color.parseColor("#1A2232"); strokeWidth = 1.5f }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#94A3B8"); textSize = 22f }
    private val clipPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val clipBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.STROKE
        strokeWidth = 3f
    }
    private val noteMiniPaint = Paint().apply { color = Color.parseColor("#FFFFFF"); strokeWidth = 3f }
    private val muteBadgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#F87171")
        textSize = 18f
        isFakeBoldText = true
    }
    private val playheadPaint = Paint().apply { color = Color.parseColor("#EF4444"); strokeWidth = 4f }
    private val dimOutsidePaint = Paint().apply { color = Color.argb(95, 0, 0, 0) }
    private val rangeSpanPaint = Paint().apply { color = Color.argb(55, 56, 189, 248) }
    private val startMarkerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#38BDF8"); strokeWidth = 3.5f }
    private val endMarkerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#F59E0B"); strokeWidth = 3.5f }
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
    private val clipRect = RectF()

    fun getBarWidthPx(): Float = barWidthPx
    fun getRowHeightPx(): Float = rowHeightPx

    fun setZoomState(barW: Float, rowH: Float) {
        barWidthPx = barW.coerceIn(22f, 520f)
        rowHeightPx = rowH.coerceIn(54f, 220f)
        clampScroll()
        invalidate()
    }

    fun zoomBy(factor: Float) {
        barWidthPx = (barWidthPx * factor).coerceIn(22f, 520f)
        rowHeightPx = (rowHeightPx * factor).coerceIn(54f, 220f)
        clampScroll()
        invalidate()
        onZoomChanged?.invoke()
    }

    private fun clampScroll() {
        val maxScrollY = (tracks.size * rowHeightPx - (height - headerH)).coerceAtLeast(0f)
        scrollX = scrollX.coerceAtLeast(0f)
        scrollY = scrollY.coerceIn(0f, maxScrollY)
    }

    private val scaleDetector = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(detector: ScaleGestureDetector): Boolean {
            barWidthPx = (barWidthPx * detector.scaleFactor).coerceIn(22f, 520f)
            clampScroll()
            invalidate()
            onZoomChanged?.invoke()
            return true
        }
    })

    private val multiTapDetector = MultiTapDetector(
        onSingleTap = { x, y -> handleClipTap(x, y, multiSelect = false) },
        onDoubleTap = { x, y -> handleClipTap(x, y, multiSelect = true) },
        onTripleTap = { x, y -> handleClipTripleTap(x, y) }
    )

    private fun handleClipTap(x: Float, y: Float, multiSelect: Boolean) {
        if (y < headerH) return
        val trackPos = trackAtY(y)
        if (trackPos !in tracks.indices) return
        val step = stepAtX(x)
        val clip = findClipAt(trackPos, step)
        selectedPos = trackPos
        if (clip != null) {
            if (multiSelect) {
                val isSelected = clip.id in selectedClipIds || (selectedClipIds.isEmpty() && clip.id == selectedClipId)
                if (isSelected) {
                    selectedClipIds.clear()
                    selectedClipIds.add(clip.id)
                    selectedClipId = clip.id
                    onClipOpenRequested?.invoke(trackPos, clip)
                    invalidate()
                    return
                } else {
                    selectedClipIds.add(clip.id)
                    selectedClipId = clip.id
                }
            } else {
                if (selectedClipIds.size == 1 && clip.id in selectedClipIds) {
                    selectedClipIds.clear()
                    selectedClipId = null
                } else {
                    selectedClipIds.clear()
                    selectedClipIds.add(clip.id)
                    selectedClipId = clip.id
                }
            }
        } else {
            selectedClipIds.clear()
            selectedClipId = null
        }
        val focusedClip = selectedClipId?.let { id ->
            tracks.getOrNull(trackPos)?.clips?.firstOrNull { it.id == id }
        }
        onSelectionChanged?.invoke(trackPos, focusedClip)
        invalidate()
    }

    private fun handleClipTripleTap(x: Float, y: Float) {
        if (y < headerH) return
        val trackPos = trackAtY(y)
        if (trackPos !in tracks.indices) return
        val existing = findClipAt(trackPos, stepAtX(x))
        if (existing != null) {
            selectedPos = trackPos
            selectedClipIds.clear()
            selectedClipIds.add(existing.id)
            selectedClipId = existing.id
            onClipOpenRequested?.invoke(trackPos, existing)
        } else {
            selectedClipIds.clear()
            selectedClipId = null
            onSelectionChanged?.invoke(trackPos, null)
        }
        invalidate()
    }

    override fun onDetachedFromWindow() {
        multiTapDetector.cancel()
        super.onDetachedFromWindow()
    }

    private val gestureDetector = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent): Boolean = true

        override fun onScroll(
            e1: MotionEvent?,
            e2: MotionEvent,
            distanceX: Float,
            distanceY: Float
        ): Boolean {
            if (isTwoFingerPanning || marqueeActive || marqueeDrawing || headerTouchActive || draggingRangeMarker != 0 || activeClipDragMode != ClipDragMode.NONE) return false
            scrollX += distanceX
            scrollY += distanceY
            clampScroll()
            invalidate()
            return true
        }

        override fun onLongPress(e: MotionEvent) {
            if (isTwoFingerPanning || activeClipDragMode != ClipDragMode.NONE || headerTouchActive || touchMovedPastSlop || e.y < headerH) return
            openContextMenuAt(e.x, e.y)
        }
    })

    private fun openContextMenuAt(x: Float, y: Float) {
        if (y < headerH) return
        multiTapDetector.cancel()
        val trackPos = trackAtY(y)
        if (trackPos !in tracks.indices) return
        val step = stepAtX(x)
        val existing = findClipAt(trackPos, step)
        selectedPos = trackPos
        if (existing != null) {
            selectedClipIds.add(existing.id)
            selectedClipId = existing.id
            val splitStep = if (useSnap) {
                val gridSnapped = Math.round(step.toFloat() / gridStepSize) * gridStepSize
                if (gridSnapped > existing.startStep && gridSnapped < existing.startStep + existing.lengthSteps) {
                    gridSnapped
                } else {
                    val beatSnapped = Math.round(step.toFloat() / 4f) * 4
                    if (beatSnapped > existing.startStep && beatSnapped < existing.startStep + existing.lengthSteps) beatSnapped else step
                }
            } else step
            onClipLongPressed?.invoke(trackPos, existing, x, y, splitStep)
        } else {
            val snapped = if (useSnap) (step / gridStepSize) * gridStepSize else step
            onEmptyLongPressed?.invoke(trackPos, snapped, x, y)
        }
        invalidate()
    }

    private fun trackAtY(y: Float): Int = ((y - headerH + scrollY) / rowHeightPx).toInt()
    private fun stepAtX(x: Float): Int = (((x + scrollX) / (barWidthPx / 16f)).toInt()).coerceAtLeast(0)

    private fun findClipAt(trackPos: Int, step: Int): DawClip? {
        val t = tracks.getOrNull(trackPos) ?: return null
        return t.clips.firstOrNull { step >= it.startStep && step < it.startStep + it.lengthSteps }
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        canvas.drawRect(0f, 0f, w, h, bgPaint)

        val stepW = barWidthPx / 16f

        // Selected track background drawn BEFORE grid lines so grid lines remain visible across selected track
        tracks.forEachIndexed { idx, _ ->
            if (idx == selectedPos) {
                val top = headerH + idx * rowHeightPx - scrollY
                val bottom = top + rowHeightPx
                if (bottom >= headerH && top <= h) {
                    canvas.drawRect(0f, top.coerceAtLeast(headerH), w, bottom.coerceAtMost(h), rowSelPaint)
                }
            }
        }

        // Dynamic unlimited grid lines across visible viewport
        val firstVisStep = ((scrollX / stepW).toInt() - gridStepSize).coerceAtLeast(0)
        val startGridStep = (firstVisStep / gridStepSize) * gridStepSize
        val endGridStep = ((scrollX + w) / stepW).toInt() + gridStepSize
        for (s in startGridStep..endGridStep step gridStepSize) {
            val x = s * stepW - scrollX
            if (x < -10f || x > w + 10f) continue
            canvas.drawLine(x, headerH, x, h, if (s % 16 == 0) barLinePaint else subGridPaint)
        }

        // Tracks & Clips
        tracks.forEachIndexed { idx, t ->
            val top = headerH + idx * rowHeightPx - scrollY
            val bottom = top + rowHeightPx
            if (bottom < headerH || top > h) return@forEachIndexed

            canvas.drawLine(0f, bottom, w, bottom, subGridPaint)

            val baseColor = Color.parseColor(t.catalogItem.badgeColor)
            for (clip in t.clips) {
                val left = clip.startStep * stepW - scrollX + 2f
                val right = (clip.startStep + clip.lengthSteps) * stepW - scrollX - 2f
                if (right < 0f || left > w) continue

                clipRect.set(left, top + 6f, right, bottom - 6f)
                val isSelClip = clip.id in selectedClipIds || clip.id == selectedClipId
                if (clip.muted) {
                    val slate = Color.parseColor("#475569")
                    clipPaint.color = Color.argb(if (isSelClip) 150 else 95, Color.red(slate), Color.green(slate), Color.blue(slate))
                } else {
                    clipPaint.color = Color.argb(if (isSelClip) 215 else 135, Color.red(baseColor), Color.green(baseColor), Color.blue(baseColor))
                }
                canvas.drawRoundRect(clipRect, 10f, 10f, clipPaint)
                if (isSelClip) {
                    clipBorderPaint.color = if (clip.id == selectedClipId) Color.WHITE else Color.parseColor("#F59E0B")
                    canvas.drawRoundRect(clipRect, 10f, 10f, clipBorderPaint)
                    canvas.drawRoundRect(clipRect.left + 3f, clipRect.top + 10f, clipRect.left + 9f, clipRect.bottom - 10f, 3f, 3f, clipHandlePaint)
                    canvas.drawRoundRect(clipRect.right - 9f, clipRect.top + 10f, clipRect.right - 3f, clipRect.bottom - 10f, 3f, 3f, clipHandlePaint)
                }

                for ((relStep, note) in clip.notes) {
                    if (relStep !in 0 until clip.lengthSteps) continue
                    val nx = clipRect.left + 6f + (relStep.toFloat() / clip.lengthSteps.coerceAtLeast(1)) * (clipRect.width() - 12f)
                    val ny = clipRect.bottom - 8f - (((note - 36).coerceIn(0, 60)) / 60f) * (clipRect.height() - 16f)
                    val maxLen = (clip.lengthSteps - relStep).coerceAtLeast(1)
                    val pair = Pair(relStep, note)
                    val lenSteps = (clip.noteLengths[pair] ?: 1).coerceIn(1, maxLen)
                    val noteW = ((lenSteps.toFloat() / clip.lengthSteps.coerceAtLeast(1)) * (clipRect.width() - 12f)).coerceAtLeast(stepW * 0.65f)
                    noteMiniPaint.alpha = if (clip.muted || pair in clip.mutedNotes) 95 else 255
                    canvas.drawLine(nx, ny, (nx + noteW).coerceAtMost(clipRect.right - 4f), ny, noteMiniPaint)
                }
                noteMiniPaint.alpha = 255
                if (clip.muted && clipRect.width() >= 44f) {
                    canvas.drawText("MUTE", clipRect.left + 10f, clipRect.top + 22f, muteBadgePaint)
                }
            }
        }

        // Bar Header on top + Range Locators
        val rStartX = rangeStartStep * stepW - scrollX
        val rEndX = rangeEndStep * stepW - scrollX
        if (rStartX > 0f) {
            canvas.drawRect(0f, headerH, rStartX.coerceAtMost(w), h, dimOutsidePaint)
        }
        if (rEndX < w) {
            canvas.drawRect(rEndX.coerceAtLeast(0f), headerH, w, h, dimOutsidePaint)
        }

        canvas.drawRect(0f, 0f, w, headerH, headerPaint)
        canvas.drawRect(rStartX.coerceIn(0f, w), 0f, rEndX.coerceIn(0f, w), 12f, rangeSpanPaint)
        val firstBar = (scrollX / barWidthPx).toInt().coerceAtLeast(0)
        val lastBar = ((scrollX + w) / barWidthPx).toInt() + 1
        val barLabelStep = when {
            barWidthPx < 36f -> 4
            barWidthPx < 64f -> 2
            else -> 1
        }
        for (b in firstBar..lastBar) {
            val x = b * barWidthPx - scrollX
            if (x < -barWidthPx || x > w) continue
            canvas.drawLine(x, 0f, x, headerH, barLinePaint)
            if (b % barLabelStep == 0) {
                canvas.drawText("${b + 1}", x + 6f, 30f, textPaint)
            }
        }

        // Start Marker Flag & Line
        if (rStartX in -30f..(w + 30f)) {
            canvas.drawLine(rStartX, 0f, rStartX, h, startMarkerPaint)
            canvas.drawRoundRect(rStartX, 2f, rStartX + 26f, 24f, 4f, 4f, startMarkerPaint)
            canvas.drawText("S", rStartX + 7f, 19f, markerTextPaint)
        }
        // End Marker Flag & Line
        if (rEndX in -30f..(w + 30f)) {
            canvas.drawLine(rEndX, 0f, rEndX, h, endMarkerPaint)
            canvas.drawRoundRect(rEndX - 26f, 2f, rEndX, 24f, 4f, 4f, endMarkerPaint)
            canvas.drawText("E", rEndX - 19f, 19f, markerTextPaint)
        }

        // Playhead
        val px = (playheadBeat / 4f) * barWidthPx - scrollX
        if (px in 0f..w) {
            canvas.drawLine(px, 0f, px, h, playheadPaint)
            canvas.drawRect(px - 6f, 0f, px + 6f, 10f, playheadPaint)
        }

        if (marqueeDrawing) {
            val ml = minOf(marqueeStartX, marqueeCurX)
            val mt = maxOf(headerH, minOf(marqueeStartY, marqueeCurY))
            val mr = maxOf(marqueeStartX, marqueeCurX)
            val mb = maxOf(headerH, maxOf(marqueeStartY, marqueeCurY))
            canvas.drawRect(ml, mt, mr, mb, marqueeFillPaint)
            canvas.drawRect(ml, mt, mr, mb, marqueeBorderPaint)
        }
    }

    private fun beatSnappedStepAtX(x: Float): Int {
        val raw = ((x + scrollX) / (barWidthPx / 16f))
        val snapped = if (useSnap) (Math.round(raw / 4f) * 4) else Math.round(raw)
        return snapped.coerceAtLeast(0)
    }

    private fun findClipHitWithEdge(x: Float, y: Float): Pair<DawClip, ClipDragMode>? {
        if (y < headerH) return null
        val trackPos = trackAtY(y)
        val t = tracks.getOrNull(trackPos) ?: return null
        val stepW = barWidthPx / 16f
        for (clip in t.clips) {
            val left = clip.startStep * stepW - scrollX + 2f
            val right = (clip.startStep + clip.lengthSteps) * stepW - scrollX - 2f
            val edgeW = minOf((right - left) * 0.22f, 22f).coerceAtLeast(8f)
            if (x in (left - 12f)..(right + 12f)) {
                val mode = when {
                    x <= left + edgeW -> ClipDragMode.RESIZE_START
                    x >= right - edgeW -> ClipDragMode.RESIZE_END
                    else -> ClipDragMode.MOVE
                }
                return Pair(clip, mode)
            }
        }
        return null
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        scaleDetector.onTouchEvent(event)

        if (event.pointerCount >= 2) {
            multiTapDetector.cancel()
            draggingRangeMarker = 0
            headerTouchActive = false
            didDragRangeMarker = false
            marqueeActive = false
            marqueeDrawing = false
            activeClipDragMode = ClipDragMode.NONE
            candClipDragMode = ClipDragMode.NONE
            val midX = (event.getX(0) + event.getX(1)) * 0.5f
            val midY = (event.getY(0) + event.getY(1)) * 0.5f
            if (!isTwoFingerPanning) {
                isTwoFingerPanning = true
                prevTwoFingerX = midX
                prevTwoFingerY = midY
            } else if (event.actionMasked == MotionEvent.ACTION_MOVE) {
                scrollX -= (midX - prevTwoFingerX)
                scrollY -= (midY - prevTwoFingerY)
                prevTwoFingerX = midX
                prevTwoFingerY = midY
                clampScroll()
                invalidate()
            }
            return true
        }

        val stepW = barWidthPx / 16f
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if ((event.buttonState and MotionEvent.BUTTON_SECONDARY) != 0) {
                    openContextMenuAt(event.x, event.y)
                    return true
                }
                activeClipDragMode = ClipDragMode.NONE
                candClipDragMode = ClipDragMode.NONE
                candDragClip = null
                touchDownX = event.x
                touchDownY = event.y
                touchMovedPastSlop = false
                gestureDetector.setIsLongpressEnabled(true)
                if (event.y <= headerH + 14f) {
                    multiTapDetector.cancel()
                    val sX = rangeStartStep * stepW - scrollX
                    val eX = rangeEndStep * stepW - scrollX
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
                multiTapDetector.onDown(event.x, event.y)
                val hit = findClipHitWithEdge(event.x, event.y)
                if (hit != null) {
                    marqueeActive = false
                    marqueeDrawing = false
                    val (clip, mode) = hit
                    // Only grab body-move if clip is already selected (or resize on edges anytime)
                    if (mode != ClipDragMode.MOVE || clip.id in selectedClipIds || clip.id == selectedClipId) {
                        candDragClip = clip
                        candClipDragMode = mode
                        clipDragDownX = event.x
                        clipDragDownY = event.y
                        clipDragDownStep = ((event.x + scrollX) / stepW).toInt().coerceAtLeast(0)
                    }
                } else if (boxSelectMode && multiTapDetector.currentTapCount() <= 1) {
                    marqueeActive = true
                    marqueeDrawing = false
                    marqueeStartX = event.x
                    marqueeStartY = event.y
                    marqueeCurX = event.x
                    marqueeCurY = event.y
                } else {
                    marqueeActive = false
                    marqueeDrawing = false
                }
            }
            MotionEvent.ACTION_MOVE -> {
                if (kotlin.math.hypot(event.x - touchDownX, event.y - touchDownY) > 8f) {
                    touchMovedPastSlop = true
                    gestureDetector.setIsLongpressEnabled(false)
                    multiTapDetector.onMovePastSlop()
                }
                if (headerTouchActive) {
                    if (draggingRangeMarker != 0) {
                        if (!didDragRangeMarker && kotlin.math.abs(event.x - headerDownX) > 8f) {
                            didDragRangeMarker = true
                            onBeforeMutate?.invoke()
                        }
                        if (didDragRangeMarker) {
                            val step = beatSnappedStepAtX(event.x)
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
                if (marqueeActive) {
                    val dist = kotlin.math.hypot(event.x - marqueeStartX, event.y - marqueeStartY)
                    if (!marqueeDrawing && dist > 10f) {
                        marqueeDrawing = true
                        parent?.requestDisallowInterceptTouchEvent(true)
                    }
                    if (marqueeDrawing) {
                        marqueeCurX = event.x
                        marqueeCurY = event.y
                        val ml = minOf(marqueeStartX, marqueeCurX)
                        val mr = maxOf(marqueeStartX, marqueeCurX)
                        val mt = maxOf(headerH, minOf(marqueeStartY, marqueeCurY))
                        val mb = maxOf(headerH, maxOf(marqueeStartY, marqueeCurY))
                        selectedClipIds.clear()
                        var lastClipId: Long? = null
                        var lastTrackPos = selectedPos
                        tracks.forEachIndexed { idx, t ->
                            val rowTop = headerH + idx * rowHeightPx - scrollY
                            val rowBot = rowTop + rowHeightPx
                            if (rowBot < mt || rowTop > mb) return@forEachIndexed
                            for (cl in t.clips) {
                                val clLeft = cl.startStep * stepW - scrollX + 2f
                                val clRight = (cl.startStep + cl.lengthSteps) * stepW - scrollX - 2f
                                if (clRight >= ml && clLeft <= mr) {
                                    selectedClipIds.add(cl.id)
                                    lastClipId = cl.id
                                    lastTrackPos = idx
                                }
                            }
                        }
                        selectedClipId = lastClipId
                        if (lastClipId != null) selectedPos = lastTrackPos
                        invalidate()
                        return true
                    }
                }
                val cClip = candDragClip
                if (cClip != null && candClipDragMode != ClipDragMode.NONE) {
                    val dist = kotlin.math.hypot(event.x - clipDragDownX, event.y - clipDragDownY)
                    if (activeClipDragMode == ClipDragMode.NONE && dist > 12f) {
                        activeClipDragMode = candClipDragMode
                        onBeforeMutate?.invoke()
                        selectedClipIds.add(cClip.id)
                        selectedClipId = cClip.id
                        clipDragSnapshots = getSelectedClipItems().map { (pos, cl) ->
                            ClipDragSnapshot(
                                trackPos = pos,
                                track = tracks[pos],
                                clip = cl,
                                origStart = cl.startStep,
                                origLen = cl.lengthSteps,
                                origNotes = cl.notes.toSet(),
                                origNoteLengths = cl.noteLengths.toMap(),
                                origMutedNotes = cl.mutedNotes.toSet()
                            )
                        }
                        parent?.requestDisallowInterceptTouchEvent(true)
                    }
                    if (activeClipDragMode != ClipDragMode.NONE) {
                        val curStep = ((event.x + scrollX) / stepW).toInt()
                        val snapUnit = if (useSnap) gridStepSize else 1
                        val deltaSteps = Math.round((curStep - clipDragDownStep).toFloat() / snapUnit) * snapUnit
                        when (activeClipDragMode) {
                            ClipDragMode.MOVE -> {
                                var clampedDelta = deltaSteps
                                for (s in clipDragSnapshots) {
                                    if (s.origStart + clampedDelta < 0) clampedDelta = -s.origStart
                                }
                                for (s in clipDragSnapshots) {
                                    s.clip.startStep = s.origStart + clampedDelta
                                }
                            }
                            ClipDragMode.RESIZE_END -> {
                                for (s in clipDragSnapshots) {
                                    val newLen = (s.origLen + deltaSteps).coerceAtLeast(4)
                                    s.clip.lengthSteps = newLen
                                    s.clip.notes.clear()
                                    s.clip.noteLengths.clear()
                                    s.clip.mutedNotes.clear()
                                    for (k in s.origNotes) {
                                        if (k.first in 0 until newLen) {
                                            s.clip.notes.add(k)
                                            val origLen = (s.origNoteLengths[k] ?: 1).coerceAtLeast(1)
                                            s.clip.noteLengths[k] = origLen.coerceAtMost((newLen - k.first).coerceAtLeast(1))
                                            if (k in s.origMutedNotes) s.clip.mutedNotes.add(k)
                                        }
                                    }
                                }
                            }
                            ClipDragMode.RESIZE_START -> {
                                for (s in clipDragSnapshots) {
                                    val origEnd = s.origStart + s.origLen
                                    val newStart = (s.origStart + deltaSteps).coerceIn(0, origEnd - 4)
                                    val newLen = origEnd - newStart
                                    val shiftRel = s.origStart - newStart
                                    s.clip.startStep = newStart
                                    s.clip.lengthSteps = newLen
                                    s.clip.notes.clear()
                                    s.clip.noteLengths.clear()
                                    s.clip.mutedNotes.clear()
                                    for (k in s.origNotes) {
                                        val nr = k.first + shiftRel
                                        if (nr in 0 until newLen) {
                                            val nk = Pair(nr, k.second)
                                            s.clip.notes.add(nk)
                                            val origLen = (s.origNoteLengths[k] ?: 1).coerceAtLeast(1)
                                            s.clip.noteLengths[nk] = origLen.coerceAtMost((newLen - nr).coerceAtLeast(1))
                                            if (k in s.origMutedNotes) s.clip.mutedNotes.add(nk)
                                        }
                                    }
                                }
                            }
                            ClipDragMode.NONE -> {}
                        }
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
                    val focusedClip = selectedClipId?.let { id ->
                        tracks.getOrNull(selectedPos)?.clips?.firstOrNull { it.id == id }
                    }
                    onSelectionChanged?.invoke(selectedPos, focusedClip)
                    invalidate()
                    return true
                }
                marqueeActive = false
                if (headerTouchActive) {
                    multiTapDetector.cancel()
                    val wasDrag = didDragRangeMarker
                    val wasMarker = draggingRangeMarker
                    headerTouchActive = false
                    draggingRangeMarker = 0
                    didDragRangeMarker = false
                    parent?.requestDisallowInterceptTouchEvent(false)
                    if (wasDrag && wasMarker != 0) {
                        onRangeChanged?.invoke(rangeStartStep, rangeEndStep)
                    } else if (event.actionMasked == MotionEvent.ACTION_UP) {
                        val clickedStep = kotlin.math.round((event.x + scrollX) / stepW).toInt().coerceAtLeast(0)
                        val clickedBeat = clickedStep * 0.25f
                        playheadBeat = clickedBeat
                        onPlayheadSeek?.invoke(clickedBeat)
                    }
                    invalidate()
                    return true
                }
                if (activeClipDragMode != ClipDragMode.NONE) {
                    multiTapDetector.cancel()
                    val touchedTracks = clipDragSnapshots.map { it.track.index }.toSet()
                    activeClipDragMode = ClipDragMode.NONE
                    candClipDragMode = ClipDragMode.NONE
                    candDragClip = null
                    clipDragSnapshots = emptyList()
                    parent?.requestDisallowInterceptTouchEvent(false)
                    onClipsModified?.invoke(touchedTracks)
                    invalidate()
                    return true
                }
                candClipDragMode = ClipDragMode.NONE
                candDragClip = null
                if (event.actionMasked == MotionEvent.ACTION_UP) {
                    multiTapDetector.onUp(event.x, event.y)
                } else {
                    multiTapDetector.cancel()
                }
            }
        }

        gestureDetector.onTouchEvent(event)
        return true
    }
}
