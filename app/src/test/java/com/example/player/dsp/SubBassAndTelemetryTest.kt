package com.example.player.dsp

import com.example.data.AuraCalMode
import com.example.data.AuraDeviceProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.log10
import kotlin.math.sin
import kotlin.math.sqrt

class SubBassAndTelemetryTest {

    private val sampleRate = 48000.0

    private fun makeSubFrame(): DspFrame = DspFrame().apply {
        sampleRateHz = sampleRate
        calMode = AuraCalMode.NEXT
        isNextOrCustom = true
        isExternalEffective = false
        look = LookSpec.NEUTRAL
        subBoostSm = 0.22
        punchScale = 0.20
        autoPunchMul = 1.0
        vocGateSmooth = 0.0
        impactAttackMs = 5.0
        impactBodyMs = 75.0
    }

    @Test
    fun highFreqFrontVerifierAcceptsWidebandImpactAndRejectsLowOnlySwell() {
        val frames = (sampleRate * 1.1).toInt()
        val hitFrame = (sampleRate * 0.45).toInt()

        // 1. Wideband transient impact (82 Hz sub + 3200 Hz crisp transient front)
        val subHit = SubBass().apply { prepare(sampleRate) }
        val fHit = makeSubFrame()
        var peakHfConfHit = 0.0
        var peakImpactBoostHit = 1.0
        for (n in 0 until frames) {
            val t = n.toDouble() / sampleRate
            val bed = 0.015 * sin(2.0 * PI * 300.0 * t)
            val hit = if (n >= hitFrame) {
                val dt = (n - hitFrame).toDouble() / sampleRate
                0.26 * exp(-dt / 0.060) * sin(2.0 * PI * 82.0 * t) +
                    0.16 * exp(-dt / 0.014) * sin(2.0 * PI * 3200.0 * t)
            } else {
                0.0
            }
            val s = bed + hit
            fHit.sigL = s; fHit.sigR = s; fHit.mid = s; fHit.side = 0.0
            subHit.process(fHit)
            if (subHit.lastHfFrontConf > peakHfConfHit) peakHfConfHit = subHit.lastHfFrontConf
            if (fHit.impactBoost > peakImpactBoostHit) peakImpactBoostHit = fHit.impactBoost
        }

        // 2. Pure low-frequency swell (72 Hz ramping smoothly over 280 ms, ZERO > 2 kHz content)
        val subSwell = SubBass().apply { prepare(sampleRate) }
        val fSwell = makeSubFrame()
        var peakHfConfSwell = 0.0
        var peakImpactBoostSwell = 1.0
        for (n in 0 until frames) {
            val t = n.toDouble() / sampleRate
            val env = when {
                t < 0.30 -> 0.02
                t < 0.58 -> 0.02 + 0.28 * ((t - 0.30) / 0.28)
                else -> 0.30 * exp(-(t - 0.58) / 0.14)
            }
            val s = env * sin(2.0 * PI * 72.0 * t)
            fSwell.sigL = s; fSwell.sigR = s; fSwell.mid = s; fSwell.side = 0.0
            subSwell.process(fSwell)
            if (subSwell.lastHfFrontConf > peakHfConfSwell) peakHfConfSwell = subSwell.lastHfFrontConf
            if (fSwell.impactBoost > peakImpactBoostSwell) peakImpactBoostSwell = fSwell.impactBoost
        }

        assertTrue(
            "Wideband transient impact must pass >2 kHz verifier (hfConf=$peakHfConfHit, boost=$peakImpactBoostHit)",
            peakHfConfHit > 0.45 && peakImpactBoostHit > 1.05,
        )
        assertTrue(
            "Pure low-frequency swell without >2 kHz front must be rejected (hfConf=$peakHfConfSwell, boost=$peakImpactBoostSwell)",
            peakHfConfSwell < 0.10 && peakImpactBoostSwell < 1.01,
        )
    }

    @Test
    fun splitImpactAttackAndBodyShapeIndependentEnvelopesAndDuckUnderVoice() {
        val frames = (sampleRate * 1.0).toInt()
        val hitFrame = (sampleRate * 0.40).toInt()

        fun runImpact(attackMs: Double, bodyMs: Double, vocGate: Double): DoubleArray {
            val stage = SubBass().apply {
                prepare(sampleRate)
                updateImpactTimes(attackMs, bodyMs)
            }
            val f = makeSubFrame().apply {
                impactAttackMs = attackMs
                impactBodyMs = bodyMs
                vocGateSmooth = vocGate
            }
            val outSub = DoubleArray(frames)
            for (n in 0 until frames) {
                val t = n.toDouble() / sampleRate
                val s = if (n >= hitFrame) {
                    val dt = (n - hitFrame).toDouble() / sampleRate
                    0.24 * exp(-dt / 0.070) * sin(2.0 * PI * 84.0 * t) +
                        0.16 * exp(-dt / 0.015) * sin(2.0 * PI * 3400.0 * t)
                } else {
                    0.01 * sin(2.0 * PI * 400.0 * t)
                }
                f.sigL = s; f.sigR = s; f.mid = s; f.side = 0.0
                stage.process(f)
                outSub[n] = f.subTotalL
            }
            return outSub
        }

        fun rmsDb(buf: DoubleArray, s: Int, e: Int): Double {
            var sum = 0.0
            for (n in s until e) sum += buf[n] * buf[n]
            return 10.0 * log10(sum / (e - s).coerceAtLeast(1) + 1e-18)
        }

        val fastAtk = runImpact(attackMs = 3.0, bodyMs = 75.0, vocGate = 0.0)
        val slowAtk = runImpact(attackMs = 10.0, bodyMs = 75.0, vocGate = 0.0)
        val shortBody = runImpact(attackMs = 4.0, bodyMs = 40.0, vocGate = 0.0)
        val longBody = runImpact(attackMs = 4.0, bodyMs = 120.0, vocGate = 0.0)
        val longBodyUnderSpeech = runImpact(attackMs = 4.0, bodyMs = 120.0, vocGate = 1.0)

        // Attack window (2..18 ms after hit): 3 ms attack must hit noticeably harder than 10 ms attack
        val atkStart = hitFrame + (sampleRate * 0.002).toInt()
        val atkEnd = hitFrame + (sampleRate * 0.018).toInt()
        val fastAtkDb = rmsDb(fastAtk, atkStart, atkEnd)
        val slowAtkDb = rmsDb(slowAtk, atkStart, atkEnd)
        assertTrue(
            "3 ms impactAttackMs must deliver stronger initial transient than 10 ms (fast=$fastAtkDb dB, slow=$slowAtkDb dB)",
            fastAtkDb > slowAtkDb + 0.4,
        )

        // Body tail window (45..120 ms after hit): 120 ms body must sustain fuller low tail than 40 ms
        val tailStart = hitFrame + (sampleRate * 0.045).toInt()
        val tailEnd = hitFrame + (sampleRate * 0.120).toInt()
        val shortBodyDb = rmsDb(shortBody, tailStart, tailEnd)
        val longBodyDb = rmsDb(longBody, tailStart, tailEnd)
        assertTrue(
            "120 ms impactBodyMs must sustain fuller sub tail than 40 ms (long=$longBodyDb dB, short=$shortBodyDb dB)",
            longBodyDb > shortBodyDb + 0.8,
        )

        // Vocal safety guardrail: active dialogue (vocGate=1.0) must clearly duck sub-tail bleed
        val speechTailDb = rmsDb(longBodyUnderSpeech, tailStart, tailEnd)
        assertTrue(
            "Active vocal speech must duck sub-impact tail cleanly so bass never muddies voices (speech=$speechTailDb dB vs clear=$longBodyDb dB)",
            speechTailDb < longBodyDb - 2.5,
        )
    }

    @Test
    fun antiImdSubLimiterAndDeviceProfileResolutionMatrix() {
        // 1. Dedicated Sub-Bus Anti-IMD Limiter caps massive sub peaks safely below 0.85
        val stage = SubBass().apply { prepare(sampleRate) }
        val f = makeSubFrame().apply { subBoostSm = 0.65 }
        var maxSubOut = 0.0
        for (n in 0 until 8192) {
            val massiveSub = 2.5 * sin(2.0 * PI * 65.0 * n / sampleRate)
            f.sigL = massiveSub; f.sigR = massiveSub; f.mid = massiveSub; f.side = 0.0
            stage.process(f)
            assertTrue("Sub output must stay finite", f.subTotalL.isFinite() && f.subTotalR.isFinite())
            val pk = maxOf(abs(f.subTotalL), abs(f.subTotalR))
            if (pk > maxSubOut) maxSubOut = pk
        }
        assertTrue(
            "Anti-IMD sub-bus limiter must cap extreme sub overload safely (maxSubOut=$maxSubOut)",
            maxSubOut <= 0.82,
        )

        // 2. DeviceProfileSpec.resolve(...) complete truth table
        assertEquals(
            "External headphones always override to HEADPHONES",
            DeviceProfileSpec.HEADPHONES,
            DeviceProfileSpec.resolve(AuraDeviceProfile.TAB_S8_ULTRA, isExternalOutput = true, tabS8UltraCalEnabled = true, isNextOrCustom = true),
        )
        assertEquals(
            "Explicit HEADPHONES profile resolves to HEADPHONES even on speakers",
            DeviceProfileSpec.HEADPHONES,
            DeviceProfileSpec.resolve(AuraDeviceProfile.HEADPHONES, isExternalOutput = false, tabS8UltraCalEnabled = true, isNextOrCustom = true),
        )
        assertEquals(
            "Reference modes (v66 / Actuel) on speakers resolve to FLAT_SPEAKERS",
            DeviceProfileSpec.FLAT_SPEAKERS,
            DeviceProfileSpec.resolve(AuraDeviceProfile.TAB_S8_ULTRA, isExternalOutput = false, tabS8UltraCalEnabled = true, isNextOrCustom = false),
        )
        assertEquals(
            "AUTO on speakers with S8U cal enabled in Next resolves to TAB_S8_ULTRA",
            DeviceProfileSpec.TAB_S8_ULTRA,
            DeviceProfileSpec.resolve(AuraDeviceProfile.AUTO, isExternalOutput = false, tabS8UltraCalEnabled = true, isNextOrCustom = true),
        )
        assertEquals(
            "AUTO on speakers with S8U cal disabled resolves to FLAT_SPEAKERS",
            DeviceProfileSpec.FLAT_SPEAKERS,
            DeviceProfileSpec.resolve(AuraDeviceProfile.AUTO, isExternalOutput = false, tabS8UltraCalEnabled = false, isNextOrCustom = true),
        )
        assertEquals(
            "Explicit GENERIC_TABLET resolves to GENERIC_TABLET in Next",
            DeviceProfileSpec.GENERIC_TABLET,
            DeviceProfileSpec.resolve(AuraDeviceProfile.GENERIC_TABLET, isExternalOutput = false, tabS8UltraCalEnabled = true, isNextOrCustom = true),
        )
        assertTrue(
            "Tab S8 Ultra landscape spacing must exceed Generic Tablet spacing",
            DeviceProfileSpec.TAB_S8_ULTRA.defaultSpkHalf(true) > DeviceProfileSpec.GENERIC_TABLET.defaultSpkHalf(true),
        )
    }

    @Test
    fun telemetryCsvLoggerRingBufferWrapAndRfc4180Escaping() {
        val logger = TelemetryCsvLogger(capacity = 3)
        fun snap(ts: Long, scene: String, tier: Int) = TelemetrySnapshot(
            timestampMs = ts,
            scene = scene,
            abGainDb = -1.25f,
            crestInDb = 12.5f,
            crestOutDb = 12.2f,
            crestDropDb = 0.3f,
            truePeakDb = -1.4f,
            corrLr = 0.72f,
            stereoWidth = 0.45f,
            xtcUs = 142f,
            vocGate = 0.85f,
            harmonicity = 0.91f,
            speakerChange = 0.12f,
            cpuLoadPct = 18.4f,
            qualityTier = tier,
        )

        // Append 5 entries into capacity-3 ring buffer -> must keep timestamps 3000, 4000, 5000 in FIFO order
        logger.append(snap(1000L, "Scene 1", 0))
        logger.append(snap(2000L, "Scene 2", 0))
        logger.append(snap(3000L, "Dialogue \"Calme\", S8U", 1))
        logger.append(snap(4000L, "Action", 2))
        logger.append(snap(5000L, "Climax", 0))

        assertEquals("Ring buffer size must cap at capacity 3", 3, logger.size())

        val lines = logger.toCsv().trim().lines()
        assertEquals("Header + 3 rows expected", 4, lines.size)
        assertEquals(TelemetryCsvLogger.CSV_HEADER, lines[0])
        assertTrue("Oldest retained row must be timestamp 3000 with RFC-4180 escaped quotes", lines[1].startsWith("3000,\"Dialogue \"\"Calme\"\", S8U\","))
        assertTrue("Middle retained row must be timestamp 4000", lines[2].startsWith("4000,\"Action\","))
        assertTrue("Newest retained row must be timestamp 5000", lines[3].startsWith("5000,\"Climax\","))
        assertEquals("Unescaped row must have exactly 15 columns", 15, lines[2].split(",").size)

        logger.clear()
        assertEquals("clear() must reset size to 0", 0, logger.size())
        assertEquals("Empty CSV must still output valid header line", 1, logger.toCsv().trim().lines().size)
    }

    @Test
    fun broadbandHilbertQuadratureHolds90DegreesAndRejectsVocalChestBleed() {
        // 1. Verify HilbertSubPhaseSplitter maintains 90 deg +/- 2.5 deg and unity gain across 35..105 Hz
        val testFreqs = doubleArrayOf(35.0, 50.0, 64.0, 85.0, 105.0)
        val frames = (sampleRate * 1.2).toInt()
        val settle = (sampleRate * 0.5).toInt()

        for (freq in testFreqs) {
            val hilbert = HilbertSubPhaseSplitter().apply { configure(sampleRate) }
            var e0 = 0.0
            var e1 = 0.0
            var dot = 0.0
            var inSq = 0.0
            for (n in 0 until frames) {
                val x = sin(2.0 * PI * freq * n / sampleRate)
                hilbert.process(x)
                if (n >= settle) {
                    val y0 = hilbert.iOut
                    val y1 = hilbert.qOut
                    e0 += y0 * y0
                    e1 += y1 * y1
                    dot += y0 * y1
                    inSq += x * x
                }
            }
            val mag0 = sqrt(e0 / inSq)
            val mag1 = sqrt(e1 / inSq)
            val cosPhase = dot / sqrt(e0 * e1 + 1e-18)
            val phaseDeg = Math.toDegrees(kotlin.math.acos(cosPhase.coerceIn(-1.0, 1.0)))
            assertTrue(
                "Hilbert out0 unity magnitude at $freq Hz (got $mag0)",
                abs(mag0 - 1.0) < 0.02,
            )
            assertTrue(
                "Hilbert out1 unity magnitude at $freq Hz (got $mag1)",
                abs(mag1 - 1.0) < 0.02,
            )
            assertTrue(
                "Hilbert phase difference at $freq Hz must be 90 +/- 2.5 deg (got $phaseDeg deg)",
                abs(phaseDeg - 90.0) < 2.5,
            )
        }

        // 2. Verify SubBass broadband harmonics synthesize strong 2f at 74 Hz (148 Hz) with deep rejection at 222 Hz vocal chest
        val sub = SubBass().apply { prepare(sampleRate) }
        val f = makeSubFrame().apply { subBoostSm = 0.36; punchScale = 0.0; vocGateSmooth = 0.0 }
        val subFrames = (sampleRate * 2.4).toInt()
        val subSettle = (sampleRate * 1.7).toInt()
        val subOut = DoubleArray(subFrames)
        for (n in 0 until subFrames) {
            val s = 0.30 * sin(2.0 * PI * 74.0 * n / sampleRate)
            f.sigL = s; f.sigR = s; f.mid = s; f.side = 0.0
            sub.process(f)
            subOut[n] = f.subTotalL
        }
        fun dftAmp(targetHz: Double): Double {
            var c = 0.0
            var s = 0.0
            for (n in subSettle until subFrames) {
                val a = 2.0 * PI * targetHz * n / sampleRate
                c += subOut[n] * kotlin.math.cos(a)
                s += subOut[n] * sin(a)
            }
            return 2.0 * sqrt(c * c + s * s) / (subFrames - subSettle)
        }
        val amp148 = dftAmp(148.0)
        val amp222 = dftAmp(222.0)
        assertTrue("74 Hz sub must synthesize crisp 148 Hz upper-bass harmonic (amp148=$amp148)", amp148 > 0.0035)
        assertTrue(
            "222 Hz vocal-chest harmonic bleed must be rejected by > 16 dB vs 148 Hz (amp222=$amp222 vs amp148=$amp148)",
            amp222 < amp148 * 0.16,
        )
    }
}
