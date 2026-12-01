package com.example.androidpiano

import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.DocumentsContract
import android.view.WindowManager
import android.widget.SeekBar
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import com.example.androidpiano.databinding.ActivityMainBinding
import kotlin.concurrent.thread

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var midiInputManager: MidiInputManager
    private val uiHandler = Handler(Looper.getMainLooper())

    private var transpose = 0
    private var velCurveIndex = 1
    private val velCurveNames = arrayOf("Soft", "Normal", "Loud", "Max")

    private var invertPedal = false
    private var uiSustainHold = false

    private val rangeOptions = intArrayOf(52, 36, 29, 21)
    private val rangeLabels = arrayOf("88 Keys", "61 Keys", "49 Keys", "36 Keys")
    private var rangeIdx = 0

    private val openInsLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            try {
                contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            } catch (_: Exception) {
            }
            InsRepository.saveUri(this, uri)
            loadInsUriAsync(uri)
        }
    }

    private val statsRunnable = object : Runnable {
        override fun run() {
            val sr = AudioEngine.nativeGetSampleRate()
            val fpb = AudioEngine.nativeGetFramesPerBurst()
            val voices = AudioEngine.nativeGetActiveVoiceCount()
            val api = if (AudioEngine.nativeIsAAudio()) "AAudio" else "OpenSL"
            val ms = if (sr > 0) (fpb * 2.0 * 1000.0 / sr) else 0.0
            binding.tvEngineStats.text = String.format("%s • %.1fms • %dv", api, ms, voices)
            updateSustainIndicator(AudioEngine.nativeIsSustainDown())
            uiHandler.postDelayed(this, 180)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        AudioEngine.nativeStart()
        AudioEngine.nativeSetMasterGain(2.8f)
        AudioEngine.nativeSetVelocityCurve(velCurveIndex)
        AudioEngine.nativeSetReverbWet(0.12f)

        setupControls()
        setupKeyboardAndMidi()
        autoLoadIns()
    }

    override fun onResume() {
        super.onResume()
        uiHandler.post(statsRunnable)
    }

    override fun onPause() {
        super.onPause()
        uiHandler.removeCallbacks(statsRunnable)
    }

    override fun onDestroy() {
        midiInputManager.stop()
        AudioEngine.nativeStop()
        super.onDestroy()
    }

    private fun setupControls() {
        binding.btnLoadIns.setOnClickListener {
            val initialUri = Uri.parse("content://com.android.externalstorage.documents/document/primary%3AMusic%2FPianoOne_SampleSet")
            val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "*/*"
                putExtra(DocumentsContract.EXTRA_INITIAL_URI, initialUri)
            }
            openInsLauncher.launch(arrayOf("*/*"))
            // Note: ActivityResultContracts.OpenDocument() handles standard picker cleanly
            @Suppress("UNUSED_VARIABLE") val unused = intent
        }

        binding.seekVolume.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                val pct = 50 + progress
                binding.tvVolumeLabel.text = "Vol ${pct}%"
                AudioEngine.nativeSetMasterGain(pct / 100.0f)
            }
            override fun onStartTrackingTouch(sb: SeekBar?) {}
            override fun onStopTrackingTouch(sb: SeekBar?) {}
        })

        binding.seekReverb.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                binding.tvReverbLabel.text = "Rev ${progress}%"
                AudioEngine.nativeSetReverbWet(progress / 100.0f)
            }
            override fun onStartTrackingTouch(sb: SeekBar?) {}
            override fun onStopTrackingTouch(sb: SeekBar?) {}
        })

        binding.btnVelCurve.setOnClickListener {
            velCurveIndex = (velCurveIndex + 1) % velCurveNames.size
            binding.btnVelCurve.text = "Curve: ${velCurveNames[velCurveIndex]}"
            AudioEngine.nativeSetVelocityCurve(velCurveIndex)
        }

        binding.btnTransDown.setOnClickListener {
            transpose = (transpose - 1).coerceIn(-12, 12)
            updateTransposeUi()
        }
        binding.btnTransUp.setOnClickListener {
            transpose = (transpose + 1).coerceIn(-12, 12)
            updateTransposeUi()
        }
        binding.tvTranspose.setOnClickListener {
            transpose = 0
            updateTransposeUi()
        }

        binding.btnSustain.setOnClickListener {
            uiSustainHold = !uiSustainHold
            AudioEngine.nativePushMidi(0xB0, 64, if (uiSustainHold) 127 else 0)
            binding.pianoKeyboard.setSustainPedal(AudioEngine.nativeIsSustainDown())
            updateSustainIndicator(AudioEngine.nativeIsSustainDown())
        }

        binding.btnInvertPedal.setOnClickListener {
            invertPedal = !invertPedal
            binding.btnInvertPedal.text = if (invertPedal) "Inv: Y" else "Inv: N"
            AudioEngine.nativeSetInvertSustain(invertPedal)
            binding.pianoKeyboard.setSustainPedal(AudioEngine.nativeIsSustainDown())
        }

        binding.btnKeyRange.setOnClickListener {
            rangeIdx = (rangeIdx + 1) % rangeOptions.size
            binding.btnKeyRange.text = rangeLabels[rangeIdx]
            binding.pianoKeyboard.visibleWhiteKeys = rangeOptions[rangeIdx]
        }

        binding.btnPanic.setOnClickListener {
            uiSustainHold = false
            AudioEngine.nativeAllNotesOff()
            binding.pianoKeyboard.clearAllVisuals()
            binding.overviewStrip.clearAll()
            updateSustainIndicator(false)
        }
    }

    private fun updateTransposeUi() {
        val sign = if (transpose > 0) "+" else ""
        binding.tvTranspose.text = "Tr: $sign$transpose"
        AudioEngine.nativeSetTranspose(transpose)
    }

    private fun updateSustainIndicator(down: Boolean) {
        if (down) {
            binding.btnSustain.text = "Sustain: ON"
            binding.btnSustain.setBackgroundColor(Color.parseColor("#00796B"))
        } else {
            binding.btnSustain.text = "Sustain: OFF"
            binding.btnSustain.setBackgroundColor(Color.parseColor("#262C38"))
        }
    }

    private fun setupKeyboardAndMidi() {
        binding.pianoKeyboard.onTouchNote = { note, vel, isOn ->
            val status = if (isOn) 0x90 else 0x80
            AudioEngine.nativePushMidi(status, note, vel)
            binding.overviewStrip.setNoteActive(note, isOn)
            if (isOn) {
                val layer = ((vel * 4) / 128).coerceIn(0, 3) + 1
                binding.tvNoteReadout.text = "${PianoKeyboardView.noteName(note)} ($note) v$vel L$layer"
            }
        }

        binding.pianoKeyboard.onViewportChanged = { offset, vis ->
            binding.overviewStrip.setViewport(offset, vis)
        }

        binding.overviewStrip.onSeekWhiteOffset = { newOffset ->
            binding.pianoKeyboard.scrollWhiteOffset = newOffset
        }

        midiInputManager = MidiInputManager(
            context = this,
            onDeviceStatusChanged = { status ->
                binding.tvMidiStatus.text = status
            },
            onNoteVisual = { note, vel, isOn ->
                binding.pianoKeyboard.setMidiNoteState(note, isOn)
                binding.overviewStrip.setNoteActive(note, isOn)
                if (isOn) {
                    val layer = ((vel * 4) / 128).coerceIn(0, 3) + 1
                    binding.tvNoteReadout.text = "${PianoKeyboardView.noteName(note)} ($note) v$vel L$layer"
                }
            },
            onSustainChanged = { _ ->
                val effective = AudioEngine.nativeIsSustainDown()
                binding.pianoKeyboard.setSustainPedal(effective)
                updateSustainIndicator(effective)
            }
        )
        midiInputManager.start()
    }

    private fun autoLoadIns() {
        val savedUri = InsRepository.getSavedUri(this)
        if (savedUri != null) {
            loadInsUriAsync(savedUri)
            return
        }
        thread {
            val res = InsRepository.tryLoadDefaultPath()
            if (res != null && res.success) {
                runOnUiThread { applyLoadResult(res) }
            }
        }
    }

    private fun loadInsUriAsync(uri: Uri) {
        binding.tvInsStatus.text = "Loading .ins..."
        thread {
            val res = InsRepository.loadFromUri(this, uri)
            runOnUiThread { applyLoadResult(res) }
        }
    }

    private fun applyLoadResult(res: InsRepository.LoadResult) {
        if (res.success) {
            val keys = if (res.layers > 0) res.samples / res.layers else res.samples
            binding.tvInsStatus.text = "${res.displayName} • ${keys}k × ${res.layers}L (DFD)"
            binding.tvInsStatus.setTextColor(Color.parseColor("#81C784"))
        } else {
            binding.tvInsStatus.text = "Failed to load ${res.displayName}"
            binding.tvInsStatus.setTextColor(Color.parseColor("#E57373"))
            Toast.makeText(this, "Could not load .ins file", Toast.LENGTH_SHORT).show()
        }
    }
}
