package com.alexdyakin.lexicon.ui.lights

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.alexdyakin.lexicon.data.ALL_LIGHTS
import com.alexdyakin.lexicon.data.HomeLights
import com.alexdyakin.lexicon.data.LightColor
import com.alexdyakin.lexicon.data.LightScene
import com.alexdyakin.lexicon.data.LightShow
import com.alexdyakin.lexicon.data.LightShowMode
import com.alexdyakin.lexicon.data.LightShowRequest
import com.alexdyakin.lexicon.data.SyncDevice
import com.alexdyakin.lexicon.ui.components.ActionRow
import com.alexdyakin.lexicon.ui.components.ConfirmDialog
import com.alexdyakin.lexicon.ui.components.LexButton
import com.alexdyakin.lexicon.ui.components.LexChip
import com.alexdyakin.lexicon.ui.components.LexIconButton
import com.alexdyakin.lexicon.ui.components.LexTone
import com.alexdyakin.lexicon.ui.theme.Radii
import com.alexdyakin.lexicon.ui.theme.Sizes
import com.alexdyakin.lexicon.ui.theme.Spacing
import kotlin.math.abs
import kotlin.math.roundToInt

private const val MOST_COLORS = 12
private const val TIMING_STEP_MS = 50
private val SecondsPerColor = 1..60

/** Lights that move by themselves: synced to what a device plays, or in a scene. */
@Composable
internal fun LightShowsCard(home: HomeLights, viewModel: LightsViewModel) {
    val show = home.show
    var chosenGroup by rememberSaveable { mutableStateOf(ALL_LIGHTS) }
    val groupName = show?.groupName ?: chosenGroup.takeIf { it in home.groups } ?: ALL_LIGHTS
    val usable = home.lights.any { it.reachable }
    val devices = viewModel.syncDevices(home)

    LightsCard {
        Text("Sync and scenes", style = MaterialTheme.typography.titleMedium)
        Text(
            show?.describe(home, devices) ?: "Choose something and the lights move by themselves.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (show != null) {
            LexButton("Stop", { viewModel.stopShow() }, Modifier.fillMaxWidth(), tone = LexTone.Primary)
            ShowControls(show) { viewModel.startShow(it) }
        }
        if (home.groups.isNotEmpty()) {
            Text("Which lights", style = MaterialTheme.typography.labelLarge)
            ActionRow {
                (listOf(ALL_LIGHTS) + home.groups).forEach { group ->
                    LexChip(if (group == ALL_LIGHTS) "All lights" else group, selected = group == groupName, onClick = {
                        chosenGroup = group
                        show?.let { viewModel.startShow(it.toRequest().copy(groupName = group)) }
                    })
                }
            }
        }
        Text("Sync the lights to", style = MaterialTheme.typography.labelLarge)
        devices.forEach { device ->
            val synced = show?.deviceId == device.id
            ShowChoice(device.name, device.describe(), synced, enabled = synced || usable && device.available) {
                viewModel.chooseDevice(device, groupName)
            }
        }
        Text("Scenes", style = MaterialTheme.typography.labelLarge)
        home.scenes.forEach { scene ->
            ShowChoice(
                scene.name,
                if (scene.colors != null) "Moves by itself" else "Saved look",
                selected = show?.mode == LightShowMode.SCENE && show.sceneId == scene.id,
                enabled = usable,
                stripe = scene.stripe(),
                onEdit = { viewModel.edit(scene) },
            ) { viewModel.chooseScene(scene, groupName) }
        }
        ActionRow {
            LexButton("New moving scene", { viewModel.newMovingScene() })
            LexButton("Save how the lights are now", { viewModel.saveCurrentLook() }, enabled = usable && show == null)
        }
    }
}

@Composable
private fun ShowControls(show: LightShow, onChange: (LightShowRequest) -> Unit) {
    LightSlider("Brightness", show.brightness, 1..100, { "$it%" }) { onChange(show.toRequest().copy(brightness = it)) }
    if (show.mode == LightShowMode.SCENE) {
        LightSlider("Time per color", show.secondsPerColor.roundToInt(), SecondsPerColor, { "$it s" }) {
            onChange(show.toRequest().copy(secondsPerColor = it.toDouble()))
        }
    }
    if (show.mode == LightShowMode.PLAYBACK) {
        LightSlider("Timing", show.timingMillis / TIMING_STEP_MS, -20..20, { describeTiming(it * TIMING_STEP_MS) }) {
            onChange(show.toRequest().copy(timingMillis = it * TIMING_STEP_MS))
        }
    }
}

/** One thing the lights can do by themselves; [selected] while they do it. */
@Composable
private fun ShowChoice(
    title: String,
    detail: String,
    selected: Boolean,
    enabled: Boolean,
    stripe: Brush? = null,
    onEdit: (() -> Unit)? = null,
    onChoose: () -> Unit,
) {
    val outline = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline
    Row(
        Modifier
            .fillMaxWidth()
            .clip(Radii.card)
            .border(if (selected) 2.dp else 1.dp, outline, Radii.card)
            .selectable(selected, enabled, Role.Button, onClick = onChoose)
            .padding(Spacing.md),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.md),
    ) {
        Column(
            Modifier.weight(1f).alpha(if (enabled) 1f else 0.4f),
            verticalArrangement = Arrangement.spacedBy(Spacing.xs),
        ) {
            if (stripe != null) Box(Modifier.fillMaxWidth().height(Spacing.lg).background(stripe, Radii.pill))
            Text(title, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (onEdit != null) LexIconButton(Icons.Filled.Edit, "Edit $title", onClick = onEdit)
    }
}

@Composable
internal fun SceneDialog(draft: SceneDraft, saving: Boolean, error: String?, viewModel: LightsViewModel) {
    var name by rememberSaveable(draft) { mutableStateOf(draft.name) }
    var colors by remember(draft) { mutableStateOf(draft.colors) }
    var secondsPerColor by remember(draft) { mutableStateOf(draft.secondsPerColor) }
    var confirmingDelete by rememberSaveable(draft) { mutableStateOf(false) }

    if (confirmingDelete && draft.id != null) {
        ConfirmDialog(
            title = "Delete ${draft.name}?",
            message = "The scene is gone for good.",
            confirmLabel = "Delete",
            onConfirm = { viewModel.deleteScene(draft.id) },
            onDismiss = { confirmingDelete = false },
        )
        return
    }

    AlertDialog(
        onDismissRequest = viewModel::closeSceneEditor,
        title = { Text(if (draft.id == null) "New scene" else "Edit scene") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(Spacing.md)) {
                OutlinedTextField(
                    name, { name = it.take(MAX_NAME_LENGTH) },
                    label = { Text("Name") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                )
                val shownColors = colors
                if (shownColors == null) {
                    Text("Saves the color and brightness every light has now.")
                } else {
                    Text("The lights fade from each color to the next, then start over.")
                    ColorRowEditor(shownColors) { colors = it }
                    LightSlider("Time per color", secondsPerColor?.roundToInt() ?: 5, SecondsPerColor, { "$it s" }) {
                        secondsPerColor = it.toDouble()
                    }
                }
                if (error != null) Text(error, color = MaterialTheme.colorScheme.error)
                if (draft.id != null) {
                    LexButton("Delete scene", { confirmingDelete = true }, tone = LexTone.Destructive, enabled = !saving)
                }
            }
        },
        confirmButton = {
            LexButton(
                "Save", { viewModel.save(draft.copy(name = name, colors = colors, secondsPerColor = secondsPerColor)) },
                tone = LexTone.Primary, enabled = name.isNotBlank() && !saving, loading = saving,
            )
        },
        dismissButton = { LexButton("Cancel", viewModel::closeSceneEditor) },
    )
}

/** The scene's colors in order; the chosen one is changed with the sliders below them. */
@Composable
private fun ColorRowEditor(colors: List<LightColor>, onChange: (List<LightColor>) -> Unit) {
    var chosenIndex by rememberSaveable { mutableIntStateOf(0) }
    val index = chosenIndex.coerceAtMost(colors.lastIndex)
    val chosen = colors[index]
    fun replace(color: LightColor) = onChange(colors.toMutableList().also { it[index] = color })

    ActionRow {
        colors.forEachIndexed { at, color ->
            Box(
                Modifier
                    .size(Sizes.touch)
                    .clip(CircleShape)
                    .background(color.toColor())
                    .border(
                        if (at == index) 4.dp else 1.dp,
                        if (at == index) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.outline,
                        CircleShape,
                    )
                    .clickable(role = Role.Button) { chosenIndex = at }
                    .semantics { contentDescription = if (at == index) "Color ${at + 1}, chosen" else "Color ${at + 1}" },
            )
        }
    }
    LightSlider("Color", chosen.hue, 0..360, { "$it°" }, track = HueTrack) { replace(chosen.copy(hue = it)) }
    LightSlider("Color strength", chosen.saturation, 0..100, { "$it%" }) { replace(chosen.copy(saturation = it)) }
    LightSlider("Color brightness", chosen.brightness, 1..100, { "$it%" }) { replace(chosen.copy(brightness = it)) }
    ActionRow {
        LexButton("Add a color", {
            onChange(colors + chosen)
            chosenIndex = colors.size
        }, enabled = colors.size < MOST_COLORS)
        LexButton("Remove this color", { onChange(colors.filterIndexed { at, _ -> at != index }) }, enabled = colors.size > 2)
    }
}

private fun LightShow.toRequest() = LightShowRequest(
    mode, groupName, sceneId, deviceId, brightness = brightness, secondsPerColor = secondsPerColor, timingMillis = timingMillis,
)

private fun SyncDevice.describe(): String = when {
    mode == LightShowMode.GAME -> if (available) "Gaming PC: its screen and sound" else "Gaming PC, isn't connected"
    playing != null -> "Playing \"$playing\""
    else -> "Nothing playing"
}

private fun LightShow.describe(home: HomeLights, devices: List<SyncDevice>): String {
    val device = devices.firstOrNull { it.id == deviceId }
    val deviceName = device?.name ?: "the device"
    val where = if (groupName == ALL_LIGHTS) "all lights" else groupName
    return when (mode) {
        LightShowMode.SCENE -> "${home.scenes.firstOrNull { it.id == sceneId }?.name ?: "A scene"} is moving on $where."
        LightShowMode.PLAYBACK ->
            if (device?.playing != null) "Synced to \"${device.playing}\" on $deviceName, on $where."
            else "Waiting for $deviceName to play something."
        LightShowMode.GAME ->
            if (device?.available == true) "Synced to the game on $deviceName, on $where."
            else "Waiting for $deviceName. It isn't connected: check that it is on and its light helper is running."
    }
}

private fun describeTiming(millis: Int): String = when {
    millis == 0 -> "Normal"
    millis > 0 -> "$millis ms earlier"
    else -> "${abs(millis)} ms later"
}

private fun LightColor.toColor() = Color.hsv(hue.toFloat().coerceIn(0f, 360f), saturation / 100f, brightness / 100f)

/** The scene's colors as a stripe; for a still one, the colors its lights had. */
private fun LightScene.stripe(): Brush {
    val shown = colors?.let { it + it.first() } ?: savedLights.orEmpty().values.filter { it.on == true }.map { light ->
        val hue = light.hue
        val brightness = light.brightness ?: 100
        if (hue == null) LightColor(35, 25, brightness) else LightColor(hue, light.saturation ?: 100, brightness)
    }
    return when (shown.size) {
        0 -> Brush.horizontalGradient(listOf(Color.DarkGray, Color.DarkGray))
        1 -> Brush.horizontalGradient(listOf(shown[0].toColor(), shown[0].toColor()))
        else -> Brush.horizontalGradient(shown.map { it.toColor() })
    }
}
