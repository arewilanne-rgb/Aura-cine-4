package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Speaker
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.VideoLibrary
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.AuraCalMode
import com.example.data.AuraSoundLook
import com.example.data.AuraSpaceMode
import com.example.data.AuraUiState
import com.example.data.DefaultPortals
import com.example.data.HomeTab
import com.example.data.LocalVideoItem
import com.example.data.PortalTone
import com.example.data.QuickPortal
import com.example.data.SiteFavorite
import com.example.player.formatDurationMs

@Composable
fun AuraStartHub(
    uiState: AuraUiState,
    onSelectTab: (HomeTab) -> Unit,
    onOpenUrl: (String) -> Unit,
    onOpenStudio: () -> Unit,
    onAddFavorite: (title: String, rawUrl: String) -> Boolean,
    onUpdateFavorite: (id: String, title: String, rawUrl: String) -> Boolean,
    onDeleteFavorite: (id: String) -> Unit,
    onPickLocalVideo: () -> Unit,
    onOpenLocalVideo: (LocalVideoItem) -> Unit,
    onDeleteLocalVideo: (id: String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colorScheme = MaterialTheme.colorScheme
    val typography = MaterialTheme.typography

    var showAddDialog by remember { mutableStateOf(false) }
    var editingFavorite by remember { mutableStateOf<SiteFavorite?>(null) }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(colorScheme.background),
        contentAlignment = Alignment.TopCenter
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 840.dp),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp)
        ) {
            item {
                CinemaHeroCard(
                    uiState = uiState,
                    onOpenStudio = onOpenStudio,
                )
            }

            // One-tap Resume Playback spotlight when a local movie is in progress
            val resumeCandidate = uiState.localVideos.firstOrNull { item ->
                item.durationMs > 0L &&
                    item.lastPositionMs > 3_000L &&
                    item.lastPositionMs < (item.durationMs * 0.95).toLong()
            }
            if (resumeCandidate != null) {
                item(key = "resume_spotlight_${resumeCandidate.id}") {
                    ResumePlaybackSpotlightCard(
                        item = resumeCandidate,
                        onResume = { onOpenLocalVideo(resumeCandidate) },
                    )
                }
            }

            // Segmented Tab Strip: Portails | Favoris | Hors ligne
            item {
                HomeTabStrip(
                    activeTab = uiState.activeHomeTab,
                    favoritesCount = uiState.favorites.size,
                    offlineCount = uiState.localVideos.size,
                    onSelectTab = onSelectTab,
                )
            }

            when (uiState.activeHomeTab) {
                HomeTab.PORTALS -> {
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = stringResource(R.string.home_portals_title),
                            style = typography.titleLarge,
                            color = colorScheme.onBackground,
                        )
                        Text(
                            text = stringResource(R.string.home_portals_hint),
                            style = typography.labelSmall,
                            color = colorScheme.onSurfaceVariant,
                        )
                    }
                }

                item {
                    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                        val columns = if (maxWidth >= 600.dp) 4 else 2
                        val rows = DefaultPortals.items.chunked(columns)
                        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            rows.forEach { rowItems ->
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    rowItems.forEach { portal ->
                                        PortalCard(
                                            portal = portal,
                                            onClick = { onOpenUrl(portal.url) },
                                            modifier = Modifier.weight(1f)
                                        )
                                    }
                                    repeat(columns - rowItems.size) {
                                        Spacer(modifier = Modifier.weight(1f))
                                    }
                                }
                            }
                        }
                    }
                }
                }
                HomeTab.FAVORITES -> {
                    item {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = stringResource(R.string.home_favorites_title),
                                style = typography.titleLarge,
                                color = colorScheme.onBackground,
                            )
                            FilledTonalButton(
                                onClick = { showAddDialog = true },
                                modifier = Modifier.testTag("add_favorite_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Add,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(stringResource(R.string.home_favorites_add))
                            }
                        }
                    }

                    if (uiState.favorites.isEmpty()) {
                        item {
                            EmptyFavoritesCard(onAddClick = { showAddDialog = true })
                        }
                    } else {
                        items(uiState.favorites, key = { it.id }) { fav ->
                            FavoriteSiteCard(
                                favorite = fav,
                                isBypassed = uiState.settings.blockedHosts.contains(fav.host),
                                onOpen = { onOpenUrl(fav.url) },
                                onEdit = { editingFavorite = fav },
                                onDelete = { onDeleteFavorite(fav.id) },
                            )
                        }
                    }
                }
                HomeTab.OFFLINE -> {
                    item {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = stringResource(R.string.home_offline_title),
                                style = typography.titleLarge,
                                color = colorScheme.onBackground,
                            )
                            FilledTonalButton(
                                onClick = onPickLocalVideo,
                                modifier = Modifier.testTag("pick_local_video_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.FolderOpen,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(stringResource(R.string.home_offline_pick))
                            }
                        }
                    }

                    if (uiState.localVideos.isEmpty()) {
                        item {
                            EmptyOfflineCard(onPickClick = onPickLocalVideo)
                        }
                    } else {
                        items(uiState.localVideos, key = { it.id }) { video ->
                            LocalVideoCard(
                                item = video,
                                onOpen = { onOpenLocalVideo(video) },
                                onDelete = { onDeleteLocalVideo(video.id) },
                            )
                        }
                    }
                }
            }

            item {
                Spacer(modifier = Modifier.height(24.dp))
            }
        }
    }

    if (showAddDialog) {
        FavoriteEditorDialog(
            initialTitle = "",
            initialUrl = "",
            isEditing = false,
            onDismiss = { showAddDialog = false },
            onConfirm = { title, url ->
                val ok = onAddFavorite(title, url)
                if (ok) showAddDialog = false
                ok
            }
        )
    }

    val currentEdit = editingFavorite
    if (currentEdit != null) {
        FavoriteEditorDialog(
            initialTitle = currentEdit.title,
            initialUrl = currentEdit.url,
            isEditing = true,
            onDismiss = { editingFavorite = null },
            onConfirm = { title, url ->
                val ok = onUpdateFavorite(currentEdit.id, title, url)
                if (ok) editingFavorite = null
                ok
            }
        )
    }
}

@Composable
private fun HomeTabStrip(
    activeTab: HomeTab,
    favoritesCount: Int,
    offlineCount: Int,
    onSelectTab: (HomeTab) -> Unit,
) {
    val colorScheme = MaterialTheme.colorScheme
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = colorScheme.surface,
        border = BorderStroke(1.dp, colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            HomeTabButton(
                label = stringResource(R.string.home_tab_portals),
                icon = Icons.Filled.Explore,
                selected = activeTab == HomeTab.PORTALS,
                onClick = { onSelectTab(HomeTab.PORTALS) },
                testTag = "home_tab_portals",
                modifier = Modifier.weight(1f)
            )
            HomeTabButton(
                label = if (favoritesCount > 0) {
                    "${stringResource(R.string.home_tab_favorites)} ($favoritesCount)"
                } else {
                    stringResource(R.string.home_tab_favorites)
                },
                icon = Icons.Filled.Star,
                selected = activeTab == HomeTab.FAVORITES,
                onClick = { onSelectTab(HomeTab.FAVORITES) },
                testTag = "home_tab_favorites",
                modifier = Modifier.weight(1f)
            )
            HomeTabButton(
                label = if (offlineCount > 0) {
                    "${stringResource(R.string.home_tab_offline)} ($offlineCount)"
                } else {
                    stringResource(R.string.home_tab_offline)
                },
                icon = Icons.Filled.VideoLibrary,
                selected = activeTab == HomeTab.OFFLINE,
                onClick = { onSelectTab(HomeTab.OFFLINE) },
                testTag = "home_tab_offline",
                modifier = Modifier.weight(1f)
            )
        }
    }
}

@Composable
private fun HomeTabButton(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    selected: Boolean,
    onClick: () -> Unit,
    testTag: String,
    modifier: Modifier = Modifier,
) {
    val colorScheme = MaterialTheme.colorScheme
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = if (selected) colorScheme.primaryContainer else Color.Transparent,
        border = if (selected) BorderStroke(1.dp, colorScheme.primary.copy(alpha = 0.55f)) else null,
        modifier = modifier
            .height(48.dp)
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .testTag(testTag)
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (selected) colorScheme.primary else colorScheme.onSurfaceVariant,
                modifier = Modifier.size(16.dp)
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = if (selected) colorScheme.primary else colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun EmptyOfflineCard(
    onPickClick: () -> Unit,
) {
    val colorScheme = MaterialTheme.colorScheme
    val typography = MaterialTheme.typography
    Card(
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = colorScheme.surface),
        border = BorderStroke(1.dp, colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Surface(
                shape = CircleShape,
                color = colorScheme.tertiaryContainer,
                modifier = Modifier.size(56.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Filled.Movie,
                        contentDescription = null,
                        tint = colorScheme.tertiary,
                        modifier = Modifier.size(28.dp)
                    )
                }
            }
            Text(
                text = stringResource(R.string.home_offline_empty_title),
                style = typography.titleLarge,
                color = colorScheme.onSurface
            )
            Text(
                text = stringResource(R.string.home_offline_empty_body),
                style = typography.bodyMedium,
                color = colorScheme.onSurfaceVariant
            )
            Spacer(modifier = Modifier.height(4.dp))
            Button(
                onClick = onPickClick,
                modifier = Modifier.testTag("empty_pick_local_video_button")
            ) {
                Icon(
                    imageVector = Icons.Filled.FolderOpen,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(stringResource(R.string.home_offline_pick))
            }
        }
    }
}

@Composable
private fun LocalVideoCard(
    item: LocalVideoItem,
    onOpen: () -> Unit,
    onDelete: () -> Unit,
) {
    val colorScheme = MaterialTheme.colorScheme
    val typography = MaterialTheme.typography
    val formatTag = item.mimeType.substringAfter('/', "vidéo").uppercase()

    Card(
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(containerColor = colorScheme.surface),
        border = BorderStroke(1.dp, colorScheme.outlineVariant),
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.medium)
            .clickable(onClick = onOpen)
            .testTag("local_video_item_${item.id}")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 14.dp, top = 10.dp, bottom = 10.dp, end = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = colorScheme.tertiaryContainer,
                modifier = Modifier.size(44.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Filled.PlayArrow,
                        contentDescription = null,
                        tint = colorScheme.tertiary,
                        modifier = Modifier.size(24.dp)
                    )
                }
            }

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    text = item.title,
                    style = typography.titleMedium,
                    color = colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                val hasResume = item.durationMs > 0L && item.lastPositionMs > 3_000L
                val subtitleText = if (hasResume) {
                    stringResource(
                        R.string.home_offline_resume,
                        formatDurationMs(item.lastPositionMs),
                        formatDurationMs(item.durationMs),
                    ) + " · $formatTag"
                } else {
                    "${stringResource(R.string.home_offline_badge)} · $formatTag"
                }
                Text(
                    text = subtitleText,
                    style = typography.labelSmall,
                    color = if (hasResume) colorScheme.tertiary else colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (hasResume) {
                    LinearProgressIndicator(
                        progress = {
                            (item.lastPositionMs.toFloat() / item.durationMs.toFloat()).coerceIn(0.02f, 1f)
                        },
                        color = colorScheme.tertiary,
                        trackColor = colorScheme.surfaceVariant,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(3.dp)
                            .clip(RoundedCornerShape(2.dp))
                    )
                }
            }

            IconButton(
                onClick = onDelete,
                modifier = Modifier.testTag("local_video_delete_${item.id}")
            ) {
                Icon(
                    imageVector = Icons.Filled.DeleteOutline,
                    contentDescription = stringResource(R.string.cd_delete_local_video),
                    tint = colorScheme.error
                )
            }
        }
    }
}

@Composable
private fun EmptyFavoritesCard(
    onAddClick: () -> Unit,
) {
    val colorScheme = MaterialTheme.colorScheme
    val typography = MaterialTheme.typography
    Card(
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = colorScheme.surface),
        border = BorderStroke(1.dp, colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Surface(
                shape = CircleShape,
                color = colorScheme.primaryContainer,
                modifier = Modifier.size(56.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Filled.Star,
                        contentDescription = null,
                        tint = colorScheme.primary,
                        modifier = Modifier.size(28.dp)
                    )
                }
            }
            Text(
                text = stringResource(R.string.home_favorites_empty_title),
                style = typography.titleLarge,
                color = colorScheme.onSurface
            )
            Text(
                text = stringResource(R.string.home_favorites_empty_body),
                style = typography.bodyMedium,
                color = colorScheme.onSurfaceVariant
            )
            Spacer(modifier = Modifier.height(4.dp))
            Button(
                onClick = onAddClick,
                modifier = Modifier.testTag("empty_add_favorite_button")
            ) {
                Icon(
                    imageVector = Icons.Filled.Add,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(stringResource(R.string.dialog_favorite_add_title))
            }
        }
    }
}

@Composable
private fun FavoriteSiteCard(
    favorite: SiteFavorite,
    isBypassed: Boolean,
    onOpen: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    val colorScheme = MaterialTheme.colorScheme
    val typography = MaterialTheme.typography
    val initial = favorite.title.trim().firstOrNull()?.uppercaseChar()?.toString() ?: "★"

    Card(
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(containerColor = colorScheme.surface),
        border = BorderStroke(1.dp, colorScheme.outlineVariant),
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.medium)
            .clickable(onClick = onOpen)
            .testTag("favorite_item_${favorite.id}")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 14.dp, top = 10.dp, bottom = 10.dp, end = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = colorScheme.primaryContainer,
                modifier = Modifier.size(42.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Text(
                        text = initial,
                        style = typography.titleLarge,
                        color = colorScheme.primary
                    )
                }
            }

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = favorite.title,
                        style = typography.titleMedium,
                        color = colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    if (isBypassed) {
                        Surface(
                            shape = CircleShape,
                            color = colorScheme.errorContainer
                        ) {
                            Text(
                                text = stringResource(R.string.status_bypassed),
                                style = typography.labelSmall,
                                color = colorScheme.error,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                            )
                        }
                    }
                }
                Text(
                    text = favorite.host.ifBlank { favorite.url },
                    style = typography.labelSmall,
                    color = colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            IconButton(
                onClick = onEdit,
                modifier = Modifier.testTag("favorite_edit_${favorite.id}")
            ) {
                Icon(
                    imageVector = Icons.Filled.Edit,
                    contentDescription = stringResource(R.string.cd_edit_favorite),
                    tint = colorScheme.onSurfaceVariant
                )
            }
            IconButton(
                onClick = onDelete,
                modifier = Modifier.testTag("favorite_delete_${favorite.id}")
            ) {
                Icon(
                    imageVector = Icons.Filled.DeleteOutline,
                    contentDescription = stringResource(R.string.cd_delete_favorite),
                    tint = colorScheme.error
                )
            }
        }
    }
}

@Composable
private fun FavoriteEditorDialog(
    initialTitle: String,
    initialUrl: String,
    isEditing: Boolean,
    onDismiss: () -> Unit,
    onConfirm: (title: String, url: String) -> Boolean,
) {
    var title by remember(initialTitle) { mutableStateOf(initialTitle) }
    var url by remember(initialUrl) { mutableStateOf(initialUrl) }
    var invalidUrl by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = stringResource(
                    if (isEditing) R.string.dialog_favorite_edit_title
                    else R.string.dialog_favorite_add_title
                )
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = { Text(stringResource(R.string.dialog_favorite_name)) },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("favorite_title_input")
                )
                OutlinedTextField(
                    value = url,
                    onValueChange = {
                        url = it
                        invalidUrl = false
                    },
                    label = { Text(stringResource(R.string.dialog_favorite_url)) },
                    isError = invalidUrl,
                    supportingText = if (invalidUrl) {
                        { Text("Saisissez une adresse web valide (ex. https://arte.tv)") }
                    } else null,
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("favorite_url_input")
                )
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val saved = onConfirm(title, url)
                    if (!saved) invalidUrl = true
                },
                modifier = Modifier.testTag("favorite_save_button")
            ) {
                Text(stringResource(R.string.dialog_save))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.dialog_cancel))
            }
        }
    )
}

@Composable
private fun CinemaHeroCard(
    uiState: AuraUiState,
    onOpenStudio: () -> Unit,
) {
    val colorScheme = MaterialTheme.colorScheme
    val typography = MaterialTheme.typography
    val spaceLabel = when (uiState.settings.space) {
        AuraSpaceMode.DOLBY -> stringResource(R.string.space_dolby)
        AuraSpaceMode.AURA -> stringResource(R.string.space_aura)
        AuraSpaceMode.STEREO -> stringResource(R.string.space_stereo)
    }
    val lookLabel = when (uiState.settings.look) {
        AuraSoundLook.AUTO -> stringResource(R.string.look_auto)
        AuraSoundLook.NONE -> stringResource(R.string.look_none)
        AuraSoundLook.FANTASY -> stringResource(R.string.look_fantasy)
        AuraSoundLook.ACTION -> stringResource(R.string.look_action)
        AuraSoundLook.EMOTION -> stringResource(R.string.look_emotion)
        AuraSoundLook.VOICE -> stringResource(R.string.look_voice)
        AuraSoundLook.CONCERT -> stringResource(R.string.look_concert)
    }
    val outputLabel = if (uiState.telemetry.isExternalOutput) {
        stringResource(R.string.output_external)
    } else {
        stringResource(R.string.output_speakers)
    }

    Card(
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = colorScheme.surface),
        border = BorderStroke(1.dp, colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(16f / 9f)
            ) {
                Image(
                    painter = painterResource(id = R.drawable.img_aura_cinema_hero_1796752469288),
                    contentDescription = stringResource(R.string.cd_hero_banner),
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            Brush.verticalGradient(
                                colors = listOf(
                                    Color.Transparent,
                                    colorScheme.background.copy(alpha = 0.55f),
                                    colorScheme.surface
                                )
                            )
                        )
                )

                Surface(
                    shape = CircleShape,
                    color = colorScheme.background.copy(alpha = 0.78f),
                    border = BorderStroke(
                        1.dp,
                        if (uiState.settings.enabled) colorScheme.primary.copy(alpha = 0.55f)
                        else colorScheme.outline
                    ),
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(14.dp)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(8.dp)
                                .clip(CircleShape)
                                .background(
                                    if (uiState.settings.enabled) colorScheme.tertiary
                                    else colorScheme.onSurfaceVariant
                                )
                        )
                        Text(
                            text = if (uiState.settings.enabled) {
                                stringResource(R.string.home_engine_title)
                            } else {
                                stringResource(R.string.status_off)
                            },
                            style = typography.labelMedium,
                            color = colorScheme.onSurface
                        )
                    }
                }

                Column(
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(horizontal = 18.dp, vertical = 14.dp)
                ) {
                    Text(
                        text = stringResource(R.string.app_name),
                        style = typography.displaySmall,
                        color = colorScheme.onSurface
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = stringResource(R.string.home_subtitle),
                        style = typography.bodyMedium,
                        color = colorScheme.onSurfaceVariant
                    )
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = colorScheme.primaryContainer,
                        modifier = Modifier.size(40.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = if (uiState.telemetry.isExternalOutput) {
                                    Icons.Filled.Headphones
                                } else {
                                    Icons.Filled.Speaker
                                },
                                contentDescription = null,
                                tint = colorScheme.primary,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                    val isDualBandSpeaker = uiState.settings.enabled &&
                        !uiState.telemetry.isExternalOutput &&
                        (uiState.settings.calMode == AuraCalMode.NEXT || uiState.settings.calMode == AuraCalMode.CUSTOM) &&
                        uiState.settings.space != AuraSpaceMode.STEREO
                    val primarySummary = if (isDualBandSpeaker) {
                        "$spaceLabel · $lookLabel · ${stringResource(R.string.xtc_dual_band_short)}"
                    } else {
                        "$spaceLabel · $lookLabel · $outputLabel"
                    }
                    Column {
                        Text(
                            text = primarySummary,
                            style = typography.titleSmall,
                            color = colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "Voix ${(uiState.settings.voice * 100).toInt()}% · Immersion ${(uiState.settings.immersion * 100).toInt()}% · Graves ${(uiState.settings.bass * 100).toInt()}%",
                            style = typography.labelSmall,
                            color = colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                Spacer(modifier = Modifier.width(10.dp))

                FilledTonalButton(
                    onClick = onOpenStudio,
                    modifier = Modifier.testTag("home_open_studio_button")
                ) {
                    Icon(
                        imageVector = Icons.Filled.Tune,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Studio")
                }
            }
        }
    }
}

@Composable
private fun ResumePlaybackSpotlightCard(
    item: LocalVideoItem,
    onResume: () -> Unit,
) {
    val colorScheme = MaterialTheme.colorScheme
    val typography = MaterialTheme.typography
    val progress = (item.lastPositionMs.toFloat() / item.durationMs.coerceAtLeast(1L).toFloat())
        .coerceIn(0.02f, 1f)

    Card(
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = colorScheme.surface),
        border = BorderStroke(1.dp, colorScheme.primary.copy(alpha = 0.45f)),
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.large)
            .clickable(onClick = onResume)
            .testTag("home_resume_video_card"),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.weight(1f),
                ) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = colorScheme.primaryContainer,
                        modifier = Modifier.size(42.dp),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Filled.PlayArrow,
                                contentDescription = null,
                                tint = colorScheme.primary,
                                modifier = Modifier.size(24.dp),
                            )
                        }
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = stringResource(R.string.home_resume_title),
                            style = typography.labelSmall,
                            color = colorScheme.primary,
                            maxLines = 1,
                        )
                        Text(
                            text = item.title,
                            style = typography.titleMedium,
                            color = colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = "${formatDurationMs(item.lastPositionMs)} / ${formatDurationMs(item.durationMs)}",
                            style = typography.labelSmall,
                            color = colorScheme.onSurfaceVariant,
                            maxLines = 1,
                        )
                    }
                }
                Spacer(modifier = Modifier.width(10.dp))
                FilledTonalButton(
                    onClick = onResume,
                    modifier = Modifier.testTag("home_resume_video_cta"),
                ) {
                    Text(stringResource(R.string.home_resume_cta))
                }
            }

            LinearProgressIndicator(
                progress = { progress },
                color = colorScheme.primary,
                trackColor = colorScheme.surfaceVariant,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(4.dp)
                    .clip(RoundedCornerShape(2.dp)),
            )
        }
    }
}

@Composable
private fun PortalCard(
    portal: QuickPortal,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colorScheme = MaterialTheme.colorScheme
    val typography = MaterialTheme.typography

    val (badgeBg, badgeTint) = when (portal.tone) {
        PortalTone.AMBER -> colorScheme.primaryContainer to colorScheme.primary
        PortalTone.BLUE -> colorScheme.secondaryContainer to colorScheme.secondary
        PortalTone.EMERALD -> colorScheme.tertiaryContainer to colorScheme.tertiary
        PortalTone.ROSE -> colorScheme.errorContainer to colorScheme.error
    }

    Card(
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(containerColor = colorScheme.surface),
        border = BorderStroke(1.dp, colorScheme.outlineVariant),
        modifier = modifier
            .clip(MaterialTheme.shapes.medium)
            .clickable(onClick = onClick)
            .testTag("portal_${portal.name.lowercase().replace(".", "_")}")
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
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = badgeBg,
                    modifier = Modifier.size(36.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = if (portal.name == "Google") {
                                Icons.Filled.GraphicEq
                            } else {
                                Icons.Filled.PlayArrow
                            },
                            contentDescription = null,
                            tint = badgeTint,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowForward,
                    contentDescription = null,
                    tint = colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(16.dp)
                )
            }

            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = portal.name,
                    style = typography.titleMedium,
                    color = colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = portal.subtitle,
                    style = typography.bodySmall,
                    color = colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}
