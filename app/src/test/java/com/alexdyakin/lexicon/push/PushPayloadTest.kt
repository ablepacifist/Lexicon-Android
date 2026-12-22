package com.alexdyakin.lexicon.push

import com.alexdyakin.lexicon.Routes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Pushes as lexiconServer's NotificationManager sends them, to browsers and phones alike. */
class PushPayloadTest {

    private fun parse(json: String) = PushPayload.parse(json.toByteArray())

    @Test
    fun everyKindOpensItsScreenForPushesAndWidgetsAlike() {
        assertEquals(Routes.VOICE, PushChannel.forType("message").route)
        assertEquals(Routes.VOICE, PushChannel.forType("mention").route)
        assertEquals(Routes.VOICE, PushChannel.forType("voice_join").route)
        assertEquals(Routes.MUSIC_STREAM, PushChannel.forType("music").route)
        assertEquals(Routes.WEATHER, PushChannel.forType("weather_alert").route)
        assertEquals(Routes.NOTIFICATIONS, PushChannel.forType("event_created").route)
        assertEquals(Routes.NOTIFICATIONS, PushChannel.forType(null).route)
    }

    @Test
    fun aMessageOpensVoiceChatUnderTheTextMessagesChannel() {
        val payload = parse("""{"title":"Sam","body":"Line one\nline two","url":"/voice","data":{"type":"message"}}""")!!
        assertEquals("Sam", payload.title)
        assertEquals("Line one\nline two", payload.body)
        assertEquals(PushChannel.Messages, payload.channel)
        assertEquals(Routes.VOICE, payload.route)
    }

    @Test
    fun eachTypeTheServerSendsHasItsOwnChannel() {
        assertEquals(PushChannel.Mentions, PushChannel.forType("mention"))
        assertEquals(PushChannel.VoiceJoins, PushChannel.forType("voice_join"))
        assertEquals(PushChannel.NowPlaying, PushChannel.forType("music"))
        assertEquals(Routes.MUSIC_STREAM, parse("""{"title":"Now playing","data":{"type":"music"}}""")!!.route)
    }

    @Test
    fun aWeatherAlertIsAnImportantNotificationOfItsOwnThatOpensTheWeather() {
        val payload = parse("""{"title":"Winter Storm Warning for Minneapolis, MN","body":"Heavy snow","url":"/weather","data":{"type":"weather_alert"}}""")!!
        assertEquals(PushChannel.WeatherAlerts, payload.channel)
        assertEquals(true, payload.channel.important)
        assertEquals(Routes.WEATHER, payload.route)
    }

    @Test
    fun aPushWithoutATypeStillShowsAndOpensTheNotificationsScreen() {
        // The website's own test pushes and anything newer than this app have no known type.
        val payload = parse("""{"title":"Hello","body":"From the server"}""")!!
        assertEquals(PushChannel.Other, payload.channel)
        assertEquals(Routes.NOTIFICATIONS, payload.route)
        assertEquals(PushChannel.Other, parse("""{"title":"Raid","data":{"type":"holdfast_raid"}}""")!!.channel)
    }

    @Test
    fun aMissingBodyIsEmpty() {
        assertEquals("", parse("""{"title":"Only a title","data":{"type":"mention"}}""")!!.body)
    }

    @Test
    fun anythingThatIsNotALexiconNotificationIsIgnored() {
        assertNull(parse("not json"))
        assertNull(parse("""["a","list"]"""))
        assertNull(parse("""{"body":"no title"}"""))
        assertNull(parse("""{"title":"   "}"""))
        assertNull(PushPayload.parse(byteArrayOf(0xC3.toByte(), 0x28, 0x00, 0x7F)))
    }
}
