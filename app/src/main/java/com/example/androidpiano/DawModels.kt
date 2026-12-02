package com.example.androidpiano

enum class DawEngineType(val id: Int) {
    GRAND(0),
    POLYSYNTH(1),
    PADS(2),
    SAMPLER(3)
}

data class InstrumentCatalogItem(
    val id: String,
    val name: String,
    val category: String,
    val engineType: DawEngineType,
    val assetFolder: String? = null,
    val badgeColor: String = "#38BDF8",
    val sustainLoop: Boolean = false
)

object InstrumentCatalog {
    val items = listOf(
        InstrumentCatalogItem("grand", "Dove Grand Piano", "Keys", DawEngineType.GRAND, "piano", "#F59E0B"),
        InstrumentCatalogItem("polysynth", "Dove PolySynth", "Synth", DawEngineType.POLYSYNTH, null, "#38BDF8"),
        InstrumentCatalogItem("pads", "Dove Drum Pads", "Drums", DawEngineType.PADS, "pads", "#EF4444"),
        InstrumentCatalogItem("violin", "Dove Solo Violin", "Strings", DawEngineType.SAMPLER, "violin", "#A855F7", true),
        InstrumentCatalogItem("cello", "Dove Cello Section", "Strings", DawEngineType.SAMPLER, "cello", "#A855F7", true),
        InstrumentCatalogItem("harp", "Dove Concert Harp", "Strings", DawEngineType.SAMPLER, "harp", "#A855F7"),
        InstrumentCatalogItem("trumpet", "Dove Trumpet", "Brass", DawEngineType.SAMPLER, "trumpet", "#F97316", true),
        InstrumentCatalogItem("horn", "Dove French Horn", "Brass", DawEngineType.SAMPLER, "horn", "#F97316", true),
        InstrumentCatalogItem("flute", "Dove Concert Flute", "Woodwinds", DawEngineType.SAMPLER, "flute", "#38BDF8", true),
        InstrumentCatalogItem("clarinet", "Dove Clarinet", "Woodwinds", DawEngineType.SAMPLER, "clarinet", "#38BDF8", true),
        InstrumentCatalogItem("guitar", "Dove Acoustic Guitar", "Guitars", DawEngineType.SAMPLER, "guitar", "#EAB308"),
        InstrumentCatalogItem("bass", "Dove Upright Bass", "Bass", DawEngineType.SAMPLER, "bass", "#3B82F6"),
        InstrumentCatalogItem("marimba", "Dove Marimba", "Percussion", DawEngineType.SAMPLER, "marimba", "#EC4899"),
        InstrumentCatalogItem("erhu", "Dove Erhu", "Ethnic", DawEngineType.SAMPLER, "erhu", "#14B8A6", true),
        InstrumentCatalogItem("choir_mixed", "Dove Choir (Mixed)", "Choir", DawEngineType.SAMPLER, "choir_mixed", "#F472B6", true),
        InstrumentCatalogItem("choir_female", "Dove Choir (Female)", "Choir", DawEngineType.SAMPLER, "choir_female", "#F472B6", true),
        InstrumentCatalogItem("choir_male", "Dove Choir (Male)", "Choir", DawEngineType.SAMPLER, "choir_male", "#60A5FA", true)
    )
}

enum class DawFx(val id: Int, val displayName: String, val shortTag: String, val paramNames: List<String>, val supportsSync: Boolean = false) {
    NONE(0, "Empty Slot", "---", emptyList()),
    VERB(1, "Dove Verb", "VRB", listOf("Room Size", "Damping", "Pre-Delay", "Mix")),
    ECHO(2, "Dove Echo", "ECH", listOf("Time", "Feedback", "High Cut", "Ping-Pong", "Mix"), true),
    COMP(3, "Dove Comp", "CMP", listOf("Threshold", "Ratio", "Attack", "Release", "Makeup")),
    EQ(4, "Dove EQ", "EQ", listOf("Low (100Hz)", "Low-Mid (500Hz)", "High-Mid (2.5k)", "High (8k)")),
    CHORUS(5, "Dove Chorus", "CHR", listOf("Rate", "Depth", "Mix"), true),
    FLANGER(6, "Dove Flanger", "FLG", listOf("Rate", "Depth", "Feedback", "Mix"), true),
    DRIVE(7, "Dove Drive", "DRV", listOf("Drive", "Tone", "Mix"));

    companion object {
        fun defaultParamArray(): FloatArray = FloatArray(8) { idx ->
            when (idx) {
                6 -> 0f
                7 -> 4f / 7f
                else -> 0.45f
            }
        }
    }
}

data class SynthState(
    var presetName: String = "Init SuperSaw",
    var osc1Enabled: Boolean = true,
    var osc1Wave: Int = 4, // SuperSaw
    var osc1Level: Float = 0.85f,
    var osc1Coarse: Float = 0.5f,
    var osc1Detune: Float = 0.25f,
    var osc1Noise: Float = 0.0f,
    var osc2Enabled: Boolean = true,
    var osc2Wave: Int = 2, // Saw
    var osc2Level: Float = 0.6f,
    var osc2Coarse: Float = 0.5f,
    var osc2Detune: Float = 0.35f,
    var osc2Noise: Float = 0.0f,
    var subEnabled: Boolean = true,
    var subLevel: Float = 0.25f,
    var noiseEnabled: Boolean = true,
    var noiseLevel: Float = 0.03f,
    var fmAmount: Float = 0.2f,
    var filterModel: Int = 1, // LP 24dB
    var cutoff: Float = 0.72f,
    var resonance: Float = 0.28f,
    var filterDrive: Float = 0.15f,
    var volAttack: Float = 0.01f,
    var volDecay: Float = 0.35f,
    var volSustain: Float = 0.72f,
    var volRelease: Float = 0.35f,
    var modAttack: Float = 0.01f,
    var modDecay: Float = 0.4f,
    var modSustain: Float = 0.2f,
    var modRelease: Float = 0.3f,
    var lfo1Enabled: Boolean = true,
    var lfo1Wave: Int = 0,
    var lfo1Rate: Float = 0.2f,
    var lfo1Amount: Float = 1.0f,
    var lfo1Sync: Boolean = false,
    var lfo1SyncRateIdx: Int = 4,
    var lfo2Enabled: Boolean = true,
    var lfo2Wave: Int = 1,
    var lfo2Rate: Float = 0.1f,
    var lfo2Amount: Float = 1.0f,
    var lfo2Sync: Boolean = false,
    var lfo2SyncRateIdx: Int = 3,
    var modSources: IntArray = intArrayOf(3, 1, 2, 4, 0, 0, 0, 0),
    var modTargets: IntArray = intArrayOf(0, 0, 2, 0, 6, 7, 8, 10),
    var modAmounts: FloatArray = floatArrayOf(0.68f, 0.5f, 0.5f, 0.62f, 0.5f, 0.5f, 0.5f, 0.5f),
    var arpEnabled: Boolean = false,
    var arpMode: Int = 0,
    var arpRateIdx: Int = 6,
    var arpOctaves: Int = 2,
    var arpGate: Float = 0.65f,
    val synthFxSlots: Array<DawFx> = Array(3) { DawFx.NONE },
    val synthFxEnabled: BooleanArray = BooleanArray(3) { true },
    val synthFxParams: Array<FloatArray> = Array(3) { DawFx.defaultParamArray() }
)

object AutomationParams {
    val names = listOf(
        "Track Volume",
        "Track Pan",
        "Synth Cutoff",
        "Synth Resonance",
        "Synth Drive",
        "Synth FM/Fold",
        "Osc 1 Level",
        "Osc 2 Level",
        "LFO 1 Rate"
    )

    fun idsForEngine(type: DawEngineType): List<Int> = when (type) {
        DawEngineType.POLYSYNTH -> (0 until names.size).toList()
        else -> listOf(0, 1)
    }
}

data class DawClip(
    val id: Long,
    var startStep: Int,   // 16th-note step index (4 steps = 1 beat, 16 steps = 1 bar)
    var lengthSteps: Int, // bar/clip length in steps (grows cleanly if notes sustain)
    val notes: MutableSet<Pair<Int, Int>> = mutableSetOf(), // (relativeStep in 0 until lengthSteps, midiNote)
    val noteLengths: MutableMap<Pair<Int, Int>, Int> = mutableMapOf(), // optional duration in steps (>=1)
    var muted: Boolean = false,
    val mutedNotes: MutableSet<Pair<Int, Int>> = mutableSetOf()
)

data class DawTrackState(
    val index: Int,
    var name: String,
    var catalogItem: InstrumentCatalogItem,
    var volume: Float = 0.85f,
    var pan: Float = 0.0f,
    var mute: Boolean = false,
    var solo: Boolean = false,
    var armed: Boolean = false,
    var sampleStatus: String = "Ready",
    var samplerAttack: Float = 0.0f,
    var samplerDecay: Float = 0.25f,
    var samplerSustain: Float = 1.0f,
    var samplerRelease: Float = 0.22f,
    val synth: SynthState = SynthState(),
    val clips: MutableList<DawClip> = mutableListOf(),
    val notes: MutableSet<Pair<Int, Int>> = mutableSetOf(),
    val automation: MutableMap<Int, Float> = mutableMapOf(),
    val automationLanes: MutableMap<Int, MutableMap<Int, Float>> = mutableMapOf(),
    var activeAutoParam: Int = 0,
    val fxSlots: Array<DawFx> = Array(8) { DawFx.NONE },
    val fxEnabled: BooleanArray = BooleanArray(8) { true },
    val fxParams: Array<FloatArray> = Array(8) { DawFx.defaultParamArray() }
)

/**
 * Shared 1/2/3-tap detector supporting instant triple-tap while cleanly distinguishing
 * single-tap, double-tap, long-press, and drag/marquee gestures.
 */
class MultiTapDetector(
    private val onSingleTap: (Float, Float) -> Unit,
    private val onDoubleTap: (Float, Float) -> Unit,
    private val onTripleTap: ((Float, Float) -> Unit)? = null
) {
    private val handler = android.os.Handler(android.os.Looper.getMainLooper())
    private var tapCount = 0
    private var lastTapUpMs = 0L
    private var lastX = 0f
    private var lastY = 0f
    private var cancelled = false
    private var pendingRunnable: Runnable? = null

    fun currentTapCount(): Int = tapCount

    fun cancel() {
        cancelled = true
        tapCount = 0
        pendingRunnable?.let { handler.removeCallbacks(it) }
        pendingRunnable = null
    }

    fun onDown(x: Float, y: Float) {
        cancelled = false
        pendingRunnable?.let { handler.removeCallbacks(it) }
        pendingRunnable = null
        val now = android.os.SystemClock.uptimeMillis()
        val dist = kotlin.math.hypot(x - lastX, y - lastY)
        tapCount = if (now - lastTapUpMs <= 300L && dist <= 72f) tapCount + 1 else 1
        lastX = x
        lastY = y
    }

    fun onMovePastSlop() {
        if (!cancelled) cancel()
    }

    fun onUp(x: Float, y: Float) {
        if (cancelled || tapCount <= 0) return
        val count = tapCount
        lastTapUpMs = android.os.SystemClock.uptimeMillis()
        lastX = x
        lastY = y
        if (count >= 3 && onTripleTap != null) {
            tapCount = 0
            onTripleTap.invoke(x, y)
            return
        }
        if (count >= 2 && onTripleTap == null) {
            tapCount = 0
            onDoubleTap(x, y)
            return
        }
        val run = Runnable {
            pendingRunnable = null
            val finalCount = tapCount
            tapCount = 0
            if (finalCount == 1) onSingleTap(x, y)
            else if (finalCount == 2) onDoubleTap(x, y)
        }
        pendingRunnable = run
        handler.postDelayed(run, 250L)
    }
}
