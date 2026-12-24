package com.cappielloantonio.tempo.service.loudness

import androidx.media3.common.Format
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.ForwardingAudioSink
import com.cappielloantonio.tempo.util.Preferences
import java.nio.ByteBuffer

/**
 * Fa suonare tutti i brani allo stesso volume. Se il volume del brano è già noto (tag o
 * [LoudnessScanner]) il guadagno è giusto dal primo campione, altrimenti si parte prudenti e si
 * corregge misurando il brano mentre suona.
 */
@UnstableApi
class UniformVolumeProcessor : BaseAudioProcessor() {
    private var nextSongId: String? = null

    private var songId: String? = null
    private var format = AudioFormat.NOT_SET
    private var meter: LoudnessMeter? = null
    private var leveler = VolumeLeveler(44100)
    private var wholeSong = true
    private var liveGainDb = 0f
    private var secondsAtLastUpdate = 0f

    private var samples = FloatArray(0)
    private var frame = FloatArray(0)

    /** Uscita audio che avvisa questo processore del brano in arrivo. */
    fun wrap(sink: AudioSink): AudioSink = object : ForwardingAudioSink(sink) {
        override fun configure(inputFormat: Format, specifiedBufferSize: Int, outputChannels: IntArray?) {
            nextSongId = LoudnessTags.songId(inputFormat.metadata)
            super.configure(inputFormat, specifiedBufferSize, outputChannels)
        }
    }

    override fun onConfigure(inputAudioFormat: AudioFormat): AudioFormat =
            if (PcmSamples.isSupported(inputAudioFormat.encoding)) inputAudioFormat else AudioFormat.NOT_SET

    // Il flush arriva quando il brano precedente è uscito tutto: è il confine esatto tra i due.
    override fun onFlush() {
        if (nextSongId == songId && inputAudioFormat == format) {
            if ((meter?.measuredSeconds ?: 0f) > 0f) wholeSong = false
            return
        }
        songId = nextSongId
        format = inputAudioFormat
        if (format == AudioFormat.NOT_SET) return

        meter = LoudnessMeter(format.sampleRate, format.channelCount)
        frame = FloatArray(format.channelCount)
        wholeSong = true
        secondsAtLastUpdate = 0f
        liveGainDb = VolumeLeveler.liveGainFor(VolumeLeveler.ASSUMED_LUFS, 0f)
        leveler = VolumeLeveler(format.sampleRate)
        leveler.jumpTo(targetDb())
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val bytes = inputBuffer.remaining()
        if (bytes == 0) return
        val output = replaceOutputBuffer(bytes)

        val target = targetDb()
        val measuring = isMeasuring()
        if (!measuring && leveler.isIdle(target)) {
            output.put(inputBuffer)
            output.flip()
            return
        }

        val encoding = format.encoding
        val channels = format.channelCount
        val count = bytes / PcmSamples.bytesPerSample(encoding)
        if (samples.size < count) samples = FloatArray(count)
        for (i in 0 until count) samples[i] = PcmSamples.read(inputBuffer, encoding)

        if (measuring) measure(count / channels, channels)
        leveler.process(samples, count / channels, channels, target)

        for (i in 0 until count) PcmSamples.write(output, encoding, samples[i])
        output.flip()
    }

    override fun onQueueEndOfStream() {
        val id = songId ?: return
        val meter = meter ?: return
        if (isMeasuring() && wholeSong && meter.measuredSeconds >= MIN_SAVED_SECONDS) {
            meter.integrated()?.let { LoudnessStore.put(id, it) }
        }
    }

    override fun onReset() {
        nextSongId = null
        songId = null
        format = AudioFormat.NOT_SET
        meter = null
        samples = FloatArray(0)
    }

    private fun isMeasuring(): Boolean {
        val id = songId ?: return false
        return Preferences.isUniformVolumeEnabled() && LoudnessStore.get(id) == null
    }

    private fun targetDb(): Float {
        val id = songId
        if (id == null || !Preferences.isUniformVolumeEnabled()) return 0f
        return LoudnessStore.get(id)?.let(VolumeLeveler::gainFor) ?: liveGainDb
    }

    private fun measure(frames: Int, channels: Int) {
        val meter = meter ?: return
        var i = 0
        for (f in 0 until frames) {
            for (c in 0 until channels) frame[c] = samples[i++]
            meter.addFrame(frame)
        }
        val seconds = meter.measuredSeconds
        if (seconds >= FIRST_ESTIMATE_SECONDS && seconds - secondsAtLastUpdate >= 1f) {
            secondsAtLastUpdate = seconds
            meter.integrated()?.let { liveGainDb = VolumeLeveler.liveGainFor(it, seconds) }
        }
    }

    private companion object {
        const val FIRST_ESTIMATE_SECONDS = 3f
        const val MIN_SAVED_SECONDS = 60f
    }
}
