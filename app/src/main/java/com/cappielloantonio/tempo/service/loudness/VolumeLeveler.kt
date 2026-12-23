package com.cappielloantonio.tempo.service.loudness

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.pow

/**
 * Porta un brano a [TARGET_LUFS]. Il guadagno parte già giusto se il volume del brano è noto e
 * per il resto si sposta piano, così il ritocco non si sente. Un limitatore evita la distorsione
 * quando un brano basso viene alzato.
 */
class VolumeLeveler(private val sampleRate: Int) {
    private var gainDb = 0f
    private var gain = 1f
    private var limit = 1f
    private val release = 1 - exp(-1f / (LIMITER_RELEASE_SECONDS * sampleRate))

    /** Da usare solo a inizio brano: cambia il guadagno di colpo. */
    fun jumpTo(db: Float) {
        gainDb = db
        gain = toLinear(db)
        limit = 1f
    }

    fun isIdle(targetDb: Float) = targetDb == 0f && gainDb == 0f && limit > 0.999f

    /** Applica il guadagno a [frames] frame interlacciati, avvicinandosi a [targetDb]. */
    fun process(samples: FloatArray, frames: Int, channels: Int, targetDb: Float) {
        if (frames == 0) return
        val seconds = frames.toFloat() / sampleRate
        gainDb += (targetDb - gainDb).coerceIn(-DOWN_DB_PER_SECOND * seconds, UP_DB_PER_SECOND * seconds)
        val endGain = toLinear(gainDb)
        val step = (endGain - gain) / frames

        var i = 0
        for (f in 0 until frames) {
            gain += step
            var peak = 0f
            for (c in 0 until channels) peak = maxOf(peak, abs(samples[i + c]))
            peak *= gain
            limit += (1 - limit) * release
            if (peak * limit > CEILING) limit = CEILING / peak
            val g = gain * limit
            for (c in 0 until channels) samples[i + c] *= g
            i += channels
        }
        gain = endGain
    }

    companion object {
        const val TARGET_LUFS = -14f

        /** Volume tipico di un brano moderno: si parte da qui quando non si sa ancora nulla. */
        const val ASSUMED_LUFS = -9f

        private const val MAX_CUT_DB = -20f
        private const val MAX_BOOST_DB = 12f
        private const val MIN_LIVE_BOOST_DB = 3f
        private const val LIVE_BOOST_DB_PER_SECOND = 0.3f
        private const val DOWN_DB_PER_SECOND = 6f
        private const val UP_DB_PER_SECOND = 1.5f
        private const val LIMITER_RELEASE_SECONDS = 0.2f
        private const val CEILING = 0.98f

        /** Guadagno per un brano di cui si conosce il volume complessivo. */
        fun gainFor(lufs: Float) = (TARGET_LUFS - lufs).coerceIn(MAX_CUT_DB, MAX_BOOST_DB)

        /**
         * Guadagno per un brano misurato solo mentre suona. Un'introduzione tranquilla non va
         * alzata troppo, altrimenti quando entra il resto il volume esplode: più a lungo si è
         * ascoltato il brano ([seconds]), più ci si può fidare e alzarlo.
         */
        fun liveGainFor(lufs: Float, seconds: Float) =
                gainFor(lufs).coerceAtMost(MIN_LIVE_BOOST_DB + LIVE_BOOST_DB_PER_SECOND * seconds)

        private fun toLinear(db: Float) = 10f.pow(db / 20)
    }
}
