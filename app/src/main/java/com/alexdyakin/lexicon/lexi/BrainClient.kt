package com.alexdyakin.lexicon.lexi

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import okhttp3.Call
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okio.BufferedSource
import java.io.IOException
import java.util.UUID

/** No configured base answered. This is the "brain is off" signal, not a bug. */
class BrainUnreachable(message: String, cause: Throwable? = null) : IOException(message, cause)

/** The gateway rejected the agent token (401/403). */
class BrainAuthError(message: String) : IOException(message)

/** The brain answered, and the answer was an error. */
class BrainError(message: String) : IOException(message)

/** The turn was cancelled locally, for example because the user tapped Cancel. */
class TurnCancelled : IOException("Turn cancelled")

data class BrainRequest(
    /** Tried in order: the tunnel first, then any LAN address. */
    val bases: List<String>,
    val agentToken: String,
    /** The Obrenna project new chats belong to. It decides the model and whether anything is remembered. */
    val projectId: String,
)

data class TurnResult(val chatId: String?, val text: String)

/**
 * Asks Obrenna a question and streams the answer back token by token.
 *
 * A question is a *turn*: `POST /api/turns` creates it and answers at once with its id, then
 * `GET /api/turns/{id}/events` streams what happens as server-sent events. Obrenna keeps every
 * event, so a dropped connection picks up where it left off, without saying anything twice.
 *
 * A port of `lexi/obrenna_client.py`: the same body, the same `X-Obrenna-Agent-Token` header,
 * and the same rule for when a failure means "try the next base" versus "that was a real
 * answer". Obrenna refuses fields it does not know. Only the transcript crosses the network.
 */
class BrainClient(
    private val http: OkHttpClient,
    private val json: Json = Json { ignoreUnknownKeys = true },
    private val reconnectDelayMs: Long = 1_000,
) {

    /**
     * Runs one turn, calling [onToken] for every answer token as it arrives.
     *
     * Blocking, so call it off the main thread. [onCall] receives each HTTP call as it
     * starts; cancelling that call is how a turn in progress is abandoned, since a blocked
     * socket read ignores coroutine cancellation.
     *
     * @throws BrainUnreachable when no base answered, or the connection was lost for good
     * @throws BrainAuthError when the token was refused
     * @throws BrainError when the brain answered with an error
     * @throws TurnCancelled when the call was cancelled through [onCall]
     */
    fun streamTurn(
        request: BrainRequest,
        message: String,
        chatId: String?,
        onCall: (Call) -> Unit = {},
        onToken: (String) -> Unit,
    ): TurnResult {
        val calls = Calls(request.agentToken, onCall)
        val turn = createTurn(calls, request, message, chatId)
        return TurnResult(turn.chatId, followTurn(calls, turn, onToken))
    }

    private fun createTurn(calls: Calls, request: BrainRequest, message: String, chatId: String?): Turn {
        val body = buildJsonObject {
            put("message", message)
            put("thinking_enabled", false)
            put("web_search", true) // the brain's search queries go to outside search services
            // One id for all attempts: Obrenna then runs the turn once, even when the first answer got lost
            put("client_request_id", UUID.randomUUID().toString())
            if (chatId.isNullOrEmpty()) put("project_id", request.projectId) else put("chat_id", chatId)
        }.toString()

        val bases = request.bases.map { it.trim().trimEnd('/') }.filter { it.isNotEmpty() }
        var lastError: Throwable? = null
        for (base in bases) {
            try {
                calls.start("$base/api/turns") { post(body.toRequestBody(JSON)) }.use { response ->
                    val created = parseObject(response.body!!.string())
                    val turnId = created?.string("id")
                    val turnChatId = created?.string("chat_id")
                    if (turnId != null && turnChatId != null) return Turn(base, turnId, turnChatId)
                    lastError = IOException("$base did not answer like Obrenna")
                }
            } catch (e: IOException) {
                calls.rethrowUnlessLost(e)
                lastError = e
            }
        }
        throw BrainUnreachable("No Obrenna base reachable (${bases.joinToString()})", lastError)
    }

    /** Reads the turn's events until it ends, reconnecting when the connection drops. Returns the answer. */
    private fun followTurn(calls: Calls, turn: Turn, onToken: (String) -> Unit): String {
        var lastSequence = -1L
        val parts = StringBuilder()
        var spoken = false
        var finalText: String? = null
        var errorMessage: String? = null
        var fruitlessReconnects = 0

        while (true) {
            val sequenceBefore = lastSequence
            var lostBecause: IOException? = null
            try {
                calls.start("${turn.base}/api/turns/${turn.id}/events?after=$lastSequence") {
                    header("Accept", "text/event-stream")
                }.use { response ->
                    parseSse(response.body!!.source()) { event, data ->
                        val envelope = parseObject(data) ?: return@parseSse
                        val sequence = (envelope["sequence"] as? JsonPrimitive)?.longOrNull
                        if (sequence != null) { // thinking has none: it is never repeated
                            if (sequence <= lastSequence) return@parseSse
                            lastSequence = sequence
                        }
                        val payload = envelope["payload"] as? JsonObject ?: JsonObject(emptyMap())
                        when (event) {
                            "agent.token" -> {
                                val token = payload.string("text").orEmpty()
                                if (token.isNotEmpty()) {
                                    parts.append(token)
                                    spoken = true
                                    onToken(token)
                                }
                            }
                            "agent.answer_reset" -> parts.clear()
                            "agent.done" -> finalText = payload.string("final_text")
                            "agent.error" -> errorMessage = payload.string("message") // only fatal if the turn fails
                            "turn.completed" -> return finalText ?: parts.toString()
                            "turn.failed" ->
                                throw BrainError("Brain error: ${payload.string("detail") ?: errorMessage ?: "unknown"}")
                            "turn.cancelled" -> throw BrainError("Brain error: the turn was cancelled")
                        }
                    }
                }
            } catch (e: IOException) {
                calls.rethrowUnlessLost(e)
                lostBecause = e
            }
            fruitlessReconnects = if (lastSequence > sequenceBefore) 0 else fruitlessReconnects + 1
            if (fruitlessReconnects > MAX_FRUITLESS_RECONNECTS) {
                if (spoken) throw BrainError("The answer was cut off: ${lostBecause?.message}")
                throw BrainUnreachable("Lost the connection to the brain during its answer", lostBecause)
            }
            Thread.sleep(reconnectDelayMs)
        }
    }

    private class Turn(val base: String, val id: String, val chatId: String)

    /** Starts the HTTP calls of one turn. Cancelling any of them, even a finished one, ends the whole turn. */
    private inner class Calls(private val agentToken: String, private val onCall: (Call) -> Unit) {
        private var current: Call? = null

        fun start(url: String, build: Request.Builder.() -> Unit): Response {
            if (current?.isCanceled() == true) throw TurnCancelled()
            val call = http.newCall(
                Request.Builder()
                    .url(url)
                    .apply { if (agentToken.isNotEmpty()) header(TOKEN_HEADER, agentToken) }
                    .apply(build)
                    .build(),
            )
            current = call
            onCall(call)
            val response = call.execute()
            val refusal = when {
                response.code == 401 || response.code == 403 ->
                    BrainAuthError("Gateway rejected the agent token (${response.code})")
                // A gateway that is up with nothing behind it is still an outage. Cloudflare
                // answers 530 when the tunnel has no connected origin, which is exactly what a
                // powered-off alison looks like from a phone.
                response.code in ORIGIN_DOWN_STATUSES -> OriginDown(response.code)
                !response.isSuccessful -> BrainError("Brain returned ${response.code}")
                else -> return response
            }
            response.close()
            throw refusal
        }

        /** Returns normally only when [error] means the connection was lost, so trying again makes sense. */
        fun rethrowUnlessLost(error: IOException) {
            if (current?.isCanceled() == true) throw TurnCancelled()
            if (error is BrainAuthError || error is BrainError || error is TurnCancelled) throw error
        }
    }

    private fun parseObject(data: String): JsonObject? =
        runCatching { json.parseToJsonElement(data).jsonObject }.getOrNull()

    private fun JsonObject.string(key: String): String? =
        (this[key] as? JsonPrimitive)?.contentOrNull

    private class OriginDown(code: Int) : IOException("Origin down ($code)")

    companion object {
        private const val TOKEN_HEADER = "X-Obrenna-Agent-Token"

        /** How often to reconnect to a turn's events without receiving anything new before giving up. */
        private const val MAX_FRUITLESS_RECONNECTS = 3
        private val JSON = "application/json".toMediaType()

        /** Statuses meaning "the origin behind me is not there", as opposed to "no". */
        val ORIGIN_DOWN_STATUSES = setOf(502, 503, 504, 520, 521, 522, 523, 524, 530)
    }
}

/**
 * Minimal Server-Sent Events parser, the same rules as `_iter_sse` in the Pi's client.
 *
 * Emits (event, data) once per blank-line-terminated block, defaults the event name to
 * "message", and ignores comment lines such as the brain's `: keepalive`.
 */
internal inline fun parseSse(source: BufferedSource, onEvent: (event: String, data: String) -> Unit) {
    var event = "message"
    val data = ArrayList<String>()
    while (true) {
        val line = source.readUtf8Line() ?: break
        when {
            line.isEmpty() -> {
                if (data.isNotEmpty()) onEvent(event, data.joinToString("\n"))
                event = "message"
                data.clear()
            }
            line.startsWith(":") -> Unit
            line.startsWith("event:") -> event = line.removePrefix("event:").trim()
            line.startsWith("data:") -> data += line.removePrefix("data:").trimStart()
        }
    }
    if (data.isNotEmpty()) onEvent(event, data.joinToString("\n"))
}
