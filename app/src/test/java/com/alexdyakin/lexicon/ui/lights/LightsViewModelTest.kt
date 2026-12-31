package com.alexdyakin.lexicon.ui.lights

import com.alexdyakin.lexicon.data.ALL_LIGHTS
import com.alexdyakin.lexicon.data.FakeLightingApi
import com.alexdyakin.lexicon.data.LightChange
import com.alexdyakin.lexicon.data.LightShow
import com.alexdyakin.lexicon.data.LightShowMode
import com.alexdyakin.lexicon.data.LightShowRequest
import com.alexdyakin.lexicon.data.LightingRepository
import com.alexdyakin.lexicon.data.SaveSceneRequest
import com.alexdyakin.lexicon.data.SyncDevice
import com.alexdyakin.lexicon.data.ThisPhone
import com.alexdyakin.lexicon.data.UpdateLightRequest
import com.alexdyakin.lexicon.data.noLightUpdates
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class LightsViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val api = FakeLightingApi()

    @Before
    fun setUp() = Dispatchers.setMain(dispatcher)

    @After
    fun tearDown() = Dispatchers.resetMain()

    private fun viewModel() = LightsViewModel(LightingRepository(api, noLightUpdates), ThisPhone("app-1", "Pixel")).also { it.load() }

    @Test
    fun `someone who is not an admin is told so, and nothing keeps asking`() = runTest(dispatcher) {
        api.mayManageLights = false
        val viewModel = viewModel()
        viewModel.watch()
        advanceUntilIdle()
        assertNull(viewModel.state.value.home)
        assertEquals("Only an admin can control the lights.", viewModel.state.value.loadError)
        assertEquals(2, api.loads)
    }

    @Test
    fun `a change shows at once, then the page asks what the lights really did`() = runTest(dispatcher) {
        val viewModel = viewModel()
        runCurrent()
        viewModel.changeLight(api.hall, LightChange(on = true))
        runCurrent()
        assertTrue(viewModel.state.value.home!!.lights[1].isOn)
        assertEquals(listOf<Any>(2 to LightChange(on = true)), api.requests)

        // This hall light never switched
        advanceTimeBy(3_001)
        runCurrent()
        assertFalse(viewModel.state.value.home!!.lights[1].isOn)
    }

    @Test
    fun `a light that is off turns on when it gets a color, for itself but not for a whole group`() = runTest(dispatcher) {
        val viewModel = viewModel()
        runCurrent()
        viewModel.changeLight(api.hall, LightChange(brightness = 40))
        viewModel.changeLight(api.hall, LightChange(on = false))
        viewModel.changeGroup(ALL_LIGHTS, LightChange(hue = 0, saturation = 100))
        runCurrent()
        assertEquals(
            listOf<Any>(
                2 to LightChange(on = true, brightness = 40),
                2 to LightChange(on = false),
                ALL_LIGHTS to LightChange(hue = 0, saturation = 100),
            ),
            api.requests,
        )
    }

    @Test
    fun `lights that did not switch are named, ones without color are not`() = runTest(dispatcher) {
        val viewModel = viewModel()
        api.skipped = listOf("Porch")
        viewModel.changeGroup(ALL_LIGHTS, LightChange(hue = 0, saturation = 100))
        runCurrent()
        assertNull(viewModel.state.value.message)
        viewModel.changeGroup(ALL_LIGHTS, LightChange(on = false))
        runCurrent()
        assertEquals("Not reachable: Porch.", viewModel.state.value.message)
    }

    @Test
    fun `a name and group are saved, and a refusal keeps the editor open`() = runTest(dispatcher) {
        val viewModel = viewModel()
        runCurrent()
        viewModel.edit(api.hall)
        api.refusal = 400 to "Choose another group name."
        viewModel.save(api.hall, "Stairs", "all")
        runCurrent()
        assertEquals("Choose another group name.", viewModel.state.value.editError)
        assertNotNull(viewModel.state.value.editing)

        api.refusal = null
        viewModel.save(api.hall, " Stairs ", " ")
        runCurrent()
        assertNull(viewModel.state.value.editing)
        assertEquals(2 to UpdateLightRequest("Stairs", null), api.requests.last())
    }

    @Test
    fun `the note about adding a light goes away when the hub stops listening`() = runTest(dispatcher) {
        val viewModel = viewModel()
        viewModel.addLight()
        runCurrent()
        assertTrue(viewModel.state.value.pairingMessage!!.startsWith("Switch the new bulb on near the Pi."))
        advanceTimeBy(240_001)
        runCurrent()
        assertNull(viewModel.state.value.pairingMessage)
    }

    @Test
    fun `a moving scene starts and stops with a tap, a saved look is put back`() = runTest(dispatcher) {
        val viewModel = viewModel()
        runCurrent()
        viewModel.chooseScene(api.sunset, "Office")
        runCurrent()
        api.home = api.home.copy(show = LightShow(LightShowMode.SCENE, sceneId = 5, groupName = "Office"))
        viewModel.load()
        runCurrent()
        viewModel.chooseScene(api.sunset, "Office")
        viewModel.chooseScene(api.evening, "Office")
        runCurrent()
        assertEquals(listOf(LightShowRequest(LightShowMode.SCENE, "Office", sceneId = 5), "stop", "apply scene 6"), api.requests)
    }

    @Test
    fun `what runs on other lights is started on the chosen ones, not stopped`() = runTest(dispatcher) {
        api.home = api.home.copy(show = LightShow(LightShowMode.SCENE, sceneId = 5, groupName = "Office"))
        val viewModel = viewModel()
        runCurrent()
        assertTrue(viewModel.isRunning(api.sunset, "Office"))
        assertFalse(viewModel.isRunning(api.sunset, ALL_LIGHTS))
        viewModel.chooseScene(api.sunset, ALL_LIGHTS)
        runCurrent()
        assertEquals(listOf<Any>(LightShowRequest(LightShowMode.SCENE, ALL_LIGHTS, sceneId = 5)), api.requests)
    }

    @Test
    fun `this phone is offered first and once, also before it has played anything`() {
        val viewModel = viewModel()
        val lexi = SyncDevice("lexi", "Lexi Pi")
        assertEquals(listOf(SyncDevice("app-1", "This phone"), lexi), viewModel.syncDevices(api.home.copy(syncDevices = listOf(lexi))))
        val known = SyncDevice("app-1", "Pixel", playing = "A song")
        assertEquals(
            listOf(known.copy(name = "This phone"), lexi),
            viewModel.syncDevices(api.home.copy(syncDevices = listOf(lexi, known))),
        )
    }

    @Test
    fun `the lights sync to the chosen device and stop with a second tap`() = runTest(dispatcher) {
        val viewModel = viewModel()
        runCurrent()
        val alison = SyncDevice("game-alison", "Alison", LightShowMode.GAME)
        viewModel.chooseDevice(alison, "Office")
        viewModel.chooseDevice(SyncDevice("app-1", "This phone"), ALL_LIGHTS)
        runCurrent()
        api.home = api.home.copy(show = LightShow(LightShowMode.PLAYBACK, deviceId = "app-1"))
        viewModel.load()
        runCurrent()
        viewModel.chooseDevice(SyncDevice("app-1", "This phone"), ALL_LIGHTS)
        runCurrent()
        assertEquals(
            listOf(
                LightShowRequest(LightShowMode.GAME, "Office", deviceId = "game-alison"),
                LightShowRequest(LightShowMode.PLAYBACK, ALL_LIGHTS, deviceId = "app-1", deviceName = "Pixel"),
                "stop",
            ),
            api.requests,
        )
    }

    @Test
    fun `a show that can't start says why`() = runTest(dispatcher) {
        val viewModel = viewModel()
        api.refusal = 409 to "None of those lights can be reached."
        viewModel.startShow(LightShowRequest(LightShowMode.PLAYBACK, ALL_LIGHTS, deviceId = "lexi"))
        runCurrent()
        assertEquals("None of those lights can be reached.", viewModel.state.value.message)
    }

    @Test
    fun `scenes are added, changed and deleted, and a refusal keeps the editor open`() = runTest(dispatcher) {
        val viewModel = viewModel()
        viewModel.newScene()
        val draft = viewModel.state.value.editingScene!!
        api.refusal = 400 to "Choose 2 to 12 colors."
        viewModel.save(draft.copy(name = "Lava"))
        runCurrent()
        assertEquals("Choose 2 to 12 colors.", viewModel.state.value.editError)
        assertNotNull(viewModel.state.value.editingScene)

        api.refusal = null
        viewModel.save(draft.copy(name = " Lava "))
        runCurrent()
        assertNull(viewModel.state.value.editingScene)
        assertEquals(SaveSceneRequest("Lava", draft.colors, 5.0), api.requests.last())

        viewModel.edit(api.evening)
        viewModel.save(viewModel.state.value.editingScene!!.copy(name = "Night"))
        runCurrent()
        assertEquals(6 to SaveSceneRequest("Night", null, null), api.requests.last())
        viewModel.deleteScene(6)
        runCurrent()
        assertEquals("delete scene 6", api.requests.last())
    }
}
