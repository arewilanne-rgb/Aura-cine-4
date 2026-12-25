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
    val streamAnalyzer = StreamAndMusicAnalyzer()

    private val orderedStages: Array<DspStage> = arrayOf(
        vocalPlane,
        sidePlane,
        subBass,
        spatial,
        limiter,
    )

    val frame = DspFrame()
    private var ctrlCounter = 0

    // Next 11 Heritage parity envelope coefficients (strictly active on NEXT speakers only)
    private var hMotionAtk = 0.0006
    private var hMotionRel = 0.0001
    private var hDepthAtk = 0.0003
    private var hDepthRel = 0.00006
    private var hImpactAtk = 0.0026
    private var hImpactRel = 0.00013
    private var hPrevSideDiff = 0.0
    private var hMotionEnv = 0.0
    private var hDepthEnv = 0.0
    private var hImpactEnv = 0.0
    private var hRelSmEnv = 0.0
    // Smooth black-silence floor gate (-54..-42 dBFS, Next/Custom only; strictly 1.0 on V66/CURRENT)
    private var quietFloorAtk = 0.005
    private var quietFloorRel = 0.00012
    private var quietFloorEnv = 0.0
    private var quietFloorGateSm = 1.0

    /** Exact end-to-end algorithmic latency in samples (2.0 ms predictive lookahead limiter; STFT runs pure sidechain). */
    val totalLatencySamples: Int
        get() = if (frame.isNextOrCustom) limiter.lookaheadSamples else 0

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
        val l1b = DspTuning.L1b_Heritage
        hMotionAtk = 1.0 - kotlin.math.exp(-1.0 / (sampleRateHz * l1b.MOTION_ATK_MS * 0.001))
        hMotionRel = 1.0 - kotlin.math.exp(-1.0 / (sampleRateHz * l1b.MOTION_REL_MS * 0.001))
        hDepthAtk = 1.0 - kotlin.math.exp(-1.0 / (sampleRateHz * l1b.DEPTH_ATK_MS * 0.001))
        hDepthRel = 1.0 - kotlin.math.exp(-1.0 / (sampleRateHz * l1b.DEPTH_REL_MS * 0.001))
        hImpactAtk = 1.0 - kotlin.math.exp(-1.0 / (sampleRateHz * l1b.IMPACT_ATK_MS * 0.001))
        hImpactRel = 1.0 - kotlin.math.exp(-1.0 / (sampleRateHz * l1b.IMPACT_REL_MS * 0.001))
        quietFloorAtk = 1.0 - kotlin.math.exp(-1.0 / (sampleRateHz * 0.004))
        quietFloorRel = 1.0 - kotlin.math.exp(-1.0 / (sampleRateHz * 0.180))
        stft.prepare(sampleRateHz)
        streamAnalyzer.prepare(sampleRateHz)
        for (stage in orderedStages) {
            stage.prepare(sampleRateHz)
        }
        filterKeyInitialized = false
        ctrlCounter = 0
        resetHeritageEnvelopes()
    }

    fun reset() {
        stft.reset()
        streamAnalyzer.reset()
        for (stage in orderedStages) {
            stage.reset()
        }
        ctrlCounter = 0
        resetHeritageEnvelopes()
    }

    private fun resetHeritageEnvelopes() {
        hPrevSideDiff = 0.0
        hMotionEnv = 0.0
        hDepthEnv = 0.0
        hImpactEnv = 0.0
        hRelSmEnv = 0.0
        quietFloorEnv = 0.0
        quietFloorGateSm = 1.0
        frame.heritageActive = false
        frame.hMotion = 0.0
        frame.hDepth = 0.0
        frame.hImpact = 0.0
        frame.hRelSm = 0.0
        frame.quietFloorGate = 1.0
        frame.stftOrchComplex = 0.0
        frame.stageBloom = 0.0
        frame.stemVoice = 0.0
        frame.stemSfx = 0.0
        frame.stemMusic = 0.0
        frame.stemAmb = 0.0
        frame.stemVoiceMaskMid = 0.0
        frame.stemSfxMaskHi = 0.0
        frame.stemMusicMaskFull = 0.0
        frame.stemAmbMaskDiffuse = 0.0
        frame.stemAmbMaskDome = 0.0
        frame.stemVoicePres = 0.0
        frame.stemSfxCrack = 0.0
        frame.stemSfxBody = 0.0
        frame.stemMusicLoMid = 0.0
        frame.stemMusicHi = 0.0
        frame.stemSfxSimult = 0.0
        frame.stemAmbDomeSimult = 0.0
        frame.stemAmbDiffSimult = 0.0
        frame.stemMusicSimult = 0.0
        frame.stemBassClean = 0.0
        frame.stemLowOverlap = 0.0
        frame.stemVoiceMasking = 0.0
        frame.stemAmbAudio = 0.0
        frame.stemBassNonVocAudio = 0.0
    }

    fun attachAndroidContext(context: android.content.Context) {
        stft.neuralSeparator.attachAndroidContext(context)
    }

    fun shutdown() {
        stft.neuralSeparator.shutdown()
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
        val profile = DspTuning.L3_ModeIsolation.forMode(calMode)
        val effSigh = if (calMode == AuraCalMode.CUSTOM) {
            calSighDetail.toDouble().coerceIn(0.40, 1.80)
        } else {
            profile.defaultSighDetail
        }
        val effAmb = if (calMode == AuraCalMode.CUSTOM) {
            calAmbClarity.toDouble().coerceIn(0.50, 1.80)
        } else {
            profile.defaultAmbClarity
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
                sidechainOnly = true,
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
            f.barkDuckLowMid = stft.barkDuckLowMid
            f.barkDuckMid = stft.barkDuckMid
            f.barkDuckHiMid = stft.barkDuckHiMid
            f.stftOrchComplex = stft.orchSpectralComplex
            val ns = stft.neuralSeparator
            f.stemVoice = ns.stemVoice
            f.stemSfx = ns.stemSfx
            f.stemMusic = ns.stemMusic
            f.stemAmb = ns.stemAmb
            f.stemVoiceMaskMid = ns.voiceMaskMid
            f.stemSfxMaskHi = ns.sfxMaskMidHi
            f.stemMusicMaskFull = ns.musicMaskFull
            f.stemAmbMaskDiffuse = ns.ambMaskDiffuse * stft.nsBroadbandGate
            f.stemAmbMaskDome = ns.ambMaskDome * stft.nsBroadbandGate
            f.stemVoicePres = ns.voiceMaskPres
            f.stemSfxCrack = ns.sfxMaskCrack
            f.stemSfxBody = ns.sfxMaskBody
            f.stemMusicLoMid = ns.musicMaskLoMid
            f.stemMusicHi = ns.musicMaskHi
            val bbGate = stft.nsBroadbandGate
            f.stemSfxSimult = ns.sfxSimult * bbGate
            f.stemAmbDomeSimult = ns.ambDomeSimult * bbGate
            f.stemAmbDiffSimult = ns.ambDiffSimult * bbGate
            f.stemMusicSimult = ns.musicSimult * bbGate
            f.stemBassClean = ns.bassClean
            f.stemLowOverlap = ns.lowOverlap
            f.stemVoiceMasking = ns.voiceMasking
            f.stemAmbAudio = stft.outStemAmb
            f.stemBassNonVocAudio = stft.outStemBassNonVoc
            val absIn = kotlin.math.max(kotlin.math.abs(rawL), kotlin.math.abs(rawR))
            quietFloorEnv += (if (absIn > quietFloorEnv) quietFloorAtk else quietFloorRel) * (absIn - quietFloorEnv)
            val l1 = DspTuning.L1_FloorAndVocal
            val qfTgt = smoothStep(l1.QUIET_FLOOR_LO_LIN, l1.QUIET_FLOOR_HI_LIN, quietFloorEnv)
            quietFloorGateSm += (if (qfTgt > quietFloorGateSm) quietFloorAtk else quietFloorRel) * (qfTgt - quietFloorGateSm)
            f.quietFloorGate = quietFloorGateSm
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
            f.barkDuckLowMid = 0.0
            f.barkDuckMid = 0.0
            f.barkDuckHiMid = 0.0
            f.stftOrchComplex = 0.0
            f.stemVoice = 0.0
            f.stemSfx = 0.0
            f.stemMusic = 0.0
            f.stemAmb = 0.0
            f.stemVoiceMaskMid = 0.0
            f.stemSfxMaskHi = 0.0
            f.stemMusicMaskFull = 0.0
            f.stemAmbMaskDiffuse = 0.0
            f.stemAmbMaskDome = 0.0
            f.stemVoicePres = 0.0
            f.stemSfxCrack = 0.0
            f.stemSfxBody = 0.0
            f.stemMusicLoMid = 0.0
            f.stemMusicHi = 0.0
            f.stemSfxSimult = 0.0
            f.stemAmbDomeSimult = 0.0
            f.stemAmbDiffSimult = 0.0
            f.stemMusicSimult = 0.0
            f.stemBassClean = 0.0
            f.stemLowOverlap = 0.0
            f.stemVoiceMasking = 0.0
            f.stemAmbAudio = 0.0
            f.stemBassNonVocAudio = 0.0
            f.quietFloorGate = 1.0
        }

        f.mid = (f.sigL + f.sigR) * 0.5
        f.side = (f.sigL - f.sigR) * 0.5

        // [LOOP 1B] Next 11 Heritage smooth parity envelopes (strictly NEXT speakers only; 0.0 on V66/CURRENT/CUSTOM/HP)
        val isHeritage = (f.calMode == AuraCalMode.NEXT && !f.isExternalEffective)
        f.heritageActive = isHeritage
        if (isHeritage) {
            val lAbs = kotlin.math.abs(rawL)
            val rAbs = kotlin.math.abs(rawR)
            val lrSum = lAbs + rAbs + 1e-6
            val panInst = kotlin.math.abs(lAbs - rAbs) / lrSum
            val panDelta = kotlin.math.abs(panInst - hPrevSideDiff)
            hPrevSideDiff += 0.015 * (panInst - hPrevSideDiff)
            val motionTgt = smoothStep(0.08, 0.52, panInst + 1.8 * panDelta) * smoothStep(0.008, 0.045, lrSum)
            hMotionEnv += (if (motionTgt > hMotionEnv) hMotionAtk else hMotionRel) * (motionTgt - hMotionEnv)

            val sideRatioH = kotlin.math.abs(f.side) / (kotlin.math.abs(f.mid) + kotlin.math.abs(f.side) + 1e-6)
            val depthTgt = smoothStep(0.12, 0.48, sideRatioH) * (1.0 - 0.65 * f.vocGateSmooth)
            hDepthEnv += (if (depthTgt > hDepthEnv) hDepthAtk else hDepthRel) * (depthTgt - hDepthEnv)

            val impTgt = if (f.isImpact) 1.0 else smoothStep(1.04, 1.32, f.impactBoost)
            hImpactEnv += (if (impTgt > hImpactEnv) hImpactAtk else hImpactRel) * (impTgt - hImpactEnv)

            val relTgt = (0.45 * hMotionEnv + 0.35 * hDepthEnv + 0.20 * hImpactEnv) * DspTuning.L1b_Heritage.REL_GAIN_LIN
            hRelSmEnv += hDepthRel * (relTgt - hRelSmEnv)

            f.hMotion = hMotionEnv
            f.hDepth = hDepthEnv
            f.hImpact = hImpactEnv
            f.hRelSm = hRelSmEnv
        } else {
            f.hMotion = 0.0
            f.hDepth = 0.0
            f.hImpact = 0.0
            f.hRelSm = 0.0
        }

        streamAnalyzer.observeSample(f)

        for (stage in orderedStages) {
            stage.process(f)
        }

        ctrlCounter++
        if (ctrlCounter >= 64) {
            ctrlCounter = 0
            streamAnalyzer.updateControlRate(f)
            vocalPlane.updateControlRate(f)
            limiter.updateControlRate(f)
        }
    }
}
