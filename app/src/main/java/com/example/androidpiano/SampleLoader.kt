package com.example.androidpiano

import android.content.Context
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import java.io.File
import java.io.FileInputStream
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel

object SampleLoader {

    data class LoadResult(
        val regionsLoaded: Int,
        val message: String
    )

    fun loadAssetInstrument(context: Context, trackIdx: Int, folderName: String): LoadResult {
        // 1. Prefer samples stored inside the app's own files directory if present
        val appDirs = listOfNotNull(
            context.getExternalFilesDir(null)?.let { File(it, "samples/$folderName") },
            File(context.filesDir, "samples/$folderName")
        )
        val localDir = appDirs.firstOrNull { it.exists() && it.isDirectory && (it.listFiles()?.isNotEmpty() == true) }
        if (localDir != null) {
            return loadLocalFolder(trackIdx, localDir, folderName == "pads")
        }

        // 2. Fallback to bundled app assets/samples/<folderName>
        val assetManager = context.assets
        val files = assetManager.list("samples/$folderName")?.sorted() ?: return LoadResult(0, "No samples")

        if (folderName == "pads") {
            var count = 0
            for (file in files) {
                if (!file.endsWith(".wav", ignoreCase = true)) continue
                val padIdx = file.substringBefore('_').toIntOrNull() ?: continue
                assetManager.open("samples/$folderName/$file").use { stream ->
                    val wav = decodeWav(stream) ?: return@use
                    AudioEngine.nativeSetPadSample(trackIdx, padIdx, wav.sampleRate, wav.channels, wav.pcm)
                    count++
                }
            }
            return LoadResult(count, "$count Drum Pads")
        }

        AudioEngine.nativeClearTrackSamples(trackIdx)
        var count = 0
        for (file in files) {
            if (!file.endsWith(".wav", ignoreCase = true)) continue
            val note = file.substringBeforeLast('.').toIntOrNull() ?: continue
            assetManager.open("samples/$folderName/$file").use { stream ->
                val wav = decodeWav(stream) ?: return@use
                AudioEngine.nativeAddTrackSampleRegion(
                    trackIdx, note, 0, 127, 0, 127,
                    wav.sampleRate, wav.channels, wav.pcm
                )
                count++
            }
        }
        return LoadResult(count, "$count samples")
    }

    private fun loadLocalFolder(trackIdx: Int, dir: File, isPads: Boolean): LoadResult {
        val files = dir.listFiles()?.sortedBy { it.name } ?: return LoadResult(0, "Empty folder")
        if (isPads) {
            var count = 0
            for (file in files) {
                if (!file.name.endsWith(".wav", ignoreCase = true)) continue
                val padIdx = file.name.substringBefore('_').toIntOrNull() ?: continue
                FileInputStream(file).use { stream ->
                    val wav = decodeWav(stream) ?: return@use
                    AudioEngine.nativeSetPadSample(trackIdx, padIdx, wav.sampleRate, wav.channels, wav.pcm)
                    count++
                }
            }
            return LoadResult(count, "$count Drum Pads")
        }
        AudioEngine.nativeClearTrackSamples(trackIdx)
        var count = 0
        for (file in files) {
            if (!file.name.endsWith(".wav", ignoreCase = true)) continue
            val note = file.name.substringBeforeLast('.').toIntOrNull()
                ?: parseNoteFromFilename(file.name.substringBeforeLast('.')) ?: continue
            FileInputStream(file).use { stream ->
                val wav = decodeWav(stream) ?: return@use
                AudioEngine.nativeAddTrackSampleRegion(
                    trackIdx, note, 0, 127, 0, 127,
                    wav.sampleRate, wav.channels, wav.pcm
                )
                count++
            }
        }
        return LoadResult(count, "$count samples")
    }

    fun loadInsFromFile(trackIdx: Int, file: File): LoadResult {
        if (!file.exists() || !file.canRead()) {
            return LoadResult(0, "Cannot access ${file.name}")
        }
        AudioEngine.nativeClearTrackSamples(trackIdx)
        return FileInputStream(file).use { fis ->
            loadInsChannel(trackIdx, fis.channel)
        }
    }

    fun loadFromTreeUri(context: Context, trackIdx: Int, treeUri: Uri): LoadResult {
        val root = DocumentFile.fromTreeUri(context, treeUri)
            ?: return LoadResult(0, "Cannot access folder")

        val files = root.listFiles()
        val sfzFile = files.firstOrNull { it.name?.endsWith(".sfz", ignoreCase = true) == true }
        val insFile = files.firstOrNull { it.name?.endsWith(".ins", ignoreCase = true) == true }

        AudioEngine.nativeClearTrackSamples(trackIdx)

        return when {
            sfzFile != null -> loadSfz(context, trackIdx, root, sfzFile)
            insFile != null -> loadIns(context, trackIdx, insFile)
            else -> loadWavFolder(context, trackIdx, files)
        }
    }

    private data class InsEntry(
        val offset: Long,
        val numFrames: Int,
        val sampleRate: Int,
        val channels: Int
    )

    private fun loadIns(context: Context, trackIdx: Int, insFile: DocumentFile): LoadResult {
        val pfd = context.contentResolver.openFileDescriptor(insFile.uri, "r")
            ?: return LoadResult(0, "Cannot open .ins file")
        return pfd.use {
            loadInsChannel(trackIdx, FileInputStream(it.fileDescriptor).channel)
        }
    }

    private fun loadInsChannel(trackIdx: Int, channel: FileChannel): LoadResult {
        var count = 0
        val headerBuf = ByteBuffer.allocate(16384).order(ByteOrder.LITTLE_ENDIAN)
        channel.read(headerBuf, 0)
        headerBuf.flip()

        if (headerBuf.remaining() < 20) return LoadResult(0, "Invalid .ins header")
        headerBuf.position(4)

        val entries = mutableListOf<InsEntry>()
        while (headerBuf.remaining() >= 16) {
            val offset = headerBuf.int.toLong() and 0xFFFFFFFFL
            val frames = headerBuf.int
            val sr = headerBuf.int
            val ch = headerBuf.short.toInt() and 0xFFFF
            headerBuf.short
            if (sr !in 8000..192000 || ch !in 1..2 || frames <= 0) break
            entries.add(InsEntry(offset, frames, sr, ch))
        }

        if (entries.isEmpty()) return LoadResult(0, "No valid samples in .ins")

        val limit = minOf(entries.size, 88 * 4)
        for (i in 0 until limit) {
            val keyIdx = i / 4
            val note = 21 + keyIdx
            val velLayer = i % 4
            if (velLayer != 2 || (keyIdx % 3 != 0)) continue

            val entry = entries[i]
            val nextOff = if (i + 1 < entries.size) entries[i + 1].offset else Long.MAX_VALUE
            val availFrames = ((nextOff - entry.offset) / (2L * entry.channels)).toInt().coerceAtLeast(0)
            val maxFrames = minOf(entry.numFrames, availFrames, entry.sampleRate * 6)
            if (maxFrames <= 16) continue
            val byteCount = maxFrames * entry.channels * 2
            val pcmBuf = ByteBuffer.allocate(byteCount).order(ByteOrder.LITTLE_ENDIAN)
            var readTotal = 0
            while (readTotal < byteCount) {
                val r = channel.read(pcmBuf, entry.offset + readTotal)
                if (r <= 0) break
                readTotal += r
            }
            val actualFrames = readTotal / (2 * entry.channels)
            if (actualFrames <= 16) continue
            pcmBuf.flip()
            val totalSamples = actualFrames * entry.channels
            var peak = 0.0f
            val floats = FloatArray(totalSamples) {
                val v = pcmBuf.short / 32768.0f
                val av = kotlin.math.abs(v)
                if (av > peak) peak = av
                v
            }
            if (peak in 0.005f..0.3f) {
                val boost = minOf(4.0f, 0.6f / peak)
                for (s in floats.indices) floats[s] = (floats[s] * boost).coerceIn(-1.0f, 1.0f)
            }
            // Smooth tail fadeout so sustained notes never click
            val fadeLen = minOf(actualFrames, entry.sampleRate / 4)
            for (f in 0 until fadeLen) {
                val scale = f.toFloat() / fadeLen
                val base = (actualFrames - 1 - f) * entry.channels
                for (c in 0 until entry.channels) {
                    floats[base + c] *= scale
                }
            }
            AudioEngine.nativeAddTrackSampleRegion(
                trackIdx, note, 0, 127, 0, 127,
                entry.sampleRate, entry.channels, floats
            )
            count++
        }
        return LoadResult(count, "Piano1.ins ($count zones)")
    }

    private fun loadSfz(context: Context, trackIdx: Int, root: DocumentFile, sfzFile: DocumentFile): LoadResult {
        val text = context.contentResolver.openInputStream(sfzFile.uri)?.bufferedReader()?.use {
            it.readText()
        } ?: return LoadResult(0, "Failed to read SFZ")

        var count = 0
        var lowNote = 0
        var highNote = 127
        var rootNote = 60
        var lowVel = 0
        var highVel = 127
        var inRegion = false

        val tokens = text.split(Regex("\\s+"))
        for (token in tokens) {
            if (token.startsWith("<region>")) {
                inRegion = true
                lowNote = 0; highNote = 127; rootNote = 60; lowVel = 0; highVel = 127
                continue
            }
            if (!inRegion) continue
            val eq = token.indexOf('=')
            if (eq <= 0) continue
            val key = token.substring(0, eq).lowercase()
            val value = token.substring(eq + 1)

            when (key) {
                "lokey" -> lowNote = parseNote(value) ?: lowNote
                "hikey" -> highNote = parseNote(value) ?: highNote
                "pitch_keycenter" -> rootNote = parseNote(value) ?: rootNote
                "lovel" -> lowVel = value.toIntOrNull() ?: lowVel
                "hivel" -> highVel = value.toIntOrNull() ?: highVel
                "sample" -> {
                    val fileName = value.replace('\\', '/').substringAfterLast('/')
                    val wavDoc = root.findFile(fileName)
                    if (wavDoc != null && loadWavIntoEngine(
                            context, trackIdx, wavDoc.uri, rootNote, lowNote, highNote, lowVel, highVel
                        )
                    ) {
                        count++
                    }
                }
            }
        }
        return LoadResult(count, "$count SFZ zones")
    }

    private fun loadWavFolder(context: Context, trackIdx: Int, files: Array<DocumentFile>): LoadResult {
        var count = 0
        for (file in files) {
            val name = file.name ?: continue
            if (!name.endsWith(".wav", ignoreCase = true)) continue
            val note = parseNoteFromFilename(name.substringBeforeLast('.')) ?: continue
            if (loadWavIntoEngine(context, trackIdx, file.uri, note, 0, 127, 0, 127)) {
                count++
            }
        }
        return LoadResult(count, "$count WAV samples")
    }

    private fun loadWavIntoEngine(
        context: Context,
        trackIdx: Int,
        uri: Uri,
        rootNote: Int,
        lowNote: Int,
        highNote: Int,
        lowVel: Int,
        highVel: Int
    ): Boolean {
        return try {
            context.contentResolver.openInputStream(uri)?.use { stream ->
                val wav = decodeWav(stream) ?: return false
                AudioEngine.nativeAddTrackSampleRegion(
                    trackIdx, rootNote, lowNote, highNote, lowVel, highVel,
                    wav.sampleRate, wav.channels, wav.pcm
                )
                true
            } ?: false
        } catch (_: Exception) {
            false
        }
    }

    private data class WavData(val sampleRate: Int, val channels: Int, val pcm: FloatArray)

    private fun decodeWav(stream: InputStream): WavData? {
        val bytes = stream.readBytes()
        if (bytes.size < 44) return null
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)

        if (bytes[0] != 'R'.code.toByte() || bytes[1] != 'I'.code.toByte() ||
            bytes[2] != 'F'.code.toByte() || bytes[3] != 'F'.code.toByte()
        ) return null

        var pos = 12
        var channels = 2
        var sampleRate = 44100
        var bitsPerSample = 16
        var audioFormat = 1
        var dataOffset = -1
        var dataSize = 0

        while (pos + 8 <= bytes.size) {
            val chunkId = String(bytes, pos, 4, Charsets.US_ASCII)
            val chunkSize = buf.getInt(pos + 4)
            pos += 8
            if (chunkId == "fmt ") {
                audioFormat = buf.getShort(pos).toInt() and 0xFFFF
                channels = buf.getShort(pos + 2).toInt() and 0xFFFF
                sampleRate = buf.getInt(pos + 4)
                bitsPerSample = buf.getShort(pos + 14).toInt() and 0xFFFF
            } else if (chunkId == "data") {
                dataOffset = pos
                dataSize = minOf(chunkSize, bytes.size - pos)
                break
            }
            pos += chunkSize + (chunkSize and 1)
        }

        if (dataOffset < 0 || dataSize <= 0) return null

        val pcm: FloatArray = when {
            audioFormat == 1 && bitsPerSample == 16 -> {
                val samples = dataSize / 2
                FloatArray(samples) { i -> buf.getShort(dataOffset + i * 2) / 32768.0f }
            }
            audioFormat == 1 && bitsPerSample == 24 -> {
                val samples = dataSize / 3
                FloatArray(samples) { i ->
                    val o = dataOffset + i * 3
                    val b0 = bytes[o].toInt() and 0xFF
                    val b1 = bytes[o + 1].toInt() and 0xFF
                    val b2 = bytes[o + 2].toInt()
                    val v = (b2 shl 16) or (b1 shl 8) or b0
                    v / 8388608.0f
                }
            }
            audioFormat == 3 && bitsPerSample == 32 -> {
                val samples = dataSize / 4
                FloatArray(samples) { i -> buf.getFloat(dataOffset + i * 4) }
            }
            else -> return null
        }

        return WavData(sampleRate, channels, pcm)
    }

    private fun parseNoteFromFilename(name: String): Int? {
        val parts = name.split('_', '-', ' ')
        for (p in parts) parseNote(p)?.let { return it }
        return null
    }

    private fun parseNote(token: String): Int? {
        token.toIntOrNull()?.let { if (it in 0..127) return it }
        val match = Regex("^([A-Ga-g])(#|b)?(-?\\d)$").find(token.trim()) ?: return null
        val letter = match.groupValues[1].uppercase()
        val accidental = match.groupValues[2]
        val octave = match.groupValues[3].toInt()
        val base = when (letter) {
            "C" -> 0; "D" -> 2; "E" -> 4; "F" -> 5; "G" -> 7; "A" -> 9; "B" -> 11
            else -> return null
        }
        val acc = when (accidental) { "#" -> 1; "b" -> -1; else -> 0 }
        val midi = (octave + 1) * 12 + base + acc
        return if (midi in 0..127) midi else null
    }
}
