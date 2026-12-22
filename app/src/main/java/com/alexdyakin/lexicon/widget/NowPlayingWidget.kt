package com.alexdyakin.lexicon.widget

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.unit.dp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.action.Action
import androidx.glance.action.ActionParameters
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.action.ActionCallback
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.layout.Alignment
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.size
import androidx.glance.layout.width
import androidx.glance.text.Text
import com.alexdyakin.lexicon.R
import com.alexdyakin.lexicon.Routes
import kotlinx.coroutines.withTimeoutOrNull

/** What the app's player is playing, with play/pause and next; otherwise the last queue to resume, or the music stream. */
class NowPlayingWidget : GlanceAppWidget() {

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val dependencies = context.widgetDependencies()
        val data = dependencies.widgetData()
        data.checkSignedIn()
        // The stream's song is only needed when there is nothing on the phone to show.
        val nothingLocal = dependencies.playerConnection().state.value.mediaId == null &&
            dependencies.lastQueueStore().queue.value == null
        if (nothingLocal) withTimeoutOrNull(FETCH_TIMEOUT_MS) { data.refreshStream() }
        provideContent {
            val signedIn by data.signedIn.collectAsState()
            val player by dependencies.playerConnection().state.collectAsState()
            val lastQueue by dependencies.lastQueueStore().queue.collectAsState()
            val streamTitle by data.streamTitle.collectAsState()
            WidgetPanel {
                when (val model = nowPlayingModel(signedIn, player, lastQueue, streamTitle)) {
                    NowPlayingModel.SignedOut -> SignedOutMessage(context)
                    is NowPlayingModel.Playing -> NowPlayingRow(
                        heading = model.title.ifBlank { "Playing" },
                        detail = model.subtitle,
                        open = openScreen(context, model.route),
                    ) {
                        IconButton(
                            icon = if (model.isPlaying) R.drawable.ic_widget_pause else R.drawable.ic_widget_play,
                            description = if (model.isPlaying) "Pause" else "Play",
                            onClick = actionRunCallback<PlayPauseAction>(),
                        )
                        Spacer(GlanceModifier.width(6.dp))
                        IconButton(R.drawable.ic_widget_next, "Next", if (model.hasNext) actionRunCallback<NextAction>() else null)
                    }
                    is NowPlayingModel.Resume -> NowPlayingRow(
                        heading = model.song,
                        detail = model.queueName,
                        open = openScreen(context, model.route),
                    ) {
                        IconButton(R.drawable.ic_widget_play, "Resume ${model.queueName}", actionRunCallback<ResumeAction>())
                    }
                    is NowPlayingModel.Stream -> NowPlayingRow(
                        heading = model.title ?: "Music stream",
                        detail = if (model.title != null) "On the stream" else "Nothing playing right now",
                        open = openScreen(context, Routes.MUSIC_STREAM),
                    ) {}
                }
            }
        }
    }

    private companion object {
        const val FETCH_TIMEOUT_MS = 10_000L
    }
}

class NowPlayingWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = NowPlayingWidget()
}

@Composable
private fun NowPlayingRow(heading: String, detail: String, open: Action, buttons: @Composable () -> Unit) {
    Row(modifier = GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
        Image(
            provider = ImageProvider(R.drawable.logo_lexicon),
            contentDescription = null,
            modifier = GlanceModifier.size(44.dp).cornerRadius(8.dp).clickable(open),
        )
        Spacer(GlanceModifier.width(10.dp))
        Column(modifier = GlanceModifier.defaultWeight().clickable(open)) {
            Text(heading, style = TitleStyle, maxLines = 1)
            if (detail.isNotBlank()) Text(detail, style = CaptionStyle, maxLines = 1)
        }
        buttons()
    }
}

class PlayPauseAction : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) =
        context.widgetDependencies().playerConnection().togglePlayPause()
}

class NextAction : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) =
        context.widgetDependencies().playerConnection().next()
}

/** Picks the last queue up at the song and position it stopped at. */
class ResumeAction : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        context.widgetDependencies().playerConnection().resumeLastQueue()
    }
}
