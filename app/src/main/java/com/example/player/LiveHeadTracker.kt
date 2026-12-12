package com.example.player

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.ImageFormat
import android.graphics.Point
import android.graphics.Rect
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CameraMetadata
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.CaptureResult
import android.hardware.camera2.TotalCaptureResult
import android.media.FaceDetector
import android.media.Image
import android.media.ImageReader
import android.os.Handler
import android.os.HandlerThread
import androidx.core.content.ContextCompat
import com.example.data.LiveHeadPose
import kotlin.math.abs

/**
 * Low-power (~6 Hz) live front-camera head tracker for dynamic XTC sweet-spot steering.
 *
 * Strictly opt-in and lifecycle-bound: closes Camera2 immediately when stopped, paused,
 * backgrounded, on headphones, or while one-shot calibration is running.
 * No frames are ever stored or transmitted.
 */
class LiveHeadTracker {

    /**
     * Pure testable EMA smoother + micro-jitter deadzone + 60 s dark-scene pose hold.
     */
    class HeadPoseSmoother(
        private var fallbackDistMeters: Float = 0.55f,
    ) {
        private var smoothedX: Float = 0f
        private var smoothedDist: Float = fallbackDistMeters
        private var publishedX: Float = 0f
        private var publishedDist: Float = fallbackDistMeters
        private var hasSeenFace: Boolean = false
        private var lastFaceSeenMs: Long = 0L

        fun updateFallbackDist(distMeters: Float) {
            fallbackDistMeters = distMeters.coerceIn(0.30f, 1.10f)
            if (!hasSeenFace) {
                smoothedDist = fallbackDistMeters
                publishedDist = fallbackDistMeters
            }
        }

        fun onFaceDetected(rawXMeters: Float, rawDistMeters: Float, nowMs: Long): LiveHeadPose {
            val clampedX = rawXMeters.coerceIn(-0.20f, 0.20f)
            val clampedD = rawDistMeters.coerceIn(0.30f, 1.10f)

            if (!hasSeenFace) {
                smoothedX = clampedX
                smoothedDist = clampedD
                publishedX = clampedX
                publishedDist = clampedD
                hasSeenFace = true
            } else {
                smoothedX += 0.28f * (clampedX - smoothedX)
                smoothedDist += 0.22f * (clampedD - smoothedDist)
                // Micro-jitter deadzone: +/- 1.5 cm lateral, +/- 2.5 cm distance
                if (abs(smoothedX - publishedX) >= 0.015f) {
                    publishedX = smoothedX
                }
                if (abs(smoothedDist - publishedDist) >= 0.025f) {
                    publishedDist = smoothedDist
                }
            }
            lastFaceSeenMs = nowMs
            return LiveHeadPose(
                active = true,
                faceDetected = true,
                xMeters = publishedX,
                distMeters = publishedDist,
                updatedAtMs = nowMs,
            )
        }

        /**
         * Called when no face is currently visible (e.g. dark movie scene).
         * Holds the last seen pose for 60 seconds, then smoothly returns to center over 20 seconds.
         */
        fun onFaceLost(nowMs: Long): LiveHeadPose {
            if (!hasSeenFace) {
                return LiveHeadPose(
                    active = true,
                    faceDetected = false,
                    xMeters = 0f,
                    distMeters = fallbackDistMeters,
                    updatedAtMs = nowMs,
                )
            }
            val elapsedMs = (nowMs - lastFaceSeenMs).coerceAtLeast(0L)
            return if (elapsedMs <= 60_000L) {
                LiveHeadPose(
                    active = true,
                    faceDetected = false,
                    xMeters = publishedX,
                    distMeters = publishedDist,
                    updatedAtMs = nowMs,
                )
            } else {
                val frac = ((elapsedMs - 60_000L) / 20_000f).coerceIn(0f, 1f)
                val x = publishedX * (1f - frac)
                val d = publishedDist + (fallbackDistMeters - publishedDist) * frac
                if (frac >= 1f) {
                    hasSeenFace = false
                    publishedX = 0f
                    publishedDist = fallbackDistMeters
                    smoothedX = 0f
                    smoothedDist = fallbackDistMeters
                }
                LiveHeadPose(
                    active = true,
                    faceDetected = false,
                    xMeters = x,
                    distMeters = d,
                    updatedAtMs = nowMs,
                )
            }
        }

        fun reset() {
            hasSeenFace = false
            smoothedX = 0f
            smoothedDist = fallbackDistMeters
            publishedX = 0f
            publishedDist = fallbackDistMeters
            lastFaceSeenMs = 0L
        }
    }

    private val lock = Any()
    private var running = false
    private var bgThread: HandlerThread? = null
    private var bgHandler: Handler? = null
    private var imageReader: ImageReader? = null
    private var cameraDevice: CameraDevice? = null
    private var captureSession: CameraCaptureSession? = null
    private val smoother = HeadPoseSmoother()

    @Volatile
    private var landscapeFlag: Boolean = true

    fun updateOrientationAndFallback(isLandscape: Boolean, fallbackDistMeters: Float) {
        landscapeFlag = isLandscape
        smoother.updateFallbackDist(fallbackDistMeters)
    }

    @SuppressLint("MissingPermission")
    fun start(
        context: Context,
        isLandscape: Boolean,
        fallbackDistMeters: Float,
        onPose: (LiveHeadPose) -> Unit,
    ): Boolean {
        synchronized(lock) {
            if (running) {
                updateOrientationAndFallback(isLandscape, fallbackDistMeters)
                return true
            }
            val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED
            if (!granted) return false

            val cameraManager = context.getSystemService(Context.CAMERA_SERVICE) as? CameraManager ?: return false
            val frontId = runCatching {
                cameraManager.cameraIdList.firstOrNull { id ->
                    cameraManager.getCameraCharacteristics(id)
                        .get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_FRONT
                }
            }.getOrNull() ?: return false

            val chars = runCatching { cameraManager.getCameraCharacteristics(frontId) }.getOrNull() ?: return false
            val activeRect: Rect = chars.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE)
                ?: Rect(0, 0, 1280, 960)
            val focalMm = chars.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.firstOrNull()
            val physicalSize = chars.get(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE)
            val sensorOrientation = chars.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 270

            val hwIntrinsics = FrontCameraDistanceMeasurer.computeOpticalIntrinsics(
                focalLengthMm = focalMm,
                sensorWidthMm = physicalSize?.width,
                activeWidthPx = activeRect.width(),
                activeHeightPx = activeRect.height(),
                sensorOrientationDeg = sensorOrientation,
            )

            val readerW = 320
            val readerH = 240
            val swIntrinsics = FrontCameraDistanceMeasurer.computeOpticalIntrinsics(
                focalLengthMm = focalMm,
                sensorWidthMm = physicalSize?.width,
                activeWidthPx = readerW,
                activeHeightPx = readerH,
                sensorOrientationDeg = sensorOrientation,
            )

            val modes = chars.get(CameraCharacteristics.STATISTICS_INFO_AVAILABLE_FACE_DETECT_MODES) ?: IntArray(0)
            val faceMode = when {
                modes.contains(CameraMetadata.STATISTICS_FACE_DETECT_MODE_FULL) ->
                    CameraMetadata.STATISTICS_FACE_DETECT_MODE_FULL
                modes.contains(CameraMetadata.STATISTICS_FACE_DETECT_MODE_SIMPLE) ->
                    CameraMetadata.STATISTICS_FACE_DETECT_MODE_SIMPLE
                else -> CameraMetadata.STATISTICS_FACE_DETECT_MODE_OFF
            }

            landscapeFlag = isLandscape
            smoother.reset()
            smoother.updateFallbackDist(fallbackDistMeters)

            val thread = HandlerThread("AuraLiveHeadTrack").apply { start() }
            val handler = Handler(thread.looper)
            val reader = ImageReader.newInstance(readerW, readerH, ImageFormat.YUV_420_888, 2)

            bgThread = thread
            bgHandler = handler
            imageReader = reader
            running = true

            var lastProcessMs = 0L
            var lastHwFaceMs = 0L

            reader.setOnImageAvailableListener({ r ->
                val img = runCatching { r.acquireLatestImage() }.getOrNull() ?: return@setOnImageAvailableListener
                try {
                    val now = System.currentTimeMillis()
                    // Software fallback only if hardware face detector hasn't seen a face in > 600 ms
                    if (running && now - lastHwFaceMs > 600L && now - lastProcessMs >= 220L) {
                        lastProcessMs = now
                        val est = detectSoftwareFace(img, swIntrinsics, landscapeFlag)
                        val pose = if (est != null) {
                            smoother.onFaceDetected(est.headOffsetMeters.toFloat(), est.distMeters.toFloat(), now)
                        } else {
                            smoother.onFaceLost(now)
                        }
                        onPose(pose)
                    }
                } finally {
                    runCatching { img.close() }
                }
            }, handler)

            val stateCb = object : CameraDevice.StateCallback() {
                override fun onOpened(camera: CameraDevice) {
                    synchronized(lock) {
                        if (!running) {
                            runCatching { camera.close() }
                            return
                        }
                        cameraDevice = camera
                    }
                    runCatching {
                        val reqBuilder = camera.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
                            addTarget(reader.surface)
                            if (faceMode != CameraMetadata.STATISTICS_FACE_DETECT_MODE_OFF) {
                                set(CaptureRequest.STATISTICS_FACE_DETECT_MODE, faceMode)
                            }
                            set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_VIDEO)
                            set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON)
                        }
                        @Suppress("DEPRECATION")
                        camera.createCaptureSession(
                            listOf(reader.surface),
                            object : CameraCaptureSession.StateCallback() {
                                override fun onConfigured(session: CameraCaptureSession) {
                                    synchronized(lock) {
                                        if (!running) {
                                            runCatching { session.close() }
                                            return
                                        }
                                        captureSession = session
                                    }
                                    runCatching {
                                        session.setRepeatingRequest(
                                            reqBuilder.build(),
                                            object : CameraCaptureSession.CaptureCallback() {
                                                override fun onCaptureCompleted(
                                                    s: CameraCaptureSession,
                                                    request: CaptureRequest,
                                                    result: TotalCaptureResult,
                                                ) {
                                                    if (!running) return
                                                    val now = System.currentTimeMillis()
                                                    if (now - lastProcessMs < 155L) return // ~6 Hz throttle
                                                    lastProcessMs = now

                                                    val faces = result.get(CaptureResult.STATISTICS_FACES)
                                                    val primary = faces?.maxByOrNull { f ->
                                                        f.bounds.width().toLong() * f.bounds.height().toLong()
                                                    }
                                                    if (primary != null) {
                                                        val b = primary.bounds
                                                        val lEye: Point? = primary.leftEyePosition
                                                        val rEye: Point? = primary.rightEyePosition
                                                        val est = FrontCameraDistanceMeasurer.computeGeometryFromFace(
                                                            intrinsics = hwIntrinsics,
                                                            leftEyeX = lEye?.x?.toFloat(),
                                                            leftEyeY = lEye?.y?.toFloat(),
                                                            rightEyeX = rEye?.x?.toFloat(),
                                                            rightEyeY = rEye?.y?.toFloat(),
                                                            boundsLeft = b.left.toFloat(),
                                                            boundsTop = b.top.toFloat(),
                                                            boundsRight = b.right.toFloat(),
                                                            boundsBottom = b.bottom.toFloat(),
                                                            isLandscape = landscapeFlag,
                                                        )
                                                        if (est != null) {
                                                            lastHwFaceMs = now
                                                            onPose(
                                                                smoother.onFaceDetected(
                                                                    est.headOffsetMeters.toFloat(),
                                                                    est.distMeters.toFloat(),
                                                                    now,
                                                                )
                                                            )
                                                            return
                                                        }
                                                    }
                                                    onPose(smoother.onFaceLost(now))
                                                }
                                            },
                                            handler,
                                        )
                                    }
                                }

                                override fun onConfigureFailed(session: CameraCaptureSession) {
                                    stop()
                                }
                            },
                            handler,
                        )
                    }.onFailure {
                        stop()
                    }
                }

                override fun onDisconnected(camera: CameraDevice) {
                    runCatching { camera.close() }
                    stop()
                }

                override fun onError(camera: CameraDevice, error: Int) {
                    runCatching { camera.close() }
                    stop()
                }
            }

            return runCatching {
                cameraManager.openCamera(frontId, stateCb, handler)
                true
            }.getOrElse {
                stop()
                false
            }
        }
    }

    fun stop() {
        synchronized(lock) {
            running = false
            runCatching { captureSession?.stopRepeating() }
            runCatching { captureSession?.close() }
            captureSession = null
            runCatching { cameraDevice?.close() }
            cameraDevice = null
            runCatching { imageReader?.close() }
            imageReader = null
            runCatching { bgThread?.quitSafely() }
            bgThread = null
            bgHandler = null
            smoother.reset()
        }
    }

    private fun detectSoftwareFace(
        image: Image,
        intrinsics: FrontCameraDistanceMeasurer.OpticalIntrinsics,
        isLandscape: Boolean,
    ): FrontCameraDistanceMeasurer.FaceGeometryEstimate? {
        val w = image.width
        val h = image.height
        val evenW = w and 0xFFFE
        if (evenW < 64 || h < 64) return null
        val yPlane = image.planes.firstOrNull() ?: return null
        val yBuf = yPlane.buffer
        val rowStride = yPlane.rowStride
        val pixStride = yPlane.pixelStride

        val pixels = IntArray(evenW * h)
        for (row in 0 until h) {
            val rowOff = row * rowStride
            val dstOff = row * evenW
            for (col in 0 until evenW) {
                val idx = rowOff + col * pixStride
                val y = if (idx < yBuf.limit()) (yBuf.get(idx).toInt() and 0xFF) else 0
                pixels[dstOff + col] = (0xFF shl 24) or (y shl 16) or (y shl 8) or y
            }
        }
        val bmp = Bitmap.createBitmap(evenW, h, Bitmap.Config.RGB_565)
        try {
            bmp.setPixels(pixels, 0, evenW, 0, 0, evenW, h)
            val detector = FaceDetector(evenW, h, 1)
            val faces = arrayOfNulls<FaceDetector.Face>(1)
            val count = detector.findFaces(bmp, faces)
            val face = if (count > 0) faces[0] else null
            if (face == null || face.confidence() < 0.35f) return null
            val mid = android.graphics.PointF()
            face.getMidPoint(mid)
            val eyeDist = face.eyesDistance()
            if (eyeDist < 8f) return null
            val halfEye = eyeDist * 0.5f
            return FrontCameraDistanceMeasurer.computeGeometryFromFace(
                intrinsics = intrinsics,
                leftEyeX = mid.x - halfEye,
                leftEyeY = mid.y,
                rightEyeX = mid.x + halfEye,
                rightEyeY = mid.y,
                boundsLeft = mid.x - eyeDist * 1.15f,
                boundsTop = mid.y - eyeDist * 1.15f,
                boundsRight = mid.x + eyeDist * 1.15f,
                boundsBottom = mid.y + eyeDist * 1.15f,
                isLandscape = isLandscape,
            )
        } finally {
            bmp.recycle()
        }
    }
}
