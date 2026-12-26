package com.example.player.dsp

import com.example.data.AuraCalMode
import com.example.data.AuraDeviceProfile
import com.example.data.AuraSoundLook

/**
 * Zero-allocation DSP stage contract. Every stage mutates pre-allocated primitive registers inside [DspFrame].
 */
interface DspStage {
    fun prepare(sampleRateHz: Double)
    fun reset()
    fun process(frame: DspFrame)
}

/**
 * Sound Look timbre & room specification (centralized for native DSP stages).
 */
class LookSpec(
    val chestExtraDb: Double,
    val warmthExtraDb: Double,
    val v66ClarityExtraDb: Double,
    val presExtraDb: Double,
    val breathExtraDb: Double,
    val airFreqHz: Double,
    val harshCutDb: Double,
    val sideClarityExtraDb: Double,
    val domeAirExtraDb: Double,
    val widthMul: Double,
    val roomMul: Double,
    val subMul: Double,
    val punchMul: Double,
    val midMul: Double,
    val outLevelDb: Double,
    val fdnCutHz: Double,
    val fdnFb: Double,
    val quadCap: Double,
    val quadDevSpk: Double,
    val quadDevHp: Double,
    val stereoRoomFloor: Double,
    val label: String?,
    val defaultImpactAttackMs: Double = 6.0,
    val defaultImpactBodyMs: Double = 75.0,
) {
    companion object {
        val NEUTRAL = LookSpec(
            chestExtraDb = 0.0, warmthExtraDb = 0.0, v66ClarityExtraDb = 0.0, presExtraDb = 0.0,
            breathExtraDb = 0.0, airFreqHz = 4600.0, harshCutDb = 0.0,
            sideClarityExtraDb = 0.0, domeAirExtraDb = 0.0,
            widthMul = 1.0, roomMul = 1.0, subMul = 1.0, punchMul = 1.0, midMul = 1.0,
            outLevelDb = 0.0, fdnCutHz = 3600.0, fdnFb = 0.22,
            quadCap = 1.38, quadDevSpk = 0.44, quadDevHp = 0.13, stereoRoomFloor = 0.0, label = null,
            defaultImpactAttackMs = 6.0, defaultImpactBodyMs = 75.0,
        )
        val FANTASY = LookSpec(
            chestExtraDb = 0.7, warmthExtraDb = 0.8, v66ClarityExtraDb = 1.0, presExtraDb = 1.5,
            breathExtraDb = 2.6, airFreqHz = 6200.0, harshCutDb = -1.4,
            sideClarityExtraDb = 1.2, domeAirExtraDb = 2.6,
            widthMul = 1.20, roomMul = 1.48, subMul = 1.18, punchMul = 1.32, midMul = 1.05,
            outLevelDb = 0.0, fdnCutHz = 3900.0, fdnFb = 0.30,
            quadCap = 1.48, quadDevSpk = 0.48, quadDevHp = 0.17, stereoRoomFloor = 0.03, label = "Fantasy",
            defaultImpactAttackMs = 6.5, defaultImpactBodyMs = 95.0,
        )
        val ACTION = LookSpec(
            chestExtraDb = 0.7, warmthExtraDb = -0.2, v66ClarityExtraDb = 1.2, presExtraDb = 2.1,
            breathExtraDb = 1.4, airFreqHz = 4800.0, harshCutDb = -1.2,
            sideClarityExtraDb = 0.8, domeAirExtraDb = 0.9,
            widthMul = 1.16, roomMul = 0.72, subMul = 1.30, punchMul = 1.78, midMul = 1.07,
            outLevelDb = 0.0, fdnCutHz = 3200.0, fdnFb = 0.19,
            quadCap = 1.55, quadDevSpk = 0.54, quadDevHp = 0.20, stereoRoomFloor = 0.0, label = "Action",
            defaultImpactAttackMs = 4.8, defaultImpactBodyMs = 92.0,
        )
        val EMOTION = LookSpec(
            chestExtraDb = 1.7, warmthExtraDb = 0.90, v66ClarityExtraDb = 1.45, presExtraDb = 1.65,
            breathExtraDb = 2.6, airFreqHz = 6400.0, harshCutDb = -4.9,
            sideClarityExtraDb = 1.3, domeAirExtraDb = 2.3,
            widthMul = 1.32, roomMul = 1.62, subMul = 1.26, punchMul = 1.50, midMul = 1.10,
            outLevelDb = 0.0, fdnCutHz = 2850.0, fdnFb = 0.34,
            quadCap = 1.52, quadDevSpk = 0.50, quadDevHp = 0.21, stereoRoomFloor = 0.05, label = "Émotion",
            defaultImpactAttackMs = 7.5, defaultImpactBodyMs = 68.0,
        )
        val VOICE = LookSpec(
            chestExtraDb = 1.3, warmthExtraDb = 0.8, v66ClarityExtraDb = 1.5, presExtraDb = 2.5,
            breathExtraDb = -0.4, airFreqHz = 5200.0, harshCutDb = -2.4,
            sideClarityExtraDb = -1.2, domeAirExtraDb = -1.5,
            widthMul = 0.70, roomMul = 0.22, subMul = 0.42, punchMul = 0.45, midMul = 1.11,
            outLevelDb = -1.6, fdnCutHz = 2400.0, fdnFb = 0.09,
            quadCap = 0.85, quadDevSpk = 0.20, quadDevHp = 0.07, stereoRoomFloor = 0.0, label = "Voix/Nuit",
            defaultImpactAttackMs = 8.5, defaultImpactBodyMs = 50.0,
        )
        val CONCERT = LookSpec(
            chestExtraDb = 0.9, warmthExtraDb = 0.6, v66ClarityExtraDb = 0.6, presExtraDb = 1.0,
            breathExtraDb = 2.2, airFreqHz = 5900.0, harshCutDb = -1.0,
            sideClarityExtraDb = 1.6, domeAirExtraDb = 2.4,
            widthMul = 1.28, roomMul = 1.58, subMul = 1.14, punchMul = 1.14, midMul = 1.04,
            outLevelDb = 0.0, fdnCutHz = 3800.0, fdnFb = 0.32,
            quadCap = 1.46, quadDevSpk = 0.46, quadDevHp = 0.17, stereoRoomFloor = 0.04, label = "Concert",
            defaultImpactAttackMs = 6.8, defaultImpactBodyMs = 74.0,
        )

        fun forLook(look: AuraSoundLook): LookSpec = when (look) {
            AuraSoundLook.AUTO, AuraSoundLook.NONE -> NEUTRAL
            AuraSoundLook.FANTASY -> FANTASY
            AuraSoundLook.ACTION -> ACTION
            AuraSoundLook.EMOTION -> EMOTION
            AuraSoundLook.VOICE -> VOICE
            AuraSoundLook.CONCERT -> CONCERT
        }
    }
}

/**
 * Hardware acoustic profile extracting device-specific calibration constants (Tab S8 Ultra, Generic Tablet, Headphones).
 */
class DeviceProfileSpec(
    val id: AuraDeviceProfile,
    val label: String,
    val isHeadphones: Boolean,
    val applySpeakerEq: Boolean,
    val spkHalfLandscapeMeters: Double,
    val spkHalfPortraitMeters: Double,
    val xtcBaseFcLandscapeHz: Double,
    val xtcBaseFcPortraitHz: Double,
    val hpfHz: Double,
    val lowPunchHz: Double,
    val lowPunchQ: Double,
    val lowPunchDb: Double,
    val warmMidHz: Double,
    val warmMidQ: Double,
    val warmMidDb: Double,
    val airLiftHz: Double,
    val airLiftQ: Double,
    val airLiftDb: Double,
    val sideBoxCutHz: Double,
    val sideBoxCutQ: Double,
    val sideBoxCutDb: Double,
    val sideGlareCutHz: Double,
    val sideGlareCutQ: Double,
    val sideGlareCutDb: Double,
    val portraitEqScale: Double,
) {
    fun defaultSpkHalf(isLandscape: Boolean): Double =
        if (isLandscape) spkHalfLandscapeMeters else spkHalfPortraitMeters

    companion object {
        /** Galaxy Tab S8 Ultra 14.6" quad-speaker profile (31.8 cm spacing, 66 Hz excursion guard, Side-only 1450/2850 Hz clean). */
        val TAB_S8_ULTRA = DeviceProfileSpec(
            id = AuraDeviceProfile.TAB_S8_ULTRA,
            label = "S8U 4HP",
            isHeadphones = false,
            applySpeakerEq = true,
            spkHalfLandscapeMeters = 0.159,
            spkHalfPortraitMeters = 0.155,
            xtcBaseFcLandscapeHz = 2450.0,
            xtcBaseFcPortraitHz = 2350.0,
            hpfHz = 58.0,
            lowPunchHz = 100.0,
            lowPunchQ = 1.00,
            lowPunchDb = 2.90,
            warmMidHz = 520.0,
            warmMidQ = 1.15,
            warmMidDb = 0.10,
            airLiftHz = 3900.0,
            airLiftQ = 1.25,
            airLiftDb = 0.40,
            sideBoxCutHz = 1450.0,
            sideBoxCutQ = 1.25,
            sideBoxCutDb = -1.60,
            sideGlareCutHz = 2850.0,
            sideGlareCutQ = 1.40,
            sideGlareCutDb = -1.65,
            portraitEqScale = 0.82,
        )

        /** Neutral stereo tablet/phone speaker profile (24 cm typical spacing, gentle 64 Hz guard & 1.7 kHz box clean). */
        val GENERIC_TABLET = DeviceProfileSpec(
            id = AuraDeviceProfile.GENERIC_TABLET,
            label = "Tablette",
            isHeadphones = false,
            applySpeakerEq = true,
            spkHalfLandscapeMeters = 0.125,
            spkHalfPortraitMeters = 0.115,
            xtcBaseFcLandscapeHz = 2300.0,
            xtcBaseFcPortraitHz = 2200.0,
            hpfHz = 64.0,
            lowPunchHz = 104.0,
            lowPunchQ = 1.15,
            lowPunchDb = 1.20,
            warmMidHz = 480.0,
            warmMidQ = 1.10,
            warmMidDb = 0.15,
            airLiftHz = 4200.0,
            airLiftQ = 1.20,
            airLiftDb = 0.55,
            sideBoxCutHz = 1700.0,
            sideBoxCutQ = 1.30,
            sideBoxCutDb = -1.00,
            sideGlareCutHz = 3100.0,
            sideGlareCutQ = 1.45,
            sideGlareCutDb = -0.90,
            portraitEqScale = 0.85,
        )

        /** Flat speaker bypass (used when Tab S8U calibration toggle is disabled in AUTO mode). */
        val FLAT_SPEAKERS = DeviceProfileSpec(
            id = AuraDeviceProfile.AUTO,
            label = "",
            isHeadphones = false,
            applySpeakerEq = false,
            spkHalfLandscapeMeters = 0.155,
            spkHalfPortraitMeters = 0.155,
            xtcBaseFcLandscapeHz = 2350.0,
            xtcBaseFcPortraitHz = 2350.0,
            hpfHz = 66.0,
            lowPunchHz = 96.0,
            lowPunchQ = 1.15,
            lowPunchDb = 0.0,
            warmMidHz = 520.0,
            warmMidQ = 1.15,
            warmMidDb = 0.0,
            airLiftHz = 3900.0,
            airLiftQ = 1.25,
            airLiftDb = 0.0,
            sideBoxCutHz = 1450.0,
            sideBoxCutQ = 1.25,
            sideBoxCutDb = 0.0,
            sideGlareCutHz = 2850.0,
            sideGlareCutQ = 1.40,
            sideGlareCutDb = 0.0,
            portraitEqScale = 1.0,
        )

        /** Headphones / Bluetooth profile: strictly zero speaker EQ, enables 3-profile binaural HRTF & pinna notch. */
        val HEADPHONES = DeviceProfileSpec(
            id = AuraDeviceProfile.HEADPHONES,
            label = "Casque",
            isHeadphones = true,
            applySpeakerEq = false,
            spkHalfLandscapeMeters = 0.155,
            spkHalfPortraitMeters = 0.155,
            xtcBaseFcLandscapeHz = 2350.0,
            xtcBaseFcPortraitHz = 2350.0,
            hpfHz = 66.0,
            lowPunchHz = 96.0,
            lowPunchQ = 1.15,
            lowPunchDb = 0.0,
            warmMidHz = 520.0,
            warmMidQ = 1.15,
            warmMidDb = 0.0,
            airLiftHz = 3900.0,
            airLiftQ = 1.25,
            airLiftDb = 0.0,
            sideBoxCutHz = 1450.0,
            sideBoxCutQ = 1.25,
            sideBoxCutDb = 0.0,
            sideGlareCutHz = 2850.0,
            sideGlareCutQ = 1.40,
            sideGlareCutDb = 0.0,
            portraitEqScale = 1.0,
        )

        fun resolve(
            requestedProfile: AuraDeviceProfile,
            isExternalOutput: Boolean,
            tabS8UltraCalEnabled: Boolean,
            isNextOrCustom: Boolean,
        ): DeviceProfileSpec {
            // Hardware headphone routing or explicit HEADPHONES profile always uses HEADPHONES safely.
            if (isExternalOutput || requestedProfile == AuraDeviceProfile.HEADPHONES) {
                return HEADPHONES
            }
            if (!isNextOrCustom) {
                return FLAT_SPEAKERS
            }
            return when (requestedProfile) {
                AuraDeviceProfile.TAB_S8_ULTRA -> if (tabS8UltraCalEnabled) TAB_S8_ULTRA else FLAT_SPEAKERS
                AuraDeviceProfile.GENERIC_TABLET -> GENERIC_TABLET
                AuraDeviceProfile.HEADPHONES -> HEADPHONES
                AuraDeviceProfile.AUTO -> if (tabS8UltraCalEnabled) TAB_S8_ULTRA else FLAT_SPEAKERS
            }
        }
    }
}

/**
 * Mutable per-sample frame bus shared across all [DspStage]s (zero heap allocation in render loop).
 */
class DspFrame {
    // Current block mode / resolved configuration flags
    var sampleRateHz: Double = 48000.0
    var calMode: AuraCalMode = AuraCalMode.NEXT
    var modeIdx: Int = 3
    var isNextOrCustom: Boolean = true
    var isV66: Boolean = false
    var isAutoLook: Boolean = false
    var isBaselineLook: Boolean = true
    var isExternalEffective: Boolean = false
    var isLandscape: Boolean = true
    var nightModeActive: Boolean = false
    var abMatchEnabled: Boolean = true
    var abMatchLocked: Boolean = false
    var hrtfActive: Boolean = false
    var hrtfIdx: Int = 0
    var look: LookSpec = LookSpec.NEUTRAL
    var deviceProfile: DeviceProfileSpec = DeviceProfileSpec.TAB_S8_ULTRA

    // Smoothed block/per-sample control parameters
    var voiceNorm: Double = 0.60
    var fmContour: Double = 0.0
    var voiceChestSpanDb: Double = 2.20
    var vBassDelta: Double = 0.0
    var widthGainSm: Double = 1.0
    var roomMixSm: Double = 0.0
    var rearMixSm: Double = 0.0
    var domeMixSm: Double = 0.0
    var xtcMixSm: Double = 0.0
    var xtcTapF: Double = 6.5
    var xtcTapFL: Double = 6.5
    var xtcTapFR: Double = 6.5
    var xtcTapLoFL: Double = 7.3
    var xtcTapLoFR: Double = 7.3
    var xtcIldL: Double = 1.0
    var xtcIldR: Double = 1.0
    var xtcIldLoL: Double = 1.0
    var xtcIldLoR: Double = 1.0
    var xtcIldHiL: Double = 1.0
    var xtcIldHiR: Double = 1.0
    var xtcLpA: Double = 0.28
    var xtcLoLpA: Double = 0.13
    var xtcHiLpA: Double = 0.54
    var xtcTauS: Double = 0.000137
    var hrtfXfGainSm: Double = 0.0
    var hrtfConchaMixSm: Double = 0.0
    var subBoostSm: Double = 0.0
    var punchScale: Double = 0.20
    var impactAttackMs: Double = 6.0
    var impactBodyMs: Double = 75.0
    var midGainSm: Double = 1.06
    var lookOutGainLinSm: Double = 1.0
    var deviceEqMixSm: Double = 0.0
    var roomEqMixSm: Double = 0.0
    var sceneRespirationMode: Int = 1
    var sceneRespLive: Double = 0.0
    var dolbyEnvGainSm: Double = 0.0
    var fdnPollLp: Double = 0.36
    var abGainLinSm: Double = 1.0
    var wetSmooth: Double = 1.0
    var strictAbRefMixSm: Double = 0.0

    // Adaptive CPU quality crossfade weights (0..1) from CpuBudgetGuard
    var fdnCpuFade: Double = 1.0
    var xtcCpuFade: Double = 1.0
    var xtcHiCpuFade: Double = 1.0
    var qualityTier: Int = 0

    // Raw & STFT-aligned sample inputs
    var rawL: Double = 0.0
    var rawR: Double = 0.0
    var sigL: Double = 0.0
    var sigR: Double = 0.0
    var refAlignedL: Double = 0.0
    var refAlignedR: Double = 0.0
    var refLatencyAlignedL: Double = 0.0
    var refLatencyAlignedR: Double = 0.0

    // Mid/Side decomposition
    var mid: Double = 0.0
    var side: Double = 0.0

    // STFT analyzer metrics fed into VocalPlane / SidePlane
    var stftVocGate: Double = 0.0
    var stftCenterPurity: Double = 1.0
    var stftHarmonicity: Double = 0.0
    var stftCoherence: Double = 1.0
    var stftSpeakerChange: Double = 0.0
    var stftSyllabicMod: Double = 0.0
    var barkSideDuckAvg: Double = 0.0
    var barkDuckLowMid: Double = 0.0
    var barkDuckMid: Double = 0.0
    var barkDuckHiMid: Double = 0.0
    var stftOrchComplex: Double = 0.0
    var quietFloorGate: Double = 1.0

    // Discrete 5.1 / 6.1 / 7.1 stems (zero-alloc; active only when inCh >= 6 && isNextOrCustom)
    var hasDiscreteMultichannel: Boolean = false
    var fc: Double = 0.0
    var lfe: Double = 0.0
    var surL: Double = 0.0
    var surR: Double = 0.0

    // Next 11 Heritage dynamic parity envelopes (active ONLY on NEXT speakers)
    var heritageActive: Boolean = false
    var hMotion: Double = 0.0
    var hDepth: Double = 0.0
    var hImpact: Double = 0.0
    var hRelSm: Double = 0.0

    // [LOOP 8] Real-Time Stream Quality Profiler outputs (NEXT & CUSTOM only; 0.0 on V66/CURRENT)
    var sfMacroGainDb: Double = 0.0
    var sfVoiceLift: Double = 0.0
    var sfHarshAssist: Double = 0.0
    var sfWidthBoost: Double = 0.0
    var sfDynLift: Double = 0.0
    var sfConf: Double = 0.0

    // [LOOP 9] Automatic Pure-Music score (0..1; slow rise 1.2 s, fast speech retreat 0.25 s; 0.0 on V66/CURRENT)
    var musicPureScore: Double = 0.0

    // [LOOP 10] On-Device AI 4-Stem Separation posteriors & sub-band masks (0.0 on V66/CURRENT)
    var stemVoice: Double = 0.0
    var stemSfx: Double = 0.0
    var stemMusic: Double = 0.0
    var stemAmb: Double = 0.0
    var stemVoiceMaskMid: Double = 0.0
    var stemSfxMaskHi: Double = 0.0
    var stemMusicMaskFull: Double = 0.0
    var stemAmbMaskDiffuse: Double = 0.0
    var stemAmbMaskDome: Double = 0.0
    var stemVoicePres: Double = 0.0
    var stemSfxCrack: Double = 0.0
    var stemSfxBody: Double = 0.0
    var stemMusicLoMid: Double = 0.0
    var stemMusicHi: Double = 0.0
    var stemSfxSimult: Double = 0.0
    var stemAmbDomeSimult: Double = 0.0
    var stemAmbDiffSimult: Double = 0.0
    var stemMusicSimult: Double = 0.0
    var stemBassClean: Double = 0.0
    var stemLowOverlap: Double = 0.0
    var stemVoiceMasking: Double = 0.0
    var neuralBassDepth: Double = 1.0
    var neuralVoiceRemix: Double = 1.0
    // [Palier 1A] Zero-alloc STFT spectral-mask separated audio sidechains (0.0 on V66/CURRENT)
    var stemAmbAudio: Double = 0.0
    var stemBassNonVocAudio: Double = 0.0

    // Spatial comfort & live head tracking state (Lot 11)
    var liveHeadActive: Boolean = false
    var liveFaceDetected: Boolean = true
    var liveHeadXMeters: Double = 0.0
    var isStereoSpace: Boolean = false
    var immersionNorm: Double = 0.50

    // Inter-stage state written by VocalPlane
    var speechProb: Double = 0.0
    var centerPurityEnv: Double = 0.0
    var vocGateSmooth: Double = 0.0
    var autoWidthMul: Double = 1.0
    var autoRoomMul: Double = 1.0
    var autoPunchMul: Double = 1.0
    // Slow emotional scene arc (Next/Custom only; 0.0 on V66/CURRENT)
    var sceneIntimacy: Double = 0.0
    var sceneCrescendo: Double = 0.0
    var stageBloom: Double = 0.0
    var softVocLiftDb: Double = 0.0
    var midOut: Double = 0.0

    // Inter-stage state written by SidePlane
    var sideSpatial: Double = 0.0
    var sideOut: Double = 0.0
    var dlgPriorityMul: Double = 1.0

    // Inter-stage state written by SubBass
    var riserVeto: Double = 1.0
    var isImpact: Boolean = false
    var impactBoost: Double = 1.0
    var subTotalL: Double = 0.0
    var subTotalR: Double = 0.0

    // Inter-stage state written by Spatial
    var sideBase: Double = 0.0
    var extraSide: Double = 0.0
    var xtcAdd: Double = 0.0
    var xtcAddL: Double = 0.0
    var xtcAddR: Double = 0.0
    var rL: Double = 0.0
    var rR: Double = 0.0
    var rearSigL: Double = 0.0
    var rearSigR: Double = 0.0
    var domeSigL: Double = 0.0
    var domeSigR: Double = 0.0
    var hrtfAddL: Double = 0.0
    var hrtfAddR: Double = 0.0

    // Output written by Limiter
    var outL: Float = 0f
    var outR: Float = 0f
    var inCrestDbLive: Double = 6.0
}

internal fun smoothStep(edge0: Double, edge1: Double, x: Double): Double {
    if (x <= edge0) return 0.0
    if (x >= edge1) return 1.0
    val t = (x - edge0) / (edge1 - edge0)
    return t * t * (3.0 - 2.0 * t)
}
