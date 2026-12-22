package com.alexdyakin.lexicon.ui.weather

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.alexdyakin.lexicon.data.ApiResult
import com.alexdyakin.lexicon.data.SaveWeatherSettingsRequest
import com.alexdyakin.lexicon.data.WeatherReport
import com.alexdyakin.lexicon.data.WeatherRepository
import com.alexdyakin.lexicon.data.WeatherSettings
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

data class WeatherUiState(
    val loadingSettings: Boolean = true,
    /** Null until loaded. With `enabled` false the player has no weather place, so the setup is shown. */
    val settings: WeatherSettings? = null,
    val settingsError: String? = null,
    val report: WeatherReport? = null,
    val usingDeviceLocation: Boolean = false,
    val loadingWeather: Boolean = false,
    val weatherError: String? = null,
    /** A change to the settings is on its way to Lexicon. */
    val saving: Boolean = false,
    /** What happened to the last change, when it needs saying. */
    val message: String? = null,
    /** The map for choosing a place is open. */
    val choosingPlace: Boolean = false,
)

/**
 * Shows what Lexicon answers; every rule about the weather is on the server. The settings and the report load apart,
 * so the settings still work while the National Weather Service is down.
 */
@HiltViewModel
class WeatherViewModel @Inject constructor(
    private val repository: WeatherRepository,
) : ViewModel() {
    private val mutableState = MutableStateFlow(WeatherUiState())
    val state: StateFlow<WeatherUiState> = mutableState.asStateFlow()

    fun load() = viewModelScope.launch {
        mutableState.update { it.copy(loadingSettings = it.settings == null, settingsError = null) }
        when (val result = repository.settings()) {
            is ApiResult.Success -> {
                mutableState.update { it.copy(loadingSettings = false, settings = result.data) }
                refreshWeather()
            }
            is ApiResult.Failure -> mutableState.update { it.copy(loadingSettings = false, settingsError = result.message) }
            ApiResult.Unauthorized -> mutableState.update {
                it.copy(loadingSettings = false, settingsError = "Sign in again to see the weather.")
            }
        }
    }

    /** Fetches the report again; Lexicon keeps answers for a few minutes, so this is cheap. */
    fun refreshWeather() = viewModelScope.launch {
        val settings = mutableState.value.settings ?: return@launch
        if (!settings.enabled) {
            mutableState.update { it.copy(report = null, weatherError = null) }
            return@launch
        }
        mutableState.update { it.copy(loadingWeather = true, weatherError = null) }
        when (val result = repository.weather(settings.location?.followDeviceLocation == true)) {
            is ApiResult.Success -> mutableState.update {
                it.copy(
                    loadingWeather = false,
                    report = result.data.weather,
                    usingDeviceLocation = result.data.usingDeviceLocation,
                )
            }
            is ApiResult.Failure -> mutableState.update { it.copy(loadingWeather = false, weatherError = result.message) }
            ApiResult.Unauthorized -> mutableState.update {
                it.copy(loadingWeather = false, weatherError = "Sign in again to see the weather.")
            }
        }
    }

    fun openPlaceChooser() = mutableState.update { it.copy(choosingPlace = true, message = null) }

    fun closePlaceChooser() = mutableState.update { it.copy(choosingPlace = false) }

    /** The place in the middle of the map. */
    fun choosePlace(latitude: Double, longitude: Double) =
        save(SaveWeatherSettingsRequest(latitude = latitude, longitude = longitude))

    /** Called once the location is allowed. */
    fun useCurrentLocation() = viewModelScope.launch {
        mutableState.update { it.copy(saving = true, message = null) }
        val position = repository.phonePosition()
        if (position == null) {
            mutableState.update {
                it.copy(saving = false, message = "Couldn't find where the phone is. Choose the place on the map instead.")
            }
            return@launch
        }
        saveNow(SaveWeatherSettingsRequest(latitude = position.latitude, longitude = position.longitude))
    }

    fun setUnits(units: String) = save(SaveWeatherSettingsRequest(units = units))

    /** Turning it on is only offered once the location is allowed. */
    fun setFollowDeviceLocation(follow: Boolean) = save(SaveWeatherSettingsRequest(followDeviceLocation = follow))

    fun turnOff() = viewModelScope.launch {
        mutableState.update { it.copy(saving = true, message = null) }
        applySaved(repository.turnOff())
    }

    fun locationNotAllowed() = mutableState.update {
        it.copy(message = "Lexicon isn't allowed to use the phone's location. Choose the place on the map instead.")
    }

    private fun save(request: SaveWeatherSettingsRequest) = viewModelScope.launch {
        mutableState.update { it.copy(saving = true, message = null) }
        saveNow(request)
    }

    private suspend fun saveNow(request: SaveWeatherSettingsRequest) = applySaved(repository.save(request))

    private fun applySaved(result: ApiResult<WeatherSettings>) {
        when (result) {
            is ApiResult.Success -> {
                mutableState.update {
                    // The old report stays up until the new one arrives
                    it.copy(saving = false, settings = result.data, choosingPlace = false)
                }
                refreshWeather()
            }
            is ApiResult.Failure -> mutableState.update { it.copy(saving = false, message = result.message) }
            ApiResult.Unauthorized -> mutableState.update {
                it.copy(saving = false, message = "Sign in again to change the weather settings.")
            }
        }
    }
}
