package com.alexdyakin.lexicon.lexi

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.net.ServerSocket
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/**
 * The brain contract, against a real HTTP server. Mirrors the Pi's
 * `tests/test_obrenna_client.py`, because both clients talk to the same gateway and an
 * outage must look the same from either: a clean "unreachable", never a crash.
 */
class BrainClientTest {

    private lateinit var primary: MockWebServer
    private lateinit var fallback: MockWebServer
    private val client = OkHttpClient.Builder()
        .connectTimeout(2, TimeUnit.SECONDS)
        .readTimeout(5, TimeUnit.SECONDS)
        .build()
    private val brain = BrainClient(client, reconnectDelayMs = 1)

    @Before
    fun setUp() {
        primary = MockWebServer().apply { start() }
        fallback = MockWebServer().apply { start() }
    }

    @After
    fun tearDown() {
        primary.shutdown()
        fallback.shutdown()
    }

    private fun request(vararg bases: String) = BrainRequest(
        bases = bases.toList(),
        agentToken = "a".repeat(40),
        projectId = "project-1",
    )

    private fun base(server: MockWebServer) = server.url("/").toString()

    private fun turn() = MockResponse().setResponseCode(202)
        .setBody("{\"id\":\"turn-1\",\"chat_id\":\"chat-1\",\"status\":\"queued\"}")

    private fun events(vararg blocks: String) = MockResponse()
        .setHeader("Content-Type", "text/event-stream")
        .setBody(blocks.joinToString(""))

    private fun event(sequence: Int, type: String, payload: String = "{}") =
        "id: $sequence\nevent: $type\ndata: {\"sequence\":$sequence,\"type\":\"$type\",\"payload\":$payload}\n\n"

    private fun token(sequence: Int, text: String) = event(sequence, "agent.token", "{\"text\":\"$text\"}")

    private fun answer(text: String) = events(token(1, text), event(2, "turn.completed"))

    private fun collect(request: BrainRequest, chatId: String? = null): Pair<TurnResult, List<String>> {
        val tokens = ArrayList<String>()
        val result = brain.streamTurn(request, "what time is it", chatId) { tokens += it }
        return result to tokens
    }

    private inline fun <reified E : Throwable> assertFails(block: () -> Unit): E {
        try {
            block()
        } catch (e: Throwable) {
            if (e is E) return e
            throw e
        }
        throw AssertionError("expected ${E::class.simpleName}")
    }

    // ── the happy path ───────────────────────────────────────────────────────────────

    @Test
    fun `streams tokens in order and returns the final answer`() {
        primary.enqueue(turn())
        primary.enqueue(
            events(
                event(0, "turn.started"),
                ": keepalive\n\n",
                "event: agent.thinking_delta\ndata: {\"ephemeral\":true,\"payload\":{\"text\":\"hmm\"}}\n\n",
                event(1, "agent.phase", "{\"phase\":\"model\"}"),
                token(2, "It is "),
                token(3, "noon."),
                event(4, "agent.done", "{\"final_text\":\"It is noon.\"}"),
                event(5, "turn.completed"),
            ),
        )

        val (result, tokens) = collect(request(base(primary)))

        assertEquals(listOf("It is ", "noon."), tokens)
        assertEquals("It is noon.", result.text)
        assertEquals("chat-1", result.chatId)
    }

    @Test
    fun `sends the same requests the Pi does`() {
        primary.enqueue(turn())
        primary.enqueue(answer("ok"))
        collect(request(base(primary)))

        val create = primary.takeRequest()
        assertEquals("POST", create.method)
        assertEquals("/api/turns", create.path)
        assertEquals("a".repeat(40), create.getHeader("X-Obrenna-Agent-Token"))
        val body = Json.parseToJsonElement(create.body.readUtf8()).jsonObject
        // Obrenna answers 422 to any other field
        assertEquals(
            setOf("message", "project_id", "thinking_enabled", "web_search", "client_request_id"),
            body.keys,
        )
        assertEquals("what time is it", body["message"]!!.jsonPrimitive.content)
        assertEquals("project-1", body["project_id"]!!.jsonPrimitive.content)
        assertEquals("false", body["thinking_enabled"]!!.jsonPrimitive.content)
        assertEquals("true", body["web_search"]!!.jsonPrimitive.content)

        val follow = primary.takeRequest()
        assertEquals("GET", follow.method)
        assertEquals("/api/turns/turn-1/events?after=-1", follow.path)
        assertEquals("a".repeat(40), follow.getHeader("X-Obrenna-Agent-Token"))
        assertEquals("text/event-stream", follow.getHeader("Accept"))
    }

    @Test
    fun `continues an existing conversation`() {
        primary.enqueue(turn())
        primary.enqueue(answer("ok"))
        collect(request(base(primary)), chatId = "chat-3")

        val body = Json.parseToJsonElement(primary.takeRequest().body.readUtf8()).jsonObject
        assertEquals("chat-3", body["chat_id"]!!.jsonPrimitive.content)
        assertFalse("an existing chat already has a project", body.containsKey("project_id"))
    }

    @Test
    fun `without a final text the answer is what was streamed since the last reset`() {
        primary.enqueue(turn())
        primary.enqueue(
            events(
                token(1, "Let me look. "), event(2, "agent.answer_reset"),
                token(3, "Hello "), token(4, "there."), event(5, "turn.completed"),
            ),
        )
        assertEquals("Hello there.", collect(request(base(primary))).first.text)
    }

    @Test
    fun `a failed turn is a brain error`() {
        primary.enqueue(turn())
        primary.enqueue(events(event(1, "turn.failed", "{\"detail\":\"model not loaded\"}")))
        val error = assertFails<BrainError> { collect(request(base(primary))) }
        assertTrue(error.message!!.contains("model not loaded"))
    }

    // ── dropped connections ──────────────────────────────────────────────────────────

    @Test
    fun `an answer that is cut off continues where it stopped without repeating anything`() {
        primary.enqueue(turn())
        primary.enqueue(events(token(1, "The first sentence. ")))
        primary.enqueue(events(token(1, "The first sentence. "), token(2, "The second."), event(3, "turn.completed")))

        val (result, tokens) = collect(request(base(primary)))

        assertEquals(listOf("The first sentence. ", "The second."), tokens)
        assertEquals("The first sentence. The second.", result.text)
        primary.takeRequest()
        primary.takeRequest()
        assertEquals("/api/turns/turn-1/events?after=1", primary.takeRequest().path)
    }

    @Test
    fun `an answer that never comes back is unreachable, or cut off once it has been spoken`() {
        primary.enqueue(turn())
        repeat(4) { primary.enqueue(events(": keepalive\n\n")) }
        assertFails<BrainUnreachable> { collect(request(base(primary))) }
        assertEquals(5, primary.requestCount)

        primary.enqueue(turn())
        primary.enqueue(events(token(1, "The first sentence. ")))
        repeat(4) { primary.enqueue(MockResponse().setResponseCode(530)) }
        assertFails<BrainError> { collect(request(base(primary))) }
    }

    // ── outages ──────────────────────────────────────────────────────────────────────

    @Test
    fun `a tunnel with no origin fails over to the next base with the same request id`() {
        primary.enqueue(MockResponse().setResponseCode(530))
        fallback.enqueue(turn())
        fallback.enqueue(answer("from the LAN"))

        val (result, _) = collect(request(base(primary), base(fallback)))

        assertEquals("from the LAN", result.text)
        val requestIds = listOf(primary, fallback).map {
            Json.parseToJsonElement(it.takeRequest().body.readUtf8()).jsonObject["client_request_id"]
        }
        assertEquals(1, requestIds.toSet().size)
        assertEquals("the answer is read where the turn was made", 1, primary.requestCount)
    }

    @Test
    fun `every origin-down status reads as unreachable`() {
        for (status in BrainClient.ORIGIN_DOWN_STATUSES) {
            primary.enqueue(MockResponse().setResponseCode(status))
            assertFails<BrainUnreachable> { collect(request(base(primary))) }
        }
    }

    @Test
    fun `a refused connection fails over to the next base`() {
        val closedPort = ServerSocket(0).use { it.localPort }
        fallback.enqueue(turn())
        fallback.enqueue(answer("still here"))

        val (result, _) = collect(request("http://127.0.0.1:$closedPort", base(fallback)))

        assertEquals("still here", result.text)
    }

    @Test
    fun `nothing reachable is BrainUnreachable`() {
        val closedPort = ServerSocket(0).use { it.localPort }
        assertFails<BrainUnreachable> { collect(request("http://127.0.0.1:$closedPort")) }
    }

    @Test
    fun `something that is not Obrenna is BrainUnreachable`() {
        primary.enqueue(MockResponse().setBody("<html>Welcome</html>"))
        assertFails<BrainUnreachable> { collect(request(base(primary))) }
    }

    @Test
    fun `a genuine server error is not retried elsewhere`() {
        primary.enqueue(MockResponse().setResponseCode(500))
        assertFails<BrainError> { collect(request(base(primary), base(fallback))) }
        assertEquals(0, fallback.requestCount)
    }

    @Test
    fun `a rejected token is an auth error and is not retried`() {
        primary.enqueue(MockResponse().setResponseCode(403))
        assertFails<BrainAuthError> { collect(request(base(primary), base(fallback))) }
        assertEquals(0, fallback.requestCount)
    }

    // ── cancellation ─────────────────────────────────────────────────────────────────

    @Test
    fun `cancelling the call abandons the turn without trying other bases`() {
        primary.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
        assertCancelled()
        assertEquals(0, fallback.requestCount)
    }

    @Test
    fun `cancelling during the answer does not reconnect`() {
        primary.enqueue(turn())
        primary.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
        assertCancelled()
        assertEquals(2, primary.requestCount)
    }

    private fun assertCancelled() {
        val inFlight = AtomicReference<Call>()
        val canceller = Thread {
            Thread.sleep(500)
            inFlight.get().cancel()
        }.apply { start() }
        assertFails<TurnCancelled> {
            brain.streamTurn(request(base(primary), base(fallback)), "hi", null, onCall = { inFlight.set(it) }) {}
        }
        canceller.join()
    }

    // ── SSE parsing ──────────────────────────────────────────────────────────────────

    @Test
    fun `multi-line data is joined and the event name resets per block`() {
        val events = ArrayList<Pair<String, String>>()
        val source = okio.Buffer().writeUtf8("event: a\ndata: one\ndata: two\n\ndata: plain\n\n: comment\n")
        parseSse(source) { event, data -> events += event to data }
        assertEquals(listOf("a" to "one\ntwo", "message" to "plain"), events)
    }

    @Test
    fun `a final block without a trailing blank line is still delivered`() {
        var last: String? = null
        parseSse(okio.Buffer().writeUtf8("data: tail")) { _, data -> last = data }
        assertEquals("tail", last)
    }

    @Test
    fun `an empty stream delivers nothing`() {
        var seen: String? = null
        parseSse(okio.Buffer()) { _, data -> seen = data }
        assertNull(seen)
    }
}
