package com.cappielloantonio.tempo.subsonic.offline

import android.os.SystemClock
import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData

/**
 * Ricorda se il server risponde. Quando e' giu' le richieste non lo aspettano piu' una per una:
 * ne passa solo una ogni [RETRY_AFTER_MS], per accorgersi che e' tornato.
 */
object ServerStatus {
    const val RETRY_AFTER_MS = 30_000L

    private val live = MutableLiveData(false)
    private var down = false
    private var lastAttempt = 0L

    @JvmStatic
    fun getUnreachable(): LiveData<Boolean> = live

    @JvmStatic
    @Synchronized
    fun isUnreachable(): Boolean = down

    @JvmStatic
    @Synchronized
    fun markUnreachable() {
        lastAttempt = SystemClock.elapsedRealtime()
        if (down) return
        down = true
        live.postValue(true)
    }

    @JvmStatic
    @Synchronized
    fun markReachable() {
        if (!down) return
        down = false
        live.postValue(false)
    }

    @Synchronized
    fun shouldTry(): Boolean {
        if (!down) return true
        val now = SystemClock.elapsedRealtime()
        if (now - lastAttempt < RETRY_AFTER_MS) return false
        lastAttempt = now
        return true
    }
}
