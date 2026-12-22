package com.alexdyakin.lexicon.media

import com.alexdyakin.lexicon.data.MediaFile
import com.alexdyakin.lexicon.data.MediaKind
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/** The playlist or queue played last, and where in it playback stopped. */
@Serializable
data class LastQueue(
    val items: List<MediaFile>,
    val index: Int = 0,
    val positionMs: Long = 0,
    /** The playlist's name; empty for a queue that didn't come from a playlist. */
    val name: String = "",
    val shuffle: Boolean = false,
) {
    val current: MediaFile? get() = items.getOrNull(index)
}

/**
 * Remembers the last queue on the phone, so the Now playing widget can pick it up again after the app was closed.
 * Live stream songs and videos are not remembered: the stream has moved on by then, and a video can't play in a widget.
 *
 * @param save writes the JSON, or null to forget the queue.
 */
class LastQueueStore(saved: String?, private val save: (String?) -> Unit) {

    private val _queue = MutableStateFlow(decode(saved))
    val queue: StateFlow<LastQueue?> = _queue.asStateFlow()

    /** Returns whether the queue was remembered: a queue that starts with a video is not. */
    @Synchronized
    fun remember(items: List<MediaFile>, index: Int, positionMs: Long, name: String): Boolean {
        val start = items.getOrNull(index) ?: return false
        if (start.kind == MediaKind.VIDEO) return false
        keep(LastQueue(items, index, positionMs.coerceAtLeast(0), name))
        return true
    }

    /** Moves the saved spot to this song and position. A song that isn't in the saved queue changes nothing. */
    @Synchronized
    fun moveTo(mediaId: String?, positionMs: Long, shuffle: Boolean) {
        val queue = _queue.value ?: return
        val index = queue.items.indexOfFirst { it.id.toString() == mediaId }.takeIf { it >= 0 } ?: return
        val moved = queue.copy(index = index, positionMs = positionMs.coerceAtLeast(0), shuffle = shuffle)
        if (moved != queue) keep(moved)
    }

    @Synchronized
    fun clear() {
        _queue.value = null
        save(null)
    }

    private fun keep(queue: LastQueue) {
        _queue.value = queue
        save(json.encodeToString(queue))
    }

    private companion object {
        val json = Json { ignoreUnknownKeys = true }

        fun decode(saved: String?): LastQueue? = saved?.let {
            runCatching { json.decodeFromString<LastQueue>(it) }.getOrNull()
        }?.takeIf { it.current != null }
    }
}
