package com.example.player.dsp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Automated Cross-Engine Constants Parity Test (`DspTuning.kt` <-> `app/src/main/assets/aura/dsp-constants.json`).
 *
 * Guarantees that shared DSP invariants across L1..L10 never silently drift between the
 * Kotlin Native engine and the WebView AudioWorklet. Intentional hardware calibration deltas
 * are explicitly asserted and documented below.
 */
class DspConstantsParityTest {

    private fun loadConstantsText(): String {
        val candidates = listOf(
            File("src/main/assets/aura/dsp-constants.json"),
            File("app/src/main/assets/aura/dsp-constants.json"),
        )
        val file = candidates.firstOrNull { it.isFile }
            ?: error("Unable to locate dsp-constants.json from cwd=${File(".").absolutePath}")
        return file.readText()
    }

    private fun extractSection(json: String, sectionName: String): String {
        val anchor = "\"$sectionName\""
        val start = json.indexOf(anchor)
        require(start >= 0) { "Section $sectionName not found in dsp-constants.json" }
        val braceOpen = json.indexOf('{', start)
        require(braceOpen >= 0) { "Opening brace missing for $sectionName" }
        var depth = 0
        for (i in braceOpen until json.length) {
            when (json[i]) {
                '{' -> depth++
                '}' -> {
                    depth--
                    if (depth == 0) return json.substring(braceOpen, i + 1)
                }
            }
        }
        error("Unclosed section $sectionName")
    }

    private fun jsonDouble(section: String, key: String): Double {
        val regex = Regex("\"$key\"\\s*:\\s*(-?[0-9]+(?:\\.[0-9]+)?(?:[eE][+-]?[0-9]+)?)")
        val match = regex.find(section)
            ?: error("Key '$key' not found in section:\n$section")
        return match.groupValues[1].toDouble()
    }

    @Test
    fun sharedConstantsMatchBetweenKotlinAndJsonAcrossAllLoops() {
        val json = loadConstantsText()
        val eps = 1e-6

        // L1: Floor & Vocal
        val sL1 = extractSection(json, "L1_floorAndVocal")
        val l1 = DspTuning.L1_FloorAndVocal
        assertEquals(jsonDouble(sL1, "speechHpfHz"), l1.SPEECH_HPF_HZ, eps)
        assertEquals(jsonDouble(sL1, "speechBpHz"), l1.SPEECH_BP_HZ, eps)
        assertEquals(jsonDouble(sL1, "speechBpQ"), l1.SPEECH_BP_Q, eps)
        assertEquals(jsonDouble(sL1, "chestHz"), l1.CHEST_HZ, eps)
        assertEquals(jsonDouble(sL1, "chestHzNext"), l1.CHEST_HZ_NEXT, eps)
        assertEquals(jsonDouble(sL1, "chestQNext"), l1.CHEST_Q_NEXT, eps)
        assertEquals(jsonDouble(sL1, "warmthHz"), l1.WARMTH_HZ, eps)
        assertEquals(jsonDouble(sL1, "v66ClarityHz"), l1.V66_CLARITY_HZ, eps)
        assertEquals(jsonDouble(sL1, "presenceHz"), l1.PRESENCE_HZ, eps)
        assertEquals(jsonDouble(sL1, "presenceMaxDbNext"), l1.PRESENCE_MAX_DB_NEXT, eps)
        assertEquals(jsonDouble(sL1, "harshGuardHz"), l1.HARSH_GUARD_HZ, eps)
        assertEquals(jsonDouble(sL1, "sibBpHz"), l1.SIB_BP_HZ, eps)
        assertEquals(jsonDouble(sL1, "vocMorphLoHz"), l1.VOC_MORPH_LO_HZ, eps)
        assertEquals(jsonDouble(sL1, "vocMorphMidHz"), l1.VOC_MORPH_MID_HZ, eps)
        assertEquals(jsonDouble(sL1, "vocMorphBaritoneCutDb"), l1.VOC_MORPH_BARITONE_CUT_DB, eps)
        assertEquals(jsonDouble(sL1, "vocMorphThinLiftDb"), l1.VOC_MORPH_THIN_LIFT_DB, eps)
        assertEquals(jsonDouble(sL1, "grainMixBase"), l1.GRAIN_MIX, eps)
        assertEquals(jsonDouble(sL1, "grainMixHeritage"), l1.GRAIN_MIX_HERITAGE, eps)
        assertEquals(jsonDouble(sL1, "grainMixHp"), l1.GRAIN_MIX_HP, eps)
        assertEquals(jsonDouble(sL1, "orchGrainMixNext"), l1.ORCH_GRAIN_MIX, eps)
        assertEquals(jsonDouble(sL1, "microAttBpHz"), l1.MICRO_ATT_BP_HZ, eps)
        assertEquals(jsonDouble(sL1, "microAttBpQ"), l1.MICRO_ATT_BP_Q, eps)
        assertEquals(jsonDouble(sL1, "microAttDecayMs"), l1.MICRO_ATT_DECAY_MS, eps)
        assertEquals(jsonDouble(sL1, "microAttMaxGain"), l1.MICRO_ATT_MAX_GAIN, eps)
        assertEquals(jsonDouble(sL1, "grainBpHz"), l1.GRAIN_BP_HZ, eps)
        assertEquals(jsonDouble(sL1, "grainBpQ"), l1.GRAIN_BP_Q, eps)
        assertEquals(jsonDouble(sL1, "grainWhisperBoost"), l1.GRAIN_WHISPER_SCALE, eps)
        assertEquals(jsonDouble(sL1, "grainShoutScale"), l1.GRAIN_SHOUT_SCALE, eps)
        assertEquals(jsonDouble(sL1, "orchGrainBpHz"), l1.ORCH_GRAIN_BP_HZ, eps)
        assertEquals(jsonDouble(sL1, "orchGrainBpQ"), l1.ORCH_GRAIN_BP_Q, eps)
        assertEquals(jsonDouble(sL1, "orchGrainHpHz"), l1.ORCH_GRAIN_HP_HZ, eps)
        assertEquals(jsonDouble(sL1, "softVocLiftMaxDb"), l1.SOFT_VOC_LIFT_MAX_DB, eps)

        // L1b: Heritage
        val sL1b = extractSection(json, "L1b_heritage")
        val l1b = DspTuning.L1b_Heritage
        assertEquals(jsonDouble(sL1b, "releaseGainDb"), l1b.REL_GAIN_DB, eps)
        assertEquals(jsonDouble(sL1b, "releaseGainLin"), l1b.REL_GAIN_LIN, eps)
        assertEquals(jsonDouble(sL1b, "motionAtkMs"), l1b.MOTION_ATK_MS, eps)
        assertEquals(jsonDouble(sL1b, "motionRelMs"), l1b.MOTION_REL_MS, eps)
        assertEquals(jsonDouble(sL1b, "depthAtkMs"), l1b.DEPTH_ATK_MS, eps)
        assertEquals(jsonDouble(sL1b, "depthRelMs"), l1b.DEPTH_REL_MS, eps)
        assertEquals(jsonDouble(sL1b, "impactAtkMs"), l1b.IMPACT_ATK_MS, eps)
        assertEquals(jsonDouble(sL1b, "impactRelMs"), l1b.IMPACT_REL_MS, eps)
        assertEquals(jsonDouble(sL1b, "motionWidthLift"), l1b.MOTION_WIDTH_LIFT, eps)
        assertEquals(jsonDouble(sL1b, "depthRoomLift"), l1b.DEPTH_ROOM_LIFT, eps)
        assertEquals(jsonDouble(sL1b, "impactPunchLift"), l1b.IMPACT_PUNCH_LIFT, eps)

        // L2 & L3: STFT & Mode Isolation
        val sL2 = extractSection(json, "L2_stftDialogue")
        val l2 = DspTuning.L2_StftDialogue
        assertEquals(jsonDouble(sL2, "floorRiseDbPerSec"), l2.FLOOR_RISE_DB_PER_SEC, eps)
        assertEquals(jsonDouble(sL2, "floorCapRatio"), l2.FLOOR_CAP_RATIO, eps)

        val sL3 = extractSection(json, "L3_modeIsolation")
        assertEquals(jsonDouble(sL3, "v66MidBaseGain"), DspTuning.L3_ModeIsolation.V66.midBaseGain, eps)
        assertEquals(jsonDouble(sL3, "currentMidBaseGain"), DspTuning.L3_ModeIsolation.CURRENT.midBaseGain, eps)
        assertEquals(jsonDouble(sL3, "nextMidBaseGain"), DspTuning.L3_ModeIsolation.NEXT.midBaseGain, eps)
        assertEquals(jsonDouble(sL3, "customMidBaseGain"), DspTuning.L3_ModeIsolation.CUSTOM.midBaseGain, eps)
        assertEquals(jsonDouble(sL3, "v66DefaultPlaneSep"), DspTuning.L3_ModeIsolation.V66.defaultPlaneSep, eps)

        // L4: Sub-Bass & Excursion
        val sL4 = extractSection(json, "L4_subBassAndExcursion")
        val l4 = DspTuning.L4_SubBassAndExcursion
        assertEquals(jsonDouble(sL4, "subLowPassHz"), l4.SUB_LOW_PASS_HZ, eps)
        assertEquals(jsonDouble(sL4, "subBandHpfHz"), l4.SUB_BAND_HPF_HZ, eps)
        assertEquals(jsonDouble(sL4, "quadHarmBpHz"), l4.QUAD_HARM_BP_HZ, eps)
        assertEquals(jsonDouble(sL4, "quadHarmBrickwallHz"), l4.QUAD_HARM_BRICKWALL_HZ, eps)
        assertEquals(jsonDouble(sL4, "postImpactBreathMs"), l4.POST_IMPACT_BREATH_MS, eps)
        assertEquals(jsonDouble(sL4, "postImpactBreathDepth"), l4.POST_IMPACT_BREATH_DEPTH, eps)
        assertEquals(jsonDouble(sL4, "spkImdSubTrim"), l4.SPK_IMD_SUB_TRIM, eps)
        assertEquals(jsonDouble(sL4, "spkImdH2Transfer"), l4.SPK_IMD_H2_TRANSFER, eps)
        assertEquals(jsonDouble(sL4, "cinemaPunchBpHz"), l4.CINEMA_PUNCH_BP_HZ, eps)
        assertEquals(jsonDouble(sL4, "cinemaPunchBpQ"), l4.CINEMA_PUNCH_BP_Q, eps)
        assertEquals(jsonDouble(sL4, "cinemaPunchH2BpHz"), l4.CINEMA_PUNCH_H2_BP_HZ, eps)
        assertEquals(jsonDouble(sL4, "cinemaPunchH2BpQ"), l4.CINEMA_PUNCH_H2_BP_Q, eps)
        assertEquals(jsonDouble(sL4, "cinemaPunchDecayMs"), l4.CINEMA_PUNCH_DECAY_MS, eps)
        assertEquals(jsonDouble(sL4, "cinemaPunchFundMix"), l4.CINEMA_PUNCH_FUND_MIX, eps)
        assertEquals(jsonDouble(sL4, "cinemaPunchH2Mix"), l4.CINEMA_PUNCH_H2_MIX, eps)
        assertEquals(jsonDouble(sL4, "lfeSubFeedSpk"), l4.LFE_SUB_FEED_SPK, eps)
        assertEquals(jsonDouble(sL4, "lfeSubFeedHp"), l4.LFE_SUB_FEED_HP, eps)

        // L5: Side & Spatial
        val sL5 = extractSection(json, "L5_sideAndSpatial")
        val l5 = DspTuning.L5_SideAndSpatial
        assertEquals(jsonDouble(sL5, "sideSubHpHz"), l5.SIDE_SUB_HP_HZ, eps)
        assertEquals(jsonDouble(sL5, "sideVoiceBandHpHz"), l5.SIDE_VOICE_BAND_HP_HZ, eps)
        assertEquals(jsonDouble(sL5, "sideVoiceBandLpHz"), l5.SIDE_VOICE_BAND_LP_HZ, eps)
        assertEquals(jsonDouble(sL5, "sideVocSplit1Hz"), l5.SIDE_VOC_SPLIT1_HZ, eps)
        assertEquals(jsonDouble(sL5, "sideVocSplit2Hz"), l5.SIDE_VOC_SPLIT2_HZ, eps)
        assertEquals(jsonDouble(sL5, "sideCradleCalmCap"), l5.SIDE_CRADLE_CALM_CAP, eps)
        assertEquals(jsonDouble(sL5, "sideCradleBattleCap"), l5.SIDE_CRADLE_BATTLE_CAP, eps)
        assertEquals(jsonDouble(sL5, "fdnFbCap"), l5.FDN_FB_CAP, eps)
        assertEquals(jsonDouble(sL5, "fdnModHz"), l5.FDN_MOD_HZ, eps)
        assertEquals(jsonDouble(sL5, "fdnModDepthMs"), l5.FDN_MOD_DEPTH_MS, eps)
        assertEquals(jsonDouble(sL5, "fdnPreDelayMs") * 0.001, l5.FDN_PREDELAY_SEC, eps)
        assertEquals(jsonDouble(sL5, "fdnAirLpMinHz"), l5.FDN_AIR_LP_MIN_HZ, eps)
        assertEquals(jsonDouble(sL5, "fdnAirLpMaxHz"), l5.FDN_AIR_LP_MAX_HZ, eps)
        assertEquals(jsonDouble(sL5, "domeHpNextHz"), l5.DOME_HP_HZ_NEXT, eps)
        assertEquals(jsonDouble(sL5, "xtcOffAxisMeters"), l5.XTC_OFFAXIS_METERS, eps)
        assertEquals(jsonDouble(sL5, "xtcOffAxisFadeMs"), l5.XTC_OFFAXIS_FADE_MS, eps)
        assertEquals(jsonDouble(sL5, "bs2bCrossfeedHz"), l5.BS2B_LP_HZ, eps)
        assertEquals(jsonDouble(sL5, "erTap1Ms") * 0.001, l5.ER_TAP1_SEC, eps)
        assertEquals(jsonDouble(sL5, "erTap2Ms") * 0.001, l5.ER_TAP2_SEC, eps)
        assertEquals(jsonDouble(sL5, "erTap3Ms") * 0.001, l5.ER_TAP3_SEC, eps)
        assertEquals(jsonDouble(sL5, "vocHaloMix"), l5.VOC_HALO_MIX, eps)
        assertEquals(jsonDouble(sL5, "deboxHz"), l5.DEBOX_CENTER_HZ, eps)
        assertEquals(jsonDouble(sL5, "deboxMaxCut"), l5.DEBOX_MAX_CUT, eps)
        assertEquals(jsonDouble(sL5, "xtcLoGainCap"), l5.XTC_LO_GAIN_CAP, eps)
        assertEquals(jsonDouble(sL5, "xtcHiGainCap"), l5.XTC_HI_GAIN_CAP, eps)
        assertEquals(jsonDouble(sL5, "xtcCombNotchDb"), l5.XTC_COMB_NOTCH_DB, eps)
        assertEquals(jsonDouble(sL5, "stageBloomPlan3Max"), l5.STAGE_BLOOM_PLAN3_MAX, eps)
        assertEquals(jsonDouble(sL5, "stageBloomDomeMax"), l5.STAGE_BLOOM_DOME_MAX, eps)

        // L6 & L7: BS.1770, Headroom & Fatigue
        val sL6 = extractSection(json, "L6_bs1770Match")
        val l6 = DspTuning.L6_Bs1770Match
        assertEquals(jsonDouble(sL6, "refAlignGain"), l6.REF_ALIGN_GAIN, eps)
        assertEquals(jsonDouble(sL6, "deadbandDb"), l6.DEADBAND_DB, eps)
        assertEquals(jsonDouble(sL6, "maxSlewDbPerSec"), l6.MAX_SLEW_DB_PER_SEC, eps)
        assertEquals(jsonDouble(sL6, "quietReliefMax"), l6.QUIET_RELIEF_MAX, eps)

        val sL7 = extractSection(json, "L7_headroomAndFatigue")
        val l7 = DspTuning.L7_HeadroomAndFatigue
        assertEquals(jsonDouble(sL7, "headroomPreGain"), l7.HEADROOM_PRE_GAIN, eps)
        assertEquals(jsonDouble(sL7, "limFastRelMs"), l7.LIM_FAST_REL_MS, eps)
        assertEquals(jsonDouble(sL7, "limSlowRelMs"), l7.LIM_SLOW_REL_MS, eps)
        assertEquals(jsonDouble(sL7, "limHoldTransitionMs"), l7.LIM_HOLD_TRANSITION_MS, eps)
        assertEquals(jsonDouble(sL7, "fatigueSpkHz"), l7.FATIGUE_BAND_HZ, eps)
        assertEquals(jsonDouble(sL7, "fatigueHpHz"), l7.FATIGUE_HP_BAND_HZ, eps)
        assertEquals(jsonDouble(sL7, "biteGuardHz"), l7.BITE_GUARD_HZ, eps)
        assertEquals(jsonDouble(sL7, "biteGuardQ"), l7.BITE_GUARD_Q, eps)
        assertEquals(jsonDouble(sL7, "deessHpHz"), l7.DEESS_HP_HZ, eps)
        assertEquals(jsonDouble(sL7, "doseTauUpSec"), l7.DOSE_TAU_UP_S, eps)
        assertEquals(jsonDouble(sL7, "doseTauDownSec"), l7.DOSE_TAU_DOWN_S, eps)
        assertEquals(jsonDouble(sL7, "climaxHeadroomBonus"), l7.CLIMAX_HEADROOM_BONUS, eps)
        // Intentional 0.001 lin margin between Kotlin (0.8750, -1.160 dBTP) and WebView (0.8740, -1.170 dBTP)
        assertTrue(kotlin.math.abs(jsonDouble(sL7, "truePeakCeilLin") - l7.TRUE_PEAK_CEIL_LIN) <= 0.0015)

        // L8 & L9: Stream Adapt & Pure Music
        val sL8 = extractSection(json, "L8_streamAdapt")
        val l8 = DspTuning.L8_StreamAdapt
        assertEquals(jsonDouble(sL8, "actFloorDb"), l8.ACT_FLOOR_DB, eps)
        assertEquals(jsonDouble(sL8, "lufsTcSec"), l8.LUFS_TC_SEC, eps)
        assertEquals(jsonDouble(sL8, "featTcSec"), l8.FEAT_TC_SEC, eps)
        assertEquals(jsonDouble(sL8, "vocTcSec"), l8.VOC_TC_SEC, eps)
        assertEquals(jsonDouble(sL8, "obsTcSec"), l8.OBS_TC_SEC, eps)
        assertEquals(jsonDouble(sL8, "outAtkSec"), l8.OUT_ATK_SEC, eps)
        assertEquals(jsonDouble(sL8, "outRelSec"), l8.OUT_REL_SEC, eps)
        assertEquals(jsonDouble(sL8, "resetRelSec"), l8.RESET_REL_SEC, eps)
        assertEquals(jsonDouble(sL8, "lufsLoDead"), l8.LUFS_LO_DEAD, eps)
        assertEquals(jsonDouble(sL8, "lufsHiDead"), l8.LUFS_HI_DEAD, eps)
        assertEquals(jsonDouble(sL8, "lufsLoFull"), l8.LUFS_LO_FULL, eps)
        assertEquals(jsonDouble(sL8, "lufsHiFull"), l8.LUFS_HI_FULL, eps)
        assertEquals(jsonDouble(sL8, "macroMaxDb"), l8.MACRO_MAX_DB, eps)
        assertEquals(jsonDouble(sL8, "vocLiftMaxDb"), l8.VOC_LIFT_MAX_DB, eps)
        assertEquals(jsonDouble(sL8, "harshThrDropMax"), l8.HARSH_THR_DROP_MAX, eps)
        assertEquals(jsonDouble(sL8, "widthOpenMax"), l8.WIDTH_OPEN_MAX, eps)
        assertEquals(jsonDouble(sL8, "dynLiftMax"), l8.DYN_LIFT_MAX, eps)
        assertEquals(jsonDouble(sL8, "demudHz"), l8.DEMUD_HZ, eps)
        assertEquals(jsonDouble(sL8, "demudMaxCut"), l8.DEMUD_MAX_CUT, eps)

        val sL9 = extractSection(json, "L9_musicPure")
        val l9 = DspTuning.L9_MusicPure
        assertEquals(jsonDouble(sL9, "riseTcSec"), l9.RISE_TC_SEC, eps)
        assertEquals(jsonDouble(sL9, "fallTcSec"), l9.FALL_TC_SEC, eps)
        assertEquals(jsonDouble(sL9, "barkDuckEase"), l9.BARK_DUCK_EASE, eps)
        assertEquals(jsonDouble(sL9, "mudCarveEase"), l9.MUD_CARVE_EASE, eps)
        assertEquals(jsonDouble(sL9, "harmExciterEase"), l9.HARM_EXCITER_EASE, eps)
        assertEquals(jsonDouble(sL9, "xtcHiEase"), l9.XTC_HI_EASE, eps)

        // L10: Neural 4-Stem v2
        val sL10 = extractSection(json, "L10_neural4Stem")
        val l10 = DspTuning.L10_Neural4Stem
        assertEquals(jsonDouble(sL10, "simultBlend"), l10.SIMULT_BLEND, eps)
        assertEquals(jsonDouble(sL10, "voiceBattleProtectBoost"), l10.VOICE_BATTLE_PROTECT_BOOST, eps)
        assertEquals(jsonDouble(sL10, "voiceMicroErBoost"), l10.VOICE_MICRO_ER_BOOST, eps)
        assertEquals(jsonDouble(sL10, "sfxXtcProjBoost"), l10.SFX_XTC_PROJ_BOOST, eps)
        assertEquals(jsonDouble(sL10, "sfxLateralErBoost"), l10.SFX_LATERAL_ER_BOOST, eps)
        assertEquals(jsonDouble(sL10, "musicWidthFreeBoost"), l10.MUSIC_WIDTH_FREE_BOOST, eps)
        assertEquals(jsonDouble(sL10, "musicGrainFreeBoost"), l10.MUSIC_GRAIN_FREE_BOOST, eps)
        assertEquals(jsonDouble(sL10, "musicStageBloomBoost"), l10.MUSIC_STAGE_BLOOM_BOOST, eps)
        assertEquals(jsonDouble(sL10, "ambFdnRouteBoost"), l10.AMB_FDN_ROUTE_BOOST, eps)
        assertEquals(jsonDouble(sL10, "ambDomeRouteBoost"), l10.AMB_DOME_ROUTE_BOOST, eps)
        assertEquals(jsonDouble(sL10, "cleanBassHpfHz"), l10.CLEAN_BASS_HPF_HZ, eps)
        assertEquals(jsonDouble(sL10, "cleanBassLpfHz"), l10.CLEAN_BASS_LPF_HZ, eps)
        assertEquals(jsonDouble(sL10, "cleanBassH2Gain"), l10.CLEAN_BASS_H2_GAIN, eps)
        assertEquals(jsonDouble(sL10, "antiMudHz"), l10.ANTI_MUD_HZ, eps)
        assertEquals(jsonDouble(sL10, "antiMudQ"), l10.ANTI_MUD_Q, eps)
        assertEquals(jsonDouble(sL10, "antiMudSideCutMax"), l10.ANTI_MUD_SIDE_CUT_MAX, eps)
        assertEquals(jsonDouble(sL10, "antiMudMidCutMax"), l10.ANTI_MUD_MID_CUT_MAX, eps)
        assertEquals(jsonDouble(sL10, "voiceDemaskHz"), l10.VOICE_DEMASK_HZ, eps)
        assertEquals(jsonDouble(sL10, "voiceDemaskQ"), l10.VOICE_DEMASK_Q, eps)
        assertEquals(jsonDouble(sL10, "voiceDemaskMaxGain"), l10.VOICE_DEMASK_MAX_GAIN, eps)
        // Intentional speaker-bus calibration delta: Kotlin adds directly to subTotal (0.15) while WebView feeds post-LR4 low bus (0.26)
        assertEquals(0.15, l10.CLEAN_BASS_FUND_GAIN, eps)
        assertEquals(0.26, jsonDouble(sL10, "cleanBassFundGain"), eps)
    }
}
