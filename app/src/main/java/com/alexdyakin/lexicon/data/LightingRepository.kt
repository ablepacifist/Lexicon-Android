package com.alexdyakin.lexicon.data

import com.alexdyakin.lexicon.data.api.LightingApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.update
import javax.inject.Inject
import javax.inject.Singleton

/** The smart lights, for the Lights screen and widget. Lexicon answers only players who may manage them. */
@Singleton
class LightingRepository @Inject constructor(
    private val api: LightingApi,
    private val updates: LightUpdates,
) {
    private val latestLights = MutableStateFlow<HomeLights?>(null)

    /** The lights as last heard, shared by the screen and the widget. Null until someone asked. */
    val latest: StateFlow<HomeLights?> = latestLights.asStateFlow()

    /** On sign-out, so the next player never sees them. */
    fun forget() {
        latestLights.value = null
    }

    suspend fun refresh(): ApiResult<HomeLights> = explainedApiCall { api.lights() }
        .also { if (it is ApiResult.Success) latestLights.value = it.data }

    /** Keeps [latest] current until cancelled, connecting again whenever the connection drops. */
    suspend fun follow() {
        while (true) {
            updates.stream().catch { /* reconnects below */ }.collect { latestLights.value = it }
            delay(RECONNECT_MS)
        }
    }

    suspend fun changeLight(lightId: Int, change: LightChange): ApiResult<LightChangeResult> =
        send(change, affects = { it.id == lightId }) { api.changeLight(lightId, change) }

    suspend fun changeGroup(groupName: String, change: LightChange): ApiResult<LightChangeResult> =
        send(change, affects = { groupName == ALL_LIGHTS || it.groupName == groupName }) { api.changeGroup(groupName, change) }

    suspend fun update(lightId: Int, name: String, groupName: String?): ApiResult<Unit> =
        explainedApiCall { api.update(lightId, UpdateLightRequest(name, groupName)) }.also { refresh() }

    suspend fun remove(lightId: Int): ApiResult<Unit> = explainedApiCall { api.remove(lightId) }.also { refresh() }

    suspend fun allowPairing(): ApiResult<LightPairing> = explainedApiCall { api.allowPairing() }

    suspend fun startShow(request: LightShowRequest): ApiResult<Unit> = andRefresh { api.startShow(request) }

    /** The lights go back to how they were before. */
    suspend fun stopShow(): ApiResult<Unit> = andRefresh { api.stopShow() }

    /** Puts the lights back to a still scene. */
    suspend fun applyScene(sceneId: Int): ApiResult<Unit> = andRefresh { api.applyScene(sceneId) }

    /** Adds a scene, or changes the one with [sceneId]. */
    suspend fun saveScene(sceneId: Int?, request: SaveSceneRequest): ApiResult<Unit> =
        andRefresh { if (sceneId == null) api.addScene(request) else api.updateScene(sceneId, request) }

    suspend fun deleteScene(sceneId: Int): ApiResult<Unit> = andRefresh { api.deleteScene(sceneId) }

    private suspend fun andRefresh(request: suspend () -> Unit): ApiResult<Unit> =
        explainedApiCall { request() }.also { refresh() }

    /** Shows the change at once, and takes it back if Lexicon refuses it. */
    private suspend fun send(
        change: LightChange,
        affects: (Light) -> Boolean,
        request: suspend () -> LightChangeResult,
    ): ApiResult<LightChangeResult> {
        val before = latestLights.value
        latestLights.update { home ->
            home?.copy(lights = home.lights.map { if (affects(it)) it.after(change) else it })
        }
        val result = explainedApiCall(request)
        if (result !is ApiResult.Success) {
            latestLights.value = before
            refresh()
        }
        return result
    }

    private companion object {
        const val RECONNECT_MS = 5_000L
    }
}
