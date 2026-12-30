package com.alexdyakin.lexicon.widget

import com.alexdyakin.lexicon.Routes
import com.alexdyakin.lexicon.data.ApiResult
import com.alexdyakin.lexicon.data.AppNotification
import com.alexdyakin.lexicon.data.CurrentWeather
import com.alexdyakin.lexicon.data.HomeLights
import com.alexdyakin.lexicon.data.Light
import com.alexdyakin.lexicon.data.LightState
import com.alexdyakin.lexicon.data.MediaFile
import com.alexdyakin.lexicon.data.WeatherAlert
import com.alexdyakin.lexicon.data.WeatherAnswer
import com.alexdyakin.lexicon.data.WeatherHour
import com.alexdyakin.lexicon.data.WeatherPeriod
import com.alexdyakin.lexicon.data.WeatherReport
import com.alexdyakin.lexicon.lexi.timers.Timer
import com.alexdyakin.lexicon.media.LastQueue
import com.alexdyakin.lexicon.media.PlayerState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WidgetModelsTest {

    private fun timer(minutes: Int) = Timer(endsAtMillis = minutes * 60_000L, seconds = minutes * 60)

    // ── Lexi ─────────────────────────────────────────────────────────────────────────

    @Test
    fun `signed out the Lexi widget shows nothing of the last player`() {
        assertEquals(LexiWidgetModel.SignedOut, lexiWidgetModel(signedIn = false, lexiOn = true, timers = listOf(timer(1))))
    }

    @Test
    fun `shows whether Lexi is on, with no timers`() {
        assertEquals(LexiWidgetModel.Ready(lexiOn = false, timers = emptyList(), moreTimers = 0), lexiWidgetModel(true, false, emptyList()))
        assertEquals(LexiWidgetModel.Ready(lexiOn = true, timers = emptyList(), moreTimers = 0), lexiWidgetModel(true, true, emptyList()))
    }

    @Test
    fun `shows the three soonest timers and counts the rest`() {
        val timers = listOf(timer(1), timer(2), timer(3), timer(4))
        val model = lexiWidgetModel(true, true, timers) as LexiWidgetModel.Ready

        assertEquals(timers.take(3), model.timers)
        assertEquals(1, model.moreTimers)
    }

    // ── Now playing ──────────────────────────────────────────────────────────────────

    private val playing = PlayerState(connected = true, mediaId = "4", title = "Dragon Rider", subtitle = "music", isPlaying = true, hasNext = true)
    private val nothing = PlayerState(connected = true)
    private val roadTrip = LastQueue(listOf(MediaFile(id = 1, title = "First", mediaType = "MUSIC"), MediaFile(id = 2, title = "Second", mediaType = "MUSIC")), index = 1, name = "Road trip")

    @Test
    fun `signed out the player widget shows nothing of the last player`() {
        assertEquals(NowPlayingModel.SignedOut, nowPlayingModel(false, playing, roadTrip, "Stream song"))
    }

    @Test
    fun `what plays comes first, with the screen its title opens`() {
        assertEquals(
            NowPlayingModel.Playing("Dragon Rider", "music", isPlaying = true, hasNext = true, route = Routes.AUDIO_PLAYER),
            nowPlayingModel(true, playing, roadTrip, "Stream song"),
        )
        assertEquals(Routes.AUDIOBOOKS, (nowPlayingModel(true, playing.copy(isAudiobook = true), null, null) as NowPlayingModel.Playing).route)
        assertEquals(Routes.VIDEO_PLAYER, (nowPlayingModel(true, playing.copy(isVideo = true), null, null) as NowPlayingModel.Playing).route)
    }

    @Test
    fun `a paused song still shows, with a play button`() {
        val model = nowPlayingModel(true, playing.copy(isPlaying = false), null, null) as NowPlayingModel.Playing
        assertEquals(false, model.isPlaying)
    }

    @Test
    fun `with nothing playing it offers the last queue at the song it stopped at`() {
        assertEquals(NowPlayingModel.Resume("Road trip", "Second", Routes.AUDIO_PLAYER), nowPlayingModel(true, nothing, roadTrip, "Stream song"))
        assertEquals(UNNAMED_QUEUE, (nowPlayingModel(true, nothing, roadTrip.copy(name = ""), null) as NowPlayingModel.Resume).queueName)
    }

    @Test
    fun `an audiobook resumes on the audiobook screen`() {
        val book = LastQueue(listOf(MediaFile(id = 9, title = "Chapter 1", mediaType = "AUDIOBOOK")))
        assertEquals(Routes.AUDIOBOOKS, (nowPlayingModel(true, nothing, book, null) as NowPlayingModel.Resume).route)
    }

    @Test
    fun `with nothing to resume it shows the music stream`() {
        assertEquals(NowPlayingModel.Stream("Stream song"), nowPlayingModel(true, nothing, null, "Stream song"))
        assertEquals(NowPlayingModel.Stream(null), nowPlayingModel(true, nothing, null, ""))
        assertEquals(NowPlayingModel.Stream(null), nowPlayingModel(true, nothing, null, null))
    }

    // ── Notifications ────────────────────────────────────────────────────────────────

    private fun notification(id: Long, type: String) = AppNotification(id = id, type = type, title = "Title $id", body = "Body $id", createdAt = "2026-12-22T10:00:00")

    @Test
    fun `signed out the notifications widget shows none of them`() {
        assertEquals(NotificationsModel.SignedOut, notificationsModel(false, SavedNotifications(2, listOf(notification(1, "message"))), false))
    }

    @Test
    fun `nothing fetched yet shows as loading`() {
        assertEquals(NotificationsModel.Loading, notificationsModel(true, null, false))
        assertEquals(NotificationsModel.Loading, notificationsModel(true, null, true))
    }

    @Test
    fun `shows the unread count and the latest three, each opening its own screen`() {
        val saved = SavedNotifications(
            unreadCount = 5,
            items = listOf(notification(1, "message"), notification(2, "music"), notification(3, "event_created"), notification(4, "mention")),
            fetchedAtMillis = 1_000,
        )
        val model = notificationsModel(true, saved, lastFetchFailed = false) as NotificationsModel.Ready

        assertEquals(5, model.unreadCount)
        assertEquals(listOf("Title 1", "Title 2", "Title 3"), model.lines.map { it.title })
        assertEquals(listOf(Routes.VOICE, Routes.MUSIC_STREAM, Routes.NOTIFICATIONS), model.lines.map { it.route })
        assertNull(model.offlineSinceMillis)
    }

    @Test
    fun `offline it keeps the last list and says how old it is`() {
        val saved = SavedNotifications(1, listOf(notification(1, "message")), fetchedAtMillis = 1_000)
        val model = notificationsModel(true, saved, lastFetchFailed = true) as NotificationsModel.Ready

        assertEquals(listOf("Title 1"), model.lines.map { it.title })
        assertEquals(1_000L, model.offlineSinceMillis)
    }

    @Test
    fun `an empty list is ready, not loading`() {
        assertEquals(NotificationsModel.Ready(0, emptyList(), null), notificationsModel(true, SavedNotifications(), false))
    }

    // ── Weather ──────────────────────────────────────────────────────────────────────

    private val report = WeatherReport(
        place = "Minneapolis, MN",
        summary = "Snow likely starting around 8 AM tomorrow.",
        current = CurrentWeather(description = "Cloudy", temperature = 39, feelsLike = 36),
        hourly = (9..20).map { WeatherHour(timeLabel = "$it", temperature = 30 + it, precipitationChance = if (it > 10) 40 else 0) },
        daily = listOf(
            WeatherPeriod(name = "Today", daytime = true, temperature = 41, detailedForecast = "Cloudy, with a high near 41."),
            WeatherPeriod(name = "Tonight", daytime = false, temperature = 24),
            WeatherPeriod(name = "Wednesday", daytime = true, temperature = 30),
        ),
        alerts = listOf(WeatherAlert(event = "Winter Storm Warning", description = "A long description.")),
    )

    @Test
    fun `only what the weather widget shows is kept on the phone`() {
        val saved = SavedWeather.from(WeatherAnswer(enabled = true, weather = report), fetchedAtMillis = 5)

        assertEquals(WEATHER_HOURS_SHOWN, saved.report!!.hourly.size)
        assertEquals(listOf("Today", "Tonight"), saved.report!!.daily.map { it.name })
        assertEquals(listOf(WeatherAlert(event = "Winter Storm Warning")), saved.report!!.alerts)
    }

    @Test
    fun `the weather widget shows now, today and the next hours`() {
        val saved = SavedWeather.from(WeatherAnswer(enabled = true, weather = report), fetchedAtMillis = 5)
        val model = weatherWidgetModel(signedIn = true, saved = saved, lastFetchFailed = false) as WeatherWidgetModel.Ready

        assertEquals("39°F", model.temperature)
        assertEquals("Feels like 36°F", model.feelsLike)
        assertEquals("High 41, Low 24", model.highAndLow)
        assertEquals("Winter Storm Warning", model.alert)
        assertEquals(WeatherHourLine("9", "39°F", null), model.hours.first())
        assertEquals("40%", model.hours.last().precipitationChance)
        assertNull(model.offlineSinceMillis)
    }

    @Test
    fun `the weather widget says when it couldn't update, turned off or signed out`() {
        val saved = SavedWeather.from(WeatherAnswer(enabled = true, weather = report), fetchedAtMillis = 5)
        assertEquals(5L, (weatherWidgetModel(true, saved, lastFetchFailed = true) as WeatherWidgetModel.Ready).offlineSinceMillis)
        assertEquals(WeatherWidgetModel.TurnedOff, weatherWidgetModel(true, SavedWeather(enabled = false), false))
        assertEquals(WeatherWidgetModel.Loading, weatherWidgetModel(true, null, false))
        assertEquals(WeatherWidgetModel.SignedOut, weatherWidgetModel(false, saved, false))
    }

    // ── Lights ───────────────────────────────────────────────────────────────────────

    private fun light(on: Boolean, reachable: Boolean = true) = Light(reachable = reachable, state = LightState(on = on))
    private fun answered(hubConnected: Boolean) =
        LightsAnswer(ApiResult.Success(HomeLights(hubConnected, listOf(light(true), light(false), light(true, reachable = false)))), 1_000)

    @Test
    fun `the lights are only for admins`() {
        assertEquals(LightsWidgetModel.SignedOut, lightsWidgetModel(false, answered(true)))
        assertEquals(LightsWidgetModel.AdminsOnly, lightsWidgetModel(true, LightsAnswer(ApiResult.Unauthorized, 1_000)))
    }

    @Test
    fun `counts the lights that are on, with when that was`() {
        assertEquals(LightsWidgetModel.Ready("1 of 3 on", 1_000), lightsWidgetModel(true, answered(true)))
    }

    @Test
    fun `says what is wrong with the lights instead of an old count`() {
        assertEquals(LightsWidgetModel.Ready("The light hub is not connected", null), lightsWidgetModel(true, answered(false)))
        assertEquals(LightsWidgetModel.Ready("No connection", null), lightsWidgetModel(true, LightsAnswer(ApiResult.Failure("No connection"), 1_000)))
        assertEquals(LightsWidgetModel.Ready("Loading...", null), lightsWidgetModel(true, null))
    }
}
