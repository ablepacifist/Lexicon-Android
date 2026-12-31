package com.alexdyakin.lexicon.ui.lights

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import com.alexdyakin.lexicon.data.Light
import com.alexdyakin.lexicon.data.LightChange
import com.alexdyakin.lexicon.data.LightState
import com.alexdyakin.lexicon.ui.components.ActionRow
import com.alexdyakin.lexicon.ui.components.LexChip
import com.alexdyakin.lexicon.ui.theme.Radii
import com.alexdyakin.lexicon.ui.theme.Sizes
import com.alexdyakin.lexicon.ui.theme.Spacing
import kotlin.math.roundToInt

private const val WARMEST_KELVIN = 2500
private const val COOLEST_KELVIN = 6500

private val WarmWhite = Color(0xFFFFB95E)
private val CoolWhite = Color(0xFFCFE2FF)
private val WhiteTrack = Brush.horizontalGradient(listOf(WarmWhite, Color.White, CoolWhite))
internal val HueTrack = Brush.horizontalGradient((0..360 step 60).map { Color.hsv(it.toFloat(), 1f, 1f) })

private val ColorChoices = listOf(
    "Red" to 0, "Orange" to 25, "Yellow" to 55, "Green" to 120, "Cyan" to 180, "Blue" to 230, "Purple" to 275, "Pink" to 320,
)

/** Brightness, and either colors or white where a light can show them. [state] is what the sliders start from. */
@Composable
internal fun LightControls(
    state: LightState,
    supportsColor: Boolean,
    supportsColorTemperature: Boolean,
    enabled: Boolean,
    onChange: (LightChange) -> Unit,
) {
    var showsWhite by rememberSaveable { mutableStateOf(supportsColorTemperature && (!supportsColor || state.hue == null)) }
    BrightnessSlider(state.brightness, enabled) { onChange(LightChange(brightness = it)) }
    if (supportsColor && supportsColorTemperature) {
        ActionRow {
            LexChip("Color", selected = !showsWhite, onClick = { showsWhite = false })
            LexChip("White", selected = showsWhite, onClick = { showsWhite = true })
        }
    }
    if (supportsColorTemperature && showsWhite) {
        LightSlider(
            "Warm to cool", state.colorTemperatureKelvin ?: WARMEST_KELVIN, WARMEST_KELVIN..COOLEST_KELVIN, { "$it K" },
            enabled, WhiteTrack,
        ) { onChange(LightChange(colorTemperatureKelvin = it)) }
    }
    if (supportsColor && !showsWhite) ColorControls(state.hue ?: 0, state.saturation ?: 100, enabled, onChange)
}

@Composable
private fun ColorControls(hue: Int, saturation: Int, enabled: Boolean, onChange: (LightChange) -> Unit) {
    ColorChoices.chunked(4).forEach { choices ->
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            choices.forEach { (name, choiceHue) ->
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
    }
    LightSlider("Color", hue, 0..360, { "$it°" }, enabled, HueTrack) { onChange(LightChange(hue = it, saturation = saturation)) }
    LightSlider("Color strength", saturation, 0..100, { "$it%" }, enabled) { onChange(LightChange(hue = hue, saturation = it)) }
}

@Composable
internal fun BrightnessSlider(brightness: Int?, enabled: Boolean = true, onChange: (Int) -> Unit) =
    LightSlider("Brightness", brightness ?: 100, 1..100, { "$it%" }, enabled, onChange = onChange)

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
internal fun Light.shownColor(): Color {
    val hue = state.hue
    if (!isOn) return MaterialTheme.colorScheme.surfaceVariant
    if (hue != null) return Color.hsv(hue.toFloat().coerceIn(0f, 360f), (state.saturation ?: 100) / 100f, 1f)
    val coolness = ((state.colorTemperatureKelvin ?: WARMEST_KELVIN) - WARMEST_KELVIN) / (COOLEST_KELVIN - WARMEST_KELVIN).toFloat()
    return lerp(WarmWhite, CoolWhite, coolness.coerceIn(0f, 1f))
}
