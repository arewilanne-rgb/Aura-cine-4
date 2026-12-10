package com.example.player

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import com.example.data.AuraCalMode
import com.example.data.AuraSettings
import com.example.data.AuraSoundLook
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
 * - 3-stream STFT Wiener spectral separation (N=512/1024 dual-channel FFT + 8-band Bark vocal unmasking) for Next/Custom
 * - Phase-coherent 100%-series Mid vocal chain (chest 175 Hz, warmth 330 Hz, v66+ 1.8 kHz clarity, 2.35 kHz presence, breath air)
 * - Side-only Tab S8 Ultra 1450/2850 Hz resonance cleaning so centered dialogue stays clean and projected
 * - True 2nd-order 105 Hz low-pass sub channel + 90-degree Quadrature Bass Harmonic Synthesis (46/74 Hz -> 126 Hz)
 * - 4x4 Hadamard Micro-FDN room diffusion + Personalized Geometric XTC (speakers) + 3-Profile Binaural HRTF (headphones)
 * - Anti-riser impact discriminator (`riserRamp` / `riserVeto`) & predictive multi-band Gain Sharing
 * - Control-rate (/64) BS.1770-4 K-weighted time-aligned A/B loudness matching with deadband & gentle slew rate (zero pumping)
 * - 1 Hz objective telemetry (AB gain, scene, True-Peak, Crest Factor in/out, Correlation, Stereo Width, XTC delay)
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
        val dist: Float = 0.55f,
        val hrtfProfile: Int = -1,
        val look: AuraSoundLook = AuraSoundLook.AUTO,
        val reliefStrong: Boolean = false,
        val dolbyEnv: Boolean = true,
        val tuneGain: Float = 1.00f,
        val tuneBurst: Float = 1.00f,
        val tuneEnvDb: Float = 2.80f,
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
                dist = settings.dist,
                hrtfProfile = when {
                    settings.space == AuraSpaceMode.AURA -> 2
                    settings.cinema -> 1
                    else -> 0
                },
                look = settings.look,
                reliefStrong = settings.reliefStrong,
                dolbyEnv = settings.dolbyEnv,
                tuneGain = settings.tuneGain,
                tuneBurst = settings.tuneBurst,
                tuneEnvDb = settings.tuneEnvDb,
            )
        }
    }

    private class LookSpec(
        val chestExtraDb: Double,
        val warmthExtraDb: Double,
        val v66ClarityExtraDb: Double,
        val presExtraDb: Double,
        val breathExtraDb: Double,
        val airFreqHz: Double,
        val harshCutDb: Double,
        val sideClarityExtraDb: Double,
        val domeAirExtraDb: Double,
        val widthMul: Double,
        val roomMul: Double,
        val subMul: Double,
        val punchMul: Double,
        val midMul: Double,
        val outLevelDb: Double,
        val fdnCutHz: Double,
        val fdnFb: Double,
        val quadCap: Double,
        val quadDevSpk: Double,
        val quadDevHp: Double,
        val stereoRoomFloor: Double,
        val label: String?,
    )

    private companion object {
        val LOOK_NEUTRAL = LookSpec(
            chestExtraDb = 0.0, warmthExtraDb = 0.0, v66ClarityExtraDb = 0.0, presExtraDb = 0.0,
            breathExtraDb = 0.0, airFreqHz = 4600.0, harshCutDb = 0.0,
            sideClarityExtraDb = 0.0, domeAirExtraDb = 0.0,
            widthMul = 1.0, roomMul = 1.0, subMul = 1.0, punchMul = 1.0, midMul = 1.0,
            outLevelDb = 0.0, fdnCutHz = 3400.0, fdnFb = 0.145,
            quadCap = 1.38, quadDevSpk = 0.44, quadDevHp = 0.13, stereoRoomFloor = 0.0, label = null,
        )
        val LOOK_FANTASY = LookSpec(
            chestExtraDb = 0.6, warmthExtraDb = 0.7, v66ClarityExtraDb = 1.0, presExtraDb = 1.4,
            breathExtraDb = 2.4, airFreqHz = 6200.0, harshCutDb = -1.4,
            sideClarityExtraDb = 1.1, domeAirExtraDb = 2.2,
            widthMul = 1.16, roomMul = 1.38, subMul = 1.12, punchMul = 1.24, midMul = 1.05,
            outLevelDb = 0.0, fdnCutHz = 3600.0, fdnFb = 0.165,
            quadCap = 1.42, quadDevSpk = 0.46, quadDevHp = 0.16, stereoRoomFloor = 0.025, label = "Fantasy",
        )
        val LOOK_ACTION = LookSpec(
            chestExtraDb = 0.6, warmthExtraDb = -0.3, v66ClarityExtraDb = 1.2, presExtraDb = 2.0,
            breathExtraDb = 1.4, airFreqHz = 4800.0, harshCutDb = -1.2,
            sideClarityExtraDb = 0.6, domeAirExtraDb = 0.5,
            widthMul = 1.10, roomMul = 0.58, subMul = 1.24, punchMul = 1.68, midMul = 1.07,
            outLevelDb = 0.0, fdnCutHz = 3100.0, fdnFb = 0.125,
            quadCap = 1.50, quadDevSpk = 0.52, quadDevHp = 0.18, stereoRoomFloor = 0.0, label = "Action",
        )
        val LOOK_EMOTION = LookSpec(
            chestExtraDb = 1.5, warmthExtraDb = 0.75, v66ClarityExtraDb = 1.45, presExtraDb = 1.45,
            breathExtraDb = 2.4, airFreqHz = 6300.0, harshCutDb = -3.7,
            sideClarityExtraDb = 1.2, domeAirExtraDb = 2.0,
            widthMul = 1.24, roomMul = 1.50, subMul = 1.20, punchMul = 1.44, midMul = 1.10,
            outLevelDb = 0.0, fdnCutHz = 2650.0, fdnFb = 0.175,
            quadCap = 1.48, quadDevSpk = 0.48, quadDevHp = 0.19, stereoRoomFloor = 0.04, label = "Émotion",
        )
        val LOOK_VOICE = LookSpec(
            chestExtraDb = 1.3, warmthExtraDb = 0.8, v66ClarityExtraDb = 1.5, presExtraDb = 2.5,
            breathExtraDb = -0.4, airFreqHz = 5200.0, harshCutDb = -2.4,
            sideClarityExtraDb = -1.2, domeAirExtraDb = -1.5,
            widthMul = 0.70, roomMul = 0.22, subMul = 0.42, punchMul = 0.45, midMul = 1.11,
            outLevelDb = -1.6, fdnCutHz = 2400.0, fdnFb = 0.09,
            quadCap = 0.85, quadDevSpk = 0.20, quadDevHp = 0.07, stereoRoomFloor = 0.0, label = "Voix/Nuit",
        )
        val LOOK_CONCERT = LookSpec(
            chestExtraDb = 0.8, warmthExtraDb = 0.5, v66ClarityExtraDb = 0.6, presExtraDb = 0.9,
            breathExtraDb = 2.0, airFreqHz = 5800.0, harshCutDb = -1.0,
            sideClarityExtraDb = 1.5, domeAirExtraDb = 1.9,
            widthMul = 1.22, roomMul = 1.44, subMul = 1.08, punchMul = 1.06, midMul = 1.03,
            outLevelDb = 0.0, fdnCutHz = 3500.0, fdnFb = 0.165,
            quadCap = 1.40, quadDevSpk = 0.44, quadDevHp = 0.15, stereoRoomFloor = 0.03, label = "Concert",
        )

        fun lookSpec(look: AuraSoundLook): LookSpec = when (look) {
            AuraSoundLook.AUTO, AuraSoundLook.NONE -> LOOK_NEUTRAL
            AuraSoundLook.FANTASY -> LOOK_FANTASY
            AuraSoundLook.ACTION -> LOOK_ACTION
            AuraSoundLook.EMOTION -> LOOK_EMOTION
            AuraSoundLook.VOICE -> LOOK_VOICE
            AuraSoundLook.CONCERT -> LOOK_CONCERT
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

    @Volatile
    var lastXtcUs: Float = 137f
        private set

    @Volatile
    var lastVocGate: Float = 0f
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
    private val midEmoHarshGuard = MonoBiquad()
    private val midSpeechBand = MonoBiquad()
    private val midVocalRefHp = MonoBiquad()

    // Side chain (ambience + vertical dome + S8U 1450/2850 Hz cuts moved off the centered vocal plane)
    private val sideSubHp = MonoBiquad()
    private val sideXtcHp = MonoBiquad()
    private val sideDolbyEnvBand = MonoBiquad()
    private val sideClarity = MonoBiquad()
    private val sideDomeAir = MonoBiquad()
    private val sideS8uBoxCut = MonoBiquad()
    private val sideS8uGlareCut = MonoBiquad()
    private val sideMudBand = MonoBiquad()
    private val rearBlauertContour = StereoBiquad()

    // Clean 2nd-order 105 Hz low-pass + Quadrature Harmonic Synthesis (strictly < 165 Hz)
    private val subLowPass = StereoBiquad()
    private val quadBp1 = MonoBiquad()
    private val quadBp2 = MonoBiquad()
    private val quadHarmBp = MonoBiquad()
    private val quadHarmLpf = MonoBiquad()
    private var apB1 = 0.0; private var apB1X = 0.0; private var apB1Y = 0.0
    private var apB2 = 0.0; private var apB2X = 0.0; private var apB2Y = 0.0

    // Dedicated Tab S8 Ultra 4-Speaker contour (punch + warmth + air, without scooping centered vocals)
    private val s8uHpf = StereoBiquad()
    private val s8uLowPunch = StereoBiquad()
    private val s8uWarmMid = StereoBiquad()
    private val s8uAirLift = StereoBiquad()

    // Binaural Concha HRTF (2.75 kHz front/concha cue + 7.6 kHz pinna elevation notch on headphones)
    private val hrtfConcha = StereoBiquad()
    private val hrtfPinnaNotch = StereoBiquad()

    // BS.1770-4 K-Weighting filters (ref & processed)
    private val kwShelfRef = StereoBiquad()
    private val kwHpfRef = StereoBiquad()
    private val kwShelfProc = StereoBiquad()
    private val kwHpfProc = StereoBiquad()

    private var dcPrevInL = 0.0; private var dcPrevOutL = 0.0
    private var dcPrevInR = 0.0; private var dcPrevOutR = 0.0

    // 3-Stream Orthogonal STFT Wiener + 8-band Bark Vocal Unmasking (zero-alloc)
    private var vfN = 512
    private var vfH = 256
    private var vfNM = 511
    private var inW = 0
    private var hopCnt = 0
    private var inRingL = FloatArray(512)
    private var inRingR = FloatArray(512)
    private var accL = DoubleArray(512)
    private var accR = DoubleArray(512)
    private var fftRe = DoubleArray(512)
    private var fftIm = DoubleArray(512)
    private var fftWin = DoubleArray(512)
    private var fftBr = IntArray(512)
    private var fftCos = DoubleArray(256)
    private var fftSin = DoubleArray(256)
    private var stftPll = DoubleArray(256)
    private var stftPrr = DoubleArray(256)
    private var stftPlrRe = DoubleArray(256)
    private var stftPlrIm = DoubleArray(256)
    private var stftPmc = DoubleArray(256)
    private var stftFlC = DoubleArray(256) { 1.0 }
    private var stftSpC = DoubleArray(256)
    private var stftSpCs = DoubleArray(256)
    private var stftWVoc = DoubleArray(256)
    private var stftBarkIdx = IntArray(256) { -1 }
    private var eBarkC = DoubleArray(8)
    private var eBarkBg = DoubleArray(8)
    private var barkDuck = DoubleArray(8)
    private var stftACoh = 0.85
    private var stftAFlM = 0.74
    private var stftFlRise = 1.003
    private var stftASpRel = 0.036
    private var stftABarkUp = 0.18
    private var stftABarkDn = 0.024
    private var stftVocGate = 0.0
    private var stftCenterPurity = 1.0

    // Short decorrelated stereo ambience delay line (6 asymmetric prime taps) + Blauert Rear/Dome + 4x4 Hadamard Micro-FDN
    private var reflBufL = FloatArray(2048)
    private var reflBufR = FloatArray(2048)
    private var reflWriteIdx = 0
    private var tapL1 = 207
    private var tapL2 = 379
    private var tapL3 = 607
    private var tapR1 = 245
    private var tapR2 = 451
    private var tapR3 = 725
    private var tapRear1 = 912
    private var tapRear2 = 1392
    private var tapRear3 = 984
    private var tapRear4 = 1512
    private var tapDome1 = 178
    private var tapDome2 = 235
    private var tapDome3 = 341
    private var tapDome4 = 398
    private var rearShadowLpL = 0.0
    private var rearShadowLpR = 0.0
    private var rearShadowLpA = 0.32
    private var domeLpL = 0.0
    private var domeLpR = 0.0
    private var domeHpA = 0.34

    private var fdnMask = 2047
    private var fdnW = 0
    private var fdnBuf0 = FloatArray(2048)
    private var fdnBuf1 = FloatArray(2048)
    private var fdnBuf2 = FloatArray(2048)
    private var fdnBuf3 = FloatArray(2048)
    private var fdnD0 = 547; private var fdnD1 = 739; private var fdnD2 = 953; private var fdnD3 = 1187
    private var fdnLp0 = 0.0; private var fdnLp1 = 0.0; private var fdnLp2 = 0.0; private var fdnLp3 = 0.0
    private var fdnLpA = 0.36

    // Personalized Geometric XTC (Speaker Side crosstalk cancellation)
    private var xtcMask = 63
    private var xtcBuf = FloatArray(64)
    private var xtcW = 0
    private var xtcLp = 0.0

    // Binaural 3-Profile Headphone HRTF Crossfeed (720 Hz head shadow + 1850 Hz ILD)
    private var xfMask = 63
    private var xfBufL = FloatArray(64)
    private var xfBufR = FloatArray(64)
    private var xfW = 0
    private var xfLpL = 0.0; private var xfLpR = 0.0; private var xfLpA = 0.09
    private var xfMidLpL = 0.0; private var xfMidLpR = 0.0; private var xfMidLpA = 0.21
    private var xfTap0 = 12; private var xfTap1 = 15; private var xfTap2 = 10

    // Slow speech/purity envelopes (220 ms -> rock-steady across syllables) + Anti-Riser impact discriminator
    private var fastEnv = 0.0
    private var medEnv = 0.0
    private var slowEnv = 0.0
    private var riserRamp = 0.0
    private var speechEnv = 0.0
    private var midEnvSlow = 0.0
    private var centerPurityEnv = 0.0
    private var vocGateSmooth = 0.0
    private var impactBoost = 1.0
    private var subArticFast = 0.0
    private var subArticSlow = 0.0
    private var subArticEnv = 0.0
    private var gainShareSmooth = 1.0
    private var subLimGain = 1.0
    private var finLimGain = 1.0
    private var autoMusicEnv = 0.0
    private var lastAppliedChestBoostDb = Double.NaN
    private var lastAppliedWarmthBoostDb = Double.NaN

    // Objective telemetry trackers (Crest, 4x parabolic True-Peak, Correlation, Width)
    private var inPkFast = 0.0
    private var inPwrSlow = 1e-9
    private var outPkFast = 0.0
    private var outPwrSlow = 1e-9
    private var tpMax = 0.0
    private var tpPrev1L = 0.0
    private var tpPrev2L = 0.0
    private var tpPrev1R = 0.0
    private var tpPrev2R = 0.0
    private var corrLR = 0.0
    private var corrLL = 1e-12
    private var corrRR = 1e-12
    private var corrMid = 1e-12
    private var corrSide = 0.0

    // BS.1770 A/B integrated loudness energies per calMode & per-sample smoothed gain
    private val refKPowerByMode = DoubleArray(4) { 1e-6 }
    private val procKPowerByMode = DoubleArray(4) { 1e-6 }
    private var abGainDbSmooth = 0.0
    private var abGainLin = 1.0
    private var abGainLinSm = 1.0
    private var ctrlCounter = 0

    // Telemetry throttle (1 Hz)
    private var telemetryCounter = 0
    private var telemetryIntervalFrames = 48000

    // Zero-allocation filter-key cache (recompute biquads ONLY when filter-relevant fields change)
    private var filterKeyInitialized = false
    private var lastFilterCalMode: AuraCalMode? = null
    private var lastFilterLook: AuraSoundLook? = null
    private var lastFilterVoice = Float.NaN
    private var lastFilterImmersion = Float.NaN
    private var lastFilterHeightSound = false
    private var lastFilterIsStereoSpace = false
    private var lastFilterSighDetail = Float.NaN
    private var lastFilterAmbClarity = Float.NaN

    // Per-sample ~12 ms linear gain smoothing + click-free bypass crossfade + post-flush fade-in
    private var paramsInitialized = false
    private var widthGainSm = 1.0
    private var roomMixSm = 0.0
    private var rearMixSm = 0.0
    private var domeMixSm = 0.0
    private var xtcMixSm = 0.0
    private var hrtfXfGainSm = 0.0
    private var hrtfConchaMixSm = 0.0
    private var subBoostSm = 0.0
    private var midGainSm = 1.0
    private var lookOutGainLinSm = 1.0
    private var s8uMixSm = 0.0
    private var dolbyEnvGainSm = 0.0
    private var wetSmooth = 1.0
    private var bypassPassthroughActive = false
    private var wetWarmupFrames = 0
    private var flushFadeFrames = 480
    private var flushFadePos = 480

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
        flushFadeFrames = (sampleRateHz * 0.010).toInt().coerceAtLeast(64)
        flushFadePos = flushFadeFrames
        filterKeyInitialized = false
        paramsInitialized = false
        wetWarmupFrames = 0
        recomputeFilters(config)
        return inputAudioFormat
    }

    override fun onFlush() {
        resetDspState()
        flushFadeFrames = (sampleRateHz * 0.010).toInt().coerceAtLeast(64)
        flushFadePos = 0
        bypassPassthroughActive = false
        wetWarmupFrames = 0
    }

    override fun onReset() {
        resetDspState()
        filterKeyInitialized = false
        paramsInitialized = false
        bypassPassthroughActive = false
        wetWarmupFrames = 0
        flushFadePos = flushFadeFrames
    }

    private fun setupSampleRateDependentBuffers() {
        val fs = sampleRateHz
        telemetryIntervalFrames = fs.toInt().coerceAtLeast(8000) // ~1 Hz

        // STFT 512 @ <=50kHz, 1024 @ <=100kHz, 2048 @ >100kHz
        val n = when {
            fs > 100000.0 -> 2048
            fs > 50000.0 -> 1024
            else -> 512
        }
        val h = n shr 1
        vfN = n
        vfH = h
        vfNM = n - 1
        if (inRingL.size != n) {
            inRingL = FloatArray(n)
            inRingR = FloatArray(n)
            accL = DoubleArray(n)
            accR = DoubleArray(n)
            fftRe = DoubleArray(n)
            fftIm = DoubleArray(n)
            fftWin = DoubleArray(n)
            fftBr = IntArray(n)
        }
        if (fftCos.size != h) {
            fftCos = DoubleArray(h)
            fftSin = DoubleArray(h)
            stftPll = DoubleArray(h)
            stftPrr = DoubleArray(h)
            stftPlrRe = DoubleArray(h)
            stftPlrIm = DoubleArray(h)
            stftPmc = DoubleArray(h)
            stftFlC = DoubleArray(h) { 1.0 }
            stftSpC = DoubleArray(h)
            stftSpCs = DoubleArray(h)
            stftWVoc = DoubleArray(h)
            stftBarkIdx = IntArray(h) { -1 }
        }
        var bits = 0
        while ((1 shl bits) < n) bits++
        for (j in 0 until n) {
            fftWin[j] = sqrt(0.5 * (1.0 - cos(2.0 * PI * j / n)))
            var x = j
            var y = 0
            for (b in 0 until bits) {
                y = (y shl 1) or (x and 1)
                x = x shr 1
            }
            fftBr[j] = y
        }
        val binHz = fs / n
        val hopS = h / fs
        val bEdges = doubleArrayOf(180.0, 310.0, 500.0, 800.0, 1250.0, 1900.0, 2800.0, 4000.0, 5500.0)
        for (k in 0 until h) {
            fftCos[k] = cos(2.0 * PI * k / n)
            fftSin[k] = sin(2.0 * PI * k / n)
            val f = k * binHz
            stftWVoc[k] = when {
                k == 0 -> 0.0
                f < 240.0 -> 0.0
                f < 340.0 -> (f - 240.0) / 100.0
                f <= 2750.0 -> 1.0
                f <= 3400.0 -> 1.0 - 0.50 * (f - 2750.0) / 650.0
                f <= 5000.0 -> 0.50 * (5000.0 - f) / 1600.0
                else -> 0.0
            }
            var bFound = -1
            for (b in 0 until 8) {
                if (f >= bEdges[b] && f < bEdges[b + 1]) {
                    bFound = b
                    break
                }
            }
            stftBarkIdx[k] = bFound
        }
        stftACoh = exp(-hopS / 0.032)
        stftAFlM = exp(-hopS / 0.018)
        stftFlRise = 10.0.pow(2.5 * hopS / 10.0)
        stftASpRel = 1.0 - exp(-hopS / 0.145)
        stftABarkUp = 1.0 - exp(-hopS / 0.026)
        stftABarkDn = 1.0 - exp(-hopS / 0.220)

        val neededLen = max(2048, (fs * 0.042).toInt().nextPowerOfTwo())
        if (reflBufL.size != neededLen) {
            reflBufL = FloatArray(neededLen)
            reflBufR = FloatArray(neededLen)
        }
        tapL1 = ((fs * 0.0043).toInt()).coerceIn(16, reflBufL.size - 8)
        tapL2 = ((fs * 0.0079).toInt()).coerceIn(32, reflBufL.size - 8)
        tapL3 = ((fs * 0.0127).toInt()).coerceIn(64, reflBufL.size - 8)
        tapR1 = ((fs * 0.0051).toInt()).coerceIn(16, reflBufL.size - 8)
        tapR2 = ((fs * 0.0094).toInt()).coerceIn(32, reflBufL.size - 8)
        tapR3 = ((fs * 0.0151).toInt()).coerceIn(64, reflBufL.size - 8)
        tapRear1 = ((fs * 0.0190).toInt()).coerceIn(64, reflBufL.size - 8)
        tapRear2 = ((fs * 0.0290).toInt()).coerceIn(96, reflBufL.size - 8)
        tapRear3 = ((fs * 0.0205).toInt()).coerceIn(64, reflBufL.size - 8)
        tapRear4 = ((fs * 0.0315).toInt()).coerceIn(96, reflBufL.size - 8)
        tapDome1 = ((fs * 0.00370).toInt()).coerceIn(12, reflBufL.size - 8)
        tapDome2 = ((fs * 0.00382).toInt()).coerceIn(12, reflBufL.size - 8)
        tapDome3 = ((fs * 0.00690).toInt()).coerceIn(24, reflBufL.size - 8)
        tapDome4 = ((fs * 0.00705).toInt()).coerceIn(24, reflBufL.size - 8)
        rearShadowLpA = 1.0 - exp(-2.0 * PI * 2950.0 / fs)
        domeHpA = 1.0 - exp(-2.0 * PI * 3100.0 / fs)
        sideSubHp.setHighPass(fs, 195.0, 0.7071)
        sideXtcHp.setHighPass(fs, 220.0, 0.7071)
        sideDolbyEnvBand.setBandPass(fs, 280.0, 0.75)
        rearBlauertContour.setPeaking(fs, 1100.0, 0.85, 2.8)

        // 4x4 Hadamard Micro-FDN buffers scaled by sample rate
        val fdnLen = if (fs > 96000.0) 8192 else if (fs > 50000.0) 4096 else 2048
        if (fdnBuf0.size != fdnLen) {
            fdnBuf0 = FloatArray(fdnLen)
            fdnBuf1 = FloatArray(fdnLen)
            fdnBuf2 = FloatArray(fdnLen)
            fdnBuf3 = FloatArray(fdnLen)
        }
        fdnMask = fdnLen - 1
        val fScale = fs / 48000.0
        fdnD0 = (547.0 * fScale).toInt().coerceIn(32, fdnLen - 8)
        fdnD1 = (739.0 * fScale).toInt().coerceIn(32, fdnLen - 8)
        fdnD2 = (953.0 * fScale).toInt().coerceIn(32, fdnLen - 8)
        fdnD3 = (1187.0 * fScale).toInt().coerceIn(32, fdnLen - 8)
        fdnLpA = 1.0 - exp(-2.0 * PI * 3400.0 / fs)

        // XTC & Headphone HRTF delay lines
        val xtcLen = if (fs > 96000.0) 128 else 64
        if (xtcBuf.size != xtcLen) {
            xtcBuf = FloatArray(xtcLen)
            xfBufL = FloatArray(xtcLen)
            xfBufR = FloatArray(xtcLen)
        }
        xtcMask = xtcLen - 1
        xfMask = xtcLen - 1
        xfLpA = 1.0 - exp(-2.0 * PI * 720.0 / fs)
        xfMidLpA = 1.0 - exp(-2.0 * PI * 1850.0 / fs)
        xfTap0 = (0.00024 * fs).toInt().coerceIn(1, xtcLen - 4)
        xfTap1 = (0.00031 * fs).toInt().coerceIn(1, xtcLen - 4)
        xfTap2 = (0.000205 * fs).toInt().coerceIn(1, xtcLen - 4)
        hrtfConcha.setPeaking(fs, 2750.0, 1.35, 2.2)
        hrtfPinnaNotch.setPeaking(fs, 7600.0, 2.60, -2.0)

        // Clean 2nd-order 105 Hz low-pass + Quadrature Bass Harmonics strictly confined < 165 Hz
        subLowPass.setLowPass(fs, 105.0, 0.7071)
        quadBp1.setBandPass(fs, 46.0, 1.55)
        quadBp2.setBandPass(fs, 74.0, 1.75)
        quadHarmBp.setBandPass(fs, 112.0, 1.05)
        quadHarmLpf.setLowPass(fs, 165.0, 0.7071)
        val tan1 = kotlin.math.tan(PI * min(46.0, fs * 0.44) / fs)
        apB1 = (tan1 - 1.0) / (tan1 + 1.0)
        val tan2 = kotlin.math.tan(PI * min(74.0, fs * 0.44) / fs)
        apB2 = (tan2 - 1.0) / (tan2 + 1.0)

        // BS.1770-4 K-Weighting filters
        kwShelfRef.setHighShelf(fs, 1681.97, 0.7071, 4.0)
        kwHpfRef.setHighPass(fs, 38.135, 0.5003)
        kwShelfProc.setHighShelf(fs, 1681.97, 0.7071, 4.0)
        kwHpfProc.setHighPass(fs, 38.135, 0.5003)

        // Dedicated Tab S8 Ultra 4-Speaker calibration:
        // Punch/Warmth/Air on final L/R, while 1450/2850 Hz cuts act on Side to keep center dialogue crystal clear
        s8uHpf.setHighPass(fs, 66.0, 0.7071)
        s8uLowPunch.setPeaking(fs, 96.0, 1.15, 1.05)
        s8uWarmMid.setPeaking(fs, 520.0, 1.15, 0.6)
        s8uAirLift.setPeaking(fs, 3900.0, 1.25, 0.9)
        sideS8uBoxCut.setPeaking(fs, 1450.0, 1.25, -1.6)
        sideS8uGlareCut.setPeaking(fs, 2850.0, 1.40, -1.4)

        midSpeechBand.setBandPass(fs, 780.0, 0.90)
        midVocalRefHp.setHighPass(fs, 220.0, 0.7071)
        sideMudBand.setBandPass(fs, 225.0, 0.90)

        resetDspState()
    }

    private fun resetDspState() {
        midVoiceChest.resetState()
        midVoiceWarmth.resetState()
        midV66Clarity.resetState()
        midVoicePresence.resetState()
        midBreathAir.resetState()
        midEmoHarshGuard.resetState()
        midSpeechBand.resetState()
        midVocalRefHp.resetState()
        sideSubHp.resetState()
        sideXtcHp.resetState()
        sideDolbyEnvBand.resetState()
        sideClarity.resetState()
        sideDomeAir.resetState()
        sideS8uBoxCut.resetState()
        sideS8uGlareCut.resetState()
        sideMudBand.resetState()
        rearBlauertContour.resetState()
        rearShadowLpL = 0.0; rearShadowLpR = 0.0
        domeLpL = 0.0; domeLpR = 0.0
        s8uHpf.resetState()
        s8uLowPunch.resetState()
        s8uWarmMid.resetState()
        s8uAirLift.resetState()
        hrtfConcha.resetState()
        hrtfPinnaNotch.resetState()
        subLowPass.resetState()
        quadBp1.resetState()
        quadBp2.resetState()
        quadHarmBp.resetState()
        quadHarmLpf.resetState()
        apB1X = 0.0; apB1Y = 0.0
        apB2X = 0.0; apB2Y = 0.0
        kwShelfRef.resetState()
        kwHpfRef.resetState()
        kwShelfProc.resetState()
        kwHpfProc.resetState()
        inRingL.fill(0f); inRingR.fill(0f)
        accL.fill(0.0); accR.fill(0.0)
        fftRe.fill(0.0); fftIm.fill(0.0)
        stftPll.fill(0.0); stftPrr.fill(0.0); stftPlrRe.fill(0.0); stftPlrIm.fill(0.0)
        stftPmc.fill(0.0); stftFlC.fill(1.0); stftSpC.fill(0.0); stftSpCs.fill(0.0)
        eBarkC.fill(0.0); eBarkBg.fill(0.0); barkDuck.fill(0.0)
        inW = 0; hopCnt = 0
        stftVocGate = 0.0; stftCenterPurity = 1.0
        reflBufL.fill(0f); reflBufR.fill(0f); reflWriteIdx = 0
        fdnBuf0.fill(0f); fdnBuf1.fill(0f); fdnBuf2.fill(0f); fdnBuf3.fill(0f)
        fdnW = 0; fdnLp0 = 0.0; fdnLp1 = 0.0; fdnLp2 = 0.0; fdnLp3 = 0.0
        xtcBuf.fill(0f); xtcW = 0; xtcLp = 0.0
        xfBufL.fill(0f); xfBufR.fill(0f); xfW = 0
        xfLpL = 0.0; xfLpR = 0.0; xfMidLpL = 0.0; xfMidLpR = 0.0
        dcPrevInL = 0.0; dcPrevOutL = 0.0
        dcPrevInR = 0.0; dcPrevOutR = 0.0
        fastEnv = 0.0; medEnv = 0.0; slowEnv = 0.0; riserRamp = 0.0
        speechEnv = 0.0; midEnvSlow = 0.0; centerPurityEnv = 0.0; vocGateSmooth = 0.0
        impactBoost = 1.0; subArticFast = 0.0; subArticSlow = 0.0; subArticEnv = 0.0
        gainShareSmooth = 1.0; subLimGain = 1.0; finLimGain = 1.0; autoMusicEnv = 0.0
        lastAppliedChestBoostDb = Double.NaN
        lastAppliedWarmthBoostDb = Double.NaN
        inPkFast = 0.0; inPwrSlow = 1e-9; outPkFast = 0.0; outPwrSlow = 1e-9
        tpMax = 0.0; tpPrev1L = 0.0; tpPrev2L = 0.0; tpPrev1R = 0.0; tpPrev2R = 0.0
        corrLR = 0.0; corrLL = 1e-12; corrRR = 1e-12; corrMid = 1e-12; corrSide = 0.0
        refKPowerByMode.fill(1e-6)
        procKPowerByMode.fill(1e-6)
        abGainDbSmooth = 0.0; abGainLin = 1.0; abGainLinSm = 1.0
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

        val lk = lookSpec(cfg.look)
        val voiceNorm = cfg.voice.toDouble().coerceIn(0.0, 1.0)
        // Keep base 175 Hz chest restrained when non-vocal (prevents static bass mud on Mid);
        // full chest warmth opens smoothly on centered dialogue via control-rate vocGateSmooth.
        val voiceChestSpanDb = (1.0 + 2.0 * voiceNorm) * baseVoiceBody * (if (isV66) 0.75 else 1.0)
        val baseChestGainDb = ((if (isNextOrCustom) 0.35 else 1.0) * voiceChestSpanDb + lk.chestExtraDb)
            .coerceIn(-2.0, 6.4)
        val v66ClarityDb = if (isNextOrCustom) (1.35 + 1.45 * voiceNorm + lk.v66ClarityExtraDb).coerceIn(-1.5, 5.2) else 0.0
        val presenceGainDb = ((1.8 + 3.4 * voiceNorm) * (if (isNextOrCustom) 1.16 else 0.90) + lk.presExtraDb)
            .coerceIn(-2.0, 8.2)
        val breathGainDb = ((0.8 + 1.8 * voiceNorm) * effSigh * (if (isV66) 0.70 else 1.0) + lk.breathExtraDb)
            .coerceIn(-2.5, 6.4)

        // Side kept subtle in vocal upper-mid band (~1.1 kHz) so center dialogue breathes effortlessly
        val sideClarityDb = ((0.5 + 1.6 * cfg.immersion.toDouble()) * effAmb + lk.sideClarityExtraDb).coerceIn(-3.0, 4.8)
        val domeAirDb = if (cfg.heightSound && cfg.space != AuraSpaceMode.STEREO) {
            ((1.0 + 1.6 * cfg.immersion.toDouble()) * (if (isNextOrCustom) 1.12 else 0.75) + lk.domeAirExtraDb).coerceIn(-2.5, 5.4)
        } else {
            0.0
        }

        midVoiceChest.setPeaking(fs, 175.0, 1.05, baseChestGainDb)
        midVoiceWarmth.setPeaking(fs, 330.0, 1.05, lk.warmthExtraDb)
        lastAppliedChestBoostDb = baseChestGainDb
        lastAppliedWarmthBoostDb = lk.warmthExtraDb
        midV66Clarity.setPeaking(fs, 1800.0, 0.82, v66ClarityDb)
        midVoicePresence.setPeaking(fs, 2350.0, 0.95, presenceGainDb)
        midBreathAir.setHighShelf(fs, lk.airFreqHz, breathGainDb)
        midEmoHarshGuard.setPeaking(fs, 3350.0, 1.55, lk.harshCutDb)

        sideClarity.setPeaking(fs, 1150.0, 0.80, sideClarityDb)
        sideDomeAir.setHighShelf(fs, 4000.0, domeAirDb)

        filterKeyInitialized = true
        lastFilterCalMode = cfg.calMode
        lastFilterLook = cfg.look
        lastFilterVoice = cfg.voice
        lastFilterImmersion = cfg.immersion
        lastFilterHeightSound = cfg.heightSound
        lastFilterIsStereoSpace = (cfg.space == AuraSpaceMode.STEREO)
        lastFilterSighDetail = cfg.calSighDetail
        lastFilterAmbClarity = cfg.calAmbClarity
    }

    private fun needsFilterRecompute(cfg: DspConfig): Boolean {
        if (!filterKeyInitialized) return true
        val isStereoSpace = (cfg.space == AuraSpaceMode.STEREO)
        return cfg.calMode != lastFilterCalMode ||
            cfg.look != lastFilterLook ||
            cfg.voice != lastFilterVoice ||
            cfg.immersion != lastFilterImmersion ||
            cfg.heightSound != lastFilterHeightSound ||
            isStereoSpace != lastFilterIsStereoSpace ||
            (cfg.calMode == AuraCalMode.CUSTOM &&
                (cfg.calSighDetail != lastFilterSighDetail || cfg.calAmbClarity != lastFilterAmbClarity))
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val remaining = inputBuffer.remaining()
        if (remaining == 0) return

        val cfg = config
        if (needsFilterRecompute(cfg)) {
            recomputeFilters(cfg)
        }

        val outBuf = replaceOutputBuffer(remaining)
        outBuf.order(ByteOrder.nativeOrder())

        if (!cfg.enabled) {
            if (!paramsInitialized) {
                wetSmooth = 0.0
                paramsInitialized = true
                bypassPassthroughActive = true
                outBuf.put(inputBuffer)
                outBuf.flip()
                return
            }
            if (wetSmooth <= 1e-4) {
                wetSmooth = 0.0
                bypassPassthroughActive = true
                outBuf.put(inputBuffer)
                outBuf.flip()
                return
            }
        } else if (bypassPassthroughActive) {
            bypassPassthroughActive = false
            resetDspState()
            wetSmooth = 0.0
            wetWarmupFrames = vfN + vfH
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
        val s8uMixTarget = if (applyS8uCal) (if (cfg.isLandscape) 1.0 else 0.82) else 0.0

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

        // DSP Pro fine-tuning multipliers (exact unity 1.0 at defaults to preserve current sonic charm)
        val tuneGainFactor = 0.45 + 0.55 * cfg.tuneGain.toDouble().coerceIn(0.60, 1.60)
        val tuneBurstFactor = (0.55 + 0.45 * cfg.tuneBurst.toDouble().coerceIn(0.50, 1.90)) *
            (if (cfg.reliefStrong) 1.24 else 1.0)
        val dolbyEnvDb = if (isNextOrCustom && cfg.dolbyEnv && !cfg.isExternalOutput &&
            cfg.space == AuraSpaceMode.DOLBY && cfg.isLandscape
        ) {
            min(2.2, cfg.tuneEnvDb.toDouble().coerceIn(0.0, 6.0) * 0.35)
        } else {
            0.0
        }
        val dolbyEnvGainTarget = if (dolbyEnvDb > 1e-4) (10.0.pow(dolbyEnvDb / 20.0) - 1.0) else 0.0

        val lk = lookSpec(cfg.look)
        val isAutoLook = cfg.look == AuraSoundLook.AUTO && isNextOrCustom
        val isBaselineLook = cfg.look == AuraSoundLook.AUTO || cfg.look == AuraSoundLook.NONE
        val lookOutGainLin = if (lk.outLevelDb != 0.0) 10.0.pow(lk.outLevelDb / 20.0) else 1.0
        val spaceWidthMul = when (cfg.space) {
            AuraSpaceMode.DOLBY -> if (isNextOrCustom) {
                if (cfg.isExternalOutput) 1.24 else if (cfg.isLandscape) 1.38 else 1.20
            } else {
                if (cfg.isExternalOutput) 1.20 else if (cfg.isLandscape) 1.30 else 1.15
            }
            AuraSpaceMode.AURA -> if (isNextOrCustom) {
                if (cfg.isExternalOutput) 1.28 else if (cfg.isLandscape) 1.46 else 1.24
            } else {
                if (cfg.isExternalOutput) 1.15 else if (cfg.isLandscape) 1.24 else 1.12
            }
            AuraSpaceMode.STEREO -> 1.00
        }
        val widthGain = (1.0 + (spaceWidthMul - 1.0) * (0.45 + 0.55 * cfg.immersion.toDouble()) *
            (if (isV66) 0.85 else 0.90 + 0.20 * effPlaneSep) * tuneGainFactor) * lk.widthMul
        val roomMix = if (cfg.space == AuraSpaceMode.STEREO) {
            lk.stereoRoomFloor
        } else {
            (0.05 + 0.16 * cfg.room.toDouble()) * (if (cfg.cinema) 1.24 else 1.0) *
                (if (isNextOrCustom) 1.12 else 0.85) * lk.roomMul * (0.80 + 0.20 * tuneGainFactor)
        }
        val rearMix = if (isNextOrCustom && cfg.space != AuraSpaceMode.STEREO) {
            (0.16 + 0.26 * cfg.immersion.toDouble()) * lk.roomMul *
                (if (cfg.space == AuraSpaceMode.AURA) 1.18 else 1.0) * tuneGainFactor
        } else {
            0.0
        }
        val domeMix = if (isNextOrCustom && cfg.heightSound && cfg.space != AuraSpaceMode.STEREO) {
            (0.14 + 0.24 * cfg.immersion.toDouble()) *
                (if (cfg.space == AuraSpaceMode.AURA) 1.18 else 1.0) * tuneGainFactor
        } else {
            0.0
        }
        val subBoost = (0.10 + 0.30 * cfg.bass.toDouble()) * effSubImpact * lk.subMul *
            (if (cfg.loud && cfg.volumeDb < -12f) 1.15 else 1.0)
        val punchScale = (0.08 + 0.26 * cfg.punch.toDouble()) * effSubImpact * lk.punchMul * tuneBurstFactor
        val midGain = if (isNextOrCustom) 1.06 * lk.midMul / 1.0 else 1.00
        val headroom = 0.85
        val fdnPollLp = 1.0 - exp(-2.0 * PI * lk.fdnCutHz / sampleRateHz)

        // Geometric XTC & 3-Profile Headphone HRTF parameters (Zero allocation)
        val dCl = cfg.dist.toDouble().coerceIn(0.30, 1.10)
        val spkHalf = if (isNextOrCustom && cfg.tabS8UltraCalEnabled && cfg.isLandscape) 0.159 else 0.155
        val rNear = kotlin.math.hypot(max(0.02, spkHalf - 0.0875), dCl)
        val rFar = kotlin.math.hypot(spkHalf + 0.0875, dCl)
        val xtcTauS = ((rFar - rNear) / 343.0).coerceIn(0.00007, 0.00042)
        val xtcTapF = (xtcTauS * sampleRateHz).coerceIn(1.0, (xtcBuf.size - 4).toDouble())
        val xtcFc = (if (applyS8uCal && cfg.isLandscape) 2450.0 else 2350.0) +
            950.0 * ((0.85 - dCl) / 0.50).coerceIn(0.0, 1.0)
        val xtcLpA = 1.0 - exp(-2.0 * PI * xtcFc / sampleRateHz)
        val xtcActive = isNextOrCustom && !cfg.isExternalOutput && cfg.space != AuraSpaceMode.STEREO
        // Cap effective recursive XTC feedback <= 0.58 to eliminate tanh odd-harmonic grain in Aura 3D
        val xtcMix = if (xtcActive) {
            val portraitGuard = if (cfg.isLandscape) 1.0 else 0.52
            val rawXtc = (0.34 + 0.22 * cfg.immersion.toDouble()) * portraitGuard *
                (if (cfg.space == AuraSpaceMode.AURA) 1.15 else 0.92) * (0.85 + 0.15 * tuneGainFactor)
            rawXtc.coerceIn(0.0, 0.58)
        } else {
            0.0
        }

        val hrtfIdx = if (cfg.hrtfProfile in 0..2) {
            cfg.hrtfProfile
        } else when {
            cfg.space == AuraSpaceMode.AURA -> 2
            cfg.cinema -> 1
            else -> 0
        }
        val hrtfActive = isNextOrCustom && cfg.isExternalOutput && cfg.space != AuraSpaceMode.STEREO
        val hrtfTap = when (hrtfIdx) {
            1 -> xfTap1
            2 -> xfTap2
            else -> xfTap0
        }
        val hrtfIldMid = when (hrtfIdx) {
            1 -> 0.35
            2 -> 0.42
            else -> 0.26
        }
        val hrtfConchaMix = if (hrtfActive) {
            val baseC = when (hrtfIdx) {
                2 -> 0.22
                1 -> 0.17
                else -> 0.14
            }
            baseC * (0.45 + 0.55 * cfg.immersion.toDouble())
        } else {
            0.0
        }
        val hrtfXfGain = if (hrtfActive) {
            val profMul = when (hrtfIdx) {
                1 -> 1.30
                2 -> 1.46
                else -> 1.12
            }
            0.17 * profMul * (0.45 + 0.55 * cfg.immersion.toDouble())
        } else {
            0.0
        }

        val mask = reflBufL.size - 1
        val fastAtk = 1.0 - exp(-1.0 / (sampleRateHz * 0.004))
        val fastRel = 1.0 - exp(-1.0 / (sampleRateHz * 0.075))
        val medAtk = 1.0 - exp(-1.0 / (sampleRateHz * 0.018))
        val medRel = 1.0 - exp(-1.0 / (sampleRateHz * 0.085))
        val slowAlpha = 1.0 - exp(-1.0 / (sampleRateHz * 0.700))
        val speechAlpha = 1.0 - exp(-1.0 / (sampleRateHz * 0.220))
        val impactAttack = 1.0 - exp(-1.0 / (sampleRateHz * 0.006))
        val subFastAtk = 1.0 - exp(-1.0 / (sampleRateHz * 0.0022))
        val subFastRel = 1.0 - exp(-1.0 / (sampleRateHz * 0.032))
        val subSlowA = 1.0 - exp(-1.0 / (sampleRateHz * 0.068))
        val subArticDec = exp(-1.0 / (sampleRateHz * 0.055))
        val shareAtk = 1.0 - exp(-1.0 / (sampleRateHz * 0.0005))
        val shareRel = 1.0 - exp(-1.0 / (sampleRateHz * 0.032))
        val subLimRel = 1.0 - exp(-1.0 / (sampleRateHz * 0.042))
        val finLimRel = 1.0 - exp(-1.0 / (sampleRateHz * 0.035))
        val kIntAlpha = 1.0 - exp(-1.0 / (sampleRateHz * 2.2))

        val ctrlRateHz = sampleRateHz / 64.0
        val maxAbStepDbPerCtrl = 3.2 / ctrlRateHz

        val isFloat = encoding == C.ENCODING_PCM_FLOAT
        val isStereo = channelCount == 2

        val paramAlpha = 1.0 - exp(-1.0 / (sampleRateHz * 0.012))
        val wetTarget = if (cfg.enabled) 1.0 else 0.0
        if (!paramsInitialized) {
            widthGainSm = widthGain
            roomMixSm = roomMix
            rearMixSm = rearMix
            domeMixSm = domeMix
            xtcMixSm = xtcMix
            hrtfXfGainSm = hrtfXfGain
            hrtfConchaMixSm = hrtfConchaMix
            subBoostSm = subBoost
            midGainSm = midGain
            lookOutGainLinSm = lookOutGainLin
            s8uMixSm = s8uMixTarget
            dolbyEnvGainSm = dolbyEnvGainTarget
            abGainLinSm = abGainLin
            wetSmooth = wetTarget
            paramsInitialized = true
        }

        val voiceNorm = cfg.voice.toDouble().coerceIn(0.0, 1.0)
        val voiceChestSpanDb = (1.0 + 2.0 * voiceNorm) * (if (isV66) 0.75 else 1.0)
        val modeIdx = cfg.calMode.index.coerceIn(0, 3)
        val vBassDelta = if (isNextOrCustom) {
            cfg.calVoiceBody.toDouble().coerceIn(0.50, 1.80) - 1.0
        } else {
            0.0
        }
        val effAmb = if (isNextOrCustom) cfg.calAmbClarity.toDouble().coerceIn(0.50, 1.80) else 1.0

        for (i in 0 until frameCount) {
            widthGainSm += paramAlpha * (widthGain - widthGainSm)
            roomMixSm += paramAlpha * (roomMix - roomMixSm)
            rearMixSm += paramAlpha * (rearMix - rearMixSm)
            domeMixSm += paramAlpha * (domeMix - domeMixSm)
            xtcMixSm += paramAlpha * (xtcMix - xtcMixSm)
            hrtfXfGainSm += paramAlpha * (hrtfXfGain - hrtfXfGainSm)
            hrtfConchaMixSm += paramAlpha * (hrtfConchaMix - hrtfConchaMixSm)
            subBoostSm += paramAlpha * (subBoost - subBoostSm)
            midGainSm += paramAlpha * (midGain - midGainSm)
            lookOutGainLinSm += paramAlpha * (lookOutGainLin - lookOutGainLinSm)
            s8uMixSm += paramAlpha * (s8uMixTarget - s8uMixSm)
            dolbyEnvGainSm += paramAlpha * (dolbyEnvGainTarget - dolbyEnvGainSm)
            abGainLinSm += paramAlpha * (abGainLin - abGainLinSm)
            if (wetWarmupFrames > 0) {
                wetWarmupFrames--
                wetSmooth = 0.0
            } else {
                wetSmooth += paramAlpha * (wetTarget - wetSmooth)
                if (wetSmooth >= 0.999 && wetTarget >= 1.0) {
                    wetSmooth = 1.0
                } else if (wetSmooth <= 1e-4 && wetTarget <= 0.0) {
                    wetSmooth = 0.0
                }
            }
            val rawL: Double
            val rawR: Double
            if (isFloat) {
                rawL = inputBuffer.float.toDouble()
                rawR = if (isStereo) inputBuffer.float.toDouble() else rawL
            } else {
                rawL = inputBuffer.short.toDouble() / 32768.0
                rawR = if (isStereo) inputBuffer.short.toDouble() / 32768.0 else rawL
            }

            // Track original dry input crest factor
            val dryInAbs = max(abs(rawL), abs(rawR))
            val dryInPwr = 0.5 * (rawL * rawL + rawR * rawR)
            inPkFast += (if (dryInAbs > inPkFast) shareAtk else slowAlpha) * (dryInAbs - inPkFast)
            inPwrSlow += slowAlpha * (dryInPwr - inPwrSlow)

            // 1. In Next/Custom: 3-stream STFT Wiener spectral separation (aligned with N-sample ring);
            //    In V66/Current: zero-latency reference path so ref modes stay completely untouched.
            val sigL: Double
            val sigR: Double
            val refAlignedL: Double
            val refAlignedR: Double
            if (isNextOrCustom) {
                refAlignedL = inRingL[inW].toDouble()
                refAlignedR = inRingR[inW].toDouble()
                inRingL[inW] = rawL.toFloat()
                inRingR[inW] = rawR.toFloat()
                inW = (inW + 1) and vfNM
                sigL = accL[hopCnt]
                sigR = accR[hopCnt]
                hopCnt++
                if (hopCnt >= vfH) {
                    hopCnt = 0
                    processStftHop(effPlaneSep, effAmb, cfg.voice.toDouble())
                }
            } else {
                sigL = rawL
                sigR = rawR
                refAlignedL = rawL
                refAlignedR = rawR
            }

            // 2. Mid / Side decomposition
            val mid = (sigL + sigR) * 0.5
            val side = (sigL - sigR) * 0.5

            // 3. Dynamic scene, slow center-voice purity & Anti-Riser impact discriminator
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
                val rampTarget = if (slowEnv > 0.018 && midOverSlow > 1.12 && fastOverMed < 1.32) {
                    ((midOverSlow - 1.12) / 0.32).coerceIn(0.0, 1.0)
                } else {
                    0.0
                }
                riserRamp += medAtk * (rampTarget - riserRamp)
            }
            val riserVeto = if (isNextOrCustom) (1.0 - 0.88 * smoothStep(0.18, 0.56, riserRamp)).coerceIn(0.12, 1.0) else 1.0

            // Sub-immune vocal detection: compare 780 Hz speech band against >220 Hz Mid (never sub-bass!)
            // and fuse with spectral STFT vocal coherence gate so bass hits NEVER drop vocal protection.
            val midVocalBand = midVocalRefHp.process(mid)
            val absMidVoc = abs(midVocalBand)
            val instCenterPurity = if (absMidVoc + absSide > 1e-5) {
                (absMidVoc / (absMidVoc + 1.15 * absSide)).coerceIn(0.0, 1.0)
            } else {
                0.0
            }
            centerPurityEnv += speechAlpha * (instCenterPurity - centerPurityEnv)

            // Cascade speech bandpass AFTER 220 Hz HPF so pure sub-bass (<120 Hz) can NEVER false-trigger speechProb
            val speechSig = midSpeechBand.process(midVocalBand)
            midEnvSlow += speechAlpha * (absMidVoc - midEnvSlow)
            speechEnv += speechAlpha * (abs(speechSig) - speechEnv)
            val speechProb = (((speechEnv / (midEnvSlow + 1e-4)) - 0.16) * 2.5).coerceIn(0.0, 1.0)
            val speechFloor = ((speechEnv - 0.002) / 0.008).coerceIn(0.0, 1.0)
            val centerGate = ((centerPurityEnv - 0.42) / 0.38).coerceIn(0.0, 1.0)
            val timeVocGate = (speechProb * centerGate * speechFloor).coerceIn(0.0, 1.0)
            vocGateSmooth = if (isNextOrCustom) {
                max(timeVocGate, 0.78 * stftVocGate * centerGate).coerceIn(0.0, 1.0)
            } else {
                timeVocGate
            }

            // Gentle scene-adaptive Auto Look envelope (wide orchestral music vs dialogue vs action)
            val instMusicScene = ((1.0 - centerPurityEnv) * (1.0 - vocGateSmooth)).coerceIn(0.0, 1.0)
            autoMusicEnv += slowAlpha * (instMusicScene - autoMusicEnv)
            val autoWidthMul = if (isAutoLook) 1.0 + 0.05 * autoMusicEnv else 1.0
            val autoRoomMul = if (isAutoLook) 1.0 + 0.10 * autoMusicEnv else 1.0
            val autoPunchMul = if (isAutoLook) 1.0 + 0.12 * (1.0 - vocGateSmooth) else 1.0

            // Anti-riser level-independent impact boost (never dips/pumps voices or steady music)
            val isImpact = fastEnv > slowEnv * 1.45 && fastEnv > 0.045 && riserVeto > 0.45
            val impactSurge = if (isImpact) {
                ((fastEnv / (slowEnv + 0.015) - 1.45) / 1.80).coerceIn(0.0, 1.0)
            } else {
                0.0
            }
            val impactTarget = if (isImpact) {
                1.0 + punchScale * autoPunchMul * riserVeto * impactSurge
            } else {
                1.0
            }
            impactBoost += (if (impactTarget > impactBoost) impactAttack else slowAlpha) * (impactTarget - impactBoost)

            // 4. Center Plane (100% series, zero comb filtering, steady chest/warmth/v66-1.8kHz/presence/air + zero-fatigue guard)
            var midOut = midVoiceChest.process(mid)
            midOut = midVoiceWarmth.process(midOut)
            midOut = midV66Clarity.process(midOut)
            midOut = midVoicePresence.process(midOut)
            midOut = midBreathAir.process(midOut)
            if (lk.harshCutDb != 0.0) {
                midOut = midEmoHarshGuard.process(midOut)
            }
            midOut *= midGainSm

            // 5. Side & Vertical Dome Plane (<195 Hz bass strictly isolated + Blauert Rear/Dome + FDN + Geometric XTC)
            val sideSpatial = if (isNextOrCustom) sideSubHp.process(side) else side
            val sideLowMid = sideMudBand.process(sideSpatial)
            val sideEnvSig = sideDolbyEnvBand.process(sideSpatial)
            var sideOut = sideClarity.process(sideSpatial)
            sideOut = sideDomeAir.process(sideOut)
            if (dolbyEnvGainSm > 1e-4) {
                // Protected 280 Hz Dolby side envelopment (-85% ducked during speech so voices stay crystal clear)
                sideOut += dolbyEnvGainSm * sideEnvSig * (1.0 - 0.85 * vocGateSmooth)
            }
            if (s8uMixSm > 1e-4) {
                val boxCut = sideS8uBoxCut.process(sideOut)
                val glareCut = sideS8uGlareCut.process(boxCut)
                sideOut += s8uMixSm * (glareCut - sideOut)
            }
            // Proactive 225 Hz side mud carve during active dialogue (+ extra when Grave Voix > 1.0)
            if (isNextOrCustom && vocGateSmooth > 1e-3) {
                val baseCarve = 0.14 * vocGateSmooth
                val extraCarve = if (vBassDelta > 0.0) (0.18 * vBassDelta * vocGateSmooth).coerceAtMost(0.18) else 0.0
                sideOut -= (baseCarve + extraCarve).coerceAtMost(0.28) * sideLowMid
            }
            val dlgPriorityMul = if (isNextOrCustom) (1.0 - 0.18 * vocGateSmooth) else 1.0

            val midSeedMul = if (isNextOrCustom) (1.0 - 0.92 * vocGateSmooth) * 0.08 else 0.16
            val reflInL = (sideOut * 0.80 + mid * midSeedMul).toFloat()
            val reflInR = (-sideOut * 0.80 + mid * midSeedMul).toFloat()
            reflBufL[reflWriteIdx] = reflInL
            reflBufR[reflWriteIdx] = reflInR

            // 6 asymmetric prime-spaced L/R early reflections (eliminates symmetric comb ringing)
            val earlyRefL = reflBufL[(reflWriteIdx - tapL1) and mask] * 0.48 +
                reflBufR[(reflWriteIdx - tapL2) and mask] * 0.32 -
                reflBufL[(reflWriteIdx - tapL3) and mask] * 0.20
            val earlyRefR = reflBufR[(reflWriteIdx - tapR1) and mask] * 0.48 -
                reflBufL[(reflWriteIdx - tapR2) and mask] * 0.32 +
                reflBufR[(reflWriteIdx - tapR3) and mask] * 0.20

            // Blauert Rear Wrap (19–31.5 ms decorrelated delays + 2.95 kHz HF ear shadow + 1.1 kHz pinna contour)
            // reflBufR already carries -sideOut -> keep +rScale on R so Rear stays truly anti-phase enveloping!
            val rearSigL: Double
            val rearSigR: Double
            if (rearMixSm > 1e-4) {
                val rRawL = 0.62 * reflBufL[(reflWriteIdx - tapRear1) and mask] -
                    0.42 * reflBufL[(reflWriteIdx - tapRear2) and mask]
                val rRawR = 0.62 * reflBufR[(reflWriteIdx - tapRear3) and mask] -
                    0.42 * reflBufR[(reflWriteIdx - tapRear4) and mask]
                rearShadowLpL += rearShadowLpA * (rRawL - rearShadowLpL)
                rearShadowLpR += rearShadowLpA * (rRawR - rearShadowLpR)
                val rContourL = rearBlauertContour.processL(rearShadowLpL)
                val rContourR = rearBlauertContour.processR(rearShadowLpR)
                val rScale = rearMixSm * (1.0 - 0.32 * vocGateSmooth)
                rearSigL = rScale * (0.65 * rearShadowLpL + 0.35 * rContourL)
                rearSigR = rScale * (0.65 * rearShadowLpR + 0.35 * rContourR)
            } else {
                rearShadowLpL *= 0.98
                rearShadowLpR *= 0.98
                rearSigL = 0.0
                rearSigR = 0.0
            }

            // Blauert Overhead Vertical Dome (3.7–8.3 ms pinna delays on shared >3.1 kHz cue -> correlated overhead image)
            val domeSigL: Double
            val domeSigR: Double
            if (domeMixSm > 1e-4) {
                val dRawL = 0.68 * reflBufL[(reflWriteIdx - tapDome1) and mask] -
                    0.32 * reflBufL[(reflWriteIdx - tapDome3) and mask]
                val dRawR = 0.68 * reflBufL[(reflWriteIdx - tapDome2) and mask] -
                    0.32 * reflBufL[(reflWriteIdx - tapDome4) and mask]
                domeLpL += domeHpA * (dRawL - domeLpL)
                domeLpR += domeHpA * (dRawR - domeLpR)
                val dScale = domeMixSm * (1.0 - 0.40 * vocGateSmooth)
                domeSigL = dScale * (dRawL - domeLpL)
                domeSigR = dScale * (dRawR - domeLpR)
            } else {
                domeLpL *= 0.98
                domeLpR *= 0.98
                domeSigL = 0.0
                domeSigR = 0.0
            }
            reflWriteIdx = (reflWriteIdx + 1) and mask

            // 4x4 Hadamard orthogonal Micro-FDN in Next/Custom when room is active (zero metallic comb ring)
            val rL: Double
            val rR: Double
            val effRoomMix = roomMixSm * autoRoomMul
            if (isNextOrCustom && effRoomMix > 1e-4) {
                val d0 = fdnBuf0[(fdnW - fdnD0) and fdnMask].toDouble()
                val d1 = fdnBuf1[(fdnW - fdnD1) and fdnMask].toDouble()
                val d2 = fdnBuf2[(fdnW - fdnD2) and fdnMask].toDouble()
                val d3 = fdnBuf3[(fdnW - fdnD3) and fdnMask].toDouble()
                fdnLp0 += fdnPollLp * (d0 - fdnLp0)
                fdnLp1 += fdnPollLp * (d1 - fdnLp1)
                fdnLp2 += fdnPollLp * (d2 - fdnLp2)
                fdnLp3 += fdnPollLp * (d3 - fdnLp3)
                val s01 = fdnLp0 + fdnLp1
                val d01 = fdnLp0 - fdnLp1
                val s23 = fdnLp2 + fdnLp3
                val d23 = fdnLp2 - fdnLp3
                val fb = (lk.fdnFb * 1.16) * dlgPriorityMul
                fdnBuf0[fdnW] = (sideOut + (s01 + s23) * fb).toFloat()
                fdnBuf1[fdnW] = (0.75 * sideOut + (d01 + d23) * fb).toFloat()
                fdnBuf2[fdnW] = (-0.75 * sideOut + (s01 - s23) * fb).toFloat()
                fdnBuf3[fdnW] = (-sideOut + (d01 - d23) * fb).toFloat()
                val fdnOutL = 0.38 * (fdnLp0 + fdnLp2)
                val fdnOutR = 0.38 * (fdnLp1 + fdnLp3)
                rL = (0.62 * earlyRefL + 0.38 * fdnOutL) * effRoomMix * dlgPriorityMul
                rR = (0.62 * earlyRefR + 0.38 * fdnOutR) * effRoomMix * dlgPriorityMul
            } else {
                if (isNextOrCustom) {
                    fdnBuf0[fdnW] = 0f; fdnBuf1[fdnW] = 0f; fdnBuf2[fdnW] = 0f; fdnBuf3[fdnW] = 0f
                }
                rL = earlyRefL * effRoomMix * dlgPriorityMul
                rR = earlyRefR * effRoomMix * dlgPriorityMul
            }
            fdnW = (fdnW + 1) and fdnMask

            // Geometric Stereo-Dipole XTC strictly on >220 Hz Side (clean feedback <= 0.58, zero bass/voice smear)
            val sideForXtc = sideXtcHp.process(sideOut)
            val xtcAdd = if (xtcMixSm > 1e-4) {
                val tapI = xtcTapF.toInt()
                val tapFr = xtcTapF - tapI
                val dXtc = xtcBuf[(xtcW - tapI) and xtcMask] * (1.0 - tapFr) +
                    xtcBuf[(xtcW - tapI - 1) and xtcMask] * tapFr
                xtcLp += xtcLpA * (dXtc - xtcLp)
                val rawFb = xtcMixSm * (1.0 - 0.30 * vocGateSmooth) * xtcLp
                val satFb = 0.54 * tanh(rawFb / 0.54)
                xtcBuf[xtcW] = (sideForXtc + satFb).toFloat()
                satFb
            } else {
                xtcBuf[xtcW] = 0f
                xtcLp *= 0.98
                0.0
            }
            xtcW = (xtcW + 1) and xtcMask

            // 6. Sub-bass strictly < 105 Hz + Tight Quadrature Bass Harmonics confined < 165 Hz (zero vocal bleed)
            val subCleanL = subLowPass.processL(sigL)
            val subCleanR = subLowPass.processR(sigR)
            val lowM = 0.5 * (subCleanL + subCleanR)
            val quadHarm = if (isNextOrCustom && subBoostSm > 1e-4) {
                val absSubM = abs(lowM)
                subArticFast += (if (absSubM > subArticFast) subFastAtk else subFastRel) * (absSubM - subArticFast)
                subArticSlow += subSlowA * (absSubM - subArticSlow)
                val subSurge = ((subArticFast / (subArticSlow + 0.0025) - 1.08) / 0.44).coerceIn(0.0, 1.0) *
                    ((subArticFast - 0.004) / 0.012).coerceIn(0.0, 1.0) *
                    riserVeto * (1.0 - 0.86 * vocGateSmooth)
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

                // Omit h2_3 (222 Hz vocal chest zone!), keep constructive phase between 46/74 Hz bands (-h2_2),
                // and confine upper-bass harmonics strictly < 165 Hz via quadHarmBp + quadHarmLpf.
                val phaseLock = 0.16 * (g1n * b1x + g2n * b2x)
                val bandHarm = quadHarmBp.process(0.78 * h1_2 + 0.36 * h1_3 - 0.44 * h2_2 + phaseLock)
                val rawHarm = quadHarmLpf.process(bandHarm)
                val subScale = (subBoostSm / 0.24).coerceIn(0.28, lk.quadCap)
                val devScale = if (!cfg.isExternalOutput) lk.quadDevSpk else lk.quadDevHp
                val subDyn = (0.56 + 0.74 * subArticEnv + 0.42 * (impactBoost - 1.0).coerceAtLeast(0.0)).coerceIn(0.45, 1.60)
                rawHarm * subScale * devScale * riserVeto * (1.0 - 0.88 * vocGateSmooth) * subDyn
            } else {
                0.0
            }
            val subSustDuck = if (isNextOrCustom) (1.0 - 0.46 * vocGateSmooth * (1.0 - 0.60 * subArticEnv)) else 1.0
            val spkSubTrim = if (isNextOrCustom && !cfg.isExternalOutput) (0.72 + 0.42 * subArticEnv) else 1.0
            var subTotalL = subCleanL * subBoostSm * impactBoost * subSustDuck * spkSubTrim + quadHarm
            var subTotalR = subCleanR * subBoostSm * impactBoost * subSustDuck * spkSubTrim + quadHarm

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

            // Binaural 3-Profile Headphone HRTF Crossfeed + Concha + 7.6 kHz Pinna Notch (feeds post-width core)
            val effWidthGain = widthGainSm * autoWidthMul
            val widthKeep = if (effWidthGain < 1.0) effWidthGain else 1.0
            val sideBase = if (isNextOrCustom) {
                (side + (sideOut - sideSpatial)) * widthKeep
            } else {
                sideOut * widthKeep
            }
            val sideBurstBloom = 1.0 + 0.85 * (impactBoost - 1.0).coerceAtLeast(0.0) * (1.0 - 0.85 * vocGateSmooth)
            val extraSide = sideOut * (effWidthGain - 1.0).coerceAtLeast(0.0) * dlgPriorityMul * sideBurstBloom
            var hrtfAddL = 0.0
            var hrtfAddR = 0.0
            if (hrtfXfGainSm > 1e-4) {
                xfBufL[xfW] = (midOut + sideBase + extraSide).toFloat()
                xfBufR[xfW] = (midOut - sideBase - extraSide).toFloat()
                val xfdL = xfBufL[(xfW - hrtfTap) and xfMask].toDouble()
                val xfdR = xfBufR[(xfW - hrtfTap) and xfMask].toDouble()
                xfLpL += xfLpA * (xfdL - xfLpL)
                xfLpR += xfLpA * (xfdR - xfLpR)
                xfMidLpL += xfMidLpA * (xfdL - xfMidLpL)
                xfMidLpR += xfMidLpA * (xfdR - xfMidLpR)
                val cL = hrtfConcha.processL(xfdL)
                val cR = hrtfConcha.processR(xfdR)
                hrtfAddL = hrtfXfGainSm * ((xfLpR - xfLpL) + hrtfIldMid * (xfMidLpR - xfMidLpL)) +
                    hrtfConchaMixSm * (cL - 0.35 * cR)
                hrtfAddR = hrtfXfGainSm * ((xfLpL - xfLpR) + hrtfIldMid * (xfMidLpL - xfMidLpR)) +
                    hrtfConchaMixSm * (cR - 0.35 * cL)
            } else {
                xfBufL[xfW] = 0f; xfBufR[xfW] = 0f
                xfLpL *= 0.98; xfLpR *= 0.98
                xfMidLpL *= 0.98; xfMidLpR *= 0.98
            }
            xfW = (xfW + 1) and xfMask

            // 7. Recombine planes with Predictive Gain Sharing & clean headroom
            val dirL = (midOut + sideBase) * headroom
            val dirR = (midOut - sideBase) * headroom
            val addL = (extraSide + xtcAdd + rL + rearSigL + domeSigL + subTotalL + hrtfAddL) * headroom
            val addR = (-extraSide - xtcAdd + rR + rearSigR + domeSigR + subTotalR + hrtfAddR) * headroom
            if (isNextOrCustom) {
                val shareTgt = computeGainShare(dirL, dirR, addL, addR, 0.88 / abGainLinSm.coerceAtLeast(0.5))
                gainShareSmooth += (if (shareTgt < gainShareSmooth) shareAtk else shareRel) * (shareTgt - gainShareSmooth)
            } else {
                gainShareSmooth = 1.0
            }
            var outL = (dirL + gainShareSmooth * addL) * lookOutGainLinSm
            var outR = (dirR + gainShareSmooth * addR) * lookOutGainLinSm

            // Headphone-only natural 7.6 kHz pinna elevation notch (reduces in-head metallic fatigue)
            if (hrtfActive) {
                outL = hrtfPinnaNotch.processL(outL)
                outR = hrtfPinnaNotch.processR(outR)
            }

            // Time-aligned Reference B path estimate (for real-time BS.1770 A/B loudness alignment)
            val refL = refAlignedL * 1.06
            val refR = refAlignedR * 1.06

            // 8. Dedicated Tab S8 Ultra 4-Speaker Acoustic Calibration (smoothed s8uMixSm + portrait 0.82 scaling)
            if (s8uMixSm > 1e-4) {
                var sL = s8uHpf.processL(outL)
                var sR = s8uHpf.processR(outR)
                sL = s8uLowPunch.processL(sL)
                sR = s8uLowPunch.processR(sR)
                sL = s8uWarmMid.processL(sL)
                sR = s8uWarmMid.processR(sR)
                sL = s8uAirLift.processL(sL)
                sR = s8uAirLift.processR(sR)
                outL += s8uMixSm * (sL - outL)
                outR += s8uMixSm * (sR - outR)
            }

            // 9. BS.1770-4 K-Weighted energy integration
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

            if (isBaselineLook && refInstPower > 3.2e-6 && procInstPower > 3.2e-6) {
                refKPowerByMode[modeIdx] += kIntAlpha * (refInstPower - refKPowerByMode[modeIdx])
                procKPowerByMode[modeIdx] += kIntAlpha * (procInstPower - procKPowerByMode[modeIdx])
            }

            // Control-rate (/64): dynamically gate 175 Hz vocal chest + Grave Voix EQ + BS.1770 target cleanly
            ctrlCounter++
            if (ctrlCounter >= 64) {
                ctrlCounter = 0
                val chestVoicePortion = if (isNextOrCustom) {
                    voiceChestSpanDb * (0.35 + 0.65 * vocGateSmooth)
                } else {
                    voiceChestSpanDb
                }
                val chestDb = (chestVoicePortion + lk.chestExtraDb + vBassDelta * 6.0 * vocGateSmooth).coerceIn(-3.0, 7.8)
                val warmthDb = (lk.warmthExtraDb + vBassDelta * 4.8 * vocGateSmooth).coerceIn(-2.5, 6.2)
                if (lastAppliedChestBoostDb.isNaN() || abs(chestDb - lastAppliedChestBoostDb) > 0.05) {
                    midVoiceChest.setPeaking(sampleRateHz, 175.0, 1.05, chestDb)
                    lastAppliedChestBoostDb = chestDb
                }
                if (lastAppliedWarmthBoostDb.isNaN() || abs(warmthDb - lastAppliedWarmthBoostDb) > 0.05) {
                    midVoiceWarmth.setPeaking(sampleRateHz, 330.0, 1.05, warmthDb)
                    lastAppliedWarmthBoostDb = warmthDb
                }

                if (isNextOrCustom && cfg.abMatchEnabled) {
                    if (!cfg.abMatchLocked && isBaselineLook) {
                        val targetDb = (10.0 * log10((refKPowerByMode[modeIdx] + 1e-12) / (procKPowerByMode[modeIdx] + 1e-12)))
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
                outL *= abGainLinSm
                outR *= abGainLinSm
            }

            // 10. DC blocker + transparent peak envelope limiter (35 ms rel, 0.89 ceil) + soft safety knee (0.90)
            var dcL = outL - dcPrevInL + 0.996 * dcPrevOutL
            dcPrevInL = outL; dcPrevOutL = dcL
            var dcR = outR - dcPrevInR + 0.996 * dcPrevOutR
            dcPrevInR = outR; dcPrevOutR = dcR

            if (isNextOrCustom) {
                val finPk = max(abs(dcL), abs(dcR))
                val finTgt = if (finPk > 0.89) 0.89 / finPk else 1.0
                if (finTgt < finLimGain) finLimGain = finTgt else finLimGain += finLimRel * (finTgt - finLimGain)
                dcL *= finLimGain
                dcR *= finLimGain
            } else {
                finLimGain = 1.0
            }

            val procFinL = softLimit(dcL)
            val procFinR = softLimit(dcR)

            // Click-free wet/dry crossfade on master toggle + 10 ms soft fade-in after flush/seek
            var finL = if (wetSmooth >= 0.9999) {
                procFinL
            } else {
                (rawL * (1.0 - wetSmooth) + procFinL.toDouble() * wetSmooth).toFloat()
            }
            var finR = if (wetSmooth >= 0.9999) {
                procFinR
            } else {
                (rawR * (1.0 - wetSmooth) + procFinR.toDouble() * wetSmooth).toFloat()
            }
            if (flushFadePos < flushFadeFrames) {
                val fade = (flushFadePos.toDouble() / flushFadeFrames.toDouble()).toFloat()
                finL *= fade
                finR *= fade
                flushFadePos++
            }

            val finLd = finL.toDouble()
            val finRd = finR.toDouble()
            val outAbs = max(abs(finLd), abs(finRd))
            val outPwr = 0.5 * (finLd * finLd + finRd * finRd)
            outPkFast += (if (outAbs > outPkFast) shareAtk else slowAlpha) * (outAbs - outPkFast)
            outPwrSlow += slowAlpha * (outPwr - outPwrSlow)
            // 4x parabolic inter-sample True-Peak estimator (matches Web worklet parity)
            val midTpL = 0.5 * (tpPrev1L + finLd) + 0.125 * (2.0 * tpPrev1L - tpPrev2L - finLd)
            val midTpR = 0.5 * (tpPrev1R + finRd) + 0.125 * (2.0 * tpPrev1R - tpPrev2R - finRd)
            val tpInst = max(outAbs, max(abs(midTpL), abs(midTpR)))
            if (tpInst > tpMax) tpMax = tpInst
            tpPrev2L = tpPrev1L; tpPrev1L = finLd
            tpPrev2R = tpPrev1R; tpPrev1R = finRd
            corrLR += finLd * finRd
            corrLL += finLd * finLd
            corrRR += finRd * finRd
            val mFin = 0.5 * (finLd + finRd)
            val sFin = 0.5 * (finLd - finRd)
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
                val scene = buildSceneLabel(speechProb, isImpact, applyS8uCal, cfg.isExternalOutput, lk.label)
                lastAbGainDb = reportedDb
                lastAbScene = scene
                lastVocGate = vocGateSmooth.toFloat()
                lastTruePeakDb = if (tpMax > 1e-6) (20.0 * log10(tpMax)).toFloat() else -96f
                lastInCrestDb = (20.0 * log10((inPkFast / sqrt(inPwrSlow + 1e-12)).coerceIn(1.0, 8.0))).toFloat()
                lastOutCrestDb = (20.0 * log10((outPkFast / sqrt(outPwrSlow + 1e-12)).coerceIn(1.0, 8.0))).toFloat()
                lastCorrelation = (corrLR / sqrt(corrLL * corrRR + 1e-18)).coerceIn(-1.0, 1.0).toFloat()
                lastStereoWidth = sqrt(corrSide / (corrMid + corrSide + 1e-18)).coerceIn(0.0, 1.0).toFloat()
                lastXtcUs = (xtcTauS * 1e6).toFloat()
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

    /**
     * Zero-allocation 3-Stream STFT Wiener Decomposition (C / P / A) + 8-band Bark Vocal Unmasking.
     * Isolates centered speech harmonics from dense centered/stereo musical accompaniment without
     * introducing comb filtering or syllabic pumping, and reconstructs stereo (accL, accR).
     */
    private fun processStftHop(effPlaneSep: Double, effAmb: Double, voiceSetting: Double) {
        val n = vfN
        val h = vfH
        val nm = vfNM
        val w = fftWin
        val re = fftRe
        val im = fftIm
        val o = inW

        // Shift overlap-add accumulator by H samples
        System.arraycopy(accL, h, accL, 0, h)
        java.util.Arrays.fill(accL, h, n, 0.0)
        System.arraycopy(accR, h, accR, 0, h)
        java.util.Arrays.fill(accR, h, n, 0.0)

        for (j in 0 until n) {
            val p = (o + j) and nm
            val wj = w[j]
            re[j] = inRingL[p].toDouble() * wj
            im[j] = inRingR[p].toDouble() * wj
        }
        fftInPlace(re, im, inv = false)

        val aCoh = stftACoh
        val bCoh = 1.0 - aCoh
        val aFlM = stftAFlM
        val bFlM = 1.0 - aFlM
        val flRise = stftFlRise
        val aSpRel = stftASpRel
        val norm = 4.0 / (n * n)

        eBarkC.fill(0.0)
        eBarkBg.fill(0.0)

        var eMidU = 1e-20
        var eDiffU = 1e-20
        var eVoc = 1e-20
        var eVocFl = 1e-20

        // Pass 1: Wiener coherence/balance analysis & spectral salience estimation
        for (k in 1 until h) {
            val kn = n - k
            val zr = re[k]; val zi = im[k]
            val nr = re[kn]; val ni = im[kn]
            val xlr = 0.5 * (zr + nr); val xli = 0.5 * (zi - ni)
            val xrr = 0.5 * (zi + ni); val xri = 0.5 * (nr - zr)

            val pl = xlr * xlr + xli * xli
            val pr = xrr * xrr + xri * xri
            val pll = aCoh * stftPll[k] + bCoh * pl + 1e-24
            val prr = aCoh * stftPrr[k] + bCoh * pr + 1e-24
            var plr = aCoh * stftPlrRe[k] + bCoh * (xlr * xrr + xli * xri)
            var pli = aCoh * stftPlrIm[k] + bCoh * (xli * xrr - xlr * xri)
            if (plr > -1e-24 && plr < 1e-24) plr = 0.0
            if (pli > -1e-24 && pli < 1e-24) pli = 0.0
            stftPll[k] = pll; stftPrr[k] = prr
            stftPlrRe[k] = plr; stftPlrIm[k] = pli

            val inPh = if (plr > 0.0) min(1.0, plr / (0.5 * (pll + prr) + 1e-20)) else 0.0
            val bal = abs(pll - prr) / (pll + prr + 1e-20)
            val wC = (2.0 * inPh / (1.0 + inPh)) * (1.0 - smoothStep(0.18, 0.58, bal))
            val denLR = sqrt(pll * prr) + 1e-20
            val coher = min(1.0, sqrt(plr * plr + pli * pli) / denLR)
            val wA = min(1.0 - wC, (1.0 - smoothStep(0.35, 0.82, coher)) * (1.0 - smoothStep(0.28, 0.72, bal)))
            val wP = max(0.0, 1.0 - wC - wA)
            val af = wA / (wP + wA + 1e-12)

            val mr = 0.5 * (xlr + xrr); val mi = 0.5 * (xli + xri)
            val cr = wC * mr; val ci = wC * mi
            val rlr = xlr - cr; val rli = xli - ci
            val rrr = xrr - cr; val rri = xri - ci

            val pmc = cr * cr + ci * ci
            val pmS = aFlM * stftPmc[k] + bFlM * pmc + 1e-24
            stftPmc[k] = pmS
            val fl = stftFlC[k] * flRise
            stftFlC[k] = if (fl < pmS * 0.46) fl else pmS * 0.46
            val pmr = 0.5 * (rlr * rlr + rli * rli + rrr * rrr + rri * rri)

            val sp = ((pmS / (stftFlC[k] + 1e-20) - 1.50) / 4.4).coerceIn(0.0, 1.0)
            stftSpC[k] += (if (sp > stftSpC[k]) 0.46 else aSpRel) * (sp - stftSpC[k])

            val wv = stftWVoc[k]
            if (wv > 0.0) {
                eMidU += pmc
                eDiffU += pmr * af
                eVoc += pmS * wv
                eVocFl += stftFlC[k] * wv
            }
            val b = stftBarkIdx[k]
            if (b >= 0) {
                eBarkC[b] += max(0.0, pmS - stftFlC[k]) * wv
                eBarkBg[b] += pmr + stftFlC[k]
            }
        }

        // Smooth spectral spC across bins for musical unmasking without harsh bin-to-bin artifacts
        stftSpCs[0] = stftSpC[0]
        stftSpCs[h - 1] = stftSpC[h - 1]
        for (k in 1 until h - 1) {
            stftSpCs[k] = 0.2 * stftSpC[k - 1] + 0.6 * stftSpC[k] + 0.2 * stftSpC[k + 1]
        }

        val rmsVoc = sqrt(eVoc * norm)
        val snrVoc = 4.342944819 * kotlin.math.ln(eVoc / (eVocFl + 1e-20))
        val mPurityRaw = min(1.0, eMidU / (eMidU + 0.55 * eDiffU + 1e-18))
        stftCenterPurity += 0.22 * (mPurityRaw - stftCenterPurity)
        val vocTgt = smoothStep(0.0025, 0.0090, rmsVoc) *
            smoothStep(0.35, 0.68, stftCenterPurity) *
            smoothStep(2.0, 9.0, snrVoc)
        stftVocGate += (if (vocTgt > stftVocGate) 0.30 else 0.10) * (vocTgt - stftVocGate)

        val dlgEff = max(stftVocGate, vocGateSmooth)
        val maxUnmask = (0.34 * min(1.25, voiceSetting / 0.60)).coerceIn(0.0, 0.44)
        for (b in 0 until 8) {
            val tD = if (dlgEff > 0.04 && eBarkC[b] * norm > 1e-9) {
                val mrB = eBarkBg[b] / (eBarkC[b] + 1e-18)
                dlgEff * smoothStep(0.14, 1.40, mrB) * maxUnmask
            } else {
                0.0
            }
            barkDuck[b] += (if (tD > barkDuck[b]) stftABarkUp else stftABarkDn) * (tD - barkDuck[b])
        }

        // Pass 2: Spectral re-synthesis (keeps non-vocal signal untouched at 1.0, unmasks center dialogue)
        val planeRecess = (0.20 * effPlaneSep * dlgEff).coerceIn(0.0, 0.30)
        val ambKeep = (1.0 - 0.16 * (1.0 - effAmb)).coerceIn(0.84, 1.08)
        for (k in 1 until h) {
            val kn = n - k
            val zr = re[k]; val zi = im[k]
            val nr = re[kn]; val ni = im[kn]
            val xlr = 0.5 * (zr + nr); val xli = 0.5 * (zi - ni)
            val xrr = 0.5 * (zi + ni); val xri = 0.5 * (nr - zr)

            val pll = stftPll[k]; val prr = stftPrr[k]
            val plr = stftPlrRe[k]; val pli = stftPlrIm[k]
            val inPh = if (plr > 0.0) min(1.0, plr / (0.5 * (pll + prr) + 1e-20)) else 0.0
            val bal = abs(pll - prr) / (pll + prr + 1e-20)
            val wC = (2.0 * inPh / (1.0 + inPh)) * (1.0 - smoothStep(0.18, 0.58, bal))
            val denLR = sqrt(pll * prr) + 1e-20
            val coher = min(1.0, sqrt(plr * plr + pli * pli) / denLR)
            val wA = min(1.0 - wC, (1.0 - smoothStep(0.35, 0.82, coher)) * (1.0 - smoothStep(0.28, 0.72, bal)))
            val wP = max(0.0, 1.0 - wC - wA)
            val af = wA / (wP + wA + 1e-12)

            val mr = 0.5 * (xlr + xrr); val mi = 0.5 * (xli + xri)
            val cr = wC * mr; val ci = wC * mi
            val rlr = xlr - cr; val rli = xli - ci
            val rrr = xrr - cr; val rri = xri - ci

            val spK = stftSpCs[k]
            val wv = stftWVoc[k]
            val b = stftBarkIdx[k]
            val bDk = if (b >= 0) barkDuck[b] else 0.0

            // Protect harmonic speech formants in C while cleanly unmasking dense background (R = P + A)
            val spForm = smoothStep(0.18, 0.62, spK) * wv
            val gc = 1.0 + 0.24 * effPlaneSep * spForm * dlgEff
            val gMidNoiseRecess = (1.0 - planeRecess * (1.0 - spK) * af) * (1.0 - 0.55 * bDk * (1.0 - spForm))
            val gRem = (1.0 - 0.65 * bDk) * ((1.0 - af) + af * ambKeep)

            val mRemR = 0.5 * (rlr + rrr) * gRem * gMidNoiseRecess
            val mRemI = 0.5 * (rli + rri) * gRem * gMidNoiseRecess
            val sRemR = 0.5 * (rlr - rrr) * gRem
            val sRemI = 0.5 * (rli - rri) * gRem

            val ylr = gc * cr + mRemR + sRemR
            val yli = gc * ci + mRemI + sRemI
            val yrr = gc * cr + mRemR - sRemR
            val yri = gc * ci + mRemI - sRemI

            re[k] = ylr - yri
            im[k] = yli + yrr
            re[kn] = ylr + yri
            im[kn] = yrr - yli
        }

        fftInPlace(re, im, inv = true)
        val sc = 1.0 / n
        for (j in 0 until n) {
            val wsc = w[j] * sc
            accL[j] += re[j] * wsc
            accR[j] += im[j] * wsc
        }
    }

    private fun fftInPlace(re: DoubleArray, im: DoubleArray, inv: Boolean) {
        val n = vfN
        val br = fftBr
        val cs = fftCos
        val sn = fftSin
        for (i in 0 until n) {
            val j = br[i]
            if (j > i) {
                var t = re[i]; re[i] = re[j]; re[j] = t
                t = im[i]; im[i] = im[j]; im[j] = t
            }
        }
        var size = 2
        var step = n shr 1
        while (size <= n) {
            val half = size shr 1
            var s0 = 0
            while (s0 < n) {
                var k = 0
                var tw = 0
                while (k < half) {
                    val a = s0 + k
                    val b = a + half
                    val wr = cs[tw]
                    val wi = if (inv) sn[tw] else -sn[tw]
                    val xr0 = re[b]
                    val xi0 = im[b]
                    val xr = xr0 * wr - xi0 * wi
                    val xi = xr0 * wi + xi0 * wr
                    re[b] = re[a] - xr
                    im[b] = im[a] - xi
                    re[a] += xr
                    im[a] += xi
                    k++
                    tw += step
                }
                s0 += size
            }
            size = size shl 1
            step = step shr 1
        }
    }

    private fun smoothStep(edge0: Double, edge1: Double, x: Double): Double {
        if (x <= edge0) return 0.0
        if (x >= edge1) return 1.0
        val t = (x - edge0) / (edge1 - edge0)
        return t * t * (3.0 - 2.0 * t)
    }

    private fun buildSceneLabel(
        speechProb: Double,
        isImpact: Boolean,
        s8uActive: Boolean,
        isExternal: Boolean,
        lookLabel: String? = null,
    ): String {
        val base = when {
            lookLabel != null && isImpact -> "$lookLabel · Impact"
            lookLabel != null && speechProb > 0.45 -> "$lookLabel · Voix"
            lookLabel != null -> lookLabel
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
