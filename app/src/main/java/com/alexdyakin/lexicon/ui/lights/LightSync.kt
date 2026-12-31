package com.alexdyakin.lexicon.ui.lights

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.alexdyakin.lexicon.data.ALL_LIGHTS
import com.alexdyakin.lexicon.data.HomeLights
import com.alexdyakin.lexicon.data.LightShow
import com.alexdyakin.lexicon.data.LightShowMode
import com.alexdyakin.lexicon.data.LightShowRequest
import com.alexdyakin.lexicon.data.SyncDevice
import com.alexdyakin.lexicon.ui.components.LexButton
import com.alexdyakin.lexicon.ui.components.LexTone
import com.alexdyakin.lexicon.ui.theme.Radii
import com.alexdyakin.lexicon.ui.theme.Spacing
import kotlin.math.abs

private const val TIMING_STEP_MS = 50

/** What moves the lights by themselves right now, on every tab. */
@Composable
internal fun LightNowCard(show: LightShow, home: HomeLights, devices: List<SyncDevice>, viewModel: LightsViewModel) {
    val scene = home.scenes.firstOrNull { it.id == show.sceneId }
    val device = devices.firstOrNull { it.id == show.deviceId }
    LightsCard(highlighted = true) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.md)) {
            NameAndDetail(
                if (show.mode == LightShowMode.SCENE) scene?.name ?: "A scene" else "Synced to ${device?.name ?: "a device"}",
                show.describe(device),
                Modifier.weight(1f),
            )
            LexButton("Stop", { viewModel.stopShow() }, tone = LexTone.Primary)
        }
        if (scene != null) Box(Modifier.fillMaxWidth().height(Spacing.sm).background(scene.stripe(), Radii.pill))
        BrightnessSlider(show.brightness) { viewModel.startShow(show.toRequest().copy(brightness = it)) }
    }
}

/** Something the lights can sync to; [synced] while they do. */
@Composable
internal fun SyncDeviceRow(device: SyncDevice, synced: Boolean, enabled: Boolean, onChoose: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Row(
        Modifier
            .fillMaxWidth()
            .clip(Radii.card)
            .background(colors.surface)
            .border(if (synced) 2.dp else 1.dp, if (synced) colors.primary else colors.outline, Radii.card)
            .selectable(synced, enabled, Role.Button, onClick = onChoose)
            .padding(horizontal = Spacing.lg, vertical = Spacing.md)
            .alpha(if (enabled) 1f else 0.4f),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.md),
    ) {
        NameAndDetail(device.name, device.describe(), Modifier.weight(1f))
        if (synced) Text("Synced", style = MaterialTheme.typography.labelLarge, color = colors.primary)
    }
}

/** For music and video: how much earlier or later the lights react. */
@Composable
internal fun TimingCard(show: LightShow, viewModel: LightsViewModel) = LightsCard {
    LightSlider("Timing", show.timingMillis / TIMING_STEP_MS, -20..20, { describeTiming(it * TIMING_STEP_MS) }) {
        viewModel.startShow(show.toRequest().copy(timingMillis = it * TIMING_STEP_MS))
    }
    Note("Move this if the lights are ahead of the music or behind it.")
}

internal fun LightShow.toRequest() = LightShowRequest(
    mode, groupName, sceneId, deviceId, brightness = brightness, secondsPerColor = secondsPerColor, timingMillis = timingMillis,
)

private fun SyncDevice.describe(): String = when {
    mode == LightShowMode.GAME -> if (available) "Its screen and sound" else "Not connected"
    playing != null -> "Playing \"$playing\""
    else -> "Nothing playing"
}

private fun LightShow.describe(device: SyncDevice?): String {
    val where = if (groupName == ALL_LIGHTS) "all lights" else groupName
    return when (mode) {
        LightShowMode.SCENE -> "Moving on $where"
        LightShowMode.PLAYBACK ->
            if (device?.playing != null) "Playing \"${device.playing}\" on $where" else "Waiting for it to play something."
        LightShowMode.GAME ->
            if (device?.available == true) "Following the game on $where"
            else "Waiting: it isn't connected. Check that it is on and its light helper is running."
    }
}

private fun describeTiming(millis: Int): String = when {
    millis == 0 -> "Normal"
    millis > 0 -> "$millis ms earlier"
    else -> "${abs(millis)} ms later"
}
