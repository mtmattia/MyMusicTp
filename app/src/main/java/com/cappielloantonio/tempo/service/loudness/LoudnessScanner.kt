package com.cappielloantonio.tempo.service.loudness

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaFormat
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import android.util.Log
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.MediaExtractorCompat
import com.cappielloantonio.tempo.util.DownloadUtil
import com.cappielloantonio.tempo.util.Preferences
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.Executors

/**
 * Misura il volume del brano successivo mentre suona quello corrente, così quando tocca a lui
 * parte già al livello giusto. Il file passa dalla cache dello streaming: il player lo ritrova lì
 * e non viene scaricato due volte. Va usato solo dal main thread.
 */
@UnstableApi
class LoudnessScanner private constructor(context: Context, private val player: ExoPlayer) : Player.Listener {
    private val context = context.applicationContext
    private val handler = Handler(Looper.getMainLooper())
    private val checkRunnable = Runnable { check() }
    private val executor = Executors.newSingleThreadExecutor()
    private val attempts = HashMap<String, Int>()

    @Volatile
    private var networkFailed = false
    private var scanning = false

    @Volatile
    private var released = false

    fun release() {
        released = true
        handler.removeCallbacks(checkRunnable)
        player.removeListener(this)
        executor.shutdown()
    }

    override fun onEvents(player: Player, events: Player.Events) {
        if (events.containsAny(
                        Player.EVENT_IS_PLAYING_CHANGED,
                        Player.EVENT_MEDIA_ITEM_TRANSITION,
                        Player.EVENT_TIMELINE_CHANGED,
                        Player.EVENT_SHUFFLE_MODE_ENABLED_CHANGED,
                        Player.EVENT_REPEAT_MODE_CHANGED
                )
        ) scheduleCheck(FIRST_CHECK_MS)
    }

    private fun scheduleCheck(delayMs: Long) {
        handler.removeCallbacks(checkRunnable)
        if (!released) handler.postDelayed(checkRunnable, delayMs)
    }

    private fun check() {
        if (released || scanning || !player.isPlaying || !Preferences.isUniformVolumeEnabled()) return

        // Il brano corrente si misura solo se è scaricato: in streaming lo sta già leggendo il player.
        val current = player.currentMediaItem
        if (current != null && isDownloaded(current) && scan(current)) return

        val nextIndex = player.nextMediaItemIndex
        if (nextIndex == C.INDEX_UNSET) return
        val next = player.getMediaItemAt(nextIndex)
        if (!isDownloaded(next)) {
            // Senza cache il brano verrebbe scaricato due volte.
            if (Preferences.getStreamingCacheSize() <= 0) return
            // Prima viene il brano che sta suonando: si aspetta che abbia un buffer sicuro.
            if (player.isLoading && player.totalBufferedDuration < SAFE_BUFFER_MS) {
                scheduleCheck(RETRY_MS)
                return
            }
        }
        scan(next)
    }

    /** Avvia la misura; false se per questo brano non serve o non si può fare. */
    private fun scan(item: MediaItem): Boolean {
        val uri = item.localConfiguration?.uri ?: return false
        val songId = SongExtractorsFactory.songIdOf(uri) ?: return false
        val duration = item.mediaMetadata.extras?.getInt("duration") ?: 0
        if (duration > MAX_DURATION_SECONDS || LoudnessStore.get(songId) != null) return false
        val attempt = (attempts[songId] ?: 0) + 1
        if (attempt > MAX_ATTEMPTS) return false
        attempts[songId] = attempt

        scanning = true
        networkFailed = false
        executor.execute {
            Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND)
            try {
                measure(uri, songId, duration)?.let { LoudnessStore.put(songId, it) }
            } catch (e: Exception) {
                // Formato che il telefono non decodifica o rete assente: ci pensa la misura dal vivo.
                Log.w(TAG, "Volume non misurato per $songId", e)
            }
            handler.post {
                scanning = false
                // Senza rete si riprova finché non torna; gli altri errori hanno pochi tentativi.
                if (networkFailed) attempts.remove(songId)
                scheduleCheck(if (LoudnessStore.get(songId) != null) 0 else FAILED_RETRY_MS)
            }
        }
        return true
    }

    private fun isDownloaded(item: MediaItem): Boolean {
        val uri = item.localConfiguration?.uri ?: return false
        return DownloadUtil.getDownloadTracker(context).getCompletedDownloadRequest(item.mediaId)?.uri == uri
    }

    private fun measure(uri: Uri, songId: String, durationSeconds: Int): Float? {
        var error: IOException? = null
        val sources = DownloadUtil.getDataSourceFactory(context)
        val extractor = MediaExtractorCompat(SongExtractorsFactory(songId)) {
            StopOnErrorDataSource(sources.createDataSource()) {
                error = it
                networkFailed = true
            }
        }
        try {
            extractor.setDataSource(uri.toString())
            // Aprendo il file si leggono anche i tag ReplayGain: se ci sono, il lavoro è finito.
            if (LoudnessStore.get(songId) != null) return null

            for (track in 0 until extractor.trackCount) {
                val format = extractor.getTrackFormat(track)
                val mime = format.getString(MediaFormat.KEY_MIME) ?: continue
                if (!mime.startsWith("audio/")) continue
                extractor.selectTrack(track)
                val meter = decode(extractor, format, mime) ?: return null
                // Se la rete cade, per l'extractor il file è finito: una misura a metà non va salvata.
                error?.let { throw it }
                return if (meter.measuredSeconds >= durationSeconds * MIN_MEASURED_PART) meter.integrated() else null
            }
            return null
        } finally {
            extractor.release()
        }
    }

    private fun decode(extractor: MediaExtractorCompat, format: MediaFormat, mime: String): LoudnessMeter? {
        val codec = MediaCodec.createDecoderByType(mime)
        try {
            codec.configure(format, null, null, 0)
            codec.start()

            val info = MediaCodec.BufferInfo()
            var meter: LoudnessMeter? = null
            var frame = FloatArray(0)
            var encoding = C.ENCODING_PCM_16BIT
            var inputEnded = false
            var lastTimeUs = C.TIME_UNSET

            val deadline = SystemClock.elapsedRealtime() + MAX_SCAN_MS
            while (!released && SystemClock.elapsedRealtime() < deadline) {
                if (!inputEnded) {
                    val index = codec.dequeueInputBuffer(CODEC_TIMEOUT_US)
                    if (index >= 0) {
                        val size = extractor.readSampleData(codec.getInputBuffer(index)!!, 0)
                        val timeUs = extractor.sampleTime
                        // A fine file FlacExtractor ripete all'infinito l'ultimo campione invece di dare -1.
                        val repeated = mime == MimeTypes.AUDIO_FLAC && timeUs == lastTimeUs
                        if (size <= 0 || repeated) {
                            codec.queueInputBuffer(index, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputEnded = true
                        } else {
                            codec.queueInputBuffer(index, 0, size, timeUs, 0)
                            lastTimeUs = timeUs
                            extractor.advance()
                        }
                    }
                }

                val index = codec.dequeueOutputBuffer(info, CODEC_TIMEOUT_US)
                if (index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED || (index >= 0 && meter == null)) {
                    val output = codec.outputFormat
                    encoding = pcmEncoding(output)
                    if (!PcmSamples.isSupported(encoding)) return null
                    val channels = output.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                    if (meter == null || frame.size != channels) {
                        meter = LoudnessMeter(output.getInteger(MediaFormat.KEY_SAMPLE_RATE), channels)
                        frame = FloatArray(channels)
                    }
                }
                if (index >= 0) {
                    val buffer = codec.getOutputBuffer(index)!!
                    buffer.position(info.offset)
                    buffer.limit(info.offset + info.size)
                    add(buffer.slice().order(ByteOrder.nativeOrder()), encoding, frame, meter!!)
                    codec.releaseOutputBuffer(index, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return meter
                }
            }
            return null
        } finally {
            codec.release()
        }
    }

    private fun add(buffer: ByteBuffer, encoding: Int, frame: FloatArray, meter: LoudnessMeter) {
        val frameBytes = PcmSamples.bytesPerSample(encoding) * frame.size
        while (buffer.remaining() >= frameBytes) {
            for (c in frame.indices) frame[c] = PcmSamples.read(buffer, encoding)
            meter.addFrame(frame)
        }
    }

    private fun pcmEncoding(format: MediaFormat): Int {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N || !format.containsKey(MediaFormat.KEY_PCM_ENCODING)) {
            return C.ENCODING_PCM_16BIT
        }
        return when (format.getInteger(MediaFormat.KEY_PCM_ENCODING)) {
            AudioFormat.ENCODING_PCM_16BIT -> C.ENCODING_PCM_16BIT
            AudioFormat.ENCODING_PCM_FLOAT -> C.ENCODING_PCM_FLOAT
            AudioFormat.ENCODING_PCM_24BIT_PACKED -> C.ENCODING_PCM_24BIT
            AudioFormat.ENCODING_PCM_32BIT -> C.ENCODING_PCM_32BIT
            else -> C.ENCODING_INVALID
        }
    }

    companion object {
        private const val TAG = "LoudnessScanner"
        private const val FIRST_CHECK_MS = 2_000L
        private const val RETRY_MS = 5_000L
        private const val FAILED_RETRY_MS = 20_000L
        private const val MAX_ATTEMPTS = 3
        private const val SAFE_BUFFER_MS = 20_000L
        private const val MIN_MEASURED_PART = 0.9f
        private const val MAX_SCAN_MS = 5 * 60_000L
        private const val CODEC_TIMEOUT_US = 10_000L
        private const val MAX_DURATION_SECONDS = 15 * 60

        fun attach(context: Context, player: ExoPlayer) =
                LoudnessScanner(context, player).also { player.addListener(it) }
    }
}
