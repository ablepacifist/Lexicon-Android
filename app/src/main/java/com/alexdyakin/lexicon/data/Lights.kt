package com.alexdyakin.lexicon.data

import kotlinx.serialization.Serializable

/** The group name Lexicon understands as every light. */
const val ALL_LIGHTS = "all"

/** What a light last reported. A null field means the light has not said. */
@Serializable
data class LightState(
    val on: Boolean? = null,
    val brightness: Int? = null,
    val hue: Int? = null,
    val saturation: Int? = null,
    val colorTemperatureKelvin: Int? = null,
)

@Serializable
data class Light(
    val id: Int = 0,
    val name: String = "",
    val type: String = "",
    val groupName: String? = null,
    val supportsColor: Boolean = false,
    val supportsColorTemperature: Boolean = false,
    val reachable: Boolean = false,
    val state: LightState = LightState(),
) {
    val isOn: Boolean get() = reachable && state.on == true

    /** The light once it has made [change], so the screen doesn't wait for the bulb to answer. */
    fun after(change: LightChange): Light {
        val changesColor = change.hue != null && supportsColor
        val changesTemperature = change.colorTemperatureKelvin != null && supportsColorTemperature
        if (!reachable || !(change.isForEveryLight || changesColor || changesTemperature)) return this
        val recolored = when {
            changesColor -> state.copy(hue = change.hue, saturation = change.saturation, colorTemperatureKelvin = null)
            changesTemperature ->
                state.copy(hue = null, saturation = null, colorTemperatureKelvin = change.colorTemperatureKelvin)
            else -> state
        }
        return copy(state = recolored.copy(on = change.on ?: true, brightness = change.brightness ?: state.brightness))
    }
}

/** Every light, as GET /api/lights and each update describe them. */
@Serializable
data class HomeLights(
    val hubConnected: Boolean = false,
    val lights: List<Light> = emptyList(),
    val groups: List<String> = emptyList(),
    val scenes: List<LightScene> = emptyList(),
    val syncDevices: List<SyncDevice> = emptyList(),
    /** What moves the lights by themselves right now, if anything. */
    val show: LightShow? = null,
)

/** Hue 0 to 360, saturation 0 to 100, brightness 1 to 100. */
@Serializable
data class LightColor(val hue: Int, val saturation: Int, val brightness: Int)

/** A saved look: [colors] to move through, or for a still one [savedLights], what each light showed. */
@Serializable
data class LightScene(
    val id: Int = 0,
    val name: String = "",
    val colors: List<LightColor>? = null,
    val secondsPerColor: Double? = null,
    val savedLights: Map<Int, LightState>? = null,
)

/** SCENE moves through a scene's colors, PLAYBACK follows what a device plays, GAME the screen and sound of a gaming PC. */
@Serializable
enum class LightShowMode { SCENE, PLAYBACK, GAME }

/** Something the lights can sync to. [playing] is the title of what it plays; [available] is false while it is off. */
@Serializable
data class SyncDevice(
    val id: String,
    val name: String,
    val mode: LightShowMode = LightShowMode.PLAYBACK,
    val available: Boolean = true,
    val playing: String? = null,
)

@Serializable
data class LightShow(
    val mode: LightShowMode,
    val sceneId: Int? = null,
    val deviceId: String? = null,
    val groupName: String = ALL_LIGHTS,
    val brightness: Int = 100,
    val secondsPerColor: Double = 5.0,
    /** How much earlier (positive) or later (negative) the lights react to sound. */
    val timingMillis: Int = 0,
)

/**
 * Starts a show or changes the running one: a scene, or a sync device with its mode. A phone that syncs the lights to
 * itself adds its [deviceName]. A null brightness, speed or timing means the usual one.
 */
@Serializable
data class LightShowRequest(
    val mode: LightShowMode,
    val groupName: String,
    val sceneId: Int? = null,
    val deviceId: String? = null,
    val deviceName: String? = null,
    val brightness: Int? = null,
    val secondsPerColor: Double? = null,
    val timingMillis: Int? = null,
)

/** Without [colors] the scene is how the lights are now. */
@Serializable
data class SaveSceneRequest(val name: String, val colors: List<LightColor>?, val secondsPerColor: Double?)

/** What this phone is playing, so the lights can sync to it. */
@Serializable
data class LightPlayback(
    val deviceId: String,
    val deviceName: String,
    val mediaId: Int,
    val positionSeconds: Double,
    val playing: Boolean,
)

/** A change to a light or a group; what is null stays as it is. Hue and saturation go together. */
@Serializable
data class LightChange(
    val on: Boolean? = null,
    val brightness: Int? = null,
    val hue: Int? = null,
    val saturation: Int? = null,
    val colorTemperatureKelvin: Int? = null,
) {
    /** Every light can switch and dim; only some can change color. */
    val isForEveryLight: Boolean get() = on != null || brightness != null
}

/** [skipped] names the lights that are out of reach or can't do what was asked. */
@Serializable
data class LightChangeResult(val skipped: List<String> = emptyList())

@Serializable
data class UpdateLightRequest(val name: String, val groupName: String?)

/** For [seconds] the hub accepts new bulbs. */
@Serializable
data class LightPairing(val message: String = "", val seconds: Int = 0)
