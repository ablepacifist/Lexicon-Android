package com.alexdyakin.lexicon.push

import com.alexdyakin.lexicon.Routes
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * One push from Lexicon, after the UnifiedPush library has decrypted it. The server sends the same
 * JSON to browsers and phones: {"title", "body", "url", "data": {"type"}}.
 */
data class PushPayload(val title: String, val body: String, val type: String?) {

    /** The Android notification channel, so each kind can be muted on its own in the phone's settings. */
    val channel: PushChannel get() = PushChannel.forType(type)

    /** The screen a tap opens. */
    val route: String get() = channel.route

    companion object {
        private val json = Json { ignoreUnknownKeys = true }

        /** Null for anything that isn't a Lexicon notification with a title. */
        fun parse(content: ByteArray): PushPayload? {
            val root = runCatching { json.parseToJsonElement(content.decodeToString()).jsonObject }.getOrNull() ?: return null
            val title = root.text("title")?.takeIf { it.isNotBlank() } ?: return null
            val type = (root["data"] as? JsonObject)?.text("type")
            return PushPayload(title = title, body = root.text("body").orEmpty(), type = type)
        }

        private fun JsonObject.text(key: String): String? = runCatching { this[key]?.jsonPrimitive?.contentOrNull }.getOrNull()
    }
}

/** The notification types a player can switch on or off under Profile, plus one for anything newer. */
enum class PushChannel(val id: String, val displayName: String, val important: Boolean) {
    Messages("push_message", "Text messages", important = true),
    Mentions("push_mention", "Mentions of me", important = true),
    VoiceJoins("push_voice_join", "Voice joins", important = false),
    NowPlaying("push_music", "Now playing (music)", important = false),
    WeatherAlerts("push_weather_alert", "Weather alerts", important = true),
    Other("push_other", "Other notifications", important = false);

    /** The screen a push, or a notification on the widget, of this kind opens. */
    val route: String get() = when (this) {
        Messages, Mentions, VoiceJoins -> Routes.VOICE
        NowPlaying -> Routes.MUSIC_STREAM
        WeatherAlerts -> Routes.WEATHER
        Other -> Routes.NOTIFICATIONS
    }

    companion object {
        fun forType(type: String?): PushChannel = when (type) {
            "message" -> Messages
            "mention" -> Mentions
            "voice_join" -> VoiceJoins
            "music" -> NowPlaying
            "weather_alert" -> WeatherAlerts
            else -> Other
        }
    }
}
