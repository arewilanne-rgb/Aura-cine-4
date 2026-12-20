package com.example.player.dsp

import com.example.data.AuraCalMode
import com.example.data.AuraSpaceMode
import kotlin.math.abs
import kotlin.math.exp

/**
 * Side & Ambience Plane stage:
 * - Isolates Side < 195 Hz so sub-bass stays strictly centered and never clouds stereo stage
 * - Applies Dialogue Priority ducking selectively on the 150 Hz–5 kHz vocal band (preserving >5 kHz spatial air!)
 * - Applies active [DeviceProfileSpec] Side-only box/glare cuts so centered speech stays crisp and projected
 * - Carves 225 Hz Side mud during speech so bass never encroaches on vocal intelligibility
 * - In Aura Next speakers: shifts dome air to silky 6.4 kHz, adds calm-adaptive >7.5 kHz shimmer and 285 Hz low-mid cleanup
 */
class SidePlane : DspStage {
    private val sideSubHp = MonoBiquad()
    private val sideDolbyEnvBand = MonoBiquad()
    private val sideClarity = MonoBiquad()
    private val sideDomeAir = MonoBiquad()
    private val sideDevBoxCut = MonoBiquad()
    private val sideDevGlareCut = MonoBiquad()
    private val sideMudBand = MonoBiquad()
    private val sideVoiceBandHp = MonoBiquad()
    private val sideVoiceBandLp = MonoBiquad()
    private val sideLowMidCleanBand = MonoBiquad()
    private val sideSilkAirShelf = MonoBiquad()

    private var sampleRateHz = 48000.0
    private var silkPeakAtk = 0.0012
    private var silkPeakRel = 0.0001
    private var sidePeakEnv = 0.0
    // Dialogue-safe lateral micro-transient articulation (>340 Hz Side details: guitar plucks, footsteps, water pouring)
    private var sideTrFastAtk = 0.032
    private var sideTrFastRel = 0.0016
    private var sideTrSlowA = 0.00046
    private var sideTrDec = 0.9991
    private var sideTrFast = 0.0
    private var sideTrSlow = 0.0
    private var sideTrAtt = 0.0
    private var midBandDuckAtk = 0.0006
    private var midBandDuckRel = 0.000074
    private var midBandDuckSm = 1.0
    private var lrBalAlpha = 0.00046
    private var envSigL = 0.0
    private var envSigR = 0.0
    private var configuredProfile: DeviceProfileSpec? = null
    var curSideClarityDb = Double.NaN
        private set
    var curDomeAirDb = Double.NaN
        private set
    var hasPendingSlew: Boolean = false
        private set

    override fun prepare(sampleRateHz: Double) {
        this.sampleRateHz = sampleRateHz
        silkPeakAtk = 1.0 - exp(-1.0 / (sampleRateHz * 0.018))
        silkPeakRel = 1.0 - exp(-1.0 / (sampleRateHz * 0.220))
        sideTrFastAtk = 1.0 - exp(-1.0 / (sampleRateHz * 0.0006))
        sideTrFastRel = 1.0 - exp(-1.0 / (sampleRateHz * 0.013))
        sideTrSlowA = 1.0 - exp(-1.0 / (sampleRateHz * 0.045))
        sideTrDec = exp(-1.0 / (sampleRateHz * 0.024))
        midBandDuckAtk = 1.0 - exp(-1.0 / (sampleRateHz * 0.035))
        midBandDuckRel = 1.0 - exp(-1.0 / (sampleRateHz * 0.280))
        lrBalAlpha = 1.0 - exp(-1.0 / (sampleRateHz * 0.045))
        val l5 = DspTuning.L5_SideAndSpatial
        sideSubHp.setHighPass(sampleRateHz, l5.SIDE_SUB_HP_HZ, 0.7071)
        sideDolbyEnvBand.setBandPass(sampleRateHz, l5.SIDE_DOLBY_ENV_HZ, 0.75)
        sideMudBand.setBandPass(sampleRateHz, l5.SIDE_MUD_HZ, 0.90)
        // Surgical 340 Hz–3.2 kHz vocal-masking split: frees <340 Hz orchestral warmth and >3.2 kHz air behind dialogues
        sideVoiceBandHp.setHighPass(sampleRateHz, l5.SIDE_VOICE_BAND_HP_HZ, 0.7071)
        sideVoiceBandLp.setLowPass(sampleRateHz, l5.SIDE_VOICE_BAND_LP_HZ, 0.7071)
        sideLowMidCleanBand.setBandPass(sampleRateHz, l5.SIDE_LOW_MID_CLEAN_HZ, 1.00)
        sideSilkAirShelf.setHighShelfAnalogMatched(sampleRateHz, l5.SIDE_SILK_AIR_HZ, l5.SIDE_SILK_AIR_DB)
        configuredProfile = null
        configureDeviceProfile(DeviceProfileSpec.TAB_S8_ULTRA)
        reset()
    }

    override fun reset() {
        sideSubHp.resetState()
        sideDolbyEnvBand.resetState()
        sideClarity.resetState()
        sideDomeAir.resetState()
        sideDevBoxCut.resetState()
        sideDevGlareCut.resetState()
        sideMudBand.resetState()
        sideVoiceBandHp.resetState()
        sideVoiceBandLp.resetState()
        sideLowMidCleanBand.resetState()
        sideSilkAirShelf.resetState()
        sidePeakEnv = 0.0
        sideTrFast = 0.0
        sideTrSlow = 0.0
        sideTrAtt = 0.0
        midBandDuckSm = 1.0
        envSigL = 0.0
        envSigR = 0.0
        curSideClarityDb = Double.NaN
        curDomeAirDb = Double.NaN
        hasPendingSlew = false
    }

    fun configureDeviceProfile(profile: DeviceProfileSpec) {
        if (configuredProfile === profile) return
        configuredProfile = profile
        sideDevBoxCut.setPeakingAnalogMatched(sampleRateHz, profile.sideBoxCutHz, profile.sideBoxCutQ, profile.sideBoxCutDb)
        sideDevGlareCut.setPeakingAnalogMatched(sampleRateHz, profile.sideGlareCutHz, profile.sideGlareCutQ, profile.sideGlareCutDb)
    }

    fun recomputeFilters(
        calMode: AuraCalMode,
        space: AuraSpaceMode,
        heightSound: Boolean,
        immersion: Double,
        effAmb: Double,
        look: LookSpec,
        isExternalEffective: Boolean = false,
    ) {
        val fs = sampleRateHz
        val prof = DspTuning.L3_ModeIsolation.forMode(calMode)
        val tgtClarityDb = ((0.5 + 1.6 * immersion) * effAmb + look.sideClarityExtraDb).coerceIn(-3.0, 4.8)
        val tgtDomeAirDb = if (heightSound && space != AuraSpaceMode.STEREO) {
            ((1.0 + 1.6 * immersion) * prof.domeAirModeScale + look.domeAirExtraDb).coerceIn(-2.5, 4.2)
        } else {
            0.0
        }
        val sideClarityDb = if (curSideClarityDb.isNaN()) {
            tgtClarityDb
        } else {
            curSideClarityDb + (tgtClarityDb - curSideClarityDb).coerceIn(-1.2, 1.2)
        }
        val domeAirDb = if (curDomeAirDb.isNaN()) {
            tgtDomeAirDb
        } else {
            curDomeAirDb + (tgtDomeAirDb - curDomeAirDb).coerceIn(-1.2, 1.2)
        }
        curSideClarityDb = sideClarityDb
        curDomeAirDb = domeAirDb
        hasPendingSlew = abs(sideClarityDb - tgtClarityDb) > 1e-4 || abs(domeAirDb - tgtDomeAirDb) > 1e-4
        if (prof.isNextOrCustom) {
            sideClarity.setPeakingAnalogMatched(fs, 1150.0, 0.80, sideClarityDb)
            sideDomeAir.setHighShelfAnalogMatched(fs, 4000.0, domeAirDb)
        } else {
            sideClarity.setPeaking(fs, 1150.0, 0.80, sideClarityDb)
            sideDomeAir.setHighShelf(fs, 4000.0, domeAirDb)
        }
    }

    override fun process(frame: DspFrame) {
        val side = frame.side
        val isNextOrCustom = frame.isNextOrCustom
        val spkNext = isNextOrCustom && !frame.isExternalEffective
        val vocGate = frame.vocGateSmooth

        val sideIn = if (isNextOrCustom && frame.hasDiscreteMultichannel) {
            side + 0.18 * (frame.surL - frame.surR) * 0.5
        } else {
            side
        }
        val sideSpatial = if (isNextOrCustom) sideSubHp.process(sideIn) else side
        val sideLowMid = sideMudBand.process(sideSpatial)
        val sideEnvSig = sideDolbyEnvBand.process(sideSpatial)

        var sideOut = sideClarity.process(sideSpatial)
        sideOut = sideDomeAir.process(sideOut)

        if (frame.dolbyEnvGainSm > 1e-4) {
            // Protected 280 Hz Dolby side envelopment (freed to -38% behind speech so the room stays alive)
            sideOut += frame.dolbyEnvGainSm * sideEnvSig * (1.0 - 0.38 * vocGate)
        }
        if (frame.deviceEqMixSm > 1e-4) {
            val boxCut = sideDevBoxCut.process(sideOut)
            val glareCut = sideDevGlareCut.process(boxCut)
            sideOut += frame.deviceEqMixSm * (glareCut - sideOut)
        }
        // [LOOP 5] Proactive 225 Hz Side mud carve during active dialogue (released smoothly during pure music)
        val l5 = DspTuning.L5_SideAndSpatial
        val l9 = DspTuning.L9_MusicPure
        val l10 = DspTuning.L10_Neural4Stem
        val neuralMusicPure = if (isNextOrCustom) {
            frame.stemMusic * (1.0 - 0.85 * frame.stemVoice) * (0.55 + 0.45 * frame.stemMusicLoMid)
        } else {
            0.0
        }
        val effMusicPure = if (isNextOrCustom) kotlin.math.max(frame.musicPureScore, 0.82 * neuralMusicPure) else 0.0
        val musicMudEase = if (isNextOrCustom) (1.0 - l9.MUD_CARVE_EASE * effMusicPure) else 1.0
        if (vocGate > 1e-3 && (isNextOrCustom || frame.vBassDelta > 0.0)) {
            val baseCarve = if (isNextOrCustom) l5.SIDE_MUD_BASE_CARVE * vocGate else 0.0
            val extraCarve = if (frame.vBassDelta > 0.0) {
                (l5.SIDE_MUD_EXTRA_SLOPE * frame.vBassDelta * vocGate).coerceAtMost(l5.SIDE_MUD_EXTRA_SLOPE)
            } else {
                0.0
            }
            sideOut -= (baseCarve + extraCarve).coerceAtMost(l5.SIDE_MUD_CARVE_CAP) * musicMudEase * sideLowMid
        }

        // Aura Next speakers-only lateral low-mid cleanup (285 Hz) & adaptive silky >7.5 kHz cinema air
        if (spkNext) {
            val lowMid285 = sideLowMidCleanBand.process(sideSpatial)
            sideOut -= l5.SIDE_LOW_MID_CLEAN_MIX * (0.55 + 0.45 * vocGate) * musicMudEase * lowMid285

            val absS = abs(sideOut)
            sidePeakEnv += (if (absS > sidePeakEnv) silkPeakAtk else silkPeakRel) * (absS - sidePeakEnv)
            val silkAirShaped = sideSilkAirShelf.process(sideOut)
            val peakEase = smoothStep(0.16, 0.45, sidePeakEnv)
            val silkMix = l5.SIDE_SILK_MIX_MAX * (1.0 - 0.82 * peakEase)
            sideOut += silkMix * (silkAirShaped - sideOut)
        } else {
            sidePeakEnv *= 0.98
        }

        // Surgical band-selective Dialogue Priority driven by zero-latency STFT Bark sidechain:
        // ducks ONLY 340 Hz–3.2 kHz vocal masking core on Side while leaving <340 Hz warmth & >3.2 kHz air free
        // Smoothly relaxes during confirmed pure music (`musicPureScore`) so instruments retain stereo bloom
        if (isNextOrCustom) {
            val sideAbove340 = sideVoiceBandHp.process(sideOut)
            val sideWarmLow = sideOut - sideAbove340
            val sideVocBand = sideVoiceBandLp.process(sideAbove340)
            val sideAirHigh = sideAbove340 - sideVocBand
            val aSideHi = abs(sideAbove340)
            sideTrFast += (if (aSideHi > sideTrFast) sideTrFastAtk else sideTrFastRel) * (aSideHi - sideTrFast)
            sideTrSlow += sideTrSlowA * (aSideHi - sideTrSlow)
            val trRatio = ((sideTrFast / (sideTrSlow + 0.004) - 1.50) / 1.65).coerceIn(0.0, 1.0)
            val trFloor = ((sideTrFast - 0.006) / 0.016).coerceIn(0.0, 1.0)
            val trInst = trRatio * trFloor * frame.riserVeto * frame.quietFloorGate * (1.0 - 0.20 * vocGate)
            sideTrAtt = if (trInst > sideTrAtt) trInst else sideTrAtt * sideTrDec
            // [LOOP 10] Stem 2 (Pure SFX) selective lateral micro-transient lift driven by high-band crack mask (0% voice/orchestra touch)
            val sfxPure = frame.stemSfx * (1.0 - 0.85 * frame.stemVoice) * (1.0 - 0.75 * frame.stemMusic) *
                (0.50 * frame.stemSfxMaskHi + 0.50 * frame.stemSfxCrack)
            val sfxMicroMul = 1.0 + l10.SFX_LATERAL_ER_BOOST * sfxPure
            val sideMicroLift = 1.0 + l5.SIDE_MICRO_LIFT_MAX * sideTrAtt * sfxMicroMul * (1.0 / (1.0 + 1.2 * sideTrFast))
            val barkCore = frame.barkDuckMid.coerceIn(0.0, 1.0)
            val musicBarkEase = 1.0 - l9.BARK_DUCK_EASE * effMusicPure
            val vocPresDuckBoost = 1.0 + 0.14 * (frame.stemVoicePres - 0.5 * frame.stemMusicHi).coerceIn(0.0, 1.0) * vocGate
            // Preserve natural L/R stereo pan ONLY on true asymmetric off-center coherent voices (+/-35%),
            // strictly 0.0 on centered voice + symmetric stereo music (lrImbalance ~ 0).
            envSigL += lrBalAlpha * (abs(frame.sigL) - envSigL)
            envSigR += lrBalAlpha * (abs(frame.sigR) - envSigR)
            val lrImbalance = abs(envSigL - envSigR) / (envSigL + envSigR + 1e-6)
            val offCenterVocW = smoothStep(0.08, 0.20, lrImbalance) *
                smoothStep(0.76, 0.94, frame.stftCoherence) *
                smoothStep(0.30, 0.70, vocGate)
            val offCenterCohEase = 1.0 - 0.85 * offCenterVocW
            val baseMidDuck = (l5.SIDE_MID_BAND_DUCK_BASE * vocGate * (0.60 + 0.40 * frame.barkSideDuckAvg))
                .coerceIn(0.0, l5.SIDE_MID_BAND_DUCK_CAP) * musicBarkEase * offCenterCohEase * vocPresDuckBoost
            val barkSidechainDuck = (0.85 * barkCore).coerceIn(0.0, 0.38) * musicBarkEase * offCenterCohEase
            val midBandDuckTgt = 1.0 - (baseMidDuck + barkSidechainDuck).coerceIn(0.0, 0.50)
            val duckAlpha = if (midBandDuckTgt < midBandDuckSm) midBandDuckAtk else midBandDuckRel
            midBandDuckSm += duckAlpha * (midBandDuckTgt - midBandDuckSm)
            val offCenterPanMatch = 1.0 + 0.38 * offCenterVocW
            val sfWidthMul = 1.0 + DspTuning.L8_StreamAdapt.WIDTH_OPEN_MAX * frame.sfWidthBoost * (1.0 - vocGate)
            val airSfxLift = 1.0 + 0.16 * sfxPure * frame.stemSfxCrack
            sideOut = (sideWarmLow + (sideVocBand * midBandDuckSm * offCenterPanMatch + sideAirHigh * airSfxLift) * sideMicroLift) * sfWidthMul
        } else {
            sideTrFast *= 0.98
            sideTrSlow *= 0.98
            sideTrAtt *= 0.98
            midBandDuckSm += midBandDuckRel * (1.0 - midBandDuckSm)
        }

        frame.sideSpatial = sideSpatial
        frame.sideOut = sideOut
        // Balanced cinema reflection/room priority scalar (avoids stacked ambience collapse behind speech)
        val musicRoomRelease = if (isNextOrCustom) (1.0 - 0.65 * frame.musicPureScore) else 1.0
        frame.dlgPriorityMul = if (isNextOrCustom) (1.0 - l5.DLG_PRIORITY_ROOM_DUCK * vocGate * musicRoomRelease) else 1.0
    }
}
