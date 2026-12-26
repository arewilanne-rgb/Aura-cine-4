package com.example.player.dsp

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.tanh

/**
 * 3D Spatialization stage:
 * - 6 asymmetric prime early reflections coupled dynamically to tablet speaker geometry (`spkHalf` & `dist`)
 *   with Thiran Order-1 all-pass fractional delay interpolation on Next/Custom (0 dB HF fidelity)
 * - Blauert Rear Wrap (anti-phase enveloping) & Blauert Overhead Dome (median-plane correlated >3.1 kHz)
 * - Modulated 8x8 Sylvester-Hadamard Micro-FDN with input all-pass diffuser (smoothly crossfaded by [DspFrame.fdnCpuFade])
 * - Asymmetric Band-Regularized Geometric Stereo-Dipole XTC with Hermite 4-point interpolation & off-axis Band 2 auto-recede
 * - 3-Profile 64-Tap Short Binaural HRIR / BRIR Headphone Engine ([HrirBank]) + gentle BS2B low-frequency crossfeed
 */
class Spatial : DspStage {
    private val sideXtcHp = MonoBiquad()
    private val xtcRegNotchL = MonoBiquad()
    private val xtcRegNotchR = MonoBiquad()
    private val rearBlauertContour = StereoBiquad()
    private val hrtfConcha = StereoBiquad()
    // Aura Next speakers-only lateral HF phase micro-diffusion (>1.2 kHz Side-only, unit magnitude, 0% Mid)
    private val sideDiffHp = MonoBiquad()
    private val sideDiffApL = MonoBiquad()
    private val sideDiffApR = MonoBiquad()
    val hrirBank = HrirBank()

    // Thiran Order-1 all-pass interpolators (zero alloc, flat 0 dB HF response; gated to isNextOrCustom)
    private val erThiranL1 = ThiranAllPass1(); private val erThiranL2 = ThiranAllPass1(); private val erThiranL3 = ThiranAllPass1()
    private val erThiranR1 = ThiranAllPass1(); private val erThiranR2 = ThiranAllPass1(); private val erThiranR3 = ThiranAllPass1()
    private val xtcLoThiranL = ThiranAllPass1(); private val xtcLoThiranR = ThiranAllPass1()
    private val xtcHiThiranL = ThiranAllPass1(); private val xtcHiThiranR = ThiranAllPass1()
    private val fdnModThiran2 = ThiranAllPass1(); private val fdnModThiran5 = ThiranAllPass1()

    private var sampleRateHz = 48000.0
    private var lastGeomSpkHalf = -1.0
    private var lastGeomDist = -1.0
    private var curRegCombHz = -1.0
    private var targetRegCombHz = 3650.0

    private var reflBufL = FloatArray(4096)
    private var reflBufR = FloatArray(4096)
    private var reflWriteIdx = 0
    var tapL1 = 634; private set
    var tapL2 = 979; private set
    var tapL3 = 1238; private set
    var tapR1 = 749; private set
    var tapR2 = 1157; private set
    var tapR3 = 1463; private set
    private var curTapL1 = 634.0; private var curTapL2 = 979.0; private var curTapL3 = 1238.0
    private var curTapR1 = 749.0; private var curTapR2 = 1157.0; private var curTapR3 = 1463.0
    private var legacyTapL1 = 207; private var legacyTapL2 = 379; private var legacyTapL3 = 607
    private var legacyTapR1 = 245; private var legacyTapR2 = 451; private var legacyTapR3 = 725
    private var curLegacyTapL1 = 207.0; private var curLegacyTapL2 = 379.0; private var curLegacyTapL3 = 607.0
    private var curLegacyTapR1 = 245.0; private var curLegacyTapR2 = 451.0; private var curLegacyTapR3 = 725.0
    private var geomTapAlpha = 0.0005
    private var tapRear1 = 912; private var tapRear2 = 1392; private var tapRear3 = 984; private var tapRear4 = 1512
    private var tapDome1 = 178; private var tapDome2 = 235; private var tapDome3 = 341; private var tapDome4 = 398
    private var rearShadowLpL = 0.0; private var rearShadowLpR = 0.0
    private var rearShadowLpA = 0.32; private var rearShadowLpASpk = 0.27
    private var domeLpL = 0.0; private var domeLpR = 0.0
    private var domeHpA = 0.34; private var domeHpASpk = 0.39; private var domeHpANext = 0.42
    private var domeElevLoL = 0.0; private var domeElevLoR = 0.0
    private var domeElevTopL = 0.0; private var domeElevTopR = 0.0
    private var domeElevLoA = 0.59; private var domeElevTopA = 0.76
    private var erAirLpL = 0.0; private var erAirLpR = 0.0; private var erAirLpA = 0.41
    // Linear figure-ground vocal halo (speakers-only, outside XTC, zero mono coloration / zero headphone leak)
    private var vocHaloBuf = FloatArray(2048)
    private var vocHaloMask = 2047
    private var vocHaloW = 0
    private var vocHaloTapL = 758
    private var vocHaloTapR = 1046
    private var midEarlyTapL = 326
    private var midEarlyTapR = 547
    private var midEarlyLpL = 0.0; private var midEarlyLpR = 0.0; private var midEarlyLpA = 0.40
    private var vocHaloHpState = 0.0
    private var vocHaloHpA = 0.036
    private var vocHaloLpL = 0.0
    private var vocHaloLpR = 0.0
    private var vocHaloLpA = 0.316

    // Modulated 8x8 Sylvester-Hadamard Micro-FDN + 22 ms diffuse pre-delay + dynamic 3.3–6.4 kHz air absorption + Schroeder diffuser (Next/Custom only)
    private var fdnPreBuf = FloatArray(2048)
    private var fdnPreMask = 2047
    private var fdnPreW = 0
    private var fdnPreTap = 1056
    private var fdnAirLp = 0.0
    private var fdnAirLpA = 0.54
    private var fdnAirLpMinA = 0.35
    private var fdnAirLpMaxA = 0.57
    private var fdnMask = 2047
    private var fdnW = 0
    private var fdnBuf0 = FloatArray(2048); private var fdnBuf1 = FloatArray(2048)
    private var fdnBuf2 = FloatArray(2048); private var fdnBuf3 = FloatArray(2048)
    private var fdnBuf4 = FloatArray(2048); private var fdnBuf5 = FloatArray(2048)
    private var fdnBuf6 = FloatArray(2048); private var fdnBuf7 = FloatArray(2048)
    private var fdnD0 = 197; private var fdnD1 = 251; private var fdnD2 = 311; private var fdnD3 = 389
    private var fdnD4 = 463; private var fdnD5 = 547; private var fdnD6 = 641; private var fdnD7 = 739
    private var fdnLp0 = 0.0; private var fdnLp1 = 0.0; private var fdnLp2 = 0.0; private var fdnLp3 = 0.0
    private var fdnLp4 = 0.0; private var fdnLp5 = 0.0; private var fdnLp6 = 0.0; private var fdnLp7 = 0.0
    private var fdnDiffX1 = 0.0; private var fdnDiffY1 = 0.0
    private var fdnModPhase = 0.0
    private var fdnModInc = 2.0 * PI * 0.35 / 48000.0
    private var fdnModDepthSamples = 12.0

    var xtcBufSize: Int = 64
        private set
    private var xtcMask = 63
    // Band 1: Low-Mid Diffraction XTC (200-950 Hz, Woodworth 1.12x ITD + dip recovery)
    private var xtcLoBufL = FloatArray(64)
    private var xtcLoBufR = FloatArray(64)
    private var xtcLoLpL = 0.0
    private var xtcLoLpR = 0.0
    private var curXtcTapLoFL = -1.0
    private var curXtcTapLoFR = -1.0
    private var xtcSplitLpState = 0.0
    private var xtcSplitA = 0.117
    // Band 2: High-Mid / Presence Head-Shadow XTC (950-6000 Hz, adaptive comb regularization + off-axis recede)
    private var xtcBufL = FloatArray(64)
    private var xtcBufR = FloatArray(64)
    private var xtcW = 0
    private var xtcLpL = 0.0
    private var xtcLpR = 0.0
    private var curXtcTapFL = -1.0
    private var curXtcTapFR = -1.0
    private var xtcLoRecLpState = 0.0
    private var xtcPresHpLp1 = 0.0
    private var xtcPresHpLp2 = 0.0
    private var xtcPresHpA = 0.230
    private var xtcPresAirLp1 = 0.0
    private var xtcPresAirLp2 = 0.0
    private var xtcPresAirA = 0.513
    private var xtcOffAxisFade = 1.0
    private var xtcOffAxisAlpha = 0.000052
    // Bond #2: Causal Regularized 2x2 FIR XTC (32 taps <= 50 kHz, 64 taps > 50 kHz; zero allocations in process)
    private var xtcFirK = 32
    private var xtcFirMask = 31
    private var xtcFirW = 0
    private var xtcFirBufL = FloatArray(32)
    private var xtcFirBufR = FloatArray(32)
    private var xtcFirDiag = FloatArray(32)
    private var xtcFirCrossL = FloatArray(32)
    private var xtcFirCrossR = FloatArray(32)
    private val xtcFirReD = DoubleArray(65)
    private val xtcFirImD = DoubleArray(65)
    private val xtcFirReL = DoubleArray(65)
    private val xtcFirImL = DoubleArray(65)
    private val xtcFirReR = DoubleArray(65)
    private val xtcFirImR = DoubleArray(65)
    private var xtcFirTauL = -1.0
    private var xtcFirTauR = -1.0
    private var xtcFirGL = -1.0
    private var xtcFirGR = -1.0
    private var xtcFirGHiL = -1.0
    private var xtcFirFc = -1.0

    // Gentle BS2B headphone low-frequency crossfeed (<700 Hz, -11 dB; strictly Side-only so 0 dB mono coloration)
    private var bs2bLpState = 0.0
    private var bs2bLpA = 0.0875
    private var bs2bFadeSm = 0.0

    var xfTap0 = 12; private set
    var xfTap1 = 15; private set
    var xfTap2 = 10; private set

    // Orthogonal Scene Respiration envelope (modulates spatial stage only; never touches centered vocal midOut)
    private var sceneResp = 0.0
    private var respAtk = 0.00015
    private var respRel = 0.00004
    private var respEnvA = 0.0005
    private var respSideEnv = 0.0
    private var respMidEnv = 1e-6
    // Ultra-slow 0.035 Hz diffuse ambience micro-drift & 2.5 s scene-coupled ER depth (Next/Custom only)
    private var ambDriftPhase = 0.0
    private var ambDriftInc = 2.0 * PI * 0.035 / 48000.0
    private var erArcAlpha = 0.0000083
    private var erDepthModSm = 1.0
    // [BOOST+ Piste 1] Dynamic Stage Bloom on orchestral climaxes outside dialogue (+10..15% Plan 3 diffuse & aerial dome)
    private var stageBloomSm = 0.0
    private var stageBloomAtk = 0.000013
    private var stageBloomRel = 0.000038
    private var stageBloomDlgRel = 0.000055
    // Smoothed side presence envelope (2 ms atk / 25 ms rel) to avoid zero-crossing chopper clicks on Next/Custom
    private var sidePresEnv = 0.0
    private var sidePresAtk = 0.01036
    private var sidePresRel = 0.000833

    companion object {
        private const val INV_SQRT_8 = 0.35355339059327373
    }

    override fun prepare(sampleRateHz: Double) {
        val fs = sampleRateHz
        this.sampleRateHz = fs
        val neededLen = max(4096, (fs * 0.085).toInt().nextPowerOfTwo())
        if (reflBufL.size != neededLen) {
            reflBufL = FloatArray(neededLen)
            reflBufR = FloatArray(neededLen)
        }
        val haloLen = max(2048, (fs * 0.045).toInt().nextPowerOfTwo())
        if (vocHaloBuf.size != haloLen) {
            vocHaloBuf = FloatArray(haloLen)
        }
        vocHaloMask = haloLen - 1
        lastGeomSpkHalf = -1.0
        lastGeomDist = -1.0
        geomTapAlpha = 1.0 - exp(-1.0 / (fs * 0.045))
        updateGeometry(spkHalfMeters = 0.159, distMeters = 0.55)
        snapGeometryTaps()

        val l5 = DspTuning.L5_SideAndSpatial
        vocHaloTapL = (fs * l5.VOC_HALO_TAP_L_SEC).toInt().coerceIn(32, haloLen - 8)
        vocHaloTapR = (fs * l5.VOC_HALO_TAP_R_SEC).toInt().coerceIn(32, haloLen - 8)
        midEarlyTapL = (fs * l5.MID_EARLY_TAP_L_SEC).toInt().coerceIn(24, haloLen - 8)
        midEarlyTapR = (fs * l5.MID_EARLY_TAP_R_SEC).toInt().coerceIn(24, haloLen - 8)
        midEarlyLpA = 1.0 - exp(-2.0 * PI * l5.MID_EARLY_AIR_LP_HZ / fs)
        vocHaloHpA = 1.0 - exp(-2.0 * PI * l5.VOC_HALO_HP_HZ / fs)
        vocHaloLpA = 1.0 - exp(-2.0 * PI * l5.VOC_HALO_LP_HZ / fs)

        val fdnPreLen = max(2048, (fs * 0.032).toInt().nextPowerOfTwo())
        if (fdnPreBuf.size != fdnPreLen) {
            fdnPreBuf = FloatArray(fdnPreLen)
        }
        fdnPreMask = fdnPreLen - 1
        fdnPreTap = (fs * l5.FDN_PREDELAY_SEC).toInt().coerceIn(64, fdnPreLen - 8)
        fdnAirLpA = 1.0 - exp(-2.0 * PI * l5.FDN_AIR_LP_HZ / fs)
        fdnAirLpMinA = 1.0 - exp(-2.0 * PI * l5.FDN_AIR_LP_MIN_HZ / fs)
        fdnAirLpMaxA = 1.0 - exp(-2.0 * PI * l5.FDN_AIR_LP_MAX_HZ / fs)

        tapRear1 = ((fs * 0.0190).toInt()).coerceIn(64, reflBufL.size - 8)
        tapRear2 = ((fs * 0.0290).toInt()).coerceIn(96, reflBufL.size - 8)
        tapRear3 = ((fs * 0.0205).toInt()).coerceIn(64, reflBufL.size - 8)
        tapRear4 = ((fs * 0.0315).toInt()).coerceIn(96, reflBufL.size - 8)
        tapDome1 = ((fs * 0.00370).toInt()).coerceIn(12, reflBufL.size - 8)
        tapDome2 = ((fs * 0.00382).toInt()).coerceIn(12, reflBufL.size - 8)
        tapDome3 = ((fs * 0.00690).toInt()).coerceIn(24, reflBufL.size - 8)
        tapDome4 = ((fs * 0.00705).toInt()).coerceIn(24, reflBufL.size - 8)
        rearShadowLpA = 1.0 - exp(-2.0 * PI * 2950.0 / fs)
        rearShadowLpASpk = 1.0 - exp(-2.0 * PI * 2450.0 / fs)
        domeHpA = 1.0 - exp(-2.0 * PI * 3100.0 / fs)
        domeHpASpk = 1.0 - exp(-2.0 * PI * 3800.0 / fs)
        domeHpANext = 1.0 - exp(-2.0 * PI * l5.DOME_HP_HZ_NEXT / fs)
        domeElevLoA = 1.0 - exp(-2.0 * PI * 6800.0 / fs)
        domeElevTopA = 1.0 - exp(-2.0 * PI * 11000.0 / fs)
        erAirLpA = 1.0 - exp(-2.0 * PI * l5.ER_AIR_LP_HZ / fs)

        sideXtcHp.setHighPass(fs, 200.0, 0.7071)
        sideDiffHp.setHighPass(fs, 1200.0, 0.7071)
        sideDiffApL.setAllPass(fs, 3200.0, 0.70)
        sideDiffApR.setAllPass(fs, 4800.0, 0.70)
        xtcSplitA = 1.0 - exp(-2.0 * PI * 850.0 / fs)
        xtcPresHpA = 1.0 - exp(-2.0 * PI * 2000.0 / fs)
        xtcPresAirA = 1.0 - exp(-2.0 * PI * 5500.0 / fs)
        xtcOffAxisAlpha = 1.0 - exp(-1.0 / (fs * l5.XTC_OFFAXIS_FADE_MS * 0.001))
        bs2bLpA = 1.0 - exp(-2.0 * PI * l5.BS2B_LP_HZ / fs)
        curRegCombHz = -1.0
        updateXtcRegularization(xtcTauS = 0.000137)
        rearBlauertContour.setPeaking(fs, 1100.0, 0.85, 2.8)
        hrtfConcha.setPeaking(fs, 2750.0, 1.35, 2.2)
        hrirBank.prepare(fs)

        val fdnLen = if (fs > 96000.0) 8192 else if (fs > 50000.0) 4096 else 2048
        if (fdnBuf0.size != fdnLen) {
            fdnBuf0 = FloatArray(fdnLen); fdnBuf1 = FloatArray(fdnLen)
            fdnBuf2 = FloatArray(fdnLen); fdnBuf3 = FloatArray(fdnLen)
            fdnBuf4 = FloatArray(fdnLen); fdnBuf5 = FloatArray(fdnLen)
            fdnBuf6 = FloatArray(fdnLen); fdnBuf7 = FloatArray(fdnLen)
        }
        fdnMask = fdnLen - 1
        val fScale = fs / 48000.0
        fdnD0 = (431.0 * fScale).toInt().coerceIn(32, fdnLen - 24)
        fdnD1 = (557.0 * fScale).toInt().coerceIn(32, fdnLen - 24)
        fdnD2 = (701.0 * fScale).toInt().coerceIn(32, fdnLen - 24)
        fdnD3 = (863.0 * fScale).toInt().coerceIn(32, fdnLen - 24)
        fdnD4 = (1051.0 * fScale).toInt().coerceIn(32, fdnLen - 24)
        fdnD5 = (1259.0 * fScale).toInt().coerceIn(32, fdnLen - 24)
        fdnD6 = (1471.0 * fScale).toInt().coerceIn(32, fdnLen - 24)
        fdnD7 = (1697.0 * fScale).toInt().coerceIn(32, fdnLen - 24)
        fdnModInc = 2.0 * PI * l5.FDN_MOD_HZ / fs
        fdnModDepthSamples = (l5.FDN_MOD_DEPTH_MS * 0.001 * fs).coerceIn(1.0, 16.0)

        val xtcLen = if (fs > 96000.0) 128 else 64
        if (xtcBufL.size != xtcLen) {
            xtcLoBufL = FloatArray(xtcLen)
            xtcLoBufR = FloatArray(xtcLen)
            xtcBufL = FloatArray(xtcLen)
            xtcBufR = FloatArray(xtcLen)
        }
        xtcBufSize = xtcLen
        xtcMask = xtcLen - 1
        val firK = if (fs > 50000.0) 64 else 32
        if (xtcFirBufL.size != firK) {
            xtcFirBufL = FloatArray(firK)
            xtcFirBufR = FloatArray(firK)
            xtcFirDiag = FloatArray(firK)
            xtcFirCrossL = FloatArray(firK)
            xtcFirCrossR = FloatArray(firK)
        }
        xtcFirK = firK
        xtcFirMask = firK - 1
        xtcFirTauL = -1.0
        rebuildXtcFir2x2(0.000137, 0.000137, 0.82, 0.82, l5.XTC_HI_SHADOW_LANDSCAPE_HZ)
        xfTap0 = (0.00024 * fs).toInt().coerceIn(1, xtcLen - 4)
        xfTap1 = (0.00031 * fs).toInt().coerceIn(1, xtcLen - 4)
        xfTap2 = (0.000205 * fs).toInt().coerceIn(1, xtcLen - 4)
        respAtk = 1.0 - exp(-1.0 / (fs * 0.140))
        respRel = 1.0 - exp(-1.0 / (fs * 0.520))
        respEnvA = 1.0 - exp(-1.0 / (fs * 0.045))
        ambDriftInc = 2.0 * PI * l5.AMB_DRIFT_HZ / fs
        erArcAlpha = 1.0 - exp(-1.0 / (fs * DspTuning.L1_FloorAndVocal.SCENE_ARC_TC_SEC))
        stageBloomAtk = 1.0 - exp(-1.0 / (fs * l5.STAGE_BLOOM_RISE_TC_SEC))
        stageBloomRel = 1.0 - exp(-1.0 / (fs * l5.STAGE_BLOOM_FALL_TC_SEC))
        stageBloomDlgRel = 1.0 - exp(-1.0 / (fs * l5.STAGE_BLOOM_DLG_FALL_TC_SEC))
        sidePresAtk = 1.0 - exp(-1.0 / (fs * 0.002))
        sidePresRel = 1.0 - exp(-1.0 / (fs * 0.025))

        reset()
    }

    override fun reset() {
        sideXtcHp.resetState()
        xtcRegNotchL.resetState()
        xtcRegNotchR.resetState()
        rearBlauertContour.resetState()
        hrtfConcha.resetState()
        sideDiffHp.resetState()
        sideDiffApL.resetState()
        sideDiffApR.resetState()
        hrirBank.reset()
        erThiranL1.reset(); erThiranL2.reset(); erThiranL3.reset()
        erThiranR1.reset(); erThiranR2.reset(); erThiranR3.reset()
        xtcLoThiranL.reset(); xtcLoThiranR.reset()
        xtcHiThiranL.reset(); xtcHiThiranR.reset()
        fdnModThiran2.reset(); fdnModThiran5.reset()
        reflBufL.fill(0f); reflBufR.fill(0f); reflWriteIdx = 0
        vocHaloBuf.fill(0f); vocHaloW = 0; vocHaloHpState = 0.0; vocHaloLpL = 0.0; vocHaloLpR = 0.0
        midEarlyLpL = 0.0; midEarlyLpR = 0.0
        sidePresEnv = 0.0
        fdnPreBuf.fill(0f); fdnPreW = 0; fdnAirLp = 0.0
        rearShadowLpL = 0.0; rearShadowLpR = 0.0
        domeLpL = 0.0; domeLpR = 0.0
        domeElevLoL = 0.0; domeElevLoR = 0.0
        domeElevTopL = 0.0; domeElevTopR = 0.0
        erAirLpL = 0.0; erAirLpR = 0.0
        fdnBuf0.fill(0f); fdnBuf1.fill(0f); fdnBuf2.fill(0f); fdnBuf3.fill(0f)
        fdnBuf4.fill(0f); fdnBuf5.fill(0f); fdnBuf6.fill(0f); fdnBuf7.fill(0f)
        fdnW = 0
        fdnLp0 = 0.0; fdnLp1 = 0.0; fdnLp2 = 0.0; fdnLp3 = 0.0
        fdnLp4 = 0.0; fdnLp5 = 0.0; fdnLp6 = 0.0; fdnLp7 = 0.0
        fdnDiffX1 = 0.0; fdnDiffY1 = 0.0; fdnModPhase = 0.0
        xtcLoBufL.fill(0f); xtcLoBufR.fill(0f); xtcLoLpL = 0.0; xtcLoLpR = 0.0
        curXtcTapLoFL = -1.0; curXtcTapLoFR = -1.0; xtcSplitLpState = 0.0
        xtcBufL.fill(0f); xtcBufR.fill(0f); xtcW = 0; xtcLpL = 0.0; xtcLpR = 0.0
        xtcFirBufL.fill(0f); xtcFirBufR.fill(0f); xtcFirW = 0
        curXtcTapFL = -1.0; curXtcTapFR = -1.0
        xtcLoRecLpState = 0.0
        xtcPresHpLp1 = 0.0; xtcPresHpLp2 = 0.0
        xtcPresAirLp1 = 0.0; xtcPresAirLp2 = 0.0
        xtcOffAxisFade = 1.0
        bs2bLpState = 0.0; bs2bFadeSm = 0.0
        sceneResp = 0.0; respSideEnv = 0.0; respMidEnv = 1e-6
        ambDriftPhase = 0.0; erDepthModSm = 1.0
        stageBloomSm = 0.0
        snapGeometryTaps()
    }

    private fun snapGeometryTaps() {
        curTapL1 = tapL1.toDouble(); curTapL2 = tapL2.toDouble(); curTapL3 = tapL3.toDouble()
        curTapR1 = tapR1.toDouble(); curTapR2 = tapR2.toDouble(); curTapR3 = tapR3.toDouble()
        curLegacyTapL1 = legacyTapL1.toDouble(); curLegacyTapL2 = legacyTapL2.toDouble(); curLegacyTapL3 = legacyTapL3.toDouble()
        curLegacyTapR1 = legacyTapR1.toDouble(); curLegacyTapR2 = legacyTapR2.toDouble(); curLegacyTapR3 = legacyTapR3.toDouble()
    }

    private fun readInterp(buf: FloatArray, mask: Int, tapF: Double): Double {
        val ti = tapF.toInt()
        val fr = tapF - ti
        val a = buf[(reflWriteIdx - ti) and mask].toDouble()
        val b = buf[(reflWriteIdx - ti - 1) and mask].toDouble()
        return a + (b - a) * fr
    }

    private fun readThiran(buf: FloatArray, writeIdx: Int, mask: Int, tapF: Double, thiran: ThiranAllPass1): Double {
        val ti = floor(tapF - 0.5).toInt().coerceAtLeast(1)
        val frac = (tapF - ti).coerceIn(0.45, 1.55)
        val x = buf[(writeIdx - ti) and mask].toDouble()
        return thiran.process(x, frac)
    }

    /**
     * Couples the 6 asymmetric early reflection taps dynamically to calibrated speaker half-spacing
     * and viewing distance so the virtual room scales naturally with physical listening geometry.
     */
    fun updateGeometry(spkHalfMeters: Double, distMeters: Double) {
        val spk = spkHalfMeters.coerceIn(0.10, 0.22)
        val dist = distMeters.coerceIn(0.30, 1.10)
        if (abs(spk - lastGeomSpkHalf) < 0.001 && abs(dist - lastGeomDist) < 0.005) return
        lastGeomSpkHalf = spk
        lastGeomDist = dist

        val l5 = DspTuning.L5_SideAndSpatial
        val fs = sampleRateHz
        val maxTap = reflBufL.size - 8
        // Distance scales virtual room depth (0.78x at 30 cm -> 1.32x at 110 cm); speaker width tunes L/R asymmetry
        val depthScale = (0.78 + 0.68 * ((dist - 0.30) / 0.80)).coerceIn(0.75, 1.35)
        val widthAsym = (1.14 + 0.45 * ((spk - 0.10) / 0.12)).coerceIn(1.12, 1.24)
        // Haas-separated out-of-tablet early reflections (used exclusively on Next/Custom)
        tapL1 = ((fs * l5.ER_TAP1_SEC * depthScale).toInt()).coerceIn(16, maxTap)
        tapL2 = ((fs * l5.ER_TAP2_SEC * depthScale).toInt()).coerceIn(32, maxTap)
        tapL3 = ((fs * l5.ER_TAP3_SEC * depthScale).toInt()).coerceIn(64, maxTap)
        tapR1 = ((fs * l5.ER_TAP1_SEC * depthScale * widthAsym).toInt()).coerceIn(16, maxTap)
        tapR2 = ((fs * l5.ER_TAP2_SEC * depthScale * widthAsym).toInt()).coerceIn(32, maxTap)
        tapR3 = ((fs * l5.ER_TAP3_SEC * depthScale * widthAsym).toInt()).coerceIn(64, maxTap)
        // Frozen legacy taps preserving exact 0.0 drift on V66 / CURRENT golden references
        legacyTapL1 = ((fs * 0.0043 * depthScale).toInt()).coerceIn(16, maxTap)
        legacyTapL2 = ((fs * 0.0079 * depthScale).toInt()).coerceIn(32, maxTap)
        legacyTapL3 = ((fs * 0.0127 * depthScale).toInt()).coerceIn(64, maxTap)
        legacyTapR1 = ((fs * 0.0043 * depthScale * widthAsym).toInt()).coerceIn(16, maxTap)
        legacyTapR2 = ((fs * 0.0079 * depthScale * widthAsym).toInt()).coerceIn(32, maxTap)
        legacyTapR3 = ((fs * 0.0127 * depthScale * widthAsym).toInt()).coerceIn(64, maxTap)
    }

    /**
     * Regularizes the XTC dipole feedback path at the natural comb frequency `f_comb = 1 / (2 * tau)`
     * so cancellation avoids metallic ringing without shrinking the sweet spot.
     * Slews notch center frequency smoothly in bounded increments so rapid live distance sweeps stay click-free.
     */
    fun updateXtcRegularization(xtcTauS: Double) {
        val combHz = (1.0 / (2.0 * xtcTauS.coerceIn(0.00007, 0.00042))).coerceIn(1100.0, 6500.0)
        targetRegCombHz = combHz
        val nextHz = if (curRegCombHz < 0.0) {
            combHz
        } else {
            val delta = combHz - curRegCombHz
            if (abs(delta) < 40.0) return
            curRegCombHz + delta.coerceIn(-60.0, 60.0)
        }
        curRegCombHz = nextHz
        val l5 = DspTuning.L5_SideAndSpatial
        xtcRegNotchL.setPeakingAnalogMatched(sampleRateHz, nextHz, l5.XTC_COMB_NOTCH_Q, l5.XTC_COMB_NOTCH_DB)
        xtcRegNotchR.setPeakingAnalogMatched(sampleRateHz, nextHz, l5.XTC_COMB_NOTCH_Q, l5.XTC_COMB_NOTCH_DB)
    }

    internal fun firDiagTap(idx: Int): Double = xtcFirDiag[idx].toDouble()
    internal fun firCrossLTap(idx: Int): Double = xtcFirCrossL[idx].toDouble()
    internal fun firTapCount(): Int = xtcFirK

    /**
     * Bond #2: Builds causal minimum-phase regularized 2x2 FIR XTC delta taps (`H_inv - I`)
     * with Woodworth low-frequency diffraction and comb-frequency Tikhonov damping. Zero allocations.
     */
    fun rebuildXtcFir2x2(tauL: Double, tauR: Double, gL: Double, gR: Double, shadowFcHz: Double) {
        rebuildXtcFir2x2(tauL, tauR, gL, gR, gL, gR, shadowFcHz)
    }

    /**
     * Bond #2: Builds causal minimum-phase regularized 2x2 FIR XTC delta taps (`H_inv - I`)
     * with Woodworth low-frequency diffraction, spherical head-shadow frequency blending
     * (symmetric < 550 Hz, asymmetric > 1.4 kHz), and comb-frequency Tikhonov damping. Zero allocations.
     */
    fun rebuildXtcFir2x2(
        tauL: Double,
        tauR: Double,
        gLoL: Double,
        gLoR: Double,
        gHiL: Double,
        gHiR: Double,
        shadowFcHz: Double,
    ) {
        val fs = sampleRateHz
        val m = 128
        val halfM = 64
        val kTaps = xtcFirK
        val tauAvg = 0.5 * (tauL + tauR)
        val fComb = 1.0 / max(1e-5, tauL + tauR)
        val twoPi = 2.0 * PI
        val invFc = 1.0 / max(400.0, shadowFcHz)
        for (k in 0..halfM) {
            val f = k.toDouble() * fs / m
            val wh = f / 250.0
            val hpDen = 1.0 + wh * wh
            val hpRe = (wh * wh) / hpDen
            val hpIm = wh / hpDen
            val wl = f * invFc
            val lpDen = 1.0 + wl * wl
            val lpRe = 1.0 / lpDen
            val lpIm = -wl / lpDen
            val hbRe = hpRe * lpRe - hpIm * lpIm
            val hbIm = hpRe * lpIm + hpIm * lpRe
            val wood = 1.0 + 0.12 * (1.0 - smoothStep(450.0, 1400.0, f))
            val phL = -twoPi * f * tauL * wood
            val phR = -twoPi * f * tauR * wood
            val df = (f - fComb) / (0.30 * fComb)
            val rho = 0.78 * (1.0 - 0.18 * exp(-0.5 * df * df))
            val cL = cos(phL); val sL = sin(phL)
            val cR = cos(phR); val sR = sin(phR)
            val kLRe = rho * gHiL * (hbRe * cL - hbIm * sL)
            val kLIm = rho * gHiL * (hbRe * sL + hbIm * cL)
            val kRRe = rho * gHiR * (hbRe * cR - hbIm * sR)
            val kRIm = rho * gHiR * (hbRe * sR + hbIm * cR)
            val pRe = kLRe * kRRe - kLIm * kRIm
            val pIm = kLRe * kRIm + kLIm * kRRe
            val dRe = 1.0 - pRe
            val dIm = -pIm
            val mag2 = dRe * dRe + dIm * dIm + 1e-12
            val iRe = dRe / mag2
            val iIm = -dIm / mag2
            xtcFirReD[k] = pRe * iRe - pIm * iIm
            xtcFirImD[k] = pRe * iIm + pIm * iRe
            xtcFirReL[k] = -(kLRe * iRe - kLIm * iIm)
            xtcFirImL[k] = -(kLRe * iIm + kLIm * iRe)
            xtcFirReR[k] = -(kRRe * iRe - kRIm * iIm)
            xtcFirImR[k] = -(kRRe * iIm + kRIm * iRe)
        }
        val invM = 1.0 / m
        val taperStart = kTaps - 6
        for (n in 0 until kTaps) {
            val nyq = if ((n and 1) == 0) 1.0 else -1.0
            var sD = xtcFirReD[0] + nyq * xtcFirReD[halfM]
            var sL = xtcFirReL[0] + nyq * xtcFirReL[halfM]
            var sR = xtcFirReR[0] + nyq * xtcFirReR[halfM]
            val wBase = twoPi * n * invM
            for (k in 1 until halfM) {
                val ang = wBase * k
                val c = cos(ang); val s = sin(ang)
                sD += 2.0 * (xtcFirReD[k] * c - xtcFirImD[k] * s)
                sL += 2.0 * (xtcFirReL[k] * c - xtcFirImL[k] * s)
                sR += 2.0 * (xtcFirReR[k] * c - xtcFirImR[k] * s)
            }
            val win = if (n < taperStart) 1.0 else 0.5 + 0.5 * cos(PI * (n - taperStart) / 6.0)
            val sc = invM * win
            xtcFirDiag[n] = (sD * sc).toFloat()
            xtcFirCrossL[n] = (sL * sc).toFloat()
            xtcFirCrossR[n] = (sR * sc).toFloat()
        }
        xtcFirTauL = tauL
        xtcFirTauR = tauR
        xtcFirGL = gLoL
        xtcFirGR = gLoR
        xtcFirGHiL = gHiL
        xtcFirFc = shadowFcHz
    }

    override fun process(frame: DspFrame) {
        val isNextOrCustom = frame.isNextOrCustom
        val vocGate = frame.vocGateSmooth
        val sideOut = frame.sideOut
        val dlgPriorityMul = frame.dlgPriorityMul
        val mask = reflBufL.size - 1
        val l5 = DspTuning.L5_SideAndSpatial
        val l1b = DspTuning.L1b_Heritage

        // 0. Orthogonal Scene Respiration envelope (0=OFF, 1=NATURAL, 2=SPECTACULAR) + musical depth cue
        respSideEnv += respEnvA * (abs(sideOut) - respSideEnv)
        respMidEnv += respEnvA * (abs(frame.midOut) - respMidEnv)
        val sideRatio = (respSideEnv / (respMidEnv + respSideEnv + 1e-6)).coerceIn(0.0, 1.0)
        val musicDepthOpen = if (isNextOrCustom) {
            max((1.0 - vocGate) * smoothStep(0.04, 0.26, sideRatio), frame.musicPureScore * 0.90)
        } else {
            0.0
        }
        val respMode = if (isNextOrCustom) frame.sceneRespirationMode else 0
        if (respMode > 0) {
            val wideDrive = smoothStep(0.10, 0.42, sideRatio)
            val impactDrive = if (frame.isImpact) 1.0 else smoothStep(1.02, 1.25, frame.impactBoost)
            val calmSpeech = smoothStep(0.35, 0.78, frame.speechProb) * (1.0 - 0.70 * impactDrive)
            val rawTarget = (wideDrive * 0.72 + impactDrive * 0.42 - calmSpeech * 0.75).coerceIn(-0.85, 1.0)
            sceneResp += (if (rawTarget > sceneResp) respAtk else respRel) * (rawTarget - sceneResp)
        } else {
            sceneResp *= 0.995
        }
        frame.sceneRespLive = sceneResp
        val respWidthMul = when (respMode) {
            2 -> (1.0 + 0.36 * sceneResp).coerceIn(0.70, 1.40)
            1 -> (1.0 + 0.20 * sceneResp).coerceIn(0.83, 1.22)
            else -> 1.0
        }
        val respAmbMul = when (respMode) {
            2 -> (1.0 + 0.44 * sceneResp).coerceIn(0.64, 1.48)
            1 -> (1.0 + 0.28 * sceneResp).coerceIn(0.76, 1.30)
            else -> 1.0
        }
        val respXtcMul = when (respMode) {
            2 -> (1.0 + 0.26 * sceneResp).coerceIn(0.76, 1.28)
            1 -> (1.0 + 0.17 * sceneResp).coerceIn(0.84, 1.18)
            else -> 1.0
        }

        // Next 11 Heritage smooth dynamic lifts (strictly NEXT speakers only; 1.0 on V66/CURRENT/CUSTOM/HP)
        val hCrestEase = 1.0 - smoothStep(16.0, 18.5, frame.inCrestDbLive)
        val heritageWidthMul = if (frame.heritageActive) {
            1.0 + l1b.MOTION_WIDTH_LIFT * frame.hMotion * l1b.REL_GAIN_LIN * hCrestEase
        } else {
            1.0
        }
        val heritageRoomMul = if (frame.heritageActive) {
            1.0 + l1b.DEPTH_ROOM_LIFT * frame.hDepth * l1b.REL_GAIN_LIN * hCrestEase
        } else {
            1.0
        }

        // 1. Early reflections buffer write (zero bleed on pure centered mono dialogue; discrete 5.1/7.1 SL/SR/BL/BR feed rear/ER)
        val sidePresent = if (isNextOrCustom) {
            val absSide = abs(sideOut)
            sidePresEnv += (if (absSide > sidePresEnv) sidePresAtk else sidePresRel) * (absSide - sidePresEnv)
            smoothStep(0.0002, 0.0025, sidePresEnv)
        } else {
            smoothStep(0.0002, 0.0025, abs(sideOut))
        }
        val quietGate = if (isNextOrCustom) frame.quietFloorGate else 1.0
        // [LOOP 10] On-Device AI 4-Stem clean routing gates (strictly 0.0 on V66 & CURRENT)
        val l10 = DspTuning.L10_Neural4Stem
        val voicePure = if (isNextOrCustom) frame.stemVoice * (1.0 - 0.70 * frame.stemMusic) * (0.55 * frame.stemVoiceMaskMid + 0.45 * frame.stemVoicePres) else 0.0
        val sfxPure = if (isNextOrCustom) frame.stemSfx * (1.0 - 0.85 * frame.stemVoice) * (1.0 - 0.75 * frame.stemMusic) * (0.55 * frame.stemSfxMaskHi + 0.45 * frame.stemSfxCrack) else 0.0
        val sfxBodyPure = if (isNextOrCustom) frame.stemSfx * (1.0 - 0.85 * frame.stemVoice) * (1.0 - 0.75 * frame.stemMusic) * frame.stemSfxBody else 0.0
        val musicPure = if (isNextOrCustom) {
            frame.stemMusic * (1.0 - 0.85 * frame.stemVoice) * (0.50 * frame.stemMusicMaskFull + 0.25 * frame.stemMusicLoMid + 0.25 * frame.stemMusicHi) *
                smoothStep(0.08, 0.35, frame.stftOrchComplex)
        } else {
            0.0
        }
        val ambPure = if (isNextOrCustom) {
            frame.stemAmb * (1.0 - 0.80 * frame.stemVoice) * (1.0 - 0.75 * frame.stemMusic) * sidePresent * quietGate
        } else {
            0.0
        }
        val sfxEff = if (isNextOrCustom) max(sfxPure, l10.SIMULT_BLEND * frame.stemSfxSimult) else 0.0
        val ambDomeEff = if (isNextOrCustom) {
            max(ambPure * frame.stemAmbMaskDome, l10.SIMULT_BLEND * frame.stemAmbDomeSimult * sidePresent * quietGate)
        } else {
            0.0
        }
        val ambDiffEff = if (isNextOrCustom) {
            max(ambPure * frame.stemAmbMaskDiffuse, 0.55 * l10.SIMULT_BLEND * frame.stemAmbDiffSimult * sidePresent * quietGate)
        } else {
            0.0
        }
        val musicEff = if (isNextOrCustom) {
            max(musicPure, 0.50 * l10.SIMULT_BLEND * frame.stemMusicSimult * smoothStep(0.08, 0.35, frame.stftOrchComplex))
        } else {
            0.0
        }
        val effMusicBloom = max(frame.musicPureScore, 0.85 * musicEff)
        // [BOOST+ Piste 1] Dynamic Stage Bloom: progressively opens Plan 3 diffuse (+13%) & aerial dome (+14%) on rising non-dialogue music climaxes, closes gently on dialogue
        val dlgBloomBlock = vocGate * (1.0 - 0.85 * effMusicBloom)
        val sbTgt = if (isNextOrCustom) {
            smoothStep(0.24, 0.68, effMusicBloom) *
                smoothStep(0.05, 0.38, frame.sceneCrescendo) *
                (1.0 - smoothStep(0.22, 0.55, dlgBloomBlock)) *
                (1.0 - smoothStep(14.5, 17.5, frame.inCrestDbLive)) *
                sidePresent * quietGate
        } else {
            0.0
        }
        val sbAlpha = if (sbTgt > stageBloomSm) stageBloomAtk else if (dlgBloomBlock > 0.25) stageBloomDlgRel else stageBloomRel
        stageBloomSm += sbAlpha * (sbTgt - stageBloomSm)
        frame.stageBloom = if (isNextOrCustom) stageBloomSm else 0.0
        val musicBloomFree = 1.0 + l10.MUSIC_STAGE_BLOOM_BOOST * musicEff
        val stageBloomPlan3Mul = if (isNextOrCustom) (1.0 + l5.STAGE_BLOOM_PLAN3_MAX * stageBloomSm * musicBloomFree) else 1.0
        val stageBloomDomeMul = if (isNextOrCustom) (1.0 + l5.STAGE_BLOOM_DOME_MAX * stageBloomSm * musicBloomFree) else 1.0
        val midSeedMul = if (isNextOrCustom) (1.0 - 0.92 * vocGate) * 0.08 * sidePresent else 0.16
        val surFeedL = if (isNextOrCustom && frame.hasDiscreteMultichannel) 0.30 * frame.surL else 0.0
        val surFeedR = if (isNextOrCustom && frame.hasDiscreteMultichannel) 0.30 * frame.surR else 0.0
        val reflInL = (sideOut * 0.80 + frame.mid * midSeedMul + surFeedL).toFloat()
        val reflInR = (-sideOut * 0.80 + frame.mid * midSeedMul + surFeedR).toFloat()
        reflBufL[reflWriteIdx] = reflInL
        reflBufR[reflWriteIdx] = reflInR

        val erDepthTgt = if (isNextOrCustom) {
            (1.0 + l5.ER_SCENE_DEPTH_SPAN * (frame.sceneCrescendo - frame.sceneIntimacy)).coerceIn(0.90, 1.10)
        } else {
            1.0
        }
        erDepthModSm += erArcAlpha * (erDepthTgt - erDepthModSm)
        val maxErTapD = (reflBufL.size - 8).toDouble()
        curTapL1 += geomTapAlpha * ((tapL1 * erDepthModSm).coerceIn(16.0, maxErTapD) - curTapL1)
        curTapL2 += geomTapAlpha * ((tapL2 * erDepthModSm).coerceIn(32.0, maxErTapD) - curTapL2)
        curTapL3 += geomTapAlpha * ((tapL3 * erDepthModSm).coerceIn(64.0, maxErTapD) - curTapL3)
        curTapR1 += geomTapAlpha * ((tapR1 * erDepthModSm).coerceIn(16.0, maxErTapD) - curTapR1)
        curTapR2 += geomTapAlpha * ((tapR2 * erDepthModSm).coerceIn(32.0, maxErTapD) - curTapR2)
        curTapR3 += geomTapAlpha * ((tapR3 * erDepthModSm).coerceIn(64.0, maxErTapD) - curTapR3)
        curLegacyTapL1 += geomTapAlpha * (legacyTapL1 - curLegacyTapL1)
        curLegacyTapL2 += geomTapAlpha * (legacyTapL2 - curLegacyTapL2)
        curLegacyTapL3 += geomTapAlpha * (legacyTapL3 - curLegacyTapL3)
        curLegacyTapR1 += geomTapAlpha * (legacyTapR1 - curLegacyTapR1)
        curLegacyTapR2 += geomTapAlpha * (legacyTapR2 - curLegacyTapR2)
        curLegacyTapR3 += geomTapAlpha * (legacyTapR3 - curLegacyTapR3)

        val spkNext = isNextOrCustom && !frame.isExternalEffective
        val rawEarlyL: Double
        val rawEarlyR: Double
        if (isNextOrCustom) {
            rawEarlyL = readThiran(reflBufL, reflWriteIdx, mask, curTapL1, erThiranL1) * 0.48 +
                readThiran(reflBufR, reflWriteIdx, mask, curTapL2, erThiranL2) * 0.32 -
                readThiran(reflBufL, reflWriteIdx, mask, curTapL3, erThiranL3) * 0.20
            rawEarlyR = readThiran(reflBufR, reflWriteIdx, mask, curTapR1, erThiranR1) * 0.48 -
                readThiran(reflBufL, reflWriteIdx, mask, curTapR2, erThiranR2) * 0.32 +
                readThiran(reflBufR, reflWriteIdx, mask, curTapR3, erThiranR3) * 0.20
        } else {
            rawEarlyL = readInterp(reflBufL, mask, curLegacyTapL1) * 0.48 +
                readInterp(reflBufR, mask, curLegacyTapL2) * 0.32 -
                readInterp(reflBufL, mask, curLegacyTapL3) * 0.20
            rawEarlyR = readInterp(reflBufR, mask, curLegacyTapR1) * 0.48 -
                readInterp(reflBufL, mask, curLegacyTapR2) * 0.32 +
                readInterp(reflBufR, mask, curLegacyTapR3) * 0.20
        }
        val earlyRefL: Double
        val earlyRefR: Double
        if (spkNext) {
            // Natural room air-absorption damping (~5.2 kHz) + unit-magnitude asymmetric all-pass lateral micro-diffusion
            // (zero comb-dip on direct Side, zero mono leak, wide off-screen halo)
            erAirLpL += erAirLpA * (rawEarlyL - erAirLpL)
            erAirLpR += erAirLpA * (rawEarlyR - erAirLpR)
            earlyRefL = sideDiffApL.process(erAirLpL)
            earlyRefR = sideDiffApR.process(erAirLpR)
        } else {
            erAirLpL *= 0.98
            erAirLpR *= 0.98
            earlyRefL = rawEarlyL
            earlyRefR = rawEarlyR
        }

        // 2. Blauert Rear Wrap (reflBufR carries -sideOut + discrete surR -> negative L/R correlation with true rear-wrap delay)
        val rearSigL: Double
        val rearSigR: Double
        if (frame.rearMixSm > 1e-4) {
            val rRawL = 0.62 * reflBufL[(reflWriteIdx - tapRear1) and mask] -
                0.42 * reflBufL[(reflWriteIdx - tapRear2) and mask]
            val rRawR = 0.62 * reflBufR[(reflWriteIdx - tapRear3) and mask] -
                0.42 * reflBufR[(reflWriteIdx - tapRear4) and mask]
            val activeRearA = if (spkNext) rearShadowLpASpk else rearShadowLpA
            rearShadowLpL += activeRearA * (rRawL - rearShadowLpL)
            rearShadowLpR += activeRearA * (rRawR - rearShadowLpR)
            val rContourL = rearBlauertContour.processL(rearShadowLpL)
            val rContourR = rearBlauertContour.processR(rearShadowLpR)
            val ambRearMul = 1.0 + 0.18 * ambDiffEff
            val rScale = frame.rearMixSm * respAmbMul * stageBloomPlan3Mul * ambRearMul * quietGate * (1.0 - l5.REAR_VOC_DUCK * vocGate) * (1.0 + 0.10 * musicDepthOpen)
            rearSigL = rScale * (0.65 * rearShadowLpL + 0.35 * rContourL)
            rearSigR = rScale * (0.65 * rearShadowLpR + 0.35 * rContourR)
        } else {
            rearShadowLpL *= 0.98
            rearShadowLpR *= 0.98
            rearSigL = 0.0
            rearSigR = 0.0
        }

        // 3. Blauert Overhead Vertical Dome (Plan 4: strictly >4.2 kHz on Next/Custom with vocal pull protection)
        val domeSigL: Double
        val domeSigR: Double
        if (frame.domeMixSm > 1e-4) {
            val dRawL = 0.68 * reflBufL[(reflWriteIdx - tapDome1) and mask] -
                0.32 * reflBufL[(reflWriteIdx - tapDome3) and mask]
            val dRawR = 0.68 * reflBufL[(reflWriteIdx - tapDome2) and mask] -
                0.32 * reflBufL[(reflWriteIdx - tapDome4) and mask]
            val activeDomeA = if (isNextOrCustom) domeHpANext else if (spkNext) domeHpASpk else domeHpA
            domeLpL += activeDomeA * (dRawL - domeLpL)
            domeLpR += activeDomeA * (dRawR - domeLpR)
            val ambDomeMul = 1.0 + l10.AMB_DOME_ROUTE_BOOST * ambDomeEff
            val dScale = frame.domeMixSm * respAmbMul * stageBloomDomeMul * ambDomeMul * quietGate * (1.0 - l5.DOME_VOC_DUCK * vocGate)
            var dHpL = dRawL - domeLpL
            var dHpR = dRawR - domeLpR
            if (isNextOrCustom) {
                // Blauert overhead elevation contour (gentle 6.8-11 kHz lift + >11 kHz pinna dip; zero vocal pull)
                domeElevLoL += domeElevLoA * (dHpL - domeElevLoL)
                domeElevLoR += domeElevLoA * (dHpR - domeElevLoR)
                domeElevTopL += domeElevTopA * (dHpL - domeElevTopL)
                domeElevTopR += domeElevTopA * (dHpR - domeElevTopR)
                dHpL += 0.58 * (domeElevTopL - domeElevLoL) - 0.22 * (dHpL - domeElevTopL)
                dHpR += 0.58 * (domeElevTopR - domeElevLoR) - 0.22 * (dHpR - domeElevTopR)
            }
            domeSigL = dScale * dHpL
            domeSigR = dScale * dHpR
        } else {
            domeLpL *= 0.98
            domeLpR *= 0.98
            domeElevLoL *= 0.96
            domeElevLoR *= 0.96
            domeElevTopL *= 0.96
            domeElevTopR *= 0.96
            domeSigL = 0.0
            domeSigR = 0.0
        }
        reflWriteIdx = (reflWriteIdx + 1) and mask

        // 4. Plan 3 Diffuse Background: 22 ms pre-delay + dynamic 3.3–6.4 kHz air absorption + Modulated 8x8 Sylvester-Hadamard FDN (Next/Custom only)
        var rL: Double
        var rR: Double
        val arcRoomMul = if (isNextOrCustom) (1.0 + 0.18 * frame.sceneCrescendo - 0.12 * frame.sceneIntimacy) else 1.0
        val effRoomMix = frame.roomMixSm * frame.autoRoomMul * respAmbMul * heritageRoomMul * arcRoomMul * stageBloomPlan3Mul * quietGate
        val fdnFade = frame.fdnCpuFade
        if (isNextOrCustom && effRoomMix > 1e-4 && fdnFade > 1e-4) {
            // Plan 3 acoustic separation: 22 ms pre-delay + dynamic 3.3–6.4 kHz air absorption before FDN (0% centered voice in FDN!)
            val fdnInput = if (spkNext && (frame.stemAmbMaskDiffuse > 0.05 || frame.stemAmb > 0.05 || frame.stemMusic > 0.20)) {
                val fdnSpecBlend = (0.92 * smoothStep(0.08, 0.36, max(max(frame.stemAmb, frame.stemAmbDiffSimult), 0.70 * frame.stemMusic * (1.0 - 0.85 * frame.stemVoice)))).coerceIn(0.0, 0.92)
                val soloVoiceAtten = 1.0 - 0.72 * smoothStep(0.32, 0.72, frame.stemVoice * (1.0 - 0.70 * frame.stemMusic))
                (sideOut * (1.0 - fdnSpecBlend) + frame.stemAmbAudio * fdnSpecBlend) * soloVoiceAtten
            } else {
                sideOut
            }
            fdnPreBuf[fdnPreW] = fdnInput.toFloat()
            val preDelayed = fdnPreBuf[(fdnPreW - fdnPreTap) and fdnPreMask].toDouble()
            fdnPreW = (fdnPreW + 1) and fdnPreMask
            val fdnAirOpen = (0.45 + 0.55 * max(frame.sceneCrescendo, effMusicBloom) -
                0.55 * max(frame.sceneIntimacy, vocGate * (1.0 - effMusicBloom))).coerceIn(0.0, 1.0)
            val dynFdnAirA = fdnAirLpMinA + fdnAirOpen * (fdnAirLpMaxA - fdnAirLpMinA)
            fdnAirLp += dynFdnAirA * (preDelayed - fdnAirLp)
            if (fdnAirLp > -1e-20 && fdnAirLp < 1e-20) fdnAirLp = 0.0
            // 1-pole Schroeder all-pass input diffuser (g = 0.45) smooths transients before FDN injection
            var diffY = -0.45 * fdnAirLp + fdnDiffX1 + 0.45 * fdnDiffY1
            if (diffY > -1e-20 && diffY < 1e-20) diffY = 0.0
            fdnDiffX1 = fdnAirLp
            fdnDiffY1 = diffY

            // Gentle 0.35 Hz +/-0.25 ms Thiran modulation on lines 2 & 5 eliminates metallic modal ringing
            fdnModPhase += fdnModInc
            if (fdnModPhase >= 2.0 * PI) fdnModPhase -= 2.0 * PI
            val modOff = sin(fdnModPhase) * fdnModDepthSamples

            val d0 = fdnBuf0[(fdnW - fdnD0) and fdnMask].toDouble()
            val d1 = fdnBuf1[(fdnW - fdnD1) and fdnMask].toDouble()
            val d2 = readThiran(fdnBuf2, fdnW, fdnMask, fdnD2 + modOff, fdnModThiran2)
            val d3 = fdnBuf3[(fdnW - fdnD3) and fdnMask].toDouble()
            val d4 = fdnBuf4[(fdnW - fdnD4) and fdnMask].toDouble()
            val d5 = readThiran(fdnBuf5, fdnW, fdnMask, fdnD5 - modOff, fdnModThiran5)
            val d6 = fdnBuf6[(fdnW - fdnD6) and fdnMask].toDouble()
            val d7 = fdnBuf7[(fdnW - fdnD7) and fdnMask].toDouble()

            val lpA = frame.fdnPollLp
            fdnLp0 += lpA * (d0 - fdnLp0); fdnLp1 += lpA * (d1 - fdnLp1)
            fdnLp2 += lpA * (d2 - fdnLp2); fdnLp3 += lpA * (d3 - fdnLp3)
            fdnLp4 += lpA * (d4 - fdnLp4); fdnLp5 += lpA * (d5 - fdnLp5)
            fdnLp6 += lpA * (d6 - fdnLp6); fdnLp7 += lpA * (d7 - fdnLp7)
            if (fdnLp0 > -1e-20 && fdnLp0 < 1e-20) fdnLp0 = 0.0
            if (fdnLp1 > -1e-20 && fdnLp1 < 1e-20) fdnLp1 = 0.0
            if (fdnLp2 > -1e-20 && fdnLp2 < 1e-20) fdnLp2 = 0.0
            if (fdnLp3 > -1e-20 && fdnLp3 < 1e-20) fdnLp3 = 0.0
            if (fdnLp4 > -1e-20 && fdnLp4 < 1e-20) fdnLp4 = 0.0
            if (fdnLp5 > -1e-20 && fdnLp5 < 1e-20) fdnLp5 = 0.0
            if (fdnLp6 > -1e-20 && fdnLp6 < 1e-20) fdnLp6 = 0.0
            if (fdnLp7 > -1e-20 && fdnLp7 < 1e-20) fdnLp7 = 0.0

            // Fast 8-point orthogonal Sylvester-Hadamard butterfly (zero allocation, ||H/sqrt(8)||_2 == 1.0)
            val a0 = fdnLp0 + fdnLp1; val a1 = fdnLp0 - fdnLp1
            val a2 = fdnLp2 + fdnLp3; val a3 = fdnLp2 - fdnLp3
            val a4 = fdnLp4 + fdnLp5; val a5 = fdnLp4 - fdnLp5
            val a6 = fdnLp6 + fdnLp7; val a7 = fdnLp6 - fdnLp7

            val b0 = a0 + a2; val b1 = a1 + a3; val b2 = a0 - a2; val b3 = a1 - a3
            val b4 = a4 + a6; val b5 = a5 + a7; val b6 = a4 - a6; val b7 = a5 - a7

            val h0 = b0 + b4; val h1 = b1 + b5; val h2 = b2 + b6; val h3 = b3 + b7
            val h4 = b0 - b4; val h5 = b1 - b5; val h6 = b2 - b6; val h7 = b3 - b7

            val nsHallOpen = (musicDepthOpen + 0.65 * ambDiffEff + 0.55 * musicEff).coerceIn(0.0, 1.0) * (1.0 - smoothStep(0.18, 0.55, vocGate))
            val fb = (frame.look.fdnFb * (1.05 + 0.35 * nsHallOpen) + 0.08 * nsHallOpen).coerceAtMost(l5.FDN_FB_CAP) * dlgPriorityMul * fdnFade
            val fb8 = fb * INV_SQRT_8
            fdnBuf0[fdnW] = (0.66 * diffY + h0 * fb8).toFloat()
            fdnBuf1[fdnW] = (0.54 * diffY + h1 * fb8).toFloat()
            fdnBuf2[fdnW] = (-0.54 * diffY + h2 * fb8).toFloat()
            fdnBuf3[fdnW] = (-0.66 * diffY + h3 * fb8).toFloat()
            fdnBuf4[fdnW] = (0.60 * diffY + h4 * fb8).toFloat()
            fdnBuf5[fdnW] = (-0.60 * diffY + h5 * fb8).toFloat()
            fdnBuf6[fdnW] = (0.50 * diffY + h6 * fb8).toFloat()
            fdnBuf7[fdnW] = (-0.50 * diffY + h7 * fb8).toFloat()

            // Exact RMS-matched stereo decorrelated tap summation (+/-0.1 dB vs 4x4)
            // [LOOP 10] Stem 2 (Pure/Simultaneous SFX) -> lateral ER projection; Stem 4 (Pure/Simultaneous Ambience) -> direct 8x8 FDN routing
            val ambVocSoftGate = 1.0 - 0.52 * smoothStep(0.28, 0.72, max(voicePure, vocGate))
            val ambFdnMul = (1.0 + l10.AMB_FDN_ROUTE_BOOST * ambDiffEff) * ambVocSoftGate
            val sfxErMul = 1.0 + l10.SFX_LATERAL_ER_BOOST * (1.0 - 0.60 * smoothStep(0.10, 0.30, frame.stemVoice)) * sfxEff
            val fdnDryVocKeep = 1.0 - 0.68 * smoothStep(0.32, 0.72, voicePure)
            val fdnOutL = 0.40 * fdnDryVocKeep * (fdnLp0 + fdnLp2 + fdnLp4 + fdnLp6) * ambFdnMul
            val fdnOutR = 0.40 * fdnDryVocKeep * (fdnLp1 + fdnLp3 + fdnLp5 + fdnLp7) * ambFdnMul
            val fdnWgt = (0.42 + 0.12 * musicDepthOpen) * fdnFade
            val earlyWgt = 1.0 - fdnWgt
            val depthMul = 1.0 + 0.16 * musicDepthOpen
            rL = (earlyWgt * earlyRefL * sfxErMul + fdnWgt * fdnOutL) * effRoomMix * dlgPriorityMul * depthMul
            rR = (earlyWgt * earlyRefR * sfxErMul + fdnWgt * fdnOutR) * effRoomMix * dlgPriorityMul * depthMul
        } else {
            if (isNextOrCustom) {
                fdnBuf0[fdnW] = 0f; fdnBuf1[fdnW] = 0f; fdnBuf2[fdnW] = 0f; fdnBuf3[fdnW] = 0f
                fdnBuf4[fdnW] = 0f; fdnBuf5[fdnW] = 0f; fdnBuf6[fdnW] = 0f; fdnBuf7[fdnW] = 0f
                fdnLp0 *= 0.96; fdnLp1 *= 0.96; fdnLp2 *= 0.96; fdnLp3 *= 0.96
                fdnLp4 *= 0.96; fdnLp5 *= 0.96; fdnLp6 *= 0.96; fdnLp7 *= 0.96
                fdnDiffX1 *= 0.96; fdnDiffY1 *= 0.96
            }
            val sfxErMul = 1.0 + l10.SFX_LATERAL_ER_BOOST * (1.0 - 0.60 * smoothStep(0.10, 0.30, frame.stemVoice)) * sfxEff
            rL = earlyRefL * sfxErMul * effRoomMix * dlgPriorityMul
            rR = earlyRefR * sfxErMul * effRoomMix * dlgPriorityMul
        }
        fdnW = (fdnW + 1) and fdnMask

        // Ultra-slow 0.035 Hz (+/-3%) organic ambience drift on diffuse stereo field only (0.0 on mono & V66/CURRENT)
        if (isNextOrCustom) {
            ambDriftPhase += ambDriftInc
            if (ambDriftPhase >= 2.0 * PI) ambDriftPhase -= 2.0 * PI
            val driftAmt = l5.AMB_DRIFT_DEPTH * sin(ambDriftPhase) * sidePresent
            rL *= (1.0 + driftAmt)
            rR *= (1.0 - driftAmt)
        }

        // 4b. Linear figure-ground vocal halo (speakers-only, outside XTC -> exact 0.0 mono XTC, 0 headphone leak)
        // Strictly symmetric on pure digital mono (sidePresent == 0); smoothly decorrelated L/R on any real stereo scene.
        if (spkNext && effRoomMix > 1e-4) {
            vocHaloHpState += vocHaloHpA * (frame.midOut - vocHaloHpState)
            val hpMid = frame.midOut - vocHaloHpState
            vocHaloBuf[vocHaloW] = hpMid.toFloat()
            val hTapL = vocHaloBuf[(vocHaloW - vocHaloTapL) and vocHaloMask].toDouble()
            val hTapR = vocHaloBuf[(vocHaloW - vocHaloTapR) and vocHaloMask].toDouble()
            val hSym = 0.5 * (hTapL + hTapR)
            val rawHaloL = hSym + sidePresent * (hTapL - hSym)
            val rawHaloR = hSym + sidePresent * (-hTapR - hSym)
            vocHaloLpL += vocHaloLpA * (rawHaloL - vocHaloLpL)
            vocHaloLpR += vocHaloLpA * (rawHaloR - vocHaloLpR)
            val roomNorm = effRoomMix.coerceIn(0.0, 1.0)
            // [LOOP 10] Stem 1 (Pure Voice) -> dedicated micro-ER room anchor (0% FDN, 0% music bleed)
            val voiceMicroErMul = 1.0 + l10.VOICE_MICRO_ER_BOOST * voicePure
            val haloGain = l5.VOC_HALO_MIX * (0.35 + 0.65 * vocGate) * voiceMicroErMul * dlgPriorityMul * roomNorm
            // Balanced short 6.8/11.4 ms room anchor damped >3.9 kHz (12-17% early-reflection floor relative to room ambience, 0% late FDN tail, 0 mono leak)
            val mTapL = vocHaloBuf[(vocHaloW - midEarlyTapL) and vocHaloMask].toDouble()
            val mTapR = vocHaloBuf[(vocHaloW - midEarlyTapR) and vocHaloMask].toDouble()
            midEarlyLpL += midEarlyLpA * ((0.60 * mTapL + 0.40 * mTapR) - midEarlyLpL)
            midEarlyLpR += midEarlyLpA * ((0.40 * mTapL + 0.60 * mTapR) - midEarlyLpR)
            val midEarlyFloor = l5.MID_EARLY_FLOOR_MIN + (l5.MID_EARLY_FLOOR_MAX - l5.MID_EARLY_FLOOR_MIN) * roomNorm
            val mDirectGain = midEarlyFloor * (0.25 + 0.75 * vocGate) * voiceMicroErMul * sidePresent * (effRoomMix * 1.4).coerceIn(0.0, 0.35)
            rL += haloGain * vocHaloLpL + mDirectGain * midEarlyLpL
            rR += haloGain * vocHaloLpR + mDirectGain * midEarlyLpR
        } else {
            vocHaloBuf[vocHaloW] = 0f
            vocHaloHpState *= 0.98
            vocHaloLpL *= 0.96
            vocHaloLpR *= 0.96
            midEarlyLpL *= 0.96
            midEarlyLpR *= 0.96
        }
        vocHaloW = (vocHaloW + 1) and vocHaloMask

        // 5. Dual-Band Holographic Off-Screen Stereo-Dipole XTC on >200 Hz Side (speakers-only in Aura Next)
        //    - Band 1 (200-950 Hz): Woodworth 1.12x diffraction delay (Hermite 4-point) + gentle low-freq ILD
        //    - Band 2 (950-6000 Hz): Geometric ITD (Hermite 4-point) + head-shadow + comb-notch + off-axis 400 ms auto-recede
        val xtcOffAxisTarget = if (frame.liveHeadActive && (!frame.liveFaceDetected || abs(frame.liveHeadXMeters) > l5.XTC_OFFAXIS_METERS)) {
            0.0
        } else {
            1.0
        }
        xtcOffAxisFade += xtcOffAxisAlpha * (xtcOffAxisTarget - xtcOffAxisFade)

        val sideForXtc = sideXtcHp.process(sideOut)
        xtcSplitLpState += xtcSplitA * (sideForXtc - xtcSplitLpState)
        val sideLo = xtcSplitLpState
        val sideHi = sideForXtc - sideLo
        // [LOOP 10] Stem 2 (Pure/Simultaneous SFX) -> aggressive off-screen Dual-Band XTC projection (0% voice/orchestra touch)
        val sfxXtcMul = 1.0 + l10.SFX_XTC_PROJ_BOOST * (1.0 - 0.60 * smoothStep(0.10, 0.30, frame.stemVoice)) * sfxEff
        val effXtcMix = (frame.xtcMixSm * frame.xtcCpuFade * respXtcMul * sfxXtcMul * quietGate).coerceAtMost(l5.XTC_EFF_MIX_CAP)
        val xtcAddL: Double
        val xtcAddR: Double
        if (effXtcMix > 1e-4) {
            val vocScale = 1.0 - l5.XTC_VOC_DUCK * vocGate

            // --- Band 1: Low-Mid Diffraction Dipole (200-850 Hz, Woodworth 1.12x ITD + dip recovery) ---
            val tgtTapLoFL = if (frame.xtcTapLoFL > 0.5) frame.xtcTapLoFL else (frame.xtcTapF * 1.12).coerceAtMost((xtcBufSize - 4).toDouble())
            val tgtTapLoFR = if (frame.xtcTapLoFR > 0.5) frame.xtcTapLoFR else (frame.xtcTapF * 1.12).coerceAtMost((xtcBufSize - 4).toDouble())
            if (curXtcTapLoFL < 0.0) {
                curXtcTapLoFL = tgtTapLoFL
                curXtcTapLoFR = tgtTapLoFR
            } else {
                curXtcTapLoFL += geomTapAlpha * (tgtTapLoFL - curXtcTapLoFL)
                curXtcTapLoFR += geomTapAlpha * (tgtTapLoFR - curXtcTapLoFR)
            }
            val dLoL = readHermite4(xtcLoBufL, xtcW, xtcMask, curXtcTapLoFL)
            val dLoR = readHermite4(xtcLoBufR, xtcW, xtcMask, curXtcTapLoFR)
            xtcLoLpL += frame.xtcLoLpA * (dLoL - xtcLoLpL)
            xtcLoLpR += frame.xtcLoLpA * (dLoR - xtcLoLpR)

            val gLo = (effXtcMix * (1.0 + 0.14 * sfxBodyPure) * l5.XTC_LO_GAIN_SCALE).coerceAtMost(l5.XTC_LO_GAIN_CAP) * vocScale
            val satLoL = l5.XTC_BAND_SAT_KNEE * tanh((gLo * frame.xtcIldLoL * xtcLoLpL) / l5.XTC_BAND_SAT_KNEE)
            val satLoR = l5.XTC_BAND_SAT_KNEE * tanh((gLo * frame.xtcIldLoR * xtcLoLpR) / l5.XTC_BAND_SAT_KNEE)
            xtcLoBufL[xtcW] = (sideLo + satLoL).toFloat()
            xtcLoBufR[xtcW] = (-sideLo + satLoR).toFloat()
            xtcLoRecLpState += xtcSplitA * (sideLo - xtcLoRecLpState)
            val loRecover = 0.25 * effXtcMix * vocScale * xtcLoRecLpState
            val bandLoL = satLoL + loRecover * frame.xtcIldLoL
            val bandLoR = satLoR - loRecover * frame.xtcIldLoR

            // --- Band 2: Bond #2 Causal Regularized 2x2 FIR XTC (> 850 Hz, zero-alloc) ---
            val tgtTapFL = if (frame.xtcTapFL > 0.5) frame.xtcTapFL else frame.xtcTapF
            val tgtTapFR = if (frame.xtcTapFR > 0.5) frame.xtcTapFR else frame.xtcTapF
            if (curXtcTapFL < 0.0) {
                curXtcTapFL = tgtTapFL
                curXtcTapFR = tgtTapFR
            } else {
                curXtcTapFL += geomTapAlpha * (tgtTapFL - curXtcTapFL)
                curXtcTapFR += geomTapAlpha * (tgtTapFR - curXtcTapFR)
            }
            val tauL = (curXtcTapFL / sampleRateHz).coerceIn(0.00007, 0.00042)
            val tauR = (curXtcTapFR / sampleRateHz).coerceIn(0.00007, 0.00042)
            val gHiL = (0.82 * frame.xtcIldHiL).coerceIn(0.55, 0.92)
            val gHiR = (0.82 * frame.xtcIldHiR).coerceIn(0.55, 0.92)
            val shadowFc = if (frame.isLandscape) l5.XTC_HI_SHADOW_LANDSCAPE_HZ else l5.XTC_HI_SHADOW_PORTRAIT_HZ
            if (abs(tauL - xtcFirTauL) > 3e-6 || abs(tauR - xtcFirTauR) > 3e-6 ||
                abs(gHiL - xtcFirGL) > 0.015 || abs(shadowFc - xtcFirFc) > 80.0
            ) {
                rebuildXtcFir2x2(tauL, tauR, gHiL, gHiR, shadowFc)
            }

            val fw = xtcFirW
            val fm = xtcFirMask
            val fK = xtcFirK
            xtcFirBufL[fw] = sideHi.toFloat()
            xtcFirBufR[fw] = (-sideHi).toFloat()
            var firL = 0.0
            var firR = 0.0
            for (k in 0 until fK) {
                val idx = (fw - k) and fm
                val xL = xtcFirBufL[idx].toDouble()
                val xR = xtcFirBufR[idx].toDouble()
                firL += xtcFirDiag[k] * xL + xtcFirCrossL[k] * xR
                firR += xtcFirCrossR[k] * xL + xtcFirDiag[k] * xR
            }

            val musicXtcEase = 1.0 - DspTuning.L9_MusicPure.XTC_HI_EASE * frame.musicPureScore
            val hiFade = frame.xtcHiCpuFade * xtcOffAxisFade * musicXtcEase
            val sfxCrackBoost = 1.0 + 0.42 * sfxEff * (0.60 + 0.40 * frame.stemSfxCrack)

            // Zero-phase-centered 2.0-5.5 kHz presence projection (fills f_comb dip, zero 1.4 kHz buildup)
            xtcPresHpLp1 += xtcPresHpA * (sideHi - xtcPresHpLp1)
            val hp1 = sideHi - xtcPresHpLp1
            xtcPresHpLp2 += xtcPresHpA * (hp1 - xtcPresHpLp2)
            val hp2 = hp1 - xtcPresHpLp2
            xtcPresAirLp1 += xtcPresAirA * (hp2 - xtcPresAirLp1)
            xtcPresAirLp2 += xtcPresAirA * (xtcPresAirLp1 - xtcPresAirLp2)
            val hiProj = 1.85 * effXtcMix * sfxCrackBoost * vocScale * hiFade * xtcPresAirLp2
            val xGain = 0.90 * effXtcMix * vocScale * hiFade * sfxCrackBoost
            val bandHiL = xGain * firL + hiProj * frame.xtcIldHiL
            val bandHiR = xGain * firR - hiProj * frame.xtcIldHiR

            val rawXtcL = bandLoL + bandHiL
            val rawXtcR = bandLoR + bandHiR
            xtcAddL = l5.XTC_OUT_SAT_KNEE * tanh(rawXtcL / l5.XTC_OUT_SAT_KNEE)
            xtcAddR = l5.XTC_OUT_SAT_KNEE * tanh(rawXtcR / l5.XTC_OUT_SAT_KNEE)
        } else {
            xtcLoBufL[xtcW] = 0f
            xtcLoBufR[xtcW] = 0f
            xtcLoLpL *= 0.98
            xtcLoLpR *= 0.98
            xtcLoRecLpState *= 0.98
            xtcBufL[xtcW] = 0f
            xtcBufR[xtcW] = 0f
            xtcFirBufL[xtcFirW] = 0f
            xtcFirBufR[xtcFirW] = 0f
            xtcLpL *= 0.98
            xtcLpR *= 0.98
            xtcPresHpLp1 *= 0.98
            xtcPresHpLp2 *= 0.98
            xtcPresAirLp1 *= 0.98
            xtcPresAirLp2 *= 0.98
            xtcAddL = 0.0
            xtcAddR = 0.0
        }
        xtcW = (xtcW + 1) and xtcMask
        xtcFirW = (xtcFirW + 1) and xtcFirMask

        // 6. Width, Gentle BS2B Headphone Crossfeed & 3-Profile 64-Tap Short Binaural HRIR Engine
        val arcWidthMul = if (isNextOrCustom) (1.0 + 0.15 * frame.sceneCrescendo - 0.06 * frame.sceneIntimacy) else 1.0
        // [LOOP 10] Stem 3 (Pure Orchestra/Music) -> stereo width 100% free (crest- & voice-guarded)
        val musicWidthMul = if (isNextOrCustom) {
            1.0 + l10.MUSIC_WIDTH_FREE_BOOST * musicPure * (1.0 - smoothStep(14.5, 17.5, frame.inCrestDbLive)) * (1.0 - 0.85 * vocGate)
        } else {
            1.0
        }
        val effWidthGain = frame.widthGainSm * frame.autoWidthMul * respWidthMul * heritageWidthMul * arcWidthMul * musicWidthMul
        val widthKeep = if (effWidthGain < 1.0) effWidthGain else 1.0
        var sideBase = if (isNextOrCustom) {
            (frame.side + (sideOut - frame.sideSpatial)) * widthKeep
        } else {
            sideOut * widthKeep
        }
        val burstBloomScale = if (isNextOrCustom) l5.SIDE_BURST_BLOOM_SCALE else 0.85
        val sideBurstBloom = 1.0 + burstBloomScale * (frame.impactBoost - 1.0).coerceAtLeast(0.0) *
            (1.0 - l5.SIDE_BURST_VOC_DUCK * vocGate)
        val extraSide = sideOut * (effWidthGain - 1.0).coerceAtLeast(0.0) * dlgPriorityMul * sideBurstBloom

        // Gentle BS2B crossfeed (<700 Hz, -11 dB) on headphones in Stereo or low-immersion mode:
        // operates strictly on Side so centered mono dialogue & 1 kHz transparency stay 0.00 dB untouched
        val bs2bTarget = if (isNextOrCustom && frame.isExternalEffective && (frame.isStereoSpace || frame.immersionNorm < 0.25)) 1.0 else 0.0
        bs2bFadeSm += geomTapAlpha * (bs2bTarget - bs2bFadeSm)
        if (bs2bFadeSm > 1e-4) {
            bs2bLpState += bs2bLpA * (sideBase - bs2bLpState)
            sideBase -= bs2bFadeSm * l5.BS2B_BLEED_LIN * bs2bLpState
        } else {
            bs2bLpState *= 0.98
        }

        var hrtfAddL = 0.0
        var hrtfAddR = 0.0
        if (frame.hrtfXfGainSm > 1e-4) {
            val dryHpL = frame.midOut + sideBase + extraSide
            val dryHpR = frame.midOut - sideBase - extraSide
            hrirBank.process(dryHpL, dryHpR, frame.hrtfIdx)
            val hrirBlend = (frame.hrtfXfGainSm * 3.1).coerceIn(0.0, 1.0)
            val cL = hrtfConcha.processL(dryHpL)
            val cR = hrtfConcha.processR(dryHpR)
            hrtfAddL = hrirBlend * hrirBank.outDeltaL + frame.hrtfConchaMixSm * 0.45 * (cL - 0.35 * cR)
            hrtfAddR = hrirBlend * hrirBank.outDeltaR + frame.hrtfConchaMixSm * 0.45 * (cR - 0.35 * cL)
        } else {
            hrirBank.reset()
        }

        frame.sideBase = sideBase
        frame.extraSide = extraSide
        frame.xtcAddL = xtcAddL
        frame.xtcAddR = xtcAddR
        frame.xtcAdd = 0.5 * (xtcAddL - xtcAddR)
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
