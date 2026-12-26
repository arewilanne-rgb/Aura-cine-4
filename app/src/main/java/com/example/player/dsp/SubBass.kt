package com.example.player.dsp

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.sqrt

/**
 * Sub-Bass & Impact Shaping stage:
 * - Clean 2nd-order 105 Hz low-pass sub path (zero bleed into >165 Hz vocal zone)
 * - Broadband 8th-order Hilbert Quadrature Bass Harmonics (`35–105 Hz` at 90° ± 1.5°):
 *   pitch-faithful, phase-locked 2nd harmonic across every bass note + `<56 Hz`-only 3rd harmonic,
 *   followed by a 4th-order 158 Hz brickwall low-pass so harmonics stay strictly `< 165 Hz` (zero 222 Hz vocal chest bleed)
 * - Anti-Riser discriminator (`riserRamp` / `riserVeto`) + > 2 kHz spectral rise verifier rejecting low-only swells
 * - Independent `impactAttackMs` (3–10 ms transient front) and `impactBodyMs` (40–120 ms physical tail)
 * - Dedicated Anti-IMD Sub-Bus limiter protecting vocal intelligibility on heavy peaks
 */
class SubBass : DspStage {
    private val subLowPass = StereoBiquad()
    // 1st-order 110 Hz phase-coherent LPF (<44° shift across 20–105 Hz) for constructive sub reinforcement without broadband dispersion
    private var subPhaseLpL = 0.0
    private var subPhaseLpR = 0.0
    private var subPhaseLpA = 0.0143
    private val subBandHpf = MonoBiquad()
    private val subThirdLpf = MonoBiquad()
    private val naturalMidBassBp = MonoBiquad()
    val hilbertSplitter = HilbertSubPhaseSplitter()
    private val hilbertThird = HilbertSubPhaseSplitter()
    private val quadHarmBp = MonoBiquad()
    private val quadHarmLpf1 = MonoBiquad()
    private val quadHarmLpf2 = MonoBiquad()
    private val impactHfHpf = MonoBiquad()
    private val subInfraLp = MonoBiquad()
    private val tabletDemudBand = StereoBiquad()
    // [BOOST+ Piste 2] Psychoacoustic Cinema Punch (65-130 Hz transient body + 130-240 Hz even-harmonic peak)
    private val cinemaPunchBp = MonoBiquad()
    private val cinemaPunchH2Bp = MonoBiquad()
    // [LOOP 10 v2] Clean Deep Tablet Bass (60-138 Hz; single 2nd-order HPF + 2nd-order LPF gives ~+20 deg net phase
    // at 78 Hz for constructive parallel summation with mid, while excSafe gates <48 Hz excursion to 0 dB)
    private val cleanBassHpf1 = MonoBiquad()
    private val cleanBassLpf = MonoBiquad()
    private val cleanBassHarmBp = MonoBiquad()

    private var sampleRateHz = 48000.0
    private var fastAtk = 0.005; private var fastRel = 0.0003
    private var medAtk = 0.001; private var medRel = 0.00025
    private var slowAlpha = 0.00003
    private var hfFastAtk = 0.007; private var hfFastRel = 0.0005; private var hfSlowAlpha = 0.0001
    private var hfHoldDecay = 0.9998
    private var subFastAtk = 0.009; private var subFastRel = 0.00065
    private var subSlowA = 0.0003; private var subArticDec = 0.9996
    private var subLimRel = 0.0005
    private var excAtk = 0.0026; private var excRel = 0.00022
    private var bassSenseAtk = 0.0017; private var bassSenseRel = 0.00025
    private var postImpactHoldDecay = 0.9998
    private var subBreathAtk = 0.0009; private var subBreathRel = 0.0035
    private var cpAtk = 0.008; private var cpDec = 0.9996
    private var cpSigAtk = 0.005; private var cpSigRel = 0.0004
    private var cinemaPunchEnv = 0.0; private var cpSigEnv = 0.0
    private var sfxLoFast = 0.0; private var sfxLoSlow = 0.0
    private var sfxLoFastAtk = 0.0; private var sfxLoFastRel = 0.0; private var sfxLoSlowA = 0.0

    private var fastEnv = 0.0
    private var medEnv = 0.0
    private var slowEnv = 0.0
    private var riserRamp = 0.0
    private var hfFastEnv = 0.0
    private var hfSlowEnv = 0.0
    private var hfFrontHold = 0.0
    private var impactAtkEnv = 0.0
    private var impactBodyEnv = 0.0
    private var postImpactPeak = 0.0
    private var subBreathDuck = 0.0
    private var subArticFast = 0.0
    private var subArticSlow = 0.0
    private var subArticEnv = 0.0
    private var excursionEnv = 0.0
    private var cleanBassFundEnv = 0.0
    private var stemBassNonVocEnv = 0.0
    private var subFundEnv = 0.0
    private var midBassEnv = 0.0
    private var subLimGain = 1.0

    // Cached split impact alphas (recomputed only when sliders change)
    private var cachedAttackMs = -1.0
    private var cachedBodyMs = -1.0
    private var impactAtkAlpha = 0.0035
    private var impactAtkRelAlpha = 0.001
    private var impactBodyAtkAlpha = 0.0015
    private var impactBodyRelAlpha = 0.0003

    var lastHfFrontConf: Double = 0.0
        private set
    var lastHarmBackoff: Double = 1.0
        private set
    var lastCinemaPunchEnv: Double = 0.0
        private set

    override fun prepare(sampleRateHz: Double) {
        this.sampleRateHz = sampleRateHz
        val l4 = DspTuning.L4_SubBassAndExcursion
        // 2nd-order 105 Hz LPF for harmonic synthesis + 1st-order 98 Hz phase-coherent LPF for constructive direct sub addition
        subLowPass.setLowPass(sampleRateHz, l4.SUB_LOW_PASS_HZ, 0.7071067811865476)
        subPhaseLpA = 1.0 - exp(-2.0 * PI * l4.SUB_PHASE_LP_HZ / sampleRateHz)
        subBandHpf.setHighPass(sampleRateHz, l4.SUB_BAND_HPF_HZ, 0.7071)
        // Only sub-fundamentals < 54 Hz feed 3rd harmonic so 3*f0 stays strictly <= 162 Hz (never 222 Hz chest!)
        subThirdLpf.setLowPass(sampleRateHz, l4.SUB_THIRD_LPF_HZ, 0.7071)
        // Senses existing natural 90–170 Hz mid-bass richness so synthetic harmonics self-reduce when unnecessary
        naturalMidBassBp.setBandPass(sampleRateHz, l4.NATURAL_MID_BASS_HZ, 1.15)
        hilbertSplitter.configure(sampleRateHz)
        hilbertThird.configure(sampleRateHz)
        quadHarmBp.setBandPass(sampleRateHz, l4.QUAD_HARM_BP_HZ, 1.05)
        // 4th-order LR/Butterworth 142 Hz brickwall filter focuses physical bass in 75–135 Hz with zero vocal chest bleed
        quadHarmLpf1.setLowPass(sampleRateHz, l4.QUAD_HARM_BRICKWALL_HZ, 0.7071)
        quadHarmLpf2.setLowPass(sampleRateHz, l4.QUAD_HARM_BRICKWALL_HZ, 0.7071)
        // > 2 kHz spectral rise verifier confirming wide-band impact front (rejects low-only swells)
        impactHfHpf.setHighPass(sampleRateHz, l4.IMPACT_HF_HPF_HZ, 0.7071)
        // < 48 Hz infrasonic excursion monitor for small tablet speakers
        subInfraLp.setLowPass(sampleRateHz, l4.SUB_INFRA_LP_HZ, 0.7071)
        tabletDemudBand.setBandPass(sampleRateHz, DspTuning.L8_StreamAdapt.DEMUD_HZ, DspTuning.L8_StreamAdapt.DEMUD_Q)
        cinemaPunchBp.setBandPass(sampleRateHz, l4.CINEMA_PUNCH_BP_HZ, l4.CINEMA_PUNCH_BP_Q)
        cinemaPunchH2Bp.setBandPass(sampleRateHz, l4.CINEMA_PUNCH_H2_BP_HZ, l4.CINEMA_PUNCH_H2_BP_Q)
        val l10 = DspTuning.L10_Neural4Stem
        cleanBassHpf1.setHighPass(sampleRateHz, l10.CLEAN_BASS_HPF_HZ, 0.7071)
        cleanBassLpf.setLowPass(sampleRateHz, l10.CLEAN_BASS_LPF_HZ, 0.7071)
        cleanBassHarmBp.setBandPass(sampleRateHz, 165.0, 1.15)
        cpAtk = 1.0 - exp(-1.0 / (sampleRateHz * l4.CINEMA_PUNCH_ATK_MS * 0.001))
        cpDec = exp(-1.0 / (sampleRateHz * l4.CINEMA_PUNCH_DECAY_MS * 0.001))
        cpSigAtk = 1.0 - exp(-1.0 / (sampleRateHz * 0.004))
        cpSigRel = 1.0 - exp(-1.0 / (sampleRateHz * 0.050))
        sfxLoFastAtk = 1.0 - exp(-1.0 / (sampleRateHz * 0.0015))
        sfxLoFastRel = 1.0 - exp(-1.0 / (sampleRateHz * 0.018))
        sfxLoSlowA = 1.0 - exp(-1.0 / (sampleRateHz * 0.065))

        fastAtk = 1.0 - exp(-1.0 / (sampleRateHz * 0.004))
        fastRel = 1.0 - exp(-1.0 / (sampleRateHz * 0.075))
        medAtk = 1.0 - exp(-1.0 / (sampleRateHz * 0.018))
        medRel = 1.0 - exp(-1.0 / (sampleRateHz * 0.085))
        slowAlpha = 1.0 - exp(-1.0 / (sampleRateHz * 0.700))

        hfFastAtk = 1.0 - exp(-1.0 / (sampleRateHz * 0.003))
        hfFastRel = 1.0 - exp(-1.0 / (sampleRateHz * 0.042))
        hfSlowAlpha = 1.0 - exp(-1.0 / (sampleRateHz * 0.180))
        hfHoldDecay = exp(-1.0 / (sampleRateHz * 0.110))

        subFastAtk = 1.0 - exp(-1.0 / (sampleRateHz * 0.0022))
        subFastRel = 1.0 - exp(-1.0 / (sampleRateHz * 0.032))
        subSlowA = 1.0 - exp(-1.0 / (sampleRateHz * 0.068))
        subArticDec = exp(-1.0 / (sampleRateHz * 0.055))
        subLimRel = 1.0 - exp(-1.0 / (sampleRateHz * 0.042))
        excAtk = 1.0 - exp(-1.0 / (sampleRateHz * 0.008))
        excRel = 1.0 - exp(-1.0 / (sampleRateHz * 0.095))
        bassSenseAtk = 1.0 - exp(-1.0 / (sampleRateHz * 0.012))
        bassSenseRel = 1.0 - exp(-1.0 / (sampleRateHz * 0.085))
        postImpactHoldDecay = exp(-1.0 / (sampleRateHz * l4.POST_IMPACT_BREATH_MS * 0.001))
        subBreathAtk = 1.0 - exp(-1.0 / (sampleRateHz * 0.022))
        subBreathRel = 1.0 - exp(-1.0 / (sampleRateHz * 0.006))

        cachedAttackMs = -1.0
        cachedBodyMs = -1.0
        updateImpactTimes(6.0, 75.0)
        reset()
    }

    override fun reset() {
        subLowPass.resetState()
        subPhaseLpL = 0.0
        subPhaseLpR = 0.0
        subBandHpf.resetState()
        subThirdLpf.resetState()
        naturalMidBassBp.resetState()
        hilbertSplitter.resetState()
        hilbertThird.resetState()
        quadHarmBp.resetState()
        quadHarmLpf1.resetState()
        quadHarmLpf2.resetState()
        impactHfHpf.resetState()
        subInfraLp.resetState()
        tabletDemudBand.resetState()
        cinemaPunchBp.resetState()
        cinemaPunchH2Bp.resetState()
        cleanBassHpf1.resetState()
        cleanBassLpf.resetState()
        cleanBassHarmBp.resetState()
        cinemaPunchEnv = 0.0; cpSigEnv = 0.0; lastCinemaPunchEnv = 0.0
        sfxLoFast = 0.0; sfxLoSlow = 0.0
        fastEnv = 0.0; medEnv = 0.0; slowEnv = 0.0; riserRamp = 0.0
        hfFastEnv = 0.0; hfSlowEnv = 0.0; hfFrontHold = 0.0; lastHfFrontConf = 0.0
        impactAtkEnv = 0.0; impactBodyEnv = 0.0
        postImpactPeak = 0.0; subBreathDuck = 0.0
        subArticFast = 0.0; subArticSlow = 0.0; subArticEnv = 0.0
        excursionEnv = 0.0; cleanBassFundEnv = 0.0; stemBassNonVocEnv = 0.0; subFundEnv = 0.0; midBassEnv = 0.0; lastHarmBackoff = 1.0
        subLimGain = 1.0
    }

    fun updateImpactTimes(attackMs: Double, bodyMs: Double) {
        val atk = attackMs.coerceIn(3.0, 10.0)
        val body = bodyMs.coerceIn(40.0, 120.0)
        if (atk != cachedAttackMs) {
            cachedAttackMs = atk
            impactAtkAlpha = 1.0 - exp(-1.0 / (sampleRateHz * atk * 0.001))
            impactAtkRelAlpha = 1.0 - exp(-1.0 / (sampleRateHz * (atk * 2.8) * 0.001))
        }
        if (body != cachedBodyMs) {
            cachedBodyMs = body
            impactBodyAtkAlpha = 1.0 - exp(-1.0 / (sampleRateHz * 0.0045))
            impactBodyRelAlpha = 1.0 - exp(-1.0 / (sampleRateHz * body * 0.001))
        }
    }

    override fun process(frame: DspFrame) {
        val isNextOrCustom = frame.isNextOrCustom
        val vocGate = frame.vocGateSmooth
        val absMid = abs(frame.mid)
        val absSide = abs(frame.side)
        val monoAbs = absMid + 0.35 * absSide

        // 1. Anti-Riser envelope tracker
        fastEnv += (if (monoAbs > fastEnv) fastAtk else fastRel) * (monoAbs - fastEnv)
        medEnv += (if (monoAbs > medEnv) medAtk else medRel) * (monoAbs - medEnv)
        slowEnv += slowAlpha * (monoAbs - slowEnv)

        val midOverSlow = medEnv / (slowEnv + 0.0025)
        val fastOverMed = fastEnv / (medEnv + 0.0025)
        if (fastOverMed > 1.48) {
            riserRamp *= 0.35
        } else {
            val rampTarget = if (slowEnv > 0.018 && midOverSlow > 1.12 && fastOverMed < 1.32) {
                ((midOverSlow - 1.12) / 0.32).coerceIn(0.0, 1.0)
            } else {
                0.0
            }
            riserRamp += medAtk * (rampTarget - riserRamp)
        }
        val l4 = DspTuning.L4_SubBassAndExcursion
        val riserVeto = if (isNextOrCustom) {
            (1.0 - l4.RISER_VETO_DEPTH * smoothStep(0.18, 0.56, riserRamp)).coerceIn(l4.RISER_VETO_MIN, 1.0)
        } else {
            1.0
        }
        frame.riserVeto = riserVeto

        // 2. > 2 kHz wide-band spectral rise verifier (confirms real transient impact, rejects pure low swells)
        val hfSig = impactHfHpf.process(frame.mid + 0.55 * frame.side)
        val hfAbs = abs(hfSig)
        hfFastEnv += (if (hfAbs > hfFastEnv) hfFastAtk else hfFastRel) * (hfAbs - hfFastEnv)
        hfSlowEnv += hfSlowAlpha * (hfAbs - hfSlowEnv)
        val hfRiseRatio = hfFastEnv / (hfSlowEnv + 0.0015)
        val hfInstConf = smoothStep(0.0022, 0.0095, hfFastEnv) * smoothStep(1.18, 1.75, hfRiseRatio)
        hfFrontHold = if (hfInstConf > hfFrontHold) hfInstConf else hfFrontHold * hfHoldDecay
        val hfFrontGate = if (isNextOrCustom) hfFrontHold else 1.0
        lastHfFrontConf = hfFrontGate

        // 3. Split Impact Attack (3-10 ms) & Body (40-120 ms)
        val isImpact = fastEnv > slowEnv * 1.45 && fastEnv > 0.045 && riserVeto > 0.45 &&
            (!isNextOrCustom || hfFrontGate > 0.20)
        val impactSurge = if (isImpact) {
            ((fastEnv / (slowEnv + 0.015) - 1.45) / 1.80).coerceIn(0.0, 1.0)
        } else {
            0.0
        }
        val rawImpactDrive = if (isImpact) {
            frame.punchScale * frame.autoPunchMul * riserVeto * impactSurge * (0.25 + 0.75 * hfFrontGate)
        } else {
            0.0
        }
        val attackSharpness = (1.28 - 0.055 * (frame.impactAttackMs - 3.0)).coerceIn(0.72, 1.32)
        val bodyWeight = (0.55 + 0.0115 * (frame.impactBodyMs - 40.0)).coerceIn(0.55, 1.50)
        val atkTarget = rawImpactDrive * attackSharpness
        val bodyTarget = rawImpactDrive * bodyWeight * 1.45

        impactAtkEnv += (if (atkTarget > impactAtkEnv) impactAtkAlpha else impactAtkRelAlpha) * (atkTarget - impactAtkEnv)
        impactBodyEnv += (if (bodyTarget > impactBodyEnv) impactBodyAtkAlpha else impactBodyRelAlpha) * (bodyTarget - impactBodyEnv)

        val heritageImpactMul = if (frame.heritageActive) {
            1.0 + DspTuning.L1b_Heritage.IMPACT_PUNCH_LIFT * frame.hImpact * DspTuning.L1b_Heritage.REL_GAIN_LIN
        } else {
            1.0
        }
        val impactBoost = if (isNextOrCustom) {
            1.0 + 0.74 * impactAtkEnv * heritageImpactMul + 0.68 * impactBodyEnv
        } else {
            1.0 + 0.62 * impactAtkEnv * heritageImpactMul + 0.58 * impactBodyEnv
        }
        frame.isImpact = isImpact
        frame.impactBoost = impactBoost

        // 4. Phase-coherent < 110 Hz Sub-Bass (1st-order phase-aligned reinforcement + crisp 105 Hz harmonic source)
        val lfeSubFeed = if (!frame.isExternalEffective) l4.LFE_SUB_FEED_SPK else l4.LFE_SUB_FEED_HP
        val subSrcL = if (isNextOrCustom && frame.hasDiscreteMultichannel) frame.sigL + lfeSubFeed * frame.lfe else frame.sigL
        val subSrcR = if (isNextOrCustom && frame.hasDiscreteMultichannel) frame.sigR + lfeSubFeed * frame.lfe else frame.sigR
        val lpSubL = subLowPass.processL(subSrcL)
        val lpSubR = subLowPass.processR(subSrcR)
        subPhaseLpL += subPhaseLpA * (subSrcL - subPhaseLpL)
        subPhaseLpR += subPhaseLpA * (subSrcR - subPhaseLpR)
        val subCleanL = if (isNextOrCustom) subPhaseLpL else lpSubL
        val subCleanR = if (isNextOrCustom) subPhaseLpR else lpSubR
        val lowM = 0.5 * (lpSubL + lpSubR)
        val absSubM = abs(lowM)
        val spkNext = isNextOrCustom && !frame.isExternalEffective

        // Track <55 Hz infrasonic excursion, <105 Hz fundamental, and natural 90-170 Hz mid-bass richness (excluding <85 Hz sub)
        val infraSub = subInfraLp.process(frame.mid)
        val absInf = abs(infraSub)
        if (isNextOrCustom) {
            excursionEnv += (if (absInf > excursionEnv) excAtk else excRel) * (absInf - excursionEnv)
            subFundEnv += (if (absSubM > subFundEnv) bassSenseAtk else bassSenseRel) * (absSubM - subFundEnv)
            val midHigh = frame.mid - 0.5 * (subPhaseLpL + subPhaseLpR)
            val natMidBass = abs(naturalMidBassBp.process(midHigh))
            midBassEnv += (if (natMidBass > midBassEnv) bassSenseAtk else bassSenseRel) * (natMidBass - midBassEnv)
        } else {
            excursionEnv *= 0.98
            subFundEnv *= 0.98
            midBassEnv *= 0.98
        }

        // Source-type discriminators (continuous soft weights: explosion vs infrasonic rumble vs acoustic double bass)
        val explosionW = if (isNextOrCustom) {
            smoothStep(0.16, 0.60, hfFrontGate) * smoothStep(0.12, 0.50, max(impactSurge, subArticEnv)) * riserVeto
        } else {
            0.0
        }
        val infraRatio = excursionEnv / (subFundEnv + 0.003)
        val rumbleW = if (isNextOrCustom) {
            smoothStep(0.62, 0.92, infraRatio) * (1.0 - 0.85 * explosionW) * (1.0 - 0.75 * subArticEnv)
        } else {
            0.0
        }
        val doubleBassW = if (isNextOrCustom) {
            (1.0 - explosionW) * (1.0 - rumbleW) * smoothStep(0.010, 0.042, subArticSlow) * (1.0 - 0.60 * subArticEnv)
        } else {
            0.0
        }
        // Automatic harmonic self-reduction (gentler on tablet speakers so continuous musical bass retains warm fullness)
        val naturalRichness = if (isNextOrCustom) {
            smoothStep(0.36, 1.05, midBassEnv / (subFundEnv + 0.004)) * smoothStep(0.014, 0.062, midBassEnv)
        } else {
            0.0
        }
        val harmSelfBackoff = 1.0 - l4.HARM_SELF_BACKOFF_MAX * naturalRichness
        lastHarmBackoff = harmSelfBackoff

        val lk = frame.look
        val quadHarm = if (isNextOrCustom && frame.subBoostSm > 1e-4) {
            subArticFast += (if (absSubM > subArticFast) subFastAtk else subFastRel) * (absSubM - subArticFast)
            subArticSlow += subSlowA * (absSubM - subArticSlow)
            val subSurge = ((subArticFast / (subArticSlow + 0.0025) - 1.08) / 0.44).coerceIn(0.0, 1.0) *
                ((subArticFast - 0.004) / 0.012).coerceIn(0.0, 1.0) *
                riserVeto * (1.0 - 0.30 * vocGate)
            subArticEnv = if (subSurge > subArticEnv) subSurge else subArticEnv * subArticDec

            // Broadband 32–105 Hz Hilbert analytic signal -> flat, pitch-faithful 2*f0 across every bass note
            val subBand = subBandHpf.process(lowM)
            hilbertSplitter.process(subBand)
            val hx = hilbertSplitter.iOut
            val hy = hilbertSplitter.qOut
            val rSq = hx * hx + hy * hy
            val r = sqrt(rSq + 1e-12)
            val gn = r / (r + 0.0045)
            // Pure phase-locked 2nd harmonic cos(2*phi) with zero DC & flat amplitude across 35-105 Hz
            val h2 = gn * (hx * hx - hy * hy) / r

            // 3rd harmonic fed strictly from < 54 Hz fundamentals so 3*f0 <= 162 Hz (never 222 Hz vocal chest!)
            val lowDeep = subThirdLpf.process(subBand)
            hilbertThird.process(lowDeep)
            val tx = hilbertThird.iOut
            val ty = hilbertThird.qOut
            val rtSq = tx * tx + ty * ty
            val rt = sqrt(rtSq + 1e-12)
            val gtn = rt / (rt + 0.0045)
            val h3 = gtn * tx * (tx * tx - 3.0 * ty * ty) / (rtSq + 1e-12)

            // Double bass / pure music favors pure pitch-locked 2nd harmonic; rumble/explosion retain subtle 3rd weight
            val musicLinearity = 1.0 - DspTuning.L9_MusicPure.HARM_EXCITER_EASE * frame.musicPureScore * (0.45 + 0.55 * naturalRichness)
            val h2W = 0.80 + 0.14 * doubleBassW + 0.10 * explosionW
            val h3W = 0.34 * (1.0 - 0.55 * doubleBassW) * (1.0 - 0.55 * frame.musicPureScore)
            // Phase-locked fundamental reinforcement + 24 dB/oct brickwall < 142 Hz keeps vocal body 100% pure
            val phaseLock = 0.22 * gn * hx
            val bandHarm = quadHarmBp.process(h2W * h2 + h3W * h3 + phaseLock)
            val rawHarm = quadHarmLpf2.process(quadHarmLpf1.process(bandHarm))
            val subScale = (frame.subBoostSm / 0.24).coerceIn(0.32, lk.quadCap)
            val devScale = if (!frame.isExternalEffective) lk.quadDevSpk else lk.quadDevHp
            val sfDynPunch = 1.0 + DspTuning.L8_StreamAdapt.DYN_LIFT_MAX * frame.sfDynLift * subArticEnv
            val subDyn = ((0.72 + 0.64 * subArticEnv + 0.38 * (impactBoost - 1.0).coerceAtLeast(0.0) + 0.18 * explosionW) * sfDynPunch)
                .coerceIn(0.60, 1.72)
            rawHarm * subScale * devScale * harmSelfBackoff * musicLinearity * riserVeto * (1.0 - 0.22 * vocGate) * subDyn
        } else {
            0.0
        }

        // [LOOP 4] Preserve <150 Hz musical bass foundation behind dialogues (never hollows out ballads/soundtracks under speech)
        val subSustDuck = if (isNextOrCustom) (1.0 - l4.SUB_SUST_VOC_DUCK * vocGate * (1.0 - 0.65 * subArticEnv)) else 1.0
        // Anti-IMD dynamic transfer on speakers when heavy <55 Hz excursion coincides with dialogue
        val imdGuard = if (spkNext) {
            smoothStep(0.14, 0.36, excursionEnv) * smoothStep(0.20, 0.65, vocGate)
        } else {
            0.0
        }
        // Trim excessive cone-choking sub drive on pure <55 Hz continuous rumble on speakers while preserving full musical body & transient crest
        val spkSubTrim = if (spkNext) {
            ((l4.SPK_SUB_BASE_TRIM + l4.SPK_SUB_ARTIC_LIFT * subArticEnv) *
                (1.0 - l4.SPK_SUB_RUMBLE_TRIM * rumbleW) *
                (1.0 - l4.SPK_IMD_SUB_TRIM * imdGuard))
        } else {
            1.0
        }
        val sfImpactMul = if (isNextOrCustom) (1.0 + DspTuning.L8_StreamAdapt.DYN_LIFT_MAX * frame.sfDynLift) else 1.0
        val impactTransientExtra = if (isNextOrCustom) {
            (0.95 * impactAtkEnv * sfImpactMul + (1.15 + 0.30 * explosionW) * impactBodyEnv) * (1.0 - 0.76 * vocGate)
        } else {
            0.0
        }
        // Post-impact sub breathing (~130 ms recovery window on Next/Custom speakers; 0 on steady music/double-bass/new hits)
        if (spkNext) {
            val decayedPeak = postImpactPeak * postImpactHoldDecay
            postImpactPeak = if (impactBodyEnv > decayedPeak) impactBodyEnv else decayedPeak
            val hasRecentImpact = smoothStep(0.18, 0.55, postImpactPeak)
            val lullDrop = smoothStep(0.15, 0.65, 1.0 - impactBodyEnv / (postImpactPeak + 1e-4))
            val noNewHit = 1.0 - smoothStep(0.08, 0.25, impactAtkEnv)
            val musProt = (1.0 - 0.85 * doubleBassW) * (1.0 - 0.80 * frame.musicPureScore)
            val breathTgt = l4.POST_IMPACT_BREATH_DEPTH * hasRecentImpact * lullDrop * noNewHit * musProt
            subBreathDuck += (if (breathTgt > subBreathDuck) subBreathAtk else subBreathRel) * (breathTgt - subBreathDuck)
        } else {
            postImpactPeak *= 0.98
            subBreathDuck *= 0.98
        }
        val fmHeadroom = (1.0 - 0.78 * smoothStep(0.38, 0.78, slowEnv)) *
            (1.0 - smoothStep(10.5, 15.0, frame.inCrestDbLive))
        val fmEff = if (spkNext) frame.fmContour * fmHeadroom else 0.0
        val crescSubMul = if (isNextOrCustom) (1.0 + 0.16 * frame.sceneCrescendo) else 1.0
        val subDriveMul = (frame.subBoostSm * impactBoost * subSustDuck * spkSubTrim * (1.0 - subBreathDuck) * crescSubMul + impactTransientExtra) * (1.0 + 0.14 * fmEff)
        val subEffL = subCleanL * subDriveMul
        val subEffR = subCleanR * subDriveMul
        var quadEff = quadHarm
        if (spkNext) {
            val excGuard = smoothStep(0.16, 0.42, excursionEnv)
            if (excGuard > 1e-4 || imdGuard > 1e-4) {
                quadEff *= (1.0 + (0.28 * excGuard + l4.SPK_IMD_H2_TRANSFER * imdGuard) * harmSelfBackoff)
            }
        }
        var subTotalL = subEffL + quadEff
        var subTotalR = subEffR + quadEff
        // [BOOST+ Piste 2] Psychoacoustic Cinema Punch (40-70 ms around 65-130 Hz + H2 peak on real anti-riser impacts, 0 <40 Hz excursion)
        if (isNextOrCustom) {
            val cpBp = cinemaPunchBp.process(frame.mid)
            val absCp = abs(cpBp)
            val nightScale = if (frame.nightModeActive) 0.35 else 1.0
            sfxLoFast += (if (absCp > sfxLoFast) sfxLoFastAtk else sfxLoFastRel) * (absCp - sfxLoFast)
            sfxLoSlow += sfxLoSlowA * (absCp - sfxLoSlow)
            val sfxTrRatio = ((sfxLoFast / (max(sfxLoSlow, 0.0025) + 0.0015) - 1.32) / 1.45).coerceIn(0.0, 1.0)
            val nsVoicePure = frame.stemVoice * (1.0 - 0.85 * frame.stemSfx)
            val sfxNeuralGate = smoothStep(0.18, 0.55, max(frame.stemSfx, frame.stemSfxSimult)) * (1.0 - 0.82 * nsVoicePure)
            val sfxLoTrig = sfxTrRatio * smoothStep(0.0025, 0.014, sfxLoFast) * sfxNeuralGate *
                riserVeto * (1.0 - l4.CINEMA_PUNCH_DLG_DUCK * vocGate) * nightScale * frame.quietFloorGate
            val tdTrig = smoothStep(0.18, 0.60, impactSurge) *
                riserVeto * hfFrontGate * (1.0 - l4.CINEMA_PUNCH_DLG_DUCK * vocGate) * nightScale * frame.quietFloorGate
            val cpTrig = max(tdTrig, 0.92 * sfxLoTrig)
            cinemaPunchEnv = if (cpTrig > cinemaPunchEnv) {
                cinemaPunchEnv + cpAtk * (cpTrig - cinemaPunchEnv)
            } else {
                cinemaPunchEnv * cpDec
            }
            lastCinemaPunchEnv = cinemaPunchEnv
            if (cinemaPunchEnv > 1e-4) {
                cpSigEnv += (if (absCp > cpSigEnv) cpSigAtk else cpSigRel) * (absCp - cpSigEnv)
                val uCp = (cpBp / (cpSigEnv + 1e-4)).coerceIn(-2.0, 2.0)
                val cpH2 = cinemaPunchH2Bp.process((uCp * uCp - 0.5) * 0.5 * cpSigEnv)
                val cpScale = (frame.subBoostSm / 0.24).coerceIn(0.35, 1.45) *
                    (frame.punchScale / 0.20).coerceIn(0.45, 1.50) *
                    (if (!frame.isExternalEffective) 1.0 else l4.CINEMA_PUNCH_HP_SCALE)
                val cpH2Mul = 1.0 + 0.45 * sfxNeuralGate
                val cpSig = cinemaPunchEnv * (l4.CINEMA_PUNCH_FUND_MIX * cpBp + l4.CINEMA_PUNCH_H2_MIX * cpH2Mul * cpH2) * cpScale
                subTotalL += cpSig
                subTotalR += cpSig
            } else {
                cpSigEnv *= 0.96
                cinemaPunchH2Bp.process(0.0)
            }
            subTotalL *= frame.quietFloorGate
            subTotalR *= frame.quietFloorGate
        } else {
            cinemaPunchEnv = 0.0
            cpSigEnv = 0.0
            sfxLoFast = 0.0
            sfxLoSlow = 0.0
            lastCinemaPunchEnv = 0.0
        }
        // [LOOP 10 v2] Clean Deep Tablet Bass (60-138 Hz phase-coherent; strictly non-vocal Music/SFX, zero <48 Hz excursion)
        if (spkNext) {
            // Keep cbFund strictly on zero-latency frame.mid (+20 deg constructive phase across 60-138 Hz) and
            // apply the STFT spectral-masked non-vocal bass ratio via stemBassNonVocEnv to avoid 21.3 ms comb dips
            val cbFund = cleanBassLpf.process(cleanBassHpf1.process(frame.mid))
            val absCbFund = abs(cbFund)
            cleanBassFundEnv += (if (absCbFund > cleanBassFundEnv) excAtk else excRel) * (absCbFund - cleanBassFundEnv)
            val absStemBass = abs(frame.stemBassNonVocAudio)
            stemBassNonVocEnv += (if (absStemBass > stemBassNonVocEnv) excAtk else excRel) * (absStemBass - stemBassNonVocEnv)
            val cbDepth = frame.neuralBassDepth.coerceIn(0.0, 1.5)
            if (frame.stemBassClean > 1e-3 && cbDepth > 1e-3) {
                val l10 = DspTuning.L10_Neural4Stem
                val cbInfraRatio = excursionEnv / (cleanBassFundEnv + 1e-6)
                val cbFreqSafe = 1.0 - smoothStep(0.65, 0.95, cbInfraRatio)
                val excSafe = (1.0 - rumbleW) * (1.0 - smoothStep(0.065, 0.115, excursionEnv)) * cbFreqSafe
                val ovSafe = 1.0 - 0.55 * frame.stemLowOverlap
                val nightSafe = if (frame.nightModeActive) 0.55 else 1.0
                val widthSafe = 1.0 - 0.72 * frame.sfWidthBoost
                val acousticVoc = frame.vocGateSmooth * smoothStep(0.45, 0.78, frame.stftCenterPurity) * smoothStep(0.35, 0.70, frame.stftCoherence) * (1.0 - smoothStep(0.04, 0.11, frame.stemLowOverlap)) * (1.0 - smoothStep(0.45, 0.80, frame.stemMusic))
                val vocSafe = 1.0 - max(
                    DspTuning.L1_FloorAndVocal.VOC_NAT_CLEAN_BASS_GUARD * smoothStep(0.16, 0.42, frame.stemVoice),
                    0.65 * smoothStep(0.35, 0.75, acousticVoc)
                )
                val bassSpecBlend = (
                    0.85 * smoothStep(0.12, 0.40, frame.stemVoice) * (1.0 - smoothStep(0.06, 0.16, frame.stemLowOverlap)) +
                        0.58 * smoothStep(0.18, 0.52, frame.stemLowOverlap)
                    ).coerceIn(0.0, 0.88)
                val specBassRatio = if (cleanBassFundEnv > 1e-6) {
                    (stemBassNonVocEnv / (cleanBassFundEnv + 1e-6)).coerceIn(0.0, 1.0)
                } else {
                    1.0
                }
                val specBassGain = (1.0 - bassSpecBlend) + bassSpecBlend * specBassRatio
                val cbDynScale = 0.55 + 0.45 * smoothStep(0.036, 0.150, slowEnv)
                val cbScale = (frame.subBoostSm / 0.24).coerceIn(0.35, 1.35) * frame.quietFloorGate * cbDynScale
                val cbGain = excSafe * ovSafe * nightSafe * widthSafe * vocSafe * frame.stemBassClean * cbDepth * cbScale
                val cbFundClean = cbFund * specBassGain
                val cbEnvRef = cleanBassFundEnv + 1e-4
                val uCb = (cbFundClean / cbEnvRef).coerceIn(-2.0, 2.0)
                val cbH2Raw = (uCb * uCb - 0.5) * 0.5 * cleanBassFundEnv
                val cbH3Raw = (uCb * uCb * uCb - 0.75 * uCb) * 0.30 * cleanBassFundEnv *
                    (1.0 - 0.62 * doubleBassW) * (0.42 + 0.58 * max(impactBodyEnv, frame.stemSfx))
                val cbNonVocHarm = cleanBassHarmBp.process(cbH2Raw + cbH3Raw)
                val cbNonVocPurity = (1.0 - smoothStep(0.10, 0.30, frame.stemVoice)) *
                    smoothStep(0.18, 0.52, max(frame.stemMusic, frame.stemSfx))
                val cbHarmGate = smoothStep(0.0015, 0.006, cleanBassFundEnv)
                val cbHarmBoost = 0.30 * (0.55 + 0.45 * cbNonVocPurity) * harmSelfBackoff * cbHarmGate * (1.0 + 0.30 * fmEff)
                val cbFundExtra = 0.03 * cbNonVocPurity * cbFundClean
                val cbSig = cbGain * (
                    (l10.CLEAN_BASS_FUND_GAIN * cbFundClean + cbFundExtra) +
                        l10.CLEAN_BASS_H2_GAIN * quadEff +
                        cbHarmBoost * cbNonVocHarm
                    )
                subTotalL += cbSig
                subTotalR += cbSig
            } else {
                cleanBassHarmBp.process(0.0)
            }
        }
        // Tablet-speaker 235 Hz de-muddy strictly on brickwalled low-crest streams or heavy cone excursion (0.00 dB at 82 Hz)
        if (spkNext) {
            val demudDriver = max(frame.sfDynLift, smoothStep(0.18, 0.40, excursionEnv) * 0.65)
            if (demudDriver > 1e-4) {
                val demudCut = DspTuning.L8_StreamAdapt.DEMUD_MAX_CUT * demudDriver * (1.0 - 0.55 * frame.musicPureScore)
                val dmL = tabletDemudBand.processL(frame.sigL)
                val dmR = tabletDemudBand.processR(frame.sigR)
                subTotalL -= demudCut * dmL
                subTotalR -= demudCut * dmR
            }
        }

        // Dedicated Sub-Bus Anti-IMD Limiter (catches massive sub peaks before they can intermodulate voices)
        if (isNextOrCustom) {
            val subCeil = l4.SUB_LIM_BASE_CEIL + l4.SUB_LIM_ARTIC_CEIL * subArticEnv
            val subPk = max(abs(subTotalL), abs(subTotalR))
            val subTgt = if (subPk > subCeil) subCeil / subPk else 1.0
            if (subTgt < subLimGain) subLimGain = subTgt else subLimGain += subLimRel * (subTgt - subLimGain)
            subTotalL *= subLimGain
            subTotalR *= subLimGain
        } else {
            subLimGain = 1.0
        }

        frame.subTotalL = subTotalL
        frame.subTotalR = subTotalR
    }
}
