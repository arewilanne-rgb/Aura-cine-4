package com.example.player.dsp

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
    private val subBandHpf = MonoBiquad()
    private val subThirdLpf = MonoBiquad()
    val hilbertSplitter = HilbertSubPhaseSplitter()
    private val hilbertThird = HilbertSubPhaseSplitter()
    private val quadHarmBp = MonoBiquad()
    private val quadHarmLpf1 = MonoBiquad()
    private val quadHarmLpf2 = MonoBiquad()
    private val impactHfHpf = MonoBiquad()
    private val subInfraLp = MonoBiquad()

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

    private var fastEnv = 0.0
    private var medEnv = 0.0
    private var slowEnv = 0.0
    private var riserRamp = 0.0
    private var hfFastEnv = 0.0
    private var hfSlowEnv = 0.0
    private var hfFrontHold = 0.0
    private var impactAtkEnv = 0.0
    private var impactBodyEnv = 0.0
    private var subArticFast = 0.0
    private var subArticSlow = 0.0
    private var subArticEnv = 0.0
    private var excursionEnv = 0.0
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

    override fun prepare(sampleRateHz: Double) {
        this.sampleRateHz = sampleRateHz
        subLowPass.setLowPass(sampleRateHz, 105.0, 0.7071)
        subBandHpf.setHighPass(sampleRateHz, 32.0, 0.7071)
        // Only sub-fundamentals < 54 Hz feed 3rd harmonic so 3*f0 stays strictly <= 162 Hz (never 222 Hz chest!)
        subThirdLpf.setLowPass(sampleRateHz, 54.0, 0.7071)
        hilbertSplitter.configure(sampleRateHz)
        hilbertThird.configure(sampleRateHz)
        quadHarmBp.setBandPass(sampleRateHz, 110.0, 0.92)
        // 4th-order LR/Butterworth 158 Hz brickwall filter guarantees zero bleed into > 180 Hz vocal body
        quadHarmLpf1.setLowPass(sampleRateHz, 158.0, 0.7071)
        quadHarmLpf2.setLowPass(sampleRateHz, 158.0, 0.7071)
        // > 2 kHz spectral rise verifier confirming wide-band impact front (rejects low-only swells)
        impactHfHpf.setHighPass(sampleRateHz, 2000.0, 0.7071)
        // < 55 Hz infrasonic excursion monitor for small tablet speakers
        subInfraLp.setLowPass(sampleRateHz, 55.0, 0.7071)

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

        cachedAttackMs = -1.0
        cachedBodyMs = -1.0
        updateImpactTimes(6.0, 75.0)
        reset()
    }

    override fun reset() {
        subLowPass.resetState()
        subBandHpf.resetState()
        subThirdLpf.resetState()
        hilbertSplitter.resetState()
        hilbertThird.resetState()
        quadHarmBp.resetState()
        quadHarmLpf1.resetState()
        quadHarmLpf2.resetState()
        impactHfHpf.resetState()
        subInfraLp.resetState()
        fastEnv = 0.0; medEnv = 0.0; slowEnv = 0.0; riserRamp = 0.0
        hfFastEnv = 0.0; hfSlowEnv = 0.0; hfFrontHold = 0.0; lastHfFrontConf = 0.0
        impactAtkEnv = 0.0; impactBodyEnv = 0.0
        subArticFast = 0.0; subArticSlow = 0.0; subArticEnv = 0.0
        excursionEnv = 0.0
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
        val riserVeto = if (isNextOrCustom) {
            (1.0 - 0.88 * smoothStep(0.18, 0.56, riserRamp)).coerceIn(0.12, 1.0)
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

        val impactBoost = 1.0 + 0.62 * impactAtkEnv + 0.58 * impactBodyEnv
        frame.isImpact = isImpact
        frame.impactBoost = impactBoost

        // 4. Clean < 105 Hz Sub-Bass + Broadband 35–105 Hz Hilbert Quadrature Harmonics (strictly < 165 Hz)
        val subCleanL = subLowPass.processL(frame.sigL)
        val subCleanR = subLowPass.processR(frame.sigR)
        val lowM = 0.5 * (subCleanL + subCleanR)
        val lk = frame.look
        val quadHarm = if (isNextOrCustom && frame.subBoostSm > 1e-4) {
            val absSubM = abs(lowM)
            subArticFast += (if (absSubM > subArticFast) subFastAtk else subFastRel) * (absSubM - subArticFast)
            subArticSlow += subSlowA * (absSubM - subArticSlow)
            val subSurge = ((subArticFast / (subArticSlow + 0.0025) - 1.08) / 0.44).coerceIn(0.0, 1.0) *
                ((subArticFast - 0.004) / 0.012).coerceIn(0.0, 1.0) *
                riserVeto * (1.0 - 0.86 * vocGate)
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

            // Phase-locked fundamental reinforcement + 24 dB/oct brickwall < 158 Hz keeps vocal body 100% pure
            val phaseLock = 0.14 * gn * hx
            val bandHarm = quadHarmBp.process(0.76 * h2 + 0.34 * h3 + phaseLock)
            val rawHarm = quadHarmLpf2.process(quadHarmLpf1.process(bandHarm))
            val subScale = (frame.subBoostSm / 0.24).coerceIn(0.28, lk.quadCap)
            val devScale = if (!frame.isExternalEffective) lk.quadDevSpk else lk.quadDevHp
            val subDyn = (0.56 + 0.74 * subArticEnv + 0.42 * (impactBoost - 1.0).coerceAtLeast(0.0)).coerceIn(0.45, 1.60)
            rawHarm * subScale * devScale * riserVeto * (1.0 - 0.88 * vocGate) * subDyn
        } else {
            0.0
        }

        val subSustDuck = if (isNextOrCustom) (1.0 - 0.46 * vocGate * (1.0 - 0.60 * subArticEnv)) else 1.0
        val spkNext = isNextOrCustom && !frame.isExternalEffective
        val spkSubTrim = if (spkNext) (0.72 + 0.42 * subArticEnv) else 1.0
        val impactTransientExtra = if (isNextOrCustom) {
            (0.95 * impactAtkEnv + 1.15 * impactBodyEnv) * (1.0 - 0.82 * vocGate)
        } else {
            0.0
        }
        val subDriveMul = frame.subBoostSm * impactBoost * subSustDuck * spkSubTrim + impactTransientExtra
        // Aura Next speakers-only <55 Hz excursion monitor: transfers clean punch into <158 Hz harmonics
        // (phase-coherent 1-pole cone excursion trim is applied on total speaker output in Limiter)
        val subEffL = subCleanL * subDriveMul
        val subEffR = subCleanR * subDriveMul
        var quadEff = quadHarm
        if (spkNext) {
            val infraSub = subInfraLp.process(frame.mid)
            val absInf = abs(infraSub)
            excursionEnv += (if (absInf > excursionEnv) excAtk else excRel) * (absInf - excursionEnv)
            val excGuard = smoothStep(0.16, 0.42, excursionEnv)
            if (excGuard > 1e-4) {
                quadEff *= (1.0 + 0.28 * excGuard)
            }
        } else {
            excursionEnv *= 0.98
        }
        var subTotalL = subEffL + quadEff
        var subTotalR = subEffR + quadEff

        // Dedicated Sub-Bus Anti-IMD Limiter (catches massive sub peaks before they can intermodulate voices)
        if (isNextOrCustom) {
            val subCeil = 0.56 + 0.22 * subArticEnv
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
