package com.alexdyakin.lexicon.widget

import android.content.Context
import android.text.format.DateFormat
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.unit.dp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.action.ActionParameters
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.action.ActionCallback
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.provideContent
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.width
import com.alexdyakin.lexicon.R
import com.alexdyakin.lexicon.Routes
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Date

/**
 * Switches every light on or off, for admins. On and Off are two buttons rather than one that flips, because the
 * widget can be up to 30 minutes behind the lights.
 */
class LightsWidget : GlanceAppWidget() {

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val data = context.widgetDependencies().widgetData()
        data.checkSignedIn()
        if (data.lightsAreStale) withTimeoutOrNull(FETCH_TIMEOUT_MS) { data.refreshLights() }
        provideContent {
            val signedIn by data.signedIn.collectAsState()
            val lights by data.lights.collectAsState()
            WidgetPanel {
                when (val model = lightsWidgetModel(signedIn, lights)) {
                    LightsWidgetModel.SignedOut -> SignedOutMessage(context)
                    LightsWidgetModel.AdminsOnly -> Box(GlanceModifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        WidgetText("Only an admin can control the lights.", style = BodyStyle)
                    }
                    is LightsWidgetModel.Ready -> LightsRow(context, model)
                }
            }
        }
    }

    private companion object {
        const val FETCH_TIMEOUT_MS = 10_000L
    }
}

class LightsWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = LightsWidget()
}

@Composable
private fun LightsRow(context: Context, model: LightsWidgetModel.Ready) {
    Row(modifier = GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
        Column(modifier = GlanceModifier.defaultWeight().clickable(openScreen(context, Routes.LIGHTS))) {
            WidgetText("Lights", style = TitleStyle, maxLines = 1)
            val time = model.asOfMillis?.let { " at " + DateFormat.getTimeFormat(context).format(Date(it)) }.orEmpty()
            WidgetText(model.status + time, style = CaptionStyle, maxLines = 2)
        }
        IconButton(R.drawable.ic_widget_light_off, "All lights off", actionRunCallback<LightsOffAction>())
        Spacer(GlanceModifier.width(6.dp))
        IconButton(R.drawable.ic_widget_light_on, "All lights on", actionRunCallback<LightsOnAction>())
    }
}

class LightsOnAction : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) =
        context.widgetDependencies().widgetData().switchAllLights(on = true)
}

class LightsOffAction : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) =
        context.widgetDependencies().widgetData().switchAllLights(on = false)
}
