package com.alexdyakin.lexicon.ui.weather

import com.alexdyakin.lexicon.data.SaveWeatherSettingsRequest
import com.alexdyakin.lexicon.data.WeatherAnswer
import com.alexdyakin.lexicon.data.WeatherLocation
import com.alexdyakin.lexicon.data.WeatherReport
import com.alexdyakin.lexicon.data.WeatherRepository
import com.alexdyakin.lexicon.data.WeatherSettings
import com.alexdyakin.lexicon.data.api.WeatherApi
import com.alexdyakin.lexicon.lexi.ApproximatePosition
import com.alexdyakin.lexicon.lexi.PositionSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import retrofit2.HttpException
import retrofit2.Response
import java.lang.reflect.Proxy

@OptIn(ExperimentalCoroutinesApi::class)
class WeatherViewModelTest {

    private val dispatcher = StandardTestDispatcher()
    private lateinit var api: FakeWeatherApi

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        api = FakeWeatherApi()
    }

    @After
    fun tearDown() = Dispatchers.resetMain()

    private fun viewModel(position: ApproximatePosition? = ApproximatePosition(44.98, -93.27)) =
        WeatherViewModel(WeatherRepository(api.proxy, object : PositionSource {
            override suspend fun approximatePosition() = position
        }))

    @Test
    fun `with no weather place the setup is shown and no weather is asked for`() = runTest(dispatcher) {
        val vm = viewModel()
        vm.load()
        advanceUntilIdle()

        assertFalse(vm.state.value.settings!!.enabled)
        assertNull(vm.state.value.report)
        assertFalse("weather" in api.calls)
    }

    @Test
    fun `with a weather place the report is shown`() = runTest(dispatcher) {
        api.saved = place()
        val vm = viewModel()
        vm.load()
        advanceUntilIdle()

        assertEquals("Minneapolis, MN", vm.state.value.report?.place)
        assertNull(vm.state.value.weatherError)
    }

    @Test
    fun `the settings still work while the weather service is down`() = runTest(dispatcher) {
        api.saved = place()
        api.weatherDown = true
        val vm = viewModel()
        vm.load()
        advanceUntilIdle()

        assertTrue(vm.state.value.settings!!.enabled)
        assertEquals("The National Weather Service isn't answering right now. Try again in a few minutes.", vm.state.value.weatherError)

        vm.setUnits("METRIC")
        advanceUntilIdle()
        assertEquals(SaveWeatherSettingsRequest(units = "METRIC"), api.saves.single())
        assertEquals("METRIC", vm.state.value.settings!!.location!!.units)
    }

    @Test
    fun `the place in the middle of the map is saved and the map closes`() = runTest(dispatcher) {
        val vm = viewModel()
        vm.load()
        vm.openPlaceChooser()
        vm.choosePlace(44.9778, -93.2650)
        advanceUntilIdle()

        assertEquals(SaveWeatherSettingsRequest(latitude = 44.9778, longitude = -93.2650), api.saves.single())
        assertFalse(vm.state.value.choosingPlace)
        assertEquals("Minneapolis, MN", vm.state.value.report?.place)
    }

    @Test
    fun `the current location is saved, rounded`() = runTest(dispatcher) {
        val vm = viewModel()
        vm.useCurrentLocation()
        advanceUntilIdle()

        assertEquals(SaveWeatherSettingsRequest(latitude = 44.98, longitude = -93.27), api.saves.single())
    }

    @Test
    fun `when the phone can't say where it is, nothing is saved and the map is suggested`() = runTest(dispatcher) {
        val vm = viewModel(position = null)
        vm.useCurrentLocation()
        advanceUntilIdle()

        assertTrue(api.saves.isEmpty())
        assertEquals("Couldn't find where the phone is. Choose the place on the map instead.", vm.state.value.message)
    }

    @Test
    fun `a place outside the country is refused in Lexicon's words`() = runTest(dispatcher) {
        api.refuseSave = true
        val vm = viewModel()
        vm.choosePlace(48.85, 2.35)
        advanceUntilIdle()

        assertEquals("The National Weather Service only covers the United States and its territories.", vm.state.value.message)
    }

    @Test
    fun `turning off forgets the report`() = runTest(dispatcher) {
        api.saved = place()
        val vm = viewModel()
        vm.load()
        advanceUntilIdle()

        vm.turnOff()
        advanceUntilIdle()

        assertFalse(vm.state.value.settings!!.enabled)
        assertNull(vm.state.value.report)
    }

    private fun place(units: String = "IMPERIAL") = WeatherLocation(44.98, -93.27, "Minneapolis, MN", units)

    private class FakeWeatherApi {
        val calls = mutableListOf<String>()
        val saves = mutableListOf<SaveWeatherSettingsRequest>()
        var saved: WeatherLocation? = null
        var weatherDown = false
        var refuseSave = false

        private fun settings() = WeatherSettings(enabled = saved != null, location = saved)

        private fun refuse(code: Int, message: String): Nothing = throw HttpException(
            Response.error<Any>(code, """{"success":false,"message":"$message"}""".toResponseBody("application/json".toMediaTypeOrNull())),
        )

        val proxy: WeatherApi = Proxy.newProxyInstance(WeatherApi::class.java.classLoader, arrayOf(WeatherApi::class.java)) { _, method, args ->
            calls += method.name
            when (method.name) {
                "settings" -> settings()
                "weather" -> {
                    if (weatherDown) refuse(503, "The National Weather Service isn't answering right now. Try again in a few minutes.")
                    WeatherAnswer(enabled = saved != null, weather = saved?.let { WeatherReport(place = it.placeName.orEmpty()) })
                }
                "saveSettings" -> {
                    val request = args[0] as SaveWeatherSettingsRequest
                    saves += request
                    if (refuseSave) refuse(400, "The National Weather Service only covers the United States and its territories.")
                    val before = saved ?: WeatherLocation(placeName = "Minneapolis, MN")
                    saved = before.copy(
                        latitude = request.latitude ?: before.latitude,
                        longitude = request.longitude ?: before.longitude,
                        units = request.units ?: before.units,
                        followDeviceLocation = request.followDeviceLocation ?: before.followDeviceLocation,
                    )
                    settings()
                }
                "turnOff" -> {
                    saved = null
                    settings()
                }
                else -> error("unexpected ${method.name}")
            }
        } as WeatherApi
    }
}
