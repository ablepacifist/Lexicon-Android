package com.alexdyakin.lexicon.lexi

import com.alexdyakin.lexicon.lexi.timers.Timer
import com.alexdyakin.lexicon.lexi.timers.TimerHandler
import com.alexdyakin.lexicon.lexi.timers.TimerIntent
import com.alexdyakin.lexicon.lexi.timers.TimerStore
import com.alexdyakin.lexicon.lexi.timers.describeFinished
import com.alexdyakin.lexicon.lexi.timers.isSilenceRequest
import com.alexdyakin.lexicon.lexi.timers.makeChime
import com.alexdyakin.lexicon.lexi.timers.matchTimerIntent
import com.alexdyakin.lexicon.lexi.timers.soundsLike
import com.alexdyakin.lexicon.lexi.timers.speakDuration
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The same cases as Lexi's `tests/test_timers.py`, plus what the phone's recogniser (Vosk) was seen to write. */
class TimersTest {

    // ── what people say ─────────────────────────────────────────────────────────────

    private fun assertSets(said: String, seconds: Int, name: String = "") =
        assertEquals(said, TimerIntent.Set(seconds, name), matchTimerIntent(said, false))

    @Test
    fun `setting a timer`() {
        assertSets("Set a timer for 10 minutes.", 600)
        assertSets("set a ten minute timer", 600)
        assertSets("hey jarvis set a timer for ninety seconds please", 90)
        assertSets("a timer for five minutes", 300)
        assertSets("ten minute timer", 600)
        assertSets("set a timer for twenty five minutes", 1500)
        assertSets("set a timer for one hundred and twenty seconds", 120)
        assertSets("set a timer for 2.5 minutes", 150)
        assertSets("set a timer for half an hour", 1800)
        assertSets("set a timer for a quarter of an hour", 900)
        assertSets("set a timer for an hour and a half", 5400)
        assertSets("set a timer for one and a half hours", 5400)
        assertSets("timer for one hour and twenty minutes", 4800)
        assertSets("set a pasta timer for eight minutes", 480, "pasta")
        assertSets("set an eight minute timer for the pasta", 480, "pasta")
        assertSets("set a timer for the chicken for twenty minutes", 1200, "chicken")
        assertSets("set a timer for five minutes for the chicken wings", 300, "chicken wings")
        assertSets("set a timer called eggs for six minutes", 360, "eggs")
    }

    @Test
    fun `what the recogniser makes of it`() {
        assertSets("said a laundry timer for forty five minutes", 2700, "laundry")
        assertSets("sort of fifteen minute timer", 900)
        assertSets("set a timer four ten minutes", 600)
        assertSets("set a timer for four minutes", 240)
        assertEquals(TimerIntent.Remaining(), matchTimerIntent("how many minutes or left", true))
        assertEquals(true, (matchTimerIntent("cancel old timers", true) as TimerIntent.Cancel).every)
        assertTrue(isSilenceRequest("top"))
    }

    @Test
    fun `cancelling and asking`() {
        assertEquals(TimerIntent.Set(null), matchTimerIntent("set a timer", true))
        assertEquals(TimerIntent.Cancel(), matchTimerIntent("cancel the timer", true))
        assertEquals(TimerIntent.Cancel("pasta"), matchTimerIntent("stop the pasta timer", true))
        assertEquals(TimerIntent.Cancel("pasta"), matchTimerIntent("cancel the timer for the pasta", true))
        assertEquals(TimerIntent.Cancel(seconds = 600), matchTimerIntent("cancel the ten minute timer", true))
        assertEquals(TimerIntent.Cancel(every = true), matchTimerIntent("cancel all of my timers", true))
        assertEquals(TimerIntent.Cancel(every = true), matchTimerIntent("cancel my timers", true))
        assertEquals(TimerIntent.Remaining(), matchTimerIntent("How much time is left on my timer?", true))
        assertEquals(TimerIntent.Remaining("pasta"), matchTimerIntent("how long is left on the pasta timer", true))
        assertEquals(TimerIntent.Remaining("pasta"), matchTimerIntent("how long is left on the pasta", true))
        assertEquals(TimerIntent.Remaining(), matchTimerIntent("what timers are running", true))
        assertNull(matchTimerIntent("how long is left", false))
    }

    @Test
    fun `everything else is left alone`() {
        for (said in listOf(
            "what is the best timer for ten minutes", "how does an egg timer work", "what is a timer", "stop the music",
            "stop", "how long is a football game", "how long", "set the lights to blue", "i have ten minutes left",
            "play timer", "",
        )) assertNull(said, matchTimerIntent(said, true))
        for (said in listOf("play jazz", "stop the music", "cancel all timers", "")) assertFalse(said, isSilenceRequest(said))
        for (said in listOf("Stop.", "okay stop", "thank you", "stop the timer", "turn it off"))
            assertTrue(said, isSilenceRequest(said))
    }

    @Test
    fun `speaking durations`() {
        assertEquals("1 second", speakDuration(0))
        assertEquals("1 minute and 30 seconds", speakDuration(90))
        assertEquals("9 minutes and 59 seconds", speakDuration(599))
        assertEquals("10 minutes", speakDuration(610))
        assertEquals("1 hour and 20 minutes", speakDuration(4810))
        assertEquals("2 hours", speakDuration(7170))
    }

    @Test
    fun `a name heard slightly wrong`() {
        assertTrue(soundsLike("pasta", "past a"))
        assertTrue(soundsLike("pastor", "pasta"))
        assertTrue(soundsLike("egg", "eggs"))
        assertFalse(soundsLike("pasta", "eggs"))
        assertFalse(soundsLike("rice", "ribs"))
        assertFalse(soundsLike("", "eggs"))
    }

    // ── keeping them ────────────────────────────────────────────────────────────────

    private var now = 1_000_000L
    private var saved: String? = null
    private var alarmAt: Long? = null

    private fun openStore() = TimerStore(saved, { saved = it }, { alarmAt = it }, { now })

    private fun passSeconds(seconds: Int) {
        now += seconds * 1000L
    }

    @Test
    fun `the alarm is always for the next timer`() {
        val store = openStore()
        assertNull(alarmAt)
        store.add(600, "pasta")
        store.add(60)
        assertEquals(now + 60_000, alarmAt)
        passSeconds(60)
        assertEquals(listOf("1 minute timer"), store.takeDue().map { it.label })
        assertEquals(1_000_000L + 600_000, alarmAt)
        store.remove(store.timers.value)
        assertNull(alarmAt)
    }

    @Test
    fun `timers and their alarm survive a restart`() {
        openStore().add(600, "pasta")
        alarmAt = null // Android forgets it
        assertEquals(listOf("pasta timer"), openStore().timers.value.map { it.label })
        assertEquals(now + 600_000, alarmAt)
    }

    @Test
    fun `a timer that ended long ago is dropped, and an early alarm is asked for again`() {
        val store = openStore()
        store.add(60)
        passSeconds(59)
        alarmAt = null
        assertTrue(store.takeDue().isEmpty())
        assertEquals(now + 1000, alarmAt)
        passSeconds(2 * 3600)
        assertTrue(store.takeDue().isEmpty())
        assertTrue(store.timers.value.isEmpty())
    }

    @Test
    fun `damaged data does not stop the app`() {
        for (damaged in listOf("", "not json", "[{\"wrong\":1}]", "5")) {
            saved = damaged
            assertTrue(openStore().timers.value.isEmpty())
        }
    }

    // ── the answers ─────────────────────────────────────────────────────────────────

    @Test
    fun `a conversation about timers`() {
        val timers = TimerHandler(openStore())
        fun say(said: String, justSilenced: Boolean = false) =
            timers.handle(matchTimerIntent(said, timers.hasTimers)!!, justSilenced)

        assertEquals("You don't have any timers.", say("cancel the timer"))
        assertEquals("You don't have any timers.", say("cancel all timers"))
        assertEquals("Okay.", say("cancel the pasta timer", justSilenced = true))
        assertTrue(say("set a timer").startsWith("For how long?"))
        assertEquals("Sorry, a timer can't be longer than 24 hours.", say("set a timer for twenty five hours"))
        assertEquals("Timer set for 8 minutes.", say("set a timer for eight minutes"))
        assertEquals("Pastor timer set for 10 minutes.", say("set a pastor timer for ten minutes"))
        passSeconds(120)
        assertEquals(
            "6 minutes left on your 8 minute timer and 8 minutes left on your pastor timer.",
            say("how long is left"),
        )
        assertEquals(
            "You have an 8 minute timer and a pastor timer. Say which one, or say cancel all timers.",
            say("cancel the timer"),
        )
        assertEquals(
            "I don't have a timer for egg. You have an 8 minute timer and a pastor timer.",
            say("cancel the egg timer"),
        )
        assertEquals("Okay, I cancelled your pastor timer.", say("cancel the past a timer"))
        assertEquals("Okay, I cancelled your 8 minute timer.", say("cancel old timers"))
        assertNull(alarmAt)
    }

    @Test
    fun `what the notification says`() {
        val pasta = Timer(now, 480, "pasta")
        assertEquals("Pasta timer is done", describeFinished(listOf(pasta), now + 500))
        assertEquals("Pasta timer and 1 minute timer are done", describeFinished(listOf(pasta, Timer(now, 60)), now))
        assertEquals("Pasta timer finished 12 minutes ago", describeFinished(listOf(pasta), now + 12 * 60_000))
        val justEnded = Timer(now + 12 * 60_000, 60, "egg")
        assertEquals("Pasta timer and egg timer are done", describeFinished(listOf(pasta, justEnded), now + 12 * 60_000))
    }

    @Test
    fun `the chime is loud enough and ends in a pause`() {
        val chime = makeChime()
        assertTrue(chime.maxOrNull()!! > 20_000)
        assertTrue(chime.takeLast(16_000 * 2).all { it == 0.toShort() })
    }
}
