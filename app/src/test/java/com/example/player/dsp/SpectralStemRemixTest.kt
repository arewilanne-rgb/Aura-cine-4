package com.example.player.dsp

import com.example.data.AuraCalMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * [Palier 1A] Verification suite for Native Kotlin STFT Spectral-Mask Sidechain Synthesis
 * (`outStemAmb` and `outStemBassNonVoc`) powered by `AuraStemNet-v3` 16-band masks.
 *
 * Covers:
 * - Continuity and partition-of-unity of raised-cosine 16-band interpolation & bass taper tables
 * - Exact 72-sample (1500 us) latency & strictly zero pre-ringing (< 1e-9) on impulse
 * - Diffuse stereo ambience vs centered mono voice separation in `outStemAmb`
 * - 90 Hz solo baritone suppression vs 82 Hz musical bass preservation in `outStemBassNonVoc`
 * - Strict isolation (`0.0`) on frozen reference modes `V66` and `CURRENT`
 */
class SpectralStemRemixTest {

    private val sampleRate = 48_000.0

    private fun nextRand(state: IntArray): Double {
        var s = state[0]
        s = s xor (s shl 13)
        s = s xor (s ushr 17)
        s = s xor (s shl 5)
        state[0] = s
        return ((s ushr 8).toDouble() / 8388608.0) - 1.0
    }

    private fun genDiffuseRain(frames: Int, gain: Double = 0.14): Pair<FloatArray, FloatArray> {
        val lBuf = FloatArray(frames)
        val rBuf = FloatArray(frames)
        val rngL = intArrayOf(0x31415926)
        val rngR = intArrayOf(0x27182818)
        var lpL = 0.0
        var lpR = 0.0
        var hpL = 0.0
        var hpR = 0.0
        for (i in 0 until frames) {
            lpL += 0.38 * (nextRand(rngL) - lpL)
            lpR += 0.38 * (nextRand(rngR) - lpR)
            hpL += 0.05 * (lpL - hpL)
            hpR += 0.05 * (lpR - hpR)
            lBuf[i] = (gain * (lpL - hpL)).toFloat()
            rBuf[i] = (gain * (lpR - hpR)).toFloat()
        }
        return lBuf to rBuf
    }

    private fun genCenteredVoice(frames: Int, baseF0Hz: Double = 148.0, gain: Double = 0.16): FloatArray {
        val buf = FloatArray(frames)
        val rng = intArrayOf(0x13572468)
        var ph = 0.0
        var f1 = 0.0
        var f2 = 0.0
        for (i in 0 until frames) {
            val t = i / sampleRate
            val syll = 0.5 + 0.5 * sin(2.0 * PI * 4.2 * t)
            val env = if (syll > 0.25) (syll - 0.25) / 0.75 else 0.0
            val f0 = baseF0Hz + 10.0 * sin(2.0 * PI * 2.1 * t)
            ph += 2.0 * PI * f0 / sampleRate
            var src = 0.0
            for (h in 1..14) {
                val fh = h * f0
                val form1 = exp(-0.5 * ((fh - 580.0) / 150.0) * ((fh - 580.0) / 150.0))
                val form2 = 0.75 * exp(-0.5 * ((fh - 1820.0) / 280.0) * ((fh - 1820.0) / 280.0))
                val form3 = 0.35 * exp(-0.5 * ((fh - 2750.0) / 360.0) * ((fh - 2750.0) / 360.0))
                src += (0.42 / h + form1 + form2 + form3) * sin(h * ph)
            }
            val n = nextRand(rng) * 0.04
            f1 += 0.18 * (src - f1)
            f2 += 0.35 * (n - f2)
            buf[i] = (gain * 0.22 * env * (f1 + 0.25 * (n - f2))).toFloat()
        }
        return buf
    }

    private fun genMusicalBass82Hz(frames: Int, gain: Double = 0.18): Pair<FloatArray, FloatArray> {
        val lBuf = FloatArray(frames)
        val rBuf = FloatArray(frames)
        val freqsL = doubleArrayOf(82.41, 164.81, 246.94, 329.63, 493.88, 659.25)
        val freqsR = doubleArrayOf(82.41, 165.05, 247.40, 330.30, 494.90, 660.50)
        val weights = doubleArrayOf(1.00, 0.52, 0.42, 0.34, 0.26, 0.20)
        for (i in 0 until frames) {
            val t = i / sampleRate
            val swell = 0.78 + 0.22 * sin(2.0 * PI * 0.4 * t)
            var sL = 0.0
            var sR = 0.0
            for (k in freqsL.indices) {
                sL += weights[k] * sin(2.0 * PI * freqsL[k] * t + 0.25 * k)
                sR += weights[k] * sin(2.0 * PI * freqsR[k] * t + (if (k == 0) 0.0 else 1.15 * k))
            }
            lBuf[i] = (gain * 0.48 * swell * sL).toFloat()
            rBuf[i] = (gain * 0.48 * swell * sR).toFloat()
        }
        return lBuf to rBuf
    }

    private fun configureChain(chain: DspChain, mode: AuraCalMode, external: Boolean = false) {
        chain.prepare(sampleRate)
        val f = chain.frame
        f.calMode = mode
        f.modeIdx = mode.index
        f.isNextOrCustom = mode == AuraCalMode.NEXT || mode == AuraCalMode.CUSTOM
        f.isV66 = mode == AuraCalMode.V66
        f.isExternalEffective = external
        f.isLandscape = true
        f.abMatchEnabled = false
        f.widthGainSm = 1.32
        f.roomMixSm = 0.14
        f.subBoostSm = 0.25
        f.midGainSm = 1.0
        f.lookOutGainLinSm = 1.0
        f.abGainLinSm = 1.0
        f.wetSmooth = 1.0
    }

    @Test
    fun raisedCosine16BandInterpolationAndBassTaperAreContinuous() {
        for (fs in doubleArrayOf(24_000.0, 48_000.0, 192_000.0)) {
            val stft = StftDialogueAnalyzer()
            stft.prepare(fs)
            val h = stft.vfH
            val binHz = fs / stft.vfN
            val edges = AuraStemNetWeights.BAND_EDGES_HZ

            assertEquals("DC bass taper must be 0.0 at fs=$fs", 0.0, stft.nsBassTaper[0], 1e-12)
            assertEquals("DC band index must be -1 at fs=$fs", -1, stft.nsBandLo[0])

            var prevTaper = stft.nsBassTaper[0]
            for (k in 1 until h) {
                val f = k * binHz
                val lo = stft.nsBandLo[k]
                val hi = stft.nsBandHi[k]
                val wLo = stft.nsBandWLo[k]
                val wHi = stft.nsBandWHi[k]
                assertTrue("Weights must be in [0,1] at k=$k fs=$fs", wLo in 0.0..1.0 && wHi in 0.0..1.0)
                if (f in edges[0]..edges[AuraStemNetWeights.BANDS]) {
                    assertTrue("Active band lo must be in 0..${AuraStemNetWeights.BANDS - 1} at f=$f fs=$fs (got $lo)", lo in 0 until AuraStemNetWeights.BANDS)
                    if (hi >= 0) {
                        assertEquals("Adjacent band indices required at f=$f fs=$fs", lo + 1, hi)
                    }
                    assertEquals(
                        "Raised-cosine interpolation must preserve partition of unity at f=$f fs=$fs",
                        1.0,
                        wLo + wHi,
                        1e-9,
                    )
                } else {
                    assertEquals("Out-of-range band lo must be -1 at f=$f fs=$fs", -1, lo)
                    assertEquals("Out-of-range band hi must be -1 at f=$f fs=$fs", -1, hi)
                }

                val taper = stft.nsBassTaper[k]
                when {
                    f < 40.0 -> assertEquals("Bass taper <40 Hz must be 0.0 at f=$f", 0.0, taper, 1e-12)
                    f <= 160.0 -> assertEquals("Bass taper 40..160 Hz must be 1.0 at f=$f", 1.0, taper, 1e-12)
                    f >= 240.0 -> assertEquals("Bass taper >=240 Hz must be 0.0 at f=$f", 0.0, taper, 1e-12)
                    else -> {
                        assertTrue("Bass taper 160..240 Hz must be in (0,1) at f=$f (got $taper)", taper > 0.0 && taper < 1.0)
                        if (k > 1 && (k - 1) * binHz >= 160.0) {
                            assertTrue("Bass taper must decay monotonically at f=$f", taper <= prevTaper + 1e-12)
                        }
                    }
                }
                prevTaper = taper
            }
        }
    }

    @Test
    fun pureSidechainImpulseHasExact72SampleLatencyAndZeroPreRinging() {
        val chain = DspChain()
        configureChain(chain, AuraCalMode.NEXT, external = false)
        assertEquals("Exact algorithmic latency must stay 72 samples (1500 us @ 48 kHz)", 72, chain.totalLatencySamples)

        val total = 4096
        val impAt = 2048
        var maxPreRingAudio = 0.0
        var maxPreRingStemAmb = 0.0
        var maxPreRingStemBass = 0.0
        var peakAtFrame = -1
        var peakMag = 0.0

        for (n in 0 until total) {
            val s = if (n == impAt) 0.5 else 0.0
            chain.processSample(s, s, 1.0, 1.0, 0.65, reducedCpuTier = false)
            val a = max(abs(chain.frame.outL.toDouble()), abs(chain.frame.outR.toDouble()))
            if (n in 1024 until (impAt + 72)) {
                if (a > maxPreRingAudio) maxPreRingAudio = a
            }
            if (n < impAt + 72) {
                val sa = abs(chain.frame.stemAmbAudio)
                val sb = abs(chain.frame.stemBassNonVocAudio)
                if (sa > maxPreRingStemAmb) maxPreRingStemAmb = sa
                if (sb > maxPreRingStemBass) maxPreRingStemBass = sb
            }
            if (a > peakMag) {
                peakMag = a
                peakAtFrame = n
            }
        }

        assertTrue("Main audio path must have zero pre-ringing (< 1e-9, got $maxPreRingAudio)", maxPreRingAudio < 1e-9)
        assertTrue("outStemAmb must stay strictly zero before impAt+72 (got $maxPreRingStemAmb)", maxPreRingStemAmb < 1e-9)
        assertTrue("outStemBassNonVoc must stay strictly zero before impAt+72 (got $maxPreRingStemBass)", maxPreRingStemBass < 1e-9)
        assertEquals("Impulse peak must arrive at exact sample 2048 + 72", impAt + 72, peakAtFrame)

        chain.stft.reset()
        assertEquals(0.0, chain.stft.outStemAmb, 0.0)
        assertEquals(0.0, chain.stft.outStemBassNonVoc, 0.0)
    }

    @Test
    fun diffuseStereoAmbienceSeparatesCleanlyFromCenteredMonoVoice() {
        val frames = (sampleRate * 1.2).toInt()
        val start = frames / 2

        fun measureStemAmbRms(lBuf: FloatArray, rBuf: FloatArray): Double {
            val stft = StftDialogueAnalyzer()
            stft.prepare(sampleRate)
            var sq = 0.0
            var cnt = 0
            for (i in 0 until frames) {
                stft.pushSample(
                    rawL = lBuf[i].toDouble(),
                    rawR = rBuf[i].toDouble(),
                    effPlaneSep = 1.0,
                    effAmb = 1.0,
                    voiceSetting = 0.65,
                    prevVocGateSmooth = 0.0,
                    reducedCpuTier = false,
                    sidechainOnly = true,
                )
                if (i >= start) {
                    val v = stft.outStemAmb
                    sq += v * v
                    cnt++
                }
            }
            return sqrt(sq / max(1, cnt))
        }

        val (rainL, rainR) = genDiffuseRain(frames, gain = 0.16)
        val voice = genCenteredVoice(frames, baseF0Hz = 148.0, gain = 0.18)
        val ambRainRms = measureStemAmbRms(rainL, rainR)
        val ambVoiceRms = measureStemAmbRms(voice, voice)

        assertTrue(
            "Centered mono voice must leak zero energy into outStemAmb (got $ambVoiceRms)",
            ambVoiceRms < 1e-9,
        )
        assertTrue(
            "Diffuse stereo ambience must pass clearly into outStemAmb (got $ambRainRms)",
            ambRainRms > 0.005,
        )
    }

    @Test
    fun baritone90HzSuppressedRelativeToMusicalBass82Hz() {
        val frames = (sampleRate * 1.2).toInt()
        val start = frames / 2

        fun measureBassRatio(lBuf: FloatArray, rBuf: FloatArray): Double {
            val stft = StftDialogueAnalyzer()
            stft.prepare(sampleRate)
            var outSq = 0.0
            var inSq = 0.0
            var cnt = 0
            for (i in 0 until frames) {
                val l = lBuf[i].toDouble()
                val r = rBuf[i].toDouble()
                stft.pushSample(
                    rawL = l,
                    rawR = r,
                    effPlaneSep = 1.0,
                    effAmb = 1.0,
                    voiceSetting = 0.65,
                    prevVocGateSmooth = 0.0,
                    reducedCpuTier = false,
                    sidechainOnly = true,
                )
                if (i >= start) {
                    val m = 0.5 * (l + r)
                    val sb = stft.outStemBassNonVoc
                    outSq += sb * sb
                    inSq += m * m
                    cnt++
                }
            }
            return sqrt(outSq / (inSq + 1e-18))
        }

        val baritone = genCenteredVoice(frames, baseF0Hz = 90.0, gain = 0.22)
        val (bassL, bassR) = genMusicalBass82Hz(frames, gain = 0.20)
        val baritoneRatio = measureBassRatio(baritone, baritone)
        val musicBassRatio = measureBassRatio(bassL, bassR)

        assertTrue(
            "82 Hz musical bass must be preserved much more strongly than 90 Hz solo baritone in outStemBassNonVoc " +
                "(musicRatio=$musicBassRatio, baritoneRatio=$baritoneRatio)",
            musicBassRatio > baritoneRatio + 0.12 && musicBassRatio > 0.30,
        )
    }

    @Test
    fun frozenReferenceModesIsolateStemSidechainsStrictlyAtZero() {
        val frames = (sampleRate * 0.6).toInt()
        val (rainL, rainR) = genDiffuseRain(frames, gain = 0.14)
        val (bassL, bassR) = genMusicalBass82Hz(frames, gain = 0.16)

        for (mode in listOf(AuraCalMode.V66, AuraCalMode.CURRENT)) {
            val chain = DspChain()
            configureChain(chain, mode, external = false)
            var maxStemAmb = 0.0
            var maxStemBass = 0.0
            for (i in 0 until frames) {
                val l = (rainL[i] + bassL[i]).toDouble()
                val r = (rainR[i] + bassR[i]).toDouble()
                chain.processSample(l, r, 1.0, 1.0, 0.65, reducedCpuTier = false)
                maxStemAmb = max(maxStemAmb, abs(chain.frame.stemAmbAudio))
                maxStemBass = max(maxStemBass, abs(chain.frame.stemBassNonVocAudio))
            }
            assertEquals("Mode $mode must keep stemAmbAudio strictly 0.0", 0.0, maxStemAmb, 0.0)
            assertEquals("Mode $mode must keep stemBassNonVocAudio strictly 0.0", 0.0, maxStemBass, 0.0)
        }
    }
}
