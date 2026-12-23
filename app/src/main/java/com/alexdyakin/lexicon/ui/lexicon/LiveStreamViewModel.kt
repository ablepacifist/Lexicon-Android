package com.alexdyakin.lexicon.ui.lexicon

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.alexdyakin.lexicon.data.ApiResult
import com.alexdyakin.lexicon.data.ApiUrls
import com.alexdyakin.lexicon.data.LiveStreamQueueItem
import com.alexdyakin.lexicon.data.liveStreamServerPosition
import com.alexdyakin.lexicon.data.liveStreamStartPosition
import com.alexdyakin.lexicon.data.LiveStreamState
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
import com.alexdyakin.lexicon.media.PlayerConnection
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
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.pow

enum class StreamConnection { CONNECTING, CONNECTED, DISCONNECTED }

enum class QueueSort(val label: String) {
    TITLE("A-Z"),
    NEWEST("Newest"),
    OLDEST("Oldest"),
}

data class LiveStreamUiState(
    val loading: Boolean = true,
    val saving: Boolean = false,
    val channel: String = "music",
    val connection: StreamConnection = StreamConnection.CONNECTING,
    val lastSyncTime: Long = 0L,
    val state: LiveStreamState = LiveStreamState(),
    val queue: List<LiveStreamQueueItem> = emptyList(),
    val eligible: List<MediaFile> = emptyList(),
    val publicPlaylists: List<Playlist> = emptyList(),
    val error: String? = null,
) {
    val upNext: List<LiveStreamQueueItem> get() = queue.filter { it.status == "QUEUED" }
}

@HiltViewModel
class LiveStreamViewModel @Inject constructor(
    private val api: LiveStreamApi,
    private val mediaApi: MediaApi,
    private val playlistApi: PlaylistApi,
    private val tokenStore: TokenStore,
    val player: PlayerConnection,
    @SseOkHttp private val sseClient: OkHttpClient,
    private val json: Json,
) : ViewModel() {
    private val _state = MutableStateFlow(LiveStreamUiState())
    val state = _state.asStateFlow()

    val userId: Int get() = tokenStore.userId

    private var eventSource: EventSource? = null
    private var syncJob: Job? = null
    private var reconnectJob: Job? = null
    private var retryCount = 0
    private var lastHeartbeat = 0L

    private var mediaEndedAt = 0L
    private var hasSynced = false
    private var lastLoadedMediaId = -1

    init {
        viewModelScope.launch {
            player.trackEnded.collect { reportMediaEnded() }
        }
    }

    fun start(channel: String) {
        if (_state.value.channel == channel && !_state.value.loading) return
        _state.value = _state.value.copy(channel = channel)
        refresh()
        connectStream()
        startDriftWatch()
    }

    fun refresh() = viewModelScope.launch {
        val channel = _state.value.channel
        val stream = safeApiCall { api.state(channel) }.successOrNull?.state ?: LiveStreamState(channel = channel)
        val queue = safeApiCall { api.queue(channel) }.successOrNull?.queue.orEmpty()
        _state.value = _state.value.copy(loading = false, state = stream, queue = queue)
        ensureCurrentMediaLoaded(stream)
        applyStreamToPlayer(stream)
    }

    fun loadEligibleMedia() = viewModelScope.launch {
        if (_state.value.eligible.isNotEmpty()) return@launch
        val media = safeApiCall { api.eligibleMedia(_state.value.channel) }.successOrNull?.media.orEmpty()
        _state.value = _state.value.copy(eligible = media)
    }

    fun loadPublicPlaylists() = viewModelScope.launch {
        if (_state.value.publicPlaylists.isNotEmpty()) return@launch
        val mediaType = if (_state.value.channel.equals("video", true)) "VIDEO" else "MUSIC"
        val playlists = safeApiCall { playlistApi.public(mediaType) }.successOrNull.orEmpty()
        _state.value = _state.value.copy(publicPlaylists = playlists)
    }

    private fun ensureCurrentMediaLoaded(stream: LiveStreamState) {
        if (stream.currentMedia != null || stream.currentMediaId <= 0) return
        viewModelScope.launch {
            val media = safeApiCall { mediaApi.byId(stream.currentMediaId) }.successOrNull ?: return@launch
            val current = _state.value.state
            if (current.currentMediaId == media.id && current.currentMedia == null) {
                val filled = current.copy(currentMedia = media)
                _state.value = _state.value.copy(state = filled)
                applyStreamToPlayer(filled)
            }
        }
    }

    private fun connectStream() {
        eventSource?.cancel()
        _state.value = _state.value.copy(connection = StreamConnection.CONNECTING)
        val channel = _state.value.channel
        val request = Request.Builder()
            .url("${ApiUrls.LEXICON}api/livestream/updates?channel=$channel")
            .build()

        eventSource = EventSources.createFactory(sseClient).newEventSource(request, object : EventSourceListener() {
            override fun onOpen(eventSource: EventSource, response: okhttp3.Response) {
                retryCount = 0
                lastHeartbeat = System.currentTimeMillis()
                _state.value = _state.value.copy(connection = StreamConnection.CONNECTED)
            }

            override fun onEvent(eventSource: EventSource, id: String?, type: String?, data: String) {
                val root = runCatching { json.parseToJsonElement(data).jsonObject }.getOrNull()
                when (type) {
                    "heartbeat" -> {
                        lastHeartbeat = System.currentTimeMillis()
                        retryCount = 0
                        _state.value = _state.value.copy(connection = StreamConnection.CONNECTED)
                    }
                    "init" -> {
                        val stream = root?.get("state")?.let(::decodeState) ?: return
                        val queue = root["queue"]?.let(::decodeQueue).orEmpty()
                        _state.value = _state.value.copy(
                            loading = false,
                            state = stream,
                            queue = queue,
                            connection = StreamConnection.CONNECTED,
                            lastSyncTime = System.currentTimeMillis(),
                        )
                        retryCount = 0
                        ensureCurrentMediaLoaded(stream)
                        applyStreamToPlayer(stream)
                    }
                    "state-update" -> {
                        val stream = root?.get("data")?.let(::decodeState) ?: return
                        _state.value = _state.value.copy(state = stream, lastSyncTime = System.currentTimeMillis())
                        ensureCurrentMediaLoaded(stream)
                        applyStreamToPlayer(stream)
                    }
                    "queue-update" -> {
                        val queue = root?.get("data")?.let(::decodeQueue) ?: return
                        _state.value = _state.value.copy(queue = queue, lastSyncTime = System.currentTimeMillis())
                    }
                }
            }

            override fun onFailure(eventSource: EventSource, t: Throwable?, response: okhttp3.Response?) {
                _state.value = _state.value.copy(connection = StreamConnection.DISCONNECTED)
                eventSource.cancel()
                scheduleReconnect()
            }
        })
    }

    private fun scheduleReconnect() {
        reconnectJob?.cancel()
        reconnectJob = viewModelScope.launch {
            val delayMs = min(1000.0 * 2.0.pow(min(retryCount, 5)), 30_000.0).toLong()
            retryCount++
            delay(delayMs)
            connectStream()
        }
    }

    private fun decodeState(data: JsonElement): LiveStreamState? =
        runCatching { json.decodeFromJsonElement(LiveStreamState.serializer(), data) }.getOrNull()

    private fun decodeQueue(data: JsonElement): List<LiveStreamQueueItem>? =
        runCatching { json.decodeFromJsonElement(ListSerializer(LiveStreamQueueItem.serializer()), data) }.getOrNull()

    private fun applyStreamToPlayer(stream: LiveStreamState) {
        val media = stream.currentMedia ?: return
        if (media.id == lastLoadedMediaId) return
        lastLoadedMediaId = media.id
        hasSynced = false

        val startAt = liveStreamStartPosition(stream)
        player.play(listOf(media), 0, startAt, remember = false)
        hasSynced = true
    }

    private fun startDriftWatch() {
        syncJob?.cancel()
        syncJob = viewModelScope.launch {
            while (true) {
                delay(60_000)
                val stream = _state.value.state
                val media = stream.currentMedia ?: continue
                val local = player.state.value
                if (local.mediaId != media.id.toString()) continue
                if (abs(local.positionMs - liveStreamServerPosition(stream)) > 30_000L) {
                    player.seekTo(liveStreamServerPosition(stream))
                }

                if (lastHeartbeat > 0 && System.currentTimeMillis() - lastHeartbeat > 90_000) {
                    retryCount = 0
                    lastHeartbeat = System.currentTimeMillis()
                    connectStream()
                }
            }
        }
    }

    private fun reportMediaEnded() {
        val now = System.currentTimeMillis()
        if (now - mediaEndedAt < 2_000) return
        mediaEndedAt = now
        viewModelScope.launch {
            val result = safeApiCall { api.mediaEnded(_state.value.channel) }
            if (result !is ApiResult.Success) refresh()
        }
    }

    fun skip() = act { api.skip(_state.value.channel, SkipStreamRequest(tokenStore.userId)) }
    fun add(media: MediaFile) = act { api.add(_state.value.channel, QueueMediaRequest(tokenStore.userId, media.id)) }
    fun addPlaylist(playlist: Playlist) = act { api.addPlaylist(_state.value.channel, QueuePlaylistRequest(tokenStore.userId, playlist.id)) }
    fun remove(item: LiveStreamQueueItem) = act { api.remove(item.id, tokenStore.userId, _state.value.channel) }

    fun dismissError() { _state.value = _state.value.copy(error = null) }

    private fun act(call: suspend () -> Unit) = viewModelScope.launch {
        _state.value = _state.value.copy(saving = true, error = null)
        when (val result = safeApiCall { call() }) {
            is ApiResult.Success -> {
                _state.value = _state.value.copy(saving = false)
                refresh()
            }
            is ApiResult.Failure -> _state.value = _state.value.copy(saving = false, error = result.message)
            ApiResult.Unauthorized -> _state.value = _state.value.copy(saving = false, error = "Sign in again to manage the queue.")
        }
    }

    override fun onCleared() {
        syncJob?.cancel()
        reconnectJob?.cancel()
        eventSource?.cancel()
        super.onCleared()
    }
}
