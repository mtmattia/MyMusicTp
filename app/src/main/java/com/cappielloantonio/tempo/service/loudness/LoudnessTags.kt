package com.cappielloantonio.tempo.service.loudness

import androidx.media3.common.Metadata
import androidx.media3.common.util.UnstableApi
import androidx.media3.extractor.metadata.id3.InternalFrame
import androidx.media3.extractor.metadata.id3.TextInformationFrame
import androidx.media3.extractor.metadata.vorbis.VorbisComment
import kotlin.math.abs

/** Quello che i metadati del file dicono sul brano: id aggiunto dall'app e volume ReplayGain. */
@UnstableApi
object LoudnessTags {
    private const val SONG_ID = "TEMPO_SONG_ID"
    private const val MAX_GAIN_DB = 40f
    private val number = Regex("[-+]?\\d+(\\.\\d+)?")

    fun songIdEntry(songId: String): Metadata.Entry = TextInformationFrame("TXXX", SONG_ID, listOf(songId))

    fun songId(metadata: Metadata?): String? = find(metadata, SONG_ID)

    /** LUFS del brano ricavati dai tag ReplayGain (riferiti a -18) o R128 (riferiti a -23). */
    fun lufs(metadata: Metadata?): Float? =
            gain(find(metadata, "REPLAYGAIN_TRACK_GAIN"), 1f)?.let { -18f - it }
                    ?: gain(find(metadata, "R128_TRACK_GAIN"), 256f)?.let { -23f - it }

    internal fun gain(text: String?, scale: Float): Float? {
        val db = number.find(text ?: return null)?.value?.toFloatOrNull()?.div(scale) ?: return null
        return db.takeIf { abs(it) <= MAX_GAIN_DB }
    }

    private fun find(metadata: Metadata?, name: String): String? {
        for (i in 0 until (metadata?.length() ?: 0)) {
            val (key, value) = when (val entry = metadata!!.get(i)) {
                is TextInformationFrame -> entry.description to entry.values.firstOrNull()
                is VorbisComment -> entry.key to entry.value
                is InternalFrame -> entry.description to entry.text
                else -> continue
            }
            if (name.equals(key, ignoreCase = true) && value != null) return value
        }
        return null
    }
}
