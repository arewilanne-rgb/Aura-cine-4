package com.example.player.dsp

import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.tanh

/**
 * 3D Spatialization stage:
 * - 6 asymmetric prime early reflections
 * - Blauert Rear Wrap (anti-phase enveloping) & Blauert Overhead Dome (median-plane correlated >3.1 kHz)
 * - 4x4 Hadamard Micro-FDN room diffusion (smoothly crossfaded by [DspFrame.fdnCpuFade] under high CPU)
 * - Calibrated Geometric Stereo-Dipole XTC (>220 Hz Side, smoothly crossfaded by [DspFrame.xtcCpuFade])
 * - 3-Profile Headphone Binaural HRTF Crossfeed + Concha resonance
 */
class Spatial : DspStage {
    private val sideXtcHp = MonoBiquad()
    private val rearBlauertContour = StereoBiquad()
    private val hrtfConcha = StereoBiquad()

    private var reflBufL = FloatArray(2048)
    private var reflBufR = FloatArray(2048)
    private var reflWriteIdx = 0
    private var tapL1 = 207; private var tapL2 = 379; private var tapL3 = 607
    private var tapR1 = 245; private var tapR2 = 451; private var tapR3 = 725
    private var tapRear1 = 912; private var tapRear2 = 1392; private var tapRear3 = 984; private var tapRear4 = 1512
    private var tapDome1 = 178; private var tapDome2 = 235; private var tapDome3 = 341; private var tapDome4 = 398
    private var rearShadowLpL = 0.0; private var rearShadowLpR = 0.0; private var rearShadowLpA = 0.32
    private var domeLpL = 0.0; private var domeLpR = 0.0; private var domeHpA = 0.34

    private var fdnMask = 2047
    private var fdnW = 0
    private var fdnBuf0 = FloatArray(2048)
    private var fdnBuf1 = FloatArray(2048)
    private var fdnBuf2 = FloatArray(2048)
    private var fdnBuf3 = FloatArray(2048)
    private var fdnD0 = 547; private var fdnD1 = 739; private var fdnD2 = 953; private var fdnD3 = 1187
    private var fdnLp0 = 0.0; private var fdnLp1 = 0.0; private var fdnLp2 = 0.0; private var fdnLp3 = 0.0

    var xtcBufSize: Int = 64
        private set
    private var xtcMask = 63
    private var xtcBuf = FloatArray(64)
    private var xtcW = 0
    private var xtcLp = 0.0

    private var xfMask = 63
    private var xfBufL = FloatArray(64)
    private var xfBufR = FloatArray(64)
    private var xfW = 0
    private var xfLpL = 0.0; private var xfLpR = 0.0; private var xfLpA = 0.09
    private var xfMidLpL = 0.0; private var xfMidLpR = 0.0; private var xfMidLpA = 0.21
    var xfTap0 = 12; private set
    var xfTap1 = 15; private set
    var xfTap2 = 10; private set

    override fun prepare(sampleRateHz: Double) {
        val fs = sampleRateHz
        val neededLen = max(2048, (fs * 0.042).toInt().nextPowerOfTwo())
        if (reflBufL.size != neededLen) {
            reflBufL = FloatArray(neededLen)
            reflBufR = FloatArray(neededLen)
        }
        tapL1 = ((fs * 0.0043).toInt()).coerceIn(16, reflBufL.size - 8)
        tapL2 = ((fs * 0.0079).toInt()).coerceIn(32, reflBufL.size - 8)
        tapL3 = ((fs * 0.0127).toInt()).coerceIn(64, reflBufL.size - 8)
        tapR1 = ((fs * 0.0051).toInt()).coerceIn(16, reflBufL.size - 8)
        tapR2 = ((fs * 0.0094).toInt()).coerceIn(32, reflBufL.size - 8)
        tapR3 = ((fs * 0.0151).toInt()).coerceIn(64, reflBufL.size - 8)
        tapRear1 = ((fs * 0.0190).toInt()).coerceIn(64, reflBufL.size - 8)
        tapRear2 = ((fs * 0.0290).toInt()).coerceIn(96, reflBufL.size - 8)
        tapRear3 = ((fs * 0.0205).toInt()).coerceIn(64, reflBufL.size - 8)
        tapRear4 = ((fs * 0.0315).toInt()).coerceIn(96, reflBufL.size - 8)
        tapDome1 = ((fs * 0.00370).toInt()).coerceIn(12, reflBufL.size - 8)
        tapDome2 = ((fs * 0.00382).toInt()).coerceIn(12, reflBufL.size - 8)
        tapDome3 = ((fs * 0.00690).toInt()).coerceIn(24, reflBufL.size - 8)
        tapDome4 = ((fs * 0.00705).toInt()).coerceIn(24, reflBufL.size - 8)
        rearShadowLpA = 1.0 - exp(-2.0 * PI * 2950.0 / fs)
        domeHpA = 1.0 - exp(-2.0 * PI * 3100.0 / fs)

        sideXtcHp.setHighPass(fs, 220.0, 0.7071)
        rearBlauertContour.setPeaking(fs, 1100.0, 0.85, 2.8)
        hrtfConcha.setPeaking(fs, 2750.0, 1.35, 2.2)

        val fdnLen = if (fs > 96000.0) 8192 else if (fs > 50000.0) 4096 else 2048
        if (fdnBuf0.size != fdnLen) {
            fdnBuf0 = FloatArray(fdnLen)
            fdnBuf1 = FloatArray(fdnLen)
            fdnBuf2 = FloatArray(fdnLen)
            fdnBuf3 = FloatArray(fdnLen)
        }
        fdnMask = fdnLen - 1
        val fScale = fs / 48000.0
        fdnD0 = (547.0 * fScale).toInt().coerceIn(32, fdnLen - 8)
        fdnD1 = (739.0 * fScale).toInt().coerceIn(32, fdnLen - 8)
        fdnD2 = (953.0 * fScale).toInt().coerceIn(32, fdnLen - 8)
        fdnD3 = (1187.0 * fScale).toInt().coerceIn(32, fdnLen - 8)

        val xtcLen = if (fs > 96000.0) 128 else 64
        if (xtcBuf.size != xtcLen) {
            xtcBuf = FloatArray(xtcLen)
            xfBufL = FloatArray(xtcLen)
            xfBufR = FloatArray(xtcLen)
        }
        xtcBufSize = xtcLen
        xtcMask = xtcLen - 1
        xfMask = xtcLen - 1
        xfLpA = 1.0 - exp(-2.0 * PI * 720.0 / fs)
        xfMidLpA = 1.0 - exp(-2.0 * PI * 1850.0 / fs)
        xfTap0 = (0.00024 * fs).toInt().coerceIn(1, xtcLen - 4)
        xfTap1 = (0.00031 * fs).toInt().coerceIn(1, xtcLen - 4)
        xfTap2 = (0.000205 * fs).toInt().coerceIn(1, xtcLen - 4)

        reset()
    }

    override fun reset() {
        sideXtcHp.resetState()
        rearBlauertContour.resetState()
        hrtfConcha.resetState()
        reflBufL.fill(0f); reflBufR.fill(0f); reflWriteIdx = 0
        rearShadowLpL = 0.0; rearShadowLpR = 0.0
        domeLpL = 0.0; domeLpR = 0.0
        fdnBuf0.fill(0f); fdnBuf1.fill(0f); fdnBuf2.fill(0f); fdnBuf3.fill(0f)
        fdnW = 0; fdnLp0 = 0.0; fdnLp1 = 0.0; fdnLp2 = 0.0; fdnLp3 = 0.0
        xtcBuf.fill(0f); xtcW = 0; xtcLp = 0.0
        xfBufL.fill(0f); xfBufR.fill(0f); xfW = 0
        xfLpL = 0.0; xfLpR = 0.0; xfMidLpL = 0.0; xfMidLpR = 0.0
    }

    override fun process(frame: DspFrame) {
        val isNextOrCustom = frame.isNextOrCustom
        val vocGate = frame.vocGateSmooth
        val sideOut = frame.sideOut
        val dlgPriorityMul = frame.dlgPriorityMul
        val mask = reflBufL.size - 1

        // 1. Early reflections buffer write
        val midSeedMul = if (isNextOrCustom) (1.0 - 0.92 * vocGate) * 0.08 else 0.16
        val reflInL = (sideOut * 0.80 + frame.mid * midSeedMul).toFloat()
        val reflInR = (-sideOut * 0.80 + frame.mid * midSeedMul).toFloat()
        reflBufL[reflWriteIdx] = reflInL
        reflBufR[reflWriteIdx] = reflInR

        val earlyRefL = reflBufL[(reflWriteIdx - tapL1) and mask] * 0.48 +
            reflBufR[(reflWriteIdx - tapL2) and mask] * 0.32 -
            reflBufL[(reflWriteIdx - tapL3) and mask] * 0.20
        val earlyRefR = reflBufR[(reflWriteIdx - tapR1) and mask] * 0.48 -
            reflBufL[(reflWriteIdx - tapR2) and mask] * 0.32 +
            reflBufR[(reflWriteIdx - tapR3) and mask] * 0.20

        // 2. Blauert Rear Wrap (reflBufR carries -sideOut -> keep +rScale on R for negative L/R correlation)
        val rearSigL: Double
        val rearSigR: Double
        if (frame.rearMixSm > 1e-4) {
            val rRawL = 0.62 * reflBufL[(reflWriteIdx - tapRear1) and mask] -
                0.42 * reflBufL[(reflWriteIdx - tapRear2) and mask]
            val rRawR = 0.62 * reflBufR[(reflWriteIdx - tapRear3) and mask] -
                0.42 * reflBufR[(reflWriteIdx - tapRear4) and mask]
            rearShadowLpL += rearShadowLpA * (rRawL - rearShadowLpL)
            rearShadowLpR += rearShadowLpA * (rRawR - rearShadowLpR)
            val rContourL = rearBlauertContour.processL(rearShadowLpL)
            val rContourR = rearBlauertContour.processR(rearShadowLpR)
            val rScale = frame.rearMixSm * (1.0 - 0.32 * vocGate)
            rearSigL = rScale * (0.65 * rearShadowLpL + 0.35 * rContourL)
            rearSigR = rScale * (0.65 * rearShadowLpR + 0.35 * rContourR)
        } else {
            rearShadowLpL *= 0.98
            rearShadowLpR *= 0.98
            rearSigL = 0.0
            rearSigR = 0.0
        }

        // 3. Blauert Overhead Vertical Dome (median-plane correlated >3.1 kHz cue)
        val domeSigL: Double
        val domeSigR: Double
        if (frame.domeMixSm > 1e-4) {
            val dRawL = 0.68 * reflBufL[(reflWriteIdx - tapDome1) and mask] -
                0.32 * reflBufL[(reflWriteIdx - tapDome3) and mask]
            val dRawR = 0.68 * reflBufL[(reflWriteIdx - tapDome2) and mask] -
                0.32 * reflBufL[(reflWriteIdx - tapDome4) and mask]
            domeLpL += domeHpA * (dRawL - domeLpL)
            domeLpR += domeHpA * (dRawR - domeLpR)
            val dScale = frame.domeMixSm * (1.0 - 0.40 * vocGate)
            domeSigL = dScale * (dRawL - domeLpL)
            domeSigR = dScale * (dRawR - domeLpR)
        } else {
            domeLpL *= 0.98
            domeLpR *= 0.98
            domeSigL = 0.0
            domeSigR = 0.0
        }
        reflWriteIdx = (reflWriteIdx + 1) and mask

        // 4. 4x4 Hadamard Orthogonal Micro-FDN (smoothly crossfaded by fdnCpuFade under CPU Tier >= 2)
        val rL: Double
        val rR: Double
        val effRoomMix = frame.roomMixSm * frame.autoRoomMul
        val fdnFade = frame.fdnCpuFade
        if (isNextOrCustom && effRoomMix > 1e-4 && fdnFade > 1e-4) {
            val d0 = fdnBuf0[(fdnW - fdnD0) and fdnMask].toDouble()
            val d1 = fdnBuf1[(fdnW - fdnD1) and fdnMask].toDouble()
            val d2 = fdnBuf2[(fdnW - fdnD2) and fdnMask].toDouble()
            val d3 = fdnBuf3[(fdnW - fdnD3) and fdnMask].toDouble()
            val lpA = frame.fdnPollLp
            fdnLp0 += lpA * (d0 - fdnLp0)
            fdnLp1 += lpA * (d1 - fdnLp1)
            fdnLp2 += lpA * (d2 - fdnLp2)
            fdnLp3 += lpA * (d3 - fdnLp3)
            val s01 = fdnLp0 + fdnLp1
            val d01 = fdnLp0 - fdnLp1
            val s23 = fdnLp2 + fdnLp3
            val d23 = fdnLp2 - fdnLp3
            val fb = (frame.look.fdnFb * 1.16) * dlgPriorityMul * fdnFade
            fdnBuf0[fdnW] = (sideOut + (s01 + s23) * fb).toFloat()
            fdnBuf1[fdnW] = (0.75 * sideOut + (d01 + d23) * fb).toFloat()
            fdnBuf2[fdnW] = (-0.75 * sideOut + (s01 - s23) * fb).toFloat()
            fdnBuf3[fdnW] = (-sideOut + (d01 - d23) * fb).toFloat()
            val fdnOutL = 0.38 * (fdnLp0 + fdnLp2)
            val fdnOutR = 0.38 * (fdnLp1 + fdnLp3)
            val fdnWgt = 0.38 * fdnFade
            val earlyWgt = 1.0 - fdnWgt
            rL = (earlyWgt * earlyRefL + fdnWgt * fdnOutL) * effRoomMix * dlgPriorityMul
            rR = (earlyWgt * earlyRefR + fdnWgt * fdnOutR) * effRoomMix * dlgPriorityMul
        } else {
            if (isNextOrCustom) {
                fdnBuf0[fdnW] = 0f; fdnBuf1[fdnW] = 0f; fdnBuf2[fdnW] = 0f; fdnBuf3[fdnW] = 0f
                fdnLp0 *= 0.96; fdnLp1 *= 0.96; fdnLp2 *= 0.96; fdnLp3 *= 0.96
            }
            rL = earlyRefL * effRoomMix * dlgPriorityMul
            rR = earlyRefR * effRoomMix * dlgPriorityMul
        }
        fdnW = (fdnW + 1) and fdnMask

        // 5. Geometric Stereo-Dipole XTC on >220 Hz Side (crossfaded by xtcCpuFade under CPU Tier >= 3)
        val sideForXtc = sideXtcHp.process(sideOut)
        val effXtcMix = frame.xtcMixSm * frame.xtcCpuFade
        val xtcAdd = if (effXtcMix > 1e-4) {
            val tapF = frame.xtcTapF
            val tapI = tapF.toInt()
            val tapFr = tapF - tapI
            val dXtc = xtcBuf[(xtcW - tapI) and xtcMask] * (1.0 - tapFr) +
                xtcBuf[(xtcW - tapI - 1) and xtcMask] * tapFr
            xtcLp += frame.xtcLpA * (dXtc - xtcLp)
            val rawFb = effXtcMix * (1.0 - 0.30 * vocGate) * xtcLp
            val satFb = 0.54 * tanh(rawFb / 0.54)
            xtcBuf[xtcW] = (sideForXtc + satFb).toFloat()
            satFb
        } else {
            xtcBuf[xtcW] = 0f
            xtcLp *= 0.98
            0.0
        }
        xtcW = (xtcW + 1) and xtcMask

        // 6. Width & 3-Profile Binaural Headphone HRTF Crossfeed + Concha
        val effWidthGain = frame.widthGainSm * frame.autoWidthMul
        val widthKeep = if (effWidthGain < 1.0) effWidthGain else 1.0
        val sideBase = if (isNextOrCustom) {
            (frame.side + (sideOut - frame.sideSpatial)) * widthKeep
        } else {
            sideOut * widthKeep
        }
        val sideBurstBloom = 1.0 + 0.85 * (frame.impactBoost - 1.0).coerceAtLeast(0.0) * (1.0 - 0.85 * vocGate)
        val extraSide = sideOut * (effWidthGain - 1.0).coerceAtLeast(0.0) * dlgPriorityMul * sideBurstBloom

        var hrtfAddL = 0.0
        var hrtfAddR = 0.0
        if (frame.hrtfXfGainSm > 1e-4) {
            xfBufL[xfW] = (frame.midOut + sideBase + extraSide).toFloat()
            xfBufR[xfW] = (frame.midOut - sideBase - extraSide).toFloat()
            val xfdL = xfBufL[(xfW - frame.hrtfTap) and xfMask].toDouble()
            val xfdR = xfBufR[(xfW - frame.hrtfTap) and xfMask].toDouble()
            xfLpL += xfLpA * (xfdL - xfLpL)
            xfLpR += xfLpA * (xfdR - xfLpR)
            xfMidLpL += xfMidLpA * (xfdL - xfMidLpL)
            xfMidLpR += xfMidLpA * (xfdR - xfMidLpR)
            val cL = hrtfConcha.processL(xfdL)
            val cR = hrtfConcha.processR(xfdR)
            hrtfAddL = frame.hrtfXfGainSm * ((xfLpR - xfLpL) + frame.hrtfIldMid * (xfMidLpR - xfMidLpL)) +
                frame.hrtfConchaMixSm * (cL - 0.35 * cR)
            hrtfAddR = frame.hrtfXfGainSm * ((xfLpL - xfLpR) + frame.hrtfIldMid * (xfMidLpL - xfMidLpR)) +
                frame.hrtfConchaMixSm * (cR - 0.35 * cL)
        } else {
            xfBufL[xfW] = 0f; xfBufR[xfW] = 0f
            xfLpL *= 0.98; xfLpR *= 0.98
            xfMidLpL *= 0.98; xfMidLpR *= 0.98
        }
        xfW = (xfW + 1) and xfMask

        frame.sideBase = sideBase
        frame.extraSide = extraSide
        frame.xtcAdd = xtcAdd
        frame.rL = rL
        frame.rR = rR
        frame.rearSigL = rearSigL
        frame.rearSigR = rearSigR
        frame.domeSigL = domeSigL
        frame.domeSigR = domeSigR
        frame.hrtfAddL = hrtfAddL
        frame.hrtfAddR = hrtfAddR
    }

    private fun Int.nextPowerOfTwo(): Int {
        var v = max(1, this - 1)
        v = v or (v shr 1)
        v = v or (v shr 2)
        v = v or (v shr 4)
        v = v or (v shr 8)
        v = v or (v shr 16)
        return v + 1
    }
}
