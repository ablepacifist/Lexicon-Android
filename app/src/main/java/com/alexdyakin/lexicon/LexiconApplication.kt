package com.alexdyakin.lexicon

import android.app.Application
import com.alexdyakin.lexicon.lexi.timers.TimerStore
import com.alexdyakin.lexicon.media.AudiobookPlaybackPositionTracker
import com.alexdyakin.lexicon.media.LightPlaybackReporter
import com.alexdyakin.lexicon.push.PhonePush
import com.alexdyakin.lexicon.widget.WidgetUpdater
import dagger.hilt.android.HiltAndroidApp
import javax.inject.Inject

@HiltAndroidApp
class LexiconApplication : Application() {
	// Field injection eagerly starts app-lifetime audiobook resume tracking.
	@Inject lateinit var audiobookPlaybackPositionTracker: AudiobookPlaybackPositionTracker

	// Likewise: creating it schedules the next timer's alarm, which Android forgets when the phone restarts.
	@Inject lateinit var timerStore: TimerStore

	@Inject lateinit var phonePush: PhonePush

	@Inject lateinit var lightPlaybackReporter: LightPlaybackReporter

	@Inject lateinit var widgetUpdater: WidgetUpdater

	override fun onCreate() {
		super.onCreate()
		// UnifiedPush asks apps to register again at every start, which brings back a lost push address.
		phonePush.renewRegistration()
		// Home-screen widgets only change when told to; this watches everything they show.
		widgetUpdater.start()
		lightPlaybackReporter.start()
	}
}
