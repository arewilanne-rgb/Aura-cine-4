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
    // Subtle analog tape/console H2 luster on orchestral musical body (120-400 Hz; strictly 0 on pure sines)
    private val orchGrainBp = MonoBiquad()
    private val orchGrainDcHp = MonoBiquad()
    // Acoustic micro-attack preserver (1.2-6 kHz strings/pianos/footsteps)
    private val microAttBp = MonoBiquad()
    // Adaptive vocal morphology tilt analyzers (Next/Custom only; 0.0 dB on V66/CURRENT)
    private val vocMorphLoBp = MonoBiquad()
    private val vocMorphMidBp = MonoBiquad()
    private val midSibBand = MonoBiquad()
    private val midIntimateBreathBand = MonoBiquad()
    private val midTensionGuard = MonoBiquad()
    // [LOOP 10 v2] Neural overlap 225 Hz Mid anti-mud & 1.65 kHz spoken voice de-masker (Next/Custom only)
    private val neuralMidAntiMud = MonoBiquad()
    private val neuralVoiceDemask = MonoBiquad()

    private var sampleRateHz = 48000.0
    private var speechAlpha = 0.0001
    private var slowAlpha = 0.00003
    private var fastSpeakerAlpha = 0.0008
    private var charLevelAlpha = 0.0006
    private var charLevelAlphaNext = 0.00038
    private var grainAtk = 0.0018
    private var grainRel = 0.00023
    private var sibAtk = 0.008
    private var sibRel = 0.00055
    private var sibRelNext = 0.00065
    private var tensionAtk = 0.0012
    private var tensionRel = 0.00015
    private var vocGateAtk = 0.00083
    private var vocGateRel = 0.000116
    private var vocGateTrack = 0.0
    private var sceneArcAlpha = 0.0000083
    private var sceneFastAlpha = 0.000035

    private var speechEnv = 0.0
    private var midEnvSlow = 0.0
    private var centerPurityEnv = 0.0
    private var autoMusicEnv = 0.0
    private var sceneEnergySlow = 0.0
    private var sceneEnergyFast = 0.0
    private var sceneIntimacy = 0.0
    private var sceneCrescendo = 0.0
    private var charLevelGainSm = 1.0
    private var softVocAtk = 0.00038
    private var softVocFastAtk = 0.00095
    private var softVocRel = 0.00013
    private var macroEnvAtk = 0.000046
    private var macroEnvRel = 0.0000046
    private var phraseEnvAtk = 0.000095
    private var phraseEnvRel = 0.000046
    private var macroSceneEnv = 0.0
    private var phraseVocEnv = 0.0
    private var softVocLiftDbSm = 0.0
    private var softVocLiftGainSm = 1.0
    private var grainEnv = 0.0
    private var orchGrainEnv = 0.0
    private var orchSideEnv = 0.0
    private var vocLoEnv = 0.0
    private var vocMidRefEnv = 0.0
    private var vocMorphChestDeltaDb = 0.0
    private var microAttFastAtk = 0.025
    private var microAttFastRel = 0.0017
    private var microAttSlowA = 0.00055
    private var microAttDec = 0.9987
    private var microAttFast = 0.0
    private var microAttSlow = 0.0
    private var microAttEnv = 0.0
    var lastMicroAttEnv: Double = 0.0
        private set
    private var sibEnv = 0.0
    private var sibDuckSm = 0.0
    private var tensionEnv = 0.0
    private var tensionDuckSm = 0.0
    private var lastAppliedChestBoostDb = Double.NaN
    private var lastAppliedWarmthBoostDb = Double.NaN
    private var lastAppliedCharPresDb = 0.0
    private var curV66ClarityDb = Double.NaN
    private var curPresenceDb = Double.NaN
    private var curBreathDb = Double.NaN
    private var curHarshCutDb = Double.NaN
    private var lastAirFreqHz = Double.NaN
    private var configuredIsNextOrCustom = true
    var hasPendingSlew: Boolean = false
        private set

    override fun prepare(sampleRateHz: Double) {
        this.sampleRateHz = sampleRateHz
        val l1 = DspTuning.L1_FloorAndVocal
        speechAlpha = 1.0 - exp(-1.0 / (sampleRateHz * 0.220))
        fastSpeakerAlpha = 1.0 - exp(-1.0 / (sampleRateHz * 0.035))
        slowAlpha = 1.0 - exp(-1.0 / (sampleRateHz * 0.700))
        charLevelAlpha = 1.0 - exp(-1.0 / (sampleRateHz * 0.035))
        charLevelAlphaNext = 1.0 - exp(-1.0 / (sampleRateHz * l1.CHAR_LEVEL_TAU_SEC_NEXT))
        grainAtk = 1.0 - exp(-1.0 / (sampleRateHz * 0.012))
        grainRel = 1.0 - exp(-1.0 / (sampleRateHz * 0.090))
        sibAtk = 1.0 - exp(-1.0 / (sampleRateHz * 0.0025))
        sibRel = 1.0 - exp(-1.0 / (sampleRateHz * 0.040))
        sibRelNext = 1.0 - exp(-1.0 / (sampleRateHz * l1.SIB_REL_SEC_NEXT))
        tensionAtk = 1.0 - exp(-1.0 / (sampleRateHz * 0.018))
        tensionRel = 1.0 - exp(-1.0 / (sampleRateHz * 0.140))
        vocGateAtk = 1.0 - exp(-1.0 / (sampleRateHz * 0.025))
        vocGateRel = 1.0 - exp(-1.0 / (sampleRateHz * 0.180))
        sceneArcAlpha = 1.0 - exp(-1.0 / (sampleRateHz * l1.SCENE_ARC_TC_SEC))
        sceneFastAlpha = 1.0 - exp(-1.0 / (sampleRateHz * 0.600))
        softVocAtk = 1.0 - exp(-1.0 / (sampleRateHz * l1.SOFT_VOC_ATK_SEC))
        softVocFastAtk = 1.0 - exp(-1.0 / (sampleRateHz * l1.SOFT_VOC_FAST_ATK_SEC))
        softVocRel = 1.0 - exp(-1.0 / (sampleRateHz * l1.SOFT_VOC_REL_SEC))
        macroEnvAtk = 1.0 - exp(-1.0 / (sampleRateHz * 0.450))
        macroEnvRel = 1.0 - exp(-1.0 / (sampleRateHz * 4.500))
        phraseEnvAtk = 1.0 - exp(-1.0 / (sampleRateHz * 0.220))
        phraseEnvRel = 1.0 - exp(-1.0 / (sampleRateHz * 0.450))
        midSpeechBand.setBandPass(sampleRateHz, l1.SPEECH_BP_HZ, l1.SPEECH_BP_Q)
        midVocalRefHp.setHighPass(sampleRateHz, l1.SPEECH_HPF_HZ, 0.7071)
        sideVocalRefHp.setHighPass(sampleRateHz, l1.SPEECH_HPF_HZ, 0.7071)
        midGrainBp.setBandPass(sampleRateHz, l1.GRAIN_BP_HZ, l1.GRAIN_BP_Q)
        midGrainDcHp.setHighPass(sampleRateHz, l1.GRAIN_DC_HP_HZ, 0.7071)
        orchGrainBp.setBandPass(sampleRateHz, l1.ORCH_GRAIN_BP_HZ, l1.ORCH_GRAIN_BP_Q)
        orchGrainDcHp.setHighPass(sampleRateHz, l1.ORCH_GRAIN_HP_HZ, 0.7071)
        microAttBp.setBandPass(sampleRateHz, l1.MICRO_ATT_BP_HZ, l1.MICRO_ATT_BP_Q)
        vocMorphLoBp.setBandPass(sampleRateHz, l1.VOC_MORPH_LO_HZ, l1.VOC_MORPH_LO_Q)
        vocMorphMidBp.setBandPass(sampleRateHz, l1.VOC_MORPH_MID_HZ, l1.VOC_MORPH_MID_Q)
        microAttFastAtk = 1.0 - exp(-1.0 / (sampleRateHz * 0.0008))
        microAttFastRel = 1.0 - exp(-1.0 / (sampleRateHz * 0.012))
        microAttSlowA = 1.0 - exp(-1.0 / (sampleRateHz * 0.038))
        microAttDec = exp(-1.0 / (sampleRateHz * l1.MICRO_ATT_DECAY_MS * 0.001))
        midSibBand.setBandPass(sampleRateHz, l1.SIB_BP_HZ, l1.SIB_BP_Q)
        midIntimateBreathBand.setBandPass(sampleRateHz, l1.INTIMATE_BREATH_HZ, l1.INTIMATE_BREATH_Q)
        midTensionGuard.setBandPass(sampleRateHz, l1.HARSH_GUARD_HZ, l1.TENSION_GUARD_Q)
        val l10 = DspTuning.L10_Neural4Stem
        neuralMidAntiMud.setBandPass(sampleRateHz, l10.ANTI_MUD_HZ, l10.ANTI_MUD_Q)
        neuralVoiceDemask.setBandPass(sampleRateHz, l10.VOICE_DEMASK_HZ, l10.VOICE_DEMASK_Q)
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
        orchGrainBp.resetState()
        orchGrainDcHp.resetState()
        microAttBp.resetState()
        vocMorphLoBp.resetState()
        vocMorphMidBp.resetState()
        midSibBand.resetState()
        midIntimateBreathBand.resetState()
        midTensionGuard.resetState()
        neuralMidAntiMud.resetState()
        neuralVoiceDemask.resetState()
        speechEnv = 0.0
        midEnvSlow = 0.0
        centerPurityEnv = 0.0
        autoMusicEnv = 0.0
        sceneEnergySlow = 0.0
        sceneEnergyFast = 0.0
        sceneIntimacy = 0.0
        sceneCrescendo = 0.0
        charLevelGainSm = 1.0
        macroSceneEnv = 0.0
        phraseVocEnv = 0.0
        softVocLiftDbSm = 0.0
        softVocLiftGainSm = 1.0
        grainEnv = 0.0
        orchGrainEnv = 0.0
        orchSideEnv = 0.0
        vocLoEnv = 0.0
        vocMidRefEnv = 0.0
        vocMorphChestDeltaDb = 0.0
        microAttFast = 0.0
        microAttSlow = 0.0
        microAttEnv = 0.0
        lastMicroAttEnv = 0.0
        sibEnv = 0.0
        sibDuckSm = 0.0
        tensionEnv = 0.0
        tensionDuckSm = 0.0
        vocGateTrack = 0.0
        lastAppliedChestBoostDb = Double.NaN
        lastAppliedWarmthBoostDb = Double.NaN
        lastAppliedCharPresDb = 0.0
        curV66ClarityDb = Double.NaN
        curPresenceDb = Double.NaN
        curBreathDb = Double.NaN
        curHarshCutDb = Double.NaN
        lastAirFreqHz = Double.NaN
        configuredIsNextOrCustom = true
        hasPendingSlew = false
    }

    fun recomputeFilters(
        calMode: AuraCalMode,
        look: LookSpec,
        voiceNorm: Double,
        effSigh: Double,
    ) {
        val fs = sampleRateHz
        val prof = DspTuning.L3_ModeIsolation.forMode(calMode)
        val l1 = DspTuning.L1_FloorAndVocal
        val isV66 = prof.isV66
        val isNextOrCustom = prof.isNextOrCustom
        configuredIsNextOrCustom = isNextOrCustom

        val voiceChestSpanDb = chestSpanDb(voiceNorm, isV66)
        val baseChestGainDb = (prof.chestStaticRatio * voiceChestSpanDb + look.chestExtraDb)
            .coerceIn(-2.0, 6.4)
        val tgtV66ClarityDb = if (isNextOrCustom) {
            (1.35 + 0.65 * voiceNorm + look.v66ClarityExtraDb * 0.40).coerceIn(-1.5, l1.CLARITY_MAX_DB_NEXT)
        } else {
            0.0
        }
        val tgtPresenceDb = if (isNextOrCustom) {
            ((1.90 + 1.02 * voiceNorm) * prof.presenceScale + look.presExtraDb * 0.45)
                .coerceIn(-2.0, l1.PRESENCE_MAX_DB_NEXT)
        } else {
            ((1.8 + 3.2 * voiceNorm) * prof.presenceScale + look.presExtraDb)
                .coerceIn(-2.0, 7.8)
        }
        val tgtBreathDb = ((0.5 + 1.2 * voiceNorm) * effSigh * prof.breathModeScale + look.breathExtraDb)
            .coerceIn(-2.5, 4.4)
        val tgtHarshCutDb = look.harshCutDb
        // Keep LookSpec.NEUTRAL frozen at 4600 Hz for V66/CURRENT; lift NEUTRAL/AUTO air to silky 6300 Hz on Next/Custom.
        val tgtAirFreqHz = if (isNextOrCustom && look === LookSpec.NEUTRAL) 6300.0 else look.airFreqHz

        val v66ClarityDb = if (curV66ClarityDb.isNaN()) tgtV66ClarityDb else curV66ClarityDb + (tgtV66ClarityDb - curV66ClarityDb).coerceIn(-0.5, 0.5)
        val presenceGainDb = if (curPresenceDb.isNaN()) tgtPresenceDb else curPresenceDb + (tgtPresenceDb - curPresenceDb).coerceIn(-0.5, 0.5)
        val breathGainDb = if (curBreathDb.isNaN()) tgtBreathDb else curBreathDb + (tgtBreathDb - curBreathDb).coerceIn(-0.5, 0.5)
        val harshCutDb = if (curHarshCutDb.isNaN()) tgtHarshCutDb else curHarshCutDb + (tgtHarshCutDb - curHarshCutDb).coerceIn(-0.5, 0.5)
        val airFreqHz = if (lastAirFreqHz.isNaN()) tgtAirFreqHz else lastAirFreqHz + (tgtAirFreqHz - lastAirFreqHz).coerceIn(-250.0, 250.0)

        curV66ClarityDb = v66ClarityDb
        curPresenceDb = presenceGainDb
        curBreathDb = breathGainDb
        curHarshCutDb = harshCutDb
        lastAirFreqHz = airFreqHz
        hasPendingSlew = abs(v66ClarityDb - tgtV66ClarityDb) > 1e-4 ||
            abs(presenceGainDb - tgtPresenceDb) > 1e-4 ||
            abs(breathGainDb - tgtBreathDb) > 1e-4 ||
            abs(harshCutDb - tgtHarshCutDb) > 1e-4 ||
            abs(airFreqHz - tgtAirFreqHz) > 1.0

        val chestApplied = if (lastAppliedChestBoostDb.isNaN()) baseChestGainDb else lastAppliedChestBoostDb + (baseChestGainDb - lastAppliedChestBoostDb).coerceIn(-0.5, 0.5)
        val warmthApplied = if (lastAppliedWarmthBoostDb.isNaN()) look.warmthExtraDb else lastAppliedWarmthBoostDb + (look.warmthExtraDb - lastAppliedWarmthBoostDb).coerceIn(-0.5, 0.5)
        if (isNextOrCustom) {
            midVoiceChest.setPeakingAnalogMatched(fs, l1.CHEST_HZ_NEXT, l1.CHEST_Q_NEXT, chestApplied)
            midVoiceWarmth.setPeakingAnalogMatched(fs, l1.WARMTH_HZ, l1.WARMTH_Q_NEXT, warmthApplied)
            midV66Clarity.setPeakingAnalogMatched(fs, l1.V66_CLARITY_HZ, l1.V66_CLARITY_Q, v66ClarityDb)
            midVoicePresence.setPeakingAnalogMatched(fs, l1.PRESENCE_HZ, l1.PRESENCE_Q, presenceGainDb)
            if (abs(lastAppliedCharPresDb) < 1e-4) {
                midCharPresence.setPeakingAnalogMatched(fs, l1.CHAR_PRESENCE_HZ, l1.CHAR_PRESENCE_Q, 0.0)
            }
            midBreathAir.setHighShelfAnalogMatched(fs, airFreqHz, breathGainDb)
            midEmoHarshGuard.setPeakingAnalogMatched(fs, l1.HARSH_GUARD_HZ, l1.HARSH_GUARD_Q, harshCutDb)
        } else {
            midVoiceChest.setPeaking(fs, l1.CHEST_HZ, l1.CHEST_Q, chestApplied)
            midVoiceWarmth.setPeaking(fs, l1.WARMTH_HZ, l1.WARMTH_Q, warmthApplied)
            midV66Clarity.setPeaking(fs, l1.V66_CLARITY_HZ, l1.V66_CLARITY_Q, v66ClarityDb)
            midVoicePresence.setPeaking(fs, l1.PRESENCE_HZ, l1.PRESENCE_Q, presenceGainDb)
            if (abs(lastAppliedCharPresDb) < 1e-4) {
                midCharPresence.setPeaking(fs, l1.CHAR_PRESENCE_HZ, l1.CHAR_PRESENCE_Q, 0.0)
            }
            midBreathAir.setHighShelf(fs, airFreqHz, breathGainDb)
            midEmoHarshGuard.setPeaking(fs, l1.HARSH_GUARD_HZ, l1.HARSH_GUARD_Q, harshCutDb)
        }
        lastAppliedChestBoostDb = chestApplied
        lastAppliedWarmthBoostDb = warmthApplied
    }

    companion object {
        /** Single source of truth for the 175 Hz vocal chest span (shared by static filter init and /64 control rate). */
        fun chestSpanDb(voiceNorm: Double, isV66: Boolean): Double {
            val prof = if (isV66) DspTuning.L3_ModeIsolation.V66 else DspTuning.L3_ModeIsolation.NEXT
            return (1.0 + 2.0 * voiceNorm) * prof.chestBodyScale * prof.chestExtraScale
        }
    }

    override fun process(frame: DspFrame) {
        val mid = frame.mid
        val absSide = abs(sideVocalRefHp.process(frame.side))

        // [LOOP 1] Sub-immune vocal detection: compare >220 Hz Mid vs >220 Hz Side (never sub-bass!)
        val l1 = DspTuning.L1_FloorAndVocal
        val midVocalBand = midVocalRefHp.process(mid)
        val discreteCenterCue = if (frame.isNextOrCustom && frame.hasDiscreteMultichannel) abs(frame.fc) * 0.65 else 0.0
        val absMidVoc = abs(midVocalBand) + discreteCenterCue
        val instCenterPurity = if (absMidVoc + absSide > 1e-5) {
            (absMidVoc / (absMidVoc + l1.CENTER_PURITY_SIDE_WEIGHT * absSide)).coerceIn(0.0, 1.0)
        } else {
            0.0
        }
        val envAlpha = if (frame.stftSpeakerChange > 0.35) fastSpeakerAlpha else speechAlpha
        centerPurityEnv += envAlpha * (instCenterPurity - centerPurityEnv)

        val speechSig = midSpeechBand.process(midVocalBand)
        midEnvSlow += envAlpha * (absMidVoc - midEnvSlow)
        speechEnv += envAlpha * (abs(speechSig) + discreteCenterCue * 0.35 - speechEnv)

        val speechProb = (((speechEnv / (midEnvSlow + 1e-4)) - l1.SPEECH_RATIO_FLOOR) * l1.SPEECH_RATIO_SLOPE).coerceIn(0.0, 1.0)
        val speechFloor = ((speechEnv - l1.SPEECH_LEVEL_FLOOR) / l1.SPEECH_LEVEL_SPAN).coerceIn(0.0, 1.0)
        val centerGate = if (frame.isNextOrCustom) {
            ((centerPurityEnv - l1.OFFCENTER_PURITY_FLOOR_NEXT) / l1.OFFCENTER_PURITY_SPAN_NEXT).coerceIn(0.0, 1.0)
        } else {
            ((centerPurityEnv - l1.CENTER_PURITY_FLOOR) / l1.CENTER_PURITY_SPAN).coerceIn(0.0, 1.0)
        }
        val rawTimeVocGate = (speechProb * centerGate * speechFloor).coerceIn(0.0, 1.0)

        val effNextOrCustom = frame.isNextOrCustom && configuredIsNextOrCustom
        // In Next/Custom, validate voice against STFT harmonicity & inter-channel coherence
        // with smooth asymmetric hold (25 ms atk / 180 ms rel) so +/-35% off-center or dynamic voices never dip unexpectedly.
        val vocGate = if (effNextOrCustom) {
            val harmWeight = l1.HARM_WEIGHT_BASE + l1.HARM_WEIGHT_SPAN * smoothStep(0.14, 0.42, frame.stftHarmonicity)
            val cohWeight = l1.COH_WEIGHT_BASE_NEXT + l1.COH_WEIGHT_SPAN_NEXT * smoothStep(0.24, 0.62, frame.stftCoherence)
            val validatedTimeGate = rawTimeVocGate * harmWeight * cohWeight
            val discreteFloor = if (frame.hasDiscreteMultichannel) {
                smoothStep(0.008, 0.045, discreteCenterCue) * speechProb * 0.85
            } else {
                0.0
            }
            // [LOOP 10] Neural 4-Stem Pure Voice protection (battle-immune centered voice anchor, 0 leak on anti-phase music/SFX)
            val l10 = DspTuning.L10_Neural4Stem
            val neuralVocValid = centerGate * smoothStep(0.35, 0.72, frame.stftCoherence) * smoothStep(0.14, 0.42, frame.stftHarmonicity)
            val neuralVocPresEdge = smoothStep(0.0, 0.45, frame.stemVoicePres - 0.50 * frame.stemSfxCrack)
            val neuralVocBattle = frame.stemVoice * smoothStep(0.10, 0.45, frame.stemSfx) * (0.65 + 0.35 * neuralVocPresEdge)
            val neuralVocFloor = ((frame.stemVoice * (0.60 * frame.stemVoiceMaskMid + 0.40 * frame.stemVoicePres) * 0.80 + l10.VOICE_BATTLE_PROTECT_BOOST * neuralVocBattle) * neuralVocValid)
                .coerceIn(0.0, 1.0)
            // Protect centered syllabic speech underscored by wide stereo strings (0 leak on anti-phase music or steady tones)
            val stftSyllFloor = 0.45 + 0.38 *
                smoothStep(0.14, 0.35, frame.stftSyllabicMod) *
                smoothStep(0.45, 0.75, frame.stftCoherence)
            val instVocGate = max(
                max(max(validatedTimeGate, discreteFloor), neuralVocFloor),
                l1.STFT_GATE_FUSE_WEIGHT * frame.stftVocGate * max(stftSyllFloor, centerGate),
            ).coerceIn(0.0, 1.0)
            vocGateTrack += (if (instVocGate > vocGateTrack) vocGateAtk else vocGateRel) * (instVocGate - vocGateTrack)
            vocGateTrack
        } else {
            vocGateTrack = rawTimeVocGate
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

        // Slow 2.5 s narrative scene arc (Next/Custom only; 0.0 on V66/CURRENT):
        // smoothly distinguishes intimate dialogue from orchestral/action crescendo without pumping.
        if (effNextOrCustom) {
            val sceneInst = absMidVoc + absSide
            sceneEnergyFast += sceneFastAlpha * (sceneInst - sceneEnergyFast)
            sceneEnergySlow += sceneArcAlpha * (sceneInst - sceneEnergySlow)
            val instIntimacy = vocGate *
                smoothStep(0.002, 0.015, midEnvSlow) *
                (1.0 - smoothStep(0.055, 0.16, midEnvSlow)) *
                (1.0 - smoothStep(0.18, 0.45, 1.0 - centerPurityEnv))
            val crescDlgBlock = vocGate * (1.0 - 0.85 * frame.musicPureScore)
            val instCresc = smoothStep(1.12, 1.55, sceneEnergyFast / (sceneEnergySlow + 0.006)) *
                smoothStep(0.015, 0.075, sceneEnergyFast) *
                (1.0 - 0.75 * crescDlgBlock)
            sceneIntimacy += sceneArcAlpha * (instIntimacy - sceneIntimacy)
            sceneCrescendo += sceneArcAlpha * (instCresc - sceneCrescendo)
            frame.sceneIntimacy = sceneIntimacy
            frame.sceneCrescendo = sceneCrescendo
        } else {
            sceneEnergySlow *= 0.995
            sceneEnergyFast *= 0.995
            sceneIntimacy *= 0.995
            sceneCrescendo *= 0.995
            frame.sceneIntimacy = 0.0
            frame.sceneCrescendo = 0.0
        }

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

        // Soft dynamic 3.35 kHz vocal tension guard (Next/Custom only; 0 dB on calm speech & V66/CURRENT,
        // eased under EMOTION's static -4.9 dB cut to respect Arbitrage #5 cumulative fatigue ceiling).
        if (effNextOrCustom) {
            val tensSig = midTensionGuard.process(midOut)
            val absTens = abs(tensSig)
            tensionEnv += (if (absTens > tensionEnv) tensionAtk else tensionRel) * (absTens - tensionEnv)
            val emoEase = 1.0 - 0.65 * (abs(frame.look.harshCutDb) / 4.9).coerceIn(0.0, 1.0)
            val tensTgt = l1.TENSION_GUARD_MAX_CUT * emoEase * smoothStep(0.068, 0.145, tensionEnv) * smoothStep(0.15, 0.45, vocGate)
            tensionDuckSm += (if (tensTgt > tensionDuckSm) tensionAtk else tensionRel) * (tensTgt - tensionDuckSm)
            if (tensionDuckSm > 1e-4) midOut -= tensionDuckSm * tensSig
        } else {
            tensionEnv *= 0.98
            tensionDuckSm *= 0.98
        }

        // Aura Next/Custom speakers-only vocal realism (0-diff bypass on headphones & reference modes):
        // 1) Level-invariant even-order triode micro-grain (245 Hz BP isolated from 1 kHz -> 0.00% 1 kHz THD; 0.0 on Heritage & HP per contract)
        // 2) Surgical 6.7 kHz vocal de-esser (0.38 ratio threshold, 32 ms fast release preserves post-consonant breath)
        // 3) Intimate 7.5-11.5 kHz breath air lift ducked smoothly during sibilance
        if (effNextOrCustom && !frame.isExternalEffective) {
            val nsVoicePure = frame.stemVoice * (1.0 - 0.85 * frame.stemMusic)
            val gMixBase = if (frame.heritageActive) {
                max(l1.GRAIN_MIX_HERITAGE, 0.018 * smoothStep(0.22, 0.58, nsVoicePure))
            } else {
                l1.GRAIN_MIX
            }
            val grainAdd = if (gMixBase > 1e-5) {
                val grainSig = midGrainBp.process(mid)
                val absG = abs(grainSig)
                grainEnv += (if (absG > grainEnv) grainAtk else grainRel) * (absG - grainEnv)
                val uGrain = (grainSig / (grainEnv + 1e-4)).coerceIn(-2.0, 2.0)
                // Homogeneous degree-1 harmonic: preserves 100% of whisper-to-shout theater dynamics
                val evenGrain = midGrainDcHp.process((uGrain * uGrain - 0.5) * 0.5 * grainEnv)
                // Strict rejection of pure 1 kHz sine (|H_245(1kHz)| ~= 0.23 < 0.34) while giving full warmth on real 150-450 Hz voices
                val lowMidPresence = smoothStep(0.34, 0.56, grainEnv / (midEnvSlow + 0.004))
                val grainFloor = smoothStep(0.0012, 0.0045, grainEnv) * lowMidPresence
                val grainDynScale = l1.GRAIN_WHISPER_SCALE -
                    (l1.GRAIN_WHISPER_SCALE - l1.GRAIN_SHOUT_SCALE) *
                    smoothStep(l1.GRAIN_ENV_LO, l1.GRAIN_ENV_HI, grainEnv)
                val grainGate = max(vocGate, 0.38 * frame.musicPureScore)
                val intVocWarmMul = 1.0 + 0.55 * smoothStep(0.22, 0.60, nsVoicePure) *
                    (1.0 - smoothStep(0.08, 0.24, midEnvSlow)) * (1.0 - 0.70 * (sibDuckSm / l1.SIB_DUCK_MAX).coerceIn(0.0, 1.0))
                gMixBase * intVocWarmMul * grainDynScale * grainGate * grainFloor * evenGrain
            } else {
                grainEnv *= 0.98
                0.0
            }

            val sibSig = midSibBand.process(midOut)
            val absSib = abs(sibSig)
            sibEnv += (if (absSib > sibEnv) sibAtk else sibRelNext) * (absSib - sibEnv)
            val sibRatio = sibEnv / (midEnvSlow + 0.004)
            val sibGate = smoothStep(l1.SIB_RATIO_LO_NEXT, l1.SIB_RATIO_HI_NEXT, sibRatio) * smoothStep(0.003, 0.014, sibEnv) * vocGate
            val sibTgt = l1.SIB_DUCK_MAX * sibGate
            sibDuckSm += (if (sibTgt > sibDuckSm) sibAtk else sibRelNext) * (sibTgt - sibDuckSm)

            val breathSig = midIntimateBreathBand.process(midOut)
            val tensionSafe = 1.0 - (tensionDuckSm / (l1.TENSION_GUARD_MAX_CUT + 1e-6)).coerceIn(0.0, 1.0) * 0.70
            val airBridgeSyll = smoothStep(0.06, 0.22, frame.stftSyllabicMod) * (1.0 - 0.85 * frame.musicPureScore) * frame.quietFloorGate
            val airBridgeMix = (10.0.pow(l1.VOC_NAT_AIR_MAX_DB / 20.0) - 1.0) * 0.42 * airBridgeSyll
            val fmAirAdd = 0.055 * frame.fmContour * (1.0 - 0.78 * smoothStep(0.38, 0.78, midEnvSlow))
            val intimateBreath = (l1.INTIMATE_BREATH_MIX + airBridgeMix + fmAirAdd) * vocGate * (1.0 - 0.85 * sibGate) * tensionSafe * breathSig

            midOut = midOut + grainAdd - (sibDuckSm * sibSig) + intimateBreath
        } else {
            grainEnv *= 0.98
            sibEnv *= 0.98
            sibDuckSm *= 0.98
        }

        // [BOOST+ Piste 3 & Piste 4] Subtle level-homogeneous analog tape/console H2 luster on orchestral body (120-400 Hz,
        // strictly 0 on pure sines/mono vocal/headphones/Heritage) & acoustic/consonant micro-attack preserver (1.2-6 kHz)
        // + Adaptive vocal morphology tilt (baryton vs thin voice; 0.0 dB on V66/CURRENT)
        if (effNextOrCustom) {
            val absMorphLo = abs(vocMorphLoBp.process(mid))
            val absMorphMid = abs(vocMorphMidBp.process(mid))
            vocLoEnv += (if (absMorphLo > vocLoEnv) grainAtk else grainRel) * (absMorphLo - vocLoEnv)
            vocMidRefEnv += (if (absMorphMid > vocMidRefEnv) grainAtk else grainRel) * (absMorphMid - vocMidRefEnv)
            val loRatio = vocLoEnv / (vocMidRefEnv + 0.004)
            val baritoneScale = if (frame.calMode == AuraCalMode.CUSTOM && !frame.isExternalEffective) {
                1.0 + 0.35 * l1.VOC_NAT_LOW_CUT_MAX
            } else {
                1.0
            }
            val baritoneCut = l1.VOC_MORPH_BARITONE_CUT_DB * baritoneScale * smoothStep(0.78, 1.35, loRatio)
            val thinLift = l1.VOC_MORPH_THIN_LIFT_DB * (1.0 - smoothStep(0.24, 0.44, loRatio)) * smoothStep(0.002, 0.012, vocMidRefEnv)
            vocMorphChestDeltaDb = (thinLift - baritoneCut) * vocGate * (1.0 - 0.85 * frame.musicPureScore)

            val orchSig = orchGrainBp.process(mid)
            val absOrch = abs(orchSig)
            val absRawSide = abs(frame.side)
            orchGrainEnv += (if (absOrch > orchGrainEnv) grainAtk else grainRel) * (absOrch - orchGrainEnv)
            orchSideEnv += (if (absRawSide > orchSideEnv) grainAtk else grainRel) * (absRawSide - orchSideEnv)
            val neuralMusicPure = frame.stemMusic * (1.0 - 0.85 * frame.stemVoice)
            val orchMix = when {
                frame.isExternalEffective -> l1.ORCH_GRAIN_MIX_HP
                frame.heritageActive -> max(l1.ORCH_GRAIN_MIX_HERITAGE, 0.024 * smoothStep(0.25, 0.60, neuralMusicPure))
                else -> l1.ORCH_GRAIN_MIX
            }
            val effOrchDrive = max(
                frame.stftOrchComplex,
                if (!frame.isExternalEffective) {
                    0.72 * neuralMusicPure * smoothStep(0.0015, 0.0060, orchSideEnv) *
                        smoothStep(0.18, 0.45, orchGrainEnv / (midEnvSlow + 0.004))
                } else {
                    0.0
                },
            )
            if (orchMix > 0.0 && effOrchDrive > 1e-3 && orchGrainEnv > 1e-4) {
                val uOrch = (orchSig / (orchGrainEnv + 1e-6)).coerceIn(-2.0, 2.0)
                val evOrch = orchGrainDcHp.process((uOrch * uOrch - 0.5) * 0.5 * orchGrainEnv)
                val orchSideG = smoothStep(0.0004, 0.0040, orchSideEnv)
                val effMusicForGrain = max(frame.musicPureScore, neuralMusicPure)
                val orchDlgBlock = vocGate * (1.0 - 0.85 * effMusicForGrain)
                val orchNotDlg = 1.0 - smoothStep(0.22, 0.58, orchDlgBlock)
                val orchFloor = smoothStep(0.0012, 0.0045, orchGrainEnv) * frame.quietFloorGate
                val neuralGrainFree = 1.0 + (DspTuning.L10_Neural4Stem.MUSIC_GRAIN_FREE_BOOST + 0.42 * (1.0 - smoothStep(0.30, 0.70, midEnvSlow))) *
                    neuralMusicPure * max(frame.stemMusicMaskFull, 0.65)
                midOut += orchMix * neuralGrainFree * effOrchDrive * orchSideG * orchNotDlg * orchFloor * evOrch
            } else {
                orchGrainDcHp.process(0.0)
            }

            val attSig = microAttBp.process(midOut)
            val absAtt = abs(attSig)
            microAttFast += (if (absAtt > microAttFast) microAttFastAtk else microAttFastRel) * (absAtt - microAttFast)
            microAttSlow += microAttSlowA * (absAtt - microAttSlow)
            val attRatio = ((microAttFast / (max(microAttSlow, 0.0025) + 0.0015) - 1.48) / 1.55).coerceIn(0.0, 1.0)
            val attQuietG = max(frame.quietFloorGate, smoothStep(l1.QUIET_FLOOR_LO_LIN, l1.QUIET_FLOOR_HI_LIN, microAttFast))
            val sibGateNorm = (sibDuckSm / l1.SIB_DUCK_MAX).coerceIn(0.0, 1.0)
            val attGuard = attQuietG * frame.riserVeto *
                (1.0 - 0.85 * sibGateNorm) *
                (1.0 - smoothStep(0.18, 0.40, midEnvSlow))
            val attBandPres = smoothStep(0.12, 0.30, microAttFast / (midEnvSlow + 0.004))
            val attTrig = attRatio * smoothStep(0.0018, 0.010, microAttFast) * attBandPres * attGuard
            microAttEnv = if (attTrig > microAttEnv) attTrig else microAttEnv * microAttDec
            lastMicroAttEnv = microAttEnv
            if (microAttEnv > 1e-4) {
                val vocConsBoost = if (vocGate > 0.25 && frame.inCrestDbLive < 15.0) {
                    1.0 + 0.25 * vocGate * (1.0 - sibGateNorm) * (1.0 - smoothStep(13.0, 16.0, frame.inCrestDbLive))
                } else {
                    1.0
                }
                val sfxCrackMul = 1.0 + 0.48 * smoothStep(0.20, 0.60, max(frame.stemSfx, frame.stemSfxSimult)) *
                    (1.0 - 0.70 * frame.stemVoice * (1.0 - 0.85 * frame.stemSfx))
                val effMicroGain = (l1.MICRO_ATT_MAX_GAIN * microAttEnv * vocConsBoost * sfxCrackMul)
                    .coerceAtMost(l1.MICRO_ATT_MAX_GAIN * 1.45)
                midOut += effMicroGain * attSig
            }

            // [LOOP 10 v2] Bounded 225 Hz Mid overlap anti-mud (0 on solo voice) & 1.65 kHz spoken voice de-masker (0 >=2.8 kHz)
            val l10 = DspTuning.L10_Neural4Stem
            val vRemix = frame.neuralVoiceRemix.coerceIn(0.0, 1.5)
            val midMudSig = neuralMidAntiMud.process(midOut)
            val dmSig = neuralVoiceDemask.process(midOut)
            if (vRemix > 1e-3) {
                val maskReal = smoothStep(0.14, 0.56, frame.barkSideDuckAvg)
                val ovThr = smoothStep(0.18, 0.50, frame.stemLowOverlap) * (0.18 + 0.82 * maskReal)
                val soloVoiceKeep = 1.0 - 0.80 * (frame.stemVoice * (1.0 - 0.70 * frame.stemMusic))
                val midMudCut = (l10.ANTI_MUD_MID_CUT_MAX * ovThr * vRemix * soloVoiceKeep)
                    .coerceAtMost(0.12)
                if (midMudCut > 1e-4) {
                    midOut -= midMudCut * midMudSig
                }
                val nsSpeechBackup = 0.72 * frame.stemVoice * (1.0 - 0.80 * frame.musicPureScore)
                val spokenGate = max(smoothStep(0.06, 0.22, frame.stftSyllabicMod), nsSpeechBackup) *
                    (1.0 - 0.85 * frame.musicPureScore) *
                    frame.quietFloorGate
                val tensionSafe = 1.0 - 0.85 * (tensionDuckSm / l1.TENSION_GUARD_MAX_CUT).coerceIn(0.0, 1.0)
                val dmGain = (l10.VOICE_DEMASK_MAX_GAIN * frame.stemVoiceMasking * vRemix * (0.20 + 0.80 * maskReal) * spokenGate * tensionSafe)
                    .coerceAtMost(0.28)
                if (dmGain > 1e-4) {
                    midOut += dmGain * dmSig
                }
            }
        } else {
            vocLoEnv *= 0.98
            vocMidRefEnv *= 0.98
            vocMorphChestDeltaDb = 0.0
            orchGrainEnv *= 0.98
            orchSideEnv *= 0.98
            microAttFast *= 0.98
            microAttSlow *= 0.98
            microAttEnv *= 0.96
            lastMicroAttEnv = 0.0
        }

        // Speech-gated adaptive vocal level lift ("Caractère Voix", all modes, 0 dB at neutral 1.00 & 0 dB on wide stereo)
        val targetCharGain = if (abs(frame.vBassDelta) > 1e-4 && vocGate > 1e-4) {
            val charLvlDb = if (frame.vBassDelta > 0.0) {
                val quietBoost = 1.0 + 0.45 * (1.0 - smoothStep(0.035, 0.16, midEnvSlow))
                val peakTaper = 1.0 - 0.52 * smoothStep(0.18, 0.42, midEnvSlow)
                (l1.CHAR_LEVEL_POS_SLOPE_DB * frame.vBassDelta * vocGate * quietBoost * peakTaper)
                    .coerceIn(0.0, l1.CHAR_LEVEL_POS_MAX_DB)
            } else {
                (l1.CHAR_LEVEL_NEG_SLOPE_DB * frame.vBassDelta * vocGate)
                    .coerceIn(l1.CHAR_LEVEL_NEG_MIN_DB, 0.0)
            }
            10.0.pow(charLvlDb / 20.0)
        } else {
            1.0
        }
        val activeCharAlpha = if (frame.isNextOrCustom) charLevelAlphaNext else charLevelAlpha
        charLevelGainSm += activeCharAlpha * (targetCharGain - charLevelGainSm)

        // Syllabic-speech-gated Soft-Voice Consistency Lift (Next/Custom only; strictly 0.0 dB on V66/CURRENT,
        // silence, unmodulated pure tones, pure music, risers, and loud dialogue)
        if (effNextOrCustom) {
            val sceneAbs = max(absMidVoc, absSide)
            if (sceneAbs > 0.003) {
                macroSceneEnv += (if (sceneAbs > macroSceneEnv) macroEnvAtk else macroEnvRel) * (sceneAbs - macroSceneEnv)
            }
            phraseVocEnv += (if (absMidVoc > phraseVocEnv) phraseEnvAtk else phraseEnvRel) * (absMidVoc - phraseVocEnv)
            val softVocGate = smoothStep(0.18, 0.52, vocGate) *
                smoothStep(0.08, 0.28, frame.stftSyllabicMod) *
                frame.quietFloorGate *
                (1.0 - 0.85 * frame.musicPureScore) *
                frame.riserVeto *
                (if (frame.isImpact) 0.25 else 1.0)
            val absSoftNeed = 1.0 - smoothStep(l1.SOFT_VOC_ENV_LO, l1.SOFT_VOC_ENV_HI, midEnvSlow)
            val relSoftNeed = smoothStep(1.50, 3.00, macroSceneEnv / (phraseVocEnv + 1e-4)) *
                (1.0 - smoothStep(0.075, 0.145, phraseVocEnv))
            val softVocNeed = max(absSoftNeed, relSoftNeed) *
                (1.0 - smoothStep(0.085, 0.155, phraseVocEnv)) *
                (1.0 - 0.70 * smoothStep(13.0, 17.5, frame.inCrestDbLive))
            val softVocTgtDb = (l1.SOFT_VOC_LIFT_MAX_DB * softVocGate * softVocNeed)
                .coerceIn(0.0, l1.SOFT_VOC_LIFT_MAX_DB)
            val softAlpha = when {
                softVocTgtDb <= softVocLiftDbSm -> softVocRel
                frame.stftSpeakerChange > 0.35 -> softVocFastAtk
                else -> softVocAtk
            }
            softVocLiftDbSm += softAlpha * (softVocTgtDb - softVocLiftDbSm)
            softVocLiftGainSm = if (softVocLiftDbSm > 1e-4) 10.0.pow(softVocLiftDbSm / 20.0) else 1.0
            frame.softVocLiftDb = softVocLiftDbSm
        } else {
            macroSceneEnv *= 0.99
            phraseVocEnv *= 0.99
            softVocLiftDbSm = 0.0
            softVocLiftGainSm = 1.0
            frame.softVocLiftDb = 0.0
        }
        frame.midOut = midOut * frame.midGainSm * charLevelGainSm * softVocLiftGainSm
    }

    /** Control-rate (/64) dynamic gating for 188/175 Hz chest, 330 Hz warmth & 2050 Hz gentle presence across all modes. */
    fun updateControlRate(frame: DspFrame) {
        val l1 = DspTuning.L1_FloorAndVocal
        val l8 = DspTuning.L8_StreamAdapt
        val neuralMusicPure = if (frame.isNextOrCustom) frame.stemMusic * (1.0 - 0.85 * frame.stemVoice) else 0.0
        val effMusicScore = max(frame.musicPureScore, 0.75 * neuralMusicPure)
        val musicChestLinearity = if (frame.isNextOrCustom) (1.0 - 0.35 * effMusicScore * (1.0 - frame.vocGateSmooth)) else 1.0
        val chestVoicePortion = if (frame.isNextOrCustom) {
            frame.voiceChestSpanDb * (0.26 + 0.74 * frame.vocGateSmooth) * musicChestLinearity
        } else {
            frame.voiceChestSpanDb
        }
        val morphDeltaDb = if (frame.isNextOrCustom) vocMorphChestDeltaDb else 0.0
        val fmChestDb = if (frame.isNextOrCustom && !frame.isExternalEffective && vocMorphChestDeltaDb >= -0.15) {
            0.48 * frame.fmContour * frame.vocGateSmooth * (1.0 - 0.85 * frame.musicPureScore) *
                (1.0 - 0.78 * smoothStep(0.38, 0.78, midEnvSlow))
        } else {
            0.0
        }
        val chestDb = (chestVoicePortion + frame.look.chestExtraDb + frame.vBassDelta * l1.CHAR_CHEST_SLOPE_DB * frame.vocGateSmooth + morphDeltaDb + fmChestDb)
            .coerceIn(-3.0, 7.8)
        val natWarmSpkDb = if (frame.isNextOrCustom && !frame.isExternalEffective) {
            val baseWarm = when {
                frame.calMode == AuraCalMode.CUSTOM -> l1.VOC_NAT_WARM_CUST_DB
                frame.heritageActive -> l1.VOC_NAT_WARM_HER_DB
                else -> 0.0
            }
            baseWarm * frame.vocGateSmooth * smoothStep(0.08, 0.24, frame.stftSyllabicMod) *
                (1.0 - 0.85 * frame.musicPureScore) * frame.quietFloorGate
        } else {
            0.0
        }
        val warmthDb = (frame.look.warmthExtraDb + frame.vBassDelta * l1.CHAR_WARMTH_SLOPE_DB * frame.vocGateSmooth + natWarmSpkDb)
            .coerceIn(-2.5, 6.2)
        val sfVoiceBoostDb = if (frame.isNextOrCustom) {
            val spokenUnderscoreKeep = 1.0 - 0.70 * smoothStep(0.15, 0.40, frame.stftSyllabicMod)
            l8.VOC_LIFT_MAX_DB * frame.sfVoiceLift * frame.vocGateSmooth * (1.0 - 0.75 * frame.musicPureScore * spokenUnderscoreKeep)
        } else {
            0.0
        }
        val softVocPresDb = if (frame.isNextOrCustom && softVocLiftDbSm > 1e-4) {
            l1.SOFT_VOC_PRES_MAX_DB * (softVocLiftDbSm / l1.SOFT_VOC_LIFT_MAX_DB)
        } else {
            0.0
        }
        val rawCharPresDb = (frame.vBassDelta * l1.CHAR_PRES_SLOPE_DB * frame.vocGateSmooth + sfVoiceBoostDb + softVocPresDb)
            .coerceIn(-1.8, 2.8)
        val charPresDb = if (frame.isNextOrCustom && rawCharPresDb > 0.0) {
            val baseUpperMidDb = (if (curV66ClarityDb.isNaN()) 0.0 else curV66ClarityDb).coerceAtLeast(0.0) +
                (if (curPresenceDb.isNaN()) 0.0 else curPresenceDb).coerceAtLeast(0.0)
            val remHeadroomDb = (6.2 - baseUpperMidDb).coerceAtLeast(0.0)
            rawCharPresDb.coerceAtMost(remHeadroomDb)
        } else {
            rawCharPresDb
        }
        val activeChestHz = if (frame.isNextOrCustom) l1.CHEST_HZ_NEXT else l1.CHEST_HZ
        val activeChestQ = if (frame.isNextOrCustom) l1.CHEST_Q_NEXT else l1.CHEST_Q
        val activeWarmthQ = if (frame.isNextOrCustom) l1.WARMTH_Q_NEXT else l1.WARMTH_Q
        if (lastAppliedChestBoostDb.isNaN() || abs(chestDb - lastAppliedChestBoostDb) > 0.05) {
            if (frame.isNextOrCustom) {
                midVoiceChest.setPeakingAnalogMatched(sampleRateHz, activeChestHz, activeChestQ, chestDb)
            } else {
                midVoiceChest.setPeaking(sampleRateHz, activeChestHz, activeChestQ, chestDb)
            }
            lastAppliedChestBoostDb = chestDb
        }
        if (lastAppliedWarmthBoostDb.isNaN() || abs(warmthDb - lastAppliedWarmthBoostDb) > 0.05) {
            if (frame.isNextOrCustom) {
                midVoiceWarmth.setPeakingAnalogMatched(sampleRateHz, l1.WARMTH_HZ, activeWarmthQ, warmthDb)
            } else {
                midVoiceWarmth.setPeaking(sampleRateHz, l1.WARMTH_HZ, activeWarmthQ, warmthDb)
            }
            lastAppliedWarmthBoostDb = warmthDb
        }
        if (abs(charPresDb - lastAppliedCharPresDb) > 0.04) {
            if (frame.isNextOrCustom) {
                midCharPresence.setPeakingAnalogMatched(sampleRateHz, l1.CHAR_PRESENCE_HZ, l1.CHAR_PRESENCE_Q, charPresDb)
            } else {
                midCharPresence.setPeaking(sampleRateHz, l1.CHAR_PRESENCE_HZ, l1.CHAR_PRESENCE_Q, charPresDb)
            }
            lastAppliedCharPresDb = charPresDb
        }
    }
}
