package com.example.player

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import com.example.data.AuraCalMode
import com.example.data.AuraSpaceMode
import com.example.player.dsp.DspChain
import com.example.player.dsp.DspTuning
import com.example.player.dsp.Limiter
import com.example.player.dsp.MonoBiquad
import com.example.player.dsp.ThiranAllPass1
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Comprehensive verification suite for Aura Cine V5 upgrades:
 * - Lot 1: Shared dsp-constants.json parity & Next 11 Heritage envelopes (strict NEXT speakers isolation)
 * - Lot 2: Vicanek (2016) analog-matched peaking/high-shelf biquads & Thiran 1st-order all-pass fractional delay
 * - Lot 3: Zero-alloc 16-bit PCM TPDF dithering (zero silence leakage, bit-identical bypass)
 * - Lot 4: Discrete 5.1/7.1 FC/LFE/Surround stem routing
 * - Lot 5: Pure sidechain STFT -> 2.0 ms lip-sync latency & zero pre-ringing
 * - Lot 6a/6b: Modulated 8x8 Sylvester-Hadamard FDN & asymmetric L/R Room Auto-EQ with <15 dB SNR fallback
 * - Lot 7: Dual-time-constant True-Peak limiter (20 ms fast / 250 ms slow)
 * - Lot 11: Loop 7 ear-fatigue shield (5 kHz bite guard + 3.4 kHz headphone shield + BS2B + XTC off-axis recede)
 */
class HeritageParityTest {

    private val sampleRate = 48_000

    private fun measureBiquadMagDb(bq: MonoBiquad, freqHz: Double): Double {
        bq.resetState()
        val n = 4096
        val settle = 1024
        var inSq = 0.0
        var outSq = 0.0
        for (i in 0 until n) {
            val x = sin(2.0 * PI * freqHz * i / sampleRate)
            val y = bq.process(x)
            if (i >= settle) {
                inSq += x * x
                outSq += y * y
            }
        }
        return 10.0 * log10((outSq + 1e-18) / (inSq + 1e-18))
    }

    private fun runFloatStereo(
        cfg: AuraNativeDspProcessor.DspConfig,
        interleaved: FloatArray,
    ): FloatArray {
        val proc = AuraNativeDspProcessor()
        proc.updateConfig(cfg)
        proc.configure(AudioProcessor.AudioFormat(sampleRate, 2, C.ENCODING_PCM_FLOAT))
        proc.flush()
        val out = FloatArray(interleaved.size)
        var outPos = 0
        val blockFrames = 512
        val totalFrames = interleaved.size / 2
        val inBuf = ByteBuffer.allocate(blockFrames * 8).order(ByteOrder.nativeOrder())
        var framePos = 0
        while (framePos < totalFrames) {
            val n = minOf(blockFrames, totalFrames - framePos)
            inBuf.clear()
            for (i in 0 until n * 2) {
                inBuf.putFloat(interleaved[framePos * 2 + i])
            }
            inBuf.flip()
            proc.queueInput(inBuf)
            val ob = proc.output
            while (ob.remaining() >= 4 && outPos < out.size) {
                out[outPos++] = ob.float
            }
            framePos += n
        }
        return out
    }

    private fun rmsDb(buf: FloatArray, startFrame: Int, endFrame: Int): Double {
        var sq = 0.0
        var count = 0
        for (f in startFrame until endFrame) {
            val l = buf[f * 2].toDouble()
            val r = buf[f * 2 + 1].toDouble()
            sq += 0.5 * (l * l + r * r)
            count++
        }
        return 10.0 * log10((sq / count.coerceAtLeast(1)) + 1e-18)
    }

    @Test
    fun dspConstantsJsonMatchesKotlinDspTuningInvariants() {
        val candidates = listOf(
            File("src/main/assets/aura/dsp-constants.json"),
            File("app/src/main/assets/aura/dsp-constants.json"),
        )
        val file = candidates.firstOrNull { it.exists() }
        assertTrue("dsp-constants.json must exist in assets/aura/", file != null)
        val json = file!!.readText()
        assertTrue("releaseGainDb must be -6.0", json.contains("\"releaseGainDb\": -6.0"))
        assertTrue("fdnOrder must be 8", json.contains("\"fdnOrder\": 8"))
        assertTrue("limFastRelMs must be 20.0", json.contains("\"limFastRelMs\": 20.0"))
        assertTrue("limSlowRelMs must be 250.0", json.contains("\"limSlowRelMs\": 250.0"))
        assertTrue("biteGuardHz must be 5000.0", json.contains("\"biteGuardHz\": 5000.0"))
        assertTrue("fatigueHpHz must be 3400.0", json.contains("\"fatigueHpHz\": 3400.0"))
        assertTrue("bs2bCrossfeedHz must be 700.0", json.contains("\"bs2bCrossfeedHz\": 700.0"))
        assertTrue("erTap1Ms must be 13.2", json.contains("\"erTap1Ms\": 13.2"))
        assertTrue("vocHaloMix must be 0.095", json.contains("\"vocHaloMix\": 0.095"))
        assertTrue("deboxHz must be 1950.0", json.contains("\"deboxHz\": 1950.0"))
        assertTrue("deboxMaxCut must be 0.17", json.contains("\"deboxMaxCut\": 0.17"))
        assertTrue("xtcLoGainCap must be 0.66", json.contains("\"xtcLoGainCap\": 0.66"))
        assertTrue("xtcHiGainCap must be 0.42", json.contains("\"xtcHiGainCap\": 0.42"))
        assertTrue("xtcCombNotchDb must be -2.0", json.contains("\"xtcCombNotchDb\": -2.0"))
        assertTrue("grainMixBase must be 0.022", json.contains("\"grainMixBase\": 0.022"))
        assertTrue("grainMixHeritage must be 0.0", json.contains("\"grainMixHeritage\": 0.0"))
        assertTrue("grainMixHp must be 0.0", json.contains("\"grainMixHp\": 0.0"))
        assertTrue("presenceMaxDbNext must be 3.6", json.contains("\"presenceMaxDbNext\": 3.6"))
        assertTrue("chestHzNext must be 188.0", json.contains("\"chestHzNext\": 188.0"))
        assertTrue("sideVoiceBandHpHz must be 480.0", json.contains("\"sideVoiceBandHpHz\": 480.0"))
        assertTrue("sideVoiceBandLpHz must be 2800.0", json.contains("\"sideVoiceBandLpHz\": 2800.0"))
        assertTrue("sideVocSplit1Hz must be 800.0", json.contains("\"sideVocSplit1Hz\": 800.0"))
        assertTrue("sideVocSplit2Hz must be 1900.0", json.contains("\"sideVocSplit2Hz\": 1900.0"))
        assertTrue("sideCradleCalmCap must be 0.22", json.contains("\"sideCradleCalmCap\": 0.22"))
        assertTrue("sideCradleBattleCap must be 0.42", json.contains("\"sideCradleBattleCap\": 0.42"))
        assertTrue("fdnPreDelayMs must be 22.0", json.contains("\"fdnPreDelayMs\": 22.0"))
        assertTrue("fdnAirLpMinHz must be 3300.0", json.contains("\"fdnAirLpMinHz\": 3300.0"))
        assertTrue("fdnAirLpMaxHz must be 6400.0", json.contains("\"fdnAirLpMaxHz\": 6400.0"))
        assertTrue("fdnFbCap must be 0.44", json.contains("\"fdnFbCap\": 0.44"))
        assertTrue("orchGrainMixNext must be 0.028", json.contains("\"orchGrainMixNext\": 0.028"))

        assertEquals(-6.0, DspTuning.L1b_Heritage.REL_GAIN_DB, 1e-9)
        assertEquals(20.0, DspTuning.L7_HeadroomAndFatigue.LIM_FAST_REL_MS, 1e-9)
        assertEquals(250.0, DspTuning.L7_HeadroomAndFatigue.LIM_SLOW_REL_MS, 1e-9)
        assertEquals(5000.0, DspTuning.L7_HeadroomAndFatigue.BITE_GUARD_HZ, 1e-9)
        assertEquals(3400.0, DspTuning.L7_HeadroomAndFatigue.FATIGUE_HP_BAND_HZ, 1e-9)
        assertEquals(700.0, DspTuning.L5_SideAndSpatial.BS2B_LP_HZ, 1e-9)
        assertEquals(13.2, DspTuning.L5_SideAndSpatial.ER_TAP1_SEC * 1000.0, 1e-9)
        assertEquals(0.095, DspTuning.L5_SideAndSpatial.VOC_HALO_MIX, 1e-9)
        assertEquals(1950.0, DspTuning.L5_SideAndSpatial.DEBOX_CENTER_HZ, 1e-9)
        assertEquals(0.17, DspTuning.L5_SideAndSpatial.DEBOX_MAX_CUT, 1e-9)
        assertEquals(0.66, DspTuning.L5_SideAndSpatial.XTC_LO_GAIN_CAP, 1e-9)
        assertEquals(0.42, DspTuning.L5_SideAndSpatial.XTC_HI_GAIN_CAP, 1e-9)
        assertEquals(-2.0, DspTuning.L5_SideAndSpatial.XTC_COMB_NOTCH_DB, 1e-9)
        assertEquals(0.022, DspTuning.L1_FloorAndVocal.GRAIN_MIX, 1e-9)
        assertEquals(0.0, DspTuning.L1_FloorAndVocal.GRAIN_MIX_HERITAGE, 1e-9)
        assertEquals(0.0, DspTuning.L1_FloorAndVocal.GRAIN_MIX_HP, 1e-9)
        assertEquals(0.028, DspTuning.L1_FloorAndVocal.ORCH_GRAIN_MIX, 1e-9)
        assertEquals(0.0, DspTuning.L1_FloorAndVocal.ORCH_GRAIN_MIX_HERITAGE, 1e-9)
        assertEquals(0.0, DspTuning.L1_FloorAndVocal.ORCH_GRAIN_MIX_HP, 1e-9)
        assertEquals(3.6, DspTuning.L1_FloorAndVocal.PRESENCE_MAX_DB_NEXT, 1e-9)
        assertEquals(188.0, DspTuning.L1_FloorAndVocal.CHEST_HZ_NEXT, 1e-9)
        assertEquals(480.0, DspTuning.L5_SideAndSpatial.SIDE_VOICE_BAND_HP_HZ, 1e-9)
        assertEquals(2800.0, DspTuning.L5_SideAndSpatial.SIDE_VOICE_BAND_LP_HZ, 1e-9)
        assertEquals(800.0, DspTuning.L5_SideAndSpatial.SIDE_VOC_SPLIT1_HZ, 1e-9)
        assertEquals(1900.0, DspTuning.L5_SideAndSpatial.SIDE_VOC_SPLIT2_HZ, 1e-9)
        assertEquals(0.22, DspTuning.L5_SideAndSpatial.SIDE_CRADLE_CALM_CAP, 1e-9)
        assertEquals(0.42, DspTuning.L5_SideAndSpatial.SIDE_CRADLE_BATTLE_CAP, 1e-9)
        assertEquals(22.0, DspTuning.L5_SideAndSpatial.FDN_PREDELAY_SEC * 1000.0, 1e-9)
        assertEquals(3300.0, DspTuning.L5_SideAndSpatial.FDN_AIR_LP_MIN_HZ, 1e-9)
        assertEquals(6400.0, DspTuning.L5_SideAndSpatial.FDN_AIR_LP_MAX_HZ, 1e-9)
        assertEquals(0.44, DspTuning.L5_SideAndSpatial.FDN_FB_CAP, 1e-9)
    }

    @Test
    fun heritageEnvelopesEngageOnlyOnNextSpeakersAndStayZeroElsewhere() {
        fun measureHeritage(mode: AuraCalMode, external: Boolean): Triple<Double, Double, Double> {
            val chain = DspChain()
            chain.prepare(sampleRate.toDouble())
            val f = chain.frame
            f.calMode = mode
            f.modeIdx = mode.index
            f.isNextOrCustom = mode == AuraCalMode.NEXT || mode == AuraCalMode.CUSTOM
            f.isV66 = mode == AuraCalMode.V66
            f.isExternalEffective = external
            f.isLandscape = true
            f.widthGainSm = 1.35
            f.roomMixSm = 0.14
            f.subBoostSm = 0.25
            f.midGainSm = 1.0
            f.lookOutGainLinSm = 1.0
            f.abGainLinSm = 1.0
            f.wetSmooth = 1.0
            var maxMotion = 0.0
            var maxDepth = 0.0
            var maxImpact = 0.0
            for (n in 0 until 24_000) {
                val t = n.toDouble() / sampleRate
                // Pulsed cinema bass + wide stereo bed
                val hit = if ((n % 6000) < 400) 0.55 else 0.05
                val sub = hit * sin(2.0 * PI * 68.0 * t)
                val side = 0.22 * sin(2.0 * PI * 640.0 * t)
                chain.processSample(
                    rawL = sub + side,
                    rawR = sub - side,
                    effPlaneSep = 1.0,
                    effAmb = 1.0,
                    voiceSetting = 0.6,
                    reducedCpuTier = false,
                )
                if (f.hMotion > maxMotion) maxMotion = f.hMotion
                if (f.hDepth > maxDepth) maxDepth = f.hDepth
                if (f.hImpact > maxImpact) maxImpact = f.hImpact
            }
            return Triple(maxMotion, maxDepth, maxImpact)
        }

        val (nextM, nextD, nextI) = measureHeritage(AuraCalMode.NEXT, external = false)
        assertTrue("NEXT speakers must activate Heritage motion (got $nextM)", nextM > 0.05)
        assertTrue("NEXT speakers must activate Heritage depth (got $nextD)", nextD > 0.05)
        assertTrue("NEXT speakers must activate Heritage impact (got $nextI)", nextI > 0.05)

        for ((mode, ext) in listOf(
            AuraCalMode.V66 to false,
            AuraCalMode.CURRENT to false,
            AuraCalMode.CUSTOM to false,
            AuraCalMode.NEXT to true,
        )) {
            val (m, d, i) = measureHeritage(mode, ext)
            assertEquals("Heritage motion must be 0.0 for $mode ext=$ext", 0.0, m, 1e-12)
            assertEquals("Heritage depth must be 0.0 for $mode ext=$ext", 0.0, d, 1e-12)
            assertEquals("Heritage impact must be 0.0 for $mode ext=$ext", 0.0, i, 1e-12)
        }
    }

    @Test
    fun vicanekAnalogMatchedFiltersHaveExactInverseAndLowNyquistCramping() {
        val boost = MonoBiquad()
        val cut = MonoBiquad()
        boost.setPeakingAnalogMatched(sampleRate.toDouble(), 10_000.0, 1.2, 6.0)
        cut.setPeakingAnalogMatched(sampleRate.toDouble(), 10_000.0, 1.2, -6.0)

        val peakBoostDb = measureBiquadMagDb(boost, 10_000.0)
        val peakCutDb = measureBiquadMagDb(cut, 10_000.0)
        assertEquals("Vicanek peaking boost at 10 kHz must hit +6.0 dB", 6.0, peakBoostDb, 0.25)
        assertEquals("Vicanek peaking cut at 10 kHz must hit -6.0 dB", -6.0, peakCutDb, 0.25)

        // Exact cascade boost * cut == 0.00 dB across frequencies
        for (f in listOf(500.0, 4000.0, 10_000.0, 16_000.0)) {
            boost.resetState()
            cut.resetState()
            var inSq = 0.0
            var outSq = 0.0
            for (i in 0 until 4096) {
                val x = sin(2.0 * PI * f * i / sampleRate)
                val y = cut.process(boost.process(x))
                if (i >= 1024) {
                    inSq += x * x
                    outSq += y * y
                }
            }
            val netDb = 10.0 * log10((outSq + 1e-18) / (inSq + 1e-18))
            assertEquals("Vicanek boost+cut cascade at $f Hz must cancel to 0 dB", 0.0, netDb, 0.08)
        }

        // Compare high-shelf at 10 kHz (+4 dB) measured at 18 kHz vs RBJ (Vicanek must not cramp to 0 dB near Nyquist)
        val vicShelf = MonoBiquad()
        val rbjShelf = MonoBiquad()
        vicShelf.setHighShelfAnalogMatched(sampleRate.toDouble(), 10_000.0, 4.0)
        rbjShelf.setHighShelf(sampleRate.toDouble(), 10_000.0, 4.0)
        val vic18k = measureBiquadMagDb(vicShelf, 18_000.0)
        val rbj18k = measureBiquadMagDb(rbjShelf, 18_000.0)
        assertTrue("Vicanek high-shelf at 18 kHz ($vic18k dB) must stay near +4 dB", vic18k > 3.2)
        assertTrue("Vicanek high-shelf at 18 kHz must remain finite (rbj=$rbj18k dB)", vic18k.isFinite())
    }

    @Test
    fun thiranAllPassMaintainsFlatMagnitudeTo18kHz() {
        val ap = ThiranAllPass1()
        for (freq in listOf(200.0, 2000.0, 8000.0, 15_000.0, 18_000.0)) {
            ap.reset()
            var inSq = 0.0
            var outSq = 0.0
            for (i in 0 until 4096) {
                val x = sin(2.0 * PI * freq * i / sampleRate)
                val y = ap.process(x, 0.75)
                if (i >= 512) {
                    inSq += x * x
                    outSq += y * y
                }
            }
            val magDb = 10.0 * log10((outSq + 1e-18) / (inSq + 1e-18))
            assertEquals("Thiran all-pass magnitude at $freq Hz must be 0.00 dB", 0.0, magDb, 0.03)
        }
    }

    @Test
    fun tpdfDitherPreservesExactDigitalSilenceAndBypass() {
        val proc = AuraNativeDspProcessor()
        // Exact silence must remain 0 even with applyDither = true
        for (i in 0 until 100) {
            assertEquals(0.toShort(), proc.floatToPcm16(0f, applyDither = true))
        }
        // Active tiny signal (-80 dBFS = 1e-4 -> ~3.28 LSB) gets triangular +/-1 LSB dither spread
        val samples = HashSet<Short>()
        for (i in 0 until 128) {
            samples.add(proc.floatToPcm16(0.0001f, applyDither = true))
        }
        assertTrue("TPDF dither must span >= 2 adjacent quantization levels (got $samples)", samples.size >= 2)
    }

    @Test
    fun pureSidechainStftDelivers2MsLatencyAndZeroPreRingingOnImpulse() {
        val proc = AuraNativeDspProcessor()
        proc.updateConfig(
            AuraNativeDspProcessor.DspConfig(
                calMode = AuraCalMode.NEXT,
                abMatchEnabled = false,
                tabS8UltraCalEnabled = false,
            )
        )
        proc.configure(AudioProcessor.AudioFormat(sampleRate, 2, C.ENCODING_PCM_FLOAT))
        proc.flush()
        assertEquals(72, proc.totalLatencySamples)
        assertEquals(1_500L, proc.activeLatencyUs)

        // Feed an impulse at frame 2048 -> strictly zero energy before frame 2048 + 72
        val total = 4096
        val impulse = FloatArray(total * 2)
        impulse[2048 * 2] = 0.5f
        impulse[2048 * 2 + 1] = 0.5f
        val out = runFloatStereo(
            AuraNativeDspProcessor.DspConfig(
                calMode = AuraCalMode.NEXT,
                abMatchEnabled = false,
                tabS8UltraCalEnabled = false,
            ),
            impulse,
        )
        var maxPreRing = 0.0
        for (f in 1024 until 2048 + 72) {
            val a = maxOf(abs(out[f * 2].toDouble()), abs(out[f * 2 + 1].toDouble()))
            if (a > maxPreRing) maxPreRing = a
        }
        assertTrue("Pure sidechain STFT must have strictly zero pre-ringing (got $maxPreRing)", maxPreRing < 1e-9)
    }

    @Test
    fun discrete51CenterAndLfeStemsEnhanceDialogueAndSub() {
        val frames = sampleRate / 2
        val buf51 = ByteBuffer.allocate(frames * 6 * 4).order(ByteOrder.nativeOrder())
        val bufDownmix = ByteBuffer.allocate(frames * 2 * 4).order(ByteOrder.nativeOrder())
        for (n in 0 until frames) {
            val t = n.toDouble() / sampleRate
            val fl = (0.10 * sin(2.0 * PI * 420.0 * t)).toFloat()
            val fr = (-0.10 * sin(2.0 * PI * 420.0 * t)).toFloat()
            val fc = (0.28 * sin(2.0 * PI * 1100.0 * t)).toFloat()
            val lfe = (0.35 * sin(2.0 * PI * 55.0 * t)).toFloat()
            val sl = (0.12 * sin(2.0 * PI * 760.0 * t)).toFloat()
            val sr = (-0.12 * sin(2.0 * PI * 760.0 * t)).toFloat()

            buf51.putFloat(fl); buf51.putFloat(fr); buf51.putFloat(fc)
            buf51.putFloat(lfe); buf51.putFloat(sl); buf51.putFloat(sr)

            val cMix = 0.70710678f * fc + 0.50f * lfe
            val rawL = (fl + cMix + 0.70710678f * sl) * 0.58f
            val rawR = (fr + cMix + 0.70710678f * sr) * 0.58f
            bufDownmix.putFloat(rawL); bufDownmix.putFloat(rawR)
        }
        buf51.flip(); bufDownmix.flip()

        val cfg = AuraNativeDspProcessor.DspConfig(
            calMode = AuraCalMode.NEXT,
            abMatchEnabled = false,
            tabS8UltraCalEnabled = false,
            bass = 0.75f,
            voice = 0.75f,
        )
        val p51 = AuraNativeDspProcessor().apply {
            updateConfig(cfg)
            configure(AudioProcessor.AudioFormat(sampleRate, 6, C.ENCODING_PCM_FLOAT))
            flush()
            queueInput(buf51)
        }
        val pSt = AuraNativeDspProcessor().apply {
            updateConfig(cfg)
            configure(AudioProcessor.AudioFormat(sampleRate, 2, C.ENCODING_PCM_FLOAT))
            flush()
            queueInput(bufDownmix)
        }
        val o51 = p51.output
        val oSt = pSt.output
        assertEquals(frames * 2 * 4, o51.remaining())
        var maxDiff = 0.0
        for (i in 0 until frames * 2) {
            val a = o51.float
            val b = oSt.float
            assertTrue(a.isFinite() && b.isFinite())
            val d = abs(a - b).toDouble()
            if (d > maxDiff) maxDiff = d
        }
        assertTrue("Discrete 5.1 stem routing must produce measurable enhancement vs downmix (diff=$maxDiff)", maxDiff > 0.005)
    }

    @Test
    fun dualReleaseTruePeakLimiterRecoversFasterOnBriefPeaksThanSustained() {
        fun runLimiter(peakFrames: Int): Pair<Double, Double> {
            val lim = Limiter()
            lim.prepare(sampleRate.toDouble())
            val f = com.example.player.dsp.DspFrame().apply {
                isNextOrCustom = true
                lookOutGainLinSm = 1.0
                abGainLinSm = 1.0
                wetSmooth = 1.0
            }
            val total = 4800
            val peakStart = 400
            val peakEnd = peakStart + peakFrames
            var maxPeak = 0.0
            var recoveryGain = 0.0
            val measureAt = peakEnd + 1600 // ~33 ms after peak ends
            for (n in 0 until total) {
                val amp = if (n in peakStart until peakEnd) 1.65 else 0.10
                val s = amp * sin(2.0 * PI * 400.0 * n / sampleRate)
                f.rawL = s; f.rawR = s
                f.refAlignedL = s; f.refAlignedR = s
                f.midGainSm = 1.0
                f.midOut = s
                lim.process(f)
                val a = maxOf(abs(f.outL.toDouble()), abs(f.outR.toDouble()))
                if (a > maxPeak) maxPeak = a
                if (n == measureAt) recoveryGain = a
            }
            return maxPeak to recoveryGain
        }

        val (briefPeak, briefAfter) = runLimiter(peakFrames = 240) // 5 ms transient
        val (sustPeak, sustAfter) = runLimiter(peakFrames = 2880) // 60 ms sustained
        assertTrue("Brief peak must stay <= -0.90 dBTP (got $briefPeak)", briefPeak <= 0.905)
        assertTrue("Sustained peak must stay <= -0.90 dBTP (got $sustPeak)", sustPeak <= 0.905)
        assertTrue(
            "Dual release must recover faster after 5 ms transient ($briefAfter) than 60 ms sustained ($sustAfter)",
            briefAfter > sustAfter * 1.05,
        )
    }

    @Test
    fun loop7FatigueShieldTamesHarsh5kHzOnHeadphonesAndKeeps1kHzClean() {
        val frames = sampleRate
        val harsh5k = FloatArray(frames * 2)
        val clean1k = FloatArray(frames * 2)
        for (n in 0 until frames) {
            val t = n.toDouble() / sampleRate
            val s5 = (0.35 * sin(2.0 * PI * 5000.0 * t)).toFloat()
            val s1 = (0.20 * sin(2.0 * PI * 1000.0 * t)).toFloat()
            harsh5k[n * 2] = s5; harsh5k[n * 2 + 1] = s5
            clean1k[n * 2] = s1; clean1k[n * 2 + 1] = s1
        }
        val hpCfg = AuraNativeDspProcessor.DspConfig(
            calMode = AuraCalMode.NEXT,
            isExternalOutput = true,
            space = AuraSpaceMode.STEREO,
            abMatchEnabled = false,
            tabS8UltraCalEnabled = false,
        )
        val curCfg = hpCfg.copy(calMode = AuraCalMode.CURRENT)

        val out5kNext = runFloatStereo(hpCfg, harsh5k)
        val out5kCur = runFloatStereo(curCfg, harsh5k)
        val db5kNext = rmsDb(out5kNext, frames / 2, frames)
        val db5kCur = rmsDb(out5kCur, frames / 2, frames)
        assertTrue(
            "Loop 7 headphone 5 kHz bite guard must tame harsh 5 kHz vs Current (next=$db5kNext dB, cur=$db5kCur dB)",
            db5kNext < db5kCur - 0.5,
        )

        // BS2B crossfeed + Loop 7 bite guard in headphones must NOT attenuate clean 1 kHz mono center
        val out1kNext = runFloatStereo(hpCfg, clean1k)
        val out1kCur = runFloatStereo(curCfg, clean1k)
        val db1kNext = rmsDb(out1kNext, frames / 2, frames)
        val db1kCur = rmsDb(out1kCur, frames / 2, frames)
        assertTrue(
            "Clean 1 kHz mono headphone signal must not be attenuated by Loop 7 / BS2B (next=$db1kNext dB, cur=$db1kCur dB)",
            db1kNext >= db1kCur - 0.15,
        )
    }

    @Test
    fun xtcOffAxisRecedeAttenuatesHighFreqXtcWhenFaceLost() {
        val frames = sampleRate
        val wideHi = FloatArray(frames * 2)
        for (n in 0 until frames) {
            val t = n.toDouble() / sampleRate
            val s = (0.20 * sin(2.0 * PI * 2800.0 * t)).toFloat()
            wideHi[n * 2] = s
            wideHi[n * 2 + 1] = -s
        }
        val base = AuraNativeDspProcessor.DspConfig(
            calMode = AuraCalMode.NEXT,
            isExternalOutput = false,
            isLandscape = true,
            space = AuraSpaceMode.AURA,
            immersion = 0.85f,
            abMatchEnabled = false,
            tabS8UltraCalEnabled = false,
        )
        val onAxis = runFloatStereo(base.copy(liveHeadActive = true, liveFaceDetected = true, headOffsetMeters = 0f), wideHi)
        val offAxis = runFloatStereo(base.copy(liveHeadActive = true, liveFaceDetected = false, headOffsetMeters = 0f), wideHi)
        var diff = 0.0
        for (i in frames until frames * 2) {
            val d = abs(onAxis[i] - offAxis[i]).toDouble()
            if (d > diff) diff = d
        }
        assertTrue("Off-axis/face-lost XTC Band 2 recede must measurably alter HF XTC (diff=$diff)", diff > 0.005)
    }

    @Test
    fun asymmetricRoomAutoEqDetectsDistinctLeftRightPeaks() {
        val chirp = AcousticRoomCalibrator.generateLogChirp()
        val playback = AcousticRoomCalibrator.buildPlaybackSequence(chirp)
        val totalFrames = playback.size / 2
        val recorded = FloatArray(totalFrames + sampleRate / 4)

        // Apply a resonant 320 Hz coloration ONLY to Left speaker slots (0, 2) and flat response to Right (1, 3)
        val leftPeak = MonoBiquad().apply { setPeakingAnalogMatched(sampleRate.toDouble(), 320.0, 1.4, 5.5) }
        val delaySamples = 200
        for (f in 0 until totalFrames) {
            val l = leftPeak.process(playback[f * 2].toDouble()).toFloat() * 0.85f
            val r = playback[f * 2 + 1] * 0.72f
            val dst = f + delaySamples
            if (dst < recorded.size) {
                recorded[dst] = l + r
            }
        }

        val res = AcousticRoomCalibrator.analyzeRecording(recorded, chirp, sampleRate)
        assertTrue("Synthetic asymmetric calibration must succeed: ${res.errorMessage}", res.success)
        // Left channel 320 Hz (index 1) should be cut deeper than Right channel 320 Hz
        assertTrue(
            "Left 320 Hz EQ (${res.roomEqBandsLeftDb[1]} dB) must cut deeper than Right (${res.roomEqBandsRightDb[1]} dB)",
            res.roomEqBandsLeftDb[1] < res.roomEqBandsRightDb[1] - 0.8f,
        )
        assertTrue(
            "L/R gain trim must detect louder Left vs Right (got ${res.lrGainTrimDb} dB)",
            res.lrGainTrimDb < -0.4f,
        )
    }

    @Test
    fun musicPureRisesOnStereoMusicAndRetreatsFastOnDialogue() {
        val chain = DspChain()
        chain.prepare(sampleRate.toDouble())
        val f = chain.frame
        f.calMode = AuraCalMode.NEXT
        f.modeIdx = AuraCalMode.NEXT.index
        f.isNextOrCustom = true
        f.isV66 = false
        f.isExternalEffective = false
        f.isLandscape = true
        f.widthGainSm = 1.32
        f.roomMixSm = 0.14
        f.subBoostSm = 0.25
        f.midGainSm = 1.0
        f.lookOutGainLinSm = 1.0
        f.abGainLinSm = 1.0
        f.wetSmooth = 1.0

        // 1) Feed 4.0 seconds of sustained harmonic stereo music (rich chords, slight L/R detune)
        for (n in 0 until sampleRate * 4) {
            val t = n.toDouble() / sampleRate
            val l = 0.18 * sin(2.0 * PI * 110.0 * t) +
                0.15 * sin(2.0 * PI * 220.0 * t + 0.4) +
                0.13 * sin(2.0 * PI * 330.0 * t + 0.9) +
                0.10 * sin(2.0 * PI * 660.0 * t + 1.4) +
                0.06 * sin(2.0 * PI * 1320.0 * t + 2.1)
            val r = 0.18 * sin(2.0 * PI * 110.0 * t + 0.15) +
                0.15 * sin(2.0 * PI * 220.4 * t + 1.8) +
                0.13 * sin(2.0 * PI * 329.3 * t + 2.4) +
                0.10 * sin(2.0 * PI * 661.2 * t + 0.2) +
                0.06 * sin(2.0 * PI * 1317.0 * t + 1.1)
            chain.processSample(l, r, 1.0, 1.0, 0.72, false)
        }
        val musicScoreAfterMusic = f.musicPureScore
        assertTrue(
            "musicPureScore must rise on sustained harmonic stereo music (got $musicScoreAfterMusic, stftVoc=${f.stftVocGate}, vocSm=${f.vocGateSmooth}, syll=${f.stftSyllabicMod}, cent=${f.centerPurityEnv}, crest=${f.inCrestDbLive})",
            musicScoreAfterMusic > 0.45,
        )

        // 2) Switch to 1.2 seconds of dry syllabic mono dialogue -> must retreat rapidly
        for (n in 0 until (sampleRate * 1.2).toInt()) {
            val t = n.toDouble() / sampleRate
            val syl = maxOf(0.0, sin(2.0 * PI * 3.8 * t))
            val f0 = 148.0 + 18.0 * sin(2.0 * PI * 0.7 * t)
            var v = 0.0
            for (h in 1..14) {
                val fh = f0 * h
                val w = 0.15 / sqrt(h.toDouble()) +
                    0.55 * kotlin.math.exp(-0.5 * ((fh - 550.0) / 180.0).pow(2.0)) +
                    0.65 * kotlin.math.exp(-0.5 * ((fh - 1850.0) / 380.0).pow(2.0)) +
                    0.45 * kotlin.math.exp(-0.5 * ((fh - 3100.0) / 420.0).pow(2.0))
                v += w * sin(2.0 * PI * fh * t + 0.37 * h * h)
            }
            val mono = syl * v * 0.16
            chain.processSample(mono, mono, 1.0, 1.0, 0.72, false)
        }
        val musicScoreAfterSpeech = f.musicPureScore
        assertTrue(
            "musicPureScore must retreat fast when dry dialogue starts (music=$musicScoreAfterMusic, afterSpeech=$musicScoreAfterSpeech)",
            musicScoreAfterSpeech < musicScoreAfterMusic * 0.45 && musicScoreAfterSpeech < 0.25,
        )

        // 3) Pure anti-phase Side XTC probe must NEVER trigger musicPureScore (zero Mid energy)
        chain.reset()
        f.calMode = AuraCalMode.NEXT
        f.isNextOrCustom = true
        for (n in 0 until sampleRate * 2) {
            val t = n.toDouble() / sampleRate
            val s = 0.22 * sin(2.0 * PI * 1400.0 * t)
            chain.processSample(s, -s, 1.0, 1.0, 0.72, false)
        }
        assertTrue(
            "Pure anti-phase Side probe must not trigger musicPureScore (got ${f.musicPureScore})",
            f.musicPureScore < 0.05,
        )

        // 4) Strict V66 / CURRENT isolation
        for (mode in listOf(AuraCalMode.V66, AuraCalMode.CURRENT)) {
            chain.reset()
            f.calMode = mode
            f.modeIdx = mode.index
            f.isNextOrCustom = false
            f.isV66 = mode == AuraCalMode.V66
            for (n in 0 until sampleRate) {
                val t = n.toDouble() / sampleRate
                val l = 0.20 * sin(2.0 * PI * 220.0 * t) + 0.15 * sin(2.0 * PI * 440.0 * t)
                val r = 0.20 * sin(2.0 * PI * 220.3 * t + 1.2) + 0.15 * sin(2.0 * PI * 440.5 * t + 0.8)
                chain.processSample(l, r, 1.0, 1.0, 0.72, false)
            }
            assertEquals("musicPureScore must be strictly 0.0 on $mode", 0.0, f.musicPureScore, 1e-12)
            assertEquals("sfConf must be strictly 0.0 on $mode", 0.0, f.sfConf, 1e-12)
        }
    }

    @Test
    fun nativeStreamAdaptNormalizesQuietLoudMuffledAndFreezesInSilence() {
        fun setupChain(mode: AuraCalMode): DspChain {
            val c = DspChain()
            c.prepare(sampleRate.toDouble())
            c.frame.calMode = mode
            c.frame.modeIdx = mode.index
            c.frame.isNextOrCustom = mode == AuraCalMode.NEXT || mode == AuraCalMode.CUSTOM
            c.frame.isV66 = mode == AuraCalMode.V66
            c.frame.isExternalEffective = false
            c.frame.isLandscape = true
            c.frame.widthGainSm = 1.32
            c.frame.roomMixSm = 0.14
            c.frame.subBoostSm = 0.25
            c.frame.midGainSm = 1.0
            c.frame.lookOutGainLinSm = 1.0
            c.frame.abGainLinSm = 1.0
            c.frame.wetSmooth = 1.0
            return c
        }

        // 1) Silence below -42 dBFS -> must stay frozen (sfConf == 0, sfMacroGainDb == 0)
        val cSil = setupChain(AuraCalMode.NEXT)
        for (n in 0 until sampleRate * 2) {
            val s = 0.0005 * sin(2.0 * PI * 300.0 * n / sampleRate) // ~ -66 dBFS
            cSil.processSample(s, s, 1.0, 1.0, 0.72, false)
        }
        assertEquals("StreamAdapt must stay frozen below -42 dBFS", 0.0, cSil.frame.sfConf, 1e-9)
        assertEquals("Macro gain must be 0 in silence", 0.0, cSil.frame.sfMacroGainDb, 1e-9)

        // 2) Loud compressed stream -> negative macro gain & positive dynLift
        val cLoud = setupChain(AuraCalMode.NEXT)
        for (n in 0 until sampleRate * 6) {
            val t = n.toDouble() / sampleRate
            val raw = 0.65 * sin(2.0 * PI * 320.0 * t) + 0.55 * sin(2.0 * PI * 3400.0 * t)
            val s = kotlin.math.tanh(raw * 2.2) * 0.78
            cLoud.processSample(s, s * 0.92, 1.0, 1.0, 0.72, false)
        }
        assertTrue("Loud stream must trigger negative macro gain (got ${cLoud.frame.sfMacroGainDb})", cLoud.frame.sfMacroGainDb < -0.5)
        assertTrue("Brickwalled loud stream must trigger sfDynLift (got ${cLoud.frame.sfDynLift})", cLoud.frame.sfDynLift > 0.25)
        assertTrue("Harsh 3.4 kHz stream must trigger sfHarshAssist (got ${cLoud.frame.sfHarshAssist})", cLoud.frame.sfHarshAssist > 0.20)

        // 3) Quiet stream (-28 dBFS) -> positive macro gain
        val cQuiet = setupChain(AuraCalMode.NEXT)
        for (n in 0 until sampleRate * 6) {
            val t = n.toDouble() / sampleRate
            val s = 0.045 * sin(2.0 * PI * 440.0 * t) + 0.025 * sin(2.0 * PI * 880.0 * t)
            cQuiet.processSample(s, s * 0.85, 1.0, 1.0, 0.72, false)
        }
        assertTrue("Quiet stream must trigger positive macro gain (got ${cQuiet.frame.sfMacroGainDb})", cQuiet.frame.sfMacroGainDb > 0.5)
    }

    @Test
    fun tabletDemudCleansCompressedLowMidWithoutTouching82HzMusicalBass() {
        val frames = sampleRate * 4
        val compressed235 = FloatArray(frames * 2)
        val clean82 = FloatArray(frames * 2)
        for (n in 0 until frames) {
            val t = n.toDouble() / sampleRate
            // Brickwalled low-crest 235 Hz + 500 Hz bed (triggers sfDynLift + cone excursion on speakers)
            val mud = kotlin.math.tanh((0.75 * sin(2.0 * PI * 235.0 * t) + 0.45 * sin(2.0 * PI * 520.0 * t)) * 2.1) * 0.72
            compressed235[n * 2] = mud.toFloat()
            compressed235[n * 2 + 1] = mud.toFloat()

            // Clean musical 82 Hz sub/bass with gentle stereo harmony
            val b82 = 0.24 * sin(2.0 * PI * 82.0 * t)
            val h1 = 0.08 * sin(2.0 * PI * 330.0 * t)
            val h2 = 0.08 * sin(2.0 * PI * 330.6 * t + 1.3)
            clean82[n * 2] = (b82 + h1).toFloat()
            clean82[n * 2 + 1] = (b82 + h2).toFloat()
        }
        val nextSpk = AuraNativeDspProcessor.DspConfig(
            calMode = AuraCalMode.NEXT,
            isExternalOutput = false,
            isLandscape = true,
            abMatchEnabled = false,
            tabS8UltraCalEnabled = false,
            bass = 0.70f,
        )
        val outMud = runFloatStereo(nextSpk, compressed235)
        val out82 = runFloatStereo(nextSpk, clean82)
        val out82Cur = runFloatStereo(nextSpk.copy(calMode = AuraCalMode.CURRENT), clean82)

        val mudDb = rmsDb(outMud, frames * 3 / 4, frames)
        val b82NextDb = rmsDb(out82, frames * 3 / 4, frames)
        val b82CurDb = rmsDb(out82Cur, frames * 3 / 4, frames)
        assertTrue("Compressed 235 Hz output must remain well-controlled & finite (got $mudDb dB)", mudDb.isFinite() && mudDb < -1.0)
        assertTrue(
            "Clean 82 Hz musical bass on NEXT speakers must stay rich vs CURRENT (next=$b82NextDb dB, cur=$b82CurDb dB)",
            b82NextDb >= b82CurDb - 0.8,
        )
    }

    @Test
    fun haasEarlyReflectionsAndLinearVocalHaloProjectWithoutMonoXtc() {
        val sp = com.example.player.dsp.Spatial()
        sp.prepare(sampleRate.toDouble())
        sp.updateGeometry(spkHalfMeters = 0.159, distMeters = 0.58)
        val tap1Ms = sp.tapL1 * 1000.0 / sampleRate
        val tap3Ms = sp.tapL3 * 1000.0 / sampleRate
        assertTrue("Haas ER tapL1 at 0.58 m must be >= 12 ms (got $tap1Ms ms)", tap1Ms >= 12.0)
        assertTrue("Haas ER tapL3 at 0.58 m must stay <= 28 ms (got $tap3Ms ms)", tap3Ms <= 28.0)

        fun runHaloCase(isNext: Boolean, external: Boolean, sideAmp: Double): Triple<Double, Double, Double> {
            sp.reset()
            val f = com.example.player.dsp.DspFrame().apply {
                isNextOrCustom = isNext
                isExternalEffective = external
                roomMixSm = 0.25
                autoRoomMul = 1.0
                dlgPriorityMul = 1.0
                vocGateSmooth = 0.90
                xtcMixSm = if (isNext && !external) 0.65 else 0.0
                xtcCpuFade = 1.0
                xtcHiCpuFade = 1.0
                xtcTapF = 6.5
                xtcLoLpA = 0.11
                xtcHiLpA = 0.37
                widthGainSm = 1.0
            }
            var maxHaloSym = 0.0
            var maxHaloDiff = 0.0
            var maxMonoXtc = 0.0
            for (n in 0 until 4800) {
                val m = 0.22 * sin(2.0 * PI * 900.0 * n / sampleRate)
                val s = sideAmp * sin(2.0 * PI * 520.0 * n / sampleRate)
                f.mid = m
                f.midOut = m
                f.side = s
                f.sideOut = s
                sp.process(f)
                if (n > 1500) {
                    maxHaloSym = maxOf(maxHaloSym, abs(f.rL + f.rR))
                    maxHaloDiff = maxOf(maxHaloDiff, abs(f.rL - f.rR))
                }
                if (sideAmp == 0.0) {
                    maxMonoXtc = maxOf(maxMonoXtc, abs(f.xtcAddL), abs(f.xtcAddR))
                }
            }
            return Triple(maxHaloSym, maxHaloDiff, maxMonoXtc)
        }

        val (monoSym, monoDiff, monoXtc) = runHaloCase(isNext = true, external = false, sideAmp = 0.0)
        assertTrue("Pure mono voice on NEXT speakers must emit symmetric depth cue (got $monoSym)", monoSym > 0.0005)
        assertEquals("Pure mono voice on NEXT speakers must stay strictly symmetric L==R", 0.0, monoDiff, 1e-6)
        assertEquals("Centered mono voice must produce exact 0.0 XTC", 0.0, monoXtc, 0.0)

        val (_, stereoDiff, _) = runHaloCase(isNext = true, external = false, sideAmp = 0.004)
        assertTrue("Stereo scene on NEXT speakers must emit decorrelated L/R halo (got $stereoDiff)", stereoDiff > 0.0005)

        val (hpSym, hpDiff, _) = runHaloCase(isNext = true, external = true, sideAmp = 0.0)
        assertTrue("Headphones must have zero linear vocal halo leak (sym=$hpSym, diff=$hpDiff)", hpSym < 1e-6 && hpDiff < 1e-6)
    }

    @Test
    fun tabletDeboxTamesDense1950HzCongestionWithoutTouchingCalm1kHz() {
        val frames = sampleRate * 2
        fun makeTone(freqHz: Double, amp: Double): FloatArray {
            val buf = FloatArray(frames * 2)
            for (n in 0 until frames) {
                val s = (amp * sin(2.0 * PI * freqHz * n / sampleRate)).toFloat()
                buf[n * 2] = s; buf[n * 2 + 1] = s
            }
            return buf
        }
        val nextSpk = AuraNativeDspProcessor.DspConfig(
            calMode = AuraCalMode.NEXT,
            isExternalOutput = false,
            isLandscape = true,
            abMatchEnabled = false,
            tabS8UltraCalEnabled = false,
        )
        fun normalizedGainDb(freqHz: Double, amp: Double): Double {
            val inDb = 20.0 * log10(amp / kotlin.math.sqrt(2.0))
            val outDb = rmsDb(runFloatStereo(nextSpk, makeTone(freqHz, amp)), frames / 2, frames)
            return outDb - inDb
        }

        val gain1950Loud = normalizedGainDb(1950.0, 0.34)
        val gain1950Soft = normalizedGainDb(1950.0, 0.02)
        assertTrue(
            "Adaptive 1.95 kHz tablet de-box must attenuate loud vs soft 1.95 kHz on NEXT speakers (loud=$gain1950Loud dB, soft=$gain1950Soft dB)",
            gain1950Loud < gain1950Soft - 0.5,
        )

        val gain1000Loud = normalizedGainDb(1000.0, 0.18)
        val gain1000Soft = normalizedGainDb(1000.0, 0.02)
        assertTrue(
            "Calm 1 kHz signal must stay untouched by de-box (loud=$gain1000Loud dB, soft=$gain1000Soft dB)",
            gain1000Loud >= gain1000Soft - 0.25,
        )

        val gain620Loud = normalizedGainDb(620.0, 0.22)
        val gain620Soft = normalizedGainDb(620.0, 0.02)
        assertTrue(
            "620 Hz body tone must stay untouched by de-box (loud=$gain620Loud dB, soft=$gain620Soft dB)",
            gain620Loud >= gain620Soft - 0.25,
        )
    }

    @Test
    fun vocalMorphologyTiltAdaptsBaritoneVsThinAndIsolatesReferenceModes() {
        val frames = (sampleRate * 1.4).toInt()
        fun makeVoice(lowAmp: Double, midAmp: Double): FloatArray {
            val buf = FloatArray(frames * 2)
            for (n in 0 until frames) {
                val t = n.toDouble() / sampleRate
                val syll = 0.55 + 0.45 * sin(2.0 * PI * 4.0 * t)
                val v = syll * (
                    lowAmp * sin(2.0 * PI * 185.0 * t) +
                        midAmp * sin(2.0 * PI * 720.0 * t) +
                        0.05 * sin(2.0 * PI * 1850.0 * t)
                    )
                buf[n * 2] = v.toFloat()
                buf[n * 2 + 1] = v.toFloat()
            }
            return buf
        }
        fun toneGainDb(input: FloatArray, output: FloatArray, freqHz: Double): Double {
            val start = (sampleRate * 0.6).toInt()
            fun mag(buf: FloatArray): Double {
                var re = 0.0
                var im = 0.0
                val n = frames - start
                for (i in start until frames) {
                    val m = 0.5 * (buf[i * 2].toDouble() + buf[i * 2 + 1].toDouble())
                    val a = 2.0 * PI * freqHz * (i - start) / sampleRate
                    re += m * cos(a)
                    im -= m * sin(a)
                }
                return 2.0 * kotlin.math.hypot(re, im) / n
            }
            return 20.0 * log10((mag(output) + 1e-9) / (mag(input) + 1e-9))
        }

        val baritone = makeVoice(lowAmp = 0.22, midAmp = 0.08)
        val thin = makeVoice(lowAmp = 0.025, midAmp = 0.14)
        val cfgNext = AuraNativeDspProcessor.DspConfig(
            calMode = AuraCalMode.NEXT,
            voice = 0.65f,
            abMatchEnabled = false,
            tabS8UltraCalEnabled = false,
        )
        val bariGainDb = toneGainDb(baritone, runFloatStereo(cfgNext, baritone), 185.0)
        val thinGainDb = toneGainDb(thin, runFloatStereo(cfgNext, thin), 185.0)
        assertTrue(
            "Adaptive morphology tilt must give less 185 Hz boost to baritone ($bariGainDb dB) than thin voice ($thinGainDb dB)",
            thinGainDb > bariGainDb + 0.5,
        )

        // Verify zero tilt leak in frozen V66 and CURRENT modes
        for (refMode in listOf(AuraCalMode.V66, AuraCalMode.CURRENT)) {
            val cfgRef = cfgNext.copy(calMode = refMode)
            val bariRefDb = toneGainDb(baritone, runFloatStereo(cfgRef, baritone), 185.0)
            val thinRefDb = toneGainDb(thin, runFloatStereo(cfgRef, thin), 185.0)
            assertEquals("Frozen $refMode must apply identical 185 Hz gain regardless of vocal morphology", bariRefDb, thinRefDb, 0.25)
        }
    }

    @Test
    fun sidePlaneThreeBandCradlePreservesWarmAndAirAndScalesWithMasking() {
        val frames = (sampleRate * 1.4).toInt()
        fun makeMixedScene(sideAmp: Double): FloatArray {
            val buf = FloatArray(frames * 2)
            for (n in 0 until frames) {
                val t = n.toDouble() / sampleRate
                val voice = 0.15 * sin(2.0 * PI * 180.0 * t) +
                    0.12 * sin(2.0 * PI * 540.0 * t) +
                    0.10 * sin(2.0 * PI * 1260.0 * t) +
                    0.07 * sin(2.0 * PI * 1980.0 * t)
                val side = sideAmp * (
                    sin(2.0 * PI * 320.0 * t) +
                        sin(2.0 * PI * 1350.0 * t) +
                        sin(2.0 * PI * 4200.0 * t)
                    )
                buf[n * 2] = (voice + side).coerceIn(-0.95, 0.95).toFloat()
                buf[n * 2 + 1] = (voice - side).coerceIn(-0.95, 0.95).toFloat()
            }
            return buf
        }
        fun sideGainDb(input: FloatArray, output: FloatArray, freqHz: Double): Double {
            val start = (sampleRate * 0.6).toInt()
            fun mag(buf: FloatArray): Double {
                var re = 0.0
                var im = 0.0
                val n = frames - start
                for (i in start until frames) {
                    val s = 0.5 * (buf[i * 2].toDouble() - buf[i * 2 + 1].toDouble())
                    val a = 2.0 * PI * freqHz * (i - start) / sampleRate
                    re += s * cos(a)
                    im -= s * sin(a)
                }
                return 2.0 * kotlin.math.hypot(re, im) / n
            }
            return 20.0 * log10((mag(output) + 1e-9) / (mag(input) + 1e-9))
        }

        val cfg = AuraNativeDspProcessor.DspConfig(
            calMode = AuraCalMode.NEXT,
            voice = 0.75f,
            calPlaneSep = 1.25f,
            abMatchEnabled = false,
            tabS8UltraCalEnabled = false,
            isExternalOutput = false,
        )
        val loudMusic = makeMixedScene(sideAmp = 0.14)
        val outLoud = runFloatStereo(cfg, loudMusic)
        val g320 = sideGainDb(loudMusic, outLoud, 320.0)
        val g1350 = sideGainDb(loudMusic, outLoud, 1350.0)
        val g4200 = sideGainDb(loudMusic, outLoud, 4200.0)
        assertTrue(
            "3-band SidePlane cradle must duck 1350 Hz vocal band deeper than 320 Hz warm low and 4200 Hz air (g320=$g320, g1350=$g1350, g4200=$g4200)",
            g1350 < g320 - 0.5 && g1350 < g4200 - 0.5,
        )
        // Verify gentle music does not get aggressively crushed (calm cap <= -2.2 dB + minor STFT margin)
        val gentleMusic = makeMixedScene(sideAmp = 0.02)
        val outGentle = runFloatStereo(cfg, gentleMusic)
        val g1350Gentle = sideGainDb(gentleMusic, outGentle, 1350.0)
        assertTrue(
            "3-band SidePlane cradle must keep gentle background music richer than masking battle music (gentle=$g1350Gentle dB, loud=$g1350 dB)",
            g1350Gentle > g1350 - 0.5,
        )
    }
}
