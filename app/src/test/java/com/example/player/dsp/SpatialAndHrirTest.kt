package com.example.player.dsp

import com.example.data.AuraCalMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.log10
import kotlin.math.sin
import kotlin.math.sqrt

class SpatialAndHrirTest {

    private val sampleRate = 48000.0

    @Test
    fun hrirBankThreeProfilesHaveUnityMonoCenterSumAndDistinctBinauralResponses() {
        val bank = HrirBank().apply { prepare(sampleRate) }

        val peakIpsiIdx = IntArray(3)
        val peakContraIdx = IntArray(3)
        for (p in 0..2) {
            val ipsi = bank.ipsiTaps(p)
            val contra = bank.contraTaps(p)
            assertEquals("HRIR profile $p must have 64 taps", HrirBank.TAPS, ipsi.size)
            assertEquals("HRIR profile $p contra must have 64 taps", HrirBank.TAPS, contra.size)

            var sumIpsi = 0.0
            var sumContra = 0.0
            var maxI = -1.0
            var maxC = -1.0
            for (k in 0 until HrirBank.TAPS) {
                sumIpsi += ipsi[k]
                sumContra += contra[k]
                if (abs(ipsi[k]) > maxI) {
                    maxI = abs(ipsi[k])
                    peakIpsiIdx[p] = k
                }
                if (abs(contra[k]) > maxC) {
                    maxC = abs(contra[k])
                    peakContraIdx[p] = k
                }
            }
            assertEquals(
                "Profile $p mono-center DC sum (ipsi + contra) must be exact unity to avoid vocal coloration",
                1.0,
                sumIpsi + sumContra,
                1e-6,
            )
            assertTrue(
                "Profile $p contralateral arrival (${peakContraIdx[p]}) must lag ipsilateral (${peakIpsiIdx[p]})",
                peakContraIdx[p] > peakIpsiIdx[p],
            )
        }

        // Wider profiles (Proximite 0 < Cinema 1 < Large 2) must exhibit monotonically increasing ITD lag
        val itd0 = peakContraIdx[0] - peakIpsiIdx[0]
        val itd1 = peakContraIdx[1] - peakIpsiIdx[1]
        val itd2 = peakContraIdx[2] - peakIpsiIdx[2]
        assertTrue(
            "HRIR ITD must widen across profiles Proximite < Cinema < Large (itd0=$itd0, itd1=$itd1, itd2=$itd2)",
            itd0 < itd1 && itd1 < itd2,
        )

        // Pure centered mono voice through Spatial HRIR must stay identical L == R and uncolored
        val spatial = Spatial().apply { prepare(sampleRate) }
        val f = DspFrame().apply {
            sampleRateHz = sampleRate
            calMode = AuraCalMode.NEXT
            isNextOrCustom = true
            isExternalEffective = true
            hrtfActive = true
            hrtfIdx = 1
            hrtfXfGainSm = 0.22
            hrtfConchaMixSm = 0.17
            roomMixSm = 0.0
            rearMixSm = 0.0
            domeMixSm = 0.0
            xtcMixSm = 0.0
        }
        var maxLrDiff = 0.0
        for (n in 0 until 2048) {
            val v = 0.22 * sin(2.0 * PI * 900.0 * n / sampleRate)
            f.midOut = v
            f.sideBase = 0.0
            f.extraSide = 0.0
            spatial.process(f)
            val diff = abs(f.hrtfAddL - f.hrtfAddR)
            if (diff > maxLrDiff) maxLrDiff = diff
        }
        assertTrue(
            "Centered mono voice through 64-tap binaural HRIR must remain strictly symmetric L == R (maxDiff=$maxLrDiff)",
            maxLrDiff < 1e-12,
        )
    }

    @Test
    fun asymmetricXtcAndGeometryCoupledEarlyReflectionsAdaptToHeadAndTabletGeometry() {
        val spatial = Spatial().apply { prepare(sampleRate) }

        // 1. Geometry-coupled early reflection taps adapt smoothly to distance and speaker spacing
        spatial.updateGeometry(spkHalfMeters = 0.12, distMeters = 0.40)
        val nearL1 = spatial.tapL1
        val nearL3 = spatial.tapL3
        val nearR2 = spatial.tapR2
        spatial.updateGeometry(spkHalfMeters = 0.20, distMeters = 0.90)
        assertTrue(
            "Larger distance/spacing must lengthen geometry-coupled early reflection taps " +
                "(L1: $nearL1->${spatial.tapL1}, L3: $nearL3->${spatial.tapL3}, R2: $nearR2->${spatial.tapR2})",
            spatial.tapL1 > nearL1 && spatial.tapL3 > nearL3 && spatial.tapR2 > nearR2,
        )

        // 2. Asymmetric XTC: off-center head (xtcTapFL != xtcTapFR, xtcIldL != xtcIldR) produces distinct L/R cancellation
        // while centered mono voice (side = 0) produces exact 0.0 XTC output
        val spAsym = Spatial().apply {
            prepare(sampleRate)
            updateXtcRegularization(0.00018)
        }
        val fMono = DspFrame().apply {
            sampleRateHz = sampleRate
            calMode = AuraCalMode.NEXT
            isNextOrCustom = true
            isExternalEffective = false
            hrtfActive = false
            xtcMixSm = 0.48
            xtcCpuFade = 1.0
            xtcLpA = 0.28
            xtcTapF = 8.6
            xtcTapFL = 10.5
            xtcTapFR = 6.7
            xtcIldL = 0.94
            xtcIldR = 1.06
            vocGateSmooth = 0.0
        }
        var maxMonoXtc = 0.0
        for (n in 0 until 512) {
            fMono.midOut = 0.30 * sin(2.0 * PI * 600.0 * n / sampleRate)
            fMono.sideBase = 0.0
            fMono.side = 0.0
            spAsym.process(fMono)
            maxMonoXtc = maxOf(maxMonoXtc, abs(fMono.xtcAddL), abs(fMono.xtcAddR))
        }
        assertEquals("Centered mono voice must generate ZERO XTC crosstalk", 0.0, maxMonoXtc, 1e-12)

        // Feed stereo side signal under asymmetric head geometry -> L and R XTC must deviate from pure anti-symmetry
        var asymSq = 0.0
        var sumSq = 0.0
        for (n in 0 until 2048) {
            val s = 0.24 * sin(2.0 * PI * 1150.0 * n / sampleRate)
            fMono.midOut = 0.0
            fMono.sideBase = s
            fMono.side = s
            fMono.sideOut = s
            spAsym.process(fMono)
            if (n >= 256) {
                // For symmetric head (tapFL == tapFR, ildL == ildR), xtcAddR == -xtcAddL so (xtcAddL + xtcAddR) == 0.0
                val asym = fMono.xtcAddL + fMono.xtcAddR
                asymSq += asym * asym
                sumSq += fMono.xtcAddL * fMono.xtcAddL + fMono.xtcAddR * fMono.xtcAddR
            }
        }
        val asymRatio = sqrt(asymSq / (sumSq + 1e-18))
        assertTrue(
            "Asymmetric head offset must generate active, distinct L/R XTC compensation (sumSq=$sumSq, asymRatio=$asymRatio)",
            sumSq > 1e-3 && asymRatio > 0.10,
        )
    }

    @Test
    fun causalFir2x2XtcAchievesRealCrosstalkCancellationWithZeroMonoLeak() {
        val spatial = Spatial().apply { prepare(sampleRate) }
        val tau = 0.000137
        val gContra = 0.82
        val fc = DspTuning.L5_SideAndSpatial.XTC_HI_SHADOW_LANDSCAPE_HZ
        spatial.rebuildXtcFir2x2(tau, tau, gContra, gContra, fc)

        // 1. Evaluate acoustic crosstalk cancellation improvement at 1.8 kHz (symmetric Tab S8U plant)
        val f = 1800.0
        var dRe = 1.0
        var dIm = 0.0
        var cRe = 0.0
        var cIm = 0.0
        val kTaps = spatial.firTapCount()
        for (n in 0 until kTaps) {
            val a = -2.0 * PI * f * n / sampleRate
            val ca = cos(a)
            val sa = sin(a)
            dRe += spatial.firDiagTap(n) * ca
            dIm += spatial.firDiagTap(n) * sa
            cRe += spatial.firCrossLTap(n) * ca
            cIm += spatial.firCrossLTap(n) * sa
        }
        val wl = f / fc
        val lpDen = 1.0 + wl * wl
        val lpRe = 1.0 / lpDen
        val lpIm = -wl / lpDen
        val ph = -2.0 * PI * f * tau
        val pRe = gContra * (lpRe * cos(ph) - lpIm * sin(ph))
        val pIm = gContra * (lpRe * sin(ph) + lpIm * cos(ph))
        val eLRe = dRe + (pRe * cRe - pIm * cIm)
        val eLIm = dIm + (pRe * cIm + pIm * cRe)
        val eRRe = (pRe * dRe - pIm * dIm) + cRe
        val eRIm = (pRe * dIm + pIm * dRe) + cIm
        val drySepDb = 20.0 * log10(1.0 / (hypot(pRe, pIm) + 1e-12))
        val firSepDb = 20.0 * log10((hypot(eLRe, eLIm) + 1e-12) / (hypot(eRRe, eRIm) + 1e-12))
        val improvementDb = firSepDb - drySepDb
        val sideGainDb = 20.0 * log10(hypot(dRe - cRe, dIm - cIm))

        assertTrue(
            "2x2 FIR XTC must deliver >6 dB crosstalk cancellation at 1.8 kHz (got ${improvementDb} dB, firSep=${firSepDb} dB)",
            improvementDb > 6.0,
        )
        assertTrue(
            "2x2 FIR XTC side gain must stay bounded (<+8 dB, got ${sideGainDb} dB)",
            sideGainDb < 8.0,
        )

        // 2. Verify exact zero output on centered mono voice & bypass on V66
        val fMono = DspFrame().apply {
            sampleRateHz = sampleRate
            calMode = AuraCalMode.NEXT
            isNextOrCustom = true
            isExternalEffective = false
            xtcMixSm = 0.68
            xtcCpuFade = 1.0
            xtcTapFL = tau * sampleRate
            xtcTapFR = tau * sampleRate
            xtcIldL = 1.0
            xtcIldR = 1.0
            xtcIldLoL = 1.0
            xtcIldLoR = 1.0
            xtcIldHiL = 1.0
            xtcIldHiR = 1.0
        }
        var maxMonoLeak = 0.0
        for (n in 0 until 512) {
            fMono.midOut = 0.28 * sin(2.0 * PI * 750.0 * n / sampleRate)
            fMono.side = 0.0
            fMono.sideBase = 0.0
            fMono.sideOut = 0.0
            spatial.process(fMono)
            maxMonoLeak = maxOf(maxMonoLeak, abs(fMono.xtcAddL), abs(fMono.xtcAddR))
        }
        assertEquals("2x2 FIR XTC must have zero leak on centered mono voice", 0.0, maxMonoLeak, 1e-12)
    }
}
