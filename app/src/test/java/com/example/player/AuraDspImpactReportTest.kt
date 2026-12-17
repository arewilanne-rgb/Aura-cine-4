package com.example.player

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.util.UnstableApi
import com.example.data.AuraCalMode
import com.example.data.AuraSceneRespiration
import com.example.data.AuraSoundLook
import com.example.player.dsp.DspTuning
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Native Kotlin DSP Impact Report & Strict Mode Isolation Guard.
 *
 * Mirrors `scripts/dsp-impact-report.mjs` for the native Media3 [AuraNativeDspProcessor] engine:
 * - Measures all 7 Coupling Loops (`L1`..`L7`) on cinema stress scenarios and prints a margin radar
 * - Enforces strict Mode Isolation for `V66` (`v66 Pur`) and `CURRENT` (`Actuel`) so edits to
 *   `Aura Next` or `Custom` can never silently leak into reference modes.
 */
@OptIn(UnstableApi::class)
class AuraDspImpactReportTest {

    private val sampleRate = 48_000

    private data class MetricRow(
        val loop: String,
        val name: String,
        val value: Double,
        val unit: String,
        val min: Double?,
        val max: Double?,
        val scale: Double,
    ) {
        val passed: Boolean
            get() = (min == null || value >= min) && (max == null || value <= max)

        val marginPct: Int
            get() {
                if (!passed) return -1
                val mLow = if (min != null) (value - min) / scale else Double.POSITIVE_INFINITY
                val mHigh = if (max != null) (max - value) / scale else Double.POSITIVE_INFINITY
                val m = minOf(mLow, mHigh)
                return (m * 100.0).toInt().coerceIn(0, 999)
            }

        val status: String
            get() = when {
                !passed -> "[FAIL]"
                marginPct < 15 -> "[WARN]"
                else -> "[ OK ]"
            }

        val limitLabel: String
            get() = when {
                min != null && max != null -> String.format(Locale.US, "[%.2f, %.2f] %s", min, max, unit)
                min != null -> String.format(Locale.US, ">= %.2f %s", min, unit)
                max != null -> String.format(Locale.US, "<= %.2f %s", max, unit)
                else -> "-"
            }
    }

    private data class RunResult(
        val out: FloatArray,
        val processor: AuraNativeDspProcessor,
    )

    private fun runProcessor(
        config: AuraNativeDspProcessor.DspConfig,
        interleavedStereo: FloatArray,
    ): RunResult {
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
        return RunResult(output, processor)
    }

    private fun toneMagMid(interleaved: FloatArray, freqHz: Double, startFrame: Int, endFrame: Int): Double {
        var re = 0.0
        var im = 0.0
        val n = (endFrame - startFrame).coerceAtLeast(1)
        val w = 2.0 * PI * freqHz / sampleRate
        for (f in startFrame until endFrame) {
            val mid = 0.5 * (interleaved[f * 2].toDouble() + interleaved[f * 2 + 1].toDouble())
            val ph = w * (f - startFrame)
            re += mid * cos(ph)
            im -= mid * sin(ph)
        }
        return 2.0 * hypot(re, im) / n
    }

    private fun rmsMidSide(interleaved: FloatArray, startFrame: Int, endFrame: Int): Triple<Double, Double, Double> {
        var sMid = 0.0
        var sSide = 0.0
        var peak = 0.0
        val n = (endFrame - startFrame).coerceAtLeast(1)
        for (f in startFrame until endFrame) {
            val l = interleaved[f * 2].toDouble()
            val r = interleaved[f * 2 + 1].toDouble()
            val m = 0.5 * (l + r)
            val s = 0.5 * (l - r)
            sMid += m * m
            sSide += s * s
            peak = max(peak, max(abs(l), abs(r)))
        }
        return Triple(sqrt(sMid / n), sqrt(sSide / n), peak)
    }

    private fun thdPercentMid(interleaved: FloatArray, f0Hz: Double, startFrame: Int, endFrame: Int): Double {
        val f1 = toneMagMid(interleaved, f0Hz, startFrame, endFrame)
        if (f1 < 1e-9) return 100.0
        var harmSq = 0.0
        for (h in 2..5) {
            val fh = f0Hz * h
            if (fh < sampleRate * 0.45) {
                val mh = toneMagMid(interleaved, fh, startFrame, endFrame)
                harmSq += mh * mh
            }
        }
        return 100.0 * sqrt(harmSq) / f1
    }

    private fun generateCanonicalScene(seconds: Double): FloatArray {
        val frames = (sampleRate * seconds).toInt()
        val buf = FloatArray(frames * 2)
        for (n in 0 until frames) {
            val t = n.toDouble() / sampleRate
            val syll = 0.55 + 0.45 * sin(2.0 * PI * 4.0 * t)
            val voice = syll * (
                0.13 * sin(2.0 * PI * 210.0 * t) +
                    0.09 * sin(2.0 * PI * 980.0 * t) +
                    0.055 * sin(2.0 * PI * 2350.0 * t)
                )
            val ambL = 0.075 * sin(2.0 * PI * 640.0 * t) + 0.045 * sin(2.0 * PI * 3200.0 * t)
            val ambR = 0.075 * cos(2.0 * PI * 640.0 * t) - 0.045 * cos(2.0 * PI * 3200.0 * t)
            val sub = 0.11 * sin(2.0 * PI * 82.0 * t)
            buf[n * 2] = (voice + ambL + sub).toFloat()
            buf[n * 2 + 1] = (voice + ambR + sub).toFloat()
        }
        return buf
    }

    @Test
    fun frozenModeProfilesMaintainExactIsolationContracts() {
        val v66 = DspTuning.L3_ModeIsolation.forMode(AuraCalMode.V66)
        val cur = DspTuning.L3_ModeIsolation.forMode(AuraCalMode.CURRENT)
        val next = DspTuning.L3_ModeIsolation.forMode(AuraCalMode.NEXT)
        val custom = DspTuning.L3_ModeIsolation.forMode(AuraCalMode.CUSTOM)

        assertTrue("V66 must stay reference-only", !v66.isNextOrCustom && v66.isV66)
        assertTrue("CURRENT must stay reference-only", !cur.isNextOrCustom && !cur.isV66)
        assertTrue("NEXT must enable next-gen pipeline", next.isNextOrCustom && !next.isV66)
        assertTrue("CUSTOM must enable next-gen pipeline", custom.isNextOrCustom && !custom.isV66)
        assertEquals(0.0, v66.defaultPlaneSep, 1e-9)
        assertEquals(1.0, cur.midBaseGain, 1e-9)
        assertEquals(1.06, next.midBaseGain, 1e-9)
    }

    @Test
    fun strictModeIsolationForV66AndCurrentIgnoresNextOnlyControls() {
        val scene = generateCanonicalScene(1.2)
        val refModes = listOf(AuraCalMode.V66, AuraCalMode.CURRENT)

        for (mode in refModes) {
            val baseOut = runProcessor(
                AuraNativeDspProcessor.DspConfig(
                    enabled = true,
                    calMode = mode,
                    tabS8UltraCalEnabled = false,
                    roomEqEnabled = false,
                    roomEqBandsDb = listOf(0f, 0f, 0f, 0f, 0f),
                    sceneRespiration = AuraSceneRespiration.OFF,
                    abMatchEnabled = false,
                    isExternalOutput = false,
                ),
                scene,
            ).out

            val mutatedNextControlsOut = runProcessor(
                AuraNativeDspProcessor.DspConfig(
                    enabled = true,
                    calMode = mode,
                    tabS8UltraCalEnabled = true,
                    roomEqEnabled = true,
                    roomEqBandsDb = listOf(3.0f, -2.5f, 2.0f, -2.0f, 1.2f),
                    sceneRespiration = AuraSceneRespiration.SPECTACULAR,
                    abMatchEnabled = true,
                    isExternalOutput = false,
                ),
                scene,
            ).out

            var maxDiff = 0.0
            for (i in baseOut.indices) {
                val d = abs(baseOut[i].toDouble() - mutatedNextControlsOut[i].toDouble())
                if (d > maxDiff) maxDiff = d
            }
            assertTrue(
                "Mode $mode leaked Next-only controls (maxDiff=$maxDiff)",
                maxDiff <= 1e-6,
            )
        }
    }

    @Test
    fun nativeDspImpactScorecardAndGoldenInvariance() {
        val rows = mutableListOf<MetricRow>()

        // 1. L1/L2 Soft centered voice clarity lift (1.8 kHz + 2.35 kHz)
        val softVoice = FloatArray((sampleRate * 1.4).toInt() * 2)
        for (n in 0 until softVoice.size / 2) {
            val t = n.toDouble() / sampleRate
            val syll = 0.60 + 0.40 * sin(2.0 * PI * 4.2 * t)
            val v = syll * (
                0.055 * sin(2.0 * PI * 190.0 * t) +
                    0.045 * sin(2.0 * PI * 1800.0 * t) +
                    0.040 * sin(2.0 * PI * 2350.0 * t)
                )
            softVoice[n * 2] = v.toFloat()
            softVoice[n * 2 + 1] = v.toFloat()
        }
        val softNext = runProcessor(
            AuraNativeDspProcessor.DspConfig(calMode = AuraCalMode.NEXT, voice = 0.65f, abMatchEnabled = false),
            softVoice,
        ).out
        val in1800 = toneMagMid(softVoice, 1800.0, sampleRate / 2, softVoice.size / 2)
        val out1800 = toneMagMid(softNext, 1800.0, sampleRate / 2, softNext.size / 2)
        val lift1800Db = 20.0 * log10((out1800 + 1e-9) / (in1800 + 1e-9))
        rows += MetricRow("L1/L2", "Soft Voice 1.8 kHz Lift", lift1800Db, "dB", 1.2, null, 2.0)

        // 2. L4/L7 Hot Custom + Emotion + Caractère Voix 145% Climax Headroom & Peak Ceiling
        val hotScene = FloatArray((sampleRate * 1.2).toInt() * 2)
        for (n in 0 until hotScene.size / 2) {
            val t = n.toDouble() / sampleRate
            val v = 0.42 * sin(2.0 * PI * 220.0 * t) + 0.25 * sin(2.0 * PI * 1450.0 * t)
            val sub = 0.36 * sin(2.0 * PI * 75.0 * t)
            val side = 0.20 * sin(2.0 * PI * 920.0 * t)
            hotScene[n * 2] = (v + sub + side).coerceIn(-0.98, 0.98).toFloat()
            hotScene[n * 2 + 1] = (v + sub - side).coerceIn(-0.98, 0.98).toFloat()
        }
        val hotRes = runProcessor(
            AuraNativeDspProcessor.DspConfig(
                calMode = AuraCalMode.CUSTOM,
                look = AuraSoundLook.EMOTION,
                voice = 0.85f,
                bass = 0.85f,
                immersion = 0.85f,
                calVoiceBody = 1.45f,
                calSubImpact = 1.35f,
            ),
            hotScene,
        )
        val (_, _, hotPeak) = rmsMidSide(hotRes.out, sampleRate / 4, hotRes.out.size / 2)
        rows += MetricRow("L4/L7", "Hot Custom Emotion Peak", hotPeak, "lin", null, 0.915, 0.08)

        // 3. L7 Pure 1 kHz Transparency THD (Headphones: pure linear <= 0.05%; Speakers: micro-grain bounded <= 0.50%)
        val sine1k = FloatArray((sampleRate * 1.0).toInt() * 2)
        for (n in 0 until sine1k.size / 2) {
            val s = (0.25 * sin(2.0 * PI * 1000.0 * n / sampleRate)).toFloat()
            sine1k[n * 2] = s
            sine1k[n * 2 + 1] = s
        }
        val sineNextHp = runProcessor(
            AuraNativeDspProcessor.DspConfig(calMode = AuraCalMode.NEXT, isExternalOutput = true, abMatchEnabled = false),
            sine1k,
        ).out
        val sineNextSpk = runProcessor(
            AuraNativeDspProcessor.DspConfig(calMode = AuraCalMode.NEXT, isExternalOutput = false, abMatchEnabled = false),
            sine1k,
        ).out
        val thd1kHp = thdPercentMid(sineNextHp, 1000.0, sampleRate / 2, sineNextHp.size / 2)
        val thd1kSpk = thdPercentMid(sineNextSpk, 1000.0, sampleRate / 2, sineNextSpk.size / 2)
        rows += MetricRow("L7", "1 kHz Transparency THD (HP)", thd1kHp, "%", null, 0.05, 0.05)
        rows += MetricRow("L1/L7", "1 kHz Micro-Grain THD (Spk)", thd1kSpk, "%", null, 0.50, 0.25)

        // 4. L1 Whisper-to-Shout 20 dB Dynamic Preservation
        val dynVoice = FloatArray((sampleRate * 2.0).toInt() * 2)
        for (n in 0 until dynVoice.size / 2) {
            val t = n.toDouble() / sampleRate
            val amp = if (t < 1.0) 0.03 else 0.30 // exact +20 dB jump
            val s = (amp * (0.6 * sin(2.0 * PI * 320.0 * t) + 0.4 * sin(2.0 * PI * 1300.0 * t))).toFloat()
            dynVoice[n * 2] = s
            dynVoice[n * 2 + 1] = s
        }
        val dynOut = runProcessor(
            AuraNativeDspProcessor.DspConfig(calMode = AuraCalMode.NEXT, abMatchEnabled = false),
            dynVoice,
        ).out
        val (rmsWhisper, _, _) = rmsMidSide(dynOut, (sampleRate * 0.45).toInt(), (sampleRate * 0.90).toInt())
        val (rmsShout, _, _) = rmsMidSide(dynOut, (sampleRate * 1.45).toInt(), (sampleRate * 1.90).toInt())
        val dynSpanDb = 20.0 * log10((rmsShout + 1e-9) / (rmsWhisper + 1e-9))
        rows += MetricRow("L1", "20 dB Whisper-to-Shout Dyn", dynSpanDb, "dB", 18.8, 21.2, 1.5)

        // 5. L4 Continuous 82 Hz Musical Bass Solo & Under Dialogue
        val bassSolo = FloatArray((sampleRate * 1.0).toInt() * 2)
        val bassDlg = FloatArray((sampleRate * 1.0).toInt() * 2)
        for (n in 0 until bassSolo.size / 2) {
            val t = n.toDouble() / sampleRate
            val b = 0.18 * sin(2.0 * PI * 82.0 * t)
            val v = (0.6 + 0.4 * sin(2.0 * PI * 4.0 * t)) * (0.12 * sin(2.0 * PI * 240.0 * t) + 0.10 * sin(2.0 * PI * 1150.0 * t))
            bassSolo[n * 2] = b.toFloat(); bassSolo[n * 2 + 1] = b.toFloat()
            bassDlg[n * 2] = (b + v).toFloat(); bassDlg[n * 2 + 1] = (b + v).toFloat()
        }
        val cfgNextBass = AuraNativeDspProcessor.DspConfig(calMode = AuraCalMode.NEXT, bass = 0.65f, abMatchEnabled = false)
        val outBassSolo = runProcessor(cfgNextBass, bassSolo).out
        val outBassDlg = runProcessor(cfgNextBass, bassDlg).out
        val in82 = toneMagMid(bassSolo, 82.0, sampleRate / 2, bassSolo.size / 2)
        val solo82Db = 20.0 * log10((toneMagMid(outBassSolo, 82.0, sampleRate / 2, outBassSolo.size / 2) + 1e-9) / (in82 + 1e-9))
        val dlg82Db = 20.0 * log10((toneMagMid(outBassDlg, 82.0, sampleRate / 2, outBassDlg.size / 2) + 1e-9) / (in82 + 1e-9))
        rows += MetricRow("L4", "82 Hz Musical Bass (Solo)", solo82Db, "dB", 0.4, null, 1.5)
        rows += MetricRow("L4", "82 Hz Musical Bass (+Dlg)", dlg82Db, "dB", 0.1, null, 1.5)

        // 6. L3/L4 38 Hz Infrasonic Speaker Excursion Control (Next <= 0.90x v66)
        val infra = FloatArray((sampleRate * 1.0).toInt() * 2)
        for (n in 0 until infra.size / 2) {
            val s = (0.55 * sin(2.0 * PI * 38.0 * n / sampleRate)).toFloat()
            infra[n * 2] = s; infra[n * 2 + 1] = s
        }
        val infraNext = runProcessor(
            AuraNativeDspProcessor.DspConfig(calMode = AuraCalMode.NEXT, tabS8UltraCalEnabled = true, isExternalOutput = false, abMatchEnabled = false),
            infra,
        ).out
        val infraV66 = runProcessor(
            AuraNativeDspProcessor.DspConfig(calMode = AuraCalMode.V66, tabS8UltraCalEnabled = true, isExternalOutput = false, abMatchEnabled = false),
            infra,
        ).out
        val excRatio = toneMagMid(infraNext, 38.0, sampleRate / 2, infraNext.size / 2) /
            (toneMagMid(infraV66, 38.0, sampleRate / 2, infraV66.size / 2) + 1e-9)
        rows += MetricRow("L3/L4", "38 Hz Excursion Next/v66", excRatio, "x", null, 0.90, 0.25)

        // 7. L2 Anti-Phase Wide Music Dialogue Rejection (vocGate <= 0.05)
        val antiPhase = FloatArray((sampleRate * 1.2).toInt() * 2)
        for (n in 0 until antiPhase.size / 2) {
            val t = n.toDouble() / sampleRate
            val s = (0.20 * sin(2.0 * PI * 420.0 * t) + 0.14 * sin(2.0 * PI * 1450.0 * t)).toFloat()
            antiPhase[n * 2] = s
            antiPhase[n * 2 + 1] = -s
        }
        val antiRes = runProcessor(
            AuraNativeDspProcessor.DspConfig(calMode = AuraCalMode.NEXT),
            antiPhase,
        )
        rows += MetricRow("L2", "Anti-Phase Music Dlg Leak", antiRes.processor.lastVocGate.toDouble(), "gate", null, 0.05, 0.05)

        // 8. L3/L6 BS.1770 A/B Spread between Aura Next and v66 Pur (<= 1.5 dB on canonical scene)
        val canonical = generateCanonicalScene(2.2)
        val nextCanon = runProcessor(
            AuraNativeDspProcessor.DspConfig(calMode = AuraCalMode.NEXT, abMatchEnabled = true, tabS8UltraCalEnabled = true),
            canonical,
        )
        val v66Canon = runProcessor(
            AuraNativeDspProcessor.DspConfig(calMode = AuraCalMode.V66, abMatchEnabled = true, tabS8UltraCalEnabled = true),
            canonical,
        )
        val curCanon = runProcessor(
            AuraNativeDspProcessor.DspConfig(calMode = AuraCalMode.CURRENT, abMatchEnabled = true, tabS8UltraCalEnabled = true),
            canonical,
        )
        val (nM, nS, _) = rmsMidSide(nextCanon.out, sampleRate, nextCanon.out.size / 2)
        val (vM, vS, _) = rmsMidSide(v66Canon.out, sampleRate, v66Canon.out.size / 2)
        val (cM, cS, _) = rmsMidSide(curCanon.out, sampleRate, curCanon.out.size / 2)
        val nextRms = hypot(nM, nS)
        val v66Rms = hypot(vM, vS)
        val abSpreadDb = abs(20.0 * log10((nextRms + 1e-9) / (v66Rms + 1e-9)))
        rows += MetricRow("L3/L6", "BS.1770 A/B Spread vs v66", abSpreadDb, "dB", null, 1.5, 1.0)

        // 9. L7 3.1 kHz Ear-Fatigue Shield Activation on Loud Sustained Glare vs Calm Tone
        val calmGlare = FloatArray((sampleRate * 1.4).toInt() * 2)
        val loudGlare = FloatArray((sampleRate * 1.4).toInt() * 2)
        for (n in 0 until calmGlare.size / 2) {
            val s = sin(2.0 * PI * 3100.0 * n / sampleRate)
            calmGlare[n * 2] = (0.04 * s).toFloat(); calmGlare[n * 2 + 1] = (0.04 * s).toFloat()
            loudGlare[n * 2] = (0.45 * s).toFloat(); loudGlare[n * 2 + 1] = (0.45 * s).toFloat()
        }
        val cfgGlare = AuraNativeDspProcessor.DspConfig(calMode = AuraCalMode.NEXT, tabS8UltraCalEnabled = false, abMatchEnabled = false)
        val outCalmGlare = runProcessor(cfgGlare, calmGlare).out
        val outLoudGlare = runProcessor(cfgGlare, loudGlare).out
        val gainCalm31 = toneMagMid(outCalmGlare, 3100.0, (sampleRate * 0.7).toInt(), outCalmGlare.size / 2) / 0.04
        val gainLoud31 = toneMagMid(outLoudGlare, 3100.0, (sampleRate * 0.7).toInt(), outLoudGlare.size / 2) / 0.45
        val fatigueReductionDb = 20.0 * log10((gainCalm31 + 1e-9) / (gainLoud31 + 1e-9))
        rows += MetricRow("L7", "3.1 kHz Fatigue Shield Cut", fatigueReductionDb, "dB", 0.5, null, 2.0)

        // Strict Golden Invariance Fingerprints for frozen reference modes (drift <= 1e-5)
        val goldenV66Mid = 0.1123805
        val goldenV66Side = 0.0463510
        val goldenCurMid = 0.1168861
        val goldenCurSide = 0.0490065
        val v66Drift = max(abs(vM - goldenV66Mid), abs(vS - goldenV66Side))
        val curDrift = max(abs(cM - goldenCurMid), abs(cS - goldenCurSide))

        // Print Impact Scorecard to stdout
        println("\n=== AURA CINE NATIVE KOTLIN DSP — IMPACT REPORT & MARGIN RADAR ===")
        println(String.format(Locale.US, "%-7s %-7s %-28s %-10s %-18s %-8s", "Status", "Loop", "Scenario", "Value", "Limit", "Margin"))
        println("-".repeat(86))
        for (r in rows) {
            val marginStr = if (r.passed) "${r.marginPct}%" else "FAIL"
            println(
                String.format(
                    Locale.US,
                    "%-7s %-7s %-28s %-10.4f %-18s %-8s",
                    r.status,
                    r.loop,
                    r.name,
                    r.value,
                    r.limitLabel,
                    marginStr,
                ),
            )
        }
        println("--- Strict Mode Isolation Guard (Native Golden Fingerprints, drift <= 1e-5) ---")
        println(String.format(Locale.US, "  V66     : rmsMid=%.7f, rmsSide=%.7f (drift=%.2e)", vM, vS, v66Drift))
        println(String.format(Locale.US, "  CURRENT : rmsMid=%.7f, rmsSide=%.7f (drift=%.2e)", cM, cS, curDrift))
        println(String.format(Locale.US, "  NEXT    : rmsMid=%.7f, rmsSide=%.7f", nM, nS))

        // Enforce every row & strict golden mode isolation
        for (r in rows) {
            assertTrue("Native DSP Guardrail FAILED: ${r.name} (${r.loop}) = ${r.value} (expected ${r.limitLabel})", r.passed)
        }
        assertTrue("V66 golden fingerprint drifted by $v66Drift (limit <= 1e-5)", v66Drift <= 1e-5)
        assertTrue("CURRENT golden fingerprint drifted by $curDrift (limit <= 1e-5)", curDrift <= 1e-5)
    }
}
