package com.alexdyakin.lexicon.data.di

import android.content.Context
import androidx.core.content.edit
import com.alexdyakin.lexicon.media.LastQueueStore
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object MediaModule {

    @Provides
    @Singleton
    fun lastQueueStore(@ApplicationContext context: Context): LastQueueStore {
        val preferences = context.getSharedPreferences("last_queue", Context.MODE_PRIVATE)
        return LastQueueStore(
            saved = preferences.getString("queue", null),
            save = { queue -> preferences.edit { if (queue == null) remove("queue") else putString("queue", queue) } },
        )
    }
}
