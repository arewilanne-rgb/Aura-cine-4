package com.example.player.dsp

import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.sin
import kotlin.math.sqrt

class StftDialogueAnalyzerTest {

    private val sampleRate = 48000.0

    @Test
    fun barkDuckingStaysStrictlyInside150HzTo5kHzBand() {
        val frames = (sampleRate * 1.4).toInt()

        fun runScene(includeVoice: Boolean): Pair<FloatArray, StftDialogueAnalyzer> {
            val stft = StftDialogueAnalyzer()
            stft.prepare(sampleRate)
            val out = FloatArray(frames * 2)
            for (n in 0 until frames) {
                val t = n.toDouble() / sampleRate
                // Side tones: 80 Hz (<150 Hz low), 1000 Hz (inside Bark 150-5k), 7800 Hz (>5 kHz air)
                val side = 0.08 * sin(2.0 * PI * 80.0 * t) +
                    0.09 * sin(2.0 * PI * 1000.0 * t) +
                    0.09 * sin(2.0 * PI * 7800.0 * t)
                val voice = if (includeVoice) {
                    // Harmonic centered speech bursting softly so STFT salience detects active speech
                    val syll = 0.55 + 0.45 * sin(2.0 * PI * 3.5 * t)
                    syll * (
                        0.12 * sin(2.0 * PI * 185.0 * t) +
                            0.10 * sin(2.0 * PI * 370.0 * t) +
                            0.09 * sin(2.0 * PI * 555.0 * t) +
                            0.09 * sin(2.0 * PI * 1110.0 * t) +
                            0.07 * sin(2.0 * PI * 1850.0 * t)
                        )
                } else {
                    0.0
                }
                stft.pushSample(
                    rawL = voice + side,
                    rawR = voice - side,
                    effPlaneSep = 1.25,
                    effAmb = 1.0,
                    voiceSetting = 0.85,
                    prevVocGateSmooth = if (includeVoice) 0.85 else 0.0,
                    reducedCpuTier = false,
                )
                out[n * 2] = stft.outSigL.toFloat()
                out[n * 2 + 1] = stft.outSigR.toFloat()
            }
            return out to stft
        }

        val (outSideOnly, _) = runScene(includeVoice = false)
        val (outWithVoice, stftWithVoice) = runScene(includeVoice = true)

        val start = (sampleRate * 0.45).toInt()
        fun sideAmpAt(buf: FloatArray, freqHz: Double): Double {
            var c = 0.0
            var s = 0.0
            for (n in start until frames) {
                val sd = 0.5 * (buf[n * 2] - buf[n * 2 + 1])
                val a = 2.0 * PI * freqHz * n / sampleRate
                c += sd * cos(a)
                s += sd * sin(a)
            }
            return 2.0 * sqrt(c * c + s * s) / (frames - start)
        }

        val delta80Db = 20.0 * log10((sideAmpAt(outWithVoice, 80.0) + 1e-9) / (sideAmpAt(outSideOnly, 80.0) + 1e-9))
        val delta1000Db = 20.0 * log10((sideAmpAt(outWithVoice, 1000.0) + 1e-9) / (sideAmpAt(outSideOnly, 1000.0) + 1e-9))
        val delta7800Db = 20.0 * log10((sideAmpAt(outWithVoice, 7800.0) + 1e-9) / (sideAmpAt(outSideOnly, 7800.0) + 1e-9))

        assertTrue(
            "Bark bands must engage during centered voice over Side music (avg=${stftWithVoice.barkSideDuckAvg})",
            stftWithVoice.barkSideDuckAvg > 0.04,
        )
        assertTrue(
            "1000 Hz Side (inside 150 Hz–5 kHz Bark bands) must duck noticeably (delta=$delta1000Db dB)",
            delta1000Db < -0.5,
        )
        assertTrue(
            "80 Hz Side (<150 Hz) must stay untouched by Bark vocal ducking (delta=$delta80Db dB)",
            abs(delta80Db) < 0.35,
        )
        assertTrue(
            "7800 Hz Side (>5 kHz air) must stay untouched by Bark vocal ducking (delta=$delta7800Db dB)",
            abs(delta7800Db) < 0.35,
        )
    }

    @Test
    fun harmonicityAndCoherenceDistinguishVoicedSpeechFromNoiseAndSub() {
        val frames = (sampleRate * 0.9).toInt()

        fun analyze(gen: (Int, Double) -> Pair<Double, Double>): StftDialogueAnalyzer {
            val stft = StftDialogueAnalyzer()
            stft.prepare(sampleRate)
            for (n in 0 until frames) {
                val t = n.toDouble() / sampleRate
                val (l, r) = gen(n, t)
                stft.pushSample(
                    rawL = l,
                    rawR = r,
                    effPlaneSep = 1.0,
                    effAmb = 1.0,
                    voiceSetting = 0.70,
                    prevVocGateSmooth = 0.0,
                    reducedCpuTier = false,
                )
            }
            return stft
        }

        // 1. Centered harmonic voiced speech (165 Hz fundamental + harmonics)
        val voiced = analyze { _, t ->
            val v = 0.14 * sin(2.0 * PI * 165.0 * t) +
                0.12 * sin(2.0 * PI * 330.0 * t) +
                0.10 * sin(2.0 * PI * 495.0 * t) +
                0.09 * sin(2.0 * PI * 825.0 * t) +
                0.08 * sin(2.0 * PI * 1650.0 * t)
            v to v
        }

        // 2. Centered broadband unpitched white noise
        var rng = 987654321
        val noise = analyze { _, _ ->
            rng = rng * 1664525 + 1013904223
            val w = (((rng ushr 8) and 0xFFFF) / 32768.0 - 1.0) * 0.22
            w to w
        }

        // 3. Pure 60 Hz centered sub-bass (below 240 Hz vocal weighting)
        val sub = analyze { _, t ->
            val s = 0.35 * sin(2.0 * PI * 60.0 * t)
            s to s
        }

        // 4. Uncorrelated wide stereo L/R noise (low inter-channel coherence)
        var rngL = 11111111
        var rngR = 99999999
        val diffuse = analyze { _, _ ->
            rngL = rngL * 1664525 + 1013904223
            rngR = rngR * 1664525 + 1013904223
            val l = (((rngL ushr 8) and 0xFFFF) / 32768.0 - 1.0) * 0.18
            val r = (((rngR ushr 8) and 0xFFFF) / 32768.0 - 1.0) * 0.18
            l to r
        }

        assertTrue(
            "Voiced harmonic speech must score much higher harmonicity than white noise (voice=${voiced.stftHarmonicity}, noise=${noise.stftHarmonicity})",
            voiced.stftHarmonicity > noise.stftHarmonicity + 0.20,
        )
        assertTrue(
            "Centered voice must show high inter-channel coherence vs diffuse stereo (voice=${voiced.stftCoherence}, diffuse=${diffuse.stftCoherence})",
            voiced.stftCoherence > 0.85 && diffuse.stftCoherence < 0.45,
        )
        assertTrue(
            "Pure 60 Hz sub-bass must never false-trigger stftVocGate (subGate=${sub.stftVocGate})",
            sub.stftVocGate < 0.05,
        )
    }

    @Test
    fun speakerChangeDetectorSpikesOnVoiceSwitchAndStaysCalmOnSteadySpeaker() {
        val stft = StftDialogueAnalyzer()
        stft.prepare(sampleRate)

        val framesPerPhase = (sampleRate * 0.65).toInt()
        var steadyPeak = 0.0
        var switchPeak = 0.0
        var settledAfterSwitch = 1.0

        // Phase 1: Steady Speaker A (male F0 = 120 Hz, warm centroid)
        for (n in 0 until framesPerPhase) {
            val t = n.toDouble() / sampleRate
            val spkA = 0.16 * sin(2.0 * PI * 120.0 * t) +
                0.14 * sin(2.0 * PI * 240.0 * t) +
                0.11 * sin(2.0 * PI * 360.0 * t) +
                0.08 * sin(2.0 * PI * 480.0 * t)
            stft.pushSample(spkA, spkA, 1.0, 1.0, 0.7, 0.7, reducedCpuTier = false)
            if (n > (sampleRate * 0.28).toInt()) {
                if (stft.speakerChangeScore > steadyPeak) steadyPeak = stft.speakerChangeScore
            }
        }

        // Phase 2: Switch to Speaker B (female F0 = 265 Hz, higher vocal centroid)
        for (n in 0 until framesPerPhase) {
            val t = (framesPerPhase + n).toDouble() / sampleRate
            val spkB = 0.12 * sin(2.0 * PI * 265.0 * t) +
                0.13 * sin(2.0 * PI * 530.0 * t) +
                0.12 * sin(2.0 * PI * 1060.0 * t) +
                0.11 * sin(2.0 * PI * 2120.0 * t)
            stft.pushSample(spkB, spkB, 1.0, 1.0, 0.7, 0.7, reducedCpuTier = false)
            if (n < (sampleRate * 0.25).toInt()) {
                if (stft.speakerChangeScore > switchPeak) switchPeak = stft.speakerChangeScore
            }
            if (n == framesPerPhase - 1) {
                settledAfterSwitch = stft.speakerChangeScore
            }
        }

        assertTrue(
            "Steady single speaker must keep speakerChangeScore calm (< 0.15, got $steadyPeak)",
            steadyPeak < 0.15,
        )
        assertTrue(
            "Speaker switch (120 Hz -> 265 Hz + centroid jump) must spike speakerChangeScore > 0.35 (got $switchPeak)",
            switchPeak > 0.35,
        )
        assertTrue(
            "speakerChangeScore must decay back toward calm once Speaker B settles (got $settledAfterSwitch)",
            settledAfterSwitch < switchPeak * 0.5,
        )
    }

    @Test
    fun reducedCpuTierDecimationPreservesPhaseContinuousOverlapAdd() {
        val stft = StftDialogueAnalyzer()
        stft.prepare(sampleRate)

        val totalFrames = (sampleRate * 0.8).toInt()
        val toggleOnFrame = (sampleRate * 0.25).toInt()
        val toggleOffFrame = (sampleRate * 0.55).toInt()

        var prevL = 0.0
        var prevR = 0.0
        var maxStepOnToggle = 0.0

        for (n in 0 until totalFrames) {
            val t = n.toDouble() / sampleRate
            val mid = 0.18 * sin(2.0 * PI * 360.0 * t)
            val side = 0.10 * sin(2.0 * PI * 980.0 * t)
            val reduced = n in toggleOnFrame until toggleOffFrame
            stft.pushSample(
                rawL = mid + side,
                rawR = mid - side,
                effPlaneSep = 1.0,
                effAmb = 1.0,
                voiceSetting = 0.65,
                prevVocGateSmooth = 0.5,
                reducedCpuTier = reduced,
            )
            val outL = stft.outSigL
            val outR = stft.outSigR
            assertTrue("Overlap-add output must stay finite", outL.isFinite() && outR.isFinite())
            if (n > 2048) {
                val step = maxOf(abs(outL - prevL), abs(outR - prevR))
                if ((abs(n - toggleOnFrame) < 2048 || abs(n - toggleOffFrame) < 2048) && step > maxStepOnToggle) {
                    maxStepOnToggle = step
                }
            }
            prevL = outL
            prevR = outR
        }

        assertTrue(
            "Toggling CPU Tier 1 STFT decimation must stay phase-continuous without click (maxStep=$maxStepOnToggle)",
            maxStepOnToggle < 0.04,
        )
    }

    @Test
    fun stft1024ResolutionAndSyllabicFormantModulationOutscoresSteadyInstrument() {
        val stftSpeech = StftDialogueAnalyzer().apply { prepare(sampleRate) }
        val stftSteady = StftDialogueAnalyzer().apply { prepare(sampleRate) }

        assertTrue(
            "STFT window at 48 kHz must use N=1024 (46.9 Hz/bin) for crisp male F0 separation (got ${stftSpeech.vfN})",
            stftSpeech.vfN == 1024 && stftSpeech.vfH == 512,
        )

        val frames = (sampleRate * 1.4).toInt()
        var speechSyllSum = 0.0
        var steadySyllSum = 0.0
        var count = 0
        val measureStart = (sampleRate * 0.45).toInt()

        for (n in 0 until frames) {
            val t = n.toDouble() / sampleRate
            val baseTone = 0.12 * sin(2.0 * PI * 180.0 * t) +
                0.11 * sin(2.0 * PI * 720.0 * t) +
                0.10 * sin(2.0 * PI * 1440.0 * t) +
                0.08 * sin(2.0 * PI * 2160.0 * t)
            // Natural 4.5 Hz syllabic speech envelope (0.12..1.0) vs steady centered harmonic instrument
            val syllEnv = 0.56 + 0.44 * sin(2.0 * PI * 4.5 * t)
            val sp = baseTone * syllEnv
            val st = baseTone * 0.65

            stftSpeech.pushSample(sp, sp, 1.0, 1.0, 0.75, 0.6, reducedCpuTier = false)
            stftSteady.pushSample(st, st, 1.0, 1.0, 0.75, 0.6, reducedCpuTier = false)

            if (n >= measureStart) {
                speechSyllSum += stftSpeech.stftSyllabicMod
                steadySyllSum += stftSteady.stftSyllabicMod
                count++
            }
        }

        val avgSpeechSyll = speechSyllSum / count
        val avgSteadySyll = steadySyllSum / count
        assertTrue(
            "4.5 Hz syllabic speech formants must score much higher stftSyllabicMod than steady instrument " +
                "(speech=$avgSpeechSyll, steady=$avgSteadySyll)",
            avgSpeechSyll > avgSteadySyll + 0.30 && avgSpeechSyll > 0.40 && avgSteadySyll < 0.15,
        )
    }

    @Test
    fun sustainedVoicedSpeechDoesNotCollapseFromSpectralFloorCreep() {
        val stft = StftDialogueAnalyzer().apply { prepare(sampleRate) }
        val frames = (sampleRate * 3.0).toInt()
        var gateAt06s = 0.0
        var minGateAfterSettled = 1.0

        for (n in 0 until frames) {
            val t = n.toDouble() / sampleRate
            val syll = 0.55 + 0.45 * sin(2.0 * PI * 3.6 * t)
            val voice = syll * (
                0.15 * sin(2.0 * PI * 170.0 * t) +
                    0.12 * sin(2.0 * PI * 340.0 * t) +
                    0.10 * sin(2.0 * PI * 510.0 * t) +
                    0.09 * sin(2.0 * PI * 1020.0 * t) +
                    0.07 * sin(2.0 * PI * 1870.0 * t)
                )
            stft.pushSample(
                rawL = voice,
                rawR = voice,
                effPlaneSep = 1.0,
                effAmb = 1.0,
                voiceSetting = 0.70,
                prevVocGateSmooth = stft.stftVocGate,
                reducedCpuTier = false,
            )
            if (n == (sampleRate * 0.6).toInt()) gateAt06s = stft.stftVocGate
            if (n >= (sampleRate * 0.6).toInt() && stft.stftVocGate < minGateAfterSettled) {
                minGateAfterSettled = stft.stftVocGate
            }
        }

        assertTrue(
            "Sustained 3.0s speech must keep stftVocGate > 0.65 without floor creep drop " +
                "(gateAt0.6s=$gateAt06s, minAfter=$minGateAfterSettled, end=${stft.stftVocGate})",
            minGateAfterSettled > 0.65 && stft.stftVocGate > 0.65,
        )
    }

    @Test
    fun dialogueStaysActiveUnderHeavyLowBassWhilePureSubStaysOff() {
        val frames = (sampleRate * 1.4).toInt()
        val stftMixed = StftDialogueAnalyzer().apply { prepare(sampleRate) }
        val stftSubOnly = StftDialogueAnalyzer().apply { prepare(sampleRate) }

        for (n in 0 until frames) {
            val t = n.toDouble() / sampleRate
            val heavySub = 0.48 * sin(2.0 * PI * 58.0 * t)
            val speech = (0.55 + 0.45 * sin(2.0 * PI * 3.8 * t)) * (
                0.08 * sin(2.0 * PI * 200.0 * t) +
                    0.09 * sin(2.0 * PI * 800.0 * t) +
                    0.07 * sin(2.0 * PI * 1800.0 * t)
                )
            stftMixed.pushSample(heavySub + speech, heavySub + speech, 1.0, 1.0, 0.75, stftMixed.stftVocGate, false)
            stftSubOnly.pushSample(heavySub, heavySub, 1.0, 1.0, 0.75, stftSubOnly.stftVocGate, false)
        }

        assertTrue(
            "Active centered dialogue over heavy 58 Hz LFE must keep stftVocGate > 0.55 (got ${stftMixed.stftVocGate})",
            stftMixed.stftVocGate > 0.55,
        )
        assertTrue(
            "Pure 58 Hz sub without speech must remain gated off (< 0.05, got ${stftSubOnly.stftVocGate})",
            stftSubOnly.stftVocGate < 0.05,
        )
    }
}
