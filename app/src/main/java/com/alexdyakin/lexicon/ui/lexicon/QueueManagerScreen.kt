package com.alexdyakin.lexicon.ui.lexicon

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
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
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Podcasts
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import com.alexdyakin.lexicon.ui.theme.Spacing
import com.alexdyakin.lexicon.ui.theme.Status

@Composable
fun QueueManagerScreen(
    channel: String,
    onBack: () -> Unit,
    onOpenStream: (String) -> Unit,
    viewModel: QueueManagerViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsState()
    var query by remember { mutableStateOf("") }
    var filter by remember { mutableStateOf(QueueFilter.ALL) }
    var sort by remember { mutableStateOf(QueueSort.TITLE) }
    var showPlaylists by remember { mutableStateOf(false) }

    LaunchedEffect(channel) { viewModel.start(channel) }

    val isMusic = state.channel.equals("music", true)
    val typeFiltered = remember(state.eligible, filter) {
        state.eligible.filter { filter.mediaType == null || it.mediaType.equals(filter.mediaType, true) }
    }
    val filtered = remember(typeFiltered, query, sort) { filterAndSort(typeFiltered, query, sort) }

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
        title = "Queue Manager",
        onBack = onBack,
        gutter = Spacing.gutter,
        // Was the text "● Connected" / "○ Connecting..." in the actions slot — two Unicode
        // bullets doing the work of a status light, in a slot the title has to share.
        actions = {
            Icon(
                if (state.connected) Icons.Filled.CloudDone else Icons.Filled.CloudOff,
                contentDescription = if (state.connected) "Connected" else "Connecting",
                tint = if (state.connected) Status.ok else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(end = Spacing.md).size(Sizes.icon),
            )
        },
    ) { padding ->
        LazyColumn(
            Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(vertical = Spacing.lg),
            verticalArrangement = Arrangement.spacedBy(Spacing.sm),
        ) {
            // ── Channel tabs + stream link ───────────────────────────────────
            // Two chips and a button, each carrying an emoji, came to about 372dp of fixed
            // children in the 328dp a 360dp phone has. A FlowRow wraps the stream button under
            // the chips instead of clipping it.
            item {
                ActionRow {
                    LexChip(
                        label = "Music",
                        selected = isMusic,
                        onClick = { viewModel.setChannel("music") },
                        leadingIcon = Icons.Filled.MusicNote,
                    )
                    LexChip(
                        label = "Video",
                        selected = !isMusic,
                        onClick = { viewModel.setChannel("video") },
                        leadingIcon = Icons.Filled.Movie,
                    )
                    LexButton(
                        text = if (isMusic) "Music stream" else "Video stream",
                        onClick = { onOpenStream(state.channel) },
                        icon = Icons.Filled.Podcasts,
                    )
                }
            }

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

            // ── Panel 1: Live Stream Queue ───────────────────────────────────
            item { SectionHeader("Live Stream Queue") }
            item {
                SplitActions(
                    secondary = {
                        LexButton(
                            text = "Add playlist",
                            onClick = { showPlaylists = true },
                            icon = Icons.AutoMirrored.Filled.PlaylistAdd,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    },
                    primary = {
                        LexButton(
                            text = "Vote skip",
                            onClick = viewModel::skip,
                            tone = LexTone.Primary,
                            icon = Icons.Filled.SkipNext,
                            enabled = !state.saving,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    },
                )
            }

            state.currentMedia?.let { media ->
                item {
                    Card(
                        shape = Radii.card,
                        elevation = CardDefaults.cardElevation(defaultElevation = Elevation.card),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        ListRow(
                            modifier = Modifier.padding(Spacing.md),
                            actionSlotWidth = Sizes.icon,
                            action = {
                                Icon(
                                    kindIcon(media.mediaType),
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(Sizes.icon),
                                )
                            },
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(
                                    "Now playing",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                                Text(
                                    media.displayTitle,
                                    style = MaterialTheme.typography.titleSmall,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }

            item { SectionHeader("Up next (${state.upNext.size})") }

            when {
                state.loading -> item { Hint("Loading queue...") }
                state.upNext.isEmpty() ->
                    item { Hint("Queue is empty — random media will auto-play") }
                else -> itemsIndexed(state.upNext, key = { _, item -> "q-${item.id}" }) { index, item ->
                    QueueItemRow(
                        position = index + 1,
                        title = item.mediaFile?.displayTitle ?: "Media #${item.mediaFileId}",
                        mediaType = item.mediaFile?.mediaType,
                        removable = item.addedBy == viewModel.userId,
                        saving = state.saving,
                        onRemove = { viewModel.remove(item) },
                    )
                }
            }

            // ── Panel 2: Browse Media ────────────────────────────────────────
            item {
                SectionHeader("Browse media") {
                    Text(
                        "${state.eligible.size} available",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            item {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    label = { Text("Search by title or description", maxLines = 1) },
                    singleLine = true,
                    shape = MaterialTheme.shapes.medium,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            item {
                Column {
                    FieldLabel("Filter")
                    ActionRow {
                        QueueFilter.entries.forEach { option ->
                            LexChip(
                                label = option.label,
                                selected = filter == option,
                                onClick = { filter = option },
                            )
                        }
                    }
                }
            }
            item {
                // "Sort:" plus every sort chip in one Row needed about 316dp of the 328dp
                // available, so the last chip clipped at 360dp and two of them did at 320dp.
                Column {
                    FieldLabel("Sort")
                    ActionRow {
                        QueueSort.entries.forEach { option ->
                            LexChip(
                                label = option.label,
                                selected = sort == option,
                                onClick = { sort = option },
                            )
                        }
                    }
                }
            }
            item { Hint("${filtered.size} of ${state.eligible.size} items") }

            if (filtered.isEmpty()) {
                item { Hint("No matching media") }
            }

            items(filtered, key = { "m-${it.id}" }) { media ->
                Card(
                    shape = Radii.card,
                    elevation = CardDefaults.cardElevation(defaultElevation = Elevation.card),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    ListRow(
                        modifier = Modifier.padding(horizontal = Spacing.md, vertical = Spacing.sm),
                        action = {
                            LexButton(
                                text = "Add",
                                onClick = { viewModel.add(media) },
                                icon = Icons.Filled.Add,
                                enabled = !state.saving,
                            )
                        },
                    ) {
                        Icon(
                            kindIcon(media.mediaType),
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(Sizes.icon),
                        )
                        Column(Modifier.weight(1f)) {
                            Text(
                                media.displayTitle,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (media.description.isNotBlank()) {
                                Text(
                                    media.description,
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
}

/** The label above a group of chips, so "Filter" and "Sort" read the same way. */
@Composable
private fun FieldLabel(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(bottom = Spacing.xs),
    )
}

/** A line of secondary copy — counts, empty states, loading notes. */
@Composable
private fun Hint(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}
