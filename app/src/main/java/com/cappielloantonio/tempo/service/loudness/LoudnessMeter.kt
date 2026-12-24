package com.cappielloantonio.tempo.service.loudness

import kotlin.math.PI
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.tan

/**
 * Misura il volume percepito (LUFS integrati, ITU-R BS.1770-4): filtro K, blocchi da 400 ms
 * ogni 100 ms, soglia assoluta a -70 LUFS e relativa a -10 LU.
 */
class LoudnessMeter(sampleRate: Int, private val channels: Int) {
    private val stepFrames = maxOf(1, sampleRate / 10)

    // Coefficienti normalizzati (a0 = 1) dei due filtri: scaffale sugli acuti e passa-alto.
    private val shelf: DoubleArray
    private val highPass: DoubleArray

    // Per canale: z1, z2 dello scaffale e z1, z2 del passa-alto (forma diretta II trasposta).
    private val state = DoubleArray(channels * 4)

    private var stepEnergy = 0.0
    private var framesInStep = 0
    private val lastSteps = DoubleArray(4)
    private var steps = 0

    private var blocks = DoubleArray(1024)
    private var blockCount = 0

    val measuredSeconds: Float
        get() = steps / 10f

    init {
        var k = tan(PI * 1681.974450955533 / sampleRate)
        var q = 0.7071752369554196
        val vh = 10.0.pow(3.999843853973347 / 20)
        val vb = vh.pow(0.4996667741545416)
        var a0 = 1 + k / q + k * k
        shelf = doubleArrayOf(
                (vh + vb * k / q + k * k) / a0,
                2 * (k * k - vh) / a0,
                (vh - vb * k / q + k * k) / a0,
                2 * (k * k - 1) / a0,
                (1 - k / q + k * k) / a0
        )

        k = tan(PI * 38.13547087602444 / sampleRate)
        q = 0.5003270373238773
        a0 = 1 + k / q + k * k
        highPass = doubleArrayOf(1.0, -2.0, 1.0, 2 * (k * k - 1) / a0, (1 - k / q + k * k) / a0)
    }

    /** Aggiunge un frame: un campione per canale, tra -1 e 1. */
    fun addFrame(frame: FloatArray) {
        for (c in 0 until channels) {
            val s = c * 4
            val x = frame[c].toDouble()
            val y = shelf[0] * x + state[s]
            state[s] = shelf[1] * x - shelf[3] * y + state[s + 1]
            state[s + 1] = shelf[2] * x - shelf[4] * y
            val z = highPass[0] * y + state[s + 2]
            state[s + 2] = highPass[1] * y - highPass[3] * z + state[s + 3]
            state[s + 3] = highPass[2] * y - highPass[4] * z
            stepEnergy += z * z
        }
        if (++framesInStep == stepFrames) endStep()
    }

    private fun endStep() {
        lastSteps[steps % 4] = stepEnergy / stepFrames
        steps++
        stepEnergy = 0.0
        framesInStep = 0
        if (steps < 4) return

        val energy = lastSteps.sum() / 4
        if (energy < ABSOLUTE_GATE) return
        if (blockCount == blocks.size) blocks = blocks.copyOf(blockCount * 2)
        blocks[blockCount++] = energy
    }

    /** LUFS integrati di quanto sentito finora, o null se finora c'è solo silenzio. */
    fun integrated(): Float? {
        if (blockCount == 0) return null

        var sum = 0.0
        for (i in 0 until blockCount) sum += blocks[i]
        val gate = sum / blockCount / 10

        var gatedSum = 0.0
        var gatedCount = 0
        for (i in 0 until blockCount) {
            if (blocks[i] >= gate) {
                gatedSum += blocks[i]
                gatedCount++
            }
        }
        return (OFFSET + 10 * log10(gatedSum / gatedCount)).toFloat()
    }

    private companion object {
        const val OFFSET = -0.691
        val ABSOLUTE_GATE = 10.0.pow((-70 - OFFSET) / 10)
    }
}
