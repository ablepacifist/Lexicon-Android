package com.alexdyakin.lexicon.data

import com.alexdyakin.lexicon.data.api.AlchemyApi
import com.alexdyakin.lexicon.data.api.MediaApi
import com.alexdyakin.lexicon.data.api.PlaylistApi
import com.alexdyakin.lexicon.data.api.PokemonApi
import com.alexdyakin.lexicon.data.api.ProfileApi
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.MultipartBody
import okhttp3.RequestBody.Companion.toRequestBody
import javax.inject.Inject

/**
 * One part of a screen that loads on its own. The profile used to turn every failure into
 * null, so a game server being down showed as "Level —" (no progress) and a failed settings
 * load made the whole Notifications card disappear.
 */
sealed interface Loadable<out T> {
    data object Loading : Loadable<Nothing>
    data class Ready<T>(val data: T) : Loadable<T>
    data class Failed(val message: String) : Loadable<Nothing>

    val dataOrNull: T? get() = (this as? Ready)?.data
}

/** What the profile shows for Lexicon itself. */
data class LexiconStats(val uploads: Int, val bytes: Long, val playlists: Int)

/** A photo the server knows about, and whether it is the player's own or the default. */
data class Avatar(val url: String, val isCustom: Boolean)

/**
 * Everything the profile screen reads and changes, across Lexicon, PokéWorld and Alchemy.
 * Each load answers with a [Loadable] whose failure is already a sentence for the player.
 */
class ProfileRepository @Inject constructor(
    private val profileApi: ProfileApi,
    private val alchemyApi: AlchemyApi,
    private val pokemonApi: PokemonApi,
    private val mediaApi: MediaApi,
    private val playlistApi: PlaylistApi,
) {
    suspend fun account(userId: Int): Loadable<PlayerProfile> =
        load("Couldn't load your account details.") { profileApi.player(userId) }

    suspend fun pokemon(): Loadable<PokemonPlayerStats> =
        load("Couldn't load your PokéWorld stats.") { pokemonApi.playerStats() }

    suspend fun alchemy(userId: Int): Loadable<PlayerProfile> =
        load("Couldn't load your Alchemy level.") { alchemyApi.player(userId) }

    suspend fun notificationPrefs(userId: Int): Loadable<NotificationPrefs> =
        load("Couldn't load your notification settings.") { profileApi.notificationPrefs(userId) }

    /** Uploads, storage used and playlists: both lists must load, or the card says it failed. */
    suspend fun lexicon(userId: Int): Loadable<LexiconStats> = coroutineScope {
        val media = async { safeApiCall { mediaApi.byUser(userId) } }
        val playlists = async { safeApiCall { playlistApi.byUser(userId) } }
        val files = media.await().successOrNull
        val lists = playlists.await().successOrNull
        if (files == null || lists == null) {
            Loadable.Failed("Couldn't load your Lexicon uploads.")
        } else {
            Loadable.Ready(LexiconStats(files.size, files.sumOf { it.fileSize.coerceAtLeast(0) }, lists.size))
        }
    }

    /** The player's photo; null when it could not be looked up (the screen shows the default). */
    suspend fun avatar(username: String): Avatar? =
        safeApiCall { profileApi.avatar(username) }.successOrNull?.avatarUrl?.let(::toAvatar)

    suspend fun saveNotificationPrefs(userId: Int, prefs: NotificationPrefs): ApiResult<Unit> =
        safeApiCall { profileApi.updateNotificationPrefs(userId, prefs) }.map { }

    suspend fun uploadAvatar(user: PlayerProfile, bytes: ByteArray, filename: String, contentType: String?): ApiResult<Avatar> {
        val file = bytes.toRequestBody((contentType ?: "image/*").toMediaTypeOrNull())
        val part = MultipartBody.Part.createFormData("avatar", filename, file)
        return safeApiCall {
            profileApi.uploadAvatar(user.username.toRequestBody(), user.id.toString().toRequestBody(), part)
        }.map { toAvatar(it.avatarUrl) }
    }

    suspend fun removeAvatar(user: PlayerProfile): ApiResult<Avatar> =
        safeApiCall { profileApi.removeAvatar(RemoveAvatarRequest(user.username, user.id)) }.map { toAvatar(it.avatarUrl) }

    private suspend fun <T> load(failure: String, call: suspend () -> T): Loadable<T> =
        when (val result = safeApiCall { call() }) {
            is ApiResult.Success -> Loadable.Ready(result.data)
            // An expired session is handled once, centrally (SessionExpiry); here it is just a failure.
            else -> Loadable.Failed(failure)
        }

    companion object {
        private const val DEFAULT_AVATAR = "default.jpg"

        /** The bridge's avatar path, served through Lexicon's image proxy (see the website's useAvatar). */
        fun toAvatar(bridgePath: String): Avatar {
            val filename = bridgePath.substringAfterLast('/').ifBlank { DEFAULT_AVATAR }
            return Avatar(
                url = "${ApiUrls.LEXICON}api/avatar/image/$filename?t=${System.currentTimeMillis()}",
                isCustom = filename != DEFAULT_AVATAR,
            )
        }
    }
}

private inline fun <T, R> ApiResult<T>.map(transform: (T) -> R): ApiResult<R> = when (this) {
    is ApiResult.Success -> ApiResult.Success(transform(data))
    is ApiResult.Failure -> this
    ApiResult.Unauthorized -> ApiResult.Unauthorized
}
