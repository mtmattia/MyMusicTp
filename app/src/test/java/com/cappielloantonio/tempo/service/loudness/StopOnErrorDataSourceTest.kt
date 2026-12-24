package com.cappielloantonio.tempo.service.loudness

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.IOException

class StopOnErrorDataSourceTest {
    /** Come una connessione caduta: prima un errore, poi "fine del file". */
    private class DroppedConnection : DataSource {
        val dropped = IOException("rete caduta")
        var reads = 0

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int = when (++reads) {
            1 -> length
            2 -> throw dropped
            else -> C.RESULT_END_OF_INPUT
        }

        override fun open(dataSpec: DataSpec) = 0L
        override fun getUri(): Uri? = null
        override fun addTransferListener(transferListener: TransferListener) = Unit
        override fun close() = Unit
    }

    @Test
    fun neverReportsEndOfFileAfterAnError() {
        val connection = DroppedConnection()
        val errors = ArrayList<IOException>()
        val source = StopOnErrorDataSource(connection) { errors.add(it) }
        val buffer = ByteArray(8)

        assertEquals(8, source.read(buffer, 0, 8))
        repeat(3) {
            assertSame(connection.dropped, assertThrows(IOException::class.java) { source.read(buffer, 0, 8) })
        }
        assertEquals(2, connection.reads)
        assertEquals(listOf(connection.dropped), errors)
    }
}
