package com.alexdyakin.lexicon.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class LightingRepositoryTest {
    private val json = Json { ignoreUnknownKeys = true; coerceInputValues = true; explicitNulls = false; encodeDefaults = true }
    private val api = FakeLightingApi()
    private val repository = LightingRepository(api, noLightUpdates)

    private fun light(id: Int) = repository.latest.value!!.lights.single { it.id == id }

    /** Lexicon's real answer, trimmed. */
    @Test
    fun `reads Lexicon's answer, and sends only what changes`() {
        val home = json.decodeFromString<HomeLights>(
            """
            {"status":200,"success":true,"message":"OK","hubConnected":true,"groups":["Office"],"lights":[
              {"id":4,"name":"lamp","type":"TAPO","groupName":"Office","supportsColor":true,"supportsColorTemperature":true,
               "reachable":true,"state":{"on":true,"brightness":35,"hue":null,"saturation":null,"colorTemperatureKelvin":2700}},
              {"id":5,"name":"Philips light","type":"ZIGBEE","groupName":null,"supportsColor":false,
               "supportsColorTemperature":false,"reachable":false,
               "state":{"on":null,"brightness":null,"hue":null,"saturation":null,"colorTemperatureKelvin":null}}]}
            """.trimIndent(),
        )
        assertEquals(LightState(on = true, brightness = 35, colorTemperatureKelvin = 2700), home.lights[0].state)
        assertNull(home.lights[1].groupName)
        assertEquals("""{"brightness":30}""", json.encodeToString(LightChange(brightness = 30)))
        assertNull(home.show)
        assertEquals("""{"name":"Hall"}""", json.encodeToString(UpdateLightRequest("Hall", null)))
    }

    @Test
    fun `scenes and the running show are read as Lexicon writes them`() {
        val home = json.decodeFromString<HomeLights>(
            """
            {"hubConnected":true,"syncDevices":[{"id":"lexi","name":"Lexi Pi","mode":"PLAYBACK","available":true,"playing":"A song"},
              {"id":"game-alison","name":"Alison","mode":"GAME","available":false,"playing":null}],"lights":[],"groups":[],"scenes":[
              {"id":1,"name":"Sunset","colors":[{"hue":40,"saturation":100,"brightness":90}],"secondsPerColor":1.5,"savedLights":null},
              {"id":2,"name":"Evening","colors":null,"secondsPerColor":null,
               "savedLights":{"7":{"on":true,"brightness":35,"hue":null,"saturation":null,"colorTemperatureKelvin":2700}}}],
             "show":{"mode":"PLAYBACK","sceneId":null,"deviceId":"lexi","groupName":"all","brightness":80,"secondsPerColor":5.0,
              "timingMillis":-100}}
            """.trimIndent(),
        )
        assertEquals(listOf(LightColor(40, 100, 90)), home.scenes[0].colors)
        assertEquals(2700, home.scenes[1].savedLights!!.getValue(7).colorTemperatureKelvin)
        assertEquals(LightShow(LightShowMode.PLAYBACK, null, "lexi", "all", 80, 5.0, -100), home.show)
        assertEquals(
            listOf(
                SyncDevice("lexi", "Lexi Pi", LightShowMode.PLAYBACK, available = true, playing = "A song"),
                SyncDevice("game-alison", "Alison", LightShowMode.GAME, available = false),
            ),
            home.syncDevices,
        )
        assertEquals(
            """{"mode":"GAME","groupName":"all","deviceId":"game-alison"}""",
            json.encodeToString(LightShowRequest(LightShowMode.GAME, "all", deviceId = "game-alison")),
        )
        assertEquals("""{"name":"Evening"}""", json.encodeToString(SaveSceneRequest("Evening", null, null)))
    }

    @Test
    fun `a change shows at once, only on the lights that can make it`() = runTest {
        repository.refresh()
        repository.changeGroup(ALL_LIGHTS, LightChange(hue = 0, saturation = 100))
        assertEquals(LightState(on = true, brightness = 60, hue = 0, saturation = 100), light(1).state)
        assertEquals(api.hall, light(2))

        repository.changeGroup(ALL_LIGHTS, LightChange(brightness = 10))
        assertEquals(10, light(1).state.brightness)
        assertEquals(LightState(on = true, brightness = 10), light(2).state)
        assertEquals(api.porch, light(3))

        repository.changeLight(1, LightChange(colorTemperatureKelvin = 3000))
        assertEquals(LightState(on = true, brightness = 10, colorTemperatureKelvin = 3000), light(1).state)

        repository.changeGroup("Office", LightChange(on = false))
        assertEquals(listOf(false, true), listOf(light(1).isOn, light(2).isOn))
    }

    @Test
    fun `a refused change is taken back, with Lexicon's reason`() = runTest {
        repository.refresh()
        api.refusal = 503 to "The light hub on the Pi is not connected."
        val result = repository.changeLight(2, LightChange(on = true))
        assertEquals("The light hub on the Pi is not connected.", (result as ApiResult.Failure).message)
        assertEquals(api.hall, light(2))
    }

    @Test
    fun `live updates arrive, and a lost connection ends them`() = runBlocking {
        MockWebServer().use { server ->
            fun event(name: String, data: String) = "event:$name\ndata:$data\n\n"
            val off = api.home.copy(lights = listOf(api.lamp.copy(state = LightState(on = false))))
            server.enqueue(
                MockResponse().setHeader("Content-Type", "text/event-stream")
                    .setBody(event("heartbeat", "ping") + event("lights", json.encodeToString(off))),
            )
            server.enqueue(MockResponse().setResponseCode(502))
            server.start()
            val updates = LightUpdates(OkHttpClient(), json, server.url("/").toString())
            withContext(Dispatchers.IO) {
                withTimeout(10_000) {
                    assertEquals(listOf(off), updates.stream().toList())
                    assertTrue(runCatching { updates.stream().first() }.exceptionOrNull() is IOException)
                }
            }
            assertEquals("/api/lights/updates", server.takeRequest().path)
        }
    }
}
