package com.alexdyakin.lexicon.media

import android.os.SystemClock
import com.alexdyakin.lexicon.data.LexiconIdentity
import com.alexdyakin.lexicon.data.LightPlayback
import com.alexdyakin.lexicon.data.Permissions
import com.alexdyakin.lexicon.data.ThisPhone
import com.alexdyakin.lexicon.data.TokenStore
import com.alexdyakin.lexicon.data.api.LightingApi
import com.alexdyakin.lexicon.data.attempt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.abs

/**
 * Tells Lexicon what this phone is playing, so the lights can sync to it, with the screen off too. Only for players who
 * may manage the lights; nobody else sends anything.
 */
@Singleton
class LightPlaybackReporter internal constructor(
    private val states: Flow<PlayerState>,
    private val api: LightingApi,
    private val identity: LexiconIdentity,
    private val phone: ThisPhone,
    private val signedInPlayer: () -> Int,
    private val clock: () -> Long,
    private val scope: CoroutineScope,
) {
    @Inject constructor(
        player: PlayerConnection, api: LightingApi, identity: LexiconIdentity, phone: ThisPhone, tokenStore: TokenStore,
    ) : this(
        player.state, api, identity, phone, { tokenStore.userId }, SystemClock::elapsedRealtime,
        CoroutineScope(SupervisorJob() + Dispatchers.IO),
    )

    private data class Moment(val mediaId: Int, val positionMs: Long, val playing: Boolean, val atMs: Long)

    private val unsent = Channel<Moment>(Channel.CONFLATED)
    private var last: Moment? = null
    private var checkedPlayer = 0
    private var mayManageLights = false

    fun start() {
        scope.launch { states.collect(::observe) }
        scope.launch { for (moment in unsent) send(moment) }
    }

    /** Lexicon counts on by itself, so it only hears about changes, jumps, and now and then that this phone is still here. */
    private fun observe(state: PlayerState) {
        val mediaId = state.mediaId?.toIntOrNull()?.takeUnless { state.isAudiobook }
        val previous = last
        val now = clock()
        val moment = when {
            mediaId != null && state.isPlaying -> Moment(mediaId, state.positionMs, true, now)
            previous?.playing == true -> previous.copy(playing = false, atMs = now)
            else -> return
        }
        val expectedPosition = previous?.let { it.positionMs + now - it.atMs } ?: 0
        val isNews = previous == null || previous.playing != moment.playing || previous.mediaId != moment.mediaId ||
            abs(moment.positionMs - expectedPosition) > JUMP_MS || now - previous.atMs >= REPORT_EVERY_MS
        if (isNews) {
            last = moment
            unsent.trySend(moment)
        }
    }

    private suspend fun send(moment: Moment) {
        if (!isAllowed()) return
        val waitedMs = if (moment.playing) clock() - moment.atMs else 0
        val seconds = (moment.positionMs + waitedMs) / 1_000.0
        // Playing goes on whether or not the lights heard about it
        attempt { api.reportPlayback(LightPlayback(phone.id, phone.name, moment.mediaId, seconds, moment.playing)) }
    }

    private suspend fun isAllowed(): Boolean {
        val player = signedInPlayer()
        if (player <= 0) return false
        if (player != checkedPlayer) {
            val permissions = attempt { identity.permissions() }.getOrNull() ?: return false
            mayManageLights = Permissions.MANAGE_LIGHTS in permissions
            checkedPlayer = player
        }
        return mayManageLights
    }

    private companion object {
        const val REPORT_EVERY_MS = 10_000L
        const val JUMP_MS = 750L
    }
}
