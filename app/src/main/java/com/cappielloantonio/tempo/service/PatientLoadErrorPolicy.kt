package com.cappielloantonio.tempo.service

import android.os.SystemClock
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.HttpDataSource.InvalidResponseCodeException
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy.LoadErrorInfo
import java.util.concurrent.ConcurrentHashMap

/**
 * Se cade la rete o il server, il brano aspetta in buffering e riparte da solo dallo stesso punto.
 *
 * Con i 3 tentativi predefiniti il player andava in errore dopo pochi secondi: Android Auto
 * mostrava l'errore, il servizio non era piu' in primo piano e Android poteva chiudere l'app,
 * perdendo la coda. In buffering il servizio resta in primo piano. Chi mette in pausa durante
 * l'attesa resta in pausa.
 */
@UnstableApi
class PatientLoadErrorPolicy : DefaultLoadErrorHandlingPolicy(Int.MAX_VALUE) {
    private val firstErrorAt = ConcurrentHashMap<Long, Long>()

    override fun getRetryDelayMsFor(loadErrorInfo: LoadErrorInfo): Long {
        val delayMs = super.getRetryDelayMsFor(loadErrorInfo)
        if (delayMs == C.TIME_UNSET) return delayMs

        val now = SystemClock.elapsedRealtime()
        val taskId = loadErrorInfo.loadEventInfo.loadTaskId
        // Il conteggio riparte da 1 quando nel frattempo e' arrivato altro audio
        if (loadErrorInfo.errorCount == 1) firstErrorAt[taskId] = now
        val waitedMs = now - (firstErrorAt.putIfAbsent(taskId, now) ?: now)

        val httpCode = (loadErrorInfo.exception as? InvalidResponseCodeException)?.responseCode
        return if (shouldRetry(httpCode, loadErrorInfo.errorCount, waitedMs)) delayMs else C.TIME_UNSET
    }

    override fun onLoadTaskConcluded(loadTaskId: Long) {
        firstErrorAt.remove(loadTaskId)
    }

    companion object {
        /** Oltre, la musica non deve piu' ripartire da sola. */
        internal const val MAX_WAIT_MS = 10 * 60_000L
        private const val MAX_REFUSALS = 3

        /** Un 4xx e' una risposta del server (brano tolto, accesso negato): inutile insistere a lungo. */
        internal fun shouldRetry(httpCode: Int?, errorCount: Int, waitedMs: Long): Boolean {
            val refused = httpCode in 400..499 && httpCode != 408 && httpCode != 429
            return if (refused) errorCount <= MAX_REFUSALS else waitedMs < MAX_WAIT_MS
        }
    }
}
