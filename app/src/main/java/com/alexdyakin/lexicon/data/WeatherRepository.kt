package com.alexdyakin.lexicon.data

import com.alexdyakin.lexicon.data.api.WeatherApi
import com.alexdyakin.lexicon.lexi.ApproximatePosition
import com.alexdyakin.lexicon.lexi.PositionSource
import com.alexdyakin.lexicon.lexi.SpokenWeatherSource
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import retrofit2.HttpException
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The weather screen, the weather widget and Lexi all read the weather through here. Lexicon does all the work; the app
 * only adds the phone's position, and only when the player chose to follow it and allowed the location.
 */
@Singleton
class WeatherRepository @Inject constructor(
    private val api: WeatherApi,
    private val positionSource: PositionSource,
) : SpokenWeatherSource {
    private val latestAnswer = MutableStateFlow<WeatherAnswer?>(null)

    /** The last answer anyone fetched, so the widget shows what the weather screen just loaded. Null until then. */
    val latest: StateFlow<WeatherAnswer?> = latestAnswer.asStateFlow()

    /** On sign-out, so the next player's widget never shows this one's weather. */
    fun forget() {
        latestAnswer.value = null
    }

    suspend fun settings(): ApiResult<WeatherSettings> = call { api.settings() }

    /** The report. [followDeviceLocation] comes from the settings; without it the saved place is used. */
    suspend fun weather(followDeviceLocation: Boolean): ApiResult<WeatherAnswer> {
        val position = if (followDeviceLocation) positionSource.approximatePosition() else null
        return call { api.weather(position?.latitude, position?.longitude) }
            .also { if (it is ApiResult.Success) latestAnswer.value = it.data }
    }

    /** For a widget or Lexi, which don't hold the settings: asks for them first when the phone's position may count. */
    suspend fun weatherWithSavedSettings(): ApiResult<WeatherAnswer> {
        val follow = when (val settings = settings()) {
            is ApiResult.Success -> settings.data.location?.followDeviceLocation == true
            is ApiResult.Failure -> return settings
            ApiResult.Unauthorized -> return ApiResult.Unauthorized
        }
        return weather(follow)
    }

    /** What Lexi says for [question], at the place the report would be for. */
    suspend fun spoken(question: String): ApiResult<SpokenWeather> {
        val follow = settings().successOrNull?.location?.followDeviceLocation == true
        val position = if (follow) positionSource.approximatePosition() else null
        return call { api.spoken(question, position?.latitude, position?.longitude) }
    }

    override suspend fun spokenWeather(question: String): String? =
        spoken(question).successOrNull?.takeIf { it.enabled && it.text.isNotBlank() }?.text

    /** The phone's position now, rounded to about a kilometre; null when the location is off or not allowed. */
    suspend fun phonePosition(): ApproximatePosition? = positionSource.approximatePosition()

    suspend fun save(request: SaveWeatherSettingsRequest): ApiResult<WeatherSettings> =
        call { api.saveSettings(request) }

    suspend fun turnOff(): ApiResult<WeatherSettings> = call { api.turnOff() }
        .also { if (it is ApiResult.Success && !it.data.enabled) latestAnswer.value = WeatherAnswer(enabled = false) }

    /**
     * Lexicon answers 503 with a sentence for the player when the National Weather Service is down. The shared handler
     * only keeps a server's own words for a 4xx, so this keeps them for that case too.
     */
    private suspend fun <T> call(block: suspend () -> T): ApiResult<T> {
        var serviceDownReason: String? = null
        val result = safeApiCall {
            try {
                block()
            } catch (e: HttpException) {
                if (e.code() == SERVICE_UNAVAILABLE) serviceDownReason = e.serverReason()
                throw e
            }
        }
        val reason = serviceDownReason
        return if (result is ApiResult.Failure && reason != null) ApiResult.Failure(reason, SERVICE_UNAVAILABLE) else result
    }

    private companion object {
        const val SERVICE_UNAVAILABLE = 503
    }
}
