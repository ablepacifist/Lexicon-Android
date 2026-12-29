package com.alexdyakin.lexicon.ui.lexicon

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.alexdyakin.lexicon.data.ApiUrls
import com.alexdyakin.lexicon.data.ApiResult
import com.alexdyakin.lexicon.data.MediaFile
import com.alexdyakin.lexicon.data.MediaKind
import com.alexdyakin.lexicon.data.Playlist
import com.alexdyakin.lexicon.data.PlaylistImportCompleted
import com.alexdyakin.lexicon.data.PlaylistImportProgress
import com.alexdyakin.lexicon.data.PlaylistItem
import com.alexdyakin.lexicon.data.PlaylistItemRequest
import com.alexdyakin.lexicon.data.PlaylistReorderRequest
import com.alexdyakin.lexicon.data.TokenStore
import com.alexdyakin.lexicon.data.api.MediaApi
import com.alexdyakin.lexicon.data.api.PlaybackApi
import com.alexdyakin.lexicon.data.api.PlaylistApi
import com.alexdyakin.lexicon.data.safeApiCall
import com.alexdyakin.lexicon.data.di.SseOkHttp
import com.alexdyakin.lexicon.media.PlayerConnection
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.sse.EventSource
import okhttp3.sse.EventSourceListener
import okhttp3.sse.EventSources
import javax.inject.Inject

enum class PlaylistType(val wire: String, val label: String) {
    ALL("", "All"), MUSIC("MUSIC", "Music"), VIDEO("VIDEO", "Video"), AUDIOBOOK("AUDIOBOOK", "Books");
}

data class PlaylistUiState(
    val loading: Boolean = true,
    val saving: Boolean = false,
    val currentUserId: Int = -1,
    val mine: List<Playlist> = emptyList(),
    val public: List<Playlist> = emptyList(),
    val detail: Playlist? = null,
    val availableMedia: List<MediaFile> = emptyList(),
    val type: PlaylistType = PlaylistType.ALL,
    val importing: Boolean = false,
    val importProgress: PlaylistImportProgress? = null,
    val error: String? = null,
)

@HiltViewModel
class PlaylistViewModel @Inject constructor(
    private val playlistApi: PlaylistApi,
    private val mediaApi: MediaApi,
    private val playbackApi: PlaybackApi,
    private val tokenStore: TokenStore,
    val player: PlayerConnection,
    @SseOkHttp private val sseClient: OkHttpClient,
    private val json: Json,
) : ViewModel() {
    private val _state = MutableStateFlow(PlaylistUiState(currentUserId = tokenStore.userId))
    val state: StateFlow<PlaylistUiState> = _state.asStateFlow()
    private var importSource: EventSource? = null

    init { refresh() }

    fun refresh() = viewModelScope.launch {
        _state.value = _state.value.copy(loading = true, error = null)
        val mine = safeApiCall { playlistApi.byUser(tokenStore.userId) }
        val public = safeApiCall { playlistApi.public() }
        val ownMedia = safeApiCall { mediaApi.byUser(tokenStore.userId) }
        val pubMedia = safeApiCall { mediaApi.public() }
        val merged = buildList {
            ownMedia.successOrNull?.forEach { add(it) }
            val seen = map { it.id }.toSet()
            pubMedia.successOrNull?.filter { it.id !in seen }?.forEach { add(it) }
        }
        _state.value = _state.value.copy(
            loading = false,
            mine = mine.successOrNull.orEmpty(),
            public = public.successOrNull.orEmpty(),
            availableMedia = merged,
            error = (mine as? ApiResult.Failure)?.message
                ?: (public as? ApiResult.Failure)?.message
                ?: (ownMedia as? ApiResult.Failure)?.message
                ?: (pubMedia as? ApiResult.Failure)?.message,
        )
    }

    fun setType(type: PlaylistType) { _state.value = _state.value.copy(type = type) }

    fun open(id: Int) = viewModelScope.launch {
        _state.value = _state.value.copy(loading = true, error = null)
        when (val result = safeApiCall { playlistApi.byId(id) }) {
            is ApiResult.Success -> _state.value = _state.value.copy(loading = false, saving = false, detail = result.data)
            is ApiResult.Failure -> _state.value = _state.value.copy(loading = false, saving = false, error = result.message)
            ApiResult.Unauthorized -> _state.value = _state.value.copy(loading = false, saving = false, error = "Sign in again to manage playlists.")
        }
    }

    fun closeDetail() { _state.value = _state.value.copy(detail = null, error = null) }

    fun save(playlist: Playlist) = viewModelScope.launch {
        _state.value = _state.value.copy(saving = true, error = null)
        val result = if (playlist.id == 0) {
            safeApiCall { playlistApi.create(tokenStore.userId, playlist) }
        } else {
            safeApiCall { playlistApi.update(playlist.id, tokenStore.userId, playlist) }
        }
        when (result) {
            is ApiResult.Success -> { refresh(); open(result.data.id) }
            is ApiResult.Failure -> _state.value = _state.value.copy(saving = false, error = result.message)
            ApiResult.Unauthorized -> _state.value = _state.value.copy(saving = false, error = "Only the playlist owner can make that change.")
        }
    }

    fun delete(playlist: Playlist) = viewModelScope.launch {
        _state.value = _state.value.copy(saving = true)
        when (val result = safeApiCall { playlistApi.delete(playlist.id, tokenStore.userId) }) {
            is ApiResult.Success -> { _state.value = _state.value.copy(detail = null); refresh() }
            is ApiResult.Failure -> _state.value = _state.value.copy(saving = false, error = result.message)
            ApiResult.Unauthorized -> _state.value = _state.value.copy(saving = false, error = "Only the playlist owner can delete it.")
        }
    }

    fun add(media: MediaFile) = mutateDetail { id -> playlistApi.addItem(id, tokenStore.userId, PlaylistItemRequest(media.id)) }
    fun remove(mediaFileId: Int) = mutateDetail { id -> playlistApi.removeItem(id, mediaFileId, tokenStore.userId) }

    fun move(index: Int, delta: Int) {
        val playlist = _state.value.detail ?: return
        val target = index + delta
        if (target !in playlist.items.indices) return
        val reordered = playlist.items.toMutableList().also { item ->
            val moved = item.removeAt(index)
            item.add(target, moved)
        }
        _state.value = _state.value.copy(detail = playlist.copy(items = reordered))
        mutateDetail { id -> playlistApi.reorder(id, tokenStore.userId, PlaylistReorderRequest(reordered.map { it.mediaFileId })) }
    }

    fun play(item: PlaylistItem) = viewModelScope.launch {
        val detail = _state.value.detail ?: return@launch
        val queue = detail.items.map { it.mediaFile }.filter { it.isPlayable }
        val index = queue.indexOfFirst { it.id == item.mediaFileId }
        if (index < 0) return@launch
        val target = queue[index]
        val resumeMs = if (target.kind == MediaKind.AUDIOBOOK) {
            when (val result = safeApiCall { playbackApi.position(tokenStore.userId, target.id) }) {
                is ApiResult.Success -> result.data.takeIf { it.found && !it.completed && it.position > 0.0 }?.position?.times(1_000)?.toLong() ?: 0L
                else -> 0L
            }
        } else 0L
        player.play(queue, index, resumeMs, queueName = detail.name)
    }

    private fun mutateDetail(call: suspend (Int) -> Unit) = viewModelScope.launch {
        val id = _state.value.detail?.id ?: return@launch
        _state.value = _state.value.copy(saving = true, error = null)
        when (val result = safeApiCall { call(id) }) {
            is ApiResult.Success -> open(id)
            is ApiResult.Failure -> _state.value = _state.value.copy(saving = false, error = result.message)
            ApiResult.Unauthorized -> _state.value = _state.value.copy(saving = false, error = "Only the playlist owner can make that change.")
        }
    }

    fun startYoutubeImport(url: String, playlistName: String, playlistPublic: Boolean, mediaPublic: Boolean, mediaType: String, downloadType: String) = viewModelScope.launch {
        _state.value = _state.value.copy(importing = true, importProgress = PlaylistImportProgress(message = "Starting import..."), error = null)
        when (val result = safeApiCall { playlistApi.importYoutube(url, tokenStore.userId, playlistName, playlistPublic, mediaPublic, mediaType, downloadType) }) {
            is ApiResult.Success -> connectImportProgress(result.data.importId)
            is ApiResult.Failure -> _state.value = _state.value.copy(importing = false, error = result.message)
            ApiResult.Unauthorized -> _state.value = _state.value.copy(importing = false, error = "Sign in again to import playlists.")
        }
    }

    private fun connectImportProgress(importId: String) {
        importSource?.cancel()
        val request = Request.Builder().url("${ApiUrls.LEXICON}api/playlists/import-progress/$importId").build()
        importSource = EventSources.createFactory(sseClient).newEventSource(request, object : EventSourceListener() {
            override fun onEvent(eventSource: EventSource, id: String?, type: String?, data: String) {
                val obj = runCatching { json.parseToJsonElement(data).jsonObject }.getOrNull() ?: return
                when (type) {
                    "progress" -> {
                        val progress = PlaylistImportProgress(
                            message = obj["message"]?.jsonPrimitive?.content.orEmpty(),
                            total = obj["total"]?.jsonPrimitive?.content?.toIntOrNull() ?: 0,
                            successful = obj["successful"]?.jsonPrimitive?.content?.toIntOrNull() ?: 0,
                            failed = obj["failed"]?.jsonPrimitive?.content?.toIntOrNull() ?: 0,
                            processed = obj["processed"]?.jsonPrimitive?.content?.toIntOrNull() ?: 0,
                            percentage = obj["percentage"]?.jsonPrimitive?.content?.toIntOrNull() ?: 0,
                        )
                        _state.value = _state.value.copy(importProgress = progress)
                    }
                    "completed" -> {
                        val completed = PlaylistImportCompleted(
                            playlistId = obj["playlistId"]?.jsonPrimitive?.content?.toIntOrNull() ?: 0,
                            totalTracks = obj["totalTracks"]?.jsonPrimitive?.content?.toIntOrNull() ?: 0,
                            successfulTracks = obj["successfulTracks"]?.jsonPrimitive?.content?.toIntOrNull() ?: 0,
                            failedTracks = obj["failedTracks"]?.jsonPrimitive?.content?.toIntOrNull() ?: 0,
                            message = obj["message"]?.jsonPrimitive?.content.orEmpty(),
                        )
                        _state.value = _state.value.copy(importing = false, importProgress = null, error = null)
                        viewModelScope.launch { refresh(); if (completed.playlistId > 0) open(completed.playlistId) }
                    }
                    "error" -> _state.value = _state.value.copy(importing = false, importProgress = null, error = obj["message"]?.jsonPrimitive?.content.orEmpty())
                }
            }
        })
    }

    override fun onCleared() {
        importSource?.cancel()
        super.onCleared()
    }
}
