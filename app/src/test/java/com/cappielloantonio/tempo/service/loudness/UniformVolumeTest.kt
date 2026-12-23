package com.cappielloantonio.tempo.service.loudness

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.sin

class UniformVolumeTest {
    private fun sine(dbfs: Float, seconds: Int, rate: Int = 48000): FloatArray {
        val amplitude = 10f.pow(dbfs / 20)
        return FloatArray(rate * seconds * 2) { amplitude * sin(2 * PI * 997 * (it / 2) / rate).toFloat() }
    }

    private fun lufs(samples: FloatArray, rate: Int = 48000): Float? {
        val meter = LoudnessMeter(rate, 2)
        val frame = FloatArray(2)
        for (i in samples.indices step 2) {
            frame[0] = samples[i]
            frame[1] = samples[i + 1]
            meter.addFrame(frame)
        }
        return meter.integrated()
    }

    private fun level(samples: FloatArray, gainDb: Float): FloatArray {
        val leveler = VolumeLeveler(48000)
        leveler.jumpTo(gainDb)
        leveler.process(samples, samples.size / 2, 2, gainDb)
        return samples
    }

    // EBU Tech 3341: una sinusoide stereo da 1 kHz a -23 dBFS misura -23 LUFS.
    @Test
    fun meterMatchesReferenceTone() {
        assertEquals(-23f, lufs(sine(-23f, 5))!!, 0.1f)
        assertEquals(-33f, lufs(sine(-33f, 5))!!, 0.1f)
        assertEquals(-23f, lufs(sine(-23f, 5, 44100), 44100)!!, 0.1f)
    }

    // EBU Tech 3341, caso 3: le parti molto più basse non contano nella media.
    @Test
    fun meterIgnoresQuietParts() {
        assertEquals(-23f, lufs(sine(-36f, 10) + sine(-23f, 60) + sine(-36f, 10))!!, 0.1f)
    }

    @Test
    fun meterHasNoValueForSilence() {
        assertNull(lufs(FloatArray(48000 * 4)))
    }

    @Test
    fun loudAndQuietSongsEndUpAtTheSameVolume() {
        for (source in listOf(-6f, -14f, -24f)) {
            val song = sine(source, 5)
            val leveled = level(song, VolumeLeveler.gainFor(lufs(song)!!))
            assertEquals(VolumeLeveler.TARGET_LUFS, lufs(leveled)!!, 0.2f)
        }
    }

    @Test
    fun boostNeverClips() {
        val boosted = level(sine(-3f, 1), 12f)
        assertTrue(boosted.all { abs(it) <= 0.981f })
    }

    @Test
    fun gainChangesGraduallyDuringASong() {
        val leveler = VolumeLeveler(48000)
        leveler.jumpTo(0f)
        val samples = FloatArray(48000 * 2) { 0.1f }
        leveler.process(samples, 48000, 2, -12f)
        // Dopo un secondo è sceso di 6 dB, non di 12.
        assertEquals(0.1f * 10f.pow(-6f / 20), samples.last(), 0.001f)
    }

    @Test
    fun quietSongMeasuredLiveIsRaisedOverTime() {
        assertEquals(3.9f, VolumeLeveler.liveGainFor(-26f, 3f), 0.01f)
        assertEquals(12f, VolumeLeveler.liveGainFor(-26f, 30f), 0.01f)
        assertEquals(-5f, VolumeLeveler.liveGainFor(-9f, 0f), 0.01f)
    }

    @Test
    fun gainTagsAreParsed() {
        assertEquals(-7.52f, LoudnessTags.gain("-7.52 dB", 1f)!!, 0.001f)
        assertEquals(3f, LoudnessTags.gain("+3 dB", 1f)!!, 0.001f)
        assertEquals(-5f, LoudnessTags.gain("-1280", 256f)!!, 0.001f)
        assertNull(LoudnessTags.gain("n/a", 1f))
        assertNull(LoudnessTags.gain("-900", 1f))
    }
}
