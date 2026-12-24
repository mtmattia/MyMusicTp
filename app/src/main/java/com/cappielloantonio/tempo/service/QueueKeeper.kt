package com.cappielloantonio.tempo.service

import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaSession.MediaItemsWithStartPosition
import com.cappielloantonio.tempo.model.Chronology
import com.cappielloantonio.tempo.repository.QueueRepository
import com.cappielloantonio.tempo.subsonic.models.Child
import com.cappielloantonio.tempo.util.MappingUtil
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.SettableFuture
import java.util.concurrent.Executors

/**
 * Salva la coda avviata da Android Auto e la rimette nel player quando il servizio riparte.
 * Quella avviata dal telefono la salva gia' [MediaManager].
 */
@UnstableApi
object QueueKeeper {
    private const val TAG = "QueueKeeper"
    private val executor = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())

    fun save(items: List<MediaItem>, startIndex: Int) {
        // Radio e podcast non stanno nella coda salvata, come quando partono dal telefono
        if (items.isEmpty() || !items.all(::isSong)) return

        executor.execute {
            try {
                val songs = items.map(::toChild)
                val first = songs.getOrNull(if (startIndex == C.INDEX_UNSET) 0 else startIndex) ?: songs.first()
                QueueRepository().apply {
                    insertAll(songs, true, 0)
                    setLastPlayedTimestamp(first.id)
                }
            } catch (e: Exception) {
                Log.e(TAG, "Coda non salvata", e)
            }
        }
    }

    /** In pausa e senza caricare nulla: la musica parte solo se qualcuno preme play. */
    fun restore(player: Player, isReleased: () -> Boolean) = load { queue ->
        if (queue != null && !isReleased() && player.mediaItemCount == 0) {
            player.setMediaItems(queue.mediaItems, queue.startIndex, queue.startPositionMs)
        }
    }

    /** Per chi preme play prima che [restore] abbia finito, come Android Auto appena collegato. */
    fun resume(): ListenableFuture<MediaItemsWithStartPosition> {
        val result = SettableFuture.create<MediaItemsWithStartPosition>()
        load { queue ->
            if (queue != null) result.set(queue)
            else result.setException(UnsupportedOperationException("Nessuna coda salvata"))
        }
        return result
    }

    /** Chiama [onLoaded] sul main thread, con null se non c'e' una coda. */
    private fun load(onLoaded: (MediaItemsWithStartPosition?) -> Unit) = executor.execute {
        var songs: List<Child> = emptyList()
        var index = 0
        var positionMs = 0L
        try {
            val repository = QueueRepository()
            songs = repository.media
            if (songs.isNotEmpty()) {
                index = repository.lastPlayedMediaIndex.coerceIn(songs.indices)
                positionMs = repository.lastPlayedMediaTimestamp
            }
        } catch (e: Exception) {
            Log.e(TAG, "Coda non ripristinata", e)
            songs = emptyList()
        }
        mainHandler.post {
            onLoaded(
                if (songs.isEmpty()) null
                else MediaItemsWithStartPosition(MappingUtil.mapMediaItems(songs), index, positionMs)
            )
        }
    }

    private fun isSong(item: MediaItem): Boolean {
        val uri = item.localConfiguration?.uri ?: return false
        return item.mediaMetadata.extras?.getString("id") != null && uri.isHierarchical
                && uri.getQueryParameter("id") == item.mediaId
    }

    private fun toChild(item: MediaItem): Child = Chronology(item).apply {
        // Negli extras una data assente e' 0: senza questo ogni brano risulterebbe preferito
        if (starred?.time == 0L) starred = null
        if (created?.time == 0L) created = null
    }
}
