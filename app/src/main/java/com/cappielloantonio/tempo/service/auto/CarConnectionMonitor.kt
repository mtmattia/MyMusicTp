package com.cappielloantonio.tempo.service.auto

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.core.content.ContextCompat
import java.util.concurrent.Executors

/**
 * Dice se il telefono è collegato ad Android Auto. Va usato dal main thread.
 *
 * Fa lo stesso lavoro di androidx.car.app CarConnection, ma con un collegamento "unstable" al
 * provider di Android Auto: con quello della libreria, se il processo di Android Auto si chiude,
 * Android chiude anche Tempo (REASON_DEPENDENCY_DIED).
 */
class CarConnectionMonitor(context: Context, private val onChange: (Boolean) -> Unit) {
    private val context = context.applicationContext
    private val handler = Handler(Looper.getMainLooper())
    private val executor = Executors.newSingleThreadExecutor()
    private var released = false

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = refresh()
    }

    init {
        ContextCompat.registerReceiver(
                this.context, receiver, IntentFilter(ACTION_UPDATED), ContextCompat.RECEIVER_EXPORTED
        )
        refresh()
    }

    fun release() {
        released = true
        context.unregisterReceiver(receiver)
        executor.shutdown()
    }

    private fun refresh() {
        if (released) return
        executor.execute {
            val connected = isProjecting()
            handler.post { if (!released) onChange(connected) }
        }
    }

    private fun isProjecting(): Boolean = try {
        context.contentResolver.acquireUnstableContentProviderClient(AUTHORITY)?.use { client ->
            client.query(Uri.parse("content://$AUTHORITY"), arrayOf(COLUMN_STATE), null, null, null)?.use { cursor ->
                val column = cursor.getColumnIndex(COLUMN_STATE)
                column >= 0 && cursor.moveToNext() && cursor.getInt(column) == TYPE_PROJECTION
            }
        } ?: false
    } catch (e: Exception) {
        Log.w("CarConnectionMonitor", "Stato di Android Auto non disponibile", e)
        false
    }

    private companion object {
        const val AUTHORITY = "androidx.car.app.connection"
        const val ACTION_UPDATED = "androidx.car.app.connection.action.CAR_CONNECTION_UPDATED"
        const val COLUMN_STATE = "CarConnectionState"
        const val TYPE_PROJECTION = 2
    }
}
