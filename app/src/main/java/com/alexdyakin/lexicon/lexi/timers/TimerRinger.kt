package com.alexdyakin.lexicon.lexi.timers

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.PowerManager
import android.util.Log
import androidx.core.content.ContextCompat
import com.alexdyakin.lexicon.lexi.LexiService
import dagger.hilt.android.AndroidEntryPoint
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

/** Which timers are ringing. [TimerRingService] makes the sound for as long as there are any. */
@Singleton
class TimerRinger @Inject constructor(@ApplicationContext private val context: Context) {

    private val _ringing = MutableStateFlow<List<Timer>>(emptyList())
    val ringing: StateFlow<List<Timer>> = _ringing.asStateFlow()

    fun ring(finished: List<Timer>) {
        if (finished.isEmpty()) return
        // The phone may fall asleep again as soon as the alarm has been delivered, before the service has started.
        context.getSystemService(PowerManager::class.java)
            ?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "lexicon:timer")?.acquire(SERVICE_START_MILLIS)
        _ringing.value += finished
        ContextCompat.startForegroundService(context, Intent(context, TimerRingService::class.java))
    }

    fun silence() {
        _ringing.value = emptyList()
    }

    private companion object {
        const val SERVICE_START_MILLIS = 10_000L
    }
}

/**
 * Android calls this when a timer ends, and after the phone restarted or the app was updated. The last two need no code
 * here: every start of the app schedules the next alarm, see [com.alexdyakin.lexicon.LexiconApplication].
 */
@AndroidEntryPoint
class TimerAlarmReceiver : BroadcastReceiver() {

    @Inject lateinit var store: TimerStore
    @Inject lateinit var ringer: TimerRinger

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION_TIMER_ENDED) return
        try {
            ringer.ring(store.takeDue())
        } catch (e: IllegalStateException) {
            // Only if the user took the exact-alarm permission away (Android 12): the app may then not start a service.
            Log.w("LexiTimers", "Android did not let the timer ring", e)
        }
    }

    companion object {
        private const val ACTION_TIMER_ENDED = "com.alexdyakin.lexicon.lexi.TIMER_ENDED"

        /** Asks Android to call this receiver at [atMillis], even while the phone sleeps; null for not at all. */
        fun schedule(context: Context, atMillis: Long?) {
            val alarms = context.getSystemService(AlarmManager::class.java) ?: return
            val alarm = PendingIntent.getBroadcast(
                context,
                0,
                Intent(context, TimerAlarmReceiver::class.java).setAction(ACTION_TIMER_ENDED),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            if (atMillis == null) {
                alarms.cancel(alarm)
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !alarms.canScheduleExactAlarms()) {
                alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, atMillis, alarm)
            } else {
                alarms.setAlarmClock(AlarmManager.AlarmClockInfo(atMillis, LexiService.openScreen(context)), alarm)
            }
        }
    }
}
