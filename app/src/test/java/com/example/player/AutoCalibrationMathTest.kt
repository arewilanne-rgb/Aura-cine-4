package com.example.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.exp
import kotlin.random.Random

class AutoCalibrationMathTest {

    @Test
    fun cameraPinholeGeometryComputesAccurateDistanceAndLateralOffsetFromEyes() {
        // Typical 4:3 front camera: focal = 2.6 mm, sensorWidth = 3.6 mm, activeWidth = 1280 px
        // focalPx = (2.6 / 3.6) * 1280 = 924.44 px
        val intrinsics = FrontCameraDistanceMeasurer.computeOpticalIntrinsics(
            focalLengthMm = 2.6f,
            sensorWidthMm = 3.6f,
            activeWidthPx = 1280,
            activeHeightPx = 960,
            sensorOrientationDeg = 0,
        )
        assertEquals(924.44, intrinsics.focalPx, 0.5)

        // Viewer at 0.60 m -> expected eye span = 0.063 * 924.44 / 0.60 = 97.07 px
        // Shifted right of sensor center by +60 px -> mirrored front camera offset = -(60/924.44)*0.60 = -0.039 m
        val cx = 640f + 60f
        val halfEye = 97.07f * 0.5f
        val est = FrontCameraDistanceMeasurer.computeGeometryFromFace(
            intrinsics = intrinsics,
            leftEyeX = cx - halfEye,
            leftEyeY = 480f,
            rightEyeX = cx + halfEye,
            rightEyeY = 480f,
            boundsLeft = cx - 110f,
            boundsTop = 360f,
            boundsRight = cx + 110f,
            boundsBottom = 600f,
            isLandscape = true,
        )
        assertNotNull("Expected valid eye-based geometry estimate", est)
        assertTrue("Expected eye landmarks to be used", est!!.usedEyeLandmarks)
        assertEquals(0.60, est.distMeters, 0.015)
        assertEquals(-0.039, est.headOffsetMeters, 0.006)
    }

    @Test
    fun cameraGeometryFallsBackToFaceBoundsAndMedianFiltersOutliers() {
        val intrinsics = FrontCameraDistanceMeasurer.computeOpticalIntrinsics(
            focalLengthMm = null, // fallback 72 deg FOV
            sensorWidthMm = null,
            activeWidthPx = 1000,
            activeHeightPx = 750,
            sensorOrientationDeg = 270,
        )
        assertTrue("Fallback focalPx must be positive", intrinsics.focalPx > 400.0)

        val faceWidthPx = (0.148 * intrinsics.focalPx / 0.50).toFloat()
        val est = FrontCameraDistanceMeasurer.computeGeometryFromFace(
            intrinsics = intrinsics,
            leftEyeX = null,
            leftEyeY = null,
            rightEyeX = null,
            rightEyeY = null,
            boundsLeft = 500f - faceWidthPx * 0.5f,
            boundsTop = 375f - faceWidthPx * 0.5f,
            boundsRight = 500f + faceWidthPx * 0.5f,
            boundsBottom = 375f + faceWidthPx * 0.5f,
            isLandscape = false,
        )
        assertNotNull("Expected valid bounding-box fallback estimate", est)
        assertFalse("Expected bounds fallback without eyes", est!!.usedEyeLandmarks)
        assertEquals(0.50, est.distMeters, 0.02)

        assertEquals(0.58, FrontCameraDistanceMeasurer.median(listOf(0.32, 0.58, 0.57, 0.99, 0.59)), 1e-6)
        assertEquals(0.55, FrontCameraDistanceMeasurer.median(listOf(0.40, 0.50, 0.60, 0.90)), 1e-6)
    }

    private fun synthesizeRoomRecording(
        chirp: FloatArray,
        sampleRate: Int = AcousticRoomCalibrator.SAMPLE_RATE,
        directDelayL: Int = 240,
        directDelayR: Int = 240,
        reverbGain: Double = 0.015,
        reverbDecayMs: Double = 45.0,
        noiseAmp: Double = 0.001,
        signalGain: Double = 0.45,
        seed: Int = 42,
    ): FloatArray {
        val total = AcousticRoomCalibrator.NOISE_WINDOW_SAMPLES + 5 * AcousticRoomCalibrator.SLOT_SAMPLES + 4096
        val rec = FloatArray(total)
        val rng = Random(seed)

        // Ambient noise across full recording
        for (i in rec.indices) {
            rec[i] = ((rng.nextDouble() * 2.0 - 1.0) * noiseAmp).toFloat()
        }

        // Build deterministic synthetic Room Impulse Responses for L and R
        val irLen = (sampleRate * 0.16).toInt()
        fun buildIr(directDelay: Int, chSeed: Int): FloatArray {
            val ir = FloatArray(irLen)
            ir[directDelay] = signalGain.toFloat()
            if (reverbGain > 0.0) {
                val rRng = Random(chSeed)
                val startTail = directDelay + (sampleRate * 0.010).toInt()
                val tauSamples = sampleRate * (reverbDecayMs / 1000.0)
                // Sparse dense cluster of late reflections every ~0.35 ms (realistic diffuse tail)
                var idx = startTail
                while (idx < irLen) {
                    val env = exp(-(idx - startTail) / tauSamples)
                    val sign = if (rRng.nextBoolean()) 1.0 else -1.0
                    ir[idx] += (sign * reverbGain * env).toFloat()
                    idx += 12 + rRng.nextInt(16)
                }
            }
            return ir
        }

        val irL = buildIr(directDelayL, seed + 101)
        val irR = buildIr(directDelayR, seed + 202)

        fun convolveInto(slotIdx: Int, irA: FloatArray, irB: FloatArray?) {
            val slotStart = AcousticRoomCalibrator.NOISE_WINDOW_SAMPLES + slotIdx * AcousticRoomCalibrator.SLOT_SAMPLES
            // Fast sparse convolution (non-zero taps only)
            val taps = ArrayList<Pair<Int, Float>>()
            for (k in irA.indices) {
                val v = irA[k] + (irB?.get(k) ?: 0f)
                if (abs(v) > 1e-6f) taps.add(k to v)
            }
            for ((delay, gain) in taps) {
                val base = slotStart + delay
                for (n in chirp.indices) {
                    val dst = base + n
                    if (dst < rec.size) {
                        rec[dst] += chirp[n] * gain
                    }
                }
            }
        }

        convolveInto(0, irL, null) // L1
        convolveInto(1, irR, null) // R1
        convolveInto(2, irL, null) // L2
        convolveInto(3, irR, null) // R2
        convolveInto(4, irL, irR)  // Stereo L+R
        return rec
    }

    @Test
    fun acousticAnalyzerDistinguishesDryVsReverberantRoomAndRejectsLowSnr() {
        val chirp = AcousticRoomCalibrator.generateLogChirp()

        // 1. Dry / damped room -> high DRR, higher recommendedRoom
        val dryRec = synthesizeRoomRecording(
            chirp = chirp,
            reverbGain = 0.008,
            reverbDecayMs = 28.0,
            noiseAmp = 0.0008,
        )
        val dryRes = AcousticRoomCalibrator.analyzeRecording(dryRec, chirp)
        assertTrue("Dry room must succeed (err=${dryRes.errorMessage})", dryRes.success)
        assertTrue("Dry room must measure high DRR (got ${dryRes.drrDb} dB)", dryRes.drrDb >= 13.0f)
        assertTrue("Dry room must recommend open room >= 0.56 (got ${dryRes.recommendedRoom})", dryRes.recommendedRoom >= 0.56f)
        assertTrue("Dry room confidence must be high (got ${dryRes.confidencePct}%)", dryRes.confidencePct >= 75)

        // 2. Reverberant / echoey room -> low DRR, lower recommendedRoom
        val wetRec = synthesizeRoomRecording(
            chirp = chirp,
            reverbGain = 0.14,
            reverbDecayMs = 110.0,
            noiseAmp = 0.0008,
        )
        val wetRes = AcousticRoomCalibrator.analyzeRecording(wetRec, chirp)
        assertTrue("Reverberant room must succeed (err=${wetRes.errorMessage})", wetRes.success)
        assertTrue("Reverberant room must have lower DRR than dry room (wet=${wetRes.drrDb}, dry=${dryRes.drrDb})", wetRes.drrDb < dryRes.drrDb - 6.0f)
        assertTrue(
            "Reverberant room must recommend significantly lower Aura room than dry room (wet=${wetRes.recommendedRoom}, dry=${dryRes.recommendedRoom})",
            wetRes.recommendedRoom < dryRes.recommendedRoom - 0.15f,
        )

        // 3. Muted / noise-only recording -> strictly rejected by SNR guard
        val noiseOnly = synthesizeRoomRecording(
            chirp = chirp,
            signalGain = 0.0,
            reverbGain = 0.0,
            noiseAmp = 0.04,
        )
        val noiseRes = AcousticRoomCalibrator.analyzeRecording(noiseOnly, chirp)
        assertFalse("Muted noise-only capture must be rejected by SNR guard", noiseRes.success)
        assertNotNull("Rejected capture must return a clear user-facing error message", noiseRes.errorMessage)
    }

    @Test
    fun acousticAnalyzerDetectsLrArrivalAsymmetryIntoXtcTrimAndSuggestsSmartHrtf() {
        val chirp = AcousticRoomCalibrator.generateLogChirp()

        val symRec = synthesizeRoomRecording(chirp = chirp, directDelayL = 240, directDelayR = 240, reverbGain = 0.01)
        val asymRec = synthesizeRoomRecording(chirp = chirp, directDelayL = 240, directDelayR = 243, reverbGain = 0.01)

        val symRes = AcousticRoomCalibrator.analyzeRecording(symRec, chirp)
        val asymRes = AcousticRoomCalibrator.analyzeRecording(asymRec, chirp)
        assertTrue("Symmetric measurement must succeed", symRes.success)
        assertTrue("Asymmetric measurement must succeed", asymRes.success)
        assertTrue(
            "3-sample R delay (~62.5 us) must be detected in lrAsymmetryUs (sym=${symRes.lrAsymmetryUs}, asym=${asymRes.lrAsymmetryUs})",
            asymRes.lrAsymmetryUs > 45f && abs(symRes.lrAsymmetryUs) < 5f,
        )
        assertTrue(
            "Positive L/R asymmetry must shift xtcCalOffsetUs upward (sym=${symRes.xtcCalOffsetUs}, asym=${asymRes.xtcCalOffsetUs})",
            asymRes.xtcCalOffsetUs > symRes.xtcCalOffsetUs + 8f,
        )

        // Smart HRTF auto-suggestion across hardware + viewing distance
        assertEquals(
            1,
            AcousticRoomCalibrator.suggestHrtfProfile(AcousticRoomCalibrator.OutputKind.WIRED_HEADPHONES, 0.55f, cinemaMode = true),
        )
        assertEquals(
            2,
            AcousticRoomCalibrator.suggestHrtfProfile(AcousticRoomCalibrator.OutputKind.BLUETOOTH_HEADPHONES, 0.55f, cinemaMode = false),
        )
        assertEquals(
            0,
            AcousticRoomCalibrator.suggestHrtfProfile(AcousticRoomCalibrator.OutputKind.WIRED_HEADPHONES, 0.42f, cinemaMode = false),
        )
    }

    @Test
    fun roomEqExtractorReturnsNearFlatOnFlatRoomCuts320HzPeakAndCaps4k2Treble() {
        val chirp = AcousticRoomCalibrator.generateLogChirp()

        // 1. Flat dry room -> extracted 5-band EQ stays near 0 dB (|db| <= 0.45 dB)
        val flatRec = synthesizeRoomRecording(chirp = chirp, reverbGain = 0.0, noiseAmp = 0.0005)
        val flatRes = AcousticRoomCalibrator.analyzeRecording(flatRec, chirp)
        assertTrue("Flat room capture must succeed", flatRes.success)
        assertEquals(5, flatRes.roomEqBandsDb.size)
        for ((idx, db) in flatRes.roomEqBandsDb.withIndex()) {
            assertTrue("Flat room band $idx should stay near 0 dB (got $db)", abs(db) <= 0.45f)
        }

        // 2. Synthetic +6 dB 320 Hz desk resonance -> band 1 (320 Hz) must receive a clean cut in [-3.5, -1.2] dB
        val bqPeak = com.example.player.dsp.MonoBiquad().apply {
            setPeaking(AcousticRoomCalibrator.SAMPLE_RATE.toDouble(), 320.0, 1.15, 6.0)
        }
        val resonantRec = flatRec.copyOf()
        for (i in resonantRec.indices) {
            resonantRec[i] = bqPeak.process(resonantRec[i].toDouble()).toFloat()
        }
        val resPeak = AcousticRoomCalibrator.analyzeRecording(resonantRec, chirp)
        assertTrue("Resonant room capture must succeed", resPeak.success)
        assertTrue(
            "320 Hz desk resonance must produce a cut at band 1 (got ${resPeak.roomEqBandsDb})",
            resPeak.roomEqBandsDb[1] in -3.5f..-1.2f,
        )
        for ((idx, db) in resPeak.roomEqBandsDb.withIndex()) {
            val maxAllowed = if (idx == 4) 1.5f else 3.5f
            assertTrue("Band $idx must respect anti-fatigue bounds [-3.5, $maxAllowed] (got $db)", db in -3.5f..maxAllowed)
        }

        // 3. Severe -9 dB dip at 4.2 kHz -> band 4 must NEVER exceed +1.5 dB anti-fatigue cap
        val bqDip = com.example.player.dsp.MonoBiquad().apply {
            setPeaking(AcousticRoomCalibrator.SAMPLE_RATE.toDouble(), 4200.0, 1.15, -9.0)
        }
        val dullRec = flatRec.copyOf()
        for (i in dullRec.indices) {
            dullRec[i] = bqDip.process(dullRec[i].toDouble()).toFloat()
        }
        val resDip = AcousticRoomCalibrator.analyzeRecording(dullRec, chirp)
        assertTrue("4.2 kHz dip capture must succeed", resDip.success)
        assertTrue(
            "4.2 kHz band must strictly honor +1.5 dB anti-fatigue cap (got ${resDip.roomEqBandsDb[4]})",
            resDip.roomEqBandsDb[4] <= 1.501f && resDip.roomEqBandsDb[4] >= 0.4f,
        )
    }

    @Test
    fun internalMonoMicEnforcesSymmetricLowMidEqAndZeroHaasTrim() {
        val chirp = AcousticRoomCalibrator.generateLogChirp()
        val asymRec = synthesizeRoomRecording(chirp = chirp, directDelayL = 240, directDelayR = 244, reverbGain = 0.01)
        val bqDip = com.example.player.dsp.MonoBiquad().apply {
            setPeaking(AcousticRoomCalibrator.SAMPLE_RATE.toDouble(), 4200.0, 1.15, -9.0)
        }
        val filtered = asymRec.copyOf()
        for (i in filtered.indices) {
            filtered[i] = bqDip.process(filtered[i].toDouble()).toFloat()
        }

        val monoRes = AcousticRoomCalibrator.analyzeRecording(filtered, chirp, internalMonoMic = true)
        val refRes = AcousticRoomCalibrator.analyzeRecording(filtered, chirp, internalMonoMic = false)

        assertTrue("Internal mono mic calibration must succeed", monoRes.success)
        assertEquals("Internal mono mic must never apply L/R gain trim", 0f, monoRes.lrGainTrimDb, 1e-4f)
        assertEquals("Internal mono mic must never apply L/R Haas delay", 0f, monoRes.lrDelayMicros, 1e-4f)
        assertEquals("Internal mono mic must enforce symmetric L/R EQ", monoRes.roomEqBandsDb, monoRes.roomEqBandsLeftDb)
        assertEquals("Internal mono mic must enforce symmetric L/R EQ", monoRes.roomEqBandsDb, monoRes.roomEqBandsRightDb)
        assertTrue(
            "Internal mono mic must keep XTC trim strictly within [-18, +18] us (got ${monoRes.xtcCalOffsetUs})",
            monoRes.xtcCalOffsetUs in -18f..18f,
        )
        assertTrue(
            "Internal mono mic must attenuate 4.2 kHz boost vs full-band mode (mono=${monoRes.roomEqBandsDb[4]}, ref=${refRes.roomEqBandsDb[4]})",
            abs(monoRes.roomEqBandsDb[4]) < abs(refRes.roomEqBandsDb[4]) * 0.5f,
        )
    }

    @Test
    fun liveHeadPoseSmootherEnforcesDeadzoneEmaAndDarkSceneHold() {
        val smoother = LiveHeadTracker.HeadPoseSmoother(fallbackDistMeters = 0.55f)

        // Seed initial centered face pose
        val pInit = smoother.onFaceDetected(rawXMeters = 0.0f, rawDistMeters = 0.55f, nowMs = 500L)
        assertTrue(pInit.active)
        assertTrue(pInit.faceDetected)
        assertEquals(0.0f, pInit.xMeters, 1e-4f)
        assertEquals(0.55f, pInit.distMeters, 1e-4f)

        // 1. Sub-deadzone micro-jitter (<= 1.5 cm lateral, <= 2.5 cm distance) must NOT move smoothed pose
        val pJitter = smoother.onFaceDetected(rawXMeters = 0.011f, rawDistMeters = 0.568f, nowMs = 1_000L)
        assertTrue(pJitter.active)
        assertTrue(pJitter.faceDetected)
        assertEquals(0.0f, pJitter.xMeters, 1e-4f)
        assertEquals(0.55f, pJitter.distMeters, 1e-4f)

        // 2. Real lateral lean (+12 cm) and closer distance (0.44 m) converges smoothly over several ticks
        var pMove = pJitter
        for (k in 1..14) {
            pMove = smoother.onFaceDetected(rawXMeters = 0.12f, rawDistMeters = 0.44f, nowMs = 1_000L + k * 160L)
        }
        assertTrue("Expected lateral pose to converge near +0.12 m (got ${pMove.xMeters})", pMove.xMeters > 0.10f)
        assertTrue("Expected distance pose to converge near 0.44 m (got ${pMove.distMeters})", pMove.distMeters < 0.47f)

        // 3. Dark-scene loss of face: holds last pose for up to 60 s without snapping
        val lastDetMs = 1_000L + 14 * 160L
        val pHold = smoother.onFaceLost(nowMs = lastDetMs + 30_000L)
        assertTrue("Must remain active during 60 s hold", pHold.active)
        assertFalse("Must flag faceDetected=false during dark-scene hold", pHold.faceDetected)
        assertEquals("Held lateral offset must not jump during 60 s hold", pMove.xMeters, pHold.xMeters, 1e-4f)

        // 4. After 60 s hold + 20 s return ramp (85 s total), gently returns to center
        val pReturned = smoother.onFaceLost(nowMs = lastDetMs + 85_000L)
        assertEquals(0.0f, pReturned.xMeters, 0.01f)
        assertEquals(0.55f, pReturned.distMeters, 0.01f)
    }
}
