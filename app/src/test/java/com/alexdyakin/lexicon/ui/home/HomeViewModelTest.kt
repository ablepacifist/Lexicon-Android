package com.alexdyakin.lexicon.ui.home

import com.alexdyakin.lexicon.data.LexiconIdentity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import java.io.IOException

@OptIn(ExperimentalCoroutinesApi::class)
class HomeViewModelTest {
    private var permissions: List<String>? = null

    private val viewModel by lazy {
        HomeViewModel(object : LexiconIdentity {
            override suspend fun permissions() = permissions ?: throw IOException("offline")
            override suspend fun mintSsoToken() = ""
        })
    }

    @Before
    fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun tearDown() = Dispatchers.resetMain()

    private fun tileShownWith(answer: List<String>?): Boolean {
        permissions = answer
        viewModel.checkPermissions()
        return viewModel.canManageLights.value
    }

    @Test
    fun `the lights tile is only for players who may manage the lights`() {
        assertEquals(false, tileShownWith(null))
        assertEquals(false, tileShownWith(listOf("VIEW_MEDIA")))
        assertEquals(true, tileShownWith(listOf("MANAGE_LIGHTS")))
        assertEquals("a dropped connection takes nothing away", true, tileShownWith(null))
        assertEquals(false, tileShownWith(emptyList()))
    }
}
