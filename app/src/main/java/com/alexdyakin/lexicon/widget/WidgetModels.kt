package com.alexdyakin.lexicon.widget

import com.alexdyakin.lexicon.Routes
import com.alexdyakin.lexicon.data.ApiResult
import com.alexdyakin.lexicon.data.AppNotification
import com.alexdyakin.lexicon.data.HomeLights
import com.alexdyakin.lexicon.data.MediaKind
import com.alexdyakin.lexicon.data.WeatherAlert
import com.alexdyakin.lexicon.data.WeatherAnswer
import com.alexdyakin.lexicon.data.WeatherReport
import com.alexdyakin.lexicon.lexi.timers.Timer
import com.alexdyakin.lexicon.media.LastQueue
import com.alexdyakin.lexicon.media.PlayerState
import com.alexdyakin.lexicon.push.PushChannel
import kotlinx.serialization.Serializable

/** What each widget shows, worked out from the app's state. Kept free of Android so it can be tested on the JVM. */

const val TIMERS_SHOWN = 3
const val NOTIFICATIONS_SHOWN = 3
const val WEATHER_HOURS_SHOWN = 4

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

/** What the last try to hear from the lights gave, and when. */
data class LightsAnswer(val result: ApiResult<HomeLights>, val atMillis: Long)

sealed interface LightsWidgetModel {
    data object SignedOut : LightsWidgetModel

    /** Signed in as someone who may not control the lights. */
    data object AdminsOnly : LightsWidgetModel

    /** [asOfMillis] is when [status] was true, for a count of lights that may have changed since. */
    data class Ready(val status: String, val asOfMillis: Long?) : LightsWidgetModel
}

fun lightsWidgetModel(signedIn: Boolean, answer: LightsAnswer?): LightsWidgetModel {
    if (!signedIn) return LightsWidgetModel.SignedOut
    return when (val result = answer?.result) {
        null -> LightsWidgetModel.Ready("Loading...", null)
        ApiResult.Unauthorized -> LightsWidgetModel.AdminsOnly
        is ApiResult.Failure -> LightsWidgetModel.Ready(result.message, null)
        is ApiResult.Success -> {
            val home = result.data
            if (home.hubConnected) LightsWidgetModel.Ready("${home.lights.count { it.isOn }} of ${home.lights.size} on", answer.atMillis)
            else LightsWidgetModel.Ready("The light hub is not connected", null)
        }
    }
}

/**
 * The weather last fetched, kept on the phone so the widget has something to show while offline. Only what the widget
 * shows is kept: the next few hours, today's day and night, and the names of the alerts.
 */
@Serializable
data class SavedWeather(
    val enabled: Boolean = false,
    val report: WeatherReport? = null,
    val fetchedAtMillis: Long = 0,
) {
    companion object {
        fun from(answer: WeatherAnswer, fetchedAtMillis: Long) = SavedWeather(
            enabled = answer.enabled,
            report = answer.weather?.let { report ->
                report.copy(
                    hourly = report.hourly.take(WEATHER_HOURS_SHOWN),
                    daily = report.daily.take(2),
                    alerts = report.alerts.map { WeatherAlert(event = it.event) },
                )
            },
            fetchedAtMillis = fetchedAtMillis,
        )
    }
}

data class WeatherHourLine(val time: String, val temperature: String, val precipitationChance: String?)

sealed interface WeatherWidgetModel {
    data object SignedOut : WeatherWidgetModel

    /** Nothing fetched yet, and nothing saved from before. */
    data object Loading : WeatherWidgetModel

    /** The player has no weather place. */
    data object TurnedOff : WeatherWidgetModel

    /** [offlineSinceMillis] is when the shown weather was fetched, if the latest try failed; null when it's current. */
    data class Ready(
        val place: String,
        val temperature: String,
        val description: String?,
        val feelsLike: String?,
        val highAndLow: String?,
        val summary: String?,
        val alert: String?,
        val hours: List<WeatherHourLine>,
        val offlineSinceMillis: Long?,
    ) : WeatherWidgetModel
}

fun weatherWidgetModel(signedIn: Boolean, saved: SavedWeather?, lastFetchFailed: Boolean): WeatherWidgetModel {
    if (!signedIn) return WeatherWidgetModel.SignedOut
    if (saved == null) return WeatherWidgetModel.Loading
    if (!saved.enabled) return WeatherWidgetModel.TurnedOff
    val report = saved.report ?: return WeatherWidgetModel.Loading
    val unit = report.temperatureUnit
    val high = report.daily.firstOrNull { it.daytime }?.temperature
    val low = report.daily.firstOrNull { !it.daytime }?.temperature
    return WeatherWidgetModel.Ready(
        place = report.place,
        temperature = report.current?.temperature?.let { "$it$unit" } ?: "--",
        description = report.current?.description,
        feelsLike = report.current?.let { current ->
            current.feelsLike?.takeIf { it != current.temperature }?.let { "Feels like $it$unit" }
        },
        highAndLow = listOfNotNull(high?.let { "High $it" }, low?.let { "Low $it" }).joinToString(", ").ifEmpty { null },
        summary = report.summary,
        alert = report.alerts.joinToString(", ") { it.event }.ifEmpty { null },
        hours = report.hourly.take(WEATHER_HOURS_SHOWN).map { hour ->
            WeatherHourLine(
                time = hour.timeLabel,
                temperature = hour.temperature?.let { "$it$unit" } ?: "--",
                precipitationChance = hour.precipitationChance?.takeIf { it > 0 }?.let { "$it%" },
            )
        },
        offlineSinceMillis = saved.fetchedAtMillis.takeIf { lastFetchFailed },
    )
}
