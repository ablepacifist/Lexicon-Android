package com.alexdyakin.lexicon.ui.lights

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.alexdyakin.lexicon.data.Light
import com.alexdyakin.lexicon.data.LightChange
import com.alexdyakin.lexicon.data.LightState
import com.alexdyakin.lexicon.ui.components.LexButton
import com.alexdyakin.lexicon.ui.components.SwitchRow
import com.alexdyakin.lexicon.ui.theme.Radii
import com.alexdyakin.lexicon.ui.theme.Sizes
import com.alexdyakin.lexicon.ui.theme.Spacing

@Composable
internal fun LightsCard(highlighted: Boolean = false, content: @Composable () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Card(
        shape = Radii.card,
        colors = CardDefaults.cardColors(containerColor = colors.surface),
        border = if (highlighted) BorderStroke(2.dp, colors.primary) else null,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(Spacing.lg), verticalArrangement = Arrangement.spacedBy(Spacing.sm)) { content() }
    }
}

/** A name with a line below it, taking the room that the rest of its row leaves. */
@Composable
internal fun NameAndDetail(name: String, detail: String, modifier: Modifier = Modifier) {
    Column(modifier) {
        Text(name, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** One switch for several lights, with their brightness unless a [showRuns] that has its own. */
@Composable
internal fun GroupCard(title: String, lights: List<Light>, showRuns: Boolean, onOpen: () -> Unit, onChange: (LightChange) -> Unit) {
    val reachable = lights.filter { it.reachable }
    val lit = reachable.count { it.isOn }
    LightsCard {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.md)) {
            NameAndDetail(title, if (lit > 0) "$lit of ${lights.size} on" else "All off", Modifier.weight(1f))
            if (lights.any { it.supportsColor || it.supportsColorTemperature }) LexButton("Color", onOpen)
            Switch(
                checked = lit > 0,
                onCheckedChange = { onChange(LightChange(on = it)) },
                enabled = reachable.isNotEmpty(),
                modifier = Modifier.semantics { contentDescription = title },
            )
        }
        if (!showRuns) {
            BrightnessSlider(reachable.startState().brightness, reachable.isNotEmpty()) { onChange(LightChange(brightness = it)) }
        }
    }
}

/** A light and its switch. A tap opens the rest of what it can do. */
@Composable
internal fun LightRow(light: Light, onOpen: () -> Unit, onChange: (LightChange) -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(Radii.card)
            .background(MaterialTheme.colorScheme.surface)
            .clickable(role = Role.Button, onClick = onOpen)
            .padding(horizontal = Spacing.lg, vertical = Spacing.sm),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.md),
    ) {
        Box(
            Modifier
                .size(Sizes.icon)
                .background(light.shownColor(), CircleShape)
                .border(1.dp, MaterialTheme.colorScheme.outline, CircleShape),
        )
        NameAndDetail(light.name, listOfNotNull(light.status(), light.groupName).joinToString(" · "), Modifier.weight(1f))
        Icon(
            Icons.AutoMirrored.Filled.KeyboardArrowRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Switch(
            checked = light.isOn,
            onCheckedChange = { onChange(LightChange(on = it)) },
            enabled = light.reachable,
            modifier = Modifier.semantics { contentDescription = light.name },
        )
    }
}

/** Everything one light can do, or for several lights what any of them can. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun LightSheet(
    title: String,
    lights: List<Light>,
    onChange: (LightChange) -> Unit,
    onDismiss: () -> Unit,
    onEdit: (() -> Unit)? = null,
) {
    val reachable = lights.filter { it.reachable }
    val offered = reachable.ifEmpty { lights }
    val colorLights = offered.filter { it.supportsColor }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = Spacing.xl)
                .padding(bottom = Spacing.xl),
            verticalArrangement = Arrangement.spacedBy(Spacing.sm),
        ) {
            val on = reachable.any { it.isOn }
            val status = if (reachable.isEmpty()) "Not reachable" else if (on) "On" else "Off"
            Text(title, style = MaterialTheme.typography.titleLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
            SwitchRow(status, on, { onChange(LightChange(on = it)) }, enabled = reachable.isNotEmpty())
            LightControls(
                state = colorLights.startState().copy(brightness = offered.startState().brightness),
                supportsColor = colorLights.isNotEmpty(),
                supportsColorTemperature = offered.any { it.supportsColorTemperature },
                enabled = reachable.isNotEmpty(),
                onChange = onChange,
            )
            when {
                colorLights.isEmpty() -> Note(if (lights.size > 1) "These bulbs can't show colors." else "This bulb can't show colors.")
                colorLights.size < lights.size -> Note("Color changes only ${colorLights.joinToString { it.name }}.")
            }
            if (onEdit != null) LexButton("Name and group", onEdit, Modifier.fillMaxWidth())
        }
    }
}

@Composable
internal fun Note(text: String) =
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

/** What the controls for several lights start from: the first one that is on. */
private fun List<Light>.startState(): LightState = (firstOrNull { it.isOn } ?: firstOrNull())?.state ?: LightState()

private fun Light.status(): String = when {
    !reachable -> "Not reachable"
    state.on != true -> "Off"
    state.brightness != null -> "On, ${state.brightness}%"
    else -> "On"
}
