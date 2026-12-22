package com.alexdyakin.lexicon.widget

import android.content.Context
import com.alexdyakin.lexicon.data.TokenStore
import com.alexdyakin.lexicon.lexi.LexiAssistant
import com.alexdyakin.lexicon.lexi.timers.TimerStore
import com.alexdyakin.lexicon.media.LastQueueStore
import com.alexdyakin.lexicon.media.PlayerConnection
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent

/** The app's singletons, for the widgets: Android creates widgets itself, so Hilt can't inject into them. */
@EntryPoint
@InstallIn(SingletonComponent::class)
interface WidgetDependencies {
    fun tokenStore(): TokenStore
    fun timerStore(): TimerStore
    fun lexiAssistant(): LexiAssistant
    fun playerConnection(): PlayerConnection
    fun lastQueueStore(): LastQueueStore
    fun widgetData(): WidgetData
}

fun Context.widgetDependencies(): WidgetDependencies =
    EntryPointAccessors.fromApplication(applicationContext, WidgetDependencies::class.java)
