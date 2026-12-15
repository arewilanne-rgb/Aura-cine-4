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
    private val dirLr4 = LinkwitzRiley4BandSplitter(200.0, 4000.0)
    private val addLr4 = LinkwitzRiley4BandSplitter(200.0, 4000.0)

    // DeviceProfile speaker EQ (loaded dynamically from active DeviceProfileSpec)
    private val devHpf = StereoBiquad()
    private val devLowPunch = StereoBiquad()
    private val devWarmMid = StereoBiquad()
    private val devAirLift = StereoBiquad()
    private var configuredProfile: DeviceProfileSpec? = null

    // 5-band acoustic Room Auto-EQ (speakers-only, gentle +/-3.5 dB anti-fatigue, +1.5 dB cap at 4.2 kHz)
    private val roomEqBiquads = Array(5) { StereoBiquad() }
    private val configuredRoomEqDb = DoubleArray(5)
    private var roomEqDirty = true
    var hasNonZeroRoomEq: Boolean = false
        private set

    // Headphone 7.6 kHz pinna elevation notch
    private val hrtfPinnaNotch = StereoBiquad()

    // Aura Next speakers-only dynamic ear-fatigue presence shield (2.8–4.8 kHz; 0 dB on calm/normal dialogue)
    private val fatigueBand = StereoBiquad()
    private var fatigueFastAtk = 0.00083; private var fatigueFastRel = 0.00015
    private var fatigueSlowAtk = 0.000013; private var fatigueSlowRel = 0.000026
    private var fatigueFastEnv = 0.0; private var fatigueSlowEnv = 0.0
    private var fatigueShieldSm = 0.0
    // Aura Next speakers-only phase-coherent 1-pole <60 Hz cone excursion guard (0 dB on normal audio, monotonic trim on heavy rumble)
    private var excLpA = 0.00782
    private var excLpL = 0.0; private var excLpR = 0.0
    private var excAtk = 0.0026; private var excRel = 0.00022
    private var excEnv = 0.0

    // BS.1770-4 K-Weighting filters (ref & processed)
    private val kwShelfRef = StereoBiquad()
    private val kwHpfRef = StereoBiquad()
    private val kwShelfProc = StereoBiquad()
    private val kwHpfProc = StereoBiquad()

    private var sampleRateHz = 48000.0
    private var shareAtk = 0.04
    private var shareRel = 0.0006
    private var crestRel = 0.00017
    private var finLimRel = 0.0006
    private var kIntAlpha = 0.00001
    private var slowAlpha = 0.00003
    private var pkDecayAlpha = 0.000012
    private var maxAbStepDbPerCtrl = 0.004

    // Per-band LR4 gain-sharing smoothers
    private var shareLowSm = 1.0
    private var shareMidSm = 1.0
    private var shareHighSm = 1.0
    private var lowTrimSm = 1.0
    private var crestGuardSm = 1.0
    private var bbShareSm = 1.0

    // DC blocker (exact 5.3 Hz cutoff across all sample rates: exp(-2*PI*5.3/fs)) & 3 ms predictive lookahead 4x True-Peak limiter
    var dcPole: Double = exp(-2.0 * PI * 5.3 / 48000.0)
        private set
    private var dcPrevInL = 0.0; private var dcPrevOutL = 0.0
    private var dcPrevInR = 0.0; private var dcPrevOutR = 0.0
    private var finLimGain = 1.0
    private var finLimHoldGain = 1.0

    // Lookahead ring buffer (3.0 ms at fs -> smooth C1 predictive ramp before peak arrives)
    var lookaheadSamples: Int = 144
        private set
    private var laMask = 255
    private var laWrite = 0
    private var laBufL = DoubleArray(256)
    private var laBufR = DoubleArray(256)
    private var laRefL = DoubleArray(256)
    private var laRefR = DoubleArray(256)
    private var laTgtBuf = DoubleArray(256) { 1.0 }
    private var laPrev1L = 0.0; private var laPrev2L = 0.0
    private var laPrev1R = 0.0; private var laPrev2R = 0.0
    private var laAtkAlpha = 0.03
    // O(1) amortized monotonic deque tracking minimum True-Peak gain across the 3 ms lookahead window
    private var dqSample = LongArray(256)
    private var dqGain = DoubleArray(256)
    private var dqHead = 0
    private var dqTail = 0
    private var dqMask = 255
    private var laSampleCounter = 0L

    // BS.1770 integrated energies & A/B gain state
    private val refKPowerByMode = DoubleArray(4) { 1e-6 }
    private val procKPowerByMode = DoubleArray(4) { 1e-6 }
    var abGainDbSmooth = 0.0
        private set
    var abGainLin = 1.0
        private set

    // Objective telemetry trackers (Input/Output Crest, 4x parabolic True-Peak, L/R Correlation, Width)
    private var inPkFast = 0.0
    private var inPwrSlow = 1e-9
    private var dirPwrSlow = 1e-9
    private var ambPwrSlow = 1e-12
    private var outPkFast = 0.0
    private var outPwrSlow = 1e-9
    private var tpMax = 0.0
    private var tpPrev1L = 0.0; private var tpPrev2L = 0.0
    private var tpPrev1R = 0.0; private var tpPrev2R = 0.0
    private var corrLR = 0.0; private var corrLL = 1e-12; private var corrRR = 1e-12
    private var corrMid = 1e-12; private var corrSide = 0.0

    override fun prepare(sampleRateHz: Double) {
        this.sampleRateHz = sampleRateHz
        dirLr4.configure(sampleRateHz)
        addLr4.configure(sampleRateHz)
        hrtfPinnaNotch.setPeaking(sampleRateHz, 7600.0, 2.60, -2.0)
        fatigueBand.setBandPass(sampleRateHz, 3500.0, 1.15)
        fatigueFastAtk = 1.0 - exp(-1.0 / (sampleRateHz * 0.025))
        fatigueFastRel = 1.0 - exp(-1.0 / (sampleRateHz * 0.140))
        fatigueSlowAtk = 1.0 - exp(-1.0 / (sampleRateHz * 1.600))
        fatigueSlowRel = 1.0 - exp(-1.0 / (sampleRateHz * 0.800))
        excLpA = 1.0 - exp(-2.0 * PI * 60.0 / sampleRateHz)
        excAtk = 1.0 - exp(-1.0 / (sampleRateHz * 0.008))
        excRel = 1.0 - exp(-1.0 / (sampleRateHz * 0.095))

        kwShelfRef.setHighShelf(sampleRateHz, 1681.97, 0.7071, 4.0)
        kwHpfRef.setHighPass(sampleRateHz, 38.135, 0.5003)
        kwShelfProc.setHighShelf(sampleRateHz, 1681.97, 0.7071, 4.0)
        kwHpfProc.setHighPass(sampleRateHz, 38.135, 0.5003)

        shareAtk = 1.0 - exp(-1.0 / (sampleRateHz * 0.0005))
        shareRel = 1.0 - exp(-1.0 / (sampleRateHz * 0.032))
        crestRel = 1.0 - exp(-1.0 / (sampleRateHz * 0.140))
        finLimRel = 1.0 - exp(-1.0 / (sampleRateHz * 0.035))
        kIntAlpha = 1.0 - exp(-1.0 / (sampleRateHz * 2.2))
        slowAlpha = 1.0 - exp(-1.0 / (sampleRateHz * 0.700))
        pkDecayAlpha = 1.0 - exp(-1.0 / (sampleRateHz * 1.800))
        val ctrlRateHz = sampleRateHz / 64.0
        maxAbStepDbPerCtrl = 3.2 / ctrlRateHz
        dcPole = exp(-2.0 * PI * 5.3 / sampleRateHz)

        // Configure 3.0 ms predictive lookahead ring buffer (144 samples @ 48 kHz)
        val laLen = (sampleRateHz * 0.003).toInt().coerceIn(8, 512)
        lookaheadSamples = laLen
        var cap = 256
        while (cap < laLen + 8) cap = cap shl 1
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
        // Smooth predictive ramp reaches ~98.5% of target gain across the 3.0 ms lookahead window
        laAtkAlpha = 1.0 - exp(-4.2 / laLen.toDouble())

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
        for (i in 0 until 5) roomEqBiquads[i].resetState()
        hrtfPinnaNotch.resetState()
        fatigueBand.resetState()
        fatigueFastEnv = 0.0; fatigueSlowEnv = 0.0; fatigueShieldSm = 0.0
        excLpL = 0.0; excLpR = 0.0; excEnv = 0.0
        kwShelfRef.resetState(); kwHpfRef.resetState()
        kwShelfProc.resetState(); kwHpfProc.resetState()
        shareLowSm = 1.0; shareMidSm = 1.0; shareHighSm = 1.0; lowTrimSm = 1.0; crestGuardSm = 1.0; bbShareSm = 1.0
        dcPrevInL = 0.0; dcPrevOutL = 0.0; dcPrevInR = 0.0; dcPrevOutR = 0.0
        finLimGain = 1.0; finLimHoldGain = 1.0
        laBufL.fill(0.0); laBufR.fill(0.0); laRefL.fill(0.0); laRefR.fill(0.0)
        laTgtBuf.fill(1.0)
        laWrite = 0
        laPrev1L = 0.0; laPrev2L = 0.0; laPrev1R = 0.0; laPrev2R = 0.0
        dqHead = 0; dqTail = 0; laSampleCounter = 0L
        refKPowerByMode.fill(1e-6)
        procKPowerByMode.fill(1e-6)
        abGainDbSmooth = 0.0; abGainLin = 1.0
        inPkFast = 0.0; inPwrSlow = 1e-9; dirPwrSlow = 1e-9; ambPwrSlow = 1e-12
        outPkFast = 0.0; outPwrSlow = 1e-9
        tpMax = 0.0; tpPrev1L = 0.0; tpPrev2L = 0.0; tpPrev1R = 0.0; tpPrev2R = 0.0
        corrLR = 0.0; corrLL = 1e-12; corrRR = 1e-12; corrMid = 1e-12; corrSide = 0.0
    }

    fun configureDeviceProfile(profile: DeviceProfileSpec) {
        if (configuredProfile === profile) return
        configuredProfile = profile
        devHpf.setHighPass(sampleRateHz, profile.hpfHz, 0.7071)
        devLowPunch.setPeaking(sampleRateHz, profile.lowPunchHz, profile.lowPunchQ, profile.lowPunchDb)
        devWarmMid.setPeaking(sampleRateHz, profile.warmMidHz, profile.warmMidQ, profile.warmMidDb)
        devAirLift.setPeaking(sampleRateHz, profile.airLiftHz, profile.airLiftQ, profile.airLiftDb)
    }

    /** Configures the 5-band speakers-only Room Auto-EQ (140, 320, 750, 1800, 4200 Hz, Q=1.15). */
    fun configureRoomEq(bandsDb: List<Float>) {
        var changed = roomEqDirty
        var anyActive = false
        for (i in 0 until 5) {
            val raw = bandsDb.getOrNull(i)?.toDouble()?.takeIf { it.isFinite() } ?: 0.0
            val maxGain = if (i == 4) 1.5 else 3.5
            val clamped = raw.coerceIn(-3.5, maxGain)
            if (abs(clamped - configuredRoomEqDb[i]) > 0.005) {
                configuredRoomEqDb[i] = clamped
                changed = true
            }
            if (abs(configuredRoomEqDb[i]) > 0.03) anyActive = true
        }
        hasNonZeroRoomEq = anyActive
        if (changed) {
            applyRoomEqCoefficients()
        }
    }

    private fun applyRoomEqCoefficients() {
        val freqs = doubleArrayOf(140.0, 320.0, 750.0, 1800.0, 4200.0)
        for (i in 0 until 5) {
            roomEqBiquads[i].setPeaking(sampleRateHz, freqs[i], 1.15, configuredRoomEqDb[i])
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
        val headroom = 0.85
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
            // Measures exact per-band ceiling margins without introducing crossover phase shift
            // between `dir` and the additive stems (prevents 85 Hz / 4 kHz phase cancellation).
            dirLr4.process(dirL, dirR)
            addLr4.process(addL, addR)

            // Scale per-band headroom ceiling inversely with original source crest factor:
            // engages smoothly on genuine high-crest dynamic climaxes (> 11 dB) so normal
            // musical/3D scenes stay 100% full while 100%-immersion climaxes keep < 0.5 dB crest drop.
            val baseCeil = 0.88 / frame.abGainLinSm.coerceAtLeast(0.5)
            val dynMargin = smoothStep(11.0, 16.5, frame.inCrestDbLive)
            val ceilLow = baseCeil * (0.82 - 0.16 * dynMargin)
            val ceilMid = baseCeil * (0.90 - 0.12 * dynMargin)
            val ceilHigh = baseCeil * (0.86 - 0.12 * dynMargin)

            val tgtLow = computeGainShare(dirLr4.lowL, dirLr4.lowR, addLr4.lowL, addLr4.lowR, ceilLow)
            val tgtMid = computeGainShare(dirLr4.midL, dirLr4.midR, addLr4.midL, addLr4.midR, ceilMid)
            val tgtHigh = computeGainShare(dirLr4.highL, dirLr4.highR, addLr4.highL, addLr4.highR, ceilHigh)

            shareLowSm += (if (tgtLow < shareLowSm) shareAtk else shareRel) * (tgtLow - shareLowSm)
            shareMidSm += (if (tgtMid < shareMidSm) shareAtk else shareRel) * (tgtMid - shareMidSm)
            shareHighSm += (if (tgtHigh < shareHighSm) shareAtk else shareRel) * (tgtHigh - shareHighSm)

            // Apply per-band headroom directly to phase-coherent low (<165 Hz), mid (195 Hz–4 kHz), and high (>3.5 kHz) stems.
            // Absorb any remaining broadband peak excess in the low stem FIRST (ahead of the 0.89 final limiter, with a
            // sub-cycle-stable release) so sub overload never triggers broadband pumping on mid vocals or high air.
            val bbCeil = baseCeil * (1.0 - 0.06 * dynMargin)
            val nonLowL = dirL + shareMidSm * addMidL + shareHighSm * addHighL
            val nonLowR = dirR + shareMidSm * addMidR + shareHighSm * addHighR
            val lowTgt = computeGainShare(nonLowL, nonLowR, shareLowSm * addLowL, shareLowSm * addLowR, bbCeil * 0.94)
            lowTrimSm += (if (lowTgt < lowTrimSm) shareAtk else shareRel * 0.25) * (lowTgt - lowTrimSm)

            // Closed-form feed-forward climax crest guard: on genuine high-crest climaxes (> 13.8 dB), caps the
            // continuous additive mid/high ambiance power so it never raises total RMS floor by > 0.15 dB
            // (preserving climax crest drop < 0.5 dB at 100% immersion), while leaving normal music/dialogue
            // scenes (< 13.8 dB crest) at 100% full spatial expansion and preserving peak-safe low-end impacts.
            val ambCandL = shareMidSm * addMidL + shareHighSm * addHighL
            val ambCandR = shareMidSm * addMidR + shareHighSm * addHighR
            val dirPwrInst = 0.5 * (dirL * dirL + dirR * dirR)
            val ambPwrInst = 0.5 * (ambCandL * ambCandL + ambCandR * ambCandR)
            dirPwrSlow += slowAlpha * (dirPwrInst - dirPwrSlow)
            ambPwrSlow += slowAlpha * (ambPwrInst - ambPwrSlow)

            val climaxMargin = smoothStep(16.8, 18.8, frame.inCrestDbLive)
            val crestReserve = if (climaxMargin > 0.01 && ambPwrSlow > 1e-12) {
                val maxAmbGain = sqrt((0.014 * dirPwrSlow) / (ambPwrSlow + 1e-18)).coerceIn(0.05, 1.0)
                1.0 - climaxMargin * (1.0 - maxAmbGain)
            } else {
                1.0
            }
            crestGuardSm += (if (crestReserve < crestGuardSm) shareAtk else crestRel) * (crestReserve - crestGuardSm)

            val candAddL = (shareLowSm * lowTrimSm) * addLowL + crestGuardSm * ambCandL
            val candAddR = (shareLowSm * lowTrimSm) * addLowR + crestGuardSm * ambCandR
            val bbShare = computeGainShare(dirL, dirR, candAddL, candAddR, bbCeil)
            bbShareSm += (if (bbShare < bbShareSm) shareAtk else shareRel) * (bbShare - bbShareSm)

            outL = (dirL + bbShareSm * candAddL) * frame.lookOutGainLinSm
            outR = (dirR + bbShareSm * candAddR) * frame.lookOutGainLinSm
        } else {
            shareLowSm = 1.0; shareMidSm = 1.0; shareHighSm = 1.0; lowTrimSm = 1.0; crestGuardSm = 1.0; bbShareSm = 1.0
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

        // 5-band Room Auto-EQ measured via microphone (speakers-only, 0-diff bypass on headphones or off)
        if (frame.roomEqMixSm > 1e-4 && hasNonZeroRoomEq && !frame.isExternalEffective) {
            var rEqL = outL
            var rEqR = outR
            for (i in 0 until 5) {
                if (abs(configuredRoomEqDb[i]) > 0.03) {
                    rEqL = roomEqBiquads[i].processL(rEqL)
                    rEqR = roomEqBiquads[i].processR(rEqR)
                }
            }
            outL += frame.roomEqMixSm * (rEqL - outL)
            outR += frame.roomEqMixSm * (rEqR - outR)
        }

        // Speakers-only Aura Next protections:
        // 1) Phase-coherent 1-pole <60 Hz cone excursion guard (0 dB on normal audio; monotonic trim on heavy <55 Hz rumble)
        // 2) Dynamic Ear-Fatigue Presence Shield (2.8–4.8 kHz; 0 dB on calm/normal dialogue, up to -2.8 dB on loud sustained glare)
        if (frame.isNextOrCustom && !frame.isExternalEffective) {
            excLpL += excLpA * (outL - excLpL)
            excLpR += excLpA * (outR - excLpR)
            val excAbs = max(abs(excLpL), abs(excLpR))
            excEnv += (if (excAbs > excEnv) excAtk else excRel) * (excAbs - excEnv)
            val excTrim = 0.65 * smoothStep(0.18, 0.38, excEnv)
            if (excTrim > 1e-4) {
                outL -= excTrim * excLpL
                outR -= excTrim * excLpR
            }

            val fL = fatigueBand.processL(outL)
            val fR = fatigueBand.processR(outR)
            val fAbs = max(abs(fL), abs(fR))
            fatigueFastEnv += (if (fAbs > fatigueFastEnv) fatigueFastAtk else fatigueFastRel) * (fAbs - fatigueFastEnv)
            fatigueSlowEnv += (if (fAbs > fatigueSlowEnv) fatigueSlowAtk else fatigueSlowRel) * (fAbs - fatigueSlowEnv)
            val fatigueDriver = max(fatigueFastEnv * 0.75, fatigueSlowEnv * 1.15)
            val shieldTgt = 0.28 * smoothStep(0.20, 0.38, fatigueDriver)
            fatigueShieldSm += (if (shieldTgt > fatigueShieldSm) fatigueFastAtk else fatigueFastRel) * (shieldTgt - fatigueShieldSm)
            if (fatigueShieldSm > 1e-4) {
                outL -= fatigueShieldSm * fL
                outR -= fatigueShieldSm * fR
            }
        } else {
            excLpL *= 0.98
            excLpR *= 0.98
            excEnv *= 0.98
            fatigueFastEnv *= 0.98
            fatigueSlowEnv *= 0.98
            fatigueShieldSm *= 0.98
        }

        // BS.1770-4 K-Weighted energy integration (time-aligned Reference B vs Processed)
        val refL = frame.refAlignedL * 1.06
        val refR = frame.refAlignedR * 1.06
        val kRefL = kwHpfRef.processL(kwShelfRef.processL(refL))
        val kRefR = kwHpfRef.processR(kwShelfRef.processR(refR))
        val kProcL = kwHpfProc.processL(kwShelfProc.processL(outL))
        val kProcR = kwHpfProc.processR(kwShelfProc.processR(outR))

        val refInstPower = 0.5 * (kRefL * kRefL + kRefR * kRefR)
        val vManComp = if (frame.vBassDelta > 0.0) {
            0.88 * frame.vBassDelta * frame.vocGateSmooth
        } else {
            0.0
        }
        val vAutoComp = if (frame.isNextOrCustom) 0.38 * frame.vocGateSmooth else 0.0
        val vBoostPwrComp = 1.0 / (1.0 + vManComp + vAutoComp)
        val procInstPower = 0.5 * (kProcL * kProcL + kProcR * kProcR) * vBoostPwrComp

        val modeIdx = frame.modeIdx
        val relGateThresh = max(1.0e-5, refKPowerByMode[modeIdx] * 0.10)
        if (frame.isBaselineLook && refInstPower > relGateThresh && procInstPower > 1.0e-5) {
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

            // 4x parabolic inter-sample True-Peak detection on incoming lookahead sample
            val midTpL = 0.5 * (laPrev1L + dcL) + 0.125 * (2.0 * laPrev1L - laPrev2L - dcL)
            val midTpR = 0.5 * (laPrev1R + dcR) + 0.125 * (2.0 * laPrev1R - laPrev2R - dcR)
            val inTp = max(max(abs(dcL), abs(dcR)), max(abs(midTpL), abs(midTpR)))
            val tpTgt = if (inTp > 0.89) 0.89 / inTp else 1.0
            laTgtBuf[laWrite] = tpTgt
            laPrev2L = laPrev1L; laPrev1L = dcL
            laPrev2R = laPrev1R; laPrev1R = dcR

            // Push (laSampleCounter, tpTgt) into O(1) monotonic min-deque covering the 3 ms lookahead window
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

            // Smooth predictive ramp ahead of the peak + 35 ms musical release
            if (winMinGain < finLimHoldGain) {
                finLimHoldGain = winMinGain
            } else {
                finLimHoldGain += finLimRel * (winMinGain - finLimHoldGain)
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
            frame.refLatencyAlignedL = frame.refAlignedL
            frame.refLatencyAlignedR = frame.refAlignedR
        }

        frame.outL = softLimit(dcL)
        frame.outR = softLimit(dcR)
    }

    /** Control-rate (/64) BS.1770 A/B loudness gain slew update. */
    fun updateControlRate(frame: DspFrame) {
        val modeIdx = frame.modeIdx
        if (frame.isNextOrCustom && frame.abMatchEnabled) {
            if (!frame.abMatchLocked) {
                if (frame.isBaselineLook) {
                    val targetDb = (10.0 * log10((refKPowerByMode[modeIdx] + 1e-12) / (procKPowerByMode[modeIdx] + 1e-12)))
                        .coerceIn(-3.5, 4.5)
                    val diff = targetDb - abGainDbSmooth
                    if (abs(diff) > 0.25) {
                        abGainDbSmooth += diff.coerceIn(-maxAbStepDbPerCtrl, maxAbStepDbPerCtrl)
                    }
                } else {
                    val diff = -abGainDbSmooth
                    abGainDbSmooth += diff.coerceIn(-maxAbStepDbPerCtrl, maxAbStepDbPerCtrl)
                }
            }
            abGainLin = 10.0.pow(abGainDbSmooth / 20.0)
        } else {
            if (!frame.abMatchLocked) {
                val diff = -abGainDbSmooth
                abGainDbSmooth += diff.coerceIn(-maxAbStepDbPerCtrl, maxAbStepDbPerCtrl)
            }
            abGainLin = 1.0
        }
    }

    /** Tracks final output crest, 4x parabolic True-Peak, L/R correlation, and stereo width. */
    fun trackFinalOutput(finL: Float, finR: Float) {
        val finLd = finL.toDouble()
        val finRd = finR.toDouble()
        val outAbs = max(abs(finLd), abs(finRd))
        val outPwr = 0.5 * (finLd * finLd + finRd * finRd)
        outPkFast = if (outAbs > outPkFast) outAbs else outPkFast + pkDecayAlpha * (outAbs - outPkFast)
        outPwrSlow += slowAlpha * (outPwr - outPwrSlow)

        val midTpL = 0.5 * (tpPrev1L + finLd) + 0.125 * (2.0 * tpPrev1L - tpPrev2L - finLd)
        val midTpR = 0.5 * (tpPrev1R + finRd) + 0.125 * (2.0 * tpPrev1R - tpPrev2R - finRd)
        val tpInst = max(outAbs, max(abs(midTpL), abs(midTpR)))
        if (tpInst > tpMax) tpMax = tpInst
        tpPrev2L = tpPrev1L; tpPrev1L = finLd
        tpPrev2R = tpPrev1R; tpPrev1R = finRd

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

    private fun softLimit(x: Double): Float {
        if (!x.isFinite()) return 0f
        val ax = abs(x)
        if (ax <= 0.90) return x.toFloat()
        val knee = 0.90 + 0.09 * tanh((ax - 0.90) / 0.09)
        return (if (x >= 0.0) knee else -knee).toFloat()
    }
}
