package com.example.player

import androidx.annotation.OptIn
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Audiotrack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material.icons.filled.Subtitles
import androidx.compose.material.icons.filled.SubtitlesOff
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import com.example.R
import java.util.Locale

private data class TrackOption(
    val group: Tracks.Group,
    val trackIndex: Int,
    val title: String,
    val subtitle: String,
    val isSelected: Boolean,
)

@OptIn(UnstableApi::class)
@kotlin.OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AuraTrackPickerSheet(
    tracks: Tracks,
    subtitlesDisabled: Boolean,
    subtitleScale: Int = 1,
    onSelectSubtitleScale: (Int) -> Unit = {},
    onSelectAudio: (Tracks.Group, Int) -> Unit,
    onSelectSubtitle: (Tracks.Group, Int) -> Unit,
    onDisableSubtitles: () -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val colorScheme = MaterialTheme.colorScheme
    val typography = MaterialTheme.typography

    val audioOptions = buildTrackOptions(tracks, C.TRACK_TYPE_AUDIO)
    val subtitleOptions = buildTrackOptions(tracks, C.TRACK_TYPE_TEXT)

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
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text(
                text = stringResource(R.string.native_tracks_title),
                style = typography.headlineSmall,
                color = colorScheme.onSurface,
            )

            // Audio tracks section
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    imageVector = Icons.Filled.Audiotrack,
                    contentDescription = null,
                    tint = colorScheme.primary,
                    modifier = Modifier.size(20.dp),
                )
                Text(
                    text = stringResource(R.string.native_tracks_audio),
                    style = typography.titleMedium,
                    color = colorScheme.primary,
                )
            }

            if (audioOptions.isEmpty()) {
                Text(
                    text = stringResource(R.string.native_tracks_none),
                    style = typography.bodyMedium,
                    color = colorScheme.onSurfaceVariant,
                )
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    audioOptions.forEachIndexed { idx, opt ->
                        TrackOptionRow(
                            title = opt.title,
                            subtitle = opt.subtitle,
                            selected = opt.isSelected,
                            onClick = {
                                onSelectAudio(opt.group, opt.trackIndex)
                                onDismiss()
                            },
                            testTag = "audio_track_option_$idx",
                        )
                    }
                }
            }

            HorizontalDivider(color = colorScheme.outlineVariant)

            // Subtitles section
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    imageVector = Icons.Filled.Subtitles,
                    contentDescription = null,
                    tint = colorScheme.secondary,
                    modifier = Modifier.size(20.dp),
                )
                Text(
                    text = stringResource(R.string.native_tracks_subtitles),
                    style = typography.titleMedium,
                    color = colorScheme.secondary,
                )
            }

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val noneSelected = subtitlesDisabled || subtitleOptions.none { it.isSelected }
                TrackOptionRow(
                    title = stringResource(R.string.native_subtitles_off),
                    subtitle = "",
                    selected = noneSelected,
                    leadingIcon = Icons.Filled.SubtitlesOff,
                    onClick = {
                        onDisableSubtitles()
                        onDismiss()
                    },
                    testTag = "subtitle_track_off",
                )

                subtitleOptions.forEachIndexed { idx, opt ->
                    TrackOptionRow(
                        title = opt.title,
                        subtitle = opt.subtitle,
                        selected = !subtitlesDisabled && opt.isSelected,
                        onClick = {
                            onSelectSubtitle(opt.group, opt.trackIndex)
                            onDismiss()
                        },
                        testTag = "subtitle_track_option_$idx",
                    )
                }
            }

            // Subtitle text scale selector (Petit · Normal · Grand)
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = stringResource(R.string.native_subtitles_size),
                    style = typography.labelLarge,
                    color = colorScheme.onSurfaceVariant,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    val scales = listOf(
                        0 to stringResource(R.string.native_subtitles_small),
                        1 to stringResource(R.string.native_subtitles_normal),
                        2 to stringResource(R.string.native_subtitles_large),
                    )
                    scales.forEach { (scaleIdx, scaleLabel) ->
                        val selected = subtitleScale == scaleIdx
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = if (selected) colorScheme.secondaryContainer else colorScheme.surfaceVariant,
                            border = BorderStroke(
                                1.dp,
                                if (selected) colorScheme.secondary else colorScheme.outlineVariant,
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .clickable { onSelectSubtitleScale(scaleIdx) }
                                .testTag("subtitle_scale_$scaleIdx"),
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 10.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.Center,
                            ) {
                                Text(
                                    text = scaleLabel,
                                    style = typography.labelLarge,
                                    color = if (selected) colorScheme.secondary else colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TrackOptionRow(
    title: String,
    subtitle: String,
    selected: Boolean,
    onClick: () -> Unit,
    testTag: String,
    leadingIcon: androidx.compose.ui.graphics.vector.ImageVector? = null,
) {
    val colorScheme = MaterialTheme.colorScheme
    val typography = MaterialTheme.typography

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = if (selected) colorScheme.primaryContainer.copy(alpha = 0.65f) else colorScheme.surfaceVariant,
        border = BorderStroke(
            1.dp,
            if (selected) colorScheme.primary.copy(alpha = 0.65f) else colorScheme.outlineVariant,
        ),
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .testTag(testTag),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.weight(1f),
            ) {
                if (leadingIcon != null) {
                    Icon(
                        imageVector = leadingIcon,
                        contentDescription = null,
                        tint = if (selected) colorScheme.primary else colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(modifier = Modifier.width(10.dp))
                }
                Column {
                    Text(
                        text = title,
                        style = typography.bodyLarge,
                        color = colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (subtitle.isNotBlank()) {
                        Text(
                            text = subtitle,
                            style = typography.labelSmall,
                            color = colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            Spacer(modifier = Modifier.width(10.dp))
            Icon(
                imageVector = if (selected) Icons.Filled.CheckCircle else Icons.Filled.RadioButtonUnchecked,
                contentDescription = null,
                tint = if (selected) colorScheme.primary else colorScheme.onSurfaceVariant,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

@OptIn(UnstableApi::class)
private fun buildTrackOptions(tracks: Tracks, trackType: Int): List<TrackOption> {
    val result = mutableListOf<TrackOption>()
    var counter = 1
    for (group in tracks.groups) {
        if (group.type != trackType) continue
        for (trackIdx in 0 until group.length) {
            if (!group.isTrackSupported(trackIdx)) continue
            val fmt = group.getTrackFormat(trackIdx)
            val title = formatTrackTitle(fmt, trackType, counter)
            val subtitle = formatTrackSubtitle(fmt, trackType)
            result.add(
                TrackOption(
                    group = group,
                    trackIndex = trackIdx,
                    title = title,
                    subtitle = subtitle,
                    isSelected = group.isTrackSelected(trackIdx),
                )
            )
            counter++
        }
    }
    return result
}

private fun formatTrackTitle(format: Format, trackType: Int, index: Int): String {
    val label = format.label?.trim().orEmpty()
    val langCode = format.language?.trim().orEmpty()
    val langDisplay = if (langCode.isNotEmpty() && !langCode.equals("und", ignoreCase = true)) {
        runCatching {
            Locale.forLanguageTag(langCode).getDisplayLanguage(Locale.FRANCE)
                .replaceFirstChar { if (it.isLowerCase()) it.titlecase(Locale.FRANCE) else it.toString() }
        }.getOrDefault(langCode.uppercase(Locale.FRANCE))
    } else {
        ""
    }
    return when {
        label.isNotEmpty() && langDisplay.isNotEmpty() && !label.contains(langDisplay, ignoreCase = true) ->
            "$langDisplay · $label"
        label.isNotEmpty() -> label
        langDisplay.isNotEmpty() -> langDisplay
        trackType == C.TRACK_TYPE_AUDIO -> "Piste audio $index"
        else -> "Sous-titres $index"
    }
}

private fun formatTrackSubtitle(format: Format, trackType: Int): String {
    if (trackType == C.TRACK_TYPE_AUDIO) {
        val parts = mutableListOf<String>()
        when (format.channelCount) {
            1 -> parts.add("Mono")
            2 -> parts.add("Stéréo 2.0")
            6 -> parts.add("Surround 5.1")
            8 -> parts.add("Surround 7.1")
            else -> if (format.channelCount > 0) parts.add("${format.channelCount} canaux")
        }
        format.sampleMimeType?.substringAfter('/')?.uppercase(Locale.US)?.let { parts.add(it) }
        if (format.bitrate > 0) {
            parts.add("${format.bitrate / 1000} kbps")
        }
        return parts.joinToString(" · ")
    }
    return format.sampleMimeType?.substringAfter('/')?.uppercase(Locale.US).orEmpty()
}
