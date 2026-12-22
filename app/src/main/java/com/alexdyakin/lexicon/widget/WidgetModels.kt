package com.alexdyakin.lexicon.widget

import com.alexdyakin.lexicon.Routes
import com.alexdyakin.lexicon.data.AppNotification
import com.alexdyakin.lexicon.data.MediaKind
import com.alexdyakin.lexicon.lexi.timers.Timer
import com.alexdyakin.lexicon.media.LastQueue
import com.alexdyakin.lexicon.media.PlayerState
import com.alexdyakin.lexicon.push.PushChannel
import kotlinx.serialization.Serializable

/** What each widget shows, worked out from the app's state. Kept free of Android so it can be tested on the JVM. */

const val TIMERS_SHOWN = 3
const val NOTIFICATIONS_SHOWN = 3

sealed interface LexiWidgetModel {
    data object SignedOut : LexiWidgetModel

    /** [timers] holds at most [TIMERS_SHOWN], the soonest first; [moreTimers] counts the rest. */
    data class Ready(val lexiOn: Boolean, val timers: List<Timer>, val moreTimers: Int) : LexiWidgetModel
}

fun lexiWidgetModel(signedIn: Boolean, lexiOn: Boolean, timers: List<Timer>): LexiWidgetModel =
    if (!signedIn) LexiWidgetModel.SignedOut
    else LexiWidgetModel.Ready(lexiOn, timers.take(TIMERS_SHOWN), (timers.size - TIMERS_SHOWN).coerceAtLeast(0))

sealed interface NowPlayingModel {
    data object SignedOut : NowPlayingModel

    /** Something is loaded in the player, playing or paused. [route] is the player screen the title opens. */
    data class Playing(
        val title: String,
        val subtitle: String,
        val isPlaying: Boolean,
        val hasNext: Boolean,
        val route: String,
    ) : NowPlayingModel

    /** Nothing loaded, but a queue is remembered. [queueName] is the playlist's name, or a stand-in. */
    data class Resume(val queueName: String, val song: String, val route: String) : NowPlayingModel

    /** Nothing to resume: what the shared music stream plays, or null when that isn't known. */
    data class Stream(val title: String?) : NowPlayingModel
}

const val UNNAMED_QUEUE = "Your last queue"

fun nowPlayingModel(signedIn: Boolean, player: PlayerState, lastQueue: LastQueue?, streamTitle: String?): NowPlayingModel {
    if (!signedIn) return NowPlayingModel.SignedOut
    if (player.mediaId != null) {
        return NowPlayingModel.Playing(
            title = player.title,
            subtitle = player.subtitle,
            isPlaying = player.isPlaying,
            hasNext = player.hasNext,
            route = when {
                player.isVideo -> Routes.VIDEO_PLAYER
                player.isAudiobook -> Routes.AUDIOBOOKS
                else -> Routes.AUDIO_PLAYER
            },
        )
    }
    val song = lastQueue?.current
    if (song != null) {
        val route = if (song.kind == MediaKind.AUDIOBOOK) Routes.AUDIOBOOKS else Routes.AUDIO_PLAYER
        return NowPlayingModel.Resume(lastQueue.name.ifBlank { UNNAMED_QUEUE }, song.displayTitle, route)
    }
    return NowPlayingModel.Stream(streamTitle?.takeIf { it.isNotBlank() })
}

/** The notifications last fetched, kept on the phone so the widget has something to show while offline. */
@Serializable
data class SavedNotifications(
    val unreadCount: Int = 0,
    val items: List<AppNotification> = emptyList(),
    val fetchedAtMillis: Long = 0,
)

data class NotificationLine(val title: String, val body: String, val route: String, val createdAt: String)

sealed interface NotificationsModel {
    data object SignedOut : NotificationsModel

    /** Nothing fetched yet, and nothing saved from before. */
    data object Loading : NotificationsModel

    /** [offlineSinceMillis] is when the shown list was fetched, if the latest try failed; null when it's current. */
    data class Ready(val unreadCount: Int, val lines: List<NotificationLine>, val offlineSinceMillis: Long?) : NotificationsModel
}

fun notificationsModel(signedIn: Boolean, saved: SavedNotifications?, lastFetchFailed: Boolean): NotificationsModel {
    if (!signedIn) return NotificationsModel.SignedOut
    if (saved == null) return NotificationsModel.Loading
    return NotificationsModel.Ready(
        unreadCount = saved.unreadCount,
        lines = saved.items.take(NOTIFICATIONS_SHOWN).map {
            NotificationLine(it.title, it.body, PushChannel.forType(it.type).route, it.createdAt)
        },
        offlineSinceMillis = saved.fetchedAtMillis.takeIf { lastFetchFailed },
    )
}
