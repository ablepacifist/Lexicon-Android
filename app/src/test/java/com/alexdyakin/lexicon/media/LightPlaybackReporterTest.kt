package com.alexdyakin.lexicon.media

import com.alexdyakin.lexicon.data.FakeLightingApi
import com.alexdyakin.lexicon.data.LexiconIdentity
import com.alexdyakin.lexicon.data.LightPlayback
import com.alexdyakin.lexicon.data.ThisPhone
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class LightPlaybackReporterTest {
    private val api = FakeLightingApi()
    private val player = MutableStateFlow(PlayerState())
    private var permissions = listOf("MANAGE_LIGHTS")

    private fun TestScope.startReporter() {
        val identity = object : LexiconIdentity {
            override suspend fun permissions() = permissions
            override suspend fun mintSsoToken() = ""
        }
        LightPlaybackReporter(player, api, identity, ThisPhone("app-1", "Pixel"), { 1 }, { currentTime }, backgroundScope).start()
        runCurrent()
    }

    /** The player as it looks now; while it plays, its position moves along with the clock. */
    private fun TestScope.show(mediaId: Int, positionMs: Long, playing: Boolean = true, audiobook: Boolean = false) {
        player.value = PlayerState(mediaId = "$mediaId", positionMs = positionMs, isPlaying = playing, isAudiobook = audiobook)
        runCurrent()
    }

    private fun reports() = api.requests.map { it as LightPlayback }.map { Triple(it.mediaId, it.positionSeconds, it.playing) }

    @Test
    fun `it reports the start, jumps, every ten seconds, and the end`() = runTest {
        startReporter()
        show(7, 0)
        for (halfSeconds in 1..19) {
            advanceTimeBy(500)
            show(7, halfSeconds * 500L)
        }
        assertEquals(listOf(Triple(7, 0.0, true)), reports())
        advanceTimeBy(500)
        show(7, 10_000)
        assertEquals(Triple(7, 10.0, true), reports().last())
        show(7, 90_000)
        assertEquals(Triple(7, 90.0, true), reports().last())
        show(8, 0)
        show(8, 400, playing = false)
        assertEquals(listOf(Triple(8, 0.0, true), Triple(8, 0.0, false)), reports().takeLast(2))
        show(8, 400, playing = false)
        assertEquals(5, reports().size)
        assertEquals(listOf("app-1" to "Pixel"), api.requests.map { (it as LightPlayback).deviceId to it.deviceName }.distinct())
    }

    @Test
    fun `audiobooks don't move the lights`() = runTest {
        startReporter()
        show(9, 0, audiobook = true)
        assertEquals(emptyList<Any>(), api.requests)
    }

    @Test
    fun `a player who may not manage the lights sends nothing`() = runTest {
        permissions = emptyList()
        startReporter()
        show(7, 0)
        advanceTimeBy(20_000)
        show(7, 20_000)
        assertEquals(emptyList<Any>(), api.requests)
    }
}
