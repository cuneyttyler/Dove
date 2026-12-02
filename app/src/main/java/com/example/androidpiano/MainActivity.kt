package com.example.androidpiano

import android.Manifest
import android.app.AlertDialog
import android.content.ClipData
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.DragEvent
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.GridLayout
import android.widget.HorizontalScrollView
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.concurrent.thread
import kotlin.math.pow
import kotlin.math.roundToInt

class MainActivity : AppCompatActivity() {

    private lateinit var statusText: TextView
    private lateinit var txtTransportTime: TextView
    private lateinit var pianoKeyboard: PianoKeyboardView
    private lateinit var arrangementView: ArrangementView
    private lateinit var pianoRoll: PianoRollView
    private lateinit var trackListContainer: LinearLayout
    private lateinit var browserListContainer: LinearLayout
    private lateinit var browserColumn: LinearLayout
    private lateinit var instrumentPanel: LinearLayout
    private lateinit var fxPanel: LinearLayout
    private lateinit var mixerPanel: LinearLayout
    private lateinit var instrumentScroll: ScrollView
    private lateinit var fxScroll: ScrollView
    private lateinit var mixerScroll: HorizontalScrollView
    private lateinit var midiInputManager: MidiInputManager
    private lateinit var billingManager: BillingManager

    private val tracks = mutableListOf<DawTrackState>()
    private var selectedTrackIdx = 0
    private var isMasterSelected = false
    private var masterVolume = 1.0f
    private var masterPan = 0.0f
    private val masterFxSlots = Array(8) { DawFx.NONE }
    private val masterFxEnabled = BooleanArray(8) { true }
    private val masterFxParams = Array(8) { DawFx.defaultParamArray() }
    private var selectedClipId: Long? = null
    private var copiedClip: DawClip? = null
    private var copiedClips: List<Triple<Int, Int, DawClip>> = emptyList() // (trackOffset, stepOffset, clipSnapshot)
    private data class CopiedNote(val offsetStep: Int, val midiNote: Int, val lenSteps: Int, val muted: Boolean)
    private var copiedNotes: List<CopiedNote> = emptyList()
    private var showingBrowserFx = false
    private var isPlaying = false
    private var isRecording = false
    private var metronomeOn = true
    private var bpm = 120f
    private var currentProjectName = "Untitled"
    private var hasExistingProject = false
    private var startupChoicePending = false
    private var sessionDirty = false
    private var currentWorkspaceTab = 0
    private var workspaceTabBeforeAuto = 0
    private var currentAutoParamIds: List<Int> = listOf(0, 1)
    private val undoStack = ArrayDeque<String>()
    private val redoStack = ArrayDeque<String>()
    private var isRestoringState = false
    private lateinit var btnUndo: Button
    private lateinit var btnRedo: Button
    private lateinit var btnBoxSelect: ImageButton
    private var boxSelectEnabled = false

    private var audioStatus = "Starting..."
    private var midiStatus = "Waiting MIDI"

    private data class ActiveRecNote(
        val track: DawTrackState,
        val clip: DawClip,
        val relStep: Int,
        val note: Int,
        val startBeat: Double,
        var keyReleasedOnPedal: Boolean = false
    )
    private val activeRecNotes = mutableMapOf<Pair<Int, Int>, ActiveRecNote>()
    private var sustainPedalDown = false
    private var recUndoPushed = false
    private var currentRecClipId: Long? = null

    private fun updateTransportTime(beat: Float) {
        if (!::txtTransportTime.isInitialized) return
        val sec = (beat.coerceAtLeast(0f) * 60.0) / bpm.coerceAtLeast(40f)
        val mins = (sec / 60.0).toInt()
        val remSec = sec - mins * 60.0
        txtTransportTime.text = String.format(Locale.US, "%02d:%04.1f", mins, remSec)
    }

    private val uiHandler = Handler(Looper.getMainLooper())
    private val playheadTicker = object : Runnable {
        override fun run() {
            if (isPlaying) {
                val beat = AudioEngine.nativeGetPlayheadBeat().toFloat()
                if (isRecording) {
                    var changed = false
                    synchronized(activeRecNotes) {
                        val recClip = currentRecClipId?.let { id ->
                            tracks.getOrNull(selectedTrackIdx)?.clips?.firstOrNull { it.id == id }
                        }
                        if (recClip != null) {
                            val playStep = (beat / 0.25f).toInt().coerceAtLeast(0)
                            val neededSpan = (((playStep - recClip.startStep).coerceAtLeast(0) + 16) / 16) * 16
                            if (neededSpan > recClip.lengthSteps) {
                                recClip.lengthSteps = neededSpan
                                changed = true
                            }
                        }
                        if (activeRecNotes.isNotEmpty()) {
                            for (rec in activeRecNotes.values) {
                                val elapsed = ((beat - rec.startBeat) / 0.25).toInt().coerceAtLeast(1)
                                rec.clip.noteLengths[Pair(rec.relStep, rec.note)] = elapsed
                                val neededLen = ((rec.relStep + elapsed + 15) / 16) * 16
                                if (neededLen > rec.clip.lengthSteps) {
                                    rec.clip.lengthSteps = neededLen
                                }
                                changed = true
                            }
                        }
                    }
                    if (changed) {
                        arrangementView.tracks = tracks.toList()
                    }
                }
                arrangementView.followPlayhead = true
                pianoRoll.followPlayhead = true
                arrangementView.playheadBeat = beat
                pianoRoll.playheadBeat = beat
                updateTransportTime(beat)
            }
            uiHandler.postDelayed(this, 60)
        }
    }

    private val debouncedAutosaveRunnable = Runnable { triggerAutosave() }

    private fun scheduleAutoSave(delayMs: Long = 250L) {
        if (!startupChoicePending && !isRestoringState) sessionDirty = true
        uiHandler.removeCallbacks(debouncedAutosaveRunnable)
        if (delayMs <= 0L) {
            triggerAutosave()
        } else {
            uiHandler.postDelayed(debouncedAutosaveRunnable, delayMs)
        }
    }

    private val folderPicker = registerForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri != null) {
            val t = tracks.getOrNull(selectedTrackIdx) ?: return@registerForActivityResult
            t.sampleStatus = "Loading..."
            rebuildTrackList()
            thread {
                val result = SampleLoader.loadFromTreeUri(this, t.index, uri)
                runOnUiThread {
                    t.sampleStatus = result.message
                    rebuildTrackList()
                    if (instrumentScroll.visibility == View.VISIBLE) rebuildInstrumentPanel()
                }
            }
        }
    }

    private data class PendingExportSpec(
        val fileName: String,
        val sampleRate: Int,
        val format: ExportFormat,
        val startStep: Int,
        val endStep: Int,
        val isolatedTrackIdx: Int,
        val tracksSnapshot: List<DawTrackState>
    )
    private var pendingExportSpec: PendingExportSpec? = null
    private var pendingApprovedExport: Pair<Uri, PendingExportSpec>? = null
    private var isActivityResumed: Boolean = false

    private val exportFilePicker = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { res ->
        val uri = res.data?.data
        val spec = pendingExportSpec
        pendingExportSpec = null
        if (res.resultCode == RESULT_OK && uri != null && spec != null) {
            if (isActivityResumed) {
                startExportWithProgress(uri, spec)
            } else {
                // Defer until onResume() finishes restarting and syncing the native audio engine
                pendingApprovedExport = uri to spec
            }
        }
    }

    private val projectFilePicker = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            val loaded = ProjectManager.loadProjectFromUri(this, uri)
            if (loaded != null) {
                applyLoadedProject(loaded)
            } else {
                Toast.makeText(this, "Invalid .dove project file", Toast.LENGTH_SHORT).show()
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = Color.parseColor("#11141E")
        window.navigationBarColor = Color.parseColor("#090A10")
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = false
            isAppearanceLightNavigationBars = false
        }
        setContentView(R.layout.activity_main)

        statusText = findViewById(R.id.statusText)
        pianoKeyboard = findViewById(R.id.pianoKeyboard)
        arrangementView = findViewById(R.id.arrangementView)
        pianoRoll = findViewById(R.id.pianoRoll)
        trackListContainer = findViewById(R.id.trackListContainer)
        browserListContainer = findViewById(R.id.browserListContainer)
        browserColumn = findViewById(R.id.browserColumn)
        instrumentPanel = findViewById(R.id.instrumentPanel)
        fxPanel = findViewById(R.id.fxPanel)
        mixerPanel = findViewById(R.id.mixerPanel)
        instrumentScroll = findViewById(R.id.instrumentPanelScroll)
        fxScroll = findViewById(R.id.fxPanelScroll)
        mixerScroll = findViewById(R.id.mixerPanelScroll)

        billingManager = BillingManager(this) { unlocked ->
            if (unlocked) rebuildTrackList()
        }
        billingManager.startConnection()

        setupTransportAndMenu()
        setupBrowser()
        setupTrackViewDropTarget()
        setupWorkspaceTabs()
        setupArrangementCallbacks()
        arrangementView.onZoomChanged = { saveWindowState() }
        pianoRoll.onZoomChanged = { saveWindowState() }
        restoreWindowState()

        pianoRoll.onBeforeTouchMutate = {
            pushUndoSnapshot()
        }
        pianoRoll.onGridChanged = {
            tracks.getOrNull(selectedTrackIdx)?.let {
                syncTrackToEngine(it)
                triggerAutosave()
            }
            arrangementView.invalidate()
        }
        pianoRoll.onClipSelectionChanged = { clip ->
            selectedClipId = clip?.id
            arrangementView.selectedClipId = selectedClipId
        }
        pianoRoll.onLongTapMenuRequested = { touchX, touchY, tappedStep ->
            showPianoRollNotesMenu(touchX, touchY, tappedStep)
        }
        pianoRoll.onPlayheadSeek = { beat ->
            seekPlayheadToBeat(beat)
        }
        pianoRoll.onRangeChanged = { s, e ->
            arrangementView.rangeStartStep = s
            arrangementView.rangeEndStep = e
            AudioEngine.nativeSetLoop(true, s * 0.25, e * 0.25)
            triggerAutosave()
        }

        pianoKeyboard.onNoteEvent = { note, isOn ->
            handleIncomingNote(note, if (isOn) 105 else 0, isOn)
        }

        midiInputManager = MidiInputManager(
            context = this,
            onDeviceChanged = { msg ->
                midiStatus = msg
                updateStatus()
            },
            onNoteVisual = { note, isOn ->
                pianoKeyboard.setExternalNoteState(note, isOn)
            },
            onMidiEvent = { status, d1, d2 ->
                val t = tracks.getOrNull(selectedTrackIdx)
                if (t != null) {
                    AudioEngine.nativePushTrackMidi(t.index, status, d1, d2)
                    val type = status and 0xF0
                    if (type == 0xB0 && d1 == 64) {
                        val down = d2 >= 64
                        sustainPedalDown = down
                        if (!down && isRecording && isPlaying) {
                            releasePedalDeferredRecNotes(t)
                        }
                    } else if (isRecording && isPlaying) {
                        if (type == 0x90 && d2 > 0) {
                            recordNoteOnToTrack(t, d1)
                        } else if (type == 0x80 || (type == 0x90 && d2 == 0)) {
                            recordNoteOffToTrack(t, d1)
                        }
                    }
                }
            }
        )

        loadStarterTemplate()
        pianoRoll.rangeStartStep = arrangementView.rangeStartStep
        pianoRoll.rangeEndStep = arrangementView.rangeEndStep
        AudioEngine.nativeSetLoop(
            true,
            arrangementView.rangeStartStep * 0.25,
            arrangementView.rangeEndStep * 0.25
        )
        showStartupProjectDialog(isInitialLaunch = true)
    }

    private fun setupArrangementCallbacks() {
        val gridSpinner = findViewById<Spinner>(R.id.spinnerGridSize)
        val gridLabels = listOf("Grid: 1/4 Bar", "Grid: 1/2 Bar", "Grid: 1 Bar", "Grid: 2 Bars")
        val gridSteps = listOf(4, 8, 16, 32)
        gridSpinner.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, gridLabels)
        gridSpinner.setSelection(2)
        gridSpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) {
                arrangementView.gridStepSize = gridSteps[pos]
            }
            override fun onNothingSelected(p: AdapterView<*>?) {}
        }

        val trackSnapSpinner = findViewById<Spinner>(R.id.spinnerTrackSnap)
        val snapLabels = listOf("Use Snap", "No Snap")
        trackSnapSpinner.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, snapLabels)
        trackSnapSpinner.setSelection(0)
        trackSnapSpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) {
                arrangementView.useSnap = (pos == 0)
            }
            override fun onNothingSelected(p: AdapterView<*>?) {}
        }

        findViewById<Button>(R.id.btnZoomOut).setOnClickListener {
            if (currentWorkspaceTab == 1) pianoRoll.zoomBy(0.75f) else arrangementView.zoomBy(0.75f)
        }
        findViewById<Button>(R.id.btnZoomIn).setOnClickListener {
            if (currentWorkspaceTab == 1) pianoRoll.zoomBy(1.3f) else arrangementView.zoomBy(1.3f)
        }

        arrangementView.onBeforeMutate = { pushUndoSnapshot() }
        arrangementView.onRangeChanged = { s, e ->
            pianoRoll.rangeStartStep = s
            pianoRoll.rangeEndStep = e
            AudioEngine.nativeSetLoop(true, s * 0.25, e * 0.25)
            triggerAutosave()
        }
        arrangementView.onPlayheadSeek = { beat ->
            seekPlayheadToBeat(beat)
        }
        arrangementView.onClipsModified = { touchedTrackIndices ->
            for (tIdx in touchedTrackIndices) {
                tracks.firstOrNull { it.index == tIdx }?.let { syncTrackToEngine(it) }
            }
            pianoRoll.invalidate()
            triggerAutosave()
        }

        // Single tap: update selection only (does NOT open Piano Roll)
        arrangementView.onSelectionChanged = { trackPos, clip ->
            selectedClipId = clip?.id
            val t = tracks.getOrNull(trackPos)
            if (t != null) {
                isMasterSelected = false
                selectedTrackIdx = trackPos
                pianoRoll.bindTrack(t, clip?.id)
                refreshAutoParamSpinner(t)
                rebuildTrackList()
                if (instrumentScroll.visibility == View.VISIBLE) rebuildInstrumentPanel()
                if (fxScroll.visibility == View.VISIBLE) rebuildFxPanel()
            }
        }

        // Double tap: open Piano Roll displaying whole track with selected clip highlighted
        arrangementView.onClipOpenRequested = { trackPos, clip ->
            selectedClipId = clip.id
            selectTrackByListPos(trackPos)
            pianoRoll.bindTrack(tracks[trackPos], clip.id)
            showWorkspaceTab(1)
        }

        arrangementView.onCreateClipRequested = { trackPos, startStep, lenSteps ->
            val t = tracks.getOrNull(trackPos)
            if (t != null) {
                pushUndoSnapshot()
                val clip = DawClip(System.nanoTime(), startStep, lenSteps)
                t.clips.add(clip)
                syncTrackToEngine(t)
                triggerAutosave()
                clip
            } else null
        }

        arrangementView.onClipLongPressed = { trackPos, clip, touchX, touchY, splitStep ->
            selectedClipId = clip.id
            val tCur = tracks.getOrNull(trackPos)
            if (tCur != null) {
                isMasterSelected = false
                selectedTrackIdx = trackPos
                pianoRoll.bindTrack(tCur, clip.id)
                rebuildTrackList()
            }
            val selectedItems = arrangementView.getSelectedClipItems()
            val count = selectedItems.size.coerceAtLeast(1)
            val targets = if (selectedItems.isNotEmpty()) selectedItems else listOf(trackPos to clip)
            val mergeRuns = findAdjacentMergeRuns(targets, clip, trackPos)
            val canSplit = splitStep > clip.startStep && splitStep < clip.startStep + clip.lengthSteps
            val anchor = createMenuAnchor(touchX, touchY)
            val popup = PopupMenu(this, anchor)
            popup.menu.add(0, 1, 1, "Open in Piano Roll")
            popup.menu.add(0, 5, 2, if (count > 1) "Quantize MIDI ($count clips)..." else "Quantize MIDI...")
            if (canSplit) {
                popup.menu.add(0, 9, 3, "Split Clip Here")
            }
            if (mergeRuns.isNotEmpty()) {
                val totalParts = mergeRuns.sumOf { it.second.size }
                popup.menu.add(0, 8, 4, "Merge Adjacent Clips ($totalParts)")
            }
            val anyUnmuted = targets.any { !it.second.muted }
            popup.menu.add(0, 2, 5, if (count > 1) "Copy Selected ($count clips)" else "Copy Clip")
            popup.menu.add(0, 7, 6, if (count > 1) "Cut Selected ($count clips)" else "Cut Clip")
            popup.menu.add(0, 3, 7, if (count > 1) "Duplicate Selected ($count clips)" else "Duplicate Clip")
            popup.menu.add(
                0,
                10,
                8,
                if (count > 1) (if (anyUnmuted) "Mute Selected ($count clips)" else "Unmute Selected ($count clips)")
                else (if (anyUnmuted) "Mute Clip" else "Unmute Clip")
            )
            popup.menu.add(0, 4, 9, if (count > 1) "Delete Selected ($count clips)" else "Delete Clip")
            if (count > 1) popup.menu.add(0, 6, 10, "Clear Selection")
            popup.setOnDismissListener { (anchor.parent as? android.view.ViewGroup)?.removeView(anchor) }
            popup.setOnMenuItemClickListener { item ->
                val t = tracks.getOrNull(trackPos) ?: return@setOnMenuItemClickListener true
                when (item.itemId) {
                    1 -> {
                        pianoRoll.bindTrack(t, clip.id)
                        showWorkspaceTab(1)
                    }
                    5 -> {
                        val targetsWithTracks = targets.mapNotNull { (pos, cl) ->
                            tracks.getOrNull(pos)?.let { it to cl }
                        }
                        showQuantizeDialog(targetsWithTracks)
                    }
                    9 -> splitClipAtStep(t, clip, splitStep)
                    8 -> mergeAdjacentPartRuns(mergeRuns, t)
                    2 -> {
                        copyClipsToClipboard(targets, clip)
                        Toast.makeText(this, "Copied $count clip(s)", Toast.LENGTH_SHORT).show()
                    }
                    7 -> {
                        copyClipsToClipboard(targets, clip)
                        deleteClipsFromTracks(targets, t)
                        Toast.makeText(this, "Cut $count clip(s)", Toast.LENGTH_SHORT).show()
                    }
                    3 -> {
                        pushUndoSnapshot()
                        val minStep = targets.minOf { it.second.startStep }
                        val maxEnd = targets.maxOf { it.second.startStep + it.second.lengthSteps }
                        val span = (maxEnd - minStep).coerceAtLeast(16)
                        val newIds = mutableListOf<Long>()
                        val touched = mutableSetOf<DawTrackState>()
                        for ((pos, cl) in targets) {
                            val trk = tracks.getOrNull(pos) ?: continue
                            val dup = DawClip(
                                System.nanoTime(),
                                cl.startStep + span,
                                cl.lengthSteps,
                                cl.notes.toMutableSet(),
                                cl.noteLengths.toMutableMap(),
                                cl.muted,
                                cl.mutedNotes.toMutableSet()
                            )
                            trk.clips.add(dup)
                            newIds.add(dup.id)
                            touched.add(trk)
                        }
                        for (trk in touched) syncTrackToEngine(trk)
                        arrangementView.tracks = tracks.toList()
                        arrangementView.selectedClipIds.clear()
                        arrangementView.selectedClipIds.addAll(newIds)
                        selectedClipId = newIds.lastOrNull()
                        arrangementView.selectedClipId = selectedClipId
                        pianoRoll.invalidate()
                        triggerAutosave()
                    }
                    10 -> {
                        pushUndoSnapshot()
                        val targetMuted = targets.any { !it.second.muted }
                        val touched = mutableSetOf<DawTrackState>()
                        for ((pos, cl) in targets) {
                            val trk = tracks.getOrNull(pos) ?: continue
                            cl.muted = targetMuted
                            touched.add(trk)
                        }
                        for (trk in touched) syncTrackToEngine(trk)
                        arrangementView.tracks = tracks.toList()
                        arrangementView.invalidate()
                        pianoRoll.invalidate()
                        triggerAutosave()
                    }
                    4 -> deleteClipsFromTracks(targets, t)
                    6 -> {
                        arrangementView.selectedClipIds.clear()
                        selectedClipId = null
                        arrangementView.selectedClipId = null
                        arrangementView.invalidate()
                    }
                }
                true
            }
            popup.show()
        }

        arrangementView.onEmptyLongPressed = { trackPos, snappedStep, touchX, touchY ->
            selectTrackByListPos(trackPos)
            val anchor = createMenuAnchor(touchX, touchY)
            val popup = PopupMenu(this, anchor)
            if (copiedClips.isNotEmpty()) {
                popup.menu.add(0, 1, 1, if (copiedClips.size > 1) "Paste Clips (${copiedClips.size})" else "Paste Clip")
            } else if (copiedClip != null) {
                popup.menu.add(0, 1, 1, "Paste Clip")
            }
            popup.menu.add(0, 2, 2, "Create New Clip")
            popup.menu.add(0, 3, 3, "Duplicate Track")
            popup.menu.add(0, 4, 4, "Set Start Here (Bar ${(snappedStep / 16) + 1})")
            val endBarTarget = ((snappedStep + arrangementView.gridStepSize) / 16).coerceAtLeast(1)
            popup.menu.add(0, 5, 5, "Set End Here (Bar ${endBarTarget + 1})")
            popup.setOnDismissListener { (anchor.parent as? android.view.ViewGroup)?.removeView(anchor) }
            popup.setOnMenuItemClickListener { item ->
                val t = tracks.getOrNull(trackPos) ?: return@setOnMenuItemClickListener true
                when (item.itemId) {
                    1 -> {
                        if (copiedClips.isNotEmpty()) {
                            pushUndoSnapshot()
                            val newIds = mutableListOf<Long>()
                            val touched = mutableSetOf<DawTrackState>()
                            for ((trkOff, stepOff, src) in copiedClips) {
                                val targetTrk = tracks.getOrNull((trackPos + trkOff).coerceIn(0, tracks.size - 1)) ?: continue
                                val pasted = DawClip(
                                    System.nanoTime(),
                                    (snappedStep + stepOff).coerceAtLeast(0),
                                    src.lengthSteps,
                                    src.notes.toMutableSet(),
                                    src.noteLengths.toMutableMap(),
                                    src.muted,
                                    src.mutedNotes.toMutableSet()
                                )
                                targetTrk.clips.add(pasted)
                                newIds.add(pasted.id)
                                touched.add(targetTrk)
                            }
                            for (trk in touched) syncTrackToEngine(trk)
                            arrangementView.tracks = tracks.toList()
                            arrangementView.selectedClipIds.clear()
                            arrangementView.selectedClipIds.addAll(newIds)
                            selectedClipId = newIds.lastOrNull()
                            arrangementView.selectedClipId = selectedClipId
                            pianoRoll.invalidate()
                            triggerAutosave()
                        } else {
                            copiedClip?.let { src ->
                                pushUndoSnapshot()
                                val pasted = DawClip(
                                    System.nanoTime(),
                                    snappedStep,
                                    src.lengthSteps,
                                    src.notes.toMutableSet(),
                                    src.noteLengths.toMutableMap(),
                                    src.muted,
                                    src.mutedNotes.toMutableSet()
                                )
                                t.clips.add(pasted)
                                selectedClipId = pasted.id
                                syncTrackToEngine(t)
                                arrangementView.tracks = tracks.toList()
                                arrangementView.setSingleClipSelection(pasted.id)
                                triggerAutosave()
                            }
                        }
                    }
                    2 -> {
                        pushUndoSnapshot()
                        val created = DawClip(System.nanoTime(), snappedStep, arrangementView.gridStepSize)
                        t.clips.add(created)
                        selectedClipId = created.id
                        arrangementView.tracks = tracks.toList()
                        arrangementView.selectedClipId = created.id
                        triggerAutosave()
                    }
                    3 -> {
                        addTrackFromCatalog(t.catalogItem, autoSelect = true)
                    }
                    4 -> {
                        pushUndoSnapshot()
                        val targetStart = snappedStep.coerceIn(0, arrangementView.rangeEndStep - 4)
                        arrangementView.rangeStartStep = targetStart
                        AudioEngine.nativeSetLoop(
                            true,
                            arrangementView.rangeStartStep * 0.25,
                            arrangementView.rangeEndStep * 0.25
                        )
                        triggerAutosave()
                    }
                    5 -> {
                        pushUndoSnapshot()
                        val targetEnd = (snappedStep + arrangementView.gridStepSize)
                            .coerceAtLeast(arrangementView.rangeStartStep + 4)
                        arrangementView.rangeEndStep = targetEnd
                        AudioEngine.nativeSetLoop(
                            true,
                            arrangementView.rangeStartStep * 0.25,
                            arrangementView.rangeEndStep * 0.25
                        )
                        triggerAutosave()
                    }
                }
                true
            }
            popup.show()
        }
    }

    private fun createMenuAnchor(x: Float, y: Float): View {
        val container = findViewById<android.widget.FrameLayout>(R.id.workspaceContainer)
        val anchor = View(this)
        val lp = android.widget.FrameLayout.LayoutParams(2, 2).apply {
            leftMargin = x.toInt().coerceIn(0, (container.width - 4).coerceAtLeast(0))
            topMargin = y.toInt().coerceIn(0, (container.height - 4).coerceAtLeast(0))
        }
        container.addView(anchor, lp)
        return anchor
    }

    private fun showThemedDialog(builder: AlertDialog.Builder): AlertDialog {
        val dlg = builder.create()
        dlg.show()
        dlg.window?.setBackgroundDrawable(pillDrawable("#131822", "#334155", 16f))
        dlg.getButton(AlertDialog.BUTTON_POSITIVE)?.setTextColor(Color.parseColor("#38BDF8"))
        dlg.getButton(AlertDialog.BUTTON_NEGATIVE)?.setTextColor(Color.parseColor("#94A3B8"))
        dlg.getButton(AlertDialog.BUTTON_NEUTRAL)?.setTextColor(Color.parseColor("#F59E0B"))
        return dlg
    }

    private fun showQuantizeDialog(targets: List<Pair<DawTrackState, DawClip>>) {
        if (targets.isEmpty()) return
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(40, 24, 40, 16)
        }
        val gridLabels = listOf(
            "1/16 Note (1 step)",
            "1/8 Note (2 steps)",
            "1/4 Note (4 steps)",
            "1/2 Note (8 steps)",
            "1 Bar (16 steps)"
        )
        val gridVals = listOf(1, 2, 4, 8, 16)
        val modeLabels = listOf("Start Only", "End Only", "Start & End")
        val strLabels = listOf("100% (Hard Snap)", "75%", "50%")
        val strVals = listOf(1.0f, 0.75f, 0.5f)
        val swingLabels = listOf("0% (Straight)", "25% Swing", "50% Swing")
        val swingVals = listOf(0f, 0.25f, 0.5f)

        val gridSpin = Spinner(this).apply {
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, gridLabels)
            setSelection(1)
        }
        val modeSpin = Spinner(this).apply {
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, modeLabels)
            setSelection(0)
        }
        val strSpin = Spinner(this).apply {
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, strLabels)
            setSelection(0)
        }
        val swingSpin = Spinner(this).apply {
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, swingLabels)
            setSelection(0)
        }

        box.addView(TextView(this).apply { text = "Quantize Grid"; setTextColor(Color.parseColor("#CBD5E1")) })
        box.addView(gridSpin)
        box.addView(TextView(this).apply { text = "Target (Start / End)"; setTextColor(Color.parseColor("#CBD5E1")); setPadding(0, 12, 0, 0) })
        box.addView(modeSpin)
        box.addView(TextView(this).apply { text = "Strength"; setTextColor(Color.parseColor("#CBD5E1")); setPadding(0, 12, 0, 0) })
        box.addView(strSpin)
        box.addView(TextView(this).apply { text = "Swing"; setTextColor(Color.parseColor("#CBD5E1")); setPadding(0, 12, 0, 0) })
        box.addView(swingSpin)

        showThemedDialog(
            AlertDialog.Builder(this)
                .setTitle(if (targets.size > 1) "Quantize ${targets.size} MIDI Clips" else "Quantize MIDI Clip")
                .setView(box)
                .setPositiveButton("Apply") { _, _ ->
                    pushUndoSnapshot()
                    val g = gridVals[gridSpin.selectedItemPosition]
                    val qMode = modeSpin.selectedItemPosition // 0=Start Only, 1=End Only, 2=Start & End
                    val str = strVals[strSpin.selectedItemPosition]
                    val sw = swingVals[swingSpin.selectedItemPosition]

                    fun snapVal(v: Int): Int {
                        val snapped = ((v + g / 2) / g) * g
                        val swingShift = if (sw > 0f && (snapped / g) % 2 == 1) (g * sw * 0.5f).toInt() else 0
                        val target = (snapped + swingShift).coerceAtLeast(0)
                        return (v + ((target - v) * str).toInt()).coerceAtLeast(0)
                    }

                    var totalNotes = 0
                    val touchedTracks = mutableSetOf<DawTrackState>()
                    for ((trk, clip) in targets) {
                        val quantized = mutableSetOf<Pair<Int, Int>>()
                        val qLens = mutableMapOf<Pair<Int, Int>, Int>()
                        val qMuted = mutableSetOf<Pair<Int, Int>>()
                        for ((step, note) in clip.notes) {
                            val origKey = Pair(step, note)
                            val oldLen = (clip.noteLengths[origKey] ?: 1).coerceAtLeast(1)
                            val oldEnd = step + oldLen
                            val newStart = if (qMode == 0 || qMode == 2) {
                                snapVal(step).coerceIn(0, (clip.lengthSteps - 1).coerceAtLeast(0))
                            } else step

                            val newLen = if (qMode == 1 || qMode == 2) {
                                val snappedEndRaw = snapVal(oldEnd)
                                val targetEnd = if (snappedEndRaw <= newStart) (newStart + g) else snappedEndRaw
                                (targetEnd - newStart).coerceAtLeast(1)
                            } else oldLen

                            val neededLen = ((newStart + newLen + 15) / 16) * 16
                            if (neededLen > clip.lengthSteps) clip.lengthSteps = neededLen

                            val newKey = Pair(newStart, note)
                            quantized.add(newKey)
                            qLens[newKey] = newLen
                            if (origKey in clip.mutedNotes) qMuted.add(newKey)
                        }
                        clip.notes.clear()
                        clip.notes.addAll(quantized)
                        clip.noteLengths.clear()
                        clip.noteLengths.putAll(qLens)
                        clip.mutedNotes.clear()
                        clip.mutedNotes.addAll(qMuted)
                        totalNotes += clip.notes.size
                        touchedTracks.add(trk)
                    }
                    for (trk in touchedTracks) syncTrackToEngine(trk)
                    arrangementView.tracks = tracks.toList()
                    pianoRoll.invalidate()
                    triggerAutosave()
                    Toast.makeText(this, "Quantized $totalNotes notes across ${targets.size} clip(s)", Toast.LENGTH_SHORT).show()
                }
                .setNegativeButton("Cancel", null)
        )
    }

    private fun triggerAutosave(fromLifecyclePause: Boolean = false) {
        uiHandler.removeCallbacks(debouncedAutosaveRunnable)
        if (startupChoicePending || isRestoringState || tracks.isEmpty()) return
        if (fromLifecyclePause && !sessionDirty) return
        sessionDirty = true
        ProjectManager.saveAutosaveCheckpoint(
            context = this,
            name = currentProjectName,
            bpm = bpm,
            tracks = tracks,
            rangeStartStep = arrangementView.rangeStartStep,
            rangeEndStep = arrangementView.rangeEndStep,
            selectedTrackIdx = selectedTrackIdx,
            selectedClipId = selectedClipId,
            masterVolume = masterVolume,
            masterPan = masterPan,
            masterFxSlots = masterFxSlots,
            masterFxEnabled = masterFxEnabled,
            masterFxParams = masterFxParams
        )
        if (hasExistingProject) {
            ProjectManager.saveProject(
                context = this,
                name = currentProjectName,
                bpm = bpm,
                tracks = tracks,
                rangeStartStep = arrangementView.rangeStartStep,
                rangeEndStep = arrangementView.rangeEndStep,
                selectedTrackIdx = selectedTrackIdx,
                selectedClipId = selectedClipId,
                masterVolume = masterVolume,
                masterPan = masterPan,
                masterFxSlots = masterFxSlots,
                masterFxEnabled = masterFxEnabled,
                masterFxParams = masterFxParams
            )
        }
    }

    private fun loadStarterTemplate() {
        clearAllTracks()
        addTrackFromCatalog(InstrumentCatalog.items[0], autoSelect = true, recordUndo = false)
        addTrackFromCatalog(InstrumentCatalog.items[1], autoSelect = false, recordUndo = false)
        addTrackFromCatalog(InstrumentCatalog.items[2], autoSelect = false, recordUndo = false)
        currentProjectName = "Starter_Project"
        hasExistingProject = false
        sessionDirty = false
    }

    private fun loadEmptyProject() {
        clearAllTracks()
        addTrackFromCatalog(InstrumentCatalog.items[0], autoSelect = true, recordUndo = false)
        currentProjectName = "Untitled"
        hasExistingProject = false
        sessionDirty = false
    }

    private fun clearAllTracks() {
        for (t in tracks) {
            AudioEngine.nativeSetTrackActive(t.index, false)
            AudioEngine.nativeClearTrackEvents(t.index)
        }
        tracks.clear()
        selectedTrackIdx = 0
        selectedClipId = null
    }

    private fun isBlankDefaultProject(proj: ProjectManager.LoadedProject): Boolean {
        val unnamed = proj.name == "Untitled" || proj.name == "Starter_Project"
        if (!unnamed) return false
        if (proj.bpm != 120f || proj.masterFx.isNotEmpty() || kotlin.math.abs(proj.masterVolume - 1.0f) > 0.01f) {
            return false
        }
        return proj.trackSpecs.all { t ->
            t.fx.isEmpty() && t.automationLanes.isEmpty() && t.clips.all { it.notes.isEmpty() }
        }
    }

    private fun resolveLastSessionProject(recent: List<File>): ProjectManager.LoadedProject? {
        val rawCheckpoint = ProjectManager.loadAutosaveCheckpoint(this)?.takeIf { it.trackSpecs.isNotEmpty() }
        val latestRecentFile = recent.firstOrNull()
        val latestRecent = latestRecentFile?.let { ProjectManager.loadProjectFromFile(it) }?.takeIf { it.trackSpecs.isNotEmpty() }
        return if (rawCheckpoint != null && !isBlankDefaultProject(rawCheckpoint)) {
            if (latestRecent != null && (latestRecentFile?.lastModified() ?: 0L) > ProjectManager.autosaveLastModified(this) + 1000L) {
                latestRecent
            } else {
                rawCheckpoint
            }
        } else {
            latestRecent ?: rawCheckpoint
        }
    }

    private fun showStartupProjectDialog(isInitialLaunch: Boolean = false) {
        if (isInitialLaunch) startupChoicePending = true
        val recent = ProjectManager.listRecentProjects(this)
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(40, 24, 40, 16)
        }
        layout.addView(TextView(this).apply {
            text = "Welcome to Dove DAW"
            textSize = 18f
            setTextColor(Color.parseColor("#38BDF8"))
            setPadding(0, 0, 0, 16)
        })

        val dlg = AlertDialog.Builder(this)
            .setView(layout)
            .setCancelable(true)
            .create()

        dlg.setOnCancelListener {
            startupChoicePending = false
        }

        layout.addView(styledDialogBtn("New Project (Grand + Synth + Drums)", "#0284C7") {
            startupChoicePending = false
            if (!isInitialLaunch) {
                loadStarterTemplate()
                pianoRoll.rangeStartStep = arrangementView.rangeStartStep
                pianoRoll.rangeEndStep = arrangementView.rangeEndStep
                AudioEngine.nativeSetLoop(
                    true,
                    arrangementView.rangeStartStep * 0.25,
                    arrangementView.rangeEndStep * 0.25
                )
            }
            dlg.dismiss()
        })
        layout.addView(styledDialogBtn("New Empty Project", "#1E293B") {
            startupChoicePending = false
            loadEmptyProject()
            dlg.dismiss()
        })
        val lastSession = resolveLastSessionProject(recent)
        if (lastSession != null) {
            layout.addView(styledDialogBtn("Continue Last Session (${lastSession.name})", "#0F766E") {
                startupChoicePending = false
                val safeFile = "${lastSession.name.replace(Regex("[^a-zA-Z0-9_-]"), "_").ifBlank { "Untitled" }}.dove"
                val exists = File(ProjectManager.getProjectsDir(this), safeFile).exists()
                applyLoadedProject(lastSession, fromSavedFile = exists)
                dlg.dismiss()
            })
        }
        layout.addView(styledDialogBtn("Open Project from Folder...", "#1E293B") {
            startupChoicePending = false
            dlg.dismiss()
            showOpenProjectDialog()
        })

        if (recent.isNotEmpty()) {
            layout.addView(TextView(this).apply {
                text = "Recent Projects"
                textSize = 13f
                setTextColor(Color.parseColor("#F59E0B"))
                setPadding(0, 16, 0, 8)
            })
            for (f in recent.take(5)) {
                layout.addView(styledDialogBtn(f.nameWithoutExtension, "#171E2B") {
                    startupChoicePending = false
                    ProjectManager.loadProjectFromFile(f)?.let {
                        applyLoadedProject(it)
                    }
                    dlg.dismiss()
                })
            }
        }
        dlg.show()
        dlg.window?.setBackgroundDrawable(pillDrawable("#131822", "#334155", 16f))
    }

    private fun showOpenProjectDialog() {
        val projectsDir = ProjectManager.getProjectsDir(this)
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(36, 24, 36, 20)
        }
        layout.addView(TextView(this).apply {
            text = "Open Dove Project"
            textSize = 18f
            setTextColor(Color.parseColor("#38BDF8"))
            setPadding(0, 0, 0, 4)
        })
        layout.addView(TextView(this).apply {
            text = projectsDir.absolutePath
            textSize = 11f
            setTextColor(Color.parseColor("#94A3B8"))
            setPadding(0, 0, 0, 12)
        })

        val dlg = AlertDialog.Builder(this)
            .setView(layout)
            .setCancelable(true)
            .create()

        val listContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault())

        fun refreshProjectRows() {
            listContainer.removeAllViews()
            val files = ProjectManager.listRecentProjects(this)
            if (files.isEmpty()) {
                listContainer.addView(TextView(this).apply {
                    text = "No saved .dove projects found in this folder yet."
                    textSize = 13f
                    setTextColor(Color.parseColor("#94A3B8"))
                    setPadding(8, 16, 8, 16)
                })
                return
            }
            for (f in files) {
                val kb = (f.length() / 1024L).coerceAtLeast(1L)
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    setPadding(12, 10, 12, 10)
                    background = pillDrawable("#171E2B", "#283244", 10f)
                }
                val info = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                }
                info.addView(TextView(this).apply {
                    text = f.nameWithoutExtension
                    textSize = 14f
                    setTextColor(Color.WHITE)
                })
                info.addView(TextView(this).apply {
                    text = "${f.name}  •  ${fmt.format(Date(f.lastModified()))}  •  ${kb} KB"
                    textSize = 11f
                    setTextColor(Color.parseColor("#94A3B8"))
                })
                row.addView(info)
                row.addView(Button(this).apply {
                    text = "Open"
                    textSize = 11f
                    setTextColor(Color.WHITE)
                    setBackgroundColor(Color.parseColor("#0284C7"))
                    setOnClickListener {
                        val loaded = ProjectManager.loadProjectFromFile(f)
                        if (loaded != null) {
                            applyLoadedProject(loaded)
                            dlg.dismiss()
                        } else {
                            Toast.makeText(this@MainActivity, "Failed to read ${f.name}", Toast.LENGTH_SHORT).show()
                        }
                    }
                }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, 68).apply { marginStart = 8 })
                row.addView(Button(this).apply {
                    text = "Del"
                    textSize = 11f
                    setTextColor(Color.WHITE)
                    setBackgroundColor(Color.parseColor("#7F1D1D"))
                    setOnClickListener {
                        f.delete()
                        refreshProjectRows()
                    }
                }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, 68).apply { marginStart = 6 })

                listContainer.addView(row, LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = 8 })
            }
        }
        refreshProjectRows()

        val scroll = ScrollView(this).apply {
            addView(listContainer)
        }
        layout.addView(scroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 460))

        layout.addView(styledDialogBtn("Browse Device Storage...", "#1E293B") {
            dlg.dismiss()
            projectFilePicker.launch(arrayOf("*/*"))
        })
        dlg.show()
        dlg.window?.setBackgroundDrawable(pillDrawable("#131822", "#334155", 16f))
    }

    private fun styledDialogBtn(label: String, hex: String, onClick: () -> Unit): Button {
        return Button(this).apply {
            text = label
            setTextColor(Color.WHITE)
            setBackgroundColor(Color.parseColor(hex))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = 8 }
            setOnClickListener { onClick() }
        }
    }

    private fun captureCurrentSnapshot(): String {
        return ProjectManager.serializeProjectJson(
            name = currentProjectName,
            bpm = bpm,
            tracks = tracks,
            rangeStartStep = arrangementView.rangeStartStep,
            rangeEndStep = arrangementView.rangeEndStep,
            selectedTrackIdx = selectedTrackIdx,
            selectedClipId = selectedClipId,
            masterVolume = masterVolume,
            masterPan = masterPan,
            masterFxSlots = masterFxSlots,
            masterFxEnabled = masterFxEnabled,
            masterFxParams = masterFxParams
        )
    }

    private fun pushUndoSnapshot() {
        if (isRestoringState) return
        val snap = captureCurrentSnapshot()
        if (undoStack.lastOrNull() == snap) return
        if (undoStack.size >= 40) undoStack.removeFirst()
        undoStack.addLast(snap)
        redoStack.clear()
        updateUndoRedoUi()
        scheduleAutoSave(250L)
    }

    private fun performUndo() {
        if (undoStack.isEmpty()) return
        val cur = captureCurrentSnapshot()
        redoStack.addLast(cur)
        val prev = undoStack.removeLast()
        restoreSnapshot(prev)
        updateUndoRedoUi()
        triggerAutosave()
    }

    private fun performRedo() {
        if (redoStack.isEmpty()) return
        val cur = captureCurrentSnapshot()
        undoStack.addLast(cur)
        val next = redoStack.removeLast()
        restoreSnapshot(next)
        updateUndoRedoUi()
        triggerAutosave()
    }

    private fun updateUndoRedoUi() {
        if (!::btnUndo.isInitialized || !::btnRedo.isInitialized) return
        btnUndo.isEnabled = undoStack.isNotEmpty()
        btnUndo.setTextColor(Color.parseColor(if (undoStack.isNotEmpty()) "#38BDF8" else "#64748B"))
        btnRedo.isEnabled = redoStack.isNotEmpty()
        btnRedo.setTextColor(Color.parseColor(if (redoStack.isNotEmpty()) "#38BDF8" else "#64748B"))
    }

    private fun copySynthState(src: SynthState, dst: SynthState) {
        dst.presetName = src.presetName
        dst.osc1Enabled = src.osc1Enabled; dst.osc1Wave = src.osc1Wave; dst.osc1Level = src.osc1Level; dst.osc1Coarse = src.osc1Coarse; dst.osc1Detune = src.osc1Detune; dst.osc1Noise = src.osc1Noise
        dst.osc2Enabled = src.osc2Enabled; dst.osc2Wave = src.osc2Wave; dst.osc2Level = src.osc2Level; dst.osc2Coarse = src.osc2Coarse; dst.osc2Detune = src.osc2Detune; dst.osc2Noise = src.osc2Noise
        dst.subEnabled = src.subEnabled; dst.subLevel = src.subLevel; dst.noiseEnabled = src.noiseEnabled; dst.noiseLevel = src.noiseLevel; dst.fmAmount = src.fmAmount
        dst.filterModel = src.filterModel; dst.cutoff = src.cutoff; dst.resonance = src.resonance; dst.filterDrive = src.filterDrive
        dst.volAttack = src.volAttack; dst.volDecay = src.volDecay; dst.volSustain = src.volSustain; dst.volRelease = src.volRelease
        dst.modAttack = src.modAttack; dst.modDecay = src.modDecay; dst.modSustain = src.modSustain; dst.modRelease = src.modRelease
        dst.lfo1Enabled = src.lfo1Enabled; dst.lfo1Wave = src.lfo1Wave; dst.lfo1Rate = src.lfo1Rate
        dst.lfo1Amount = src.lfo1Amount; dst.lfo1Sync = src.lfo1Sync; dst.lfo1SyncRateIdx = src.lfo1SyncRateIdx
        dst.lfo2Enabled = src.lfo2Enabled; dst.lfo2Wave = src.lfo2Wave; dst.lfo2Rate = src.lfo2Rate
        dst.lfo2Amount = src.lfo2Amount; dst.lfo2Sync = src.lfo2Sync; dst.lfo2SyncRateIdx = src.lfo2SyncRateIdx
        dst.arpEnabled = src.arpEnabled; dst.arpMode = src.arpMode; dst.arpRateIdx = src.arpRateIdx; dst.arpOctaves = src.arpOctaves; dst.arpGate = src.arpGate
        for (k in 0 until 8) {
            dst.modSources[k] = src.modSources[k]
            dst.modTargets[k] = src.modTargets[k]
            dst.modAmounts[k] = src.modAmounts[k]
        }
        for (sl in 0 until 3) {
            dst.synthFxSlots[sl] = src.synthFxSlots[sl]
            dst.synthFxEnabled[sl] = src.synthFxEnabled[sl]
            for (p in 0 until 8) dst.synthFxParams[sl][p] = src.synthFxParams[sl][p]
        }
    }

    private fun restoreSnapshot(jsonStr: String) {
        val proj = ProjectManager.parseProjectJson(jsonStr) ?: return
        isRestoringState = true
        try {
            applyProjectInternal(proj, preserveExistingTracks = true, silent = true, preservePianoViewport = true)
        } finally {
            isRestoringState = false
        }
    }

    private fun applyLoadedProject(proj: ProjectManager.LoadedProject, fromSavedFile: Boolean = true) {
        startupChoicePending = false
        isRestoringState = true
        try {
            undoStack.clear()
            redoStack.clear()
            hasExistingProject = fromSavedFile
            applyProjectInternal(proj, preserveExistingTracks = false, silent = false, preservePianoViewport = false)
            updateUndoRedoUi()
        } finally {
            isRestoringState = false
        }
        triggerAutosave()
    }

    private fun applyProjectInternal(
        proj: ProjectManager.LoadedProject,
        preserveExistingTracks: Boolean,
        silent: Boolean,
        preservePianoViewport: Boolean = false
    ) {
        val existingByIdx = if (preserveExistingTracks) tracks.associateBy { it.index }.toMutableMap() else mutableMapOf()
        if (preserveExistingTracks) {
            val keepIndices = proj.trackSpecs.mapNotNull { spec ->
                val cur = existingByIdx[spec.engineIdx]
                if (cur != null && cur.catalogItem.id == spec.instrumentId) cur.index else null
            }.toSet()
            for (old in tracks) {
                if (old.index !in keepIndices) {
                    AudioEngine.nativeSetTrackActive(old.index, false)
                }
            }
            tracks.clear()
        } else {
            clearAllTracks()
        }

        currentProjectName = proj.name
        bpm = proj.bpm
        AudioEngine.nativeSetBpm(bpm)
        findViewById<TextView>(R.id.txtBpm).text = "${bpm.toInt()} BPM"

        masterVolume = proj.masterVolume
        masterPan = proj.masterPan.coerceIn(-1f, 1f)
        AudioEngine.nativeSetMasterVolume(masterVolume)
        AudioEngine.nativeSetMasterPan(masterPan)
        for (sl in 0 until 8) {
            masterFxSlots[sl] = DawFx.NONE
            masterFxEnabled[sl] = true
            AudioEngine.nativeSetMasterFxSlot(sl, 0, false)
        }
        for ((sl, fxId, params) in proj.masterFx) {
            val fx = DawFx.values().firstOrNull { it.id == fxId } ?: continue
            val enabled = proj.masterFxEnabled[sl] ?: true
            masterFxSlots[sl] = fx
            masterFxEnabled[sl] = enabled
            masterFxParams[sl] = params.copyOf()
            AudioEngine.nativeSetMasterFxSlot(sl, fx.id, enabled)
            for (p in 0 until 8) AudioEngine.nativeSetMasterFxParam(sl, p, params[p])
        }

        for (spec in proj.trackSpecs) {
            val item = InstrumentCatalog.items.firstOrNull { it.id == spec.instrumentId }
                ?: InstrumentCatalog.items[0]
            val reused = existingByIdx[spec.engineIdx]?.takeIf { it.catalogItem.id == item.id }
            val t = if (reused != null) {
                tracks.add(reused)
                AudioEngine.nativeSetTrackActive(reused.index, true)
                reused
            } else {
                addTrackFromCatalog(item, autoSelect = false, recordUndo = false)
                tracks.lastOrNull() ?: continue
            }
            t.name = spec.name
            t.volume = spec.volume
            t.pan = spec.pan
            t.mute = spec.mute
            t.solo = spec.solo
            t.samplerAttack = spec.sA
            t.samplerDecay = spec.sD
            t.samplerSustain = spec.sS
            t.samplerRelease = spec.sR
            t.activeAutoParam = spec.activeAutoParam
            t.automationLanes.clear()
            for ((pid, lane) in spec.automationLanes) {
                t.automationLanes[pid] = lane.toMutableMap()
            }
            t.clips.clear()
            for (c in spec.clips) {
                t.clips.add(DawClip(c.id, c.startStep, c.lengthSteps, c.notes.toMutableSet(), c.noteLengths.toMutableMap(), c.muted, c.mutedNotes.toMutableSet()))
            }
            AudioEngine.nativeSetTrackVolume(t.index, t.volume)
            AudioEngine.nativeSetTrackPan(t.index, t.pan)
            AudioEngine.nativeSetTrackMute(t.index, t.mute)
            AudioEngine.nativeSetTrackSolo(t.index, t.solo)
            AudioEngine.nativeSetSamplerAdsr(t.index, t.samplerAttack, t.samplerDecay, t.samplerSustain, t.samplerRelease)
            AudioEngine.nativeSetTrackSustainLoop(t.index, t.catalogItem.sustainLoop)
            if (item.engineType == DawEngineType.POLYSYNTH) {
                if (spec.synthState != null) {
                    copySynthState(spec.synthState, t.synth)
                    SynthPresets.syncSynthToEngine(t)
                    t.sampleStatus = t.synth.presetName
                } else if (spec.presetName.isNotBlank()) {
                    SynthPresets.all.firstOrNull { it.name == spec.presetName }?.let {
                        SynthPresets.applyPreset(t, it)
                    }
                }
            }
            for (sl in 0 until 8) {
                t.fxSlots[sl] = DawFx.NONE
                t.fxEnabled[sl] = true
                AudioEngine.nativeSetFxSlot(t.index, sl, 0, false)
            }
            for ((slot, fxId, params) in spec.fx) {
                val fx = DawFx.values().firstOrNull { it.id == fxId } ?: continue
                val enabled = spec.fxEnabled[slot] ?: true
                t.fxSlots[slot] = fx
                t.fxEnabled[slot] = enabled
                t.fxParams[slot] = params.copyOf()
                AudioEngine.nativeSetFxSlot(t.index, slot, fx.id, enabled)
                for (p in 0 until 8) {
                    AudioEngine.nativeSetFxParam(t.index, slot, p, params[p])
                }
            }
            syncTrackToEngine(t)
        }
        if (tracks.isEmpty()) loadStarterTemplate()
        arrangementView.rangeStartStep = proj.rangeStartStep.coerceAtLeast(0)
        arrangementView.rangeEndStep = proj.rangeEndStep.coerceAtLeast(arrangementView.rangeStartStep + 4)
        pianoRoll.rangeStartStep = arrangementView.rangeStartStep
        pianoRoll.rangeEndStep = arrangementView.rangeEndStep
        AudioEngine.nativeSetLoop(true, arrangementView.rangeStartStep * 0.25, arrangementView.rangeEndStep * 0.25)
        selectedClipId = proj.selectedClipId
        selectTrackByListPos(proj.selectedTrackIdx.coerceIn(0, (tracks.size - 1).coerceAtLeast(0)), preservePianoViewport)
        updateTransportTime(arrangementView.playheadBeat)
        arrangementView.invalidate()
        pianoRoll.invalidate()
        if (!silent) Toast.makeText(this, "Loaded ${proj.name}", Toast.LENGTH_SHORT).show()
    }

    private fun saveCurrentProjectDirect() {
        val file = ProjectManager.saveProject(
            context = this,
            name = currentProjectName,
            bpm = bpm,
            tracks = tracks,
            rangeStartStep = arrangementView.rangeStartStep,
            rangeEndStep = arrangementView.rangeEndStep,
            selectedTrackIdx = selectedTrackIdx,
            selectedClipId = selectedClipId,
            masterVolume = masterVolume,
            masterPan = masterPan,
            masterFxSlots = masterFxSlots,
            masterFxEnabled = masterFxEnabled,
            masterFxParams = masterFxParams
        )
        hasExistingProject = true
        triggerAutosave()
        Toast.makeText(this, "Saved: ${file.name}", Toast.LENGTH_SHORT).show()
    }

    private fun showHelpDialog() {
        val outer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(36, 24, 36, 16)
        }
        outer.addView(TextView(this).apply {
            text = "Dove DAW — Controls & Usage Guide"
            textSize = 18f
            setTextColor(Color.parseColor("#38BDF8"))
            setPadding(0, 0, 0, 12)
        })

        val scroll = ScrollView(this)
        val content = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        fun addSection(title: String, lines: List<String>) {
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(16, 12, 16, 12)
                background = pillDrawable("#171E2B", "#283244", 10f)
            }
            card.addView(TextView(this).apply {
                text = title
                textSize = 14f
                setTextColor(Color.parseColor("#F59E0B"))
                setPadding(0, 0, 0, 6)
            })
            for (line in lines) {
                card.addView(TextView(this).apply {
                    text = "• $line"
                    textSize = 12.5f
                    setTextColor(Color.parseColor("#E2E8F0"))
                    setPadding(0, 2, 0, 4)
                })
            }
            content.addView(card, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = 10 })
        }

        addSection("Timer Ruler (Track View & Piano Roll)", listOf(
            "Tap anywhere on the timer bar to move the playhead to that position.",
            "Drag the S (Start) or E (End) flag to move loop range markers.",
            "Bar numbers (1, 2, 3...) scale cleanly as you zoom in or out."
        ))

        addSection("Track View (Arrangement)", listOf(
            "Single tap a clip: select it (clears previous selection; tap again to deselect).",
            "Double tap an unselected clip: multi-select multiple clips. Double tap a selected clip (or triple tap any clip): open that clip in Piano Roll.",
            "Double tap empty space: clear selection.",
            "One-finger drag on empty space pans/moves Track View; enable the ▭ Select icon next to Undo/Redo to drag-draw a selection rectangle instead.",
            "Long-tap a clip: Open in Piano Roll, Quantize MIDI, Split Clip Here, Merge Adjacent Clips, Copy, Cut, Duplicate, Delete, or Clear Selection.",
            "Long-tap empty space: Create New Clip, Paste Clips, Duplicate Track, or Set Start/End.",
            "Drag selected clip body to move all selected clips; drag start/end handles to resize.",
            "Two-finger drag also pans; pinch or tap − / + buttons to zoom in and out.",
            "Use the Grid & Use Snap / No Snap selectors to toggle grid snapping."
        ))

        addSection("Piano Roll & Automation", listOf(
            "Single tap empty grid: insert a note at the selected Grid size and preview it.",
            "Single tap a note: select it (clears previous selection; tap again to deselect).",
            "Double tap an unselected note: multi-select multiple notes. Double tap a selected note: delete that note.",
            "Double tap empty grid: clear note selection.",
            "One-finger drag on empty grid pans Piano Roll (or draws a selection rectangle when ▭ Select is active); tap left piano keys to preview pitch.",
            "In Automation mode, drag to scroll/navigate by default; toggle the Pencil icon next to Auto to draw smooth S-curves, drag nodes, or tap a node to delete it.",
            "Long-tap grid or notes: Copy Selected, Cut Selected, Duplicate Selected, Paste Notes, Delete Selected, Select All in Clip, or Clear Selection.",
            "Drag selected note body to move all selected notes; drag left/right edges to resize start or length.",
            "Two-finger drag also pans; pinch or tap − / + buttons to zoom horizontally; tap Notes / Auto to draw Parameter Automation."
        ))

        addSection("Browser, Mixer, Synth VST & FX", listOf(
            "Tap + or drag an Instrument/FX from the left Browser onto tracks (or MASTER BUS for master FX).",
            "Open the Mixer tab next to Track FX for a horizontal mixing console with dB faders, Pan sliders, Mute/Solo, and FX shortcuts.",
            "In Mixer view, tap any track or Master dB volume readout or Pan value to type an exact value in a pop-up.",
            "Drag the ☰ icon on track cards or FX slots (or tap ↑/↓ on FX cards) to reorder tracks and effects.",
            "Drag knobs or track sliders to adjust values; double-tap any volume, pan, or synth/FX knob to reset it to default.",
            "Long-tap a knob or track slider (without moving) to assign Modulation or Automation.",
            "PolySynth Oscillators, LFO 1/2, and FX slots support individual ON/OFF toggles, plus Amount & 4 .. 1/32 sync rates.",
            "Echo, Chorus, Flanger, and Arpeggiator support Sync ON/OFF and 4 .. 1/32 tempo divisions."
        ))

        addSection("Transport, Undo & Projects", listOf(
            "Undo (↶) / Redo (↷) steps backward or forward across track, clip, note, synth, FX, and automation edits.",
            "Tap Play + Rec to record live from the bottom keyboard or USB/Bluetooth MIDI (bars extend dynamically as you play).",
            "Every change saves automatically to your current session (and directly to your .dove file once saved or opened).",
            "Save Project saves immediately to the current project file; Save As... asks for a new project name; Open Project... loads from Dove's folder."
        ))

        scroll.addView(content)
        outer.addView(scroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 520))

        showThemedDialog(
            AlertDialog.Builder(this)
                .setView(outer)
                .setPositiveButton("Close", null)
        )
    }

    private fun showSaveAsDialog() {
        val input = EditText(this).apply {
            setText(currentProjectName)
            setTextColor(Color.WHITE)
            setHintTextColor(Color.parseColor("#64748B"))
        }
        showThemedDialog(
            AlertDialog.Builder(this)
                .setTitle("Save Dove Project As")
                .setView(input)
                .setPositiveButton("Save") { _, _ ->
                    currentProjectName = input.text.toString().ifBlank { "Untitled" }
                    saveCurrentProjectDirect()
                }
                .setNegativeButton("Cancel", null)
        )
    }

    private fun showExportDialog() {
        val scroll = ScrollView(this)
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(40, 24, 40, 16)
        }
        scroll.addView(box)

        val nameInput = EditText(this).apply {
            setText("${currentProjectName}_mix")
            hint = "Output filename"
            setTextColor(Color.WHITE)
            setHintTextColor(Color.parseColor("#64748B"))
        }

        val formats = ExportFormat.values().toList()
        val fmtSpin = Spinner(this).apply {
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, formats.map { it.label })
            setSelection(0)
        }

        val trackOptions = mutableListOf("All Tracks (Master Mix)")
        val trackIndices = mutableListOf(-1)
        tracks.forEachIndexed { idx, t ->
            trackOptions.add("Track ${idx + 1}: ${t.name}")
            trackIndices.add(t.index)
        }
        val trackSpin = Spinner(this).apply {
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, trackOptions)
            setSelection(0)
        }

        val selStartBar = (arrangementView.rangeStartStep / 16) + 1
        val selEndBar = ((arrangementView.rangeEndStep + 15) / 16) + 1
        val rangeOptions = listOf(
            "Track View Selection (Bar $selStartBar – Bar $selEndBar)",
            "1 Bar (Bar 1 – Bar 2)",
            "2 Bars (Bar 1 – Bar 3)",
            "4 Bars (Bar 1 – Bar 5)",
            "8 Bars (Bar 1 – Bar 9)",
            "Custom Start / End Bars..."
        )
        val rangeSpin = Spinner(this).apply {
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, rangeOptions)
            setSelection(0)
        }
        val customRangeRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            visibility = View.GONE
            setPadding(0, 8, 0, 0)
        }
        val startBarEdit = EditText(this).apply {
            setText(selStartBar.toString())
            inputType = android.text.InputType.TYPE_CLASS_NUMBER
            setTextColor(Color.WHITE)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val endBarEdit = EditText(this).apply {
            setText(selEndBar.toString())
            inputType = android.text.InputType.TYPE_CLASS_NUMBER
            setTextColor(Color.WHITE)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        customRangeRow.addView(TextView(this).apply { text = "Start Bar "; setTextColor(Color.parseColor("#38BDF8")) })
        customRangeRow.addView(startBarEdit)
        customRangeRow.addView(TextView(this).apply { text = "  End Bar "; setTextColor(Color.parseColor("#F59E0B")) })
        customRangeRow.addView(endBarEdit)

        rangeSpin.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) {
                customRangeRow.visibility = if (pos == 5) View.VISIBLE else View.GONE
            }
            override fun onNothingSelected(p: AdapterView<*>?) {}
        }

        val srOptions = listOf("44100 Hz", "48000 Hz", "96000 Hz")
        val srValues = listOf(44100, 48000, 96000)
        val srSpin = Spinner(this).apply {
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, srOptions)
            setSelection(1)
        }

        box.addView(TextView(this).apply { text = "File Name"; setTextColor(Color.parseColor("#CBD5E1")) })
        box.addView(nameInput)
        box.addView(TextView(this).apply { text = "Export Format"; setTextColor(Color.parseColor("#CBD5E1")); setPadding(0, 12, 0, 0) })
        box.addView(fmtSpin)
        box.addView(TextView(this).apply { text = "Tracks to Export"; setTextColor(Color.parseColor("#CBD5E1")); setPadding(0, 12, 0, 0) })
        box.addView(trackSpin)
        box.addView(TextView(this).apply { text = "Selection / Time Range"; setTextColor(Color.parseColor("#CBD5E1")); setPadding(0, 12, 0, 0) })
        box.addView(rangeSpin)
        box.addView(customRangeRow)
        box.addView(TextView(this).apply { text = "Sample Rate"; setTextColor(Color.parseColor("#CBD5E1")); setPadding(0, 12, 0, 0) })
        box.addView(srSpin)

        showThemedDialog(
            AlertDialog.Builder(this)
                .setTitle("Export Mix / Stems / MIDI")
                .setView(scroll)
                .setPositiveButton("Browse & Save...") { _, _ ->
                    val sr = srValues[srSpin.selectedItemPosition]
                    val fmt = formats[fmtSpin.selectedItemPosition]
                    val isoIdx = trackIndices[trackSpin.selectedItemPosition]
                    val (expStartStep, expEndStep) = when (rangeSpin.selectedItemPosition) {
                        0 -> arrangementView.rangeStartStep to arrangementView.rangeEndStep
                        1 -> 0 to 16
                        2 -> 0 to 32
                        3 -> 0 to 64
                        4 -> 0 to 128
                        else -> {
                            val sb = (startBarEdit.text.toString().toIntOrNull() ?: 1).coerceAtLeast(1)
                            val eb = (endBarEdit.text.toString().toIntOrNull() ?: (sb + 4)).coerceAtLeast(sb + 1)
                            ((sb - 1) * 16) to ((eb - 1) * 16)
                        }
                    }
                    val safeName = nameInput.text.toString()
                        .replace(Regex("[^a-zA-Z0-9._-]"), "_")
                        .ifBlank { "DoveMix" }
                        .removeSuffix(".${fmt.ext}")
                    pendingExportSpec = PendingExportSpec(
                        fileName = safeName,
                        sampleRate = sr,
                        format = fmt,
                        startStep = expStartStep,
                        endStep = expEndStep,
                        isolatedTrackIdx = isoIdx,
                        tracksSnapshot = tracks.toList()
                    )
                    val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                        addCategory(Intent.CATEGORY_OPENABLE)
                        type = fmt.mimeType
                        putExtra(Intent.EXTRA_TITLE, "$safeName.${fmt.ext}")
                    }
                    exportFilePicker.launch(intent)
                }
                .setNegativeButton("Cancel", null)
        )
    }

    private fun startExportWithProgress(destUri: Uri, spec: PendingExportSpec) {
        if (isPlaying) {
            isPlaying = false
            arrangementView.followPlayhead = false
            pianoRoll.followPlayhead = false
            AudioEngine.nativeSetPlaying(false)
            findViewById<ImageButton>(R.id.btnPlay).setImageResource(R.drawable.ic_play)
        }
        // Ensure all track parameters, synth patches, FX, and clip MIDI events are freshly synced before offline render
        AudioEngine.nativeSetBpm(bpm)
        AudioEngine.nativeSetMasterVolume(masterVolume)
        AudioEngine.nativeSetMasterPan(masterPan)
        for (t in spec.tracksSnapshot) {
            AudioEngine.nativeSetTrackActive(t.index, true)
            AudioEngine.nativeSetTrackInstrument(t.index, t.catalogItem.engineType.id)
            AudioEngine.nativeSetTrackVolume(t.index, t.volume)
            AudioEngine.nativeSetTrackPan(t.index, t.pan)
            AudioEngine.nativeSetTrackMute(t.index, t.mute)
            AudioEngine.nativeSetTrackSolo(t.index, t.solo)
            if (t.catalogItem.engineType == DawEngineType.POLYSYNTH) {
                SynthPresets.syncSynthToEngine(t)
            }
            syncTrackToEngine(t)
        }

        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(44, 28, 44, 24)
        }
        val statusLbl = TextView(this).apply {
            text = "Preparing ${spec.format.label}..."
            textSize = 14f
            setTextColor(Color.WHITE)
            setPadding(0, 0, 0, 14)
        }
        val bar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            progress = 0
            isIndeterminate = false
        }
        val pctLbl = TextView(this).apply {
            text = "0%"
            textSize = 12f
            setTextColor(Color.parseColor("#38BDF8"))
            setPadding(0, 10, 0, 0)
        }
        box.addView(statusLbl)
        box.addView(bar)
        box.addView(pctLbl)

        val dlg = showThemedDialog(
            AlertDialog.Builder(this)
                .setTitle("Exporting ${spec.fileName}.${spec.format.ext}")
                .setView(box)
        )
        dlg.setCancelable(false)
        dlg.setCanceledOnTouchOutside(false)

        var exportDone = false
        var stageOverride = false
        val poller = object : Runnable {
            override fun run() {
                if (exportDone) return
                if (!stageOverride && spec.format != ExportFormat.MIDI) {
                    val p = AudioEngine.nativeGetExportProgress().coerceIn(0, 70)
                    bar.progress = p
                    pctLbl.text = "$p%"
                    statusLbl.text = "Rendering audio... $p%"
                }
                uiHandler.postDelayed(this, 80)
            }
        }
        uiHandler.post(poller)

        thread {
            val tmpFile = File(cacheDir, "dove_export_${System.currentTimeMillis()}.${spec.format.ext}")
            var errMsg: String? = null
            try {
                ProjectManager.exportAudioToFile(
                    outFile = tmpFile,
                    bpm = bpm,
                    sampleRate = spec.sampleRate,
                    format = spec.format,
                    startStep = spec.startStep,
                    endStep = spec.endStep,
                    isolatedTrackEngineIdx = spec.isolatedTrackIdx,
                    tracksForMidi = spec.tracksSnapshot
                ) { pct, msg ->
                    if (pct >= 72) stageOverride = true
                    runOnUiThread {
                        if (!exportDone) {
                            bar.progress = pct.coerceIn(0, 100)
                            pctLbl.text = "${bar.progress}%"
                            statusLbl.text = msg
                        }
                    }
                }

                runOnUiThread {
                    if (!exportDone) {
                        bar.progress = 95
                        pctLbl.text = "95%"
                        statusLbl.text = "Saving to chosen folder..."
                    }
                }
                contentResolver.openOutputStream(destUri)?.use { out ->
                    tmpFile.inputStream().use { inp -> inp.copyTo(out) }
                } ?: throw IllegalStateException("Could not open destination file")
            } catch (ex: Exception) {
                errMsg = ex.message ?: "Export failed"
            } finally {
                tmpFile.delete()
            }

            runOnUiThread {
                exportDone = true
                uiHandler.removeCallbacks(poller)
                // Restore track mixer/synth values in case song automation ran during offline render
                AudioEngine.nativeSetMasterVolume(masterVolume)
                AudioEngine.nativeSetMasterPan(masterPan)
                for (t in tracks) {
                    AudioEngine.nativeSetTrackVolume(t.index, t.volume)
                    AudioEngine.nativeSetTrackPan(t.index, t.pan)
                    if (t.catalogItem.engineType == DawEngineType.POLYSYNTH) {
                        SynthPresets.syncSynthToEngine(t)
                    }
                }
                if (errMsg == null) {
                    bar.progress = 100
                    pctLbl.text = "100%"
                    statusLbl.text = "Export complete!"
                }
                if (dlg.isShowing) dlg.dismiss()
                if (errMsg == null) {
                    val disp = androidx.documentfile.provider.DocumentFile.fromSingleUri(this, destUri)?.name
                        ?: "${spec.fileName}.${spec.format.ext}"
                    Toast.makeText(this, "Exported: $disp", Toast.LENGTH_LONG).show()
                } else {
                    Toast.makeText(this, "Export failed: $errMsg", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun findPianoInsFile(): File? {
        val candidates = listOfNotNull(
            getExternalFilesDir(null)?.let { File(it, "PianoOne_SampleSet/Piano1.ins") },
            getExternalFilesDir(null)?.let { File(it, "samples/piano/Piano1.ins") },
            File(filesDir, "PianoOne_SampleSet/Piano1.ins"),
            File("/sdcard/Music/PianoOne_SampleSet/Piano1.ins")
        )
        return candidates.firstOrNull { it.exists() && it.canRead() }
    }

    private fun autoLoadGrandPiano() {
        val pianoTrack = tracks.firstOrNull { it.catalogItem.engineType == DawEngineType.GRAND } ?: return
        val insFile = findPianoInsFile() ?: return
        pianoTrack.sampleStatus = "Loading Piano1.ins..."
        rebuildTrackList()
        thread {
            val res = SampleLoader.loadInsFromFile(pianoTrack.index, insFile)
            runOnUiThread {
                pianoTrack.sampleStatus = res.message
                rebuildTrackList()
                if (instrumentScroll.visibility == View.VISIBLE) rebuildInstrumentPanel()
            }
        }
    }

    private fun recordNoteOnToTrack(t: DawTrackState, note: Int) {
        val beat = AudioEngine.nativeGetPlayheadBeat().coerceAtLeast(0.0)
        val globalStep = (beat / 0.25).toInt().coerceAtLeast(0)
        var createdOrChosenClipId: Long? = null
        synchronized(activeRecNotes) {
            var targetClip = currentRecClipId?.let { id -> t.clips.firstOrNull { it.id == id } }
            if (targetClip == null) {
                targetClip = t.clips.firstOrNull { globalStep >= it.startStep && globalStep < it.startStep + it.lengthSteps }
                    ?: DawClip(System.nanoTime(), (globalStep / 16) * 16, 16).also { t.clips.add(it) }
                currentRecClipId = targetClip.id
                createdOrChosenClipId = targetClip.id
            }
            if (globalStep < targetClip.startStep) {
                val shift = targetClip.startStep - globalStep
                val shiftedNotes = mutableSetOf<Pair<Int, Int>>()
                val shiftedLens = mutableMapOf<Pair<Int, Int>, Int>()
                val shiftedMuted = mutableSetOf<Pair<Int, Int>>()
                for (k in targetClip.notes) {
                    val nk = Pair(k.first + shift, k.second)
                    shiftedNotes.add(nk)
                    shiftedLens[nk] = targetClip.noteLengths[k] ?: 1
                    if (k in targetClip.mutedNotes) shiftedMuted.add(nk)
                }
                targetClip.notes.clear(); targetClip.notes.addAll(shiftedNotes)
                targetClip.noteLengths.clear(); targetClip.noteLengths.putAll(shiftedLens)
                targetClip.mutedNotes.clear(); targetClip.mutedNotes.addAll(shiftedMuted)
                targetClip.startStep = globalStep
                targetClip.lengthSteps += shift
            }
            val relStep = (globalStep - targetClip.startStep).coerceAtLeast(0)
            val neededLen = ((relStep + 1 + 15) / 16) * 16
            if (neededLen > targetClip.lengthSteps) targetClip.lengthSteps = neededLen
            val key = Pair(relStep, note)
            targetClip.notes.add(key)
            targetClip.noteLengths[key] = 1
            activeRecNotes[Pair(t.index, note)] = ActiveRecNote(t, targetClip, relStep, note, beat)
        }
        runOnUiThread {
            if (!recUndoPushed) {
                recUndoPushed = true
                pushUndoSnapshot()
            }
            createdOrChosenClipId?.let { cid ->
                selectedClipId = cid
                arrangementView.setSingleClipSelection(cid)
            }
            pianoRoll.invalidate()
            arrangementView.tracks = tracks.toList()
        }
    }

    private fun recordNoteOffToTrack(t: DawTrackState, note: Int) {
        val rec = synchronized(activeRecNotes) {
            val cur = activeRecNotes[Pair(t.index, note)] ?: return
            if (sustainPedalDown) {
                cur.keyReleasedOnPedal = true
                return
            }
            activeRecNotes.remove(Pair(t.index, note))
            cur
        }
        val curBeat = AudioEngine.nativeGetPlayheadBeat().coerceAtLeast(rec.startBeat)
        val elapsedSteps = ((curBeat - rec.startBeat) / 0.25).toInt().coerceAtLeast(1)
        synchronized(activeRecNotes) {
            rec.clip.noteLengths[Pair(rec.relStep, rec.note)] = elapsedSteps
            val neededLen = ((rec.relStep + elapsedSteps + 15) / 16) * 16
            if (neededLen > rec.clip.lengthSteps) {
                rec.clip.lengthSteps = neededLen
            }
        }
        syncTrackToEngine(rec.track)
        runOnUiThread {
            pianoRoll.invalidate()
            arrangementView.tracks = tracks.toList()
            scheduleAutoSave(250L)
        }
    }

    private fun releasePedalDeferredRecNotes(t: DawTrackState) {
        val finished = synchronized(activeRecNotes) {
            val list = activeRecNotes.entries
                .filter { it.key.first == t.index && it.value.keyReleasedOnPedal }
                .map { it.key to it.value }
            for ((k, _) in list) activeRecNotes.remove(k)
            list.map { it.second }
        }
        if (finished.isEmpty()) return
        val curBeat = AudioEngine.nativeGetPlayheadBeat()
        synchronized(activeRecNotes) {
            for (rec in finished) {
                val elapsed = ((curBeat - rec.startBeat).coerceAtLeast(0.0) / 0.25).toInt().coerceAtLeast(1)
                rec.clip.noteLengths[Pair(rec.relStep, rec.note)] = elapsed
                val neededLen = ((rec.relStep + elapsed + 15) / 16) * 16
                if (neededLen > rec.clip.lengthSteps) {
                    rec.clip.lengthSteps = neededLen
                }
            }
        }
        syncTrackToEngine(t)
        runOnUiThread {
            pianoRoll.invalidate()
            arrangementView.tracks = tracks.toList()
            scheduleAutoSave(250L)
        }
    }

    private fun finalizeAllActiveRecNotes() {
        val pending = synchronized(activeRecNotes) {
            val list = activeRecNotes.values.toList()
            activeRecNotes.clear()
            list
        }
        if (pending.isEmpty()) return
        val curBeat = AudioEngine.nativeGetPlayheadBeat()
        val touched = mutableSetOf<DawTrackState>()
        for (rec in pending) {
            val elapsed = ((curBeat - rec.startBeat).coerceAtLeast(0.0) / 0.25).toInt().coerceAtLeast(1)
            rec.clip.noteLengths[Pair(rec.relStep, rec.note)] = elapsed
            val neededLen = ((rec.relStep + elapsed + 15) / 16) * 16
            if (neededLen > rec.clip.lengthSteps) {
                rec.clip.lengthSteps = neededLen
            }
            touched.add(rec.track)
        }
        for (trk in touched) syncTrackToEngine(trk)
        pianoRoll.invalidate()
        arrangementView.tracks = tracks.toList()
        triggerAutosave()
    }

    private fun handleIncomingNote(note: Int, velocity: Int, isOn: Boolean) {
        val t = tracks.getOrNull(selectedTrackIdx) ?: return
        val status = if (isOn) 0x90 else 0x80
        AudioEngine.nativePushTrackMidi(t.index, status, note, velocity)
        if (isRecording && isPlaying) {
            if (isOn) recordNoteOnToTrack(t, note) else recordNoteOffToTrack(t, note)
        }
    }

    private fun setupTransportAndMenu() {
        val btnMenu = findViewById<Button>(R.id.btnMenu)
        val btnToggleBrowser = findViewById<Button>(R.id.btnToggleBrowser)
        val btnPlay = findViewById<ImageButton>(R.id.btnPlay)
        val btnStop = findViewById<ImageButton>(R.id.btnStop)
        val btnRec = findViewById<ImageButton>(R.id.btnRecord)
        val btnClick = findViewById<Button>(R.id.btnMetronome)
        val txtBpm = findViewById<TextView>(R.id.txtBpm)
        txtTransportTime = findViewById(R.id.txtTransportTime)
        updateTransportTime(0f)

        btnMenu.setOnClickListener { anchor ->
            val popup = PopupMenu(this, anchor)
            popup.menu.add(0, 1, 1, "New Project...")
            popup.menu.add(0, 2, 2, "Save Project")
            popup.menu.add(0, 5, 3, "Save As...")
            popup.menu.add(0, 3, 4, "Open Project...")
            popup.menu.add(0, 4, 5, "Export Audio (WAV)...")
            popup.menu.add(0, 6, 6, "Help / Controls Guide...")
            popup.menu.add(0, 7, 7, if (billingManager.isProUnlocked) "Dove Pro: Unlocked ★" else "Upgrade to Dove Pro...")
            popup.menu.add(0, 8, 8, "About, Privacy & Licenses...")
            popup.setOnMenuItemClickListener { item ->
                when (item.itemId) {
                    1 -> showStartupProjectDialog()
                    2 -> if (hasExistingProject) saveCurrentProjectDirect() else showSaveAsDialog()
                    5 -> showSaveAsDialog()
                    3 -> showOpenProjectDialog()
                    4 -> showExportDialog()
                    6 -> showHelpDialog()
                    7 -> showUpgradeProDialog()
                    8 -> showAboutAndLicensesDialog()
                }
                true
            }
            popup.show()
        }

        btnToggleBrowser.setOnClickListener {
            val visible = browserColumn.visibility == View.VISIBLE
            browserColumn.visibility = if (visible) View.GONE else View.VISIBLE
            btnToggleBrowser.text = if (visible) "▶ Browser" else "◀ Browser"
            saveWindowState()
        }

        btnPlay.setOnClickListener {
            isPlaying = !isPlaying
            if (!isPlaying && isRecording) {
                finalizeAllActiveRecNotes()
            }
            arrangementView.followPlayhead = isPlaying
            pianoRoll.followPlayhead = isPlaying
            AudioEngine.nativeSetPlaying(isPlaying)
            btnPlay.setImageResource(if (isPlaying) R.drawable.ic_pause else R.drawable.ic_play)
        }

        btnStop.setOnClickListener {
            finalizeAllActiveRecNotes()
            isPlaying = false
            isRecording = false
            arrangementView.followPlayhead = false
            pianoRoll.followPlayhead = false
            AudioEngine.nativeSetLoop(
                true,
                arrangementView.rangeStartStep * 0.25,
                arrangementView.rangeEndStep * 0.25
            )
            AudioEngine.nativeSetPlaying(false)
            AudioEngine.nativeSetRecording(false)
            AudioEngine.nativeSetPlayheadBeat(0.0)
            arrangementView.playheadBeat = 0f
            pianoRoll.playheadBeat = 0f
            updateTransportTime(0f)
            currentRecClipId = null
            btnPlay.setImageResource(R.drawable.ic_play)
            btnRec.setBackgroundColor(Color.parseColor("#1E293B"))
        }

        btnRec.setOnClickListener {
            isRecording = !isRecording
            AudioEngine.nativeSetRecording(isRecording)
            btnRec.setBackgroundColor(
                if (isRecording) Color.parseColor("#7F1D1D") else Color.parseColor("#1E293B")
            )
            if (isRecording) {
                recUndoPushed = false
                currentRecClipId = null
                AudioEngine.nativeSetLoop(false, 0.0, 0.0)
                if (!isPlaying) {
                    isPlaying = true
                    arrangementView.followPlayhead = true
                    pianoRoll.followPlayhead = true
                    AudioEngine.nativeSetPlaying(true)
                    btnPlay.setImageResource(R.drawable.ic_pause)
                }
            } else {
                finalizeAllActiveRecNotes()
                currentRecClipId = null
                AudioEngine.nativeSetLoop(
                    true,
                    arrangementView.rangeStartStep * 0.25,
                    arrangementView.rangeEndStep * 0.25
                )
            }
        }

        btnClick.setOnClickListener {
            metronomeOn = !metronomeOn
            AudioEngine.nativeSetMetronome(metronomeOn)
            btnClick.text = if (metronomeOn) "Click: ON" else "Click: OFF"
        }

        findViewById<Button>(R.id.btnBpmDown).setOnClickListener {
            pushUndoSnapshot()
            bpm = (bpm - 5f).coerceAtLeast(40f)
            AudioEngine.nativeSetBpm(bpm)
            txtBpm.text = "${bpm.toInt()} BPM"
            updateTransportTime(arrangementView.playheadBeat)
            triggerAutosave()
        }

        findViewById<Button>(R.id.btnBpmUp).setOnClickListener {
            pushUndoSnapshot()
            bpm = (bpm + 5f).coerceAtMost(240f)
            AudioEngine.nativeSetBpm(bpm)
            txtBpm.text = "${bpm.toInt()} BPM"
            updateTransportTime(arrangementView.playheadBeat)
            triggerAutosave()
        }

        findViewById<Button>(R.id.btnToggleKeys).setOnClickListener {
            pianoKeyboard.visibility =
                if (pianoKeyboard.visibility == View.VISIBLE) View.GONE else View.VISIBLE
            saveWindowState()
        }

        btnUndo = findViewById(R.id.btnUndo)
        btnRedo = findViewById(R.id.btnRedo)
        btnBoxSelect = findViewById(R.id.btnBoxSelect)
        btnUndo.setOnClickListener { performUndo() }
        btnRedo.setOnClickListener { performRedo() }
        btnBoxSelect.setOnClickListener {
            boxSelectEnabled = !boxSelectEnabled
            arrangementView.boxSelectMode = boxSelectEnabled
            pianoRoll.boxSelectMode = boxSelectEnabled
            btnBoxSelect.setBackgroundColor(
                Color.parseColor(if (boxSelectEnabled) "#0284C7" else "#1E293B")
            )
            btnBoxSelect.setColorFilter(
                Color.parseColor(if (boxSelectEnabled) "#FFFFFF" else "#CBD5E1")
            )
        }
        btnBoxSelect.setColorFilter(Color.parseColor("#CBD5E1"))
        updateUndoRedoUi()
    }

    private fun setupBrowser() {
        val btnInst = findViewById<Button>(R.id.btnBrowserInst)
        val btnFx = findViewById<Button>(R.id.btnBrowserFx)

        btnInst.setOnClickListener {
            showingBrowserFx = false
            btnInst.setBackgroundColor(Color.parseColor("#6D28D9"))
            btnFx.setBackgroundColor(Color.parseColor("#191D2B"))
            rebuildBrowser()
        }

        btnFx.setOnClickListener {
            showingBrowserFx = true
            btnFx.setBackgroundColor(Color.parseColor("#6D28D9"))
            btnInst.setBackgroundColor(Color.parseColor("#191D2B"))
            rebuildBrowser()
        }

        rebuildBrowser()
    }

    private fun rebuildBrowser() {
        browserListContainer.removeAllViews()
        if (!showingBrowserFx) {
            for (item in InstrumentCatalog.items) {
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    setPadding(8, 8, 8, 8)
                    background = pillDrawable("#1B2230", "#283244", 12f)
                    setOnLongClickListener { v ->
                        val clip = ClipData.newPlainText("INST", "INST:${item.id}")
                        v.startDragAndDrop(clip, View.DragShadowBuilder(v), null, 0)
                        true
                    }
                }
                val info = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                }
                info.addView(TextView(this).apply {
                    text = item.name
                    setTextColor(Color.WHITE)
                    textSize = 11f
                })
                info.addView(TextView(this).apply {
                    text = item.category
                    setTextColor(Color.parseColor(item.badgeColor))
                    textSize = 10f
                })
                val addBtn = Button(this).apply {
                    text = "+"
                    textSize = 12f
                    setTextColor(Color.parseColor("#38BDF8"))
                    background = pillDrawable("#0F172A", "#38BDF8", 10f)
                    setOnClickListener { addTrackFromCatalog(item, autoSelect = true) }
                }
                row.addView(info)
                row.addView(addBtn, LinearLayout.LayoutParams(54, 62))
                browserListContainer.addView(row, LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = 5 })
            }
        } else {
            for (fx in DawFx.values().filter { it != DawFx.NONE }) {
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    setPadding(8, 8, 8, 8)
                    background = pillDrawable("#1B2230", "#283244", 12f)
                    setOnLongClickListener { v ->
                        val clip = ClipData.newPlainText("FX", "FX:${fx.ordinal}")
                        v.startDragAndDrop(clip, View.DragShadowBuilder(v), null, 0)
                        true
                    }
                }
                val info = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                }
                info.addView(TextView(this).apply {
                    text = fx.displayName
                    setTextColor(Color.WHITE)
                    textSize = 11f
                })
                info.addView(TextView(this).apply {
                    text = "Drag onto track"
                    setTextColor(Color.parseColor("#F59E0B"))
                    textSize = 10f
                })
                val addBtn = Button(this).apply {
                    text = "+"
                    textSize = 12f
                    setTextColor(Color.parseColor("#F59E0B"))
                    background = pillDrawable("#0F172A", "#F59E0B", 10f)
                    setOnClickListener {
                        if (isMasterSelected) addFxToMaster(fx)
                        else tracks.getOrNull(selectedTrackIdx)?.let { addFxToTrack(it, fx) }
                    }
                }
                row.addView(info)
                row.addView(addBtn, LinearLayout.LayoutParams(54, 62))
                browserListContainer.addView(row, LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = 5 })
            }
        }
    }

    private fun setupTrackViewDropTarget() {
        val trackColumn = findViewById<View>(R.id.trackViewColumn)
        trackColumn.setOnDragListener { _, event ->
            when (event.action) {
                DragEvent.ACTION_DRAG_STARTED -> true
                DragEvent.ACTION_DROP -> {
                    val payload = event.clipData?.getItemAt(0)?.text?.toString() ?: return@setOnDragListener false
                    if (payload.startsWith("INST:")) {
                        val id = payload.removePrefix("INST:")
                        InstrumentCatalog.items.firstOrNull { it.id == id }?.let {
                            addTrackFromCatalog(it, autoSelect = true)
                        }
                        true
                    } else false
                }
                else -> true
            }
        }
    }

    private fun addTrackFromCatalog(item: InstrumentCatalogItem, autoSelect: Boolean, recordUndo: Boolean = true) {
        if (recordUndo && !isRestoringState && !billingManager.isProUnlocked && tracks.size >= BillingManager.FREE_MAX_TRACKS) {
            showUpgradeProDialog()
            return
        }
        if (tracks.size >= 64) return
        val newIdx = (0 until 64).firstOrNull { idx -> tracks.none { it.index == idx } } ?: return
        if (recordUndo) pushUndoSnapshot()
        val t = DawTrackState(
            index = newIdx,
            name = item.name,
            catalogItem = item,
            armed = tracks.isEmpty()
        )
        t.clips.add(DawClip(System.nanoTime(), 0, 16))
        tracks.add(t)

        AudioEngine.nativeSetTrackActive(t.index, true)
        AudioEngine.nativeSetTrackInstrument(t.index, item.engineType.id)
        AudioEngine.nativeSetTrackVolume(t.index, t.volume)
        AudioEngine.nativeSetTrackPan(t.index, t.pan)
        AudioEngine.nativeSetSamplerAdsr(t.index, t.samplerAttack, t.samplerDecay, t.samplerSustain, t.samplerRelease)
        AudioEngine.nativeSetTrackSustainLoop(t.index, item.sustainLoop)

        if (item.engineType == DawEngineType.POLYSYNTH) {
            SynthPresets.applyPreset(t, SynthPresets.all.first())
        } else if (item.engineType == DawEngineType.GRAND) {
            val insFile = findPianoInsFile()
            t.sampleStatus = "Loading..."
            thread {
                val res = if (insFile != null) {
                    SampleLoader.loadInsFromFile(t.index, insFile)
                } else {
                    SampleLoader.loadAssetInstrument(this, t.index, "piano")
                }
                runOnUiThread {
                    t.sampleStatus = res.message
                    rebuildTrackList()
                    if (tracks.getOrNull(selectedTrackIdx)?.index == t.index && instrumentScroll.visibility == View.VISIBLE) {
                        rebuildInstrumentPanel()
                    }
                }
            }
        } else if (item.assetFolder != null) {
            t.sampleStatus = "Loading..."
            thread {
                val res = SampleLoader.loadAssetInstrument(this, t.index, item.assetFolder)
                runOnUiThread {
                    t.sampleStatus = res.message
                    rebuildTrackList()
                    if (tracks.getOrNull(selectedTrackIdx)?.index == t.index && instrumentScroll.visibility == View.VISIBLE) {
                        rebuildInstrumentPanel()
                    }
                }
            }
        }

        if (autoSelect) {
            selectedClipId = t.clips.firstOrNull()?.id
            selectTrackByListPos(tracks.size - 1)
        } else {
            rebuildTrackList()
        }
        if (recordUndo) triggerAutosave()
    }

    private fun addFxToMaster(fx: DawFx) {
        pushUndoSnapshot()
        val emptySlot = masterFxSlots.indexOfFirst { it == DawFx.NONE }
        val slot = if (emptySlot >= 0) emptySlot else 7
        masterFxSlots[slot] = fx
        masterFxEnabled[slot] = true
        AudioEngine.nativeSetMasterFxSlot(slot, fx.id, true)
        for (p in 0 until 8) {
            AudioEngine.nativeSetMasterFxParam(slot, p, masterFxParams[slot][p])
        }
        rebuildTrackList()
        if (fxScroll.visibility == View.VISIBLE && isMasterSelected) {
            rebuildFxPanel()
        }
        triggerAutosave()
    }

    private fun addFxToTrack(t: DawTrackState, fx: DawFx) {
        pushUndoSnapshot()
        val emptySlot = t.fxSlots.indexOfFirst { it == DawFx.NONE }
        val slot = if (emptySlot >= 0) emptySlot else 7
        t.fxSlots[slot] = fx
        t.fxEnabled[slot] = true
        AudioEngine.nativeSetFxSlot(t.index, slot, fx.id, true)
        for (p in 0 until 8) {
            AudioEngine.nativeSetFxParam(t.index, slot, p, t.fxParams[slot][p])
        }
        rebuildTrackList()
        if (fxScroll.visibility == View.VISIBLE && tracks.getOrNull(selectedTrackIdx)?.index == t.index) {
            rebuildFxPanel()
        }
        triggerAutosave()
    }

    private fun refreshAutoParamSpinner(t: DawTrackState) {
        val ids = AutomationParams.idsForEngine(t.catalogItem.engineType)
        if (t.activeAutoParam !in ids) {
            t.activeAutoParam = ids.first()
        }
        val autoSpin = findViewById<Spinner>(R.id.spinnerAutoParam)
        if (currentAutoParamIds != ids || autoSpin.adapter == null) {
            currentAutoParamIds = ids
            val labels = ids.map { AutomationParams.names[it] }
            autoSpin.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, labels)
        }
        val idx = ids.indexOf(t.activeAutoParam).coerceAtLeast(0)
        if (autoSpin.selectedItemPosition != idx) {
            autoSpin.setSelection(idx)
        }
    }

    private fun openAutomationForTrack(t: DawTrackState, paramId: Int) {
        val listPos = tracks.indexOfFirst { it.index == t.index }
        if (listPos < 0) return
        if (!pianoRoll.automationMode || currentWorkspaceTab != 1) {
            workspaceTabBeforeAuto = currentWorkspaceTab
        }
        val validIds = AutomationParams.idsForEngine(t.catalogItem.engineType)
        t.activeAutoParam = if (paramId in validIds) paramId else validIds.first()
        val preservedClip = arrangementView.selectedClipId?.takeIf { cid -> t.clips.any { it.id == cid } }
            ?: selectedClipId?.takeIf { cid -> t.clips.any { it.id == cid } }
            ?: t.clips.firstOrNull()?.id
        selectedClipId = preservedClip
        pianoRoll.automationMode = true
        selectTrackByListPos(listPos, preservePianoViewport = false)
        findViewById<Button>(R.id.btnAutoToggle).text = "Auto"
        refreshAutoParamSpinner(t)
        showWorkspaceTab(1)
        pianoRoll.post { pianoRoll.scrollToSelectedClip() }
        rebuildTrackList()
    }

    private fun seekPlayheadToBeat(beat: Float) {
        val clamped = beat.coerceAtLeast(0f)
        AudioEngine.nativeSetPlayheadBeat(clamped.toDouble())
        arrangementView.playheadBeat = clamped
        pianoRoll.playheadBeat = clamped
        updateTransportTime(clamped)
    }

    private fun copyClipsToClipboard(targets: List<Pair<Int, DawClip>>, fallbackClip: DawClip) {
        val minTrackPos = targets.minOf { it.first }
        val minStep = targets.minOf { it.second.startStep }
        copiedClips = targets.map { (pos, cl) ->
            Triple(
                pos - minTrackPos,
                cl.startStep - minStep,
                DawClip(0L, 0, cl.lengthSteps, cl.notes.toMutableSet(), cl.noteLengths.toMutableMap(), cl.muted, cl.mutedNotes.toMutableSet())
            )
        }
        copiedClip = DawClip(0L, 0, fallbackClip.lengthSteps, fallbackClip.notes.toMutableSet(), fallbackClip.noteLengths.toMutableMap(), fallbackClip.muted, fallbackClip.mutedNotes.toMutableSet())
    }

    private fun deleteClipsFromTracks(targets: List<Pair<Int, DawClip>>, fallbackTrack: DawTrackState) {
        pushUndoSnapshot()
        val delIds = targets.map { it.second.id }.toSet()
        val touched = mutableSetOf<DawTrackState>()
        for ((pos, _) in targets) {
            val trk = tracks.getOrNull(pos) ?: continue
            if (trk.clips.removeAll { it.id in delIds }) touched.add(trk)
        }
        for (trk in touched) syncTrackToEngine(trk)
        arrangementView.selectedClipIds.clear()
        selectedClipId = fallbackTrack.clips.firstOrNull()?.id
        arrangementView.tracks = tracks.toList()
        arrangementView.selectedClipId = selectedClipId
        pianoRoll.invalidate()
        triggerAutosave()
    }

    private fun findAdjacentMergeRuns(
        targets: List<Pair<Int, DawClip>>,
        longPressedClip: DawClip,
        longPressedTrackPos: Int
    ): List<Pair<Int, List<DawClip>>> {
        val out = mutableListOf<Pair<Int, List<DawClip>>>()
        if (targets.size >= 2) {
            val byTrack = targets.groupBy({ it.first }, { it.second })
            for ((pos, clips) in byTrack) {
                val sorted = clips.distinctBy { it.id }.sortedBy { it.startStep }
                if (sorted.size < 2) continue
                var curRun = mutableListOf(sorted[0])
                var curMaxEnd = sorted[0].startStep + sorted[0].lengthSteps
                for (i in 1 until sorted.size) {
                    val c = sorted[i]
                    if (c.startStep <= curMaxEnd) {
                        curRun.add(c)
                        curMaxEnd = maxOf(curMaxEnd, c.startStep + c.lengthSteps)
                    } else {
                        if (curRun.size >= 2) out.add(pos to curRun)
                        curRun = mutableListOf(c)
                        curMaxEnd = c.startStep + c.lengthSteps
                    }
                }
                if (curRun.size >= 2) out.add(pos to curRun)
            }
        } else {
            val t = tracks.getOrNull(longPressedTrackPos) ?: return emptyList()
            val sorted = t.clips.sortedBy { it.startStep }
            val runs = mutableListOf<MutableList<DawClip>>()
            var curMaxEnd = -1
            for (c in sorted) {
                val cur = runs.lastOrNull()
                if (cur == null || c.startStep > curMaxEnd) {
                    runs.add(mutableListOf(c))
                    curMaxEnd = c.startStep + c.lengthSteps
                } else {
                    cur.add(c)
                    curMaxEnd = maxOf(curMaxEnd, c.startStep + c.lengthSteps)
                }
            }
            val cluster = runs.firstOrNull { grp -> grp.any { it.id == longPressedClip.id } }
            if (cluster != null && cluster.size >= 2) {
                out.add(longPressedTrackPos to cluster)
            }
        }
        return out
    }

    private fun mergeAdjacentPartRuns(runs: List<Pair<Int, List<DawClip>>>, primaryTrack: DawTrackState) {
        if (runs.isEmpty()) return
        pushUndoSnapshot()
        val newSelectedIds = mutableListOf<Long>()
        val touched = mutableSetOf<DawTrackState>()
        for ((pos, group) in runs) {
            val trk = tracks.getOrNull(pos) ?: continue
            val mergedStart = group.minOf { it.startStep }
            val mergedEnd = group.maxOf { it.startStep + it.lengthSteps }
            val mergedLen = (mergedEnd - mergedStart).coerceAtLeast(1)
            val newNotes = mutableSetOf<Pair<Int, Int>>()
            val newLens = mutableMapOf<Pair<Int, Int>, Int>()
            val newMuted = mutableSetOf<Pair<Int, Int>>()
            val allMuted = group.all { it.muted }
            for (c in group) {
                for ((relStep, midi) in c.notes) {
                    val newRel = (c.startStep + relStep) - mergedStart
                    if (newRel >= 0) {
                        val origKey = Pair(relStep, midi)
                        val key = Pair(newRel, midi)
                        val len = (c.noteLengths[origKey] ?: 1).coerceAtLeast(1)
                        newNotes.add(key)
                        newLens[key] = maxOf(newLens[key] ?: 0, len)
                        if ((!allMuted && c.muted) || origKey in c.mutedNotes) newMuted.add(key)
                    }
                }
            }
            val removeIds = group.map { it.id }.toSet()
            trk.clips.removeAll { it.id in removeIds }
            val merged = DawClip(System.nanoTime(), mergedStart, mergedLen, newNotes, newLens, allMuted, newMuted)
            trk.clips.add(merged)
            newSelectedIds.add(merged.id)
            touched.add(trk)
        }
        for (trk in touched) syncTrackToEngine(trk)
        arrangementView.tracks = tracks.toList()
        arrangementView.selectedClipIds.clear()
        arrangementView.selectedClipIds.addAll(newSelectedIds)
        selectedClipId = newSelectedIds.lastOrNull()
        arrangementView.selectedClipId = selectedClipId
        pianoRoll.bindTrack(primaryTrack, selectedClipId)
        triggerAutosave()
        Toast.makeText(this, "Merged adjacent clips", Toast.LENGTH_SHORT).show()
    }

    private fun splitClipAtStep(t: DawTrackState, clip: DawClip, splitStep: Int) {
        val origStart = clip.startStep
        val origEnd = clip.startStep + clip.lengthSteps
        if (splitStep <= origStart || splitStep >= origEnd) return

        pushUndoSnapshot()
        val leftLen = splitStep - origStart
        val rightLen = origEnd - splitStep
        val leftNotes = mutableSetOf<Pair<Int, Int>>()
        val leftLens = mutableMapOf<Pair<Int, Int>, Int>()
        val leftMuted = mutableSetOf<Pair<Int, Int>>()
        val rightNotes = mutableSetOf<Pair<Int, Int>>()
        val rightLens = mutableMapOf<Pair<Int, Int>, Int>()
        val rightMuted = mutableSetOf<Pair<Int, Int>>()

        for ((relStep, midi) in clip.notes) {
            val origKey = Pair(relStep, midi)
            val len = (clip.noteLengths[origKey] ?: 1).coerceAtLeast(1)
            val wasMuted = origKey in clip.mutedNotes
            val absStart = origStart + relStep
            val absEnd = absStart + len
            if (absStart < splitStep) {
                val keepLen = (minOf(absEnd, splitStep) - absStart).coerceAtLeast(1)
                val lk = Pair(relStep, midi)
                leftNotes.add(lk)
                leftLens[lk] = keepLen
                if (wasMuted) leftMuted.add(lk)
                if (absEnd > splitStep) {
                    val rk = Pair(0, midi)
                    val remLen = (absEnd - splitStep).coerceAtLeast(1)
                    rightNotes.add(rk)
                    rightLens[rk] = remLen
                    if (wasMuted) rightMuted.add(rk)
                }
            } else {
                val rk = Pair(absStart - splitStep, midi)
                rightNotes.add(rk)
                rightLens[rk] = len
                if (wasMuted) rightMuted.add(rk)
            }
        }

        t.clips.removeAll { it.id == clip.id }
        val leftClip = DawClip(System.nanoTime(), origStart, leftLen, leftNotes, leftLens, clip.muted, leftMuted)
        val rightClip = DawClip(System.nanoTime() + 1L, splitStep, rightLen, rightNotes, rightLens, clip.muted, rightMuted)
        t.clips.add(leftClip)
        t.clips.add(rightClip)
        syncTrackToEngine(t)

        arrangementView.tracks = tracks.toList()
        arrangementView.setSingleClipSelection(rightClip.id)
        selectedClipId = rightClip.id
        pianoRoll.bindTrack(t, rightClip.id)
        triggerAutosave()
        Toast.makeText(this, "Split clip", Toast.LENGTH_SHORT).show()
    }

    private fun copyNotesToClipboard(selItems: List<Triple<DawClip, Pair<Int, Int>, Int>>) {
        val minAbs = selItems.minOf { (c, k, _) -> c.startStep + k.first }
        copiedNotes = selItems.map { (c, k, len) ->
            CopiedNote((c.startStep + k.first) - minAbs, k.second, len, k in c.mutedNotes)
        }
    }

    private fun showPianoRollNotesMenu(touchX: Float, touchY: Float, tappedStep: Int) {
        val t = tracks.getOrNull(selectedTrackIdx) ?: return
        val selItems = pianoRoll.getSelectedNoteItems()
        val anchor = createMenuAnchor(touchX, touchY)
        val popup = PopupMenu(this, anchor)

        if (selItems.isNotEmpty()) {
            val anyUnmuted = selItems.any { (clip, key, _) -> key !in clip.mutedNotes }
            popup.menu.add(0, 1, 1, "Copy Selected (${selItems.size})")
            popup.menu.add(0, 7, 2, "Cut Selected (${selItems.size})")
            popup.menu.add(0, 2, 3, "Duplicate Selected")
            popup.menu.add(
                0,
                8,
                5,
                if (selItems.size > 1) (if (anyUnmuted) "Mute Selected (${selItems.size})" else "Unmute Selected (${selItems.size})")
                else (if (anyUnmuted) "Mute Note" else "Unmute Note")
            )
            popup.menu.add(0, 4, 6, "Delete Selected")
            popup.menu.add(0, 6, 8, "Clear Selection")
        }
        if (copiedNotes.isNotEmpty()) {
            popup.menu.add(0, 3, 4, "Paste Notes (${copiedNotes.size})")
        }
        popup.menu.add(0, 5, 7, "Select All in Clip")

        popup.setOnDismissListener { (anchor.parent as? android.view.ViewGroup)?.removeView(anchor) }
        popup.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                1 -> {
                    copyNotesToClipboard(selItems)
                    Toast.makeText(this, "Copied ${copiedNotes.size} notes", Toast.LENGTH_SHORT).show()
                }
                7 -> {
                    copyNotesToClipboard(selItems)
                    pianoRoll.deleteSelectedNotes()
                    Toast.makeText(this, "Cut ${copiedNotes.size} notes", Toast.LENGTH_SHORT).show()
                }
                2 -> {
                    if (selItems.isNotEmpty()) {
                        pushUndoSnapshot()
                        val minAbs = selItems.minOf { (c, k, _) -> c.startStep + k.first }
                        val maxEnd = selItems.maxOf { (c, k, len) -> c.startStep + k.first + len }
                        val span = (maxEnd - minAbs).coerceAtLeast(pianoRoll.gridSteps)
                        val newSel = mutableListOf<Pair<Long, Pair<Int, Int>>>()
                        for ((clip, key, len) in selItems) {
                            val newRel = key.first + span
                            val nk = Pair(newRel, key.second)
                            clip.notes.add(nk)
                            clip.noteLengths[nk] = len
                            if (key in clip.mutedNotes) clip.mutedNotes.add(nk)
                            val neededLen = ((newRel + len + 15) / 16) * 16
                            if (neededLen > clip.lengthSteps) clip.lengthSteps = neededLen
                            newSel.add(Pair(clip.id, nk))
                        }
                        pianoRoll.setSelectedNoteIds(newSel)
                        syncTrackToEngine(t)
                        arrangementView.tracks = tracks.toList()
                        triggerAutosave()
                    }
                }
                8 -> {
                    if (selItems.isNotEmpty()) {
                        pushUndoSnapshot()
                        val targetMuted = selItems.any { (clip, key, _) -> key !in clip.mutedNotes }
                        for ((clip, key, _) in selItems) {
                            if (targetMuted) clip.mutedNotes.add(key) else clip.mutedNotes.remove(key)
                        }
                        syncTrackToEngine(t)
                        arrangementView.tracks = tracks.toList()
                        pianoRoll.invalidate()
                        triggerAutosave()
                    }
                }
                3 -> {
                    if (copiedNotes.isNotEmpty()) {
                        pushUndoSnapshot()
                        val targetClip = t.clips.firstOrNull { tappedStep >= it.startStep && tappedStep < it.startStep + it.lengthSteps }
                            ?: t.clips.firstOrNull { it.id == selectedClipId }
                            ?: DawClip(System.nanoTime(), (tappedStep / 16) * 16, 16).also { t.clips.add(it) }
                        val baseRel = (tappedStep - targetClip.startStep).coerceAtLeast(0)
                        val newSel = mutableListOf<Pair<Long, Pair<Int, Int>>>()
                        for (cn in copiedNotes) {
                            val nk = Pair(baseRel + cn.offsetStep, cn.midiNote)
                            targetClip.notes.add(nk)
                            targetClip.noteLengths[nk] = cn.lenSteps
                            if (cn.muted) targetClip.mutedNotes.add(nk)
                            val neededLen = ((nk.first + cn.lenSteps + 15) / 16) * 16
                            if (neededLen > targetClip.lengthSteps) targetClip.lengthSteps = neededLen
                            newSel.add(Pair(targetClip.id, nk))
                        }
                        selectedClipId = targetClip.id
                        pianoRoll.selectedClipId = targetClip.id
                        pianoRoll.setSelectedNoteIds(newSel)
                        syncTrackToEngine(t)
                        arrangementView.tracks = tracks.toList()
                        triggerAutosave()
                    }
                }
                4 -> pianoRoll.deleteSelectedNotes()
                5 -> pianoRoll.selectAllInCurrentClip()
                6 -> pianoRoll.clearSelectedNotes()
            }
            true
        }
        popup.show()
    }

    private fun closeAutomationMode(returnToPrevTab: Boolean = true) {
        pianoRoll.automationMode = false
        findViewById<Button>(R.id.btnAutoToggle).text = "Notes"
        findViewById<Spinner>(R.id.spinnerAutoParam).visibility = View.GONE
        findViewById<ImageButton>(R.id.btnAutoDraw).visibility = View.GONE
        findViewById<Spinner>(R.id.spinnerRollGridSize).visibility = if (currentWorkspaceTab == 1) View.VISIBLE else View.GONE
        findViewById<Spinner>(R.id.spinnerRollSnap).visibility = if (currentWorkspaceTab == 1) View.VISIBLE else View.GONE
        if (returnToPrevTab && workspaceTabBeforeAuto != 1) {
            showWorkspaceTab(workspaceTabBeforeAuto)
        }
        rebuildTrackList()
    }

    private fun showSetAutomationMenu(anchor: View, t: DawTrackState, paramId: Int, label: String) {
        val popup = PopupMenu(this, anchor)
        popup.menu.add(0, 1, 0, "Set Automation: $label")
        popup.setOnMenuItemClickListener { item ->
            if (item.itemId == 1) {
                openAutomationForTrack(t, paramId)
                true
            } else false
        }
        popup.show()
    }

    private fun attachSliderGestures(
        sb: SeekBar,
        defaultProgress: Int,
        onLongPress: (() -> Unit)? = null,
        onDoubleTapReset: () -> Unit
    ) {
        var downX = 0f
        var downY = 0f
        var downProgress = sb.progress
        var moved = false
        var justDoubleTapped = false
        val detector = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onLongPress(e: MotionEvent) {
                if (!moved && !justDoubleTapped && sb.progress == downProgress) {
                    onLongPress?.invoke()
                }
            }

            override fun onDoubleTap(e: MotionEvent): Boolean {
                justDoubleTapped = true
                moved = true
                pushUndoSnapshot()
                sb.progress = defaultProgress
                onDoubleTapReset()
                return true
            }
        })
        sb.setOnTouchListener { _, ev ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = ev.x
                    downY = ev.y
                    downProgress = sb.progress
                    moved = false
                    justDoubleTapped = false
                    detector.setIsLongpressEnabled(onLongPress != null)
                    detector.onTouchEvent(ev)
                    return@setOnTouchListener justDoubleTapped
                }
                MotionEvent.ACTION_MOVE -> {
                    if (justDoubleTapped) return@setOnTouchListener true
                    if (kotlin.math.abs(ev.x - downX) > 8f || kotlin.math.abs(ev.y - downY) > 8f || sb.progress != downProgress) {
                        moved = true
                        detector.setIsLongpressEnabled(false)
                    }
                    if (!moved) detector.onTouchEvent(ev)
                    return@setOnTouchListener false
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    detector.onTouchEvent(ev)
                    if (justDoubleTapped) {
                        justDoubleTapped = false
                        return@setOnTouchListener true
                    }
                }
            }
            false
        }
    }

    private fun showWorkspaceTab(which: Int) {
        currentWorkspaceTab = which
        val tabArr = findViewById<Button>(R.id.tabArrangement)
        val tabSeq = findViewById<Button>(R.id.tabSequencer)
        val tabInst = findViewById<Button>(R.id.tabInstrument)
        val tabFx = findViewById<Button>(R.id.tabFx)
        val tabMixer = findViewById<Button>(R.id.tabMixer)
        val autoSpin = findViewById<Spinner>(R.id.spinnerAutoParam)
        val btnAutoDraw = findViewById<ImageButton>(R.id.btnAutoDraw)
        val rollGridSpin = findViewById<Spinner>(R.id.spinnerRollGridSize)
        val rollSnapSpin = findViewById<Spinner>(R.id.spinnerRollSnap)
        val btnAuto = findViewById<Button>(R.id.btnAutoToggle)
        val btnClear = findViewById<Button>(R.id.btnClearRoll)
        val gridSpin = findViewById<Spinner>(R.id.spinnerGridSize)
        val trackSnapSpin = findViewById<Spinner>(R.id.spinnerTrackSnap)
        val zoomOut = findViewById<Button>(R.id.btnZoomOut)
        val zoomIn = findViewById<Button>(R.id.btnZoomIn)

        arrangementView.visibility = if (which == 0) View.VISIBLE else View.GONE
        pianoRoll.visibility = if (which == 1) View.VISIBLE else View.GONE
        instrumentScroll.visibility = if (which == 2) View.VISIBLE else View.GONE
        fxScroll.visibility = if (which == 3) View.VISIBLE else View.GONE
        mixerScroll.visibility = if (which == 4) View.VISIBLE else View.GONE

        gridSpin.visibility = if (which == 0) View.VISIBLE else View.GONE
        trackSnapSpin.visibility = if (which == 0) View.VISIBLE else View.GONE
        zoomOut.visibility = if (which == 0 || which == 1) View.VISIBLE else View.GONE
        zoomIn.visibility = if (which == 0 || which == 1) View.VISIBLE else View.GONE
        rollGridSpin.visibility = if (which == 1 && !pianoRoll.automationMode) View.VISIBLE else View.GONE
        rollSnapSpin.visibility = if (which == 1 && !pianoRoll.automationMode) View.VISIBLE else View.GONE
        autoSpin.visibility = if (which == 1 && pianoRoll.automationMode) View.VISIBLE else View.GONE
        btnAutoDraw.visibility = if (which == 1 && pianoRoll.automationMode) View.VISIBLE else View.GONE
        btnAuto.visibility = if (which == 1) View.VISIBLE else View.GONE
        btnClear.visibility = if (which == 1) View.VISIBLE else View.GONE
        if (which == 1) {
            btnAuto.text = if (pianoRoll.automationMode) "Auto" else "Notes"
            updateAutoDrawButtonUi(btnAutoDraw)
            tracks.getOrNull(selectedTrackIdx)?.let { refreshAutoParamSpinner(it) }
        }

        tabArr.setBackgroundColor(Color.parseColor(if (which == 0) "#6D28D9" else "#191D2B"))
        tabSeq.setBackgroundColor(Color.parseColor(if (which == 1) "#6D28D9" else "#191D2B"))
        tabInst.setBackgroundColor(Color.parseColor(if (which == 2) "#6D28D9" else "#191D2B"))
        tabFx.setBackgroundColor(Color.parseColor(if (which == 3) "#6D28D9" else "#191D2B"))
        tabMixer.setBackgroundColor(Color.parseColor(if (which == 4) "#6D28D9" else "#191D2B"))

        if (which == 0) arrangementView.invalidate()
        if (which == 2) rebuildInstrumentPanel()
        if (which == 3) rebuildFxPanel()
        if (which == 4) rebuildMixerPanel()
    }

    private fun updateAutoDrawButtonUi(btn: ImageButton = findViewById(R.id.btnAutoDraw)) {
        val active = pianoRoll.autoDrawMode
        btn.setBackgroundColor(Color.parseColor(if (active) "#F59E0B" else "#1E293B"))
        btn.setColorFilter(Color.parseColor(if (active) "#0B0F17" else "#CBD5E1"))
    }

    private fun setupWorkspaceTabs() {
        val autoSpin = findViewById<Spinner>(R.id.spinnerAutoParam)
        val btnAutoDraw = findViewById<ImageButton>(R.id.btnAutoDraw)
        val rollGridSpin = findViewById<Spinner>(R.id.spinnerRollGridSize)
        val rollSnapSpin = findViewById<Spinner>(R.id.spinnerRollSnap)
        val btnAuto = findViewById<Button>(R.id.btnAutoToggle)
        val btnClear = findViewById<Button>(R.id.btnClearRoll)

        updateAutoDrawButtonUi(btnAutoDraw)
        btnAutoDraw.setOnClickListener {
            pianoRoll.autoDrawMode = !pianoRoll.autoDrawMode
            updateAutoDrawButtonUi(btnAutoDraw)
        }

        val rollGridLabels = listOf("Grid: 1/16", "Grid: 1/8", "Grid: 1/4", "Grid: 1/2", "Grid: 1 Bar")
        val rollGridVals = listOf(1, 2, 4, 8, 16)
        rollGridSpin.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, rollGridLabels)
        rollGridSpin.setSelection(0)
        rollGridSpin.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, pos: Int, id: Long) {
                pianoRoll.gridSteps = rollGridVals[pos]
            }
            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }

        val snapLabels = listOf("Use Snap", "No Snap")
        rollSnapSpin.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, snapLabels)
        rollSnapSpin.setSelection(0)
        rollSnapSpin.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, pos: Int, id: Long) {
                pianoRoll.useSnap = (pos == 0)
            }
            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }

        autoSpin.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, pos: Int, id: Long) {
                val t = tracks.getOrNull(selectedTrackIdx) ?: return
                val paramId = currentAutoParamIds.getOrElse(pos) { 0 }
                if (t.activeAutoParam != paramId) {
                    t.activeAutoParam = paramId
                    pianoRoll.invalidate()
                }
            }
            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }

        findViewById<Button>(R.id.tabArrangement).setOnClickListener { showWorkspaceTab(0) }
        findViewById<Button>(R.id.tabSequencer).setOnClickListener { showWorkspaceTab(1) }
        findViewById<Button>(R.id.tabInstrument).setOnClickListener { showWorkspaceTab(2) }
        findViewById<Button>(R.id.tabFx).setOnClickListener { showWorkspaceTab(3) }
        findViewById<Button>(R.id.tabMixer).setOnClickListener { showWorkspaceTab(4) }

        btnAuto.setOnClickListener {
            if (pianoRoll.automationMode) {
                closeAutomationMode(returnToPrevTab = false)
            } else {
                tracks.getOrNull(selectedTrackIdx)?.let { t ->
                    openAutomationForTrack(t, t.activeAutoParam)
                }
            }
        }

        btnClear.setOnClickListener {
            val t = tracks.getOrNull(selectedTrackIdx) ?: return@setOnClickListener
            pushUndoSnapshot()
            if (pianoRoll.automationMode) {
                t.automationLanes[t.activeAutoParam]?.clear()
            } else {
                val sel = t.clips.firstOrNull { it.id == pianoRoll.selectedClipId }
                sel?.notes?.clear()
                sel?.noteLengths?.clear()
                sel?.mutedNotes?.clear()
                pianoRoll.clearSelectedNotes()
            }
            syncTrackToEngine(t)
            pianoRoll.invalidate()
            arrangementView.invalidate()
        }
    }

    private fun rebuildTrackList() {
        trackListContainer.removeAllViews()
        arrangementView.tracks = tracks.toList()
        arrangementView.selectedPos = selectedTrackIdx
        arrangementView.selectedClipId = selectedClipId

        // Master Bus Card
        val masterCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(12, 14, 12, 14)
            background = pillDrawable(
                if (isMasterSelected) "#1E293B" else "#0F172A",
                "#F59E0B",
                12f
            )
            setOnClickListener {
                isMasterSelected = true
                rebuildTrackList()
                if (fxScroll.visibility == View.VISIBLE) rebuildFxPanel()
            }
            setOnDragListener { _, event ->
                when (event.action) {
                    DragEvent.ACTION_DRAG_STARTED -> true
                    DragEvent.ACTION_DROP -> {
                        val payload = event.clipData?.getItemAt(0)?.text?.toString() ?: return@setOnDragListener false
                        if (payload.startsWith("FX:")) {
                            val fxOrd = payload.removePrefix("FX:").toIntOrNull() ?: return@setOnDragListener false
                            val fx = DawFx.values().getOrNull(fxOrd) ?: return@setOnDragListener false
                            isMasterSelected = true
                            addFxToMaster(fx)
                            true
                        } else false
                    }
                    else -> true
                }
            }
        }
        masterCard.addView(TextView(this).apply {
            text = "MASTER BUS"
            setTextColor(Color.parseColor("#F59E0B"))
            textSize = 12f
        })
        val masterCtrl = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val mFxCount = masterFxSlots.count { it != DawFx.NONE }
        val btnMasterFx = Button(this).apply {
            text = if (mFxCount > 0) "FX·$mFxCount" else "FX"
            textSize = 10f
            setPadding(0, 0, 0, 0)
            setTextColor(if (mFxCount > 0) Color.parseColor("#F59E0B") else Color.parseColor("#94A3B8"))
            background = pillDrawable("#131822", "#F59E0B", 10f)
            setOnClickListener {
                isMasterSelected = true
                rebuildTrackList()
                showWorkspaceTab(3)
            }
        }
        val masterVolBar = SeekBar(this).apply {
            max = 300
            progress = (masterVolume * 100).toInt().coerceIn(0, 300)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                    if (fromUser) {
                        masterVolume = p / 100f
                        AudioEngine.nativeSetMasterVolume(masterVolume)
                        scheduleAutoSave(250L)
                    }
                }
                override fun onStartTrackingTouch(sb: SeekBar?) { pushUndoSnapshot() }
                override fun onStopTrackingTouch(sb: SeekBar?) {
                    triggerAutosave()
                    if (::mixerScroll.isInitialized && mixerScroll.visibility == View.VISIBLE) rebuildMixerPanel()
                }
            })
            attachSliderGestures(this, defaultProgress = 100) {
                masterVolume = 1.0f
                AudioEngine.nativeSetMasterVolume(1.0f)
                if (::mixerScroll.isInitialized && mixerScroll.visibility == View.VISIBLE) rebuildMixerPanel()
                triggerAutosave()
            }
        }
        masterCtrl.addView(btnMasterFx, LinearLayout.LayoutParams(78, 52))
        masterCtrl.addView(masterVolBar)
        masterCard.addView(masterCtrl)
        trackListContainer.addView(masterCard, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = 8 })

        tracks.forEachIndexed { listPos, t ->
            val isSelected = !isMasterSelected && (listPos == selectedTrackIdx)
            val normalCardBg = {
                pillDrawable(
                    if (isSelected) "#1E293B" else "#171E2B",
                    if (isSelected) "#38BDF8" else "#283244",
                    12f
                )
            }
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(12, 14, 12, 14)
                background = normalCardBg()
                setOnClickListener { selectTrackByListPos(listPos) }
                setOnDragListener { v, event ->
                    when (event.action) {
                        DragEvent.ACTION_DRAG_STARTED -> true
                        DragEvent.ACTION_DRAG_ENTERED -> {
                            val desc = event.clipDescription?.label?.toString()
                            if (desc == "TRACK_REORDER") {
                                v.background = pillDrawable("#1E293B", "#F59E0B", 12f)
                            }
                            true
                        }
                        DragEvent.ACTION_DRAG_EXITED, DragEvent.ACTION_DRAG_ENDED -> {
                            v.background = normalCardBg()
                            true
                        }
                        DragEvent.ACTION_DROP -> {
                            v.background = normalCardBg()
                            val payload = event.clipData?.getItemAt(0)?.text?.toString() ?: return@setOnDragListener false
                            if (payload.startsWith("TRACK:")) {
                                val fromPos = payload.removePrefix("TRACK:").toIntOrNull() ?: return@setOnDragListener false
                                if (fromPos in tracks.indices && listPos in tracks.indices && fromPos != listPos) {
                                    pushUndoSnapshot()
                                    val selTrackObjIdx = tracks.getOrNull(selectedTrackIdx)?.index
                                    val moved = tracks.removeAt(fromPos)
                                    tracks.add(listPos.coerceIn(0, tracks.size), moved)
                                    if (selTrackObjIdx != null) {
                                        selectedTrackIdx = tracks.indexOfFirst { it.index == selTrackObjIdx }.coerceAtLeast(0)
                                    }
                                    rebuildTrackList()
                                    arrangementView.invalidate()
                                    triggerAutosave()
                                }
                                true
                            } else if (payload.startsWith("FX:")) {
                                val fxOrd = payload.removePrefix("FX:").toIntOrNull() ?: return@setOnDragListener false
                                val fx = DawFx.values().getOrNull(fxOrd) ?: return@setOnDragListener false
                                addFxToTrack(t, fx)
                                selectTrackByListPos(listPos)
                                true
                            } else if (payload.startsWith("INST:")) {
                                val id = payload.removePrefix("INST:")
                                InstrumentCatalog.items.firstOrNull { it.id == id }?.let {
                                    addTrackFromCatalog(it, autoSelect = true)
                                }
                                true
                            } else false
                        }
                        else -> true
                    }
                }
            }

            val topRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = android.view.Gravity.CENTER_VERTICAL
            }
            topRow.addView(TextView(this).apply {
                text = "☰"
                setTextColor(Color.parseColor("#64748B"))
                textSize = 14f
                setPadding(2, 0, 10, 0)
                setOnTouchListener { _, ev ->
                    if (ev.action == MotionEvent.ACTION_DOWN) {
                        val clip = ClipData.newPlainText("TRACK_REORDER", "TRACK:$listPos")
                        card.startDragAndDrop(clip, View.DragShadowBuilder(card), null, 0)
                        true
                    } else false
                }
            })
            topRow.addView(TextView(this).apply {
                text = "${listPos + 1}. ${t.name}"
                setTextColor(Color.WHITE)
                textSize = 12f
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            })
            if (tracks.size > 1) {
                topRow.addView(Button(this).apply {
                    text = "×"
                    textSize = 11f
                    setTextColor(Color.parseColor("#94A3B8"))
                    setBackgroundColor(Color.TRANSPARENT)
                    setOnClickListener {
                        pushUndoSnapshot()
                        AudioEngine.nativeSetTrackActive(t.index, false)
                        tracks.removeAt(listPos)
                        selectedTrackIdx = selectedTrackIdx.coerceIn(0, tracks.size - 1)
                        selectTrackByListPos(selectedTrackIdx)
                        triggerAutosave()
                    }
                }, LinearLayout.LayoutParams(52, 52))
            }
            card.addView(topRow)

            card.addView(TextView(this).apply {
                text = "${t.catalogItem.category} • ${t.sampleStatus}"
                setTextColor(Color.parseColor(t.catalogItem.badgeColor))
                textSize = 10f
                setPadding(0, 0, 0, 4)
            })

            val controls = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            val btnM = Button(this).apply {
                text = "M"
                textSize = 10f
                setPadding(0, 0, 0, 0)
                setTextColor(Color.WHITE)
                background = pillDrawable(if (t.mute) "#DC2626" else "#0F172A", if (t.mute) "#F87171" else "#334155", 10f)
                setOnClickListener {
                    pushUndoSnapshot()
                    t.mute = !t.mute
                    AudioEngine.nativeSetTrackMute(t.index, t.mute)
                    rebuildTrackList()
                    triggerAutosave()
                }
            }
            val btnS = Button(this).apply {
                text = "S"
                textSize = 10f
                setPadding(0, 0, 0, 0)
                setTextColor(if (t.solo) Color.BLACK else Color.WHITE)
                background = pillDrawable(if (t.solo) "#F59E0B" else "#0F172A", if (t.solo) "#FBBF24" else "#334155", 10f)
                setOnClickListener {
                    pushUndoSnapshot()
                    t.solo = !t.solo
                    AudioEngine.nativeSetTrackSolo(t.index, t.solo)
                    rebuildTrackList()
                    triggerAutosave()
                }
            }
            val activeFxCount = t.fxSlots.count { it != DawFx.NONE }
            val btnFx = Button(this).apply {
                text = if (activeFxCount > 0) "FX·$activeFxCount" else "FX"
                textSize = 10f
                setPadding(0, 0, 0, 0)
                setTextColor(if (activeFxCount > 0) Color.parseColor("#38BDF8") else Color.parseColor("#94A3B8"))
                background = pillDrawable("#0F172A", if (activeFxCount > 0) "#38BDF8" else "#334155", 10f)
                setOnClickListener {
                    selectTrackByListPos(listPos)
                    showWorkspaceTab(3)
                }
            }
            val isAutoOpen = isSelected && pianoRoll.automationMode && currentWorkspaceTab == 1
            val btnAutoTrack = Button(this).apply {
                text = "Auto"
                textSize = 9.5f
                setPadding(0, 0, 0, 0)
                setTextColor(if (isAutoOpen) Color.BLACK else Color.parseColor("#F59E0B"))
                background = pillDrawable(if (isAutoOpen) "#F59E0B" else "#0F172A", "#F59E0B", 10f)
                setOnClickListener {
                    if (isSelected && pianoRoll.automationMode && currentWorkspaceTab == 1) {
                        closeAutomationMode(returnToPrevTab = true)
                    } else {
                        openAutomationForTrack(t, t.activeAutoParam)
                    }
                }
            }
            controls.addView(btnM, LinearLayout.LayoutParams(46, 46))
            controls.addView(btnS, LinearLayout.LayoutParams(46, 46).apply { marginStart = 4 })
            controls.addView(btnFx, LinearLayout.LayoutParams(62, 46).apply { marginStart = 4 })
            controls.addView(btnAutoTrack, LinearLayout.LayoutParams(62, 46).apply { marginStart = 4 })
            card.addView(controls)

            val slidersRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = android.view.Gravity.CENTER_VERTICAL
                setPadding(0, 6, 0, 0)
            }
            val volLabel = TextView(this).apply {
                text = "V"
                textSize = 10f
                setTextColor(Color.parseColor("#94A3B8"))
                setOnLongClickListener {
                    showSetAutomationMenu(it, t, 0, "Track Volume")
                    true
                }
            }
            val volBar = SeekBar(this).apply {
                max = 300
                progress = (t.volume * 100).toInt().coerceIn(0, 300)
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                        if (fromUser) {
                            t.volume = p / 100f
                            AudioEngine.nativeSetTrackVolume(t.index, t.volume)
                            scheduleAutoSave(250L)
                        }
                    }
                    override fun onStartTrackingTouch(sb: SeekBar?) { pushUndoSnapshot() }
                    override fun onStopTrackingTouch(sb: SeekBar?) {
                        triggerAutosave()
                        if (::mixerScroll.isInitialized && mixerScroll.visibility == View.VISIBLE) rebuildMixerPanel()
                    }
                })
                attachSliderGestures(
                    this,
                    defaultProgress = 100,
                    onLongPress = { showSetAutomationMenu(this, t, 0, "Track Volume") }
                ) {
                    t.volume = 1.0f
                    AudioEngine.nativeSetTrackVolume(t.index, 1.0f)
                    if (::mixerScroll.isInitialized && mixerScroll.visibility == View.VISIBLE) rebuildMixerPanel()
                    triggerAutosave()
                }
            }
            val panLabel = TextView(this).apply {
                text = "P"
                textSize = 10f
                setTextColor(Color.parseColor("#94A3B8"))
                setPadding(4, 0, 0, 0)
                setOnLongClickListener {
                    showSetAutomationMenu(it, t, 1, "Track Pan")
                    true
                }
            }
            val panBar = SeekBar(this).apply {
                max = 200
                progress = ((t.pan + 1f) * 100f).toInt().coerceIn(0, 200)
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 0.85f)
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                        if (fromUser) {
                            t.pan = ((p / 100f) - 1f).coerceIn(-1f, 1f)
                            AudioEngine.nativeSetTrackPan(t.index, t.pan)
                            scheduleAutoSave(250L)
                        }
                    }
                    override fun onStartTrackingTouch(sb: SeekBar?) { pushUndoSnapshot() }
                    override fun onStopTrackingTouch(sb: SeekBar?) {
                        triggerAutosave()
                        if (::mixerScroll.isInitialized && mixerScroll.visibility == View.VISIBLE) rebuildMixerPanel()
                    }
                })
                attachSliderGestures(
                    this,
                    defaultProgress = 100,
                    onLongPress = { showSetAutomationMenu(this, t, 1, "Track Pan") }
                ) {
                    t.pan = 0.0f
                    AudioEngine.nativeSetTrackPan(t.index, 0.0f)
                    if (::mixerScroll.isInitialized && mixerScroll.visibility == View.VISIBLE) rebuildMixerPanel()
                    triggerAutosave()
                }
            }
            slidersRow.addView(volLabel)
            slidersRow.addView(volBar)
            slidersRow.addView(panLabel)
            slidersRow.addView(panBar)
            card.addView(slidersRow)

            trackListContainer.addView(card, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = 6 })
        }
        if (::mixerScroll.isInitialized && mixerScroll.visibility == View.VISIBLE) {
            rebuildMixerPanel()
        }
    }

    private fun selectTrackByListPos(pos: Int, preservePianoViewport: Boolean = false) {
        if (pos !in tracks.indices) return
        isMasterSelected = false
        selectedTrackIdx = pos
        val t = tracks[pos]
        if (selectedClipId == null || t.clips.none { it.id == selectedClipId }) {
            selectedClipId = t.clips.firstOrNull()?.id
        }
        pianoRoll.bindTrack(t, selectedClipId, preserveViewport = preservePianoViewport)
        refreshAutoParamSpinner(t)
        rebuildTrackList()
        if (instrumentScroll.visibility == View.VISIBLE) rebuildInstrumentPanel()
        if (fxScroll.visibility == View.VISIBLE) rebuildFxPanel()
    }

    private fun syncTrackToEngine(t: DawTrackState) {
        val activeRecKeys = synchronized(activeRecNotes) {
            activeRecNotes.values
                .filter { it.track.index == t.index }
                .map { it.clip.id to Pair(it.relStep, it.note) }
                .toSet()
        }
        AudioEngine.nativeClearTrackEvents(t.index)
        for (clip in t.clips) {
            if (clip.muted) continue
            for ((relStep, note) in clip.notes) {
                if (relStep !in 0 until clip.lengthSteps) continue
                val pair = Pair(relStep, note)
                if (pair in clip.mutedNotes) continue
                if (Pair(clip.id, pair) in activeRecKeys) continue
                val beat = (clip.startStep + relStep) * 0.25
                val maxLen = (clip.lengthSteps - relStep).coerceAtLeast(1)
                val lenSteps = (clip.noteLengths[pair] ?: 1).coerceIn(1, maxLen)
                val durBeats = (lenSteps * 0.25 - 0.03).coerceAtLeast(0.18)
                AudioEngine.nativeAddTrackEvent(t.index, beat, 0x90, note, 105)
                AudioEngine.nativeAddTrackEvent(t.index, beat + durBeats, 0x80, note, 0)
            }
        }
        AudioEngine.nativeClearTrackAutomation(t.index)
        for ((paramId, lane) in t.automationLanes) {
            for ((step, value) in lane) {
                AudioEngine.nativeAddTrackAutomation(t.index, step * 0.25, paramId, value)
            }
        }
    }

    private fun addSamplerAdsrCard(parent: LinearLayout, t: DawTrackState) {
        val envView = EnvelopeView(this).apply {
            title = "Instrument ADSR"
            strokeColor = Color.parseColor("#38BDF8")
            setAdsr(t.samplerAttack, t.samplerDecay, t.samplerSustain, t.samplerRelease)
            onDragStart = { pushUndoSnapshot() }
        }
        val kA = RotaryKnobView(this).apply { label = "Atk"; defaultValue = 0.0f; value = t.samplerAttack; onDragStart = { pushUndoSnapshot() } }
        val kD = RotaryKnobView(this).apply { label = "Dec"; defaultValue = 0.25f; value = t.samplerDecay; onDragStart = { pushUndoSnapshot() } }
        val kS = RotaryKnobView(this).apply { label = "Sus"; defaultValue = 1.0f; value = t.samplerSustain; onDragStart = { pushUndoSnapshot() } }
        val kR = RotaryKnobView(this).apply { label = "Rel"; defaultValue = 0.22f; value = t.samplerRelease; onDragStart = { pushUndoSnapshot() } }

        fun pushAdsr() {
            AudioEngine.nativeSetSamplerAdsr(t.index, t.samplerAttack, t.samplerDecay, t.samplerSustain, t.samplerRelease)
            AudioEngine.nativeSetTrackSustainLoop(t.index, t.catalogItem.sustainLoop)
            envView.setAdsr(t.samplerAttack, t.samplerDecay, t.samplerSustain, t.samplerRelease)
            scheduleAutoSave(250L)
        }

        kA.onValueChanged = { t.samplerAttack = it; pushAdsr() }
        kD.onValueChanged = { t.samplerDecay = it; pushAdsr() }
        kS.onValueChanged = { t.samplerSustain = it; pushAdsr() }
        kR.onValueChanged = { t.samplerRelease = it; pushAdsr() }
        envView.onAdsrChanged = { a, d, s, r ->
            t.samplerAttack = a; t.samplerDecay = d; t.samplerSustain = s; t.samplerRelease = r
            kA.value = a; kD.value = d; kS.value = s; kR.value = r
            AudioEngine.nativeSetSamplerAdsr(t.index, a, d, s, r)
            scheduleAutoSave(250L)
        }

        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(12, 10, 12, 10)
            background = pillDrawable("#171E2B", "#283244", 12f)
        }
        card.addView(TextView(this).apply {
            text = "VOLUME ENVELOPE (Drag nodes or turn knobs)"
            setTextColor(Color.parseColor("#F59E0B"))
            textSize = 11f
            setPadding(0, 0, 0, 6)
        })
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        row.addView(envView, LinearLayout.LayoutParams(0, 145, 0.44f).apply { marginEnd = 8 })
        val kRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        kRow.addView(kA); kRow.addView(kD); kRow.addView(kS); kRow.addView(kR)
        row.addView(kRow, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 0.56f))
        card.addView(row)
        parent.addView(card, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = 8 })
    }

    private fun rebuildInstrumentPanel() {
        instrumentPanel.removeAllViews()
        val t = tracks.getOrNull(selectedTrackIdx) ?: return

        when (t.catalogItem.engineType) {
            DawEngineType.POLYSYNTH -> {
                SynthVstBuilder.build(
                    this,
                    instrumentPanel,
                    t,
                    onOpenAutomation = { autoParamId ->
                        openAutomationForTrack(t, autoParamId)
                    },
                    onBeforeEdit = {
                        pushUndoSnapshot()
                    },
                    onAfterEdit = {
                        scheduleAutoSave(250L)
                    },
                    onPresetApplied = {
                        t.sampleStatus = t.synth.presetName
                        rebuildTrackList()
                    }
                )
            }
            DawEngineType.GRAND -> {
                instrumentPanel.addView(TextView(this).apply {
                    text = "DOVE GRAND PIANO  •  ${t.sampleStatus}"
                    setTextColor(Color.parseColor("#F59E0B"))
                    textSize = 15f
                    setPadding(0, 0, 0, 6)
                })
                addSamplerAdsrCard(instrumentPanel, t)
            }
            DawEngineType.PADS -> {
                instrumentPanel.addView(TextView(this).apply {
                    text = "DOVE DRUM PADS (4x4 CC0 Percussion Kit)"
                    setTextColor(Color.parseColor("#EF4444"))
                    textSize = 15f
                    setPadding(0, 0, 0, 10)
                })
                val padNames = listOf(
                    "Kick", "Snare", "CH Hat", "OH Hat",
                    "Clap", "Timpani L", "Timpani H", "Claves",
                    "Quinto", "Conga", "Tumba", "Tamb",
                    "Cowbell", "Crash", "Triangle", "Guiro"
                )
                val grid = GridLayout(this).apply { columnCount = 4; rowCount = 4 }
                for (i in 0 until 16) {
                    val padBtn = Button(this).apply {
                        text = padNames[i]
                        textSize = 11f
                        setTextColor(Color.WHITE)
                        background = pillDrawable("#1E293B", "#EF4444", 12f)
                        setOnClickListener {
                            AudioEngine.nativePushTrackMidi(t.index, 0x90, 36 + i, 118)
                        }
                    }
                    grid.addView(padBtn, GridLayout.LayoutParams().apply {
                        width = 155
                        height = 95
                        setMargins(5, 5, 5, 5)
                    })
                }
                instrumentPanel.addView(grid)
                addSamplerAdsrCard(instrumentPanel, t)
            }
            DawEngineType.SAMPLER -> {
                instrumentPanel.addView(TextView(this).apply {
                    text = "${t.catalogItem.name} (${t.catalogItem.category})  •  ${t.sampleStatus}"
                    setTextColor(Color.parseColor(t.catalogItem.badgeColor))
                    textSize = 15f
                    setPadding(0, 0, 0, 6)
                })
                addSamplerAdsrCard(instrumentPanel, t)
            }
        }
    }

    private fun rebuildFxPanel() {
        fxPanel.removeAllViews()
        if (isMasterSelected) {
            fxPanel.addView(TextView(this).apply {
                text = "MASTER BUS FX RACK (8 SLOTS)"
                setTextColor(Color.parseColor("#F59E0B"))
                textSize = 14f
                setPadding(0, 0, 0, 8)
            })
            for (slot in 0 until 8) {
                addFxCardToPanel(
                    slot = slot,
                    slotLabel = "Master ${slot + 1}: ",
                    accentHex = "#F59E0B",
                    fxSlots = masterFxSlots,
                    fxEnabled = masterFxEnabled,
                    fxParams = masterFxParams,
                    onSlotChanged = { sIdx, fx, en -> AudioEngine.nativeSetMasterFxSlot(sIdx, fx.id, en) },
                    onParamChanged = { sIdx, pIdx, v -> AudioEngine.nativeSetMasterFxParam(sIdx, pIdx, v) }
                )
            }
            return
        }

        val t = tracks.getOrNull(selectedTrackIdx) ?: return
        fxPanel.addView(TextView(this).apply {
            text = "TRACK FX RACK (8 SLOTS) — ${t.name}"
            setTextColor(Color.parseColor("#38BDF8"))
            textSize = 14f
            setPadding(0, 0, 0, 8)
        })
        for (slot in 0 until 8) {
            addFxCardToPanel(
                slot = slot,
                slotLabel = "Slot ${slot + 1}: ",
                accentHex = "#38BDF8",
                fxSlots = t.fxSlots,
                fxEnabled = t.fxEnabled,
                fxParams = t.fxParams,
                onSlotChanged = { sIdx, fx, en -> AudioEngine.nativeSetFxSlot(t.index, sIdx, fx.id, en) },
                onParamChanged = { sIdx, pIdx, v -> AudioEngine.nativeSetFxParam(t.index, sIdx, pIdx, v) }
            )
        }
    }

    private fun reorderFxSlot(
        fromSlot: Int,
        toSlot: Int,
        fxSlots: Array<DawFx>,
        fxEnabled: BooleanArray,
        fxParams: Array<FloatArray>,
        onSlotChanged: (Int, DawFx, Boolean) -> Unit,
        onParamChanged: (Int, Int, Float) -> Unit
    ) {
        if (fromSlot == toSlot || fromSlot !in fxSlots.indices || toSlot !in fxSlots.indices) return
        pushUndoSnapshot()
        val movedFx = fxSlots[fromSlot]
        val movedEn = fxEnabled[fromSlot]
        val movedParams = fxParams[fromSlot].copyOf()
        if (fromSlot < toSlot) {
            for (i in fromSlot until toSlot) {
                fxSlots[i] = fxSlots[i + 1]
                fxEnabled[i] = fxEnabled[i + 1]
                fxParams[i] = fxParams[i + 1]
            }
        } else {
            for (i in fromSlot downTo toSlot + 1) {
                fxSlots[i] = fxSlots[i - 1]
                fxEnabled[i] = fxEnabled[i - 1]
                fxParams[i] = fxParams[i - 1]
            }
        }
        fxSlots[toSlot] = movedFx
        fxEnabled[toSlot] = movedEn
        fxParams[toSlot] = movedParams

        for (sl in fxSlots.indices) {
            val fx = fxSlots[sl]
            onSlotChanged(sl, fx, fx != DawFx.NONE && fxEnabled[sl])
            for (p in 0 until 8) {
                onParamChanged(sl, p, fxParams[sl][p])
            }
        }
        rebuildTrackList()
        rebuildFxPanel()
        triggerAutosave()
    }

    private fun addFxCardToPanel(
        slot: Int,
        slotLabel: String,
        accentHex: String,
        fxSlots: Array<DawFx>,
        fxEnabled: BooleanArray,
        fxParams: Array<FloatArray>,
        onSlotChanged: (Int, DawFx, Boolean) -> Unit,
        onParamChanged: (Int, Int, Float) -> Unit
    ) {
        val fxList = DawFx.values()
        val currentFx = fxSlots[slot]
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(10, 8, 10, 10)
            background = pillDrawable("#171E2B", if (currentFx != DawFx.NONE) accentHex else "#283244", 12f)
        }
        val topRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
        }
        val dragHandle = TextView(this).apply {
            text = "☰"
            setTextColor(Color.parseColor("#64748B"))
            textSize = 14f
            setPadding(4, 4, 10, 4)
        }
        topRow.addView(dragHandle)
        topRow.addView(TextView(this).apply {
            text = slotLabel
            setTextColor(Color.parseColor("#F59E0B"))
            textSize = 12f
            setPadding(0, 6, 8, 6)
        })
        topRow.addView(Spinner(this).apply {
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, fxList.map { it.displayName })
            setSelection(currentFx.ordinal)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) {
                    val chosen = fxList[pos]
                    if (fxSlots[slot] != chosen) {
                        pushUndoSnapshot()
                        fxSlots[slot] = chosen
                        onSlotChanged(slot, chosen, chosen != DawFx.NONE)
                        for (pIdx in 0 until 8) onParamChanged(slot, pIdx, fxParams[slot][pIdx])
                        rebuildTrackList()
                        rebuildFxPanel()
                        triggerAutosave()
                    }
                }
                override fun onNothingSelected(p: AdapterView<*>?) {}
            }
        })
        topRow.addView(Button(this).apply {
            text = "↑"
            textSize = 11f
            setPadding(0, 0, 0, 0)
            isEnabled = slot > 0
            setTextColor(if (slot > 0) Color.WHITE else Color.parseColor("#475569"))
            background = pillDrawable("#1E2334", "#334155", 8f)
            setOnClickListener {
                reorderFxSlot(slot, slot - 1, fxSlots, fxEnabled, fxParams, onSlotChanged, onParamChanged)
            }
        }, LinearLayout.LayoutParams(54, 54).apply { marginEnd = 4 })
        topRow.addView(Button(this).apply {
            text = "↓"
            textSize = 11f
            setPadding(0, 0, 0, 0)
            isEnabled = slot < fxSlots.lastIndex
            setTextColor(if (slot < fxSlots.lastIndex) Color.WHITE else Color.parseColor("#475569"))
            background = pillDrawable("#1E2334", "#334155", 8f)
            setOnClickListener {
                reorderFxSlot(slot, slot + 1, fxSlots, fxEnabled, fxParams, onSlotChanged, onParamChanged)
            }
        }, LinearLayout.LayoutParams(54, 54).apply { marginEnd = 6 })
        if (currentFx != DawFx.NONE) {
            topRow.addView(Button(this).apply {
                text = if (fxEnabled[slot]) "ON" else "OFF"
                textSize = 10f
                setTextColor(Color.WHITE)
                background = pillDrawable(if (fxEnabled[slot]) "#6D28D9" else "#475569", if (fxEnabled[slot]) "#A78BFA" else "#334155", 8f)
                setOnClickListener {
                    pushUndoSnapshot()
                    fxEnabled[slot] = !fxEnabled[slot]
                    onSlotChanged(slot, currentFx, fxEnabled[slot])
                    rebuildFxPanel()
                    triggerAutosave()
                }
            }, LinearLayout.LayoutParams(86, 60))
        }
        dragHandle.setOnTouchListener { _, ev ->
            if (ev.actionMasked == MotionEvent.ACTION_DOWN) {
                val clip = ClipData.newPlainText("FX_REORDER", "FX_REORDER:$slot")
                card.startDragAndDrop(clip, View.DragShadowBuilder(card), null, 0)
                true
            } else false
        }
        val baseCardBg = { pillDrawable("#171E2B", if (fxSlots[slot] != DawFx.NONE) accentHex else "#283244", 12f) }
        card.setOnDragListener { _, event ->
            when (event.action) {
                DragEvent.ACTION_DRAG_STARTED -> event.clipDescription?.label?.toString() == "FX_REORDER"
                DragEvent.ACTION_DRAG_ENTERED -> {
                    card.background = pillDrawable("#1E293B", "#38BDF8", 12f)
                    true
                }
                DragEvent.ACTION_DRAG_EXITED, DragEvent.ACTION_DRAG_ENDED -> {
                    card.background = baseCardBg()
                    true
                }
                DragEvent.ACTION_DROP -> {
                    card.background = baseCardBg()
                    val payload = event.clipData?.getItemAt(0)?.text?.toString() ?: return@setOnDragListener false
                    if (payload.startsWith("FX_REORDER:")) {
                        val fromSlot = payload.removePrefix("FX_REORDER:").toIntOrNull() ?: return@setOnDragListener false
                        reorderFxSlot(fromSlot, slot, fxSlots, fxEnabled, fxParams, onSlotChanged, onParamChanged)
                        true
                    } else false
                }
                else -> true
            }
        }
        card.addView(topRow)

        if (currentFx != DawFx.NONE) {
            val vis = FxVisualView(this).apply {
                fxType = currentFx
                params = fxParams[slot]
            }
            val synced = currentFx.supportsSync && fxParams[slot][6] >= 0.75f
            val controlsCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            if (currentFx.supportsSync) {
                val syncRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
                syncRow.addView(Button(this).apply {
                    text = if (synced) "Sync: ON" else "Sync: OFF"
                    textSize = 10f
                    setTextColor(Color.WHITE)
                    background = pillDrawable(if (synced) "#0284C7" else "#1E2334", if (synced) "#38BDF8" else "#475569", 8f)
                    setOnClickListener {
                        pushUndoSnapshot()
                        val next = if (synced) 0f else 1f
                        fxParams[slot][6] = next
                        onParamChanged(slot, 6, next)
                        onParamChanged(slot, 7, fxParams[slot][7])
                        rebuildFxPanel()
                        triggerAutosave()
                    }
                }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, 56).apply { marginEnd = 8 })
                if (synced) {
                    val curIdx = (fxParams[slot][7] * 7f).roundToInt().coerceIn(0, 7)
                    val rateSpin = Spinner(this).apply {
                        adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, SynthPresets.syncRateNames)
                        setSelection(curIdx)
                        onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                            override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) {
                                val target = pos / 7f
                                val oldIdx = (fxParams[slot][7] * 7f).roundToInt().coerceIn(0, 7)
                                if (oldIdx != pos) {
                                    pushUndoSnapshot()
                                    fxParams[slot][7] = target
                                    vis.invalidate()
                                    onParamChanged(slot, 7, target)
                                    triggerAutosave()
                                }
                            }
                            override fun onNothingSelected(p: AdapterView<*>?) {}
                        }
                    }
                    syncRow.addView(TextView(this).apply {
                        text = "Rate: "
                        textSize = 11f
                        setTextColor(Color.parseColor("#CBD5E1"))
                        setPadding(0, 12, 4, 0)
                    })
                    syncRow.addView(rateSpin)
                }
                controlsCol.addView(syncRow)
            }
            val knobRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            currentFx.paramNames.forEachIndexed { pid, pName ->
                if (synced && pid == 0) return@forEachIndexed
                knobRow.addView(RotaryKnobView(this).apply {
                    label = pName.substringBefore(' ')
                    defaultValue = DawFx.defaultParamArray()[pid]
                    value = fxParams[slot][pid]
                    onDragStart = { pushUndoSnapshot() }
                    onValueChanged = { v ->
                        fxParams[slot][pid] = v
                        vis.invalidate()
                        onParamChanged(slot, pid, v)
                        scheduleAutoSave(250L)
                    }
                })
            }
            controlsCol.addView(knobRow)
            val body = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, 6, 0, 0)
            }
            body.addView(vis, LinearLayout.LayoutParams(0, 140, 0.38f).apply { marginEnd = 8 })
            body.addView(controlsCol, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 0.62f))
            card.addView(body)
        }
        fxPanel.addView(card, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = 8 })
    }

    private fun dp(v: Float): Int = (v * resources.displayMetrics.density).toInt()

    private fun gainToFaderNorm(gain: Float): Float {
        if (gain <= 0.001f) return 0f
        val db = 20f * kotlin.math.log10(gain)
        return if (db <= 0f) {
            (((db + 60f) / 60f) * 0.745f + 0.005f).coerceIn(0.005f, 0.75f)
        } else {
            (0.75f + (db / 9.542425f) * 0.25f).coerceIn(0.75f, 1f)
        }
    }

    private fun faderNormToGain(norm: Float): Float {
        val n = norm.coerceIn(0f, 1f)
        if (n <= 0.005f) return 0f
        val db = if (n <= 0.75f) {
            ((n - 0.005f) / 0.745f) * 60f - 60f
        } else {
            ((n - 0.75f) / 0.25f) * 9.542425f
        }
        return 10.0.pow(db / 20.0).toFloat().coerceIn(0f, 3f)
    }

    private fun formatVolumeDb(gain: Float): String {
        if (gain <= 0.001f) return "-∞ dB"
        val db = 20f * kotlin.math.log10(gain)
        return when {
            kotlin.math.abs(db) < 0.05f -> "0.0 dB"
            db > 0f -> String.format(Locale.US, "+%.1f dB", db)
            else -> String.format(Locale.US, "%.1f dB", db)
        }
    }

    private fun formatPanLabel(pan: Float): String {
        val pct = kotlin.math.round(pan * 100f).toInt().coerceIn(-100, 100)
        return when {
            pct == 0 -> "Pan: C"
            pct < 0 -> "Pan: L${-pct}"
            else -> "Pan: R$pct"
        }
    }

    private fun showDbInputDialog(title: String, currentGain: Float, onCommit: (Float) -> Unit) {
        val currentText = if (currentGain <= 0.001f) "-inf" else {
            String.format(Locale.US, "%.1f", 20f * kotlin.math.log10(currentGain))
        }
        val input = EditText(this).apply {
            setText(currentText)
            selectAll()
            hint = "-60.0 to +9.5 or -inf"
            inputType = android.text.InputType.TYPE_CLASS_TEXT
            setTextColor(Color.WHITE)
            setHintTextColor(Color.parseColor("#64748B"))
        }
        showThemedDialog(
            AlertDialog.Builder(this)
                .setTitle("$title Volume (dB)")
                .setMessage("Enter dB (-60.0 to +9.5, or -inf):")
                .setView(input)
                .setPositiveButton("Set") { _, _ ->
                    val raw = input.text.toString().trim().lowercase(Locale.US)
                        .removeSuffix("db").trim().replace(',', '.')
                    val nextGain = if (raw == "-inf" || raw == "inf" || raw == "-∞") {
                        0f
                    } else {
                        val parsed = raw.toFloatOrNull()
                        if (parsed == null) {
                            Toast.makeText(this, "Invalid dB value", Toast.LENGTH_SHORT).show()
                            return@setPositiveButton
                        }
                        if (parsed <= -80f) 0f else 10.0.pow(parsed.coerceIn(-60f, 9.54f) / 20.0).toFloat().coerceIn(0f, 3f)
                    }
                    onCommit(nextGain)
                }
                .setNeutralButton("0 dB") { _, _ -> onCommit(1.0f) }
                .setNegativeButton("Cancel", null)
        )
    }

    private fun showPanInputDialog(title: String, currentPan: Float, onCommit: (Float) -> Unit) {
        val curPct = kotlin.math.round(currentPan * 100f).toInt().coerceIn(-100, 100)
        val input = EditText(this).apply {
            setText(curPct.toString())
            selectAll()
            hint = "-100..100, C, L50, R50"
            inputType = android.text.InputType.TYPE_CLASS_TEXT
            setTextColor(Color.WHITE)
            setHintTextColor(Color.parseColor("#64748B"))
        }
        showThemedDialog(
            AlertDialog.Builder(this)
                .setTitle("$title Panning")
                .setMessage("Enter pan (-100 Left .. 0 Center .. +100 Right, or L50 / C / R50):")
                .setView(input)
                .setPositiveButton("Set") { _, _ ->
                    val raw = input.text.toString().trim().uppercase(Locale.US).replace("%", "").trim()
                    val parsedPan = when {
                        raw == "C" || raw == "CENTER" -> 0f
                        raw.startsWith("L") -> raw.drop(1).trim().toFloatOrNull()?.let { (-it / 100f).coerceIn(-1f, 1f) }
                        raw.startsWith("R") -> raw.drop(1).trim().toFloatOrNull()?.let { (it / 100f).coerceIn(-1f, 1f) }
                        else -> raw.replace(',', '.').toFloatOrNull()?.let { (it / 100f).coerceIn(-1f, 1f) }
                    }
                    if (parsedPan == null) {
                        Toast.makeText(this, "Invalid pan value", Toast.LENGTH_SHORT).show()
                        return@setPositiveButton
                    }
                    onCommit(parsedPan)
                }
                .setNeutralButton("Center") { _, _ -> onCommit(0f) }
                .setNegativeButton("Cancel", null)
        )
    }

    private fun rebuildMixerPanel() {
        mixerPanel.removeAllViews()
        tracks.forEachIndexed { listPos, t ->
            val isSel = !isMasterSelected && listPos == selectedTrackIdx
            mixerPanel.addView(
                buildMixerStrip(
                    title = "${listPos + 1}. ${t.name}",
                    accentHex = t.catalogItem.badgeColor,
                    isSelected = isSel,
                    isMaster = false,
                    mute = t.mute,
                    solo = t.solo,
                    fxCount = t.fxSlots.count { it != DawFx.NONE },
                    volume = t.volume,
                    pan = t.pan,
                    onSelect = {
                        selectTrackByListPos(listPos)
                    },
                    onToggleMute = {
                        pushUndoSnapshot()
                        t.mute = !t.mute
                        AudioEngine.nativeSetTrackMute(t.index, t.mute)
                        rebuildTrackList()
                        triggerAutosave()
                    },
                    onToggleSolo = {
                        pushUndoSnapshot()
                        t.solo = !t.solo
                        AudioEngine.nativeSetTrackSolo(t.index, t.solo)
                        rebuildTrackList()
                        triggerAutosave()
                    },
                    onOpenFx = {
                        selectTrackByListPos(listPos)
                        showWorkspaceTab(3)
                    },
                    onVolumeChanged = { g, done ->
                        t.volume = g
                        AudioEngine.nativeSetTrackVolume(t.index, t.volume)
                        if (done) {
                            rebuildTrackList()
                            triggerAutosave()
                        } else {
                            scheduleAutoSave(250L)
                        }
                    },
                    onPanChanged = { p, done ->
                        t.pan = p
                        AudioEngine.nativeSetTrackPan(t.index, t.pan)
                        if (done) {
                            rebuildTrackList()
                            triggerAutosave()
                        } else {
                            scheduleAutoSave(250L)
                        }
                    }
                ),
                LinearLayout.LayoutParams(dp(122f), LinearLayout.LayoutParams.MATCH_PARENT).apply {
                    marginEnd = dp(6f)
                }
            )
        }

        mixerPanel.addView(
            buildMixerStrip(
                title = "MASTER",
                accentHex = "#F59E0B",
                isSelected = isMasterSelected,
                isMaster = true,
                mute = false,
                solo = false,
                fxCount = masterFxSlots.count { it != DawFx.NONE },
                volume = masterVolume,
                pan = masterPan,
                onSelect = {
                    isMasterSelected = true
                    rebuildTrackList()
                },
                onToggleMute = {},
                onToggleSolo = {},
                onOpenFx = {
                    isMasterSelected = true
                    rebuildTrackList()
                    showWorkspaceTab(3)
                },
                onVolumeChanged = { g, done ->
                    masterVolume = g
                    AudioEngine.nativeSetMasterVolume(masterVolume)
                    if (done) {
                        rebuildTrackList()
                        triggerAutosave()
                    } else {
                        scheduleAutoSave(250L)
                    }
                },
                onPanChanged = { p, done ->
                    masterPan = p
                    AudioEngine.nativeSetMasterPan(masterPan)
                    if (done) {
                        triggerAutosave()
                    } else {
                        scheduleAutoSave(250L)
                    }
                }
            ),
            LinearLayout.LayoutParams(dp(128f), LinearLayout.LayoutParams.MATCH_PARENT)
        )
    }

    private fun buildMixerStrip(
        title: String,
        accentHex: String,
        isSelected: Boolean,
        isMaster: Boolean,
        mute: Boolean,
        solo: Boolean,
        fxCount: Int,
        volume: Float,
        pan: Float,
        onSelect: () -> Unit,
        onToggleMute: () -> Unit,
        onToggleSolo: () -> Unit,
        onOpenFx: () -> Unit,
        onVolumeChanged: (Float, Boolean) -> Unit,
        onPanChanged: (Float, Boolean) -> Unit
    ): LinearLayout {
        val strip = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(8f), dp(8f), dp(8f), dp(8f))
            background = pillDrawable(
                if (isSelected) "#192234" else "#121722",
                if (isSelected) accentHex else "#283244",
                12f
            )
        }

        strip.addView(View(this).apply {
            setBackgroundColor(Color.parseColor(accentHex))
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(4f)).apply {
            bottomMargin = dp(6f)
        })

        strip.addView(TextView(this).apply {
            text = title
            textSize = 11.5f
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            setTextColor(if (isMaster) Color.parseColor("#F59E0B") else Color.WHITE)
            setTypeface(null, android.graphics.Typeface.BOLD)
            setPadding(dp(2f), 0, dp(2f), dp(6f))
            setOnClickListener { onSelect() }
        })

        val btnRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_HORIZONTAL
        }
        if (!isMaster) {
            btnRow.addView(Button(this).apply {
                text = "M"
                textSize = 10f
                setPadding(0, 0, 0, 0)
                setTextColor(Color.WHITE)
                background = pillDrawable(if (mute) "#DC2626" else "#0F172A", if (mute) "#F87171" else "#334155", 8f)
                setOnClickListener { onToggleMute() }
            }, LinearLayout.LayoutParams(dp(28f), dp(26f)).apply { marginEnd = dp(4f) })

            btnRow.addView(Button(this).apply {
                text = "S"
                textSize = 10f
                setPadding(0, 0, 0, 0)
                setTextColor(if (solo) Color.BLACK else Color.WHITE)
                background = pillDrawable(if (solo) "#F59E0B" else "#0F172A", if (solo) "#FBBF24" else "#334155", 8f)
                setOnClickListener { onToggleSolo() }
            }, LinearLayout.LayoutParams(dp(28f), dp(26f)).apply { marginEnd = dp(4f) })
        }
        btnRow.addView(Button(this).apply {
            text = if (fxCount > 0) "FX·$fxCount" else "FX"
            textSize = 9.5f
            setPadding(0, 0, 0, 0)
            setTextColor(if (fxCount > 0) Color.parseColor("#38BDF8") else Color.parseColor("#94A3B8"))
            background = pillDrawable("#0F172A", if (fxCount > 0) "#38BDF8" else "#334155", 8f)
            setOnClickListener { onOpenFx() }
        }, LinearLayout.LayoutParams(dp(if (isMaster) 72f else 42f), dp(26f)))
        strip.addView(btnRow, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = dp(8f)
        })

        var curVol = volume
        var curPan = pan

        val panValBtn = TextView(this).apply {
            text = formatPanLabel(curPan)
            textSize = 10.5f
            gravity = android.view.Gravity.CENTER
            setTextColor(Color.parseColor("#38BDF8"))
            setPadding(dp(4f), dp(4f), dp(4f), dp(4f))
            background = pillDrawable("#0B0F17", "#334155", 8f)
        }
        val panSeek = SeekBar(this).apply {
            max = 200
            progress = ((curPan + 1f) * 100f).toInt().coerceIn(0, 200)
            setPadding(dp(4f), dp(4f), dp(4f), dp(4f))
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                    if (fromUser) {
                        curPan = ((p / 100f) - 1f).coerceIn(-1f, 1f)
                        panValBtn.text = formatPanLabel(curPan)
                        onPanChanged(curPan, false)
                    }
                }
                override fun onStartTrackingTouch(sb: SeekBar?) { pushUndoSnapshot() }
                override fun onStopTrackingTouch(sb: SeekBar?) { onPanChanged(curPan, true) }
            })
            attachSliderGestures(this, defaultProgress = 100) {
                curPan = 0.0f
                panValBtn.text = formatPanLabel(0.0f)
                onPanChanged(0.0f, true)
            }
        }
        panValBtn.setOnClickListener {
            showPanInputDialog(title, curPan) { newPan ->
                pushUndoSnapshot()
                curPan = newPan
                panSeek.progress = ((newPan + 1f) * 100f).toInt().coerceIn(0, 200)
                panValBtn.text = formatPanLabel(newPan)
                onPanChanged(newPan, true)
            }
        }
        strip.addView(panValBtn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = dp(2f)
        })
        strip.addView(panSeek, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = dp(6f)
        })

        val dbValBtn = TextView(this).apply {
            text = formatVolumeDb(curVol)
            textSize = 11f
            gravity = android.view.Gravity.CENTER
            setTextColor(Color.parseColor("#F59E0B"))
            setPadding(dp(4f), dp(5f), dp(4f), dp(5f))
            background = pillDrawable("#0B0F17", "#334155", 8f)
        }
        val fader = VerticalFaderView(this).apply {
            accentColor = Color.parseColor(accentHex)
            unityNorm = 0.75f
            norm = gainToFaderNorm(curVol)
            onDragStart = { pushUndoSnapshot() }
            onValueChanged = { n ->
                curVol = faderNormToGain(n)
                dbValBtn.text = formatVolumeDb(curVol)
                onVolumeChanged(curVol, false)
            }
            onDragEnd = { onVolumeChanged(curVol, true) }
        }
        dbValBtn.setOnClickListener {
            showDbInputDialog(title, curVol) { newGain ->
                pushUndoSnapshot()
                curVol = newGain
                fader.norm = gainToFaderNorm(newGain)
                dbValBtn.text = formatVolumeDb(newGain)
                onVolumeChanged(newGain, true)
            }
        }

        strip.addView(fader, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f).apply {
            bottomMargin = dp(6f)
        })
        strip.addView(dbValBtn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        return strip
    }

    private fun saveWindowState() {
        getSharedPreferences("dove_ui_state", MODE_PRIVATE).edit()
            .putBoolean("keys_open", pianoKeyboard.visibility == View.VISIBLE)
            .putBoolean("browser_open", browserColumn.visibility == View.VISIBLE)
            .putFloat("track_bar_width", arrangementView.getBarWidthPx())
            .putFloat("track_row_height", arrangementView.getRowHeightPx())
            .putFloat("piano_zoom_x", pianoRoll.getZoomXFactor())
            .apply()
    }

    private fun restoreWindowState() {
        val prefs = getSharedPreferences("dove_ui_state", MODE_PRIVATE)
        val keysOpen = prefs.getBoolean("keys_open", true)
        pianoKeyboard.visibility = if (keysOpen) View.VISIBLE else View.GONE
        val browserOpen = prefs.getBoolean("browser_open", true)
        browserColumn.visibility = if (browserOpen) View.VISIBLE else View.GONE
        findViewById<Button>(R.id.btnToggleBrowser).text = if (browserOpen) "◀ Browser" else "▶ Browser"
        if (prefs.contains("track_bar_width")) {
            arrangementView.setZoomState(
                prefs.getFloat("track_bar_width", 210f),
                prefs.getFloat("track_row_height", 124f)
            )
        }
        if (prefs.contains("piano_zoom_x")) {
            pianoRoll.setZoomXFactor(prefs.getFloat("piano_zoom_x", 1.0f))
        }
    }

    private fun showUpgradeProDialog() {
        val statusMsg = if (billingManager.isProUnlocked) {
            "Dove Pro is unlocked on this device. You can create up to 64 tracks across all projects."
        } else {
            "Free includes all instruments, PolySynth, Mixer, FX racks, Automation, and WAV/M4A/FLAC/MIDI export with up to ${BillingManager.FREE_MAX_TRACKS} tracks.\n\nUnlock Dove Pro (${billingManager.proPriceLabel}, one-time purchase) for unlimited tracks (up to 64) with zero subscriptions."
        }
        val builder = AlertDialog.Builder(this)
            .setTitle(if (billingManager.isProUnlocked) "Dove Pro Unlocked" else "Upgrade to Dove Pro")
            .setMessage(statusMsg)
        if (!billingManager.isProUnlocked) {
            builder.setPositiveButton("Unlock Pro (${billingManager.proPriceLabel})") { _, _ ->
                billingManager.launchUpgradeFlow(this)
            }
            builder.setNeutralButton("Restore Purchase") { _, _ ->
                billingManager.restorePurchases(silent = false)
            }
            builder.setNegativeButton("Not Now", null)
        } else {
            builder.setPositiveButton("OK", null)
        }
        showThemedDialog(builder)
    }

    private fun showAboutAndLicensesDialog() {
        val msg = """
            Dove Mobile DAW v1.0.0 (com.semanticspace)

            Audio Engine: C++20 DSP + Google Oboe
            Billing: Google Play Billing Library
            Samples & Kits: Bundled CC0 / public-domain multi-sampled instruments & percussion kits under app assets.

            Privacy: Dove collects no personal data and stores all projects and exported audio locally on your device.
        """.trimIndent()
        showThemedDialog(
            AlertDialog.Builder(this)
                .setTitle("About & Licenses")
                .setMessage(msg)
                .setPositiveButton("Close", null)
        )
    }

    private fun pillDrawable(fillHex: String, strokeHex: String, radius: Float): GradientDrawable {
        return GradientDrawable().apply {
            setColor(Color.parseColor(fillHex))
            setStroke(2, Color.parseColor(strokeHex))
            cornerRadius = radius
        }
    }

    override fun onResume() {
        super.onResume()
        val ok = AudioEngine.nativeStart()
        AudioEngine.nativeSetMasterVolume(masterVolume)
        AudioEngine.nativeSetMasterPan(masterPan)
        for (t in tracks) {
            AudioEngine.nativeSetTrackActive(t.index, true)
            AudioEngine.nativeSetTrackInstrument(t.index, t.catalogItem.engineType.id)
            AudioEngine.nativeSetTrackVolume(t.index, t.volume)
            AudioEngine.nativeSetTrackPan(t.index, t.pan)
            AudioEngine.nativeSetSamplerAdsr(t.index, t.samplerAttack, t.samplerDecay, t.samplerSustain, t.samplerRelease)
            AudioEngine.nativeSetTrackSustainLoop(t.index, t.catalogItem.sustainLoop)
            if (t.catalogItem.engineType == DawEngineType.POLYSYNTH) {
                SynthPresets.syncSynthToEngine(t)
            }
            syncTrackToEngine(t)
        }
        audioStatus = if (ok) "Oboe ${AudioEngine.nativeGetSampleRate()}Hz" else "Audio failed"
        midiInputManager.start()
        uiHandler.post(playheadTicker)
        updateStatus()
        isActivityResumed = true
        pendingApprovedExport?.let { (uri, spec) ->
            pendingApprovedExport = null
            startExportWithProgress(uri, spec)
        }
    }

    override fun onPause() {
        isActivityResumed = false
        super.onPause()
        uiHandler.removeCallbacks(playheadTicker)
        uiHandler.removeCallbacks(debouncedAutosaveRunnable)
        saveWindowState()
        triggerAutosave(fromLifecyclePause = true)
        midiInputManager.stop()
        AudioEngine.nativeStop()
    }

    override fun onDestroy() {
        if (::billingManager.isInitialized) {
            billingManager.destroy()
        }
        super.onDestroy()
    }

    private fun updateStatus() {
        statusText.text = "$audioStatus | $midiStatus"
    }
}
