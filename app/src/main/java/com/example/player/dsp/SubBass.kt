package com.example.player.dsp

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt
import kotlin.math.tan

/**
 * Sub-Bass & Impact Shaping stage:
 * - Clean 2nd-order 105 Hz low-pass sub path (zero bleed into >165 Hz vocal zone)
 * - Tight Quadrature Bass Harmonics confined strictly < 165 Hz (omits 222 Hz vocal chest zone)
 * - Anti-Riser discriminator (`riserRamp` / `riserVeto`) + > 2 kHz spectral rise verifier rejecting low-only swells
 * - Independent `impactAttackMs` (3–10 ms transient front) and `impactBodyMs` (40–120 ms physical tail)
 * - Dedicated Anti-IMD Sub-Bus limiter protecting vocal intelligibility on heavy peaks
 */
class SubBass : DspStage {
    private val subLowPass = StereoBiquad()
    private val quadBp1 = MonoBiquad()
    private val quadBp2 = MonoBiquad()
    private val quadHarmBp = MonoBiquad()
    private val quadHarmLpf = MonoBiquad()
    private val impactHfHpf = MonoBiquad()

    private var apB1 = 0.0; private var apB1X = 0.0; private var apB1Y = 0.0
    private var apB2 = 0.0; private var apB2X = 0.0; private var apB2Y = 0.0

    private var sampleRateHz = 48000.0
    private var fastAtk = 0.005; private var fastRel = 0.0003
    private var medAtk = 0.001; private var medRel = 0.00025
    private var slowAlpha = 0.00003
    private var hfFastAtk = 0.007; private var hfFastRel = 0.0005; private var hfSlowAlpha = 0.0001
    private var hfHoldDecay = 0.9998
    private var subFastAtk = 0.009; private var subFastRel = 0.00065
    private var subSlowA = 0.0003; private var subArticDec = 0.9996
    private var subLimRel = 0.0005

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
        quadBp1.setBandPass(sampleRateHz, 46.0, 1.55)
        quadBp2.setBandPass(sampleRateHz, 74.0, 1.75)
        quadHarmBp.setBandPass(sampleRateHz, 112.0, 1.05)
        quadHarmLpf.setLowPass(sampleRateHz, 165.0, 0.7071)
        // > 2 kHz spectral rise verifier confirming wide-band impact front (rejects low-only swells)
        impactHfHpf.setHighPass(sampleRateHz, 2000.0, 0.7071)

        val tan1 = tan(PI * min(46.0, sampleRateHz * 0.44) / sampleRateHz)
        apB1 = (tan1 - 1.0) / (tan1 + 1.0)
        val tan2 = tan(PI * min(74.0, sampleRateHz * 0.44) / sampleRateHz)
        apB2 = (tan2 - 1.0) / (tan2 + 1.0)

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

        cachedAttackMs = -1.0
        cachedBodyMs = -1.0
        updateImpactTimes(6.0, 75.0)
        reset()
    }

    override fun reset() {
        subLowPass.resetState()
        quadBp1.resetState()
        quadBp2.resetState()
        quadHarmBp.resetState()
        quadHarmLpf.resetState()
        impactHfHpf.resetState()
        apB1X = 0.0; apB1Y = 0.0
        apB2X = 0.0; apB2Y = 0.0
        fastEnv = 0.0; medEnv = 0.0; slowEnv = 0.0; riserRamp = 0.0
        hfFastEnv = 0.0; hfSlowEnv = 0.0; hfFrontHold = 0.0; lastHfFrontConf = 0.0
        impactAtkEnv = 0.0; impactBodyEnv = 0.0
        subArticFast = 0.0; subArticSlow = 0.0; subArticEnv = 0.0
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
        // Shorter attackMs -> sharper initial transient bite; longer bodyMs -> fuller sustained <105 Hz tail
        val attackSharpness = (1.28 - 0.055 * (frame.impactAttackMs - 3.0)).coerceIn(0.72, 1.32)
        val bodyWeight = (0.55 + 0.0115 * (frame.impactBodyMs - 40.0)).coerceIn(0.55, 1.50)
        val atkTarget = rawImpactDrive * attackSharpness
        val bodyTarget = rawImpactDrive * bodyWeight * 1.45

        impactAtkEnv += (if (atkTarget > impactAtkEnv) impactAtkAlpha else impactAtkRelAlpha) * (atkTarget - impactAtkEnv)
        impactBodyEnv += (if (bodyTarget > impactBodyEnv) impactBodyAtkAlpha else impactBodyRelAlpha) * (bodyTarget - impactBodyEnv)

        val impactBoost = 1.0 + 0.62 * impactAtkEnv + 0.58 * impactBodyEnv
        frame.isImpact = isImpact
        frame.impactBoost = impactBoost

        // 4. Clean < 105 Hz Sub-Bass + Tight < 165 Hz Quadrature Bass Harmonics (zero vocal chest bleed)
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

            val b1x = quadBp1.process(lowM)
            val b1y = apB1 * b1x + apB1X - apB1 * apB1Y
            apB1X = b1x; apB1Y = b1y
            val r1sq = b1x * b1x + b1y * b1y
            val r1 = sqrt(r1sq + 1e-12)
            val g1n = r1 / (r1 + 0.0045)
            val h1_2 = g1n * (b1x * b1x - b1y * b1y) / r1
            val h1_3 = g1n * b1x * (b1x * b1x - 3.0 * b1y * b1y) / (r1sq + 1e-12)

            val b2x = quadBp2.process(lowM)
            val b2y = apB2 * b2x + apB2X - apB2 * apB2Y
            apB2X = b2x; apB2Y = b2y
            val r2sq = b2x * b2x + b2y * b2y
            val r2 = sqrt(r2sq + 1e-12)
            val g2n = r2 / (r2 + 0.0045)
            val h2_2 = g2n * (b2x * b2x - b2y * b2y) / r2

            // Omit h2_3 (222 Hz vocal chest zone), keep constructive phase and confine strictly < 165 Hz
            val phaseLock = 0.16 * (g1n * b1x + g2n * b2x)
            val bandHarm = quadHarmBp.process(0.78 * h1_2 + 0.36 * h1_3 - 0.44 * h2_2 + phaseLock)
            val rawHarm = quadHarmLpf.process(bandHarm)
            val subScale = (frame.subBoostSm / 0.24).coerceIn(0.28, lk.quadCap)
            val devScale = if (!frame.isExternalEffective) lk.quadDevSpk else lk.quadDevHp
            val subDyn = (0.56 + 0.74 * subArticEnv + 0.42 * (impactBoost - 1.0).coerceAtLeast(0.0)).coerceIn(0.45, 1.60)
            rawHarm * subScale * devScale * riserVeto * (1.0 - 0.88 * vocGate) * subDyn
        } else {
            0.0
        }

        val subSustDuck = if (isNextOrCustom) (1.0 - 0.46 * vocGate * (1.0 - 0.60 * subArticEnv)) else 1.0
        val spkSubTrim = if (isNextOrCustom && !frame.isExternalEffective) (0.72 + 0.42 * subArticEnv) else 1.0
        val impactTransientExtra = if (isNextOrCustom) {
            (0.95 * impactAtkEnv + 1.15 * impactBodyEnv) * (1.0 - 0.82 * vocGate)
        } else {
            0.0
        }
        var subTotalL = subCleanL * (frame.subBoostSm * impactBoost * subSustDuck * spkSubTrim + impactTransientExtra) + quadHarm
        var subTotalR = subCleanR * (frame.subBoostSm * impactBoost * subSustDuck * spkSubTrim + impactTransientExtra) + quadHarm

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
