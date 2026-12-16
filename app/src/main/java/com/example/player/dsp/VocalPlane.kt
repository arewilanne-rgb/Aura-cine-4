package com.example.player.dsp

import com.example.data.AuraCalMode
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.pow

/**
 * Center Vocal Plane stage:
 * - Sub-immune centered speech detector (>220 Hz HPF -> 780 Hz BP) fused with STFT inter-channel coherence,
 *   harmonicity check (F0/harmonics vs noise), and speaker-change fast reopen
 * - 100%-series zero-comb vocal EQ chain (gated 175 Hz chest, 330 Hz warmth, v66+ 1.8 kHz clarity,
 *   2.35 kHz presence, breath air, and Émotion 3.35 kHz zero-fatigue guard)
 */
class VocalPlane : DspStage {
    private val midVoiceChest = MonoBiquad()
    private val midVoiceWarmth = MonoBiquad()
    private val midV66Clarity = MonoBiquad()
    private val midVoicePresence = MonoBiquad()
    private val midCharPresence = MonoBiquad()
    private val midBreathAir = MonoBiquad()
    private val midEmoHarshGuard = MonoBiquad()
    private val midSpeechBand = MonoBiquad()
    private val midVocalRefHp = MonoBiquad()
    private val sideVocalRefHp = MonoBiquad()
    // Aura Next speakers-only realistic voice texture: level-invariant even-order grain (0 dB compression),
    // surgical 6.7 kHz de-esser, and 9.2 kHz intimate breath air
    private val midGrainBp = MonoBiquad()
    private val midGrainDcHp = MonoBiquad()
    private val midSibBand = MonoBiquad()
    private val midIntimateBreathBand = MonoBiquad()

    private var sampleRateHz = 48000.0
    private var speechAlpha = 0.0001
    private var slowAlpha = 0.00003
    private var fastSpeakerAlpha = 0.0008
    private var charLevelAlpha = 0.0006
    private var grainAtk = 0.0018
    private var grainRel = 0.00023
    private var sibAtk = 0.008
    private var sibRel = 0.00055

    private var speechEnv = 0.0
    private var midEnvSlow = 0.0
    private var centerPurityEnv = 0.0
    private var autoMusicEnv = 0.0
    private var charLevelGainSm = 1.0
    private var grainEnv = 0.0
    private var sibEnv = 0.0
    private var sibDuckSm = 0.0
    private var lastAppliedChestBoostDb = Double.NaN
    private var lastAppliedWarmthBoostDb = Double.NaN
    private var lastAppliedCharPresDb = 0.0
    private var curV66ClarityDb = Double.NaN
    private var curPresenceDb = Double.NaN
    private var curBreathDb = Double.NaN
    private var curHarshCutDb = Double.NaN
    private var lastAirFreqHz = Double.NaN
    var hasPendingSlew: Boolean = false
        private set

    override fun prepare(sampleRateHz: Double) {
        this.sampleRateHz = sampleRateHz
        speechAlpha = 1.0 - exp(-1.0 / (sampleRateHz * 0.220))
        fastSpeakerAlpha = 1.0 - exp(-1.0 / (sampleRateHz * 0.035))
        slowAlpha = 1.0 - exp(-1.0 / (sampleRateHz * 0.700))
        charLevelAlpha = 1.0 - exp(-1.0 / (sampleRateHz * 0.035))
        grainAtk = 1.0 - exp(-1.0 / (sampleRateHz * 0.012))
        grainRel = 1.0 - exp(-1.0 / (sampleRateHz * 0.090))
        sibAtk = 1.0 - exp(-1.0 / (sampleRateHz * 0.0025))
        sibRel = 1.0 - exp(-1.0 / (sampleRateHz * 0.040))
        midSpeechBand.setBandPass(sampleRateHz, 780.0, 0.90)
        midVocalRefHp.setHighPass(sampleRateHz, 220.0, 0.7071)
        sideVocalRefHp.setHighPass(sampleRateHz, 220.0, 0.7071)
        midGrainBp.setBandPass(sampleRateHz, 280.0, 0.70)
        midGrainDcHp.setHighPass(sampleRateHz, 120.0, 0.7071)
        midSibBand.setBandPass(sampleRateHz, 6700.0, 2.10)
        midIntimateBreathBand.setBandPass(sampleRateHz, 9200.0, 1.40)
        reset()
    }

    override fun reset() {
        midVoiceChest.resetState()
        midVoiceWarmth.resetState()
        midV66Clarity.resetState()
        midVoicePresence.resetState()
        midCharPresence.resetState()
        midBreathAir.resetState()
        midEmoHarshGuard.resetState()
        midSpeechBand.resetState()
        midVocalRefHp.resetState()
        sideVocalRefHp.resetState()
        midGrainBp.resetState()
        midGrainDcHp.resetState()
        midSibBand.resetState()
        midIntimateBreathBand.resetState()
        speechEnv = 0.0
        midEnvSlow = 0.0
        centerPurityEnv = 0.0
        autoMusicEnv = 0.0
        charLevelGainSm = 1.0
        grainEnv = 0.0
        sibEnv = 0.0
        sibDuckSm = 0.0
        lastAppliedChestBoostDb = Double.NaN
        lastAppliedWarmthBoostDb = Double.NaN
        lastAppliedCharPresDb = 0.0
        curV66ClarityDb = Double.NaN
        curPresenceDb = Double.NaN
        curBreathDb = Double.NaN
        curHarshCutDb = Double.NaN
        lastAirFreqHz = Double.NaN
        hasPendingSlew = false
    }

    fun recomputeFilters(
        calMode: AuraCalMode,
        look: LookSpec,
        voiceNorm: Double,
        effSigh: Double,
    ) {
        val fs = sampleRateHz
        val isV66 = calMode == AuraCalMode.V66
        val isNextOrCustom = calMode == AuraCalMode.NEXT || calMode == AuraCalMode.CUSTOM

        val voiceChestSpanDb = chestSpanDb(voiceNorm, isV66)
        val baseChestGainDb = ((if (isNextOrCustom) 0.26 else 1.0) * voiceChestSpanDb + look.chestExtraDb)
            .coerceIn(-2.0, 6.4)
        val tgtV66ClarityDb = if (isNextOrCustom) (1.45 + 1.50 * voiceNorm + look.v66ClarityExtraDb).coerceIn(-1.5, 5.0) else 0.0
        val tgtPresenceDb = ((1.8 + 3.2 * voiceNorm) * (if (isNextOrCustom) 1.16 else 0.90) + look.presExtraDb)
            .coerceIn(-2.0, 7.8)
        val tgtBreathDb = ((0.5 + 1.2 * voiceNorm) * effSigh * (if (isV66) 0.70 else 1.0) + look.breathExtraDb)
            .coerceIn(-2.5, 4.4)
        val tgtHarshCutDb = look.harshCutDb

        val v66ClarityDb = if (curV66ClarityDb.isNaN()) tgtV66ClarityDb else curV66ClarityDb + (tgtV66ClarityDb - curV66ClarityDb).coerceIn(-0.5, 0.5)
        val presenceGainDb = if (curPresenceDb.isNaN()) tgtPresenceDb else curPresenceDb + (tgtPresenceDb - curPresenceDb).coerceIn(-0.5, 0.5)
        val breathGainDb = if (curBreathDb.isNaN()) tgtBreathDb else curBreathDb + (tgtBreathDb - curBreathDb).coerceIn(-0.5, 0.5)
        val harshCutDb = if (curHarshCutDb.isNaN()) tgtHarshCutDb else curHarshCutDb + (tgtHarshCutDb - curHarshCutDb).coerceIn(-0.5, 0.5)
        val airFreqHz = if (lastAirFreqHz.isNaN()) look.airFreqHz else lastAirFreqHz + (look.airFreqHz - lastAirFreqHz).coerceIn(-250.0, 250.0)

        curV66ClarityDb = v66ClarityDb
        curPresenceDb = presenceGainDb
        curBreathDb = breathGainDb
        curHarshCutDb = harshCutDb
        lastAirFreqHz = airFreqHz
        hasPendingSlew = abs(v66ClarityDb - tgtV66ClarityDb) > 1e-4 ||
            abs(presenceGainDb - tgtPresenceDb) > 1e-4 ||
            abs(breathGainDb - tgtBreathDb) > 1e-4 ||
            abs(harshCutDb - tgtHarshCutDb) > 1e-4 ||
            abs(airFreqHz - look.airFreqHz) > 1.0

        val chestApplied = if (lastAppliedChestBoostDb.isNaN()) baseChestGainDb else lastAppliedChestBoostDb + (baseChestGainDb - lastAppliedChestBoostDb).coerceIn(-0.5, 0.5)
        val warmthApplied = if (lastAppliedWarmthBoostDb.isNaN()) look.warmthExtraDb else lastAppliedWarmthBoostDb + (look.warmthExtraDb - lastAppliedWarmthBoostDb).coerceIn(-0.5, 0.5)
        midVoiceChest.setPeaking(fs, 175.0, 1.05, chestApplied)
        midVoiceWarmth.setPeaking(fs, 330.0, 1.05, warmthApplied)
        lastAppliedChestBoostDb = chestApplied
        lastAppliedWarmthBoostDb = warmthApplied
        midV66Clarity.setPeaking(fs, 1800.0, 0.82, v66ClarityDb)
        midVoicePresence.setPeaking(fs, 2350.0, 0.95, presenceGainDb)
        if (abs(lastAppliedCharPresDb) < 1e-4) {
            midCharPresence.setPeaking(fs, 2050.0, 0.95, 0.0)
        }
        midBreathAir.setHighShelf(fs, airFreqHz, breathGainDb)
        midEmoHarshGuard.setPeaking(fs, 3350.0, 1.55, harshCutDb)
    }

    companion object {
        /** Single source of truth for the 175 Hz vocal chest span (shared by static filter init and /64 control rate). */
        fun chestSpanDb(voiceNorm: Double, isV66: Boolean): Double {
            val baseVoiceBody = if (isV66) 0.72 else 1.00
            return (1.0 + 2.0 * voiceNorm) * baseVoiceBody * (if (isV66) 0.75 else 1.0)
        }
    }

    override fun process(frame: DspFrame) {
        val mid = frame.mid
        val absSide = abs(sideVocalRefHp.process(frame.side))

        // Sub-immune vocal detection: compare >220 Hz Mid vs >220 Hz Side (never sub-bass!)
        val midVocalBand = midVocalRefHp.process(mid)
        val absMidVoc = abs(midVocalBand)
        val instCenterPurity = if (absMidVoc + absSide > 1e-5) {
            (absMidVoc / (absMidVoc + 1.15 * absSide)).coerceIn(0.0, 1.0)
        } else {
            0.0
        }
        val envAlpha = if (frame.stftSpeakerChange > 0.35) fastSpeakerAlpha else speechAlpha
        centerPurityEnv += envAlpha * (instCenterPurity - centerPurityEnv)

        val speechSig = midSpeechBand.process(midVocalBand)
        midEnvSlow += envAlpha * (absMidVoc - midEnvSlow)
        speechEnv += envAlpha * (abs(speechSig) - speechEnv)

        val speechProb = (((speechEnv / (midEnvSlow + 1e-4)) - 0.16) * 2.5).coerceIn(0.0, 1.0)
        val speechFloor = ((speechEnv - 0.0011) / 0.0045).coerceIn(0.0, 1.0)
        val centerGate = ((centerPurityEnv - 0.28) / 0.42).coerceIn(0.0, 1.0)
        val rawTimeVocGate = (speechProb * centerGate * speechFloor).coerceIn(0.0, 1.0)

        // In Next/Custom, validate voice against STFT harmonicity & inter-channel coherence
        // so centered broadband noise or centered bass instruments cannot false-trigger dialogue gating.
        val vocGate = if (frame.isNextOrCustom) {
            val harmWeight = 0.25 + 0.75 * smoothStep(0.14, 0.42, frame.stftHarmonicity)
            val cohWeight = 0.30 + 0.70 * smoothStep(0.32, 0.68, frame.stftCoherence)
            val validatedTimeGate = rawTimeVocGate * harmWeight * cohWeight
            max(validatedTimeGate, 0.85 * frame.stftVocGate * max(0.35, centerGate)).coerceIn(0.0, 1.0)
        } else {
            rawTimeVocGate
        }

        frame.speechProb = speechProb
        frame.centerPurityEnv = centerPurityEnv
        frame.vocGateSmooth = vocGate

        // Gentle scene-adaptive Auto Look envelope
        val instMusicScene = ((1.0 - centerPurityEnv) * (1.0 - vocGate)).coerceIn(0.0, 1.0)
        autoMusicEnv += slowAlpha * (instMusicScene - autoMusicEnv)
        frame.autoWidthMul = if (frame.isAutoLook) 1.0 + 0.05 * autoMusicEnv else 1.0
        frame.autoRoomMul = if (frame.isAutoLook) 1.0 + 0.10 * autoMusicEnv else 1.0
        frame.autoPunchMul = if (frame.isAutoLook) 1.0 + 0.12 * (1.0 - vocGate) else 1.0

        // 100%-series Center Plane vocal shaping
        var midOut = midVoiceChest.process(mid)
        midOut = midVoiceWarmth.process(midOut)
        midOut = midV66Clarity.process(midOut)
        midOut = midVoicePresence.process(midOut)
        if (abs(lastAppliedCharPresDb) > 0.02) {
            midOut = midCharPresence.process(midOut)
        }
        midOut = midBreathAir.process(midOut)
        midOut = midEmoHarshGuard.process(midOut)

        // Aura Next speakers-only vocal realism (0-diff bypass on headphones & reference modes):
        // 1) Level-invariant even-order triode micro-grain (160–550 Hz) -> rich throat/chest texture with 0 dB dynamic compression
        // 2) Surgical 6.7 kHz vocal de-esser (-2.6 dB max on harsh "s/sh" only)
        // 3) Intimate 7.5–11.5 kHz breath air lift ducked smoothly during sibilance
        if (frame.isNextOrCustom && !frame.isExternalEffective) {
            val grainSig = midGrainBp.process(mid)
            val absG = abs(grainSig)
            grainEnv += (if (absG > grainEnv) grainAtk else grainRel) * (absG - grainEnv)
            val uGrain = (grainSig / (grainEnv + 1e-4)).coerceIn(-2.0, 2.0)
            // Homogeneous degree-1 harmonic: preserves 100% of whisper-to-shout theater dynamics
            val evenGrain = midGrainDcHp.process((uGrain * uGrain - 0.5) * 0.5 * grainEnv)
            val grainFloor = smoothStep(0.0012, 0.0045, grainEnv)

            val sibSig = midSibBand.process(midOut)
            val absSib = abs(sibSig)
            sibEnv += (if (absSib > sibEnv) sibAtk else sibRel) * (absSib - sibEnv)
            val sibRatio = sibEnv / (midEnvSlow + 0.004)
            val sibGate = smoothStep(0.32, 0.78, sibRatio) * smoothStep(0.003, 0.014, sibEnv) * vocGate
            val sibTgt = 0.26 * sibGate
            sibDuckSm += (if (sibTgt > sibDuckSm) sibAtk else sibRel) * (sibTgt - sibDuckSm)

            val breathSig = midIntimateBreathBand.process(midOut)
            val intimateBreath = 0.11 * vocGate * (1.0 - 0.75 * sibGate) * breathSig

            midOut = midOut + (0.036 * vocGate * grainFloor * evenGrain) - (sibDuckSm * sibSig) + intimateBreath
        } else {
            grainEnv *= 0.98
            sibEnv *= 0.98
            sibDuckSm *= 0.98
        }

        // Speech-gated adaptive vocal level lift ("Caractère Voix", all modes, 0 dB at neutral 1.00 & 0 dB on wide stereo)
        val targetCharGain = if (abs(frame.vBassDelta) > 1e-4 && vocGate > 1e-4) {
            val charLvlDb = if (frame.vBassDelta > 0.0) {
                val quietBoost = 1.0 + 0.45 * (1.0 - smoothStep(0.035, 0.16, midEnvSlow))
                val peakTaper = 1.0 - 0.52 * smoothStep(0.18, 0.42, midEnvSlow)
                (2.45 * frame.vBassDelta * vocGate * quietBoost * peakTaper).coerceIn(0.0, 3.0)
            } else {
                (1.90 * frame.vBassDelta * vocGate).coerceIn(-2.0, 0.0)
            }
            10.0.pow(charLvlDb / 20.0)
        } else {
            1.0
        }
        charLevelGainSm += charLevelAlpha * (targetCharGain - charLevelGainSm)
        frame.midOut = midOut * frame.midGainSm * charLevelGainSm
    }

    /** Control-rate (/64) dynamic gating for 175 Hz chest, 330 Hz warmth & 2050 Hz gentle presence across all modes. */
    fun updateControlRate(frame: DspFrame) {
        val chestVoicePortion = if (frame.isNextOrCustom) {
            frame.voiceChestSpanDb * (0.26 + 0.74 * frame.vocGateSmooth)
        } else {
            frame.voiceChestSpanDb
        }
        val chestDb = (chestVoicePortion + frame.look.chestExtraDb + frame.vBassDelta * 5.2 * frame.vocGateSmooth)
            .coerceIn(-3.0, 7.8)
        val warmthDb = (frame.look.warmthExtraDb + frame.vBassDelta * 4.2 * frame.vocGateSmooth)
            .coerceIn(-2.5, 6.2)
        val charPresDb = (frame.vBassDelta * 2.2 * frame.vocGateSmooth)
            .coerceIn(-1.8, 2.2)
        if (lastAppliedChestBoostDb.isNaN() || abs(chestDb - lastAppliedChestBoostDb) > 0.05) {
            midVoiceChest.setPeaking(sampleRateHz, 175.0, 1.05, chestDb)
            lastAppliedChestBoostDb = chestDb
        }
        if (lastAppliedWarmthBoostDb.isNaN() || abs(warmthDb - lastAppliedWarmthBoostDb) > 0.05) {
            midVoiceWarmth.setPeaking(sampleRateHz, 330.0, 1.05, warmthDb)
            lastAppliedWarmthBoostDb = warmthDb
        }
        if (abs(charPresDb - lastAppliedCharPresDb) > 0.04) {
            midCharPresence.setPeaking(sampleRateHz, 2050.0, 0.95, charPresDb)
            lastAppliedCharPresDb = charPresDb
        }
    }
}
