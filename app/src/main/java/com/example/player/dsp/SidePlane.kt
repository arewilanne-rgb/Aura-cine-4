package com.example.player.dsp

import com.example.data.AuraCalMode
import com.example.data.AuraSpaceMode
import kotlin.math.abs

/**
 * Side & Ambience Plane stage:
 * - Isolates Side < 195 Hz so sub-bass stays strictly centered and never clouds stereo stage
 * - Applies Dialogue Priority ducking selectively on the 150 Hz–5 kHz vocal band (preserving >5 kHz spatial air!)
 * - Applies active [DeviceProfileSpec] Side-only box/glare cuts so centered speech stays crisp and projected
 * - Carves 225 Hz Side mud during speech so bass never encroaches on vocal intelligibility
 */
class SidePlane : DspStage {
    private val sideSubHp = MonoBiquad()
    private val sideDolbyEnvBand = MonoBiquad()
    private val sideClarity = MonoBiquad()
    private val sideDomeAir = MonoBiquad()
    private val sideDevBoxCut = MonoBiquad()
    private val sideDevGlareCut = MonoBiquad()
    private val sideMudBand = MonoBiquad()
    private val sideVoiceBandLp = MonoBiquad()

    private var sampleRateHz = 48000.0
    private var configuredProfile: DeviceProfileSpec? = null
    var curSideClarityDb = Double.NaN
        private set
    var curDomeAirDb = Double.NaN
        private set
    var hasPendingSlew: Boolean = false
        private set

    override fun prepare(sampleRateHz: Double) {
        this.sampleRateHz = sampleRateHz
        sideSubHp.setHighPass(sampleRateHz, 195.0, 0.7071)
        sideDolbyEnvBand.setBandPass(sampleRateHz, 280.0, 0.75)
        sideMudBand.setBandPass(sampleRateHz, 225.0, 0.90)
        // 5 kHz split so Dialogue Priority ducks ONLY 150 Hz–5 kHz Side while leaving >5 kHz air untouched
        sideVoiceBandLp.setLowPass(sampleRateHz, 5000.0, 0.7071)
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
        sideVoiceBandLp.resetState()
        curSideClarityDb = Double.NaN
        curDomeAirDb = Double.NaN
        hasPendingSlew = false
    }

    fun configureDeviceProfile(profile: DeviceProfileSpec) {
        if (configuredProfile === profile) return
        configuredProfile = profile
        sideDevBoxCut.setPeaking(sampleRateHz, profile.sideBoxCutHz, profile.sideBoxCutQ, profile.sideBoxCutDb)
        sideDevGlareCut.setPeaking(sampleRateHz, profile.sideGlareCutHz, profile.sideGlareCutQ, profile.sideGlareCutDb)
    }

    fun recomputeFilters(
        calMode: AuraCalMode,
        space: AuraSpaceMode,
        heightSound: Boolean,
        immersion: Double,
        effAmb: Double,
        look: LookSpec,
    ) {
        val fs = sampleRateHz
        val isNextOrCustom = calMode == AuraCalMode.NEXT || calMode == AuraCalMode.CUSTOM
        val tgtClarityDb = ((0.5 + 1.6 * immersion) * effAmb + look.sideClarityExtraDb).coerceIn(-3.0, 4.8)
        val tgtDomeAirDb = if (heightSound && space != AuraSpaceMode.STEREO) {
            ((1.0 + 1.6 * immersion) * (if (isNextOrCustom) 1.12 else 0.75) + look.domeAirExtraDb).coerceIn(-2.5, 5.4)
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
        sideClarity.setPeaking(fs, 1150.0, 0.80, sideClarityDb)
        sideDomeAir.setHighShelf(fs, 4000.0, domeAirDb)
    }

    override fun process(frame: DspFrame) {
        val side = frame.side
        val isNextOrCustom = frame.isNextOrCustom
        val vocGate = frame.vocGateSmooth

        val sideSpatial = if (isNextOrCustom) sideSubHp.process(side) else side
        val sideLowMid = sideMudBand.process(sideSpatial)
        val sideEnvSig = sideDolbyEnvBand.process(sideSpatial)

        var sideOut = sideClarity.process(sideSpatial)
        sideOut = sideDomeAir.process(sideOut)

        if (frame.dolbyEnvGainSm > 1e-4) {
            // Protected 280 Hz Dolby side envelopment (-85% ducked during speech so voices stay crystal clear)
            sideOut += frame.dolbyEnvGainSm * sideEnvSig * (1.0 - 0.85 * vocGate)
        }
        if (frame.deviceEqMixSm > 1e-4) {
            val boxCut = sideDevBoxCut.process(sideOut)
            val glareCut = sideDevGlareCut.process(boxCut)
            sideOut += frame.deviceEqMixSm * (glareCut - sideOut)
        }
        // Proactive 225 Hz Side mud carve during active dialogue (+ extra in all modes when Caractère Voix > 1.0)
        if (vocGate > 1e-3 && (isNextOrCustom || frame.vBassDelta > 0.0)) {
            val baseCarve = if (isNextOrCustom) 0.14 * vocGate else 0.0
            val extraCarve = if (frame.vBassDelta > 0.0) {
                (0.18 * frame.vBassDelta * vocGate).coerceAtMost(0.18)
            } else {
                0.0
            }
            sideOut -= (baseCarve + extraCarve).coerceAtMost(0.28) * sideLowMid
        }

        // Band-selective Dialogue Priority: duck ONLY 150 Hz–5 kHz Side (guided by 8-band Bark STFT),
        // keeping >5 kHz spatial air untouched so the 3D stage stays airy while voices breathe cleanly.
        if (isNextOrCustom) {
            val sideMidBand = sideVoiceBandLp.process(sideOut)
            val sideAirBand = sideOut - sideMidBand
            val midBandDuck = (1.0 - (0.18 * vocGate * (0.60 + 0.40 * frame.barkSideDuckAvg)).coerceIn(0.0, 0.26))
            sideOut = sideMidBand * midBandDuck + sideAirBand
        }

        frame.sideSpatial = sideSpatial
        frame.sideOut = sideOut
        // Keep mild reflection/room priority scalar for Spatial FDN/Rear/Dome
        frame.dlgPriorityMul = if (isNextOrCustom) (1.0 - 0.18 * vocGate) else 1.0
    }
}
