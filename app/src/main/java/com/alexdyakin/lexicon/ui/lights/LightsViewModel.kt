package com.alexdyakin.lexicon.ui.lights

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.alexdyakin.lexicon.data.ApiResult
import com.alexdyakin.lexicon.data.HomeLights
import com.alexdyakin.lexicon.data.Light
import com.alexdyakin.lexicon.data.LightChange
import com.alexdyakin.lexicon.data.LightChangeResult
import com.alexdyakin.lexicon.data.LightColor
import com.alexdyakin.lexicon.data.LightScene
import com.alexdyakin.lexicon.data.LightShowMode
import com.alexdyakin.lexicon.data.LightShowRequest
import com.alexdyakin.lexicon.data.LightingRepository
import com.alexdyakin.lexicon.data.SaveSceneRequest
import com.alexdyakin.lexicon.data.SyncDevice
import com.alexdyakin.lexicon.data.ThisPhone
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

data class LightsUiState(
    val home: HomeLights? = null,
    val loadError: String? = null,
    /** What happened to the last change, when it needs saying. */
    val message: String? = null,
    /** Shown while the hub accepts new bulbs. */
    val pairingMessage: String? = null,
    val editing: Light? = null,
    /** The scene in the editor; its id is null while it is new. */
    val editingScene: SceneDraft? = null,
    val saving: Boolean = false,
    val editError: String? = null,
)

/** A scene as the editor holds it. Without [colors] it is a still one. */
data class SceneDraft(val id: Int?, val name: String, val colors: List<LightColor>?, val secondsPerColor: Double?)

private val NewScene = SceneDraft(null, "", listOf(LightColor(0, 100, 100), LightColor(240, 100, 100)), 5.0)

@HiltViewModel
class LightsViewModel @Inject constructor(
    private val repository: LightingRepository,
    private val phone: ThisPhone,
) : ViewModel() {
    private val mutableState = MutableStateFlow(LightsUiState(home = repository.latest.value))
    val state: StateFlow<LightsUiState> = mutableState.asStateFlow()

    private var checkJob: Job? = null
    private var pairingJob: Job? = null

    init {
        viewModelScope.launch {
            repository.latest.collect { home -> mutableState.update { it.copy(home = home) } }
        }
    }

    /** Loads the lights and keeps them current. Runs while the screen is in front of the user. */
    suspend fun watch() {
        if (refresh() != ApiResult.Unauthorized) repository.follow()
    }

    fun load() = viewModelScope.launch { refresh() }

    private suspend fun refresh(): ApiResult<HomeLights> {
        mutableState.update { it.copy(loadError = null) }
        return repository.refresh().also { result -> mutableState.update { it.copy(loadError = result.problem()) } }
    }

    /** Changes one light and turns it on: a light that is off would keep a new color to itself. */
    fun changeLight(light: Light, change: LightChange) {
        val adjusted = change.copy(on = change.on ?: true)
        send(adjusted) { repository.changeLight(light.id, adjusted) }
    }

    fun changeGroup(groupName: String, change: LightChange) = send(change) { repository.changeGroup(groupName, change) }

    private fun send(change: LightChange, request: suspend () -> ApiResult<LightChangeResult>) {
        checkJob?.cancel()
        viewModelScope.launch {
            val result = request()
            val skipped = result.successOrNull?.skipped.orEmpty()
            // A light that can't show color is no news; one that didn't switch is
            val outOfReach = if (change.isForEveryLight && skipped.isNotEmpty()) "Not reachable: ${skipped.joinToString()}." else null
            (result.problem() ?: outOfReach)?.let(::say)
        }
        // The screen already shows the change; this finds out what the lights really did
        checkJob = viewModelScope.launch {
            delay(CHECK_AFTER_CHANGE_MS)
            repository.refresh()
        }
    }

    fun edit(light: Light) = mutableState.update { it.copy(editing = light, editError = null) }

    fun closeEditor() = mutableState.update { it.copy(editing = null, editError = null) }

    fun save(light: Light, name: String, groupName: String) = viewModelScope.launch {
        mutableState.update { it.copy(saving = true, editError = null) }
        val problem = repository.update(light.id, name.trim(), groupName.trim().ifEmpty { null }).problem()
        mutableState.update { it.copy(saving = false, editError = problem, editing = if (problem == null) null else it.editing) }
    }

    fun startShow(request: LightShowRequest) = tell { repository.startShow(request) }

    fun stopShow() = tell { repository.stopShow() }

    /** What the lights can sync to, this phone first. Lexicon only knows the phone once it has played something. */
    fun syncDevices(home: HomeLights): List<SyncDevice> {
        val (own, others) = home.syncDevices.partition { it.id == phone.id }
        return listOf((own.firstOrNull() ?: SyncDevice(phone.id, "")).copy(name = "This phone")) + others
    }

    fun isSynced(device: SyncDevice, groupName: String): Boolean =
        state.value.home?.show?.let { it.deviceId == device.id && it.groupName == groupName } ?: false

    fun isRunning(scene: LightScene, groupName: String): Boolean =
        state.value.home?.show?.let { it.sceneId == scene.id && it.groupName == groupName } ?: false

    /** Syncs these lights to the device, or stops when they already are. */
    fun chooseDevice(device: SyncDevice, groupName: String) {
        if (isSynced(device, groupName)) {
            stopShow()
        } else {
            val deviceName = phone.name.takeIf { device.id == phone.id }
            startShow(LightShowRequest(device.mode, groupName, deviceId = device.id, deviceName = deviceName))
        }
    }

    /** A moving scene starts, or stops when it is the one that runs on these lights; a still one is put back. */
    fun chooseScene(scene: LightScene, groupName: String) {
        when {
            scene.colors == null -> tell { repository.applyScene(scene.id) }
            isRunning(scene, groupName) -> stopShow()
            else -> startShow(LightShowRequest(LightShowMode.SCENE, groupName, sceneId = scene.id))
        }
    }

    private fun tell(request: suspend () -> ApiResult<Unit>) {
        checkJob?.cancel()
        viewModelScope.launch { request().problem()?.let(::say) }
    }

    fun newScene() = editScene(NewScene)

    fun edit(scene: LightScene) = editScene(SceneDraft(scene.id, scene.name, scene.colors, scene.secondsPerColor))

    private fun editScene(draft: SceneDraft) = mutableState.update { it.copy(editingScene = draft, editError = null) }

    fun closeSceneEditor() = mutableState.update { it.copy(editingScene = null, editError = null) }

    fun save(draft: SceneDraft) = viewModelScope.launch {
        mutableState.update { it.copy(saving = true, editError = null) }
        val request = SaveSceneRequest(draft.name.trim(), draft.colors, draft.secondsPerColor)
        val problem = repository.saveScene(draft.id, request).problem()
        mutableState.update {
            it.copy(saving = false, editError = problem, editingScene = if (problem == null) null else it.editingScene)
        }
    }

    fun deleteScene(sceneId: Int) {
        closeSceneEditor()
        tell { repository.deleteScene(sceneId) }
    }

    fun remove(light: Light) = viewModelScope.launch {
        closeEditor()
        say(repository.remove(light.id).problem() ?: "${light.name} was removed.")
    }

    /** Lets a new bulb join for a few minutes. */
    fun addLight() = viewModelScope.launch {
        val result = repository.allowPairing()
        val pairing = result.successOrNull
        if (pairing == null) {
            result.problem()?.let(::say)
            return@launch
        }
        mutableState.update { it.copy(pairingMessage = "${pairing.message} It appears here by itself; that can take a minute.") }
        pairingJob?.cancel()
        pairingJob = viewModelScope.launch {
            delay(pairing.seconds * 1_000L)
            mutableState.update { it.copy(pairingMessage = null) }
        }
    }

    fun messageShown() = mutableState.update { it.copy(message = null) }

    private fun say(message: String) = mutableState.update { it.copy(message = message) }

    private fun ApiResult<*>.problem(): String? = when (this) {
        is ApiResult.Success -> null
        is ApiResult.Failure -> message
        ApiResult.Unauthorized -> "Only an admin can control the lights."
    }

    private companion object {
        const val CHECK_AFTER_CHANGE_MS = 3_000L
    }
}
