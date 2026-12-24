package com.cappielloantonio.tempo.service.loudness

import android.net.Uri
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import java.io.IOException

/**
 * Dopo il primo errore non legge più nulla e ripete lo stesso errore.
 *
 * MediaExtractorCompat ignora gli errori di rete e continua a leggere: la connessione caduta
 * risponde "fine del file" e la cache salva quel punto come lunghezza del brano, che da lì in poi
 * verrebbe riprodotto troncato.
 */
@UnstableApi
class StopOnErrorDataSource(private val source: DataSource, private val onError: (IOException) -> Unit) : DataSource {
    private var error: IOException? = null

    override fun open(dataSpec: DataSpec): Long = guard { source.open(dataSpec) }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int = guard { source.read(buffer, offset, length) }

    override fun getUri(): Uri? = source.uri

    override fun getResponseHeaders(): Map<String, List<String>> = source.responseHeaders

    override fun addTransferListener(transferListener: TransferListener) = source.addTransferListener(transferListener)

    override fun close() = source.close()

    private inline fun <T> guard(action: () -> T): T {
        error?.let { throw it }
        try {
            return action()
        } catch (e: IOException) {
            error = e
            onError(e)
            throw e
        }
    }
}
