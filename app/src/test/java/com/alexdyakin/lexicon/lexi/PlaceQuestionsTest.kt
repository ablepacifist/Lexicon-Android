package com.alexdyakin.lexicon.lexi

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaceQuestionsTest {

    private val city = "Chicago, Illinois"

    @Test
    fun `weather questions get the city`() {
        for (question in listOf(
            "what's the weather", "what's the weather like today", "What’s the weather tomorrow?", "will it rain tomorrow",
            "do i need an umbrella", "how hot is it outside", "what's the temperature", "is it going to be windy this weekend",
            "will it snow in the morning", "what's the forecast for friday", "how cold will it be tonight",
        )) assertTrue(question, needsPlace(question))
        assertEquals("what's the weather in Chicago, Illinois", withPlace("what's the weather", city))
        assertEquals("Will it rain tomorrow in Chicago, Illinois?", withPlace("Will it rain tomorrow?", city))
    }

    @Test
    fun `near me becomes near the city`() {
        assertTrue(needsPlace("find a pizza place near me"))
        assertTrue(needsPlace("are there any restaurants nearby"))
        assertEquals("find a pizza place near Chicago, Illinois", withPlace("find a pizza place near me", city))
        assertEquals("any restaurants near Chicago, Illinois?", withPlace("any restaurants nearby?", city))
        assertEquals("which park is closest to Chicago, Illinois", withPlace("which park is closest to me", city))
    }

    @Test
    fun `the city is not sent with anything else`() {
        for (question in listOf(
            "what's the weather in chicago", "what's the boston weather", "how's the weather in norway tomorrow",
            "what is the capital of norway", "what temperature do i cook chicken to", "how hot is it on the sun",
            "who sang purple rain", "near misses in history", "tell me a joke", "",
        )) assertFalse(question, needsPlace(question))
    }

    @Test
    fun `weather questions with no place are answered for the player's weather place`() {
        for (question in listOf("what's the weather", "will it snow tomorrow", "do I need an umbrella today", "how cold is it outside"))
            assertTrue(question, isLocalWeatherQuestion(question))
        for (question in listOf("what's the weather in chicago", "find a pizza place near me", "who sang purple rain", "tell me a joke"))
            assertFalse(question, isLocalWeatherQuestion(question))
    }
}
