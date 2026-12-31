package com.alexdyakin.lexicon.ui.lights

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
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
import com.alexdyakin.lexicon.data.LightColor
import com.alexdyakin.lexicon.data.LightScene
import com.alexdyakin.lexicon.data.LightShow
import com.alexdyakin.lexicon.ui.components.ActionRow
import com.alexdyakin.lexicon.ui.components.ConfirmDialog
import com.alexdyakin.lexicon.ui.components.LexButton
import com.alexdyakin.lexicon.ui.components.LexChip
import com.alexdyakin.lexicon.ui.components.LexTone
import com.alexdyakin.lexicon.ui.theme.Radii
import com.alexdyakin.lexicon.ui.theme.Sizes
import com.alexdyakin.lexicon.ui.theme.Spacing
import kotlin.math.roundToInt

private const val MOST_COLORS = 12
private val SecondsPerColor = 1..60

/** Two scenes next to each other. While [choosingToEdit], a tap opens the scene's editor instead of starting it. */
@Composable
internal fun SceneTiles(
    scenes: List<LightScene>,
    isRunning: (LightScene) -> Boolean,
    enabled: Boolean,
    choosingToEdit: Boolean,
    onChoose: (LightScene) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Row(horizontalArrangement = Arrangement.spacedBy(Spacing.md)) {
        scenes.forEach { scene ->
            val running = isRunning(scene) && !choosingToEdit
            Column(
                Modifier
                    .weight(1f)
                    .clip(Radii.card)
                    .background(colors.surface)
                    .border(if (running) 2.dp else 1.dp, if (running) colors.primary else colors.outline, Radii.card)
                    .selectable(running, enabled, Role.Button) { onChoose(scene) }
                    .padding(Spacing.md)
                    .alpha(if (enabled) 1f else 0.4f),
                verticalArrangement = Arrangement.spacedBy(Spacing.sm),
            ) {
                Box(Modifier.fillMaxWidth().height(Sizes.controlSm).background(scene.stripe(), RoundedCornerShape(Radii.sm)))
                Text(scene.name, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (choosingToEdit) Text("Edit", style = MaterialTheme.typography.labelLarge, color = colors.primary)
            }
        }
        if (scenes.size == 1) Spacer(Modifier.weight(1f))
    }
}

/** How fast the running scene moves. */
@Composable
internal fun SpeedCard(show: LightShow, viewModel: LightsViewModel) = LightsCard {
    LightSlider("Time per color", show.secondsPerColor.roundToInt(), SecondsPerColor, { "$it s" }) {
        viewModel.startShow(show.toRequest().copy(secondsPerColor = it.toDouble()))
    }
}

@Composable
internal fun SceneDialog(draft: SceneDraft, showRuns: Boolean, saving: Boolean, error: String?, viewModel: LightsViewModel) {
    var name by rememberSaveable(draft) { mutableStateOf(draft.name) }
    var colors by remember(draft) { mutableStateOf(draft.colors) }
    var secondsPerColor by remember(draft) { mutableStateOf(draft.secondsPerColor) }
    var moves by rememberSaveable(draft) { mutableStateOf(draft.colors != null) }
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
                if (draft.id == null) {
                    ActionRow {
                        LexChip("Moving colors", selected = moves, onClick = { moves = true })
                        LexChip("The lights as they are now", selected = !moves, onClick = { moves = false }, enabled = !showRuns)
                    }
                    if (showRuns) Note("To save the lights as they are now, stop what is running first.")
                }
                val shownColors = colors
                if (shownColors == null || !moves) {
                    Text("${if (draft.id == null) "Saves" else "Brings back"} the color and brightness of every light.")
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
                "Save",
                {
                    viewModel.save(
                        draft.copy(name = name, colors = colors.takeIf { moves }, secondsPerColor = secondsPerColor.takeIf { moves }),
                    )
                },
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

private fun LightColor.toColor() = Color.hsv(hue.toFloat().coerceIn(0f, 360f), saturation / 100f, brightness / 100f)

/** The scene's colors as a stripe; for a still one, the colors its lights had. */
internal fun LightScene.stripe(): Brush {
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
