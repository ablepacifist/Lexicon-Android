package com.alexdyakin.lexicon.lexi.timers

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlin.math.roundToInt

/** [endsAtMillis] is wall-clock time, which still means the same after the phone restarts. */
@Serializable
data class Timer(val endsAtMillis: Long, val seconds: Int, val name: String = "") {
    /** "pasta timer" or "10 minute timer". */
    val label: String
        get() = name.ifEmpty { speakDuration(seconds).replace(Regex("(hour|minute|second)s"), "$1") } + " timer"

    fun secondsLeft(nowMillis: Long): Int = ((endsAtMillis - nowMillis) / 1000.0).roundToInt()
}

/**
 * The running timers. They are kept on disk, and Android is told when the next one ends, so a timer rings even if the app
 * was closed or the phone restarted in the meantime.
 *
 * @param scheduleAlarm asks Android to wake the app at this time; null when there is nothing to wake it for.
 */
class TimerStore(
    saved: String?,
    private val save: (String) -> Unit,
    private val scheduleAlarm: (Long?) -> Unit,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val _timers = MutableStateFlow(decode(saved))

    /** The soonest one first. */
    val timers: StateFlow<List<Timer>> = _timers.asStateFlow()

    init {
        // Android forgets its alarms when the phone restarts. One for a time that has passed goes off at once.
        if (timers.value.isNotEmpty()) scheduleAlarm(timers.value.first().endsAtMillis)
    }

    @Synchronized
    fun add(seconds: Int, name: String = "") = keep(timers.value + Timer(now() + seconds * 1000L, seconds, name))

    @Synchronized
    fun remove(unwanted: List<Timer>) = keep(timers.value - unwanted.toSet())

    /** The timers meant by this name or length; all of them without either. */
    fun find(name: String = "", seconds: Int? = null): List<Timer> = when {
        name.isNotEmpty() -> timers.value.filter { it.name == name }
            .ifEmpty { timers.value.filter { soundsLike(it.name, name) } }
        seconds != null -> timers.value.filter { it.seconds == seconds }
        else -> timers.value
    }

    fun secondsLeft(timer: Timer): Int = timer.secondsLeft(now())

    /** The timers that have ended. Each is returned once. */
    @Synchronized
    fun takeDue(): List<Timer> {
        val due = timers.value.filter { it.endsAtMillis <= now() }
        remove(due)
        return due.filter { now() - it.endsAtMillis <= FORGET_AFTER_MILLIS }
    }

    private fun keep(timers: List<Timer>) {
        _timers.value = timers.sortedBy { it.endsAtMillis }
        save(Json.encodeToString(_timers.value))
        scheduleAlarm(_timers.value.firstOrNull()?.endsAtMillis)
    }

    private companion object {
        /** A timer that ended longer ago than this, while the phone was off, no longer matters. */
        const val FORGET_AFTER_MILLIS = 3_600_000L

        fun decode(saved: String?): List<Timer> =
            if (saved == null) emptyList()
            else runCatching { Json.decodeFromString<List<Timer>>(saved) }.getOrDefault(emptyList()).sortedBy { it.endsAtMillis }
    }
}

/** Whether one name may be the other, heard slightly wrong: "pastor" or "past a" for "pasta". */
internal fun soundsLike(name: String, heard: String): Boolean {
    val first = name.replace(" ", "")
    val second = heard.replace(" ", "")
    return first.isNotEmpty() && editDistance(first, second) <= maxOf(first.length, second.length) / 3
}

private fun editDistance(first: String, second: String): Int {
    var previous = IntArray(second.length + 1) { it }
    for (row in 1..first.length) {
        val current = IntArray(second.length + 1)
        current[0] = row
        for (column in 1..second.length) {
            val replaced = previous[column - 1] + if (first[row - 1] == second[column - 1]) 0 else 1
            current[column] = minOf(replaced, previous[column] + 1, current[column - 1] + 1)
        }
        previous = current
    }
    return previous[second.length]
}
