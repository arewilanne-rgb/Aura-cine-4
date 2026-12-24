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
        const val OFFCENTER_PURITY_FLOOR_NEXT = 0.22
        const val OFFCENTER_PURITY_SPAN_NEXT = 0.36
        const val HARM_WEIGHT_BASE = 0.25
        const val HARM_WEIGHT_SPAN = 0.75
        const val COH_WEIGHT_BASE = 0.30
        const val COH_WEIGHT_SPAN = 0.70
        const val COH_WEIGHT_BASE_NEXT = 0.48
        const val COH_WEIGHT_SPAN_NEXT = 0.52
        const val STFT_GATE_FUSE_WEIGHT = 0.85

        // 100%-series Vocal EQ anchors
        const val CHEST_HZ = 175.0
        const val CHEST_HZ_NEXT = 188.0
        const val CHEST_Q = 1.05
        const val CHEST_Q_NEXT = 0.85
        const val WARMTH_HZ = 330.0
        const val WARMTH_Q = 1.05
        const val WARMTH_Q_NEXT = 0.90
        const val V66_CLARITY_HZ = 1800.0
        const val V66_CLARITY_Q = 0.82
        const val CLARITY_MAX_DB_NEXT = 2.2
        const val PRESENCE_HZ = 2350.0
        const val PRESENCE_Q = 0.95
        const val PRESENCE_MAX_DB_NEXT = 3.6
        const val CHAR_PRESENCE_HZ = 2050.0
        const val CHAR_PRESENCE_Q = 0.95
        const val HARSH_GUARD_HZ = 3350.0
        const val HARSH_GUARD_Q = 1.55
        const val TENSION_GUARD_Q = 1.65
        const val TENSION_GUARD_MAX_CUT = 0.14 // ~-1.3 dB max dynamic dip only on vocal tension/screams

        // Adaptive vocal morphology tilt (Next/Custom only; 0.0 dB on V66/CURRENT)
        const val VOC_MORPH_LO_HZ = 185.0
        const val VOC_MORPH_LO_Q = 1.10
        const val VOC_MORPH_MID_HZ = 720.0
        const val VOC_MORPH_MID_Q = 0.90
        const val VOC_MORPH_BARITONE_CUT_DB = 1.10
        const val VOC_MORPH_THIN_LIFT_DB = 0.60

        // Speakers/headphones level-invariant organic vocal grain (bandpass isolated from 1 kHz), 6.7 kHz de-esser, 9.2 kHz breath
        const val GRAIN_BP_HZ = 245.0
        const val GRAIN_BP_Q = 1.10
        const val GRAIN_DC_HP_HZ = 120.0
        const val GRAIN_MIX = 0.022
        const val GRAIN_MIX_HERITAGE = 0.0
        const val GRAIN_MIX_HP = 0.0
        const val GRAIN_WHISPER_SCALE = 1.25
        const val GRAIN_SHOUT_SCALE = 0.55
        const val GRAIN_ENV_LO = 0.025
        const val GRAIN_ENV_HI = 0.140
        // Subtle level-homogeneous analog tape/console H2 luster on orchestral body (120-400 Hz; strictly 0 on pure sines, headphones & Heritage)
        const val ORCH_GRAIN_BP_HZ = 225.0
        const val ORCH_GRAIN_BP_Q = 0.85
        const val ORCH_GRAIN_HP_HZ = 160.0
        const val ORCH_GRAIN_MIX = 0.028
        const val ORCH_GRAIN_MIX_HERITAGE = 0.0
        const val ORCH_GRAIN_MIX_HP = 0.0
        // Acoustic micro-attack contrast preserver (1.2-6 kHz strings/pianos/footsteps) & black-silence floor gate
        const val MICRO_ATT_BP_HZ = 2600.0
        const val MICRO_ATT_BP_Q = 0.70
        const val MICRO_ATT_DECAY_MS = 18.0
        const val MICRO_ATT_MAX_GAIN = 0.21
        const val QUIET_FLOOR_LO_LIN = 0.0020 // -54 dBFS absolute black silence floor
        const val QUIET_FLOOR_HI_LIN = 0.0079 // -42 dBFS full open before whispers (-36 dBFS)
        const val SCENE_ARC_TC_SEC = 2.50
        const val SIB_BP_HZ = 6700.0
        const val SIB_BP_Q = 2.10
        const val SIB_DUCK_MAX = 0.26
        const val SIB_RATIO_LO_NEXT = 0.38
        const val SIB_RATIO_HI_NEXT = 0.80
        const val SIB_REL_SEC_NEXT = 0.032
        const val CHAR_LEVEL_TAU_SEC_NEXT = 0.055
        const val INTIMATE_BREATH_HZ = 9200.0
        const val INTIMATE_BREATH_Q = 1.40
        const val INTIMATE_BREATH_MIX = 0.145

        // Speech-gated adaptive "Caractère Voix" lift (all modes)
        const val CHAR_LEVEL_POS_SLOPE_DB = 2.45
        const val CHAR_LEVEL_POS_MAX_DB = 3.0
        const val CHAR_LEVEL_NEG_SLOPE_DB = 1.90
        const val CHAR_LEVEL_NEG_MIN_DB = -2.0
        const val CHAR_CHEST_SLOPE_DB = 5.2
        const val CHAR_WARMTH_SLOPE_DB = 4.2
        const val CHAR_PRES_SLOPE_DB = 2.2

        // Syllabic-speech-gated Soft-Voice Consistency Lift (Next/Custom only; 0.0 dB on V66/CURRENT, silence, pure tones & loud speech)
        const val SOFT_VOC_LIFT_MAX_DB = 2.8
        const val SOFT_VOC_PRES_MAX_DB = 0.85
        const val SOFT_VOC_ENV_LO = 0.032
        const val SOFT_VOC_ENV_HI = 0.105
        const val SOFT_VOC_ATK_SEC = 0.055
        const val SOFT_VOC_FAST_ATK_SEC = 0.022
        const val SOFT_VOC_REL_SEC = 0.160

        // Speech-gated Vocal Naturalness refinement (Next Heritage HP & Sur-Mesure HP only; 0.0 on V66/CURRENT/HP)
        const val VOC_NAT_AIR_START_HZ = 4600.0
        const val VOC_NAT_AIR_MAX_DB = 1.85
        const val VOC_NAT_WARM_CUST_DB = 0.85
        const val VOC_NAT_WARM_HER_DB = 0.50
        const val VOC_NAT_LOW_CUT_MAX = 0.88
        const val VOC_NAT_CLEAN_BASS_GUARD = 0.55
        const val VOC_NAT_SING_SYLL_LO = 0.14
        const val VOC_NAT_SING_SYLL_HI = 0.30
    }

    /**
     * [LOOP 1B] Next 11 Héritage Dynamic Parity Envelopes (Native <-> WebView).
     * Strictly active ONLY on `AuraCalMode.NEXT` with built-in speakers (`!isExternalEffective`);
     * strictly 0.0 on `V66`, `CURRENT`, `CUSTOM`, and headphones.
     */
    object L1b_Heritage {
        const val REL_GAIN_DB = -6.0
        const val REL_GAIN_LIN = 0.5011872336272722 // 10^(-6/20)
        const val MOTION_ATK_MS = 35.0
        const val MOTION_REL_MS = 220.0
        const val DEPTH_ATK_MS = 65.0
        const val DEPTH_REL_MS = 320.0
        const val IMPACT_ATK_MS = 8.0
        const val IMPACT_REL_MS = 160.0
        const val MOTION_WIDTH_LIFT = 0.055
        const val DEPTH_ROOM_LIFT = 0.060
        const val IMPACT_PUNCH_LIFT = 0.14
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
        const val SUB_LIM_BASE_CEIL = 0.62
        const val SUB_LIM_ARTIC_CEIL = 0.19
        const val POST_IMPACT_BREATH_MS = 130.0
        const val POST_IMPACT_BREATH_DEPTH = 0.34
        const val SPK_IMD_SUB_TRIM = 0.24
        const val SPK_IMD_H2_TRANSFER = 0.18
        const val LFE_SUB_FEED_SPK = 0.35
        const val LFE_SUB_FEED_HP = 0.50
        // Psychoacoustic Cinema Punch (40-70 ms around 65-130 Hz + H2 peak on anti-riser-filtered percussive impacts; 0 <40 Hz excursion)
        const val CINEMA_PUNCH_BP_HZ = 92.0
        const val CINEMA_PUNCH_BP_Q = 1.45
        const val CINEMA_PUNCH_H2_BP_HZ = 175.0
        const val CINEMA_PUNCH_H2_BP_Q = 1.10
        const val CINEMA_PUNCH_ATK_MS = 1.0
        const val CINEMA_PUNCH_DECAY_MS = 62.0
        const val CINEMA_PUNCH_FUND_MIX = 0.48
        const val CINEMA_PUNCH_H2_MIX = 0.18
        const val CINEMA_PUNCH_HP_SCALE = 0.72
        const val CINEMA_PUNCH_DLG_DUCK = 0.62
    }

    /**
     * [LOOP 5] Side Plane, Surgical 340 Hz–3.2 kHz Dialogue Priority, 8x8 FDN, Blauert Rear/Dome & Dual-Band XTC.
     * Coupling: Side width & XTC projection feed L7 mid/high LR4 headroom and can mask centered
     * speech (L1) if vocal-band unmasking or XTC vocal ducking is weakened.
     */
    object L5_SideAndSpatial {
        const val SIDE_SUB_HP_HZ = 195.0
        const val SIDE_DOLBY_ENV_HZ = 280.0
        const val SIDE_MUD_HZ = 225.0
        const val SIDE_VOICE_BAND_HP_HZ = 480.0
        const val SIDE_VOICE_BAND_LP_HZ = 2800.0
        const val SIDE_VOC_SPLIT1_HZ = 800.0
        const val SIDE_VOC_SPLIT2_HZ = 1900.0
        const val SIDE_CRADLE_CALM_CAP = 0.22
        const val SIDE_CRADLE_BATTLE_CAP = 0.42
        const val SIDE_LOW_MID_CLEAN_HZ = 285.0
        const val SIDE_SILK_AIR_HZ = 8500.0
        const val SIDE_SILK_AIR_DB = 1.05

        const val SIDE_MUD_BASE_CARVE = 0.09
        const val SIDE_MUD_EXTRA_SLOPE = 0.22
        const val SIDE_MUD_CARVE_CAP = 0.28
        const val SIDE_LOW_MID_CLEAN_MIX = 0.13
        const val SIDE_SILK_MIX_MAX = 0.72
        const val SIDE_MID_BAND_DUCK_BASE = 0.24
        const val SIDE_MID_BAND_DUCK_CAP = 0.31
        const val SIDE_MICRO_LIFT_MAX = 0.22
        const val DLG_PRIORITY_ROOM_DUCK = 0.09

        const val FDN_FB_CAP = 0.44
        const val FDN_MOD_HZ = 0.35
        const val FDN_MOD_DEPTH_MS = 0.25
        const val FDN_PREDELAY_SEC = 0.022
        const val FDN_AIR_LP_HZ = 6000.0
        const val FDN_AIR_LP_MIN_HZ = 3300.0
        const val FDN_AIR_LP_MAX_HZ = 6400.0
        const val AMB_DRIFT_HZ = 0.035
        const val AMB_DRIFT_DEPTH = 0.03
        const val ER_SCENE_DEPTH_SPAN = 0.14
        // Dynamic Stage Bloom on orchestral climaxes outside dialogue (+14..15% Plan 3 diffuse & aerial dome)
        const val STAGE_BLOOM_RISE_TC_SEC = 1.15
        const val STAGE_BLOOM_FALL_TC_SEC = 0.65
        const val STAGE_BLOOM_DLG_FALL_TC_SEC = 0.35
        const val STAGE_BLOOM_PLAN3_MAX = 0.14
        const val STAGE_BLOOM_DOME_MAX = 0.15
        const val REAR_VOC_DUCK = 0.16
        const val DOME_VOC_DUCK = 0.28
        const val DOME_HP_HZ_NEXT = 4200.0
        const val ER_TAP1_SEC = 0.0132
        const val ER_TAP2_SEC = 0.0204
        const val ER_TAP3_SEC = 0.0258
        const val ER_AIR_LP_HZ = 5200.0
        const val MID_EARLY_FLOOR_MIN = 0.12
        const val MID_EARLY_FLOOR_MAX = 0.17
        const val MID_EARLY_AIR_LP_HZ = 3900.0
        const val MID_EARLY_TAP_L_SEC = 0.0068
        const val MID_EARLY_TAP_R_SEC = 0.0114
        const val VOC_HALO_MIX = 0.095
        const val VOC_HALO_HP_HZ = 280.0
        const val VOC_HALO_LP_HZ = 2900.0
        const val VOC_HALO_TAP_L_SEC = 0.0158
        const val VOC_HALO_TAP_R_SEC = 0.0218
        const val DEBOX_CENTER_HZ = 1950.0
        const val DEBOX_Q = 1.65
        const val DEBOX_BODY_HZ = 620.0
        const val DEBOX_MAX_CUT = 0.17
        const val DEBOX_RATIO_LO = 0.82
        const val DEBOX_RATIO_HI = 1.30
        const val DEBOX_ATK_MS = 45.0
        const val DEBOX_REL_MS = 240.0
        const val XTC_EFF_MIX_CAP = 0.82
        const val XTC_RAW_MIX_CAP = 0.72
        const val XTC_LO_LP_HZ = 880.0
        const val XTC_LO_GAIN_SCALE = 0.96
        const val XTC_LO_GAIN_CAP = 0.66
        const val XTC_HI_GAIN_SCALE = 0.62
        const val XTC_HI_GAIN_CAP = 0.42
        const val XTC_HI_SHADOW_LANDSCAPE_HZ = 2850.0
        const val XTC_HI_SHADOW_PORTRAIT_HZ = 2450.0
        const val XTC_COMB_NOTCH_DB = -2.0
        const val XTC_COMB_NOTCH_Q = 1.50
        const val XTC_VOC_DUCK = 0.18
        const val XTC_BAND_SAT_KNEE = 0.78
        const val XTC_OUT_SAT_KNEE = 0.85
        const val XTC_OFFAXIS_METERS = 0.14
        const val XTC_OFFAXIS_FADE_MS = 400.0
        const val BS2B_LP_HZ = 700.0
        const val BS2B_BLEED_LIN = 0.28183829312644537 // -11 dB gentle crossfeed
        const val SIDE_BURST_BLOOM_SCALE = 0.68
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
        const val VOC_AUTO_PWR_COMP = 0.15
        const val TARGET_MIN_DB = -2.0
        const val TARGET_MAX_DB = 2.2
        const val DEADBAND_DB = 0.25
        const val MAX_SLEW_DB_PER_SEC = 3.2
        const val QUIET_RELIEF_MAX = 0.72
        const val QUIET_RELIEF_ATK_SEC = 0.120
        const val QUIET_RELIEF_REL_SEC = 0.350
    }

    /**
     * [LOOP 7] 3-Band LR4 Crest-Adaptive Headroom, Speaker Excursion Guard, Long-Duration Ear-Fatigue Shield & 4x True-Peak Limiter.
     * Coupling: Final safety envelope protecting against intermodulation, cone bottoming (<44 Hz),
     * 3.1/3.4 kHz glare & 5.0 kHz bite fatigue, cumulative dose overload, and inter-sample clipping (> -1.0 dBTP).
     */
    object L7_HeadroomAndFatigue {
        const val HEADROOM_PRE_GAIN = 0.85
        const val LR4_LOW_HZ = 200.0
        const val LR4_HIGH_HZ = 4000.0
        const val TRUE_PEAK_CEIL_LIN = 0.8750 // -1.160 dBTP strict ceiling on Next/Custom (<= -1.15 dBTP)
        const val SOFT_LIMIT_KNEE = 0.895
        const val SOFT_LIMIT_HEAD = 0.095
        const val SOFT_LIMIT_KNEE_NEXT = 0.8752 // Strictly above TRUE_PEAK_CEIL_LIN so limiter works ONLY on true peaks
        const val SOFT_LIMIT_HEAD_NEXT = 0.006
        const val DC_BLOCKER_HZ = 5.3

        // Program-dependent dual-time-constant True-Peak release & climax internal headroom ease
        const val LIM_FAST_REL_MS = 20.0
        const val LIM_SLOW_REL_MS = 250.0
        const val LIM_HOLD_TRANSITION_MS = 15.0
        const val CLIMAX_HEADROOM_BONUS = 0.10

        const val EXC_GUARD_LP_HZ = 44.0
        const val EXC_GUARD_MAX_TRIM = 0.65
        const val EXC_GUARD_LO = 0.18
        const val EXC_GUARD_HI = 0.38

        // Speaker 3.1 kHz & Headphone 3.4 kHz fatigue shields
        const val FATIGUE_BAND_HZ = 3100.0
        const val FATIGUE_BAND_Q = 1.05
        const val FATIGUE_MAX_CUT = 0.35
        const val FATIGUE_DRIVER_LO = 0.165
        const val FATIGUE_DRIVER_HI = 0.32

        const val FATIGUE_HP_BAND_HZ = 3400.0
        const val FATIGUE_HP_BAND_Q = 1.10
        const val FATIGUE_HP_MAX_CUT = 0.25 // ~-2.5 dB max
        const val FATIGUE_HP_DRIVER_LO = 0.208 // +2.0 dB higher threshold than speakers
        const val FATIGUE_HP_DRIVER_HI = 0.40

        // Surgical 5.0 kHz "bite" guard (only on sustained harsh HF/mid ratio; preserves 9 ms brass transients & 3.2 kHz XTC)
        const val BITE_GUARD_HZ = 5000.0
        const val BITE_GUARD_Q = 1.40
        const val BITE_MAX_CUT = 0.22 // ~-2.2 dB max
        const val BITE_ATK_MS = 35.0
        const val BITE_REL_MS = 160.0

        // Strict cumulative 2.5–7 kHz anti-fatigue cut ceilings (keeps treble open & airy across 2h30 sessions)
        const val MAX_CUMULATIVE_FATIGUE_CUT_SPK = 0.365 // strictly <= -4.00 dB max cumulative cut on speakers
        const val MAX_CUMULATIVE_FATIGUE_CUT_HP = 0.288 // strictly <= -3.00 dB max cumulative cut on headphones

        // Stereo independent L/R 6.6 kHz headphone de-esser
        const val DEESS_HP_HZ = 6600.0
        const val DEESS_HP_Q = 2.10
        const val DEESS_HP_MAX_CUT = 0.26

        // Cumulative long-duration ear-fatigue dose integrator
        const val DOSE_TAU_UP_S = 30.0
        const val DOSE_TAU_DOWN_S = 18.0
        const val DOSE_REF_LIN = 0.12589254117941673 // -18 dBFS equivalent sustained 2.2-5.8 kHz
        const val DOSE_MAX_THRESH_SHIFT = 0.16 // Up to -1.5 dB lower fatigue threshold
        const val DOSE_MAX_TILT_CUT = 0.13 // Up to -1.2 dB gentle >3 kHz shelf softening

        const val CALM_AIR_HZ = 10000.0
        const val CALM_AIR_Q = 0.85
        const val CALM_AIR_DB = 0.90
        const val CALM_AIR_MAX_MIX = 0.72
    }

    /**
     * [LOOP 8] Real-Time Stream Quality Profiler (Next 11 Héritage & Sur-Mesure only; frozen < -42 dBFS, 0 latency).
     * Mirrors WebView `TUNING.streamAdapt` so local/native and streaming videos receive consistent automatic polish.
     */
    object L8_StreamAdapt {
        const val ACT_FLOOR_DB = -42.0
        const val LUFS_TC_SEC = 3.6
        const val FEAT_TC_SEC = 2.8
        const val VOC_TC_SEC = 2.6
        const val OBS_TC_SEC = 0.85
        const val OUT_ATK_SEC = 0.45
        const val OUT_REL_SEC = 0.90
        const val RESET_REL_SEC = 0.14
        const val LUFS_LO_DEAD = -20.5
        const val LUFS_HI_DEAD = -15.0
        const val LUFS_LO_FULL = -28.0
        const val LUFS_HI_FULL = -9.5
        const val MACRO_MAX_DB = 2.2
        const val VOC_LIFT_MAX_DB = 2.2
        const val HARSH_THR_DROP_MAX = 0.24
        const val WIDTH_OPEN_MAX = 0.30
        const val DYN_LIFT_MAX = 0.20
        const val DEMUD_HZ = 235.0
        const val DEMUD_Q = 1.15
        const val DEMUD_MAX_CUT = 0.19
    }

    /**
     * [LOOP 9] Automatic Pure-Music Morphing (`musicPureScore` in 0..1; Next 11 Héritage & Sur-Mesure only).
     * Slow rise (1.20 s) prevents film score stingers from diluting dialogue focus; fast retreat (0.25 s)
     * immediately restores cinema vocal priority on dry speech.
     */
    object L9_MusicPure {
        const val RISE_TC_SEC = 1.20
        const val FALL_TC_SEC = 0.25
        const val BARK_DUCK_EASE = 0.70
        const val MUD_CARVE_EASE = 0.60
        const val HARM_EXCITER_EASE = 0.45
        const val XTC_HI_EASE = 0.12
    }

    /**
     * [LOOP 10] On-Device Real-Time AI 4-Stem Separation (`AuraStemNet-v2` GRU-64 INT8 on NPU/NNAPI; Next & Custom only).
     * Strictly 0.0 on frozen reference modes `V66` and `CURRENT`.
     * Routes 4 clean separated stems:
     *  1. Pure Voice -> VocalPlane battle protection, 1.65 kHz spoken de-masker & dedicated micro-ER room anchor (0% FDN/music bleed)
     *  2. Pure SFX -> Aggressive Dual-Band XTC, clean tablet bass & off-screen lateral reflections (0% voice/orchestra touch)
     *  3. Pure Orchestra/Music -> 100% free stereo width, clean tablet bass, analog tape H2 grain & Dynamic Stage Bloom
     *  4. Pure Ambience/Rain/Crowd -> Direct 8x8 Sylvester-Hadamard FDN & Blauert vertical overhead dome
     */
    object L10_Neural4Stem {
        const val SIMULT_BLEND = 0.68
        const val VOICE_BATTLE_PROTECT_BOOST = 0.32
        const val VOICE_MICRO_ER_BOOST = 0.36
        const val SFX_XTC_PROJ_BOOST = 0.46
        const val SFX_LATERAL_ER_BOOST = 0.52
        const val MUSIC_WIDTH_FREE_BOOST = 0.16
        const val MUSIC_GRAIN_FREE_BOOST = 0.38
        const val MUSIC_STAGE_BLOOM_BOOST = 0.24
        const val AMB_FDN_ROUTE_BOOST = 0.44
        const val AMB_DOME_ROUTE_BOOST = 0.48
        // Neural Engine v2: Clean Deep Tablet Bass (60-138 Hz), 225 Hz Overlap Anti-Mud & 1.65 kHz Spoken Voice De-Masker
        const val CLEAN_BASS_HPF_HZ = 60.0
        const val CLEAN_BASS_LPF_HZ = 138.0
        const val CLEAN_BASS_FUND_GAIN = 0.15
        const val CLEAN_BASS_H2_GAIN = 0.08
        const val ANTI_MUD_HZ = 225.0
        const val ANTI_MUD_Q = 1.35
        const val ANTI_MUD_SIDE_CUT_MAX = 0.24
        const val ANTI_MUD_MID_CUT_MAX = 0.09
        const val VOICE_DEMASK_HZ = 1650.0
        const val VOICE_DEMASK_Q = 1.15
        const val VOICE_DEMASK_MAX_GAIN = 0.215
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
