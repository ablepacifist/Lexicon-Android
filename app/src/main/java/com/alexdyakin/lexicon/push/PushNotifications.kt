package com.alexdyakin.lexicon.push

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ProcessLifecycleOwner
import com.alexdyakin.lexicon.MainActivity
import com.alexdyakin.lexicon.R
import java.util.concurrent.atomic.AtomicInteger

/** Shows a push from Lexicon as an Android notification. */
object PushNotifications {

    // Each push gets its own notification, so a second message doesn't replace the first.
    private val nextNotificationId = AtomicInteger((System.currentTimeMillis() % 100_000).toInt() + 10_000)

    fun show(context: Context, payload: PushPayload) {
        // While the app is on screen its live feed already has the notification.
        if (isAppVisible()) return
        if (!canPostNotifications(context)) return
        createChannels(context)

        val notificationId = nextNotificationId.getAndIncrement()
        val open = PendingIntent.getActivity(
            context,
            notificationId,
            // Single-top: a running app gets the screen through onNewIntent instead of only coming to the front.
            Intent(context, MainActivity::class.java)
                .putExtra(MainActivity.EXTRA_ROUTE, payload.route)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val channel = payload.channel
        val notification = NotificationCompat.Builder(context, channel.id)
            .setContentTitle(payload.title)
            .setContentText(payload.body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(payload.body))
            .setSmallIcon(R.drawable.ic_notification)
            .setContentIntent(open)
            .setAutoCancel(true)
            .setPriority(if (channel.important) NotificationCompat.PRIORITY_HIGH else NotificationCompat.PRIORITY_DEFAULT)
            .setCategory(if (channel == PushChannel.Messages || channel == PushChannel.Mentions) NotificationCompat.CATEGORY_MESSAGE else null)
            .build()
        runCatching { NotificationManagerCompat.from(context).notify(notificationId, notification) }
    }

    private fun isAppVisible(): Boolean =
        ProcessLifecycleOwner.get().lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)

    private fun canPostNotifications(context: Context): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    private fun createChannels(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        manager.createNotificationChannels(
            PushChannel.entries.map { channel ->
                NotificationChannel(
                    channel.id,
                    channel.displayName,
                    if (channel.important) NotificationManager.IMPORTANCE_HIGH else NotificationManager.IMPORTANCE_DEFAULT,
                )
            },
        )
    }
}
