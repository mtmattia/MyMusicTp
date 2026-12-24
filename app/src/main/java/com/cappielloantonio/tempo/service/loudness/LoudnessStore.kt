package com.cappielloantonio.tempo.service.loudness

import android.content.Context
import android.content.SharedPreferences
import com.cappielloantonio.tempo.App
import com.cappielloantonio.tempo.util.Preferences
import java.util.concurrent.ConcurrentHashMap

/** Volume percepito (LUFS) dei brani già misurati. Si può usare da qualunque thread. */
object LoudnessStore {
    private val session = ConcurrentHashMap<String, Float>()

    private val saved: SharedPreferences by lazy {
        App.getContext().getSharedPreferences("loudness", Context.MODE_PRIVATE)
    }

    fun get(songId: String): Float? {
        val key = key(songId)
        session[key]?.let { return it }
        return if (saved.contains(key)) saved.getFloat(key, 0f).also { session[key] = it } else null
    }

    fun put(songId: String, lufs: Float) {
        val key = key(songId)
        if (session.put(key, lufs) != lufs) saved.edit().putFloat(key, lufs).apply()
    }

    // Server diversi possono usare lo stesso id per brani diversi.
    private fun key(songId: String) = "${Preferences.getServerId()}/$songId"
}
