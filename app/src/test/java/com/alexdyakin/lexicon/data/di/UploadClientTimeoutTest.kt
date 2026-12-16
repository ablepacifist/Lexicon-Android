package com.alexdyakin.lexicon.data.di

import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.TimeUnit

/**
 * The server answers an upload only once the file is stored, and a link only after yt-dlp
 * has downloaded it. On the base client's 30 s read timeout, a link that saved fine came
 * back as an error.
 */
class UploadClientTimeoutTest {

    private val base = OkHttpClient.Builder().readTimeout(30, TimeUnit.SECONDS).build()

    @Test
    fun uploadsWaitLongerThanTheServersFiveMinuteDownloadLimit() {
        val upload = NetworkModule.uploadOkHttp(base)
        assertTrue(upload.readTimeoutMillis > TimeUnit.MINUTES.toMillis(5))
        assertEquals(0, upload.writeTimeoutMillis)
        assertEquals(0, upload.callTimeoutMillis)
    }
}
