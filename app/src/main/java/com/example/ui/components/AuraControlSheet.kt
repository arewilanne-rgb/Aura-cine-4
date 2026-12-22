package com.example.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.CompareArrows
import androidx.compose.material.icons.filled.DesktopWindows
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.PauseCircle
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.Science
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Speaker
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Tv
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.AuraCalMode
import com.example.data.AuraDeviceProfile
import com.example.data.AuraSceneRespiration
import com.example.data.AuraSoundLook
import com.example.data.AuraSpaceMode
import com.example.data.AuraUiState
import java.util.Locale
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AuraControlSheet(
    uiState: AuraUiState,
    csvExportStatus: String?,
    onDismiss: () -> Unit,
    onToggleMaster: (Boolean) -> Unit,
    onToggleAdBlock: (Boolean) -> Unit,
    onToggleSiteBypass: () -> Unit,
    onSelectSpace: (AuraSpaceMode) -> Unit,
    onSelectSoundLook: (AuraSoundLook) -> Unit,
    onSelectCalMode: (AuraCalMode) -> Unit,
    onQuickToggleAB: () -> Unit,
    onSelectAbRef: (AuraCalMode) -> Unit,
    onToggleAbMatch: (Boolean) -> Unit,
    onToggleAbLock: (Boolean) -> Unit,
    onToggleStrictAbReference: (Boolean) -> Unit,
    onToggleTabS8UltraCal: (Boolean) -> Unit,
    onSelectDeviceProfile: (AuraDeviceProfile) -> Unit,
    onToggleRoomEq: (Boolean) -> Unit,
    onToggleLiveHeadTracking: (Boolean) -> Unit,
    onSelectSceneRespiration: (AuraSceneRespiration) -> Unit,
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
    onCalVoiceBodyChange: (Float) -> Unit,
    onCalSighDetailChange: (Float) -> Unit,
    onCalPlaneSepChange: (Float) -> Unit,
    onCalAmbClarityChange: (Float) -> Unit,
    onCalSubImpactChange: (Float) -> Unit,
    onResetCalCustom: () -> Unit,
    onVoiceChange: (Float) -> Unit,
    onImmersionChange: (Float) -> Unit,
    onBassChange: (Float) -> Unit,
    onNeuralBassDepthChange: (Float) -> Unit,
    onNeuralVoiceRemixChange: (Float) -> Unit,
    onResetNeuralRemix: () -> Unit,
    onPunchChange: (Float) -> Unit,
    onRoomChange: (Float) -> Unit,
    onDistChange: (Float) -> Unit,
    onToggleCinema: (Boolean) -> Unit,
    onToggleLoudness: (Boolean) -> Unit,
    onToggleNightMode: (Boolean) -> Unit,
    onToggleReliefStrong: (Boolean) -> Unit,
    onToggleDolbyEnv: (Boolean) -> Unit,
    onToggleDolbyFit: (Boolean) -> Unit,
    onToggleDolbySteer: (Boolean) -> Unit,
    onToggleHeightSound: (Boolean) -> Unit,
    onTogglePathOn: (Boolean) -> Unit,
    onTuneGainChange: (Float) -> Unit,
    onTuneBurstChange: (Float) -> Unit,
    onTuneEnvDbChange: (Float) -> Unit,
    onImpactAttackMsChange: (Float) -> Unit,
    onImpactBodyMsChange: (Float) -> Unit,
    onSelectEnhance: (Int) -> Unit,
    onSelectBright: (Int) -> Unit,
    onToggleDesktopMode: (Boolean) -> Unit,
    onOpenStream: (String) -> Unit,
    onPauseVideos: () -> Unit,
    onExportTelemetryCsv: () -> Unit,
    onResetDefaults: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val colorScheme = MaterialTheme.colorScheme
    val typography = MaterialTheme.typography
    val settings = uiState.settings
    val telemetry = uiState.telemetry

    var proDrawerOpen by remember { mutableStateOf(false) }
    var sceneDrawerOpen by remember { mutableStateOf(false) }
    var labDrawerOpen by remember { mutableStateOf(false) }
    var videoWebDrawerOpen by remember { mutableStateOf(false) }

    val isDualBandXtc = !telemetry.isExternalOutput &&
        (settings.calMode == AuraCalMode.NEXT || settings.calMode == AuraCalMode.CUSTOM) &&
        settings.space != AuraSpaceMode.STEREO
    val activeModeLabel = when (settings.calMode) {
        AuraCalMode.V66 -> stringResource(R.string.cal_mode_v66)
        AuraCalMode.CURRENT -> stringResource(R.string.cal_mode_current)
        AuraCalMode.NEXT -> stringResource(R.string.cal_mode_next)
        AuraCalMode.CUSTOM -> stringResource(R.string.cal_mode_custom)
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = colorScheme.surface,
        contentColor = colorScheme.onSurface,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .navigationBarsPadding()
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // 1. Clean Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = colorScheme.primaryContainer,
                        modifier = Modifier.size(38.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Filled.GraphicEq,
                                contentDescription = null,
                                tint = colorScheme.primary,
                                modifier = Modifier.size(22.dp)
                            )
                        }
                    }
                    Column {
                        Text(
                            text = stringResource(R.string.sheet_title),
                            style = typography.headlineSmall,
                            color = colorScheme.onSurface
                        )
                        val headerSub = buildString {
                            append(
                                if (telemetry.isExternalOutput) stringResource(R.string.output_external)
                                else stringResource(R.string.output_speakers)
                            )
                            append(" · ")
                            append(
                                if (telemetry.isLandscape) stringResource(R.string.orientation_landscape)
                                else stringResource(R.string.orientation_portrait)
                            )
                            if (isDualBandXtc && settings.enabled) {
                                append(" · ")
                                append(stringResource(R.string.xtc_dual_band_short))
                            }
                        }
                        Text(
                            text = headerSub,
                            style = typography.labelSmall,
                            color = colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                TextButton(
                    onClick = onResetDefaults,
                    modifier = Modifier.testTag("reset_defaults_button")
                ) {
                    Icon(
                        imageVector = Icons.Filled.RestartAlt,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(stringResource(R.string.sheet_reset_defaults))
                }
            }

            // 2. Concise Master + Quick A↔B + Live Output Card
            Surface(
                shape = MaterialTheme.shapes.medium,
                color = colorScheme.surfaceVariant,
                border = BorderStroke(1.dp, colorScheme.outlineVariant),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(
                                imageVector = if (telemetry.isExternalOutput) {
                                    Icons.Filled.Headphones
                                } else {
                                    Icons.Filled.Speaker
                                },
                                contentDescription = null,
                                tint = if (settings.enabled) colorScheme.primary else colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(20.dp)
                            )
                            Column {
                                Text(
                                    text = stringResource(R.string.sheet_master_label),
                                    style = typography.titleMedium,
                                    color = colorScheme.onSurface
                                )
                                val statusLine = buildString {
                                    append(activeModeLabel)
                                    append(" · ${telemetry.volumeDb.roundToInt()} dB")
                                    telemetry.latencyMs?.let { append(" · ${it} ms") }
                                }
                                Text(
                                    text = statusLine,
                                    style = typography.labelSmall,
                                    color = colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                        Spacer(modifier = Modifier.width(12.dp))
                        Switch(
                            checked = settings.enabled,
                            onCheckedChange = onToggleMaster,
                            modifier = Modifier.testTag("aura_master_switch")
                        )
                    }

                    if (settings.enabled) {
                        val isSideA = settings.calMode == AuraCalMode.NEXT || settings.calMode == AuraCalMode.CUSTOM
                        val gainBadge = if (!settings.abMatchEnabled) {
                            stringResource(R.string.ab_status_raw)
                        } else {
                            val sign = if (telemetry.abGainDb >= 0f) "+" else ""
                            String.format(Locale.FRANCE, "%s%.1f dB", sign, telemetry.abGainDb)
                        }
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = if (isSideA) colorScheme.secondaryContainer.copy(alpha = 0.65f)
                            else colorScheme.primaryContainer.copy(alpha = 0.70f),
                            border = BorderStroke(
                                1.dp,
                                if (isSideA) colorScheme.secondary.copy(alpha = 0.55f)
                                else colorScheme.primary.copy(alpha = 0.55f)
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .clickable(onClick = onQuickToggleAB)
                                .testTag("studio_quick_ab_flip")
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Filled.CompareArrows,
                                        contentDescription = stringResource(R.string.cd_ab_quick_toggle),
                                        tint = if (isSideA) colorScheme.secondary else colorScheme.primary,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Text(
                                        text = "${if (isSideA) "A" else "B"} · $activeModeLabel" +
                                            if (telemetry.abScene.isNotBlank()) " · ${telemetry.abScene}" else "",
                                        style = typography.labelLarge,
                                        color = colorScheme.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                Text(
                                    text = gainBadge,
                                    style = typography.labelMedium.copy(fontFamily = FontFamily.Monospace),
                                    color = if (isSideA) colorScheme.secondary else colorScheme.primary,
                                    maxLines = 1
                                )
                            }
                        }
                    }

                    if (telemetry.drmDetected) {
                        Text(
                            text = "Flux DRM détecté : lecture vidéo native conservée sans altération.",
                            style = typography.bodySmall,
                            color = colorScheme.primary
                        )
                    }

                    if (telemetry.isPlaying) {
                        OutlinedButton(
                            onClick = onPauseVideos,
                            contentPadding = ButtonDefaults.ContentPadding,
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .testTag("pause_videos_button")
                        ) {
                            Icon(
                                imageVector = Icons.Filled.PauseCircle,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(stringResource(R.string.pause_videos))
                        }
                    }
                }
            }

            // 3. Espace sonore (Dolby · Aura 3D · Stéréo)
            SectionHeader(title = stringResource(R.string.sheet_section_space))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                val modes = listOf(
                    AuraSpaceMode.DOLBY to stringResource(R.string.space_dolby),
                    AuraSpaceMode.AURA to stringResource(R.string.space_aura),
                    AuraSpaceMode.STEREO to stringResource(R.string.space_stereo),
                )
                modes.forEach { (mode, label) ->
                    FilterChip(
                        selected = settings.space == mode,
                        onClick = { onSelectSpace(mode) },
                        label = {
                            Text(
                                text = label,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = colorScheme.primaryContainer,
                            selectedLabelColor = colorScheme.primary,
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("space_${mode.wireValue}")
                    )
                }
            }

            // 4. Étalonnage sonore (Sound Look)
            SectionHeader(title = stringResource(R.string.sheet_section_look))
            AuraSoundLookStrip(
                selectedLook = settings.look,
                onSelectSoundLook = onSelectSoundLook,
            )

            // 5. 3 Core Sliders (Voix · Immersion · Graves)
            SectionHeader(title = stringResource(R.string.sheet_section_audio))
            AuraSliderRow(
                label = stringResource(R.string.slider_voice),
                value = settings.voice,
                valueText = "${(settings.voice * 100).roundToInt()} %",
                onValueChange = onVoiceChange,
                testTag = "slider_voice",
            )
            AuraSliderRow(
                label = stringResource(R.string.slider_immersion),
                value = settings.immersion,
                valueText = "${(settings.immersion * 100).roundToInt()} %",
                onValueChange = onImmersionChange,
                testTag = "slider_immersion",
            )
            AuraSliderRow(
                label = stringResource(R.string.slider_bass),
                value = settings.bass,
                valueText = "${(settings.bass * 100).roundToInt()} %",
                onValueChange = onBassChange,
                testTag = "slider_bass",
            )

            // 5b. Remix Neuronal v2 (Basses Propres Tablette & Dégagement Voix / Scène)
            val isNeuralV2Active = settings.calMode == AuraCalMode.NEXT || settings.calMode == AuraCalMode.CUSTOM
            val isNeuralRemixCustom = kotlin.math.abs(settings.neuralBassDepth - 1.00f) > 0.02f ||
                kotlin.math.abs(settings.neuralVoiceRemix - 1.00f) > 0.02f
            Surface(
                shape = MaterialTheme.shapes.medium,
                color = colorScheme.surfaceVariant.copy(alpha = 0.72f),
                border = BorderStroke(
                    1.dp,
                    if (isNeuralV2Active) colorScheme.secondary.copy(alpha = 0.45f) else colorScheme.outlineVariant
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("card_neural_remix_v2")
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Memory,
                                contentDescription = stringResource(R.string.neural_remix_title),
                                tint = if (isNeuralV2Active) colorScheme.secondary else colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(18.dp)
                            )
                            Column {
                                Text(
                                    text = stringResource(R.string.neural_remix_title),
                                    style = typography.titleSmall,
                                    color = colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = stringResource(R.string.neural_remix_subtitle),
                                    style = typography.labelSmall,
                                    color = colorScheme.onSurfaceVariant,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        if (isNeuralV2Active && isNeuralRemixCustom) {
                            TextButton(
                                onClick = onResetNeuralRemix,
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("button_neural_remix_reset")
                            ) {
                                Text(
                                    text = stringResource(R.string.neural_remix_reset),
                                    style = typography.labelMedium
                                )
                            }
                        } else if (isNeuralV2Active) {
                            Surface(
                                shape = CircleShape,
                                color = colorScheme.secondaryContainer.copy(alpha = 0.75f),
                                border = BorderStroke(1.dp, colorScheme.secondary.copy(alpha = 0.45f)),
                            ) {
                                Text(
                                    text = stringResource(R.string.neural_remix_auto_badge),
                                    style = typography.labelSmall,
                                    color = colorScheme.onSecondaryContainer,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                )
                            }
                        }
                    }

                    if (isNeuralV2Active) {
                        AuraSliderRow(
                            label = stringResource(R.string.neural_remix_bass_depth),
                            value = settings.neuralBassDepth,
                            valueText = "${(settings.neuralBassDepth * 100).roundToInt()} %",
                            onValueChange = onNeuralBassDepthChange,
                            valueRange = 0f..1.5f,
                            testTag = "slider_neural_bass_depth",
                        )
                        AuraSliderRow(
                            label = stringResource(R.string.neural_remix_voice_clear),
                            value = settings.neuralVoiceRemix,
                            valueText = "${(settings.neuralVoiceRemix * 100).roundToInt()} %",
                            onValueChange = onNeuralVoiceRemixChange,
                            valueRange = 0f..1.5f,
                            testTag = "slider_neural_voice_remix",
                        )
                    } else {
                        Text(
                            text = stringResource(R.string.neural_4stem_standby),
                            style = typography.bodySmall,
                            color = colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            // 6. Collapsible Master Drawer — Mode Pro & Calibration (replié par défaut en Mode simple)
            val proSummary = buildString {
                append(activeModeLabel)
                append(" · ")
                append(stringResource(R.string.studio_drawer_pro_summary))
                if (uiState.detectedStreams.isNotEmpty()) {
                    append(" · ${uiState.detectedStreams.size} flux")
                }
            }
            StudioCollapsibleDrawer(
                title = stringResource(R.string.studio_drawer_pro_title),
                subtitle = proSummary,
                icon = Icons.Filled.Tune,
                expanded = proDrawerOpen,
                onToggle = { proDrawerOpen = !proDrawerOpen },
                testTag = "studio_drawer_pro",
            ) {
            // Auto-Calibration & Live Head Tracking Card
            AuraCalibrationWizardCard(
                settings = settings,
                isExternalOutput = telemetry.isExternalOutput,
                isLandscape = telemetry.isLandscape,
                liveHeadPose = uiState.liveHeadPose,
                onToggleRoomEq = onToggleRoomEq,
                onToggleLiveHeadTracking = onToggleLiveHeadTracking,
                onCalibrationRunningChanged = onCalibrationRunningChanged,
                onSaveCalibration = onSaveCalibration,
            )

            // 7. Collapsible Drawer 1 — Réglages fins & Scène
            val sceneSummary = buildString {
                append("Dynamique ${(settings.punch * 100).roundToInt()} % · Salle ${(settings.room * 100).roundToInt()} % · ${(settings.dist * 100).roundToInt()} cm")
                if (settings.cinema) append(" · Cinéma")
            }
            StudioCollapsibleDrawer(
                title = stringResource(R.string.studio_drawer_scene_title),
                subtitle = sceneSummary,
                icon = Icons.Filled.Tune,
                expanded = sceneDrawerOpen,
                onToggle = { sceneDrawerOpen = !sceneDrawerOpen },
                testTag = "studio_drawer_scene",
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    TogglePill(
                        label = stringResource(R.string.toggle_cinema),
                        checked = settings.cinema,
                        onCheckedChange = onToggleCinema,
                        testTag = "toggle_cinema",
                        modifier = Modifier.weight(1f)
                    )
                    TogglePill(
                        label = stringResource(R.string.toggle_loudness),
                        checked = settings.loud,
                        onCheckedChange = onToggleLoudness,
                        testTag = "toggle_loudness",
                        modifier = Modifier.weight(1f)
                    )
                }
                TogglePill(
                    label = stringResource(R.string.toggle_night_mode),
                    checked = settings.nightMode,
                    onCheckedChange = onToggleNightMode,
                    testTag = "toggle_night_mode",
                    modifier = Modifier.fillMaxWidth()
                )

                AuraSliderRow(
                    label = stringResource(R.string.slider_punch),
                    value = settings.punch,
                    valueText = "${(settings.punch * 100).roundToInt()} %",
                    onValueChange = onPunchChange,
                    testTag = "slider_punch",
                )
                AuraSliderRow(
                    label = stringResource(R.string.slider_room),
                    value = settings.room,
                    valueText = "${(settings.room * 100).roundToInt()} %",
                    onValueChange = onRoomChange,
                    testTag = "slider_room",
                )
                AuraSliderRow(
                    label = stringResource(R.string.slider_dist),
                    value = settings.dist,
                    valueRange = 0.30f..1.10f,
                    valueText = "${(settings.dist * 100).roundToInt()} cm",
                    onValueChange = onDistChange,
                    testTag = "slider_dist",
                )

                AuraSceneFineTuningSection(
                    settings = settings,
                    abScene = telemetry.abScene,
                    onSelectSceneRespiration = onSelectSceneRespiration,
                    onToggleReliefStrong = onToggleReliefStrong,
                    onToggleDolbyEnv = onToggleDolbyEnv,
                    onToggleDolbyFit = onToggleDolbyFit,
                    onToggleDolbySteer = onToggleDolbySteer,
                    onToggleHeightSound = onToggleHeightSound,
                    onTogglePathOn = onTogglePathOn,
                    onTuneGainChange = onTuneGainChange,
                    onTuneBurstChange = onTuneBurstChange,
                    onTuneEnvDbChange = onTuneEnvDbChange,
                    onImpactAttackMsChange = onImpactAttackMsChange,
                    onImpactBodyMsChange = onImpactBodyMsChange,
                )
            }

            // 8. Collapsible Drawer 2 — Labo Audio & A/B Pro
            val labSummary = buildString {
                append(activeModeLabel)
                append(" · CPU ${String.format(Locale.FRANCE, "%.0f %%", telemetry.cpuLoadPct)}")
                if (isDualBandXtc) {
                    append(" · ${telemetry.xtcUs.roundToInt()} µs")
                }
            }
            StudioCollapsibleDrawer(
                title = stringResource(R.string.studio_drawer_lab_title),
                subtitle = labSummary,
                icon = Icons.Filled.Science,
                expanded = labDrawerOpen,
                onToggle = { labDrawerOpen = !labDrawerOpen },
                testTag = "studio_drawer_lab",
            ) {
                AuraCalibrationLabCard(
                    settings = settings,
                    isExternalOutput = telemetry.isExternalOutput,
                    abGainDb = telemetry.abGainDb,
                    abScene = telemetry.abScene,
                    onQuickToggleAB = onQuickToggleAB,
                    onSelectAbRef = onSelectAbRef,
                    onToggleAbMatch = onToggleAbMatch,
                    onToggleAbLock = onToggleAbLock,
                    onToggleStrictAbReference = onToggleStrictAbReference,
                    onToggleTabS8UltraCal = onToggleTabS8UltraCal,
                    onSelectDeviceProfile = onSelectDeviceProfile,
                    onSelectCalMode = onSelectCalMode,
                    onCalVoiceBodyChange = onCalVoiceBodyChange,
                    onCalSighDetailChange = onCalSighDetailChange,
                    onCalPlaneSepChange = onCalPlaneSepChange,
                    onCalAmbClarityChange = onCalAmbClarityChange,
                    onCalSubImpactChange = onCalSubImpactChange,
                    onResetCalCustom = onResetCalCustom,
                )

                // Live Diagnostic & Telemetry CSV Export
                Surface(
                    shape = MaterialTheme.shapes.small,
                    color = colorScheme.surfaceContainerLowest,
                    border = BorderStroke(1.dp, colorScheme.outlineVariant),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(
                            text = stringResource(R.string.sheet_section_diag),
                            style = typography.titleSmall,
                            color = colorScheme.primary
                        )

                        val tierLabel = when (telemetry.qualityTier) {
                            1 -> stringResource(R.string.diag_tier_stft)
                            2 -> stringResource(R.string.diag_tier_fdn)
                            3 -> stringResource(R.string.diag_tier_xtc)
                            else -> stringResource(R.string.diag_tier_full)
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            DiagMetricPill(
                                label = stringResource(R.string.diag_cpu_label),
                                value = String.format(Locale.FRANCE, "%.1f %%", telemetry.cpuLoadPct),
                                highlight = telemetry.cpuLoadPct >= 70f,
                                modifier = Modifier.weight(1f)
                            )
                            DiagMetricPill(
                                label = stringResource(R.string.diag_crest_label),
                                value = String.format(Locale.FRANCE, "%.2f dB", telemetry.crestDropDb),
                                highlight = telemetry.crestDropDb > 0.5f,
                                modifier = Modifier.weight(1f)
                            )
                            DiagMetricPill(
                                label = stringResource(R.string.diag_harm_label),
                                value = "${(telemetry.harmonicity * 100f).roundToInt()} %",
                                highlight = false,
                                modifier = Modifier.weight(1f)
                            )
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = tierLabel,
                                style = typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                                color = if (telemetry.qualityTier > 0) colorScheme.error else colorScheme.tertiary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            val xtcTag = if (isDualBandXtc) stringResource(R.string.xtc_dual_band_short) else "XTC"
                            Text(
                                text = "$xtcTag ${telemetry.xtcUs} µs · Peak ${String.format(Locale.FRANCE, "%.1f", telemetry.truePeakDb)} dB",
                                style = typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                                color = colorScheme.onSurfaceVariant,
                                maxLines = 1
                            )
                        }

                        // [LOOP 10] Real-Time On-Device AI 4-Stem Monitor (Voix · SFX · Orchestre · Ambiance)
                        AuraNeural4StemMonitor(
                            isNextOrCustom = settings.calMode == AuraCalMode.NEXT || settings.calMode == AuraCalMode.CUSTOM,
                            stemVoice = telemetry.stemVoice,
                            stemSfx = telemetry.stemSfx,
                            stemMusic = telemetry.stemMusic,
                            stemAmb = telemetry.stemAmb,
                            neuralBackend = telemetry.neuralBackend,
                            inferenceUs = telemetry.neuralInferenceUs,
                        )

                        if (telemetry.eqSummary.isNotBlank()) {
                            Text(
                                text = telemetry.eqSummary,
                                style = typography.labelSmall,
                                color = colorScheme.secondary
                            )
                        }
                        if (telemetry.sourceSummary.isNotBlank()) {
                            Text(
                                text = "Source : ${telemetry.sourceSummary}",
                                style = typography.labelSmall,
                                color = colorScheme.onSurfaceVariant
                            )
                        }

                        OutlinedButton(
                            onClick = onExportTelemetryCsv,
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .testTag("diag_export_csv_button")
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Download,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(stringResource(R.string.diag_export_csv, telemetry.csvSampleCount))
                        }

                        if (!csvExportStatus.isNullOrBlank()) {
                            Text(
                                text = csvExportStatus,
                                style = typography.labelSmall,
                                color = colorScheme.secondary
                            )
                        }

                        if (telemetry.events.isNotEmpty()) {
                            HorizontalDivider(color = colorScheme.outlineVariant)
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                telemetry.events.take(8).forEach { line ->
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(5.dp)
                                                .clip(CircleShape)
                                                .background(colorScheme.secondary)
                                        )
                                        Text(
                                            text = line,
                                            style = typography.labelSmall,
                                            color = colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // 9. Collapsible Drawer 3 — Image & Navigateur
            val enhanceSummary = when (settings.enhance) {
                1 -> stringResource(R.string.enhance_subtle)
                2 -> stringResource(R.string.enhance_vivid)
                else -> stringResource(R.string.enhance_off)
            }
            val videoWebSummary = buildString {
                append(if (settings.adBlockEnabled) "Bouclier actif" else "Bouclier coupé")
                append(" · Rehaussement ")
                append(enhanceSummary)
                if (uiState.detectedStreams.isNotEmpty()) {
                    append(" · ${uiState.detectedStreams.size} flux")
                }
            }
            StudioCollapsibleDrawer(
                title = stringResource(R.string.studio_drawer_video_web_title),
                subtitle = videoWebSummary,
                icon = Icons.Filled.Tv,
                expanded = videoWebDrawerOpen,
                onToggle = { videoWebDrawerOpen = !videoWebDrawerOpen },
                testTag = "studio_drawer_video_web",
            ) {
                // Browser Shield, Desktop Mode & Per-site Bypass
                Surface(
                    shape = MaterialTheme.shapes.small,
                    color = colorScheme.surfaceVariant,
                    border = BorderStroke(1.dp, colorScheme.outlineVariant),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Shield,
                                    contentDescription = null,
                                    tint = if (settings.adBlockEnabled) colorScheme.tertiary else colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(18.dp)
                                )
                                Column {
                                    Text(
                                        text = stringResource(R.string.sheet_adblock_label),
                                        style = typography.bodyMedium,
                                        color = colorScheme.onSurface
                                    )
                                    Text(
                                        text = if (settings.adBlockEnabled && telemetry.blockedAdsCount > 0) {
                                            stringResource(R.string.sheet_adblock_count, telemetry.blockedAdsCount)
                                        } else {
                                            stringResource(R.string.sheet_adblock_sub)
                                        },
                                        style = typography.labelSmall,
                                        color = if (settings.adBlockEnabled && telemetry.blockedAdsCount > 0) {
                                            colorScheme.tertiary
                                        } else {
                                            colorScheme.onSurfaceVariant
                                        }
                                    )
                                }
                            }
                            Spacer(modifier = Modifier.width(8.dp))
                            Switch(
                                checked = settings.adBlockEnabled,
                                onCheckedChange = onToggleAdBlock,
                                modifier = Modifier.testTag("adblock_switch")
                            )
                        }

                        HorizontalDivider(color = colorScheme.outlineVariant)
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.DesktopWindows,
                                    contentDescription = null,
                                    tint = colorScheme.secondary,
                                    modifier = Modifier.size(18.dp)
                                )
                                Text(
                                    text = stringResource(R.string.toggle_desktop),
                                    style = typography.bodyMedium,
                                    color = colorScheme.onSurface
                                )
                            }
                            Switch(
                                checked = settings.desktopMode,
                                onCheckedChange = onToggleDesktopMode,
                                modifier = Modifier.testTag("desktop_mode_switch")
                            )
                        }

                        if (uiState.currentHost.isNotBlank()) {
                            HorizontalDivider(color = colorScheme.outlineVariant)
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = stringResource(R.string.sheet_site_bypass),
                                        style = typography.bodyMedium,
                                        color = colorScheme.onSurface
                                    )
                                    Text(
                                        text = uiState.currentHost,
                                        style = typography.labelSmall,
                                        color = colorScheme.onSurfaceVariant
                                    )
                                }
                                Switch(
                                    checked = uiState.isCurrentHostBlocked,
                                    onCheckedChange = { onToggleSiteBypass() },
                                    modifier = Modifier.testTag("site_bypass_switch")
                                )
                            }
                        }
                    }
                }

                // Video Enhance & Brightness
                Text(
                    text = stringResource(R.string.enhance_label),
                    style = typography.bodyMedium,
                    color = colorScheme.onSurfaceVariant
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    listOf(
                        0 to stringResource(R.string.enhance_off),
                        1 to stringResource(R.string.enhance_subtle),
                        2 to stringResource(R.string.enhance_vivid),
                    ).forEach { (level, label) ->
                        FilterChip(
                            selected = settings.enhance == level,
                            onClick = { onSelectEnhance(level) },
                            label = { Text(label) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = colorScheme.primaryContainer,
                                selectedLabelColor = colorScheme.primary,
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("enhance_$level")
                        )
                    }
                }

                Text(
                    text = stringResource(R.string.bright_label),
                    style = typography.bodyMedium,
                    color = colorScheme.onSurfaceVariant
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    listOf(
                        0 to stringResource(R.string.bright_normal),
                        1 to stringResource(R.string.bright_high),
                        2 to stringResource(R.string.bright_max),
                    ).forEach { (level, label) ->
                        FilterChip(
                            selected = settings.bright == level,
                            onClick = { onSelectBright(level) },
                            label = {
                                Text(
                                    text = label,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = colorScheme.primaryContainer,
                                selectedLabelColor = colorScheme.primary,
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("bright_$level")
                        )
                    }
                }

                Surface(
                    shape = MaterialTheme.shapes.small,
                    color = colorScheme.secondaryContainer.copy(alpha = 0.55f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        verticalAlignment = Alignment.Top,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Info,
                            contentDescription = null,
                            tint = colorScheme.secondary,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = stringResource(R.string.sheet_overlay_note),
                            style = typography.bodySmall,
                            color = colorScheme.onSurface
                        )
                    }
                }

                // Detected Streams
                if (uiState.detectedStreams.isNotEmpty()) {
                    Text(
                        text = stringResource(R.string.sheet_section_streams),
                        style = typography.titleSmall,
                        color = colorScheme.primary
                    )
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        uiState.detectedStreams.forEach { stream ->
                            Surface(
                                shape = MaterialTheme.shapes.small,
                                color = colorScheme.surfaceVariant,
                                border = BorderStroke(1.dp, colorScheme.outlineVariant),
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
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Filled.Movie,
                                            contentDescription = null,
                                            tint = colorScheme.primary,
                                            modifier = Modifier.size(18.dp)
                                        )
                                        Column {
                                            Text(
                                                text = "${stream.kind} · ${stream.host}",
                                                style = typography.titleSmall,
                                                color = colorScheme.onSurface,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            Text(
                                                text = stream.url,
                                                style = typography.labelSmall,
                                                color = colorScheme.onSurfaceVariant,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }
                                    TextButton(onClick = { onOpenStream(stream.url) }) {
                                        Text(stringResource(R.string.open_stream))
                                    }
                                }
                            }
                        }
                    }
                }
            }
            }
        }
    }
}

@Composable
private fun StudioCollapsibleDrawer(
    title: String,
    subtitle: String,
    icon: ImageVector,
    expanded: Boolean,
    onToggle: () -> Unit,
    testTag: String,
    content: @Composable ColumnScope.() -> Unit,
) {
    val colorScheme = MaterialTheme.colorScheme
    val typography = MaterialTheme.typography
    val chevronRotation by animateFloatAsState(
        targetValue = if (expanded) 180f else 0f,
        animationSpec = spring(),
        label = "drawer_chevron",
    )

    Surface(
        shape = MaterialTheme.shapes.medium,
        color = colorScheme.surfaceContainerLow,
        border = BorderStroke(
            1.dp,
            if (expanded) colorScheme.primary.copy(alpha = 0.45f) else colorScheme.outlineVariant
        ),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 56.dp)
                    .clickable(onClick = onToggle)
                    .padding(horizontal = 14.dp, vertical = 12.dp)
                    .testTag(testTag),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = if (expanded) colorScheme.primaryContainer else colorScheme.surfaceVariant,
                        modifier = Modifier.size(34.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = icon,
                                contentDescription = null,
                                tint = if (expanded) colorScheme.primary else colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = title,
                            style = typography.titleSmall,
                            color = colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = subtitle,
                            style = typography.labelSmall,
                            color = colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                Spacer(modifier = Modifier.width(8.dp))
                Icon(
                    imageVector = Icons.Filled.ExpandMore,
                    contentDescription = stringResource(
                        if (expanded) R.string.studio_drawer_collapse else R.string.studio_drawer_expand
                    ),
                    tint = if (expanded) colorScheme.primary else colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .size(22.dp)
                        .rotate(chevronRotation)
                )
            }

            AnimatedVisibility(
                visible = expanded,
                enter = expandVertically(animationSpec = spring()) + fadeIn(),
                exit = shrinkVertically(animationSpec = spring()) + fadeOut(),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 14.dp, end = 14.dp, bottom = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    HorizontalDivider(color = colorScheme.outlineVariant)
                    content()
                }
            }
        }
    }
}

@Composable
private fun DiagMetricPill(
    label: String,
    value: String,
    highlight: Boolean,
    modifier: Modifier = Modifier,
) {
    val colorScheme = MaterialTheme.colorScheme
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = if (highlight) colorScheme.errorContainer.copy(alpha = 0.55f) else colorScheme.surfaceVariant.copy(alpha = 0.7f),
        border = BorderStroke(1.dp, if (highlight) colorScheme.error.copy(alpha = 0.5f) else colorScheme.outlineVariant),
        modifier = modifier
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = value,
                style = MaterialTheme.typography.labelMedium.copy(fontFamily = FontFamily.Monospace),
                color = if (highlight) colorScheme.error else colorScheme.primary,
                maxLines = 1
            )
        }
    }
}

@Composable
private fun AuraNeural4StemMonitor(
    isNextOrCustom: Boolean,
    stemVoice: Float,
    stemSfx: Float,
    stemMusic: Float,
    stemAmb: Float,
    neuralBackend: String,
    inferenceUs: Long,
) {
    val colorScheme = MaterialTheme.colorScheme
    val typography = MaterialTheme.typography

    val engineBadge = when {
        neuralBackend.contains("NNAPI", ignoreCase = true) -> stringResource(R.string.neural_4stem_badge_npu)
        neuralBackend.contains("XNNPACK", ignoreCase = true) -> stringResource(R.string.neural_4stem_badge_xnn)
        neuralBackend.contains("ONNX-CPU", ignoreCase = true) -> stringResource(R.string.neural_4stem_badge_onnx_cpu)
        neuralBackend.contains("Worklet", ignoreCase = true) -> stringResource(R.string.neural_4stem_badge_web)
        else -> stringResource(R.string.neural_4stem_badge_cpu)
    }
    val isNpu = neuralBackend.contains("NNAPI", ignoreCase = true)

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = colorScheme.surfaceVariant.copy(alpha = 0.55f),
        border = BorderStroke(
            1.dp,
            if (isNextOrCustom) colorScheme.primary.copy(alpha = 0.30f) else colorScheme.outlineVariant
        ),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("neural_4stem_card")
    ) {
        Column(
            modifier = Modifier.padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = Icons.Filled.Memory,
                        contentDescription = null,
                        tint = if (isNextOrCustom) colorScheme.primary else colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = stringResource(R.string.neural_4stem_title),
                        style = typography.labelLarge,
                        color = colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                if (isNextOrCustom) {
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = if (isNpu) colorScheme.tertiaryContainer else colorScheme.primaryContainer.copy(alpha = 0.75f),
                    ) {
                        val badgeText = if (inferenceUs > 0L) {
                            "$engineBadge · ${stringResource(R.string.neural_4stem_latency_us, inferenceUs)}"
                        } else {
                            engineBadge
                        }
                        Text(
                            text = badgeText,
                            style = typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                            color = if (isNpu) colorScheme.onTertiaryContainer else colorScheme.primary,
                            maxLines = 1,
                            modifier = Modifier
                                .padding(horizontal = 7.dp, vertical = 3.dp)
                                .testTag("neural_4stem_backend_badge")
                        )
                    }
                }
            }

            if (!isNextOrCustom) {
                Text(
                    text = stringResource(R.string.neural_4stem_standby),
                    style = typography.labelSmall,
                    color = colorScheme.onSurfaceVariant
                )
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    NeuralStemBar(
                        label = stringResource(R.string.neural_4stem_voice),
                        value = stemVoice,
                        barColor = colorScheme.primary,
                        modifier = Modifier.weight(1f)
                    )
                    NeuralStemBar(
                        label = stringResource(R.string.neural_4stem_sfx),
                        value = stemSfx,
                        barColor = colorScheme.tertiary,
                        modifier = Modifier.weight(1f)
                    )
                    NeuralStemBar(
                        label = stringResource(R.string.neural_4stem_music),
                        value = stemMusic,
                        barColor = colorScheme.secondary,
                        modifier = Modifier.weight(1f)
                    )
                    NeuralStemBar(
                        label = stringResource(R.string.neural_4stem_amb),
                        value = stemAmb,
                        barColor = colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }
    }
}

@Composable
private fun NeuralStemBar(
    label: String,
    value: Float,
    barColor: androidx.compose.ui.graphics.Color,
    modifier: Modifier = Modifier,
) {
    val clamped = value.coerceIn(0f, 1f)
    val animated by animateFloatAsState(
        targetValue = clamped,
        animationSpec = spring(stiffness = 280f, dampingRatio = 0.85f),
        label = "stem_bar_$label"
    )
    val colorScheme = MaterialTheme.colorScheme
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = "${(clamped * 100f).roundToInt()}%",
                style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                color = barColor,
                maxLines = 1
            )
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(6.dp)
                .clip(RoundedCornerShape(3.dp))
                .background(colorScheme.surfaceContainerHighest)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(animated.coerceAtLeast(0.02f))
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(3.dp))
                    .background(barColor)
            )
        }
    }
}

@Composable
private fun SectionHeader(title: String) {
    Text(
        text = title,
        style = MaterialTheme.typography.titleMedium,
        color = MaterialTheme.colorScheme.primary
    )
}

@Composable
private fun TogglePill(
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    testTag: String,
    modifier: Modifier = Modifier,
) {
    val colorScheme = MaterialTheme.colorScheme
    Surface(
        shape = MaterialTheme.shapes.small,
        color = colorScheme.surfaceVariant,
        border = BorderStroke(
            1.dp,
            if (checked) colorScheme.primary.copy(alpha = 0.5f) else colorScheme.outlineVariant
        ),
        modifier = modifier
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodySmall,
                color = colorScheme.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Spacer(modifier = Modifier.width(6.dp))
            Switch(
                checked = checked,
                onCheckedChange = onCheckedChange,
                modifier = Modifier.testTag(testTag)
            )
        }
    }
}

@Composable
private fun AuraSliderRow(
    label: String,
    value: Float,
    valueText: String,
    onValueChange: (Float) -> Unit,
    testTag: String,
    valueRange: ClosedFloatingPointRange<Float> = 0f..1f,
) {
    val colorScheme = MaterialTheme.colorScheme
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodyMedium,
                color = colorScheme.onSurface
            )
            Text(
                text = valueText,
                style = MaterialTheme.typography.labelSmall,
                color = colorScheme.primary
            )
        }
        Slider(
            value = value,
            onValueChange = onValueChange,
            valueRange = valueRange,
            colors = SliderDefaults.colors(
                thumbColor = colorScheme.primary,
                activeTrackColor = colorScheme.primary,
                inactiveTrackColor = colorScheme.surfaceContainerHighest,
            ),
            modifier = Modifier
                .fillMaxWidth()
                .testTag(testTag)
        )
    }
}
