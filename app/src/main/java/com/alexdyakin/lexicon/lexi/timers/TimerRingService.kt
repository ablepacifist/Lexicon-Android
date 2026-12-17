package com.alexdyakin.lexicon.lexi.timers

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import com.alexdyakin.lexicon.R
import com.alexdyakin.lexicon.lexi.LexiAssistant
import com.alexdyakin.lexicon.lexi.LexiService
import com.alexdyakin.lexicon.lexi.LexiState
import com.alexdyakin.lexicon.lexi.TurnFocus
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import javax.inject.Inject
import kotlin.math.PI
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/** Chimes while [TimerRinger] has ringing timers, with a notification to stop it, and pauses other sound meanwhile. */
@AndroidEntryPoint
class TimerRingService : Service() {

    @Inject lateinit var ringer: TimerRinger
    @Inject lateinit var assistant: LexiAssistant

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private lateinit var focus: TurnFocus
    private var wakeLock: PowerManager.WakeLock? = null
    private var ringing: Job? = null
    private var lastStartId = 0

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        lastStartId = startId
        if (intent?.action == ACTION_STOP) ringer.silence()
        // Required after every start, even if there is nothing left to ring for.
        val notification = notification(ringer.ringing.value)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SYSTEM_EXEMPTED)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
        if (ringing == null) ringing = scope.launch { ring() }
        return START_NOT_STICKY
    }

    private suspend fun ring() {
        focus = TurnFocus(this).apply { acquire() }
        wakeLock = getSystemService(PowerManager::class.java)
            ?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "lexicon:timer-ring")
        val chime = Chime()
        try {
            scope.launch {
                // Quiet while Lexi listens to somebody or answers, or it would hear the chime instead.
                assistant.state.collect { state ->
                    chime.setQuiet(state is LexiState.Capturing || state is LexiState.Thinking || state is LexiState.Speaking)
                }
            }
            ringer.ringing.collectLatest { finished ->
                if (finished.isEmpty()) {
                    // With the id, so that a timer that ends at this very moment is not stopped with it.
                    stopSelf(lastStartId)
                    return@collectLatest
                }
                wakeLock?.acquire(RING_MILLIS)
                chime.play()
                delay(RING_MILLIS) // then it gives up: nobody is there
                ringer.silence()
            }
        } finally {
            chime.close()
        }
    }

    override fun onDestroy() {
        scope.cancel()
        if (ringing != null) focus.release()
        wakeLock?.takeIf { it.isHeld }?.release()
        super.onDestroy()
    }

    private fun notification(finished: List<Timer>): Notification {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            getSystemService(NotificationManager::class.java)?.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "Timers", NotificationManager.IMPORTANCE_HIGH)
                    .apply { setSound(null, null) }, // the service chimes itself
            )
        }
        val stop = PendingIntent.getService(
            this,
            0,
            Intent(this, TimerRingService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle(describeFinished(finished, System.currentTimeMillis()))
            .setContentText("Tap Stop, or say “Hey Jarvis, stop” if Lexi is on.")
            .setSmallIcon(R.drawable.ic_notification)
            .setContentIntent(LexiService.openScreen(this))
            .setDeleteIntent(stop)
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .addAction(0, "Stop", stop)
            .build()
    }

    private companion object {
        const val CHANNEL_ID = "lexi_timers"
        const val NOTIFICATION_ID = 4203
        const val ACTION_STOP = "com.alexdyakin.lexicon.lexi.STOP_TIMER"
        const val RING_MILLIS = 5 * 60_000L
    }
}

/** The chime, over and over, at the phone's alarm volume. The pauses are long enough to say "hey Jarvis" in. */
private class Chime : AutoCloseable {
    private val track: AudioTrack

    init {
        val samples = makeChime()
        track = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ALARM)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build(),
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setSampleRate(CHIME_SAMPLE_RATE)
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build(),
            )
            .setTransferMode(AudioTrack.MODE_STATIC)
            .setBufferSizeInBytes(samples.size * Short.SIZE_BYTES)
            .build()
        track.write(samples, 0, samples.size)
        track.setLoopPoints(0, samples.size, -1)
    }

    fun play() = track.play()

    fun setQuiet(quiet: Boolean) {
        track.setVolume(if (quiet) 0f else 1f)
    }

    override fun close() = track.release()
}

private const val CHIME_SAMPLE_RATE = 16_000

/** One round of chimes and the pause after it, the same sound as on the Pi. */
internal fun makeChime(): ShortArray {
    val noteLength = (0.16 * CHIME_SAMPLE_RATE).toInt()
    val fade = 0.02 * CHIME_SAMPLE_RATE // without it every note starts and ends with a click
    val notes = listOf(880.0, 1174.7, 880.0, 1174.7)
    val samples = ShortArray(notes.size * noteLength + (2.2 * CHIME_SAMPLE_RATE).toInt())
    notes.forEachIndexed { note, frequency ->
        for (index in 0 until noteLength) {
            val loudness = 0.8 * min(1.0, min(index, noteLength - index) / fade)
            samples[note * noteLength + index] =
                (Short.MAX_VALUE * loudness * sin(2 * PI * frequency * index / CHIME_SAMPLE_RATE)).roundToInt().toShort()
        }
    }
    return samples
}
