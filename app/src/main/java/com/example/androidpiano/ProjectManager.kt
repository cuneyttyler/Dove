package com.example.androidpiano

import android.content.Context
import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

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

    private fun sessionFlagFile(context: Context): File = File(getProjectsDir(context), "session_active.flag")
    private fun autosaveFile(context: Context): File = File(getProjectsDir(context), "autosave_checkpoint.dove")

    fun markSessionActive(context: Context, active: Boolean) {
        val flag = sessionFlagFile(context)
        if (active) flag.writeText(System.currentTimeMillis().toString())
        else if (flag.exists()) flag.delete()
    }

    fun hasCrashRecovery(context: Context): Boolean {
        return sessionFlagFile(context).exists() && autosaveFile(context).exists()
    }

    fun loadAutosaveCheckpoint(context: Context): LoadedProject? {
        val f = autosaveFile(context)
        return if (f.exists()) loadProjectFromFile(f) else null
    }

    fun clearCrashRecovery(context: Context) {
        sessionFlagFile(context).delete()
    }

    fun saveAutosaveCheckpoint(context: Context, name: String, bpm: Float, tracks: List<DawTrackState>) {
        saveProjectToFile(autosaveFile(context), name, bpm, tracks)
    }

    fun saveProject(context: Context, name: String, bpm: Float, tracks: List<DawTrackState>): File {
        val safeName = name.replace(Regex("[^a-zA-Z0-9_-]"), "_").ifBlank { "Untitled" }
        val file = File(getProjectsDir(context), "$safeName.dove")
        return saveProjectToFile(file, safeName, bpm, tracks)
    }

    private fun saveProjectToFile(file: File, safeName: String, bpm: Float, tracks: List<DawTrackState>): File {
        val root = JSONObject()
        root.put("name", safeName)
        root.put("bpm", bpm.toDouble())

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

            val cArr = JSONArray()
            for (clip in t.clips) {
                val cj = JSONObject()
                cj.put("id", clip.id)
                cj.put("start", clip.startStep)
                cj.put("len", clip.lengthSteps)
                val cnArr = JSONArray()
                for ((step, note) in clip.notes) {
                    cnArr.put(JSONObject().put("s", step).put("n", note))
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
        file.writeText(root.toString(2))
        return file
    }

    data class LoadedProject(
        val name: String,
        val bpm: Float,
        val trackSpecs: List<LoadedTrackSpec>
    )

    data class LoadedTrackSpec(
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
        val fx: List<Triple<Int, Int, FloatArray>>
    )

    fun loadProjectFromFile(file: File): LoadedProject? = parseProjectJson(file.readText())

    fun loadProjectFromUri(context: Context, uri: Uri): LoadedProject? {
        val text = context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
            ?: return null
        return parseProjectJson(text)
    }

    private fun parseProjectJson(jsonStr: String): LoadedProject? {
        return try {
            val root = JSONObject(jsonStr)
            val name = root.optString("name", "Project")
            val bpm = root.optDouble("bpm", 120.0).toFloat()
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
                        val cnArr = cj.optJSONArray("notes") ?: JSONArray()
                        for (j in 0 until cnArr.length()) {
                            val nj = cnArr.getJSONObject(j)
                            clipNotes.add(Pair(nj.getInt("s"), nj.getInt("n")))
                        }
                        clips.add(DawClip(cj.optLong("id", System.nanoTime()), cj.getInt("start"), cj.getInt("len"), clipNotes))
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
                val fxArr = tj.optJSONArray("fx") ?: JSONArray()
                for (j in 0 until fxArr.length()) {
                    val fj = fxArr.getJSONObject(j)
                    val pArr = fj.optJSONArray("params") ?: JSONArray()
                    val params = FloatArray(8) { idx ->
                        if (idx < pArr.length()) pArr.getDouble(idx).toFloat() else 0.5f
                    }
                    fxList.add(Triple(fj.getInt("slot"), fj.getInt("fxId"), params))
                }
                specs.add(
                    LoadedTrackSpec(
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
                        fx = fxList
                    )
                )
            }
            LoadedProject(name, bpm, specs)
        } catch (_: Exception) {
            null
        }
    }

    fun exportWav(
        context: Context,
        fileName: String,
        bpm: Float,
        sampleRate: Int,
        bitDepth: Int, // 16, 24, 32 (float)
        bars: Int = 4
    ): File {
        val safeName = fileName.replace(Regex("[^a-zA-Z0-9_-]"), "_").ifBlank { "DoveMix" }
        val outFile = File(getExportsDir(context), "$safeName.wav")

        val totalBeats = bars * 4.0
        val seconds = totalBeats * (60.0 / bpm)
        val totalFrames = (seconds * sampleRate).toInt().coerceAtLeast(sampleRate)
        val stereoFloats = FloatArray(totalFrames * 2)

        AudioEngine.nativeRenderOffline(stereoFloats, totalFrames, sampleRate)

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
        header.putShort(2) // stereo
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
        return outFile
    }
}
