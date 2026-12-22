package com.alexdyakin.lexicon.media

import com.alexdyakin.lexicon.data.MediaFile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LastQueueStoreTest {

    private var disk: String? = null
    private fun store() = LastQueueStore(disk) { disk = it }

    private fun song(id: Int) = MediaFile(id = id, title = "Song $id", mediaType = "MUSIC")
    private val queue = listOf(song(1), song(2), song(3))

    @Test
    fun `a remembered queue comes back after the app restarts`() {
        store().remember(queue, index = 1, positionMs = 42_000, name = "Road trip")

        val saved = store().queue.value!!
        assertEquals(queue, saved.items)
        assertEquals(1, saved.index)
        assertEquals(42_000L, saved.positionMs)
        assertEquals("Road trip", saved.name)
        assertEquals(song(2), saved.current)
    }

    @Test
    fun `moving through the queue moves the saved spot`() {
        val store = store()
        store.remember(queue, index = 0, positionMs = 0, name = "")
        store.moveTo("3", positionMs = 5_000, shuffle = true)

        val saved = store().queue.value!!
        assertEquals(2, saved.index)
        assertEquals(5_000L, saved.positionMs)
        assertTrue(saved.shuffle)
    }

    @Test
    fun `a song from outside the queue changes nothing`() {
        val store = store()
        store.remember(queue, index = 0, positionMs = 0, name = "")
        store.moveTo("99", positionMs = 5_000, shuffle = false)
        store.moveTo(null, positionMs = 5_000, shuffle = false)

        assertEquals(0, store.queue.value!!.index)
        assertEquals(0L, store.queue.value!!.positionMs)
    }

    @Test
    fun `a queue that starts with a video is not remembered`() {
        val store = store()
        val video = MediaFile(id = 7, title = "Film", mediaType = "VIDEO")

        assertFalse(store.remember(listOf(video), index = 0, positionMs = 0, name = ""))
        assertNull(store.queue.value)
        assertNull(disk)
    }

    @Test
    fun `an empty queue or a start past its end is not remembered`() {
        val store = store()
        assertFalse(store.remember(emptyList(), index = 0, positionMs = 0, name = ""))
        assertFalse(store.remember(queue, index = 5, positionMs = 0, name = ""))
        assertNull(store.queue.value)
    }

    @Test
    fun `a damaged file reads as nothing remembered`() {
        disk = "{not json"
        assertNull(store().queue.value)
        disk = """{"items":[],"index":0}"""
        assertNull(store().queue.value)
    }

    @Test
    fun `clearing forgets the queue on disk too`() {
        val store = store()
        store.remember(queue, index = 0, positionMs = 0, name = "")
        store.clear()

        assertNull(store.queue.value)
        assertNull(disk)
        assertNull(store().queue.value)
    }
}
