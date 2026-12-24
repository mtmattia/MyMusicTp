package com.cappielloantonio.tempo.service.loudness

import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer

/** Legge e scrive campioni PCM (little endian, come li usa Android) in virgola mobile. */
@UnstableApi
object PcmSamples {
    fun isSupported(encoding: Int) = bytesPerSample(encoding) != 0

    fun bytesPerSample(encoding: Int) = when (encoding) {
        C.ENCODING_PCM_16BIT -> 2
        C.ENCODING_PCM_24BIT -> 3
        C.ENCODING_PCM_32BIT, C.ENCODING_PCM_FLOAT -> 4
        else -> 0
    }

    fun read(buffer: ByteBuffer, encoding: Int): Float = when (encoding) {
        C.ENCODING_PCM_16BIT -> buffer.short / 32768f
        C.ENCODING_PCM_24BIT -> {
            val low = buffer.get().toInt() and 0xFF
            val mid = buffer.get().toInt() and 0xFF
            ((buffer.get().toInt() shl 16) or (mid shl 8) or low) / 8388608f
        }
        C.ENCODING_PCM_32BIT -> buffer.int / 2147483648f
        else -> buffer.float
    }

    fun write(buffer: ByteBuffer, encoding: Int, sample: Float) {
        when (encoding) {
            C.ENCODING_PCM_16BIT ->
                buffer.putShort(Math.round(sample * 32768f).coerceIn(-32768, 32767).toShort())
            C.ENCODING_PCM_24BIT -> {
                val value = Math.round(sample * 8388608f).coerceIn(-8388608, 8388607)
                buffer.put(value.toByte())
                buffer.put((value shr 8).toByte())
                buffer.put((value shr 16).toByte())
            }
            // La conversione da Double a Int satura da sola ai limiti.
            C.ENCODING_PCM_32BIT -> buffer.putInt((sample * 2147483648.0).toInt())
            else -> buffer.putFloat(sample)
        }
    }
}
