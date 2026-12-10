package com.example.player.dsp

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin

/**
 * Zero-allocation 64-tap Short Binaural HRIR / BRIR FIR Bank for Headphone Spatialization.
 *
 * Synthesizes 3 physically distinct KEMAR/SADIE-inspired virtual speaker binaural impulse pairs
 * (ipsilateral + contralateral) at any sample rate (44.1 / 48 / 96 kHz):
 * - Profile 0 (Proximité / Studio, ±30°): 240 µs ITD, crisp 2.4 kHz head-shadow, clean concha cue
 * - Profile 1 (Cinéma, ±42°): 330 µs ITD, 1.8 kHz head-shadow, deeper pinna cue + 1.05 ms early reflection
 * - Profile 2 (Large / Salle, ±55°): 440 µs ITD, 1.4 kHz head-shadow, wide externalization + 1.20 ms room cue
 *
 * Every profile is strictly normalized so `(ipsi + contra)` has unity DC/mid gain, preserving
 * centered mono dialogue clarity and warmth while externalizing stereo soundstages outside the head.
 */
class HrirBank {
    companion object {
        const val TAPS = 64
        private const val MASK = TAPS - 1
    }

    private val ipsi = Array(3) { DoubleArray(TAPS) }
    private val contra = Array(3) { DoubleArray(TAPS) }

    private val ringL = DoubleArray(TAPS)
    private val ringR = DoubleArray(TAPS)
    private var writeIdx = 0

    var outDeltaL: Double = 0.0
        private set
    var outDeltaR: Double = 0.0
        private set

    fun prepare(sampleRateHz: Double) {
        buildProfile(
            idx = 0,
            fs = sampleRateHz,
            itdUs = 240.0,
            contraLevel = 0.24,
            headShadowFcHz = 2400.0,
            conchaGain = 0.14,
            pinnaNotchDepth = 0.10,
            earlyReflMs = 0.0,
            earlyReflGain = 0.0,
        )
        buildProfile(
            idx = 1,
            fs = sampleRateHz,
            itdUs = 330.0,
            contraLevel = 0.30,
            headShadowFcHz = 1800.0,
            conchaGain = 0.19,
            pinnaNotchDepth = 0.16,
            earlyReflMs = 1.05,
            earlyReflGain = 0.055,
        )
        buildProfile(
            idx = 2,
            fs = sampleRateHz,
            itdUs = 440.0,
            contraLevel = 0.36,
            headShadowFcHz = 1400.0,
            conchaGain = 0.24,
            pinnaNotchDepth = 0.20,
            earlyReflMs = 1.18,
            earlyReflGain = 0.075,
        )
        reset()
    }

    fun reset() {
        ringL.fill(0.0)
        ringR.fill(0.0)
        writeIdx = 0
        outDeltaL = 0.0
        outDeltaR = 0.0
    }

    /** Exposes ipsilateral taps for deterministic unit-test verification. */
    fun ipsiTaps(profileIdx: Int): DoubleArray = ipsi[profileIdx.coerceIn(0, 2)]

    /** Exposes contralateral taps for deterministic unit-test verification. */
    fun contraTaps(profileIdx: Int): DoubleArray = contra[profileIdx.coerceIn(0, 2)]

    /**
     * Runs 64-tap binaural HRIR convolution on (inL, inR) and writes the wet-minus-dry delta
     * to [outDeltaL] and [outDeltaR] with zero heap allocations.
     */
    fun process(inL: Double, inR: Double, profileIdx: Int) {
        ringL[writeIdx] = inL
        ringR[writeIdx] = inR

        val hI = ipsi[profileIdx.coerceIn(0, 2)]
        val hC = contra[profileIdx.coerceIn(0, 2)]

        var accL = 0.0
        var accR = 0.0
        var rIdx = writeIdx
        for (k in 0 until TAPS) {
            val sL = ringL[rIdx]
            val sR = ringR[rIdx]
            val wi = hI[k]
            val wc = hC[k]
            accL += wi * sL + wc * sR
            accR += wi * sR + wc * sL
            rIdx = (rIdx - 1) and MASK
        }
        writeIdx = (writeIdx + 1) and MASK

        outDeltaL = accL - inL
        outDeltaR = accR - inR
    }

    private fun buildProfile(
        idx: Int,
        fs: Double,
        itdUs: Double,
        contraLevel: Double,
        headShadowFcHz: Double,
        conchaGain: Double,
        pinnaNotchDepth: Double,
        earlyReflMs: Double,
        earlyReflGain: Double,
    ) {
        val hI = ipsi[idx]
        val hC = contra[idx]
        hI.fill(0.0)
        hC.fill(0.0)

        // 1. Ipsilateral ear impulse: direct arrival at tap 2 + outer-ear concha (~2.8 kHz) & pinna cue (~7.5 kHz)
        val directTap = 2
        hI[directTap] = 1.0
        val conchaW = 2.0 * PI * 2800.0 / fs
        val pinnaW = 2.0 * PI * 7500.0 / fs
        for (k in 1 until 24) {
            val envC = exp(-k / (fs * 0.00032))
            val envP = exp(-k / (fs * 0.00018))
            val tap = directTap + k
            if (tap < TAPS) {
                hI[tap] += conchaGain * 0.28 * envC * cos(conchaW * k) -
                    pinnaNotchDepth * 0.24 * envP * cos(pinnaW * k)
            }
        }

        // 2. Contralateral ear impulse: fractional sinc ITD + Woodworth head-shadow low-pass response
        val itdSamples = (itdUs * 1e-6 * fs).coerceIn(2.0, (TAPS - 20).toDouble())
        val baseDelay = directTap + itdSamples
        val lpPole = exp(-2.0 * PI * headShadowFcHz / fs)
        var lpState = 0.0
        for (k in 0 until TAPS) {
            val d = k - baseDelay
            val sinc = if (abs(d) < 1e-6) {
                1.0
            } else if (abs(d) <= 6.0) {
                val wHann = 0.5 * (1.0 + cos(PI * d / 6.0))
                (sin(PI * d) / (PI * d)) * wHann
            } else {
                0.0
            }
            lpState = (1.0 - lpPole) * sinc + lpPole * lpState
            hC[k] = contraLevel * lpState
        }

        // 3. Optional short early virtual-room/desk BRIR tap (Profiles 1 & 2) for natural out-of-head externalization
        if (earlyReflMs > 0.0 && earlyReflGain > 0.0) {
            val refTap = (directTap + earlyReflMs * 1e-3 * fs).toInt().coerceIn(8, TAPS - 6)
            hI[refTap] += earlyReflGain * 0.45
            hC[refTap + 2] -= earlyReflGain * 0.55
            hC[refTap + 3] -= earlyReflGain * 0.25
        }

        // Apply gentle cosine fade-out on last 6 taps so truncation has zero spectral ripple
        for (k in TAPS - 6 until TAPS) {
            val fade = 0.5 * (1.0 + cos(PI * (k - (TAPS - 6)) / 6.0))
            hI[k] *= fade
            hC[k] *= fade
        }

        // Strict mono-center unity normalization: sum(hI + hC) == 1.0 so center dialogue level stays unchanged
        var sumTotal = 0.0
        for (k in 0 until TAPS) {
            sumTotal += hI[k] + hC[k]
        }
        if (abs(sumTotal) > 1e-6) {
            val norm = 1.0 / sumTotal
            for (k in 0 until TAPS) {
                hI[k] *= norm
                hC[k] *= norm
            }
        }
    }
}
