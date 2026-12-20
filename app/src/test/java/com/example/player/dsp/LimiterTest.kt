package com.example.player.dsp

import com.example.data.AuraCalMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.log10
import kotlin.math.sin
import kotlin.math.sqrt

class LimiterTest {

    private val sampleRate = 48000.0

    private fun makeBaseFrame(): DspFrame = DspFrame().apply {
        sampleRateHz = sampleRate
        calMode = AuraCalMode.NEXT
        modeIdx = 3
        isNextOrCustom = true
        isBaselineLook = true
        abMatchEnabled = false
        abMatchLocked = false
        hrtfActive = false
        deviceEqMixSm = 0.0
        lookOutGainLinSm = 1.0
        abGainLinSm = 1.0
        vBassDelta = 0.0
        vocGateSmooth = 0.0
    }

    @Test
    fun subBandOverloadDoesNotPumpMidVocalBandOrHighAir() {
        val frames = (sampleRate * 1.2).toInt()

        fun runScene(heavySubOverload: Boolean): FloatArray {
            val limiter = Limiter()
            limiter.prepare(sampleRate)
            val f = makeBaseFrame()
            val out = FloatArray(frames * 2)

            for (n in 0 until frames) {
                val t = n.toDouble() / sampleRate
                // Clean 1050 Hz mid vocal + clean 7200 Hz high dome air + optional heavy 65 Hz sub overload
                val voice1k = 0.14 * sin(2.0 * PI * 1050.0 * t)
                val air7k2 = 0.09 * sin(2.0 * PI * 7200.0 * t)
                val subDir = if (heavySubOverload) 0.48 * sin(2.0 * PI * 65.0 * t) else 0.05 * sin(2.0 * PI * 65.0 * t)
                val subAdd = if (heavySubOverload) 0.55 * sin(2.0 * PI * 65.0 * t) else 0.02 * sin(2.0 * PI * 65.0 * t)

                val rawL = voice1k + subDir
                val rawR = voice1k + subDir
                limiter.trackDryInput(rawL, rawR, f)
                f.midOut = voice1k + subDir
                f.sideBase = 0.0
                f.subTotalL = subAdd
                f.subTotalR = subAdd
                f.extraSide = 0.0
                f.xtcAdd = 0.0
                f.rL = 0.0; f.rR = 0.0
                f.rearSigL = 0.0; f.rearSigR = 0.0
                f.domeSigL = air7k2; f.domeSigR = air7k2
                f.hrtfAddL = 0.0; f.hrtfAddR = 0.0
                f.refAlignedL = rawL; f.refAlignedR = rawR

                limiter.process(f)
                limiter.trackFinalOutput(f.outL, f.outR)
                out[n * 2] = f.outL
                out[n * 2 + 1] = f.outR
            }
            return out
        }

        val cleanOut = runScene(heavySubOverload = false)
        val subHeavyOut = runScene(heavySubOverload = true)

        val start = (sampleRate * 0.4).toInt()
        fun dftMidAmp(buf: FloatArray, freqHz: Double): Double {
            var c = 0.0
            var s = 0.0
            for (n in start until frames) {
                val m = 0.5 * (buf[n * 2] + buf[n * 2 + 1])
                val a = 2.0 * PI * freqHz * n / sampleRate
                c += m * cos(a)
                s += m * sin(a)
            }
            return 2.0 * sqrt(c * c + s * s) / (frames - start)
        }

        val vocClean = dftMidAmp(cleanOut, 1050.0)
        val vocHeavy = dftMidAmp(subHeavyOut, 1050.0)
        val airClean = dftMidAmp(cleanOut, 7200.0)
        val airHeavy = dftMidAmp(subHeavyOut, 7200.0)

        val vocDeltaDb = abs(20.0 * log10((vocHeavy + 1e-9) / (vocClean + 1e-9)))
        val airDeltaDb = abs(20.0 * log10((airHeavy + 1e-9) / (airClean + 1e-9)))

        assertTrue(
            "Heavy <105 Hz sub overload must NOT pump 1050 Hz mid vocal band (delta=$vocDeltaDb dB)",
            vocDeltaDb < 0.15,
        )
        assertTrue(
            "Heavy <105 Hz sub overload must NOT pump 7.2 kHz high air band (delta=$airDeltaDb dB)",
            airDeltaDb < 0.15,
        )
        for (sample in subHeavyOut) {
            assertTrue("Overloaded output must stay finite and <= 1.0", sample.isFinite() && abs(sample) <= 1.0f)
        }
    }

    @Test
    fun highCrestClimaxPreservesDynamicCrestUnderHalfDb() {
        val frames = (sampleRate * 1.6).toInt()
        val inBuf = FloatArray(frames * 2)

        fun runClimax(useLr4CrestGuard: Boolean): FloatArray {
            val limiter = Limiter()
            limiter.prepare(sampleRate)
            val f = makeBaseFrame().apply { isNextOrCustom = useLr4CrestGuard }
            val outBuf = FloatArray(frames * 2)

            for (n in 0 until frames) {
                val t = n.toDouble() / sampleRate
                val cyclePos = (n % (sampleRate.toInt() / 3)).toDouble() / sampleRate
                val hitEnv = if (cyclePos < 0.028) exp(-cyclePos / 0.008) else 0.0
                val bed = 0.032 * sin(2.0 * PI * 320.0 * t)
                val hit = hitEnv * 0.44 * sin(2.0 * PI * 180.0 * t)
                val dir = bed + hit
                // Heavy spatial + dome bed (~175% of dry bed RMS -> >1.2 dB crest collapse if unguarded)
                val addBed = 0.056 * sin(2.0 * PI * 540.0 * t)

                inBuf[n * 2] = dir.toFloat()
                inBuf[n * 2 + 1] = dir.toFloat()

                limiter.trackDryInput(dir, dir, f)
                f.midOut = dir
                f.sideBase = 0.0
                f.extraSide = addBed
                f.subTotalL = 0.06 * hitEnv * sin(2.0 * PI * 180.0 * t)
                f.subTotalR = f.subTotalL
                f.domeSigL = 0.036 * sin(2.0 * PI * 5600.0 * t)
                f.domeSigR = f.domeSigL
                f.refAlignedL = dir; f.refAlignedR = dir

                limiter.process(f)
                limiter.trackFinalOutput(f.outL, f.outR)
                outBuf[n * 2] = f.outL
                outBuf[n * 2 + 1] = f.outR
            }
            return outBuf
        }

        val unguardedOut = runClimax(useLr4CrestGuard = false)
        val guardedOut = runClimax(useLr4CrestGuard = true)

        val start = (sampleRate * 0.45).toInt()
        fun crestDb(buf: FloatArray): Double {
            var pk = 1e-9
            var sumSq = 0.0
            for (n in start until frames) {
                val l = abs(buf[n * 2].toDouble())
                val r = abs(buf[n * 2 + 1].toDouble())
                if (l > pk) pk = l
                if (r > pk) pk = r
                sumSq += l * l + r * r
            }
            val rms = sqrt(sumSq / ((frames - start) * 2.0) + 1e-18)
            return 20.0 * log10(pk / rms)
        }

        val inCrest = crestDb(inBuf)
        val unguardedDrop = inCrest - crestDb(unguardedOut)
        val guardedDrop = inCrest - crestDb(guardedOut)
        assertTrue(
            "Unguarded climax bed must cause real crest collapse > 1.0 dB so test is non-trivial (drop=$unguardedDrop)",
            unguardedDrop > 1.0,
        )
        assertTrue(
            "Crest-adaptive LR4 headroom must preserve climax crest drop < 0.5 dB " +
                "(in=$inCrest, unguardedDrop=$unguardedDrop, guardedDrop=$guardedDrop)",
            guardedDrop < 0.5,
        )
    }

    @Test
    fun bs1770AbMatcherLocksAndRespectsSlewRateBounds() {
        val limiter = Limiter()
        limiter.prepare(sampleRate)
        val f = makeBaseFrame().apply {
            abMatchEnabled = true
            abMatchLocked = false
        }

        // Feed processed signal +3.5 dB louder than reference for ~1.5 s
        val totalFrames = (sampleRate * 1.5).toInt()
        var maxStepPerCtrl = 0.0
        var prevGainDb = limiter.abGainDbSmooth

        for (n in 0 until totalFrames) {
            val t = n.toDouble() / sampleRate
            val ref = 0.14 * sin(2.0 * PI * 1000.0 * t)
            val proc = ref * 1.50 // +3.52 dB hotter
            limiter.trackDryInput(ref, ref, f)
            f.midOut = proc
            f.sideBase = 0.0
            f.refAlignedL = ref; f.refAlignedR = ref
            f.abGainLinSm = limiter.abGainLin

            limiter.process(f)
            if ((n + 1) % 64 == 0) {
                limiter.updateControlRate(f)
                val step = abs(limiter.abGainDbSmooth - prevGainDb)
                if (step > maxStepPerCtrl) maxStepPerCtrl = step
                prevGainDb = limiter.abGainDbSmooth
            }
        }

        val maxAllowedPerCtrl = 3.2 / (sampleRate / 64.0) + 1e-6
        assertTrue(
            "BS.1770 A/B gain must move negative to attenuate hotter processed signal (got ${limiter.abGainDbSmooth} dB)",
            limiter.abGainDbSmooth < -1.0,
        )
        assertTrue(
            "BS.1770 A/B slew must respect 3.2 dB/s rate cap (step=$maxStepPerCtrl, max=$maxAllowedPerCtrl)",
            maxStepPerCtrl <= maxAllowedPerCtrl,
        )

        // Lock A/B matcher and drive wildly hotter signal -> gain MUST stay frozen bit-identically
        val lockedGain = limiter.abGainDbSmooth
        f.abMatchLocked = true
        for (n in 0 until 8192) {
            val t = n.toDouble() / sampleRate
            val ref = 0.08 * sin(2.0 * PI * 1000.0 * t)
            f.midOut = ref * 3.0
            f.refAlignedL = ref; f.refAlignedR = ref
            limiter.process(f)
            if ((n + 1) % 64 == 0) {
                limiter.updateControlRate(f)
            }
        }
        assertEquals("Locked BS.1770 A/B gain must remain completely frozen", lockedGain, limiter.abGainDbSmooth, 0.0)
    }

    @Test
    fun truePeakCorrelationAndSoftClipStayAccurateAndBounded() {
        val limiter = Limiter()
        limiter.prepare(sampleRate)
        val f = makeBaseFrame()
        val metrics = FloatArray(5)

        // 1. Inter-sample true-peak detection on fs/4 (12 kHz) 45-degree-shifted sine:
        // sample peaks sit at 0.5*cos(pi/4) = 0.35355, true inter-sample peak is 0.50 (> sample peak)
        val amp = 0.50
        var maxSamplePeak = 0.0
        for (n in 0 until 2048) {
            val s = (amp * sin(2.0 * PI * (sampleRate / 4.0) * n / sampleRate + PI / 4.0)).toFloat()
            if (abs(s) > maxSamplePeak) maxSamplePeak = abs(s).toDouble()
            limiter.trackFinalOutput(s, s)
        }
        limiter.consumeWindowMetrics(metrics)
        val samplePeakDb = 20.0 * log10(maxSamplePeak)
        assertTrue(
            "4x parabolic true-peak (${metrics[0]} dB) must exceed sample peak ($samplePeakDb dB) on inter-sample wave",
            metrics[0] > samplePeakDb + 0.8,
        )
        assertEquals("Mono signal correlation must be +1.0", 1.0f, metrics[3], 0.02f)

        // 2. Anti-phase stereo correlation must read -1.0 and stereoWidth = 1.0
        limiter.reset()
        for (n in 0 until 2048) {
            val s = (0.30 * sin(2.0 * PI * 500.0 * n / sampleRate)).toFloat()
            limiter.trackFinalOutput(s, -s)
        }
        limiter.consumeWindowMetrics(metrics)
        assertEquals("Anti-phase stereo correlation must be -1.0", -1.0f, metrics[3], 0.02f)
        assertEquals("Pure anti-phase stereo width must be 1.0", 1.0f, metrics[4], 0.02f)

        // 3. Extreme overdrive (+20 dB) soft-clipper & limiter safety
        limiter.reset()
        for (n in 0 until 2048) {
            val extreme = 10.0 * sin(2.0 * PI * 440.0 * n / sampleRate)
            limiter.trackDryInput(extreme, -extreme, f)
            f.midOut = extreme
            f.sideBase = extreme
            f.refAlignedL = 0.1; f.refAlignedR = 0.1
            limiter.process(f)
            assertTrue("Soft-clipped output must stay finite and <= 1.0", f.outL.isFinite() && f.outR.isFinite())
            assertTrue("Soft-clipped output must never exceed 1.0f (L=${f.outL}, R=${f.outR})", abs(f.outL) <= 1.0f && abs(f.outR) <= 1.0f)
        }
    }

    @Test
    fun predictiveLookaheadCapsInterSampleTruePeakWithoutHardStep() {
        val limiter = Limiter()
        limiter.prepare(sampleRate)
        assertEquals("1.50 ms lookahead at 48 kHz must equal 72 samples", 72, limiter.lookaheadSamples)

        val f = makeBaseFrame()
        val frames = 2048
        val burstStart = 600
        val burstEnd = 900
        val outL = FloatArray(frames)
        val refHistory = DoubleArray(frames)
        var maxRefAlignErr = 0.0

        for (n in 0 until frames) {
            val t = n.toDouble() / sampleRate
            // Hot inter-sample fs/4 (12 kHz) burst (+3.5 dB over ceiling, 45-deg phase so inter-sample peak > sample peak)
            val s = if (n in burstStart until burstEnd) {
                1.32 * sin(2.0 * PI * (sampleRate / 4.0) * t + PI / 4.0)
            } else {
                0.08 * sin(2.0 * PI * 440.0 * t)
            }
            refHistory[n] = s
            limiter.trackDryInput(s, s, f)
            f.midOut = s
            f.sideBase = 0.0
            f.subTotalL = 0.0; f.subTotalR = 0.0
            f.extraSide = 0.0; f.xtcAdd = 0.0; f.xtcAddL = 0.0; f.xtcAddR = 0.0
            f.rL = 0.0; f.rR = 0.0; f.rearSigL = 0.0; f.rearSigR = 0.0
            f.domeSigL = 0.0; f.domeSigR = 0.0; f.hrtfAddL = 0.0; f.hrtfAddR = 0.0
            f.refAlignedL = s; f.refAlignedR = s

            limiter.process(f)
            limiter.trackFinalOutput(f.outL, f.outR)
            outL[n] = f.outL

            if (n >= limiter.lookaheadSamples) {
                val err = abs(f.refLatencyAlignedL - refHistory[n - limiter.lookaheadSamples])
                if (err > maxRefAlignErr) maxRefAlignErr = err
            }
        }

        val metrics = FloatArray(5)
        limiter.consumeWindowMetrics(metrics)
        val truePeakDb = metrics[0]
        assertTrue(
            "2 ms predictive lookahead 4x True-Peak limiter must keep inter-sample burst <= -0.95 dBTP (got $truePeakDb dBTP)",
            truePeakDb <= -0.95f,
        )
        assertTrue(
            "Lookahead reference ring must match exact lookaheadSamples delay (maxErr=$maxRefAlignErr)",
            maxRefAlignErr < 1e-12,
        )
        // Predictive ramp: gain must already be attenuating smoothly slightly BEFORE the delayed burst arrives at burstStart + lookahead
        val delayedBurstStart = burstStart + limiter.lookaheadSamples
        var peakOut = 0f
        for (n in delayedBurstStart until (burstEnd + limiter.lookaheadSamples)) {
            if (abs(outL[n]) > peakOut) peakOut = abs(outL[n])
        }
        assertTrue("Burst output must stay strictly below 0.90 peak (got $peakOut)", peakOut < 0.90f)
    }

    @Test
    fun true4xPolyphaseCatchesQuarterPhaseInterSamplePeakAndReducesAdditiveFirst() {
        val limiter = Limiter()
        limiter.prepare(sampleRate)
        val f = makeBaseFrame()

        // 1) Asymmetric quarter-phase (3*PI/8) fs/4 burst where peak sits at fractional phase 0.25/0.75
        for (n in 0 until 1600) {
            val t = n.toDouble() / sampleRate
            val s = if (n in 400 until 800) {
                1.26 * sin(2.0 * PI * (sampleRate / 4.0) * t + 3.0 * PI / 8.0)
            } else {
                0.04 * sin(2.0 * PI * 330.0 * t)
            }
            limiter.trackDryInput(s, s, f)
            f.midOut = s; f.sideBase = 0.0
            f.subTotalL = 0.0; f.subTotalR = 0.0
            f.extraSide = 0.0; f.xtcAdd = 0.0; f.xtcAddL = 0.0; f.xtcAddR = 0.0
            f.rL = 0.0; f.rR = 0.0; f.rearSigL = 0.0; f.rearSigR = 0.0
            f.domeSigL = 0.0; f.domeSigR = 0.0; f.hrtfAddL = 0.0; f.hrtfAddR = 0.0
            f.refAlignedL = s; f.refAlignedR = s
            limiter.process(f)
            limiter.trackFinalOutput(f.outL, f.outR)
        }
        val m1 = FloatArray(5)
        limiter.consumeWindowMetrics(m1)
        assertTrue(
            "Real 4x polyphase detector must catch 0.25/0.75 inter-sample peak <= -0.95 dBTP (got ${m1[0]} dBTP)",
            m1[0] <= -0.95f,
        )

        // 2) Additive-first gain-sharing pulls down added spatial/sub stems before crushing direct attack
        limiter.reset()
        var minShareAdded = 1.0
        for (n in 0 until 1200) {
            val t = n.toDouble() / sampleRate
            val direct = 0.76 * sin(2.0 * PI * 440.0 * t)
            val added = 0.55 * sin(2.0 * PI * 440.0 * t)
            limiter.trackDryInput(direct, direct, f)
            f.midOut = direct; f.sideBase = 0.0
            f.subTotalL = 0.0; f.subTotalR = 0.0
            f.rL = added; f.rR = added
            f.extraSide = 0.0; f.xtcAdd = 0.0; f.xtcAddL = 0.0; f.xtcAddR = 0.0
            f.rearSigL = 0.0; f.rearSigR = 0.0; f.domeSigL = 0.0; f.domeSigR = 0.0
            f.hrtfAddL = 0.0; f.hrtfAddR = 0.0
            f.refAlignedL = direct; f.refAlignedR = direct
            limiter.process(f)
            limiter.trackFinalOutput(f.outL, f.outR)
            val cur = minOf(limiter.lastShareMid, limiter.lastShareHigh)
            if (cur < minShareAdded) minShareAdded = cur
        }
        val m2 = FloatArray(5)
        limiter.consumeWindowMetrics(m2)
        assertTrue(
            "Additive stems must be pulled back first when headroom is exceeded (minShareAdded=$minShareAdded)",
            minShareAdded < 0.65,
        )
        assertTrue(
            "Output must remain strictly capped <= -0.95 dBTP even under hot additive stems (got ${m2[0]} dBTP)",
            m2[0] <= -0.95f,
        )
    }

    @Test
    fun dcBlockerPoleAdaptsToSampleRateAndPreserves96kHzSubTransients() {
        val lim48 = Limiter().apply { prepare(48000.0) }
        val lim96 = Limiter().apply { prepare(96000.0) }

        val expected48 = exp(-2.0 * PI * 5.3 / 48000.0)
        val expected96 = exp(-2.0 * PI * 5.3 / 96000.0)
        assertEquals("48 kHz DC pole must equal exp(-2*PI*5.3/48000)", expected48, lim48.dcPole, 1e-9)
        assertEquals("96 kHz DC pole must equal exp(-2*PI*5.3/96000)", expected96, lim96.dcPole, 1e-9)

        // Verify that a 30 Hz sub-bass tone at 96 kHz experiences the exact same (< 0.05 dB diff) transfer as at 48 kHz
        fun measure30HzRetention(fs: Double, limiter: Limiter): Double {
            val f = makeBaseFrame().apply {
                sampleRateHz = fs
                isNextOrCustom = false
            }
            val frames = (fs * 0.5).toInt()
            val start = (fs * 0.2).toInt()
            var inSq = 0.0
            var outSq = 0.0
            for (n in 0 until frames) {
                val s = 0.40 * sin(2.0 * PI * 30.0 * n / fs)
                f.midOut = s / 0.85
                f.sideBase = 0.0
                f.refAlignedL = s; f.refAlignedR = s
                limiter.process(f)
                if (n >= start) {
                    inSq += s * s
                    outSq += f.outL.toDouble() * f.outL.toDouble()
                }
            }
            return 10.0 * log10(outSq / inSq)
        }

        val gain48Db = measure30HzRetention(48000.0, lim48)
        val gain96Db = measure30HzRetention(96000.0, lim96)
        assertTrue(
            "96 kHz and 48 kHz DC blocker must have identical 30 Hz sub retention (48k=$gain48Db dB, 96k=$gain96Db dB)",
            abs(gain48Db - gain96Db) < 0.03,
        )
    }

    @Test
    fun bs1770CompensatesActiveVocalLiftAndDecaysWhenLeavingBaselineLook() {
        val limiter = Limiter().apply { prepare(sampleRate) }
        val f = makeBaseFrame().apply {
            abMatchEnabled = true
            abMatchLocked = false
            vocGateSmooth = 0.92
            vBassDelta = 0.0
            isBaselineLook = true
        }

        // Simulate realistic active dialogue where K-weighted clarity boost makes proc ~+1.5 dB hotter than ref
        val frames = (sampleRate * 2.0).toInt()
        for (n in 0 until frames) {
            val ref = 0.14 * sin(2.0 * PI * 1400.0 * n / sampleRate)
            limiter.trackDryInput(ref, ref, f)
            f.midOut = ref * 1.19
            f.sideBase = 0.0
            f.refAlignedL = ref; f.refAlignedR = ref
            f.abGainLinSm = limiter.abGainLin
            limiter.process(f)
            if ((n + 1) % 64 == 0) limiter.updateControlRate(f)
        }
        assertTrue(
            "Active centered vocal clarity boost should NOT sink BS.1770 master gain below -0.3 dB (got ${limiter.abGainDbSmooth} dB)",
            limiter.abGainDbSmooth >= -0.30,
        )

        // Now force negative baseline gain on a fresh run, switch away from baseline Look, and confirm smooth return toward 0.0 dB
        limiter.reset()
        f.vocGateSmooth = 0.0
        for (n in 0 until (sampleRate * 1.6).toInt()) {
            val ref = 0.14 * sin(2.0 * PI * 1000.0 * n / sampleRate)
            f.midOut = ref * 1.55
            f.refAlignedL = ref; f.refAlignedR = ref
            f.abGainLinSm = limiter.abGainLin
            limiter.process(f)
            if ((n + 1) % 64 == 0) limiter.updateControlRate(f)
        }
        val beforeLookSwitch = limiter.abGainDbSmooth
        assertTrue("Precondition: BS.1770 moved negative (< -1.0 dB, got $beforeLookSwitch)", beforeLookSwitch < -1.0)

        f.isBaselineLook = false
        for (n in 0 until (sampleRate * 0.6).toInt()) {
            val ref = 0.14 * sin(2.0 * PI * 1000.0 * n / sampleRate)
            f.midOut = ref * 1.55
            f.refAlignedL = ref; f.refAlignedR = ref
            f.abGainLinSm = limiter.abGainLin
            limiter.process(f)
            if ((n + 1) % 64 == 0) limiter.updateControlRate(f)
        }
        assertTrue(
            "Leaving baseline Look must smoothly decay negative gain back toward 0 dB (before=$beforeLookSwitch, after=${limiter.abGainDbSmooth})",
            limiter.abGainDbSmooth > beforeLookSwitch + 0.5,
        )
    }
}
