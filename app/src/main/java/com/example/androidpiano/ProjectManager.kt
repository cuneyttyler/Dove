package com.example.androidpiano

import android.content.Context
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

enum class ExportFormat(
    val label: String,
    val ext: String,
    val bitDepth: Int = 16,
    val mimeType: String = "audio/wav"
) {
    WAV_16("WAV (16-bit PCM)", "wav", 16, "audio/wav"),
    WAV_24("WAV (24-bit PCM)", "wav", 24, "audio/wav"),
    WAV_32F("WAV (32-bit Float)", "wav", 32, "audio/wav"),
    M4A_AAC("M4A (AAC 256kbps)", "m4a", 16, "audio/mp4"),
    FLAC("FLAC (Lossless 16-bit)", "flac", 16, "audio/flac"),
    AIFF_16("AIFF (16-bit PCM)", "aiff", 16, "audio/aiff"),
    MIDI("MIDI (.mid Standard)", "mid", 16, "audio/midi")
}

object ProjectManager {

    fun getProjectsDir(context: Context): File {
        val dir = File(context.getExternalFilesDir(null) ?: context.filesDir, "projects")
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    fun getExportsDir(context: Context): File {
        val dir = File(context.getExternalFilesDir(null) ?: context.filesDir, "exports")
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    fun listRecentProjects(context: Context): List<File> {
        return getProjectsDir(context)
            .listFiles { f -> f.name.endsWith(".dove", ignoreCase = true) && f.name != "autosave_checkpoint.dove" }
            ?.sortedByDescending { it.lastModified() }
            ?: emptyList()
    }

    private fun autosaveFile(context: Context): File = File(getProjectsDir(context), "autosave_checkpoint.dove")

    fun autosaveLastModified(context: Context): Long {
        val f = autosaveFile(context)
        return if (f.exists()) f.lastModified() else 0L
    }

    fun loadAutosaveCheckpoint(context: Context): LoadedProject? {
        val f = autosaveFile(context)
        if (f.exists()) {
            loadProjectFromFile(f)?.let { return it }
        }
        val tmp = File(getProjectsDir(context), "autosave_checkpoint.dove.tmp")
        return if (tmp.exists()) loadProjectFromFile(tmp) else null
    }

    private fun writeFileAtomic(target: File, text: String) {
        val tmp = File(target.parentFile, "${target.name}.tmp")
        tmp.writeText(text)
        if (target.exists()) target.delete()
        if (!tmp.renameTo(target)) {
            target.writeText(text)
            tmp.delete()
        }
    }

    fun saveAutosaveCheckpoint(
        context: Context,
        name: String,
        bpm: Float,
        tracks: List<DawTrackState>,
        rangeStartStep: Int = 0,
        rangeEndStep: Int = 64,
        selectedTrackIdx: Int = 0,
        selectedClipId: Long? = null,
        masterVolume: Float = 1.0f,
        masterPan: Float = 0.0f,
        masterFxSlots: Array<DawFx>? = null,
        masterFxEnabled: BooleanArray? = null,
        masterFxParams: Array<FloatArray>? = null
    ) {
        val cleanName = name.ifBlank { "Untitled" }
        writeFileAtomic(
            autosaveFile(context),
            serializeProjectJson(
                cleanName, bpm, tracks, rangeStartStep, rangeEndStep,
                selectedTrackIdx, selectedClipId, masterVolume, masterPan,
                masterFxSlots, masterFxEnabled, masterFxParams
            )
        )
    }

    fun saveProject(
        context: Context,
        name: String,
        bpm: Float,
        tracks: List<DawTrackState>,
        rangeStartStep: Int = 0,
        rangeEndStep: Int = 64,
        selectedTrackIdx: Int = 0,
        selectedClipId: Long? = null,
        masterVolume: Float = 1.0f,
        masterPan: Float = 0.0f,
        masterFxSlots: Array<DawFx>? = null,
        masterFxEnabled: BooleanArray? = null,
        masterFxParams: Array<FloatArray>? = null
    ): File {
        val safeName = name.replace(Regex("[^a-zA-Z0-9_-]"), "_").ifBlank { "Untitled" }
        val file = File(getProjectsDir(context), "$safeName.dove")
        writeFileAtomic(
            file,
            serializeProjectJson(
                safeName, bpm, tracks, rangeStartStep, rangeEndStep,
                selectedTrackIdx, selectedClipId, masterVolume, masterPan,
                masterFxSlots, masterFxEnabled, masterFxParams
            )
        )
        return file
    }

    fun serializeProjectJson(
        name: String,
        bpm: Float,
        tracks: List<DawTrackState>,
        rangeStartStep: Int = 0,
        rangeEndStep: Int = 64,
        selectedTrackIdx: Int = 0,
        selectedClipId: Long? = null,
        masterVolume: Float = 1.0f,
        masterPan: Float = 0.0f,
        masterFxSlots: Array<DawFx>? = null,
        masterFxEnabled: BooleanArray? = null,
        masterFxParams: Array<FloatArray>? = null
    ): String {
        val root = JSONObject()
        root.put("v", 2)
        root.put("name", name)
        root.put("bpm", bpm.toDouble())
        root.put("rangeStartStep", rangeStartStep)
        root.put("rangeEndStep", rangeEndStep)
        root.put("selectedTrackIdx", selectedTrackIdx)
        root.put("selectedClipId", selectedClipId ?: -1L)
        root.put("masterVolume", masterVolume.toDouble())
        root.put("masterPan", masterPan.toDouble())

        if (masterFxSlots != null && masterFxEnabled != null && masterFxParams != null) {
            val mFxArr = JSONArray()
            for (slot in 0 until 8) {
                val fx = masterFxSlots[slot]
                if (fx != DawFx.NONE) {
                    val fj = JSONObject()
                    fj.put("slot", slot)
                    fj.put("fxId", fx.id)
                    fj.put("enabled", masterFxEnabled[slot])
                    val pArr = JSONArray()
                    for (p in masterFxParams[slot]) pArr.put(p.toDouble())
                    fj.put("params", pArr)
                    mFxArr.put(fj)
                }
            }
            root.put("masterFx", mFxArr)
        }

        val tArr = JSONArray()
        for (t in tracks) {
            val tj = JSONObject()
            tj.put("index", t.index)
            tj.put("name", t.name)
            tj.put("instrumentId", t.catalogItem.id)
            tj.put("volume", t.volume.toDouble())
            tj.put("pan", t.pan.toDouble())
            tj.put("mute", t.mute)
            tj.put("solo", t.solo)
            tj.put("presetName", t.synth.presetName)
            tj.put("sA", t.samplerAttack.toDouble())
            tj.put("sD", t.samplerDecay.toDouble())
            tj.put("sS", t.samplerSustain.toDouble())
            tj.put("sR", t.samplerRelease.toDouble())
            tj.put("activeAutoParam", t.activeAutoParam)

            // Full SynthState
            val s = t.synth
            val sj = JSONObject()
            sj.put("presetName", s.presetName)
            sj.put("o1En", s.osc1Enabled); sj.put("o1w", s.osc1Wave); sj.put("o1l", s.osc1Level.toDouble()); sj.put("o1c", s.osc1Coarse.toDouble()); sj.put("o1d", s.osc1Detune.toDouble()); sj.put("o1n", s.osc1Noise.toDouble())
            sj.put("o2En", s.osc2Enabled); sj.put("o2w", s.osc2Wave); sj.put("o2l", s.osc2Level.toDouble()); sj.put("o2c", s.osc2Coarse.toDouble()); sj.put("o2d", s.osc2Detune.toDouble()); sj.put("o2n", s.osc2Noise.toDouble())
            sj.put("subEn", s.subEnabled); sj.put("sub", s.subLevel.toDouble()); sj.put("noiseEn", s.noiseEnabled); sj.put("noise", s.noiseLevel.toDouble()); sj.put("fm", s.fmAmount.toDouble())
            sj.put("fmType", s.filterModel); sj.put("cut", s.cutoff.toDouble()); sj.put("res", s.resonance.toDouble()); sj.put("drv", s.filterDrive.toDouble())
            sj.put("vA", s.volAttack.toDouble()); sj.put("vD", s.volDecay.toDouble()); sj.put("vS", s.volSustain.toDouble()); sj.put("vR", s.volRelease.toDouble())
            sj.put("mA", s.modAttack.toDouble()); sj.put("mD", s.modDecay.toDouble()); sj.put("mS", s.modSustain.toDouble()); sj.put("mR", s.modRelease.toDouble())
            sj.put("lfo1On", s.lfo1Enabled); sj.put("lfo1W", s.lfo1Wave); sj.put("lfo1R", s.lfo1Rate.toDouble())
            sj.put("lfo1A", s.lfo1Amount.toDouble()); sj.put("lfo1Sy", s.lfo1Sync); sj.put("lfo1Sr", s.lfo1SyncRateIdx)
            sj.put("lfo2On", s.lfo2Enabled); sj.put("lfo2W", s.lfo2Wave); sj.put("lfo2R", s.lfo2Rate.toDouble())
            sj.put("lfo2A", s.lfo2Amount.toDouble()); sj.put("lfo2Sy", s.lfo2Sync); sj.put("lfo2Sr", s.lfo2SyncRateIdx)
            sj.put("arpOn", s.arpEnabled); sj.put("arpM", s.arpMode); sj.put("arpR", s.arpRateIdx); sj.put("arpO", s.arpOctaves); sj.put("arpG", s.arpGate.toDouble())
            val ms = JSONArray(); val mt = JSONArray(); val ma = JSONArray()
            for (k in 0 until 8) { ms.put(s.modSources[k]); mt.put(s.modTargets[k]); ma.put(s.modAmounts[k].toDouble()) }
            sj.put("ms", ms); sj.put("mt", mt); sj.put("ma", ma)
            val sfxArr = JSONArray()
            for (sl in 0 until 3) {
                val sf = JSONObject()
                sf.put("id", s.synthFxSlots[sl].id)
                sf.put("en", s.synthFxEnabled[sl])
                val sp = JSONArray()
                for (pv in s.synthFxParams[sl]) sp.put(pv.toDouble())
                sf.put("p", sp)
                sfxArr.put(sf)
            }
            sj.put("sfx", sfxArr)
            tj.put("synthState", sj)

            // Automation lanes
            val autoObj = JSONObject()
            for ((pid, lane) in t.automationLanes) {
                val lArr = JSONArray()
                for ((step, v) in lane) {
                    lArr.put(JSONObject().put("s", step).put("v", v.toDouble()))
                }
                autoObj.put(pid.toString(), lArr)
            }
            tj.put("automationLanes", autoObj)

            val cArr = JSONArray()
            for (clip in t.clips) {
                val cj = JSONObject()
                cj.put("id", clip.id)
                cj.put("start", clip.startStep)
                cj.put("len", clip.lengthSteps)
                if (clip.muted) cj.put("muted", true)
                val cnArr = JSONArray()
                for ((step, note) in clip.notes) {
                    val key = Pair(step, note)
                    val nj = JSONObject().put("s", step).put("n", note)
                    val len = clip.noteLengths[key] ?: 1
                    if (len > 1) nj.put("l", len)
                    if (key in clip.mutedNotes) nj.put("m", true)
                    cnArr.put(nj)
                }
                cj.put("notes", cnArr)
                cArr.put(cj)
            }
            tj.put("clips", cArr)

            val fxArr = JSONArray()
            for (slot in 0 until 8) {
                val fx = t.fxSlots[slot]
                if (fx != DawFx.NONE) {
                    val fj = JSONObject()
                    fj.put("slot", slot)
                    fj.put("fxId", fx.id)
                    fj.put("enabled", t.fxEnabled[slot])
                    val pArr = JSONArray()
                    for (p in t.fxParams[slot]) pArr.put(p.toDouble())
                    fj.put("params", pArr)
                    fxArr.put(fj)
                }
            }
            tj.put("fx", fxArr)
            tArr.put(tj)
        }
        root.put("tracks", tArr)
        return root.toString(2)
    }

    data class LoadedProject(
        val name: String,
        val bpm: Float,
        val trackSpecs: List<LoadedTrackSpec>,
        val rangeStartStep: Int = 0,
        val rangeEndStep: Int = 64,
        val selectedTrackIdx: Int = 0,
        val selectedClipId: Long? = null,
        val masterVolume: Float = 1.0f,
        val masterPan: Float = 0.0f,
        val masterFx: List<Triple<Int, Int, FloatArray>> = emptyList(),
        val masterFxEnabled: Map<Int, Boolean> = emptyMap()
    )

    data class LoadedTrackSpec(
        val engineIdx: Int = -1,
        val instrumentId: String,
        val name: String,
        val volume: Float,
        val pan: Float,
        val mute: Boolean,
        val solo: Boolean,
        val presetName: String,
        val sA: Float,
        val sD: Float,
        val sS: Float,
        val sR: Float,
        val clips: List<DawClip>,
        val fx: List<Triple<Int, Int, FloatArray>>,
        val activeAutoParam: Int = 0,
        val automationLanes: Map<Int, MutableMap<Int, Float>> = emptyMap(),
        val synthState: SynthState? = null,
        val fxEnabled: Map<Int, Boolean> = emptyMap()
    )

    fun loadProjectFromFile(file: File): LoadedProject? = parseProjectJson(file.readText())

    fun loadProjectFromUri(context: Context, uri: Uri): LoadedProject? {
        val text = context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
            ?: return null
        return parseProjectJson(text)
    }

    fun parseProjectJson(jsonStr: String): LoadedProject? {
        return try {
            val root = JSONObject(jsonStr)
            val schemaVer = root.optInt("v", 1)
            val name = root.optString("name", "Project")
            val bpm = root.optDouble("bpm", 120.0).toFloat()
            val rangeStart = root.optInt("rangeStartStep", 0)
            val rangeEnd = root.optInt("rangeEndStep", 64)
            val selTrack = root.optInt("selectedTrackIdx", 0)
            val selClipRaw = root.optLong("selectedClipId", -1L)
            val selClip = if (selClipRaw >= 0) selClipRaw else null
            val masterVol = root.optDouble("masterVolume", 1.0).toFloat()
            val masterPan = root.optDouble("masterPan", 0.0).toFloat()
            val mFxList = mutableListOf<Triple<Int, Int, FloatArray>>()
            val mFxEnabledMap = mutableMapOf<Int, Boolean>()
            val mFxArr = root.optJSONArray("masterFx") ?: JSONArray()
            for (j in 0 until mFxArr.length()) {
                val fj = mFxArr.getJSONObject(j)
                val slot = fj.getInt("slot")
                val pArr = fj.optJSONArray("params") ?: JSONArray()
                val params = FloatArray(8) { idx ->
                    if (idx < pArr.length()) pArr.getDouble(idx).toFloat() else when (idx) {
                        6 -> 0f; 7 -> 4f / 7f; else -> 0.45f
                    }
                }
                mFxList.add(Triple(slot, fj.getInt("fxId"), params))
                mFxEnabledMap[slot] = fj.optBoolean("enabled", true)
            }

            val tArr = root.getJSONArray("tracks")
            val specs = mutableListOf<LoadedTrackSpec>()
            for (i in 0 until tArr.length()) {
                val tj = tArr.getJSONObject(i)
                val clips = mutableListOf<DawClip>()
                val cArr = tj.optJSONArray("clips")
                if (cArr != null) {
                    for (c in 0 until cArr.length()) {
                        val cj = cArr.getJSONObject(c)
                        val clipNotes = mutableSetOf<Pair<Int, Int>>()
                        val clipLens = mutableMapOf<Pair<Int, Int>, Int>()
                        val clipMutedNotes = mutableSetOf<Pair<Int, Int>>()
                        val cnArr = cj.optJSONArray("notes") ?: JSONArray()
                        for (j in 0 until cnArr.length()) {
                            val nj = cnArr.getJSONObject(j)
                            val key = Pair(nj.getInt("s"), nj.getInt("n"))
                            clipNotes.add(key)
                            val len = nj.optInt("l", 1)
                            if (len > 1) clipLens[key] = len
                            if (nj.optBoolean("m", false)) clipMutedNotes.add(key)
                        }
                        clips.add(
                            DawClip(
                                cj.optLong("id", System.nanoTime()),
                                cj.getInt("start"),
                                cj.getInt("len"),
                                clipNotes,
                                clipLens,
                                cj.optBoolean("muted", false),
                                clipMutedNotes
                            )
                        )
                    }
                } else {
                    val notes = mutableSetOf<Pair<Int, Int>>()
                    val nArr = tj.optJSONArray("notes") ?: JSONArray()
                    for (j in 0 until nArr.length()) {
                        val nj = nArr.getJSONObject(j)
                        notes.add(Pair(nj.getInt("s"), nj.getInt("n")))
                    }
                    if (notes.isNotEmpty()) clips.add(DawClip(System.nanoTime(), 0, 16, notes))
                }
                val fxList = mutableListOf<Triple<Int, Int, FloatArray>>()
                val fxEnabledMap = mutableMapOf<Int, Boolean>()
                val fxArr = tj.optJSONArray("fx") ?: JSONArray()
                for (j in 0 until fxArr.length()) {
                    val fj = fxArr.getJSONObject(j)
                    val slot = fj.getInt("slot")
                    val pArr = fj.optJSONArray("params") ?: JSONArray()
                    val params = FloatArray(8) { idx ->
                        if (idx < pArr.length()) pArr.getDouble(idx).toFloat() else when (idx) {
                            6 -> 0f; 7 -> 4f / 7f; else -> 0.45f
                        }
                    }
                    fxList.add(Triple(slot, fj.getInt("fxId"), params))
                    fxEnabledMap[slot] = fj.optBoolean("enabled", true)
                }
                val autoMap = mutableMapOf<Int, MutableMap<Int, Float>>()
                val autoObj = tj.optJSONObject("automationLanes")
                if (autoObj != null) {
                    val keys = autoObj.keys()
                    while (keys.hasNext()) {
                        val k = keys.next()
                        val pid = k.toIntOrNull() ?: continue
                        val arr = autoObj.optJSONArray(k) ?: continue
                        val lane = mutableMapOf<Int, Float>()
                        for (idx in 0 until arr.length()) {
                            val pt = arr.getJSONObject(idx)
                            lane[pt.getInt("s")] = pt.getDouble("v").toFloat()
                        }
                        autoMap[pid] = lane
                    }
                }
                val synthState = tj.optJSONObject("synthState")?.let { sj ->
                    val st = SynthState(
                        presetName = sj.optString("presetName", tj.optString("presetName", "Init SuperSaw")),
                        osc1Enabled = sj.optBoolean("o1En", true),
                        osc1Wave = sj.optInt("o1w", 4),
                        osc1Level = sj.optDouble("o1l", 0.85).toFloat(),
                        osc1Coarse = sj.optDouble("o1c", 0.5).toFloat(),
                        osc1Detune = sj.optDouble("o1d", 0.25).toFloat(),
                        osc1Noise = sj.optDouble("o1n", 0.0).toFloat(),
                        osc2Enabled = sj.optBoolean("o2En", true),
                        osc2Wave = sj.optInt("o2w", 2),
                        osc2Level = sj.optDouble("o2l", 0.6).toFloat(),
                        osc2Coarse = sj.optDouble("o2c", 0.5).toFloat(),
                        osc2Detune = sj.optDouble("o2d", 0.35).toFloat(),
                        osc2Noise = sj.optDouble("o2n", 0.0).toFloat(),
                        subEnabled = sj.optBoolean("subEn", true),
                        subLevel = sj.optDouble("sub", 0.25).toFloat(),
                        noiseEnabled = sj.optBoolean("noiseEn", true),
                        noiseLevel = sj.optDouble("noise", 0.03).toFloat(),
                        fmAmount = sj.optDouble("fm", 0.2).toFloat(),
                        filterModel = sj.optInt("fmType", 1),
                        cutoff = sj.optDouble("cut", 0.72).toFloat(),
                        resonance = sj.optDouble("res", 0.28).toFloat(),
                        filterDrive = sj.optDouble("drv", 0.15).toFloat(),
                        volAttack = sj.optDouble("vA", 0.01).toFloat(),
                        volDecay = sj.optDouble("vD", 0.35).toFloat(),
                        volSustain = sj.optDouble("vS", 0.72).toFloat(),
                        volRelease = sj.optDouble("vR", 0.35).toFloat(),
                        modAttack = sj.optDouble("mA", 0.01).toFloat(),
                        modDecay = sj.optDouble("mD", 0.4).toFloat(),
                        modSustain = sj.optDouble("mS", 0.2).toFloat(),
                        modRelease = sj.optDouble("mR", 0.3).toFloat(),
                        lfo1Enabled = sj.optBoolean("lfo1On", true),
                        lfo1Wave = sj.optInt("lfo1W", 0),
                        lfo1Rate = sj.optDouble("lfo1R", 0.2).toFloat(),
                        lfo1Amount = sj.optDouble("lfo1A", 1.0).toFloat(),
                        lfo1Sync = sj.optBoolean("lfo1Sy", false),
                        lfo1SyncRateIdx = sj.optInt("lfo1Sr", 4).coerceIn(0, 7),
                        lfo2Enabled = sj.optBoolean("lfo2On", true),
                        lfo2Wave = sj.optInt("lfo2W", 1),
                        lfo2Rate = sj.optDouble("lfo2R", 0.1).toFloat(),
                        lfo2Amount = sj.optDouble("lfo2A", 1.0).toFloat(),
                        lfo2Sync = sj.optBoolean("lfo2Sy", false),
                        lfo2SyncRateIdx = sj.optInt("lfo2Sr", 3).coerceIn(0, 7),
                        arpEnabled = sj.optBoolean("arpOn", false),
                        arpMode = sj.optInt("arpM", 0),
                        arpRateIdx = sj.optInt("arpR", if (schemaVer < 2) 2 else 6).let { r ->
                            if (schemaVer < 2 && r in 0..3) r + 4 else r.coerceIn(0, 7)
                        },
                        arpOctaves = sj.optInt("arpO", 2),
                        arpGate = sj.optDouble("arpG", 0.65).toFloat()
                    )
                    val ms = sj.optJSONArray("ms"); val mt = sj.optJSONArray("mt"); val ma = sj.optJSONArray("ma")
                    if (ms != null && mt != null && ma != null) {
                        for (k in 0 until minOf(8, ms.length())) {
                            st.modSources[k] = ms.getInt(k)
                            st.modTargets[k] = mt.getInt(k)
                            st.modAmounts[k] = ma.getDouble(k).toFloat()
                        }
                    }
                    val sfxArr = sj.optJSONArray("sfx")
                    if (sfxArr != null) {
                        for (sl in 0 until minOf(3, sfxArr.length())) {
                            val sf = sfxArr.getJSONObject(sl)
                            val fxId = sf.optInt("id", 0)
                            st.synthFxSlots[sl] = DawFx.values().firstOrNull { it.id == fxId } ?: DawFx.NONE
                            st.synthFxEnabled[sl] = sf.optBoolean("en", true)
                            val sp = sf.optJSONArray("p")
                            if (sp != null) {
                                for (k in 0 until minOf(8, sp.length())) st.synthFxParams[sl][k] = sp.getDouble(k).toFloat()
                            }
                        }
                    }
                    st
                }
                specs.add(
                    LoadedTrackSpec(
                        engineIdx = tj.optInt("index", -1),
                        instrumentId = tj.getString("instrumentId"),
                        name = tj.getString("name"),
                        volume = tj.optDouble("volume", 0.85).toFloat(),
                        pan = tj.optDouble("pan", 0.0).toFloat(),
                        mute = tj.optBoolean("mute", false),
                        solo = tj.optBoolean("solo", false),
                        presetName = tj.optString("presetName", ""),
                        sA = tj.optDouble("sA", 0.01).toFloat(),
                        sD = tj.optDouble("sD", 0.25).toFloat(),
                        sS = tj.optDouble("sS", 1.0).toFloat(),
                        sR = tj.optDouble("sR", 0.2).toFloat(),
                        clips = clips,
                        fx = fxList,
                        activeAutoParam = tj.optInt("activeAutoParam", 0),
                        automationLanes = autoMap,
                        synthState = synthState,
                        fxEnabled = fxEnabledMap
                    )
                )
            }
            LoadedProject(name, bpm, specs, rangeStart, rangeEnd, selTrack, selClip, masterVol, masterPan, mFxList, mFxEnabledMap)
        } catch (_: Exception) {
            null
        }
    }

    fun exportAudio(
        context: Context,
        fileName: String,
        bpm: Float,
        sampleRate: Int,
        format: ExportFormat,
        startStep: Int,
        endStep: Int,
        isolatedTrackEngineIdx: Int,
        tracksForMidi: List<DawTrackState>
    ): File {
        val safeName = fileName.replace(Regex("[^a-zA-Z0-9_-]"), "_").ifBlank { "DoveMix" }
        val outFile = File(getExportsDir(context), "$safeName.${format.ext}")
        return exportAudioToFile(
            outFile, bpm, sampleRate, format, startStep, endStep, isolatedTrackEngineIdx, tracksForMidi
        )
    }

    fun exportAudioToFile(
        outFile: File,
        bpm: Float,
        sampleRate: Int,
        format: ExportFormat,
        startStep: Int,
        endStep: Int,
        isolatedTrackEngineIdx: Int,
        tracksForMidi: List<DawTrackState>,
        onProgress: ((Int, String) -> Unit)? = null
    ): File {
        if (format == ExportFormat.MIDI) {
            onProgress?.invoke(30, "Writing MIDI events...")
            writeMidiFile(outFile, bpm, startStep, endStep, isolatedTrackEngineIdx, tracksForMidi)
            onProgress?.invoke(90, "Finalizing MIDI file...")
            return outFile
        }

        val clampedStart = startStep.coerceAtLeast(0)
        val clampedEnd = endStep.coerceAtLeast(clampedStart + 4)
        val startBeat = clampedStart * 0.25
        val totalBeats = (clampedEnd - clampedStart) * 0.25
        val seconds = totalBeats * (60.0 / bpm)
        val totalFrames = (seconds * sampleRate).toInt().coerceAtLeast(sampleRate / 4)
        val stereoFloats = FloatArray(totalFrames * 2)

        onProgress?.invoke(5, "Rendering audio...")
        AudioEngine.nativeRenderOfflineEx(stereoFloats, totalFrames, sampleRate, startBeat, isolatedTrackEngineIdx)

        onProgress?.invoke(75, "Encoding ${format.label}...")
        when (format) {
            ExportFormat.WAV_16, ExportFormat.WAV_24, ExportFormat.WAV_32F ->
                writeWavFile(outFile, stereoFloats, totalFrames, sampleRate, format.bitDepth)
            ExportFormat.AIFF_16 ->
                writeAiffFile(outFile, stereoFloats, totalFrames, sampleRate)
            ExportFormat.FLAC ->
                writeFlacFile(outFile, stereoFloats, totalFrames, sampleRate)
            ExportFormat.M4A_AAC ->
                writeM4aAacFile(outFile, stereoFloats, totalFrames, sampleRate)
            ExportFormat.MIDI -> {}
        }
        onProgress?.invoke(90, "Writing exported file...")
        return outFile
    }

    private fun writeWavFile(outFile: File, stereoFloats: FloatArray, totalFrames: Int, sampleRate: Int, bitDepth: Int) {
        val isFloat = bitDepth == 32
        val bytesPerSample = bitDepth / 8
        val dataSize = totalFrames * 2 * bytesPerSample
        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
        header.put("RIFF".toByteArray(Charsets.US_ASCII))
        header.putInt(36 + dataSize)
        header.put("WAVE".toByteArray(Charsets.US_ASCII))
        header.put("fmt ".toByteArray(Charsets.US_ASCII))
        header.putInt(16)
        header.putShort(if (isFloat) 3 else 1)
        header.putShort(2)
        header.putInt(sampleRate)
        header.putInt(sampleRate * 2 * bytesPerSample)
        header.putShort((2 * bytesPerSample).toShort())
        header.putShort(bitDepth.toShort())
        header.put("data".toByteArray(Charsets.US_ASCII))
        header.putInt(dataSize)

        FileOutputStream(outFile).use { fos ->
            fos.write(header.array())
            val outBuf = ByteBuffer.allocate(dataSize).order(ByteOrder.LITTLE_ENDIAN)
            for (s in stereoFloats) {
                val clamped = s.coerceIn(-1.0f, 1.0f)
                when (bitDepth) {
                    16 -> outBuf.putShort((clamped * 32767.0f).toInt().toShort())
                    24 -> {
                        val v = (clamped * 8388607.0f).toInt()
                        outBuf.put((v and 0xFF).toByte())
                        outBuf.put(((v shr 8) and 0xFF).toByte())
                        outBuf.put(((v shr 16) and 0xFF).toByte())
                    }
                    32 -> outBuf.putFloat(clamped)
                }
            }
            fos.write(outBuf.array())
        }
    }

    private fun writeAiffFile(outFile: File, stereoFloats: FloatArray, totalFrames: Int, sampleRate: Int) {
        val ssndDataSize = totalFrames * 2 * 2
        val formSize = 4 + (8 + 18) + (8 + 8 + ssndDataSize)
        val outBuf = ByteBuffer.allocate(8 + formSize).order(ByteOrder.BIG_ENDIAN)
        outBuf.put("FORM".toByteArray(Charsets.US_ASCII))
        outBuf.putInt(formSize)
        outBuf.put("AIFF".toByteArray(Charsets.US_ASCII))
        outBuf.put("COMM".toByteArray(Charsets.US_ASCII))
        outBuf.putInt(18)
        outBuf.putShort(2) // channels
        outBuf.putInt(totalFrames)
        outBuf.putShort(16) // bit depth
        // 80-bit IEEE 754 extended float for positive integer sampleRate
        val leading = Integer.numberOfLeadingZeros(sampleRate)
        val exp = 16383 + (31 - leading)
        val mantissa = sampleRate.toLong() shl (32 + leading)
        outBuf.putShort(exp.toShort())
        outBuf.putLong(mantissa)

        outBuf.put("SSND".toByteArray(Charsets.US_ASCII))
        outBuf.putInt(8 + ssndDataSize)
        outBuf.putInt(0) // offset
        outBuf.putInt(0) // blockSize
        for (s in stereoFloats) {
            outBuf.putShort((s.coerceIn(-1.0f, 1.0f) * 32767.0f).toInt().toShort())
        }
        FileOutputStream(outFile).use { it.write(outBuf.array()) }
    }

    private fun crc8Flac(data: ByteArray, len: Int): Int {
        var crc = 0
        for (i in 0 until len) {
            crc = crc xor (data[i].toInt() and 0xFF)
            for (b in 0 until 8) {
                crc = if ((crc and 0x80) != 0) ((crc shl 1) xor 0x07) and 0xFF else (crc shl 1) and 0xFF
            }
        }
        return crc
    }

    private fun crc16Flac(data: ByteArray, len: Int): Int {
        var crc = 0
        for (i in 0 until len) {
            crc = crc xor ((data[i].toInt() and 0xFF) shl 8)
            for (b in 0 until 8) {
                crc = if ((crc and 0x8000) != 0) ((crc shl 1) xor 0x8005) and 0xFFFF else (crc shl 1) and 0xFFFF
            }
        }
        return crc
    }

    private fun encodeFlacUtf8(n: Int): ByteArray {
        return when {
            n < 0x80 -> byteArrayOf(n.toByte())
            n < 0x800 -> byteArrayOf((0xC0 or (n shr 6)).toByte(), (0x80 or (n and 0x3F)).toByte())
            n < 0x10000 -> byteArrayOf((0xE0 or (n shr 12)).toByte(), (0x80 or ((n shr 6) and 0x3F)).toByte(), (0x80 or (n and 0x3F)).toByte())
            else -> byteArrayOf(
                (0xF0 or (n shr 18)).toByte(),
                (0x80 or ((n shr 12) and 0x3F)).toByte(),
                (0x80 or ((n shr 6) and 0x3F)).toByte(),
                (0x80 or (n and 0x3F)).toByte()
            )
        }
    }

    private fun writeFlacFile(outFile: File, stereoFloats: FloatArray, totalFrames: Int, sampleRate: Int) {
        val blockSize = 4096
        FileOutputStream(outFile).use { fos ->
            fos.write("fLaC".toByteArray(Charsets.US_ASCII))
            // METADATA_BLOCK_HEADER: last-block(0x80) | STREAMINFO(0x00), length = 34
            val meta = ByteArray(38)
            meta[0] = 0x80.toByte()
            meta[1] = 0; meta[2] = 0; meta[3] = 34
            // min/max block size
            meta[4] = ((blockSize shr 8) and 0xFF).toByte(); meta[5] = (blockSize and 0xFF).toByte()
            meta[6] = ((blockSize shr 8) and 0xFF).toByte(); meta[7] = (blockSize and 0xFF).toByte()
            // min/max frame size = 0 (unknown)
            // bytes 14..21: sampleRate(20b) | (channels-1)(3b) | (bps-1)(5b) | totalSamples(36b)
            val sr = sampleRate.toLong()
            val chMinus1 = 1L // 2 channels
            val bpsMinus1 = 15L // 16 bits
            val ts = totalFrames.toLong()
            val b14 = ((sr shl 4) or (chMinus1 shl 1) or (bpsMinus1 shr 4))
            meta[14] = ((b14 shr 16) and 0xFF).toByte()
            meta[15] = ((b14 shr 8) and 0xFF).toByte()
            meta[16] = (b14 and 0xFF).toByte()
            meta[17] = (((bpsMinus1 and 0x0FL) shl 4) or ((ts shr 32) and 0x0FL)).toByte()
            meta[18] = ((ts shr 24) and 0xFF).toByte()
            meta[19] = ((ts shr 16) and 0xFF).toByte()
            meta[20] = ((ts shr 8) and 0xFF).toByte()
            meta[21] = (ts and 0xFF).toByte()
            fos.write(meta)

            var pos = 0
            var frameNum = 0
            while (pos < totalFrames) {
                val n = minOf(blockSize, totalFrames - pos)
                val frameNumBytes = encodeFlacUtf8(frameNum)
                val hdrLen = 4 + frameNumBytes.size + 2
                val totalFrameBytes = hdrLen + 1 + 2 * (1 + n * 2) + 2
                val frame = ByteArray(totalFrameBytes)
                frame[0] = 0xFF.toByte()
                frame[1] = 0xF8.toByte()
                frame[2] = 0x70.toByte() // 16-bit explicit blocksize, sampleRate from STREAMINFO
                frame[3] = 0x18.toByte() // 2 channels L/R, 16-bit sample
                System.arraycopy(frameNumBytes, 0, frame, 4, frameNumBytes.size)
                val bsMinus1 = n - 1
                frame[4 + frameNumBytes.size] = ((bsMinus1 shr 8) and 0xFF).toByte()
                frame[5 + frameNumBytes.size] = (bsMinus1 and 0xFF).toByte()
                frame[hdrLen] = crc8Flac(frame, hdrLen).toByte()

                var p = hdrLen + 1
                // Subframe L (verbatim = 0x02), then Subframe R (verbatim = 0x02)
                for (ch in 0 until 2) {
                    frame[p++] = 0x02
                    for (i in 0 until n) {
                        val s = (stereoFloats[(pos + i) * 2 + ch].coerceIn(-1f, 1f) * 32767.0f).toInt()
                        frame[p++] = ((s shr 8) and 0xFF).toByte()
                        frame[p++] = (s and 0xFF).toByte()
                    }
                }
                val c16 = crc16Flac(frame, p)
                frame[p++] = ((c16 shr 8) and 0xFF).toByte()
                frame[p] = (c16 and 0xFF).toByte()
                fos.write(frame)

                pos += n
                frameNum++
            }
        }
    }

    private fun writeM4aAacFile(outFile: File, stereoFloats: FloatArray, totalFrames: Int, sampleRate: Int) {
        val mime = MediaFormat.MIMETYPE_AUDIO_AAC
        val format = MediaFormat.createAudioFormat(mime, sampleRate, 2).apply {
            setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
            setInteger(MediaFormat.KEY_BIT_RATE, 256000)
            setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16384)
        }
        val codec = MediaCodec.createEncoderByType(mime)
        var muxer: MediaMuxer? = null
        var muxerStarted = false
        try {
            codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            codec.start()
            muxer = MediaMuxer(outFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            var trackIndex = -1
            val info = MediaCodec.BufferInfo()
            var sampleOffset = 0
            val totalSamples = totalFrames * 2
            var sawInputEos = false
            var sawOutputEos = false

            while (!sawOutputEos) {
                if (!sawInputEos) {
                    val inIdx = codec.dequeueInputBuffer(10000)
                    if (inIdx >= 0) {
                        val inBuf = codec.getInputBuffer(inIdx)!!
                        inBuf.clear()
                        val maxShorts = inBuf.remaining() / 2
                        val toWrite = minOf(maxShorts, totalSamples - sampleOffset)
                        val ptsUs = (sampleOffset / 2L) * 1_000_000L / sampleRate
                        if (toWrite <= 0) {
                            codec.queueInputBuffer(inIdx, 0, 0, ptsUs, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            sawInputEos = true
                        } else {
                            inBuf.order(ByteOrder.LITTLE_ENDIAN)
                            for (i in 0 until toWrite) {
                                inBuf.putShort((stereoFloats[sampleOffset + i].coerceIn(-1f, 1f) * 32767.0f).toInt().toShort())
                            }
                            sampleOffset += toWrite
                            val flags = if (sampleOffset >= totalSamples) {
                                sawInputEos = true
                                MediaCodec.BUFFER_FLAG_END_OF_STREAM
                            } else 0
                            codec.queueInputBuffer(inIdx, 0, toWrite * 2, ptsUs, flags)
                        }
                    }
                }

                val outIdx = codec.dequeueOutputBuffer(info, 10000)
                when {
                    outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        trackIndex = muxer.addTrack(codec.outputFormat)
                        muxer.start()
                        muxerStarted = true
                    }
                    outIdx >= 0 -> {
                        val outBuf = codec.getOutputBuffer(outIdx)!!
                        if ((info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0 && info.size > 0 && muxerStarted) {
                            outBuf.position(info.offset)
                            outBuf.limit(info.offset + info.size)
                            muxer.writeSampleData(trackIndex, outBuf, info)
                        }
                        if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                            sawOutputEos = true
                        }
                        codec.releaseOutputBuffer(outIdx, false)
                    }
                }
            }
        } finally {
            try { codec.stop() } catch (_: Exception) {}
            try { codec.release() } catch (_: Exception) {}
            try { if (muxerStarted) muxer?.stop() } catch (_: Exception) {}
            try { muxer?.release() } catch (_: Exception) {}
        }
    }

    private fun writeMidiVlq(out: ByteArrayOutputStream, value: Int) {
        var v = value.coerceAtLeast(0)
        val buf = IntArray(4)
        var count = 0
        buf[count++] = v and 0x7F
        v = v ushr 7
        while (v > 0 && count < 4) {
            buf[count++] = (v and 0x7F) or 0x80
            v = v ushr 7
        }
        for (i in count - 1 downTo 0) out.write(buf[i])
    }

    private fun writeMidiFile(
        outFile: File,
        bpm: Float,
        startStep: Int,
        endStep: Int,
        isolatedTrackIdx: Int,
        tracks: List<DawTrackState>
    ) {
        val ppq = 480
        val ticksPerStep = ppq / 4 // 120 ticks per 16th note
        val selectedTracks = if (isolatedTrackIdx >= 0) {
            tracks.filter { it.index == isolatedTrackIdx }
        } else {
            tracks.filter { !it.mute }
        }
        val trackChunks = mutableListOf<ByteArray>()

        // Tempo track + notes cleanly in Format 1
        val tempoTrack = ByteArrayOutputStream()
        val usPerBeat = (60_000_000f / bpm.coerceAtLeast(30f)).toInt()
        tempoTrack.write(0); tempoTrack.write(0xFF); tempoTrack.write(0x51); tempoTrack.write(0x03)
        tempoTrack.write((usPerBeat shr 16) and 0xFF)
        tempoTrack.write((usPerBeat shr 8) and 0xFF)
        tempoTrack.write(usPerBeat and 0xFF)
        tempoTrack.write(0); tempoTrack.write(0xFF); tempoTrack.write(0x2F); tempoTrack.write(0x00)
        trackChunks.add(tempoTrack.toByteArray())

        for ((chIdx, t) in selectedTracks.withIndex()) {
            val ch = chIdx % 16
            val evs = mutableListOf<Triple<Int, Int, Int>>() // (tick, status, note)
            for (clip in t.clips) {
                if (clip.muted) continue
                for ((relStep, note) in clip.notes) {
                    if (relStep !in 0 until clip.lengthSteps) continue
                    val pair = Pair(relStep, note)
                    if (pair in clip.mutedNotes) continue
                    val absStep = clip.startStep + relStep
                    if (absStep in startStep until endStep) {
                        val maxLen = (clip.lengthSteps - relStep).coerceAtLeast(1)
                        val lenSteps = (clip.noteLengths[pair] ?: 1).coerceIn(1, maxLen)
                        val tickOn = (absStep - startStep) * ticksPerStep
                        val tickOff = tickOn + (lenSteps * ticksPerStep - 12).coerceAtLeast(24)
                        evs.add(Triple(tickOn, 0x90 or ch, note.coerceIn(0, 127)))
                        evs.add(Triple(tickOff, 0x80 or ch, note.coerceIn(0, 127)))
                    }
                }
            }
            evs.sortBy { it.first }
            val trk = ByteArrayOutputStream()
            var lastTick = 0
            for ((tick, status, note) in evs) {
                writeMidiVlq(trk, tick - lastTick)
                lastTick = tick
                trk.write(status)
                trk.write(note)
                trk.write(if ((status and 0xF0) == 0x90) 105 else 0)
            }
            trk.write(0); trk.write(0xFF); trk.write(0x2F); trk.write(0x00)
            trackChunks.add(trk.toByteArray())
        }

        FileOutputStream(outFile).use { fos ->
            val hdr = ByteBuffer.allocate(14).order(ByteOrder.BIG_ENDIAN)
            hdr.put("MThd".toByteArray(Charsets.US_ASCII))
            hdr.putInt(6)
            hdr.putShort(1) // Format 1
            hdr.putShort(trackChunks.size.toShort())
            hdr.putShort(ppq.toShort())
            fos.write(hdr.array())
            for (chunk in trackChunks) {
                val th = ByteBuffer.allocate(8).order(ByteOrder.BIG_ENDIAN)
                th.put("MTrk".toByteArray(Charsets.US_ASCII))
                th.putInt(chunk.size)
                fos.write(th.array())
                fos.write(chunk)
            }
        }
    }
}
