package com.example.player

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.util.UnstableApi
import com.example.data.AuraCalMode
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

@OptIn(UnstableApi::class)
class AuraNativeDspProcessorTest {

    private val sampleRate = 48_000

    private fun runProcessorFloat(
        config: AuraNativeDspProcessor.DspConfig,
        interleavedStereo: FloatArray,
    ): FloatArray {
        val processor = AuraNativeDspProcessor()
        processor.setSimulatedCpuLoadRatioForTest(0.0)
        processor.updateConfig(config)
        val format = AudioProcessor.AudioFormat(sampleRate, 2, C.ENCODING_PCM_FLOAT)
        processor.configure(format)
        processor.flush()

        val blockFrames = 512
        val totalFrames = interleavedStereo.size / 2
        val output = FloatArray(interleavedStereo.size)
        var outOffset = 0

        var framePos = 0
        while (framePos < totalFrames) {
            val count = minOf(blockFrames, totalFrames - framePos)
            val inBuf = ByteBuffer.allocate(count * 2 * 4).order(ByteOrder.nativeOrder())
            for (i in 0 until count * 2) {
                inBuf.putFloat(interleavedStereo[framePos * 2 + i])
            }
            inBuf.flip()
            processor.queueInput(inBuf)
            val outBuf = processor.output
            while (outBuf.remaining() >= 4 && outOffset < output.size) {
                output[outOffset++] = outBuf.float
            }
            framePos += count
        }
        return output
    }

    private fun runProcessorPcm16(
        config: AuraNativeDspProcessor.DspConfig,
        interleavedStereo: ShortArray,
    ): ShortArray {
        val processor = AuraNativeDspProcessor()
        processor.setSimulatedCpuLoadRatioForTest(0.0)
        processor.updateConfig(config)
        val format = AudioProcessor.AudioFormat(sampleRate, 2, C.ENCODING_PCM_16BIT)
        processor.configure(format)
        processor.flush()

        val inBuf = ByteBuffer.allocate(interleavedStereo.size * 2).order(ByteOrder.nativeOrder())
        for (s in interleavedStereo) inBuf.putShort(s)
        inBuf.flip()
        processor.queueInput(inBuf)

        val outBuf = processor.output
        val result = ShortArray(interleavedStereo.size)
        for (i in result.indices) {
            result[i] = outBuf.short
        }
        return result
    }

    private fun generateComplexScene(seconds: Double): FloatArray {
        val frames = (sampleRate * seconds).toInt()
        val buf = FloatArray(frames * 2)
        for (n in 0 until frames) {
            val t = n.toDouble() / sampleRate
            // Speech-like formants in center + wide stereo ambient harmonics + low-end pulse
            val voice = 0.14 * sin(2 * PI * 210 * t) +
                0.09 * sin(2 * PI * 980 * t) +
                0.05 * sin(2 * PI * 2450 * t)
            val ambL = 0.08 * sin(2 * PI * 640 * t) + 0.05 * sin(2 * PI * 3200 * t)
            val ambR = 0.08 * cos(2 * PI * 640 * t) - 0.05 * cos(2 * PI * 3200 * t)
            val sub = 0.11 * sin(2 * PI * 95 * t)
            buf[n * 2] = (voice + ambL + sub).toFloat()
            buf[n * 2 + 1] = (voice + ambR + sub).toFloat()
        }
        return buf
    }

    private fun generateCalmThenImpact(seconds: Double): FloatArray {
        val frames = (sampleRate * seconds).toInt()
        val buf = FloatArray(frames * 2)
        for (n in 0 until frames) {
            val t = n.toDouble() / sampleRate
            val inImpact = t in 2.0..2.45
            val amp = if (inImpact) 0.48 else 0.035
            val sigL = amp * (0.55 * sin(2 * PI * 85 * t) + 0.30 * sin(2 * PI * 1200 * t) + 0.15 * sin(2 * PI * 3800 * t))
            val sigR = amp * (0.55 * sin(2 * PI * 85 * t) + 0.30 * cos(2 * PI * 1200 * t) - 0.15 * cos(2 * PI * 3800 * t))
            buf[n * 2] = sigL.toFloat()
            buf[n * 2 + 1] = sigR.toFloat()
        }
        return buf
    }

    private fun rmsDb(interleaved: FloatArray, startFrame: Int, endFrame: Int): Double {
        var sumSq = 0.0
        var count = 0
        for (f in startFrame until endFrame) {
            val l = interleaved[f * 2].toDouble()
            val r = interleaved[f * 2 + 1].toDouble()
            sumSq += 0.5 * (l * l + r * r)
            count++
        }
        val rms = sqrt(sumSq / count.coerceAtLeast(1) + 1e-12)
        return 20.0 * log10(rms)
    }

    private fun maxAbsDiff(a: FloatArray, b: FloatArray): Double {
        var m = 0.0
        for (i in a.indices) {
            val d = abs(a[i].toDouble() - b[i].toDouble())
            if (d > m) m = d
        }
        return m
    }

    @Test
    fun masterBypassIsBitIdentical() {
        val input = ShortArray(4096) { i -> ((sin(i * 0.09) * 14000.0).toInt()).toShort() }
        val out = runProcessorPcm16(
            AuraNativeDspProcessor.DspConfig(enabled = false),
            input,
        )
        assertArrayEquals(input, out)
    }

    @Test
    fun allFourModesProduceFiniteZeroNanAudio() {
        val input = generateComplexScene(1.2)
        val outputs = AuraCalMode.entries.associateWith { mode ->
            runProcessorFloat(
                AuraNativeDspProcessor.DspConfig(
                    enabled = true,
                    calMode = mode,
                    tabS8UltraCalEnabled = true,
                    isExternalOutput = false,
                ),
                input,
            )
        }
        for ((mode, out) in outputs) {
            for (sample in out) {
                assertTrue("Mode $mode emitted non-finite sample", sample.isFinite())
                assertTrue("Mode $mode exceeded safe ceiling", abs(sample) <= 1.0f)
            }
        }
        assertTrue(
            "Aura Next and v66 Pur should differ audibly",
            maxAbsDiff(outputs[AuraCalMode.NEXT]!!, outputs[AuraCalMode.V66]!!) > 0.01,
        )
    }

    @Test
    fun tabS8UltraCalActiveOnSpeakersInNextAndStrictlyBypassedOnHeadphonesAndRefs() {
        val input = generateComplexScene(1.0)

        // 1. Active in Aura Next on built-in speakers -> measurable spectral difference
        val nextS8uOn = runProcessorFloat(
            AuraNativeDspProcessor.DspConfig(
                calMode = AuraCalMode.NEXT,
                abMatchEnabled = false,
                tabS8UltraCalEnabled = true,
                isExternalOutput = false,
            ),
            input,
        )
        val nextS8uOff = runProcessorFloat(
            AuraNativeDspProcessor.DspConfig(
                calMode = AuraCalMode.NEXT,
                abMatchEnabled = false,
                tabS8UltraCalEnabled = false,
                isExternalOutput = false,
            ),
            input,
        )
        val speakerDelta = maxAbsDiff(nextS8uOn, nextS8uOff)
        assertTrue(
            "Tab S8 Ultra 4-speaker EQ must shape output on built-in speakers in Aura Next (delta=$speakerDelta)",
            speakerDelta > 0.015,
        )

        // 2. Strictly bypassed on headphones/Bluetooth (exact 0 difference)
        val hpS8uOn = runProcessorFloat(
            AuraNativeDspProcessor.DspConfig(
                calMode = AuraCalMode.NEXT,
                abMatchEnabled = false,
                tabS8UltraCalEnabled = true,
                isExternalOutput = true,
            ),
            input,
        )
        val hpS8uOff = runProcessorFloat(
            AuraNativeDspProcessor.DspConfig(
                calMode = AuraCalMode.NEXT,
                abMatchEnabled = false,
                tabS8UltraCalEnabled = false,
                isExternalOutput = true,
            ),
            input,
        )
        assertTrue(
            "Tab S8 Ultra EQ must auto-bypass on headphones",
            maxAbsDiff(hpS8uOn, hpS8uOff) < 1e-7,
        )

        // 3. Strictly bypassed in v66 Pur and Actuel reference modes
        for (refMode in listOf(AuraCalMode.V66, AuraCalMode.CURRENT)) {
            val refOn = runProcessorFloat(
                AuraNativeDspProcessor.DspConfig(
                    calMode = refMode,
                    abMatchEnabled = false,
                    tabS8UltraCalEnabled = true,
                    isExternalOutput = false,
                ),
                input,
            )
            val refOff = runProcessorFloat(
                AuraNativeDspProcessor.DspConfig(
                    calMode = refMode,
                    abMatchEnabled = false,
                    tabS8UltraCalEnabled = false,
                    isExternalOutput = false,
                ),
                input,
            )
            assertTrue(
                "Tab S8 Ultra EQ must NEVER alter reference mode $refMode",
                maxAbsDiff(refOn, refOff) < 1e-7,
            )
        }
    }

    @Test
    fun calmToImpactDynamicContrastIsPreservedInAuraNext() {
        val input = generateCalmThenImpact(3.2)
        val outNext = runProcessorFloat(
            AuraNativeDspProcessor.DspConfig(
                calMode = AuraCalMode.NEXT,
                abMatchEnabled = true,
                tabS8UltraCalEnabled = true,
                isExternalOutput = false,
            ),
            input,
        )
        val calmDb = rmsDb(outNext, (sampleRate * 0.6).toInt(), (sampleRate * 1.8).toInt())
        val impactDb = rmsDb(outNext, (sampleRate * 2.05).toInt(), (sampleRate * 2.40).toInt())
        val contrastDb = impactDb - calmDb
        assertTrue(
            "Calm-to-impact dynamic contrast should stay wide (>= 15 dB, got $contrastDb dB)",
            contrastDb >= 15.0,
        )
    }

    @Test
    fun bs1770AbLoudnessMatcherAlignsNextToReference() {
        val input = generateComplexScene(3.5)
        val outNextMatched = runProcessorFloat(
            AuraNativeDspProcessor.DspConfig(
                calMode = AuraCalMode.NEXT,
                abMatchEnabled = true,
                tabS8UltraCalEnabled = true,
                isExternalOutput = false,
            ),
            input,
        )
        // Reference B level (1.06x input)
        val refScaled = FloatArray(input.size) { i -> (input[i] * 1.06f) }
        val start = (sampleRate * 2.0).toInt()
        val end = (sampleRate * 3.4).toInt()
        val nextRms = rmsDb(outNextMatched, start, end)
        val refRms = rmsDb(refScaled, start, end)
        val spreadDb = abs(nextRms - refRms)
        assertTrue(
            "BS.1770 A/B loudness spread should stay tight (< 1.5 dB, got $spreadDb dB)",
            spreadDb < 1.5,
        )
    }

    @Test
    fun surgicalGraveVoixBoostsCenteredSpeechWithoutDegradingStereoMix() {
        val frames = (sampleRate * 1.5).toInt()

        // 1. Centered speech signal with chest (165 Hz) + warmth (330 Hz) + speech formants (620 Hz)
        val speechInput = FloatArray(frames * 2)
        for (n in 0 until frames) {
            val t = n.toDouble() / sampleRate
            val s = 0.16 * sin(2 * PI * 165.0 * t) +
                0.14 * sin(2 * PI * 330.0 * t) +
                0.15 * sin(2 * PI * 620.0 * t)
            speechInput[n * 2] = s.toFloat()
            speechInput[n * 2 + 1] = s.toFloat()
        }

        val outBaseSpeech = runProcessorFloat(
            AuraNativeDspProcessor.DspConfig(
                calMode = AuraCalMode.NEXT,
                calVoiceBody = 1.00f,
                abMatchEnabled = false,
            ),
            speechInput,
        )
        val outBoostSpeech = runProcessorFloat(
            AuraNativeDspProcessor.DspConfig(
                calMode = AuraCalMode.NEXT,
                calVoiceBody = 1.65f,
                abMatchEnabled = false,
            ),
            speechInput,
        )
        val start = (sampleRate * 0.4).toInt()
        val speechDeltaDb = rmsDb(outBoostSpeech, start, frames) - rmsDb(outBaseSpeech, start, frames)
        assertTrue(
            "Grave Voix 165% in Aura Next must enrich centered speech (delta=${speechDeltaDb} dB)",
            speechDeltaDb > 0.35,
        )

        // 2. Wide decorrelated stereo non-vocal music/ambient mix -> strictly untouched (0.0 dB degradation)
        val wideMusicInput = FloatArray(frames * 2)
        for (n in 0 until frames) {
            val t = n.toDouble() / sampleRate
            val l = 0.18 * sin(2 * PI * 240.0 * t) + 0.12 * sin(2 * PI * 880.0 * t)
            val r = -0.18 * sin(2 * PI * 240.0 * t) - 0.12 * sin(2 * PI * 880.0 * t)
            wideMusicInput[n * 2] = l.toFloat()
            wideMusicInput[n * 2 + 1] = r.toFloat()
        }

        val outBaseMusic = runProcessorFloat(
            AuraNativeDspProcessor.DspConfig(
                calMode = AuraCalMode.NEXT,
                calVoiceBody = 1.00f,
                abMatchEnabled = false,
            ),
            wideMusicInput,
        )
        val outBoostMusic = runProcessorFloat(
            AuraNativeDspProcessor.DspConfig(
                calMode = AuraCalMode.NEXT,
                calVoiceBody = 1.65f,
                abMatchEnabled = false,
            ),
            wideMusicInput,
        )
        val musicDiff = maxAbsDiff(outBaseMusic, outBoostMusic)
        assertTrue(
            "Grave Voix 165% must NOT alter wide stereo non-vocal mix (diff=$musicDiff)",
            musicDiff < 1e-5,
        )
    }

    @Test
    fun stackedEffectsPreserveCrestFactorAndZAxisContrast() {
        val frames = (sampleRate * 2.0).toInt()
        val mixedScene = FloatArray(frames * 2)
        for (n in 0 until frames) {
            val t = n.toDouble() / sampleRate
            val voice = 0.12 * (sin(2 * PI * 175.0 * t) + 0.7 * sin(2 * PI * 580.0 * t))
            val ambL = 0.05 * sin(2 * PI * 720.0 * t)
            val ambR = -0.05 * sin(2 * PI * 720.0 * t)
            val hit = if ((n % (sampleRate / 2)) < 220) 0.48 * sin(2 * PI * 135.0 * t) else 0.0
            mixedScene[n * 2] = (voice + ambL + hit).toFloat()
            mixedScene[n * 2 + 1] = (voice + ambR + hit).toFloat()
        }

        val stackedOut = runProcessorFloat(
            AuraNativeDspProcessor.DspConfig(
                calMode = AuraCalMode.NEXT,
                calVoiceBody = 1.55f,
                tabS8UltraCalEnabled = true,
                abMatchEnabled = true,
                isExternalOutput = false,
            ),
            mixedScene,
        )
        var peak = 0.0
        var sumSq = 0.0
        var count = 0
        for (f in (sampleRate * 0.4).toInt() until frames) {
            val l = abs(stackedOut[f * 2].toDouble())
            val r = abs(stackedOut[f * 2 + 1].toDouble())
            if (l > peak) peak = l
            if (r > peak) peak = r
            sumSq += 0.5 * (l * l + r * r)
            count++
        }
        val rms = sqrt(sumSq / count.coerceAtLeast(1) + 1e-12)
        val crestDb = 20.0 * log10(peak / rms)
        assertTrue(
            "Stacked Aura Next + Tab S8 Ultra + Grave Voix 155% must preserve dynamic Crest Factor (>= 10.5 dB, got $crestDb dB)",
            crestDb >= 10.5,
        )
    }

    @Test
    fun v66PlusVocalSignatureBoostsPresenceAndProtectsSpeechOnTabS8Ultra() {
        val frames = (sampleRate * 1.5).toInt()
        // Centered dialogue signal rich in 520 Hz (speech trigger), 1450 Hz, 1800 Hz, and 2850 Hz articulation
        val speechInput = FloatArray(frames * 2)
        for (n in 0 until frames) {
            val t = n.toDouble() / sampleRate
            val s = 0.14 * sin(2 * PI * 520.0 * t) +
                0.12 * sin(2 * PI * 1450.0 * t) +
                0.14 * sin(2 * PI * 1800.0 * t) +
                0.10 * sin(2 * PI * 2850.0 * t)
            speechInput[n * 2] = s.toFloat()
            speechInput[n * 2 + 1] = s.toFloat()
        }

        val outNext = runProcessorFloat(
            AuraNativeDspProcessor.DspConfig(
                calMode = AuraCalMode.NEXT,
                tabS8UltraCalEnabled = true,
                abMatchEnabled = false,
                isExternalOutput = false,
            ),
            speechInput,
        )
        val outCurrent = runProcessorFloat(
            AuraNativeDspProcessor.DspConfig(
                calMode = AuraCalMode.CURRENT,
                tabS8UltraCalEnabled = true,
                abMatchEnabled = false,
                isExternalOutput = false,
            ),
            speechInput,
        )
        val start = (sampleRate * 0.4).toInt()
        val nextSpeechDb = rmsDb(outNext, start, frames)
        val currSpeechDb = rmsDb(outCurrent, start, frames)
        assertTrue(
            "Aura Next v66+ vocal signature should project centered speech more clearly than Actuel (next=$nextSpeechDb dB, curr=$currSpeechDb dB)",
            nextSpeechDb > currSpeechDb + 0.35,
        )
    }

    @Test
    fun quadratureHarmonicSynthesisGeneratesUpperBassHarmonicsFromSubToneOnSpeakers() {
        val frames = (sampleRate * 1.4).toInt()
        // Pure 62 Hz sub-bass sine wave (below tablet speaker physical cutoff)
        val subInput = FloatArray(frames * 2)
        for (n in 0 until frames) {
            val t = n.toDouble() / sampleRate
            val s = (0.32 * sin(2 * PI * 62.0 * t)).toFloat()
            subInput[n * 2] = s
            subInput[n * 2 + 1] = s
        }

        val outSubOn = runProcessorFloat(
            AuraNativeDspProcessor.DspConfig(
                calMode = AuraCalMode.NEXT,
                bass = 0.90f,
                tabS8UltraCalEnabled = false,
                abMatchEnabled = false,
                isExternalOutput = false,
            ),
            subInput,
        )
        val outV66Ref = runProcessorFloat(
            AuraNativeDspProcessor.DspConfig(
                calMode = AuraCalMode.V66,
                bass = 0.90f,
                tabS8UltraCalEnabled = false,
                abMatchEnabled = false,
                isExternalOutput = false,
            ),
            subInput,
        )

        // Goertzel energy check specifically at 2nd harmonic (124 Hz)
        fun harmonicEnergyAt(buf: FloatArray, freqHz: Double): Double {
            val start = (sampleRate * 0.4).toInt()
            var cosSum = 0.0
            var sinSum = 0.0
            val count = frames - start
            for (n in start until frames) {
                val m = 0.5 * (buf[n * 2] + buf[n * 2 + 1])
                val angle = 2.0 * PI * freqHz * n / sampleRate
                cosSum += m * cos(angle)
                sinSum += m * sin(angle)
            }
            return sqrt(cosSum * cosSum + sinSum * sinSum) / count.coerceAtLeast(1)
        }

        val h2Next = harmonicEnergyAt(outSubOn, 124.0)
        val h2V66 = harmonicEnergyAt(outV66Ref, 124.0)
        assertTrue(
            "Aura Next quadrature synthesis must generate strong 124 Hz harmonics from 62 Hz sub (next=$h2Next, v66=$h2V66)",
            h2Next > h2V66 * 3.0 + 0.002,
        )
    }

    @Test
    fun geometricXtcAdaptsToDistanceOnWideSceneAndLeavesCenterMonoUntouched() {
        val frames = (sampleRate * 1.2).toInt()
        // A) Wide stereo scene
        val wideInput = generateComplexScene(1.2)
        val nearXtc = runProcessorFloat(
            AuraNativeDspProcessor.DspConfig(
                calMode = AuraCalMode.NEXT,
                dist = 0.35f,
                tabS8UltraCalEnabled = false,
                abMatchEnabled = false,
                isExternalOutput = false,
            ),
            wideInput,
        )
        val farXtc = runProcessorFloat(
            AuraNativeDspProcessor.DspConfig(
                calMode = AuraCalMode.NEXT,
                dist = 0.95f,
                tabS8UltraCalEnabled = false,
                abMatchEnabled = false,
                isExternalOutput = false,
            ),
            wideInput,
        )
        assertTrue(
            "Geometric XTC must adapt stereo projection when screen distance changes (0.35m vs 0.95m)",
            maxAbsDiff(nearXtc, farXtc) > 0.004,
        )

        // B) Pure centered mono dialogue (L == R): XTC distance changes must produce 0-diff coloration
        val monoInput = FloatArray(frames * 2)
        for (n in 0 until frames) {
            val t = n.toDouble() / sampleRate
            val s = (0.18 * sin(2 * PI * 420.0 * t) + 0.14 * sin(2 * PI * 1800.0 * t)).toFloat()
            monoInput[n * 2] = s
            monoInput[n * 2 + 1] = s
        }
        val monoNear = runProcessorFloat(
            AuraNativeDspProcessor.DspConfig(
                calMode = AuraCalMode.NEXT,
                dist = 0.35f,
                tabS8UltraCalEnabled = false,
                abMatchEnabled = false,
                isExternalOutput = false,
            ),
            monoInput,
        )
        val monoFar = runProcessorFloat(
            AuraNativeDspProcessor.DspConfig(
                calMode = AuraCalMode.NEXT,
                dist = 0.95f,
                tabS8UltraCalEnabled = false,
                abMatchEnabled = false,
                isExternalOutput = false,
            ),
            monoInput,
        )
        assertTrue(
            "Geometric XTC must leave pure centered dialogue 100% uncolored across distances",
            maxAbsDiff(monoNear, monoFar) < 1e-6,
        )
    }

    @Test
    fun headphoneHrtfProfilesShapeStereoImageWithZeroS8uBleed() {
        val wideScene = generateComplexScene(1.2)
        val profStudio = runProcessorFloat(
            AuraNativeDspProcessor.DspConfig(
                calMode = AuraCalMode.NEXT,
                isExternalOutput = true,
                hrtfProfile = 0,
                tabS8UltraCalEnabled = true,
                abMatchEnabled = false,
            ),
            wideScene,
        )
        val profBinaural = runProcessorFloat(
            AuraNativeDspProcessor.DspConfig(
                calMode = AuraCalMode.NEXT,
                isExternalOutput = true,
                hrtfProfile = 2,
                tabS8UltraCalEnabled = true,
                abMatchEnabled = false,
            ),
            wideScene,
        )
        assertTrue(
            "Headphone HRTF profiles (Studio vs Binaural Proche) must shape external stereo rendering",
            maxAbsDiff(profStudio, profBinaural) > 0.004,
        )
    }

    @Test
    fun stftWienerUnmasksCenteredDialogueInsideDenseMusic() {
        val frames = (sampleRate * 1.6).toInt()
        // Dense continuous centered+ambient music bed (440/1320 Hz steady chord)
        // plus transient centered vocal syllables (920/2150 Hz bursting every 0.35s)
        val denseMix = FloatArray(frames * 2)
        for (n in 0 until frames) {
            val t = n.toDouble() / sampleRate
            val centerMusic = 0.11 * sin(2 * PI * 440.0 * t) + 0.08 * sin(2 * PI * 1320.0 * t)
            val ambSide = 0.09 * sin(2 * PI * 760.0 * t) + 0.06 * sin(2 * PI * 1950.0 * t)
            val syllableEnv = if ((n % (sampleRate / 3)) < (sampleRate / 8)) 1.0 else 0.0
            val centeredVoice = syllableEnv * (0.14 * sin(2 * PI * 920.0 * t) + 0.10 * sin(2 * PI * 2150.0 * t))
            denseMix[n * 2] = (centerMusic + ambSide + centeredVoice).toFloat()
            denseMix[n * 2 + 1] = (centerMusic - ambSide + centeredVoice).toFloat()
        }

        val outNext = runProcessorFloat(
            AuraNativeDspProcessor.DspConfig(
                calMode = AuraCalMode.NEXT,
                calPlaneSep = 1.35f,
                voice = 0.85f,
                tabS8UltraCalEnabled = false,
                abMatchEnabled = false,
            ),
            denseMix,
        )
        val outCurrent = runProcessorFloat(
            AuraNativeDspProcessor.DspConfig(
                calMode = AuraCalMode.CURRENT,
                calPlaneSep = 1.35f,
                voice = 0.85f,
                tabS8UltraCalEnabled = false,
                abMatchEnabled = false,
            ),
            denseMix,
        )

        // Compare vocal SNR improvement (burst window vs music-only pause) between Next (pure-sidechain STFT + 2 ms lookahead) and Current (0-latency)
        val nextLat = 96
        val burstStart = (sampleRate * 2 / 3) + 400
        val burstEnd = burstStart + (sampleRate / 10)
        val pauseStart = burstEnd + 800
        val pauseEnd = pauseStart + (sampleRate / 10)

        val nextContrastDb = rmsDb(outNext, burstStart + nextLat, burstEnd + nextLat) -
            rmsDb(outNext, pauseStart + nextLat, pauseEnd + nextLat)
        val currContrastDb = rmsDb(outCurrent, burstStart, burstEnd) - rmsDb(outCurrent, pauseStart, pauseEnd)
        assertTrue(
            "STFT Wiener unmasking in Aura Next should separate transient centered speech above dense music better than Actuel (next=${nextContrastDb} dB, curr=${currContrastDb} dB)",
            nextContrastDb > currContrastDb + 0.25,
        )
    }

    @Test
    fun emotionLookDeliversDramaticSensationWithZeroHarshFatigue() {
        val frames = (sampleRate * 1.4).toInt()
        // Mixed dramatic scene: deep sub (62 Hz) + warm cello/voice (175 Hz) + wide strings + harsh 3.3 kHz bite
        val emoScene = FloatArray(frames * 2)
        for (n in 0 until frames) {
            val t = n.toDouble() / sampleRate
            val sub = 0.16 * sin(2 * PI * 62.0 * t)
            val warm = 0.14 * sin(2 * PI * 175.0 * t)
            val stringsL = 0.10 * sin(2 * PI * 540.0 * t)
            val stringsR = -0.10 * sin(2 * PI * 540.0 * t)
            val harsh3k3 = 0.12 * sin(2 * PI * 3300.0 * t)
            emoScene[n * 2] = (sub + warm + stringsL + harsh3k3).toFloat()
            emoScene[n * 2 + 1] = (sub + warm + stringsR + harsh3k3).toFloat()
        }

        val outAuto = runProcessorFloat(
            AuraNativeDspProcessor.DspConfig(
                calMode = AuraCalMode.NEXT,
                look = com.example.data.AuraSoundLook.AUTO,
                tabS8UltraCalEnabled = false,
                abMatchEnabled = false,
            ),
            emoScene,
        )
        val outEmo = runProcessorFloat(
            AuraNativeDspProcessor.DspConfig(
                calMode = AuraCalMode.NEXT,
                look = com.example.data.AuraSoundLook.EMOTION,
                tabS8UltraCalEnabled = false,
                abMatchEnabled = false,
            ),
            emoScene,
        )

        fun bandAmplitudeAt(buf: FloatArray, freqHz: Double, useSide: Boolean = false): Double {
            val start = (sampleRate * 0.4).toInt()
            var cosSum = 0.0
            var sinSum = 0.0
            val count = frames - start
            for (n in start until frames) {
                val sample = if (useSide) {
                    0.5 * (buf[n * 2] - buf[n * 2 + 1])
                } else {
                    0.5 * (buf[n * 2] + buf[n * 2 + 1])
                }
                val angle = 2.0 * PI * freqHz * n / sampleRate
                cosSum += sample * cos(angle)
                sinSum += sample * sin(angle)
            }
            return sqrt(cosSum * cosSum + sinSum * sinSum) / count.coerceAtLeast(1)
        }

        val warmAuto = bandAmplitudeAt(outAuto, 175.0)
        val warmEmo = bandAmplitudeAt(outEmo, 175.0)
        val wideAuto = bandAmplitudeAt(outAuto, 540.0, useSide = true)
        val wideEmo = bandAmplitudeAt(outEmo, 540.0, useSide = true)
        val harshAuto = bandAmplitudeAt(outAuto, 3300.0)
        val harshEmo = bandAmplitudeAt(outEmo, 3300.0)

        assertTrue(
            "EMOTION must boost lush chest warmth (emo=$warmEmo vs auto=$warmAuto)",
            warmEmo > warmAuto * 1.15,
        )
        assertTrue(
            "EMOTION must open wide enveloping Side stage (emo=$wideEmo vs auto=$wideAuto)",
            wideEmo > wideAuto * 1.15,
        )
        assertTrue(
            "EMOTION must actively soften 3.3 kHz harshness for zero ear fatigue (emo=$harshEmo vs auto=$harshAuto)",
            harshEmo < harshAuto * 0.88,
        )
    }

    @Test
    fun allSoundLooksProduceDistinctSignaturesWithAbMatchActive() {
        val input = generateComplexScene(2.4)
        val looksToTest = listOf(
            com.example.data.AuraSoundLook.NONE,
            com.example.data.AuraSoundLook.FANTASY,
            com.example.data.AuraSoundLook.ACTION,
            com.example.data.AuraSoundLook.EMOTION,
            com.example.data.AuraSoundLook.VOICE,
            com.example.data.AuraSoundLook.CONCERT,
        )
        val outputs = looksToTest.associateWith { look ->
            runProcessorFloat(
                AuraNativeDspProcessor.DspConfig(
                    calMode = AuraCalMode.NEXT,
                    look = look,
                    abMatchEnabled = true,
                    tabS8UltraCalEnabled = true,
                    isExternalOutput = false,
                ),
                input,
            )
        }
        val ref = outputs[com.example.data.AuraSoundLook.NONE]!!
        for (look in looksToTest.filter { it != com.example.data.AuraSoundLook.NONE }) {
            val out = outputs[look]!!
            for (s in out) {
                assertTrue("Look $look emitted non-finite or clipped sample", s.isFinite() && abs(s) <= 1.0f)
            }
            val diff = maxAbsDiff(out, ref)
            assertTrue(
                "Look $look must differ noticeably from NONE even with abMatchEnabled=true (diff=$diff)",
                diff > 0.015,
            )
        }
        // Pairwise contrast: VOICE night mode must be gentler/narrower than EMOTION and ACTION
        val start = (sampleRate * 1.0).toInt()
        val end = (sampleRate * 2.3).toInt()
        val voiceDb = rmsDb(outputs[com.example.data.AuraSoundLook.VOICE]!!, start, end)
        val emoDb = rmsDb(outputs[com.example.data.AuraSoundLook.EMOTION]!!, start, end)
        val fanActionDiff = maxAbsDiff(
            outputs[com.example.data.AuraSoundLook.FANTASY]!!,
            outputs[com.example.data.AuraSoundLook.ACTION]!!,
        )
        val conActionDiff = maxAbsDiff(
            outputs[com.example.data.AuraSoundLook.CONCERT]!!,
            outputs[com.example.data.AuraSoundLook.ACTION]!!,
        )
        assertTrue("EMOTION ($emoDb dB) must stay clearly richer than VOICE night ($voiceDb dB)", emoDb > voiceDb + 1.0)
        assertTrue("FANTASY vs ACTION must have distinct timbres (diff=$fanActionDiff)", fanActionDiff > 0.02)
        assertTrue("CONCERT vs ACTION must have distinct timbres (diff=$conActionDiff)", conActionDiff > 0.02)
    }

    @Test
    fun vocalCharacterStaysClearOverHeavyBassAcrossLooks() {
        val frames = (sampleRate * 1.6).toInt()
        // Centered expressive vocal formants (175, 1800, 2350 Hz) competing against heavy 62 Hz sub + stereo music
        val mixedScene = FloatArray(frames * 2)
        for (n in 0 until frames) {
            val t = n.toDouble() / sampleRate
            val voice = 0.14 * sin(2 * PI * 175.0 * t) +
                0.12 * sin(2 * PI * 1800.0 * t) +
                0.10 * sin(2 * PI * 2350.0 * t)
            val heavySub = 0.22 * sin(2 * PI * 62.0 * t)
            val musicL = 0.08 * sin(2 * PI * 420.0 * t)
            val musicR = -0.08 * sin(2 * PI * 420.0 * t)
            mixedScene[n * 2] = (voice + heavySub + musicL).toFloat()
            mixedScene[n * 2 + 1] = (voice + heavySub + musicR).toFloat()
        }

        fun midVocalEdgeDb(buf: FloatArray): Double {
            val start = (sampleRate * 0.45).toInt()
            var sumSq = 0.0
            for (n in start until frames) {
                val mNow = 0.5 * (buf[n * 2] + buf[n * 2 + 1])
                val mPrev = 0.5 * (buf[(n - 1) * 2] + buf[(n - 1) * 2 + 1])
                val d = mNow - mPrev
                sumSq += d * d
            }
            return 10.0 * log10(sumSq / (frames - start).coerceAtLeast(1) + 1e-12)
        }

        val outV66 = runProcessorFloat(
            AuraNativeDspProcessor.DspConfig(
                calMode = AuraCalMode.V66,
                abMatchEnabled = false,
                tabS8UltraCalEnabled = false,
            ),
            mixedScene,
        )
        val v66EdgeDb = midVocalEdgeDb(outV66)

        for (look in listOf(
            com.example.data.AuraSoundLook.NONE,
            com.example.data.AuraSoundLook.EMOTION,
            com.example.data.AuraSoundLook.CONCERT,
        )) {
            val outLook = runProcessorFloat(
                AuraNativeDspProcessor.DspConfig(
                    calMode = AuraCalMode.NEXT,
                    look = look,
                    bass = 0.85f,
                    abMatchEnabled = false,
                    tabS8UltraCalEnabled = true,
                    isExternalOutput = false,
                ),
                mixedScene,
            )
            val edgeDb = midVocalEdgeDb(outLook)
            assertTrue(
                "Look $look must keep vocal character projected above heavy bass (> v66 + 0.4 dB: look=$edgeDb dB, v66=$v66EdgeDb dB)",
                edgeDb > v66EdgeDb + 0.4,
            )
        }
    }

    @Test
    fun expanded3dStageWidensAndLiftsOverheadWhileKeepingBassAndVoicesPure() {
        val frames = (sampleRate * 1.6).toInt()
        // Mixed scene: heavy 65 Hz sub + centered speech (420/1800 Hz) + wide 3D ambience (1100 Hz & 5200 Hz out of phase)
        val scene = FloatArray(frames * 2)
        for (n in 0 until frames) {
            val t = n.toDouble() / sampleRate
            val sub65 = 0.22 * sin(2 * PI * 65.0 * t)
            val voice = 0.14 * sin(2 * PI * 420.0 * t) + 0.11 * sin(2 * PI * 1800.0 * t)
            val side1k1 = 0.08 * sin(2 * PI * 1100.0 * t)
            val side5k2 = 0.07 * sin(2 * PI * 5200.0 * t)
            scene[n * 2] = (sub65 + voice + side1k1 + side5k2).toFloat()
            scene[n * 2 + 1] = (sub65 + voice - side1k1 - side5k2).toFloat()
        }

        val out3dAura = runProcessorFloat(
            AuraNativeDspProcessor.DspConfig(
                calMode = AuraCalMode.NEXT,
                space = com.example.data.AuraSpaceMode.AURA,
                immersion = 0.90f,
                room = 0.65f,
                heightSound = true,
                abMatchEnabled = false,
                tabS8UltraCalEnabled = false,
                isExternalOutput = false,
            ),
            scene,
        )
        val outStereoRef = runProcessorFloat(
            AuraNativeDspProcessor.DspConfig(
                calMode = AuraCalMode.NEXT,
                space = com.example.data.AuraSpaceMode.STEREO,
                immersion = 0.90f,
                room = 0.65f,
                heightSound = false,
                abMatchEnabled = false,
                tabS8UltraCalEnabled = false,
                isExternalOutput = false,
            ),
            scene,
        )

        val start = (sampleRate * 0.6).toInt()
        fun sideRms(buf: FloatArray): Double {
            var sum = 0.0
            for (n in start until frames) {
                val s = 0.5 * (buf[n * 2] - buf[n * 2 + 1])
                sum += s * s
            }
            return sqrt(sum / (frames - start).coerceAtLeast(1))
        }
        fun midAmpAt(buf: FloatArray, fHz: Double): Double {
            var c = 0.0
            var s = 0.0
            for (n in start until frames) {
                val m = 0.5 * (buf[n * 2] + buf[n * 2 + 1])
                val a = 2.0 * PI * fHz * n / sampleRate
                c += m * cos(a)
                s += m * sin(a)
            }
            return sqrt(c * c + s * s) / (frames - start).coerceAtLeast(1)
        }

        val sideAura = sideRms(out3dAura)
        val sideStereo = sideRms(outStereoRef)
        assertTrue(
            "3D AURA mode must expand wide holographic Side stage beyond STEREO (aura=$sideAura vs stereo=$sideStereo)",
            sideAura > sideStereo * 1.25,
        )

        val subAura = midAmpAt(out3dAura, 65.0)
        val subStereo = midAmpAt(outStereoRef, 65.0)
        val vocAura = midAmpAt(out3dAura, 1800.0)
        val vocStereo = midAmpAt(outStereoRef, 1800.0)
        assertTrue(
            "65 Hz bass must stay intact under deep 3D (aura=$subAura vs stereo=$subStereo)",
            subAura >= subStereo * 0.94,
        )
        assertTrue(
            "Centered 1800 Hz voice must stay intact under deep 3D (aura=$vocAura vs stereo=$vocStereo)",
            vocAura >= vocStereo * 0.95,
        )
    }

    @Test
    fun masterBypassToggleCrossfadesSmoothlyWithoutClick() {
        val processor = AuraNativeDspProcessor()
        val cfgOn = AuraNativeDspProcessor.DspConfig(
            enabled = true,
            calMode = AuraCalMode.NEXT,
            abMatchEnabled = false,
            tabS8UltraCalEnabled = false,
        )
        val cfgOff = cfgOn.copy(enabled = false)
        processor.updateConfig(cfgOn)
        processor.configure(AudioProcessor.AudioFormat(sampleRate, 2, C.ENCODING_PCM_FLOAT))
        processor.flush()

        val blockFrames = 512
        val totalBlocks = 40 // ~426 ms
        val out = FloatArray(totalBlocks * blockFrames * 2)
        var outIdx = 0
        var sampleCounter = 0

        for (b in 0 until totalBlocks) {
            if (b == 12) processor.updateConfig(cfgOff)
            if (b == 28) processor.updateConfig(cfgOn)
            val inBuf = ByteBuffer.allocate(blockFrames * 2 * 4).order(ByteOrder.nativeOrder())
            for (f in 0 until blockFrames) {
                val t = sampleCounter.toDouble() / sampleRate
                val s = (0.30 * sin(2 * PI * 320.0 * t)).toFloat()
                inBuf.putFloat(s)
                inBuf.putFloat(s)
                sampleCounter++
            }
            inBuf.flip()
            processor.queueInput(inBuf)
            val outBuf = processor.output
            while (outBuf.remaining() >= 4 && outIdx < out.size) {
                out[outIdx++] = outBuf.float
            }
        }

        var maxStepAroundDisable = 0.0
        var maxStepAroundEnable = 0.0
        val disableStart = 11 * blockFrames
        val disableEnd = 16 * blockFrames
        val enableStart = 27 * blockFrames
        val enableEnd = 33 * blockFrames
        for (f in 1 until (outIdx / 2)) {
            val l = out[f * 2]
            val r = out[f * 2 + 1]
            assertTrue("Non-finite or clipped sample at frame $f", l.isFinite() && r.isFinite() && abs(l) <= 1.0f && abs(r) <= 1.0f)
            val step = maxOf(abs(l - out[(f - 1) * 2]).toDouble(), abs(r - out[(f - 1) * 2 + 1]).toDouble())
            if (f in disableStart..disableEnd && step > maxStepAroundDisable) maxStepAroundDisable = step
            if (f in enableStart..enableEnd && step > maxStepAroundEnable) maxStepAroundEnable = step
        }
        assertTrue("Disable toggle should crossfade without hard click (maxStep=$maxStepAroundDisable)", maxStepAroundDisable < 0.08)
        assertTrue("Re-enable toggle should crossfade without hard click (maxStep=$maxStepAroundEnable)", maxStepAroundEnable < 0.08)

        val checkFrame = 25 * blockFrames + 10
        val expectedDry = (0.30 * sin(2 * PI * 320.0 * checkFrame / sampleRate)).toFloat()
        assertTrue(
            "Settled bypass must reach pure passthrough",
            abs(out[checkFrame * 2] - expectedDry) < 1e-5f,
        )
    }

    @Test
    fun flushAppliesSoftFadeInToPreventSeekClick() {
        val processor = AuraNativeDspProcessor()
        processor.updateConfig(
            AuraNativeDspProcessor.DspConfig(
                enabled = true,
                calMode = AuraCalMode.CURRENT,
                abMatchEnabled = false,
            )
        )
        processor.configure(AudioProcessor.AudioFormat(sampleRate, 2, C.ENCODING_PCM_FLOAT))
        processor.flush()

        val blockFrames = 1024
        val inBuf = ByteBuffer.allocate(blockFrames * 2 * 4).order(ByteOrder.nativeOrder())
        for (f in 0 until blockFrames) {
            val s = (0.45 * cos(2 * PI * 220.0 * f / sampleRate)).toFloat()
            inBuf.putFloat(s)
            inBuf.putFloat(s)
        }
        inBuf.flip()
        processor.queueInput(inBuf)
        val outBuf = processor.output
        val firstL = outBuf.float
        val firstR = outBuf.float
        assertTrue("First sample after flush must start at 0 for de-click fade-in (got $firstL, $firstR)", abs(firstL) < 1e-6f && abs(firstR) < 1e-6f)
    }

    @Test
    fun rapidLiveParameterSweepsStayFiniteAndClickFree() {
        val processor = AuraNativeDspProcessor()
        val base = AuraNativeDspProcessor.DspConfig(
            enabled = true,
            calMode = AuraCalMode.NEXT,
            abMatchEnabled = true,
            tabS8UltraCalEnabled = true,
        )
        processor.updateConfig(base)
        processor.configure(AudioProcessor.AudioFormat(sampleRate, 2, C.ENCODING_PCM_FLOAT))
        processor.flush()

        val looks = com.example.data.AuraSoundLook.entries
        val blockFrames = 512
        var prevL = 0f
        var prevR = 0f
        var maxJump = 0.0
        var n = 0

        for (b in 0 until 24) {
            val frac = (b % 8) / 7f
            processor.updateConfig(
                base.copy(
                    bass = frac,
                    room = 1f - frac,
                    immersion = 0.25f + 0.70f * frac,
                    dist = 0.35f + 0.60f * frac,
                    look = looks[b % looks.size],
                )
            )
            val inBuf = ByteBuffer.allocate(blockFrames * 2 * 4).order(ByteOrder.nativeOrder())
            for (f in 0 until blockFrames) {
                val t = n.toDouble() / sampleRate
                val sL = (0.18 * sin(2 * PI * 240.0 * t) + 0.12 * sin(2 * PI * 1400.0 * t)).toFloat()
                val sR = (0.18 * sin(2 * PI * 240.0 * t) - 0.12 * cos(2 * PI * 1400.0 * t)).toFloat()
                inBuf.putFloat(sL)
                inBuf.putFloat(sR)
                n++
            }
            inBuf.flip()
            processor.queueInput(inBuf)
            val outBuf = processor.output
            for (f in 0 until blockFrames) {
                val l = outBuf.float
                val r = outBuf.float
                assertTrue("Non-finite or clipped sample during parameter sweep", l.isFinite() && r.isFinite() && abs(l) <= 1.0f && abs(r) <= 1.0f)
                if (b >= 2) {
                    val jump = maxOf(abs(l - prevL).toDouble(), abs(r - prevR).toDouble())
                    if (jump > maxJump) maxJump = jump
                }
                prevL = l
                prevR = r
            }
        }
        assertTrue("Rapid live parameter sweeps should stay smooth without hard spikes (maxJump=$maxJump)", maxJump < 0.18)
    }

    @Test
    fun heavyBassDoesNotCollapseVocalDetectorOrIntermodulateSpeech() {
        val processor = AuraNativeDspProcessor()
        processor.updateConfig(
            AuraNativeDspProcessor.DspConfig(
                enabled = true,
                calMode = AuraCalMode.NEXT,
                bass = 0.85f,
                voice = 0.72f,
                abMatchEnabled = false,
                tabS8UltraCalEnabled = true,
                isExternalOutput = false,
            )
        )
        processor.configure(AudioProcessor.AudioFormat(sampleRate, 2, C.ENCODING_PCM_FLOAT))
        processor.flush()

        val frames = (sampleRate * 1.4).toInt()
        val blockFrames = 512
        val out = FloatArray(frames * 2)
        var outOffset = 0
        var framePos = 0
        while (framePos < frames) {
            val count = minOf(blockFrames, frames - framePos)
            val inBuf = ByteBuffer.allocate(count * 2 * 4).order(ByteOrder.nativeOrder())
            for (i in 0 until count) {
                val n = framePos + i
                val t = n.toDouble() / sampleRate
                // Heavy 60 Hz sub-bass simultaneous with centered speech formants (780 Hz + 1800 Hz)
                val sub = 0.42 * sin(2.0 * PI * 60.0 * t)
                val speech = 0.13 * sin(2.0 * PI * 780.0 * t) + 0.09 * sin(2.0 * PI * 1800.0 * t)
                val s = (sub + speech).toFloat()
                inBuf.putFloat(s)
                inBuf.putFloat(s)
            }
            inBuf.flip()
            processor.queueInput(inBuf)
            val outBuf = processor.output
            while (outBuf.remaining() >= 4 && outOffset < out.size) {
                out[outOffset++] = outBuf.float
            }
            framePos += count
        }

        val vocGate = processor.lastVocGate
        assertTrue(
            "Heavy 60 Hz sub-bass must NOT collapse vocal detector (lastVocGate=$vocGate)",
            vocGate > 0.55f,
        )

        val start = (sampleRate * 0.6).toInt()
        var c1800 = 0.0
        var s1800 = 0.0
        for (n in start until frames) {
            val l = out[n * 2]
            val r = out[n * 2 + 1]
            assertTrue("Output must stay finite and bounded (frame=$n, l=$l, r=$r)", l.isFinite() && r.isFinite() && abs(l) <= 1.0f && abs(r) <= 1.0f)
            val m = 0.5 * (l + r)
            val a = 2.0 * PI * 1800.0 * n / sampleRate
            c1800 += m * cos(a)
            s1800 += m * sin(a)
        }
        val amp1800 = 2.0 * sqrt(c1800 * c1800 + s1800 * s1800) / (frames - start)
        assertTrue(
            "Speech formant 1800 Hz must remain clear under heavy 60 Hz sub (amp1800=$amp1800)",
            amp1800 > 0.045,
        )
    }

    @Test
    fun quadratureHarmonicsStayTightlyBelowVocalBorder() {
        val frames = (sampleRate * 1.4).toInt()
        val input = FloatArray(frames * 2)
        for (n in 0 until frames) {
            val s = (0.35 * sin(2.0 * PI * 74.0 * n / sampleRate)).toFloat()
            input[n * 2] = s
            input[n * 2 + 1] = s
        }

        val out = runProcessorFloat(
            AuraNativeDspProcessor.DspConfig(
                enabled = true,
                calMode = AuraCalMode.NEXT,
                bass = 0.90f,
                abMatchEnabled = false,
                tabS8UltraCalEnabled = false,
                isExternalOutput = false,
            ),
            input,
        )

        val start = (sampleRate * 0.5).toInt()
        fun dftMid(fHz: Double): Double {
            var c = 0.0
            var s = 0.0
            for (n in start until frames) {
                val m = 0.5 * (out[n * 2] + out[n * 2 + 1])
                val a = 2.0 * PI * fHz * n / sampleRate
                c += m * cos(a)
                s += m * sin(a)
            }
            return 2.0 * sqrt(c * c + s * s) / (frames - start)
        }

        val h2At148 = dftMid(148.0)
        val h3At222 = dftMid(222.0)
        assertTrue("74 Hz sub must synthesize crisp 148 Hz upper-bass harmonic (h2=$h2At148)", h2At148 > 0.003)
        assertTrue(
            "222 Hz vocal-chest harmonic bleed must be strictly suppressed relative to 148 Hz (h3=$h3At222 vs h2=$h2At148)",
            h3At222 < h2At148 * 0.25,
        )
    }

    @Test
    fun rearLayerWrapsAntiPhaseAndOverheadDomeStaysCorrelated() {
        val frames = (sampleRate * 1.4).toInt()
        val wideScene = FloatArray(frames * 2)
        for (n in 0 until frames) {
            val t = n.toDouble() / sampleRate
            // Pure wide stereo ambience at 1100 Hz + 5200 Hz (no center voice)
            val s = (0.10 * sin(2.0 * PI * 1100.0 * t) + 0.09 * sin(2.0 * PI * 5200.0 * t)).toFloat()
            wideScene[n * 2] = s
            wideScene[n * 2 + 1] = -s
        }

        val outAuraWithDome = runProcessorFloat(
            AuraNativeDspProcessor.DspConfig(
                enabled = true,
                calMode = AuraCalMode.NEXT,
                space = com.example.data.AuraSpaceMode.AURA,
                immersion = 0.90f,
                room = 0.75f,
                heightSound = true,
                abMatchEnabled = false,
                tabS8UltraCalEnabled = false,
                isExternalOutput = false,
            ),
            wideScene,
        )
        val outAuraNoDome = runProcessorFloat(
            AuraNativeDspProcessor.DspConfig(
                enabled = true,
                calMode = AuraCalMode.NEXT,
                space = com.example.data.AuraSpaceMode.AURA,
                immersion = 0.90f,
                room = 0.75f,
                heightSound = false,
                abMatchEnabled = false,
                tabS8UltraCalEnabled = false,
                isExternalOutput = false,
            ),
            wideScene,
        )
        val outStereoDry = runProcessorFloat(
            AuraNativeDspProcessor.DspConfig(
                enabled = true,
                calMode = AuraCalMode.NEXT,
                space = com.example.data.AuraSpaceMode.STEREO,
                immersion = 0.90f,
                room = 0.0f,
                heightSound = false,
                abMatchEnabled = false,
                tabS8UltraCalEnabled = false,
                isExternalOutput = false,
            ),
            wideScene,
        )

        val start = (sampleRate * 0.5).toInt()
        fun deltaCorrelation(a: FloatArray, b: FloatArray): Pair<Double, Double> {
            var dot = 0.0
            var eL = 0.0
            var eR = 0.0
            for (n in start until frames) {
                val dL = (a[n * 2] - b[n * 2]).toDouble()
                val dR = (a[n * 2 + 1] - b[n * 2 + 1]).toDouble()
                dot += dL * dR
                eL += dL * dL
                eR += dR * dR
            }
            val rms = sqrt((eL + eR) / (2.0 * (frames - start)))
            val corr = dot / (sqrt(eL * eR) + 1e-12)
            return rms to corr
        }

        val (domeRms, _) = deltaCorrelation(outAuraWithDome, outAuraNoDome)
        var domeMidSq = 0.0
        for (n in start until frames) {
            val dL = (outAuraWithDome[n * 2] - outAuraNoDome[n * 2]).toDouble()
            val dR = (outAuraWithDome[n * 2 + 1] - outAuraNoDome[n * 2 + 1]).toDouble()
            val dMid = 0.5 * (dL + dR)
            domeMidSq += dMid * dMid
        }
        val domeMidRms = sqrt(domeMidSq / (frames - start))
        assertTrue("Overhead height dome must inject audible vertical cue (domeRms=$domeRms)", domeRms > 0.002)
        assertTrue(
            "Overhead height dome must project a correlated median-plane overhead image (domeMidRms=$domeMidRms)",
            domeMidRms > 0.008,
        )

        val (rearRms, rearCorr) = deltaCorrelation(outAuraNoDome, outStereoDry)
        assertTrue("3D Rear/room wrap must inject audible enveloping layer (rearRms=$rearRms)", rearRms > 0.01)
        assertTrue(
            "3D Rear/room wrap delta must stay negatively correlated L/R (enveloping, not collapsed mono) (corr=$rearCorr)",
            rearCorr < -0.25,
        )
    }

    @Test
    fun dspProControlsAndS8uLiveToggleRespondCleanlyWithoutClick() {
        val wideLowMid = FloatArray((sampleRate * 1.0).toInt() * 2)
        val totalFrames = wideLowMid.size / 2
        for (n in 0 until totalFrames) {
            val t = n.toDouble() / sampleRate
            // Side-heavy 280 Hz & 900 Hz signal + crisp 45 ms percussive impact burst with full linear headroom
            val burst = if (t in 0.45..0.495) 0.24 else 0.03
            val side280 = 0.07 * sin(2.0 * PI * 280.0 * t)
            val side900 = burst * sin(2.0 * PI * 900.0 * t)
            val sub100 = burst * 0.60 * sin(2.0 * PI * 85.0 * t)
            wideLowMid[n * 2] = (sub100 + side280 + side900).toFloat()
            wideLowMid[n * 2 + 1] = (sub100 - side280 - side900).toFloat()
        }

        val base = AuraNativeDspProcessor.DspConfig(
            enabled = true,
            calMode = AuraCalMode.NEXT,
            abMatchEnabled = false,
            tabS8UltraCalEnabled = false,
            isExternalOutput = false,
        )
        fun sideRmsDb(buf: FloatArray, sFrame: Int, eFrame: Int): Double {
            var sum = 0.0
            for (f in sFrame until eFrame) {
                val s = 0.5 * (buf[f * 2] - buf[f * 2 + 1])
                sum += s * s
            }
            return 10.0 * log10(sum / (eFrame - sFrame).coerceAtLeast(1) + 1e-18)
        }
        val outLowGain = runProcessorFloat(base.copy(tuneGain = 0.65f), wideLowMid)
        val outHighGain = runProcessorFloat(base.copy(tuneGain = 1.50f), wideLowMid)
        val start = (sampleRate * 0.40).toInt()
        val lowGainDb = sideRmsDb(outLowGain, start, totalFrames)
        val highGainDb = sideRmsDb(outHighGain, start, totalFrames)
        assertTrue(
            "tuneGain must expand side relief in Native DSP (high=$highGainDb dB vs low=$lowGainDb dB)",
            highGainDb > lowGainDb + 0.35,
        )

        val outEnvOff = runProcessorFloat(base.copy(dolbyEnv = false, tuneEnvDb = 0f), wideLowMid)
        val outEnvOn = runProcessorFloat(base.copy(dolbyEnv = true, tuneEnvDb = 5.0f), wideLowMid)
        val envOffDb = rmsDb(outEnvOff, start, totalFrames)
        val envOnDb = rmsDb(outEnvOn, start, totalFrames)
        assertTrue(
            "dolbyEnv + tuneEnvDb must add protected 280 Hz side warmth in Native DSP (on=$envOnDb dB vs off=$envOffDb dB)",
            envOnDb > envOffDb + 0.15,
        )

        val outCalmBurst = runProcessorFloat(base.copy(reliefStrong = false, tuneBurst = 0.60f), wideLowMid)
        val outStrongBurst = runProcessorFloat(base.copy(reliefStrong = true, tuneBurst = 1.70f), wideLowMid)
        val burstStart = (sampleRate * 0.455).toInt()
        val burstEnd = (sampleRate * 0.505).toInt()
        val calmBurstDb = rmsDb(outCalmBurst, burstStart, burstEnd)
        val strongBurstDb = rmsDb(outStrongBurst, burstStart, burstEnd)
        assertTrue(
            "reliefStrong + tuneBurst must accentuate dynamic impacts in Native DSP (strong=$strongBurstDb dB vs calm=$calmBurstDb dB)",
            strongBurstDb > calmBurstDb + 0.15,
        )

        // Click-free mid-stream toggle of Tab S8 Ultra 4-HP calibration
        val live = AuraNativeDspProcessor()
        val cfgS8uOn = base.copy(tabS8UltraCalEnabled = true)
        val cfgS8uOff = base.copy(tabS8UltraCalEnabled = false)
        live.updateConfig(cfgS8uOn)
        live.configure(AudioProcessor.AudioFormat(sampleRate, 2, C.ENCODING_PCM_FLOAT))
        live.flush()

        val blockFrames = 512
        var prevL = 0f
        var prevR = 0f
        var maxStep = 0.0
        var n = 0
        for (b in 0 until 32) {
            if (b == 10) live.updateConfig(cfgS8uOff)
            if (b == 22) live.updateConfig(cfgS8uOn)
            val inBuf = ByteBuffer.allocate(blockFrames * 2 * 4).order(ByteOrder.nativeOrder())
            for (f in 0 until blockFrames) {
                val t = n.toDouble() / sampleRate
                val s = (0.22 * sin(2.0 * PI * 320.0 * t) + 0.14 * sin(2.0 * PI * 1450.0 * t)).toFloat()
                inBuf.putFloat(s)
                inBuf.putFloat(s)
                n++
            }
            inBuf.flip()
            live.queueInput(inBuf)
            val outBuf = live.output
            for (f in 0 until blockFrames) {
                val l = outBuf.float
                val r = outBuf.float
                if (b in 9..14 || b in 21..26) {
                    val step = maxOf(abs(l - prevL).toDouble(), abs(r - prevR).toDouble())
                    if (step > maxStep) maxStep = step
                }
                prevL = l
                prevR = r
            }
        }
        assertTrue(
            "Live s8uCal toggle must crossfade smoothly without click (maxStep=$maxStep)",
            maxStep < 0.08,
        )
    }

    @Test
    fun multiBandLr4HeadroomPreservesClimaxCrestUnderHalfDbAtFullImmersion() {
        val frames = (sampleRate * 1.8).toInt()
        val climax = FloatArray(frames * 2)
        // Dynamic climax signal: rich cinema bed + crisp periodic brass/percussion transients (crest ~12 dB)
        for (n in 0 until frames) {
            val t = n.toDouble() / sampleRate
            val cyclePos = (n % (sampleRate / 3)).toDouble() / sampleRate // hit every 333 ms
            val hitEnv = if (cyclePos < 0.032) kotlin.math.exp(-cyclePos / 0.009) else 0.0
            val bedMid = 0.045 * sin(2.0 * PI * 190.0 * t) + 0.035 * sin(2.0 * PI * 1450.0 * t)
            val bedSide = 0.035 * sin(2.0 * PI * 620.0 * t) + 0.025 * sin(2.0 * PI * 5200.0 * t)
            val hit = hitEnv * (
                0.24 * sin(2.0 * PI * 75.0 * t) +
                    0.22 * sin(2.0 * PI * 1250.0 * t) +
                    0.18 * sin(2.0 * PI * 4800.0 * t)
                )
            climax[n * 2] = (bedMid + bedSide + hit).toFloat()
            climax[n * 2 + 1] = (bedMid - bedSide + hit).toFloat()
        }

        val out = runProcessorFloat(
            AuraNativeDspProcessor.DspConfig(
                enabled = true,
                calMode = AuraCalMode.NEXT,
                space = com.example.data.AuraSpaceMode.AURA,
                immersion = 1.0f,
                bass = 0.75f,
                room = 0.75f,
                punch = 0.75f,
                abMatchEnabled = false,
                tabS8UltraCalEnabled = false,
                isExternalOutput = false,
            ),
            climax,
        )

        val start = (sampleRate * 0.45).toInt()
        val end = (sampleRate * 1.75).toInt()
        fun crestDb(buf: FloatArray): Double {
            var peak = 1e-9
            var sumSq = 0.0
            val count = (end - start) * 2
            for (n in start until end) {
                val l = abs(buf[n * 2].toDouble())
                val r = abs(buf[n * 2 + 1].toDouble())
                if (l > peak) peak = l
                if (r > peak) peak = r
                sumSq += l * l + r * r
            }
            val rms = sqrt(sumSq / count.coerceAtLeast(1) + 1e-18)
            return 20.0 * log10(peak / rms)
        }

        for (s in out) {
            assertTrue("Climax output must remain finite and <= 1.0", s.isFinite() && abs(s) <= 1.0f)
        }
        val outImm0 = runProcessorFloat(
            AuraNativeDspProcessor.DspConfig(
                enabled = true,
                calMode = AuraCalMode.NEXT,
                space = com.example.data.AuraSpaceMode.AURA,
                immersion = 0.0f,
                bass = 0.0f,
                room = 0.0f,
                punch = 0.0f,
                abMatchEnabled = false,
                tabS8UltraCalEnabled = false,
                isExternalOutput = false,
            ),
            climax,
        )
        val imm0Crest = crestDb(outImm0)
        val inCrest = crestDb(climax)
        val outCrest = crestDb(out)
        val dynamicCrestDrop = imm0Crest - outCrest
        val totalCrestDrop = inCrest - outCrest
        assertTrue(
            "3-band LR4 crest-adaptive headroom must keep dynamic climax crest drop (0%->100% immersion) < 0.5 dB (imm0=$imm0Crest dB, out=$outCrest dB, dynDrop=$dynamicCrestDrop dB, in=$inCrest dB, totalDrop=$totalCrestDrop dB)",
            dynamicCrestDrop < 0.5 && totalCrestDrop < 0.65,
        )
    }

    @Test
    fun barkSideDialoguePriorityDucksMidSideOnlyAndDistinguishesVoiceFromCenteredBass() {
        val frames = (sampleRate * 1.5).toInt()
        // Part A: Compare Side ducking inside 150 Hz–5 kHz voice band (900 Hz) vs >5 kHz air band (7500 Hz)
        val sideOnly = FloatArray(frames * 2)
        val sideWithVoice = FloatArray(frames * 2)
        for (n in 0 until frames) {
            val t = n.toDouble() / sampleRate
            val sideMid900 = 0.11 * sin(2.0 * PI * 900.0 * t)
            val sideAir7k5 = 0.11 * sin(2.0 * PI * 7500.0 * t)
            val voice = 0.14 * sin(2.0 * PI * 180.0 * t) +
                0.11 * sin(2.0 * PI * 360.0 * t) +
                0.09 * sin(2.0 * PI * 540.0 * t) +
                0.08 * sin(2.0 * PI * 1260.0 * t) +
                0.07 * sin(2.0 * PI * 1800.0 * t)
            sideOnly[n * 2] = (sideMid900 + sideAir7k5).toFloat()
            sideOnly[n * 2 + 1] = -(sideMid900 + sideAir7k5).toFloat()
            sideWithVoice[n * 2] = (voice + sideMid900 + sideAir7k5).toFloat()
            sideWithVoice[n * 2 + 1] = (voice - sideMid900 - sideAir7k5).toFloat()
        }

        val cfg = AuraNativeDspProcessor.DspConfig(
            enabled = true,
            calMode = AuraCalMode.NEXT,
            voice = 0.80f,
            calPlaneSep = 1.35f,
            abMatchEnabled = false,
            tabS8UltraCalEnabled = false,
            isExternalOutput = false,
        )
        val outNoVoice = runProcessorFloat(cfg, sideOnly)
        val outWithVoice = runProcessorFloat(cfg, sideWithVoice)

        val start = (sampleRate * 0.5).toInt()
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

        val duck900Db = 20.0 * log10((sideAmpAt(outWithVoice, 900.0) + 1e-9) / (sideAmpAt(outNoVoice, 900.0) + 1e-9))
        val duck7500Db = 20.0 * log10((sideAmpAt(outWithVoice, 7500.0) + 1e-9) / (sideAmpAt(outNoVoice, 7500.0) + 1e-9))
        assertTrue(
            "Bark Dialogue Priority must duck 900 Hz Side deeper than 7.5 kHz Side air (duck900=$duck900Db dB, duck7500=$duck7500Db dB)",
            duck900Db < duck7500Db - 0.8 && duck900Db < -1.0,
        )

        // Part B: Harmonic voiced speech vs pure 60 Hz sub-bass vs unpitched centered noise
        fun runAndInspect(samples: FloatArray): Pair<Float, Float> {
            val proc = AuraNativeDspProcessor()
            proc.setSimulatedCpuLoadRatioForTest(0.0)
            proc.updateConfig(cfg)
            proc.configure(AudioProcessor.AudioFormat(sampleRate, 2, C.ENCODING_PCM_FLOAT))
            proc.flush()
            var pos = 0
            while (pos < samples.size) {
                val count = minOf(1024, samples.size - pos)
                val buf = ByteBuffer.allocate(count * 4).order(ByteOrder.nativeOrder())
                for (i in 0 until count) buf.putFloat(samples[pos + i])
                buf.flip()
                proc.queueInput(buf)
                val outBuf = proc.output
                outBuf.position(outBuf.limit())
                pos += count
            }
            return proc.lastVocGate to proc.lastHarmonicity
        }

        val voicedBuf = FloatArray(frames * 2)
        val subBuf = FloatArray(frames * 2)
        val noiseBuf = FloatArray(frames * 2)
        var rng = 123456789
        for (n in 0 until frames) {
            val t = n.toDouble() / sampleRate
            val v = (0.14 * sin(2.0 * PI * 180.0 * t) +
                0.11 * sin(2.0 * PI * 360.0 * t) +
                0.09 * sin(2.0 * PI * 540.0 * t) +
                0.08 * sin(2.0 * PI * 900.0 * t) +
                0.07 * sin(2.0 * PI * 1800.0 * t)).toFloat()
            voicedBuf[n * 2] = v; voicedBuf[n * 2 + 1] = v

            val sb = (0.30 * sin(2.0 * PI * 60.0 * t)).toFloat()
            subBuf[n * 2] = sb; subBuf[n * 2 + 1] = sb

            rng = rng * 1664525 + 1013904223
            val white = ((rng ushr 8) and 0xFFFF) / 32768.0 - 1.0
            val ns = (0.18 * white).toFloat()
            noiseBuf[n * 2] = ns; noiseBuf[n * 2 + 1] = ns
        }

        val (voiceGate, voiceHarm) = runAndInspect(voicedBuf)
        val (subGate, _) = runAndInspect(subBuf)
        val (_, noiseHarm) = runAndInspect(noiseBuf)
        assertTrue(
            "Harmonic voiced speech must score higher harmonicity than unpitched noise (voice=$voiceHarm, noise=$noiseHarm)",
            voiceHarm > noiseHarm + 0.15f,
        )
        assertTrue(
            "Harmonic speech must open vocal gate while pure 60 Hz sub stays closed (voiceGate=$voiceGate, subGate=$subGate)",
            voiceGate > 0.45f && subGate < 0.25f,
        )
    }

    @Test
    fun speakerChangeDetectorRespondsToPitchAndCentroidJump() {
        val processor = AuraNativeDspProcessor()
        processor.updateConfig(
            AuraNativeDspProcessor.DspConfig(
                enabled = true,
                calMode = AuraCalMode.NEXT,
                abMatchEnabled = false,
                tabS8UltraCalEnabled = false,
            )
        )
        processor.configure(AudioProcessor.AudioFormat(sampleRate, 2, C.ENCODING_PCM_FLOAT))
        processor.flush()

        val blockFrames = 512
        val switchBlock = 60 // ~0.64 s
        val totalBlocks = 120 // ~1.28 s
        var sampleIdx = 0
        var peakAfterSwitch = 0f

        for (b in 0 until totalBlocks) {
            val inBuf = ByteBuffer.allocate(blockFrames * 2 * 4).order(ByteOrder.nativeOrder())
            for (f in 0 until blockFrames) {
                val t = sampleIdx.toDouble() / sampleRate
                val s = if (b < switchBlock) {
                    // Speaker A: deeper male fundamental 125 Hz + lower centroid
                    0.18 * sin(2.0 * PI * 125.0 * t) +
                        0.14 * sin(2.0 * PI * 250.0 * t) +
                        0.10 * sin(2.0 * PI * 375.0 * t) +
                        0.06 * sin(2.0 * PI * 500.0 * t)
                } else {
                    // Speaker B: brighter female fundamental 265 Hz + higher spectral centroid
                    0.12 * sin(2.0 * PI * 265.0 * t) +
                        0.13 * sin(2.0 * PI * 530.0 * t) +
                        0.12 * sin(2.0 * PI * 1060.0 * t) +
                        0.12 * sin(2.0 * PI * 2120.0 * t)
                }
                inBuf.putFloat(s.toFloat())
                inBuf.putFloat(s.toFloat())
                sampleIdx++
            }
            inBuf.flip()
            processor.queueInput(inBuf)
            val outBuf = processor.output
            outBuf.position(outBuf.limit())
            if (b in switchBlock..(switchBlock + 28)) {
                if (processor.lastSpeakerChangeScore > peakAfterSwitch) {
                    peakAfterSwitch = processor.lastSpeakerChangeScore
                }
            }
        }

        assertTrue(
            "Speaker-change detector must spike on F0/centroid speaker switch (peak=$peakAfterSwitch)",
            peakAfterSwitch > 0.30f,
        )
    }

    @Test
    fun splitImpactAttackBodyAndHighFreqVerifierRejectLowSwells() {
        val frames = (sampleRate * 1.4).toInt()
        val hitFrame = (sampleRate * 0.50).toInt()
        // Wideband percussive impact (85 Hz sub + 1200 Hz punch + 3600 Hz >2 kHz transient front)
        val impactSignal = FloatArray(frames * 2)
        for (n in 0 until frames) {
            val t = n.toDouble() / sampleRate
            val bed = 0.02 * sin(2.0 * PI * 400.0 * t)
            val hit = if (n >= hitFrame) {
                val dt = (n - hitFrame).toDouble() / sampleRate
                val subEnv = kotlin.math.exp(-dt / 0.065)
                val hfEnv = kotlin.math.exp(-dt / 0.014)
                0.24 * subEnv * sin(2.0 * PI * 85.0 * t) +
                    0.14 * hfEnv * sin(2.0 * PI * 1200.0 * t) +
                    0.14 * hfEnv * sin(2.0 * PI * 3600.0 * t)
            } else {
                0.0
            }
            impactSignal[n * 2] = (bed + hit).toFloat()
            impactSignal[n * 2 + 1] = (bed + hit).toFloat()
        }

        val base = AuraNativeDspProcessor.DspConfig(
            enabled = true,
            calMode = AuraCalMode.NEXT,
            punch = 0.90f,
            bass = 0.70f,
            reliefStrong = true,
            abMatchEnabled = false,
            tabS8UltraCalEnabled = false,
            isExternalOutput = false,
        )
        val shortBody = runProcessorFloat(base.copy(impactAttackMs = 3.5f, impactBodyMs = 40f), impactSignal)
        val longBody = runProcessorFloat(base.copy(impactAttackMs = 3.5f, impactBodyMs = 120f), impactSignal)
        val slowAttack = runProcessorFloat(base.copy(impactAttackMs = 10.0f, impactBodyMs = 75f), impactSignal)
        val fastAttack = runProcessorFloat(base.copy(impactAttackMs = 3.0f, impactBodyMs = 75f), impactSignal)

        val nextLat = 96
        val tailStart = hitFrame + nextLat + (sampleRate * 0.045).toInt()
        val tailEnd = hitFrame + nextLat + (sampleRate * 0.115).toInt()
        val shortTailDb = rmsDb(shortBody, tailStart, tailEnd)
        val longTailDb = rmsDb(longBody, tailStart, tailEnd)
        assertTrue(
            "Longer impactBodyMs (120 ms) must sustain fuller impact tail than 40 ms (long=$longTailDb dB vs short=$shortTailDb dB)",
            longTailDb > shortTailDb + 0.10,
        )

        val attackStart = hitFrame + nextLat
        val attackEnd = hitFrame + nextLat + (sampleRate * 0.025).toInt()
        var attackDiff = 0.0
        for (n in attackStart until attackEnd) {
            val d = abs(fastAttack[n * 2] - slowAttack[n * 2]).toDouble()
            if (d > attackDiff) attackDiff = d
        }
        assertTrue(
            "Distinct impactAttackMs (3 ms vs 10 ms) must shape transient front measurably (diff=$attackDiff)",
            attackDiff > 0.002,
        )

        // Pure low-frequency swell (72 Hz ramping smoothly over 260 ms, ZERO >2 kHz front)
        val swellSignal = FloatArray(frames * 2)
        for (n in 0 until frames) {
            val t = n.toDouble() / sampleRate
            val env = when {
                t < 0.35 -> 0.03
                t < 0.65 -> 0.03 + 0.25 * ((t - 0.35) / 0.30)
                t < 0.90 -> 0.28
                else -> 0.28 * kotlin.math.exp(-(t - 0.90) / 0.12)
            }
            val s = (env * sin(2.0 * PI * 72.0 * t)).toFloat()
            swellSignal[n * 2] = s
            swellSignal[n * 2 + 1] = s
        }
        val swellCalm = runProcessorFloat(base.copy(punch = 0.0f, reliefStrong = false), swellSignal)
        val swellPunch = runProcessorFloat(base.copy(punch = 0.95f, reliefStrong = true), swellSignal)
        val swellWindowStart = (sampleRate * 0.50).toInt()
        val swellWindowEnd = (sampleRate * 0.85).toInt()
        val swellDeltaDb = rmsDb(swellPunch, swellWindowStart, swellWindowEnd) -
            rmsDb(swellCalm, swellWindowStart, swellWindowEnd)
        assertTrue(
            "Pure low-frequency swell without >2 kHz transient front must be rejected by impact verifier (delta=$swellDeltaDb dB)",
            swellDeltaDb < 0.6,
        )
    }

    @Test
    fun cpuBudgetGuardDegradesProgressivelyWithoutClickAndDeviceProfilesDiffer() {
        val processor = AuraNativeDspProcessor()
        val base = AuraNativeDspProcessor.DspConfig(
            enabled = true,
            calMode = AuraCalMode.NEXT,
            space = com.example.data.AuraSpaceMode.AURA,
            immersion = 0.80f,
            room = 0.70f,
            abMatchEnabled = false,
            tabS8UltraCalEnabled = true,
            isExternalOutput = false,
        )
        processor.updateConfig(base)
        processor.configure(AudioProcessor.AudioFormat(sampleRate, 2, C.ENCODING_PCM_FLOAT))
        processor.flush()

        val blockFrames = 512
        var prevL = 0f
        var prevR = 0f
        var maxStep = 0.0
        var highestTier = 0
        var sampleIdx = 0

        // Overload phase (> 70% CPU budget): must climb progressively through tiers 1 -> 2 -> 3
        processor.setSimulatedCpuLoadRatioForTest(0.86)
        for (b in 0 until 75) {
            val inBuf = ByteBuffer.allocate(blockFrames * 2 * 4).order(ByteOrder.nativeOrder())
            for (f in 0 until blockFrames) {
                val t = sampleIdx.toDouble() / sampleRate
                val m = 0.16 * sin(2.0 * PI * 320.0 * t)
                val sd = 0.12 * sin(2.0 * PI * 1150.0 * t)
                inBuf.putFloat((m + sd).toFloat())
                inBuf.putFloat((m - sd).toFloat())
                sampleIdx++
            }
            inBuf.flip()
            processor.queueInput(inBuf)
            val outBuf = processor.output
            for (f in 0 until blockFrames) {
                val l = outBuf.float
                val r = outBuf.float
                assertTrue("Sample must remain finite during CPU tier shift", l.isFinite() && r.isFinite() && abs(l) <= 1.0f && abs(r) <= 1.0f)
                if (b >= 2) {
                    val step = maxOf(abs(l - prevL).toDouble(), abs(r - prevR).toDouble())
                    if (step > maxStep) maxStep = step
                }
                prevL = l; prevR = r
            }
            if (processor.lastQualityTier > highestTier) highestTier = processor.lastQualityTier
        }
        assertTrue("CPU overload >70% must degrade progressively to Tier 3 (highestTier=$highestTier)", highestTier == 3)
        assertTrue("Crossfaded CPU tier degradation must stay click-free (maxStep=$maxStep)", maxStep < 0.08)

        // Recovery phase (< 52% CPU budget): must climb back down smoothly to Tier 0
        processor.setSimulatedCpuLoadRatioForTest(0.28)
        for (b in 0 until 140) {
            val inBuf = ByteBuffer.allocate(blockFrames * 2 * 4).order(ByteOrder.nativeOrder())
            for (f in 0 until blockFrames) {
                val t = sampleIdx.toDouble() / sampleRate
                val m = 0.16 * sin(2.0 * PI * 320.0 * t)
                val sd = 0.12 * sin(2.0 * PI * 1150.0 * t)
                inBuf.putFloat((m + sd).toFloat())
                inBuf.putFloat((m - sd).toFloat())
                sampleIdx++
            }
            inBuf.flip()
            processor.queueInput(inBuf)
            val outBuf = processor.output
            outBuf.position(outBuf.limit())
        }
        assertTrue(
            "CPU guard must recover back to full quality Tier 0 once load stays below 52% (tier=${processor.lastQualityTier})",
            processor.lastQualityTier == 0,
        )

        // DeviceProfile differentiation: Tab S8 Ultra vs Generic Tablet vs Headphones
        val scene = generateComplexScene(1.2)
        val outS8u = runProcessorFloat(base.copy(deviceProfile = com.example.data.AuraDeviceProfile.TAB_S8_ULTRA), scene)
        val outGen = runProcessorFloat(base.copy(deviceProfile = com.example.data.AuraDeviceProfile.GENERIC_TABLET), scene)
        val outHp = runProcessorFloat(base.copy(deviceProfile = com.example.data.AuraDeviceProfile.HEADPHONES), scene)
        assertTrue("TAB_S8_ULTRA vs GENERIC_TABLET must apply distinct hardware calibration", maxAbsDiff(outS8u, outGen) > 0.008)
        assertTrue("TAB_S8_ULTRA vs HEADPHONES must apply distinct speaker vs headphone chains", maxAbsDiff(outS8u, outHp) > 0.015)
        assertTrue("GENERIC_TABLET vs HEADPHONES must differ cleanly", maxAbsDiff(outGen, outHp) > 0.015)
    }

    @Test
    fun userSpkHalfCalibrationAdaptsXtcAndTelemetryCsvExportsValidRows() {
        val scene = generateComplexScene(1.25)

        fun runWithSpkHalf(spkHalf: Float): Pair<FloatArray, AuraNativeDspProcessor> {
            val proc = AuraNativeDspProcessor()
            proc.setSimulatedCpuLoadRatioForTest(0.0)
            proc.updateConfig(
                AuraNativeDspProcessor.DspConfig(
                    enabled = true,
                    calMode = AuraCalMode.NEXT,
                    space = com.example.data.AuraSpaceMode.AURA,
                    immersion = 0.85f,
                    dist = 0.55f,
                    spkHalfMeters = spkHalf,
                    abMatchEnabled = false,
                    tabS8UltraCalEnabled = false,
                    isExternalOutput = false,
                )
            )
            proc.configure(AudioProcessor.AudioFormat(sampleRate, 2, C.ENCODING_PCM_FLOAT))
            proc.flush()
            val out = FloatArray(scene.size)
            var outPos = 0
            var pos = 0
            while (pos < scene.size) {
                val count = minOf(1024, scene.size - pos)
                val inBuf = ByteBuffer.allocate(count * 4).order(ByteOrder.nativeOrder())
                for (i in 0 until count) inBuf.putFloat(scene[pos + i])
                inBuf.flip()
                proc.queueInput(inBuf)
                val outBuf = proc.output
                while (outBuf.remaining() >= 4 && outPos < out.size) {
                    out[outPos++] = outBuf.float
                }
                pos += count
            }
            return out to proc
        }

        val (outNarrow, procNarrow) = runWithSpkHalf(0.11f)
        val (outWide, procWide) = runWithSpkHalf(0.21f)

        assertTrue(
            "Wider spkHalf (0.21 m) must produce longer physical XTC delay than narrow (0.11 m) (wide=${procWide.lastXtcUs} us, narrow=${procNarrow.lastXtcUs} us)",
            procWide.lastXtcUs > procNarrow.lastXtcUs + 45f,
        )
        assertTrue(
            "User spkHalf calibration must audibly adapt stereo XTC rendering",
            maxAbsDiff(outNarrow, outWide) > 0.003,
        )

        val csv = procWide.exportTelemetryCsv()
        val lines = csv.trim().lines()
        assertTrue("CSV must contain header + at least 1 telemetry row (lines=${lines.size})", lines.size >= 2)
        assertTrue(
            "CSV header must match telemetry schema (got: ${lines.first()})",
            lines.first() == com.example.player.dsp.TelemetryCsvLogger.CSV_HEADER,
        )
        val firstRowCols = lines[1].split(",")
        assertTrue("CSV data row must have 15 columns (got ${firstRowCols.size})", firstRowCols.size == 15)
        assertTrue("CSV timestamp_ms must be numeric", firstRowCols[0].toLongOrNull() != null)
        assertTrue("CSV quality_tier must be numeric", firstRowCols[14].toIntOrNull() != null)
    }

    @Test
    fun strictAbReferenceMatchesExactLatencyAlignedInputWithZeroNonlinearity() {
        val processor = AuraNativeDspProcessor()
        val cfgStrict = AuraNativeDspProcessor.DspConfig(
            enabled = true,
            calMode = AuraCalMode.NEXT,
            space = com.example.data.AuraSpaceMode.AURA,
            immersion = 1.0f,
            bass = 0.90f,
            voice = 0.85f,
            punch = 0.90f,
            abMatchEnabled = true,
            tabS8UltraCalEnabled = true,
            strictAbReference = true,
        )
        val cfgProcessed = cfgStrict.copy(strictAbReference = false)

        processor.updateConfig(cfgStrict)
        processor.configure(AudioProcessor.AudioFormat(sampleRate, 2, C.ENCODING_PCM_FLOAT))
        processor.flush()

        val blockFrames = 512
        val totalBlocks = 40 // ~426 ms
        val totalFrames = blockFrames * totalBlocks
        val inputL = FloatArray(totalFrames)
        val inputR = FloatArray(totalFrames)
        val outL = FloatArray(totalFrames)
        val outR = FloatArray(totalFrames)

        var outIdx = 0
        var sampleCounter = 0
        val toggleOffBlock = 16
        val toggleOnBlock = 28

        for (b in 0 until totalBlocks) {
            if (b == toggleOffBlock) processor.updateConfig(cfgProcessed)
            if (b == toggleOnBlock) processor.updateConfig(cfgStrict)
            val inBuf = ByteBuffer.allocate(blockFrames * 2 * 4).order(ByteOrder.nativeOrder())
            for (f in 0 until blockFrames) {
                val t = sampleCounter.toDouble() / sampleRate
                // Complex stereo signal with sub + speech + high harmonics
                val l = (0.28 * sin(2.0 * PI * 75.0 * t) + 0.22 * sin(2.0 * PI * 1150.0 * t) + 0.14 * cos(2.0 * PI * 5400.0 * t)).toFloat()
                val r = (0.28 * sin(2.0 * PI * 75.0 * t) + 0.22 * sin(2.0 * PI * 1150.0 * t) - 0.14 * cos(2.0 * PI * 5400.0 * t)).toFloat()
                inputL[sampleCounter] = l
                inputR[sampleCounter] = r
                inBuf.putFloat(l)
                inBuf.putFloat(r)
                sampleCounter++
            }
            inBuf.flip()
            processor.queueInput(inBuf)
            val outBuf = processor.output
            while (outBuf.remaining() >= 8 && outIdx < totalFrames) {
                outL[outIdx] = outBuf.float
                outR[outIdx] = outBuf.float
                outIdx++
            }
        }

        val latency = processor.totalLatencySamples
        assertTrue(
            "Aura Next latency must equal pure-sidechain 1.50 ms lookahead (72 samples) (got $latency)",
            latency == 72,
        )

        // 1. Settled Strict Reference window (after flush fade-in + latency, before toggleOff) must match exact delayed input to < -80 dB
        val checkStart = latency + 600
        val checkEnd = toggleOffBlock * blockFrames - 16
        var maxResidual = 0.0
        for (n in checkStart until checkEnd) {
            val errL = abs(outL[n].toDouble() - inputL[n - latency].toDouble())
            val errR = abs(outR[n].toDouble() - inputR[n - latency].toDouble())
            if (errL > maxResidual) maxResidual = errL
            if (errR > maxResidual) maxResidual = errR
        }
        assertTrue(
            "Strict A/B Reference must match raw input delayed by exact $latency samples to < 1e-4 (-80 dB) (maxResidual=$maxResidual)",
            maxResidual < 1e-4,
        )

        // 2. Settled re-enabled Strict Reference at end of run must also return to exact < -80 dB match
        val recheckStart = (toggleOnBlock + 7) * blockFrames
        var maxResidualEnd = 0.0
        for (n in recheckStart until totalFrames) {
            val errL = abs(outL[n].toDouble() - inputL[n - latency].toDouble())
            val errR = abs(outR[n].toDouble() - inputR[n - latency].toDouble())
            if (errL > maxResidualEnd) maxResidualEnd = errL
            if (errR > maxResidualEnd) maxResidualEnd = errR
        }
        assertTrue(
            "Re-engaged Strict A/B Reference must settle back to exact latency-aligned dry input (maxResidualEnd=$maxResidualEnd)",
            maxResidualEnd < 1e-4,
        )

        // 3. Switching into/out of Strict A/B Reference must crossfade without hard clicks
        var maxStepAroundToggle = 0.0
        val w1 = (toggleOffBlock * blockFrames - 64)..(toggleOffBlock * blockFrames + 1024)
        val w2 = (toggleOnBlock * blockFrames - 64)..(toggleOnBlock * blockFrames + 1024)
        for (n in 1 until totalFrames) {
            if (n in w1 || n in w2) {
                val step = maxOf(abs(outL[n] - outL[n - 1]).toDouble(), abs(outR[n] - outR[n - 1]).toDouble())
                if (step > maxStepAroundToggle) maxStepAroundToggle = step
            }
        }
        assertTrue(
            "Live toggling Strict A/B Reference must stay smooth without hard click (maxStep=$maxStepAroundToggle)",
            maxStepAroundToggle < 0.25,
        )
    }

    @Test
    fun v66VocalChestSpanMatchesInitialFilterAcrossControlRateTick() {
        val processor = AuraNativeDspProcessor()
        val voice = 0.75f
        processor.updateConfig(
            AuraNativeDspProcessor.DspConfig(
                enabled = true,
                calMode = AuraCalMode.V66,
                voice = voice,
                abMatchEnabled = false,
            )
        )
        processor.configure(AudioProcessor.AudioFormat(sampleRate, 2, C.ENCODING_PCM_FLOAT))
        processor.flush()

        // Drive a pure 175 Hz chest-band tone through 2048 samples and compare settled gain
        // before/around the first control-rate tick vs steady state (must match to < 0.01 dB, zero +0.5 dB jump)
        val frames = 4096
        val inBuf = ByteBuffer.allocate(frames * 2 * 4).order(ByteOrder.nativeOrder())
        for (n in 0 until frames) {
            val s = (0.20 * sin(2.0 * PI * 175.0 * n / sampleRate)).toFloat()
            inBuf.putFloat(s)
            inBuf.putFloat(s)
        }
        inBuf.flip()
        processor.queueInput(inBuf)
        val outBuf = processor.output
        val out = FloatArray(frames * 2)
        for (i in out.indices) out[i] = outBuf.float

        // Compare independently against a VocalPlane whose recomputeFilters was called in V66 mode without updateControlRate
        val refVocal = com.example.player.dsp.VocalPlane().apply {
            prepare(sampleRate.toDouble())
            recomputeFilters(
                calMode = AuraCalMode.V66,
                look = com.example.player.dsp.LookSpec.NEUTRAL,
                voiceNorm = voice.toDouble(),
                effSigh = 0.78,
            )
        }
        val ctrlVocal = com.example.player.dsp.VocalPlane().apply {
            prepare(sampleRate.toDouble())
            recomputeFilters(
                calMode = AuraCalMode.V66,
                look = com.example.player.dsp.LookSpec.NEUTRAL,
                voiceNorm = voice.toDouble(),
                effSigh = 0.78,
            )
        }
        val expectedSpan = com.example.player.dsp.VocalPlane.chestSpanDb(voice.toDouble(), isV66 = true)
        org.junit.Assert.assertEquals(
            (1.0 + 2.0 * voice.toDouble()) * 0.72 * 0.75,
            expectedSpan,
            1e-12,
        )
        val frameCtrl = com.example.player.dsp.DspFrame().apply {
            calMode = AuraCalMode.V66
            isV66 = true
            isNextOrCustom = false
            voiceNorm = voice.toDouble()
            voiceChestSpanDb = expectedSpan
            midGainSm = 1.0
        }
        ctrlVocal.updateControlRate(frameCtrl)

        var maxDiff = 0.0
        for (n in 0 until 1024) {
            val s = 0.25 * sin(2.0 * PI * 175.0 * n / sampleRate)
            val f1 = com.example.player.dsp.DspFrame().apply { mid = s; side = 0.0; midGainSm = 1.0 }
            refVocal.process(f1)
            frameCtrl.mid = s; frameCtrl.side = 0.0
            ctrlVocal.process(frameCtrl)
            val diff = abs(f1.midOut - frameCtrl.midOut)
            if (diff > maxDiff) maxDiff = diff
        }
        assertTrue(
            "V66 VocalPlane 175 Hz chest response must stay identical before and after updateControlRate (maxDiff=$maxDiff)",
            maxDiff < 1e-12,
        )
    }

    @Test
    fun sidePlaneSlewConvergesAcrossMultipleBlocksInDspChain() {
        val chain = com.example.player.dsp.DspChain()
        chain.prepare(sampleRate.toDouble())

        // Start with heightSound = false, immersion = 0.0 -> curDomeAirDb = 0.0
        chain.ensureFilters(
            calMode = AuraCalMode.NEXT,
            look = com.example.data.AuraSoundLook.NONE,
            space = com.example.data.AuraSpaceMode.AURA,
            voice = 0.60f,
            immersion = 0.0f,
            heightSound = false,
            calSighDetail = 1.0f,
            calAmbClarity = 1.0f,
            deviceProfile = com.example.player.dsp.DeviceProfileSpec.TAB_S8_ULTRA,
        )
        org.junit.Assert.assertEquals(0.0, chain.sidePlane.curDomeAirDb, 1e-6)

        // Jump to heightSound = true, immersion = 1.0 -> target domeAirDb = (1.0 + 1.6) * 1.12 = 2.912 dB (> 1.2 dB step)
        val targetDomeDb = (1.0 + 1.6 * 1.0) * 1.12
        chain.ensureFilters(
            calMode = AuraCalMode.NEXT,
            look = com.example.data.AuraSoundLook.NONE,
            space = com.example.data.AuraSpaceMode.AURA,
            voice = 0.60f,
            immersion = 1.0f,
            heightSound = true,
            calSighDetail = 1.0f,
            calAmbClarity = 1.0f,
            deviceProfile = com.example.player.dsp.DeviceProfileSpec.TAB_S8_ULTRA,
        )
        assertTrue("First step must slew by 1.2 dB and set hasPendingSlew=true", chain.sidePlane.hasPendingSlew)
        org.junit.Assert.assertEquals(1.2, chain.sidePlane.curDomeAirDb, 1e-6)

        // Subsequent ensureFilters calls with IDENTICAL parameters must continue slewing until target is reached
        repeat(4) {
            chain.ensureFilters(
                calMode = AuraCalMode.NEXT,
                look = com.example.data.AuraSoundLook.NONE,
                space = com.example.data.AuraSpaceMode.AURA,
                voice = 0.60f,
                immersion = 1.0f,
                heightSound = true,
                calSighDetail = 1.0f,
                calAmbClarity = 1.0f,
                deviceProfile = com.example.player.dsp.DeviceProfileSpec.TAB_S8_ULTRA,
            )
        }
        org.junit.Assert.assertFalse("hasPendingSlew must clear once target gain is reached", chain.sidePlane.hasPendingSlew)
        org.junit.Assert.assertEquals(
            "SidePlane domeAirDb must converge to full target gain across blocks",
            targetDomeDb,
            chain.sidePlane.curDomeAirDb,
            1e-6,
        )
    }

    @Test
    fun pcm16SymmetricRoundingAndMultichannel51And71ItuDownmix() {
        val processor = AuraNativeDspProcessor()

        // 1. Symmetric rounding around zero (no -0.5 LSB truncation bias toward zero)
        val posSubLsb = 0.6f / 32767f
        val negSubLsb = -0.6f / 32767f
        org.junit.Assert.assertEquals("+0.6 LSB must round to +1", 1.toShort(), processor.floatToPcm16(posSubLsb))
        org.junit.Assert.assertEquals("-0.6 LSB must round symmetrically to -1", (-1).toShort(), processor.floatToPcm16(negSubLsb))

        // 2. 5.1 (6ch) and 7.1 (8ch) configure to 2-channel stereo output and preserve center-channel dialogue (FC)
        for (inChannels in listOf(3, 6, 8)) {
            val p = AuraNativeDspProcessor()
            p.updateConfig(
                AuraNativeDspProcessor.DspConfig(
                    enabled = true,
                    calMode = AuraCalMode.NEXT,
                    abMatchEnabled = false,
                )
            )
            val outFmt = p.configure(AudioProcessor.AudioFormat(sampleRate, inChannels, C.ENCODING_PCM_FLOAT))
            org.junit.Assert.assertEquals("$inChannels-channel input must output 2-channel stereo", 2, outFmt.channelCount)
            p.flush()

            // Feed 2048 frames where speech is ONLY in Center channel (channel index 2: FL=0, FR=0, FC=voice, ...)
            val frames = 2048
            val inBuf = ByteBuffer.allocate(frames * inChannels * 4).order(ByteOrder.nativeOrder())
            for (n in 0 until frames) {
                val fcVoice = (0.30 * sin(2.0 * PI * 440.0 * n / sampleRate)).toFloat()
                inBuf.putFloat(0f) // FL
                inBuf.putFloat(0f) // FR
                inBuf.putFloat(fcVoice) // FC (center dialogue)
                for (ch in 3 until inChannels) inBuf.putFloat(0f)
            }
            inBuf.flip()
            p.queueInput(inBuf)
            val outBuf = p.output
            org.junit.Assert.assertEquals(frames * 2 * 4, outBuf.remaining())

            var energyL = 0.0
            var energyR = 0.0
            for (n in 0 until frames) {
                val l = outBuf.float.toDouble()
                val r = outBuf.float.toDouble()
                if (n >= 1200) {
                    energyL += l * l
                    energyR += r * r
                }
            }
            assertTrue("$inChannels-ch center dialogue must fold down with active energy in L and R (eL=$energyL)", energyL > 0.5)
            assertTrue(
                "$inChannels-ch center dialogue must stay balanced across L and R",
                abs(10.0 * log10((energyL + 1e-12) / (energyR + 1e-12))) < 0.05,
            )
        }

        // 3. Partial-frame carry across unaligned 7.1 byte chunks (32 bytes/frame split into prime 19-byte chunks)
        val totalFrames71 = 256
        val rawBytes71 = ByteBuffer.allocate(totalFrames71 * 8 * 4).order(ByteOrder.nativeOrder())
        for (n in 0 until totalFrames71) {
            val s = (0.25 * sin(2.0 * PI * 320.0 * n / sampleRate)).toFloat()
            rawBytes71.putFloat(s)       // FL
            rawBytes71.putFloat(-s * 0.5f) // FR
            rawBytes71.putFloat(s * 0.8f)  // FC
            for (ch in 3 until 8) rawBytes71.putFloat(0f)
        }
        val fullBytes = rawBytes71.array()

        val pSplit = AuraNativeDspProcessor().apply {
            updateConfig(AuraNativeDspProcessor.DspConfig(enabled = false))
            configure(AudioProcessor.AudioFormat(sampleRate, 8, C.ENCODING_PCM_FLOAT))
            flush()
        }
        val collected = FloatArray(totalFrames71 * 2)
        var outIdx = 0
        var offset = 0
        val primeChunkSize = 53 // Not a multiple of 32 bytes (8ch * 4B)
        while (offset < fullBytes.size) {
            val len = minOf(primeChunkSize, fullBytes.size - offset)
            val chunk = ByteBuffer.wrap(fullBytes, offset, len).slice().order(ByteOrder.nativeOrder())
            pSplit.queueInput(chunk)
            val out = pSplit.output
            while (out.remaining() >= 4) {
                collected[outIdx++] = out.float
            }
            offset += len
        }
        org.junit.Assert.assertEquals(
            "All $totalFrames71 7.1 frames must be reconstructed across partial-frame byte boundaries",
            totalFrames71 * 2,
            outIdx,
        )
    }

    @Test
    fun highResPcm24And32DecodeToFloatAndLipSyncLatencyAndHeadTrackingWork() {
        // 1. 24-bit and 32-bit PCM input formats configure cleanly and output 32-bit Float
        val p24 = AuraNativeDspProcessor().apply {
            updateConfig(AuraNativeDspProcessor.DspConfig(enabled = true))
        }
        val outFmt24 = p24.configure(AudioProcessor.AudioFormat(sampleRate, 2, C.ENCODING_PCM_24BIT))
        p24.flush()
        org.junit.Assert.assertEquals(C.ENCODING_PCM_FLOAT, outFmt24.encoding)
        org.junit.Assert.assertEquals(2, outFmt24.channelCount)
        org.junit.Assert.assertEquals(1_500L, p24.activeLatencyUs)

        val frames24 = 2048
        val in24 = ByteBuffer.allocate(frames24 * 2 * 3).order(ByteOrder.nativeOrder())
        for (n in 0 until frames24) {
            val s = (sin(2.0 * PI * 440.0 * n / sampleRate) * 0.40 * 8388607.0).toInt()
            // Write 24-bit little-endian for L and R
            repeat(2) {
                in24.put((s and 0xFF).toByte())
                in24.put(((s shr 8) and 0xFF).toByte())
                in24.put(((s shr 16) and 0xFF).toByte())
            }
        }
        in24.flip()
        p24.queueInput(in24)
        val out24 = p24.output
        org.junit.Assert.assertEquals(frames24 * 2 * 4, out24.remaining())
        var energy24 = 0.0
        for (n in 0 until frames24) {
            val l = out24.float.toDouble()
            val r = out24.float.toDouble()
            assertTrue("24-bit decoded sample must be finite", l.isFinite() && r.isFinite())
            if (n >= 1200) energy24 += 0.5 * (l * l + r * r)
        }
        assertTrue("24-bit PCM input must produce active float output energy (e=$energy24)", energy24 > 1.0)

        // 2. End-of-stream drains the 1168 buffered latency frames
        p24.queueEndOfStream()
        val tailOut = p24.output
        org.junit.Assert.assertEquals(p24.totalLatencySamples * 2 * 4, tailOut.remaining())

        // 3. Bypassed processor reports 0 us active latency
        val pBypass = AuraNativeDspProcessor().apply {
            updateConfig(AuraNativeDspProcessor.DspConfig(enabled = false))
            configure(AudioProcessor.AudioFormat(sampleRate, 2, C.ENCODING_PCM_FLOAT))
            flush()
        }
        org.junit.Assert.assertEquals(0L, pBypass.activeLatencyUs)

        // 4. DspConfig.from maps headOffsetMeters from AuraSettings
        val settingsWithPose = com.example.data.AuraSettings(headOffsetMeters = 0.12f)
        val mappedCfg = AuraNativeDspProcessor.DspConfig.from(
            settings = settingsWithPose,
            isExternalOutput = false,
            isLandscape = true,
            volumeDb = -6f,
        )
        org.junit.Assert.assertEquals(0.12f, mappedCfg.headOffsetMeters, 1e-5f)
    }

    @Test
    fun caractereVoixEnrichesCenteredDialogueAcrossAllModesWithoutAlteringWideMusic() {
        val frames = (sampleRate * 1.6).toInt()
        val speechInput = FloatArray(frames * 2)
        val wideMusicInput = FloatArray(frames * 2)
        for (n in 0 until frames) {
            val t = n.toDouble() / sampleRate
            val syll = 0.25 + 0.75 * ((0.5 * (1.0 + sin(2.0 * PI * 4.0 * t))).let { it * it })
            val v = (0.09 * syll * (0.55 * sin(2.0 * PI * 175.0 * t) + 0.45 * sin(2.0 * PI * 680.0 * t) + 0.30 * sin(2.0 * PI * 2050.0 * t))).toFloat()
            speechInput[n * 2] = v
            speechInput[n * 2 + 1] = v

            val mL = (0.18 * sin(2.0 * PI * 240.0 * t) + 0.12 * sin(2.0 * PI * 880.0 * t)).toFloat()
            wideMusicInput[n * 2] = mL
            wideMusicInput[n * 2 + 1] = -mL
        }

        val start = (sampleRate * 0.4).toInt()
        for (mode in listOf(AuraCalMode.V66, AuraCalMode.CURRENT, AuraCalMode.NEXT)) {
            val baseSpeech = runProcessorFloat(
                AuraNativeDspProcessor.DspConfig(calMode = mode, calVoiceBody = 1.00f, abMatchEnabled = false),
                speechInput,
            )
            val boostSpeech = runProcessorFloat(
                AuraNativeDspProcessor.DspConfig(calMode = mode, calVoiceBody = 1.60f, abMatchEnabled = false),
                speechInput,
            )
            val speechGainDb = rmsDb(boostSpeech, start, frames) - rmsDb(baseSpeech, start, frames)
            assertTrue(
                "Caractère Voix 160% in $mode must enrich centered speech >= +0.80 dB (got $speechGainDb dB)",
                speechGainDb >= 0.80,
            )

            val baseMusic = runProcessorFloat(
                AuraNativeDspProcessor.DspConfig(calMode = mode, calVoiceBody = 1.00f, abMatchEnabled = false),
                wideMusicInput,
            )
            val boostMusic = runProcessorFloat(
                AuraNativeDspProcessor.DspConfig(calMode = mode, calVoiceBody = 1.60f, abMatchEnabled = false),
                wideMusicInput,
            )
            val musicDiff = maxAbsDiff(baseMusic, boostMusic)
            assertTrue(
                "Caractère Voix 160% in $mode must NOT alter wide stereo non-vocal music (diff=$musicDiff)",
                musicDiff < 1e-5,
            )
        }
    }

    @Test
    fun xtcCalOffsetUsShiftsNativeNextStereoProjectionAndMapsFromSettings() {
        val settings = com.example.data.AuraSettings(xtcCalOffsetUs = 24f, headOffsetMeters = -0.06f)
        val mapped = AuraNativeDspProcessor.DspConfig.from(
            settings = settings,
            isExternalOutput = false,
            isLandscape = true,
            volumeDb = -6f,
        )
        org.junit.Assert.assertEquals(24f, mapped.xtcCalOffsetUs, 1e-5f)
        org.junit.Assert.assertEquals(-0.06f, mapped.headOffsetMeters, 1e-5f)

        val wideScene = generateComplexScene(1.2)
        val zeroTrim = runProcessorFloat(
            AuraNativeDspProcessor.DspConfig(
                calMode = AuraCalMode.NEXT,
                xtcCalOffsetUs = 0f,
                tabS8UltraCalEnabled = false,
                abMatchEnabled = false,
                isExternalOutput = false,
            ),
            wideScene,
        )
        val posTrim = runProcessorFloat(
            AuraNativeDspProcessor.DspConfig(
                calMode = AuraCalMode.NEXT,
                xtcCalOffsetUs = 40f,
                tabS8UltraCalEnabled = false,
                abMatchEnabled = false,
                isExternalOutput = false,
            ),
            wideScene,
        )
        assertTrue(
            "Acoustic xtcCalOffsetUs (+40 us) must audibly adapt stereo XTC projection in Aura Next",
            maxAbsDiff(zeroTrim, posTrim) > 0.003,
        )
    }

    @Test
    fun roomAutoEqShapesSpeakersAndBypassesHeadphonesOrWhenDisabled() {
        val frames = (sampleRate * 1.2).toInt()
        val tone320 = FloatArray(frames * 2)
        for (n in 0 until frames) {
            val s = (0.28 * sin(2.0 * PI * 320.0 * n / sampleRate)).toFloat()
            tone320[n * 2] = s
            tone320[n * 2 + 1] = s
        }
        val cut320Bands = listOf(0f, -3.5f, 0f, 0f, 0f)
        val start = (sampleRate * 0.35).toInt()

        // 1. Speakers: Room Auto-EQ ON vs OFF must cut 320 Hz cleanly (~ -2.5 to -3.6 dB)
        val spkOff = runProcessorFloat(
            AuraNativeDspProcessor.DspConfig(
                calMode = AuraCalMode.NEXT,
                roomEqBandsDb = cut320Bands,
                roomEqEnabled = false,
                abMatchEnabled = false,
                tabS8UltraCalEnabled = false,
                isExternalOutput = false,
            ),
            tone320,
        )
        val spkOn = runProcessorFloat(
            AuraNativeDspProcessor.DspConfig(
                calMode = AuraCalMode.NEXT,
                roomEqBandsDb = cut320Bands,
                roomEqEnabled = true,
                abMatchEnabled = false,
                tabS8UltraCalEnabled = false,
                isExternalOutput = false,
            ),
            tone320,
        )
        val deltaDb = rmsDb(spkOn, start, frames) - rmsDb(spkOff, start, frames)
        assertTrue(
            "Room Auto-EQ -3.5 dB at 320 Hz must attenuate speakers by ~3 dB (got $deltaDb dB)",
            deltaDb in -4.2..-2.2,
        )

        // 2. Headphones: Room Auto-EQ must be 0-diff bypassed even when roomEqEnabled = true
        val hpOff = runProcessorFloat(
            AuraNativeDspProcessor.DspConfig(
                calMode = AuraCalMode.NEXT,
                roomEqBandsDb = cut320Bands,
                roomEqEnabled = false,
                abMatchEnabled = false,
                tabS8UltraCalEnabled = false,
                isExternalOutput = true,
            ),
            tone320,
        )
        val hpOn = runProcessorFloat(
            AuraNativeDspProcessor.DspConfig(
                calMode = AuraCalMode.NEXT,
                roomEqBandsDb = cut320Bands,
                roomEqEnabled = true,
                abMatchEnabled = false,
                tabS8UltraCalEnabled = false,
                isExternalOutput = true,
            ),
            tone320,
        )
        assertEquals(
            "Headphones must strictly bypass Room Auto-EQ with 0-diff",
            0.0,
            maxAbsDiff(hpOff, hpOn),
            1e-6,
        )
    }

    @Test
    fun sceneRespirationExpandsWideActionWithoutAlteringCenteredDialogueAndLivePoseMapsCleanly() {
        val frames = (sampleRate * 1.6).toInt()
        val wideAction = FloatArray(frames * 2)
        val monoVoice = FloatArray(frames * 2)
        for (n in 0 until frames) {
            val t = n.toDouble() / sampleRate
            // Wide stereo action/orchestral cue
            val sL = 0.16 * sin(2.0 * PI * 420.0 * t) + 0.14 * sin(2.0 * PI * 1350.0 * t)
            val sR = -0.16 * sin(2.0 * PI * 420.0 * t) - 0.12 * sin(2.0 * PI * 1350.0 * t)
            val mid = 0.08 * sin(2.0 * PI * 180.0 * t)
            wideAction[n * 2] = (mid + sL).toFloat()
            wideAction[n * 2 + 1] = (mid + sR).toFloat()

            // Pure centered mono dialogue
            val syll = 0.25 + 0.75 * ((0.5 * (1.0 + sin(2.0 * PI * 4.0 * t))).let { it * it })
            val v = (0.14 * syll * (0.55 * sin(2.0 * PI * 175.0 * t) + 0.45 * sin(2.0 * PI * 920.0 * t) + 0.30 * sin(2.0 * PI * 2100.0 * t))).toFloat()
            monoVoice[n * 2] = v
            monoVoice[n * 2 + 1] = v
        }

        val start = (sampleRate * 0.5).toInt()
        fun sideRms(buf: FloatArray): Double {
            var sum = 0.0
            for (n in start until frames) {
                val s = 0.5 * (buf[n * 2] - buf[n * 2 + 1])
                sum += s * s
            }
            return sqrt(sum / (frames - start).coerceAtLeast(1))
        }

        val offOut = runProcessorFloat(
            AuraNativeDspProcessor.DspConfig(
                calMode = AuraCalMode.NEXT,
                sceneRespiration = com.example.data.AuraSceneRespiration.OFF,
                abMatchEnabled = false,
                tabS8UltraCalEnabled = false,
            ),
            wideAction,
        )
        val natOut = runProcessorFloat(
            AuraNativeDspProcessor.DspConfig(
                calMode = AuraCalMode.NEXT,
                sceneRespiration = com.example.data.AuraSceneRespiration.NATURAL,
                abMatchEnabled = false,
                tabS8UltraCalEnabled = false,
            ),
            wideAction,
        )
        val spectOut = runProcessorFloat(
            AuraNativeDspProcessor.DspConfig(
                calMode = AuraCalMode.NEXT,
                sceneRespiration = com.example.data.AuraSceneRespiration.SPECTACULAR,
                abMatchEnabled = false,
                tabS8UltraCalEnabled = false,
            ),
            wideAction,
        )
        val wOff = sideRms(offOut)
        val wNat = sideRms(natOut)
        val wSpect = sideRms(spectOut)
        assertTrue(
            "Scene Respiration must progressively expand wide action stage (OFF=$wOff < NAT=$wNat < SPECT=$wSpect)",
            wSpect > wNat && wNat > wOff * 1.03,
        )

        // Centered dialogue level must remain rock-solid across OFF vs SPECTACULAR (< 0.15 dB delta)
        val vOff = runProcessorFloat(
            AuraNativeDspProcessor.DspConfig(
                calMode = AuraCalMode.NEXT,
                sceneRespiration = com.example.data.AuraSceneRespiration.OFF,
                abMatchEnabled = false,
                tabS8UltraCalEnabled = false,
            ),
            monoVoice,
        )
        val vSpect = runProcessorFloat(
            AuraNativeDspProcessor.DspConfig(
                calMode = AuraCalMode.NEXT,
                sceneRespiration = com.example.data.AuraSceneRespiration.SPECTACULAR,
                abMatchEnabled = false,
                tabS8UltraCalEnabled = false,
            ),
            monoVoice,
        )
        val vocDeltaDb = abs(rmsDb(vSpect, start, frames) - rmsDb(vOff, start, frames))
        assertTrue("Centered dialogue level must stay rock-solid across Respiration modes (delta=$vocDeltaDb dB)", vocDeltaDb < 0.15)

        // LiveHeadPose overrides dist & headOffset ONLY when enabled on speakers
        val sEnabled = com.example.data.AuraSettings(dist = 0.55f, headOffsetMeters = 0f, liveHeadTrackingEnabled = true)
        val livePose = com.example.data.LiveHeadPose(xMeters = 0.11f, distMeters = 0.48f, active = true)
        val mappedSpk = AuraNativeDspProcessor.DspConfig.from(sEnabled, isExternalOutput = false, isLandscape = true, volumeDb = -6f, liveHeadPose = livePose)
        val mappedHp = AuraNativeDspProcessor.DspConfig.from(sEnabled, isExternalOutput = true, isLandscape = true, volumeDb = -6f, liveHeadPose = livePose)
        org.junit.Assert.assertEquals(0.11f, mappedSpk.headOffsetMeters, 1e-5f)
        org.junit.Assert.assertEquals(0.48f, mappedSpk.dist, 1e-5f)
        org.junit.Assert.assertEquals(0.0f, mappedHp.headOffsetMeters, 1e-5f)
        org.junit.Assert.assertEquals(0.55f, mappedHp.dist, 1e-5f)
    }

    @Test
    fun dualBandHolographicXtcWidensLowMidAndHighPresenceOffScreenWhilePreservingVoiceAndHeadphoneBypass() {
        val frames = (sampleRate * 1.4).toInt()
        val start = (sampleRate * 0.45).toInt()

        fun makeWideTone(sideFreqHz: Double): FloatArray = FloatArray(frames * 2).apply {
            for (i in 0 until frames) {
                val t = i.toDouble() / sampleRate
                val mid = 0.05 * sin(2.0 * PI * 140.0 * t)
                val side = 0.14 * sin(2.0 * PI * sideFreqHz * t)
                this[i * 2] = (mid + side).toFloat()
                this[i * 2 + 1] = (mid - side).toFloat()
            }
        }
        fun sideRms(buf: FloatArray): Double {
            var acc = 0.0
            for (i in start until frames) {
                val s = 0.5 * (buf[i * 2].toDouble() - buf[i * 2 + 1].toDouble())
                acc += s * s
            }
            return sqrt(acc / (frames - start))
        }
        fun lrRatio(buf: FloatArray): Double {
            var eL = 0.0
            var eR = 0.0
            for (i in start until frames) {
                val l = buf[i * 2].toDouble()
                val r = buf[i * 2 + 1].toDouble()
                eL += l * l
                eR += r * r
            }
            return sqrt(eR / (eL + 1e-18))
        }

        val lowMidWide = makeWideTone(420.0)
        val hiPresWide = makeWideTone(3200.0)

        val cfgV66 = AuraNativeDspProcessor.DspConfig(
            calMode = AuraCalMode.V66,
            immersion = 0.80f,
            sceneRespiration = com.example.data.AuraSceneRespiration.OFF,
            abMatchEnabled = false,
            tabS8UltraCalEnabled = false,
            isExternalOutput = false,
            isLandscape = true,
        )
        val cfgNext = AuraNativeDspProcessor.DspConfig(
            calMode = AuraCalMode.NEXT,
            immersion = 0.80f,
            sceneRespiration = com.example.data.AuraSceneRespiration.OFF,
            abMatchEnabled = false,
            tabS8UltraCalEnabled = false,
            isExternalOutput = false,
            isLandscape = true,
        )

        val loV66 = sideRms(runProcessorFloat(cfgV66, lowMidWide))
        val loNext = sideRms(runProcessorFloat(cfgNext, lowMidWide))
        assertTrue(
            "Dual-Band XTC must widen low-mid (420 Hz) off-screen stage in Aura Next vs v66 (next=$loNext, v66=$loV66)",
            loNext > loV66 * 1.18,
        )

        val hiV66 = sideRms(runProcessorFloat(cfgV66, hiPresWide))
        val hiNext = sideRms(runProcessorFloat(cfgNext, hiPresWide))
        assertTrue(
            "Dual-Band XTC must widen high-mid/presence (3.2 kHz) off-screen stage in Aura Next vs v66 (next=$hiNext, v66=$hiV66)",
            hiNext > hiV66 * 1.18,
        )

        // Frequency-dependent head-shadow ITD + ILD: off-center head (+14 cm) creates stronger L/R asymmetry at 3.2 kHz than 420 Hz
        val cfgHeadRight = cfgNext.copy(headOffsetMeters = 0.14f)
        val asymLo = abs(lrRatio(runProcessorFloat(cfgHeadRight, lowMidWide)) - 1.0)
        val asymHi = abs(lrRatio(runProcessorFloat(cfgHeadRight, hiPresWide)) - 1.0)
        assertTrue(
            "Off-center head (+14 cm) must apply stronger head-shadow asymmetry at 3.2 kHz ($asymHi) than 420 Hz ($asymLo)",
            asymHi > asymLo * 1.5 && asymHi > 0.05,
        )

        // Headphones must 0-diff bypass Dual-Band XTC regardless of headOffsetMeters
        val hpCenter = runProcessorFloat(cfgNext.copy(isExternalOutput = true, headOffsetMeters = 0.0f), hiPresWide)
        val hpMoved = runProcessorFloat(cfgNext.copy(isExternalOutput = true, headOffsetMeters = 0.14f), hiPresWide)
        assertArrayEquals("Headphones must strictly 0-diff bypass Dual-Band XTC", hpCenter, hpMoved, 0f)
    }

    @Test
    fun fullSpectrumSpeakerRefinementsPreserveVocalDynamicsAndTameFatigue() {
        val frames = (sampleRate * 1.6).toInt()
        val start = (sampleRate * 0.55).toInt()

        // 1) Zero vocal dynamic compression: whisper (-28 dBFS) vs shout (-8 dBFS) must preserve 20.0 dB ratio (±0.5 dB)
        fun makeCenteredVoice(amp: Double): FloatArray = FloatArray(frames * 2).apply {
            for (i in 0 until frames) {
                val t = i.toDouble() / sampleRate
                val s = amp * (
                    0.50 * sin(2.0 * PI * 210.0 * t) +
                        0.38 * sin(2.0 * PI * 420.0 * t) +
                        0.32 * sin(2.0 * PI * 1150.0 * t) +
                        0.22 * sin(2.0 * PI * 2400.0 * t) +
                        0.12 * sin(2.0 * PI * 9200.0 * t)
                    )
                this[i * 2] = s.toFloat()
                this[i * 2 + 1] = s.toFloat()
            }
        }
        val cfgNextSpk = AuraNativeDspProcessor.DspConfig(
            calMode = AuraCalMode.NEXT,
            immersion = 0.75f,
            voice = 0.60f,
            bass = 0.55f,
            abMatchEnabled = false,
            tabS8UltraCalEnabled = false,
            isExternalOutput = false,
            isLandscape = true,
        )
        val whisperIn = makeCenteredVoice(0.032) // ~ -28 dBFS
        val shoutIn = makeCenteredVoice(0.320)   // exactly +20 dB louder (~ -8 dBFS)
        val whisperOut = runProcessorFloat(cfgNextSpk, whisperIn)
        val shoutOut = runProcessorFloat(cfgNextSpk, shoutIn)
        val inRatioDb = rmsDb(shoutIn, start, frames) - rmsDb(whisperIn, start, frames)
        val outRatioDb = rmsDb(shoutOut, start, frames) - rmsDb(whisperOut, start, frames)
        assertTrue(
            "Centered vocal dynamics must NEVER be compressed (inRatio=$inRatioDb dB, outRatio=$outRatioDb dB)",
            abs(outRatioDb - inRatioDb) < 0.5,
        )

        // Centered mono voice must stay strictly symmetric L == R (zero leak from lateral >1.2 kHz all-pass diffusion)
        var maxMonoAsym = 0.0
        for (i in start until frames) {
            val d = abs(whisperOut[i * 2].toDouble() - whisperOut[i * 2 + 1].toDouble())
            if (d > maxMonoAsym) maxMonoAsym = d
        }
        assertTrue(
            "Lateral phase diffusion must keep centered mono voice strictly symmetric (maxAsym=$maxMonoAsym)",
            maxMonoAsym < 1e-4,
        )

        // 2) Dynamic 3.5 kHz ear-fatigue shield: sustained loud harshness is damped relative to gentle 3.5 kHz
        val harshFrames = (sampleRate * 2.2).toInt()
        val harshStart = (sampleRate * 1.4).toInt()
        fun makeTone(freqHz: Double, amp: Double, nFrames: Int): FloatArray = FloatArray(nFrames * 2).apply {
            for (i in 0 until nFrames) {
                val s = (amp * sin(2.0 * PI * freqHz * i / sampleRate)).toFloat()
                this[i * 2] = s
                this[i * 2 + 1] = s
            }
        }
        val soft3k5 = makeTone(3500.0, 0.045, harshFrames)
        val loud3k5 = makeTone(3500.0, 0.360, harshFrames)
        val outSoft3k5 = runProcessorFloat(cfgNextSpk, soft3k5)
        val outLoud3k5 = runProcessorFloat(cfgNextSpk, loud3k5)
        val gainSoftDb = rmsDb(outSoft3k5, harshStart, harshFrames) - rmsDb(soft3k5, harshStart, harshFrames)
        val gainLoudDb = rmsDb(outLoud3k5, harshStart, harshFrames) - rmsDb(loud3k5, harshStart, harshFrames)
        assertTrue(
            "Dynamic 3.5 kHz ear-fatigue shield must attenuate sustained loud harshness vs gentle signal (softGain=$gainSoftDb dB, loudGain=$gainLoudDb dB)",
            gainLoudDb < gainSoftDb - 0.5,
        )

        // 3) Infrasonic < 55 Hz excursion guard keeps heavy 38 Hz rumble finite, bounded, and trims cone excursion
        val infra38 = makeTone(38.0, 0.48, frames)
        val outInfraSpk = runProcessorFloat(cfgNextSpk.copy(bass = 0.85f), infra38)
        for (s in outInfraSpk) {
            assertTrue("Output under heavy 38 Hz rumble must stay finite and <= 1.0", s.isFinite() && abs(s) <= 1.0f)
        }
        val outInfraV66 = runProcessorFloat(cfgNextSpk.copy(calMode = AuraCalMode.V66, bass = 0.85f), infra38)
        fun dftMidAmp(buf: FloatArray, freqHz: Double): Double {
            var c = 0.0
            var s = 0.0
            for (i in start until frames) {
                val m = 0.5 * (buf[i * 2] + buf[i * 2 + 1])
                val a = 2.0 * PI * freqHz * i / sampleRate
                c += m * cos(a)
                s += m * sin(a)
            }
            return 2.0 * sqrt(c * c + s * s) / (frames - start)
        }
        val infraFundNext = dftMidAmp(outInfraSpk, 38.0)
        val infraFundV66 = dftMidAmp(outInfraV66, 38.0)
        assertTrue(
            "Speaker <55 Hz excursion guard must trim excessive 38 Hz cone rumble in Aura Next ($infraFundNext) vs v66 ($infraFundV66)",
            infraFundNext < infraFundV66 * 0.92,
        )
    }

    @Test
    fun adaptivePhaseAlignedBassAndFreedCinemaAmbienceAndTruePeak1dBtp() {
        val frames = (sampleRate * 1.4).toInt()
        val start = (sampleRate * 0.5).toInt()

        // 1) SubBass automatic harmonic self-backoff: rich natural 122 Hz mid-bass backs off synthetic harmonics vs pure 52 Hz sub
        val subPure = com.example.player.dsp.SubBass().apply { prepare(sampleRate.toDouble()) }
        val subRich = com.example.player.dsp.SubBass().apply { prepare(sampleRate.toDouble()) }
        val fPure = com.example.player.dsp.DspFrame().apply {
            sampleRateHz = sampleRate.toDouble()
            isNextOrCustom = true
            isExternalEffective = false
            subBoostSm = 0.34
            punchScale = 0.40
        }
        val fRich = com.example.player.dsp.DspFrame().apply {
            sampleRateHz = sampleRate.toDouble()
            isNextOrCustom = true
            isExternalEffective = false
            subBoostSm = 0.34
            punchScale = 0.40
        }
        for (n in 0 until (sampleRate * 0.6).toInt()) {
            val t = n.toDouble() / sampleRate
            val pure52 = 0.24 * sin(2.0 * PI * 52.0 * t)
            val rich52And122 = 0.24 * sin(2.0 * PI * 52.0 * t) + 0.28 * sin(2.0 * PI * 122.0 * t)
            fPure.mid = pure52; fPure.sigL = pure52; fPure.sigR = pure52
            fRich.mid = rich52And122; fRich.sigL = rich52And122; fRich.sigR = rich52And122
            subPure.process(fPure)
            subRich.process(fRich)
        }
        assertTrue(
            "Pure 52 Hz sub must keep high harmonic synthesis factor (${subPure.lastHarmBackoff}) while naturally rich 122 Hz bass must back off (${subRich.lastHarmBackoff})",
            subPure.lastHarmBackoff > 0.85 && subRich.lastHarmBackoff < subPure.lastHarmBackoff - 0.18,
        )

        // 2) Phase-aligned bass reinforcement at 105 Hz adds constructively (zero phase cancellation)
        val tone105 = FloatArray(frames * 2).apply {
            for (i in 0 until frames) {
                val s = (0.20 * sin(2.0 * PI * 105.0 * i / sampleRate)).toFloat()
                this[i * 2] = s; this[i * 2 + 1] = s
            }
        }
        val cfgBase = AuraNativeDspProcessor.DspConfig(
            calMode = AuraCalMode.NEXT,
            immersion = 0.75f,
            voice = 0.55f,
            bass = 0.0f,
            abMatchEnabled = false,
            tabS8UltraCalEnabled = false,
            isExternalOutput = false,
        )
        val out105Off = runProcessorFloat(cfgBase, tone105)
        val out105On = runProcessorFloat(cfgBase.copy(bass = 0.75f), tone105)
        val db105Off = rmsDb(out105Off, start, frames)
        val db105On = rmsDb(out105On, start, frames)
        assertTrue(
            "Phase-aligned 105 Hz bass reinforcement must sum constructively without cancellation (on=$db105On dB vs off=$db105Off dB)",
            db105On > db105Off + 0.35,
        )

        // 3) Freed cinema ambience behind active dialogues: dialogue-induced Side ducking is milder at warmth (220 Hz) and air (6.5 kHz) than at 900 Hz vocal core
        val ambOnly = FloatArray(frames * 2).apply {
            for (i in 0 until frames) {
                val t = i.toDouble() / sampleRate
                val side = 0.09 * sin(2.0 * PI * 220.0 * t) +
                    0.09 * sin(2.0 * PI * 900.0 * t) +
                    0.09 * sin(2.0 * PI * 6500.0 * t)
                this[i * 2] = side.toFloat()
                this[i * 2 + 1] = (-side).toFloat()
            }
        }
        val dlgAmb = FloatArray(frames * 2).apply {
            for (i in 0 until frames) {
                val t = i.toDouble() / sampleRate
                val sBase = 0.5 * (1.0 + sin(2.0 * PI * 4.2 * t))
                val syll = 0.30 + 0.70 * sBase * sBase
                val voice = 0.24 * syll * (
                    0.50 * sin(2.0 * PI * 195.0 * t) +
                        0.40 * sin(2.0 * PI * 580.0 * t) +
                        0.32 * sin(2.0 * PI * 1420.0 * t) +
                        0.20 * sin(2.0 * PI * 2450.0 * t)
                    )
                val side = 0.09 * sin(2.0 * PI * 220.0 * t) +
                    0.09 * sin(2.0 * PI * 900.0 * t) +
                    0.09 * sin(2.0 * PI * 6500.0 * t)
                this[i * 2] = (voice + side).toFloat()
                this[i * 2 + 1] = (voice - side).toFloat()
            }
        }
        val ambCfg = cfgBase.copy(bass = 0.45f, room = 0.60f)
        val outAmbOnly = runProcessorFloat(ambCfg, ambOnly)
        val outDlgAmb = runProcessorFloat(ambCfg, dlgAmb)
        fun sideDftDb(buf: FloatArray, freqHz: Double): Double {
            var c = 0.0; var s = 0.0
            for (i in start until frames) {
                val sd = 0.5 * (buf[i * 2] - buf[i * 2 + 1])
                val a = 2.0 * PI * freqHz * i / sampleRate
                c += sd * cos(a); s += sd * sin(a)
            }
            val mag = 2.0 * sqrt(c * c + s * s) / (frames - start)
            return 20.0 * log10(mag + 1e-12)
        }
        val duck220Db = sideDftDb(outDlgAmb, 220.0) - sideDftDb(outAmbOnly, 220.0)
        val duck900Db = sideDftDb(outDlgAmb, 900.0) - sideDftDb(outAmbOnly, 900.0)
        val duck6500Db = sideDftDb(outDlgAmb, 6500.0) - sideDftDb(outAmbOnly, 6500.0)
        assertTrue(
            "Surgical vocal unmasking must duck Side warmth (220 Hz=$duck220Db dB) and air (6.5 kHz=$duck6500Db dB) less than 900 Hz vocal core ($duck900Db dB)",
            duck220Db > duck900Db + 0.35 && duck6500Db > duck900Db + 0.35,
        )

        // 4) Hot inter-sample burst through full processor stays strictly <= -0.90 dBTP
        val hotBurst = FloatArray(frames * 2).apply {
            for (i in 0 until frames) {
                val t = i.toDouble() / sampleRate
                val s = if (i in (sampleRate * 0.4).toInt() until (sampleRate * 0.7).toInt()) {
                    (0.98 * sin(2.0 * PI * (sampleRate / 4.0) * t + PI / 4.0)).toFloat()
                } else {
                    (0.08 * sin(2.0 * PI * 440.0 * t)).toFloat()
                }
                this[i * 2] = s; this[i * 2 + 1] = s
            }
        }
        val proc = AuraNativeDspProcessor()
        proc.updateConfig(cfgBase.copy(bass = 0.65f, punch = 0.75f))
        proc.configure(AudioProcessor.AudioFormat(sampleRate, 2, C.ENCODING_PCM_FLOAT))
        proc.flush()
        var pos = 0
        var maxSample = 0f
        while (pos < hotBurst.size) {
            val count = minOf(1024, hotBurst.size - pos)
            val inBuf = ByteBuffer.allocate(count * 4).order(ByteOrder.nativeOrder())
            for (i in 0 until count) inBuf.putFloat(hotBurst[pos + i])
            inBuf.flip()
            proc.queueInput(inBuf)
            val outBuf = proc.output
            while (outBuf.remaining() >= 4) {
                val v = outBuf.float
                assertTrue("Hot burst sample must remain finite", v.isFinite())
                if (abs(v) > maxSample) maxSample = abs(v)
            }
            pos += count
        }
        assertTrue(
            "Full Aura Next chain must cap hot inter-sample burst <= 0.91 peak (maxSample=$maxSample, lastTruePeakDb=${proc.lastTruePeakDb})",
            maxSample <= 0.91f && proc.lastTruePeakDb <= -0.90f,
        )
    }

    @Test
    fun musicalBassAndLateralSfxRemainFullAndSeparatedDuringDialogue() {
        val sampleRate = 48_000
        val frames = sampleRate * 2
        val start = sampleRate

        val bassSolo = FloatArray(frames * 2).apply {
            for (i in 0 until frames) {
                val t = i.toDouble() / sampleRate
                val b = (0.24 * sin(2.0 * PI * 82.0 * t)).toFloat()
                this[i * 2] = b; this[i * 2 + 1] = b
            }
        }
        val bassWithDlg = FloatArray(frames * 2).apply {
            for (i in 0 until frames) {
                val t = i.toDouble() / sampleRate
                val b = 0.24 * sin(2.0 * PI * 82.0 * t)
                val sBase = 0.5 * (1.0 + sin(2.0 * PI * 4.3 * t))
                val syll = 0.30 + 0.70 * sBase * sBase
                val v = 0.24 * syll * (
                    0.48 * sin(2.0 * PI * 200.0 * t) +
                        0.42 * sin(2.0 * PI * 620.0 * t) +
                        0.34 * sin(2.0 * PI * 1480.0 * t) +
                        0.20 * sin(2.0 * PI * 2400.0 * t)
                    )
                val mix = (b + v).toFloat()
                this[i * 2] = mix; this[i * 2 + 1] = mix
            }
        }
        val cfg = AuraNativeDspProcessor.DspConfig(
            calMode = AuraCalMode.NEXT,
            immersion = 0.75f,
            voice = 0.55f,
            bass = 0.55f,
            abMatchEnabled = false,
            tabS8UltraCalEnabled = true,
            isExternalOutput = false,
        )
        val outSolo = runProcessorFloat(cfg, bassSolo)
        val outDlg = runProcessorFloat(cfg, bassWithDlg)

        fun midDftDb(buf: FloatArray, freqHz: Double): Double {
            var c = 0.0; var s = 0.0
            for (i in start until frames) {
                val m = 0.5 * (buf[i * 2] + buf[i * 2 + 1])
                val a = 2.0 * PI * freqHz * i / sampleRate
                c += m * cos(a); s += m * sin(a)
            }
            return 20.0 * log10(2.0 * sqrt(c * c + s * s) / (frames - start) + 1e-12)
        }
        val dry82 = midDftDb(bassSolo, 82.0)
        val solo82 = midDftDb(outSolo, 82.0)
        val dlg82 = midDftDb(outDlg, 82.0)
        assertTrue(
            "Musical 82 Hz bass on Tab S8 Ultra speakers must stay reinforced even under dialogue (dry=$dry82, solo=$solo82, withDlg=$dlg82 dB)",
            solo82 > dry82 + 0.5 && dlg82 > dry82 + 0.1 && (solo82 - dlg82) < 2.2,
        )

        // Lateral >340 Hz percussive SFX bursts remain articulated & well-separated during active centered dialogue
        val sfxWithDlg = FloatArray(frames * 2).apply {
            val period = (sampleRate * 0.25).toInt()
            for (i in 0 until frames) {
                val t = i.toDouble() / sampleRate
                val sBase = 0.5 * (1.0 + sin(2.0 * PI * 4.0 * t))
                val syll = 0.32 + 0.68 * sBase * sBase
                val v = 0.24 * syll * (
                    0.50 * sin(2.0 * PI * 210.0 * t) +
                        0.40 * sin(2.0 * PI * 640.0 * t) +
                        0.32 * sin(2.0 * PI * 1500.0 * t)
                    )
                val phase = (i % period).toDouble() / sampleRate
                val pluck = 0.14 * kotlin.math.exp(-phase / 0.012) * sin(2.0 * PI * 1850.0 * t)
                this[i * 2] = (v + pluck).toFloat()
                this[i * 2 + 1] = (v - pluck).toFloat()
            }
        }
        val outSfx = runProcessorFloat(cfg, sfxWithDlg)
        var drySideE = 0.0
        var wetSideE = 0.0
        var maxPeak = 0f
        for (i in start until frames) {
            val ds = 0.5 * (sfxWithDlg[i * 2] - sfxWithDlg[i * 2 + 1])
            val ws = 0.5 * (outSfx[i * 2] - outSfx[i * 2 + 1])
            drySideE += ds * ds
            wetSideE += ws * ws
            maxPeak = maxOf(maxPeak, abs(outSfx[i * 2]), abs(outSfx[i * 2 + 1]))
        }
        val sideDb = 10.0 * log10((wetSideE + 1e-12) / (drySideE + 1e-12))
        assertTrue(
            "Lateral percussive SFX must stay articulated during dialogue without clipping (sideDb=$sideDb, maxPeak=$maxPeak)",
            sideDb > -2.5 && maxPeak <= 0.91f,
        )
    }

    @Test
    fun softDialogueInWideSubBedStaysForwardWithoutFalseTriggeringMusic() {
        val frames = sampleRate * 2
        val start = sampleRate

        val softMix = FloatArray(frames * 2).apply {
            for (i in 0 until frames) {
                val t = i.toDouble() / sampleRate
                val sBase = 0.5 * (1.0 + sin(2.0 * PI * 3.8 * t))
                val syll = 0.25 + 0.75 * sBase * sBase
                val voc = 0.042 * syll * (
                    0.45 * sin(2.0 * PI * 210.0 * t) +
                        0.65 * sin(2.0 * PI * 520.0 * t) +
                        0.55 * sin(2.0 * PI * 1450.0 * t) +
                        0.35 * sin(2.0 * PI * 2650.0 * t)
                    )
                val side = 0.16 * sin(2.0 * PI * 360.0 * t) +
                    0.12 * sin(2.0 * PI * 1100.0 * t) +
                    0.09 * sin(2.0 * PI * 2200.0 * t)
                val sub = 0.28 * sin(2.0 * PI * 72.0 * t)
                this[i * 2] = (voc + sub + side).toFloat()
                this[i * 2 + 1] = (voc + sub - side).toFloat()
            }
        }
        val antiPhaseMusic = FloatArray(frames * 2).apply {
            for (i in 0 until frames) {
                val t = i.toDouble() / sampleRate
                val s = 0.26 * sin(2.0 * PI * 240.0 * t) + 0.18 * sin(2.0 * PI * 880.0 * t)
                this[i * 2] = s.toFloat()
                this[i * 2 + 1] = (-s).toFloat()
            }
        }

        val cfg = AuraNativeDspProcessor.DspConfig(
            calMode = AuraCalMode.NEXT,
            look = com.example.data.AuraSoundLook.EMOTION,
            immersion = 0.75f,
            voice = 0.60f,
            bass = 0.55f,
            tabS8UltraCalEnabled = true,
            isExternalOutput = false,
        )

        val procDlg = AuraNativeDspProcessor().apply {
            setSimulatedCpuLoadRatioForTest(0.0)
            updateConfig(cfg)
            configure(AudioProcessor.AudioFormat(sampleRate, 2, C.ENCODING_PCM_FLOAT))
            flush()
        }
        val outSoft = FloatArray(softMix.size)
        var pos = 0
        var outIdx = 0
        while (pos < softMix.size) {
            val cnt = minOf(1024, softMix.size - pos)
            val ib = ByteBuffer.allocate(cnt * 4).order(ByteOrder.nativeOrder())
            for (k in 0 until cnt) ib.putFloat(softMix[pos + k])
            ib.flip()
            procDlg.queueInput(ib)
            val ob = procDlg.output
            while (ob.remaining() >= 4 && outIdx < outSoft.size) outSoft[outIdx++] = ob.float
            pos += cnt
        }

        fun midRms(buf: FloatArray): Double {
            var e = 0.0
            for (i in start until frames) {
                val m = 0.5 * (buf[i * 2] + buf[i * 2 + 1])
                // Simple >400 Hz diff approx via sample-to-sample focus isn't needed; subtract sub via DFT
                e += m * m
            }
            return e
        }
        fun midDftAmp(buf: FloatArray, freqHz: Double): Double {
            var c = 0.0; var s = 0.0
            for (i in start until frames) {
                val m = 0.5 * (buf[i * 2] + buf[i * 2 + 1])
                val a = 2.0 * PI * freqHz * i / sampleRate
                c += m * cos(a); s += m * sin(a)
            }
            return 2.0 * sqrt(c * c + s * s) / (frames - start)
        }
        val vocGainDb = 20.0 * log10(
            (midDftAmp(outSoft, 1450.0) + midDftAmp(outSoft, 2650.0) + 1e-12) /
                (midDftAmp(softMix, 1450.0) + midDftAmp(softMix, 2650.0) + 1e-12),
        )
        assertTrue(
            "Soft speech in wide+sub bed must remain detected & projected forward (lastVocGate=${procDlg.lastVocGate}, vocGainDb=$vocGainDb)",
            procDlg.lastVocGate > 0.25 && vocGainDb > -0.5,
        )

        val procWide = AuraNativeDspProcessor().apply {
            setSimulatedCpuLoadRatioForTest(0.0)
            updateConfig(cfg)
            configure(AudioProcessor.AudioFormat(sampleRate, 2, C.ENCODING_PCM_FLOAT))
            flush()
        }
        pos = 0
        while (pos < antiPhaseMusic.size) {
            val cnt = minOf(1024, antiPhaseMusic.size - pos)
            val ib = ByteBuffer.allocate(cnt * 4).order(ByteOrder.nativeOrder())
            for (k in 0 until cnt) ib.putFloat(antiPhaseMusic[pos + k])
            ib.flip()
            procWide.queueInput(ib)
            val ob = procWide.output
            while (ob.remaining() >= 4) ob.float
            pos += cnt
        }
        assertTrue(
            "Pure anti-phase wide stereo music must NOT trigger vocal gating (lastVocGate=${procWide.lastVocGate})",
            procWide.lastVocGate < 0.05 && midRms(antiPhaseMusic) < 1e-6,
        )
    }

    @Test
    fun hotCustomEmotionMixStaysLowDistortionUnder1dBtp() {
        val frames = sampleRate * 2
        val start = sampleRate
        val hotStereo = FloatArray(frames * 2).apply {
            for (i in 0 until frames) {
                val t = i.toDouble() / sampleRate
                val m = 0.46 * sin(2.0 * PI * 440.0 * t) + 0.12 * sin(2.0 * PI * 70.0 * t)
                val s = 0.34 * sin(2.0 * PI * 630.0 * t)
                this[i * 2] = (m + s).toFloat()
                this[i * 2 + 1] = (m - s).toFloat()
            }
        }

        val cfg = AuraNativeDspProcessor.DspConfig(
            calMode = AuraCalMode.CUSTOM,
            look = com.example.data.AuraSoundLook.EMOTION,
            calVoiceBody = 1.40f,
            calSubImpact = 1.40f,
            calPlaneSep = 1.40f,
            immersion = 0.85f,
            voice = 0.70f,
            bass = 0.65f,
            tabS8UltraCalEnabled = true,
            isExternalOutput = false,
        )

        val proc = AuraNativeDspProcessor().apply {
            setSimulatedCpuLoadRatioForTest(0.0)
            updateConfig(cfg)
            configure(AudioProcessor.AudioFormat(sampleRate, 2, C.ENCODING_PCM_FLOAT))
            flush()
        }
        val out = FloatArray(hotStereo.size)
        var pos = 0
        var outIdx = 0
        var maxSample = 0f
        while (pos < hotStereo.size) {
            val cnt = minOf(1024, hotStereo.size - pos)
            val ib = ByteBuffer.allocate(cnt * 4).order(ByteOrder.nativeOrder())
            for (k in 0 until cnt) ib.putFloat(hotStereo[pos + k])
            ib.flip()
            proc.queueInput(ib)
            val ob = proc.output
            while (ob.remaining() >= 4 && outIdx < out.size) {
                val v = ob.float
                if (abs(v) > maxSample) maxSample = abs(v)
                out[outIdx++] = v
            }
            pos += cnt
        }

        fun leftDftAmp(freqHz: Double): Double {
            var c = 0.0; var s = 0.0
            for (i in start until frames) {
                val x = out[i * 2].toDouble()
                val a = 2.0 * PI * freqHz * i / sampleRate
                c += x * cos(a); s += x * sin(a)
            }
            return 2.0 * sqrt(c * c + s * s) / (frames - start)
        }
        val f1 = leftDftAmp(440.0)
        val f2 = leftDftAmp(880.0)
        val f3 = leftDftAmp(1320.0)
        val thdPct = 100.0 * sqrt(f2 * f2 + f3 * f3) / (f1 + 1e-12)
        assertTrue(
            "Hot Custom Emotion mix must remain clean without XTC/ceiling saturation (thd=$thdPct%, max=$maxSample, tpDb=${proc.lastTruePeakDb})",
            thdPct < 2.0 && maxSample <= 0.91f && proc.lastTruePeakDb <= -0.90f,
        )
    }

    @Test
    fun emotionalImpactArcPerLookImpactAndIntensityGrainPreserveInvariants() {
        // 1. Per-Look default impact timing presets: ACTION (5.0 / 90 ms) vs EMOTION (8.0 / 60 ms) vs NEUTRAL (6.0 / 75 ms)
        val actSpec = com.example.player.dsp.LookSpec.forLook(com.example.data.AuraSoundLook.ACTION)
        val emoSpec = com.example.player.dsp.LookSpec.forLook(com.example.data.AuraSoundLook.EMOTION)
        val neuSpec = com.example.player.dsp.LookSpec.forLook(com.example.data.AuraSoundLook.NONE)
        assertTrue(
            "ACTION must use tighter attack & fuller body than EMOTION (act=${actSpec.defaultImpactAttackMs}/${actSpec.defaultImpactBodyMs}, emo=${emoSpec.defaultImpactAttackMs}/${emoSpec.defaultImpactBodyMs})",
            actSpec.defaultImpactAttackMs < neuSpec.defaultImpactAttackMs &&
                actSpec.defaultImpactBodyMs > neuSpec.defaultImpactBodyMs &&
                emoSpec.defaultImpactAttackMs > neuSpec.defaultImpactAttackMs &&
                emoSpec.defaultImpactBodyMs < neuSpec.defaultImpactBodyMs,
        )

        // 2. Slow narrative scene arc (VocalPlane): quiet centered speech -> sceneIntimacy > 0; wide crescendo -> sceneCrescendo > 0; V66 -> 0.0
        val vocal = com.example.player.dsp.VocalPlane().apply {
            prepare(sampleRate.toDouble())
            recomputeFilters(AuraCalMode.NEXT, neuSpec, 0.65, 1.0)
        }
        val frame = com.example.player.dsp.DspFrame().apply {
            calMode = AuraCalMode.NEXT
            isNextOrCustom = true
            look = neuSpec
            midGainSm = 1.0
            stftHarmonicity = 0.60
            stftCoherence = 0.85
            stftVocGate = 0.85
        }
        val intFrames = sampleRate * 2
        for (n in 0 until intFrames) {
            val t = n.toDouble() / sampleRate
            frame.mid = 0.025 * (sin(2.0 * PI * 220.0 * t) + 0.7 * sin(2.0 * PI * 680.0 * t))
            frame.side = 0.001 * sin(2.0 * PI * 400.0 * t)
            vocal.process(frame)
        }
        val peakIntimacy = frame.sceneIntimacy
        assertTrue("Quiet centered dialogue must raise slow sceneIntimacy (got $peakIntimacy)", peakIntimacy > 0.15)

        // Wide orchestral crescendo without voice
        frame.stftVocGate = 0.0
        val crescFrames = sampleRate * 2
        for (n in 0 until crescFrames) {
            val t = n.toDouble() / sampleRate
            val ramp = 0.02 + 0.22 * (n.toDouble() / crescFrames)
            frame.mid = ramp * 0.45 * sin(2.0 * PI * 320.0 * t)
            frame.side = ramp * 0.85 * sin(2.0 * PI * 940.0 * t)
            vocal.process(frame)
        }
        val peakCresc = frame.sceneCrescendo
        assertTrue("Wide orchestral swell must raise slow sceneCrescendo (got $peakCresc)", peakCresc > 0.10)

        // V66 must keep sceneIntimacy and sceneCrescendo strictly 0.0
        val v66Vocal = com.example.player.dsp.VocalPlane().apply {
            prepare(sampleRate.toDouble())
            recomputeFilters(AuraCalMode.V66, neuSpec, 0.65, 0.78)
        }
        val v66Frame = com.example.player.dsp.DspFrame().apply {
            calMode = AuraCalMode.V66
            isV66 = true
            isNextOrCustom = false
            look = neuSpec
            midGainSm = 1.0
        }
        for (n in 0 until 4096) {
            val t = n.toDouble() / sampleRate
            v66Frame.mid = 0.12 * sin(2.0 * PI * 440.0 * t)
            v66Frame.side = 0.10 * sin(2.0 * PI * 720.0 * t)
            v66Vocal.process(v66Frame)
        }
        org.junit.Assert.assertEquals(0.0, v66Frame.sceneIntimacy, 1e-12)
        org.junit.Assert.assertEquals(0.0, v66Frame.sceneCrescendo, 1e-12)

        // 3. Intensity-dependent vocal grain: whisper adds proportionally more even-order warmth than loud shout,
        //    and Heritage / headphones produce strictly 0 grain delta.
        fun measure2ndHarmonicRatio(amp: Double, heritage: Boolean, external: Boolean): Double {
            val vp = com.example.player.dsp.VocalPlane().apply {
                prepare(sampleRate.toDouble())
                recomputeFilters(AuraCalMode.NEXT, neuSpec, 0.60, 1.0)
            }
            val fr = com.example.player.dsp.DspFrame().apply {
                calMode = AuraCalMode.NEXT
                isNextOrCustom = true
                isExternalEffective = external
                heritageActive = heritage
                look = neuSpec
                midGainSm = 1.0
                stftHarmonicity = 0.75
                stftCoherence = 0.90
                stftVocGate = 0.95
            }
            val total = sampleRate
            val start = sampleRate / 2
            var c1 = 0.0; var s1 = 0.0; var c2 = 0.0; var s2 = 0.0
            for (n in 0 until total) {
                val t = n.toDouble() / sampleRate
                fr.mid = amp * sin(2.0 * PI * 280.0 * t)
                fr.side = 0.0
                vp.process(fr)
                if (n >= start) {
                    val y = fr.midOut
                    val a1 = 2.0 * PI * 280.0 * n / sampleRate
                    val a2 = 2.0 * PI * 560.0 * n / sampleRate
                    c1 += y * cos(a1); s1 += y * sin(a1)
                    c2 += y * cos(a2); s2 += y * sin(a2)
                }
            }
            val f1 = sqrt(c1 * c1 + s1 * s1)
            val f2 = sqrt(c2 * c2 + s2 * s2)
            return f2 / (f1 + 1e-12)
        }

        val whisperH2 = measure2ndHarmonicRatio(amp = 0.020, heritage = false, external = false)
        val shoutH2 = measure2ndHarmonicRatio(amp = 0.240, heritage = false, external = false)
        val heritageH2 = measure2ndHarmonicRatio(amp = 0.020, heritage = true, external = false)
        val headphoneH2 = measure2ndHarmonicRatio(amp = 0.020, heritage = false, external = true)
        assertTrue(
            "Whisper grain H2 ratio ($whisperH2) must exceed loud shout H2 ratio ($shoutH2), while Heritage ($heritageH2) and headphones ($headphoneH2) stay zero",
            whisperH2 > shoutH2 * 1.35 && heritageH2 < 1e-5 && headphoneH2 < 1e-5,
        )
    }

    @Test
    fun masterBypassToggleEliminatesCombFilterNotchAt750HzAnd1250Hz() {
        for (freqHz in listOf(750.0, 1250.0)) {
            val processor = AuraNativeDspProcessor()
            val cfgOn = AuraNativeDspProcessor.DspConfig(
                enabled = true,
                calMode = AuraCalMode.NEXT,
                abMatchEnabled = false,
                tabS8UltraCalEnabled = false,
                isExternalOutput = true,
            )
            val cfgOff = cfgOn.copy(enabled = false)
            processor.updateConfig(cfgOn)
            processor.configure(AudioProcessor.AudioFormat(sampleRate, 2, C.ENCODING_PCM_FLOAT))
            processor.flush()

            val blockFrames = 512
            val totalBlocks = 50
            val out = FloatArray(totalBlocks * blockFrames * 2)
            var outIdx = 0
            var sampleCounter = 0
            val amp = 0.25
            for (b in 0 until totalBlocks) {
                if (b == 12) processor.updateConfig(cfgOff)
                if (b == 30) processor.updateConfig(cfgOn)
                val inBuf = ByteBuffer.allocate(blockFrames * 2 * 4).order(ByteOrder.nativeOrder())
                for (f in 0 until blockFrames) {
                    val s = (amp * sin(2.0 * PI * freqHz * sampleCounter / sampleRate)).toFloat()
                    inBuf.putFloat(s)
                    inBuf.putFloat(s)
                    sampleCounter++
                }
                inBuf.flip()
                processor.queueInput(inBuf)
                val outBuf = processor.output
                while (outBuf.remaining() >= 4 && outIdx < out.size) {
                    out[outIdx++] = outBuf.float
                }
            }
            // Sliding 128-sample RMS across disable & re-enable must NEVER collapse into a 2.0 ms comb-filter null
            val dryRms = amp / sqrt(2.0)
            var minWinRms = Double.POSITIVE_INFINITY
            val totalFrames = outIdx / 2
            val checkStart = 10 * blockFrames
            val checkEnd = 42 * blockFrames - 128
            for (s0 in checkStart until checkEnd step 16) {
                var sumSq = 0.0
                for (k in 0 until 128) {
                    val v = out[(s0 + k) * 2].toDouble()
                    sumSq += v * v
                }
                val rms = sqrt(sumSq / 128.0)
                if (rms < minWinRms) minWinRms = rms
            }
            assertTrue(
                "Bypass toggle at ${freqHz.toInt()} Hz must not suffer comb-filter null (minWinRms=$minWinRms vs dryRms=$dryRms)",
                minWinRms >= dryRms * 0.72,
            )
            // Settled bypass at block 26 must still be bit-exact passthrough
            val checkFrame = 26 * blockFrames + 10
            val expectedDry = (amp * sin(2.0 * PI * freqHz * checkFrame / sampleRate)).toFloat()
            assertTrue(
                "Settled bypass at ${freqHz.toInt()} Hz must reach exact passthrough",
                abs(out[checkFrame * 2] - expectedDry) < 1e-5f,
            )
        }
    }

    @Test
    fun discreteMultichannel51And71RouteFcLfeAndSurroundsCleanly() {
        for (inCh in listOf(6, 8)) {
            // 1. Isolated FC-only dialogue activates VocalPlane cleanly
            run {
                val p = AuraNativeDspProcessor()
                p.updateConfig(AuraNativeDspProcessor.DspConfig(calMode = AuraCalMode.NEXT, abMatchEnabled = false))
                p.configure(AudioProcessor.AudioFormat(sampleRate, inCh, C.ENCODING_PCM_FLOAT))
                p.flush()
                val frames = sampleRate
                val buf = ByteBuffer.allocate(frames * inCh * 4).order(ByteOrder.nativeOrder())
                for (n in 0 until frames) {
                    val t = n.toDouble() / sampleRate
                    val syl = 0.25 + 0.75 * maxOf(0.0, sin(2.0 * PI * 4.0 * t))
                    val fc = (0.28 * syl * (0.6 * sin(2.0 * PI * 210.0 * t) + 0.4 * sin(2.0 * PI * 980.0 * t))).toFloat()
                    for (c in 0 until inCh) buf.putFloat(if (c == 2) fc else 0f)
                }
                buf.flip()
                p.queueInput(buf)
                p.output
                assertTrue("$inCh-ch discrete FC must drive VocalPlane (vocGate=${p.lastVocGate})", p.lastVocGate > 0.25f)
            }

            // 2. Isolated LFE-only feeds SubBass without clipping
            run {
                val p = AuraNativeDspProcessor()
                p.updateConfig(AuraNativeDspProcessor.DspConfig(calMode = AuraCalMode.NEXT, bass = 0.75f, abMatchEnabled = false))
                p.configure(AudioProcessor.AudioFormat(sampleRate, inCh, C.ENCODING_PCM_FLOAT))
                p.flush()
                val frames = sampleRate / 2
                val buf = ByteBuffer.allocate(frames * inCh * 4).order(ByteOrder.nativeOrder())
                for (n in 0 until frames) {
                    val lfe = (0.45 * sin(2.0 * PI * 65.0 * n / sampleRate)).toFloat()
                    for (c in 0 until inCh) buf.putFloat(if (c == 3) lfe else 0f)
                }
                buf.flip()
                p.queueInput(buf)
                val out = p.output
                var peak = 0f; var eSum = 0.0
                while (out.remaining() >= 4) {
                    val v = out.float
                    if (abs(v) > peak) peak = abs(v)
                    eSum += v * v
                }
                assertTrue("$inCh-ch LFE must drive active sub-bass (eSum=$eSum) safely below ceiling (peak=$peak)", eSum > 5.0 && peak <= 0.89f)
            }

            // 3. Isolated SL-only burst drives left spatial side + delayed rear-wrap reflections
            run {
                val p = AuraNativeDspProcessor()
                p.updateConfig(AuraNativeDspProcessor.DspConfig(calMode = AuraCalMode.NEXT, immersion = 0.85f, room = 0.65f, abMatchEnabled = false))
                p.configure(AudioProcessor.AudioFormat(sampleRate, inCh, C.ENCODING_PCM_FLOAT))
                p.flush()
                val frames = sampleRate / 4
                val slIdx = if (inCh == 6) 4 else 6
                val buf = ByteBuffer.allocate(frames * inCh * 4).order(ByteOrder.nativeOrder())
                for (n in 0 until frames) {
                    val s = if (n < 2400) (0.30 * sin(2.0 * PI * 900.0 * n / sampleRate)).toFloat() else 0f
                    for (c in 0 until inCh) buf.putFloat(if (c == slIdx) s else 0f)
                }
                buf.flip()
                p.queueInput(buf)
                val out = p.output
                val outArr = FloatArray(out.remaining() / 4) { out.float }
                var eL = 0.0; var eR = 0.0; var tailE = 0.0
                for (n in 0 until outArr.size / 2) {
                    val l = outArr[n * 2].toDouble(); val r = outArr[n * 2 + 1].toDouble()
                    if (n < 2400) { eL += l * l; eR += r * r }
                    if (n in 2900 until 4400) { tailE += l * l + r * r }
                }
                assertTrue("$inCh-ch SL-only must preserve left spatial lateralization (eL=$eL vs eR=$eR)", eL > eR * 1.35)
                assertTrue("$inCh-ch SL-only must feed delayed rear-wrap spatial tail (tailE=$tailE)", tailE > 1e-3)
            }
        }
    }

    @Test
    fun offCenter35PctVoiceRetainsVocalGateWithoutRecentering() {
        fun runPan(pan: Double): Triple<Float, Double, Double> {
            val p = AuraNativeDspProcessor()
            p.updateConfig(AuraNativeDspProcessor.DspConfig(calMode = AuraCalMode.NEXT, abMatchEnabled = false))
            p.configure(AudioProcessor.AudioFormat(sampleRate, 2, C.ENCODING_PCM_FLOAT))
            p.flush()
            val frames = (sampleRate * 1.2).toInt()
            val gL = sqrt(0.5 * (1.0 + pan)) * sqrt(2.0)
            val gR = sqrt(0.5 * (1.0 - pan)) * sqrt(2.0)
            val buf = ByteBuffer.allocate(frames * 2 * 4).order(ByteOrder.nativeOrder())
            for (n in 0 until frames) {
                val t = n.toDouble() / sampleRate
                val syl = 0.20 + 0.80 * maxOf(0.0, sin(2.0 * PI * 4.0 * t))
                val v = 0.16 * syl * (0.55 * sin(2.0 * PI * 195.0 * t) + 0.35 * sin(2.0 * PI * 860.0 * t) + 0.22 * sin(2.0 * PI * 1950.0 * t))
                buf.putFloat((v * gL).toFloat())
                buf.putFloat((v * gR).toFloat())
            }
            buf.flip()
            p.queueInput(buf)
            val out = p.output
            val arr = FloatArray(out.remaining() / 4) { out.float }
            var eL = 0.0; var eR = 0.0
            val s0 = frames / 2
            for (n in s0 until arr.size / 2) {
                val l = arr[n * 2].toDouble(); val r = arr[n * 2 + 1].toDouble()
                eL += l * l; eR += r * r
            }
            val rmsDb = 10.0 * log10((eL + eR) / (2.0 * (arr.size / 2 - s0)) + 1e-18)
            val outPan = (sqrt(eL) - sqrt(eR)) / (sqrt(eL) + sqrt(eR) + 1e-12)
            return Triple(p.lastVocGate, rmsDb, outPan)
        }
        val (gate0, rms0, _) = runPan(0.0)
        val (gate35, rms35, outPan35) = runPan(0.35)
        assertTrue("Off-center +35% voice must retain active vocGate (gate35=$gate35, gate0=$gate0)", gate35 >= 0.30f)
        assertTrue("Off-center +35% voice level must stay within 1.2 dB of centered voice (delta=${rms35 - rms0} dB)", abs(rms35 - rms0) <= 1.2)
        assertTrue("Off-center +35% voice must preserve left stereo position without artificial re-centering (outPan35=$outPan35)", outPan35 >= 0.12)
    }

    @Test
    fun cumulativeAntiFatigueCapNeverExceeds4dBSpkOr3dBHpAcross2500To7000Hz() {
        fun measureAttenuationDb(isExternal: Boolean, freqHz: Double): Double {
            fun runGainDb(amp: Double): Double {
                val p = AuraNativeDspProcessor()
                p.updateConfig(
                    AuraNativeDspProcessor.DspConfig(
                        calMode = AuraCalMode.NEXT,
                        isExternalOutput = isExternal,
                        abMatchEnabled = false,
                        tabS8UltraCalEnabled = false,
                    ),
                )
                p.configure(AudioProcessor.AudioFormat(sampleRate, 2, C.ENCODING_PCM_FLOAT))
                p.flush()
                val frames = (sampleRate * 2.5).toInt()
                val buf = ByteBuffer.allocate(frames * 2 * 4).order(ByteOrder.nativeOrder())
                for (n in 0 until frames) {
                    val s = (amp * sin(2.0 * PI * freqHz * n / sampleRate)).toFloat()
                    buf.putFloat(s); buf.putFloat(s)
                }
                buf.flip()
                p.queueInput(buf)
                val out = p.output
                val arr = FloatArray(out.remaining() / 4) { out.float }
                var sumIn = 0.0; var sumOut = 0.0
                val s0 = (sampleRate * 1.8).toInt()
                for (n in s0 until arr.size / 2) {
                    val x = amp * sin(2.0 * PI * freqHz * n / sampleRate)
                    val y = arr[n * 2].toDouble()
                    sumIn += x * x; sumOut += y * y
                }
                return 10.0 * log10((sumOut + 1e-18) / (sumIn + 1e-18))
            }
            val calmGainDb = runGainDb(0.03)
            val loudGainDb = runGainDb(0.38)
            return loudGainDb - calmGainDb
        }
        for (f in listOf(3100.0, 3400.0, 4200.0, 5000.0, 6600.0)) {
            val cutHp = measureAttenuationDb(isExternal = true, freqHz = f)
            val cutSpk = measureAttenuationDb(isExternal = false, freqHz = f)
            assertTrue("Headphone cumulative anti-fatigue cut at ${f.toInt()} Hz must stay >= -3.15 dB (got $cutHp dB)", cutHp >= -3.15)
            assertTrue("Speaker cumulative anti-fatigue cut at ${f.toInt()} Hz must stay >= -4.15 dB (got $cutSpk dB)", cutSpk >= -4.15)
        }
    }

    @Test
    fun boostPlusFourPillarsDeliverBloomPunchOrchGrainAndSilenceContrastSafely() {
        // 1. Dynamic Stage Bloom + Orchestral Spectral Complexity on rising stereo orchestra -> retreat on dialogue; V66 strictly 0
        fun runChainBloom(mode: AuraCalMode): Triple<Double, Double, Double> {
            val chain = com.example.player.dsp.DspChain()
            chain.prepare(sampleRate.toDouble())
            val f = chain.frame
            f.calMode = mode
            f.modeIdx = mode.index
            f.isNextOrCustom = mode == AuraCalMode.NEXT || mode == AuraCalMode.CUSTOM
            f.isV66 = mode == AuraCalMode.V66
            f.isExternalEffective = false
            f.isLandscape = true
            f.widthGainSm = 1.32
            f.roomMixSm = 0.16
            f.rearMixSm = 0.28
            f.domeMixSm = 0.24
            f.subBoostSm = 0.24
            f.midGainSm = 1.0
            f.lookOutGainLinSm = 1.0
            f.abGainLinSm = 1.0
            f.wetSmooth = 1.0
            var maxBloom = 0.0
            var maxOrch = 0.0
            for (n in 0 until sampleRate * 5) {
                val t = n.toDouble() / sampleRate
                val ramp = 0.08 + 0.42 * (n.toDouble() / (sampleRate * 5))
                val l = 0.24 * sin(2.0 * PI * 130.8 * t) + 0.20 * sin(2.0 * PI * 196.0 * t + 0.4) +
                    0.18 * sin(2.0 * PI * 293.7 * t + 0.9) + 0.15 * sin(2.0 * PI * 392.0 * t + 1.3) +
                    0.18 * sin(2.0 * PI * 523.2 * t + 0.2) + 0.14 * sin(2.0 * PI * 1046.5 * t + 1.1) +
                    0.09 * sin(2.0 * PI * 2093.0 * t)
                val r = 0.24 * sin(2.0 * PI * 130.8 * t + 0.25) + 0.20 * sin(2.0 * PI * 196.4 * t + 1.9) +
                    0.18 * sin(2.0 * PI * 293.1 * t + 2.4) + 0.15 * sin(2.0 * PI * 392.8 * t + 0.3) +
                    0.18 * sin(2.0 * PI * 524.1 * t + 1.9) + 0.14 * sin(2.0 * PI * 1045.2 * t + 2.7) +
                    0.09 * sin(2.0 * PI * 2090.0 * t + 1.4)
                chain.processSample(ramp * l, ramp * r, 1.0, 1.0, 0.65, false)
                if (f.stageBloom > maxBloom) maxBloom = f.stageBloom
                if (f.stftOrchComplex > maxOrch) maxOrch = f.stftOrchComplex
            }
            for (n in 0 until sampleRate * 2) {
                val t = n.toDouble() / sampleRate
                val syl = kotlin.math.max(0.0, sin(2.0 * PI * 3.8 * t))
                val v = 0.20 * syl * (0.50 * sin(2.0 * PI * 185.0 * t) + 0.45 * sin(2.0 * PI * 620.0 * t) + 0.38 * sin(2.0 * PI * 1680.0 * t) + 0.24 * sin(2.0 * PI * 2650.0 * t))
                chain.processSample(v, v, 1.0, 1.0, 0.65, false)
            }
            return Triple(maxBloom, f.stageBloom, maxOrch)
        }
        val (nextBloom, nextAfterDlg, nextOrch) = runChainBloom(AuraCalMode.NEXT)
        val (v66Bloom, _, v66Orch) = runChainBloom(AuraCalMode.V66)
        assertTrue(
            "NEXT must engage Dynamic Stage Bloom ($nextBloom) & orchestral complexity ($nextOrch) and retreat on dialogue ($nextAfterDlg)",
            nextBloom > 0.15 && nextAfterDlg < nextBloom * 0.40 && nextOrch > 0.30,
        )
        assertEquals(0.0, v66Bloom, 1e-12)
        assertEquals(0.0, v66Orch, 1e-12)

        // 2. Pure 225 Hz sine strictly rejects orchestral H2 complexity (0.000) & black silence (< -58 dBFS) closes quietFloorGate
        val cPure = com.example.player.dsp.DspChain().apply { prepare(sampleRate.toDouble()) }
        cPure.frame.apply { calMode = AuraCalMode.NEXT; modeIdx = 3; isNextOrCustom = true; midGainSm = 1.0; lookOutGainLinSm = 1.0; abGainLinSm = 1.0; wetSmooth = 1.0 }
        for (n in 0 until sampleRate) {
            val s = 0.22 * sin(2.0 * PI * 225.0 * n / sampleRate)
            cPure.processSample(s, s, 1.0, 1.0, 0.6, false)
        }
        assertTrue("Pure 225 Hz sine must keep stftOrchComplex near 0 (got ${cPure.frame.stftOrchComplex})", cPure.frame.stftOrchComplex < 1e-3)

        val cSil = com.example.player.dsp.DspChain().apply { prepare(sampleRate.toDouble()) }
        cSil.frame.apply { calMode = AuraCalMode.NEXT; modeIdx = 3; isNextOrCustom = true; roomMixSm = 0.25; xtcMixSm = 0.50; subBoostSm = 0.25; midGainSm = 1.0; lookOutGainLinSm = 1.0; abGainLinSm = 1.0; wetSmooth = 1.0 }
        for (n in 0 until sampleRate) {
            val s = 0.0005 * sin(2.0 * PI * 400.0 * n / sampleRate) // -66 dBFS black silence
            cSil.processSample(s, s * 0.9, 1.0, 1.0, 0.6, false)
        }
        assertTrue("Black silence (-66 dBFS) must close quietFloorGate cleanly (got ${cSil.frame.quietFloorGate})", cSil.frame.quietFloorGate < 0.01)

        // 3. True-Peak-only limiter ceiling stays <= -1.15 dBTP on hot percussive Cinema Punch hit
        val hitFrames = sampleRate
        val hitIn = FloatArray(hitFrames * 2)
        for (n in 0 until hitFrames) {
            val t = n.toDouble() / sampleRate
            val env = if (t >= 0.30 && t < 0.42) kotlin.math.exp(-(t - 0.30) / 0.025) else 0.0
            val s = (0.02 * sin(2.0 * PI * 400.0 * t) + 0.85 * env * (0.65 * sin(2.0 * PI * 92.0 * t) + 0.35 * sin(2.0 * PI * 2800.0 * t))).toFloat()
            hitIn[n * 2] = s; hitIn[n * 2 + 1] = s
        }
        val hitOut = runProcessorFloat(
            AuraNativeDspProcessor.DspConfig(calMode = AuraCalMode.NEXT, look = com.example.data.AuraSoundLook.ACTION, bass = 0.85f, punch = 0.90f),
            hitIn,
        )
        var maxHitPk = 0f
        for (v in hitOut) {
            assertTrue("Cinema Punch output must be finite", v.isFinite())
            if (abs(v) > maxHitPk) maxHitPk = abs(v)
        }
        assertTrue("Hot Cinema Punch peak must stay strictly <= -1.15 dBTP (max=$maxHitPk)", maxHitPk <= 0.878f)

        // 4. Cinema Punch triggers cleanly on default-config timpani hit (> 0.30), rejects slow risers (< 0.05), and stays 0 on V66
        fun runChainPunch(mode: AuraCalMode, riser: Boolean): Double {
            val ch = com.example.player.dsp.DspChain().apply { prepare(sampleRate.toDouble()) }
            ch.frame.apply {
                calMode = mode; modeIdx = mode.index
                isNextOrCustom = mode == AuraCalMode.NEXT || mode == AuraCalMode.CUSTOM
                isV66 = mode == AuraCalMode.V66
                subBoostSm = 0.24; punchScale = 0.21; midGainSm = 1.0; lookOutGainLinSm = 1.0; abGainLinSm = 1.0; wetSmooth = 1.0
            }
            var maxCp = 0.0
            for (n in 0 until sampleRate) {
                val t = n.toDouble() / sampleRate
                val s = if (riser) {
                    val u = if (t < 0.08) 0.0 else (t - 0.08) / 0.92
                    0.02 * Math.pow(20.0, u * u) * sin(2.0 * PI * 90.0 * t)
                } else {
                    val env = if (t >= 0.30 && t < 0.45) 0.55 * kotlin.math.exp(-(t - 0.30) / 0.022) else 0.0
                    0.015 * sin(2.0 * PI * 300.0 * t) + env * (0.70 * sin(2.0 * PI * 92.0 * t) + 0.30 * sin(2.0 * PI * 2600.0 * t))
                }
                ch.processSample(s, s, 1.0, 1.0, 0.6, false)
                if (n > sampleRate / 6 && ch.subBass.lastCinemaPunchEnv > maxCp) maxCp = ch.subBass.lastCinemaPunchEnv
            }
            return maxCp
        }
        val ktHitCp = runChainPunch(AuraCalMode.NEXT, riser = false)
        val ktRiserCp = runChainPunch(AuraCalMode.NEXT, riser = true)
        val ktV66Cp = runChainPunch(AuraCalMode.V66, riser = false)
        assertTrue(
            "Expected Cinema Punch > 0.30 on default-config timpani ($ktHitCp), < 0.05 on riser ($ktRiserCp), 0 on V66 ($ktV66Cp)",
            ktHitCp > 0.30 && ktRiserCp < 0.05 && ktV66Cp == 0.0,
        )

        // 5. Acoustic micro-attack (footstep / piano attack emerging from quiet room) triggers in NEXT (> 0.25), stays 0 on pure sine & V66
        fun runChainMicroAtt(mode: AuraCalMode): Double {
            val ch = com.example.player.dsp.DspChain().apply { prepare(sampleRate.toDouble()) }
            ch.frame.apply {
                calMode = mode; modeIdx = mode.index
                isNextOrCustom = mode == AuraCalMode.NEXT || mode == AuraCalMode.CUSTOM
                isV66 = mode == AuraCalMode.V66
                midGainSm = 1.0; lookOutGainLinSm = 1.0; abGainLinSm = 1.0; wetSmooth = 1.0
            }
            var maxMa = 0.0
            for (n in 0 until sampleRate) {
                val t = n.toDouble() / sampleRate
                val step = if (t >= 0.40 && t < 0.48) 0.14 * kotlin.math.exp(-(t - 0.40) / 0.012) * sin(2.0 * PI * 2600.0 * t) else 0.0
                val s = 0.002 * sin(2.0 * PI * 180.0 * t) + step
                ch.processSample(s, s * 0.9, 1.0, 1.0, 0.6, false)
                if (n > sampleRate / 3 && ch.vocalPlane.lastMicroAttEnv > maxMa) maxMa = ch.vocalPlane.lastMicroAttEnv
            }
            return maxMa
        }
        val ktMaNext = runChainMicroAtt(AuraCalMode.NEXT)
        val ktMaV66 = runChainMicroAtt(AuraCalMode.V66)
        assertTrue("Expected quiet-room acoustic micro-attack > 0.25 in NEXT ($ktMaNext) and 0 on V66 ($ktMaV66)", ktMaNext > 0.25 && ktMaV66 == 0.0)
        assertTrue("Pure 225 Hz sine must keep lastMicroAttEnv near 0 (${cPure.vocalPlane.lastMicroAttEnv})", cPure.vocalPlane.lastMicroAttEnv < 1e-3)
    }

    @Test
    fun softVoiceConsistencyAndQuietDialogueReliefHoldWithStrictModeIsolation() {
        // 1. Direct DspChain check: quiet syllabic female voice lifts cleanly in NEXT/CUSTOM,
        //    stays 0.0 on pure unmodulated 1 kHz sine, black silence (-66 dBFS), wide music, and V66/CURRENT.
        fun runSoftChain(mode: AuraCalMode, signalType: String): Double {
            val ch = com.example.player.dsp.DspChain().apply { prepare(sampleRate.toDouble()) }
            ch.frame.apply {
                calMode = mode
                modeIdx = mode.index
                isNextOrCustom = mode == AuraCalMode.NEXT || mode == AuraCalMode.CUSTOM
                isV66 = mode == AuraCalMode.V66
                midGainSm = 1.0
                lookOutGainLinSm = 1.0
                abGainLinSm = 1.0
                wetSmooth = 1.0
                voiceChestSpanDb = 2.0
            }
            val frames = (sampleRate * 2.0).toInt()
            var avgLift = 0.0
            var count = 0
            for (n in 0 until frames) {
                val t = n.toDouble() / sampleRate
                val (l, r) = when (signalType) {
                    "soft_fem" -> {
                        val syll = maxOf(0.0, sin(2.0 * PI * 4.0 * t))
                        val env = 0.05 + 0.95 * syll * syll
                        val v = env * 0.028 * (
                            0.45 * sin(2.0 * PI * 235.0 * t) +
                                0.40 * sin(2.0 * PI * 470.0 * t) +
                                0.34 * sin(2.0 * PI * 940.0 * t) +
                                0.26 * sin(2.0 * PI * 1880.0 * t) +
                                0.18 * sin(2.0 * PI * 2820.0 * t)
                            )
                        v to v
                    }
                    "pure_1k" -> {
                        val s = 0.025 * sin(2.0 * PI * 1000.0 * t)
                        s to s
                    }
                    "silence" -> {
                        val s = 0.0004 * sin(2.0 * PI * 300.0 * t)
                        s to s
                    }
                    else -> { // wide music
                        val lSig = 0.14 * sin(2.0 * PI * 110.0 * t) + 0.12 * sin(2.0 * PI * 330.0 * t + 0.5) + 0.08 * sin(2.0 * PI * 660.0 * t + 1.2)
                        val rSig = 0.14 * sin(2.0 * PI * 110.0 * t + 0.4) + 0.12 * sin(2.0 * PI * 330.0 * t + 2.1) + 0.08 * sin(2.0 * PI * 660.0 * t + 2.6)
                        lSig to rSig
                    }
                }
                ch.processSample(l, r, 1.0, 1.0, 0.6, false)
                if (n >= (sampleRate * 0.8).toInt()) {
                    avgLift += ch.frame.softVocLiftDb
                    count++
                }
            }
            return avgLift / count.coerceAtLeast(1)
        }

        val liftNextSoft = runSoftChain(AuraCalMode.NEXT, "soft_fem")
        val liftCustomSoft = runSoftChain(AuraCalMode.CUSTOM, "soft_fem")
        val liftNextPure1k = runSoftChain(AuraCalMode.NEXT, "pure_1k")
        val liftNextSilence = runSoftChain(AuraCalMode.NEXT, "silence")
        val liftNextMusic = runSoftChain(AuraCalMode.NEXT, "wide_music")
        val liftV66Soft = runSoftChain(AuraCalMode.V66, "soft_fem")
        val liftCurrentSoft = runSoftChain(AuraCalMode.CURRENT, "soft_fem")

        assertTrue("NEXT must lift quiet syllabic female voice >= +0.8 dB (got $liftNextSoft dB)", liftNextSoft >= 0.8)
        assertTrue("CUSTOM must lift quiet syllabic female voice >= +0.8 dB (got $liftCustomSoft dB)", liftCustomSoft >= 0.8)
        assertTrue("Pure 1 kHz unmodulated sine must stay invariant (< 0.05 dB, got $liftNextPure1k)", liftNextPure1k < 0.05)
        assertTrue("Black silence (-66 dBFS) must keep softVocLiftDb < 1e-3 (got $liftNextSilence)", liftNextSilence < 1e-3)
        assertTrue("Wide stereo music must keep softVocLiftDb < 0.05 dB (got $liftNextMusic)", liftNextMusic < 0.05)
        assertEquals("V66 strict isolation requires softVocLiftDb == 0.0", 0.0, liftV66Soft, 1e-12)
        assertEquals("CURRENT strict isolation requires softVocLiftDb == 0.0", 0.0, liftCurrentSoft, 1e-12)

        // 2. End-to-end sequential drama through AuraNativeDspProcessor with BS.1770 A/B match enabled:
        //    Loud Wide Music -> Soft Female over Light Strings -> Soft Breathy Female
        val segFrames = sampleRate * 2
        val totalFrames = segFrames * 3
        val dramaIn = FloatArray(totalFrames * 2)
        for (n in 0 until totalFrames) {
            val t = n.toDouble() / sampleRate
            val seg = n / segFrames
            val (l, r) = when (seg) {
                0 -> {
                    val lSig = 0.16 * sin(2.0 * PI * 110.0 * t) + 0.14 * sin(2.0 * PI * 330.0 * t + 0.5) + 0.09 * sin(2.0 * PI * 660.0 * t + 1.2)
                    val rSig = 0.16 * sin(2.0 * PI * 110.0 * t + 0.4) + 0.14 * sin(2.0 * PI * 330.0 * t + 2.1) + 0.09 * sin(2.0 * PI * 660.0 * t + 2.6)
                    lSig to rSig
                }
                1 -> {
                    val syll = maxOf(0.0, sin(2.0 * PI * 4.2 * t))
                    val v = (0.06 + 0.94 * syll * syll) * 0.032 * (
                        0.45 * sin(2.0 * PI * 230.0 * t) +
                            0.42 * sin(2.0 * PI * 460.0 * t) +
                            0.35 * sin(2.0 * PI * 920.0 * t) +
                            0.28 * sin(2.0 * PI * 1840.0 * t) +
                            0.20 * sin(2.0 * PI * 2760.0 * t)
                        )
                    val sL = 0.010 * sin(2.0 * PI * 330.0 * t) + 0.005 * sin(2.0 * PI * 880.0 * t + 0.4)
                    val sR = 0.010 * sin(2.0 * PI * 330.0 * t + 1.4) + 0.005 * sin(2.0 * PI * 880.0 * t + 1.9)
                    (v + sL) to (v + sR)
                }
                else -> {
                    val syll = maxOf(0.0, sin(2.0 * PI * 4.0 * t))
                    val v = (0.05 + 0.95 * syll * syll) * 0.024 * (
                        0.42 * sin(2.0 * PI * 245.0 * t) +
                            0.38 * sin(2.0 * PI * 490.0 * t) +
                            0.30 * sin(2.0 * PI * 1470.0 * t) +
                            0.24 * sin(2.0 * PI * 2695.0 * t)
                        )
                    v to v
                }
            }
            dramaIn[n * 2] = l.toFloat()
            dramaIn[n * 2 + 1] = r.toFloat()
        }

        for (mode in listOf(AuraCalMode.NEXT, AuraCalMode.CUSTOM)) {
            val out = runProcessorFloat(
                AuraNativeDspProcessor.DspConfig(calMode = mode, abMatchEnabled = true, isExternalOutput = false),
                dramaIn,
            )
            var maxPk = 0f
            for (v in out) {
                assertTrue("$mode drama output must be finite", v.isFinite())
                if (abs(v) > maxPk) maxPk = abs(v)
            }
            val settle = (sampleRate * 0.6).toInt()
            val femStrDelta = rmsDb(out, segFrames + settle, segFrames * 2) - rmsDb(dramaIn, segFrames + settle, segFrames * 2)
            val femBrthDelta = rmsDb(out, segFrames * 2 + settle, totalFrames) - rmsDb(dramaIn, segFrames * 2 + settle, totalFrames)
            assertTrue(
                "$mode: soft female + strings after loud music must stay clearly lifted >= +1.2 dB (got $femStrDelta dB)",
                femStrDelta >= 1.2,
            )
            assertTrue(
                "$mode: soft breathy female after loud music must stay clearly lifted >= +1.0 dB (got $femBrthDelta dB)",
                femBrthDelta >= 1.0,
            )
            assertTrue(
                "$mode: soft voices must stay consistent with each other (|femStr - femBrth|=${abs(femStrDelta - femBrthDelta)} dB <= 2.0 dB)",
                abs(femStrDelta - femBrthDelta) <= 2.0,
            )
            assertTrue("$mode drama output peak must respect <= 0.878 ceiling (max=$maxPk)", maxPk <= 0.878f)
        }
    }
}



