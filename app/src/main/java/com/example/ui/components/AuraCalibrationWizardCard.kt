package com.example.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.AuraSettings
import com.example.data.AuraSpaceMode
import com.example.player.CalibrationAudioEngine
import kotlinx.coroutines.delay
import java.util.Locale
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Interactive 10–15 s XTC & HRTF Calibration Assistant integrated into Studio Aura Ciné.
 * Uses [CalibrationAudioEngine] to play real-time stereo cues even with no video playing,
 * lets the user tune speaker geometry & compare the 3 HRTF profiles, and persists to DataStore.
 */
@Composable
fun AuraCalibrationWizardCard(
    settings: AuraSettings,
    isLandscape: Boolean,
    onSaveCalibration: (distMeters: Float, spkHalfMeters: Float, hrtfProfile: Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colorScheme = MaterialTheme.colorScheme
    val typography = MaterialTheme.typography

    val defaultSpkHalf = if (isLandscape) 0.159f else 0.155f
    val suggestedHrtf = when {
        settings.space == AuraSpaceMode.AURA -> 2
        settings.cinema -> 1
        else -> 0
    }

    var expanded by remember { mutableStateOf(false) }
    var draftDist by remember(settings.dist) { mutableFloatStateOf(settings.dist.coerceIn(0.30f, 1.10f)) }
    var draftSpkHalf by remember(settings.spkHalfMeters, defaultSpkHalf) {
        mutableFloatStateOf(
            if (settings.spkHalfMeters > 0.05f) settings.spkHalfMeters.coerceIn(0.10f, 0.22f)
            else defaultSpkHalf
        )
    }
    var draftHrtf by remember(settings.hrtfProfile) { mutableIntStateOf(settings.hrtfProfile.coerceIn(-1, 2)) }
    var playingMode by remember { mutableStateOf<CalibrationAudioEngine.Mode?>(null) }
    var savedBanner by remember { mutableStateOf(false) }

    val context = androidx.compose.ui.platform.LocalContext.current
    val engine = remember(context) { CalibrationAudioEngine(context.applicationContext) }

    // Always stop & release AudioTrack when card collapses or sheet dismisses
    DisposableEffect(Unit) {
        onDispose {
            engine.release()
        }
    }

    LaunchedEffect(expanded) {
        if (!expanded && playingMode != null) {
            engine.stop()
            playingMode = null
        }
    }

    LaunchedEffect(savedBanner) {
        if (savedBanner) {
            delay(2000)
            savedBanner = false
        }
    }

    // Live-update parameters while test cue is playing
    val effectivePreviewHrtf = if (draftHrtf in 0..2) draftHrtf else suggestedHrtf
    LaunchedEffect(playingMode, draftDist, draftSpkHalf, effectivePreviewHrtf) {
        val active = playingMode ?: return@LaunchedEffect
        engine.updateParameters(
            mode = active,
            distMeters = draftDist,
            spkHalfMeters = draftSpkHalf,
            hrtfProfile = effectivePreviewHrtf,
        )
    }

    // Physical dipole XTC delay preview (matches Spatial.kt exactly)
    val rNear = hypot(max(0.02, draftSpkHalf.toDouble() - 0.0875), draftDist.toDouble())
    val rFar = hypot(draftSpkHalf.toDouble() + 0.0875, draftDist.toDouble())
    val xtcMicros = (((rFar - rNear) / 343.0).coerceIn(0.00007, 0.00042) * 1_000_000.0).roundToInt()

    Surface(
        shape = MaterialTheme.shapes.medium,
        color = colorScheme.surfaceVariant.copy(alpha = 0.72f),
        border = BorderStroke(
            1.dp,
            if (expanded) colorScheme.secondary.copy(alpha = 0.6f) else colorScheme.outlineVariant
        ),
        modifier = modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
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
                        imageVector = Icons.Filled.Tune,
                        contentDescription = null,
                        tint = colorScheme.secondary,
                        modifier = Modifier.size(20.dp)
                    )
                    Column {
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
                Spacer(modifier = Modifier.width(8.dp))
                TextButton(
                    onClick = { expanded = !expanded },
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("cal_wizard_toggle")
                ) {
                    Text(
                        text = stringResource(
                            if (expanded) R.string.cal_wizard_close else R.string.cal_wizard_open
                        )
                    )
                }
            }

            AnimatedVisibility(visible = expanded) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    HorizontalDivider(color = colorScheme.outlineVariant)

                    // STEP 1: XTC Speakers geometry
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = stringResource(R.string.cal_wizard_step1),
                            style = typography.labelLarge,
                            color = colorScheme.primary,
                            modifier = Modifier.weight(1f)
                        )
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = colorScheme.surface.copy(alpha = 0.85f),
                            border = BorderStroke(1.dp, colorScheme.outlineVariant)
                        ) {
                            Text(
                                text = "XTC ${xtcMicros} µs",
                                style = typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                                color = colorScheme.secondary,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                            )
                        }
                    }

                    // Distance slider (30–110 cm)
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = stringResource(R.string.slider_dist),
                                style = typography.bodySmall,
                                color = colorScheme.onSurface
                            )
                            Text(
                                text = "${(draftDist * 100f).roundToInt()} cm",
                                style = typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                                color = colorScheme.primary
                            )
                        }
                        Slider(
                            value = draftDist,
                            onValueChange = { draftDist = it },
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

                    // Speaker half-spacing slider (10–22 cm)
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = stringResource(R.string.cal_wizard_spk_half),
                                style = typography.bodySmall,
                                color = colorScheme.onSurface
                            )
                            Text(
                                text = String.format(Locale.FRANCE, "%.1f cm", draftSpkHalf * 100f),
                                style = typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                                color = colorScheme.secondary
                            )
                        }
                        Slider(
                            value = draftSpkHalf,
                            onValueChange = { draftSpkHalf = it },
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

                    val isXtcPlaying = playingMode == CalibrationAudioEngine.Mode.XTC_SPEAKERS
                    FilledTonalButton(
                        onClick = {
                            if (isXtcPlaying) {
                                engine.stop()
                                playingMode = null
                            } else {
                                playingMode = CalibrationAudioEngine.Mode.XTC_SPEAKERS
                                engine.start(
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

                    // STEP 2: 3-Profile HRTF Headphones listening selector
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Headphones,
                            contentDescription = null,
                            tint = colorScheme.primary,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = stringResource(R.string.cal_wizard_step2),
                            style = typography.labelLarge,
                            color = colorScheme.primary
                        )
                    }

                    val suggestionTag = stringResource(R.string.cal_hrtf_suggestion)
                    val hrtfRow1 = listOf(
                        -1 to stringResource(R.string.cal_hrtf_auto),
                        0 to stringResource(R.string.cal_hrtf_p0),
                    )
                    val hrtfRow2 = listOf(
                        1 to stringResource(R.string.cal_hrtf_p1),
                        2 to stringResource(R.string.cal_hrtf_p2),
                    )
                    listOf(hrtfRow1, hrtfRow2).forEach { pair ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            pair.forEach { (profId, baseLabel) ->
                                val isSuggested = profId == suggestedHrtf
                                val displayLabel = if (isSuggested) "$baseLabel · $suggestionTag" else baseLabel
                                FilterChip(
                                    selected = draftHrtf == profId,
                                    onClick = { draftHrtf = profId },
                                    label = {
                                        Text(
                                            text = displayLabel,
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
                                        .testTag("cal_hrtf_chip_$profId")
                                )
                            }
                        }
                    }

                    val isHrtfPlaying = playingMode == CalibrationAudioEngine.Mode.HRTF_HEADPHONES
                    FilledTonalButton(
                        onClick = {
                            if (isHrtfPlaying) {
                                engine.stop()
                                playingMode = null
                            } else {
                                playingMode = CalibrationAudioEngine.Mode.HRTF_HEADPHONES
                                engine.start(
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

                    // Save to DataStore
                    Button(
                        onClick = {
                            engine.stop()
                            playingMode = null
                            onSaveCalibration(draftDist, draftSpkHalf, draftHrtf)
                            savedBanner = true
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("cal_wizard_save")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.CheckCircle,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = stringResource(
                                if (savedBanner) R.string.cal_wizard_saved else R.string.cal_wizard_save
                            )
                        )
                    }
                }
            }
        }
    }
}
