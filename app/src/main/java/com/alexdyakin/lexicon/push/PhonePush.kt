package com.alexdyakin.lexicon.push

import android.app.Activity
import android.content.Context
import android.os.Build
import android.util.Log
import com.alexdyakin.lexicon.BuildConfig
import com.alexdyakin.lexicon.data.ApiResult
import com.alexdyakin.lexicon.data.PushKeys
import com.alexdyakin.lexicon.data.PushSubscriptionRequest
import com.alexdyakin.lexicon.data.PushUnsubscribeRequest
import com.alexdyakin.lexicon.data.TokenStore
import com.alexdyakin.lexicon.data.api.ProfileApi
import com.alexdyakin.lexicon.data.api.PushApi
import com.alexdyakin.lexicon.data.safeApiCall
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.unifiedpush.android.connector.FailedReason
import org.unifiedpush.android.connector.UnifiedPush
import org.unifiedpush.android.connector.data.PushEndpoint
import javax.inject.Inject
import javax.inject.Singleton

enum class PhonePushStatus { Off, Connecting, On, NoPushApp, Failed }

data class PhonePushState(val status: PhonePushStatus, val message: String? = null)

/**
 * "Push to this phone": Lexicon notifications while the app is closed, without Google.
 *
 * A UnifiedPush app on the phone (ntfy) holds one connection to its push server and hands each
 * push to this app. Turning this on picks that app, registers with it, and sends the address it
 * gives (with its encryption keys) to Lexicon through the same `/api/push/subscribe` browsers use.
 * Which kinds of notification arrive is still decided by the player's switches under Profile.
 */
@Singleton
class PhonePush @Inject constructor(
    @ApplicationContext private val context: Context,
    private val pushApi: PushApi,
    private val profileApi: ProfileApi,
    private val tokenStore: TokenStore,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val saved = context.getSharedPreferences(PREFERENCES_FILE, Context.MODE_PRIVATE)

    private val _state = MutableStateFlow(
        PhonePushState(if (wanted && registeredEndpoint != null) PhonePushStatus.On else PhonePushStatus.Off),
    )
    val state: StateFlow<PhonePushState> = _state.asStateFlow()

    private var answerTimeout: Job? = null

    /** The player asked for push on this phone. Stays true until they turn it off or sign out. */
    private var wanted: Boolean
        get() = saved.getBoolean(KEY_WANTED, false)
        set(value) { saved.edit().putBoolean(KEY_WANTED, value).apply() }

    /** The address Lexicon has for this phone, so it can be removed again. */
    private var registeredEndpoint: String?
        get() = saved.getString(KEY_ENDPOINT, null)
        set(value) { saved.edit().putString(KEY_ENDPOINT, value).apply() }

    fun turnOn(activity: Activity) {
        if (!tokenStore.isLoggedIn) return
        if (UnifiedPush.getDistributors(context).isEmpty()) {
            _state.value = PhonePushState(PhonePushStatus.NoPushApp, NO_PUSH_APP)
            return
        }
        wanted = true
        _state.value = PhonePushState(PhonePushStatus.Connecting)
        UnifiedPush.tryUseCurrentOrDefaultDistributor(activity) { picked ->
            if (picked) {
                scope.launch { register() }
            } else {
                wanted = false
                _state.value = PhonePushState(PhonePushStatus.Off, "No push app was chosen, so push is still off.")
            }
        }
    }

    fun turnOff() {
        wanted = false
        answerTimeout?.cancel()
        _state.value = PhonePushState(PhonePushStatus.Off)
        scope.launch { forgetThisPhone() }
    }

    /**
     * At every app start, as UnifiedPush asks: registering again is harmless and brings back an
     * address the push app or Lexicon lost.
     */
    fun renewRegistration() {
        if (!wanted || !tokenStore.isLoggedIn) return
        if (UnifiedPush.getAckDistributor(context) == null) {
            wanted = false
            registeredEndpoint = null
            _state.value = PhonePushState(PhonePushStatus.NoPushApp, "The push app was removed, so push is off. $NO_PUSH_APP")
            return
        }
        scope.launch { register() }
    }

    /** Before the server sign-out, while the token still works. */
    suspend fun signOut() {
        wanted = false
        answerTimeout?.cancel()
        forgetThisPhone()
        _state.value = PhonePushState(PhonePushStatus.Off)
    }

    // ----- Called by LexiconPushService -----

    fun onNewEndpoint(endpoint: PushEndpoint) {
        answerTimeout?.cancel()
        if (!wanted || !tokenStore.isLoggedIn) {
            UnifiedPush.unregister(context)
            return
        }
        val keys = endpoint.pubKeySet
        if (keys == null) {
            fail("The push app didn't provide encryption keys. Update it and try again.")
            return
        }
        scope.launch {
            val request = PushSubscriptionRequest(
                userId = tokenStore.userId,
                endpoint = endpoint.url,
                keys = PushKeys(p256dh = keys.pubKey, auth = keys.auth),
                userAgent = "Lexicon Android ${BuildConfig.VERSION_NAME} (${Build.MANUFACTURER} ${Build.MODEL})",
            )
            when (safeApiCall { pushApi.subscribe(request) }) {
                is ApiResult.Success -> {
                    val previous = registeredEndpoint
                    registeredEndpoint = endpoint.url
                    if (previous != null && previous != endpoint.url) {
                        safeApiCall { pushApi.unsubscribe(PushUnsubscribeRequest(previous)) }
                    }
                    makeSurePushIsAllowed()
                    _state.value = PhonePushState(PhonePushStatus.On)
                }
                ApiResult.Unauthorized -> fail("Sign in again to turn on push.")
                is ApiResult.Failure -> fail("Couldn't reach Lexicon. Push will be set up the next time the app starts.", retryAtNextStart = true)
            }
        }
    }

    fun onRegistrationFailed(reason: FailedReason) {
        answerTimeout?.cancel()
        Log.w(TAG, "UnifiedPush registration failed: $reason")
        when (reason) {
            FailedReason.NETWORK -> fail("The push app has no connection. Push will be set up the next time the app starts.", retryAtNextStart = true)
            FailedReason.ACTION_REQUIRED -> fail("Open your push app: it needs your attention before it can deliver.")
            else -> fail("The push app couldn't register Lexicon. Try again.")
        }
    }

    fun onUnregistered() {
        val endpoint = registeredEndpoint
        registeredEndpoint = null
        if (endpoint != null) scope.launch { safeApiCall { pushApi.unsubscribe(PushUnsubscribeRequest(endpoint)) } }
        if (wanted) {
            wanted = false
            _state.value = PhonePushState(PhonePushStatus.Off, "The push app stopped delivering to Lexicon, so push is off.")
        }
    }

    // ----- Internals -----

    private suspend fun register() {
        // The VAPID key lets the push app check that pushes really come from Lexicon. Without it
        // (server not configured, no connection) registration still works with apps like ntfy.
        val vapidKey = (safeApiCall { pushApi.vapidKey() } as? ApiResult.Success)?.data?.publicKey
        try {
            UnifiedPush.register(context, vapid = vapidKey)
        } catch (invalid: UnifiedPush.VapidNotValidException) {
            Log.w(TAG, "Server VAPID key not accepted, registering without it", invalid)
            UnifiedPush.register(context)
        }
        if (_state.value.status == PhonePushStatus.Connecting) {
            answerTimeout = scope.launch {
                delay(ANSWER_TIMEOUT_MS)
                if (_state.value.status == PhonePushStatus.Connecting) {
                    fail("The push app didn't answer. Open it, check that it's connected, then try again.")
                }
            }
        }
    }

    private suspend fun forgetThisPhone() {
        registeredEndpoint?.let { endpoint -> safeApiCall { pushApi.unsubscribe(PushUnsubscribeRequest(endpoint)) } }
        registeredEndpoint = null
        runCatching { UnifiedPush.unregister(context) }
    }

    /** Turning off push in a browser used to switch it off for the whole account; this undoes that. */
    private suspend fun makeSurePushIsAllowed() {
        val userId = tokenStore.userId
        val prefs = (safeApiCall { profileApi.notificationPrefs(userId) } as? ApiResult.Success)?.data ?: return
        if (!prefs.enablePush) safeApiCall { profileApi.updateNotificationPrefs(userId, prefs.copy(enablePush = true)) }
    }

    /** Unless it can recover by itself at the next start, push goes back to off, with the push app told too. */
    private fun fail(message: String, retryAtNextStart: Boolean = false) {
        if (!retryAtNextStart) {
            wanted = false
            runCatching { UnifiedPush.unregister(context) }
        }
        _state.value = PhonePushState(PhonePushStatus.Failed, message)
    }

    private companion object {
        const val TAG = "PhonePush"
        const val PREFERENCES_FILE = "phone_push"
        const val KEY_WANTED = "wanted"
        const val KEY_ENDPOINT = "endpoint"
        const val ANSWER_TIMEOUT_MS = 30_000L
        const val NO_PUSH_APP = "Install a UnifiedPush app such as ntfy (from F-Droid), then turn this on again."
    }
}
