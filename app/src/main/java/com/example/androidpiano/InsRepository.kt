package com.example.androidpiano

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import java.io.File

object InsRepository {
    private const val PREFS_NAME = "piano_ins_prefs"
    private const val KEY_INS_URI = "ins_uri"
    const val DEFAULT_PATH = "/sdcard/Music/PianoOne_SampleSet/Piano1.ins"

    data class LoadResult(
        val success: Boolean,
        val displayName: String,
        val samples: Int,
        val layers: Int
    )

    fun saveUri(context: Context, uri: Uri) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_INS_URI, uri.toString())
            .apply()
    }

    fun getSavedUri(context: Context): Uri? {
        val s = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_INS_URI, null) ?: return null
        return try { Uri.parse(s) } catch (_: Exception) { null }
    }

    fun loadFromUri(context: Context, uri: Uri): LoadResult {
        val name = queryDisplayName(context, uri) ?: "Instrument.ins"
        return try {
            context.contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
                val size = pfd.statSize
                val ok = AudioEngine.nativeLoadInsFd(pfd.fd, size)
                LoadResult(
                    success = ok,
                    displayName = name,
                    samples = AudioEngine.nativeGetInsSamples(),
                    layers = AudioEngine.nativeGetInsLayers()
                )
            } ?: LoadResult(false, name, 0, 0)
        } catch (_: Exception) {
            LoadResult(false, name, 0, 0)
        }
    }

    fun tryLoadDefaultPath(): LoadResult? {
        val f = File(DEFAULT_PATH)
        if (!f.exists() || !f.canRead()) return null
        val ok = AudioEngine.nativeLoadInsPath(f.absolutePath)
        return LoadResult(
            success = ok,
            displayName = f.name,
            samples = AudioEngine.nativeGetInsSamples(),
            layers = AudioEngine.nativeGetInsLayers()
        )
    }

    private fun queryDisplayName(context: Context, uri: Uri): String? {
        return try {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { c ->
                    if (c.moveToFirst()) c.getString(0) else null
                }
        } catch (_: Exception) {
            uri.lastPathSegment
        }
    }
}
