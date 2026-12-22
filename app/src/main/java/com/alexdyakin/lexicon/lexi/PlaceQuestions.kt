package com.alexdyakin.lexicon.lexi

private val NEAR_ME = Regex(
    """\b(?:(near|around|close to|closest to|nearest to)\s+(?:me|here)|nearby|in (?:my|this) area)\b""",
    RegexOption.IGNORE_CASE,
)

private val ABOUT_WEATHER = Regex(
    """\b(?:weather|forecast|temperature|rain|raining|snow|snowing|umbrella|windy|humid|sunny|cloudy|""" +
        """(?:hot|cold|warm|chilly|freezing) (?:is it|will it be|outside|today|tonight|tomorrow))\b""",
    RegexOption.IGNORE_CASE,
)

/** Every word that a weather question has without naming a place. */
private val WEATHER_QUESTION_WORDS = (
    "a about an and any are be bring call can chance check coat cold could degrees do does for forecast from get give " +
        "going gonna have high hot how humid i i'll if in is it it's jacket jarvis hey like look looking low me more much my need next of " +
        "on outside please rain raining right see should show snow snowing sunny cloudy temperature tell that the there this " +
        "to umbrella up us warm was we wear weather what what's whats when will windy with you chilly freezing lexi " +
        "now today tonight tomorrow morning afternoon evening night noon midnight day days week weekend hour hours later " +
        "monday tuesday wednesday thursday friday saturday sunday o'clock am pm " +
        "one two three four five six seven eight nine ten eleven twelve"
    ).split(" ").toSet()

/**
 * Whether the answer depends on where the user is and the question doesn't say.
 *
 * A weather question with any word outside the list may name a place ("the Chicago weather"), so it is left alone. That
 * way the user's own place is never put in a question that is about another one.
 */
internal fun needsPlace(question: String): Boolean = NEAR_ME.containsMatchIn(question) || isLocalWeatherQuestion(question)

/**
 * A weather question that names no place, so it is about the player's own weather place: "will it snow tomorrow". The
 * same matching as Lexi's on the Pi.
 */
internal fun isLocalWeatherQuestion(question: String): Boolean {
    if (!ABOUT_WEATHER.containsMatchIn(question)) return false
    val words = question.lowercase().replace('’', '\'').split(Regex("[^a-z0-9']+")).filter { it.isNotEmpty() }
    return words.all { word -> word in WEATHER_QUESTION_WORDS || word.first().isDigit() }
}

/** Lexi's answers to weather questions, from Lexicon. */
interface SpokenWeatherSource {
    /** What to say, or null when the brain should answer instead: Lexicon can't be reached, or weather is off. */
    suspend fun spokenWeather(question: String): String?
}

/**
 * Puts [place] in the question: "what's the weather in Chicago, Illinois". It stays a question on purpose. A sentence of
 * its own, like "I am in Chicago", could be remembered by the brain as a fact about the user.
 */
internal fun withPlace(question: String, place: String): String {
    if (NEAR_ME.containsMatchIn(question)) {
        return NEAR_ME.replace(question) { match -> "${match.groupValues[1].ifEmpty { "near" }} $place" }
    }
    val end = question.trimEnd().trimEnd('?', '.', '!')
    return "$end in $place" + question.trimEnd().removePrefix(end)
}
