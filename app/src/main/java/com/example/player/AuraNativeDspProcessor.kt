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
 * Optimised low-CPU zero-allocation render path supporting:
 * - 4 live modes: v66 Pur (0), Actuel (1), Sur-Mesure (2), Aura Next (3)
 * - Phase-coherent 100%-series Mid vocal chain (chest 175 Hz, warmth 330 Hz, v66+ 1.8 kHz clarity, 2.35 kHz presence, breath air)
 * - Side-only Tab S8 Ultra 1450/2850 Hz resonance cleaning so centered dialogue stays clean and projected
 * - True 2nd-order 105 Hz low-pass sub channel (prevents vocal fundamentals from intermodulating with bass)
 * - Anti-riser impact discriminator (`riserRamp` / `riserVeto`) & predictive multi-band Gain Sharing
 * - Control-rate (/64) BS.1770-4 K-weighted A/B loudness alignment with deadband & gentle slew rate (zero pumping)
 * - 1 Hz objective telemetry (AB gain, scene, True-Peak, Crest Factor in/out, Correlation, Stereo Width)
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

        fun setLowPass(fs: Double, freq: Double, q: Double) {
            val f = freq.coerceIn(20.0, fs * 0.45)
            val w0 = 2.0 * PI * f / fs
            val cw = cos(w0)
            val alpha = sin(w0) / (2.0 * q.coerceAtLeast(0.1))
            val a0 = 1.0 + alpha
            b0 = (1.0 - cw) * 0.5 / a0
            b1 = (1.0 - cw) / a0
            b2 = (1.0 - cw) * 0.5 / a0
            a1 = (-2.0 * cw) / a0
            a2 = (1.0 - alpha) / a0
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

    // Mid 100%-series vocal EQ chain (zero parallel phase cancellation, zero syllabic pumping)
    private val midVoiceChest = MonoBiquad()
    private val midVoiceWarmth = MonoBiquad()
    private val midV66Clarity = MonoBiquad()
    private val midVoicePresence = MonoBiquad()
    private val midBreathAir = MonoBiquad()
    private val midSpeechBand = MonoBiquad()

    // Side chain (ambience + vertical dome + S8U 1450/2850 Hz cuts moved off the centered vocal plane)
    private val sideClarity = MonoBiquad()
    private val sideDomeAir = MonoBiquad()
    private val sideS8uBoxCut = MonoBiquad()
    private val sideS8uGlareCut = MonoBiquad()
    private val sideMudBand = MonoBiquad()

    // Clean 2nd-order 105 Hz low-pass for sub-bass (zero voice fundamentals enter the sub channel)
    private val subLowPass = StereoBiquad()

    // Dedicated Tab S8 Ultra 4-Speaker contour (punch + warmth + air, without scooping centered vocals)
    private val s8uHpf = StereoBiquad()
    private val s8uLowPunch = StereoBiquad()
    private val s8uWarmMid = StereoBiquad()
    private val s8uAirLift = StereoBiquad()

    // BS.1770-4 K-Weighting filters (ref & processed)
    private val kwShelfRef = StereoBiquad()
    private val kwHpfRef = StereoBiquad()
    private val kwShelfProc = StereoBiquad()
    private val kwHpfProc = StereoBiquad()

    private var dcPrevInL = 0.0; private var dcPrevOutL = 0.0
    private var dcPrevInR = 0.0; private var dcPrevOutR = 0.0

    // Short decorrelated stereo ambience delay line (zero-alloc fixed ring buffer)
    private var reflBufL = FloatArray(1024)
    private var reflBufR = FloatArray(1024)
    private var reflWriteIdx = 0
    private var tap1 = 201
    private var tap2 = 341
    private var tap3 = 547

    // Slow speech/purity envelopes (280 ms -> rock-steady across syllables) + Anti-Riser impact discriminator
    private var fastEnv = 0.0
    private var medEnv = 0.0
    private var slowEnv = 0.0
    private var riserRamp = 0.0
    private var speechEnv = 0.0
    private var midEnvSlow = 0.0
    private var centerPurityEnv = 0.0
    private var vocGateSmooth = 0.0
    private var impactBoost = 1.0
    private var gainShareSmooth = 1.0
    private var lastAppliedChestBoostDb = Double.NaN
    private var lastAppliedWarmthBoostDb = Double.NaN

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

    // BS.1770 A/B integrated loudness energies & control-rate smoothed gain (/64 samples)
    private var refKPower = 1e-6
    private var procKPower = 1e-6
    private var abGainDbSmooth = 0.0
    private var abGainLin = 1.0
    private var ctrlCounter = 0

    // Telemetry throttle (1 Hz)
    private var telemetryCounter = 0
    private var telemetryIntervalFrames = 48000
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
        telemetryIntervalFrames = fs.toInt().coerceAtLeast(8000) // ~1 Hz

        val neededLen = max(1024, (fs * 0.025).toInt().nextPowerOfTwo())
        if (reflBufL.size != neededLen) {
            reflBufL = FloatArray(neededLen)
            reflBufR = FloatArray(neededLen)
        }
        tap1 = ((fs * 0.0042).toInt()).coerceIn(16, reflBufL.size - 8)
        tap2 = ((fs * 0.0071).toInt()).coerceIn(32, reflBufL.size - 8)
        tap3 = ((fs * 0.0114).toInt()).coerceIn(64, reflBufL.size - 8)

        // Clean 2nd-order 105 Hz low-pass for sub-bass (zero voice overlap)
        subLowPass.setLowPass(fs, 105.0, 0.7071)

        // BS.1770-4 K-Weighting filters
        kwShelfRef.setHighShelf(fs, 1681.97, 0.7071, 4.0)
        kwHpfRef.setHighPass(fs, 38.135, 0.5003)
        kwShelfProc.setHighShelf(fs, 1681.97, 0.7071, 4.0)
        kwHpfProc.setHighPass(fs, 38.135, 0.5003)

        // Dedicated Tab S8 Ultra 4-Speaker calibration:
        // Punch/Warmth/Air on final L/R, while 1450/2850 Hz cuts act on Side to keep center dialogue crystal clear
        s8uHpf.setHighPass(fs, 66.0, 0.7071)
        s8uLowPunch.setPeaking(fs, 112.0, 1.05, 1.6)
        s8uWarmMid.setPeaking(fs, 520.0, 1.15, 0.6)
        s8uAirLift.setPeaking(fs, 3900.0, 1.25, 0.9)
        sideS8uBoxCut.setPeaking(fs, 1450.0, 1.25, -1.6)
        sideS8uGlareCut.setPeaking(fs, 2850.0, 1.40, -1.4)

        midSpeechBand.setBandPass(fs, 520.0, 0.55)
        sideMudBand.setBandPass(fs, 240.0, 0.85)

        resetDspState()
    }

    private fun resetDspState() {
        midVoiceChest.resetState()
        midVoiceWarmth.resetState()
        midV66Clarity.resetState()
        midVoicePresence.resetState()
        midBreathAir.resetState()
        midSpeechBand.resetState()
        sideClarity.resetState()
        sideDomeAir.resetState()
        sideS8uBoxCut.resetState()
        sideS8uGlareCut.resetState()
        sideMudBand.resetState()
        s8uHpf.resetState()
        s8uLowPunch.resetState()
        s8uWarmMid.resetState()
        s8uAirLift.resetState()
        subLowPass.resetState()
        kwShelfRef.resetState()
        kwHpfRef.resetState()
        kwShelfProc.resetState()
        kwHpfProc.resetState()
        reflBufL.fill(0f)
        reflBufR.fill(0f)
        reflWriteIdx = 0
        dcPrevInL = 0.0; dcPrevOutL = 0.0
        dcPrevInR = 0.0; dcPrevOutR = 0.0
        fastEnv = 0.0; medEnv = 0.0; slowEnv = 0.0; riserRamp = 0.0
        speechEnv = 0.0; midEnvSlow = 0.0; centerPurityEnv = 0.0; vocGateSmooth = 0.0
        impactBoost = 1.0; gainShareSmooth = 1.0
        lastAppliedChestBoostDb = Double.NaN
        lastAppliedWarmthBoostDb = Double.NaN
        inPkFast = 0.0; inPwrSlow = 1e-9; outPkFast = 0.0; outPwrSlow = 1e-9; tpMax = 0.0
        corrLR = 0.0; corrLL = 1e-12; corrRR = 1e-12; corrMid = 1e-12; corrSide = 0.0
        refKPower = 1e-6; procKPower = 1e-6
        abGainDbSmooth = 0.0; abGainLin = 1.0
        ctrlCounter = 0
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
        val baseChestGainDb = ((1.0 + 2.0 * voiceNorm) * baseVoiceBody * (if (isV66) 0.75 else 1.0))
            .coerceIn(-2.0, 5.0)
        val v66ClarityDb = if (isNextOrCustom) (1.35 + 1.45 * voiceNorm) else 0.0
        val presenceGainDb = ((1.8 + 3.4 * voiceNorm) * (if (isNextOrCustom) 1.16 else 0.90))
            .coerceIn(-2.0, 7.0)
        val breathGainDb = ((0.8 + 1.8 * voiceNorm) * effSigh * (if (isV66) 0.70 else 1.0))
            .coerceIn(-2.0, 5.0)

        // Side kept subtle in vocal upper-mid band (~1.1 kHz) so center dialogue breathes effortlessly
        val sideClarityDb = ((0.5 + 1.6 * cfg.immersion.toDouble()) * effAmb).coerceIn(-2.0, 4.0)
        val domeAirDb = if (cfg.heightSound && cfg.space != AuraSpaceMode.STEREO) {
            ((1.0 + 1.6 * cfg.immersion.toDouble()) * (if (isNextOrCustom) 1.12 else 0.75)).coerceIn(0.0, 4.2)
        } else {
            0.0
        }

        midVoiceChest.setPeaking(fs, 175.0, 1.05, baseChestGainDb)
        midVoiceWarmth.setPeaking(fs, 330.0, 1.05, 0.0)
        lastAppliedChestBoostDb = baseChestGainDb
        lastAppliedWarmthBoostDb = 0.0
        midV66Clarity.setPeaking(fs, 1800.0, 0.82, v66ClarityDb)
        midVoicePresence.setPeaking(fs, 2350.0, 0.95, presenceGainDb)
        midBreathAir.setHighShelf(fs, 4600.0, breathGainDb)

        sideClarity.setPeaking(fs, 1150.0, 0.80, sideClarityDb)
        sideDomeAir.setHighShelf(fs, 4000.0, domeAirDb)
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
            AuraSpaceMode.DOLBY -> if (cfg.isExternalOutput) 1.20 else if (cfg.isLandscape) 1.30 else 1.15
            AuraSpaceMode.AURA -> if (cfg.isExternalOutput) 1.15 else if (cfg.isLandscape) 1.24 else 1.12
            AuraSpaceMode.STEREO -> 1.00
        }
        val widthGain = 1.0 + (spaceWidthMul - 1.0) * (0.45 + 0.55 * cfg.immersion.toDouble()) *
            (if (isV66) 0.85 else 0.90 + 0.20 * effPlaneSep)
        val roomMix = if (cfg.space == AuraSpaceMode.STEREO) {
            0.0
        } else {
            (0.04 + 0.12 * cfg.room.toDouble()) * (if (cfg.cinema) 1.20 else 1.0) *
                (if (isNextOrCustom) 1.02 else 0.85)
        }
        val subBoost = (0.10 + 0.30 * cfg.bass.toDouble()) * effSubImpact *
            (if (cfg.loud && cfg.volumeDb < -12f) 1.15 else 1.0)
        val punchScale = (0.08 + 0.26 * cfg.punch.toDouble()) * effSubImpact
        val midGain = if (isNextOrCustom) 1.06 else 1.00
        val headroom = 0.85

        val mask = reflBufL.size - 1
        val fastAtk = 1.0 - exp(-1.0 / (sampleRateHz * 0.004))
        val fastRel = 1.0 - exp(-1.0 / (sampleRateHz * 0.075))
        val medAtk = 1.0 - exp(-1.0 / (sampleRateHz * 0.018))
        val medRel = 1.0 - exp(-1.0 / (sampleRateHz * 0.085))
        val slowAlpha = 1.0 - exp(-1.0 / (sampleRateHz * 0.700))
        val speechAlpha = 1.0 - exp(-1.0 / (sampleRateHz * 0.220))
        val impactRelease = 1.0 - exp(-1.0 / (sampleRateHz * 0.014))
        val shareAtk = 1.0 - exp(-1.0 / (sampleRateHz * 0.0005))
        val shareRel = 1.0 - exp(-1.0 / (sampleRateHz * 0.032))
        val kIntAlpha = 1.0 - exp(-1.0 / (sampleRateHz * 2.2))

        val ctrlRateHz = sampleRateHz / 64.0
        val maxAbStepDbPerCtrl = 3.2 / ctrlRateHz

        val isFloat = encoding == C.ENCODING_PCM_FLOAT
        val isStereo = channelCount == 2

        val voiceNorm = cfg.voice.toDouble().coerceIn(0.0, 1.0)
        val baseChestDb = ((1.0 + 2.0 * voiceNorm) * (if (isV66) 0.75 else 1.0))
            .coerceIn(-2.0, 5.0)
        val vBassDelta = if (isNextOrCustom) {
            cfg.calVoiceBody.toDouble().coerceIn(0.50, 1.80) - 1.0
        } else {
            0.0
        }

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
            inPkFast += (if (inAbs > inPkFast) shareAtk else slowAlpha) * (inAbs - inPkFast)
            inPwrSlow += slowAlpha * (inPwr - inPwrSlow)

            // 1. Mid / Side decomposition
            val mid = (inL + inR) * 0.5
            val side = (inL - inR) * 0.5

            // 2. Dynamic scene, slow center-voice purity & Anti-Riser impact discriminator
            val absMid = abs(mid)
            val absSide = abs(side)
            val monoAbs = absMid + 0.35 * absSide
            fastEnv += (if (monoAbs > fastEnv) fastAtk else fastRel) * (monoAbs - fastEnv)
            medEnv += (if (monoAbs > medEnv) medAtk else medRel) * (monoAbs - medEnv)
            slowEnv += slowAlpha * (monoAbs - slowEnv)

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
            midEnvSlow += speechAlpha * (absMid - midEnvSlow)
            speechEnv += speechAlpha * (abs(speechSig) - speechEnv)
            val speechProb = (((speechEnv / (midEnvSlow + 1e-4)) - 0.16) * 2.5).coerceIn(0.0, 1.0)
            val centerGate = ((centerPurityEnv - 0.42) / 0.38).coerceIn(0.0, 1.0)
            vocGateSmooth = (speechProb * centerGate).coerceIn(0.0, 1.0)

            // Anti-riser sub impact boost (never dips/pumps voices or ambience)
            val isImpact = fastEnv > slowEnv * 1.45 && fastEnv > 0.045 && riserVeto > 0.45
            val impactTarget = if (isImpact) {
                1.0 + punchScale * riserVeto * ((fastEnv - slowEnv * 1.3) * 3.2).coerceIn(0.0, 1.0)
            } else {
                1.0
            }
            impactBoost += (if (impactTarget > impactBoost) impactRelease else slowAlpha) * (impactTarget - impactBoost)

            // 3. Center Plane (100% series, zero comb filtering, steady chest/warmth/v66-1.8kHz/presence/air)
            var midOut = midVoiceChest.process(mid)
            midOut = midVoiceWarmth.process(midOut)
            midOut = midV66Clarity.process(midOut)
            midOut = midVoicePresence.process(midOut)
            midOut = midBreathAir.process(midOut)
            midOut *= midGain

            // 4. Side & Vertical Dome Plane (S8U 1450/2850 Hz cuts isolated to Side + Dialogue Priority)
            val sideLowMid = sideMudBand.process(side)
            var sideOut = sideClarity.process(side)
            sideOut = sideDomeAir.process(sideOut)
            if (applyS8uCal) {
                sideOut = sideS8uBoxCut.process(sideOut)
                sideOut = sideS8uGlareCut.process(sideOut)
            }
            if (vBassDelta > 0.0 && vocGateSmooth > 1e-3) {
                val mudCarve = (0.20 * vBassDelta * vocGateSmooth).coerceAtMost(0.20)
                sideOut -= mudCarve * sideLowMid
            }
            val dlgPriorityMul = if (isNextOrCustom) (1.0 - 0.26 * vocGateSmooth) else 1.0

            val reflInL = (sideOut * 0.72 + mid * 0.16).toFloat()
            val reflInR = (-sideOut * 0.72 + mid * 0.16).toFloat()
            reflBufL[reflWriteIdx] = reflInL
            reflBufR[reflWriteIdx] = reflInR

            val rL = (
                reflBufL[(reflWriteIdx - tap1) and mask] * 0.52 +
                    reflBufR[(reflWriteIdx - tap2) and mask] * 0.31 -
                    reflBufL[(reflWriteIdx - tap3) and mask] * 0.17
                ) * roomMix * dlgPriorityMul
            val rR = (
                reflBufR[(reflWriteIdx - tap1) and mask] * 0.52 -
                    reflBufL[(reflWriteIdx - tap2) and mask] * 0.31 +
                    reflBufR[(reflWriteIdx - tap3) and mask] * 0.17
                ) * roomMix * dlgPriorityMul
            reflWriteIdx = (reflWriteIdx + 1) and mask

            // 5. Sub-bass strictly < 105 Hz (2nd-order linear LPF: zero voice leakage or tanh intermodulation)
            val subBodyL = subLowPass.processL(inL) * subBoost * impactBoost
            val subBodyR = subLowPass.processR(inR) * subBoost * impactBoost

            // 6. Recombine planes with Predictive Gain Sharing & clean headroom
            val baseSide = sideOut
            val extraSide = sideOut * (widthGain - 1.0).coerceAtLeast(0.0) * dlgPriorityMul
            val dirL = (midOut + baseSide) * headroom
            val dirR = (midOut - baseSide) * headroom
            val addL = (extraSide + rL + subBodyL) * headroom
            val addR = (-extraSide + rR + subBodyR) * headroom
            if (isNextOrCustom) {
                val shareTgt = computeGainShare(dirL, dirR, addL, addR, 0.88 / abGainLin.coerceAtLeast(0.5))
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
                outL = s8uAirLift.processL(outL)
                outR = s8uAirLift.processR(outR)
            }

            // 8. BS.1770-4 K-Weighted energy integration
            val kRefL = kwHpfRef.processL(kwShelfRef.processL(refL))
            val kRefR = kwHpfRef.processR(kwShelfRef.processR(refR))
            val kProcL = kwHpfProc.processL(kwShelfProc.processL(outL))
            val kProcR = kwHpfProc.processR(kwShelfProc.processR(outR))

            val refInstPower = 0.5 * (kRefL * kRefL + kRefR * kRefR)
            val vBoostPwrComp = if (isNextOrCustom && vBassDelta > 0.0) {
                1.0 / (1.0 + 0.55 * vBassDelta * vocGateSmooth)
            } else {
                1.0
            }
            val procInstPower = 0.5 * (kProcL * kProcL + kProcR * kProcR) * vBoostPwrComp

            if (refInstPower > 3.2e-6 && procInstPower > 3.2e-6) {
                refKPower += kIntAlpha * (refInstPower - refKPower)
                procKPower += kIntAlpha * (procInstPower - procKPower)
            }

            // Control-rate (/64): update series Grave Voix EQ + BS.1770 gain cleanly with zero audio-thread overhead
            ctrlCounter++
            if (ctrlCounter >= 64) {
                ctrlCounter = 0
                val chestDb = (baseChestDb + vBassDelta * 6.0 * vocGateSmooth).coerceIn(-3.0, 7.5)
                val warmthDb = (vBassDelta * 4.8 * vocGateSmooth).coerceIn(-2.5, 5.5)
                if (lastAppliedChestBoostDb.isNaN() || abs(chestDb - lastAppliedChestBoostDb) > 0.05) {
                    midVoiceChest.setPeaking(sampleRateHz, 175.0, 1.05, chestDb)
                    lastAppliedChestBoostDb = chestDb
                }
                if (lastAppliedWarmthBoostDb.isNaN() || abs(warmthDb - lastAppliedWarmthBoostDb) > 0.05) {
                    midVoiceWarmth.setPeaking(sampleRateHz, 330.0, 1.05, warmthDb)
                    lastAppliedWarmthBoostDb = warmthDb
                }

                if (isNextOrCustom && cfg.abMatchEnabled) {
                    if (!cfg.abMatchLocked) {
                        val targetDb = (10.0 * log10((refKPower + 1e-12) / (procKPower + 1e-12)))
                            .coerceIn(-4.5, 4.5)
                        val diff = targetDb - abGainDbSmooth
                        if (abs(diff) > 0.20) {
                            abGainDbSmooth += diff.coerceIn(-maxAbStepDbPerCtrl, maxAbStepDbPerCtrl)
                        }
                    }
                    abGainLin = 10.0.pow(abGainDbSmooth / 20.0)
                } else {
                    if (!cfg.abMatchLocked) {
                        val diff = -abGainDbSmooth
                        abGainDbSmooth += diff.coerceIn(-maxAbStepDbPerCtrl, maxAbStepDbPerCtrl)
                    }
                    abGainLin = 1.0
                }
            }

            if (isNextOrCustom && cfg.abMatchEnabled) {
                outL *= abGainLin
                outR *= abGainLin
            }

            // 9. DC blocker + transparent soft ceiling limiter (0.90 threshold, 0-NaN guaranteed)
            val dcL = outL - dcPrevInL + 0.996 * dcPrevOutL
            dcPrevInL = outL; dcPrevOutL = dcL
            val dcR = outR - dcPrevInR + 0.996 * dcPrevOutR
            dcPrevInR = outR; dcPrevOutR = dcR

            val finL = softLimit(dcL)
            val finR = softLimit(dcR)

            val outAbs = max(abs(finL), abs(finR)).toDouble()
            val outPwr = 0.5 * (finL * finL + finR * finR).toDouble()
            outPkFast += (if (outAbs > outPkFast) shareAtk else slowAlpha) * (outAbs - outPkFast)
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
        if (ax <= 0.90) return x.toFloat()
        val knee = 0.90 + 0.09 * tanh((ax - 0.90) / 0.09)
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
