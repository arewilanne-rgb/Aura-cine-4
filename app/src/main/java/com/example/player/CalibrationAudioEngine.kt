package com.example.player

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.Build
import com.example.player.dsp.StereoBiquad
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.tanh

/**
 * Real-time synthesized stereo test audio generator for the 10–15 s XTC & HRTF Calibration Assistant.
 * Usable anytime in Studio Aura Ciné even when no video is playing.
 */
class CalibrationAudioEngine(
    private val context: Context? = null,
) {

    enum class Mode {
        XTC_SPEAKERS,
        HRTF_HEADPHONES,
    }

    private val sampleRate = 48_000
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var playJob: Job? = null
    private var audioFocusRequest: AudioFocusRequest? = null

    @Volatile var activeMode: Mode = Mode.XTC_SPEAKERS
        private set
    @Volatile var distMeters: Float = 0.55f
        private set
    @Volatile var spkHalfMeters: Float = 0.159f
        private set
    @Volatile var hrtfProfile: Int = 0
        private set
    @Volatile private var stopRequested: Boolean = false
    @Volatile var isPlaying: Boolean = false
        private set

    fun updateParameters(
        mode: Mode,
        distMeters: Float,
        spkHalfMeters: Float,
        hrtfProfile: Int,
    ) {
        this.activeMode = mode
        this.distMeters = distMeters.coerceIn(0.30f, 1.10f)
        this.spkHalfMeters = spkHalfMeters.coerceIn(0.10f, 0.22f)
        this.hrtfProfile = hrtfProfile.coerceIn(0, 2)
    }

    private fun requestAudioFocus() {
        val am = context?.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE)
                            .build()
                    )
                    .setOnAudioFocusChangeListener { change ->
                        if (change == AudioManager.AUDIOFOCUS_LOSS ||
                            change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT
                        ) {
                            stop()
                        }
                    }
                    .build()
                audioFocusRequest = req
                am.requestAudioFocus(req)
            }
        }
    }

    private fun abandonAudioFocus() {
        val am = context?.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                audioFocusRequest?.let { am.abandonAudioFocusRequest(it) }
                audioFocusRequest = null
            }
        }
    }

    companion object {
        const val DURATION_SECONDS = 15.0
    }

    fun start(
        mode: Mode,
        distMeters: Float,
        spkHalfMeters: Float,
        hrtfProfile: Int,
        onFinished: (() -> Unit)? = null,
    ) {
        updateParameters(mode, distMeters, spkHalfMeters, hrtfProfile)
        if (playJob?.isActive == true) {
            stop()
        }
        stopRequested = false
        isPlaying = true
        requestAudioFocus()

        playJob = scope.launch {
            var track: AudioTrack? = null
            var completedNaturally = false
            try {
                val minBytes = AudioTrack.getMinBufferSize(
                    sampleRate,
                    AudioFormat.CHANNEL_OUT_STEREO,
                    AudioFormat.ENCODING_PCM_FLOAT,
                ).coerceAtLeast(4096)

                track = AudioTrack.Builder()
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE)
                            .build()
                    )
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setEncoding(AudioFormat.ENCODING_PCM_FLOAT)
                            .setSampleRate(sampleRate)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                            .build()
                    )
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .setBufferSizeInBytes(minBytes * 2)
                    .build()

                track.play()
                completedNaturally = renderLoop(track)
            } catch (_: Throwable) {
                // Safe no-op if audio hardware is unavailable
            } finally {
                isPlaying = false
                abandonAudioFocus()
                try {
                    track?.pause()
                    track?.flush()
                    track?.stop()
                    track?.release()
                } catch (_: Throwable) {
                }
                if (completedNaturally && !stopRequested) {
                    onFinished?.invoke()
                }
            }
        }
    }

    fun stop() {
        stopRequested = true
        playJob?.cancel()
        playJob = null
        isPlaying = false
        abandonAudioFocus()
    }

    fun release() {
        stop()
        scope.cancel()
    }

    private fun renderLoop(track: AudioTrack): Boolean {
        val fs = sampleRate.toDouble()
        val maxSamples = (DURATION_SECONDS * fs).toLong()
        val fadeOutStartSample = ((DURATION_SECONDS - 0.14) * fs).toLong()
        val fadeOutSpan = (maxSamples - fadeOutStartSample).coerceAtLeast(1L).toDouble()
        val blockFrames = 512
        val pcm = FloatArray(blockFrames * 2)

        // XTC dipole delay line matching AuraNativeDspProcessor Spatial stage
        val xtcBuf = FloatArray(64)
        var xtcW = 0
        var xtcLp = 0.0

        // Headphone HRTF 3-profile delay & concha/pinna filters matching Spatial & Limiter stages
        val xfBufL = FloatArray(64)
        val xfBufR = FloatArray(64)
        var xfW = 0
        var xfLpL = 0.0; var xfLpR = 0.0
        var xfMidLpL = 0.0; var xfMidLpR = 0.0
        val xfLpA = 1.0 - exp(-2.0 * PI * 720.0 / fs)
        val xfMidLpA = 1.0 - exp(-2.0 * PI * 1850.0 / fs)
        val xfTap0 = (0.00024 * fs).toInt().coerceIn(1, 60)
        val xfTap1 = (0.00031 * fs).toInt().coerceIn(1, 60)
        val xfTap2 = (0.000205 * fs).toInt().coerceIn(1, 60)
        val concha = StereoBiquad().apply { setPeaking(fs, 2750.0, 1.35, 2.2) }
        val pinna = StereoBiquad().apply { setPeaking(fs, 7600.0, 2.60, -2.0) }

        var sampleIndex = 0L
        var masterFade = 0.0
        val fadeStep = 1.0 / (fs * 0.035) // 35 ms click-free fade

        while (scope.isActive && !stopRequested && sampleIndex < maxSamples) {
            val mode = activeMode
            val dCl = distMeters.toDouble().coerceIn(0.30, 1.10)
            val spkHalf = spkHalfMeters.toDouble().coerceIn(0.10, 0.22)
            val rNear = hypot(max(0.02, spkHalf - 0.0875), dCl)
            val rFar = hypot(spkHalf + 0.0875, dCl)
            val xtcTauS = ((rFar - rNear) / 343.0).coerceIn(0.00007, 0.00042)
            val xtcTapF = (xtcTauS * fs).coerceIn(1.0, 60.0)
            val xtcFc = 2400.0 + 950.0 * ((0.85 - dCl) / 0.50).coerceIn(0.0, 1.0)
            val xtcLpA = 1.0 - exp(-2.0 * PI * xtcFc / fs)

            val prof = hrtfProfile.coerceIn(0, 2)
            val hrtfTap = when (prof) {
                1 -> xfTap1
                2 -> xfTap2
                else -> xfTap0
            }
            val hrtfIldMid = when (prof) {
                1 -> 0.35
                2 -> 0.42
                else -> 0.26
            }
            val hrtfXfGain = when (prof) {
                1 -> 0.17 * 1.30
                2 -> 0.17 * 1.46
                else -> 0.17 * 1.12
            }
            val hrtfConchaMix = when (prof) {
                2 -> 0.22
                1 -> 0.17
                else -> 0.14
            }

            for (i in 0 until blockFrames) {
                val t = sampleIndex.toDouble() / fs
                val cycle = t % 2.5
                val tailFade = if (sampleIndex >= fadeOutStartSample) {
                    ((maxSamples - sampleIndex).toDouble() / fadeOutSpan).coerceIn(0.0, 1.0)
                } else {
                    1.0
                }
                masterFade = (masterFade + fadeStep).coerceAtMost(1.0) * tailFade

                // Synthesize pleasant acoustic calibration cue:
                // 0.0-0.75s: centered warm vocal formant anchor (185/555/1480 Hz)
                // 0.75-1.65s: smooth left-to-right stereo spatial sweep (330/660/1320/2640 Hz)
                // 1.65-2.40s: wide cinema chord shimmer showing stage width & externalization
                var srcL = 0.0
                var srcR = 0.0
                when {
                    cycle < 0.75 -> {
                        val env = sin(PI * cycle / 0.75).let { it * it } * 0.24
                        val voice = 0.52 * sin(2 * PI * 185.0 * t) +
                            0.30 * sin(2 * PI * 555.0 * t) +
                            0.18 * sin(2 * PI * 1480.0 * t)
                        srcL = env * voice
                        srcR = env * voice
                    }
                    cycle < 1.65 -> {
                        val u = (cycle - 0.75) / 0.90
                        val env = sin(PI * u) * 0.26
                        val pan = 0.5 * (1.0 - cos(2.0 * PI * u)) // L -> R -> L smooth arc
                        val tone = 0.45 * sin(2 * PI * 330.0 * t) +
                            0.30 * sin(2 * PI * 660.0 * t) +
                            0.15 * sin(2 * PI * 1320.0 * t) +
                            0.10 * sin(2 * PI * 2640.0 * t)
                        srcL = env * tone * (1.0 - 0.85 * pan)
                        srcR = env * tone * (0.15 + 0.85 * pan)
                    }
                    else -> {
                        val u = (cycle - 1.65) / 0.75
                        val env = sin(PI * u) * 0.22
                        val center = 0.35 * sin(2 * PI * 220.0 * t)
                        val wide = 0.35 * sin(2 * PI * 440.0 * t) +
                            0.25 * sin(2 * PI * 880.0 * t) +
                            0.20 * sin(2 * PI * 3100.0 * t)
                        srcL = env * (center + wide)
                        srcR = env * (center - wide)
                    }
                }

                var outL = srcL
                var outR = srcR

                if (mode == Mode.XTC_SPEAKERS) {
                    val mid = 0.5 * (srcL + srcR)
                    val side = 0.5 * (srcL - srcR)
                    val tapI = xtcTapF.toInt()
                    val tapFr = xtcTapF - tapI
                    val dXtc = xtcBuf[(xtcW - tapI) and 63] * (1.0 - tapFr) +
                        xtcBuf[(xtcW - tapI - 1) and 63] * tapFr
                    xtcLp += xtcLpA * (dXtc - xtcLp)
                    val satFb = 0.54 * tanh((0.52 * xtcLp) / 0.54)
                    xtcBuf[xtcW] = (side + satFb).toFloat()
                    xtcW = (xtcW + 1) and 63
                    outL = mid + side + satFb
                    outR = mid - side - satFb
                } else {
                    xfBufL[xfW] = srcL.toFloat()
                    xfBufR[xfW] = srcR.toFloat()
                    val xfdL = xfBufL[(xfW - hrtfTap) and 63].toDouble()
                    val xfdR = xfBufR[(xfW - hrtfTap) and 63].toDouble()
                    xfLpL += xfLpA * (xfdL - xfLpL)
                    xfLpR += xfLpA * (xfdR - xfLpR)
                    xfMidLpL += xfMidLpA * (xfdL - xfMidLpL)
                    xfMidLpR += xfMidLpA * (xfdR - xfMidLpR)
                    val cL = concha.processL(xfdL)
                    val cR = concha.processR(xfdR)
                    val addL = hrtfXfGain * ((xfLpR - xfLpL) + hrtfIldMid * (xfMidLpR - xfMidLpL)) +
                        hrtfConchaMix * (cL - 0.35 * cR)
                    val addR = hrtfXfGain * ((xfLpL - xfLpR) + hrtfIldMid * (xfMidLpL - xfMidLpR)) +
                        hrtfConchaMix * (cR - 0.35 * cL)
                    xfW = (xfW + 1) and 63
                    outL = pinna.processL(srcL + addL)
                    outR = pinna.processR(srcR + addR)
                }

                pcm[i * 2] = (outL * masterFade).toFloat().coerceIn(-0.95f, 0.95f)
                pcm[i * 2 + 1] = (outR * masterFade).toFloat().coerceIn(-0.95f, 0.95f)
                sampleIndex++
            }

            val written = track.write(pcm, 0, pcm.size, AudioTrack.WRITE_BLOCKING)
            if (written < 0) break
        }
        return sampleIndex >= maxSamples && !stopRequested
    }
}
