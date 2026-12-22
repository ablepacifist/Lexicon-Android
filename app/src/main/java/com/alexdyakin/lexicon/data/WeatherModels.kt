package com.alexdyakin.lexicon.data

import kotlinx.serialization.Serializable

/**
 * What Lexicon answers for the weather. Everything is ready to show as it is: numbers are in the player's units and
 * rounded, and times are written in the place's own time zone. A null number means the National Weather Service gave
 * none.
 */
@Serializable
data class WeatherAnswer(
    val enabled: Boolean = false,
    val weather: WeatherReport? = null,
    val usingDeviceLocation: Boolean = false,
)

@Serializable
data class WeatherReport(
    val place: String = "",
    val units: String = "IMPERIAL",
    val temperatureUnit: String = "°F",
    val speedUnit: String = "mph",
    val amountUnit: String = "in",
    val updatedAt: String? = null,
    val stale: Boolean = false,
    val summary: String? = null,
    val current: CurrentWeather? = null,
    val hourly: List<WeatherHour> = emptyList(),
    val daily: List<WeatherPeriod> = emptyList(),
    val alerts: List<WeatherAlert> = emptyList(),
    val sun: SunTimes? = null,
)

@Serializable
data class CurrentWeather(
    val description: String? = null,
    val temperature: Int? = null,
    val feelsLike: Int? = null,
    val humidity: Int? = null,
    val dewpoint: Int? = null,
    val windSpeed: Int? = null,
    val windGust: Int? = null,
    val windDirection: String? = null,
    val wind: String? = null,
    val precipitationKind: String? = null,
    val precipitation: String? = null,
    val precipitationChance: Int? = null,
    val observedAt: String? = null,
    val station: String? = null,
)

@Serializable
data class WeatherHour(
    val time: String = "",
    val timeLabel: String = "",
    val dayLabel: String = "",
    val temperature: Int? = null,
    val feelsLike: Int? = null,
    val humidity: Int? = null,
    val precipitationChance: Int? = null,
    val precipitationKind: String? = null,
    val precipitation: String? = null,
    val precipitationAmount: Double? = null,
    val snowAmount: Double? = null,
    val iceAmount: Double? = null,
    val windSpeed: Int? = null,
    val windGust: Int? = null,
    val windDirection: String? = null,
    val wind: String? = null,
    val skyCover: Int? = null,
    val sky: String? = null,
    val daytime: Boolean = true,
)

/** A day or a night of the seven-day forecast, in the National Weather Service's own words. */
@Serializable
data class WeatherPeriod(
    val name: String = "",
    val startTime: String = "",
    val daytime: Boolean = true,
    val temperature: Int? = null,
    val precipitationChance: Int? = null,
    val wind: String? = null,
    val shortForecast: String? = null,
    val detailedForecast: String? = null,
)

@Serializable
data class WeatherAlert(
    val event: String = "",
    val headline: String? = null,
    val severity: String? = null,
    val description: String? = null,
    val instruction: String? = null,
    val starts: String? = null,
    val ends: String? = null,
    val sender: String? = null,
)

@Serializable
data class SunTimes(val sunrise: String? = null, val sunset: String? = null)

/** The player's weather settings. With [enabled] false the player has no weather place: weather is off. */
@Serializable
data class WeatherSettings(val enabled: Boolean = false, val location: WeatherLocation? = null)

@Serializable
data class WeatherLocation(
    val latitude: Double = 0.0,
    val longitude: Double = 0.0,
    val placeName: String? = null,
    val units: String = "IMPERIAL",
    val followDeviceLocation: Boolean = false,
)

/** Only the fields that are set change; a null one keeps what is saved. */
@Serializable
data class SaveWeatherSettingsRequest(
    val latitude: Double? = null,
    val longitude: Double? = null,
    val units: String? = null,
    val followDeviceLocation: Boolean? = null,
)

/** One answer for Lexi to say. */
@Serializable
data class SpokenWeather(val enabled: Boolean = false, val text: String = "")
