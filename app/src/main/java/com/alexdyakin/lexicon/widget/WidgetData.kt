package com.alexdyakin.lexicon.widget

import android.content.Context
import androidx.core.content.edit
import com.alexdyakin.lexicon.data.ApiResult
import com.alexdyakin.lexicon.data.NotificationFeed
import com.alexdyakin.lexicon.data.TokenStore
import com.alexdyakin.lexicon.data.api.LiveStreamApi
import com.alexdyakin.lexicon.data.api.NotificationApi
import com.alexdyakin.lexicon.data.safeApiCall
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The widgets' data that comes from the server: the latest notifications and the music stream's song.
 * The notifications are also saved on the phone, so the widget still shows the last list while offline.
 */
@Singleton
class WidgetData @Inject constructor(
    @ApplicationContext context: Context,
    private val tokenStore: TokenStore,
    private val notificationApi: NotificationApi,
    private val liveStreamApi: LiveStreamApi,
    private val json: Json,
) {
    private val preferences = context.getSharedPreferences("widget_notifications", Context.MODE_PRIVATE)

    private val _signedIn = MutableStateFlow(tokenStore.isLoggedIn)

    /** Watched by every widget, so signing in or out redraws them even while they are on screen. */
    val signedIn: StateFlow<Boolean> = _signedIn.asStateFlow()

    private val _notifications = MutableStateFlow(loadSaved())
    val notifications: StateFlow<SavedNotifications?> = _notifications.asStateFlow()

    private val _lastFetchFailed = MutableStateFlow(false)
    val lastFetchFailed: StateFlow<Boolean> = _lastFetchFailed.asStateFlow()

    private val _streamTitle = MutableStateFlow<String?>(null)
    val streamTitle: StateFlow<String?> = _streamTitle.asStateFlow()

    /** Whether the saved list is old enough to fetch again when a widget is drawn. */
    val notificationsAreStale: Boolean
        get() = System.currentTimeMillis() - (_notifications.value?.fetchedAtMillis ?: 0) > STALE_AFTER_MS

    suspend fun refreshNotifications() {
        if (!tokenStore.isLoggedIn) return
        val userId = tokenStore.userId
        val (count, history) = coroutineScope {
            val count = async { safeApiCall { notificationApi.unreadCount(userId) } }
            val history = async { safeApiCall { notificationApi.history(userId, NOTIFICATIONS_SHOWN) } }
            count.await() to history.await()
        }
        if (count is ApiResult.Success && history is ApiResult.Success) {
            keep(SavedNotifications(count.data.count, history.data, System.currentTimeMillis()))
        } else {
            _lastFetchFailed.value = true
        }
    }

    /** Takes the app's own feed while it is open, so reading notifications in the app clears the widget's count. */
    fun takeFeed(feed: NotificationFeed) {
        if (feed.loading || feed.message != null) return
        keep(SavedNotifications(feed.unreadCount, feed.items.take(NOTIFICATIONS_SHOWN), System.currentTimeMillis()))
    }

    suspend fun refreshStream() {
        if (!tokenStore.isLoggedIn) return
        val result = safeApiCall { liveStreamApi.state(MUSIC_CHANNEL) }
        if (result is ApiResult.Success) _streamTitle.value = result.data.state.currentMedia?.displayTitle.orEmpty()
    }

    fun checkSignedIn() {
        _signedIn.value = tokenStore.isLoggedIn
    }

    /** Forgets everything, so the next person to sign in doesn't see this player's notifications. */
    fun clear() {
        _notifications.value = null
        _lastFetchFailed.value = false
        _streamTitle.value = null
        preferences.edit { remove(KEY_SAVED) }
    }

    private fun keep(saved: SavedNotifications) {
        _notifications.value = saved
        _lastFetchFailed.value = false
        preferences.edit { putString(KEY_SAVED, json.encodeToString(saved)) }
    }

    private fun loadSaved(): SavedNotifications? = preferences.getString(KEY_SAVED, null)?.let {
        runCatching { json.decodeFromString<SavedNotifications>(it) }.getOrNull()
    }

    private companion object {
        const val KEY_SAVED = "saved"
        const val STALE_AFTER_MS = 60_000L
        const val MUSIC_CHANNEL = "music"
    }
}
