package com.alexdyakin.lexicon.ui.lights

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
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
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import com.alexdyakin.lexicon.data.ALL_LIGHTS
import com.alexdyakin.lexicon.data.HomeLights
import com.alexdyakin.lexicon.data.Light
import com.alexdyakin.lexicon.data.LightChange
import com.alexdyakin.lexicon.data.LightState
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
import com.alexdyakin.lexicon.ui.components.SectionHeader
import com.alexdyakin.lexicon.ui.components.SplitActions
import com.alexdyakin.lexicon.ui.theme.Radii
import com.alexdyakin.lexicon.ui.theme.Sizes
import com.alexdyakin.lexicon.ui.theme.Spacing
import kotlin.math.roundToInt

private const val WARMEST_KELVIN = 2500
private const val COOLEST_KELVIN = 6500
internal const val MAX_NAME_LENGTH = 100

private val WarmWhite = Color(0xFFFFB95E)
private val CoolWhite = Color(0xFFCFE2FF)
private val WhiteTrack = Brush.horizontalGradient(listOf(WarmWhite, Color.White, CoolWhite))
internal val HueTrack = Brush.horizontalGradient((0..360 step 60).map { Color.hsv(it.toFloat(), 1f, 1f) })

private val ColorChoices = listOf(
    "Red" to 0, "Orange" to 25, "Yellow" to 55, "Green" to 120, "Cyan" to 180, "Blue" to 230, "Purple" to 275, "Pink" to 320,
)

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
            home != null -> LightList(home, state.pairingMessage, padding, viewModel)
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
    state.editingScene?.let { draft -> SceneDialog(draft, state.saving, state.editError, viewModel) }
}

@Composable
private fun LightList(home: HomeLights, pairingMessage: String?, padding: PaddingValues, viewModel: LightsViewModel) {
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
        }
        if (home.lights.isNotEmpty()) {
            item(key = "shows") { LightShowsCard(home, viewModel) }
        }
        if (home.lights.size > 1) {
            item(key = "group-$ALL_LIGHTS") {
                GroupCard("All lights", home.lights) { viewModel.changeGroup(ALL_LIGHTS, it) }
            }
        }
        home.groups.forEach { group ->
            val members = home.lights.filter { it.groupName == group }
            item(key = "group-named-$group") { GroupCard(group, members) { viewModel.changeGroup(group, it) } }
            items(members, key = { it.id }) { LightCard(it, viewModel) }
        }
        val ungrouped = home.lights.filter { it.groupName == null }
        if (ungrouped.isNotEmpty()) {
            item(key = "ungrouped") { SectionHeader(if (home.groups.isEmpty()) "Each light" else "Not in a group") }
            items(ungrouped, key = { it.id }) { LightCard(it, viewModel) }
        }
    }
}

@Composable
internal fun LightsCard(content: @Composable () -> Unit) {
    Card(
        shape = Radii.card,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(Spacing.lg), verticalArrangement = Arrangement.spacedBy(Spacing.sm)) { content() }
    }
}

/** One set of controls for several lights. It starts from the first light that is on. */
@Composable
private fun GroupCard(title: String, lights: List<Light>, onChange: (LightChange) -> Unit) {
    val reachable = lights.filter { it.reachable }
    val colorLights = reachable.filter { it.supportsColor }
    fun example(candidates: List<Light>) = (candidates.firstOrNull { it.isOn } ?: candidates.firstOrNull())?.state ?: LightState()
    LightsCard {
        Text(title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
        SplitActions(
            secondary = {
                LexButton("Off", { onChange(LightChange(on = false)) }, Modifier.fillMaxWidth(), enabled = reachable.isNotEmpty())
            },
            primary = {
                LexButton(
                    "On", { onChange(LightChange(on = true)) }, Modifier.fillMaxWidth(),
                    tone = LexTone.Primary, enabled = reachable.isNotEmpty(),
                )
            },
        )
        LightControls(
            state = example(colorLights).copy(brightness = example(reachable).brightness),
            supportsColor = colorLights.isNotEmpty(),
            supportsColorTemperature = reachable.any { it.supportsColorTemperature },
            enabled = reachable.isNotEmpty(),
            colorNote = colorLights.takeIf { it.size < lights.size }
                ?.joinToString(prefix = "Color changes only ", postfix = ".") { it.name },
            onChange = onChange,
        )
    }
}

@Composable
private fun LightCard(light: Light, viewModel: LightsViewModel) {
    LightsCard {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.md)) {
            Box(
                Modifier
                    .size(Sizes.icon)
                    .background(light.shownColor(), CircleShape)
                    .border(1.dp, MaterialTheme.colorScheme.outline, CircleShape),
            )
            Column(Modifier.weight(1f)) {
                Text(light.name, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(
                    light.status(),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (!light.supportsColor) {
                    Text(
                        "White bulb: this model can't show colors.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            LexIconButton(Icons.Filled.Edit, "Edit ${light.name}", onClick = { viewModel.edit(light) })
            Switch(
                checked = light.isOn,
                onCheckedChange = { viewModel.changeLight(light, LightChange(on = it)) },
                enabled = light.reachable,
                modifier = Modifier.semantics { contentDescription = light.name },
            )
        }
        LightControls(
            state = light.state,
            supportsColor = light.supportsColor,
            supportsColorTemperature = light.supportsColorTemperature,
            enabled = light.reachable,
            // A light that is off would keep a new color to itself
            onChange = { viewModel.changeLight(light, it.copy(on = true)) },
        )
    }
}

/** Brightness, and behind a button the colors a light can show. [state] is what the sliders start from. */
@Composable
private fun LightControls(
    state: LightState,
    supportsColor: Boolean,
    supportsColorTemperature: Boolean,
    enabled: Boolean,
    onChange: (LightChange) -> Unit,
    colorNote: String? = null,
) {
    var colorOpen by rememberSaveable { mutableStateOf(false) }
    val hue = state.hue ?: 0
    val saturation = state.saturation ?: 100

    LightSlider("Brightness", state.brightness ?: 100, 1..100, { "$it%" }, enabled) { onChange(LightChange(brightness = it)) }
    if (!supportsColor && !supportsColorTemperature) return

    LexButton(if (colorOpen) "Hide colors" else "Colors", { colorOpen = !colorOpen }, tone = LexTone.Quiet)
    if (!colorOpen) return

    if (supportsColorTemperature) {
        LightSlider("White", state.colorTemperatureKelvin ?: WARMEST_KELVIN, WARMEST_KELVIN..COOLEST_KELVIN, { "$it K" }, enabled, WhiteTrack) {
            onChange(LightChange(colorTemperatureKelvin = it))
        }
    }
    if (supportsColor) {
        LightSlider("Color", hue, 0..360, { "$it°" }, enabled, HueTrack) {
            onChange(LightChange(hue = it, saturation = saturation))
        }
        LightSlider("Color strength", saturation, 0..100, { "$it%" }, enabled) {
            onChange(LightChange(hue = hue, saturation = it))
        }
        ActionRow {
            ColorChoices.forEach { (name, choiceHue) ->
                Box(
                    Modifier
                        .size(Sizes.touch)
                        .alpha(if (enabled) 1f else 0.4f)
                        .clip(CircleShape)
                        .background(Color.hsv(choiceHue.toFloat(), 1f, 1f))
                        .clickable(enabled, role = Role.Button) { onChange(LightChange(hue = choiceHue, saturation = 100)) }
                        .semantics { contentDescription = name },
                )
            }
        }
        if (colorNote != null) {
            Text(colorNote, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** Sends its value when the finger lifts, so a drag is one change. [track] is a gradient drawn along the slider. */
@Composable
internal fun LightSlider(
    label: String,
    value: Int,
    range: IntRange,
    format: (Int) -> String,
    enabled: Boolean = true,
    track: Brush? = null,
    onChange: (Int) -> Unit,
) {
    var dragged by remember { mutableStateOf<Int?>(null) }
    val shown = (dragged ?: value).coerceIn(range)
    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(label, style = MaterialTheme.typography.labelLarge)
            Text(format(shown), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Box(contentAlignment = Alignment.Center) {
            if (track != null) {
                Box(Modifier.fillMaxWidth().height(Spacing.lg).alpha(if (enabled) 1f else 0.4f).background(track, Radii.pill))
            }
            Slider(
                value = shown.toFloat(),
                onValueChange = { dragged = it.roundToInt() },
                onValueChangeFinished = {
                    dragged?.let(onChange)
                    dragged = null
                },
                valueRange = range.first.toFloat()..range.last.toFloat(),
                enabled = enabled,
                colors = if (track == null) {
                    SliderDefaults.colors()
                } else {
                    SliderDefaults.colors(
                        thumbColor = Color.White,
                        activeTrackColor = Color.Transparent,
                        inactiveTrackColor = Color.Transparent,
                        disabledActiveTrackColor = Color.Transparent,
                        disabledInactiveTrackColor = Color.Transparent,
                    )
                },
                modifier = Modifier.semantics {
                    contentDescription = label
                    stateDescription = format(shown)
                },
            )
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

private fun Light.status(): String = when {
    !reachable -> "Not reachable"
    state.on != true -> "Off"
    state.brightness != null -> "On, ${state.brightness}%"
    else -> "On"
}

@Composable
private fun Light.shownColor(): Color {
    val hue = state.hue
    if (!isOn) return MaterialTheme.colorScheme.surfaceVariant
    if (hue != null) return Color.hsv(hue.toFloat().coerceIn(0f, 360f), (state.saturation ?: 100) / 100f, 1f)
    val coolness = ((state.colorTemperatureKelvin ?: WARMEST_KELVIN) - WARMEST_KELVIN) / (COOLEST_KELVIN - WARMEST_KELVIN).toFloat()
    return lerp(WarmWhite, CoolWhite, coolness.coerceIn(0f, 1f))
}
