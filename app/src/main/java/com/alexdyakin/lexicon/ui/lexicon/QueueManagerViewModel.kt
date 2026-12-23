package com.alexdyakin.lexicon.ui.lexicon

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.alexdyakin.lexicon.data.ApiResult
import com.alexdyakin.lexicon.data.ApiUrls
import com.alexdyakin.lexicon.data.LiveStreamQueueItem
import com.alexdyakin.lexicon.data.MediaFile
import com.alexdyakin.lexicon.data.Playlist
import com.alexdyakin.lexicon.data.QueueMediaRequest
import com.alexdyakin.lexicon.data.QueuePlaylistRequest
import com.alexdyakin.lexicon.data.SkipStreamRequest
import com.alexdyakin.lexicon.data.TokenStore
import com.alexdyakin.lexicon.data.api.LiveStreamApi
import com.alexdyakin.lexicon.data.api.MediaApi
import com.alexdyakin.lexicon.data.api.PlaylistApi
import com.alexdyakin.lexicon.data.di.SseOkHttp
import com.alexdyakin.lexicon.data.safeApiCall
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.jsonObject
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.sse.EventSource
import okhttp3.sse.EventSourceListener
import okhttp3.sse.EventSources
import javax.inject.Inject

private const val QM_RECONNECT_MS = 3_000L
private const val QM_RECONNECT_MAX_MS = 60_000L

enum class QueueFilter(val label: String, val mediaType: String?) {
    ALL("All", null),
    MUSIC("Music", "MUSIC"),
    VIDEO("Video", "VIDEO"),
}

data class QueueManagerUiState(
    val loading: Boolean = true,
    val saving: Boolean = false,
    val channel: String = "video",
    val connected: Boolean = false,
    val queue: List<LiveStreamQueueItem> = emptyList(),
    val currentMedia: MediaFile? = null,
    val eligible: List<MediaFile> = emptyList(),
    val publicPlaylists: List<Playlist> = emptyList(),
    val error: String? = null,
) {
    val upNext: List<LiveStreamQueueItem> get() = queue.filter { it.status == "QUEUED" }
}

@HiltViewModel
class QueueManagerViewModel @Inject constructor(
    private val api: LiveStreamApi,
    private val mediaApi: MediaApi,
    private val playlistApi: PlaylistApi,
    private val tokenStore: TokenStore,
    @SseOkHttp private val sseClient: OkHttpClient,
    private val json: Json,
) : ViewModel() {
    private val _state = MutableStateFlow(QueueManagerUiState())
    val state = _state.asStateFlow()

    val userId: Int get() = tokenStore.userId

    private var eventSource: EventSource? = null
    private var reconnectJob: Job? = null
    private var reconnectDelayMs = QM_RECONNECT_MS
    private var started = false

    fun start(channel: String) {
        if (started && _state.value.channel == channel) return
        started = true
        setChannel(channel)
    }

    fun setChannel(channel: String) {
        if (started && _state.value.channel == channel && !_state.value.loading) return
        _state.value = _state.value.copy(
            channel = channel,
            loading = true,
            error = null,
            eligible = emptyList(),
            publicPlaylists = emptyList(),
            queue = emptyList(),
            currentMedia = null,
        )
        loadEligible()
        loadPublicPlaylists()
        connectStream()
    }

    private fun loadEligible() = viewModelScope.launch {
        val channel = _state.value.channel
        val eligible = safeApiCall { api.eligibleMedia(channel) }.successOrNull?.media.orEmpty()
        val own = safeApiCall { mediaApi.byUser(tokenStore.userId) }.successOrNull.orEmpty()
        val allowedType = if (channel.equals("music", true)) "MUSIC" else "VIDEO"

        val merged = LinkedHashMap<Int, MediaFile>()
        eligible.forEach { merged[it.id] = it }
        own.filter { it.mediaType.equals(allowedType, true) }.forEach { merged.putIfAbsent(it.id, it) }

        _state.value = _state.value.copy(eligible = merged.values.toList())
    }

    private fun loadPublicPlaylists() = viewModelScope.launch {
        val mediaType = if (_state.value.channel.equals("music", true)) "MUSIC" else "VIDEO"
        val playlists = safeApiCall { playlistApi.public(mediaType) }.successOrNull.orEmpty()
        _state.value = _state.value.copy(publicPlaylists = playlists)
    }

    private fun connectStream() {
        eventSource?.cancel()
        reconnectJob?.cancel()
        val channel = _state.value.channel
        val request = Request.Builder()
            .url("${ApiUrls.LEXICON}api/livestream/updates?channel=$channel")
            .build()

        eventSource = EventSources.createFactory(sseClient).newEventSource(request, object : EventSourceListener() {
            override fun onOpen(eventSource: EventSource, response: okhttp3.Response) {
                reconnectDelayMs = QM_RECONNECT_MS
                _state.value = _state.value.copy(connected = true)
            }

            override fun onEvent(eventSource: EventSource, id: String?, type: String?, data: String) {
                val root = runCatching { json.parseToJsonElement(data).jsonObject }.getOrNull()
                when (type) {
                    "heartbeat" -> _state.value = _state.value.copy(connected = true)
                    "init" -> {
                        val queue = root?.get("queue")?.let(::decodeQueue).orEmpty()
                        val current = root?.get("state")?.let { element ->
                            runCatching { element.jsonObject["currentMedia"] }.getOrNull()?.let(::decodeMedia)
                        }
                        _state.value = _state.value.copy(
                            loading = false,
                            connected = true,
                            queue = queue,
                            currentMedia = current ?: _state.value.currentMedia,
                        )
                    }
                    "state-update" -> {
                        val payload = root?.get("data") ?: root ?: return
                        val current = runCatching { payload.jsonObject["currentMedia"] }.getOrNull()?.let(::decodeMedia)
                        if (current != null) _state.value = _state.value.copy(currentMedia = current)
                    }
                    "queue-update" -> {
                        val items = (root?.get("data") ?: root)?.let(::decodeQueue) ?: return
                        _state.value = _state.value.copy(queue = items)
                    }
                }
            }

            override fun onFailure(eventSource: EventSource, t: Throwable?, response: okhttp3.Response?) {
                _state.value = _state.value.copy(connected = false)
                eventSource.cancel()
                reconnectJob = viewModelScope.launch {
                    delay(reconnectDelayMs)
                    reconnectDelayMs = (reconnectDelayMs * 2).coerceAtMost(QM_RECONNECT_MAX_MS)
                    connectStream()
                }
            }
        })
    }

    private fun decodeQueue(data: JsonElement): List<LiveStreamQueueItem>? =
        runCatching { json.decodeFromJsonElement(ListSerializer(LiveStreamQueueItem.serializer()), data) }.getOrNull()

    private fun decodeMedia(data: JsonElement): MediaFile? =
        runCatching { json.decodeFromJsonElement(MediaFile.serializer(), data) }.getOrNull()

    fun add(media: MediaFile) = act { api.add(_state.value.channel, QueueMediaRequest(tokenStore.userId, media.id)) }
    fun addPlaylist(playlist: Playlist) = act { api.addPlaylist(_state.value.channel, QueuePlaylistRequest(tokenStore.userId, playlist.id)) }
    fun remove(item: LiveStreamQueueItem) = act { api.remove(item.id, tokenStore.userId, _state.value.channel) }
    fun skip() = act { api.skip(_state.value.channel, SkipStreamRequest(tokenStore.userId)) }

    fun dismissError() { _state.value = _state.value.copy(error = null) }

    private fun act(call: suspend () -> Unit) = viewModelScope.launch {
        _state.value = _state.value.copy(saving = true, error = null)
        when (val result = safeApiCall { call() }) {
            is ApiResult.Success -> _state.value = _state.value.copy(saving = false)
            is ApiResult.Failure -> _state.value = _state.value.copy(saving = false, error = result.message)
            ApiResult.Unauthorized -> _state.value = _state.value.copy(saving = false, error = "Sign in again to manage the queue.")
        }
    }

    override fun onCleared() {
        reconnectJob?.cancel()
        eventSource?.cancel()
        super.onCleared()
    }
}
