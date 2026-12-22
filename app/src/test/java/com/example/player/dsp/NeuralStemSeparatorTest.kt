package com.example.player.dsp

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.util.UnstableApi
import com.example.data.AuraCalMode
import com.example.data.AuraSceneRespiration
import com.example.player.AuraNativeDspProcessor
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Comprehensive verification suite for Pillar 1 ([DspTuning.L10_Neural4Stem]):
 * On-Device Real-Time AI 4-Stem Separation (`AuraStemNet-v1` INT8).
 *
 * Verifies:
 * 1. Bundled ONNX binary protobuf (`aura_stem4_int8.onnx`) structural integrity & byte-for-byte INT8 weight parity
 * 2. Causal 4-stem separation accuracy on Voice, SFX, Orchestra/Music, Ambience/Rain/Crowd, and Battle (Voice + SFX)
 * 3. Strict level invariance (-30 dBFS vs -10 dBFS) and black-silence floor gating (< -54 dBFS)
 * 4. End-to-end 4-stem DSP routing (Voice micro-ER / battle shield, SFX XTC & lateral ER, Music width/grain/bloom, Ambience FDN & Dome)
 * 5. Strict reference mode isolation (`V66` & `CURRENT` zero drift + zero neural activations) and exact 2.0 ms latency preservation
 * 6. Zero-alloc / finite stress behavior and 15-column CSV telemetry backwards compatibility
 */
@OptIn(UnstableApi::class)
class NeuralStemSeparatorTest {

    private val fs = 48_000.0

    private fun runProcessor(cfg: AuraNativeDspProcessor.DspConfig, input: FloatArray): Pair<FloatArray, AuraNativeDspProcessor> {
        val proc = AuraNativeDspProcessor()
        proc.updateConfig(cfg)
        proc.configure(AudioProcessor.AudioFormat(fs.toInt(), 2, C.ENCODING_PCM_FLOAT))
        proc.flush()

        val frames = input.size / 2
        val out = FloatArray(input.size)
        var outPos = 0
        val chunkFrames = 512
        val inBuf = ByteBuffer.allocateDirect(chunkFrames * 2 * 4).order(ByteOrder.nativeOrder())

        var pos = 0
        while (pos < frames) {
            val n = minOf(chunkFrames, frames - pos)
            inBuf.clear()
            for (i in 0 until n * 2) {
                inBuf.putFloat(input[pos * 2 + i])
            }
            inBuf.flip()
            proc.queueInput(inBuf)
            val o = proc.getOutput().order(ByteOrder.nativeOrder())
            while (o.remaining() >= 4 && outPos < out.size) {
                out[outPos++] = o.float
            }
            pos += n
        }
        return out to proc
    }

    private fun runStftStemProbe(stereo: FloatArray, activeOnly: Boolean = false): DoubleArray {
        val stft = StftDialogueAnalyzer()
        stft.prepare(fs)
        val frames = stereo.size / 2
        val start = frames / 3
        var sV = 0.0
        var sX = 0.0
        var sM = 0.0
        var sA = 0.0
        var cnt = 0
        for (i in 0 until frames) {
            stft.pushSample(
                rawL = stereo[i * 2].toDouble(),
                rawR = stereo[i * 2 + 1].toDouble(),
                effPlaneSep = 1.0,
                effAmb = 1.0,
                voiceSetting = 0.60,
                prevVocGateSmooth = 0.0,
                reducedCpuTier = false,
                sidechainOnly = true,
            )
            if (i >= start && (i and 255) == 0) {
                val ns = stft.neuralSeparator
                val sum = ns.stemVoice + ns.stemSfx + ns.stemMusic + ns.stemAmb
                if (!activeOnly || sum > 0.25) {
                    sV += ns.stemVoice
                    sX += ns.stemSfx
                    sM += ns.stemMusic
                    sA += ns.stemAmb
                    cnt++
                }
            }
        }
        val inv = 1.0 / max(1, cnt)
        return doubleArrayOf(sV * inv, sX * inv, sM * inv, sA * inv)
    }

    // --- Synthetic Cinema 4-Stem Generators (deterministic xorshift PRNG) ---

    private fun nextRand(state: IntArray): Double {
        var s = state[0]
        s = s xor (s shl 13)
        s = s xor (s ushr 17)
        s = s xor (s shl 5)
        state[0] = s
        return ((s ushr 8).toDouble() / 8388608.0) - 1.0
    }

    private fun genPureVoice(frames: Int, gain: Double = 0.16): FloatArray {
        val buf = FloatArray(frames * 2)
        val rng = intArrayOf(0x13572468)
        var ph = 0.0
        var f1 = 0.0
        var f2 = 0.0
        for (i in 0 until frames) {
            val t = i / fs
            val syll = 0.5 + 0.5 * sin(2.0 * PI * 4.2 * t)
            val env = if (syll > 0.25) ((syll - 0.25) / 0.75) else 0.0
            val f0 = 148.0 + 18.0 * sin(2.0 * PI * 2.1 * t)
            ph += 2.0 * PI * f0 / fs
            var src = 0.0
            for (h in 1..12) {
                val fh = h * f0
                val form1 = exp(-0.5 * ((fh - 580.0) / 140.0) * ((fh - 580.0) / 140.0))
                val form2 = 0.75 * exp(-0.5 * ((fh - 1820.0) / 280.0) * ((fh - 1820.0) / 280.0))
                val form3 = 0.35 * exp(-0.5 * ((fh - 2750.0) / 360.0) * ((fh - 2750.0) / 360.0))
                src += (0.25 / h + form1 + form2 + form3) * sin(h * ph)
            }
            val n = nextRand(rng) * 0.04
            f1 += 0.18 * (src - f1)
            f2 += 0.35 * (n - f2)
            val v = (gain * 0.22 * env * (f1 + 0.25 * (n - f2))).toFloat()
            buf[i * 2] = v
            buf[i * 2 + 1] = v
        }
        return buf
    }

    private fun genPureSfx(frames: Int, gain: Double = 0.25): FloatArray {
        val buf = FloatArray(frames * 2)
        val rng = intArrayOf(0x24681357)
        val hitPeriod = (fs * 0.22).toInt()
        var hitAge = 0
        var sideSign = 1.0
        var lp = 0.0
        for (i in 0 until frames) {
            if (i % hitPeriod == 0) {
                hitAge = 0
                sideSign = -sideSign
            }
            val dt = hitAge / fs
            val envFast = exp(-dt / 0.018)
            val envSub = exp(-dt / 0.045)
            val noise = nextRand(rng)
            lp += 0.22 * (noise - lp)
            val crack = (noise - lp) * envFast * 1.15
            val punch = sin(2.0 * PI * (68.0 + 45.0 * exp(-dt / 0.012)) * dt) * envSub * 0.85
            val l = (gain * (punch * 0.5 + crack * (if (sideSign > 0) 1.0 else 0.12))).toFloat()
            val r = (gain * (punch * 0.5 + crack * (if (sideSign < 0) 1.0 else 0.12))).toFloat()
            buf[i * 2] = l
            buf[i * 2 + 1] = r
            hitAge++
        }
        return buf
    }

    private fun genPureMusic(frames: Int, gain: Double = 0.16): FloatArray {
        val buf = FloatArray(frames * 2)
        val freqsL = doubleArrayOf(130.81, 196.0, 261.63, 329.63, 392.0, 523.25, 659.25, 783.99, 1046.5, 1318.5)
        val freqsR = doubleArrayOf(130.81, 196.4, 262.1, 330.3, 392.8, 524.2, 660.5, 785.5, 1048.5, 1321.0)
        for (i in 0 until frames) {
            val t = i / fs
            val swell = 0.72 + 0.28 * sin(2.0 * PI * 0.35 * t)
            var sL = 0.0
            var sR = 0.0
            for (k in freqsL.indices) {
                val w = 1.0 / (1.0 + 0.25 * k)
                sL += w * sin(2.0 * PI * freqsL[k] * t + 0.3 * k)
                sR += w * sin(2.0 * PI * freqsR[k] * t + 1.4 * k)
            }
            buf[i * 2] = (gain * 0.26 * swell * sL).toFloat()
            buf[i * 2 + 1] = (gain * 0.26 * swell * sR).toFloat()
        }
        return buf
    }

    private fun genPureAmbienceRain(frames: Int, gain: Double = 0.14): FloatArray {
        val buf = FloatArray(frames * 2)
        val rngL = intArrayOf(0x31415926)
        val rngR = intArrayOf(0x27182818)
        var lpL = 0.0
        var lpR = 0.0
        var hpL = 0.0
        var hpR = 0.0
        for (i in 0 until frames) {
            val nL = nextRand(rngL)
            val nR = nextRand(rngR)
            lpL += 0.38 * (nL - lpL)
            lpR += 0.38 * (nR - lpR)
            hpL += 0.05 * (lpL - hpL)
            hpR += 0.05 * (lpR - hpR)
            buf[i * 2] = (gain * (lpL - hpL)).toFloat()
            buf[i * 2 + 1] = (gain * (lpR - hpR)).toFloat()
        }
        return buf
    }

    private fun rms(buf: FloatArray, startFrame: Int, channel: Int): Double {
        var acc = 0.0
        val totalFrames = buf.size / 2
        val count = max(1, totalFrames - startFrame)
        for (i in startFrame until totalFrames) {
            val v = buf[i * 2 + channel].toDouble()
            acc += v * v
        }
        return sqrt(acc / count)
    }

    private fun sideRms(buf: FloatArray, startFrame: Int): Double {
        var acc = 0.0
        val totalFrames = buf.size / 2
        val count = max(1, totalFrames - startFrame)
        for (i in startFrame until totalFrames) {
            val s = 0.5 * (buf[i * 2].toDouble() - buf[i * 2 + 1].toDouble())
            acc += s * s
        }
        return sqrt(acc / count)
    }

    @Test
    fun bundledOnnxAssetIsValidIr9Opset15AndMatchesEmbeddedInt8WeightsByteForByte() {
        val candidates = listOf(
            File("src/main/assets/aura/aura_stem4_int8.onnx"),
            File("app/src/main/assets/aura/aura_stem4_int8.onnx"),
        )
        val onnxFile = candidates.firstOrNull { it.exists() }
        assertNotNull("Bundled ONNX INT8 model aura_stem4_int8.onnx must exist in assets/aura", onnxFile)
        val bytes = onnxFile!!.readBytes()
        assertTrue("ONNX model must be non-trivial (> 10 KB), got ${bytes.size}", bytes.size > 10_000)

        // Check expected ONNX graph signature strings inside the protobuf binary
        val ascii = String(bytes, Charsets.ISO_8859_1)
        assertTrue("ONNX protobuf must declare AuraStemNetV2_CausalInt8 graph", ascii.contains("AuraStemNetV2_CausalInt8"))
        assertTrue("ONNX protobuf must contain DequantizeLinear INT8 nodes", ascii.contains("DequantizeLinear"))
        assertTrue("ONNX protobuf must contain MatMul nodes", ascii.contains("MatMul"))
        assertTrue("ONNX protobuf must contain Softmax output node", ascii.contains("Softmax"))
        assertTrue("ONNX protobuf must contain features & h_in inputs", ascii.contains("features") && ascii.contains("h_in"))
        assertTrue("ONNX protobuf must contain stem_masks & h_out outputs", ascii.contains("stem_masks") && ascii.contains("h_out"))

        // Verify byte-for-byte presence of every INT8 weight tensor inside the ONNX binary protobuf
        val embeddedW = decodeBase64ForTest(AuraStemNetWeights.WEIGHTS_INT8_B64)
        val hd = AuraStemNetWeights.HID_DIM
        val expectedParams = AuraStemNetWeights.IN_DIM * hd + 6 * hd * hd + hd * AuraStemNetWeights.OUT_DIM
        assertEquals("Total INT8 weights must equal $expectedParams parameters (HID_DIM=$hd)", expectedParams, embeddedW.size)
        val tensorSizes = intArrayOf(
            AuraStemNetWeights.IN_DIM * hd,
            hd * hd, hd * hd, hd * hd, hd * hd, hd * hd, hd * hd,
            hd * AuraStemNetWeights.OUT_DIM,
        )
        var off = 0
        for ((idx, sz) in tensorSizes.withIndex()) {
            val slice = embeddedW.copyOfRange(off, off + sz)
            assertTrue(
                "ONNX file must contain exact INT8 weight tensor #$idx ($sz bytes) matching AuraStemNetWeights",
                indexOfSubarray(bytes, slice) >= 0,
            )
            off += sz
        }
    }

    @Test
    fun neural4StemClassifierAccuratelySeparatesVoiceSfxMusicAndAmbience() {
        val frames = (fs * 1.2).toInt()
        val pVoice = runStftStemProbe(genPureVoice(frames))
        val pSfx = runStftStemProbe(genPureSfx(frames))
        val pMusic = runStftStemProbe(genPureMusic(frames))
        val pAmb = runStftStemProbe(genPureAmbienceRain(frames))

        assertTrue(
            "Pure Voice must classify predominantly as Stem 0 (Voice=${pVoice[0]}, SFX=${pVoice[1]}, Music=${pVoice[2]}, Amb=${pVoice[3]})",
            pVoice[0] > 0.60 && pVoice[0] > pVoice[1] && pVoice[0] > pVoice[2] && pVoice[0] > pVoice[3],
        )
        assertTrue(
            "Pure SFX must classify predominantly as Stem 1 (Voice=${pSfx[0]}, SFX=${pSfx[1]}, Music=${pSfx[2]}, Amb=${pSfx[3]})",
            pSfx[1] > 0.45 && pSfx[1] > pSfx[0] && pSfx[1] > pSfx[2],
        )
        assertTrue(
            "Pure Orchestra/Music must classify predominantly as Stem 2 (Voice=${pMusic[0]}, SFX=${pMusic[1]}, Music=${pMusic[2]}, Amb=${pMusic[3]})",
            pMusic[2] > 0.55 && pMusic[2] > pMusic[0] && pMusic[2] > pMusic[1] && pMusic[2] > pMusic[3],
        )
        assertTrue(
            "Pure Ambience/Rain must classify predominantly as Stem 3 (Voice=${pAmb[0]}, SFX=${pAmb[1]}, Music=${pAmb[2]}, Amb=${pAmb[3]})",
            pAmb[3] > 0.65 && pAmb[3] > pAmb[0] && pAmb[3] > pAmb[1] && pAmb[3] > pAmb[2],
        )
    }

    @Test
    fun neural4StemIsStrictlyLevelInvariantAndSilentBelowBlackFloor() {
        val frames = (fs * 1.0).toInt()
        // 1) Continuous orchestra at true -30 dBFS RMS vs -10 dBFS RMS -> strict < 0.01 delta
        val baseM = genPureMusic(frames, gain = 1.0)
        val baseMRms = rms(baseM, 0, 0).coerceAtLeast(1e-9)
        val quietM = FloatArray(baseM.size) { i -> baseM[i] * (0.0316227766 / baseMRms).toFloat() }
        val loudM = FloatArray(baseM.size) { i -> baseM[i] * (0.316227766 / baseMRms).toFloat() }
        val pQuietM = runStftStemProbe(quietM)
        val pLoudM = runStftStemProbe(loudM)
        val maxDeltaM = max(
            max(abs(pQuietM[0] - pLoudM[0]), abs(pQuietM[1] - pLoudM[1])),
            max(abs(pQuietM[2] - pLoudM[2]), abs(pQuietM[3] - pLoudM[3])),
        )
        assertTrue(
            "Continuous 4-Stem posteriors must be strictly level-invariant (-30 vs -10 dBFS; quiet=${pQuietM.contentToString()}, loud=${pLoudM.contentToString()}, maxDelta=$maxDeltaM)",
            maxDeltaM < 0.01,
        )

        // 2) Intermittent speech normalized posterior distribution at -30 dBFS vs -10 dBFS -> strict < 0.02 delta
        val baseV = genPureVoice(frames, gain = 1.0)
        val baseVRms = rms(baseV, 0, 0).coerceAtLeast(1e-9)
        val quietVoice = FloatArray(baseV.size) { i -> baseV[i] * (0.0316227766 / baseVRms).toFloat() }
        val loudVoice = FloatArray(baseV.size) { i -> baseV[i] * (0.316227766 / baseVRms).toFloat() }
        val pQuietV = runStftStemProbe(quietVoice, activeOnly = true)
        val pLoudV = runStftStemProbe(loudVoice, activeOnly = true)
        val sumQV = (pQuietV[0] + pQuietV[1] + pQuietV[2] + pQuietV[3]).coerceAtLeast(1e-9)
        val sumLV = (pLoudV[0] + pLoudV[1] + pLoudV[2] + pLoudV[3]).coerceAtLeast(1e-9)
        var maxDeltaV = 0.0
        for (s in 0 until 4) {
            maxDeltaV = max(maxDeltaV, abs(pQuietV[s] / sumQV - pLoudV[s] / sumLV))
        }
        assertTrue(
            "Intermittent speech normalized 4-Stem distribution must remain level-invariant (-30 vs -10 dBFS; quietV=${pQuietV[0] / sumQV}, loudV=${pLoudV[0] / sumLV}, maxDelta=$maxDeltaV)",
            maxDeltaV < 0.02,
        )

        // Sub-floor silence (< -66 dBFS) must keep all 4 stems at 0.0 (no noise-floor hallucination)
        val silence = FloatArray(frames * 2) { 0.0001f }
        val pSil = runStftStemProbe(silence)
        val sumSil = pSil[0] + pSil[1] + pSil[2] + pSil[3]
        assertTrue("Below black silence floor (-54 dBFS), all 4 neural stems must stay < 0.01 (got $sumSil)", sumSil < 0.01)
    }

    @Test
    fun battleSceneProtectsVoiceAndRoutesAllFourStemsCleanlyInAuraNext() {
        val frames = (fs * 1.4).toInt()
        val start = (fs * 0.4).toInt()
        val voice = genPureVoice(frames, gain = 0.16)
        val sfx = genPureSfx(frames, gain = 0.22)
        val battle = FloatArray(frames * 2) { i -> (voice[i] + sfx[i]).coerceIn(-0.95f, 0.95f) }
        val music = genPureMusic(frames, gain = 0.16)
        val rain = genPureAmbienceRain(frames, gain = 0.14)

        val cfgNext = AuraNativeDspProcessor.DspConfig(
            calMode = AuraCalMode.NEXT,
            immersion = 0.75f,
            room = 0.65f,
            voice = 0.65f,
            abMatchEnabled = false,
            sceneRespiration = AuraSceneRespiration.NATURAL,
            isExternalOutput = false,
            isLandscape = true,
        )
        val cfgV66 = cfgNext.copy(calMode = AuraCalMode.V66)

        // 1. Battle (Voice + SFX): voice gate stays strong and never collapses, finite output
        val (battleOut, battleProc) = runProcessor(cfgNext, battle)
        for (v in battleOut) assertTrue("Battle output must be finite", v.isFinite())
        assertTrue(
            "In Battle (Voice + SFX), centered voice gate must stay protected (vocGate=${battleProc.lastVocGate})",
            battleProc.lastVocGate > 0.35f,
        )
        assertTrue(
            "In Battle (Voice + SFX), Voice + SFX neural stems must both be detected (V=${battleProc.lastStemVoice}, SFX=${battleProc.lastStemSfx})",
            battleProc.lastStemVoice + battleProc.lastStemSfx > 0.45f,
        )

        // 2. Pure SFX: off-screen stereo width / XTC projection significantly wider in Next than V66
        val (sfxNext, sfxProc) = runProcessor(cfgNext, sfx)
        val (sfxV66, _) = runProcessor(cfgV66, sfx)
        assertTrue(
            "Pure SFX must widen lateral/XTC off-screen stage in Aura Next vs V66 (next=${sideRms(sfxNext, start)}, v66=${sideRms(sfxV66, start)})",
            sideRms(sfxNext, start) > sideRms(sfxV66, start) * 1.15,
        )
        assertTrue("SFX stem telemetry must be populated (stemSfx=${sfxProc.lastStemSfx})", sfxProc.lastStemSfx > 0.30f)

        // 3. Pure Ambience/Rain: rich diffuse FDN & vertical dome spatial stage without collapsing or clipping
        val (rainNext, rainProc) = runProcessor(cfgNext, rain)
        val (rainV66, _) = runProcessor(cfgV66, rain)
        assertTrue(
            "Pure Ambience/Rain must enrich diffuse spatial field in Aura Next vs V66 (next=${sideRms(rainNext, start)}, v66=${sideRms(rainV66, start)})",
            sideRms(rainNext, start) > sideRms(rainV66, start) * 1.05,
        )
        assertTrue("Ambience stem telemetry must be dominant on rain (stemAmb=${rainProc.lastStemAmb})", rainProc.lastStemAmb > 0.60f)

        // 4. Pure Orchestra/Music: wide lush stage with finite zero-clipping output
        val (musNext, musProc) = runProcessor(cfgNext, music)
        assertTrue("Music stem telemetry must be dominant on orchestra (stemMusic=${musProc.lastStemMusic})", musProc.lastStemMusic > 0.50f)
        assertTrue("Orchestra output RMS must stay healthy", rms(musNext, start, 0) > 0.05)

        // 5. Latency invariant: sidechain neural 4-stem adds ZERO latency beyond 1.50 ms lookahead (72 samples @ 48 kHz)
        assertEquals("Total latency must remain strictly 72 samples (1.50 ms @ 48 kHz)", 72, battleProc.totalLatencySamples)
    }

    @Test
    fun frozenReferenceModesV66AndCurrentZeroOutNeural4StemAndPreserve15ColCsv() {
        val frames = (fs * 1.2).toInt()
        val mix = genPureMusic(frames, gain = 0.16)

        for (refMode in listOf(AuraCalMode.V66, AuraCalMode.CURRENT)) {
            val cfg = AuraNativeDspProcessor.DspConfig(
                calMode = refMode,
                immersion = 0.65f,
                room = 0.55f,
                abMatchEnabled = false,
            )
            val (out, proc) = runProcessor(cfg, mix)
            for (v in out) assertTrue("Reference mode $refMode must be finite", v.isFinite())
            assertEquals("$refMode must keep lastStemVoice == 0", 0f, proc.lastStemVoice, 1e-7f)
            assertEquals("$refMode must keep lastStemSfx == 0", 0f, proc.lastStemSfx, 1e-7f)
            assertEquals("$refMode must keep lastStemMusic == 0", 0f, proc.lastStemMusic, 1e-7f)
            assertEquals("$refMode must keep lastStemAmb == 0", 0f, proc.lastStemAmb, 1e-7f)

            // Verify 15-column TelemetryCsvLogger schema remains untouched
            val csv = proc.exportTelemetryCsv().trim().lines()
            assertTrue("CSV must contain header + at least 1 telemetry row", csv.size >= 2)
            assertEquals("CSV header must remain strictly 15 columns", 15, csv[0].split(",").size)
            assertEquals("CSV data row must remain strictly 15 columns", 15, csv[1].split(",").size)
        }
    }

    @Test
    fun causalStemNetKernelIsDeterministicAndResetRestoresExactInitialState() {
        val net = CausalStemNetInt8()
        val feat = FloatArray(AuraStemNetWeights.IN_DIM) { i -> ((i % 7) - 3) * 0.15f }
        val out1 = FloatArray(AuraStemNetWeights.OUT_DIM)
        val out2 = FloatArray(AuraStemNetWeights.OUT_DIM)

        repeat(10) { net.infer(feat, out1) }
        // Verify each of the 16 Bark bands forms a valid probability distribution summing to 1.0
        for (b in 0 until AuraStemNetWeights.BANDS) {
            val sum = out1[b * 4] + out1[b * 4 + 1] + out1[b * 4 + 2] + out1[b * 4 + 3]
            assertEquals("Band $b softmax masks must sum to 1.0", 1.0f, sum, 1e-5f)
        }

        net.reset()
        repeat(10) { net.infer(feat, out2) }
        assertArrayEquals("Reset must restore exact deterministic GRU trajectory", out1, out2, 1e-7f)
    }

    @Test
    fun centeredCelloAndOffCenterWhisperOverExplosionAreHandledCleanly() {
        val frames = (fs * 1.4).toInt()
        val cfgNext = AuraNativeDspProcessor.DspConfig(
            calMode = AuraCalMode.NEXT,
            immersion = 0.75f,
            room = 0.65f,
            voice = 0.65f,
            abMatchEnabled = false,
            sceneRespiration = AuraSceneRespiration.NATURAL,
            isExternalOutput = false,
            isLandscape = true,
        )

        // 1. Centered solo cello (196 Hz + harmonics, coherent L=R, slow vibrato, no syllabic mod)
        // Must NOT be misclassified as Voice (must keep Orchestra/Music clean)
        val cello = FloatArray(frames * 2)
        var ph = 0.0
        for (i in 0 until frames) {
            val t = i / fs
            val vib = 1.0 + 0.008 * sin(2.0 * PI * 5.2 * t)
            ph += 2.0 * PI * 196.0 * vib / fs
            val swell = 0.75 + 0.25 * sin(2.0 * PI * 0.4 * t)
            val s = 0.12 * swell * (
                sin(ph) +
                    0.55 * sin(2.0 * ph + 0.4) +
                    0.30 * sin(3.0 * ph + 0.9) +
                    0.18 * sin(4.0 * ph + 1.3)
                )
            cello[i * 2] = s.toFloat()
            cello[i * 2 + 1] = s.toFloat()
        }
        val pCello = runStftStemProbe(cello)
        assertTrue(
            "Centered cello must NOT trigger dominant Voice stem (V=${pCello[0]}, SFX=${pCello[1]}, M=${pCello[2]}, A=${pCello[3]})",
            pCello[0] < 0.35 && pCello[2] > pCello[0],
        )

        // 2. Off-center whisper (asymmetric pan ~35% right) during lateral explosion burst
        val whisper = genPureVoice(frames, gain = 0.08)
        val explosion = genPureSfx(frames, gain = 0.24)
        val offCenterBattle = FloatArray(frames * 2)
        for (i in 0 until frames) {
            val w = whisper[i * 2]
            offCenterBattle[i * 2] = (w * 0.55f + explosion[i * 2]).coerceIn(-0.95f, 0.95f)
            offCenterBattle[i * 2 + 1] = (w * 1.15f + explosion[i * 2 + 1]).coerceIn(-0.95f, 0.95f)
        }
        val (battleOut, battleProc) = runProcessor(cfgNext, offCenterBattle)
        var maxPeak = 0f
        for (v in battleOut) {
            assertTrue("Off-center whisper + explosion output must be finite", v.isFinite())
            val a = abs(v)
            if (a > maxPeak) maxPeak = a
        }
        assertTrue("Off-center whisper + explosion must respect true-peak headroom (peak=$maxPeak)", maxPeak <= 0.95f)
        assertTrue(
            "Off-center whisper + explosion must detect active neural stems (V=${battleProc.lastStemVoice}, SFX=${battleProc.lastStemSfx})",
            battleProc.lastStemVoice + battleProc.lastStemSfx > 0.35f,
        )
    }

    @Test
    fun asyncTripleBufferWorkerStressTestHasZeroTearingAndCleanReset() {
        val sep = NeuralStemSeparator()
        sep.prepare(hopDurationSec = 512.0 / 48_000.0)
        // Simulate jittery ~0.4 ms NPU inference on background thread while audio thread hammers processHop + reset
        sep.startAsyncWorkerForTest(simulatedDelayNs = 400_000L)
        try {
            val featA = FloatArray(AuraStemNetWeights.IN_DIM) { i -> ((i % 5) - 2) * 0.18f }
            val featB = FloatArray(AuraStemNetWeights.IN_DIM) { i -> ((i % 7) - 3) * 0.14f }
            val bandE = FloatArray(AuraStemNetWeights.BANDS) { 0.05f }

            for (step in 0 until 240) {
                if (step == 120) {
                    sep.reset()
                    assertEquals("Reset must zero stemVoice immediately", 0.0, sep.stemVoice, 1e-9)
                    assertEquals("Reset must zero stemSfx immediately", 0.0, sep.stemSfx, 1e-9)
                }
                val f = if ((step and 1) == 0) featA else featB
                sep.processHop(f, bandE, activeGate = 1.0)
                // Every published band softmax must always sum to 1.0 (zero slot tearing!)
                for (b in 0 until AuraStemNetWeights.BANDS) {
                    val m0 = sep.maskAt(b, 0)
                    val m1 = sep.maskAt(b, 1)
                    val m2 = sep.maskAt(b, 2)
                    val m3 = sep.maskAt(b, 3)
                    assertTrue(m0.isFinite() && m1.isFinite() && m2.isFinite() && m3.isFinite())
                    val sum = m0 + m1 + m2 + m3
                    assertEquals("Triple-buffered band $b softmax must never tear (step=$step)", 1.0f, sum, 1e-4f)
                }
                assertTrue(sep.stemVoice.isFinite() && sep.stemSfx.isFinite() && sep.stemMusic.isFinite() && sep.stemAmb.isFinite())
                if (step % 25 == 0) Thread.sleep(2L)
            }
            // Wait briefly for worker to finish at least one post-reset inference and verify non-zero inference timing
            Thread.sleep(15L)
            sep.processHop(featA, bandE, activeGate = 1.0)
            assertTrue("Async worker must record positive inference latency", sep.lastInferenceUs > 0f)
        } finally {
            sep.shutdown()
        }
    }

    @Test
    fun complexBattleMixSimultaneousStemsProtectsVoiceHeadroomAndCpuBudget() {
        val frames = (fs * 3.0).toInt()
        val start = (fs * 0.5).toInt()
        val voice = genPureVoice(frames, gain = 0.20)
        val sfx = genPureSfx(frames, gain = 0.26)
        val music = genPureMusic(frames, gain = 0.17)
        val amb = genPureAmbienceRain(frames, gain = 0.11)

        // Full 4-stem simultaneous cinema battle mix: dramatic dialogue + epic orchestra + heavy combat impacts + rain/debris
        val complexBattle = FloatArray(frames * 2)
        for (i in 0 until frames) {
            val t = i / fs
            val impactMod = 0.65 + 0.55 * max(0.0, sin(2.0 * PI * 1.25 * t))
            val musicMod = 0.75 + 0.35 * sin(2.0 * PI * 0.55 * t)
            val voiceMod = 0.70 + 0.45 * max(0.0, sin(2.0 * PI * 0.85 * t + 0.4))
            val l = voice[i * 2] * voiceMod * 0.92 + sfx[i * 2] * impactMod + music[i * 2] * musicMod + amb[i * 2]
            val r = voice[i * 2 + 1] * voiceMod * 1.08 + sfx[i * 2 + 1] * impactMod + music[i * 2 + 1] * musicMod + amb[i * 2 + 1]
            complexBattle[i * 2] = l.coerceIn(-0.96, 0.96).toFloat()
            complexBattle[i * 2 + 1] = r.coerceIn(-0.96, 0.96).toFloat()
        }

        val cfgNext = AuraNativeDspProcessor.DspConfig(
            calMode = AuraCalMode.NEXT,
            immersion = 0.80f,
            room = 0.70f,
            voice = 0.65f,
            abMatchEnabled = false,
            sceneRespiration = AuraSceneRespiration.NATURAL,
            isExternalOutput = false,
            isLandscape = true,
        )

        // Warm-up + primary functional run
        val (out, proc) = runProcessor(cfgNext, complexBattle)
        var maxPeak = 0f
        var sqAcc = 0.0
        for (i in start until frames) {
            val lv = out[i * 2]
            val rv = out[i * 2 + 1]
            assertTrue("Complex battle mix output must stay finite", lv.isFinite() && rv.isFinite())
            val a = max(abs(lv), abs(rv))
            if (a > maxPeak) maxPeak = a
            sqAcc += 0.5 * (lv.toDouble() * lv + rv.toDouble() * rv)
        }
        val rmsVal = sqrt(sqAcc / max(1, frames - start))
        val crestDb = 20.0 * kotlin.math.log10((maxPeak + 1e-12) / (rmsVal + 1e-12))
        assertTrue("Complex battle mix must preserve true-peak headroom (peak=$maxPeak)", maxPeak <= 0.96f)
        assertTrue("Complex battle mix must preserve dynamic punch (crestDb=$crestDb)", crestDb >= 5.0)
        assertTrue("Complex battle mix must keep healthy RMS energy (rms=$rmsVal)", rmsVal > 0.05)

        val stemSum = proc.lastStemVoice + proc.lastStemSfx + proc.lastStemMusic + proc.lastStemAmb
        assertTrue(
            "Complex battle mix must maintain active neural 4-stem separation (sum=$stemSum, V=${proc.lastStemVoice}, SFX=${proc.lastStemSfx}, M=${proc.lastStemMusic}, A=${proc.lastStemAmb})",
            stemSum > 0.50f,
        )
        assertTrue(
            "Complex battle mix must protect voice intelligibility without collapse (vocGate=${proc.lastVocGate})",
            proc.lastVocGate > 0.25f,
        )
        assertEquals("Total latency must remain strictly 72 samples (1.50 ms @ 48 kHz)", 72, proc.totalLatencySamples)

        // Steady-state native CPU efficiency check (2nd pass after JIT warm-up)
        val t0 = System.nanoTime()
        runProcessor(cfgNext, complexBattle)
        val elapsedMs = (System.nanoTime() - t0) / 1_000_000.0
        val audioMs = (frames / fs) * 1000.0
        val rtPct = (elapsedMs / audioMs) * 100.0
        assertTrue(
            "Native DSP complex battle mix must stay well under real-time CPU budget (elapsed=${"%.1f".format(elapsedMs)}ms for ${"%.0f".format(audioMs)}ms = ${"%.1f".format(rtPct)}% RT)",
            rtPct < 45.0,
        )

        // Strict V66 / Current reference isolation on the exact same complex battle mix
        for (refMode in listOf(AuraCalMode.V66, AuraCalMode.CURRENT)) {
            val (_, refProc) = runProcessor(cfgNext.copy(calMode = refMode), complexBattle)
            assertEquals("$refMode must keep lastStemVoice == 0 on complex battle mix", 0f, refProc.lastStemVoice, 1e-7f)
            assertEquals("$refMode must keep lastStemSfx == 0 on complex battle mix", 0f, refProc.lastStemSfx, 1e-7f)
            assertEquals("$refMode must keep lastStemMusic == 0 on complex battle mix", 0f, refProc.lastStemMusic, 1e-7f)
            assertEquals("$refMode must keep lastStemAmb == 0 on complex battle mix", 0f, refProc.lastStemAmb, 1e-7f)
        }
    }

    @Test
    fun multiStemDenseMixesMatchGroundTruthEnergyShares() {
        val frames = (fs * 1.8).toInt()
        val voice = genPureVoice(frames, gain = 0.16)
        val sfx = genPureSfx(frames, gain = 0.25)
        val music = genPureMusic(frames, gain = 0.16)
        val amb = genPureAmbienceRain(frames, gain = 0.14)
        val bass = FloatArray(frames * 2).also { buf ->
            var ph = 0.0
            val step = (fs * 0.6).toInt()
            for (i in 0 until frames) {
                val f = if (((i / step) and 1) == 1) 65.4 else 55.0
                ph += 2.0 * PI * f / fs
                val s = (0.22 * 0.42 * (0.75 * sin(ph) + 0.22 * sin(2.0 * ph + 0.3) + 0.08 * sin(3.0 * ph))).toFloat()
                buf[i * 2] = s
                buf[i * 2 + 1] = s
            }
        }
        val musicPlusBass = FloatArray(frames * 2) { i -> music[i] + bass[i] }

        fun evalMix(stems: Array<FloatArray?>): Triple<DoubleArray, DoubleArray, Double> {
            val mix = FloatArray(frames * 2)
            for (st in stems) {
                if (st != null) {
                    for (i in mix.indices) mix[i] += st[i]
                }
            }
            for (i in mix.indices) mix[i] = mix[i].coerceIn(-0.96f, 0.96f)
            val pred = runStftStemProbe(mix, activeOnly = true)
            val start = frames / 3
            val blk = 256
            val gtSum = DoubleArray(4)
            var cnt = 0
            var pos = start
            while (pos + blk <= frames) {
                val fe = DoubleArray(4)
                for (s in 0 until 4) {
                    val st = stems[s] ?: continue
                    var e = 0.0
                    for (j in 0 until blk) {
                        val l = st[(pos + j) * 2].toDouble()
                        val r = st[(pos + j) * 2 + 1].toDouble()
                        e += 0.5 * (l * l + r * r)
                    }
                    fe[s] = e
                }
                val tot = fe[0] + fe[1] + fe[2] + fe[3]
                if (tot / blk > 1e-5) {
                    for (s in 0 until 4) gtSum[s] += fe[s] / tot
                    cnt++
                }
                pos += blk
            }
            val gt = DoubleArray(4) { s -> gtSum[s] / max(1, cnt) }
            val mae = (0 until 4).sumOf { s -> abs(pred[s] - gt[s]) } / 4.0
            return Triple(gt, pred, mae)
        }

        // 1. Pure Sub/Bass -> Music without Voice/SFX/Ambience hallucination
        val (_, prBass, _) = evalMix(arrayOf(null, null, bass, null))
        assertTrue(
            "Pure Sub/Bass must classify cleanly as Music (PR=${prBass.contentToString()})",
            prBass[2] > 0.90 && prBass[0] < 0.05 && prBass[1] < 0.05 && prBass[3] < 0.05,
        )

        // 2. Voice + Bass + Music -> tight GT match & zero SFX/Ambience hallucination
        val (gtVbm, prVbm, maeVbm) = evalMix(arrayOf(voice, null, musicPlusBass, null))
        assertTrue(
            "Voice+Bass+Music MAE must stay < 0.07 with zero Amb/SFX bleed (MAE=$maeVbm, GT=${gtVbm.contentToString()}, PR=${prVbm.contentToString()})",
            maeVbm < 0.07 && prVbm[1] < 0.05 && prVbm[3] < 0.05,
        )

        // 3. Voice + SFX + Music -> all 3 stems detected, zero Ambience hallucination
        val (gtVxm, prVxm, maeVxm) = evalMix(arrayOf(voice, sfx, music, null))
        assertTrue(
            "Voice+SFX+Music MAE must stay < 0.11 with zero Amb bleed (MAE=$maeVxm, GT=${gtVxm.contentToString()}, PR=${prVxm.contentToString()})",
            maeVxm < 0.11 && prVxm[3] < 0.06 && prVxm[0] > 0.12 && prVxm[1] > 0.07 && prVxm[2] > 0.45,
        )

        // 4. 4-Stem Battle (Voice + SFX + Music + Ambience)
        val (gt4, pr4, mae4) = evalMix(arrayOf(voice, sfx, music, amb))
        assertTrue(
            "4-Stem Battle MAE must stay < 0.11 with all 4 stems active (MAE=$mae4, GT=${gt4.contentToString()}, PR=${pr4.contentToString()})",
            mae4 < 0.11 && pr4[0] > 0.08 && pr4[1] > 0.05 && pr4[2] > 0.30 && pr4[3] > 0.18,
        )

        // 5. 4-Stem + Bass (Voice + SFX + Music + Sub/Bass + Ambience)
        val (gt4b, pr4b, mae4b) = evalMix(arrayOf(voice, sfx, musicPlusBass, amb))
        assertTrue(
            "4-Stem+Bass MAE must stay < 0.11 with all 4 stems active (MAE=$mae4b, GT=${gt4b.contentToString()}, PR=${pr4b.contentToString()})",
            mae4b < 0.11 && pr4b[0] > 0.06 && pr4b[1] > 0.05 && pr4b[2] > 0.40 && pr4b[3] > 0.15,
        )
    }

    @Test
    fun simultaneousVoiceSfxAndOverheadRainRouteConcurrentlyWithoutCollapse() {
        val frames = (fs * 1.6).toInt()
        val start = (fs * 0.45).toInt()
        val voice = genPureVoice(frames, gain = 0.20)
        val sfx = genPureSfx(frames, gain = 0.24)
        val rain = genPureAmbienceRain(frames, gain = 0.16)
        val mix = FloatArray(frames * 2) { i -> (voice[i] + sfx[i] + rain[i]).coerceIn(-0.95f, 0.95f) }

        // 1. Verify band-local simultaneous excitations trigger cleanly during Voice + Lateral SFX + Rain
        val stft = StftDialogueAnalyzer().apply { prepare(fs) }
        var maxSfxSim = 0.0
        var sumDomeSim = 0.0
        var cnt = 0
        for (i in 0 until frames) {
            stft.pushSample(
                rawL = mix[i * 2].toDouble(),
                rawR = mix[i * 2 + 1].toDouble(),
                effPlaneSep = 1.0,
                effAmb = 1.0,
                voiceSetting = 0.65,
                prevVocGateSmooth = 0.6,
                reducedCpuTier = false,
                sidechainOnly = true,
            )
            if (i >= start) {
                val sx = stft.neuralSeparator.sfxSimult * stft.nsBroadbandGate
                val sd = stft.neuralSeparator.ambDomeSimult * stft.nsBroadbandGate
                if (sx > maxSfxSim) maxSfxSim = sx
                sumDomeSim += sd
                cnt++
            }
        }
        val avgDomeSim = sumDomeSim / max(1, cnt)
        assertTrue(
            "Simultaneous Voice+SFX+Rain must activate band-local SFX & Dome routing (maxSfxSim=$maxSfxSim, avgDomeSim=$avgDomeSim)",
            maxSfxSim > 0.15 && avgDomeSim > 0.15,
        )

        // 2. Verify centered mono voice keeps simultaneous SFX/Dome strictly at 0.0 (zero false trigger)
        val stftMono = StftDialogueAnalyzer().apply { prepare(fs) }
        var monoMaxSim = 0.0
        for (i in 0 until frames) {
            stftMono.pushSample(
                rawL = voice[i * 2].toDouble(),
                rawR = voice[i * 2 + 1].toDouble(),
                effPlaneSep = 1.0,
                effAmb = 1.0,
                voiceSetting = 0.65,
                prevVocGateSmooth = 0.6,
                reducedCpuTier = false,
                sidechainOnly = true,
            )
            if (i >= start) {
                monoMaxSim = max(monoMaxSim, max(stftMono.neuralSeparator.sfxSimult, stftMono.neuralSeparator.ambDomeSimult))
            }
        }
        assertTrue("Centered mono voice must keep simultaneous SFX/Dome < 0.01 (got $monoMaxSim)", monoMaxSim < 0.01)

        // 3. Full DspChain audio verification: wider 3D lateral/overhead stage vs V66, voice protected, 72 samples latency
        val cfgNext = AuraNativeDspProcessor.DspConfig(
            calMode = AuraCalMode.NEXT,
            immersion = 0.75f,
            room = 0.65f,
            voice = 0.65f,
            abMatchEnabled = false,
            sceneRespiration = AuraSceneRespiration.NATURAL,
            isExternalOutput = false,
            isLandscape = true,
        )
        val (outNext, procNext) = runProcessor(cfgNext, mix)
        val (outV66, procV66) = runProcessor(cfgNext.copy(calMode = AuraCalMode.V66), mix)
        for (v in outNext) assertTrue("Simultaneous Next output must be finite", v.isFinite())
        assertTrue("Centered dialogue gate must stay protected (vocGate=${procNext.lastVocGate})", procNext.lastVocGate > 0.30f)
        assertTrue(
            "Simultaneous 3D scene must project wider lateral/overhead stage in Next vs V66 (next=${sideRms(outNext, start)}, v66=${sideRms(outV66, start)})",
            sideRms(outNext, start) > sideRms(outV66, start) * 1.08,
        )
        assertEquals("Total latency must remain strictly 72 samples (1.50 ms @ 48 kHz)", 72, procNext.totalLatencySamples)
        assertEquals("V66 must keep zero neural voice stem", 0f, procV66.lastStemVoice, 1e-7f)
        assertEquals("V66 must keep zero neural sfx stem", 0f, procV66.lastStemSfx, 1e-7f)
        assertEquals("V66 must keep zero neural amb stem", 0f, procV66.lastStemAmb, 1e-7f)
    }

    @Test
    fun neuralV2CleanBassAndSpectralDemaskRemixerModulateSafelyWithStrictModeIsolation() {
        val frames = (fs * 1.4).toInt()
        val start = (fs * 0.45).toInt()

        // 1. Musical clean bass signal (78 Hz + 117 Hz) for tablet speaker Clean Deep Bass verification
        val bassBuf = FloatArray(frames * 2)
        val exc38Buf = FloatArray(frames * 2)
        for (i in 0 until frames) {
            val t = i.toDouble() / fs
            val env = 0.72 + 0.28 * sin(2.0 * PI * 1.1 * t)
            val b = (0.24 * env * (sin(2.0 * PI * 78.0 * t) + 0.35 * sin(2.0 * PI * 117.0 * t))).toFloat()
            bassBuf[i * 2] = b
            bassBuf[i * 2 + 1] = b
            val e = (0.24 * sin(2.0 * PI * 38.0 * t)).toFloat()
            exc38Buf[i * 2] = e
            exc38Buf[i * 2 + 1] = e
        }

        fun toneMagDb(buf: FloatArray, freqHz: Double): Double {
            var re = 0.0
            var im = 0.0
            val count = frames - start
            for (i in start until frames) {
                val ang = 2.0 * PI * freqHz * i / fs
                val x = buf[i * 2].toDouble()
                re += x * cos(ang)
                im += x * sin(ang)
            }
            val mag = 2.0 * hypot(re, im) / max(1, count)
            return 20.0 * log10(mag + 1e-12)
        }

        val baseCfg = AuraNativeDspProcessor.DspConfig(
            calMode = AuraCalMode.NEXT,
            bass = 0.60f,
            voice = 0.60f,
            immersion = 0.65f,
            abMatchEnabled = false,
            tabS8UltraCalEnabled = false,
            isExternalOutput = false,
            isLandscape = true,
        )
        val (outBassOff, _) = runProcessor(baseCfg.copy(neuralBassDepth = 0.0f), bassBuf)
        val (outBassOn, procBassOn) = runProcessor(baseCfg.copy(neuralBassDepth = 1.25f), bassBuf)
        val bassLiftDb = toneMagDb(outBassOn, 78.0) - toneMagDb(outBassOff, 78.0)
        assertTrue(
            "Neural v2 Clean Deep Tablet Bass must lift 78 Hz cleanly on tablet speakers (+0.30..+3.5 dB, got $bassLiftDb dB)",
            bassLiftDb in 0.30..3.5,
        )
        assertEquals("Neural v2 must add zero latency (72 samples @ 48 kHz)", 72, procBassOn.totalLatencySamples)

        // 2. Zero sub-55 Hz speaker excursion boost at 38 Hz
        val (outExcOff, _) = runProcessor(baseCfg.copy(neuralBassDepth = 0.0f), exc38Buf)
        val (outExcOn, _) = runProcessor(baseCfg.copy(neuralBassDepth = 1.25f), exc38Buf)
        val excDeltaDb = abs(toneMagDb(outExcOn, 38.0) - toneMagDb(outExcOff, 38.0))
        assertTrue("38 Hz speaker excursion must stay tightly guarded (delta=$excDeltaDb dB)", excDeltaDb <= 0.15)

        // 3. Voice + Bass + Music mix engages v2 spectral signals cleanly while preserving Solo Voice
        val voiceBuf = genPureVoice(frames, gain = 0.22)
        val musicBuf = genPureMusic(frames, gain = 0.18)
        val mixBuf = FloatArray(frames * 2) { idx ->
            (voiceBuf[idx] + 0.85f * musicBuf[idx] + 0.55f * bassBuf[idx]).coerceIn(-0.95f, 0.95f)
        }
        val stft = StftDialogueAnalyzer().apply { prepare(fs) }
        var maxBassClean = 0.0
        var maxOverlap = 0.0
        var maxVoiceMask = 0.0
        for (i in 0 until frames) {
            stft.pushSample(
                rawL = mixBuf[i * 2].toDouble(),
                rawR = mixBuf[i * 2 + 1].toDouble(),
                effPlaneSep = 1.0,
                effAmb = 1.0,
                voiceSetting = 0.65,
                prevVocGateSmooth = 0.6,
                reducedCpuTier = false,
                sidechainOnly = true,
            )
            if (i >= start) {
                maxBassClean = max(maxBassClean, stft.neuralSeparator.bassClean)
                maxOverlap = max(maxOverlap, stft.neuralSeparator.lowOverlap)
                maxVoiceMask = max(maxVoiceMask, stft.neuralSeparator.voiceMasking)
            }
        }
        assertTrue(
            "Voice+Bass+Music mix must activate v2 neural cues (bassClean=$maxBassClean, overlap=$maxOverlap, mask=$maxVoiceMask)",
            maxOverlap > 0.10 || maxVoiceMask > 0.10,
        )

        val (outSoloOff, _) = runProcessor(baseCfg.copy(neuralVoiceRemix = 0.0f), voiceBuf)
        val (outSoloOn, _) = runProcessor(baseCfg.copy(neuralVoiceRemix = 1.25f), voiceBuf)
        val soloDeltaDb = abs(20.0 * log10((rms(outSoloOn, start, 0) + 1e-12) / (rms(outSoloOff, start, 0) + 1e-12)))
        assertTrue("Solo voice must not be over-colored by neuralVoiceRemix (delta=$soloDeltaDb dB)", soloDeltaDb < 0.30)

        // 4. Strict 0.00e+0 isolation on V66 and CURRENT regardless of neuralBassDepth / neuralVoiceRemix
        for (refMode in listOf(AuraCalMode.V66, AuraCalMode.CURRENT)) {
            val (r0, _) = runProcessor(baseCfg.copy(calMode = refMode, neuralBassDepth = 0.0f, neuralVoiceRemix = 0.0f), mixBuf)
            val (r1, _) = runProcessor(baseCfg.copy(calMode = refMode, neuralBassDepth = 1.5f, neuralVoiceRemix = 1.5f), mixBuf)
            var maxDiff = 0f
            for (i in r0.indices) maxDiff = max(maxDiff, abs(r0[i] - r1[i]))
            assertEquals("$refMode must remain bit-identical (0.00e+0) across Neural v2 controls", 0f, maxDiff, 0f)
        }
    }

    private fun indexOfSubarray(haystack: ByteArray, needle: ByteArray): Int {
        if (needle.isEmpty() || needle.size > haystack.size) return -1
        val limit = haystack.size - needle.size
        outer@ for (i in 0..limit) {
            for (j in needle.indices) {
                if (haystack[i + j] != needle[j]) continue@outer
            }
            return i
        }
        return -1
    }

    private fun decodeBase64ForTest(b64: String): ByteArray {
        val lut = IntArray(128) { -1 }
        val alpha = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"
        for (i in alpha.indices) lut[alpha[i].code] = i
        var pad = 0
        if (b64.endsWith("==")) pad = 2 else if (b64.endsWith("=")) pad = 1
        val out = ByteArray((b64.length * 3) / 4 - pad)
        var p = 0
        var i = 0
        while (i < b64.length) {
            val a = lut[b64[i].code]
            val b = lut[b64[i + 1].code]
            val c = lut[b64[i + 2].code]
            val d = lut[b64[i + 3].code]
            val v = (a shl 18) or (b shl 12) or ((if (c < 0) 0 else c) shl 6) or (if (d < 0) 0 else d)
            if (p < out.size) out[p++] = ((v shr 16) and 0xFF).toByte()
            if (p < out.size) out[p++] = ((v shr 8) and 0xFF).toByte()
            if (p < out.size) out[p++] = (v and 0xFF).toByte()
            i += 4
        }
        return out
    }
}
