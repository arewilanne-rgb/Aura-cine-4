package com.example.player.dsp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.sin
import kotlin.math.sqrt

class LinkwitzRiley4BandSplitterTest {

    private val sampleRate = 48000.0

    @Test
    fun reconstructsFlatMagnitudeAcrossAudioBand() {
        val splitter = LinkwitzRiley4BandSplitter(lowCrossHz = 200.0, highCrossHz = 4000.0)
        splitter.configure(sampleRate)

        val testFreqsHz = doubleArrayOf(
            30.0, 60.0, 120.0, 200.0, 350.0, 700.0, 1500.0, 4000.0, 7500.0, 12000.0, 14000.0,
        )
        val settleSamples = 4096

        for (freq in testFreqsHz) {
            splitter.resetState()
            val cycles = maxOf(8, (0.25 * freq).toInt())
            val measureSamples = ((cycles * sampleRate) / freq).toInt()
            val totalSamples = settleSamples + measureSamples
            var inSq = 0.0
            var sumSq = 0.0
            for (n in 0 until totalSamples) {
                val x = 0.5 * sin(2.0 * PI * freq * n / sampleRate)
                splitter.process(x, x)
                val reconstructed = splitter.lowL + splitter.midL + splitter.highL
                assertTrue("Non-finite output at $freq Hz", reconstructed.isFinite())
                if (n >= settleSamples) {
                    inSq += x * x
                    sumSq += reconstructed * reconstructed
                }
            }
            val gainDb = 10.0 * log10((sumSq + 1e-18) / (inSq + 1e-18))
            assertTrue(
                "LR4 sum (low + mid + high) must reconstruct flat 0.00 dB at $freq Hz (got $gainDb dB)",
                abs(gainDb) < 0.05,
            )
        }
    }

    @Test
    fun preservesImpulseEnergyByParseval() {
        val splitter = LinkwitzRiley4BandSplitter(lowCrossHz = 200.0, highCrossHz = 4000.0)
        splitter.configure(sampleRate)

        var totalEnergy = 0.0
        val length = 16384
        for (n in 0 until length) {
            val impulse = if (n == 0) 1.0 else 0.0
            splitter.process(impulse, impulse)
            val sumL = splitter.lowL + splitter.midL + splitter.highL
            val sumR = splitter.lowR + splitter.midR + splitter.highR
            assertTrue("Impulse output must stay finite", sumL.isFinite() && sumR.isFinite())
            assertEquals("Identical L/R impulse must stay bit-matched", sumL, sumR, 1e-12)
            totalEnergy += sumL * sumL
        }

        assertTrue(
            "Parseval all-pass energy of Dirac impulse must equal 1.0 ± 0.001 (got $totalEnergy)",
            abs(totalEnergy - 1.0) < 0.001,
        )
    }

    @Test
    fun crossoverPointsSitAtMinusSixDbAndRejectStopbandBy24DbPerOctave() {
        val splitter = LinkwitzRiley4BandSplitter(lowCrossHz = 200.0, highCrossHz = 4000.0)
        splitter.configure(sampleRate)

        fun bandGainsDbAt(freqHz: Double): Triple<Double, Double, Double> {
            splitter.resetState()
            val total = 16384
            val settle = 4096
            var inSq = 0.0
            var lowSq = 0.0
            var midSq = 0.0
            var highSq = 0.0
            for (n in 0 until total) {
                val x = 0.5 * sin(2.0 * PI * freqHz * n / sampleRate)
                splitter.process(x, x)
                if (n >= settle) {
                    inSq += x * x
                    lowSq += splitter.lowL * splitter.lowL
                    midSq += splitter.midL * splitter.midL
                    highSq += splitter.highL * splitter.highL
                }
            }
            return Triple(
                10.0 * log10((lowSq + 1e-24) / (inSq + 1e-24)),
                10.0 * log10((midSq + 1e-24) / (inSq + 1e-24)),
                10.0 * log10((highSq + 1e-24) / (inSq + 1e-24)),
            )
        }

        // Exact 200 Hz crossover: Low and Mid meet at -6.02 dB, High deeply attenuated
        val (low200, mid200, high200) = bandGainsDbAt(200.0)
        assertTrue("Low band at 200 Hz crossover must be -6.0 dB ± 0.25 dB (got $low200 dB)", abs(low200 - (-6.02)) < 0.25)
        assertTrue("Mid band at 200 Hz crossover must be -6.0 dB ± 0.25 dB (got $mid200 dB)", abs(mid200 - (-6.02)) < 0.25)
        assertTrue("High band at 200 Hz must be deeply rejected (< -60 dB, got $high200 dB)", high200 < -60.0)

        // Exact 4 kHz crossover: Mid and High meet at -6.02 dB, Low deeply attenuated
        val (low4k, mid4k, high4k) = bandGainsDbAt(4000.0)
        assertTrue("Mid band at 4 kHz crossover must be -6.0 dB ± 0.25 dB (got $mid4k dB)", abs(mid4k - (-6.02)) < 0.25)
        assertTrue("High band at 4 kHz crossover must be -6.0 dB ± 0.25 dB (got $high4k dB)", abs(high4k - (-6.02)) < 0.25)
        assertTrue("Low band at 4 kHz must be deeply rejected (< -60 dB, got $low4k dB)", low4k < -60.0)

        // LR4 slope check: 2 octaves above 200 Hz (800 Hz) Low must be rejected by > 46 dB
        val (low800, _, _) = bandGainsDbAt(800.0)
        assertTrue("LR4 Low band 2 octaves above 200 Hz (800 Hz) must reject > 46 dB (got $low800 dB)", low800 < -46.0)

        // LR4 slope check: 2 octaves below 4 kHz (1 kHz) High must be rejected by > 46 dB
        val (_, _, high1k) = bandGainsDbAt(1000.0)
        assertTrue("LR4 High band 2 octaves below 4 kHz (1 kHz) must reject > 46 dB (got $high1k dB)", high1k < -46.0)
    }

    @Test
    fun keepsLeftAndRightChannelsStrictlyIndependentAndResettable() {
        val splitter = LinkwitzRiley4BandSplitter(lowCrossHz = 200.0, highCrossHz = 4000.0)
        splitter.configure(sampleRate)

        val total = 4096
        val firstRunL = DoubleArray(total)
        var maxRightLowLeak = 0.0
        var maxLeftHighLeak = 0.0

        for (n in 0 until total) {
            // Left = pure 75 Hz sub, Right = pure 9500 Hz air
            val inL = 0.6 * sin(2.0 * PI * 75.0 * n / sampleRate)
            val inR = 0.6 * cos(2.0 * PI * 9500.0 * n / sampleRate)
            splitter.process(inL, inR)
            firstRunL[n] = splitter.lowL + splitter.midL + splitter.highL
            if (n > 1024) {
                if (abs(splitter.lowR) > maxRightLowLeak) maxRightLowLeak = abs(splitter.lowR)
                if (abs(splitter.highL) > maxLeftHighLeak) maxLeftHighLeak = abs(splitter.highL)
            }
        }
        assertTrue("Left sub must not bleed into Right low band (leak=$maxRightLowLeak)", maxRightLowLeak < 1e-4)
        assertTrue("Right air must not bleed into Left high band (leak=$maxLeftHighLeak)", maxLeftHighLeak < 1e-4)

        // Resetting state must yield bit-identical determinism
        splitter.resetState()
        for (n in 0 until total) {
            val inL = 0.6 * sin(2.0 * PI * 75.0 * n / sampleRate)
            val inR = 0.6 * cos(2.0 * PI * 9500.0 * n / sampleRate)
            splitter.process(inL, inR)
            val recL = splitter.lowL + splitter.midL + splitter.highL
            assertEquals("resetState() must produce bit-identical output at sample $n", firstRunL[n], recL, 0.0)
        }
    }
}
