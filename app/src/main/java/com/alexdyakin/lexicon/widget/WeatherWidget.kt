package com.alexdyakin.lexicon.widget

import android.content.Context
import android.text.format.DateUtils
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.provideContent
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.width
import androidx.glance.text.FontWeight
import com.alexdyakin.lexicon.Routes
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The weather at the player's weather place: now, and the next few hours. Refreshed by weather alert pushes, whenever
 * the app loads the weather, and every 30 minutes.
 */
class WeatherWidget : GlanceAppWidget() {

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val data = context.widgetDependencies().widgetData()
        data.checkSignedIn()
        if (data.weatherIsStale) withTimeoutOrNull(FETCH_TIMEOUT_MS) { data.refreshWeather() }
        provideContent {
            val signedIn by data.signedIn.collectAsState()
            val saved by data.weather.collectAsState()
            val failed by data.weatherFetchFailed.collectAsState()
            WidgetPanel {
                Column(modifier = GlanceModifier.fillMaxSize().clickable(openScreen(context, Routes.WEATHER))) {
                    when (val model = weatherWidgetModel(signedIn, saved, failed)) {
                        WeatherWidgetModel.SignedOut -> SignedOutMessage(context)
                        WeatherWidgetModel.Loading -> {
                            WidgetText("Weather", style = TitleStyle)
                            WidgetText("Loading...", style = CaptionStyle)
                        }
                        WeatherWidgetModel.TurnedOff -> Message("Weather is off. Tap to choose a weather place.")
                        is WeatherWidgetModel.Ready -> WeatherContent(model)
                    }
                }
            }
        }
    }

    private companion object {
        /** Finding the phone's position can take 5 seconds before Lexicon is even asked. */
        const val FETCH_TIMEOUT_MS = 20_000L
    }
}

class WeatherWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = WeatherWidget()
}

@Composable
private fun Message(text: String) {
    Box(modifier = GlanceModifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        WidgetText(text, style = BodyStyle)
    }
}

@Composable
private fun WeatherContent(model: WeatherWidgetModel.Ready) {
    WidgetText(model.place, style = TitleStyle, maxLines = 1)
    Row(modifier = GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        WidgetText(model.temperature, style = TitleStyle.copy(fontSize = 30.sp, fontWeight = FontWeight.Normal))
        Spacer(GlanceModifier.width(10.dp))
        Column(modifier = GlanceModifier.defaultWeight()) {
            model.description?.let { WidgetText(it, style = BodyStyle, maxLines = 1) }
            val details = listOfNotNull(model.feelsLike, model.highAndLow).joinToString(". ")
            if (details.isNotEmpty()) WidgetText(details, style = CaptionStyle, maxLines = 1)
        }
    }
    model.alert?.let { WidgetText(it, style = BodyStyle.copy(color = WidgetColors.accent, fontWeight = FontWeight.Bold), maxLines = 1) }
    model.summary?.let { WidgetText(it, style = CaptionStyle, maxLines = 2) }
    if (model.hours.isNotEmpty()) {
        Spacer(GlanceModifier.height(6.dp))
        Row(modifier = GlanceModifier.fillMaxWidth()) {
            model.hours.forEach { hour ->
                Column(modifier = GlanceModifier.defaultWeight(), horizontalAlignment = Alignment.CenterHorizontally) {
                    WidgetText(hour.time, style = CaptionStyle, maxLines = 1)
                    WidgetText(hour.temperature, style = BodyStyle, maxLines = 1)
                    WidgetText(hour.precipitationChance ?: " ", style = CaptionStyle.copy(color = WidgetColors.accent), maxLines = 1)
                }
            }
        }
    }
    model.offlineSinceMillis?.let { fetchedAt ->
        val age = DateUtils.getRelativeTimeSpanString(fetchedAt, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS)
        WidgetText("Can't update the weather. Updated $age.", style = CaptionStyle, maxLines = 1)
    }
}
