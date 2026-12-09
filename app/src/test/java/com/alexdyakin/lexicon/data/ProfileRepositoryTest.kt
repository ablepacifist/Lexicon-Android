package com.alexdyakin.lexicon.data

import com.alexdyakin.lexicon.data.api.AlchemyApi
import com.alexdyakin.lexicon.data.api.MediaApi
import com.alexdyakin.lexicon.data.api.PlaylistApi
import com.alexdyakin.lexicon.data.api.PokemonApi
import com.alexdyakin.lexicon.data.api.ProfileApi
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import retrofit2.HttpException
import retrofit2.Response
import java.lang.reflect.Proxy

class ProfileRepositoryTest {

    /** Each API answers from [answers] by method name; anything else is a test bug. */
    private inline fun <reified T> fake(answers: Map<String, () -> Any?>): T =
        Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { _, method, _ ->
            when (method.name) {
                "toString" -> "Fake${T::class.java.simpleName}"
                "hashCode" -> 0
                "equals" -> false
                else -> answers[method.name]?.invoke() ?: error("Unexpected call: ${method.name}")
            }
        } as T

    private fun serverError(): Nothing = throw HttpException(
        Response.error<Any>(500, "boom".toResponseBody("text/plain".toMediaTypeOrNull())),
    )

    private fun repository(
        media: () -> Any? = { listOf(MediaFile(fileSize = 3L * 1024 * 1024), MediaFile(fileSize = 1024L * 1024)) },
        playlists: () -> Any? = { listOf(Playlist(id = 1)) },
        pokemon: () -> Any? = { PokemonPlayerStats(level = 3) },
    ) = ProfileRepository(
        profileApi = fake<ProfileApi>(mapOf("player" to { PlayerProfile(id = 7, username = "alice") })),
        alchemyApi = fake<AlchemyApi>(mapOf("player" to { PlayerProfile(level = 4) })),
        pokemonApi = fake<PokemonApi>(mapOf("playerStats" to pokemon)),
        mediaApi = fake<MediaApi>(mapOf("byUser" to media)),
        playlistApi = fake<PlaylistApi>(mapOf("byUser" to playlists)),
    )

    @Test
    fun `Lexicon counts uploads, adds up their size and counts playlists`() = runTest {
        val stats = repository().lexicon(7)
        assertEquals(Loadable.Ready(LexiconStats(uploads = 2, bytes = 4L * 1024 * 1024, playlists = 1)), stats)
    }

    @Test
    fun `Lexicon fails as a whole when either list fails, rather than showing a wrong zero`() = runTest {
        val stats = repository(playlists = { serverError() }).lexicon(7)
        assertEquals(Loadable.Failed("Couldn't load your Lexicon uploads."), stats)
    }

    @Test
    fun `a game server that is down is a failure, not an empty level`() = runTest {
        val stats = repository(pokemon = { serverError() }).pokemon()
        assertEquals(Loadable.Failed("Couldn't load your PokéWorld stats."), stats)
    }

    @Test
    fun `the default picture is not a photo that can be removed`() {
        assertFalse(ProfileRepository.toAvatar("/uploads/avatars/default.jpg").isCustom)
        assertFalse(ProfileRepository.toAvatar("").isCustom)
        val own = ProfileRepository.toAvatar("/uploads/avatars/alice.png")
        assertTrue(own.isCustom)
        assertTrue(own.url.contains("api/avatar/image/alice.png"))
    }

    @Test
    fun `the account dates are read from the fields Lexicon actually sends`() {
        val json = Json { ignoreUnknownKeys = true; coerceInputValues = true; explicitNulls = false }
        val player = json.decodeFromString<PlayerProfile>(
            """{"id":7,"username":"alice","registrationDate":"2025-03-04T10:00:00","lastLoginDate":null}""",
        )
        assertEquals("2025-03-04T10:00:00", player.registrationDate)
        assertEquals("", player.lastLoginDate)
    }
}
