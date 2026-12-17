package com.alexdyakin.lexicon.lexi.timers

/**
 * What people say about timers. Anything that doesn't clearly match is left for the brain.
 *
 * A port of Lexi's `timers/timer_intents.py`, plus what the phone's speech recogniser makes of the same words: it writes
 * "top" for "stop", "sort of" for "start a" and "or left" for "are left".
 */
sealed interface TimerIntent {
    /** [seconds] is null if no length was said. */
    data class Set(val seconds: Int?, val name: String = "") : TimerIntent
    /** [seconds] is the length of the timer that is meant, as in "cancel the 10 minute timer". */
    data class Cancel(val name: String = "", val seconds: Int? = null, val every: Boolean = false) : TimerIntent
    data class Remaining(val name: String = "") : TimerIntent
}

// Groups are numbered, not named: named ones crash before Android 8.

private val LEAD = Regex("""^(?:hey\s+\w+\s+)?(?:(?:just|okay|ok|yeah|yes|please|can you|could you|would you|hey)\s+)*""")
private val POLITE_END = Regex("""\s+(?:please|thanks|thank you)$""")
private val FOR_HEARD_AS_FOUR = Regex("""\btimer four(?=\s+$NUMBER_PATTERN\s)""")

/** Stands for the length of time, once it has been read. */
private const val LENGTH = "<d>"
private const val ARTICLES = """(?:(?:an?|the|my|our|another|new|one)\s+)*"""
private const val NAME = """([a-z][a-z']*(?:\s+[a-z][a-z']*){0,2}?)"""
private const val SET = """(?:(?:set|said|sit|start|make|create|add|begin|give me)(?:\s+(?:me|us|up))?|sort of)\s+"""
private const val CALLED = """(?:\s+(?:called|named|for)\s+$ARTICLES$NAME)?"""

private val SET_PATTERNS = listOf(
    // "set a pasta timer for 8 minutes", "timer called pasta for 8 minutes"
    """$SET$ARTICLES(?:$NAME\s+)?timer$CALLED(?:\s+(?:for|of|to|at))?\s+$LENGTH""",
    // "set a timer for 8 minutes for the pasta"
    """(?:$SET)?${ARTICLES}timer(?:\s+(?:for|of|to|at))?\s+$LENGTH$CALLED""",
    // "set an 8 minute pasta timer", "8 minute timer for the pasta"
    """(?:$SET)?$ARTICLES$LENGTH\s+(?:$NAME\s+)?timer$CALLED""",
).map(::Regex)
private val SET_WITHOUT_LENGTH = Regex("""$SET$ARTICLES(?:$NAME\s+)?timer""")

// Groups: 1 every, 2 length, 3 name, 4 the noun, 5 length after it, 6 name after it
private val CANCEL = Regex(
    """(?:cancel|stop|delete|remove|clear|end|turn off|kill|silence|dismiss)\s+((?:all|every)\s+(?:of\s+)?)?""" +
        """$ARTICLES(?:($LENGTH)\s+)?(?:$NAME\s+)?(timers?)(?:\s+for\s+$ARTICLES(?:($LENGTH)|$NAME))?""",
)
private val TIMER = Regex("""\btimers?\b""")
private val QUESTION = Regex(
    """^(?:how long|how much|how many|what|when|which|check|do i have|is there|are there|any|time left)\b""",
)
private val ABOUT_TIME_LEFT = Regex(
    """\b(?:left|remaining|longer|to go|running|status|check|going|done|finish(?:ed)?|go off|have)\b""",
)
private val NAMED_TIMER = Regex("""\b(?:the|my|our)\s+$NAME\s+timer\b""")
private val TIME_LEFT_WITHOUT_TIMER = Regex(
    """how (?:long|much time|much longer|many minutes)(?:\s+(?:is|are|or|do i have|does it have|until))*""" +
        """(?:\s+(?:left|remaining|to go))?(?:\s+(?:on|for)\s+$ARTICLES$NAME)?""",
)
private val SILENCE = Regex(
    """(?:stop|stopped|top|pause|cancel|dismiss|silence|quiet|be quiet|enough|that's enough|shut up|off|""" +
        """turn (?:it|that) off|i heard you|got it|thanks|thank you)""" +
        """(?:\s+(?:it|that|the\s+(?:timer|alarm|ringing|noise)|timer|now))?""",
)

/** [hasTimers] lets "how long is left" through, which is about a timer only when there is one. */
fun matchTimerIntent(text: String, hasTimers: Boolean): TimerIntent? {
    val said = normalize(text)
    val lengths = DURATION.findAll(said).toList()
    if (lengths.size <= 1) {
        val length = lengths.firstOrNull()
        val seconds = length?.let { parseDuration(it.value) }
        val marked = if (length == null) said else said.replaceRange(length.range, LENGTH)
        if (seconds != null && seconds > 0) {
            SET_PATTERNS.firstNotNullOfOrNull { it.matchEntire(marked) }?.let { match ->
                return TimerIntent.Set(seconds, match.groupValues.drop(1).firstOrNull { it.isNotEmpty() }.orEmpty())
            }
        }
        CANCEL.matchEntire(marked)?.let { match ->
            val (every, lengthBefore, nameBefore, noun, lengthAfter, nameAfter) = match.destructured
            val meant = if ((lengthBefore + lengthAfter).isEmpty()) null else seconds
            return TimerIntent.Cancel(
                name = nameBefore.ifEmpty { nameAfter },
                seconds = meant,
                every = every.isNotEmpty() || (noun == "timers" && meant == null),
            )
        }
        SET_WITHOUT_LENGTH.matchEntire(marked)?.let { return TimerIntent.Set(null, it.groupValues[1]) }
    }
    if (!ABOUT_TIME_LEFT.containsMatchIn(said)) return null
    if (QUESTION.containsMatchIn(said) && TIMER.containsMatchIn(said)) {
        return TimerIntent.Remaining(NAMED_TIMER.find(said)?.groupValues?.get(1).orEmpty())
    }
    if (!hasTimers) return null
    return TIME_LEFT_WITHOUT_TIMER.matchEntire(said)?.let { TimerIntent.Remaining(it.groupValues[1]) }
}

/** Whether this means nothing but "stop ringing". Only for use while a timer rings. */
fun isSilenceRequest(text: String): Boolean = SILENCE.matches(normalize(text))

private fun normalize(text: String): String = text.lowercase().replace('’', '\'')
    .replace(Regex("""(?<!\d)\.|\.(?!\d)|[^a-z0-9.' ]"""), " ")
    .trim().replace(Regex("""\s+"""), " ")
    .replace(LEAD, "")
    .replace(POLITE_END, "")
    .replace(FOR_HEARD_AS_FOUR, "timer for")
