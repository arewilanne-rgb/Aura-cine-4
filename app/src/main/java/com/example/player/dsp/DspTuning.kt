package com.example.player.dsp

import com.example.data.AuraCalMode

/**
 * Centralized, zero-allocation tuning constants and frozen mode profiles for Aura Ciné's native DSP engine.
 *
 * Every constant is grouped under the exact Coupling Loop (`L1`..`L7`) documented in
 * `docs/DSP-MAINTENANCE-MATRIX.md` so any future edit immediately reveals its coupled parameters
 * and required guardrail checks.
 *
 * STRICT RULE:
 * - Never allocate inside real-time `process()` loops; all fields here are compile-time `const val`
 *   or frozen pre-allocated singleton instances.
 * - Never alter [ModeProfile.V66] or [ModeProfile.CURRENT] without explicit user approval
 *   (enforced by golden invariance fingerprints in `AuraDspImpactReportTest`).
 */
object DspTuning {

    /**
     * [LOOP 1] Vocal Floor, Center Speech Detector & 100%-Series Vocal Plane EQ.
     * Coupling: Raising voice floor or clarity interacts with L2 (STFT vocal gate),
     * L6 (BS.1770 vocal compensation), and L7 (3.1 kHz fatigue shield & soft limiter).
     */
    object L1_FloorAndVocal {
        const val SPEECH_HPF_HZ = 220.0
        const val SPEECH_BP_HZ = 780.0
        const val SPEECH_BP_Q = 0.90
        const val SPEECH_RATIO_FLOOR = 0.16
        const val SPEECH_RATIO_SLOPE = 2.5
        const val SPEECH_LEVEL_FLOOR = 0.0011
        const val SPEECH_LEVEL_SPAN = 0.0045
        const val CENTER_PURITY_SIDE_WEIGHT = 1.15
        const val CENTER_PURITY_FLOOR = 0.28
        const val CENTER_PURITY_SPAN = 0.42
        const val HARM_WEIGHT_BASE = 0.25
        const val HARM_WEIGHT_SPAN = 0.75
        const val COH_WEIGHT_BASE = 0.30
        const val COH_WEIGHT_SPAN = 0.70
        const val STFT_GATE_FUSE_WEIGHT = 0.85

        // 100%-series Vocal EQ anchors
        const val CHEST_HZ = 175.0
        const val CHEST_Q = 1.05
        const val WARMTH_HZ = 330.0
        const val WARMTH_Q = 1.05
        const val V66_CLARITY_HZ = 1800.0
        const val V66_CLARITY_Q = 0.82
        const val PRESENCE_HZ = 2350.0
        const val PRESENCE_Q = 0.95
        const val CHAR_PRESENCE_HZ = 2050.0
        const val CHAR_PRESENCE_Q = 0.95
        const val HARSH_GUARD_HZ = 3350.0
        const val HARSH_GUARD_Q = 1.55

        // Speakers-only level-invariant vocal texture, 6.7 kHz de-esser, 9.2 kHz breath
        const val GRAIN_BP_HZ = 280.0
        const val GRAIN_DC_HP_HZ = 120.0
        const val GRAIN_MIX = 0.036
        const val SIB_BP_HZ = 6700.0
        const val SIB_BP_Q = 2.10
        const val SIB_DUCK_MAX = 0.26
        const val INTIMATE_BREATH_HZ = 9200.0
        const val INTIMATE_BREATH_Q = 1.40
        const val INTIMATE_BREATH_MIX = 0.11

        // Speech-gated adaptive "Caractère Voix" lift (all modes)
        const val CHAR_LEVEL_POS_SLOPE_DB = 2.45
        const val CHAR_LEVEL_POS_MAX_DB = 3.0
        const val CHAR_LEVEL_NEG_SLOPE_DB = 1.90
        const val CHAR_LEVEL_NEG_MIN_DB = -2.0
        const val CHAR_CHEST_SLOPE_DB = 5.2
        const val CHAR_WARMTH_SLOPE_DB = 4.2
        const val CHAR_PRES_SLOPE_DB = 2.2
    }

    /**
     * [LOOP 2] 3-Stream STFT Wiener Separation, F0/Harmonicity, Syllabic Mod & 8-Band Bark Ducking.
     * Coupling: Drives `stftVocGate` -> L1 vocal chest gate, L4 sub-bass ducking, L5 side unmasking,
     * and L6 BS.1770 vocal power compensation.
     */
    object L2_StftDialogue {
        const val FLOOR_RISE_DB_PER_SEC = 2.5
        const val FLOOR_CAP_RATIO = 0.46
        const val COH_GUARD_LO = 0.32
        const val COH_GUARD_HI = 0.68
        const val HARM_GUARD_LO = 0.18
        const val HARM_GUARD_HI = 0.48
        const val SYLL_HARM_FALLBACK_WEIGHT = 0.72
        const val SNR_GATE_BASE_LO = 2.0
        const val SNR_GATE_SYLL_LO_SHIFT = 0.75
        const val SNR_GATE_BASE_HI = 9.0
        const val SNR_GATE_SYLL_HI_SHIFT = 2.0
        const val BARK_MAX_UNMASK_BASE = 0.36
        const val BARK_MAX_UNMASK_CAP = 0.46
        const val PLANE_RECESS_SCALE = 0.20
        const val PLANE_RECESS_CAP = 0.30
        const val CENTER_FORMANT_BOOST = 0.24
        const val BARK_SIDE_REM_WEIGHT = 0.42
        const val BARK_MID_REM_WEIGHT = 0.32
    }

    /**
     * [LOOP 3] Strict Mode Isolation (`v66 Pur`, `Actuel`, `Aura Next`, `Custom`).
     * Every mode-dependent gain or feature flag MUST live in a frozen [ModeProfile] singleton
     * so changes to `NEXT` or `CUSTOM` can never leak into `V66` or `CURRENT`.
     */
    object L3_ModeIsolation {
        val V66 = ModeProfile(
            mode = AuraCalMode.V66,
            isNextOrCustom = false,
            isV66 = true,
            defaultSighDetail = 0.78,
            defaultAmbClarity = 0.86,
            defaultPlaneSep = 0.0,
            defaultSubImpact = 0.90,
            chestBodyScale = 0.72,
            chestExtraScale = 0.75,
            chestStaticRatio = 1.0,
            presenceScale = 0.90,
            breathModeScale = 0.70,
            domeAirModeScale = 0.75,
            widthV66Override = 0.85,
            roomModeScale = 0.85,
            midBaseGain = 1.00,
        )

        val CURRENT = ModeProfile(
            mode = AuraCalMode.CURRENT,
            isNextOrCustom = false,
            isV66 = false,
            defaultSighDetail = 1.00,
            defaultAmbClarity = 1.00,
            defaultPlaneSep = 1.00,
            defaultSubImpact = 1.00,
            chestBodyScale = 1.00,
            chestExtraScale = 1.00,
            chestStaticRatio = 1.0,
            presenceScale = 0.90,
            breathModeScale = 1.00,
            domeAirModeScale = 0.75,
            widthV66Override = -1.0,
            roomModeScale = 0.85,
            midBaseGain = 1.00,
        )

        val NEXT = ModeProfile(
            mode = AuraCalMode.NEXT,
            isNextOrCustom = true,
            isV66 = false,
            defaultSighDetail = 1.00,
            defaultAmbClarity = 1.00,
            defaultPlaneSep = 1.00,
            defaultSubImpact = 1.00,
            chestBodyScale = 1.00,
            chestExtraScale = 1.00,
            chestStaticRatio = 0.26,
            presenceScale = 1.16,
            breathModeScale = 1.00,
            domeAirModeScale = 1.12,
            widthV66Override = -1.0,
            roomModeScale = 1.12,
            midBaseGain = 1.06,
        )

        val CUSTOM = ModeProfile(
            mode = AuraCalMode.CUSTOM,
            isNextOrCustom = true,
            isV66 = false,
            defaultSighDetail = 1.00,
            defaultAmbClarity = 1.00,
            defaultPlaneSep = 1.00,
            defaultSubImpact = 1.00,
            chestBodyScale = 1.00,
            chestExtraScale = 1.00,
            chestStaticRatio = 0.26,
            presenceScale = 1.16,
            breathModeScale = 1.00,
            domeAirModeScale = 1.12,
            widthV66Override = -1.0,
            roomModeScale = 1.12,
            midBaseGain = 1.06,
        )

        fun forMode(mode: AuraCalMode): ModeProfile = when (mode) {
            AuraCalMode.V66 -> V66
            AuraCalMode.CURRENT -> CURRENT
            AuraCalMode.NEXT -> NEXT
            AuraCalMode.CUSTOM -> CUSTOM
        }
    }

    /**
     * [LOOP 4] Sub-Bass, Hilbert Quadrature Harmonics, Anti-Riser & Speaker Excursion Control.
     * Coupling: Higher sub/harmonic drive interacts directly with L7 (LR4 low-band headroom,
     * 44 Hz excursion guard, and 4x True-Peak limiter) and L1 (vocal chest masking if > 165 Hz).
     */
    object L4_SubBassAndExcursion {
        const val SUB_LOW_PASS_HZ = 105.0
        const val SUB_PHASE_LP_HZ = 98.0
        const val SUB_BAND_HPF_HZ = 32.0
        const val SUB_THIRD_LPF_HZ = 54.0
        const val NATURAL_MID_BASS_HZ = 128.0
        const val QUAD_HARM_BP_HZ = 96.0
        const val QUAD_HARM_BRICKWALL_HZ = 142.0
        const val IMPACT_HF_HPF_HZ = 2000.0
        const val SUB_INFRA_LP_HZ = 48.0

        const val RISER_VETO_DEPTH = 0.88
        const val RISER_VETO_MIN = 0.12
        const val HARM_SELF_BACKOFF_MAX = 0.35
        const val SUB_SUST_VOC_DUCK = 0.16
        const val SPK_SUB_BASE_TRIM = 0.89
        const val SPK_SUB_ARTIC_LIFT = 0.25
        const val SPK_SUB_RUMBLE_TRIM = 0.25
        const val SUB_LIM_BASE_CEIL = 0.60
        const val SUB_LIM_ARTIC_CEIL = 0.20
    }

    /**
     * [LOOP 5] Side Plane, Surgical 340 Hz–3.2 kHz Dialogue Priority, FDN, Blauert Rear/Dome & Dual-Band XTC.
     * Coupling: Side width & XTC projection feed L7 mid/high LR4 headroom and can mask centered
     * speech (L1) if vocal-band unmasking or XTC vocal ducking is weakened.
     */
    object L5_SideAndSpatial {
        const val SIDE_SUB_HP_HZ = 195.0
        const val SIDE_DOLBY_ENV_HZ = 280.0
        const val SIDE_MUD_HZ = 225.0
        const val SIDE_VOICE_BAND_HP_HZ = 340.0
        const val SIDE_VOICE_BAND_LP_HZ = 3200.0
        const val SIDE_LOW_MID_CLEAN_HZ = 285.0
        const val SIDE_SILK_AIR_HZ = 8500.0
        const val SIDE_SILK_AIR_DB = 1.05

        const val SIDE_MUD_BASE_CARVE = 0.05
        const val SIDE_MUD_EXTRA_SLOPE = 0.18
        const val SIDE_MUD_CARVE_CAP = 0.24
        const val SIDE_LOW_MID_CLEAN_MIX = 0.11
        const val SIDE_SILK_MIX_MAX = 0.72
        const val SIDE_MID_BAND_DUCK_BASE = 0.16
        const val SIDE_MID_BAND_DUCK_CAP = 0.22
        const val SIDE_MICRO_LIFT_MAX = 0.22
        const val DLG_PRIORITY_ROOM_DUCK = 0.09

        const val FDN_FB_CAP = 0.245
        const val REAR_VOC_DUCK = 0.16
        const val DOME_VOC_DUCK = 0.20
        const val XTC_EFF_MIX_CAP = 0.74
        const val XTC_VOC_DUCK = 0.18
        const val XTC_BAND_SAT_KNEE = 0.78
        const val XTC_OUT_SAT_KNEE = 0.85
        const val SIDE_BURST_BLOOM_SCALE = 0.85
        const val SIDE_BURST_VOC_DUCK = 0.85
    }

    /**
     * [LOOP 6] BS.1770-4 K-Weighted Equal-Loudness A/B Matcher.
     * Coupling: Reacts to every spectral boost in L1/L4/L5. If vocal compensation (`AB_VOC_AUTO_COMP`)
     * is misaligned with vocal EQ lift, sustained dialogue will slowly drift down or up.
     */
    object L6_Bs1770Match {
        const val REF_ALIGN_GAIN = 1.06
        const val VOC_MAN_PWR_COMP = 0.88
        const val VOC_AUTO_PWR_COMP = 0.28
        const val TARGET_MIN_DB = -2.0
        const val TARGET_MAX_DB = 2.2
        const val DEADBAND_DB = 0.25
        const val MAX_SLEW_DB_PER_SEC = 3.2
    }

    /**
     * [LOOP 7] 3-Band LR4 Crest-Adaptive Headroom, Speaker Excursion Guard, Ear-Fatigue Shield & 4x True-Peak Limiter.
     * Coupling: Final safety envelope protecting against intermodulation, cone bottoming (<44 Hz),
     * 3.1 kHz glare fatigue, and inter-sample clipping (> -1.0 dBTP).
     */
    object L7_HeadroomAndFatigue {
        const val HEADROOM_PRE_GAIN = 0.85
        const val LR4_LOW_HZ = 200.0
        const val LR4_HIGH_HZ = 4000.0
        const val TRUE_PEAK_CEIL_LIN = 0.8912509381337456 // Exact -1.000 dBTP (10^(-1/20))
        const val SOFT_LIMIT_KNEE = 0.895
        const val SOFT_LIMIT_HEAD = 0.095
        const val DC_BLOCKER_HZ = 5.3

        const val EXC_GUARD_LP_HZ = 44.0
        const val EXC_GUARD_MAX_TRIM = 0.65
        const val EXC_GUARD_LO = 0.18
        const val EXC_GUARD_HI = 0.38

        const val FATIGUE_BAND_HZ = 3100.0
        const val FATIGUE_BAND_Q = 1.05
        const val FATIGUE_MAX_CUT = 0.35
        const val FATIGUE_DRIVER_LO = 0.165
        const val FATIGUE_DRIVER_HI = 0.32
        const val CALM_AIR_HZ = 10000.0
        const val CALM_AIR_Q = 0.85
        const val CALM_AIR_DB = 0.90
        const val CALM_AIR_MAX_MIX = 0.72
    }
}

/**
 * Immutable calibration mode profile enforcing strict isolation between reference modes
 * ([AuraCalMode.V66], [AuraCalMode.CURRENT]) and active enhancement modes ([AuraCalMode.NEXT], [AuraCalMode.CUSTOM]).
 */
data class ModeProfile(
    val mode: AuraCalMode,
    val isNextOrCustom: Boolean,
    val isV66: Boolean,
    val defaultSighDetail: Double,
    val defaultAmbClarity: Double,
    val defaultPlaneSep: Double,
    val defaultSubImpact: Double,
    val chestBodyScale: Double,
    val chestExtraScale: Double,
    val chestStaticRatio: Double,
    val presenceScale: Double,
    val breathModeScale: Double,
    val domeAirModeScale: Double,
    val widthV66Override: Double,
    val roomModeScale: Double,
    val midBaseGain: Double,
)
