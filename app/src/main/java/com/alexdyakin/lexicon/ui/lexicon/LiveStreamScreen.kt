package com.alexdyakin.lexicon.ui.lexicon

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.CloudQueue
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import com.alexdyakin.lexicon.data.LiveStreamQueueItem
import com.alexdyakin.lexicon.data.MediaFile
import com.alexdyakin.lexicon.data.Playlist
import com.alexdyakin.lexicon.ui.components.ActionRow
import com.alexdyakin.lexicon.ui.components.LexButton
import com.alexdyakin.lexicon.ui.components.LexChip
import com.alexdyakin.lexicon.ui.components.LexIconButton
import com.alexdyakin.lexicon.ui.components.LexTone
import com.alexdyakin.lexicon.ui.components.ListRow
import com.alexdyakin.lexicon.ui.components.ScreenScaffold
import com.alexdyakin.lexicon.ui.components.SectionHeader
import com.alexdyakin.lexicon.ui.components.SplitActions
import com.alexdyakin.lexicon.ui.theme.Elevation
import com.alexdyakin.lexicon.ui.theme.Radii
import com.alexdyakin.lexicon.ui.theme.Sizes
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.alexdyakin.lexicon.ui.theme.Spacing
import com.alexdyakin.lexicon.ui.theme.Status

@Composable
fun LiveStreamScreen(
    channel: String,
    onBack: () -> Unit,
    onOpenQueueManager: (String) -> Unit,
    viewModel: LiveStreamViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsState()
    val playerState by viewModel.player.state.collectAsState()
    var showAddMedia by remember { mutableStateOf(false) }
    var showPlaylists by remember { mutableStateOf(false) }

    LaunchedEffect(channel) { viewModel.start(channel) }

    val isMusic = !channel.equals("video", true)

    if (showAddMedia) {
        AddToQueueDialog(
            isMusic = isMusic,
            media = state.eligible,
            saving = state.saving,
            onAdd = { viewModel.add(it) },
            onDismiss = { showAddMedia = false },
        )
    }
    if (showPlaylists) {
        AddPlaylistDialog(
            isMusic = isMusic,
            playlists = state.publicPlaylists,
            saving = state.saving,
            onAdd = { viewModel.addPlaylist(it); showPlaylists = false },
            onDismiss = { showPlaylists = false },
        )
    }

    ScreenScaffold(
        title = if (isMusic) "Music live stream" else "Video live stream",
        onBack = onBack,
        gutter = Spacing.gutter,
        actions = { ConnectionIndicator(state.connection) },
    ) { padding ->
        LazyColumn(
            Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(vertical = Spacing.lg),
            verticalArrangement = Arrangement.spacedBy(Spacing.sm),
        ) {
            state.error?.let { message ->
                item {
                    Card(
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.errorContainer,
                        ),
                        shape = Radii.card,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        ListRow(
                            modifier = Modifier.padding(
                                start = Spacing.md,
                                end = Spacing.sm,
                                top = Spacing.sm,
                                bottom = Spacing.sm,
                            ),
                            actionSlotWidth = Sizes.touch,
                            action = {
                                LexIconButton(
                                    icon = Icons.Filled.Close,
                                    contentDescription = "Dismiss error",
                                    onClick = viewModel::dismissError,
                                )
                            },
                        ) {
                            Text(
                                message,
                                Modifier.weight(1f),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                            )
                        }
                    }
                }
            }

            if (state.connection == StreamConnection.DISCONNECTED && state.error == null) {
                item {
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            Icons.Filled.Warning,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(Sizes.iconSm),
                        )
                        Text(
                            "Connection lost. Attempting to reconnect...",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                }
            }

            // ── Now playing ──────────────────────────────────────────────────
            item {
                Card(
                    shape = Radii.card,
                    elevation = CardDefaults.cardElevation(defaultElevation = Elevation.card),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        Modifier.padding(Spacing.lg),
                        verticalArrangement = Arrangement.spacedBy(Spacing.sm),
                    ) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            LiveBadge()
                            Text(
                                "Now playing",
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }

                        val media = state.state.currentMedia
                        if (media != null) {
                            Text(
                                media.displayTitle,
                                style = MaterialTheme.typography.titleLarge,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                media.description.ifBlank { "No description" },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 3,
                                overflow = TextOverflow.Ellipsis,
                            )
                        } else {
                            Text(
                                if (isMusic) {
                                    "No music currently playing"
                                } else {
                                    "No video currently playing"
                                },
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            Text(
                                "Add something to the queue to start.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }

            if (!isMusic && playerState.mediaId != null && playerState.isVideo) {
                item {
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .heightIn(min = 220.dp)
                            .background(Color.Black),
                        contentAlignment = Alignment.Center,
                    ) {
                        AndroidView(
                            factory = { ctx ->
                                PlayerView(ctx).apply {
                                    useController = true
                                    controllerShowTimeoutMs = 3_500
                                    resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                                    setShowBuffering(PlayerView.SHOW_BUFFERING_WHEN_PLAYING)
                                    this.player = viewModel.player.playerOrNull()
                                }
                            },
                            update = { it.player = viewModel.player.playerOrNull() },
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }
            }

            // ── The four stream controls ─────────────────────────────────────
            // Two equal-weight pairs rather than four content-sized buttons: every label is a
            // different length, and unweighted children are measured in declaration order, so
            // the last of four is always the one that gets starved.
            item {
                Column(verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                    SplitActions(
                        secondary = {
                            LexButton(
                                text = "Add playlist",
                                onClick = {
                                    showPlaylists = true
                                    viewModel.loadPublicPlaylists()
                                },
                                modifier = Modifier.fillMaxWidth(),
                            )
                        },
                        primary = {
                            LexButton(
                                text = "Skip",
                                onClick = viewModel::skip,
                                tone = LexTone.Primary,
                                icon = Icons.Filled.SkipNext,
                                enabled = !state.saving,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        },
                    )
                    SplitActions(
                        secondary = {
                            LexButton(
                                text = "Add to queue",
                                onClick = {
                                    showAddMedia = true
                                    viewModel.loadEligibleMedia()
                                },
                                modifier = Modifier.fillMaxWidth(),
                            )
                        },
                        primary = {
                            LexButton(
                                text = "Manage queue",
                                onClick = { onOpenQueueManager(channel) },
                                modifier = Modifier.fillMaxWidth(),
                            )
                        },
                    )
                }
            }

            // ── Up next ─────────────────────────────────────────────────────
            item { SectionHeader("Up next (${state.upNext.size})") }

            if (state.upNext.isEmpty()) {
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                        Text(
                            "Queue is empty",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onBackground,
                        )
                        Text(
                            if (isMusic) {
                                "Random music will play when the queue is empty"
                            } else {
                                "Random video will play when the queue is empty"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            itemsIndexed(state.upNext, key = { _, item -> item.id }) { index, item ->
                QueueItemRow(
                    position = index + 1,
                    title = item.mediaFile?.displayTitle ?: "Media #${item.mediaFileId}",
                    subtitle = "Added by user #${item.addedBy}",
                    mediaType = item.mediaFile?.mediaType,
                    // The web only lets you remove what you queued yourself.
                    removable = item.addedBy == viewModel.userId,
                    saving = state.saving,
                    onRemove = { viewModel.remove(item) },
                )
            }
        }
    }
}

/**
 * The live dot.
 *
 * Was the string `"● LIVE"` in bold error red. The bullet is a glyph with no tint of its own and a
 * width that varies by device font, so it drifted away from its label; this is a real badge.
 */
@Composable
private fun LiveBadge() {
    Surface(color = MaterialTheme.colorScheme.error, shape = Radii.pill) {
        Text(
            "LIVE",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onError,
            modifier = Modifier.padding(horizontal = Spacing.sm, vertical = Spacing.xxs),
        )
    }
}

/**
 * Connection state as one icon, replacing the `🟢 / 🟡 / 🔴` emoji pill.
 *
 * Emoji are the one thing in a theme that cannot be recoloured, so the old pill stayed bright
 * green-yellow-red whatever the palette did, and its three variants were three different widths
 * in a slot the screen title has to share.
 */
@Composable
private fun ConnectionIndicator(connection: StreamConnection) {
    val (icon, tint, label) = when (connection) {
        StreamConnection.CONNECTED ->
            Triple(Icons.Filled.CloudDone, Status.ok, "Connected")
        StreamConnection.CONNECTING ->
            Triple(Icons.Filled.CloudQueue, Status.warn, "Connecting")
        StreamConnection.DISCONNECTED ->
            Triple(Icons.Filled.CloudOff, Status.danger, "Disconnected")
    }
    Icon(
        icon,
        contentDescription = label,
        tint = tint,
        modifier = Modifier.padding(end = Spacing.md).size(Sizes.icon),
    )
}

/**
 * One queued track, shared by the stream screen and the Queue Manager.
 *
 * Both screens had their own copy, and both put the remove control in as the character `✕` inside
 * a `TextButton` — no tint, no content description, and a width that moved with the device font.
 * The two also disagreed on padding (14dp against 12dp) and on the type role for the position
 * number, which was visible when you navigated between them.
 */
@Composable
internal fun QueueItemRow(
    position: Int,
    title: String,
    mediaType: String?,
    removable: Boolean,
    saving: Boolean,
    onRemove: () -> Unit,
    subtitle: String? = null,
) {
    Card(
        shape = Radii.card,
        elevation = CardDefaults.cardElevation(defaultElevation = Elevation.card),
        modifier = Modifier.fillMaxWidth(),
    ) {
        ListRow(
            modifier = Modifier.padding(horizontal = Spacing.md, vertical = Spacing.sm),
            actionSlotWidth = Sizes.touch,
            action = {
                if (removable) {
                    LexIconButton(
                        icon = Icons.Filled.Close,
                        contentDescription = "Remove from queue",
                        onClick = onRemove,
                        enabled = !saving,
                        tone = LexTone.Destructive,
                    )
                }
            },
        ) {
            Text(
                "$position",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
            )
            Icon(
                kindIcon(mediaType),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(Sizes.iconSm),
            )
            Column(Modifier.weight(1f)) {
                Text(
                    title,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (subtitle != null) {
                    Text(
                        subtitle,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

/** Search + sort + "N of M tracks", as in the web `.add-queue-modal`. */
@Composable
private fun AddToQueueDialog(
    isMusic: Boolean,
    media: List<MediaFile>,
    saving: Boolean,
    onAdd: (MediaFile) -> Unit,
    onDismiss: () -> Unit,
) {
    var query by remember { mutableStateOf("") }
    var sort by remember { mutableStateOf(QueueSort.TITLE) }

    val filtered = remember(media, query, sort) { filterAndSort(media, query, sort) }
    val noun = if (isMusic) "tracks" else "videos"

    AlertDialog(
        onDismissRequest = onDismiss,
        shape = Radii.card,
        title = { Text(if (isMusic) "Add music to queue" else "Add video to queue") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    label = { Text("Search by title or description", maxLines = 1) },
                    singleLine = true,
                    shape = MaterialTheme.shapes.medium,
                    modifier = Modifier.fillMaxWidth(),
                )
                ActionRow {
                    QueueSort.entries.forEach { option ->
                        LexChip(
                            label = option.label,
                            selected = sort == option,
                            onClick = { sort = option },
                        )
                    }
                }
                Text(
                    "${filtered.size} of ${media.size} $noun",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (filtered.isEmpty()) {
                    Text(
                        if (query.isBlank()) {
                            "No media found"
                        } else {
                            "No media found matching \"$query\""
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    // Bounded, so the list cannot push the dialog's own buttons off a short
                    // screen or out of reach at a large font scale.
                    LazyColumn(Modifier.heightIn(max = 320.dp)) {
                        items(filtered, key = { it.id }) { file ->
                            ListRow(
                                action = {
                                    LexButton(
                                        text = "Add",
                                        onClick = { onAdd(file) },
                                        icon = Icons.Filled.Add,
                                        enabled = !saving,
                                    )
                                },
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        file.displayTitle,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    if (file.description.isNotBlank()) {
                                        Text(
                                            file.description,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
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
        },
        confirmButton = { LexButton("Close", onDismiss, tone = LexTone.Primary) },
    )
}

/** Shared with the Queue Manager, which offers the same public-playlist picker. */
@Composable
internal fun AddPlaylistDialog(
    isMusic: Boolean,
    playlists: List<Playlist>,
    saving: Boolean,
    onAdd: (Playlist) -> Unit,
    onDismiss: () -> Unit,
) = AlertDialog(
    onDismissRequest = onDismiss,
    shape = Radii.card,
    title = { Text("Add playlist to queue") },
    text = {
        Column(verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
            val kind = if (isMusic) "music" else "video"
            Text(
                "${playlists.size} public $kind playlist${if (playlists.size == 1) "" else "s"}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (playlists.isEmpty()) {
                Text(
                    "No public $kind playlists found",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                LazyColumn(Modifier.heightIn(max = 320.dp)) {
                    items(playlists, key = { it.id }) { playlist ->
                        ListRow(
                            action = {
                                LexButton(
                                    text = "Queue all",
                                    onClick = { onAdd(playlist) },
                                    icon = Icons.AutoMirrored.Filled.PlaylistAdd,
                                    enabled = !saving,
                                )
                            },
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(
                                    playlist.name,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    "${playlist.itemCount} tracks",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }
        }
    },
    confirmButton = { LexButton("Close", onDismiss, tone = LexTone.Primary) },
)

/** Shared by the stream modal and the Queue Manager — same rules as the web's `filteredMedia`. */
internal fun filterAndSort(media: List<MediaFile>, query: String, sort: QueueSort): List<MediaFile> {
    val q = query.trim().lowercase()
    val matched = if (q.isBlank()) media else media.filter {
        it.title.lowercase().contains(q) ||
            it.originalFilename.lowercase().contains(q) ||
            it.description.lowercase().contains(q)
    }
    return when (sort) {
        QueueSort.TITLE -> matched.sortedBy { it.displayTitle.lowercase() }
        QueueSort.NEWEST -> matched.sortedByDescending { it.id }
        QueueSort.OLDEST -> matched.sortedBy { it.id }
    }
}

/** Replaces the `🎬` / `🎵` glyphs the queue rows used in five places. */
internal fun kindIcon(mediaType: String?): ImageVector =
    if (mediaType.equals("VIDEO", true)) Icons.Filled.Movie else Icons.Filled.MusicNote
