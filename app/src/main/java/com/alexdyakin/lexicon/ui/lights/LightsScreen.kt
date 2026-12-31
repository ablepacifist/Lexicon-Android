package com.alexdyakin.lexicon.ui.lights

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.hilt.navigation.compose.hiltViewModel
import com.alexdyakin.lexicon.data.ALL_LIGHTS
import com.alexdyakin.lexicon.data.HomeLights
import com.alexdyakin.lexicon.data.Light
import com.alexdyakin.lexicon.data.LightShowMode
import com.alexdyakin.lexicon.ui.components.ActionRow
import com.alexdyakin.lexicon.ui.components.ConfirmDialog
import com.alexdyakin.lexicon.ui.components.ErrorBox
import com.alexdyakin.lexicon.ui.components.LaunchedWhileResumed
import com.alexdyakin.lexicon.ui.components.LexButton
import com.alexdyakin.lexicon.ui.components.LexChip
import com.alexdyakin.lexicon.ui.components.LexIconButton
import com.alexdyakin.lexicon.ui.components.LexTone
import com.alexdyakin.lexicon.ui.components.LoadingBox
import com.alexdyakin.lexicon.ui.components.ScreenScaffold
import com.alexdyakin.lexicon.ui.theme.Spacing

internal const val MAX_NAME_LENGTH = 100

private enum class LightsTab(val title: String) { LIGHTS("Lights"), SCENES("Scenes"), SYNC("Sync") }

/** The smart lights, for admins: Lexicon refuses everyone else, and Home shows the tile only to admins. */
@Composable
fun LightsScreen(onBack: () -> Unit, viewModel: LightsViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsState()
    val snackbar = remember { SnackbarHostState() }

    LaunchedWhileResumed { viewModel.watch() }
    LaunchedEffect(state.message) {
        state.message?.let {
            snackbar.showSnackbar(it)
            viewModel.messageShown()
        }
    }

    ScreenScaffold(
        title = "Lights",
        onBack = onBack,
        actions = {
            if (state.home?.hubConnected == true) {
                LexIconButton(Icons.Filled.Add, "Add a light", onClick = { viewModel.addLight() })
            }
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        val home = state.home
        val loadError = state.loadError
        when {
            home != null -> LightsContent(home, state.pairingMessage, padding, viewModel)
            loadError != null -> ErrorBox(loadError, { viewModel.load() }, padding)
            else -> LoadingBox(padding)
        }
    }

    state.editing?.let { light ->
        EditLightDialog(
            light = light,
            groups = state.home?.groups.orEmpty(),
            saving = state.saving,
            error = state.editError,
            onSave = { name, groupName -> viewModel.save(light, name, groupName) },
            onRemove = { viewModel.remove(light) },
            onDismiss = viewModel::closeEditor,
        )
    }
    state.editingScene?.let { draft ->
        SceneDialog(draft, state.home?.show != null, state.saving, state.editError, viewModel)
    }
}

@Composable
private fun LightsContent(home: HomeLights, pairingMessage: String?, padding: PaddingValues, viewModel: LightsViewModel) {
    var tab by rememberSaveable { mutableStateOf(LightsTab.LIGHTS) }
    var chosenGroup by rememberSaveable { mutableStateOf(ALL_LIGHTS) }
    var choosingSceneToEdit by rememberSaveable { mutableStateOf(false) }
    var openedLightId by rememberSaveable { mutableStateOf<Int?>(null) }
    var groupOpened by rememberSaveable { mutableStateOf(false) }

    val groupName = chosenGroup.takeIf { it in home.groups } ?: ALL_LIGHTS
    val groupTitle = if (groupName == ALL_LIGHTS) "All lights" else groupName
    val shown = home.lights.filter { groupName == ALL_LIGHTS || it.groupName == groupName }
    val devices = viewModel.syncDevices(home)

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(padding),
        contentPadding = PaddingValues(Spacing.gutter),
        verticalArrangement = Arrangement.spacedBy(Spacing.md),
    ) {
        if (!home.hubConnected) {
            item(key = "hub") {
                Text(
                    "The light hub on the Pi is not connected, so the lights can't be changed right now.",
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }
        if (pairingMessage != null) {
            item(key = "pairing") { Text(pairingMessage, color = MaterialTheme.colorScheme.primary) }
        }
        if (home.lights.isEmpty()) {
            item(key = "none") { Text("No lights yet. Tap +, then switch the bulb on.") }
            return@LazyColumn
        }
        home.show?.let { show -> item(key = "now") { LightNowCard(show, home, devices, viewModel) } }
        item(key = "tabs") {
            TabRow(selectedTabIndex = tab.ordinal, containerColor = Color.Transparent) {
                LightsTab.entries.forEach { entry ->
                    Tab(selected = entry == tab, onClick = { tab = entry }, text = { Text(entry.title) })
                }
            }
        }
        if (home.groups.isNotEmpty()) {
            item(key = "groups") {
                ActionRow {
                    (listOf(ALL_LIGHTS) + home.groups).forEach { group ->
                        LexChip(
                            if (group == ALL_LIGHTS) "All lights" else group,
                            selected = group == groupName,
                            onClick = { chosenGroup = group },
                        )
                    }
                }
            }
        }
        when (tab) {
            LightsTab.LIGHTS -> {
                if (shown.size > 1) {
                    item(key = "group") {
                        val showRuns = home.show?.groupName.let { it == ALL_LIGHTS || it == groupName }
                        GroupCard(groupTitle, shown, showRuns, { groupOpened = true }) { viewModel.changeGroup(groupName, it) }
                    }
                }
                items(shown.sortedByDescending { it.reachable }, key = { it.id }) { light ->
                    LightRow(light, { openedLightId = light.id }) { viewModel.changeLight(light, it) }
                }
            }
            LightsTab.SCENES -> sceneItems(home, groupName, shown, choosingSceneToEdit, viewModel) { choosingSceneToEdit = it }
            LightsTab.SYNC -> {
                item(key = "sync") { Note("Choose what the lights follow.") }
                items(devices, key = { it.id }) { device ->
                    val synced = viewModel.isSynced(device, groupName)
                    SyncDeviceRow(device, synced, enabled = synced || device.available && shown.any { it.reachable }) {
                        viewModel.chooseDevice(device, groupName)
                    }
                }
                home.show?.takeIf { it.mode == LightShowMode.PLAYBACK }?.let { show ->
                    item(key = "timing") { TimingCard(show, viewModel) }
                }
            }
        }
    }

    if (groupOpened) {
        LightSheet(groupTitle, shown, { viewModel.changeGroup(groupName, it) }, onDismiss = { groupOpened = false })
    }
    home.lights.firstOrNull { it.id == openedLightId }?.let { light ->
        LightSheet(light.name, listOf(light), { viewModel.changeLight(light, it) }, onDismiss = { openedLightId = null }) {
            openedLightId = null
            viewModel.edit(light)
        }
    }
}

private fun LazyListScope.sceneItems(
    home: HomeLights,
    groupName: String,
    shown: List<Light>,
    choosingToEdit: Boolean,
    viewModel: LightsViewModel,
    onChoosingToEdit: (Boolean) -> Unit,
) {
    items(home.scenes.chunked(2), key = { pair -> "scene-${pair.first().id}" }) { pair ->
        SceneTiles(
            pair,
            isRunning = { viewModel.isRunning(it, groupName) },
            enabled = choosingToEdit || shown.any { it.reachable },
            choosingToEdit = choosingToEdit,
        ) { scene -> if (choosingToEdit) viewModel.edit(scene) else viewModel.chooseScene(scene, groupName) }
    }
    home.show?.takeIf { it.mode == LightShowMode.SCENE && !choosingToEdit }?.let { show ->
        item(key = "speed") { SpeedCard(show, viewModel) }
    }
    item(key = "scene-actions") {
        ActionRow {
            LexButton("New scene", { viewModel.newScene() })
            if (home.scenes.isNotEmpty()) {
                LexButton(if (choosingToEdit) "Done editing" else "Edit scenes", { onChoosingToEdit(!choosingToEdit) })
            }
        }
    }
}

@Composable
private fun EditLightDialog(
    light: Light,
    groups: List<String>,
    saving: Boolean,
    error: String?,
    onSave: (name: String, groupName: String) -> Unit,
    onRemove: () -> Unit,
    onDismiss: () -> Unit,
) {
    var name by rememberSaveable(light.id) { mutableStateOf(light.name) }
    var groupName by rememberSaveable(light.id) { mutableStateOf(light.groupName.orEmpty()) }
    var confirmingRemove by rememberSaveable(light.id) { mutableStateOf(false) }

    if (confirmingRemove) {
        ConfirmDialog(
            title = "Remove ${light.name}?",
            message = if (light.type == "ZIGBEE") {
                "Lexicon forgets this light. To use it again, add it again."
            } else {
                "Lexicon forgets this light. It comes back by itself if the bulb is still in use."
            },
            confirmLabel = "Remove",
            onConfirm = onRemove,
            onDismiss = { confirmingRemove = false },
        )
        return
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Edit light") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(Spacing.md)) {
                OutlinedTextField(
                    name, { name = it.take(MAX_NAME_LENGTH) },
                    label = { Text("Name") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    groupName, { groupName = it.take(MAX_NAME_LENGTH) },
                    label = { Text("Group, such as a room (optional)") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                )
                if (groups.isNotEmpty()) {
                    ActionRow {
                        groups.forEach { group -> LexChip(group, selected = group == groupName, onClick = { groupName = group }) }
                    }
                }
                if (error != null) Text(error, color = MaterialTheme.colorScheme.error)
                LexButton("Remove light", { confirmingRemove = true }, tone = LexTone.Destructive, enabled = !saving)
            }
        },
        confirmButton = {
            LexButton(
                "Save", { onSave(name, groupName) },
                tone = LexTone.Primary, enabled = name.isNotBlank() && !saving, loading = saving,
            )
        },
        dismissButton = { LexButton("Cancel", onDismiss) },
    )
}
