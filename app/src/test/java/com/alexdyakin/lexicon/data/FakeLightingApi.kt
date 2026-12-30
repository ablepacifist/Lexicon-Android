package com.alexdyakin.lexicon.data

import com.alexdyakin.lexicon.data.api.LightingApi
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.ResponseBody.Companion.toResponseBody
import retrofit2.HttpException
import retrofit2.Response

/** Lexicon's lights as a test sets them. It records what it is asked, and switches nothing by itself. */
class FakeLightingApi : LightingApi {
    val lamp = Light(
        id = 1, name = "Lamp", type = "TAPO", groupName = "Office", supportsColor = true, supportsColorTemperature = true,
        reachable = true, state = LightState(on = true, brightness = 60, hue = 240, saturation = 80),
    )
    val hall = Light(id = 2, name = "Hall", type = "ZIGBEE", reachable = true, state = LightState(on = false, brightness = 40))
    val porch = hall.copy(id = 3, name = "Porch", reachable = false)

    val sunset = LightScene(id = 5, name = "Sunset", colors = listOf(LightColor(30, 100, 100), LightColor(340, 90, 70)), secondsPerColor = 10.0)
    val evening = LightScene(id = 6, name = "Evening", savedLights = mapOf(1 to lamp.state, 2 to hall.state))

    var home = HomeLights(
        hubConnected = true, lights = listOf(lamp, hall, porch), groups = listOf("Office"), scenes = listOf(sunset, evening),
    )
    val requests = mutableListOf<Any>()
    var loads = 0
    var skipped = emptyList<String>()

    /** The status and message every request but the list is refused with. */
    var refusal: Pair<Int, String>? = null
    var mayManageLights = true

    override suspend fun lights(): HomeLights {
        loads++
        if (!mayManageLights) throw httpError(403, "Only an admin can control the lights.")
        return home
    }

    override suspend fun changeLight(lightId: Int, change: LightChange) = answer(lightId to change) { LightChangeResult(skipped) }

    override suspend fun changeGroup(groupName: String, change: LightChange) = answer(groupName to change) { LightChangeResult(skipped) }

    override suspend fun update(lightId: Int, request: UpdateLightRequest) = answer(lightId to request) {}

    override suspend fun remove(lightId: Int) = answer("remove $lightId") {}

    override suspend fun allowPairing() = answer("pairing") { LightPairing("Switch the new bulb on near the Pi.", 240) }

    override suspend fun startShow(request: LightShowRequest) = answer(request) {}

    override suspend fun stopShow() = answer("stop") {}

    override suspend fun addScene(request: SaveSceneRequest) = answer(request) {}

    override suspend fun updateScene(sceneId: Int, request: SaveSceneRequest) = answer(sceneId to request) {}

    override suspend fun deleteScene(sceneId: Int) = answer("delete scene $sceneId") {}

    override suspend fun applyScene(sceneId: Int) = answer("apply scene $sceneId") {}

    override suspend fun reportPlayback(playback: LightPlayback) = answer(playback) {}

    private fun <T> answer(request: Any, success: () -> T): T {
        requests += request
        refusal?.let { (status, message) -> throw httpError(status, message) }
        return success()
    }

    private fun httpError(status: Int, message: String) = HttpException(
        Response.error<Any>(status, """{"success":false,"message":"$message"}""".toResponseBody("application/json".toMediaTypeOrNull())),
    )
}

/** For tests that don't listen for live updates. */
val noLightUpdates = LightUpdates(OkHttpClient(), Json, "http://localhost:1/")
