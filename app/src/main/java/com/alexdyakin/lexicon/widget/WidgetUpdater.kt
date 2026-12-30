package com.alexdyakin.lexicon.widget

import android.app.WallpaperManager
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.glance.appwidget.updateAll
import com.alexdyakin.lexicon.data.ApiResult
import com.alexdyakin.lexicon.data.LightingRepository
import com.alexdyakin.lexicon.data.NotificationRepository
import com.alexdyakin.lexicon.data.WeatherRepository
import com.alexdyakin.lexicon.lexi.LexiAssistant
import com.alexdyakin.lexicon.lexi.LexiService
import com.alexdyakin.lexicon.lexi.timers.TimerStore
import com.alexdyakin.lexicon.media.LastQueueStore
import com.alexdyakin.lexicon.media.PlayerConnection
import com.alexdyakin.lexicon.push.PushChannel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Redraws the widgets when what they show changes. Widgets only change when told to, so everything that can change
 * one goes through here: timers, Lexi switching on or off, the player, the notification feed, the weather, the lights, pushes,
 * signing out and a new wallpaper.
 */
@Singleton
class WidgetUpdater @Inject constructor(
    @ApplicationContext private val context: Context,
    private val timerStore: TimerStore,
    private val assistant: LexiAssistant,
    private val player: PlayerConnection,
    private val lastQueue: LastQueueStore,
    private val notifications: NotificationRepository,
    private val weather: WeatherRepository,
    private val lighting: LightingRepository,
    private val widgetData: WidgetData,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** Called once, when the app's process starts. */
    fun start() {
        scope.launch {
            combine(timerStore.timers, assistant.state.map(LexiService::isRunning)) { timers, on -> timers to on }
                .distinctUntilChanged()
                .collect { LexiWidget().updateAll(context) }
        }
        scope.launch {
            // Only what the widget shows: the position ticks twice a second while playing.
            combine(player.state, lastQueue.queue) { state, queue ->
                listOf(state.mediaId, state.title, state.subtitle, state.isPlaying, state.hasNext, queue?.current?.id, queue?.name)
            }
                .distinctUntilChanged()
                .collect { NowPlayingWidget().updateAll(context) }
        }
        scope.launch {
            // The first value is the empty feed the repository starts with, not news.
            notifications.feed.drop(1).collect { feed ->
                widgetData.takeFeed(feed)
                NotificationsWidget().updateAll(context)
            }
        }
        scope.launch {
            // Whatever loaded the weather, the screen or the widget itself, the widget shows it
            weather.latest.filterNotNull().collect { answer ->
                widgetData.takeWeather(answer)
                WeatherWidget().updateAll(context)
            }
        }
        scope.launch {
            lighting.latest.filterNotNull().collect { home -> widgetData.takeLights(ApiResult.Success(home)) }
        }
        scope.launch {
            widgetData.lights.drop(1).collect { LightsWidget().updateAll(context) }
        }
        // A new wallpaper can need dark text instead of light, or the other way round. Heard only while the app's
        // process runs; otherwise the widgets catch up at their next redraw.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            WallpaperManager.getInstance(context).addOnColorsChangedListener(
                { _, which -> if (which and WallpaperManager.FLAG_SYSTEM != 0) redrawAll() },
                Handler(Looper.getMainLooper()),
            )
        }
    }

    /** A push arrived: the notification list changed, for a now-playing push so did the stream, and for a weather alert the weather. */
    fun onPush(channel: PushChannel) {
        scope.launch {
            widgetData.refreshNotifications()
            NotificationsWidget().updateAll(context)
        }
        if (channel == PushChannel.WeatherAlerts) {
            // The alert shows on the weather widget too
            scope.launch {
                widgetData.refreshWeather()
                WeatherWidget().updateAll(context)
            }
        }
        if (channel == PushChannel.NowPlaying) {
            scope.launch {
                widgetData.refreshStream()
                NowPlayingWidget().updateAll(context)
            }
        }
    }

    /** After signing in or out, or a new wallpaper, when every widget changes at once. */
    fun redrawAll() {
        widgetData.checkSignedIn()
        scope.launch {
            LexiWidget().updateAll(context)
            NowPlayingWidget().updateAll(context)
            NotificationsWidget().updateAll(context)
            WeatherWidget().updateAll(context)
            LightsWidget().updateAll(context)
        }
    }

    /** On sign-out: the next person on the phone must not see this player's notifications, queue, lights or weather. */
    fun forgetSignedOutPlayer() {
        widgetData.clear()
        weather.forget()
        lighting.forget()
        lastQueue.clear()
        redrawAll()
    }
}
