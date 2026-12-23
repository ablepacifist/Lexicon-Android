package com.alexdyakin.lexicon.ui.lexicon

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.alexdyakin.lexicon.data.ApiResult
import com.alexdyakin.lexicon.data.MediaFile
import com.alexdyakin.lexicon.data.MediaKind
import com.alexdyakin.lexicon.data.MediaUpdateRequest
import com.alexdyakin.lexicon.data.Playlist
import com.alexdyakin.lexicon.data.TokenStore
import com.alexdyakin.lexicon.data.api.MediaApi
import com.alexdyakin.lexicon.data.api.PlaybackApi
import com.alexdyakin.lexicon.data.api.PlaylistApi
import com.alexdyakin.lexicon.data.safeApiCall
import com.alexdyakin.lexicon.media.PlayerConnection
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject
import kotlin.random.Random

enum class DedicatedMediaMode(val title: String, val mediaTypeHint: String, val browserTitle: String, val searchNoun: String) {
    AUDIO("Audio Player", "MUSIC", "Music Browser", "music"),
    VIDEO("Video Player", "VIDEO", "Video Browser", "videos"),
    AUDIOBOOK("Audiobooks", "AUDIOBOOK", "Audiobook Browser", "audiobooks"),
}

enum class PlayerPageTab { LIBRARY, PLAYLISTS }
enum class LibraryVisibility { ALL, PERSONAL, PUBLIC }

data class DedicatedPlayerUiState(
    val loading: Boolean = true,
    val mode: DedicatedMediaMode = DedicatedMediaMode.AUDIO,
    val tab: PlayerPageTab = PlayerPageTab.LIBRARY,
    val library: List<MediaFile> = emptyList(),
    val playlists: List<Playlist> = emptyList(),
    val selectedPlaylist: Playlist? = null,
    val playlistMode: Boolean = false,
    val libraryVisibility: LibraryVisibility = LibraryVisibility.ALL,
    val query: String = "",
    val playlistQuery: String = "",
    val error: String? = null,
)

@HiltViewModel
class DedicatedMediaPlayerViewModel @Inject constructor(
    private val mediaApi: MediaApi,
    private val playlistApi: PlaylistApi,
    private val playbackApi: PlaybackApi,
    private val tokenStore: TokenStore,
    val player: PlayerConnection,
) : ViewModel() {
    private val _state = MutableStateFlow(DedicatedPlayerUiState())
    val state = _state.asStateFlow()
    private var initializedMode: DedicatedMediaMode? = null
    private var pendingMediaId: Int? = null
    private var pendingPlaylistId: Int? = null

    fun initialize(mode: DedicatedMediaMode, initialMediaId: Int? = null, initialPlaylistId: Int? = null) {
        pendingMediaId = initialMediaId
        pendingPlaylistId = initialPlaylistId
        if (initializedMode == mode && !_state.value.loading && initialMediaId == null && initialPlaylistId == null) return
        initializedMode = mode
        _state.value = _state.value.copy(mode = mode, tab = if (initialPlaylistId != null) PlayerPageTab.PLAYLISTS else PlayerPageTab.LIBRARY)
        refresh()
    }

    fun refresh() = viewModelScope.launch {
        val mode = _state.value.mode
        _state.value = _state.value.copy(loading = true, error = null)

        val mediaResult = loadLibrary(mode)
        val playlistsResult = loadPlaylists(mode)

        _state.value = _state.value.copy(
            loading = false,
            library = mediaResult.first,
            playlists = playlistsResult.first,
            error = mediaResult.second ?: playlistsResult.second,
        )

        pendingPlaylistId?.let {
            loadPlaylistInternal(it, autoPlay = true)
            pendingPlaylistId = null
        }
        pendingMediaId?.let {
            val target = _state.value.library.firstOrNull { media -> media.id == it }
            if (target != null) playMedia(target)
            pendingMediaId = null
        }
    }

    /** Ids from the player's own list, so their files stay editable if `uploadedBy` is missing. */
    @Volatile private var ownIds: Set<Int> = emptySet()

    /** Only the uploader may edit; the server refuses anyone else. */
    fun canEdit(media: MediaFile): Boolean = media.uploadedBy == tokenStore.userId || media.id in ownIds

    private suspend fun loadLibrary(mode: DedicatedMediaMode): Pair<List<MediaFile>, String?> {
        val mine = safeApiCall { mediaApi.byUser(tokenStore.userId) }
        mine.successOrNull?.let { list -> ownIds = list.map { it.id }.toSet() }
        val pub = safeApiCall { mediaApi.public() }
        val merged = (mine.successOrNull.orEmpty() + pub.successOrNull.orEmpty())
            .associateBy { it.id }
            .values
            .toList()
            .filter { item ->
                when (mode) {
                    DedicatedMediaMode.AUDIO -> item.kind == MediaKind.AUDIO
                    DedicatedMediaMode.VIDEO -> item.kind == MediaKind.VIDEO
                    DedicatedMediaMode.AUDIOBOOK -> item.kind == MediaKind.AUDIOBOOK
                }
            }
            .sortedByDescending { it.uploadDate }
        val error = (mine as? ApiResult.Failure)?.message ?: (pub as? ApiResult.Failure)?.message
        return merged to error
    }

    private suspend fun loadPlaylists(mode: DedicatedMediaMode): Pair<List<Playlist>, String?> {
        val mine = safeApiCall { playlistApi.byUser(tokenStore.userId) }
        val pub = safeApiCall { playlistApi.public() }
        val all = (mine.successOrNull.orEmpty() + pub.successOrNull.orEmpty())
            .associateBy { it.id }
            .values
            .toList()
            .filter { playlist ->
                when (mode) {
                    DedicatedMediaMode.AUDIO -> playlist.mediaType.equals("MUSIC", true) || playlist.mediaType.equals("AUDIO", true)
                    DedicatedMediaMode.VIDEO -> playlist.mediaType.equals("VIDEO", true)
                    DedicatedMediaMode.AUDIOBOOK -> playlist.mediaType.equals("AUDIOBOOK", true)
                }
            }
            .sortedBy { it.name.lowercase() }
        val error = (mine as? ApiResult.Failure)?.message ?: (pub as? ApiResult.Failure)?.message
        return all to error
    }

    fun setTab(tab: Int) {
        _state.value = _state.value.copy(tab = if (tab == 0) PlayerPageTab.LIBRARY else PlayerPageTab.PLAYLISTS)
    }

    fun setQuery(query: String) {
        _state.value = _state.value.copy(query = query)
    }

    fun setLibraryVisibility(visibility: LibraryVisibility) {
        _state.value = _state.value.copy(libraryVisibility = visibility)
    }

    fun setPlaylistQuery(query: String) {
        _state.value = _state.value.copy(playlistQuery = query)
    }

    fun loadPlaylist(playlistId: Int) = viewModelScope.launch { loadPlaylistInternal(playlistId, autoPlay = true) }

    fun exitPlaylistMode() {
        _state.value = _state.value.copy(playlistMode = false, selectedPlaylist = null, tab = PlayerPageTab.LIBRARY)
        refresh()
    }

    private suspend fun loadPlaylistInternal(playlistId: Int, autoPlay: Boolean) {
        val fresh = safeApiCall { playlistApi.byId(playlistId) }.successOrNull
        if (fresh == null) {
            _state.value = _state.value.copy(error = "Unable to load playlist details.")
            return
        }
        _state.value = _state.value.copy(selectedPlaylist = fresh, playlistMode = true, tab = PlayerPageTab.LIBRARY)
        if (autoPlay) playPlaylist(fresh)
    }

    fun updateMedia(mediaId: Int, title: String, description: String, isPublic: Boolean) = viewModelScope.launch {
        when (val result = safeApiCall {
            mediaApi.update(mediaId, tokenStore.userId, MediaUpdateRequest(title = title.trim(), description = description.trim(), isPublic = isPublic))
        }) {
            is ApiResult.Success -> refresh()
            is ApiResult.Failure -> _state.value = _state.value.copy(error = result.message)
            ApiResult.Unauthorized -> _state.value = _state.value.copy(error = "Only the uploader can edit this media file.")
        }
    }

    fun playMedia(media: MediaFile) = viewModelScope.launch {
        val queue = visibleLibrary().filter { it.isPlayable }
        val index = queue.indexOfFirst { it.id == media.id }
        if (index < 0) return@launch
        val resumeMs = if (_state.value.mode == DedicatedMediaMode.AUDIOBOOK) loadResumeMs(media.id) else 0L
        player.play(queue, index, resumeMs)
    }

    fun playPlaylist(playlist: Playlist) = viewModelScope.launch {
        val fresh = safeApiCall { playlistApi.byId(playlist.id) }.successOrNull ?: playlist
        val queue = fresh.items.map { it.mediaFile }.filter { it.isPlayable }
        if (queue.isEmpty()) {
            _state.value = _state.value.copy(error = "Playlist has no playable items.")
            return@launch
        }
        player.setShuffle(false)
        val resumeMs = if (_state.value.mode == DedicatedMediaMode.AUDIOBOOK) loadResumeMs(queue.first().id) else 0L
        player.play(queue, 0, resumeMs, queueName = fresh.name)
        _state.value = _state.value.copy(selectedPlaylist = fresh)
    }

    fun playPlaylistShuffled(playlist: Playlist) = viewModelScope.launch {
        val fresh = safeApiCall { playlistApi.byId(playlist.id) }.successOrNull ?: playlist
        val queue = fresh.items.map { it.mediaFile }.filter { it.isPlayable }
        if (queue.isEmpty()) {
            _state.value = _state.value.copy(error = "Playlist has no playable items.")
            return@launch
        }
        val startIndex = Random.nextInt(queue.size)
        player.setShuffle(true)
        val resumeMs = if (_state.value.mode == DedicatedMediaMode.AUDIOBOOK) loadResumeMs(queue[startIndex].id) else 0L
        player.play(queue, startIndex, resumeMs, queueName = fresh.name)
        _state.value = _state.value.copy(selectedPlaylist = fresh)
    }

    fun toggleShuffle() {
        player.toggleShuffle()
    }

    fun playPlaylistItem(playlist: Playlist, media: MediaFile) = viewModelScope.launch {
        val queue = playlist.items.map { it.mediaFile }.filter { it.isPlayable }
        val index = queue.indexOfFirst { it.id == media.id }
        if (index < 0) return@launch
        val resumeMs = if (_state.value.mode == DedicatedMediaMode.AUDIOBOOK) loadResumeMs(media.id) else 0L
        player.play(queue, index, resumeMs, queueName = playlist.name)
    }

    fun visibleLibrary(): List<MediaFile> {
        val q = _state.value.query.trim()
        val base = if (_state.value.playlistMode) {
            _state.value.selectedPlaylist?.items.orEmpty().map { it.mediaFile }.filter { it.isPlayable }
        } else {
            _state.value.library
        }
        return base.filter {
            val visibilityMatches = _state.value.playlistMode || when (_state.value.libraryVisibility) {
                LibraryVisibility.ALL -> true
                LibraryVisibility.PERSONAL -> !it.isPublic
                LibraryVisibility.PUBLIC -> it.isPublic
            }
            visibilityMatches && (q.isBlank() || it.displayTitle.contains(q, true) || it.description.contains(q, true))
        }
    }

    fun visiblePlaylists(): List<Playlist> {
        val q = _state.value.playlistQuery.trim()
        return _state.value.playlists.filter {
            q.isBlank() || it.name.contains(q, true) || it.description.contains(q, true)
        }
    }

    private suspend fun loadResumeMs(mediaFileId: Int): Long {
        return when (val result = safeApiCall { playbackApi.position(tokenStore.userId, mediaFileId) }) {
            is ApiResult.Success -> result.data.takeIf { it.found && !it.completed && it.position > 0.0 }?.position?.times(1_000)?.toLong() ?: 0L
            else -> 0L
        }
    }

    val bearerToken: String get() = tokenStore.token.orEmpty()
}
