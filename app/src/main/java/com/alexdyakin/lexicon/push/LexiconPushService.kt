package com.alexdyakin.lexicon.push

import android.util.Log
import com.alexdyakin.lexicon.widget.WidgetUpdater
import dagger.hilt.android.AndroidEntryPoint
import org.unifiedpush.android.connector.FailedReason
import org.unifiedpush.android.connector.PushService
import org.unifiedpush.android.connector.data.PushEndpoint
import org.unifiedpush.android.connector.data.PushMessage
import javax.inject.Inject

/** Where the UnifiedPush app (ntfy) delivers: new addresses for this phone, and the pushes themselves. */
@AndroidEntryPoint
class LexiconPushService : PushService() {

    @Inject lateinit var phonePush: PhonePush
    @Inject lateinit var widgets: WidgetUpdater

    override fun onNewEndpoint(endpoint: PushEndpoint, instance: String) = phonePush.onNewEndpoint(endpoint)

    override fun onMessage(message: PushMessage, instance: String) {
        // The library decrypts with the keys it gave Lexicon; anything it couldn't decrypt didn't come from Lexicon.
        if (!message.decrypted) {
            Log.w(TAG, "Ignored a push that could not be decrypted")
            return
        }
        val payload = PushPayload.parse(message.content) ?: return
        PushNotifications.show(this, payload)
        widgets.onPush(payload.channel)
    }

    override fun onRegistrationFailed(reason: FailedReason, instance: String) = phonePush.onRegistrationFailed(reason)

    override fun onUnregistered(instance: String) = phonePush.onUnregistered()

    private companion object {
        const val TAG = "LexiconPushService"
    }
}
