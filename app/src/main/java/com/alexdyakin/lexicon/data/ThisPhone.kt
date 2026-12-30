package com.alexdyakin.lexicon.data

import android.content.Context
import android.os.Build
import androidx.core.content.edit
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import java.util.UUID
import javax.inject.Singleton

/** This phone among the devices the lights can sync to. Its [id] stays the same after a restart. */
data class ThisPhone(val id: String, val name: String)

@Module
@InstallIn(SingletonComponent::class)
object ThisPhoneModule {

    @Provides
    @Singleton
    fun thisPhone(@ApplicationContext context: Context): ThisPhone {
        val preferences = context.getSharedPreferences("this_phone", Context.MODE_PRIVATE)
        val id = preferences.getString("id", null)
            ?: "app-${UUID.randomUUID()}".also { preferences.edit { putString("id", it) } }
        return ThisPhone(id, Build.MODEL)
    }
}
