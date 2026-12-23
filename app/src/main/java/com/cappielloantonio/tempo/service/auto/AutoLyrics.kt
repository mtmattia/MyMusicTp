package com.cappielloantonio.tempo.service.auto

import android.content.Context
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.car.app.connection.CarConnection
import androidx.lifecycle.LiveData
import androidx.lifecycle.Observer
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import com.cappielloantonio.tempo.repository.OpenRepository
import com.cappielloantonio.tempo.subsonic.models.LyricsList
import com.cappielloantonio.tempo.util.Constants
import com.cappielloantonio.tempo.util.OpenSubsonicExtensionsUtil
import com.cappielloantonio.tempo.util.Preferences

/**
 * Con Android Auto collegato mostra il verso corrente accanto all'artista ("Artista - verso").
 *
 * Cambia solo i metadati "in riproduzione" della sessione: i MediaItem, la coda e il database
 * tengono sempre l'artista originale. Va usato solo dal main thread.
 */
@UnstableApi
class AutoLyrics(context: Context) {
    private val handler = Handler(Looper.getMainLooper())
    private val tick = Runnable { onTick() }
    private val carConnection = CarConnection(context.applicationContext).type
    private val carObserver = Observer<Int> { onCarConnection(it == CarConnection.CONNECTION_TYPE_PROJECTION) }

    private var player: VersePlayer? = null
    private var connected = false

    private var mediaId: String? = null
    private var verses: List<Verse> = emptyList()
    private var offsetMs = 0
    private var attempts = 0
    private var requestedAtMs = 0L
    private var request: LiveData<LyricsList>? = null
    private val lyricsObserver = Observer<LyricsList> { onLyrics(it) }

    init {
        carConnection.observeForever(carObserver)
    }

    /** Il player da dare alla sessione al posto di [newPlayer]. */
    fun wrap(newPlayer: Player): Player {
        resetTrack(null)
        return VersePlayer(newPlayer).also { player = it }
    }

    fun release() {
        carConnection.removeObserver(carObserver)
        handler.removeCallbacks(tick)
        resetTrack(null)
        player = null
    }

    private fun onCarConnection(isConnected: Boolean) {
        if (connected == isConnected) return
        connected = isConnected
        handler.removeCallbacks(tick)
        if (isConnected) {
            onTick()
        } else {
            resetTrack(null)
            player?.clearVerse()
        }
    }

    private fun onTick() {
        val player = player
        if (!Preferences.isAutoLyricsEnabled()) {
            resetTrack(null)
            player?.clearVerse()
        } else if (player != null) {
            val item = player.currentMediaItem
            if (item?.mediaId != mediaId) resetTrack(item?.mediaId)

            val type = item?.mediaMetadata?.extras?.getString("type")
            if (mediaId != null && type == Constants.MEDIA_TYPE_MUSIC) requestLyrics()

            if (verses.isNotEmpty()) player.setVerse(VerseSplitter.verseAt(verses, player.currentPosition + offsetMs + LEAD_MS))
        }
        handler.postDelayed(tick, if (verses.isNotEmpty() && player?.isPlaying == true) ACTIVE_TICK_MS else IDLE_TICK_MS)
    }

    // In auto la rete può mancare per un attimo: qualche nuovo tentativo, poi si rinuncia.
    private fun requestLyrics() {
        val now = SystemClock.elapsedRealtime()
        if (attempts > 0 && (request == null || attempts >= MAX_ATTEMPTS || now - requestedAtMs < RETRY_MS)) return
        if (!OpenSubsonicExtensionsUtil.isSongLyricsExtensionAvailable()) return

        attempts++
        requestedAtMs = now
        request?.removeObserver(lyricsObserver)
        request = OpenRepository().getLyricsBySongId(mediaId).also { it.observeForever(lyricsObserver) }
    }

    private fun onLyrics(lyrics: LyricsList) {
        cancelRequest()
        val synced = lyrics.structuredLyrics?.firstOrNull { it.synced && !it.line.isNullOrEmpty() } ?: return
        offsetMs = synced.offset
        verses = VerseSplitter.split(synced.line.orEmpty())
    }

    private fun resetTrack(newMediaId: String?) {
        cancelRequest()
        mediaId = newMediaId
        verses = emptyList()
        offsetMs = 0
        attempts = 0
    }

    private fun cancelRequest() {
        request?.removeObserver(lyricsObserver)
        request = null
    }

    private class VersePlayer(player: Player) : ForwardingPlayer(player) {
        private val listeners = mutableListOf<Player.Listener>()
        private var verseMediaId: String? = null
        private var verse = ""

        override fun addListener(listener: Player.Listener) {
            super.addListener(listener)
            listeners.add(listener)
        }

        override fun removeListener(listener: Player.Listener) {
            super.removeListener(listener)
            listeners.remove(listener)
        }

        override fun getMediaMetadata(): MediaMetadata {
            val original = super.getMediaMetadata()
            // Al cambio brano il verso vecchio non deve finire sul brano nuovo
            if (verseMediaId == null || verseMediaId != currentMediaItem?.mediaId) return original

            val artist = original.artist?.toString().orEmpty()
            val extras = Bundle(original.extras ?: Bundle.EMPTY).apply { putString(EXTRA_ORIGINAL_ARTIST, artist) }
            return original.buildUpon()
                    .setArtist(listOf(artist, verse).filter { it.isNotEmpty() }.joinToString(" - "))
                    .setExtras(extras)
                    .build()
        }

        fun setVerse(newVerse: String) = update(currentMediaItem?.mediaId, newVerse)

        fun clearVerse() = update(null, "")

        private fun update(newMediaId: String?, newVerse: String) {
            if (verseMediaId == newMediaId && verse == newVerse) return
            verseMediaId = newMediaId
            verse = newVerse
            val metadata = mediaMetadata
            listeners.toList().forEach { it.onMediaMetadataChanged(metadata) }
        }
    }

    companion object {
        private const val EXTRA_ORIGINAL_ARTIST = "autoLyricsOriginalArtist"
        // Anticipo sul canto, per avere il tempo di leggere il verso
        private const val LEAD_MS = 500L
        private const val ACTIVE_TICK_MS = 200L
        private const val IDLE_TICK_MS = 1_000L
        private const val RETRY_MS = 20_000L
        private const val MAX_ATTEMPTS = 3

        /** Vero se [metadata] porta un verso: stesso brano, l'interfaccia sul telefono non cambia. */
        @JvmStatic
        fun hasVerse(metadata: MediaMetadata): Boolean =
                metadata.extras?.containsKey(EXTRA_ORIGINAL_ARTIST) == true

        /** [metadata] con il nome originale dell'artista. */
        @JvmStatic
        fun withoutVerse(metadata: MediaMetadata): MediaMetadata =
                if (!hasVerse(metadata)) metadata
                else metadata.buildUpon().setArtist(metadata.extras?.getString(EXTRA_ORIGINAL_ARTIST)).build()
    }
}
