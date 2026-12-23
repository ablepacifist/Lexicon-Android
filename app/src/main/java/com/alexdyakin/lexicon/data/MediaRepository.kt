package com.alexdyakin.lexicon.data

import com.alexdyakin.lexicon.data.api.MediaApi
import com.alexdyakin.lexicon.data.api.PlaybackApi
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class MediaRepository @Inject constructor(
    private val mediaApi: MediaApi,
    private val playbackApi: PlaybackApi,
) {
    suspend fun recent(limit: Int = 200): ApiResult<List<MediaFile>> =
        safeApiCall { mediaApi.recent(limit) }

    suspend fun byUser(userId: Int): ApiResult<List<MediaFile>> =
        safeApiCall { mediaApi.byUser(userId) }

    suspend fun public(): ApiResult<List<MediaFile>> =
        safeApiCall { mediaApi.public() }

    suspend fun byId(id: Int): ApiResult<MediaFile> =
        safeApiCall { mediaApi.byId(id) }

    suspend fun search(query: String): ApiResult<List<MediaFile>> =
        safeApiCall { mediaApi.search(query) }

    suspend fun update(mediaId: Int, userId: Int, request: MediaUpdateRequest): ApiResult<Unit> =
        safeApiCall { mediaApi.update(mediaId, userId, request) }

    suspend fun delete(mediaId: Int, userId: Int): ApiResult<Unit> =
        safeApiCall { mediaApi.delete(mediaId, userId) }

    suspend fun resumePositionMs(userId: Int, mediaFileId: Int): Long {
        if (userId <= 0) return 0L
        return when (val result = safeApiCall { playbackApi.position(userId, mediaFileId) }) {
            is ApiResult.Success -> result.data
                .takeIf { it.found && !it.completed && it.position > 0.0 }
                ?.position?.times(1_000)?.toLong() ?: 0L
            else -> 0L
        }
    }
}
