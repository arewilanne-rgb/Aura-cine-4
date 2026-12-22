package com.example.player

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.os.Build
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Real acoustic room & speaker auto-calibrator using simultaneous 48 kHz stereo AudioTrack
 * chirp playback + AudioRecord capture + FFT matched-filter deconvolution.
 *
 * Extracts genuine physical room & speaker measurements:
 * - Ambient noise floor (dBFS) and deconvolved impulse SNR (dB) with strict confidence guard
 * - Direct-to-Reverberant Ratio (DRR, dB) -> optimal Aura `room` level (0.22..0.74)
 * - Sub-sample L/R acoustic arrival offset & early reflection comb trim -> `xtcCalOffsetUs` (-45..+45 us)
 * - Active output hardware detection (speakers vs wired / USB-C / Bluetooth headphones) for 1-button UX
 */
class AcousticRoomCalibrator {

    enum class OutputKind {
        SPEAKERS,
        WIRED_HEADPHONES,
        USB_HEADPHONES,
        BLUETOOTH_HEADPHONES,
        EXTERNAL_OTHER,
    }

    data class ActiveOutputInfo(
        val kind: OutputKind,
        val isHeadphonesOrExternal: Boolean,
        val displayLabel: String,
    )

    data class AcousticMeasurementResult(
        val success: Boolean,
        val recommendedRoom: Float = 0.50f,
        val xtcCalOffsetUs: Float = 0f,
        val drrDb: Float = 10f,
        val snrDb: Float = 0f,
        val noiseFloorDb: Float = -60f,
        val lrAsymmetryUs: Float = 0f,
        val confidencePct: Int = 0,
        val roomDescription: String = "",
        val roomEqBandsDb: List<Float> = listOf(0f, 0f, 0f, 0f, 0f),
        val roomEqBandsLeftDb: List<Float> = roomEqBandsDb,
        val roomEqBandsRightDb: List<Float> = roomEqBandsDb,
        val lrGainTrimDb: Float = 0f,
        val lrDelayMicros: Float = 0f,
        val errorMessage: String? = null,
    )

    companion object {
        const val SAMPLE_RATE = 48_000
        const val CHIRP_SAMPLES = 14_400 // 0.30 s log sine chirp (110 Hz -> 9600 Hz)
        const val NOISE_WINDOW_SAMPLES = 28_800 // 0.60 s ambient silence check
        const val SLOT_SAMPLES = 33_600 // 0.70 s per chirp + 0.40 s room decay tail
        const val MIN_VALID_SNR_DB = 16.0 // Above extreme-value crest of pure noise (~13 dB over 22k samples)
        val ROOM_EQ_CENTERS_HZ: DoubleArray = doubleArrayOf(140.0, 320.0, 750.0, 1800.0, 4200.0)

        /**
         * Detects active output hardware so the single auto-calibration button automatically picks
         * Speakers (XTC + Room) or Headphones (HRTF) with an accurate hardware badge.
         */
        fun detectActiveOutput(context: Context, fallbackExternal: Boolean = false): ActiveOutputInfo {
            val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            val devices = runCatching {
                am?.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
            }.getOrNull().orEmpty()

            val wired = devices.any {
                it.type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES ||
                    it.type == AudioDeviceInfo.TYPE_WIRED_HEADSET
            }
            if (wired) {
                return ActiveOutputInfo(OutputKind.WIRED_HEADPHONES, true, "Casque filaire")
            }
            val usb = devices.any {
                (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && it.type == AudioDeviceInfo.TYPE_USB_HEADSET) ||
                    it.type == AudioDeviceInfo.TYPE_USB_DEVICE
            }
            if (usb) {
                return ActiveOutputInfo(OutputKind.USB_HEADPHONES, true, "Casque / DAC USB-C")
            }
            val bt = devices.any {
                it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
                    (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                        (it.type == AudioDeviceInfo.TYPE_BLE_HEADSET || it.type == AudioDeviceInfo.TYPE_BLE_SPEAKER))
            }
            if (bt) {
                return ActiveOutputInfo(OutputKind.BLUETOOTH_HEADPHONES, true, "Casque Bluetooth")
            }
            if (fallbackExternal) {
                return ActiveOutputInfo(OutputKind.EXTERNAL_OTHER, true, "Casque / Externe")
            }
            return ActiveOutputInfo(OutputKind.SPEAKERS, false, "Haut-parleurs intégrés")
        }

        /**
         * Suggests a smart HRTF profile (0=Proximité, 1=Cinéma, 2=Large) from output type + viewing distance.
         */
        fun suggestHrtfProfile(outputKind: OutputKind, distMeters: Float, cinemaMode: Boolean): Int {
            return when {
                cinemaMode -> 1 // Cinéma (310 us externalization)
                distMeters <= 0.44f -> 0 // Proximité (205 us focused)
                outputKind == OutputKind.BLUETOOTH_HEADPHONES -> 2 // Large compensates narrower closed-back BT staging
                distMeters >= 0.62f -> 2 // Large (240 us open stage)
                else -> 1 // Cinéma balanced default
            }
        }

        /**
         * Generates a smooth cosine-tapered exponential sine chirp (110 Hz -> 9600 Hz)
         * spanning all 5 Room Auto-EQ perceptual bands cleanly.
         */
        fun generateLogChirp(
            numSamples: Int = CHIRP_SAMPLES,
            sampleRate: Int = SAMPLE_RATE,
            fStartHz: Double = 110.0,
            fEndHz: Double = 9600.0,
            amplitude: Double = 0.42,
        ): FloatArray {
            val out = FloatArray(numSamples)
            val durSec = numSamples.toDouble() / sampleRate.toDouble()
            val ratio = fEndHz / fStartHz
            val lnRatio = ln(ratio)
            val k = 2.0 * PI * fStartHz * durSec / lnRatio
            val fadeSamples = min(numSamples / 6, (sampleRate * 0.015).toInt()).coerceAtLeast(16)

            for (n in 0 until numSamples) {
                val t = n.toDouble() / sampleRate.toDouble()
                val phase = k * (Math.pow(ratio, t / durSec) - 1.0)
                val env = when {
                    n < fadeSamples -> 0.5 * (1.0 - cos(PI * n.toDouble() / fadeSamples))
                    n >= numSamples - fadeSamples ->
                        0.5 * (1.0 - cos(PI * (numSamples - 1 - n).toDouble() / fadeSamples))
                    else -> 1.0
                }
                out[n] = (amplitude * env * sin(phase)).toFloat()
            }
            return out
        }

        /**
         * Builds the full stereo calibration playback sequence:
         * [0.60 s silence] [L chirp 1] [R chirp 1] [L chirp 2] [R chirp 2] [L+R room chirp]
         */
        fun buildPlaybackSequence(chirp: FloatArray): FloatArray {
            val totalFrames = NOISE_WINDOW_SAMPLES + 5 * SLOT_SAMPLES + (SAMPLE_RATE * 0.20).toInt()
            val stereo = FloatArray(totalFrames * 2)
            fun place(slotIdx: Int, leftGain: Float, rightGain: Float) {
                val start = NOISE_WINDOW_SAMPLES + slotIdx * SLOT_SAMPLES
                for (i in chirp.indices) {
                    val f = start + i
                    if (f >= totalFrames) break
                    stereo[f * 2] = chirp[i] * leftGain
                    stereo[f * 2 + 1] = chirp[i] * rightGain
                }
            }
            place(0, 1.0f, 0.0f) // L #1
            place(1, 0.0f, 1.0f) // R #1
            place(2, 1.0f, 0.0f) // L #2
            place(3, 0.0f, 1.0f) // R #2
            place(4, 0.72f, 0.72f) // Stereo L+R room excitation
            return stereo
        }

        /**
         * Radix-2 FFT linear cross-correlation of [signal] with [reference] (matched-filter deconvolution).
         * Returns correlation array of length `signal.size`.
         */
        fun crossCorrelateFft(signal: FloatArray, reference: FloatArray): FloatArray {
            val minLen = signal.size + reference.size
            var fftSize = 1
            while (fftSize < minLen) fftSize = fftSize shl 1

            val sRe = DoubleArray(fftSize)
            val sIm = DoubleArray(fftSize)
            val rRe = DoubleArray(fftSize)
            val rIm = DoubleArray(fftSize)

            var refEnergy = 0.0
            for (i in signal.indices) sRe[i] = signal[i].toDouble()
            for (i in reference.indices) {
                val v = reference[i].toDouble()
                rRe[i] = v
                refEnergy += v * v
            }
            val norm = 1.0 / max(1e-9, sqrt(refEnergy))

            fftInPlace(sRe, sIm, false)
            fftInPlace(rRe, rIm, false)

            // Cross-correlation: IFFT(FFT(signal) * conj(FFT(reference)))
            for (i in 0 until fftSize) {
                val a = sRe[i]
                val b = sIm[i]
                val c = rRe[i]
                val d = -rIm[i] // conjugate
                sRe[i] = a * c - b * d
                sIm[i] = a * d + b * c
            }
            fftInPlace(sRe, sIm, true)

            val out = FloatArray(signal.size)
            for (i in out.indices) {
                out[i] = (sRe[i] * norm).toFloat()
            }
            return out
        }

        private fun fftInPlace(re: DoubleArray, im: DoubleArray, inverse: Boolean) {
            val n = re.size
            var j = 0
            for (i in 1 until n) {
                var bit = n shr 1
                while ((j and bit) != 0) {
                    j = j xor bit
                    bit = bit shr 1
                }
                j = j xor bit
                if (i < j) {
                    val tr = re[i]; re[i] = re[j]; re[j] = tr
                    val ti = im[i]; im[i] = im[j]; im[j] = ti
                }
            }
            val sign = if (inverse) 1.0 else -1.0
            var len = 2
            while (len <= n) {
                val half = len shr 1
                val angle = sign * 2.0 * PI / len
                val wStepRe = cos(angle)
                val wStepIm = sin(angle)
                var i = 0
                while (i < n) {
                    var wRe = 1.0
                    var wIm = 0.0
                    for (k in 0 until half) {
                        val uRe = re[i + k]
                        val uIm = im[i + k]
                        val vRe = re[i + k + half] * wRe - im[i + k + half] * wIm
                        val vIm = re[i + k + half] * wIm + im[i + k + half] * wRe
                        re[i + k] = uRe + vRe
                        im[i + k] = uIm + vIm
                        re[i + k + half] = uRe - vRe
                        im[i + k + half] = uIm - vIm
                        val nextWRe = wRe * wStepRe - wIm * wStepIm
                        wIm = wRe * wStepIm + wIm * wStepRe
                        wRe = nextWRe
                    }
                    i += len
                }
                len = len shl 1
            }
            if (inverse) {
                val invN = 1.0 / n
                for (i in 0 until n) {
                    re[i] *= invN
                    im[i] *= invN
                }
            }
        }

        private data class ImpulseStats(
            val peakIndex: Int,
            val subSamplePeak: Double,
            val peakAbs: Double,
            val snrDb: Double,
            val drrDb: Double,
            val earlyReflDelayMs: Double,
            val earlyReflRatio: Double,
        )

        private fun analyzeImpulse(ir: FloatArray, sampleRate: Int): ImpulseStats {
            // Restrict peak search to first 65% of slot so tail artifacts don't dominate
            val searchEnd = (ir.size * 0.65).toInt().coerceAtLeast(16).coerceAtMost(ir.size - 2)
            var peakIdx = 1
            var peakAbs = 0.0
            for (i in 1 until searchEnd) {
                val a = abs(ir[i].toDouble())
                if (a > peakAbs) {
                    peakAbs = a
                    peakIdx = i
                }
            }

            // Parabolic sub-sample peak interpolation on |ir|
            val y0 = abs(ir[(peakIdx - 1).coerceAtLeast(0)].toDouble())
            val y1 = peakAbs
            val y2 = abs(ir[(peakIdx + 1).coerceAtMost(ir.size - 1)].toDouble())
            val denom = (y0 - 2.0 * y1 + y2)
            val frac = if (abs(denom) > 1e-12) (0.5 * (y0 - y2) / denom).coerceIn(-0.5, 0.5) else 0.0
            val subPeak = peakIdx.toDouble() + frac

            // Estimate IR noise floor from far tail (180..260 ms after peak) or pre-peak region
            val noiseStart = min(ir.size - 1, peakIdx + (sampleRate * 0.18).toInt())
            val noiseEnd = min(ir.size, peakIdx + (sampleRate * 0.28).toInt())
            var noiseSq = 0.0
            var noiseCount = 0
            for (i in noiseStart until noiseEnd) {
                val v = ir[i].toDouble()
                noiseSq += v * v
                noiseCount++
            }
            if (noiseCount < 256 && peakIdx > 512) {
                noiseSq = 0.0
                noiseCount = 0
                for (i in 64 until peakIdx - 128) {
                    val v = ir[i].toDouble()
                    noiseSq += v * v
                    noiseCount++
                }
            }
            val noiseVar = if (noiseCount > 0) noiseSq / noiseCount else 1e-12
            val noiseRms = sqrt(noiseVar + 1e-18)
            val snrDb = 20.0 * log10((peakAbs + 1e-12) / (noiseRms + 1e-12))

            // Direct energy window: [-1.5 ms .. +9 ms] around main peak
            val dirStart = (peakIdx - (sampleRate * 0.0015).toInt()).coerceAtLeast(0)
            val dirEnd = (peakIdx + (sampleRate * 0.009).toInt()).coerceAtMost(ir.size)
            var directE = 0.0
            for (i in dirStart until dirEnd) {
                val v = ir[i].toDouble()
                directE += v * v
            }
            directE = max(1e-12, directE - (dirEnd - dirStart) * noiseVar)

            // Reverberant room tail window: [+14 ms .. +120 ms] after main peak (noise-floor subtracted)
            val revStart = (peakIdx + (sampleRate * 0.014).toInt()).coerceAtMost(ir.size)
            val revEnd = (peakIdx + (sampleRate * 0.120).toInt()).coerceAtMost(ir.size)
            var revRawE = 0.0
            val revCount = max(1, revEnd - revStart)
            for (i in revStart until revEnd) {
                val v = ir[i].toDouble()
                revRawE += v * v
            }
            val revCleanE = max(directE * 0.004, revRawE - revCount * noiseVar * 1.15)
            val drrDb = 10.0 * log10(directE / revCleanE)

            // Strongest early reflection (2.5..14 ms) for acoustic boundary comb trim
            val erStart = (peakIdx + (sampleRate * 0.0025).toInt()).coerceAtMost(ir.size - 1)
            val erEnd = (peakIdx + (sampleRate * 0.014).toInt()).coerceAtMost(ir.size)
            var erPeak = 0.0
            var erIdx = erStart
            for (i in erStart until erEnd) {
                val a = abs(ir[i].toDouble())
                if (a > erPeak) {
                    erPeak = a
                    erIdx = i
                }
            }
            val erDelayMs = ((erIdx - peakIdx).toDouble() / sampleRate) * 1000.0
            val erRatio = (erPeak / max(1e-9, peakAbs)).coerceIn(0.0, 1.0)

            return ImpulseStats(
                peakIndex = peakIdx,
                subSamplePeak = subPeak,
                peakAbs = peakAbs,
                snrDb = snrDb,
                drrDb = drrDb,
                earlyReflDelayMs = erDelayMs,
                earlyReflRatio = erRatio,
            )
        }

        /**
         * Pure DSP analyzer turning a recorded mono waveform + reference chirp into verified acoustic
         * calibration parameters (recommended `room`, `xtcCalOffsetUs`, DRR, SNR, confidence).
         * Directly unit-tested on dry, reverberant, asymmetric, and noisy synthetic room responses.
         */
        fun analyzeRecording(
            recorded: FloatArray,
            chirp: FloatArray,
            sampleRate: Int = SAMPLE_RATE,
            internalMonoMic: Boolean = false,
        ): AcousticMeasurementResult {
            val minNeeded = NOISE_WINDOW_SAMPLES + 5 * SLOT_SAMPLES
            if (recorded.size < minNeeded) {
                return AcousticMeasurementResult(
                    success = false,
                    errorMessage = "Enregistrement acoustique incomplet",
                )
            }

            // 1. Ambient noise floor during initial silence
            val nStart = (sampleRate * 0.08).toInt().coerceAtMost(NOISE_WINDOW_SAMPLES - 1)
            val nEnd = (NOISE_WINDOW_SAMPLES - (sampleRate * 0.05).toInt()).coerceAtLeast(nStart + 1)
            var nSq = 0.0
            for (i in nStart until nEnd) {
                val v = recorded[i].toDouble()
                nSq += v * v
            }
            val noiseRms = sqrt(nSq / (nEnd - nStart) + 1e-14)
            val noiseFloorDb = (20.0 * log10(noiseRms + 1e-9)).toFloat().coerceIn(-96f, 0f)

            // 2. Deconvolve full recording once (fast radix-2 FFT) or per-slot coherent averaging
            fun extractSlot(slotIdx: Int): FloatArray {
                val start = NOISE_WINDOW_SAMPLES + slotIdx * SLOT_SAMPLES
                val end = min(recorded.size, start + SLOT_SAMPLES)
                return recorded.copyOfRange(start, end)
            }

            val irL1 = crossCorrelateFft(extractSlot(0), chirp)
            val irR1 = crossCorrelateFft(extractSlot(1), chirp)
            val irL2 = crossCorrelateFft(extractSlot(2), chirp)
            val irR2 = crossCorrelateFft(extractSlot(3), chirp)
            val irStereo = crossCorrelateFft(extractSlot(4), chirp)

            // Coherent average of L1+L2 and R1+R2 (+3 dB SNR improvement)
            val irL = FloatArray(min(irL1.size, irL2.size)) { i -> 0.5f * (irL1[i] + irL2[i]) }
            val irR = FloatArray(min(irR1.size, irR2.size)) { i -> 0.5f * (irR1[i] + irR2[i]) }

            val stL1 = analyzeImpulse(irL1, sampleRate)
            val stL2 = analyzeImpulse(irL2, sampleRate)
            val stR1 = analyzeImpulse(irR1, sampleRate)
            val stR2 = analyzeImpulse(irR2, sampleRate)

            val stL = analyzeImpulse(irL, sampleRate)
            val stR = analyzeImpulse(irR, sampleRate)
            val stStereo = analyzeImpulse(irStereo, sampleRate)

            // Repeat-chirp arrival consistency: genuine speakers lock L1==L2 and R1==R2 within <= 3 ms
            val maxJitterSamples = (sampleRate * 0.003).toInt()
            val peaksConsistent = abs(stL1.peakIndex - stL2.peakIndex) <= maxJitterSamples &&
                abs(stR1.peakIndex - stR2.peakIndex) <= maxJitterSamples

            val avgSnrDb = (0.35 * stL.snrDb + 0.35 * stR.snrDb + 0.30 * stStereo.snrDb)
            if (!avgSnrDb.isFinite() || avgSnrDb < MIN_VALID_SNR_DB || !peaksConsistent) {
                return AcousticMeasurementResult(
                    success = false,
                    snrDb = avgSnrDb.toFloat(),
                    noiseFloorDb = noiseFloorDb,
                    confidencePct = ((avgSnrDb / MIN_VALID_SNR_DB) * 35.0).toInt().coerceIn(0, 35),
                    errorMessage = "Signal trop faible ou pièce bruyante (${avgSnrDb.toInt()} dB) — montez le volume au-dessus de 40 % et réessayez",
                )
            }

            // 3. Map measured Direct-to-Reverberant Ratio (DRR) to optimal Aura `room` level
            // High DRR (> 15 dB) = dry/damped room -> open room (0.64..0.72)
            // Low DRR (< 5 dB) = live/echoey room -> restrain artificial room (0.24..0.36)
            val avgDrrDb = (0.30 * stL.drrDb + 0.30 * stR.drrDb + 0.40 * stStereo.drrDb)
            val dryFactor = ((avgDrrDb - 3.0) / 15.0).coerceIn(0.0, 1.0)
            val recommendedRoom = (0.24 + 0.48 * dryFactor).toFloat().coerceIn(0.22f, 0.74f)

            val roomDesc = when {
                avgDrrDb >= 13.5 -> "Pièce feutrée / absorbante"
                avgDrrDb >= 8.0 -> "Pièce équilibrée"
                else -> "Pièce réverbérante"
            }

            // 4. L/R arrival asymmetry + early boundary reflection -> conservative XTC micro-trim (-45..+45 us)
            // Note: Both L and R slots were cut at exact SLOT_SAMPLES spacing, so peak difference directly reflects
            // real acoustic arrival asymmetry between Left and Right speaker paths to the listening mic!
            val lrDiffSamples = stR.subSamplePeak - stL.subSamplePeak
            val lrAsymUs = (lrDiffSamples * 1_000_000.0 / sampleRate).coerceIn(-250.0, 250.0)

            // Early boundary reflection pull: close reflective desk/wall (< 6 ms with strong ratio) shifts effective
            // crosstalk cancellation slightly tighter (-us); open far room shifts slightly wider (+us)
            val avgErRatio = 0.5 * (stL.earlyReflRatio + stR.earlyReflRatio)
            val avgErMs = 0.5 * (stL.earlyReflDelayMs + stR.earlyReflDelayMs)
            val boundaryTrimUs = if (avgErRatio > 0.18) {
                val closeness = ((7.5 - avgErMs) / 5.0).coerceIn(-1.0, 1.0)
                -18.0 * closeness * (avgErRatio / 0.45).coerceIn(0.2, 1.0)
            } else {
                // Open low-reflection space -> slight positive XTC aperture trim
                6.0 * (dryFactor - 0.5)
            }
            val xtcTrimUs = if (internalMonoMic) {
                // Built-in mono tablet mic is physically off-center: never inject fake Haas/ITD offset from L/R arrival delta
                boundaryTrimUs.coerceIn(-18.0, 18.0).toFloat()
            } else {
                (0.22 * lrAsymUs + boundaryTrimUs).coerceIn(-45.0, 45.0).toFloat()
            }

            // 5. Extract zero-fatigue 5-band Room Auto-EQ (140, 320, 750, 1800, 4200 Hz)
            // Normalized against the exact auto-correlation spectrum of the log chirp so 0 dB tilt error.
            // With an off-axis internal mono tablet mic, attenuate >1 kHz weighting so voice timbre stays neutral.
            val bandWeights = if (internalMonoMic) {
                doubleArrayOf(1.0, 1.0, 1.0, 0.45, 0.25)
            } else {
                null
            }
            val roomEqBands = extractRoomEqBands(
                irL = irL,
                peakL = stL.peakIndex,
                irR = irR,
                peakR = stR.peakIndex,
                irStereo = irStereo,
                peakStereo = stStereo.peakIndex,
                chirp = chirp,
                sampleRate = sampleRate,
                bandWeights = bandWeights,
            )

            // 5b. Independent L/R asymmetric Room Auto-EQ, gain trim (+/-2 dB), and micro-delay (+/-1.5 ms)
            // Strictly disabled on the off-center built-in mono tablet mic (forces symmetric EQ & 0 Haas shift).
            val asymAllowed = !internalMonoMic && avgSnrDb >= 15.0 && stL.snrDb >= 15.0 && stR.snrDb >= 15.0
            val roomEqLeft = if (asymAllowed) {
                extractRoomEqBandsSingleChannel(irL, stL.peakIndex, chirp, sampleRate)
            } else {
                roomEqBands
            }
            val roomEqRight = if (asymAllowed) {
                extractRoomEqBandsSingleChannel(irR, stR.peakIndex, chirp, sampleRate)
            } else {
                roomEqBands
            }
            val rawLrGainTrimDb = if (asymAllowed && stL.peakAbs > 1e-9 && stR.peakAbs > 1e-9) {
                val diffDb = 20.0 * log10(stR.peakAbs / stL.peakAbs)
                if (abs(diffDb) < 0.25) 0.0 else diffDb.coerceIn(-2.0, 2.0)
            } else {
                0.0
            }
            val rawLrDelayUs = if (asymAllowed) {
                val rawUs = (lrDiffSamples * 1_000_000.0 / sampleRate)
                if (abs(rawUs) < 25.0) 0.0 else rawUs.coerceIn(-1500.0, 1500.0)
            } else {
                0.0
            }

            // 6. Confidence score from real SNR & L/R consistency
            val snrScore = ((avgSnrDb - MIN_VALID_SNR_DB) / 22.0).coerceIn(0.0, 1.0)
            val lrConsistency = 1.0 - (abs(stL.drrDb - stR.drrDb) / 14.0).coerceIn(0.0, 0.45)
            val confidencePct = ((0.55 + 0.45 * snrScore) * lrConsistency * 100.0).toInt().coerceIn(50, 99)

            return AcousticMeasurementResult(
                success = true,
                recommendedRoom = recommendedRoom,
                xtcCalOffsetUs = xtcTrimUs,
                drrDb = avgDrrDb.toFloat(),
                snrDb = avgSnrDb.toFloat(),
                noiseFloorDb = noiseFloorDb,
                lrAsymmetryUs = lrAsymUs.toFloat(),
                confidencePct = confidencePct,
                roomDescription = roomDesc,
                roomEqBandsDb = roomEqBands,
                roomEqBandsLeftDb = roomEqLeft,
                roomEqBandsRightDb = roomEqRight,
                lrGainTrimDb = (kotlin.math.round(rawLrGainTrimDb * 10.0) / 10.0).toFloat(),
                lrDelayMicros = (kotlin.math.round(rawLrDelayUs * 10.0) / 10.0).toFloat(),
            )
        }

        /**
         * Computes a gentle, zero-fatigue 5-band Room Auto-EQ correction (dB) at
         * [140, 320, 750, 1800, 4200] Hz from the early-windowed room impulse responses.
         *
         * Strictly bounded to [-3.5, +3.5] dB with an anti-fatigue +1.5 dB ceiling at 4.2 kHz
         * and zero-mean normalization so overall loudness never increases.
         */
        fun extractRoomEqBands(
            irL: FloatArray,
            peakL: Int,
            irR: FloatArray,
            peakR: Int,
            irStereo: FloatArray,
            peakStereo: Int,
            chirp: FloatArray,
            sampleRate: Int = SAMPLE_RATE,
            bandWeights: DoubleArray? = null,
        ): List<Float> {
            val fftSize = 4096 // ~11.7 Hz/bin at 48 kHz -> clean resolution even at 140 Hz
            val preSamples = (sampleRate * 0.002).toInt() // 2 ms pre-peak
            val postSamples = (sampleRate * 0.045).toInt() // 45 ms early room + boundary coloration
            val winLen = (preSamples + postSamples).coerceAtMost(fftSize)

            fun bandEnergies(ir: FloatArray, peakIdx: Int): DoubleArray {
                val re = DoubleArray(fftSize)
                val im = DoubleArray(fftSize)
                val start = peakIdx - preSamples
                for (i in 0 until winLen) {
                    val src = start + i
                    val sample = if (src in ir.indices) ir[src].toDouble() else 0.0
                    // Smooth half-cosine fade-in (first 1.5 ms) and fade-out (last 10 ms)
                    val fadeIn = if (i < 72) 0.5 * (1.0 - cos(PI * i / 72.0)) else 1.0
                    val tailIdx = winLen - 1 - i
                    val fadeOut = if (tailIdx < 480) 0.5 * (1.0 - cos(PI * tailIdx / 480.0)) else 1.0
                    re[i] = sample * fadeIn * fadeOut
                }
                fftInPlace(re, im, false)

                val binHz = sampleRate.toDouble() / fftSize.toDouble()
                val energies = DoubleArray(ROOM_EQ_CENTERS_HZ.size)
                for (b in ROOM_EQ_CENTERS_HZ.indices) {
                    val fc = ROOM_EQ_CENTERS_HZ[b]
                    val kLo = max(1, ((fc * 0.72) / binHz).toInt())
                    val kHi = min(fftSize / 2 - 1, ((fc * 1.38) / binHz).toInt()).coerceAtLeast(kLo)
                    var sum = 0.0
                    for (k in kLo..kHi) {
                        sum += re[k] * re[k] + im[k] * im[k]
                    }
                    energies[b] = sum / max(1, kHi - kLo + 1)
                }
                return energies
            }

            // Reference auto-correlation of the chirp itself (delayed by 512 samples so pre-peak & post-peak
            // lobes match irL/irR/irStereo symmetrically and log-sweep -3 dB/oct tilt cancels out to 0.0 dB)
            val refPad = 512
            val delayedChirp = FloatArray(chirp.size + refPad)
            System.arraycopy(chirp, 0, delayedChirp, refPad, chirp.size)
            val autoChirp = crossCorrelateFft(delayedChirp, chirp)
            var refPeak = refPad
            var refMax = 0.0
            for (i in autoChirp.indices) {
                val a = abs(autoChirp[i].toDouble())
                if (a > refMax) {
                    refMax = a
                    refPeak = i
                }
            }
            val refE = bandEnergies(autoChirp, refPeak)
            val eL = bandEnergies(irL, peakL)
            val eR = bandEnergies(irR, peakR)
            val eS = bandEnergies(irStereo, peakStereo)

            val rawDb = DoubleArray(ROOM_EQ_CENTERS_HZ.size) { b ->
                val meas = 0.30 * eL[b] + 0.30 * eR[b] + 0.40 * eS[b]
                val ref = max(1e-18, refE[b])
                10.0 * log10((meas + 1e-18) / ref)
            }

            // Center around median response (volume-independent room tonal deviation)
            val sorted = rawDb.sorted()
            val medianDb = sorted[sorted.size / 2]

            // Gentle 0.65x inversion + zero-mean shift + strict anti-fatigue bounds
            val inverted = DoubleArray(rawDb.size) { b ->
                val dev = rawDb[b] - medianDb
                // Ignore tiny <0.35 dB noise ripples
                if (abs(dev) < 0.35) 0.0 else (-0.65 * dev).coerceIn(-4.2, 4.2)
            }
            val meanCorr = inverted.average()
            return List(inverted.size) { b ->
                val maxBoost = if (b == 4) 1.5 else 3.5 // Strict anti-fatigue ceiling at 4.2 kHz
                val weight = if (bandWeights != null && b < bandWeights.size) bandWeights[b].coerceIn(0.0, 1.0) else 1.0
                val centered = (inverted[b] - meanCorr).coerceIn(-3.5, maxBoost) * weight
                // Quantize cleanly to 0.1 dB steps
                (kotlin.math.round(centered * 10.0) / 10.0).toFloat()
            }
        }

        /**
         * Single-channel 5-band Room Auto-EQ extraction for asymmetric Left/Right acoustic correction.
         */
        fun extractRoomEqBandsSingleChannel(
            ir: FloatArray,
            peakIdx: Int,
            chirp: FloatArray,
            sampleRate: Int = SAMPLE_RATE,
        ): List<Float> = extractRoomEqBands(
            irL = ir,
            peakL = peakIdx,
            irR = ir,
            peakR = peakIdx,
            irStereo = ir,
            peakStereo = peakIdx,
            chirp = chirp,
            sampleRate = sampleRate,
        )
    }

    @SuppressLint("MissingPermission")
    suspend fun measureRoomAndSpeakers(
        context: Context,
        onProgress: (phaseLabel: String, progress01: Float, micLevel01: Float) -> Unit = { _, _, _ -> },
    ): AcousticMeasurementResult = withContext(Dispatchers.Default) {
        val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        if (!granted) {
            return@withContext AcousticMeasurementResult(
                success = false,
                errorMessage = "Autorisation microphone non accordée",
            )
        }

        val chirp = generateLogChirp()
        val playbackStereo = buildPlaybackSequence(chirp)
        val totalFrames = playbackStereo.size / 2
        val recorded = FloatArray(totalFrames + SAMPLE_RATE / 4)

        val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        var focusReq: AudioFocusRequest? = null
        if (am != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            runCatching {
                val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE)
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                            .build()
                    )
                    .build()
                focusReq = req
                am.requestAudioFocus(req)
            }
        }

        val recMinBytes = AudioRecord.getMinBufferSize(
            SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
        ).coerceAtLeast(4096)

        val audioSources = buildList {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                add(MediaRecorder.AudioSource.UNPROCESSED)
            }
            add(MediaRecorder.AudioSource.VOICE_RECOGNITION)
            add(MediaRecorder.AudioSource.MIC)
        }

        var recorder: AudioRecord? = null
        for (src in audioSources) {
            val candidate = runCatching {
                AudioRecord(
                    src,
                    SAMPLE_RATE,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    recMinBytes * 4,
                )
            }.getOrNull()
            if (candidate != null && candidate.state == AudioRecord.STATE_INITIALIZED) {
                recorder = candidate
                break
            } else {
                runCatching { candidate?.release() }
            }
        }
        if (recorder == null) {
            abandonFocus(am, focusReq)
            return@withContext AcousticMeasurementResult(
                success = false,
                errorMessage = "Impossible d’initialiser le microphone",
            )
        }

        val playMinBytes = AudioTrack.getMinBufferSize(
            SAMPLE_RATE,
            AudioFormat.CHANNEL_OUT_STEREO,
            AudioFormat.ENCODING_PCM_FLOAT,
        ).coerceAtLeast(4096)

        val track = runCatching {
            AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_FLOAT)
                        .setSampleRate(SAMPLE_RATE)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                        .build()
                )
                .setTransferMode(AudioTrack.MODE_STREAM)
                .setBufferSizeInBytes(playMinBytes * 2)
                .build()
        }.getOrNull()

        if (track == null || track.state != AudioTrack.STATE_INITIALIZED) {
            runCatching { recorder.release() }
            runCatching { track?.release() }
            abandonFocus(am, focusReq)
            return@withContext AcousticMeasurementResult(
                success = false,
                errorMessage = "Sortie audio indisponible pour la mesure",
            )
        }

        try {
            recorder.startRecording()
            track.play()

            coroutineScope {
                val recJob = async(Dispatchers.IO) {
                    val shortBuf = ShortArray(1024)
                    var writeIdx = 0
                    while (writeIdx < recorded.size) {
                        val toRead = min(shortBuf.size, recorded.size - writeIdx)
                        val got = recorder.read(shortBuf, 0, toRead)
                        if (got <= 0) break
                        var peak = 0f
                        for (i in 0 until got) {
                            val v = shortBuf[i] / 32768f
                            recorded[writeIdx + i] = v
                            val a = abs(v)
                            if (a > peak) peak = a
                        }
                        writeIdx += got
                        val p = (writeIdx.toFloat() / totalFrames.toFloat()).coerceIn(0f, 1f)
                        val phase = when {
                            writeIdx < NOISE_WINDOW_SAMPLES -> "Bruit ambiant…"
                            writeIdx < NOISE_WINDOW_SAMPLES + 2 * SLOT_SAMPLES -> "Sondage haut-parleurs G / D…"
                            writeIdx < NOISE_WINDOW_SAMPLES + 4 * SLOT_SAMPLES -> "Vérification symétrie & phase XTC…"
                            else -> "Analyse réverbération de la pièce…"
                        }
                        onProgress(phase, p, (peak * 3.5f).coerceIn(0f, 1f))
                    }
                    writeIdx
                }

                val playJob = async(Dispatchers.IO) {
                    val chunkFloats = 2048 // 1024 stereo frames
                    var pos = 0
                    while (pos < playbackStereo.size) {
                        val len = min(chunkFloats, playbackStereo.size - pos)
                        val written = track.write(playbackStereo, pos, len, AudioTrack.WRITE_BLOCKING)
                        if (written < 0) break
                        pos += written
                    }
                }

                playJob.await()
                val framesCaptured = recJob.await()
                if (framesCaptured < NOISE_WINDOW_SAMPLES + 5 * SLOT_SAMPLES) {
                    return@coroutineScope AcousticMeasurementResult(
                        success = false,
                        errorMessage = "Capture micro interrompue",
                    )
                }
                onProgress("Calcul de la réponse acoustique…", 0.98f, 0f)
                analyzeRecording(recorded, chirp, SAMPLE_RATE, internalMonoMic = true)
            }
        } catch (t: Throwable) {
            AcousticMeasurementResult(
                success = false,
                errorMessage = "Erreur pendant la mesure micro (${t.javaClass.simpleName})",
            )
        } finally {
            runCatching { recorder.stop() }
            runCatching { recorder.release() }
            runCatching { track.pause() }
            runCatching { track.flush() }
            runCatching { track.stop() }
            runCatching { track.release() }
            abandonFocus(am, focusReq)
        }
    }

    private fun abandonFocus(am: AudioManager?, req: AudioFocusRequest?) {
        if (am != null && req != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            runCatching { am.abandonAudioFocusRequest(req) }
        }
    }
}
