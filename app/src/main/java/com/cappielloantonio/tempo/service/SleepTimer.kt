package com.cappielloantonio.tempo.service

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer

/**
 * Timer di spegnimento: mette in pausa la musica dopo un certo tempo o alla fine del brano.
 *
 * Vive nel processo dell'app insieme a [MediaService], che gli passa il player attivo
 * (locale o Cast). Va usato solo dal main thread.
 */
@UnstableApi
object SleepTimer {
    enum class Mode { OFF, DURATION, END_OF_TRACK }

    /** [deadlineMs] è riferito a [SystemClock.elapsedRealtime] e vale solo per [Mode.DURATION]. */
    data class State(val mode: Mode, val deadlineMs: Long = 0) {
        val remainingMs: Long
            get() = maxOf(0L, deadlineMs - SystemClock.elapsedRealtime())
    }

    private const val WAKE_LOCK_MARGIN_MS = 60_000L

    private val handler = Handler(Looper.getMainLooper())
    private val expireRunnable = Runnable { expire() }
    private val mutableState = MutableLiveData(State(Mode.OFF))

    private var current = State(Mode.OFF)
    private var player: Player? = null
    private var wakeLock: PowerManager.WakeLock? = null

    @JvmStatic
    val state: LiveData<State>
        get() = mutableState

    @JvmStatic
    fun startDuration(durationMs: Long) {
        handler.removeCallbacks(expireRunnable)
        handler.postDelayed(expireRunnable, durationMs)
        update(State(Mode.DURATION, SystemClock.elapsedRealtime() + durationMs))
    }

    @JvmStatic
    fun startEndOfTrack() {
        handler.removeCallbacks(expireRunnable)
        update(State(Mode.END_OF_TRACK))
    }

    @JvmStatic
    fun cancel() {
        handler.removeCallbacks(expireRunnable)
        update(State(Mode.OFF))
    }

    /** Da chiamare a ogni cambio di player: il timer in corso passa a quello nuovo. */
    fun attach(context: Context, newPlayer: Player) {
        detachPlayer()
        // L'ExoPlayer locale tiene già sveglia la CPU mentre suona; con il Cast non lo fa nessuno
        // e in standby il conto alla rovescia si fermerebbe.
        if (newPlayer !is ExoPlayer) {
            wakeLock = (context.getSystemService(Context.POWER_SERVICE) as PowerManager)
                    .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Tempo:SleepTimer")
                    .apply { setReferenceCounted(false) }
        }
        player = newPlayer
        newPlayer.addListener(listener)
        applyToPlayer()
    }

    /** Da chiamare prima di rilasciare il player, quando il servizio si chiude. */
    fun release() {
        cancel()
        detachPlayer()
    }

    private fun detachPlayer() {
        player?.removeListener(listener)
        (player as? ExoPlayer)?.pauseAtEndOfMediaItems = false
        player = null
        wakeLock?.release()
        wakeLock = null
    }

    private fun update(newState: State) {
        current = newState
        mutableState.value = newState
        applyToPlayer()
    }

    private fun applyToPlayer() {
        (player as? ExoPlayer)?.pauseAtEndOfMediaItems = current.mode == Mode.END_OF_TRACK

        val lock = wakeLock ?: return
        if (current.mode == Mode.DURATION && player?.playWhenReady == true) {
            lock.acquire(current.remainingMs + WAKE_LOCK_MARGIN_MS)
        } else {
            lock.release()
        }
    }

    private fun expire() {
        player?.pause()
        cancel()
    }

    private val listener = object : Player.Listener {
        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
            if (current.mode == Mode.DURATION) {
                // In pausa il telefono può dormire e il timer scadere in ritardo: se la musica
                // riparte dopo la scadenza, non va fermata di nuovo.
                if (playWhenReady && current.remainingMs == 0L) cancel() else applyToPlayer()
            } else if (current.mode == Mode.END_OF_TRACK &&
                    !playWhenReady && reason == Player.PLAY_WHEN_READY_CHANGE_REASON_END_OF_MEDIA_ITEM
            ) {
                cancel()
                // Ci si ferma pronti sul brano dopo: così quello appena finito conta come ascoltato
                // e alla ripresa non si riparte dalla sua coda.
                player?.let {
                    if (it.repeatMode != Player.REPEAT_MODE_ONE && it.hasNextMediaItem()) it.seekToNextMediaItem()
                }
            }
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            if (current.mode == Mode.END_OF_TRACK && playbackState == Player.STATE_ENDED) cancel()
        }

        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            // Il CastPlayer non sa fermarsi a fine brano: lo si ferma appena parte il successivo.
            if (current.mode == Mode.END_OF_TRACK && player !is ExoPlayer &&
                    (reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO || reason == Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT)
            ) {
                expire()
            }
        }
    }
}
