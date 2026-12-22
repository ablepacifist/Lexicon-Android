package com.alexdyakin.lexicon.widget

import android.content.Context
import android.text.format.DateUtils
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.unit.dp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.provideContent
import androidx.glance.layout.Alignment
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import com.alexdyakin.lexicon.Routes
import com.alexdyakin.lexicon.data.relativeTimeText
import kotlinx.coroutines.withTimeoutOrNull

/** The unread count and the latest notifications. Refreshed when a push arrives, and every 30 minutes. */
class NotificationsWidget : GlanceAppWidget() {

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val data = context.widgetDependencies().widgetData()
        data.checkSignedIn()
        if (data.notificationsAreStale) withTimeoutOrNull(FETCH_TIMEOUT_MS) { data.refreshNotifications() }
        provideContent {
            val signedIn by data.signedIn.collectAsState()
            val saved by data.notifications.collectAsState()
            val failed by data.lastFetchFailed.collectAsState()
            WidgetPanel {
                when (val model = notificationsModel(signedIn, saved, failed)) {
                    NotificationsModel.SignedOut -> SignedOutMessage(context)
                    NotificationsModel.Loading -> {
                        Header(context, unreadCount = 0)
                        WidgetText("Loading...", style = CaptionStyle)
                    }
                    is NotificationsModel.Ready -> NotificationsContent(context, model)
                }
            }
        }
    }

    private companion object {
        const val FETCH_TIMEOUT_MS = 10_000L
    }
}

class NotificationsWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = NotificationsWidget()
}

@Composable
private fun Header(context: Context, unreadCount: Int) {
    Row(
        modifier = GlanceModifier.fillMaxWidth().clickable(openScreen(context, Routes.NOTIFICATIONS)),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        WidgetText("Notifications", style = TitleStyle, modifier = GlanceModifier.defaultWeight())
        if (unreadCount > 0) WidgetText("$unreadCount unread", style = CaptionStyle.copy(color = WidgetColors.accent))
    }
}

@Composable
private fun NotificationsContent(context: Context, model: NotificationsModel.Ready) {
    Header(context, model.unreadCount)
    if (model.lines.isEmpty()) {
        Spacer(GlanceModifier.height(8.dp))
        WidgetText("No notifications yet", style = CaptionStyle)
    }
    model.lines.forEach { line ->
        Spacer(GlanceModifier.height(6.dp))
        Column(modifier = GlanceModifier.fillMaxWidth().clickable(openScreen(context, line.route))) {
            Row(modifier = GlanceModifier.fillMaxWidth()) {
                WidgetText(line.title, style = BodyStyle, maxLines = 1, modifier = GlanceModifier.defaultWeight())
                relativeTimeText(line.createdAt)?.let { WidgetText(it, style = CaptionStyle, maxLines = 1) }
            }
            if (line.body.isNotBlank()) WidgetText(line.body, style = CaptionStyle, maxLines = 1)
        }
    }
    model.offlineSinceMillis?.let { fetchedAt ->
        Spacer(GlanceModifier.height(6.dp))
        val age = DateUtils.getRelativeTimeSpanString(fetchedAt, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS)
        WidgetText("Can't reach Lexicon. Updated $age.", style = CaptionStyle)
    }
}
