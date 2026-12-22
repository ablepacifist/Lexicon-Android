package com.alexdyakin.lexicon.data

import com.alexdyakin.lexicon.data.api.WeatherApi
import com.alexdyakin.lexicon.lexi.ApproximatePosition
import com.alexdyakin.lexicon.lexi.PositionSource
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import retrofit2.HttpException
import retrofit2.Response
import java.lang.reflect.Proxy

/** The app adds the phone's position only when the player chose that; everything else is Lexicon's answer as it is. */
class WeatherRepositoryTest {

    /** Lexicon's real answer, trimmed, as the app's own JSON settings read it. */
    @Test
    fun `reads Lexicon's weather answer`() {
        val json = Json { ignoreUnknownKeys = true; coerceInputValues = true; explicitNulls = false; encodeDefaults = true }
        val answer = json.decodeFromString<WeatherAnswer>(
            """
            {"status":200,"success":true,"enabled":true,"usingDeviceLocation":false,"weather":{
              "place":"Minneapolis, MN","units":"IMPERIAL","temperatureUnit":"°F","speedUnit":"mph","amountUnit":"in",
              "updatedAt":"9:39 AM","stale":false,
              "summary":"Snow likely starting around 8 AM tomorrow. About 5.5 inches of snow in the next two days.",
              "current":{"description":"Cloudy","temperature":39,"feelsLike":36,"humidity":92,"dewpoint":37,"windSpeed":5,
                "windGust":null,"windDirection":"E","wind":"E 5 mph","precipitationKind":"NONE","precipitation":null,
                "precipitationChance":24,"observedAt":"8:53 AM","station":"KMSP"},
              "hourly":[{"time":"2026-12-22T09:00-06:00","timeLabel":"9 AM","dayLabel":"Tue","temperature":39,"feelsLike":36,
                "humidity":92,"precipitationChance":24,"precipitationKind":"DRIZZLE",
                "precipitation":"Slight chance of very light drizzle","precipitationAmount":0.0,"snowAmount":0.0,
                "iceAmount":0.0,"windSpeed":5,"windGust":9,"windDirection":"E","wind":"E 5 mph, gusts 9 mph",
                "skyCover":100,"sky":"Cloudy","daytime":true}],
              "daily":[{"name":"Today","startTime":"2026-12-22T09:00:00-06:00","daytime":true,"temperature":41,
                "precipitationChance":20,"wind":"E 5 mph","shortForecast":"Cloudy","detailedForecast":"Cloudy, with a high near 41."}],
              "alerts":[{"event":"Winter Storm Warning","headline":"Winter Storm Warning issued","severity":"Moderate",
                "description":"Heavy snow.","instruction":"Travel could be very difficult.","starts":"Wed 6:00 AM",
                "ends":"Thu 6:00 AM","sender":"NWS Twin Cities/Chanhassen MN"}],
              "sun":{"sunrise":"7:49 AM","sunset":"4:37 PM"}}}
            """.trimIndent(),
        )
        val report = answer.weather!!
        assertTrue(answer.enabled)
        assertEquals("Minneapolis, MN", report.place)
        assertEquals(36, report.current?.feelsLike)
        assertNull(report.current?.windGust)
        assertEquals("Slight chance of very light drizzle", report.hourly.single().precipitation)
        assertEquals("Winter Storm Warning", report.alerts.single().event)
        assertEquals("4:37 PM", report.sun?.sunset)
    }

    @Test
    fun `the phone's position is sent only when the player follows it`() = runTest {
        val api = FakeWeatherApi()
        val repository = WeatherRepository(api.proxy, FixedPosition(ApproximatePosition(44.98, -93.27)))

        repository.weather(followDeviceLocation = false)
        repository.weather(followDeviceLocation = true)

        assertEquals(listOf<Pair<Double?, Double?>>(null to null, 44.98 to -93.27), api.positionsSent)
    }

    @Test
    fun `without a position Lexicon uses the saved place`() = runTest {
        val api = FakeWeatherApi()
        WeatherRepository(api.proxy, FixedPosition(null)).weather(followDeviceLocation = true)
        assertEquals(listOf<Pair<Double?, Double?>>(null to null), api.positionsSent)
    }

    @Test
    fun `the widget and Lexi follow the phone only if the saved settings say so`() = runTest {
        val api = FakeWeatherApi(follow = true)
        val repository = WeatherRepository(api.proxy, FixedPosition(ApproximatePosition(44.98, -93.27)))

        repository.weatherWithSavedSettings()
        repository.spoken("will it snow")

        assertEquals(listOf<Pair<Double?, Double?>>(44.98 to -93.27, 44.98 to -93.27), api.positionsSent)
    }

    @Test
    fun `Lexicon's own words are kept when the weather service is down`() = runTest {
        val api = FakeWeatherApi(failWith = 503)
        val result = WeatherRepository(api.proxy, FixedPosition(null)).weather(followDeviceLocation = false)
        assertEquals(
            "The National Weather Service isn't answering right now. Try again in a few minutes.",
            (result as ApiResult.Failure).message,
        )
    }

    @Test
    fun `every report fetched is shared with the widget, and turning off says so`() = runTest {
        val api = FakeWeatherApi()
        val repository = WeatherRepository(api.proxy, FixedPosition(null))
        assertNull(repository.latest.value)

        repository.weather(followDeviceLocation = false)
        assertEquals("Minneapolis, MN", repository.latest.value?.weather?.place)

        repository.turnOff()
        assertFalse(repository.latest.value!!.enabled)

        repository.forget()
        assertNull(repository.latest.value)
    }

    @Test
    fun `Lexi gets Lexicon's sentence, or nothing when the brain should answer`() = runTest {
        assertEquals("Snow likely tomorrow.", WeatherRepository(FakeWeatherApi().proxy, FixedPosition(null)).spokenWeather("snow?"))
        assertNull(WeatherRepository(FakeWeatherApi(enabled = false).proxy, FixedPosition(null)).spokenWeather("snow?"))
        assertNull(WeatherRepository(FakeWeatherApi(failWith = 500).proxy, FixedPosition(null)).spokenWeather("snow?"))
    }

    private class FixedPosition(private val position: ApproximatePosition?) : PositionSource {
        override suspend fun approximatePosition() = position
    }

    private class FakeWeatherApi(
        private val follow: Boolean = false,
        private val enabled: Boolean = true,
        private val failWith: Int? = null,
    ) {
        val positionsSent = mutableListOf<Pair<Double?, Double?>>()

        private fun settings(on: Boolean = enabled) = WeatherSettings(
            enabled = on,
            location = if (on) WeatherLocation(44.98, -93.27, "Minneapolis, MN", followDeviceLocation = follow) else null,
        )

        val proxy: WeatherApi = Proxy.newProxyInstance(WeatherApi::class.java.classLoader, arrayOf(WeatherApi::class.java)) { _, method, args ->
            val code = failWith
            if (code != null && method.name != "settings") {
                val body = """{"success":false,"message":"The National Weather Service isn't answering right now. Try again in a few minutes."}"""
                throw HttpException(Response.error<Any>(code, body.toResponseBody("application/json".toMediaTypeOrNull())))
            }
            when (method.name) {
                "settings" -> settings()
                "turnOff" -> settings(on = false)
                "weather" -> {
                    positionsSent += (args[0] as Double?) to (args[1] as Double?)
                    WeatherAnswer(enabled = enabled, weather = if (enabled) WeatherReport(place = "Minneapolis, MN") else null)
                }
                "spoken" -> {
                    positionsSent += (args[1] as Double?) to (args[2] as Double?)
                    SpokenWeather(enabled = enabled, text = if (enabled) "Snow likely tomorrow." else "Weather is turned off.")
                }
                else -> error("unexpected ${method.name}")
            }
        } as WeatherApi
    }
}
