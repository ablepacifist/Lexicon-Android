package com.alexdyakin.lexicon.lexi.timers

import kotlin.math.max
import kotlin.math.roundToInt

/** Spoken lengths of time: "an hour and a half" to seconds and back. A port of Lexi's `timers/durations.py`. */

private val ONES: Map<String, Int> = (
    "zero one two three four five six seven eight nine ten eleven twelve thirteen fourteen fifteen sixteen seventeen " +
        "eighteen nineteen"
    ).split(" ").withIndex().associate { (number, word) -> word to number }
private val TENS: Map<String, Int> = "twenty thirty forty fifty sixty seventy eighty ninety"
    .split(" ").withIndex().associate { (index, word) -> word to (index + 2) * 10 }

private val WORD = (TENS.keys + ONES.keys.sortedByDescending { it.length } + "hundred").joinToString("|", "(?:", ")")
internal val NUMBER_PATTERN = """(?:\d+(?:\.\d+)?|$WORD(?:\s+(?:and\s+)?$WORD)*)"""

/** One part, like "20 minutes" or "half an hour". [group] opens the groups that [parseDuration] reads. */
private fun part(group: String): String {
    val unit = """(?:hours?|hrs?|minutes?|mins?|seconds?|secs?)\b"""
    val fraction = """${group}half|(?:a\s+)?quarter(?:\s+of)?)\s+an?\s+${group}hour|minute)\b"""
    val amount = """(?:$group$NUMBER_PATTERN)|an?)$group\s+and\s+a\s+half)?\s*$group$unit)$group\s+and\s+a\s+half\b)?"""
    return "(?:$fraction|$amount)"
}

private val PART = Regex(part("("))
internal val DURATION = Regex(part("(?:").let { """\b$it(?:\s+(?:and\s+)?$it)*""" })

/** The seconds in text that [DURATION] found. */
internal fun parseDuration(text: String): Int = PART.findAll(text).sumOf { match ->
    val (fraction, fractionUnit, number, halfBefore, unit, halfAfter) = match.destructured
    if (fraction.isNotEmpty()) {
        (if (fraction == "half") 0.5 else 0.25) * secondsPer(fractionUnit)
    } else {
        val amount = if (number.isEmpty()) 1.0 else toNumber(number)
        val half = if (halfBefore.isNotEmpty() || halfAfter.isNotEmpty()) 0.5 else 0.0
        (amount + half) * secondsPer(unit)
    }
}.roundToInt()

private fun secondsPer(unit: String) = when (unit.first()) {
    'h' -> 3600
    'm' -> 60
    else -> 1
}

private fun toNumber(text: String): Double {
    if (text.first().isDigit()) return text.toDouble()
    return text.split(Regex("""\s+""")).fold(0) { total, word ->
        if (word == "hundred") max(total, 1) * 100 else total + (ONES[word] ?: TENS[word] ?: 0)
    }.toDouble()
}

/** "1 hour and 20 minutes". Leaves out seconds from 10 minutes up: nobody needs them, and they take long to say. */
internal fun speakDuration(seconds: Int): String {
    var rest = max(1, seconds)
    if (rest >= 600) rest = (rest / 60.0).roundToInt() * 60
    val parts = listOf(3600 to "hour", 60 to "minute", 1 to "second").mapNotNull { (size, unit) ->
        val amount = rest / size
        rest %= size
        if (amount == 0) null else "$amount $unit${if (amount == 1) "" else "s"}"
    }
    return joinSpoken(parts)
}

internal fun joinSpoken(parts: List<String>): String =
    if (parts.size < 2) parts.joinToString() else "${parts.dropLast(1).joinToString()} and ${parts.last()}"
