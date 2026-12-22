package com.alexdyakin.lexicon.widget

import android.content.Context
import android.os.SystemClock
import android.widget.RemoteViews
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.unit.dp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.action.ActionParameters
import androidx.glance.action.actionParametersOf
import androidx.glance.action.clickable
import androidx.glance.appwidget.AndroidRemoteViews
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.action.ActionCallback
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.action.actionStartService
import androidx.glance.appwidget.provideContent
import androidx.glance.layout.Alignment
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.layout.width
import com.alexdyakin.lexicon.R
import com.alexdyakin.lexicon.Routes
import com.alexdyakin.lexicon.lexi.LexiService
import com.alexdyakin.lexicon.lexi.timers.Timer

/** Lexi on or off, an Ask button that skips the wake word, and the running timers counting down. */
class LexiWidget : GlanceAppWidget() {

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val dependencies = context.widgetDependencies()
        dependencies.widgetData().checkSignedIn()
        provideContent {
            val signedIn by dependencies.widgetData().signedIn.collectAsState()
            val timers by dependencies.timerStore().timers.collectAsState()
            val lexiState by dependencies.lexiAssistant().state.collectAsState()
            WidgetPanel {
                when (val model = lexiWidgetModel(signedIn, LexiService.isRunning(lexiState), timers)) {
                    LexiWidgetModel.SignedOut -> SignedOutMessage(context)
                    is LexiWidgetModel.Ready -> LexiContent(context, model)
                }
            }
        }
    }
}

class LexiWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = LexiWidget()
}

@Composable
private fun LexiContent(context: Context, model: LexiWidgetModel.Ready) {
    val openLexi = openScreen(context, Routes.LEXI)
    Row(modifier = GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Image(
            provider = ImageProvider(R.drawable.ic_lexi),
            contentDescription = null,
            modifier = GlanceModifier.size(28.dp).clickable(openLexi),
        )
        Spacer(GlanceModifier.width(8.dp))
        Column(modifier = GlanceModifier.defaultWeight().clickable(openLexi)) {
            WidgetText("Lexi", style = TitleStyle)
            WidgetText(if (model.lexiOn) "Listening" else "Off", style = CaptionStyle)
        }
        // A microphone service can't be started from the background, so with Lexi off this opens its screen instead.
        IconButton(
            icon = R.drawable.ic_widget_microphone,
            description = "Ask Lexi",
            onClick = if (model.lexiOn) actionStartService(LexiService.askIntent(context)) else openLexi,
        )
    }
    if (model.timers.isEmpty()) {
        Spacer(GlanceModifier.height(8.dp))
        WidgetText("No timers running", style = CaptionStyle, modifier = GlanceModifier.clickable(openLexi))
        return
    }
    model.timers.forEach { timer ->
        Spacer(GlanceModifier.height(4.dp))
        TimerRow(context, timer)
    }
    if (model.moreTimers > 0) {
        WidgetText("and ${model.moreTimers} more", style = CaptionStyle, modifier = GlanceModifier.padding(top = 4.dp))
    }
}

@Composable
private fun TimerRow(context: Context, timer: Timer) {
    Row(modifier = GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        // A Chronometer counts down by itself, so the widget isn't redrawn every second. Its width is fixed:
        // left to size itself, it takes the whole row and pushes the name and the X out.
        AndroidRemoteViews(countdown(context, timer, CountdownLayout), modifier = GlanceModifier.width(COUNTDOWN_WIDTH))
        WidgetText(timer.label, style = BodyStyle, maxLines = 1, modifier = GlanceModifier.defaultWeight())
        IconButton(
            icon = R.drawable.ic_widget_close,
            description = "Stop ${timer.label}",
            onClick = actionRunCallback<StopTimerAction>(actionParametersOf(StopTimerAction.endsAt to timer.endsAtMillis)),
            size = 32.dp,
        )
    }
}

/** Room for "1:00:00", the longest a countdown shows for timers under ten hours. */
private val COUNTDOWN_WIDTH = 76.dp

private fun countdown(context: Context, timer: Timer, layout: Int): RemoteViews =
    RemoteViews(context.packageName, layout).apply {
        val base = SystemClock.elapsedRealtime() + (timer.endsAtMillis - System.currentTimeMillis())
        setChronometer(R.id.timer_countdown, base, null, true)
        setChronometerCountDown(R.id.timer_countdown, true)
    }

/** The X next to a timer. Timers are told apart by when they end. */
class StopTimerAction : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        val endsAtMillis = parameters[endsAt] ?: return
        val store = context.widgetDependencies().timerStore()
        store.remove(store.timers.value.filter { it.endsAtMillis == endsAtMillis })
    }

    companion object {
        val endsAt = ActionParameters.Key<Long>("endsAtMillis")
    }
}
