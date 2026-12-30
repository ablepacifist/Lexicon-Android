package com.alexdyakin.lexicon.data

import com.alexdyakin.lexicon.data.di.SseOkHttp
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.sse.EventSource
import okhttp3.sse.EventSourceListener
import okhttp3.sse.EventSources
import java.io.IOException
import javax.inject.Inject

/** Lexicon's live feed of the lights. */
class LightUpdates internal constructor(
    private val client: OkHttpClient,
    private val json: Json,
    private val lexiconUrl: String,
) {
    @Inject constructor(@SseOkHttp client: OkHttpClient, json: Json) : this(client, json, ApiUrls.LEXICON)

    /** The lights as they are now, then again on every change. Ends, or fails with an IOException, when the connection does. */
    fun stream(): Flow<HomeLights> = callbackFlow {
        val request = Request.Builder().url("${lexiconUrl}api/lights/updates").build()
        val source = EventSources.createFactory(client).newEventSource(request, object : EventSourceListener() {
            override fun onEvent(eventSource: EventSource, id: String?, type: String?, data: String) {
                if (type == "lights") runCatching { json.decodeFromString<HomeLights>(data) }.onSuccess { trySend(it) }
            }

            override fun onClosed(eventSource: EventSource) {
                close()
            }

            override fun onFailure(eventSource: EventSource, t: Throwable?, response: Response?) {
                close(IOException("The light updates stopped (HTTP ${response?.code})", t))
            }
        })
        awaitClose { source.cancel() }
    }.conflate()
}
