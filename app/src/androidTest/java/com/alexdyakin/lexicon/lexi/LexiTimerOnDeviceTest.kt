package com.alexdyakin.lexicon.lexi

import android.Manifest
import android.app.NotificationManager
import android.media.AudioAttributes
import android.media.AudioManager
import android.os.Build
import android.service.notification.StatusBarNotification
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.alexdyakin.lexicon.LexiconApplication
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** A real timer, from Android's alarm to the chime, stopped with the button of its notification. It makes noise. */
@RunWith(AndroidJUnit4::class)
class LexiTimerOnDeviceTest {

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val app = instrumentation.targetContext.applicationContext as LexiconApplication

    private fun ringingNotification(): StatusBarNotification? = app.getSystemService(NotificationManager::class.java)
        .activeNotifications.firstOrNull { it.notification.channelId == "lexi_timers" }

    private fun isChiming(): Boolean = app.getSystemService(AudioManager::class.java)
        .activePlaybackConfigurations.any { it.audioAttributes.usage == AudioAttributes.USAGE_ALARM }

    @Test
    fun ringsUntilStopped(): Unit = runBlocking {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            instrumentation.uiAutomation.grantRuntimePermission(app.packageName, Manifest.permission.POST_NOTIFICATIONS)
        }
        app.timerStore.add(3, "test")

        withTimeout(15_000) { while (ringingNotification() == null || !isChiming()) delay(100) }
        assertEquals("Test timer is done", ringingNotification()!!.notification.extras.getString("android.title"))
        assertTrue(app.timerStore.timers.value.none { it.name == "test" })

        ringingNotification()!!.notification.actions.single().actionIntent.send()
        withTimeout(10_000) { while (ringingNotification() != null || isChiming()) delay(100) }
    }
}
