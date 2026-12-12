package com.example.ui.components

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.CompareArrows
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.SpeakerGroup
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.AuraCalMode
import com.example.data.AuraDeviceProfile
import com.example.data.AuraSceneRespiration
import com.example.data.AuraSettings
import com.example.data.AuraSoundLook
import com.example.data.LiveHeadPose
import kotlinx.coroutines.delay
import java.util.Locale

@Composable
fun AuraDspProSection(
    settings: AuraSettings,
    isExternalOutput: Boolean,
    isLandscape: Boolean,
    liveHeadPose: LiveHeadPose,
    abGainDb: Float,
    abScene: String,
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
    onSelectSoundLook: (AuraSoundLook) -> Unit,
    onSelectCalMode: (AuraCalMode) -> Unit,
    onCalVoiceBodyChange: (Float) -> Unit,
    onCalSighDetailChange: (Float) -> Unit,
    onCalPlaneSepChange: (Float) -> Unit,
    onCalAmbClarityChange: (Float) -> Unit,
    onCalSubImpactChange: (Float) -> Unit,
    onResetCalCustom: () -> Unit,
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
) {
    val colorScheme = MaterialTheme.colorScheme
    val typography = MaterialTheme.typography
    val context = LocalContext.current
    var profileCopied by remember { mutableStateOf(false) }

    LaunchedEffect(profileCopied) {
        if (profileCopied) {
            delay(1600)
            profileCopied = false
        }
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Live A/B/C Calibration Lab (v66 Pur vs Actuel vs Sur-Mesure + 5 Live Macro Sliders)
        Surface(
            shape = MaterialTheme.shapes.medium,
            color = colorScheme.surfaceVariant.copy(alpha = 0.72f),
            border = BorderStroke(1.dp, colorScheme.primary.copy(alpha = 0.45f)),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = stringResource(R.string.cal_section_title),
                    style = typography.titleMedium,
                    color = colorScheme.primary
                )

                val row1 = listOf(
                    AuraCalMode.V66 to stringResource(R.string.cal_mode_v66),
                    AuraCalMode.CURRENT to stringResource(R.string.cal_mode_current),
                )
                val row2 = listOf(
                    AuraCalMode.NEXT to stringResource(R.string.cal_mode_next),
                    AuraCalMode.CUSTOM to stringResource(R.string.cal_mode_custom),
                )
                listOf(row1, row2).forEach { pair ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        pair.forEach { (mode, label) ->
                            val isNext = mode == AuraCalMode.NEXT
                            FilterChip(
                                selected = settings.calMode == mode,
                                onClick = { onSelectCalMode(mode) },
                                label = { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = if (isNext) colorScheme.secondaryContainer else colorScheme.primaryContainer,
                                    selectedLabelColor = if (isNext) colorScheme.secondary else colorScheme.primary,
                                ),
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("cal_mode_${mode.wireValue}")
                            )
                        }
                    }
                }

                // Equal-Perceived-Loudness A/B Comparator (BS.1770)
                val isSideA = settings.calMode == AuraCalMode.NEXT || settings.calMode == AuraCalMode.CUSTOM
                val activeModeName = when (settings.calMode) {
                    AuraCalMode.V66 -> stringResource(R.string.cal_mode_v66)
                    AuraCalMode.CURRENT -> stringResource(R.string.cal_mode_current)
                    AuraCalMode.NEXT -> stringResource(R.string.cal_mode_next)
                    AuraCalMode.CUSTOM -> stringResource(R.string.cal_mode_custom)
                }
                val gainBadge = if (!settings.abMatchEnabled) {
                    stringResource(R.string.ab_status_raw)
                } else {
                    val sign = if (abGainDb >= 0f) "+" else ""
                    val statusSuffix = if (settings.abMatchLocked) " · ${stringResource(R.string.ab_status_locked)}" else ""
                    String.format(Locale.FRANCE, "%s%.1f dB%s", sign, abGainDb, statusSuffix)
                }

                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = if (isSideA) colorScheme.secondaryContainer.copy(alpha = 0.65f) else colorScheme.primaryContainer.copy(alpha = 0.72f),
                    border = BorderStroke(
                        1.dp,
                        if (isSideA) colorScheme.secondary.copy(alpha = 0.6f) else colorScheme.primary.copy(alpha = 0.6f)
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 52.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .clickable(onClick = onQuickToggleAB)
                        .testTag("ab_quick_flip_button")
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.CompareArrows,
                                contentDescription = stringResource(R.string.cd_ab_quick_toggle),
                                tint = if (isSideA) colorScheme.secondary else colorScheme.primary,
                                modifier = Modifier.size(22.dp)
                            )
                            Column {
                                Text(
                                    text = "${if (isSideA) "A" else "B"} · $activeModeName",
                                    style = typography.titleSmall,
                                    color = colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = buildString {
                                        append(stringResource(R.string.ab_flip_label))
                                        if (abScene.isNotBlank()) {
                                            append(" · ")
                                            append(abScene)
                                        }
                                    },
                                    style = typography.labelSmall,
                                    color = colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = colorScheme.surface.copy(alpha = 0.85f),
                            border = BorderStroke(1.dp, colorScheme.outlineVariant)
                        ) {
                            Text(
                                text = gainBadge,
                                style = typography.labelMedium.copy(fontFamily = FontFamily.Monospace),
                                color = if (settings.abMatchEnabled) colorScheme.secondary else colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                            )
                        }
                    }
                }

                // BS.1770 Auto-Match Switch + Lock + B-Reference Selector
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = stringResource(R.string.ab_match_auto),
                        style = typography.bodySmall,
                        color = colorScheme.onSurface,
                        modifier = Modifier.weight(1f)
                    )
                    if (settings.abMatchEnabled) {
                        FilterChip(
                            selected = settings.abMatchLocked,
                            onClick = { onToggleAbLock(!settings.abMatchLocked) },
                            leadingIcon = {
                                Icon(
                                    imageVector = if (settings.abMatchLocked) Icons.Filled.Lock else Icons.Filled.LockOpen,
                                    contentDescription = null,
                                    modifier = Modifier.size(15.dp)
                                )
                            },
                            label = {
                                Text(
                                    text = if (settings.abMatchLocked) stringResource(R.string.ab_status_locked) else stringResource(R.string.ab_match_lock),
                                    maxLines = 1
                                )
                            },
                            modifier = Modifier
                                .padding(end = 8.dp)
                                .testTag("ab_lock_chip")
                        )
                    }
                    Switch(
                        checked = settings.abMatchEnabled,
                        onCheckedChange = onToggleAbMatch,
                        modifier = Modifier.testTag("ab_match_switch")
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = stringResource(R.string.ab_ref_label),
                        style = typography.labelMedium,
                        color = colorScheme.onSurfaceVariant
                    )
                    FilterChip(
                        selected = !settings.strictAbReference && settings.abRefMode == AuraCalMode.V66,
                        onClick = {
                            if (settings.strictAbReference) onToggleStrictAbReference(false)
                            onSelectAbRef(AuraCalMode.V66)
                        },
                        label = { Text(stringResource(R.string.cal_mode_v66), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("ab_ref_v66")
                    )
                    FilterChip(
                        selected = !settings.strictAbReference && settings.abRefMode == AuraCalMode.CURRENT,
                        onClick = {
                            if (settings.strictAbReference) onToggleStrictAbReference(false)
                            onSelectAbRef(AuraCalMode.CURRENT)
                        },
                        label = { Text(stringResource(R.string.cal_mode_current), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("ab_ref_current")
                    )
                    FilterChip(
                        selected = settings.strictAbReference,
                        onClick = { onToggleStrictAbReference(!settings.strictAbReference) },
                        label = { Text(stringResource(R.string.ab_strict_ref), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = colorScheme.tertiaryContainer,
                            selectedLabelColor = colorScheme.tertiary,
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("ab_strict_ref_chip")
                    )
                }

                HorizontalDivider(color = colorScheme.outlineVariant)

                // Dedicated Samsung Galaxy Tab S8 Ultra 4-Speaker Calibration Toggle
                val s8uEffectivelyActive = settings.tabS8UltraCalEnabled &&
                    !isExternalOutput &&
                    (settings.calMode == AuraCalMode.NEXT || settings.calMode == AuraCalMode.CUSTOM)
                val s8uStatusText = when {
                    !settings.tabS8UltraCalEnabled -> stringResource(R.string.s8u_cal_status_off)
                    isExternalOutput -> stringResource(R.string.s8u_cal_status_headphones)
                    settings.calMode == AuraCalMode.V66 || settings.calMode == AuraCalMode.CURRENT ->
                        stringResource(R.string.s8u_cal_status_ref_mode)
                    else -> stringResource(R.string.s8u_cal_status_active)
                }
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = if (s8uEffectivelyActive) {
                        colorScheme.tertiaryContainer.copy(alpha = 0.55f)
                    } else {
                        colorScheme.surface.copy(alpha = 0.65f)
                    },
                    border = BorderStroke(
                        1.dp,
                        if (s8uEffectivelyActive) colorScheme.tertiary.copy(alpha = 0.6f)
                        else colorScheme.outlineVariant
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
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(
                                imageVector = Icons.Filled.SpeakerGroup,
                                contentDescription = null,
                                tint = if (s8uEffectivelyActive) colorScheme.tertiary else colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(20.dp)
                            )
                            Column {
                                Text(
                                    text = stringResource(R.string.s8u_cal_title),
                                    style = typography.titleSmall,
                                    color = colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = s8uStatusText,
                                    style = typography.labelSmall,
                                    color = if (s8uEffectivelyActive) colorScheme.tertiary else colorScheme.onSurfaceVariant,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        Switch(
                            checked = settings.tabS8UltraCalEnabled,
                            onCheckedChange = onToggleTabS8UltraCal,
                            modifier = Modifier.testTag("toggle_tab_s8u_cal")
                        )
                    }
                }

                // Hardware Acoustic Device Profile selector (Auto / Tab S8 Ultra / Generic Tablet / Headphones)
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = stringResource(R.string.device_profile_title),
                        style = typography.labelMedium,
                        color = colorScheme.onSurfaceVariant
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        val profiles = listOf(
                            AuraDeviceProfile.AUTO to stringResource(R.string.device_profile_auto),
                            AuraDeviceProfile.TAB_S8_ULTRA to stringResource(R.string.device_profile_s8u),
                            AuraDeviceProfile.GENERIC_TABLET to stringResource(R.string.device_profile_generic),
                            AuraDeviceProfile.HEADPHONES to stringResource(R.string.device_profile_headphones),
                        )
                        profiles.forEach { (profile, label) ->
                            FilterChip(
                                selected = settings.deviceProfile == profile,
                                onClick = { onSelectDeviceProfile(profile) },
                                label = { Text(label, maxLines = 1) },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = colorScheme.tertiaryContainer,
                                    selectedLabelColor = colorScheme.tertiary,
                                ),
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("device_profile_${profile.wireValue}")
                            )
                        }
                    }
                }

                HorizontalDivider(color = colorScheme.outlineVariant)

                val effVoice = settings.calVoiceBody
                val effSigh = when (settings.calMode) {
                    AuraCalMode.V66 -> 0.78f
                    AuraCalMode.CURRENT, AuraCalMode.NEXT -> 1.00f
                    AuraCalMode.CUSTOM -> settings.calSighDetail
                }
                val effPlane = when (settings.calMode) {
                    AuraCalMode.V66 -> 0.00f
                    AuraCalMode.CURRENT, AuraCalMode.NEXT -> 1.00f
                    AuraCalMode.CUSTOM -> settings.calPlaneSep
                }
                val effAmb = when (settings.calMode) {
                    AuraCalMode.V66 -> 0.86f
                    AuraCalMode.CURRENT, AuraCalMode.NEXT -> 1.00f
                    AuraCalMode.CUSTOM -> settings.calAmbClarity
                }
                val effSub = when (settings.calMode) {
                    AuraCalMode.V66 -> 0.90f
                    AuraCalMode.CURRENT, AuraCalMode.NEXT -> 1.00f
                    AuraCalMode.CUSTOM -> settings.calSubImpact
                }

                DspSliderRow(
                    label = stringResource(R.string.cal_slider_voice_body),
                    value = effVoice.coerceIn(0.50f, 1.80f),
                    valueRange = 0.50f..1.80f,
                    valueText = String.format(Locale.FRANCE, "%d %%", (effVoice.coerceIn(0.50f, 1.80f) * 100f + 0.5f).toInt()),
                    onValueChange = onCalVoiceBodyChange,
                    testTag = "slider_cal_voice_body",
                )
                DspSliderRow(
                    label = stringResource(R.string.cal_slider_sigh_detail),
                    value = effSigh.coerceIn(0.40f, 1.80f),
                    valueRange = 0.40f..1.80f,
                    valueText = String.format(Locale.FRANCE, "×%.2f", effSigh),
                    onValueChange = onCalSighDetailChange,
                    testTag = "slider_cal_sigh_detail",
                )
                DspSliderRow(
                    label = stringResource(R.string.cal_slider_plane_sep),
                    value = effPlane.coerceIn(0.50f, 1.80f),
                    valueRange = 0.50f..1.80f,
                    valueText = String.format(Locale.FRANCE, "×%.2f", effPlane),
                    onValueChange = onCalPlaneSepChange,
                    testTag = "slider_cal_plane_sep",
                )
                DspSliderRow(
                    label = stringResource(R.string.cal_slider_amb_clarity),
                    value = effAmb.coerceIn(0.50f, 1.80f),
                    valueRange = 0.50f..1.80f,
                    valueText = String.format(Locale.FRANCE, "×%.2f", effAmb),
                    onValueChange = onCalAmbClarityChange,
                    testTag = "slider_cal_amb_clarity",
                )
                DspSliderRow(
                    label = stringResource(R.string.cal_slider_sub_impact),
                    value = effSub.coerceIn(0.50f, 1.80f),
                    valueRange = 0.50f..1.80f,
                    valueText = String.format(Locale.FRANCE, "×%.2f", effSub),
                    onValueChange = onCalSubImpactChange,
                    testTag = "slider_cal_sub_impact",
                )

                val profileSummary = String.format(
                    Locale.US,
                    "%s · V:%.2f S:%.2f P:%.2f D:%.2f G:%.2f",
                    when (settings.calMode) {
                        AuraCalMode.V66 -> "v66"
                        AuraCalMode.CURRENT -> "Actuel"
                        AuraCalMode.NEXT -> "Next"
                        AuraCalMode.CUSTOM -> "Sur-Mesure"
                    },
                    effVoice,
                    effSigh,
                    effPlane,
                    effAmb,
                    effSub,
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = profileSummary,
                        style = typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                        color = colorScheme.secondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        TextButton(
                            onClick = {
                                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                cm?.setPrimaryClip(ClipData.newPlainText("Aura Calibrage", profileSummary))
                                profileCopied = true
                            },
                            modifier = Modifier.testTag("button_cal_copy")
                        ) {
                            Text(
                                stringResource(if (profileCopied) R.string.cal_copied else R.string.cal_copy_profile)
                            )
                        }
                        TextButton(
                            onClick = onResetCalCustom,
                            modifier = Modifier.testTag("button_cal_reset")
                        ) {
                            Text(stringResource(R.string.cal_reset_custom))
                        }
                    }
                }
            }
        }

        // Auto-adapted XTC, Room Auto-EQ & HRTF Calibration Assistant + Live Head Tracking
        AuraCalibrationWizardCard(
            settings = settings,
            isExternalOutput = isExternalOutput,
            isLandscape = isLandscape,
            liveHeadPose = liveHeadPose,
            onToggleRoomEq = onToggleRoomEq,
            onToggleLiveHeadTracking = onToggleLiveHeadTracking,
            onCalibrationRunningChanged = onCalibrationRunningChanged,
            onSaveCalibration = onSaveCalibration,
        )

        // Dynamic Scene Respiration (3-mode orthogonal spatial modulation)
        Surface(
            shape = MaterialTheme.shapes.medium,
            color = colorScheme.surfaceVariant.copy(alpha = 0.72f),
            border = BorderStroke(
                1.dp,
                if (settings.sceneRespiration != AuraSceneRespiration.OFF) {
                    colorScheme.secondary.copy(alpha = 0.45f)
                } else {
                    colorScheme.outlineVariant
                }
            ),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.respiration_title),
                            style = typography.titleSmall,
                            color = colorScheme.onSurface
                        )
                        Text(
                            text = stringResource(R.string.respiration_subtitle),
                            style = typography.labelSmall,
                            color = colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    if (abScene.isNotBlank()) {
                        Spacer(modifier = Modifier.width(8.dp))
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = colorScheme.surface.copy(alpha = 0.85f),
                            border = BorderStroke(1.dp, colorScheme.outlineVariant)
                        ) {
                            Text(
                                text = abScene,
                                style = typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                                color = colorScheme.secondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                            )
                        }
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    val modes = listOf(
                        AuraSceneRespiration.OFF to stringResource(R.string.respiration_off),
                        AuraSceneRespiration.NATURAL to stringResource(R.string.respiration_natural),
                        AuraSceneRespiration.SPECTACULAR to stringResource(R.string.respiration_spectacular),
                    )
                    modes.forEach { (mode, label) ->
                        FilterChip(
                            selected = settings.sceneRespiration == mode,
                            onClick = { onSelectSceneRespiration(mode) },
                            label = {
                                Text(
                                    text = label,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = colorScheme.secondaryContainer,
                                selectedLabelColor = colorScheme.secondary,
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("chip_respiration_${mode.index}")
                        )
                    }
                }
            }
        }

        // Sound Look (Étalonnage sonore DSP)
        Text(
            text = stringResource(R.string.sheet_section_look),
            style = typography.titleMedium,
            color = colorScheme.primary
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            val looks = listOf(
                AuraSoundLook.AUTO to stringResource(R.string.look_auto),
                AuraSoundLook.NONE to stringResource(R.string.look_none),
                AuraSoundLook.FANTASY to stringResource(R.string.look_fantasy),
                AuraSoundLook.ACTION to stringResource(R.string.look_action),
                AuraSoundLook.EMOTION to stringResource(R.string.look_emotion),
                AuraSoundLook.VOICE to stringResource(R.string.look_voice),
                AuraSoundLook.CONCERT to stringResource(R.string.look_concert),
            )
            looks.forEach { (look, label) ->
                FilterChip(
                    selected = settings.look == look,
                    onClick = { onSelectSoundLook(look) },
                    label = { Text(label) },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = colorScheme.primaryContainer,
                        selectedLabelColor = colorScheme.primary,
                    ),
                    modifier = Modifier.testTag("look_${look.wireValue}")
                )
            }
        }

        // Pro DSP Toggles
        Text(
            text = stringResource(R.string.sheet_section_dsp_pro),
            style = typography.titleMedium,
            color = colorScheme.primary
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            DspToggleCard(
                label = stringResource(R.string.toggle_relief_strong),
                checked = settings.reliefStrong,
                onCheckedChange = onToggleReliefStrong,
                testTag = "toggle_relief_strong",
                modifier = Modifier.weight(1f)
            )
            DspToggleCard(
                label = stringResource(R.string.toggle_dolby_env),
                checked = settings.dolbyEnv,
                onCheckedChange = onToggleDolbyEnv,
                testTag = "toggle_dolby_env",
                modifier = Modifier.weight(1f)
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            DspToggleCard(
                label = stringResource(R.string.toggle_dolby_fit),
                checked = settings.dolbyFit,
                onCheckedChange = onToggleDolbyFit,
                testTag = "toggle_dolby_fit",
                badge = stringResource(R.string.dsp_badge_web_only),
                modifier = Modifier.weight(1f)
            )
            DspToggleCard(
                label = stringResource(R.string.toggle_dolby_steer),
                checked = settings.dolbySteer,
                onCheckedChange = onToggleDolbySteer,
                testTag = "toggle_dolby_steer",
                badge = stringResource(R.string.dsp_badge_web_only),
                modifier = Modifier.weight(1f)
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            DspToggleCard(
                label = stringResource(R.string.toggle_height_sound),
                checked = settings.heightSound,
                onCheckedChange = onToggleHeightSound,
                testTag = "toggle_height_sound",
                modifier = Modifier.weight(1f)
            )
            DspToggleCard(
                label = stringResource(R.string.toggle_path_on),
                checked = settings.pathOn,
                onCheckedChange = onTogglePathOn,
                testTag = "toggle_path_on",
                badge = stringResource(R.string.dsp_badge_web_only),
                modifier = Modifier.weight(1f)
            )
        }

        // Precision DSP fine-tuning sliders
        DspSliderRow(
            label = stringResource(R.string.slider_tune_gain),
            value = settings.tuneGain,
            valueRange = 0.60f..1.60f,
            valueText = String.format(Locale.FRANCE, "×%.2f", settings.tuneGain),
            onValueChange = onTuneGainChange,
            testTag = "slider_tune_gain",
        )
        DspSliderRow(
            label = stringResource(R.string.slider_tune_burst),
            value = settings.tuneBurst,
            valueRange = 0.50f..1.90f,
            valueText = String.format(Locale.FRANCE, "×%.2f", settings.tuneBurst),
            onValueChange = onTuneBurstChange,
            testTag = "slider_tune_burst",
        )
        DspSliderRow(
            label = stringResource(R.string.slider_tune_env),
            value = settings.tuneEnvDb,
            valueRange = 0f..6.0f,
            valueText = String.format(Locale.FRANCE, "+%.1f dB", settings.tuneEnvDb),
            onValueChange = onTuneEnvDbChange,
            testTag = "slider_tune_env",
        )
        DspSliderRow(
            label = stringResource(R.string.slider_impact_attack),
            value = settings.impactAttackMs.coerceIn(3f, 10f),
            valueRange = 3f..10f,
            valueText = String.format(Locale.FRANCE, "%.1f ms", settings.impactAttackMs.coerceIn(3f, 10f)),
            onValueChange = onImpactAttackMsChange,
            testTag = "slider_impact_attack",
        )
        DspSliderRow(
            label = stringResource(R.string.slider_impact_body),
            value = settings.impactBodyMs.coerceIn(40f, 120f),
            valueRange = 40f..120f,
            valueText = String.format(Locale.FRANCE, "%.0f ms", settings.impactBodyMs.coerceIn(40f, 120f)),
            onValueChange = onImpactBodyMsChange,
            testTag = "slider_impact_body",
        )
    }
}

@Composable
private fun DspToggleCard(
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    testTag: String,
    modifier: Modifier = Modifier,
    badge: String? = null,
) {
    val colorScheme = MaterialTheme.colorScheme
    Surface(
        shape = MaterialTheme.shapes.small,
        color = colorScheme.surfaceVariant,
        border = BorderStroke(
            1.dp,
            if (checked) colorScheme.primary.copy(alpha = 0.45f) else colorScheme.outlineVariant
        ),
        modifier = modifier
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.bodySmall,
                    color = colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (badge != null) {
                    Surface(
                        shape = MaterialTheme.shapes.extraSmall,
                        color = colorScheme.secondaryContainer,
                    ) {
                        Text(
                            text = badge,
                            style = MaterialTheme.typography.labelSmall,
                            color = colorScheme.onSecondaryContainer,
                            modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp),
                        )
                    }
                }
            }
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
private fun DspSliderRow(
    label: String,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    valueText: String,
    onValueChange: (Float) -> Unit,
    testTag: String,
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
                color = colorScheme.secondary
            )
        }
        Slider(
            value = value,
            onValueChange = onValueChange,
            valueRange = valueRange,
            colors = SliderDefaults.colors(
                thumbColor = colorScheme.secondary,
                activeTrackColor = colorScheme.secondary,
                inactiveTrackColor = colorScheme.surfaceContainerHighest,
            ),
            modifier = Modifier
                .fillMaxWidth()
                .testTag(testTag)
        )
    }
}
