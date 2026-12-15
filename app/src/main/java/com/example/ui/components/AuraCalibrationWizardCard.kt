package com.example.ui.components

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoFixHigh
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Face
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Speaker
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.example.R
import com.example.data.AuraCalMode
import com.example.data.AuraDeviceProfile
import com.example.data.AuraSettings
import com.example.data.AuraSpaceMode
import com.example.data.LiveHeadPose
import com.example.player.AcousticRoomCalibrator
import com.example.player.CalibrationAudioEngine
import com.example.player.FrontCameraDistanceMeasurer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.roundToInt

private data class CalibrationSnapshot(
    val dist: Float,
    val spkHalf: Float,
    val room: Float,
    val headOffset: Float,
    val xtcCalOffsetUs: Float,
    val hrtfProfile: Int,
    val roomEqBandsDb: List<Float>,
    val roomEqEnabled: Boolean,
)

private data class AutoCalibrationReport(
    val before: CalibrationSnapshot,
    val after: CalibrationSnapshot,
    val isHeadphoneRun: Boolean,
    val outputLabel: String,
    val cameraMeasured: Boolean,
    val acousticMeasured: Boolean,
    val roomDescription: String,
    val confidencePct: Int,
    val snrDb: Float,
    val drrDb: Float,
    val partialNote: String?,
)

private enum class AutoRunStage {
    IDLE,
    CAMERA_SCAN,
    ACOUSTIC_SWEEP,
    HRTF_COMPARE,
}

/**
 * Real hardware-backed Auto-Calibration Card (Camera2 + Microphone FFT Deconvolution + 5-Band Room Auto-EQ + Adaptive HRTF).
 * Features a single smart button auto-adapted to the active output (built-in speakers vs headphones),
 * displays Before -> After measured results with one-tap Restore, 5-band Room Auto-EQ A/B toggle,
 * discrete Live Head Tracking switch, and a collapsible manual drawer.
 */
@Composable
fun AuraCalibrationWizardCard(
    settings: AuraSettings,
    isExternalOutput: Boolean,
    isLandscape: Boolean,
    liveHeadPose: LiveHeadPose,
    onToggleRoomEq: (Boolean) -> Unit,
    onToggleLiveHeadTracking: (Boolean) -> Unit,
    onCalibrationRunningChanged: (Boolean) -> Unit,
    onSaveCalibration: (
        distMeters: Float,
        spkHalfMeters: Float,
        hrtfProfile: Int,
        room: Float?,
        headOffsetMeters: Float?,
        xtcCalOffsetUs: Float?,
        roomEqBandsDb: List<Float>?,
        roomEqEnabled: Boolean?,
    ) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colorScheme = MaterialTheme.colorScheme
    val typography = MaterialTheme.typography
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val defaultSpkHalf = when {
        settings.deviceProfile == AuraDeviceProfile.TAB_S8_ULTRA -> if (isLandscape) 0.159f else 0.138f
        isLandscape -> 0.159f
        else -> 0.138f
    }
    val detectedOutput = remember(isExternalOutput, context) {
        AcousticRoomCalibrator.detectActiveOutput(context, fallbackExternal = isExternalOutput)
    }
    val suggestedHrtf = remember(detectedOutput.kind, settings.dist, settings.cinema) {
        AcousticRoomCalibrator.suggestHrtfProfile(detectedOutput.kind, settings.dist, settings.cinema)
    }

    var manualExpanded by remember { mutableStateOf(false) }
    var autoStage by remember { mutableStateOf(AutoRunStage.IDLE) }
    var autoJob by remember { mutableStateOf<Job?>(null) }
    var autoProgress by remember { mutableFloatStateOf(0f) }
    var autoPhaseLabel by remember { mutableStateOf("") }
    var liveMicLevel by remember { mutableFloatStateOf(0f) }
    var liveCamDistCm by remember { mutableIntStateOf(0) }
    var liveCamSamples by remember { mutableIntStateOf(0) }
    var hrtfCompareStage by remember { mutableIntStateOf(0) }
    var hrtfCompareRemainingSec by remember { mutableIntStateOf(12) }
    var hrtfUserLockedProfile by remember { mutableStateOf<Int?>(null) }

    var lastReport by remember { mutableStateOf<AutoCalibrationReport?>(null) }
    var errorNotice by remember { mutableStateOf<String?>(null) }
    var statusNotice by remember { mutableStateOf<String?>(null) }

    // Manual fine-tuning drafts
    var draftDist by remember { mutableFloatStateOf(settings.dist.coerceIn(0.30f, 1.10f)) }
    var draftSpkHalf by remember {
        mutableFloatStateOf(
            if (settings.spkHalfMeters > 0.05f) settings.spkHalfMeters.coerceIn(0.10f, 0.22f)
            else defaultSpkHalf
        )
    }
    var draftHrtf by remember { mutableIntStateOf(settings.hrtfProfile.coerceIn(-1, 2)) }
    var draftXtcTrimUs by remember { mutableFloatStateOf(settings.xtcCalOffsetUs.coerceIn(-60f, 60f)) }
    var manualPreviewMode by remember { mutableStateOf<CalibrationAudioEngine.Mode?>(null) }

    LaunchedEffect(
        settings.dist,
        settings.spkHalfMeters,
        settings.hrtfProfile,
        settings.xtcCalOffsetUs,
        autoStage,
        manualPreviewMode,
    ) {
        if (autoStage == AutoRunStage.IDLE && manualPreviewMode == null) {
            draftDist = settings.dist.coerceIn(0.30f, 1.10f)
            draftSpkHalf = if (settings.spkHalfMeters > 0.05f) {
                settings.spkHalfMeters.coerceIn(0.10f, 0.22f)
            } else {
                defaultSpkHalf
            }
            draftHrtf = settings.hrtfProfile.coerceIn(-1, 2)
            draftXtcTrimUs = settings.xtcCalOffsetUs.coerceIn(-60f, 60f)
        }
    }

    LaunchedEffect(statusNotice) {
        if (statusNotice != null) {
            delay(2800L)
            statusNotice = null
        }
    }

    val audioEngine = remember(context) { CalibrationAudioEngine(context.applicationContext) }
    val cameraMeasurer = remember { FrontCameraDistanceMeasurer() }
    val acousticCalibrator = remember { AcousticRoomCalibrator() }

    LaunchedEffect(autoStage) {
        onCalibrationRunningChanged(autoStage != AutoRunStage.IDLE)
    }

    DisposableEffect(Unit) {
        onDispose {
            autoJob?.cancel()
            audioEngine.release()
            onCalibrationRunningChanged(false)
        }
    }

    // Live-update manual preview cue
    val effectivePreviewHrtf = if (draftHrtf in 0..2) draftHrtf else suggestedHrtf
    LaunchedEffect(manualPreviewMode, draftDist, draftSpkHalf, effectivePreviewHrtf) {
        val active = manualPreviewMode ?: return@LaunchedEffect
        audioEngine.updateParameters(
            mode = active,
            distMeters = draftDist,
            spkHalfMeters = draftSpkHalf,
            hrtfProfile = effectivePreviewHrtf,
        )
    }

    fun stopAllRunning() {
        autoJob?.cancel()
        autoJob = null
        audioEngine.stop()
        manualPreviewMode = null
        autoStage = AutoRunStage.IDLE
        autoProgress = 0f
        liveMicLevel = 0f
        liveCamDistCm = 0
        liveCamSamples = 0
        hrtfUserLockedProfile = null
    }

    fun runAutoCalibration(cameraGranted: Boolean, micGranted: Boolean) {
        stopAllRunning()
        errorNotice = null
        statusNotice = null

        val outputNow = AcousticRoomCalibrator.detectActiveOutput(context, fallbackExternal = isExternalOutput)
        val beforeSnap = CalibrationSnapshot(
            dist = settings.dist.coerceIn(0.30f, 1.10f),
            spkHalf = if (settings.spkHalfMeters > 0.05f) settings.spkHalfMeters.coerceIn(0.10f, 0.22f) else defaultSpkHalf,
            room = settings.room.coerceIn(0f, 1f),
            headOffset = settings.headOffsetMeters.coerceIn(-0.20f, 0.20f),
            xtcCalOffsetUs = settings.xtcCalOffsetUs.coerceIn(-60f, 60f),
            hrtfProfile = settings.hrtfProfile.coerceIn(-1, 2),
            roomEqBandsDb = settings.roomEqBandsDb,
            roomEqEnabled = settings.roomEqEnabled,
        )

        autoJob = scope.launch {
            try {
                if (!outputNow.isHeadphonesOrExternal) {
                    // --- SPEAKERS PATH: Front Camera + Acoustic Micro Room & XTC Sweep ---
                    if (!cameraGranted && !micGranted) {
                        errorNotice = "Autorisez la caméra et/ou le microphone pour la calibration automatique. L’ajustement manuel reste disponible ci-dessous."
                        manualExpanded = true
                        autoStage = AutoRunStage.IDLE
                        return@launch
                    }

                    var camResult: FrontCameraDistanceMeasurer.CameraDistanceResult? = null
                    var acousticResult: AcousticRoomCalibrator.AcousticMeasurementResult? = null

                    if (cameraGranted) {
                        autoStage = AutoRunStage.CAMERA_SCAN
                        autoPhaseLabel = "Étape 1/2 · Mesure distance caméra frontale…"
                        autoProgress = 0.08f
                        liveCamDistCm = 0
                        liveCamSamples = 0
                        camResult = cameraMeasurer.measure(
                            context = context,
                            isLandscape = isLandscape,
                            durationMs = 2200L,
                        ) { estDist, samples ->
                            liveCamDistCm = (estDist * 100f).roundToInt()
                            liveCamSamples = samples
                            autoProgress = (0.10f + 0.28f * (samples / 10f).coerceIn(0f, 1f))
                        }
                        autoProgress = 0.40f
                    }

                    if (micGranted) {
                        autoStage = AutoRunStage.ACOUSTIC_SWEEP
                        autoPhaseLabel = if (cameraGranted) {
                            "Étape 2/2 · Balayage acoustique pièce & HP…"
                        } else {
                            "Analyse acoustique pièce & HP…"
                        }
                        liveMicLevel = 0f
                        acousticResult = acousticCalibrator.measureRoomAndSpeakers(context) { label, p01, vu ->
                            autoPhaseLabel = label
                            autoProgress = (if (cameraGranted) 0.40f + 0.58f * p01 else 0.05f + 0.93f * p01)
                                .coerceIn(0f, 0.99f)
                            liveMicLevel = vu
                        }
                    }

                    val camOk = camResult?.success == true
                    val micOk = acousticResult?.success == true

                    if (!camOk && !micOk) {
                        errorNotice = acousticResult?.errorMessage
                            ?: camResult?.errorMessage
                            ?: "Impossible de mesurer la pièce ou la distance — vérifiez le volume (>40 %) et l’éclairage."
                        autoStage = AutoRunStage.IDLE
                        return@launch
                    }

                    val finalDist = if (camOk) camResult.distMeters else beforeSnap.dist
                    val finalHeadOffset = if (camOk) camResult.headOffsetMeters else beforeSnap.headOffset
                    val finalRoom = if (micOk) acousticResult.recommendedRoom else beforeSnap.room
                    val finalXtcTrim = if (micOk) acousticResult.xtcCalOffsetUs else beforeSnap.xtcCalOffsetUs
                    val finalRoomEqBands = if (micOk) acousticResult.roomEqBandsDb else beforeSnap.roomEqBandsDb
                    val finalRoomEqEnabled = if (micOk) true else beforeSnap.roomEqEnabled
                    val finalSpkHalf = beforeSnap.spkHalf

                    onSaveCalibration(
                        finalDist,
                        finalSpkHalf,
                        beforeSnap.hrtfProfile,
                        if (micOk) finalRoom else null,
                        if (camOk) finalHeadOffset else null,
                        if (micOk) finalXtcTrim else null,
                        if (micOk) finalRoomEqBands else null,
                        if (micOk) finalRoomEqEnabled else null,
                    )

                    val partialNote = when {
                        cameraGranted && !camOk -> "Caméra : ${camResult?.errorMessage ?: "visage non détecté"} (distance conservée)."
                        micGranted && !micOk -> "Micro : ${acousticResult?.errorMessage ?: "signal insuffisant"} (acoustique pièce conservée)."
                        !cameraGranted -> "Caméra non autorisée : distance manuelle conservée."
                        !micGranted -> "Micro non autorisé : acoustique pièce conservée."
                        else -> null
                    }

                    lastReport = AutoCalibrationReport(
                        before = beforeSnap,
                        after = CalibrationSnapshot(
                            dist = finalDist,
                            spkHalf = finalSpkHalf,
                            room = finalRoom,
                            headOffset = finalHeadOffset,
                            xtcCalOffsetUs = finalXtcTrim,
                            hrtfProfile = beforeSnap.hrtfProfile,
                            roomEqBandsDb = finalRoomEqBands,
                            roomEqEnabled = finalRoomEqEnabled,
                        ),
                        isHeadphoneRun = false,
                        outputLabel = outputNow.displayLabel,
                        cameraMeasured = camOk,
                        acousticMeasured = micOk,
                        roomDescription = acousticResult?.roomDescription.orEmpty(),
                        confidencePct = acousticResult?.confidencePct ?: if (camOk) 85 else 0,
                        snrDb = acousticResult?.snrDb ?: 0f,
                        drrDb = acousticResult?.drrDb ?: 0f,
                        partialNote = partialNote,
                    )
                    autoProgress = 1f
                    autoStage = AutoRunStage.IDLE
                    liveMicLevel = 0f
                    statusNotice = "Calibration appliquée et enregistrée"
                } else {
                    // --- HEADPHONES PATH: Quick Optional Camera Distance + 3-Profile Binaural HRTF Selector ---
                    var camOk = false
                    var measuredDist = beforeSnap.dist
                    var measuredHeadOffset = beforeSnap.headOffset

                    if (cameraGranted) {
                        autoStage = AutoRunStage.CAMERA_SCAN
                        autoPhaseLabel = "Mesure distance écran (caméra frontale)…"
                        autoProgress = 0.08f
                        liveCamDistCm = 0
                        liveCamSamples = 0
                        val camRes = cameraMeasurer.measure(
                            context = context,
                            isLandscape = isLandscape,
                            durationMs = 1500L,
                        ) { estDist, samples ->
                            liveCamDistCm = (estDist * 100f).roundToInt()
                            liveCamSamples = samples
                            autoProgress = (0.08f + 0.14f * (samples / 8f).coerceIn(0f, 1f))
                        }
                        if (camRes.success) {
                            camOk = true
                            measuredDist = camRes.distMeters
                            measuredHeadOffset = camRes.headOffsetMeters
                        }
                    }

                    val autoSuggestedHrtf = AcousticRoomCalibrator.suggestHrtfProfile(
                        outputKind = outputNow.kind,
                        distMeters = measuredDist,
                        cinemaMode = settings.cinema,
                    )

                    autoStage = AutoRunStage.HRTF_COMPARE
                    hrtfUserLockedProfile = null
                    val totalCompareSec = 12.0f
                    var elapsed = 0f
                    var lastAppliedStage = -1

                    audioEngine.start(
                        mode = CalibrationAudioEngine.Mode.HRTF_HEADPHONES,
                        distMeters = measuredDist,
                        spkHalfMeters = beforeSnap.spkHalf,
                        hrtfProfile = 0,
                    )

                    while (elapsed < totalCompareSec && hrtfUserLockedProfile == null) {
                        val stage = when {
                            elapsed < 4.0f -> 0
                            elapsed < 8.0f -> 1
                            else -> 2
                        }
                        if (stage != lastAppliedStage) {
                            lastAppliedStage = stage
                            hrtfCompareStage = stage
                            autoPhaseLabel = when (stage) {
                                0 -> "Profil 1/3 · Proximité (205 µs) — voix intimes"
                                1 -> "Profil 2/3 · Cinéma (310 µs) — salle large"
                                else -> "Profil 3/3 · Large (240 µs) — scène ouverte"
                            }
                            audioEngine.updateParameters(
                                mode = CalibrationAudioEngine.Mode.HRTF_HEADPHONES,
                                distMeters = measuredDist,
                                spkHalfMeters = beforeSnap.spkHalf,
                                hrtfProfile = stage,
                            )
                        }
                        hrtfCompareRemainingSec = ceil((totalCompareSec - elapsed).coerceAtLeast(0f)).toInt()
                        autoProgress = (0.22f + 0.78f * (elapsed / totalCompareSec)).coerceIn(0f, 0.99f)
                        delay(100L)
                        elapsed += 0.1f
                    }

                    audioEngine.stop()
                    val chosenHrtf = hrtfUserLockedProfile ?: autoSuggestedHrtf

                    onSaveCalibration(
                        measuredDist,
                        beforeSnap.spkHalf,
                        chosenHrtf,
                        null,
                        if (camOk) measuredHeadOffset else null,
                        null,
                        null,
                        null,
                    )

                    val note = if (hrtfUserLockedProfile != null) {
                        "Profil verrouillé à l’écoute (${hrtfLabel(chosenHrtf)})."
                    } else {
                        "Profil optimal sélectionné automatiquement pour ${outputNow.displayLabel.lowercase(Locale.FRANCE)}."
                    }

                    lastReport = AutoCalibrationReport(
                        before = beforeSnap,
                        after = beforeSnap.copy(
                            dist = measuredDist,
                            headOffset = measuredHeadOffset,
                            hrtfProfile = chosenHrtf,
                        ),
                        isHeadphoneRun = true,
                        outputLabel = outputNow.displayLabel,
                        cameraMeasured = camOk,
                        acousticMeasured = false,
                        roomDescription = "",
                        confidencePct = if (hrtfUserLockedProfile != null) 98 else 90,
                        snrDb = 0f,
                        drrDb = 0f,
                        partialNote = note,
                    )
                    autoStage = AutoRunStage.IDLE
                    autoProgress = 1f
                    statusNotice = "Profil HRTF ${hrtfLabel(chosenHrtf)} appliqué"
                }
            } catch (ce: CancellationException) {
                audioEngine.stop()
                autoStage = AutoRunStage.IDLE
                throw ce
            } catch (t: Throwable) {
                audioEngine.stop()
                autoStage = AutoRunStage.IDLE
                errorNotice = "Erreur durant la calibration : ${t.message ?: "capteur occupé"}"
            }
        }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        val camOk = results[Manifest.permission.CAMERA]
            ?: (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED)
        val micOk = results[Manifest.permission.RECORD_AUDIO]
            ?: (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED)
        runAutoCalibration(cameraGranted = camOk, micGranted = micOk)
    }

    val headTrackCamPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            onToggleLiveHeadTracking(true)
            statusNotice = "Suivi de tête XTC activé"
        } else {
            onToggleLiveHeadTracking(false)
            errorNotice = "Permission caméra requise pour activer le suivi de tête XTC en direct."
        }
    }

    fun onTriggerAutoCalibration() {
        if (autoStage != AutoRunStage.IDLE) {
            stopAllRunning()
            return
        }
        val outputNow = AcousticRoomCalibrator.detectActiveOutput(context, fallbackExternal = isExternalOutput)
        val hasCam = ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
            PackageManager.PERMISSION_GRANTED
        val hasMic = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED

        val needed = buildList {
            if (!hasCam) add(Manifest.permission.CAMERA)
            if (!outputNow.isHeadphonesOrExternal && !hasMic) add(Manifest.permission.RECORD_AUDIO)
        }
        if (needed.isEmpty()) {
            runAutoCalibration(cameraGranted = hasCam, micGranted = hasMic)
        } else {
            permissionLauncher.launch(needed.toTypedArray())
        }
    }

    val isRunningAuto = autoStage != AutoRunStage.IDLE
    val currentXtcUs = computeXtcMicros(draftDist, draftSpkHalf, draftXtcTrimUs)

    Surface(
        shape = MaterialTheme.shapes.medium,
        color = colorScheme.surfaceVariant.copy(alpha = 0.72f),
        border = BorderStroke(
            1.dp,
            if (isRunningAuto) colorScheme.secondary.copy(alpha = 0.85f) else colorScheme.outlineVariant
        ),
        modifier = modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // Header + Live Detected Output Badge
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Icon(
                    imageVector = Icons.Filled.Tune,
                    contentDescription = null,
                    tint = colorScheme.secondary,
                    modifier = Modifier.size(20.dp)
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.cal_wizard_title),
                        style = typography.titleSmall,
                        color = colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = stringResource(R.string.cal_wizard_subtitle),
                        style = typography.labelSmall,
                        color = colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            // Output detection pill + live XTC/HRTF summary pill
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = colorScheme.secondaryContainer.copy(alpha = 0.7f),
                    border = BorderStroke(1.dp, colorScheme.secondary.copy(alpha = 0.35f)),
                    modifier = Modifier.weight(1f)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = if (detectedOutput.isHeadphonesOrExternal) Icons.Filled.Headphones else Icons.Filled.Speaker,
                            contentDescription = null,
                            tint = colorScheme.secondary,
                            modifier = Modifier.size(15.dp)
                        )
                        Text(
                            text = if (detectedOutput.isHeadphonesOrExternal) {
                                "${detectedOutput.displayLabel} · Auto-HRTF"
                            } else {
                                "${detectedOutput.displayLabel} · Auto-XTC & Pièce"
                            },
                            style = typography.labelSmall,
                            color = colorScheme.onSecondaryContainer,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = colorScheme.surface.copy(alpha = 0.85f),
                    border = BorderStroke(1.dp, colorScheme.outlineVariant)
                ) {
                    val isDualBandXtcActive = !detectedOutput.isHeadphonesOrExternal &&
                        (settings.calMode == AuraCalMode.NEXT || settings.calMode == AuraCalMode.CUSTOM) &&
                        settings.space != AuraSpaceMode.STEREO
                    Text(
                        text = when {
                            detectedOutput.isHeadphonesOrExternal -> "HRTF ${hrtfLabel(settings.hrtfProfile)}"
                            isDualBandXtcActive -> stringResource(R.string.xtc_dual_band_badge, currentXtcUs)
                            else -> "XTC ${currentXtcUs} µs"
                        },
                        style = typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                        color = colorScheme.primary,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp)
                    )
                }
            }

            // Single Primary Auto-Calibration Button
            Button(
                onClick = { onTriggerAutoCalibration() },
                colors = if (isRunningAuto) {
                    ButtonDefaults.buttonColors(
                        containerColor = colorScheme.errorContainer,
                        contentColor = colorScheme.onErrorContainer,
                    )
                } else {
                    ButtonDefaults.buttonColors()
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .testTag("cal_wizard_auto_start")
            ) {
                Icon(
                    imageVector = if (isRunningAuto) Icons.Filled.Stop else Icons.Filled.AutoFixHigh,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = stringResource(
                        if (isRunningAuto) R.string.cal_wizard_auto_stop else R.string.cal_wizard_auto_start
                    ),
                    fontWeight = FontWeight.SemiBold
                )
            }

            // Live Sensor Progress Panel while running
            AnimatedVisibility(visible = isRunningAuto) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = colorScheme.secondaryContainer.copy(alpha = 0.55f),
                    border = BorderStroke(1.dp, colorScheme.secondary.copy(alpha = 0.5f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = when (autoStage) {
                                    AutoRunStage.CAMERA_SCAN -> Icons.Filled.Videocam
                                    AutoRunStage.ACOUSTIC_SWEEP -> Icons.Filled.Mic
                                    else -> Icons.Filled.Headphones
                                },
                                contentDescription = null,
                                tint = colorScheme.secondary,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = autoPhaseLabel,
                                style = typography.labelMedium,
                                color = colorScheme.onSecondaryContainer,
                                modifier = Modifier.weight(1f),
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                            if (autoStage == AutoRunStage.HRTF_COMPARE) {
                                Text(
                                    text = "${hrtfCompareRemainingSec} s",
                                    style = typography.labelMedium.copy(fontFamily = FontFamily.Monospace),
                                    color = colorScheme.secondary
                                )
                            }
                        }

                        LinearProgressIndicator(
                            progress = { autoProgress.coerceIn(0f, 1f) },
                            color = colorScheme.secondary,
                            trackColor = colorScheme.surfaceContainerHighest,
                            modifier = Modifier.fillMaxWidth()
                        )

                        if (autoStage == AutoRunStage.CAMERA_SCAN) {
                            Text(
                                text = if (liveCamSamples > 0) {
                                    "Visage détecté · ${liveCamDistCm} cm ($liveCamSamples mesures)"
                                } else {
                                    "Regardez l’écran dans votre position d’écoute habituelle…"
                                },
                                style = typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                                color = colorScheme.onSecondaryContainer
                            )
                        }

                        if (autoStage == AutoRunStage.ACOUSTIC_SWEEP) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text(
                                    text = "Micro",
                                    style = typography.labelSmall,
                                    color = colorScheme.onSecondaryContainer
                                )
                                LinearProgressIndicator(
                                    progress = { liveMicLevel.coerceIn(0.02f, 1f) },
                                    color = colorScheme.primary,
                                    trackColor = colorScheme.surfaceContainerHighest,
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(6.dp)
                                )
                            }
                        }

                        if (autoStage == AutoRunStage.HRTF_COMPARE) {
                            OutlinedButton(
                                onClick = { hrtfUserLockedProfile = hrtfCompareStage },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp)
                                    .testTag("cal_wizard_lock_step")
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Lock,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(text = stringResource(R.string.cal_wizard_lock_hrtf))
                            }
                        }
                    }
                }
            }

            // Error / Low-SNR Warning Banner
            if (errorNotice != null && !isRunningAuto) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = colorScheme.errorContainer.copy(alpha = 0.65f),
                    border = BorderStroke(1.dp, colorScheme.error.copy(alpha = 0.45f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(10.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Warning,
                            contentDescription = null,
                            tint = colorScheme.error,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = errorNotice.orEmpty(),
                            style = typography.bodySmall,
                            color = colorScheme.onErrorContainer,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }

            // Before -> After Measured Summary Card + One-Tap Restore
            val report = lastReport
            if (report != null && !isRunningAuto) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = colorScheme.primaryContainer.copy(alpha = 0.42f),
                    border = BorderStroke(1.dp, colorScheme.primary.copy(alpha = 0.45f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("cal_wizard_report_card")
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.CheckCircle,
                                    contentDescription = null,
                                    tint = colorScheme.primary,
                                    modifier = Modifier.size(18.dp)
                                )
                                Text(
                                    text = stringResource(R.string.cal_wizard_summary_title),
                                    style = typography.labelLarge,
                                    color = colorScheme.onPrimaryContainer
                                )
                            }
                            Text(
                                text = "Confiance ${report.confidencePct} %",
                                style = typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                                color = colorScheme.primary
                            )
                        }

                        if (!report.isHeadphoneRun) {
                            val beforeXtc = computeXtcMicros(report.before.dist, report.before.spkHalf, report.before.xtcCalOffsetUs)
                            val afterXtc = computeXtcMicros(report.after.dist, report.after.spkHalf, report.after.xtcCalOffsetUs)
                            val trimSign = if (report.after.xtcCalOffsetUs >= 0f) "+" else ""
                            SummaryMetricRow(
                                label = if (report.cameraMeasured) "Distance (caméra)" else "Distance",
                                value = "${(report.before.dist * 100f).roundToInt()} cm → ${(report.after.dist * 100f).roundToInt()} cm"
                            )
                            if (report.cameraMeasured) {
                                val offCm = (report.after.headOffset * 100f).roundToInt()
                                val offStr = if (offCm == 0) "Centré" else "${if (offCm > 0) "+" else ""}$offCm cm"
                                SummaryMetricRow(label = "Axe tête", value = offStr)
                            }
                            if (report.acousticMeasured) {
                                SummaryMetricRow(
                                    label = "Salle / Pièce",
                                    value = "${(report.before.room * 100f).roundToInt()} % → ${(report.after.room * 100f).roundToInt()} % (${report.roomDescription})"
                                )
                                SummaryMetricRow(
                                    label = "XTC dipôle",
                                    value = "$beforeXtc µs → $afterXtc µs ($trimSign${report.after.xtcCalOffsetUs.roundToInt()} µs)"
                                )
                                SummaryMetricRow(
                                    label = "Acoustique",
                                    value = String.format(Locale.FRANCE, "DRR %.1f dB · SNR %.0f dB", report.drrDb, report.snrDb)
                                )
                            } else {
                                SummaryMetricRow(
                                    label = "XTC dipôle",
                                    value = "$beforeXtc µs → $afterXtc µs"
                                )
                            }
                        } else {
                            SummaryMetricRow(
                                label = "Profil HRTF",
                                value = "${hrtfLabel(report.before.hrtfProfile)} → ${hrtfLabel(report.after.hrtfProfile)}"
                            )
                            if (report.cameraMeasured) {
                                SummaryMetricRow(
                                    label = "Distance (caméra)",
                                    value = "${(report.before.dist * 100f).roundToInt()} cm → ${(report.after.dist * 100f).roundToInt()} cm"
                                )
                            }
                        }

                        if (!report.partialNote.isNullOrBlank()) {
                            Text(
                                text = report.partialNote,
                                style = typography.labelSmall,
                                color = colorScheme.onSurfaceVariant
                            )
                        }

                        OutlinedButton(
                            onClick = {
                                val b = report.before
                                onSaveCalibration(
                                    b.dist,
                                    b.spkHalf,
                                    b.hrtfProfile,
                                    b.room,
                                    b.headOffset,
                                    b.xtcCalOffsetUs,
                                    b.roomEqBandsDb,
                                    b.roomEqEnabled,
                                )
                                lastReport = null
                                statusNotice = "Réglages précédents rétablis"
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .testTag("cal_wizard_restore")
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Refresh,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(text = stringResource(R.string.cal_wizard_restore))
                        }
                    }
                }
            }

            // 5-Band Room Auto-EQ Curve + Instant A/B Switch (shown whenever measured bands are non-zero)
            val hasMeasuredRoomEq = settings.roomEqBandsDb.any { abs(it) > 0.05f }
            if (hasMeasuredRoomEq && !isRunningAuto) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = colorScheme.surface.copy(alpha = 0.78f),
                    border = BorderStroke(
                        1.dp,
                        if (settings.roomEqEnabled && !detectedOutput.isHeadphonesOrExternal) {
                            colorScheme.secondary.copy(alpha = 0.6f)
                        } else {
                            colorScheme.outlineVariant
                        }
                    ),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = stringResource(R.string.room_eq_title),
                                    style = typography.labelLarge,
                                    color = colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = if (detectedOutput.isHeadphonesOrExternal) {
                                        stringResource(R.string.room_eq_status_headphones)
                                    } else {
                                        stringResource(R.string.room_eq_subtitle)
                                    },
                                    style = typography.labelSmall,
                                    color = colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Spacer(modifier = Modifier.width(8.dp))
                            Switch(
                                checked = settings.roomEqEnabled,
                                onCheckedChange = onToggleRoomEq,
                                modifier = Modifier.testTag("cal_wizard_room_eq_switch")
                            )
                        }
                        RoomEqMiniCurve(
                            bandsDb = settings.roomEqBandsDb,
                            active = settings.roomEqEnabled && !detectedOutput.isHeadphonesOrExternal,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(68.dp)
                        )
                    }
                }
            }

            // Discrete Live Camera Head Tracking Toggle (XTC Dynamic Sweet Spot)
            val headTrackActiveNow = settings.liveHeadTrackingEnabled &&
                !detectedOutput.isHeadphonesOrExternal &&
                !isRunningAuto
            val headTrackStatusText = when {
                !settings.liveHeadTrackingEnabled -> stringResource(R.string.head_track_status_off)
                detectedOutput.isHeadphonesOrExternal -> stringResource(R.string.head_track_status_headphones)
                isRunningAuto -> stringResource(R.string.head_track_status_cal)
                liveHeadPose.active && !liveHeadPose.faceDetected -> stringResource(R.string.head_track_status_hold)
                liveHeadPose.active -> {
                    val xCm = (liveHeadPose.xMeters * 100f).roundToInt()
                    val dCm = (liveHeadPose.distMeters * 100f).roundToInt()
                    val xStr = if (xCm == 0) "centré" else "${if (xCm > 0) "+" else ""}$xCm cm"
                    "Suivi actif · $xStr · $dCm cm"
                }
                else -> stringResource(R.string.head_track_subtitle)
            }
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = if (headTrackActiveNow) {
                    colorScheme.secondaryContainer.copy(alpha = 0.45f)
                } else {
                    colorScheme.surface.copy(alpha = 0.70f)
                },
                border = BorderStroke(
                    1.dp,
                    if (headTrackActiveNow) colorScheme.secondary.copy(alpha = 0.55f) else colorScheme.outlineVariant
                ),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Face,
                            contentDescription = null,
                            tint = if (headTrackActiveNow) colorScheme.secondary else colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(20.dp)
                        )
                        Column {
                            Text(
                                text = stringResource(R.string.head_track_title),
                                style = typography.labelLarge,
                                color = colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = headTrackStatusText,
                                style = typography.labelSmall,
                                color = if (headTrackActiveNow) colorScheme.secondary else colorScheme.onSurfaceVariant,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    Switch(
                        checked = settings.liveHeadTrackingEnabled,
                        onCheckedChange = { want ->
                            if (!want) {
                                onToggleLiveHeadTracking(false)
                            } else {
                                val hasCam = ContextCompat.checkSelfPermission(
                                    context,
                                    Manifest.permission.CAMERA
                                ) == PackageManager.PERMISSION_GRANTED
                                if (hasCam) {
                                    onToggleLiveHeadTracking(true)
                                } else {
                                    headTrackCamPermissionLauncher.launch(Manifest.permission.CAMERA)
                                }
                            }
                        },
                        modifier = Modifier.testTag("cal_wizard_head_track_switch")
                    )
                }
            }

            if (statusNotice != null) {
                Text(
                    text = statusNotice.orEmpty(),
                    style = typography.labelSmall,
                    color = colorScheme.primary
                )
            }

            // Collapsible Manual Fine-Tuning Drawer
            TextButton(
                onClick = { manualExpanded = !manualExpanded },
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .testTag("cal_wizard_toggle")
            ) {
                Icon(
                    imageVector = if (manualExpanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = stringResource(
                        if (manualExpanded) R.string.cal_wizard_close else R.string.cal_wizard_open
                    )
                )
            }

            AnimatedVisibility(visible = manualExpanded) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    HorizontalDivider(color = colorScheme.outlineVariant)

                    // 1. Speakers XTC fine tuning
                    Text(
                        text = stringResource(R.string.cal_wizard_step1),
                        style = typography.labelLarge,
                        color = colorScheme.primary
                    )

                    // Distance slider
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(text = stringResource(R.string.slider_dist), style = typography.bodySmall)
                            Text(
                                text = "${(draftDist * 100f).roundToInt()} cm",
                                style = typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                                color = colorScheme.primary
                            )
                        }
                        Slider(
                            value = draftDist,
                            onValueChange = {
                                draftDist = it
                                onSaveCalibration(draftDist, draftSpkHalf, draftHrtf, null, null, draftXtcTrimUs, null, null)
                            },
                            valueRange = 0.30f..1.10f,
                            colors = SliderDefaults.colors(
                                thumbColor = colorScheme.primary,
                                activeTrackColor = colorScheme.primary,
                                inactiveTrackColor = colorScheme.surfaceContainerHighest,
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("cal_wizard_dist_slider")
                        )
                    }

                    // Speaker half-spacing slider
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(text = stringResource(R.string.cal_wizard_spk_half), style = typography.bodySmall)
                            Text(
                                text = String.format(Locale.FRANCE, "%.1f cm", draftSpkHalf * 100f),
                                style = typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                                color = colorScheme.secondary
                            )
                        }
                        Slider(
                            value = draftSpkHalf,
                            onValueChange = {
                                draftSpkHalf = it
                                onSaveCalibration(draftDist, draftSpkHalf, draftHrtf, null, null, draftXtcTrimUs, null, null)
                            },
                            valueRange = 0.10f..0.22f,
                            colors = SliderDefaults.colors(
                                thumbColor = colorScheme.secondary,
                                activeTrackColor = colorScheme.secondary,
                                inactiveTrackColor = colorScheme.surfaceContainerHighest,
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("cal_wizard_spkhalf_slider")
                        )
                    }

                    // Acoustic XTC micro-trim slider (-60..+60 us)
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(text = stringResource(R.string.cal_wizard_xtc_trim), style = typography.bodySmall)
                            val sign = if (draftXtcTrimUs >= 0f) "+" else ""
                            Text(
                                text = "$sign${draftXtcTrimUs.roundToInt()} µs",
                                style = typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                                color = colorScheme.secondary
                            )
                        }
                        Slider(
                            value = draftXtcTrimUs,
                            onValueChange = {
                                draftXtcTrimUs = it
                                onSaveCalibration(draftDist, draftSpkHalf, draftHrtf, null, null, draftXtcTrimUs, null, null)
                            },
                            valueRange = -60f..60f,
                            colors = SliderDefaults.colors(
                                thumbColor = colorScheme.secondary,
                                activeTrackColor = colorScheme.secondary,
                                inactiveTrackColor = colorScheme.surfaceContainerHighest,
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("cal_wizard_xtc_trim_slider")
                        )
                    }

                    val isXtcPlaying = manualPreviewMode == CalibrationAudioEngine.Mode.XTC_SPEAKERS
                    FilledTonalButton(
                        onClick = {
                            if (isXtcPlaying) {
                                audioEngine.stop()
                                manualPreviewMode = null
                            } else {
                                stopAllRunning()
                                manualPreviewMode = CalibrationAudioEngine.Mode.XTC_SPEAKERS
                                audioEngine.start(
                                    mode = CalibrationAudioEngine.Mode.XTC_SPEAKERS,
                                    distMeters = draftDist,
                                    spkHalfMeters = draftSpkHalf,
                                    hrtfProfile = effectivePreviewHrtf,
                                )
                            }
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("cal_wizard_play_xtc")
                    ) {
                        Icon(
                            imageVector = if (isXtcPlaying) Icons.Filled.Stop else Icons.Filled.PlayArrow,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = stringResource(
                                if (isXtcPlaying) R.string.cal_wizard_stop else R.string.cal_wizard_play_xtc
                            )
                        )
                    }

                    HorizontalDivider(color = colorScheme.outlineVariant)

                    // 2. Manual 3-Profile HRTF Headphones selector
                    Text(
                        text = stringResource(R.string.cal_wizard_step2),
                        style = typography.labelLarge,
                        color = colorScheme.primary
                    )

                    val suggestionTag = stringResource(R.string.cal_hrtf_suggestion)
                    val hrtfPairs = listOf(
                        listOf(-1 to stringResource(R.string.cal_hrtf_auto), 0 to stringResource(R.string.cal_hrtf_p0)),
                        listOf(1 to stringResource(R.string.cal_hrtf_p1), 2 to stringResource(R.string.cal_hrtf_p2)),
                    )
                    hrtfPairs.forEach { pair ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            pair.forEach { (profId, baseLabel) ->
                                val label = if (profId == suggestedHrtf) "$baseLabel · $suggestionTag" else baseLabel
                                FilterChip(
                                    selected = draftHrtf == profId,
                                    onClick = {
                                        draftHrtf = profId
                                        onSaveCalibration(draftDist, draftSpkHalf, draftHrtf, null, null, draftXtcTrimUs, null, null)
                                        statusNotice = "Profil HRTF ${hrtfLabel(profId)} enregistré"
                                    },
                                    label = {
                                        Text(text = label, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    },
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = colorScheme.secondaryContainer,
                                        selectedLabelColor = colorScheme.secondary,
                                    ),
                                    modifier = Modifier
                                        .weight(1f)
                                        .heightIn(min = 48.dp)
                                        .testTag("cal_hrtf_chip_$profId")
                                )
                            }
                        }
                    }

                    val isHrtfPlaying = manualPreviewMode == CalibrationAudioEngine.Mode.HRTF_HEADPHONES
                    FilledTonalButton(
                        onClick = {
                            if (isHrtfPlaying) {
                                audioEngine.stop()
                                manualPreviewMode = null
                            } else {
                                stopAllRunning()
                                manualPreviewMode = CalibrationAudioEngine.Mode.HRTF_HEADPHONES
                                audioEngine.start(
                                    mode = CalibrationAudioEngine.Mode.HRTF_HEADPHONES,
                                    distMeters = draftDist,
                                    spkHalfMeters = draftSpkHalf,
                                    hrtfProfile = effectivePreviewHrtf,
                                )
                            }
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("cal_wizard_play_hrtf")
                    ) {
                        Icon(
                            imageVector = if (isHrtfPlaying) Icons.Filled.Stop else Icons.Filled.PlayArrow,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = stringResource(
                                if (isHrtfPlaying) R.string.cal_wizard_stop else R.string.cal_wizard_play_hrtf
                            )
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SummaryMetricRow(label: String, value: String) {
    val colorScheme = MaterialTheme.colorScheme
    val typography = MaterialTheme.typography
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = typography.labelSmall,
            color = colorScheme.onSurfaceVariant,
        )
        Spacer(modifier = Modifier.width(8.dp))
        Text(
            text = value,
            style = typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
            color = colorScheme.onPrimaryContainer,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun RoomEqMiniCurve(
    bandsDb: List<Float>,
    active: Boolean,
    modifier: Modifier = Modifier,
) {
    val colorScheme = MaterialTheme.colorScheme
    val typography = MaterialTheme.typography
    val safeBands = remember(bandsDb) { AuraSettings.sanitizeRoomEqBands(bandsDb) }
    val labels = remember { listOf("140", "320", "750", "1,8k", "4,2k") }
    val curveColor = if (active) colorScheme.secondary else colorScheme.onSurfaceVariant.copy(alpha = 0.55f)
    val zeroLineColor = colorScheme.outlineVariant
    val dotFill = if (active) colorScheme.primary else colorScheme.outline

    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
        ) {
            val w = size.width
            val h = size.height
            if (w <= 4f || h <= 4f) return@Canvas
            val padX = w * 0.08f
            val padY = 6f
            val usableW = w - 2f * padX
            val midY = h * 0.5f
            val halfSpanY = (h * 0.5f - padY).coerceAtLeast(4f)

            // 0 dB center reference line
            drawLine(
                color = zeroLineColor,
                start = Offset(padX, midY),
                end = Offset(w - padX, midY),
                strokeWidth = 1.2f,
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 6f), 0f)
            )

            val pts = List(5) { idx ->
                val x = padX + usableW * (idx / 4f)
                val db = safeBands[idx].coerceIn(-3.5f, 3.5f)
                val y = midY - (db / 3.5f) * halfSpanY
                Offset(x, y)
            }

            // Smooth cubic curve across the 5 bands
            val path = Path().apply {
                moveTo(pts[0].x, pts[0].y)
                for (i in 0 until 4) {
                    val p0 = pts[i]
                    val p1 = pts[i + 1]
                    val midX = (p0.x + p1.x) * 0.5f
                    cubicTo(midX, p0.y, midX, p1.y, p1.x, p1.y)
                }
            }
            drawPath(
                path = path,
                color = curveColor,
                style = Stroke(width = 3f, cap = StrokeCap.Round)
            )

            // Vertical stems & band nodes
            pts.forEach { p ->
                drawLine(
                    color = curveColor.copy(alpha = 0.35f),
                    start = Offset(p.x, midY),
                    end = p,
                    strokeWidth = 1.8f
                )
                drawCircle(color = dotFill, radius = 4.5f, center = p)
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            for (i in 0 until 5) {
                val db = safeBands[i]
                val dbStr = String.format(Locale.FRANCE, "%+.1f", db)
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        text = dbStr,
                        style = typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                        color = if (active) colorScheme.secondary else colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = labels[i],
                        style = typography.labelSmall,
                        color = colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

private fun computeXtcMicros(distMeters: Float, spkHalfMeters: Float, trimUs: Float): Int {
    val rNear = hypot(max(0.02, spkHalfMeters.toDouble() - 0.0875), distMeters.toDouble())
    val rFar = hypot(spkHalfMeters.toDouble() + 0.0875, distMeters.toDouble())
    val calOffS = trimUs.toDouble().coerceIn(-60.0, 60.0) * 1e-6
    return (((rFar - rNear) / 343.0 + calOffS).coerceIn(0.00007, 0.00042) * 1_000_000.0).roundToInt()
}

private fun hrtfLabel(profile: Int): String = when (profile) {
    0 -> "Proximité"
    1 -> "Cinéma"
    2 -> "Large"
    else -> "Auto"
}
