package com.example.player.dsp

import com.example.data.AuraCalMode
import com.example.data.AuraSoundLook
import com.example.data.AuraSpaceMode

/**
 * Composes the ordered real-time Aura Ciné DSP stages:
 * [StftDialogueAnalyzer] -> [VocalPlane] -> [SidePlane] -> [SubBass] -> [Spatial] -> [Limiter]
 * with zero per-sample allocations.
 */
class DspChain {
    val stft = StftDialogueAnalyzer()
    val vocalPlane = VocalPlane()
    val sidePlane = SidePlane()
    val subBass = SubBass()
    val spatial = Spatial()
    val limiter = Limiter()

    private val orderedStages: Array<DspStage> = arrayOf(
        vocalPlane,
        sidePlane,
        subBass,
        spatial,
        limiter,
    )

    val frame = DspFrame()
    private var ctrlCounter = 0

    /** Exact end-to-end algorithmic latency in samples (STFT + lookahead limiter). */
    val totalLatencySamples: Int
        get() = if (frame.isNextOrCustom) stft.vfN + limiter.lookaheadSamples else 0

    // Filter-key cache so biquad recomputation happens ONLY when relevant settings change
    private var filterKeyInitialized = false
    private var lastFilterCalMode: AuraCalMode? = null
    private var lastFilterLook: AuraSoundLook? = null
    private var lastFilterVoice = Float.NaN
    private var lastFilterImmersion = Float.NaN
    private var lastFilterHeightSound = false
    private var lastFilterIsStereoSpace = false
    private var lastFilterSighDetail = Float.NaN
    private var lastFilterAmbClarity = Float.NaN
    private var lastFilterIsExternal = false

    fun prepare(sampleRateHz: Double) {
        frame.sampleRateHz = sampleRateHz
        stft.prepare(sampleRateHz)
        for (stage in orderedStages) {
            stage.prepare(sampleRateHz)
        }
        filterKeyInitialized = false
        ctrlCounter = 0
    }

    fun reset() {
        stft.reset()
        for (stage in orderedStages) {
            stage.reset()
        }
        ctrlCounter = 0
    }

    fun invalidateFilterCache() {
        filterKeyInitialized = false
    }

    fun ensureFilters(
        calMode: AuraCalMode,
        look: AuraSoundLook,
        space: AuraSpaceMode,
        voice: Float,
        immersion: Float,
        heightSound: Boolean,
        calSighDetail: Float,
        calAmbClarity: Float,
        deviceProfile: DeviceProfileSpec,
    ) {
        sidePlane.configureDeviceProfile(deviceProfile)
        limiter.configureDeviceProfile(deviceProfile)

        val isStereoSpace = (space == AuraSpaceMode.STEREO)
        val isExternalEffective = deviceProfile.isHeadphones
        val keyChanged = !filterKeyInitialized ||
            calMode != lastFilterCalMode ||
            look != lastFilterLook ||
            voice != lastFilterVoice ||
            immersion != lastFilterImmersion ||
            heightSound != lastFilterHeightSound ||
            isStereoSpace != lastFilterIsStereoSpace ||
            isExternalEffective != lastFilterIsExternal ||
            (calMode == AuraCalMode.CUSTOM &&
                (calSighDetail != lastFilterSighDetail || calAmbClarity != lastFilterAmbClarity))

        if (!keyChanged && !sidePlane.hasPendingSlew && !vocalPlane.hasPendingSlew) return

        val lookSpec = LookSpec.forLook(look)
        val effSigh = when (calMode) {
            AuraCalMode.V66 -> 0.78
            AuraCalMode.CURRENT, AuraCalMode.NEXT -> 1.00
            AuraCalMode.CUSTOM -> calSighDetail.toDouble().coerceIn(0.40, 1.80)
        }
        val effAmb = when (calMode) {
            AuraCalMode.V66 -> 0.86
            AuraCalMode.CURRENT, AuraCalMode.NEXT -> 1.00
            AuraCalMode.CUSTOM -> calAmbClarity.toDouble().coerceIn(0.50, 1.80)
        }

        if (keyChanged || vocalPlane.hasPendingSlew) {
            vocalPlane.recomputeFilters(
                calMode = calMode,
                look = lookSpec,
                voiceNorm = voice.toDouble().coerceIn(0.0, 1.0),
                effSigh = effSigh,
            )
        }
        sidePlane.recomputeFilters(
            calMode = calMode,
            space = space,
            heightSound = heightSound,
            immersion = immersion.toDouble().coerceIn(0.0, 1.0),
            effAmb = effAmb,
            look = lookSpec,
            isExternalEffective = isExternalEffective,
        )

        filterKeyInitialized = true
        lastFilterCalMode = calMode
        lastFilterLook = look
        lastFilterVoice = voice
        lastFilterImmersion = immersion
        lastFilterHeightSound = heightSound
        lastFilterIsStereoSpace = isStereoSpace
        lastFilterIsExternal = isExternalEffective
        lastFilterSighDetail = calSighDetail
        lastFilterAmbClarity = calAmbClarity
    }

    /** Executes one stereo sample through the full modular stage chain with zero heap allocations. */
    fun processSample(
        rawL: Double,
        rawR: Double,
        effPlaneSep: Double,
        effAmb: Double,
        voiceSetting: Double,
        reducedCpuTier: Boolean,
    ) {
        val f = frame
        f.rawL = rawL
        f.rawR = rawR

        limiter.trackDryInput(rawL, rawR, f)

        if (f.isNextOrCustom) {
            stft.pushSample(
                rawL = rawL,
                rawR = rawR,
                effPlaneSep = effPlaneSep,
                effAmb = effAmb,
                voiceSetting = voiceSetting,
                prevVocGateSmooth = f.vocGateSmooth,
                reducedCpuTier = reducedCpuTier,
            )
            f.sigL = stft.outSigL
            f.sigR = stft.outSigR
            f.refAlignedL = stft.outRefAlignedL
            f.refAlignedR = stft.outRefAlignedR
            f.stftVocGate = stft.stftVocGate
            f.stftCenterPurity = stft.stftCenterPurity
            f.stftHarmonicity = stft.stftHarmonicity
            f.stftCoherence = stft.stftCoherence
            f.stftSpeakerChange = stft.speakerChangeScore
            f.stftSyllabicMod = stft.stftSyllabicMod
            f.barkSideDuckAvg = stft.barkSideDuckAvg
        } else {
            f.sigL = rawL
            f.sigR = rawR
            f.refAlignedL = rawL
            f.refAlignedR = rawR
            f.stftVocGate = 0.0
            f.stftCenterPurity = 1.0
            f.stftHarmonicity = 0.0
            f.stftCoherence = 1.0
            f.stftSpeakerChange = 0.0
            f.stftSyllabicMod = 0.0
            f.barkSideDuckAvg = 0.0
        }

        f.mid = (f.sigL + f.sigR) * 0.5
        f.side = (f.sigL - f.sigR) * 0.5

        for (stage in orderedStages) {
            stage.process(f)
        }

        ctrlCounter++
        if (ctrlCounter >= 64) {
            ctrlCounter = 0
            vocalPlane.updateControlRate(f)
            limiter.updateControlRate(f)
        }
    }
}
