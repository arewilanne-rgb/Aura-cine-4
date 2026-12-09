package com.example.player

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import com.example.data.AuraCalMode
import com.example.data.AuraSettings
import com.example.data.AuraSpaceMode
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tanh

/**
 * Real-time native Jetpack Media3 [BaseAudioProcessor] powering the offline Cinema Player.
 *
 * Zero-allocation audio render path supporting:
 * - 4 live modes: v66 Pur (0), Actuel (1), Sur-Mesure (2), Aura Next (3)
 * - 3-plane Mid/Side separation (voice chest/presence/breath, side ambience + vertical dome air, sub-bass)
 * - Pre-impact dynamic contrast preservation (`calmBed`) in Aura Next / Sur-Mesure
 * - Dedicated 6-stage Samsung Galaxy Tab S8 Ultra 4-speaker acoustic calibration
 *   (active ONLY in Aura Next / Sur-Mesure on built-in speakers; auto-bypassed on headphones & v66/Actuel)
 * - BS.1770-4 K-weighted energy-integrated A/B loudness alignment
 */
@OptIn(UnstableApi::class)
class AuraNativeDspProcessor(
    private val onTelemetry: (abGainDb: Float, abScene: String) -> Unit = { _, _ -> },
) : BaseAudioProcessor() {

    data class DspConfig(
        val enabled: Boolean = true,
        val calMode: AuraCalMode = AuraCalMode.NEXT,
        val space: AuraSpaceMode = AuraSpaceMode.DOLBY,
        val voice: Float = 0.60f,
        val bass: Float = 0.55f,
        val immersion: Float = 0.50f,
        val punch: Float = 0.50f,
        val room: Float = 0.50f,
        val cinema: Boolean = false,
        val loud: Boolean = true,
        val heightSound: Boolean = true,
        val calVoiceBody: Float = 1.00f,
        val calSighDetail: Float = 1.00f,
        val calPlaneSep: Float = 1.00f,
        val calAmbClarity: Float = 1.00f,
        val calSubImpact: Float = 1.00f,
        val abRefMode: AuraCalMode = AuraCalMode.V66,
        val abMatchEnabled: Boolean = true,
        val abMatchLocked: Boolean = false,
        val tabS8UltraCalEnabled: Boolean = true,
        val isExternalOutput: Boolean = false,
        val isLandscape: Boolean = true,
        val volumeDb: Float = -6f,
    ) {
        companion object {
            fun from(
                settings: AuraSettings,
                isExternalOutput: Boolean,
                isLandscape: Boolean,
                volumeDb: Float,
            ): DspConfig = DspConfig(
                enabled = settings.enabled,
                calMode = settings.calMode,
                space = settings.space,
                voice = settings.voice,
                bass = settings.bass,
                immersion = settings.immersion,
                punch = settings.punch,
                room = settings.room,
                cinema = settings.cinema,
                loud = settings.loud,
                heightSound = settings.heightSound,
                calVoiceBody = settings.calVoiceBody,
                calSighDetail = settings.calSighDetail,
                calPlaneSep = settings.calPlaneSep,
                calAmbClarity = settings.calAmbClarity,
                calSubImpact = settings.calSubImpact,
                abRefMode = settings.abRefMode,
                abMatchEnabled = settings.abMatchEnabled,
                abMatchLocked = settings.abMatchLocked,
                tabS8UltraCalEnabled = settings.tabS8UltraCalEnabled,
                isExternalOutput = isExternalOutput,
                isLandscape = isLandscape,
                volumeDb = volumeDb,
            )
        }
    }

    /** Lightweight stereo double-precision Transposed Direct Form II Biquad filter. */
    private class StereoBiquad {
        var b0 = 1.0; var b1 = 0.0; var b2 = 0.0; var a1 = 0.0; var a2 = 0.0
        var z1L = 0.0; var z2L = 0.0
        var z1R = 0.0; var z2R = 0.0

        fun resetState() {
            z1L = 0.0; z2L = 0.0; z1R = 0.0; z2R = 0.0
        }

        fun setPeaking(fs: Double, freq: Double, q: Double, gainDb: Double) {
            val f = freq.coerceIn(18.0, fs * 0.45)
            val a = 10.0.pow(gainDb / 40.0)
            val w0 = 2.0 * PI * f / fs
            val cw = cos(w0)
            val alpha = sin(w0) / (2.0 * q.coerceAtLeast(0.1))
            val a0 = 1.0 + alpha / a
            b0 = (1.0 + alpha * a) / a0
            b1 = (-2.0 * cw) / a0
            b2 = (1.0 - alpha * a) / a0
            a1 = (-2.0 * cw) / a0
            a2 = (1.0 - alpha / a) / a0
        }

        fun setHighPass(fs: Double, freq: Double, q: Double) {
            val f = freq.coerceIn(15.0, fs * 0.45)
            val w0 = 2.0 * PI * f / fs
            val cw = cos(w0)
            val alpha = sin(w0) / (2.0 * q.coerceAtLeast(0.1))
            val a0 = 1.0 + alpha
            b0 = (1.0 + cw) * 0.5 / a0
            b1 = -(1.0 + cw) / a0
            b2 = (1.0 + cw) * 0.5 / a0
            a1 = (-2.0 * cw) / a0
            a2 = (1.0 - alpha) / a0
        }

        fun setHighShelf(fs: Double, freq: Double, slope: Double, gainDb: Double) {
            val f = freq.coerceIn(100.0, fs * 0.45)
            val a = 10.0.pow(gainDb / 40.0)
            val w0 = 2.0 * PI * f / fs
            val cw = cos(w0)
            val sw = sin(w0)
            val alpha = sw * 0.5 * sqrt((a + 1.0 / a) * (1.0 / slope - 1.0) + 2.0)
            val twoSqrtAAlpha = 2.0 * sqrt(a) * alpha
            val a0 = (a + 1.0) - (a - 1.0) * cw + twoSqrtAAlpha
            b0 = (a * ((a + 1.0) + (a - 1.0) * cw + twoSqrtAAlpha)) / a0
            b1 = (-2.0 * a * ((a - 1.0) + (a + 1.0) * cw)) / a0
            b2 = (a * ((a + 1.0) + (a - 1.0) * cw - twoSqrtAAlpha)) / a0
            a1 = (2.0 * ((a - 1.0) - (a + 1.0) * cw)) / a0
            a2 = ((a + 1.0) - (a - 1.0) * cw - twoSqrtAAlpha) / a0
        }

        fun processL(x: Double): Double {
            val y = b0 * x + z1L
            z1L = b1 * x - a1 * y + z2L
            z2L = b2 * x - a2 * y
            return y
        }

        fun processR(x: Double): Double {
            val y = b0 * x + z1R
            z1R = b1 * x - a1 * y + z2R
            z2R = b2 * x - a2 * y
            return y
        }
    }

    /** Single-channel double-precision biquad for Mid/Side plane shaping. */
    private class MonoBiquad {
        var b0 = 1.0; var b1 = 0.0; var b2 = 0.0; var a1 = 0.0; var a2 = 0.0
        var z1 = 0.0; var z2 = 0.0

        fun resetState() {
            z1 = 0.0; z2 = 0.0
        }

        fun setPeaking(fs: Double, freq: Double, q: Double, gainDb: Double) {
            val f = freq.coerceIn(18.0, fs * 0.45)
            val a = 10.0.pow(gainDb / 40.0)
            val w0 = 2.0 * PI * f / fs
            val cw = cos(w0)
            val alpha = sin(w0) / (2.0 * q.coerceAtLeast(0.1))
            val a0 = 1.0 + alpha / a
            b0 = (1.0 + alpha * a) / a0
            b1 = (-2.0 * cw) / a0
            b2 = (1.0 - alpha * a) / a0
            a1 = (-2.0 * cw) / a0
            a2 = (1.0 - alpha / a) / a0
        }

        fun setBandPass(fs: Double, freq: Double, q: Double) {
            val f = freq.coerceIn(30.0, fs * 0.45)
            val w0 = 2.0 * PI * f / fs
            val cw = cos(w0)
            val alpha = sin(w0) / (2.0 * q.coerceAtLeast(0.1))
            val a0 = 1.0 + alpha
            b0 = alpha / a0
            b1 = 0.0
            b2 = -alpha / a0
            a1 = (-2.0 * cw) / a0
            a2 = (1.0 - alpha) / a0
        }

        fun setHighShelf(fs: Double, freq: Double, gainDb: Double) {
            val f = freq.coerceIn(120.0, fs * 0.45)
            val a = 10.0.pow(gainDb / 40.0)
            val w0 = 2.0 * PI * f / fs
            val cw = cos(w0)
            val sw = sin(w0)
            val alpha = sw * 0.5 * sqrt((a + 1.0 / a) * (1.0 / 0.85 - 1.0) + 2.0)
            val twoSqrtAAlpha = 2.0 * sqrt(a) * alpha
            val a0 = (a + 1.0) - (a - 1.0) * cw + twoSqrtAAlpha
            b0 = (a * ((a + 1.0) + (a - 1.0) * cw + twoSqrtAAlpha)) / a0
            b1 = (-2.0 * a * ((a - 1.0) + (a + 1.0) * cw)) / a0
            b2 = (a * ((a + 1.0) + (a - 1.0) * cw - twoSqrtAAlpha)) / a0
            a1 = (2.0 * ((a - 1.0) - (a + 1.0) * cw)) / a0
            a2 = ((a + 1.0) - (a - 1.0) * cw - twoSqrtAAlpha) / a0
        }

        fun process(x: Double): Double {
            val y = b0 * x + z1
            z1 = b1 * x - a1 * y + z2
            z2 = b2 * x - a2 * y
            return y
        }
    }

    @Volatile
    private var config: DspConfig = DspConfig()

    @Volatile
    var lastAbGainDb: Float = 0f
        private set

    @Volatile
    var lastAbScene: String = ""
        private set

    @Volatile
    var lastTruePeakDb: Float = -96f
        private set

    @Volatile
    var lastInCrestDb: Float = 4.1f
        private set

    @Volatile
    var lastOutCrestDb: Float = 4.1f
        private set

    @Volatile
    var lastCorrelation: Float = 1f
        private set

    @Volatile
    var lastStereoWidth: Float = 0f
        private set

    private var sampleRateHz: Double = 48000.0
    private var channelCount: Int = 2
    private var encoding: Int = C.ENCODING_PCM_16BIT

    // Mid/Side filters
    private val midVoiceChest = MonoBiquad()
    private val midVoiceChestResonator = MonoBiquad()
    private val midVoiceWarmthResonator = MonoBiquad()
    private val midV66PresenceResonator = MonoBiquad()
    private val midS8uBoxShield = MonoBiquad()
    private val midS8uGlareShield = MonoBiquad()
    private val midVoicePresence = MonoBiquad()
    private val midBreathAir = MonoBiquad()
    private val midSpeechBand = MonoBiquad()
    private val sideClarity = MonoBiquad()
    private val sideDomeAir = MonoBiquad()
    private val sideMudBand = MonoBiquad()

    // Dedicated Tab S8 Ultra 4-Speaker 6-stage EQ
    private val s8uHpf = StereoBiquad()
    private val s8uLowPunch = StereoBiquad()
    private val s8uWarmMid = StereoBiquad()
    private val s8uBoxCut = StereoBiquad()
    private val s8uGlareCut = StereoBiquad()
    private val s8uAirLift = StereoBiquad()

    // BS.1770-4 K-Weighting filters (ref & processed)
    private val kwShelfRef = StereoBiquad()
    private val kwHpfRef = StereoBiquad()
    private val kwShelfProc = StereoBiquad()
    private val kwHpfProc = StereoBiquad()

    // One-pole sub & dome helpers + DC blockers
    private var subLpCoeff = 0.025
    private var subLpL = 0.0
    private var subLpR = 0.0
    private var dcPrevInL = 0.0; private var dcPrevOutL = 0.0
    private var dcPrevInR = 0.0; private var dcPrevOutR = 0.0

    // Short decorrelated stereo ambience delay line (zero-alloc fixed ring buffer)
    private var reflBufL = FloatArray(1024)
    private var reflBufR = FloatArray(1024)
    private var reflWriteIdx = 0
    private var tap1 = 201
    private var tap2 = 341
    private var tap3 = 547

    // Dynamic envelopes for calm-vs-impact contrast (`calmBed`), anti-riser discriminator & gain sharing
    private var fastEnv = 0.0
    private var medEnv = 0.0
    private var slowEnv = 0.0
    private var riserRamp = 0.0
    private var speechEnv = 0.0
    private var centerPurityEnv = 0.0
    private var calmBedGain = 1.0
    private var impactBoost = 1.0
    private var gainShareSmooth = 1.0

    // Objective telemetry trackers (Crest, True-Peak, Correlation, Width)
    private var inPkFast = 0.0
    private var inPwrSlow = 1e-9
    private var outPkFast = 0.0
    private var outPwrSlow = 1e-9
    private var tpMax = 0.0
    private var corrLR = 0.0
    private var corrLL = 1e-12
    private var corrRR = 1e-12
    private var corrMid = 1e-12
    private var corrSide = 0.0

    // BS.1770 A/B integrated loudness energies & smoothed gain
    private var refKPower = 1e-6
    private var procKPower = 1e-6
    private var abGainDbSmooth = 0.0
    private var abGainLin = 1.0

    // Telemetry throttle
    private var telemetryCounter = 0
    private var telemetryIntervalFrames = 9600
    private var lastConfigApplied: DspConfig? = null

    fun updateConfig(newConfig: DspConfig) {
        config = newConfig
    }

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT &&
            inputAudioFormat.encoding != C.ENCODING_PCM_FLOAT
        ) {
            throw AudioProcessor.UnhandledAudioFormatException(inputAudioFormat)
        }
        if (inputAudioFormat.channelCount != 1 && inputAudioFormat.channelCount != 2) {
            // Pass through multichannel formats untouched if ever encountered
            return AudioProcessor.AudioFormat.NOT_SET
        }
        sampleRateHz = inputAudioFormat.sampleRate.toDouble().coerceIn(8000.0, 192000.0)
        channelCount = inputAudioFormat.channelCount
        encoding = inputAudioFormat.encoding

        setupSampleRateDependentBuffers()
        recomputeFilters(config)
        return inputAudioFormat
    }

    override fun onFlush() {
        resetDspState()
    }

    override fun onReset() {
        resetDspState()
        lastConfigApplied = null
    }

    private fun setupSampleRateDependentBuffers() {
        val fs = sampleRateHz
        subLpCoeff = 1.0 - exp(-2.0 * PI * 210.0 / fs)
        telemetryIntervalFrames = (fs / 5.0).toInt().coerceAtLeast(1024)

        val neededLen = max(1024, (fs * 0.025).toInt().nextPowerOfTwo())
        if (reflBufL.size != neededLen) {
            reflBufL = FloatArray(neededLen)
            reflBufR = FloatArray(neededLen)
        }
        tap1 = ((fs * 0.0042).toInt()).coerceIn(16, reflBufL.size - 8)
        tap2 = ((fs * 0.0071).toInt()).coerceIn(32, reflBufL.size - 8)
        tap3 = ((fs * 0.0114).toInt()).coerceIn(64, reflBufL.size - 8)

        // BS.1770-4 K-Weighting filters (fixed per sample rate)
        kwShelfRef.setHighShelf(fs, 1681.97, 0.7071, 4.0)
        kwHpfRef.setHighPass(fs, 38.135, 0.5003)
        kwShelfProc.setHighShelf(fs, 1681.97, 0.7071, 4.0)
        kwHpfProc.setHighPass(fs, 38.135, 0.5003)

        // Dedicated Tab S8 Ultra 4-Speaker 6-stage acoustic EQ (identical to WebView DSP)
        s8uHpf.setHighPass(fs, 68.0, 0.72)
        s8uLowPunch.setPeaking(fs, 112.0, 1.05, 1.6)
        s8uWarmMid.setPeaking(fs, 520.0, 1.15, 0.6)
        s8uBoxCut.setPeaking(fs, 1450.0, 1.25, -1.4)
        s8uGlareCut.setPeaking(fs, 2850.0, 1.40, -1.3)
        s8uAirLift.setPeaking(fs, 3900.0, 1.25, 0.9)

        // Speech band detector (140 Hz – 2.8 kHz vocal formants) + surgical 110–450 Hz & v66+ vocal resonators
        midSpeechBand.setBandPass(fs, 520.0, 0.55)
        midVoiceChestResonator.setBandPass(fs, 168.0, 1.10)
        midVoiceWarmthResonator.setBandPass(fs, 330.0, 1.05)
        midV66PresenceResonator.setBandPass(fs, 1800.0, 0.58)
        midS8uBoxShield.setBandPass(fs, 1450.0, 1.35)
        midS8uGlareShield.setBandPass(fs, 2850.0, 1.45)
        sideMudBand.setBandPass(fs, 240.0, 0.85)

        resetDspState()
    }

    private fun resetDspState() {
        midVoiceChest.resetState()
        midVoiceChestResonator.resetState()
        midVoiceWarmthResonator.resetState()
        midV66PresenceResonator.resetState()
        midS8uBoxShield.resetState()
        midS8uGlareShield.resetState()
        midVoicePresence.resetState()
        midBreathAir.resetState()
        midSpeechBand.resetState()
        sideClarity.resetState()
        sideDomeAir.resetState()
        sideMudBand.resetState()
        s8uHpf.resetState()
        s8uLowPunch.resetState()
        s8uWarmMid.resetState()
        s8uBoxCut.resetState()
        s8uGlareCut.resetState()
        s8uAirLift.resetState()
        kwShelfRef.resetState()
        kwHpfRef.resetState()
        kwShelfProc.resetState()
        kwHpfProc.resetState()
        reflBufL.fill(0f)
        reflBufR.fill(0f)
        reflWriteIdx = 0
        subLpL = 0.0; subLpR = 0.0
        dcPrevInL = 0.0; dcPrevOutL = 0.0
        dcPrevInR = 0.0; dcPrevOutR = 0.0
        fastEnv = 0.0; medEnv = 0.0; slowEnv = 0.0; riserRamp = 0.0; speechEnv = 0.0; centerPurityEnv = 0.0
        calmBedGain = 1.0; impactBoost = 1.0; gainShareSmooth = 1.0
        inPkFast = 0.0; inPwrSlow = 1e-9; outPkFast = 0.0; outPwrSlow = 1e-9; tpMax = 0.0
        corrLR = 0.0; corrLL = 1e-12; corrRR = 1e-12; corrMid = 1e-12; corrSide = 0.0
        refKPower = 1e-6; procKPower = 1e-6
        abGainDbSmooth = 0.0; abGainLin = 1.0
        telemetryCounter = 0
    }

    private fun computeGainShare(dirL: Double, dirR: Double, addL: Double, addR: Double, ceil: Double): Double {
        val totL = abs(dirL + addL)
        val totR = abs(dirR + addR)
        if (totL <= ceil && totR <= ceil) return 1.0
        var sL = 1.0
        var sR = 1.0
        if (totL > ceil) {
            val dA = abs(dirL)
            val aA = abs(addL)
            if (aA > 1e-9 && totL > dA) {
                val room = if (ceil > dA) ceil - dA else 0.0
                sL = room / aA
            }
        }
        if (totR > ceil) {
            val dA = abs(dirR)
            val aA = abs(addR)
            if (aA > 1e-9 && totR > dA) {
                val room = if (ceil > dA) ceil - dA else 0.0
                sR = room / aA
            }
        }
        return min(sL, sR).coerceIn(0.0, 1.0)
    }

    private fun recomputeFilters(cfg: DspConfig) {
        val fs = sampleRateHz
        val isV66 = cfg.calMode == AuraCalMode.V66
        val isNextOrCustom = cfg.calMode == AuraCalMode.NEXT || cfg.calMode == AuraCalMode.CUSTOM

        // Base chest gain stays at 1.00 for non-vocal signals; manual calVoiceBody delta is applied dynamically via vocGate
        val baseVoiceBody = if (isV66) 0.72 else 1.00
        val effSigh = when (cfg.calMode) {
            AuraCalMode.V66 -> 0.78
            AuraCalMode.CURRENT, AuraCalMode.NEXT -> 1.00
            AuraCalMode.CUSTOM -> cfg.calSighDetail.toDouble().coerceIn(0.40, 1.80)
        }
        val effAmb = when (cfg.calMode) {
            AuraCalMode.V66 -> 0.86
            AuraCalMode.CURRENT, AuraCalMode.NEXT -> 1.00
            AuraCalMode.CUSTOM -> cfg.calAmbClarity.toDouble().coerceIn(0.50, 1.80)
        }

        val voiceNorm = cfg.voice.toDouble().coerceIn(0.0, 1.0)
        val chestGainDb = (1.2 + 2.4 * voiceNorm) * baseVoiceBody * (if (isV66) 0.75 else 1.0)
        val presenceGainDb = (1.6 + 3.2 * voiceNorm) * (if (isNextOrCustom) 1.08 else 0.92)
        val breathGainDb = (0.8 + 1.8 * voiceNorm) * effSigh * (if (isV66) 0.70 else 1.0)
        val sideClarityDb = (0.6 + 2.2 * cfg.immersion.toDouble()) * effAmb
        val domeAirDb = if (cfg.heightSound && cfg.space != AuraSpaceMode.STEREO) {
            (1.1 + 1.8 * cfg.immersion.toDouble()) * (if (isNextOrCustom) 1.15 else 0.75)
        } else {
            0.0
        }

        midVoiceChest.setPeaking(fs, 162.0, 1.10, chestGainDb.coerceIn(-2.0, 6.0))
        midVoicePresence.setPeaking(fs, 2150.0, 1.05, presenceGainDb.coerceIn(-2.0, 6.5))
        midBreathAir.setHighShelf(fs, 4400.0, breathGainDb.coerceIn(-2.0, 5.0))
        sideClarity.setPeaking(fs, 1850.0, 0.85, sideClarityDb.coerceIn(-2.0, 5.0))
        sideDomeAir.setHighShelf(fs, 3400.0, domeAirDb.coerceIn(0.0, 4.5))
        lastConfigApplied = cfg
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val remaining = inputBuffer.remaining()
        if (remaining == 0) return

        val cfg = config
        if (cfg != lastConfigApplied) {
            recomputeFilters(cfg)
        }

        val outBuf = replaceOutputBuffer(remaining)
        outBuf.order(ByteOrder.nativeOrder())

        if (!cfg.enabled) {
            outBuf.put(inputBuffer)
            outBuf.flip()
            return
        }

        val bytesPerSample = if (encoding == C.ENCODING_PCM_FLOAT) 4 else 2
        val frameSize = bytesPerSample * channelCount
        val frameCount = remaining / frameSize
        if (frameCount <= 0) {
            outBuf.put(inputBuffer)
            outBuf.flip()
            return
        }

        val isNextOrCustom = cfg.calMode == AuraCalMode.NEXT || cfg.calMode == AuraCalMode.CUSTOM
        val isV66 = cfg.calMode == AuraCalMode.V66
        val applyS8uCal = isNextOrCustom && cfg.tabS8UltraCalEnabled && !cfg.isExternalOutput

        val effPlaneSep = when (cfg.calMode) {
            AuraCalMode.V66 -> 0.0
            AuraCalMode.CURRENT, AuraCalMode.NEXT -> 1.0
            AuraCalMode.CUSTOM -> cfg.calPlaneSep.toDouble().coerceIn(0.50, 1.80)
        }
        val effSubImpact = when (cfg.calMode) {
            AuraCalMode.V66 -> 0.90
            AuraCalMode.CURRENT, AuraCalMode.NEXT -> 1.00
            AuraCalMode.CUSTOM -> cfg.calSubImpact.toDouble().coerceIn(0.50, 1.80)
        }

        val spaceWidthMul = when (cfg.space) {
            AuraSpaceMode.DOLBY -> if (cfg.isExternalOutput) 1.24 else if (cfg.isLandscape) 1.38 else 1.18
            AuraSpaceMode.AURA -> if (cfg.isExternalOutput) 1.18 else if (cfg.isLandscape) 1.28 else 1.14
            AuraSpaceMode.STEREO -> 1.00
        }
        val widthGain = 1.0 + (spaceWidthMul - 1.0) * (0.45 + 0.55 * cfg.immersion.toDouble()) *
            (if (isV66) 0.85 else 0.90 + 0.22 * effPlaneSep)
        val roomMix = if (cfg.space == AuraSpaceMode.STEREO) {
            0.0
        } else {
            (0.05 + 0.14 * cfg.room.toDouble()) * (if (cfg.cinema) 1.25 else 1.0) *
                (if (isNextOrCustom) 1.05 else 0.85)
        }
        val subBoost = (0.12 + 0.36 * cfg.bass.toDouble()) * effSubImpact *
            (if (cfg.loud && cfg.volumeDb < -12f) 1.18 else 1.0)
        val punchScale = (0.08 + 0.28 * cfg.punch.toDouble()) * effSubImpact

        val mask = reflBufL.size - 1
        val fastAtk = 1.0 - exp(-1.0 / (sampleRateHz * 0.004))
        val fastRel = 1.0 - exp(-1.0 / (sampleRateHz * 0.065))
        val medAtk = 1.0 - exp(-1.0 / (sampleRateHz * 0.018))
        val medRel = 1.0 - exp(-1.0 / (sampleRateHz * 0.085))
        val slowAlpha = 1.0 - exp(-1.0 / (sampleRateHz * 0.650))
        val speechAlpha = 1.0 - exp(-1.0 / (sampleRateHz * 0.060))
        val bedSmooth = 1.0 - exp(-1.0 / (sampleRateHz * 0.085))
        val bedRelease = 1.0 - exp(-1.0 / (sampleRateHz * 0.010))
        val shareAtk = 1.0 - exp(-1.0 / (sampleRateHz * 0.0005))
        val shareRel = 1.0 - exp(-1.0 / (sampleRateHz * 0.032))
        val kIntAlpha = 1.0 - exp(-1.0 / (sampleRateHz * 1.6))
        val abSmoothAlpha = 1.0 - exp(-1.0 / (sampleRateHz * 0.28))

        val isFloat = encoding == C.ENCODING_PCM_FLOAT
        val isStereo = channelCount == 2

        val vBassDelta = if (isNextOrCustom) {
            cfg.calVoiceBody.toDouble().coerceIn(0.50, 1.80) - 1.0
        } else {
            0.0
        }
        val v66PresScale = if (isNextOrCustom) (0.20 + 0.16 * cfg.voice.toDouble().coerceIn(0.0, 1.0)) else 0.0
        val s8uShieldScale = if (applyS8uCal) (if (cfg.isLandscape) 0.24 else 0.20) else 0.0

        for (i in 0 until frameCount) {
            val inL: Double
            val inR: Double
            if (isFloat) {
                inL = inputBuffer.float.toDouble()
                inR = if (isStereo) inputBuffer.float.toDouble() else inL
            } else {
                inL = inputBuffer.short.toDouble() / 32768.0
                inR = if (isStereo) inputBuffer.short.toDouble() / 32768.0 else inL
            }

            // Track original dry input crest factor
            val inAbs = max(abs(inL), abs(inR))
            val inPwr = 0.5 * (inL * inL + inR * inR)
            inPkFast += (if (inAbs > inPkFast) shareAtk else fastRel) * (inAbs - inPkFast)
            inPwrSlow += slowAlpha * (inPwr - inPwrSlow)

            // 1. Mid / Side decomposition
            val mid = (inL + inR) * 0.5
            val side = (inL - inR) * 0.5

            // 2. Dynamic scene, center-voice purity & Anti-Riser impact discriminator
            val absMid = abs(mid)
            val absSide = abs(side)
            val monoAbs = absMid + 0.35 * absSide
            fastEnv += (if (monoAbs > fastEnv) fastAtk else fastRel) * (monoAbs - fastEnv)
            medEnv += (if (monoAbs > medEnv) medAtk else medRel) * (monoAbs - medEnv)
            slowEnv += slowAlpha * (monoAbs - slowEnv)

            // Anti-Riser / Anti-Swell discriminator: steady ramps elevate medEnv/slowEnv without sharp fastEnv/medEnv onset
            val midOverSlow = medEnv / (slowEnv + 0.0025)
            val fastOverMed = fastEnv / (medEnv + 0.0025)
            if (fastOverMed > 1.48) {
                riserRamp *= 0.35
            } else {
                val rampTarget = if (midOverSlow > 1.12 && fastOverMed < 1.32) {
                    ((midOverSlow - 1.12) / 0.32).coerceIn(0.0, 1.0)
                } else {
                    0.0
                }
                riserRamp += medAtk * (rampTarget - riserRamp)
            }
            val riserVeto = if (isNextOrCustom) (1.0 - 0.88 * riserRamp).coerceIn(0.12, 1.0) else 1.0

            val instCenterPurity = if (absMid + absSide > 1e-5) {
                (absMid / (absMid + 1.15 * absSide)).coerceIn(0.0, 1.0)
            } else {
                0.0
            }
            centerPurityEnv += speechAlpha * (instCenterPurity - centerPurityEnv)

            val speechSig = midSpeechBand.process(mid)
            speechEnv += speechAlpha * (abs(speechSig) - speechEnv)
            val speechProb = (((speechEnv / (fastEnv + 1e-4)) - 0.14) * 2.15).coerceIn(0.0, 1.0)
            val centerGate = ((centerPurityEnv - 0.42) / 0.38).coerceIn(0.0, 1.0)
            // Strict vocal gate: ~1.0 on centered dialogue, 0.0 on wide stereo music/ambience
            val vocStrictGate = (speechProb * centerGate).coerceIn(0.0, 1.0)

            // Pre-impact calm-bed attenuation (Aura Next / Sur-Mesure ONLY):
            val isImpact = fastEnv > slowEnv * 1.42 && fastEnv > 0.045 && riserVeto > 0.45
            val calmTarget = if (isNextOrCustom && !isImpact) {
                val quietness = ((0.065 - slowEnv) / 0.055).coerceIn(0.0, 1.0)
                val nonSpeech = 1.0 - 0.72 * speechProb
                1.0 - 0.24 * quietness * nonSpeech
            } else {
                1.0
            }
            calmBedGain += (if (calmTarget > calmBedGain) bedRelease else bedSmooth) * (calmTarget - calmBedGain)

            val impactTarget = if (isImpact) {
                1.0 + punchScale * riserVeto * ((fastEnv - slowEnv * 1.3) * 3.5).coerceIn(0.0, 1.0)
            } else {
                1.0
            }
            impactBoost += (if (impactTarget > impactBoost) bedRelease else slowAlpha) * (impactTarget - impactBoost)

            // 3. Center Plane (1st Plane: Voice chest 110–250 Hz + warmth 250–450 Hz + v66 presence 1800 Hz + S8U vocal shield)
            val chestBand = midVoiceChestResonator.process(mid)
            val warmthBand = midVoiceWarmthResonator.process(mid)
            val sideLowMid = sideMudBand.process(side)

            var midOut = midVoiceChest.process(mid)
            midOut = midVoicePresence.process(midOut)
            midOut = midBreathAir.process(midOut)
            val v66PresBand = midV66PresenceResonator.process(midOut)
            val s8uBoxBand = midS8uBoxShield.process(midOut)
            val s8uGlareBand = midS8uGlareShield.process(midOut)
            if (isNextOrCustom && vocStrictGate > 1e-4) {
                midOut += v66PresBand * v66PresScale * vocStrictGate
                if (s8uShieldScale > 0.0) {
                    val shieldGate = max(vocStrictGate, 0.85 * centerGate)
                    midOut += (s8uBoxBand * 1.15 + s8uGlareBand * 1.05) * s8uShieldScale * shieldGate
                }
            }
            if (vBassDelta != 0.0 && vocStrictGate > 1e-4) {
                midOut += (chestBand * 1.35 + warmthBand * 1.05) * vBassDelta * vocStrictGate
            }

            // 4. Side & Vertical Dome Plane (2nd & 3rd Planes: Ambience clarity + complementary Z-axis carving + Dialogue Priority)
            var sideOut = sideClarity.process(side)
            sideOut = sideDomeAir.process(sideOut)
            if (vBassDelta > 0.0 && vocStrictGate > 1e-4) {
                val mudCarve = (0.24 * vBassDelta * vocStrictGate).coerceAtMost(0.22)
                sideOut -= mudCarve * sideLowMid
            }
            val dlgPriorityMul = if (isNextOrCustom) (1.0 - 0.32 * vocStrictGate) else 1.0

            // Write dry-ish ambience to decorrelated reflection ring buffer (zero vocal bass leak into 3rd plane)
            val reflInL = (sideOut * 0.7 + mid * 0.22).toFloat()
            val reflInR = (-sideOut * 0.7 + mid * 0.22).toFloat()
            reflBufL[reflWriteIdx] = reflInL
            reflBufR[reflWriteIdx] = reflInR

            val rL = (
                reflBufL[(reflWriteIdx - tap1) and mask] * 0.52 +
                    reflBufR[(reflWriteIdx - tap2) and mask] * 0.31 -
                    reflBufL[(reflWriteIdx - tap3) and mask] * 0.17
                ) * roomMix * calmBedGain * dlgPriorityMul
            val rR = (
                reflBufR[(reflWriteIdx - tap1) and mask] * 0.52 -
                    reflBufL[(reflWriteIdx - tap2) and mask] * 0.31 +
                    reflBufR[(reflWriteIdx - tap3) and mask] * 0.17
                ) * roomMix * calmBedGain * dlgPriorityMul
            reflWriteIdx = (reflWriteIdx + 1) and mask

            // 5. Sub-bass plane (< 210 Hz) with warm harmonic body on tablet speakers
            subLpL += subLpCoeff * (inL - subLpL)
            subLpR += subLpCoeff * (inR - subLpR)
            val subBodyL = tanh(subLpL * 1.65) * subBoost * calmBedGain * impactBoost
            val subBodyR = tanh(subLpR * 1.65) * subBoost * calmBedGain * impactBoost

            // 6. Recombine planes with Intelligent Predictive Gain Sharing (zero dry-mix compression at 100% immersion)
            val baseSide = sideOut * calmBedGain
            val extraSide = sideOut * (widthGain - 1.0).coerceAtLeast(0.0) * calmBedGain * dlgPriorityMul
            val dirL = midOut + baseSide
            val dirR = midOut - baseSide
            val addL = extraSide + rL + subBodyL
            val addR = -extraSide + rR + subBodyR
            if (isNextOrCustom) {
                val shareTgt = computeGainShare(dirL, dirR, addL, addR, 0.84 / abGainLin.coerceAtLeast(0.5))
                gainShareSmooth += (if (shareTgt < gainShareSmooth) shareAtk else shareRel) * (shareTgt - gainShareSmooth)
            } else {
                gainShareSmooth = 1.0
            }
            var outL = dirL + gainShareSmooth * addL
            var outR = dirR + gainShareSmooth * addR

            // Reference B path estimate (for real-time BS.1770 A/B loudness alignment)
            val refL = inL * 1.06
            val refR = inR * 1.06

            // 7. Dedicated Tab S8 Ultra 4-Speaker Acoustic Calibration (ONLY Next/Custom on speakers)
            if (applyS8uCal) {
                outL = s8uHpf.processL(outL)
                outR = s8uHpf.processR(outR)
                outL = s8uLowPunch.processL(outL)
                outR = s8uLowPunch.processR(outR)
                outL = s8uWarmMid.processL(outL)
                outR = s8uWarmMid.processR(outR)
                outL = s8uBoxCut.processL(outL)
                outR = s8uBoxCut.processR(outR)
                outL = s8uGlareCut.processL(outL)
                outR = s8uGlareCut.processR(outR)
                outL = s8uAirLift.processL(outL)
                outR = s8uAirLift.processR(outR)
            }

            // 8. BS.1770-4 K-Weighted Loudness Matching (compensated for manual Grave Voix boost)
            val kRefL = kwHpfRef.processL(kwShelfRef.processL(refL))
            val kRefR = kwHpfRef.processR(kwShelfRef.processR(refR))
            val kProcL = kwHpfProc.processL(kwShelfProc.processL(outL))
            val kProcR = kwHpfProc.processR(kwShelfProc.processR(outR))

            val refInstPower = 0.5 * (kRefL * kRefL + kRefR * kRefR)
            val vBoostPwrComp = if (isNextOrCustom && vBassDelta > 0.0) {
                1.0 / (1.0 + 0.55 * vBassDelta * vocStrictGate)
            } else {
                1.0
            }
            val procInstPower = 0.5 * (kProcL * kProcL + kProcR * kProcR) * vBoostPwrComp

            // Gate silence (-55 dBFS) so quiet gaps don't corrupt loudness matching
            if (refInstPower > 3.2e-6 && procInstPower > 3.2e-6) {
                refKPower += kIntAlpha * (refInstPower - refKPower)
                procKPower += kIntAlpha * (procInstPower - procKPower)
            }

            if (isNextOrCustom && cfg.abMatchEnabled) {
                if (!cfg.abMatchLocked) {
                    val targetDb = (10.0 * log10((refKPower + 1e-12) / (procKPower + 1e-12)))
                        .coerceIn(-6.0, 6.0)
                    abGainDbSmooth += abSmoothAlpha * (targetDb - abGainDbSmooth)
                }
                abGainLin = 10.0.pow(abGainDbSmooth / 20.0)
                outL *= abGainLin
                outR *= abGainLin
            } else {
                if (!cfg.abMatchLocked) {
                    abGainDbSmooth += abSmoothAlpha * (0.0 - abGainDbSmooth)
                }
                abGainLin = 1.0
            }

            // 9. DC blocker + transparent soft ceiling limiter (0-NaN guaranteed)
            val dcL = outL - dcPrevInL + 0.996 * dcPrevOutL
            dcPrevInL = outL; dcPrevOutL = dcL
            val dcR = outR - dcPrevInR + 0.996 * dcPrevOutR
            dcPrevInR = outR; dcPrevOutR = dcR

            val finL = softLimit(dcL)
            val finR = softLimit(dcR)

            val outAbs = max(abs(finL), abs(finR)).toDouble()
            val outPwr = 0.5 * (finL * finL + finR * finR).toDouble()
            outPkFast += (if (outAbs > outPkFast) shareAtk else fastRel) * (outAbs - outPkFast)
            outPwrSlow += slowAlpha * (outPwr - outPwrSlow)
            if (outAbs > tpMax) tpMax = outAbs
            corrLR += finL * finR
            corrLL += finL * finL
            corrRR += finR * finR
            val mFin = 0.5 * (finL + finR)
            val sFin = 0.5 * (finL - finR)
            corrMid += mFin * mFin
            corrSide += sFin * sFin

            if (isFloat) {
                outBuf.putFloat(finL)
                if (isStereo) outBuf.putFloat(finR)
            } else {
                outBuf.putShort(floatToPcm16(finL))
                if (isStereo) outBuf.putShort(floatToPcm16(finR))
            }

            telemetryCounter++
            if (telemetryCounter >= telemetryIntervalFrames) {
                telemetryCounter = 0
                val reportedDb = if (isNextOrCustom && cfg.abMatchEnabled) abGainDbSmooth.toFloat() else 0f
                val scene = buildSceneLabel(speechProb, isImpact, applyS8uCal, cfg.isExternalOutput)
                lastAbGainDb = reportedDb
                lastAbScene = scene
                lastTruePeakDb = if (tpMax > 1e-6) (20.0 * log10(tpMax)).toFloat() else -96f
                lastInCrestDb = (20.0 * log10((inPkFast / sqrt(inPwrSlow + 1e-12)).coerceIn(1.0, 8.0))).toFloat()
                lastOutCrestDb = (20.0 * log10((outPkFast / sqrt(outPwrSlow + 1e-12)).coerceIn(1.0, 8.0))).toFloat()
                lastCorrelation = (corrLR / sqrt(corrLL * corrRR + 1e-18)).coerceIn(-1.0, 1.0).toFloat()
                lastStereoWidth = sqrt(corrSide / (corrMid + corrSide + 1e-18)).coerceIn(0.0, 1.0).toFloat()
                tpMax *= 0.5
                corrLR = 0.0; corrLL = 1e-12; corrRR = 1e-12; corrMid = 1e-12; corrSide = 0.0
                onTelemetry(reportedDb, scene)
            }
        }

        // Consume any trailing odd bytes safely
        if (inputBuffer.hasRemaining()) {
            outBuf.put(inputBuffer)
        }
        outBuf.flip()
    }

    private fun buildSceneLabel(
        speechProb: Double,
        isImpact: Boolean,
        s8uActive: Boolean,
        isExternal: Boolean,
    ): String {
        val base = when {
            isImpact -> "Impact"
            speechProb > 0.45 -> "Voix"
            else -> "Cinéma"
        }
        return when {
            s8uActive -> "$base · S8U 4HP"
            isExternal -> "$base · Casque"
            else -> base
        }
    }

    private fun softLimit(x: Double): Float {
        if (!x.isFinite()) return 0f
        val ax = abs(x)
        if (ax <= 0.85) return x.toFloat()
        val knee = 0.85 + 0.13 * tanh((ax - 0.85) / 0.13)
        return (if (x >= 0.0) knee else -knee).toFloat()
    }

    private fun floatToPcm16(x: Float): Short {
        val clamped = x.coerceIn(-1f, 1f)
        val scaled = (clamped * 32767f).toInt().coerceIn(-32768, 32767)
        return scaled.toShort()
    }

    private fun Int.nextPowerOfTwo(): Int {
        var v = max(1, this - 1)
        v = v or (v shr 1)
        v = v or (v shr 2)
        v = v or (v shr 4)
        v = v or (v shr 8)
        v = v or (v shr 16)
        return v + 1
    }
}
