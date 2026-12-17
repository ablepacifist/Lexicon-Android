package com.alexdyakin.lexicon.lexi.timers

/** Carries out timer commands and words the answers. A port of Lexi's `timers/timer_handler.py`. */
class TimerHandler(private val store: TimerStore) {

    val hasTimers: Boolean get() = store.timers.value.isNotEmpty()

    /** Returns what to say. [justSilenced]: a timer was ringing until this was said. */
    fun handle(intent: TimerIntent, justSilenced: Boolean = false): String = when (intent) {
        is TimerIntent.Set -> set(intent)
        is TimerIntent.Cancel -> {
            val meant = if (intent.every) store.timers.value else store.find(intent.name, intent.seconds)
            when {
                meant.isEmpty() && justSilenced -> "Okay." // they meant the one that was ringing
                meant.isEmpty() -> noSuchTimer(intent.name, intent.seconds)
                meant.size > 1 && !intent.every ->
                    "You have ${labels(meant, articles = true)}. Say which one, or say cancel all timers."
                else -> {
                    store.remove(meant)
                    "Okay, I cancelled your ${labels(meant)}."
                }
            }
        }
        is TimerIntent.Remaining -> {
            val meant = store.find(intent.name)
            if (meant.isEmpty()) noSuchTimer(intent.name, null)
            else joinSpoken(meant.map { "${speakDuration(store.secondsLeft(it))} left on your ${it.label}" }) + "."
        }
    }

    private fun set(intent: TimerIntent.Set): String {
        val seconds = intent.seconds ?: return "For how long? Say, for example, set a timer for 10 minutes."
        if (seconds > MAX_SECONDS) return "Sorry, a timer can't be longer than 24 hours."
        store.add(seconds, intent.name)
        return "${intent.name} timer".trim().replaceFirstChar(Char::uppercase) + " set for ${speakDuration(seconds)}."
    }

    private fun noSuchTimer(name: String, seconds: Int?): String {
        if (!hasTimers) return "You don't have any timers."
        val wanted = name.ifEmpty { speakDuration(seconds ?: 0) }
        return "I don't have a timer for $wanted. You have ${labels(store.timers.value, articles = true)}."
    }

    private companion object {
        const val MAX_SECONDS = 24 * 3600
        val STARTS_WITH_VOWEL = Regex("""^(?:[aeiou]|(?:8\d?|11|18)\b)""")

        fun labels(timers: List<Timer>, articles: Boolean = false) = joinSpoken(
            timers.map { timer ->
                when {
                    !articles -> timer.label
                    STARTS_WITH_VOWEL.containsMatchIn(timer.label) -> "an ${timer.label}"
                    else -> "a ${timer.label}"
                }
            },
        )
    }
}

/** What the notification and the screen say about timers that are ringing. */
internal fun describeFinished(timers: List<Timer>, nowMillis: Long): String {
    val labels = joinSpoken(timers.map { it.label }).replaceFirstChar(Char::uppercase)
    val lateSeconds = -(timers.maxOfOrNull { it.secondsLeft(nowMillis) } ?: 0)
    // Only timers that ended while the phone was off are this late when they start to ring.
    return if (lateSeconds > 60) "$labels finished ${speakDuration(lateSeconds)} ago"
    else "$labels ${if (timers.size == 1) "is" else "are"} done"
}
