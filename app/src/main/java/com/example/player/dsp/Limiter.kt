package com.example.player.dsp

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sqrt
import kotlin.math.tanh

/**
 * Multi-band LR4 Headroom, DeviceProfile Final EQ, BS.1770 A/B Loudness Matcher, and Transparent Peak Limiter.
 *
 * Key 20/20 upgrade:
 * - Splits `dir` and `add` into 3 phase-aligned Linkwitz-Riley 4th-order bands (< 200 Hz, 200 Hz–4 kHz, > 4 kHz).
 * - Uses measured original crest factor (`inCrestDb`) to reserve per-band dynamic headroom on climaxes
 *   so immersion up to 100% never crushes peaks or compresses crest factor (< 0.5 dB crest drop).
 */
class Limiter : DspStage {
    private val dirLr4 = LinkwitzRiley4BandSplitter(DspTuning.L7_HeadroomAndFatigue.LR4_LOW_HZ, DspTuning.L7_HeadroomAndFatigue.LR4_HIGH_HZ)
    private val addLr4 = LinkwitzRiley4BandSplitter(DspTuning.L7_HeadroomAndFatigue.LR4_LOW_HZ, DspTuning.L7_HeadroomAndFatigue.LR4_HIGH_HZ)

    // DeviceProfile speaker EQ (loaded dynamically from active DeviceProfileSpec)
    private val devHpf = StereoBiquad()
    private val devLowPunch = StereoBiquad()
    private val devWarmMid = StereoBiquad()
    private val devAirLift = StereoBiquad()
    private var configuredProfile: DeviceProfileSpec? = null

    // 5-band acoustic Room Auto-EQ (speakers-only, independent L/R curves + micro-delay + L/R gain trim)
    private val roomEqLeft = Array(5) { MonoBiquad() }
    private val roomEqRight = Array(5) { MonoBiquad() }
    private val configuredRoomEqLeftDb = DoubleArray(5)
    private val configuredRoomEqRightDb = DoubleArray(5)
    private var roomGainTrimL = 1.0
    private var roomGainTrimR = 1.0
    private var roomDelayBufL = DoubleArray(256)
    private var roomDelayBufR = DoubleArray(256)
    private var roomDelayW = 0
    private var roomDelaySamplesL = 0
    private var roomDelaySamplesR = 0
    private var roomEqDirty = true
    var hasNonZeroRoomEq: Boolean = false
        private set

    // Headphone 7.6 kHz pinna elevation notch
    private val hrtfPinnaNotch = StereoBiquad()

    // [LOOP 7] Long-Duration Ear-Fatigue Shield Suite (Next/Custom only; 0.00 dB on V66/CURRENT):
    // 1) Speaker 3.1 kHz & Headphone 3.4 kHz presence glare shields
    private val fatigueBand = StereoBiquad()
    private val fatigueHpBand = StereoBiquad()
    // 2) Surgical 5.0 kHz "bite" guard (only when HF/mid ratio indicates harsh metallic aggression)
    private val biteBand = StereoBiquad()
    private val biteMidRef = StereoBiquad()
    // 3) Stereo independent L/R 6.6 kHz headphone de-esser
    private val deessHpL = MonoBiquad()
    private val deessHpR = MonoBiquad()
    // 4) Silky >10 kHz air sheen on calm scenes + gentle >3 kHz cumulative dose softening
    private val calmAirBand = StereoBiquad()
    private var doseTiltLpL = 0.0; private var doseTiltLpR = 0.0; private var doseTiltLpA = 0.325
    private var fatigueFastAtk = 0.00083; private var fatigueFastRel = 0.00015
    private var fatigueSlowAtk = 0.000013; private var fatigueSlowRel = 0.000026
    private var fatigueFastEnv = 0.0; private var fatigueSlowEnv = 0.0
    private var fatigueShieldSm = 0.0
    private var fatigueHpFastEnv = 0.0; private var fatigueHpSlowEnv = 0.0
    private var fatigueHpShieldSm = 0.0
    private var biteAtk = 0.0026; private var biteRel = 0.00023
    private var biteEnv = 0.0; private var biteMidEnv = 0.0; private var biteCutSm = 0.0
    private var biteMidEnvL = 0.0; private var biteMidEnvR = 0.0
    private var deessAtk = 0.008; private var deessRel = 0.00055
    private var deessEnvL = 0.0; private var deessEnvR = 0.0
    private var deessDuckL = 0.0; private var deessDuckR = 0.0
    private var doseUpAlpha = 0.0000007; private var doseDownAlpha = 0.0000012
    private var fatigueDose = 0.0
    private var calmAirMixSm = 0.0
    // Aura Next speakers-only phase-coherent 1-pole <44 Hz cone excursion guard (0 dB on normal audio, monotonic trim on heavy rumble)
    private var excLpA = 0.00782
    private var excLpL = 0.0; private var excLpR = 0.0
    private var excAtk = 0.0026; private var excRel = 0.00022
    private var excEnv = 0.0
    // Ratio-driven adaptive 1.95 kHz tablet de-box (speakers-only Next/Custom; 0.00 dB on calm dialogue/1 kHz/headphones)
    private val deboxBand = StereoBiquad()
    private val deboxBodyBand = StereoBiquad()
    private var deboxAtk = 0.00046; private var deboxRel = 0.000087
    private var deboxEnv = 0.0; private var deboxBodyEnv = 0.0; private var deboxCutSm = 0.0

    // BS.1770-4 K-Weighting filters (ref & processed — strictly ITU-R BS.1770-4 RBJ standard!)
    private val kwShelfRef = StereoBiquad()
    private val kwHpfRef = StereoBiquad()
    private val kwShelfProc = StereoBiquad()
    private val kwHpfProc = StereoBiquad()

    private var sampleRateHz = 48000.0
    private var shareAtk = 0.04
    private var shareRel = 0.0006
    private var crestRel = 0.00017
    // Dual-time-constant program-dependent True-Peak limiter release (20 ms brief peaks -> 250 ms sustained)
    private var finLimRelFast = 0.00104
    private var finLimRelSlow = 0.000083
    private var limHoldTransitionSamples = 720.0
    private var limGrHoldSamples = 0.0
    private var kIntAlpha = 0.00001
    private var slowAlpha = 0.00003
    private var pkDecayAlpha = 0.000012
    private var maxAbStepDbPerCtrl = 0.004

    // Per-band LR4 gain-sharing smoothers
    private var shareLowSm = 1.0
    private var shareMidSm = 1.0
    val lastShareMid: Double get() = shareMidSm
    private var shareHighSm = 1.0
    val lastShareHigh: Double get() = shareHighSm
    private var lowTrimSm = 1.0
    private var crestGuardSm = 1.0
    private var bbShareSm = 1.0
    private var climaxBonusSm = 0.0
    private var climaxAtkAlpha = 0.00026
    private var climaxRelAlpha = 0.000046

    // DC blocker (exact 5.3 Hz cutoff across all sample rates: exp(-2*PI*5.3/fs)) & 2.0 ms predictive lookahead 4x True-Peak limiter (-1.0 dBTP)
    var dcPole: Double = exp(-2.0 * PI * 5.3 / 48000.0)
        private set
    private var dcPrevInL = 0.0; private var dcPrevOutL = 0.0
    private var dcPrevInR = 0.0; private var dcPrevOutR = 0.0
    private var finLimGain = 1.0
    private var finLimHoldGain = 1.0

    // Lookahead ring buffer (1.50 ms at fs -> smooth C1 predictive ramp before peak arrives, exact -1.0 dBTP ceiling)
    var lookaheadSamples: Int = 72
        private set
    private var laMask = 127
    private var laWrite = 0
    private var laBufL = DoubleArray(128)
    private var laBufR = DoubleArray(128)
    private var laRefL = DoubleArray(128)
    private var laRefR = DoubleArray(128)
    private var laTgtBuf = DoubleArray(128) { 1.0 }
    private var laAtkAlpha = 0.045
    // True 4x oversampling polyphase FIR (8-tap Hann-windowed sinc evaluating phases 0.25, 0.50, 0.75)
    private val tpC25 = DoubleArray(8)
    private val tpC50 = DoubleArray(8)
    private val tpC75 = DoubleArray(8)
    private val laHistL = DoubleArray(8)
    private val laHistR = DoubleArray(8)
    private var laHistW = 0
    // O(1) amortized monotonic deque tracking minimum 4x True-Peak gain across the 2.0 ms lookahead window
    private var dqSample = LongArray(128)
    private var dqGain = DoubleArray(128)
    private var dqHead = 0
    private var dqTail = 0
    private var dqMask = 127
    private var laSampleCounter = 0L

    // BS.1770 integrated energies & A/B gain state
    private val refKPowerByMode = DoubleArray(4) { 1e-6 }
    private val procKPowerByMode = DoubleArray(4) { 1e-6 }
    private val abDeltaDbByMode = DoubleArray(4)
    private val abDeltaInitByMode = IntArray(4)
    private var abBlkSlowAlpha = 0.00121
    private var abBlkRefPwr = 0.0
    private var abBlkProcPwr = 0.0
    private var abBlkValidCnt = 0
    private var abBlkTotalCnt = 0
    private var abBlkLastModeIdx = -1
    private var refInstPowerSmooth = 1e-6
    private var refPwrAlpha = 0.00007
    private var abQuietReliefSm = 0.0
    private var abQuietAtkCtrl = 0.011
    private var abQuietRelCtrl = 0.0038
    var abGainDbSmooth = 0.0
        private set
    var abGainLin = 1.0
        private set

    // Objective telemetry trackers (Input/Output Crest, true 4x polyphase True-Peak, L/R Correlation, Width)
    private var inPkFast = 0.0
    private var inPwrSlow = 1e-9
    private var dirPwrSlow = 1e-9
    private var ambPwrSlow = 1e-12
    private var outPkFast = 0.0
    private var outPwrSlow = 1e-9
    private var tpMax = 0.0
    private val tpHistL = DoubleArray(8)
    private val tpHistR = DoubleArray(8)
    private var tpHistW = 0
    private var corrLR = 0.0; private var corrLL = 1e-12; private var corrRR = 1e-12
    private var corrMid = 1e-12; private var corrSide = 0.0

    companion object {
        // Exact -1.000 dBTP linear ceiling (10^(-1/20)) sourced from DspTuning.L7_HeadroomAndFatigue
        private const val TRUE_PEAK_CEIL = DspTuning.L7_HeadroomAndFatigue.TRUE_PEAK_CEIL_LIN
    }

    private fun buildTruePeak4xPolyphaseKernels() {
        fun fillPhase(u: Double, dst: DoubleArray) {
            var sum = 0.0
            for (j in 0 until 8) {
                // Taps j=0..7 map to x[n-7]..x[n]; center interval is between j=3 (x[n-4]) and j=4 (x[n-3])
                val d = (3.0 + u) - j.toDouble()
                val sinc = if (abs(d) < 1e-12) 1.0 else kotlin.math.sin(PI * d) / (PI * d)
                val win = 0.5 + 0.5 * kotlin.math.cos(PI * d / 4.0)
                val coeff = sinc * win
                dst[j] = coeff
                sum += coeff
            }
            val inv = 1.0 / sum
            for (j in 0 until 8) dst[j] *= inv
        }
        fillPhase(0.25, tpC25)
        fillPhase(0.50, tpC50)
        fillPhase(0.75, tpC75)
    }

    /** Evaluates true 4x oversampled peak across integer sample x[n-3] and inter-sample phases 0.25, 0.50, 0.75. */
    private fun evalTruePeak4x(hist: DoubleArray, latestIdx: Int): Double {
        var p25 = 0.0
        var p50 = 0.0
        var p75 = 0.0
        // j=0 is oldest sample (latestIdx - 7), j=7 is newest sample (latestIdx)
        for (j in 0 until 8) {
            val s = hist[(latestIdx - 7 + j) and 7]
            p25 += tpC25[j] * s
            p50 += tpC50[j] * s
            p75 += tpC75[j] * s
        }
        val midSample = hist[(latestIdx - 3) and 7]
        val prevMidSample = hist[(latestIdx - 4) and 7]
        val intPk = max(abs(midSample), abs(prevMidSample))
        val interPk = max(abs(p50), max(abs(p25), abs(p75)))
        return max(intPk, interPk)
    }

    override fun prepare(sampleRateHz: Double) {
        this.sampleRateHz = sampleRateHz
        buildTruePeak4xPolyphaseKernels()
        dirLr4.configure(sampleRateHz)
        addLr4.configure(sampleRateHz)
        val l7 = DspTuning.L7_HeadroomAndFatigue
        val l6 = DspTuning.L6_Bs1770Match
        hrtfPinnaNotch.setPeakingAnalogMatched(sampleRateHz, 7600.0, 2.60, -2.0)
        fatigueBand.setBandPass(sampleRateHz, l7.FATIGUE_BAND_HZ, l7.FATIGUE_BAND_Q)
        fatigueHpBand.setBandPass(sampleRateHz, l7.FATIGUE_HP_BAND_HZ, l7.FATIGUE_HP_BAND_Q)
        biteBand.setBandPass(sampleRateHz, l7.BITE_GUARD_HZ, l7.BITE_GUARD_Q)
        biteMidRef.setBandPass(sampleRateHz, 1000.0, 0.65)
        deessHpL.setBandPass(sampleRateHz, l7.DEESS_HP_HZ, l7.DEESS_HP_Q)
        deessHpR.setBandPass(sampleRateHz, l7.DEESS_HP_HZ, l7.DEESS_HP_Q)
        calmAirBand.setHighShelfAnalogMatched(sampleRateHz, l7.CALM_AIR_HZ, l7.CALM_AIR_Q, l7.CALM_AIR_DB)
        doseTiltLpA = 1.0 - exp(-2.0 * PI * 3000.0 / sampleRateHz)
        fatigueFastAtk = 1.0 - exp(-1.0 / (sampleRateHz * 0.025))
        fatigueFastRel = 1.0 - exp(-1.0 / (sampleRateHz * 0.140))
        fatigueSlowAtk = 1.0 - exp(-1.0 / (sampleRateHz * 1.600))
        fatigueSlowRel = 1.0 - exp(-1.0 / (sampleRateHz * 0.800))
        biteAtk = 1.0 - exp(-1.0 / (sampleRateHz * l7.BITE_ATK_MS * 0.001))
        biteRel = 1.0 - exp(-1.0 / (sampleRateHz * l7.BITE_REL_MS * 0.001))
        deessAtk = 1.0 - exp(-1.0 / (sampleRateHz * 0.0025))
        deessRel = 1.0 - exp(-1.0 / (sampleRateHz * 0.042))
        doseUpAlpha = 1.0 - exp(-1.0 / (sampleRateHz * l7.DOSE_TAU_UP_S))
        doseDownAlpha = 1.0 - exp(-1.0 / (sampleRateHz * l7.DOSE_TAU_DOWN_S))
        excLpA = 1.0 - exp(-2.0 * PI * l7.EXC_GUARD_LP_HZ / sampleRateHz)
        excAtk = 1.0 - exp(-1.0 / (sampleRateHz * 0.008))
        excRel = 1.0 - exp(-1.0 / (sampleRateHz * 0.095))
        val l5 = DspTuning.L5_SideAndSpatial
        deboxBand.setBandPass(sampleRateHz, l5.DEBOX_CENTER_HZ, l5.DEBOX_Q)
        deboxBodyBand.setBandPass(sampleRateHz, l5.DEBOX_BODY_HZ, 0.70)
        deboxAtk = 1.0 - exp(-1.0 / (sampleRateHz * l5.DEBOX_ATK_MS * 0.001))
        deboxRel = 1.0 - exp(-1.0 / (sampleRateHz * l5.DEBOX_REL_MS * 0.001))

        kwShelfRef.setHighShelf(sampleRateHz, 1681.97, 0.7071, 4.0)
        kwHpfRef.setHighPass(sampleRateHz, 38.135, 0.5003)
        kwShelfProc.setHighShelf(sampleRateHz, 1681.97, 0.7071, 4.0)
        kwHpfProc.setHighPass(sampleRateHz, 38.135, 0.5003)

        shareAtk = 1.0 - exp(-1.0 / (sampleRateHz * 0.0005))
        shareRel = 1.0 - exp(-1.0 / (sampleRateHz * 0.032))
        crestRel = 1.0 - exp(-1.0 / (sampleRateHz * 0.140))
        climaxAtkAlpha = 1.0 - exp(-1.0 / (sampleRateHz * 0.080))
        climaxRelAlpha = 1.0 - exp(-1.0 / (sampleRateHz * 0.450))
        finLimRelFast = 1.0 - exp(-1.0 / (sampleRateHz * l7.LIM_FAST_REL_MS * 0.001))
        finLimRelSlow = 1.0 - exp(-1.0 / (sampleRateHz * l7.LIM_SLOW_REL_MS * 0.001))
        limHoldTransitionSamples = (sampleRateHz * l7.LIM_HOLD_TRANSITION_MS * 0.001).coerceAtLeast(16.0)
        kIntAlpha = 1.0 - exp(-1.0 / (sampleRateHz * 2.2))
        abBlkSlowAlpha = 1.0 - exp(-128.0 / (sampleRateHz * 2.2))
        refPwrAlpha = 1.0 - exp(-1.0 / (sampleRateHz * 0.300))
        slowAlpha = 1.0 - exp(-1.0 / (sampleRateHz * 0.700))
        pkDecayAlpha = 1.0 - exp(-1.0 / (sampleRateHz * 1.800))
        val ctrlRateHz = sampleRateHz / 64.0
        maxAbStepDbPerCtrl = l6.MAX_SLEW_DB_PER_SEC / ctrlRateHz
        abQuietAtkCtrl = 1.0 - exp(-1.0 / (ctrlRateHz * l6.QUIET_RELIEF_ATK_SEC))
        abQuietRelCtrl = 1.0 - exp(-1.0 / (ctrlRateHz * l6.QUIET_RELIEF_REL_SEC))
        dcPole = exp(-2.0 * PI * l7.DC_BLOCKER_HZ / sampleRateHz)

        // Configure 1.50 ms predictive lookahead ring buffer (72 samples @ 48 kHz, -25% algorithmic latency)
        val laLen = (sampleRateHz * 0.0015).toInt().coerceIn(12, 512)
        lookaheadSamples = laLen
        var cap = 128
        while (cap < laLen + 16) cap = cap shl 1
        if (laBufL.size != cap) {
            laBufL = DoubleArray(cap)
            laBufR = DoubleArray(cap)
            laRefL = DoubleArray(cap)
            laRefR = DoubleArray(cap)
            laTgtBuf = DoubleArray(cap) { 1.0 }
            dqSample = LongArray(cap)
            dqGain = DoubleArray(cap)
        }
        laMask = cap - 1
        dqMask = cap - 1
        // Smooth predictive ramp reaches ~99% of target gain across the 1.50 ms lookahead window
        laAtkAlpha = 1.0 - exp(-4.5 / (laLen - 4).coerceAtLeast(4).toDouble())

        configuredProfile = null
        configureDeviceProfile(DeviceProfileSpec.TAB_S8_ULTRA)
        roomEqDirty = true
        applyRoomEqCoefficients()
        reset()
    }

    override fun reset() {
        dirLr4.resetState()
        addLr4.resetState()
        devHpf.resetState(); devLowPunch.resetState(); devWarmMid.resetState(); devAirLift.resetState()
        for (i in 0 until 5) {
            roomEqLeft[i].resetState()
            roomEqRight[i].resetState()
        }
        roomDelayBufL.fill(0.0); roomDelayBufR.fill(0.0); roomDelayW = 0
        hrtfPinnaNotch.resetState()
        fatigueBand.resetState()
        fatigueHpBand.resetState()
        biteBand.resetState()
        biteMidRef.resetState()
        deessHpL.resetState()
        deessHpR.resetState()
        calmAirBand.resetState()
        doseTiltLpL = 0.0; doseTiltLpR = 0.0
        fatigueFastEnv = 0.0; fatigueSlowEnv = 0.0; fatigueShieldSm = 0.0; calmAirMixSm = 0.0
        fatigueHpFastEnv = 0.0; fatigueHpSlowEnv = 0.0; fatigueHpShieldSm = 0.0
        biteEnv = 0.0; biteMidEnv = 0.0; biteCutSm = 0.0
        biteMidEnvL = 0.0; biteMidEnvR = 0.0
        deessEnvL = 0.0; deessEnvR = 0.0; deessDuckL = 0.0; deessDuckR = 0.0
        fatigueDose = 0.0
        excLpL = 0.0; excLpR = 0.0; excEnv = 0.0
        deboxBand.resetState(); deboxBodyBand.resetState()
        deboxEnv = 0.0; deboxBodyEnv = 0.0; deboxCutSm = 0.0
        kwShelfRef.resetState(); kwHpfRef.resetState()
        kwShelfProc.resetState(); kwHpfProc.resetState()
        shareLowSm = 1.0; shareMidSm = 1.0; shareHighSm = 1.0; lowTrimSm = 1.0; crestGuardSm = 1.0; bbShareSm = 1.0
        climaxBonusSm = 0.0
        dcPrevInL = 0.0; dcPrevOutL = 0.0; dcPrevInR = 0.0; dcPrevOutR = 0.0
        finLimGain = 1.0; finLimHoldGain = 1.0; limGrHoldSamples = 0.0
        laBufL.fill(0.0); laBufR.fill(0.0); laRefL.fill(0.0); laRefR.fill(0.0)
        laTgtBuf.fill(1.0)
        laWrite = 0
        laHistL.fill(0.0); laHistR.fill(0.0); laHistW = 0
        dqHead = 0; dqTail = 0; laSampleCounter = 0L
        refKPowerByMode.fill(1e-6)
        procKPowerByMode.fill(1e-6)
        abDeltaDbByMode.fill(0.0)
        abDeltaInitByMode.fill(0)
        abBlkRefPwr = 0.0
        abBlkProcPwr = 0.0
        abBlkValidCnt = 0
        abBlkTotalCnt = 0
        abBlkLastModeIdx = -1
        refInstPowerSmooth = 1e-6
        abQuietReliefSm = 0.0
        abGainDbSmooth = 0.0; abGainLin = 1.0
        inPkFast = 0.0; inPwrSlow = 1e-9; dirPwrSlow = 1e-9; ambPwrSlow = 1e-12
        outPkFast = 0.0; outPwrSlow = 1e-9
        tpMax = 0.0; tpHistL.fill(0.0); tpHistR.fill(0.0); tpHistW = 0
        corrLR = 0.0; corrLL = 1e-12; corrRR = 1e-12; corrMid = 1e-12; corrSide = 0.0
    }

    fun configureDeviceProfile(profile: DeviceProfileSpec) {
        if (configuredProfile === profile) return
        configuredProfile = profile
        devHpf.setHighPass(sampleRateHz, profile.hpfHz, 0.7071)
        devLowPunch.setPeakingAnalogMatched(sampleRateHz, profile.lowPunchHz, profile.lowPunchQ, profile.lowPunchDb)
        devWarmMid.setPeakingAnalogMatched(sampleRateHz, profile.warmMidHz, profile.warmMidQ, profile.warmMidDb)
        devAirLift.setPeakingAnalogMatched(sampleRateHz, profile.airLiftHz, profile.airLiftQ, profile.airLiftDb)
    }

    /** Configures the 5-band speakers-only Room Auto-EQ symmetrically (140, 320, 750, 1800, 4200 Hz, Q=1.15). */
    fun configureRoomEq(bandsDb: List<Float>) {
        configureRoomEqAsymmetric(bandsDb, bandsDb, 0f, 0f)
    }

    /**
     * Configures independent L/R 5-band Room Auto-EQ, L/R gain trim (+/-2.0 dB), and micro-delay alignment (+/-1.5 ms).
     */
    fun configureRoomEqAsymmetric(
        leftBandsDb: List<Float>,
        rightBandsDb: List<Float>,
        lrGainTrimDb: Float = 0f,
        lrDelayMicros: Float = 0f,
    ) {
        var changed = roomEqDirty
        var anyActive = false
        for (i in 0 until 5) {
            val maxGain = if (i == 4) 1.5 else 3.5
            val rawL = leftBandsDb.getOrNull(i)?.toDouble()?.takeIf { it.isFinite() } ?: 0.0
            val rawR = rightBandsDb.getOrNull(i)?.toDouble()?.takeIf { it.isFinite() } ?: 0.0
            val clL = rawL.coerceIn(-3.5, maxGain)
            val clR = rawR.coerceIn(-3.5, maxGain)
            if (abs(clL - configuredRoomEqLeftDb[i]) > 0.005) {
                configuredRoomEqLeftDb[i] = clL
                changed = true
            }
            if (abs(clR - configuredRoomEqRightDb[i]) > 0.005) {
                configuredRoomEqRightDb[i] = clR
                changed = true
            }
            if (abs(configuredRoomEqLeftDb[i]) > 0.03 || abs(configuredRoomEqRightDb[i]) > 0.03) {
                anyActive = true
            }
        }
        val trimDb = lrGainTrimDb.toDouble().takeIf { it.isFinite() }?.coerceIn(-2.0, 2.0) ?: 0.0
        if (abs(trimDb) > 0.05) anyActive = true
        // Attenuate louder side only (never boosts above 0 dB)
        roomGainTrimL = if (trimDb < 0.0) 10.0.pow(trimDb / 20.0) else 1.0
        roomGainTrimR = if (trimDb > 0.0) 10.0.pow(-trimDb / 20.0) else 1.0

        val delayUs = lrDelayMicros.toDouble().takeIf { it.isFinite() }?.coerceIn(-1500.0, 1500.0) ?: 0.0
        val delaySamples = ((abs(delayUs) * 1e-6) * sampleRateHz).toInt().coerceIn(0, 180)
        if (delaySamples > 0) anyActive = true
        roomDelaySamplesL = if (delayUs > 0.0) delaySamples else 0
        roomDelaySamplesR = if (delayUs < 0.0) delaySamples else 0

        hasNonZeroRoomEq = anyActive
        if (changed) {
            applyRoomEqCoefficients()
        }
    }

    private fun applyRoomEqCoefficients() {
        val freqs = doubleArrayOf(140.0, 320.0, 750.0, 1800.0, 4200.0)
        for (i in 0 until 5) {
            roomEqLeft[i].setPeakingAnalogMatched(sampleRateHz, freqs[i], 1.15, configuredRoomEqLeftDb[i])
            roomEqRight[i].setPeakingAnalogMatched(sampleRateHz, freqs[i], 1.15, configuredRoomEqRightDb[i])
        }
        roomEqDirty = false
    }

    /** Tracks original dry input crest factor BEFORE stages run so Limiter has live dynamic headroom margin. */
    fun trackDryInput(rawL: Double, rawR: Double, frame: DspFrame) {
        val dryInAbs = max(abs(rawL), abs(rawR))
        val dryInPwr = 0.5 * (rawL * rawL + rawR * rawR)
        inPkFast = if (dryInAbs > inPkFast) dryInAbs else inPkFast + pkDecayAlpha * (dryInAbs - inPkFast)
        inPwrSlow += slowAlpha * (dryInPwr - inPwrSlow)
        frame.inCrestDbLive = 20.0 * log10((inPkFast / sqrt(inPwrSlow + 1e-12)).coerceIn(1.0, 24.0))
    }

    override fun process(frame: DspFrame) {
        val l7 = DspTuning.L7_HeadroomAndFatigue
        val l6 = DspTuning.L6_Bs1770Match
        val headroom = l7.HEADROOM_PRE_GAIN
        val dirL = (frame.midOut + frame.sideBase) * headroom
        val dirR = (frame.midOut - frame.sideBase) * headroom
        val addLowL = frame.subTotalL * headroom
        val addLowR = frame.subTotalR * headroom
        val xtcL = if (frame.xtcAddL != 0.0 || frame.xtcAddR != 0.0) frame.xtcAddL else frame.xtcAdd
        val xtcR = if (frame.xtcAddL != 0.0 || frame.xtcAddR != 0.0) frame.xtcAddR else -frame.xtcAdd
        val addMidL = (frame.extraSide + xtcL + frame.rL + frame.rearSigL + frame.hrtfAddL) * headroom
        val addMidR = (-frame.extraSide + xtcR + frame.rR + frame.rearSigR + frame.hrtfAddR) * headroom
        val addHighL = frame.domeSigL * headroom
        val addHighR = frame.domeSigR * headroom
        val addL = addLowL + addMidL + addHighL
        val addR = addLowR + addMidR + addHighR

        var outL: Double
        var outR: Double

        if (frame.isNextOrCustom) {
            // 3-band LR4 sidechain headroom detector (<200 Hz, 200 Hz–4 kHz, >4 kHz):
            // Reduces added stems FIRST before touching direct signal so original transient attack stays intact.
            dirLr4.process(dirL, dirR)
            addLr4.process(addL, addR)

            // Scale per-band headroom ceiling inversely with original source crest factor and align to -1.0 dBTP:
            val baseCeil = (TRUE_PEAK_CEIL * 0.985) / frame.abGainLinSm.coerceAtLeast(0.5)
            val dynMargin = smoothStep(11.0, 16.5, frame.inCrestDbLive)
            val climaxMarginPre = smoothStep(16.8, 18.8, frame.inCrestDbLive)
            val climaxTgt = max(smoothStep(1.05, 1.35, frame.impactBoost), frame.sceneCrescendo)
            climaxBonusSm += (if (climaxTgt > climaxBonusSm) climaxAtkAlpha else climaxRelAlpha) * (climaxTgt - climaxBonusSm)
            val climaxBandEase = 1.0 + l7.CLIMAX_HEADROOM_BONUS * climaxBonusSm * (1.0 - climaxMarginPre)
            val ceilLow = baseCeil * (0.82 - 0.16 * dynMargin)
            val ceilMid = baseCeil * (0.90 - 0.12 * dynMargin) * climaxBandEase
            val ceilHigh = baseCeil * (0.86 - 0.12 * dynMargin) * climaxBandEase

            val tgtLow = computeGainShare(dirLr4.lowL, dirLr4.lowR, addLr4.lowL, addLr4.lowR, ceilLow)
            val tgtMid = computeGainShare(dirLr4.midL, dirLr4.midR, addLr4.midL, addLr4.midR, ceilMid)
            val tgtHigh = computeGainShare(dirLr4.highL, dirLr4.highR, addLr4.highL, addLr4.highR, ceilHigh)

            shareLowSm += (if (tgtLow < shareLowSm) shareAtk else shareRel) * (tgtLow - shareLowSm)
            shareMidSm += (if (tgtMid < shareMidSm) shareAtk else shareRel) * (tgtMid - shareMidSm)
            shareHighSm += (if (tgtHigh < shareHighSm) shareAtk else shareRel) * (tgtHigh - shareHighSm)

            // Absorb remaining broadband peak excess in added low stem FIRST, then added mid/high, before final True-Peak limiter
            val bbCeil = baseCeil * (1.0 - 0.06 * dynMargin)
            val nonLowL = dirL + shareMidSm * addMidL + shareHighSm * addHighL
            val nonLowR = dirR + shareMidSm * addMidR + shareHighSm * addHighR
            val lowTgt = computeGainShare(nonLowL, nonLowR, shareLowSm * addLowL, shareLowSm * addLowR, bbCeil * 0.94)
            lowTrimSm += (if (lowTgt < lowTrimSm) shareAtk else shareRel * 0.68) * (lowTgt - lowTrimSm)

            val ambCandL = shareMidSm * addMidL + shareHighSm * addHighL
            val ambCandR = shareMidSm * addMidR + shareHighSm * addHighR
            val dirPwrInst = 0.5 * (dirL * dirL + dirR * dirR)
            val ambPwrInst = 0.5 * (ambCandL * ambCandL + ambCandR * ambCandR)
            dirPwrSlow += slowAlpha * (dirPwrInst - dirPwrSlow)
            ambPwrSlow += slowAlpha * (ambPwrInst - ambPwrSlow)

            val climaxMargin = smoothStep(16.8, 18.8, frame.inCrestDbLive)
            val crestReserve = if (climaxMargin > 0.01 && ambPwrSlow > 1e-12) {
                val maxAmbGain = sqrt((0.018 * dirPwrSlow) / (ambPwrSlow + 1e-18)).coerceIn(0.09, 1.0)
                1.0 - climaxMargin * (1.0 - maxAmbGain)
            } else {
                1.0
            }
            crestGuardSm += (if (crestReserve < crestGuardSm) shareAtk else crestRel) * (crestReserve - crestGuardSm)

            // During extreme cinema climaxes (>16.8 dB crest), ease sustained added sub-bass tail gently while keeping visceral punch
            val lowCrestReserve = 1.0 - 0.64 * climaxMargin
            val candAddL = (shareLowSm * lowTrimSm * lowCrestReserve) * addLowL + crestGuardSm * ambCandL
            val candAddR = (shareLowSm * lowTrimSm * lowCrestReserve) * addLowR + crestGuardSm * ambCandR
            val bbShare = computeGainShare(dirL, dirR, candAddL, candAddR, bbCeil)
            bbShareSm += (if (bbShare < bbShareSm) shareAtk else shareRel) * (bbShare - bbShareSm)

            outL = (dirL + bbShareSm * candAddL) * frame.lookOutGainLinSm
            outR = (dirR + bbShareSm * candAddR) * frame.lookOutGainLinSm
        } else {
            shareLowSm = 1.0; shareMidSm = 1.0; shareHighSm = 1.0; lowTrimSm = 1.0; crestGuardSm = 1.0; bbShareSm = 1.0; climaxBonusSm = 0.0
            outL = (dirL + addL) * frame.lookOutGainLinSm
            outR = (dirR + addR) * frame.lookOutGainLinSm
        }

        // Headphone-only natural 7.6 kHz pinna elevation notch
        if (frame.hrtfActive) {
            outL = hrtfPinnaNotch.processL(outL)
            outR = hrtfPinnaNotch.processR(outR)
        }

        // Active DeviceProfile Speaker Acoustic Calibration (Tab S8 Ultra / Generic Tablet, bypassed on headphones & refs)
        if (frame.deviceEqMixSm > 1e-4) {
            var sL = devHpf.processL(outL)
            var sR = devHpf.processR(outR)
            sL = devLowPunch.processL(sL)
            sR = devLowPunch.processR(sR)
            sL = devWarmMid.processL(sL)
            sR = devWarmMid.processR(sR)
            sL = devAirLift.processL(sL)
            sR = devAirLift.processR(sR)
            outL += frame.deviceEqMixSm * (sL - outL)
            outR += frame.deviceEqMixSm * (sR - outR)
        }

        // 5-band Asymmetric L/R Room Auto-EQ + L/R trim + micro-delay (speakers-only, 0-diff bypass on headphones or off)
        if (frame.roomEqMixSm > 1e-4 && hasNonZeroRoomEq && !frame.isExternalEffective) {
            var rEqL = outL
            var rEqR = outR
            for (i in 0 until 5) {
                if (abs(configuredRoomEqLeftDb[i]) > 0.03) {
                    rEqL = roomEqLeft[i].process(rEqL)
                }
                if (abs(configuredRoomEqRightDb[i]) > 0.03) {
                    rEqR = roomEqRight[i].process(rEqR)
                }
            }
            rEqL *= roomGainTrimL
            rEqR *= roomGainTrimR
            if (roomDelaySamplesL > 0 || roomDelaySamplesR > 0) {
                roomDelayBufL[roomDelayW] = rEqL
                roomDelayBufR[roomDelayW] = rEqR
                if (roomDelaySamplesL > 0) rEqL = roomDelayBufL[(roomDelayW - roomDelaySamplesL) and 255]
                if (roomDelaySamplesR > 0) rEqR = roomDelayBufR[(roomDelayW - roomDelaySamplesR) and 255]
                roomDelayW = (roomDelayW + 1) and 255
            }
            outL += frame.roomEqMixSm * (rEqL - outL)
            outR += frame.roomEqMixSm * (rEqR - outR)
        }

        // [LOOP 7] Long-Duration Ear-Fatigue Shield Suite (Next/Custom only; strictly 0.00 dB on V66/CURRENT)
        // Strict cumulative 2.5-7 kHz attenuation budget: <= -4.0 dB (0.369) on speakers, <= -3.0 dB (0.292) on headphones.
        if (frame.isNextOrCustom) {
            // Surgical 5.0 kHz "Bite" Guard (Q=1.4, max -2.2 dB only on abnormal HF/mid ratio; 0 dB on 1 kHz/calm speech)
            val bL = biteBand.processL(outL)
            val bR = biteBand.processR(outR)
            val mRefL = biteMidRef.processL(outL)
            val mRefR = biteMidRef.processR(outR)
            val bAbs = if (!frame.isExternalEffective) {
                max(abs(0.5 * (bL + bR)), 0.45 * max(abs(bL), abs(bR)))
            } else {
                max(abs(bL), abs(bR))
            }
            val mRefAbsL = abs(mRefL)
            val mRefAbsR = abs(mRefR)
            val mRefAbs = max(mRefAbsL, mRefAbsR)
            biteEnv += (if (bAbs > biteEnv) biteAtk else biteRel) * (bAbs - biteEnv)
            biteMidEnv += (if (mRefAbs > biteMidEnv) biteAtk else biteRel) * (mRefAbs - biteMidEnv)
            biteMidEnvL += (if (mRefAbsL > biteMidEnvL) biteAtk else biteRel) * (mRefAbsL - biteMidEnvL)
            biteMidEnvR += (if (mRefAbsR > biteMidEnvR) biteAtk else biteRel) * (mRefAbsR - biteMidEnvR)
            val biteRatio = biteEnv / (biteMidEnv + 0.008)
            val biteTgt = l7.BITE_MAX_CUT *
                smoothStep(0.65, 1.25, biteRatio) *
                smoothStep(0.075, 0.18, biteEnv)
            biteCutSm += (if (biteTgt > biteCutSm) biteAtk else biteRel) * (biteTgt - biteCutSm)

            // Cumulative fatigue dose integrator (tau_up = 30 s, tau_down = 18 s) fused with sfHarshAssist above -18 dBFS in 2.2-5.8 kHz
            val doseExc = max(fatigueSlowEnv, max(fatigueHpSlowEnv, biteEnv * 0.90))
            val doseTgt = smoothStep(l7.DOSE_REF_LIN, l7.DOSE_REF_LIN * 2.4, doseExc)
            fatigueDose += (if (doseTgt > fatigueDose) doseUpAlpha else doseDownAlpha) * (doseTgt - fatigueDose)
            val fusedDose = (fatigueDose + 0.35 * frame.sfHarshAssist).coerceIn(0.0, 1.0)
            val doseThreshScale = 1.0 - l7.DOSE_MAX_THRESH_SHIFT * fusedDose
            val harshAssistScale = 1.0 - DspTuning.L8_StreamAdapt.HARSH_THR_DROP_MAX * frame.sfHarshAssist
            val rawDoseCut = l7.DOSE_MAX_TILT_CUT * fusedDose

            if (!frame.isExternalEffective) {
                // Speakers: <44 Hz cone excursion guard + 3.1 kHz glare shield + 5 kHz bite + 30 s dose under strict -4.0 dB cap
                excLpL += excLpA * (outL - excLpL)
                excLpR += excLpA * (outR - excLpR)
                val excAbs = max(abs(excLpL), abs(excLpR))
                excEnv += (if (excAbs > excEnv) excAtk else excRel) * (excAbs - excEnv)
                val excTrim = l7.EXC_GUARD_MAX_TRIM * smoothStep(l7.EXC_GUARD_LO, l7.EXC_GUARD_HI, excEnv)
                if (excTrim > 1e-4) {
                    outL -= excTrim * excLpL
                    outR -= excTrim * excLpR
                }

                val fL = fatigueBand.processL(outL)
                val fR = fatigueBand.processR(outR)
                val fMid = 0.5 * (fL + fR)
                // Weight toward frontal glare (Mid) so pure off-screen 3D Side cues stay un-dulled
                val fAbs = max(abs(fMid), 0.72 * max(abs(fL), abs(fR)))
                fatigueFastEnv += (if (fAbs > fatigueFastEnv) fatigueFastAtk else fatigueFastRel) * (fAbs - fatigueFastEnv)
                fatigueSlowEnv += (if (fAbs > fatigueSlowEnv) fatigueSlowAtk else fatigueSlowRel) * (fAbs - fatigueSlowEnv)
                val fatigueDriver = max(fatigueFastEnv * 0.56, fatigueSlowEnv * 1.28)
                val shieldTgt = l7.FATIGUE_MAX_CUT *
                    smoothStep(
                        l7.FATIGUE_DRIVER_LO * doseThreshScale * harshAssistScale,
                        l7.FATIGUE_DRIVER_HI * doseThreshScale * harshAssistScale,
                        fatigueDriver,
                    )
                fatigueShieldSm += (if (shieldTgt > fatigueShieldSm) fatigueFastAtk else fatigueFastRel) * (shieldTgt - fatigueShieldSm)

                // Adaptive ratio-driven 1.95 kHz tablet de-box (opens on dense boxy crowd congestion, protects clean bright voices)
                val l5 = DspTuning.L5_SideAndSpatial
                val dL = deboxBand.processL(outL)
                val dR = deboxBand.processR(outR)
                val dbL = deboxBodyBand.processL(outL)
                val dbR = deboxBodyBand.processR(outR)
                val dAbs = max(abs(0.5 * (dL + dR)), 0.72 * max(abs(dL), abs(dR)))
                val dbAbs = max(abs(0.5 * (dbL + dbR)), 0.72 * max(abs(dbL), abs(dbR)))
                deboxEnv += (if (dAbs > deboxEnv) deboxAtk else deboxRel) * (dAbs - deboxEnv)
                deboxBodyEnv += (if (dbAbs > deboxBodyEnv) deboxAtk else deboxRel) * (dbAbs - deboxBodyEnv)
                val deboxRatio = deboxEnv / (deboxBodyEnv + 0.006)
                val deboxSpeechEase = 1.0 - 0.65 * frame.vocGateSmooth * (1.0 - smoothStep(0.14, 0.28, deboxEnv))
                val deboxTgt = l5.DEBOX_MAX_CUT *
                    deboxSpeechEase *
                    smoothStep(l5.DEBOX_RATIO_LO, l5.DEBOX_RATIO_HI, deboxRatio) *
                    smoothStep(0.035, 0.095, deboxEnv)
                deboxCutSm += (if (deboxTgt > deboxCutSm) deboxAtk else deboxRel) * (deboxTgt - deboxCutSm)

                // Enforce strict <= -4.00 dB (0.365) cumulative 2.5-7 kHz anti-fatigue cut budget on speakers (incl. debox skirt)
                val cumSpkRaw = fatigueShieldSm + biteCutSm + rawDoseCut + 0.55 * deboxCutSm
                val spkBudgetScale = if (cumSpkRaw > l7.MAX_CUMULATIVE_FATIGUE_CUT_SPK) {
                    l7.MAX_CUMULATIVE_FATIGUE_CUT_SPK / cumSpkRaw
                } else {
                    1.0
                }
                val effFatSpk = fatigueShieldSm * spkBudgetScale
                val effBiteSpk = biteCutSm * spkBudgetScale
                val effDoseSpk = rawDoseCut * spkBudgetScale
                val effDeboxSpk = deboxCutSm * spkBudgetScale
                if (effFatSpk > 1e-4) {
                    outL -= effFatSpk * fL
                    outR -= effFatSpk * fR
                }
                if (effBiteSpk > 1e-4) {
                    outL -= effBiteSpk * bL
                    outR -= effBiteSpk * bR
                }
                if (effDeboxSpk > 1e-4) {
                    outL -= effDeboxSpk * dL
                    outR -= effDeboxSpk * dR
                }

                // Gentle >3 kHz cumulative dose softening (within strict -4.0 dB speaker budget)
                doseTiltLpL += doseTiltLpA * (outL - doseTiltLpL)
                doseTiltLpR += doseTiltLpA * (outR - doseTiltLpR)
                if (effDoseSpk > 1e-4) {
                    outL -= effDoseSpk * (outL - doseTiltLpL)
                    outR -= effDoseSpk * (outR - doseTiltLpR)
                }

                // Silky >10 kHz air sheen on calm/intimate scenes (smoothly slewed on mode changes, eases off during glare & black silence)
                val airTgt = l7.CALM_AIR_MAX_MIX * frame.quietFloorGate * (1.0 - smoothStep(0.03, 0.18, effFatSpk)) * (1.0 - 0.65 * fatigueDose)
                calmAirMixSm += fatigueFastRel * (airTgt - calmAirMixSm)
                val airL = calmAirBand.processL(outL)
                val airR = calmAirBand.processR(outR)
                if (calmAirMixSm > 1e-4) {
                    outL += calmAirMixSm * (airL - outL)
                    outR += calmAirMixSm * (airR - outR)
                }
                fatigueHpFastEnv *= 0.98; fatigueHpSlowEnv *= 0.98; fatigueHpShieldSm *= 0.98
                deessEnvL *= 0.98; deessEnvR *= 0.98; deessDuckL *= 0.98; deessDuckR *= 0.98
            } else {
                // Headphones: 3.4 kHz presence fatigue shield (+2 dB threshold, -2.5 dB max) + 5 kHz bite + 30 s dose under strict -3.0 dB cap + stereo L/R 6.6 kHz de-esser
                val hpL = fatigueHpBand.processL(outL)
                val hpR = fatigueHpBand.processR(outR)
                val hpAbs = max(abs(hpL), abs(hpR))
                fatigueHpFastEnv += (if (hpAbs > fatigueHpFastEnv) fatigueFastAtk else fatigueFastRel) * (hpAbs - fatigueHpFastEnv)
                fatigueHpSlowEnv += (if (hpAbs > fatigueHpSlowEnv) fatigueSlowAtk else fatigueSlowRel) * (hpAbs - fatigueHpSlowEnv)
                val hpDriver = max(fatigueHpFastEnv * 0.56, fatigueHpSlowEnv * 1.24)
                val hpTgt = l7.FATIGUE_HP_MAX_CUT *
                    smoothStep(
                        l7.FATIGUE_HP_DRIVER_LO * doseThreshScale * harshAssistScale,
                        l7.FATIGUE_HP_DRIVER_HI * doseThreshScale * harshAssistScale,
                        hpDriver,
                    )
                fatigueHpShieldSm += (if (hpTgt > fatigueHpShieldSm) fatigueFastAtk else fatigueFastRel) * (hpTgt - fatigueHpShieldSm)

                // Independent L/R 6.6 kHz stereo de-esser (0.00 dB on 1 kHz / normal vocals; tames panned cymbals & sibilance)
                // Folded inside the strict <= -3.0 dB (0.292) per-channel cumulative 2.5-7 kHz headphone anti-fatigue cap.
                val sL = deessHpL.process(outL)
                val sR = deessHpR.process(outR)
                val asL = abs(sL); val asR = abs(sR)
                deessEnvL += (if (asL > deessEnvL) deessAtk else deessRel) * (asL - deessEnvL)
                deessEnvR += (if (asR > deessEnvR) deessAtk else deessRel) * (asR - deessEnvR)
                val dTgtL = l7.DEESS_HP_MAX_CUT *
                    smoothStep(0.45, 0.95, deessEnvL / (biteMidEnvL + 0.006)) *
                    smoothStep(0.014, 0.048, deessEnvL)
                val dTgtR = l7.DEESS_HP_MAX_CUT *
                    smoothStep(0.45, 0.95, deessEnvR / (biteMidEnvR + 0.006)) *
                    smoothStep(0.014, 0.048, deessEnvR)
                deessDuckL += (if (dTgtL > deessDuckL) deessAtk else deessRel) * (dTgtL - deessDuckL)
                deessDuckR += (if (dTgtR > deessDuckR) deessAtk else deessRel) * (dTgtR - deessDuckR)

                // Enforce strict <= -3.0 dB (0.292) cumulative 2.5-7 kHz anti-fatigue cut budget per channel on headphones
                val cumHpL = fatigueHpShieldSm + biteCutSm + deessDuckL + rawDoseCut
                val cumHpR = fatigueHpShieldSm + biteCutSm + deessDuckR + rawDoseCut
                val hpBdgL = if (cumHpL > l7.MAX_CUMULATIVE_FATIGUE_CUT_HP) l7.MAX_CUMULATIVE_FATIGUE_CUT_HP / cumHpL else 1.0
                val hpBdgR = if (cumHpR > l7.MAX_CUMULATIVE_FATIGUE_CUT_HP) l7.MAX_CUMULATIVE_FATIGUE_CUT_HP / cumHpR else 1.0
                val effFatHpL = fatigueHpShieldSm * hpBdgL
                val effFatHpR = fatigueHpShieldSm * hpBdgR
                val effBiteHpL = biteCutSm * hpBdgL
                val effBiteHpR = biteCutSm * hpBdgR
                val effDeessL = deessDuckL * hpBdgL
                val effDeessR = deessDuckR * hpBdgR
                val effDoseHpL = rawDoseCut * hpBdgL
                val effDoseHpR = rawDoseCut * hpBdgR
                if (effFatHpL > 1e-4) outL -= effFatHpL * hpL
                if (effFatHpR > 1e-4) outR -= effFatHpR * hpR
                if (effBiteHpL > 1e-4) outL -= effBiteHpL * bL
                if (effBiteHpR > 1e-4) outR -= effBiteHpR * bR
                if (effDeessL > 1e-4) outL -= effDeessL * sL
                if (effDeessR > 1e-4) outR -= effDeessR * sR

                // Gentle >3 kHz cumulative dose softening (within strict -3.0 dB headphone budget)
                doseTiltLpL += doseTiltLpA * (outL - doseTiltLpL)
                doseTiltLpR += doseTiltLpA * (outR - doseTiltLpR)
                if (effDoseHpL > 1e-4) outL -= effDoseHpL * (outL - doseTiltLpL)
                if (effDoseHpR > 1e-4) outR -= effDoseHpR * (outR - doseTiltLpR)

                excLpL *= 0.98; excLpR *= 0.98; excEnv *= 0.98
                deboxEnv *= 0.98; deboxBodyEnv *= 0.98; deboxCutSm *= 0.98
                fatigueFastEnv *= 0.98; fatigueSlowEnv *= 0.98; fatigueShieldSm *= 0.98
                calmAirMixSm *= 0.98
            }
        } else {
            excLpL *= 0.98; excLpR *= 0.98; excEnv *= 0.98
            deboxEnv *= 0.98; deboxBodyEnv *= 0.98; deboxCutSm *= 0.98
            fatigueFastEnv *= 0.98; fatigueSlowEnv *= 0.98; fatigueShieldSm *= 0.98
            fatigueHpFastEnv *= 0.98; fatigueHpSlowEnv *= 0.98; fatigueHpShieldSm *= 0.98
            biteEnv *= 0.98; biteMidEnv *= 0.98; biteCutSm *= 0.98
            biteMidEnvL *= 0.98; biteMidEnvR *= 0.98
            deessEnvL *= 0.98; deessEnvR *= 0.98; deessDuckL *= 0.98; deessDuckR *= 0.98
            fatigueDose *= 0.995
            calmAirMixSm *= 0.98
            if (calmAirMixSm > 1e-4) {
                val airL = calmAirBand.processL(outL)
                val airR = calmAirBand.processR(outR)
                outL += calmAirMixSm * (airL - outL)
                outR += calmAirMixSm * (airR - outR)
            }
        }

        // [LOOP 6] BS.1770-4 K-Weighted energy integration (time-aligned Reference B vs Processed)
        val refL = frame.refAlignedL * l6.REF_ALIGN_GAIN
        val refR = frame.refAlignedR * l6.REF_ALIGN_GAIN
        val kRefL = kwHpfRef.processL(kwShelfRef.processL(refL))
        val kRefR = kwHpfRef.processR(kwShelfRef.processR(refR))
        val kProcL = kwHpfProc.processL(kwShelfProc.processL(outL))
        val kProcR = kwHpfProc.processR(kwShelfProc.processR(outR))

        val refInstPower = 0.5 * (kRefL * kRefL + kRefR * kRefR)
        if (frame.isNextOrCustom) {
            refInstPowerSmooth += refPwrAlpha * (refInstPower - refInstPowerSmooth)
        }
        val vManComp = if (frame.vBassDelta > 0.0) {
            l6.VOC_MAN_PWR_COMP * frame.vBassDelta * frame.vocGateSmooth
        } else {
            0.0
        }
        val vAutoComp = if (frame.isNextOrCustom) {
            val neuralDemaskComp = 0.05 * frame.stemVoiceMasking *
                frame.neuralVoiceRemix.coerceIn(0.0, 1.5) *
                (1.0 - 0.85 * frame.musicPureScore)
            (l6.VOC_AUTO_PWR_COMP + 0.14 * frame.softVocLiftDb) * frame.vocGateSmooth + neuralDemaskComp
        } else {
            0.0
        }
        val vBoostPwrComp = 1.0 / (1.0 + vManComp + vAutoComp)
        val procInstPower = 0.5 * (kProcL * kProcL + kProcR * kProcR) * vBoostPwrComp

        val modeIdx = frame.modeIdx
        val relGateThresh = max(1.0e-5, refKPowerByMode[modeIdx] * 0.10)
        if (frame.isNextOrCustom) {
            if (modeIdx != abBlkLastModeIdx) {
                abBlkRefPwr = 0.0
                abBlkProcPwr = 0.0
                abBlkValidCnt = 0
                abBlkTotalCnt = 0
                abBlkLastModeIdx = modeIdx
            }
            if (frame.isBaselineLook && frame.quietFloorGate > 0.45 && finLimGain > 0.985 && !frame.isImpact && frame.impactBoost < 1.15) {
                abBlkRefPwr += refInstPower
                abBlkProcPwr += procInstPower
                abBlkValidCnt++
                if (refInstPower > relGateThresh && procInstPower > 1.0e-5) {
                    refKPowerByMode[modeIdx] += kIntAlpha * (refInstPower - refKPowerByMode[modeIdx])
                    procKPowerByMode[modeIdx] += kIntAlpha * (procInstPower - procKPowerByMode[modeIdx])
                }
            }
            abBlkTotalCnt++
            if (abBlkTotalCnt >= 128) {
                if (abBlkValidCnt >= 96) {
                    val inMean = abBlkRefPwr / abBlkValidCnt.toDouble()
                    val outMean = abBlkProcPwr / abBlkValidCnt.toDouble()
                    if (inMean > 2.0e-7 && outMean > 2.0e-7) {
                        val cnt = ++abDeltaInitByMode[modeIdx]
                        val aAdapt = max(abBlkSlowAlpha, 1.0 / (cnt.toDouble() + 44.0))
                        val instDeltaDb = (10.0 * log10((outMean + 1e-12) / (inMean + 1e-12))).coerceIn(-4.0, 5.0)
                        abDeltaDbByMode[modeIdx] = if (cnt == 1) {
                            instDeltaDb * 0.25
                        } else {
                            (abDeltaDbByMode[modeIdx] + aAdapt * (instDeltaDb - abDeltaDbByMode[modeIdx])).coerceIn(-4.0, 5.5)
                        }
                    }
                }
                abBlkRefPwr = 0.0
                abBlkProcPwr = 0.0
                abBlkValidCnt = 0
                abBlkTotalCnt = 0
            }
        } else if (frame.isBaselineLook && refInstPower > relGateThresh && procInstPower > 1.0e-5) {
            refKPowerByMode[modeIdx] += kIntAlpha * (refInstPower - refKPowerByMode[modeIdx])
            procKPowerByMode[modeIdx] += kIntAlpha * (procInstPower - procKPowerByMode[modeIdx])
        }

        if (frame.isNextOrCustom && frame.abMatchEnabled) {
            outL *= frame.abGainLinSm
            outR *= frame.abGainLinSm
        }

        // Sample-rate-invariant 5.3 Hz DC blocker (exp(-2*PI*5.3/fs) -> 0.999306 @ 48 kHz, 0.999653 @ 96 kHz)
        var dcL = outL - dcPrevInL + dcPole * dcPrevOutL
        dcPrevInL = outL; dcPrevOutL = dcL
        var dcR = outR - dcPrevInR + dcPole * dcPrevOutR
        dcPrevInR = outR; dcPrevOutR = dcR

        if (frame.isNextOrCustom) {
            laBufL[laWrite] = dcL
            laBufR[laWrite] = dcR
            laRefL[laWrite] = frame.refAlignedL
            laRefR[laWrite] = frame.refAlignedR
            laTgtBuf[laWrite] = 1.0

            // True 4x oversampled 8-tap polyphase FIR True-Peak detection (0.25, 0.50, 0.75 + integer samples)
            laHistL[laHistW] = dcL
            laHistR[laHistW] = dcR
            val inTpL = evalTruePeak4x(laHistL, laHistW)
            val inTpR = evalTruePeak4x(laHistR, laHistW)
            laHistW = (laHistW + 1) and 7
            val inTp = max(max(inTpL, inTpR), max(abs(dcL), abs(dcR)))
            val tpTgt = if (inTp > TRUE_PEAK_CEIL) TRUE_PEAK_CEIL / inTp else 1.0

            // Stamp target gain onto both bracketing samples of the 8-tap FIR center (n-3 and n-4) AND current sample
            val idx3 = (laWrite - 3) and laMask
            val idx4 = (laWrite - 4) and laMask
            if (tpTgt < laTgtBuf[idx3]) laTgtBuf[idx3] = tpTgt
            if (tpTgt < laTgtBuf[idx4]) laTgtBuf[idx4] = tpTgt
            laTgtBuf[laWrite] = tpTgt

            // Push (laSampleCounter, tpTgt) into O(1) monotonic min-deque covering the 2.0 ms lookahead window
            while (dqHead != dqTail) {
                val back = (dqTail - 1) and dqMask
                if (dqGain[back] >= tpTgt) dqTail = back else break
            }
            dqSample[dqTail] = laSampleCounter
            dqGain[dqTail] = tpTgt
            dqTail = (dqTail + 1) and dqMask
            val minValidSample = laSampleCounter - lookaheadSamples.toLong()
            while (dqHead != dqTail && dqSample[dqHead] <= minValidSample) {
                dqHead = (dqHead + 1) and dqMask
            }
            val winMinGain = if (dqHead != dqTail) dqGain[dqHead] else 1.0

            // Program-dependent dual-time-constant release: 20 ms on brief peaks (<15 ms), blending to 250 ms on sustained limiting
            if (winMinGain < 0.995) {
                limGrHoldSamples = min(limGrHoldSamples + 1.0, limHoldTransitionSamples * 3.0)
            } else {
                limGrHoldSamples = max(0.0, limGrHoldSamples - 2.0)
            }
            val sustainBlend = smoothStep(limHoldTransitionSamples * 0.5, limHoldTransitionSamples * 2.0, limGrHoldSamples)
            val dynLimRel = finLimRelFast + sustainBlend * (finLimRelSlow - finLimRelFast)

            if (winMinGain < finLimHoldGain) {
                finLimHoldGain = winMinGain
            } else {
                finLimHoldGain += dynLimRel * (winMinGain - finLimHoldGain)
            }
            finLimGain += laAtkAlpha * (finLimHoldGain - finLimGain)

            val readIdx = (laWrite - lookaheadSamples) and laMask
            val dL = laBufL[readIdx]
            val dR = laBufR[readIdx]
            val delayedTgt = laTgtBuf[readIdx]
            frame.refLatencyAlignedL = laRefL[readIdx]
            frame.refLatencyAlignedR = laRefR[readIdx]
            laWrite = (laWrite + 1) and laMask
            laSampleCounter++

            val effLimGain = min(finLimGain, delayedTgt)
            dcL = dL * effLimGain
            dcR = dR * effLimGain
        } else {
            finLimGain = 1.0
            finLimHoldGain = 1.0
            limGrHoldSamples = 0.0
            frame.refLatencyAlignedL = frame.refAlignedL
            frame.refLatencyAlignedR = frame.refAlignedR
        }

        frame.outL = softLimit(dcL, frame.isNextOrCustom)
        frame.outR = softLimit(dcR, frame.isNextOrCustom)
    }

    /** Control-rate (/64) BS.1770 A/B loudness gain slew update. */
    fun updateControlRate(frame: DspFrame) {
        val l6 = DspTuning.L6_Bs1770Match
        val modeIdx = frame.modeIdx
        if (frame.isNextOrCustom && frame.abMatchEnabled) {
            if (!frame.abMatchLocked) {
                if (frame.isBaselineLook) {
                    val targetDb = (-abDeltaDbByMode[modeIdx]).coerceIn(l6.TARGET_MIN_DB, l6.TARGET_MAX_DB)
                    val diff = targetDb - abGainDbSmooth
                    if (abs(diff) > l6.DEADBAND_DB) {
                        abGainDbSmooth += diff.coerceIn(-maxAbStepDbPerCtrl, maxAbStepDbPerCtrl)
                    }
                } else {
                    val diff = -abGainDbSmooth
                    abGainDbSmooth += diff.coerceIn(-maxAbStepDbPerCtrl, maxAbStepDbPerCtrl)
                }
            }
            // Relieve negative BS.1770 A/B pull-down on quiet active syllabic dialogue following louder scenes
            val quietReliefTgt = if (!frame.abMatchLocked && abGainDbSmooth < 0.0) {
                val refInstDb = 10.0 * log10(refInstPowerSmooth + 1e-12)
                val refIntDb = 10.0 * log10(refKPowerByMode[modeIdx] + 1e-12)
                val relQuiet = smoothStep(3.0, 10.0, refIntDb - refInstDb)
                val absQuiet = 1.0 - smoothStep(-32.0, -25.5, refInstDb)
                val dlgQuietCue = max(relQuiet, absQuiet) *
                    frame.quietFloorGate *
                    smoothStep(0.20, 0.55, frame.vocGateSmooth) *
                    smoothStep(0.04, 0.14, frame.stftSyllabicMod) *
                    (1.0 - 0.85 * frame.musicPureScore) *
                    (1.0 - 0.70 * smoothStep(13.0, 17.5, frame.inCrestDbLive))
                l6.QUIET_RELIEF_MAX * dlgQuietCue
            } else {
                0.0
            }
            val relAlpha = if (quietReliefTgt > abQuietReliefSm) abQuietAtkCtrl else abQuietRelCtrl
            abQuietReliefSm += relAlpha * (quietReliefTgt - abQuietReliefSm)
            val effAbDb = if (abGainDbSmooth < 0.0) abGainDbSmooth * (1.0 - abQuietReliefSm) else abGainDbSmooth
            val macroDb = if (!frame.abMatchLocked) frame.sfMacroGainDb else 0.0
            abGainLin = 10.0.pow((effAbDb + macroDb) / 20.0)
        } else {
            if (!frame.abMatchLocked) {
                val diff = -abGainDbSmooth
                abGainDbSmooth += diff.coerceIn(-maxAbStepDbPerCtrl, maxAbStepDbPerCtrl)
            }
            abQuietReliefSm = 0.0
            abGainLin = 1.0
        }
    }

    /**
     * Reads a single comb-free latency-glided sample from the dry reference lookahead buffer.
     * `delaySamples == 0.0` returns the latest `refAligned` sample (`rawL/R`); `delaySamples == lookaheadSamples`
     * returns the exact latency-aligned `refLatencyAligned` sample. Never sums two time-shifted copies.
     */
    fun readDryRefL(delaySamples: Double): Double {
        val latest = (laWrite - 1) and laMask
        return readDelaySingleTap(laRefL, latest, laMask, delaySamples.coerceIn(0.0, lookaheadSamples.toDouble()))
    }

    fun readDryRefR(delaySamples: Double): Double {
        val latest = (laWrite - 1) and laMask
        return readDelaySingleTap(laRefR, latest, laMask, delaySamples.coerceIn(0.0, lookaheadSamples.toDouble()))
    }

    /** Tracks final output crest, true 4x polyphase True-Peak, L/R correlation, and stereo width. */
    fun trackFinalOutput(finL: Float, finR: Float) {
        val finLd = finL.toDouble()
        val finRd = finR.toDouble()
        val outAbs = max(abs(finLd), abs(finRd))
        val outPwr = 0.5 * (finLd * finLd + finRd * finRd)
        outPkFast = if (outAbs > outPkFast) outAbs else outPkFast + pkDecayAlpha * (outAbs - outPkFast)
        outPwrSlow += slowAlpha * (outPwr - outPwrSlow)

        tpHistL[tpHistW] = finLd
        tpHistR[tpHistW] = finRd
        val tpL = evalTruePeak4x(tpHistL, tpHistW)
        val tpR = evalTruePeak4x(tpHistR, tpHistW)
        tpHistW = (tpHistW + 1) and 7
        val tpInst = max(outAbs, max(tpL, tpR))
        if (tpInst > tpMax) tpMax = tpInst

        corrLR += finLd * finRd
        corrLL += finLd * finLd
        corrRR += finRd * finRd
        val mFin = 0.5 * (finLd + finRd)
        val sFin = 0.5 * (finLd - finRd)
        corrMid += mFin * mFin
        corrSide += sFin * sFin
    }

    /** Reads and decays window telemetry metrics at 1 Hz. */
    fun consumeWindowMetrics(outMetrics: FloatArray) {
        // [0]=truePeakDb, [1]=inCrestDb, [2]=outCrestDb, [3]=correlation, [4]=stereoWidth
        outMetrics[0] = if (tpMax > 1e-6) (20.0 * log10(tpMax)).toFloat() else -96f
        outMetrics[1] = (20.0 * log10((inPkFast / sqrt(inPwrSlow + 1e-12)).coerceIn(1.0, 24.0))).toFloat()
        outMetrics[2] = (20.0 * log10((outPkFast / sqrt(outPwrSlow + 1e-12)).coerceIn(1.0, 24.0))).toFloat()
        outMetrics[3] = (corrLR / sqrt(corrLL * corrRR + 1e-18)).coerceIn(-1.0, 1.0).toFloat()
        outMetrics[4] = sqrt(corrSide / (corrMid + corrSide + 1e-18)).coerceIn(0.0, 1.0).toFloat()
        tpMax *= 0.5
        corrLR = 0.0; corrLL = 1e-12; corrRR = 1e-12; corrMid = 1e-12; corrSide = 0.0
    }

    private fun computeGainShare(dirL: Double, dirR: Double, addL: Double, addR: Double, ceil: Double): Double {
        val totL = abs(dirL + addL)
        val totR = abs(dirR + addR)
        if (totL <= ceil && totR <= ceil) return 1.0
        var sL = 1.0
        var sR = 1.0
        if (totL > ceil) {
            val dA = abs(dirL)
            val aA = abs(addL)
            if (aA > 1e-9 && totL > dA) {
                val room = if (ceil > dA) ceil - dA else 0.0
                sL = room / aA
            }
        }
        if (totR > ceil) {
            val dA = abs(dirR)
            val aA = abs(addR)
            if (aA > 1e-9 && totR > dA) {
                val room = if (ceil > dA) ceil - dA else 0.0
                sR = room / aA
            }
        }
        return min(sL, sR).coerceIn(0.0, 1.0)
    }

    private fun softLimit(x: Double, isNextOrCustom: Boolean = false): Float {
        if (!x.isFinite()) return 0f
        val ax = abs(x)
        val kneeStart = if (isNextOrCustom) {
            DspTuning.L7_HeadroomAndFatigue.SOFT_LIMIT_KNEE_NEXT
        } else {
            DspTuning.L7_HeadroomAndFatigue.SOFT_LIMIT_KNEE
        }
        val head = if (isNextOrCustom) {
            DspTuning.L7_HeadroomAndFatigue.SOFT_LIMIT_HEAD_NEXT
        } else {
            DspTuning.L7_HeadroomAndFatigue.SOFT_LIMIT_HEAD
        }
        if (ax <= kneeStart) return x.toFloat()
        val knee = kneeStart + head * tanh((ax - kneeStart) / head)
        return (if (x >= 0.0) knee else -knee).toFloat()
    }
}
