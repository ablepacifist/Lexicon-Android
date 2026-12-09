package com.alexdyakin.lexicon.ui.profile

import org.junit.Assert.assertEquals
import org.junit.Test

class FormatBytesTest {
    @Test
    fun `storage reads the way people say it`() {
        assertEquals("0 MB", formatBytes(0))
        assertEquals("4 MB", formatBytes(4L * 1024 * 1024))
        assertEquals("1.5 MB", formatBytes(1536L * 1024))
        assertEquals("250 GB", formatBytes(250L * 1024 * 1024 * 1024))
    }
}
