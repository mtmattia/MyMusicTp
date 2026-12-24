package com.cappielloantonio.tempo.service

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import androidx.media3.common.util.BitmapLoader
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSourceBitmapLoader
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.session.CacheBitmapLoader
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.MoreExecutors

/**
 * Copertina della sessione multimediale, rimpicciolita.
 *
 * La sessione rimanda la copertina al sistema a ogni aggiornamento dei metadati (con i versi su
 * Android Auto, ogni pochi secondi): a grandezza originale sarebbero decine di MB ogni volta.
 */
@UnstableApi
class SessionArtworkLoader private constructor(private val loader: BitmapLoader) : BitmapLoader {
    override fun supportsMimeType(mimeType: String): Boolean = loader.supportsMimeType(mimeType)

    override fun decodeBitmap(data: ByteArray): ListenableFuture<Bitmap> = shrink(loader.decodeBitmap(data))

    override fun loadBitmap(uri: Uri): ListenableFuture<Bitmap> = shrink(loader.loadBitmap(uri))

    private fun shrink(future: ListenableFuture<Bitmap>): ListenableFuture<Bitmap> =
            Futures.transform(future, { shrink(it!!) }, MoreExecutors.directExecutor())

    private fun shrink(bitmap: Bitmap): Bitmap {
        val largest = maxOf(bitmap.width, bitmap.height)
        val small = if (largest <= MAX_PX) bitmap else Bitmap.createScaledBitmap(
                bitmap,
                (bitmap.width * MAX_PX / largest).coerceAtLeast(1),
                (bitmap.height * MAX_PX / largest).coerceAtLeast(1),
                true
        )
        // In memoria condivisa il sistema non ne fa una copia a ogni invio
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) small.asShared() else small
    }

    companion object {
        private const val MAX_PX = 640

        @JvmStatic
        fun create(context: Context): BitmapLoader = CacheBitmapLoader(
                SessionArtworkLoader(
                        DataSourceBitmapLoader(
                                DataSourceBitmapLoader.DEFAULT_EXECUTOR_SERVICE.get()!!,
                                DefaultDataSource.Factory(context),
                                null,
                                MAX_PX * 2
                        )
                )
        )
    }
}
