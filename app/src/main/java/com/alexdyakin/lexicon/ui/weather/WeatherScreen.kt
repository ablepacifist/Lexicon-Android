package com.alexdyakin.lexicon.ui.weather

import android.Manifest
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import com.alexdyakin.lexicon.data.CurrentWeather
import com.alexdyakin.lexicon.data.WeatherAlert
import com.alexdyakin.lexicon.data.WeatherHour
import com.alexdyakin.lexicon.data.WeatherLocation
import com.alexdyakin.lexicon.data.WeatherPeriod
import com.alexdyakin.lexicon.data.WeatherReport
import com.alexdyakin.lexicon.lexi.PlaceFinder
import com.alexdyakin.lexicon.ui.components.ActionRow
import com.alexdyakin.lexicon.ui.components.ConfirmDialog
import com.alexdyakin.lexicon.ui.components.ErrorBox
import com.alexdyakin.lexicon.ui.components.LaunchedWhileResumed
import com.alexdyakin.lexicon.ui.components.LexButton
import com.alexdyakin.lexicon.ui.components.LexChip
import com.alexdyakin.lexicon.ui.components.LexTone
import com.alexdyakin.lexicon.ui.components.LoadingBox
import com.alexdyakin.lexicon.ui.components.ScreenScaffold
import com.alexdyakin.lexicon.ui.components.SectionHeader
import com.alexdyakin.lexicon.ui.components.SplitActions
import com.alexdyakin.lexicon.ui.components.SwitchRow
import com.alexdyakin.lexicon.ui.pokemon.map.OsmMap
import com.alexdyakin.lexicon.ui.pokemon.map.OsmMapHandle
import com.alexdyakin.lexicon.ui.theme.Radii
import com.alexdyakin.lexicon.ui.theme.Sizes
import com.alexdyakin.lexicon.ui.theme.Spacing
import kotlinx.coroutines.delay

/** Lexicon keeps a report for a few minutes, so asking more often than this gets the same one. */
private const val REFRESH_MILLIS = 10 * 60_000L

/** The middle of the lower 48 states, for a map with no place chosen yet. */
private const val COUNTRY_LATITUDE = 39.5
private const val COUNTRY_LONGITUDE = -98.35
private const val COUNTRY_ZOOM = 4.0
private const val PLACE_ZOOM = 10.0

/** What the location permission was asked for, so the answer can carry it out. */
private enum class LocationUse { CHOOSE_PLACE, FOLLOW_PHONE }

@Composable
fun WeatherScreen(onBack: () -> Unit, viewModel: WeatherViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsState()
    val context = LocalContext.current
    var askedFor by rememberSaveable { mutableStateOf<LocationUse?>(null) }
    var confirmingTurnOff by remember { mutableStateOf(false) }

    val requestLocation = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { grants ->
        val use = askedFor
        askedFor = null
        when {
            grants.values.none { it } -> viewModel.locationNotAllowed()
            use == LocationUse.CHOOSE_PLACE -> viewModel.useCurrentLocation()
            use == LocationUse.FOLLOW_PHONE -> viewModel.setFollowDeviceLocation(true)
        }
    }
    val withLocation = { use: LocationUse ->
        if (PlaceFinder.hasPermission(context)) {
            if (use == LocationUse.CHOOSE_PLACE) viewModel.useCurrentLocation() else viewModel.setFollowDeviceLocation(true)
        } else {
            askedFor = use
            requestLocation.launch(
                arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION),
            )
        }
    }

    BackHandler(enabled = state.choosingPlace) { viewModel.closePlaceChooser() }

    LaunchedWhileResumed {
        viewModel.load()
        while (true) {
            delay(REFRESH_MILLIS)
            viewModel.refreshWeather()
        }
    }

    ScreenScaffold(
        title = if (state.choosingPlace) "Choose a weather place" else "Weather",
        onBack = if (state.choosingPlace) viewModel::closePlaceChooser else onBack,
        actions = {
            if (state.settings?.enabled == true && !state.choosingPlace) {
                IconButton(onClick = { viewModel.refreshWeather() }, enabled = !state.loadingWeather) {
                    Icon(Icons.Filled.Refresh, contentDescription = "Refresh the weather")
                }
            }
        },
    ) { padding ->
        val settings = state.settings
        when {
            state.choosingPlace -> PlaceChooser(
                saved = settings?.location,
                saving = state.saving,
                message = state.message,
                onUseCurrentLocation = { withLocation(LocationUse.CHOOSE_PLACE) },
                onChoose = viewModel::choosePlace,
                onCancel = viewModel::closePlaceChooser,
                padding = padding,
            )
            state.loadingSettings -> LoadingBox(padding)
            settings == null -> ErrorBox(state.settingsError ?: "Couldn't load the weather settings.", { viewModel.load() }, padding)
            !settings.enabled -> TurnedOff(state.message, padding, onChoosePlace = viewModel::openPlaceChooser)
            else -> LazyColumn(
                modifier = Modifier.fillMaxSize().padding(padding),
                contentPadding = PaddingValues(Spacing.gutter),
                verticalArrangement = Arrangement.spacedBy(Spacing.md),
            ) {
                val report = state.report
                when {
                    report != null -> report(report, state.usingDeviceLocation)
                    state.weatherError != null -> item { Notice(state.weatherError!!) }
                    else -> item { Text("Getting the weather...", color = MaterialTheme.colorScheme.onSurfaceVariant) }
                }
                item {
                    SettingsCard(
                        location = settings.location,
                        saving = state.saving,
                        message = state.message,
                        locationAllowed = PlaceFinder.hasPermission(context),
                        onUnits = viewModel::setUnits,
                        onFollow = { follow ->
                            if (follow) withLocation(LocationUse.FOLLOW_PHONE) else viewModel.setFollowDeviceLocation(false)
                        },
                        onChangePlace = viewModel::openPlaceChooser,
                        onTurnOff = { confirmingTurnOff = true },
                    )
                }
            }
        }
    }

    if (confirmingTurnOff) {
        ConfirmDialog(
            title = "Turn off the weather?",
            message = "Your weather place is forgotten and weather alerts stop. You can turn it on again any time.",
            confirmLabel = "Turn off",
            onConfirm = viewModel::turnOff,
            onDismiss = { confirmingTurnOff = false },
        )
    }
}

private fun androidx.compose.foundation.lazy.LazyListScope.report(report: WeatherReport, usingDeviceLocation: Boolean) {
    item {
        Column {
            Text(report.place, style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.onBackground)
            val where = if (usingDeviceLocation) "Where the phone is. " else ""
            Text(
                where + (report.updatedAt?.let { "Updated $it." } ?: ""),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (report.stale) {
                Text(
                    "The National Weather Service isn't answering, so part of this is older than usual.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }
    }
    items(report.alerts) { AlertCard(it) }
    report.summary?.let { summary -> item { Text(summary, style = MaterialTheme.typography.bodyLarge) } }
    report.current?.let { current -> item { NowCard(current, report) } }
    if (report.hourly.isNotEmpty()) {
        item { SectionHeader("Next 48 hours") }
        item {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                items(report.hourly) { HourCard(it, report) }
            }
        }
    }
    if (report.daily.isNotEmpty()) {
        item { SectionHeader("Seven days") }
        items(report.daily) { PeriodRow(it, report.temperatureUnit) }
    }
    item {
        Text(
            "From the National Weather Service.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun WeatherCard(color: Color = MaterialTheme.colorScheme.surface, content: @Composable () -> Unit) {
    Card(shape = Radii.card, colors = CardDefaults.cardColors(containerColor = color), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(Spacing.lg), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) { content() }
    }
}

@Composable
private fun Notice(text: String) = WeatherCard {
    Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
}

@Composable
private fun AlertCard(alert: WeatherAlert) {
    var open by rememberSaveable(alert.event, alert.starts) { mutableStateOf(false) }
    val severe = alert.severity == "Extreme" || alert.severity == "Severe"
    WeatherCard(if (severe) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.tertiaryContainer) {
        Column(Modifier.fillMaxWidth().clickable { open = !open }) {
            Text(alert.event, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            val period = listOfNotNull(alert.starts?.let { "From $it" }, alert.ends?.let { "until $it" }).joinToString(" ")
            if (period.isNotEmpty()) Text(period, style = MaterialTheme.typography.bodySmall)
            alert.headline?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
            if (open) {
                alert.description?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                alert.instruction?.let { Text(it, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Bold) }
                alert.sender?.let { Text(it, style = MaterialTheme.typography.labelSmall) }
            } else {
                Text("Tap for details", style = MaterialTheme.typography.labelSmall)
            }
        }
    }
}

@Composable
private fun NowCard(current: CurrentWeather, report: WeatherReport) = WeatherCard {
    Text("Now", style = MaterialTheme.typography.titleMedium)
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.lg)) {
        Text(
            current.temperature?.let { "$it${report.temperatureUnit}" } ?: "--",
            fontSize = 48.sp,
            fontWeight = FontWeight.Light,
        )
        Column {
            current.description?.let { Text(it, style = MaterialTheme.typography.titleMedium) }
            current.feelsLike?.let { Text("Feels like $it${report.temperatureUnit}", style = MaterialTheme.typography.bodyMedium) }
        }
    }
    Fact("Precipitation", current.precipitation ?: ("None" + (current.precipitationChance?.let { ", $it% chance this hour" } ?: "")))
    Fact("Wind", current.wind)
    Fact("Humidity", current.humidity?.let { "$it%" })
    Fact("Dew point", current.dewpoint?.let { "$it${report.temperatureUnit}" })
    Fact("Sunrise", report.sun?.sunrise)
    Fact("Sunset", report.sun?.sunset)
    val measured = listOfNotNull(current.station, current.observedAt?.let { "at $it" }).joinToString(" ")
    if (measured.isNotEmpty()) {
        Text("Measured $measured", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun Fact(label: String, value: String?) {
    if (value == null) return
    Row(Modifier.fillMaxWidth()) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.width(110.dp))
        Text(value, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
    }
}

@Composable
private fun HourCard(hour: WeatherHour, report: WeatherReport) {
    Card(shape = Radii.card, colors = CardDefaults.cardColors(MaterialTheme.colorScheme.surface), modifier = Modifier.width(96.dp)) {
        Column(Modifier.padding(Spacing.sm), verticalArrangement = Arrangement.spacedBy(Spacing.xxs)) {
            Text(hour.dayLabel, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(hour.timeLabel, style = MaterialTheme.typography.labelLarge)
            Text(hour.temperature?.let { "$it${report.temperatureUnit}" } ?: "--", style = MaterialTheme.typography.titleLarge)
            hour.feelsLike?.takeIf { it != hour.temperature }?.let {
                Text("Feels $it", style = MaterialTheme.typography.labelSmall)
            }
            Text(hour.precipitation ?: hour.sky ?: "", style = MaterialTheme.typography.labelSmall, maxLines = 3)
            hour.precipitationChance?.let { Text("$it% precip.", style = MaterialTheme.typography.labelSmall) }
            hour.humidity?.let { Text("$it% humid", style = MaterialTheme.typography.labelSmall) }
            hour.wind?.let { Text(it, style = MaterialTheme.typography.labelSmall, maxLines = 2) }
        }
    }
}

@Composable
private fun PeriodRow(period: WeatherPeriod, temperatureUnit: String) {
    var open by rememberSaveable(period.startTime) { mutableStateOf(false) }
    WeatherCard {
        Column(Modifier.fillMaxWidth().clickable { open = !open }) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(period.name, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                period.precipitationChance?.takeIf { it > 0 }?.let {
                    Text("$it%  ", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                }
                Text(
                    period.temperature?.let { "${if (period.daytime) "High" else "Low"} $it$temperatureUnit" } ?: "",
                    style = MaterialTheme.typography.titleSmall,
                )
            }
            period.shortForecast?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
            if (open) {
                period.detailedForecast?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
            }
        }
    }
}

@Composable
private fun SettingsCard(
    location: WeatherLocation?,
    saving: Boolean,
    message: String?,
    locationAllowed: Boolean,
    onUnits: (String) -> Unit,
    onFollow: (Boolean) -> Unit,
    onChangePlace: () -> Unit,
    onTurnOff: () -> Unit,
) = WeatherCard {
    Text("Settings", style = MaterialTheme.typography.titleMedium)
    location?.placeName?.let { Text("Weather place: $it", style = MaterialTheme.typography.bodyMedium) }
    ActionRow {
        LexChip("Fahrenheit, mph", selected = location?.units != "METRIC", onClick = { onUnits("IMPERIAL") }, enabled = !saving)
        LexChip("Celsius, km/h", selected = location?.units == "METRIC", onClick = { onUnits("METRIC") }, enabled = !saving)
    }
    SwitchRow(
        label = "Follow the phone's location in this app",
        checked = location?.followDeviceLocation == true && locationAllowed,
        onCheckedChange = onFollow,
        enabled = !saving,
    )
    Text(
        "Outside the United States, or when the location is off, the weather place is used. The website and alerts always use the weather place.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    message?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
    Spacer(Modifier.height(Spacing.xs))
    SplitActions(
        secondary = { LexButton("Turn off", onClick = onTurnOff, tone = LexTone.Destructive, enabled = !saving, modifier = Modifier.fillMaxWidth()) },
        primary = { LexButton("Change place", onClick = onChangePlace, enabled = !saving, modifier = Modifier.fillMaxWidth()) },
    )
    Text(
        "Weather alerts for the weather place arrive as notifications. Switch them off under Profile, Notifications.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun TurnedOff(message: String?, padding: PaddingValues, onChoosePlace: () -> Unit) {
    Box(Modifier.fillMaxSize().padding(padding).padding(Spacing.gutter), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(Spacing.md)) {
            Text("Weather is off", style = MaterialTheme.typography.titleMedium)
            Text(
                "Choose a place in the United States to see its weather from the National Weather Service. Only that place is saved.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            message?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
            LexButton("Choose a place", onClick = onChoosePlace, tone = LexTone.Primary)
        }
    }
}

/** A map with a pin fixed in the middle: move the map under it, or use where the phone is. */
@Composable
private fun PlaceChooser(
    saved: WeatherLocation?,
    saving: Boolean,
    message: String?,
    onUseCurrentLocation: () -> Unit,
    onChoose: (Double, Double) -> Unit,
    onCancel: () -> Unit,
    padding: PaddingValues,
) {
    var map by remember { mutableStateOf<OsmMapHandle?>(null) }
    Box(Modifier.fillMaxSize().padding(padding)) {
        OsmMap(
            handle = { handle ->
                map = handle
                handle.centreOn(saved?.latitude ?: COUNTRY_LATITUDE, saved?.longitude ?: COUNTRY_LONGITUDE)
            },
            modifier = Modifier.fillMaxSize(),
            initialZoom = if (saved != null) PLACE_ZOOM else COUNTRY_ZOOM,
        )
        Icon(
            Icons.Filled.Place,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.error,
            // The tip of the pin, not its middle, marks the place
            modifier = Modifier.align(Alignment.Center).size(Sizes.iconLg + 8.dp).offset(y = -(Sizes.iconLg + 8.dp) / 2),
        )
        Card(
            shape = Radii.card,
            colors = CardDefaults.cardColors(MaterialTheme.colorScheme.surface),
            modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(Spacing.gutter),
        ) {
            Column(Modifier.padding(Spacing.lg), verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                Text(
                    "Move the map until the pin is on your weather place, or use where the phone is now.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                message?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
                LexButton(
                    "Use my current location",
                    onClick = onUseCurrentLocation,
                    icon = Icons.Filled.MyLocation,
                    enabled = !saving,
                    modifier = Modifier.fillMaxWidth(),
                )
                SplitActions(
                    secondary = { LexButton("Cancel", onClick = onCancel, modifier = Modifier.fillMaxWidth()) },
                    primary = {
                        LexButton(
                            "Use this place",
                            onClick = { map?.centre()?.let { (latitude, longitude) -> onChoose(latitude, longitude) } },
                            tone = LexTone.Primary,
                            enabled = !saving && map != null,
                            loading = saving,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    },
                )
            }
        }
    }
}
