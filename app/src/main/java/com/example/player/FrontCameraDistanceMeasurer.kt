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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.coroutines.resume
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.tan

/**
 * Real front-camera viewing distance & lateral head-offset measurer using Android Camera2.
 *
 * Uses optical camera intrinsics (focal length in mm, physical sensor size in mm, active pixel array)
 * combined with hardware face/eye detection (with software android.media.FaceDetector fallback)
 * to compute physical viewer distance in meters (0.30..1.10 m) and lateral head offset (-0.20..+0.20 m).
 *
 * Strictly ephemeral: no frames are saved or transmitted, and the camera is closed immediately after measurement.
 */
class FrontCameraDistanceMeasurer {

    data class CameraDistanceResult(
        val success: Boolean,
        val distMeters: Float = 0.55f,
        val headOffsetMeters: Float = 0f,
        val sampleCount: Int = 0,
        val usedEyeLandmarks: Boolean = false,
        val errorMessage: String? = null,
    )

    data class OpticalIntrinsics(
        val focalPx: Double,
        val activeWidthPx: Int,
        val activeHeightPx: Int,
        val sensorOrientationDeg: Int,
    )

    data class FaceGeometryEstimate(
        val distMeters: Double,
        val headOffsetMeters: Double,
        val usedEyeLandmarks: Boolean,
    )

    companion object {
        private const val ADULT_IPD_METERS = 0.063 // Mean adult inter-pupillary distance (63 mm)
        private const val ADULT_FACE_WIDTH_METERS = 0.148 // Mean adult bizygomatic face width (148 mm)
        private const val MIN_DIST_M = 0.30
        private const val MAX_DIST_M = 1.10
        private const val MAX_HEAD_OFFSET_M = 0.20

        /**
         * Computes focal length in pixels from Camera2 physical intrinsics.
         * Falls back to a standard 72° horizontal FOV front camera if physical dimensions are unavailable.
         */
        fun computeOpticalIntrinsics(
            focalLengthMm: Float?,
            sensorWidthMm: Float?,
            activeWidthPx: Int,
            activeHeightPx: Int,
            sensorOrientationDeg: Int,
        ): OpticalIntrinsics {
            val wPx = max(1, activeWidthPx)
            val hPx = max(1, activeHeightPx)
            val focalPx = if (
                focalLengthMm != null && focalLengthMm > 0.5f &&
                sensorWidthMm != null && sensorWidthMm > 0.5f
            ) {
                (focalLengthMm.toDouble() / sensorWidthMm.toDouble()) * wPx.toDouble()
            } else {
                // Typical tablet/phone front camera ~72 deg horizontal FOV
                wPx.toDouble() / (2.0 * tan(Math.toRadians(36.0)))
            }
            return OpticalIntrinsics(
                focalPx = focalPx,
                activeWidthPx = wPx,
                activeHeightPx = hPx,
                sensorOrientationDeg = sensorOrientationDeg,
            )
        }

        /**
         * Pure pinhole-camera geometry calculation from eye positions (preferred) or face bounds.
         * Tested directly by JVM unit tests without requiring Android camera hardware.
         */
        fun computeGeometryFromFace(
            intrinsics: OpticalIntrinsics,
            leftEyeX: Float?,
            leftEyeY: Float?,
            rightEyeX: Float?,
            rightEyeY: Float?,
            boundsLeft: Float,
            boundsTop: Float,
            boundsRight: Float,
            boundsBottom: Float,
            isLandscape: Boolean,
        ): FaceGeometryEstimate? {
            val hasEyes = leftEyeX != null && leftEyeY != null && rightEyeX != null && rightEyeY != null
            val eyeSpanPx = if (hasEyes) {
                hypot((rightEyeX - leftEyeX).toDouble(), (rightEyeY - leftEyeY).toDouble())
            } else {
                0.0
            }

            val boxW = abs(boundsRight - boundsLeft).toDouble()
            val boxH = abs(boundsBottom - boundsTop).toDouble()
            if (eyeSpanPx < 8.0 && max(boxW, boxH) < 20.0) return null

            val usedEyes = hasEyes && eyeSpanPx >= 8.0
            val rawDist = if (usedEyes) {
                (ADULT_IPD_METERS * intrinsics.focalPx) / eyeSpanPx
            } else {
                // Sensor coordinates may be rotated 90/270 deg relative to screen; take shorter face axis as width
                val faceWidthPx = minOf(boxW, boxH).coerceAtLeast(max(boxW, boxH) * 0.78)
                (ADULT_FACE_WIDTH_METERS * intrinsics.focalPx) / faceWidthPx
            }
            if (!rawDist.isFinite() || rawDist < 0.15 || rawDist > 2.5) return null
            val distMeters = rawDist.coerceIn(MIN_DIST_M, MAX_DIST_M)

            // Compute lateral head offset relative to optical axis (viewer's horizontal screen axis)
            val centerX = if (usedEyes) 0.5 * (leftEyeX + rightEyeX) else 0.5 * (boundsLeft + boundsRight)
            val centerY = if (usedEyes) 0.5 * (leftEyeY + rightEyeY) else 0.5 * (boundsTop + boundsBottom)

            val sensorHorizontalAligned = (intrinsics.sensorOrientationDeg % 180 == 0) == isLandscape
            val offsetPx = if (sensorHorizontalAligned) {
                centerX - 0.5 * intrinsics.activeWidthPx
            } else {
                centerY - 0.5 * intrinsics.activeHeightPx
            }
            // Front camera image is mirrored relative to viewer facing the screen
            val lateralMeters = (-(offsetPx / intrinsics.focalPx) * distMeters)
                .coerceIn(-MAX_HEAD_OFFSET_M, MAX_HEAD_OFFSET_M)

            return FaceGeometryEstimate(
                distMeters = distMeters,
                headOffsetMeters = lateralMeters,
                usedEyeLandmarks = usedEyes,
            )
        }

        fun median(values: List<Double>): Double {
            if (values.isEmpty()) return 0.0
            val sorted = values.sorted()
            val mid = sorted.size / 2
            return if (sorted.size % 2 == 0) {
                0.5 * (sorted[mid - 1] + sorted[mid])
            } else {
                sorted[mid]
            }
        }
    }

    @SuppressLint("MissingPermission")
    suspend fun measure(
        context: Context,
        isLandscape: Boolean,
        durationMs: Long = 2200L,
        onLiveEstimate: (distMeters: Float, sampleCount: Int) -> Unit = { _, _ -> },
    ): CameraDistanceResult = withContext(Dispatchers.Default) {
        val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
            PackageManager.PERMISSION_GRANTED
        if (!granted) {
            return@withContext CameraDistanceResult(
                success = false,
                errorMessage = "Autorisation caméra non accordée",
            )
        }

        val cameraManager = context.getSystemService(Context.CAMERA_SERVICE) as? CameraManager
            ?: return@withContext CameraDistanceResult(
                success = false,
                errorMessage = "Caméra frontale indisponible sur cet appareil",
            )

        val frontCameraId = runCatching {
            cameraManager.cameraIdList.firstOrNull { id ->
                cameraManager.getCameraCharacteristics(id)
                    .get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_FRONT
            }
        }.getOrNull() ?: return@withContext CameraDistanceResult(
            success = false,
            errorMessage = "Aucune caméra frontale détectée",
        )

        val chars = runCatching { cameraManager.getCameraCharacteristics(frontCameraId) }.getOrNull()
            ?: return@withContext CameraDistanceResult(
                success = false,
                errorMessage = "Caractéristiques caméra inaccessibles",
            )

        val activeRect: Rect = chars.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE)
            ?: Rect(0, 0, 1280, 960)
        val focalMm = chars.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.firstOrNull()
        val physicalSize = chars.get(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE)
        val sensorOrientation = chars.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 270
        val intrinsics = computeOpticalIntrinsics(
            focalLengthMm = focalMm,
            sensorWidthMm = physicalSize?.width,
            activeWidthPx = activeRect.width(),
            activeHeightPx = activeRect.height(),
            sensorOrientationDeg = sensorOrientation,
        )

        val availableFaceModes = chars.get(CameraCharacteristics.STATISTICS_INFO_AVAILABLE_FACE_DETECT_MODES)
            ?: IntArray(0)
        val chosenFaceMode = when {
            availableFaceModes.contains(CameraMetadata.STATISTICS_FACE_DETECT_MODE_FULL) ->
                CameraMetadata.STATISTICS_FACE_DETECT_MODE_FULL
            availableFaceModes.contains(CameraMetadata.STATISTICS_FACE_DETECT_MODE_SIMPLE) ->
                CameraMetadata.STATISTICS_FACE_DETECT_MODE_SIMPLE
            else -> CameraMetadata.STATISTICS_FACE_DETECT_MODE_OFF
        }

        val bgThread = HandlerThread("AuraCamCal").apply { start() }
        val bgHandler = Handler(bgThread.looper)
        val readerWidth = 320
        val readerHeight = 240
        val imageReader = ImageReader.newInstance(readerWidth, readerHeight, ImageFormat.YUV_420_888, 2)

        val distSamples = CopyOnWriteArrayList<Double>()
        val offsetSamples = CopyOnWriteArrayList<Double>()
        var anyEyeLandmarks = false
        var lastSoftwareCheckMs = 0L
        val swIntrinsics = computeOpticalIntrinsics(
            focalLengthMm = focalMm,
            sensorWidthMm = physicalSize?.width,
            activeWidthPx = readerWidth,
            activeHeightPx = readerHeight,
            sensorOrientationDeg = sensorOrientation,
        )

        imageReader.setOnImageAvailableListener({ reader ->
            val img = runCatching { reader.acquireLatestImage() }.getOrNull() ?: return@setOnImageAvailableListener
            try {
                // Software FaceDetector fallback if hardware face detection is unavailable or yielded 0 faces yet
                val now = System.currentTimeMillis()
                if ((chosenFaceMode == CameraMetadata.STATISTICS_FACE_DETECT_MODE_OFF || distSamples.isEmpty()) &&
                    now - lastSoftwareCheckMs >= 260L
                ) {
                    lastSoftwareCheckMs = now
                    val estimate = detectSoftwareFace(img, swIntrinsics, isLandscape)
                    if (estimate != null) {
                        distSamples.add(estimate.distMeters)
                        offsetSamples.add(estimate.headOffsetMeters)
                        if (estimate.usedEyeLandmarks) anyEyeLandmarks = true
                        onLiveEstimate(median(distSamples).toFloat(), distSamples.size)
                    }
                }
            } catch (_: Throwable) {
            } finally {
                runCatching { img.close() }
            }
        }, bgHandler)

        var cameraDevice: CameraDevice? = null
        var captureSession: CameraCaptureSession? = null
        try {
            cameraDevice = withTimeoutOrNull(2500L) {
                openCameraSuspend(cameraManager, frontCameraId, bgHandler)
            } ?: return@withContext CameraDistanceResult(
                success = false,
                errorMessage = "Caméra frontale occupée ou indisponible",
            )

            captureSession = withTimeoutOrNull(2500L) {
                createSessionSuspend(cameraDevice, imageReader.surface, bgHandler)
            } ?: return@withContext CameraDistanceResult(
                success = false,
                errorMessage = "Impossible d’initialiser la session caméra",
            )

            val requestBuilder = cameraDevice.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
                addTarget(imageReader.surface)
                if (chosenFaceMode != CameraMetadata.STATISTICS_FACE_DETECT_MODE_OFF) {
                    set(CaptureRequest.STATISTICS_FACE_DETECT_MODE, chosenFaceMode)
                }
                set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE)
            }

            val captureCallback = object : CameraCaptureSession.CaptureCallback() {
                override fun onCaptureCompleted(
                    session: CameraCaptureSession,
                    request: CaptureRequest,
                    result: TotalCaptureResult,
                ) {
                    val faces = result.get(CaptureResult.STATISTICS_FACES)
                    if (faces.isNullOrEmpty()) return
                    val largest = faces.maxByOrNull { f ->
                        val b = f.bounds
                        b.width().toLong() * b.height().toLong()
                    } ?: return
                    val leftEye: Point? = largest.leftEyePosition
                    val rightEye: Point? = largest.rightEyePosition
                    val b = largest.bounds
                    val est = computeGeometryFromFace(
                        intrinsics = intrinsics,
                        leftEyeX = leftEye?.x?.toFloat(),
                        leftEyeY = leftEye?.y?.toFloat(),
                        rightEyeX = rightEye?.x?.toFloat(),
                        rightEyeY = rightEye?.y?.toFloat(),
                        boundsLeft = b.left.toFloat(),
                        boundsTop = b.top.toFloat(),
                        boundsRight = b.right.toFloat(),
                        boundsBottom = b.bottom.toFloat(),
                        isLandscape = isLandscape,
                    ) ?: return
                    distSamples.add(est.distMeters)
                    offsetSamples.add(est.headOffsetMeters)
                    if (est.usedEyeLandmarks) anyEyeLandmarks = true
                    onLiveEstimate(median(distSamples).toFloat(), distSamples.size)
                }
            }

            captureSession.setRepeatingRequest(requestBuilder.build(), captureCallback, bgHandler)

            val startMs = System.currentTimeMillis()
            while (System.currentTimeMillis() - startMs < durationMs) {
                if (distSamples.size >= 14 && System.currentTimeMillis() - startMs >= 1100L) {
                    break
                }
                delay(80L)
            }

            if (distSamples.isEmpty()) {
                return@withContext CameraDistanceResult(
                    success = false,
                    errorMessage = "Visage non détecté — placez-vous face à l’écran",
                )
            }

            CameraDistanceResult(
                success = true,
                distMeters = median(distSamples).toFloat().coerceIn(MIN_DIST_M.toFloat(), MAX_DIST_M.toFloat()),
                headOffsetMeters = median(offsetSamples).toFloat()
                    .coerceIn(-MAX_HEAD_OFFSET_M.toFloat(), MAX_HEAD_OFFSET_M.toFloat()),
                sampleCount = distSamples.size,
                usedEyeLandmarks = anyEyeLandmarks,
            )
        } catch (t: Throwable) {
            CameraDistanceResult(
                success = false,
                errorMessage = "Erreur mesure caméra (${t.javaClass.simpleName})",
            )
        } finally {
            runCatching { captureSession?.stopRepeating() }
            runCatching { captureSession?.close() }
            runCatching { cameraDevice?.close() }
            runCatching { imageReader.close() }
            runCatching { bgThread.quitSafely() }
        }
    }

    private fun detectSoftwareFace(
        image: Image,
        intrinsics: OpticalIntrinsics,
        isLandscape: Boolean,
    ): FaceGeometryEstimate? {
        val plane = image.planes.firstOrNull() ?: return null
        val w = image.width and -2 // FaceDetector requires even width
        val h = image.height
        if (w < 64 || h < 64) return null
        val buf = plane.buffer
        val rowStride = plane.rowStride
        val pixelStride = plane.pixelStride
        val pixels = IntArray(w * h)
        for (y in 0 until h) {
            val rowOff = y * rowStride
            val dstRow = y * w
            for (x in 0 until w) {
                val idx = rowOff + x * pixelStride
                if (idx >= buf.limit()) break
                val luma = buf.get(idx).toInt() and 0xFF
                pixels[dstRow + x] = (0xFF shl 24) or (luma shl 16) or (luma shl 8) or luma
            }
        }
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.RGB_565)
        return try {
            bmp.setPixels(pixels, 0, w, 0, 0, w, h)
            val detector = FaceDetector(w, h, 1)
            val found = arrayOfNulls<FaceDetector.Face>(1)
            val count = detector.findFaces(bmp, found)
            val face = if (count > 0) found[0] else null
            if (face == null || face.confidence() < 0.35f) return null
            val mid = android.graphics.PointF()
            face.getMidPoint(mid)
            val eyeDist = face.eyesDistance()
            if (eyeDist < 8f) return null
            computeGeometryFromFace(
                intrinsics = intrinsics,
                leftEyeX = mid.x - eyeDist * 0.5f,
                leftEyeY = mid.y,
                rightEyeX = mid.x + eyeDist * 0.5f,
                rightEyeY = mid.y,
                boundsLeft = mid.x - eyeDist * 1.1f,
                boundsTop = mid.y - eyeDist * 1.1f,
                boundsRight = mid.x + eyeDist * 1.1f,
                boundsBottom = mid.y + eyeDist * 1.1f,
                isLandscape = isLandscape,
            )
        } finally {
            bmp.recycle()
        }
    }

    @SuppressLint("MissingPermission")
    private suspend fun openCameraSuspend(
        manager: CameraManager,
        cameraId: String,
        handler: Handler,
    ): CameraDevice? = suspendCancellableCoroutine { cont ->
        try {
            manager.openCamera(
                cameraId,
                object : CameraDevice.StateCallback() {
                    override fun onOpened(camera: CameraDevice) {
                        if (cont.isActive) cont.resume(camera) else camera.close()
                    }

                    override fun onDisconnected(camera: CameraDevice) {
                        camera.close()
                        if (cont.isActive) cont.resume(null)
                    }

                    override fun onError(camera: CameraDevice, error: Int) {
                        camera.close()
                        if (cont.isActive) cont.resume(null)
                    }
                },
                handler,
            )
        } catch (_: Throwable) {
            if (cont.isActive) cont.resume(null)
        }
    }

    @Suppress("DEPRECATION")
    private suspend fun createSessionSuspend(
        camera: CameraDevice,
        surface: android.view.Surface,
        handler: Handler,
    ): CameraCaptureSession? = suspendCancellableCoroutine { cont ->
        try {
            camera.createCaptureSession(
                listOf(surface),
                object : CameraCaptureSession.StateCallback() {
                    override fun onConfigured(session: CameraCaptureSession) {
                        if (cont.isActive) cont.resume(session) else session.close()
                    }

                    override fun onConfigureFailed(session: CameraCaptureSession) {
                        if (cont.isActive) cont.resume(null)
                    }
                },
                handler,
            )
        } catch (_: Throwable) {
            if (cont.isActive) cont.resume(null)
        }
    }
}
