package com.alexdyakin.lexicon.ui.lexicon

import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.alexdyakin.lexicon.data.ApiResult
import com.alexdyakin.lexicon.data.MediaFile
import com.alexdyakin.lexicon.data.MediaRepository
import com.alexdyakin.lexicon.data.MediaUpdateRequest
import com.alexdyakin.lexicon.data.TorrentProgress
import com.alexdyakin.lexicon.data.TokenStore
import com.alexdyakin.lexicon.data.api.MediaApi
import com.alexdyakin.lexicon.data.api.PlaylistApi
import com.alexdyakin.lexicon.data.api.TorrentApi
import com.alexdyakin.lexicon.data.safeApiCall
import com.alexdyakin.lexicon.data.di.ForUploads
import com.alexdyakin.lexicon.data.fileNameFor
import com.alexdyakin.lexicon.data.uploadBody
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.MultipartBody
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import javax.inject.Inject

enum class BrowseSource { NONE, MY, PUBLIC, SEARCH }

data class MediaUploadUiState(
    val saving: Boolean = false,
    val loading: Boolean = false,
    val message: String? = null,
    val mediaFiles: List<MediaFile> = emptyList(),
    val browseSource: BrowseSource = BrowseSource.NONE,
    val torrentReady: Boolean? = null,
    val torrentBlockedReason: String = "",
    val torrents: List<TorrentProgress> = emptyList(),
)

@HiltViewModel
class MediaUploadViewModel @Inject constructor(
    private val mediaRepository: MediaRepository,
    @ForUploads private val uploadApi: MediaApi,
    @ApplicationContext private val context: Context,
    private val playlistApi: PlaylistApi,
    private val torrentApi: TorrentApi,
    private val tokenStore: TokenStore,
) : ViewModel() {

    private val _state = MutableStateFlow(MediaUploadUiState())
    val state = _state.asStateFlow()

    val authToken: String get() = tokenStore.token.orEmpty()

    fun canManage(media: MediaFile): Boolean =
        _state.value.browseSource == BrowseSource.MY || media.uploadedBy == tokenStore.userId

    fun file(uri: Uri, title: String, description: String, isPublic: Boolean, type: String) = send {
        val resolver = context.contentResolver
        val filename = withContext(Dispatchers.IO) { resolver.fileNameFor(uri, "media") }
        val part = MultipartBody.Part.createFormData("file", filename, resolver.uploadBody(uri))
        uploadApi.upload(part, tokenStore.userId.toString().toRequestBody(), title.toRequestBody(), description.toRequestBody(), isPublic.toString().toRequestBody(), type.toRequestBody())
    }

    fun link(url: String, title: String, description: String, isPublic: Boolean, type: String, downloadType: String) = send { uploadApi.uploadFromUrl(url, tokenStore.userId, title, description, isPublic, type, downloadType) }

    fun importPlaylist(url: String, playlistName: String, playlistPublic: Boolean, mediaPublic: Boolean, mediaType: String, downloadType: String) = viewModelScope.launch {
        _state.value = _state.value.copy(saving = true, message = null)
        when (
            val result = safeApiCall {
                playlistApi.importYoutube(url, tokenStore.userId, playlistName, playlistPublic, mediaPublic, mediaType, downloadType)
            }
        ) {
            is ApiResult.Success -> {
                val importId = result.data.importId.takeIf { it.isNotBlank() } ?: "n/a"
                _state.value = _state.value.copy(saving = false, message = "Playlist import started (id: $importId). It may take several minutes.")
            }

            is ApiResult.Failure -> _state.value = _state.value.copy(saving = false, message = result.message)
            ApiResult.Unauthorized -> _state.value = _state.value.copy(saving = false, message = "Sign in again to import playlists.")
        }
    }

    fun loadMyMedia() = loadBrowse(BrowseSource.MY) { mediaRepository.byUser(tokenStore.userId) }

    fun loadPublicMedia() = loadBrowse(BrowseSource.PUBLIC) { mediaRepository.public() }

    fun searchMedia(query: String) = loadBrowse(BrowseSource.SEARCH) { mediaRepository.search(query) }

    fun updateMedia(mediaId: Int, title: String, description: String, isPublic: Boolean) = viewModelScope.launch {
        _state.value = _state.value.copy(saving = true, message = null)
        when (val result = mediaRepository.update(mediaId, tokenStore.userId, MediaUpdateRequest(title = title, description = description, isPublic = isPublic))) {
            is ApiResult.Success -> {
                _state.value = _state.value.copy(saving = false, message = "Media updated.")
                refreshBrowse()
            }

            is ApiResult.Failure -> _state.value = _state.value.copy(saving = false, message = result.message)
            ApiResult.Unauthorized -> _state.value = _state.value.copy(saving = false, message = "Only the uploader can edit this media.")
        }
    }

    fun deleteMedia(mediaId: Int) = viewModelScope.launch {
        _state.value = _state.value.copy(saving = true, message = null)
        when (val result = mediaRepository.delete(mediaId, tokenStore.userId)) {
            is ApiResult.Success -> {
                _state.value = _state.value.copy(saving = false, message = "Media deleted.")
                refreshBrowse()
            }

            is ApiResult.Failure -> _state.value = _state.value.copy(saving = false, message = result.message)
            ApiResult.Unauthorized -> _state.value = _state.value.copy(saving = false, message = "Only the uploader can delete this media.")
        }
    }

    private var torrentPoll: Job? = null

    fun watchTorrents() {
        if (torrentPoll?.isActive == true) return
        torrentPoll = viewModelScope.launch {
            checkTorrentReadiness()
            while (isActive) {
                when (val result = safeApiCall { torrentApi.active(tokenStore.userId) }) {
                    is ApiResult.Success -> _state.value = _state.value.copy(torrents = result.data.torrents)
                    else -> Unit
                }
                delay(TORRENT_POLL_MS)
            }
        }
    }

    fun stopWatchingTorrents() {
        torrentPoll?.cancel()
        torrentPoll = null
    }

    private suspend fun checkTorrentReadiness() {
        when (val result = safeApiCall { torrentApi.status() }) {
            is ApiResult.Success -> _state.value = _state.value.copy(
                torrentReady = result.data.ready,
                torrentBlockedReason = if (result.data.ready) "" else result.data.message,
            )
            is ApiResult.Failure -> _state.value = _state.value.copy(
                torrentReady = false,
                torrentBlockedReason = result.message,
            )
            ApiResult.Unauthorized -> _state.value = _state.value.copy(
                torrentReady = false,
                torrentBlockedReason = "Sign in again to download torrents.",
            )
        }
    }

    fun submitTorrentFile(uri: Uri, title: String, isPublic: Boolean) =
        submitTorrent {
            val (filename, bytes) = withContext(Dispatchers.IO) {
                val resolver = context.contentResolver
                resolver.fileNameFor(uri, "upload.torrent") to
                    (resolver.openInputStream(uri)?.use { it.readBytes() } ?: throw IOException("Could not read that file."))
            }
            val part = MultipartBody.Part.createFormData(
                "file", filename, bytes.toRequestBody("application/x-bittorrent".toMediaTypeOrNull()))
            torrentApi.submitFile(
                part,
                tokenStore.userId.toString().toRequestBody(),
                title.toRequestBody(),
                isPublic.toString().toRequestBody())
        }

    fun submitTorrentUrl(url: String, title: String, isPublic: Boolean) =
        submitTorrent { torrentApi.submitUrl(url, tokenStore.userId, title, isPublic) }

    private fun submitTorrent(call: suspend () -> com.alexdyakin.lexicon.data.TorrentSubmitResponse) =
        viewModelScope.launch {
            _state.value = _state.value.copy(saving = true, message = null)
            when (val result = safeApiCall { call() }) {
                is ApiResult.Success -> _state.value = _state.value.copy(
                    saving = false,
                    message = "Downloading \"${result.data.name}\". Only .mp3, .mp4 and .mkv files will be added; .mkv videos are converted to .mp4 first.",
                )
                is ApiResult.Failure -> _state.value = _state.value.copy(saving = false, message = result.message)
                ApiResult.Unauthorized -> _state.value =
                    _state.value.copy(saving = false, message = "Sign in again to download torrents.")
            }
            refreshTorrents()
        }

    fun removeTorrent(infoHash: String) = viewModelScope.launch {
        _state.value = _state.value.copy(saving = true, message = null)
        when (val result = safeApiCall { torrentApi.remove(infoHash, tokenStore.userId) }) {
            is ApiResult.Success -> _state.value =
                _state.value.copy(saving = false, message = "Torrent removed.")
            is ApiResult.Failure -> _state.value = _state.value.copy(saving = false, message = result.message)
            ApiResult.Unauthorized -> _state.value =
                _state.value.copy(saving = false, message = "That torrent is not yours.")
        }
        refreshTorrents()
    }

    private suspend fun refreshTorrents() {
        safeApiCall { torrentApi.active(tokenStore.userId) }.successOrNull?.let { list ->
            _state.value = _state.value.copy(torrents = list.torrents)
        }
    }

    override fun onCleared() {
        stopWatchingTorrents()
        super.onCleared()
    }

    fun messageFromScreen(message: String) {
        _state.value = _state.value.copy(message = message)
    }

    fun clearMessage() {
        _state.value = _state.value.copy(message = null)
    }

    private fun send(call: suspend () -> com.alexdyakin.lexicon.data.MediaUploadResponse) = viewModelScope.launch {
        _state.value = _state.value.copy(saving = true, message = null)
        when (val result = safeApiCall { call() }) {
            is ApiResult.Success -> _state.value = _state.value.copy(saving = false, message = result.data.message.ifBlank { "Media added to the library." })
            is ApiResult.Failure -> _state.value = _state.value.copy(saving = false, message = result.message)
            ApiResult.Unauthorized -> _state.value = _state.value.copy(saving = false, message = "Sign in again to upload media.")
        }
    }

    private fun refreshBrowse() {
        when (_state.value.browseSource) {
            BrowseSource.MY -> loadMyMedia()
            BrowseSource.PUBLIC -> loadPublicMedia()
            BrowseSource.SEARCH -> Unit
            BrowseSource.NONE -> Unit
        }
    }

    private companion object {
        const val TORRENT_POLL_MS = 3000L
    }

    private fun loadBrowse(source: BrowseSource, call: suspend () -> ApiResult<List<MediaFile>>) = viewModelScope.launch {
        _state.value = _state.value.copy(loading = true, message = null, browseSource = source)
        when (val result = call()) {
            is ApiResult.Success -> _state.value = _state.value.copy(loading = false, mediaFiles = result.data)
            is ApiResult.Failure -> _state.value = _state.value.copy(loading = false, message = result.message)
            ApiResult.Unauthorized -> _state.value = _state.value.copy(loading = false, message = "Sign in again to browse media.")
        }
    }
}
