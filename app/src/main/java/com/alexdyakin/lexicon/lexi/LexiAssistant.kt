package com.alexdyakin.lexicon.lexi

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.util.Log
import androidx.core.content.ContextCompat
import com.alexdyakin.lexicon.lexi.timers.TimerHandler
import com.alexdyakin.lexicon.lexi.timers.TimerRinger
import com.alexdyakin.lexicon.lexi.timers.TimerStore
import com.alexdyakin.lexicon.lexi.timers.isSilenceRequest
import com.alexdyakin.lexicon.lexi.timers.matchTimerIntent
import com.alexdyakin.lexicon.voice.VoiceSession
import com.alexdyakin.lexicon.voice.VoiceState
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Call
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import javax.inject.Inject
import javax.inject.Singleton

/** What Lexi is doing, for the screen and the notification. */
sealed interface LexiState {
    data object Off : LexiState
    data class Starting(val detail: String) : LexiState
    /** Waiting for the wake word. */
    data object Listening : LexiState
    /** Recording the question. */
    data object Capturing : LexiState
    data class Thinking(val heard: String) : LexiState
    data class Speaking(val heard: String) : LexiState
    /** The microphone is lent to a Mumble voice call. */
    data object PausedForCall : LexiState
    data class Failed(val reason: String) : LexiState
}

/** One exchange, kept in memory for the screen. Never written to disk. */
data class LexiTurn(val heard: String, val reply: String, val failed: Boolean, val atMillis: Long)

/**
 * The hands-free loop: wake word, question, answer, spoken reply. The phone counterpart of
 * `pipeline.py` on the Pi, with the same shape and the same rules:
 *
 *  - **One microphone handle.** A single [AudioRecord] feeds both the wake word and the
 *    question, and is never opened twice, the rule that bit the Pi's USB microphone.
 *  - **It never listens to itself.** While thinking or speaking, audio is read and thrown
 *    away rather than scored, so Lexi's own answer cannot wake it. That is also why the
 *    capture source is `VOICE_RECOGNITION` rather than `VOICE_COMMUNICATION`: the
 *    call-tuned source adds gain and noise processing the wake-word model was not trained
 *    on. Music the phone itself plays is another matter: it reaches the microphone far
 *    louder than a voice across the room, so an echo canceller takes it out where the
 *    phone has one.
 *  - **Only text leaves the phone.** Audio stays in this process; the transcript goes to
 *    the brain.
 *  - **The wake word is forgotten after every turn**, so the end of a question cannot
 *    immediately trigger another.
 *
 * Owned by [LexiService], which keeps the process allowed to use the microphone.
 */
@Singleton
class LexiAssistant @Inject constructor(
    @ApplicationContext private val context: Context,
    private val settingsStore: LexiSettingsStore,
    private val brain: BrainClient,
    private val speechModels: SpeechModelInstaller,
    private val media: LexiMedia,
    private val voiceCall: VoiceSession,
    private val places: PlaceFinder,
    private val ringer: TimerRinger,
    timerStore: TimerStore,
    private val weather: SpokenWeatherSource,
) {
    private val timers = TimerHandler(timerStore)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var session: Job? = null

    private val _state = MutableStateFlow<LexiState>(LexiState.Off)
    val state: StateFlow<LexiState> = _state.asStateFlow()

    /** The latest wake-word score while listening, for tuning sensitivity by eye. */
    private val _wakeScore = MutableStateFlow(0f)
    val wakeScore: StateFlow<Float> = _wakeScore.asStateFlow()

    /** False while Lexi runs on a phone with no text-to-speech app, so its answers are only shown, not spoken. */
    private val _canSpeak = MutableStateFlow(true)
    val canSpeak: StateFlow<Boolean> = _canSpeak.asStateFlow()

    private val _turns = MutableStateFlow<List<LexiTurn>>(emptyList())
    val turns: StateFlow<List<LexiTurn>> = _turns.asStateFlow()

    private enum class Phase { WAKE, QUESTION, BUSY }

    /** Who owns the microphone's audio right now. Moved only by compare-and-set. */
    private val phase = AtomicReference(Phase.WAKE)
    private val askRequested = AtomicBoolean(false)
    private val cancelRequested = AtomicBoolean(false)
    private val wakeResetRequested = AtomicBoolean(false)

    /** Where turns run while listening; null when not listening. */
    @Volatile private var turnScope: CoroutineScope? = null
    @Volatile private var turnJob: Job? = null

    /** The conversation continues across turns, as on the Pi, until Lexi is switched off. */
    @Volatile private var chatId: String? = null

    fun start() {
        if (session?.isActive == true) return
        chatId = null
        // Set before launching, so an observer never sees a stale Off or Failed from the
        // previous session and concludes this one has already ended.
        _state.value = LexiState.Starting("Starting…")
        session = scope.launch { runSession() }
    }

    fun stop() {
        session?.cancel()
        session = null
        _state.value = LexiState.Off
        _wakeScore.value = 0f
    }

    /** Skip the wake word and listen for a question now. */
    fun askNow() {
        if (phase.get() == Phase.WAKE) askRequested.set(true)
    }

    /** Ask by typing: the same turn, minus the microphone. */
    fun askText(text: String) {
        val turns = turnScope ?: return
        val loaded = engines ?: return
        if (text.isBlank() || !phase.compareAndSet(Phase.WAKE, Phase.BUSY)) return
        loaded.focus.acquire()
        turnJob = turns.launch { runTurn(text.trim(), loaded) }
    }

    /** Abandon the question or answer in progress and go back to waiting for the wake word. */
    fun cancelTurn() {
        cancelRequested.set(true)
        turnJob?.cancel()
    }

    // ── session ──────────────────────────────────────────────────────────────────────

    @Volatile private var engines: Engines? = null

    private class Engines(
        val models: OnnxWakeWordModels,
        val transcriber: Transcriber,
        val speaker: Speaker,
        val cues: Cues,
        val focus: TurnFocus,
    ) : AutoCloseable {
        val wake = WakeWordDetector(models)

        override fun close() {
            speaker.close()
            cues.close()
            transcriber.close()
            models.close()
        }
    }

    private suspend fun runSession() {
        if (settingsStore.agentToken() == null) {
            return fail("Add the brain's agent token below first.")
        }
        if (!hasMicPermission()) {
            return fail("Lexi needs the microphone permission.")
        }

        val loaded = try {
            loadEngines()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Could not load engines", e)
            return fail(e.message ?: "Lexi's models could not be loaded.")
        }
        engines = loaded

        try {
            // A Mumble call needs the microphone too. Lexi steps aside for the call's
            // duration and picks up again when it ends, rather than both fighting over it.
            voiceCall.state
                .map { it is VoiceState.Connecting || it is VoiceState.Active }
                .distinctUntilChanged()
                .collectLatest { inCall ->
                    if (inCall) {
                        _state.value = LexiState.PausedForCall
                        awaitCancellation()
                    } else {
                        listen(loaded)
                    }
                }
        } catch (e: MicrophoneLost) {
            fail(e.message!!)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            // Same reason as in runTurn, one level up: whatever happens, report it on the
            // screen rather than letting it reach the uncaught-exception handler.
            Log.w(TAG, "listening session failed", e)
            fail(e.message ?: "Lexi stopped unexpectedly.")
        } finally {
            engines = null
            withContext(NonCancellable) { loaded.close() }
        }
    }

    private suspend fun loadEngines(): Engines {
        // First switch-on fetches the speech model; afterwards this is a no-op.
        val modelDir = speechModels.ensureInstalled { fraction ->
            _state.value = LexiState.Starting(
                if (fraction == null) "Downloading the speech model…"
                else "Downloading the speech model… ${(fraction * 100).toInt()}%",
            )
        }
        _state.value = LexiState.Starting("Preparing speech recognition…")
        val transcriber = Transcriber.load(modelDir)
        try {
            _state.value = LexiState.Starting("Loading the wake word…")
            val models = withContext(Dispatchers.IO) {
                fun model(name: String) = context.assets.open("lexi/wakeword/$name").use { it.readBytes() }
                OnnxWakeWordModels(
                    model("melspectrogram.onnx"),
                    model("embedding_model.onnx"),
                    model("hey_jarvis_v0.1.onnx"),
                )
            }
            try {
                _state.value = LexiState.Starting("Warming up the voice…")
                val speaker = withContext(Dispatchers.Main) { Speaker(context) }
                // Phones without Google, such as LineageOS, often have no text-to-speech app. Lexi still runs then:
                // the speaker stays silent and the answers only show on Lexi's screen.
                val speakerReady = speaker.awaitReady()
                if (!speakerReady) Log.w(TAG, "No text-to-speech engine, so Lexi answers in text only")
                _canSpeak.value = speakerReady
                return Engines(models, transcriber, speaker, Cues(), TurnFocus(context))
            } catch (e: Throwable) {
                models.close()
                throw e
            }
        } catch (e: Throwable) {
            transcriber.close()
            throw e
        }
    }

    // ── the microphone loop ──────────────────────────────────────────────────────────

    private class MicrophoneLost(message: String) : Exception(message)

    private suspend fun listen(engines: Engines) = coroutineScope {
        turnScope = this
        try {
            withContext(Dispatchers.IO) { readMicrophone(engines, turns = this@coroutineScope) }
        } finally {
            turnScope = null
            phase.set(Phase.WAKE)
            engines.speaker.stop()
            engines.focus.release()
        }
    }

    private suspend fun readMicrophone(engines: Engines, turns: CoroutineScope) {
        val record = openMicrophone() ?: throw MicrophoneLost("The microphone is unavailable.")
        val echoCanceller = cancelPhoneAudio(record)
        var question: Transcriber.Utterance? = null
        try {
            record.startRecording()
            backToWake(engines)
            val buffer = ShortArray(WAKE_CHUNK_SAMPLES)

            while (currentCoroutineContext().isActive) {
                val read = record.read(buffer, 0, buffer.size)
                if (read < 0) throw MicrophoneLost("The microphone stopped working ($read).")
                if (read == 0) continue

                if (wakeResetRequested.getAndSet(false)) engines.wake.reset()

                when (phase.get()) {
                    Phase.WAKE -> {
                        cancelRequested.set(false)
                        val asked = askRequested.getAndSet(false)
                        val score = if (asked) null else engines.wake.accept(buffer, 0, read)
                        if (score != null) _wakeScore.value = score
                        val woken = asked || (score != null && score >= settingsStore.settings.value.wakeThreshold)
                        if (woken && phase.compareAndSet(Phase.WAKE, Phase.QUESTION)) {
                            _wakeScore.value = 0f
                            _state.value = LexiState.Capturing
                            engines.focus.acquire()
                            engines.cues.listening()
                            question = engines.transcriber.begin()
                        }
                    }

                    Phase.QUESTION -> {
                        val utterance = question ?: continue
                        val cancelled = cancelRequested.getAndSet(false)
                        if (cancelled || utterance.accept(buffer, read)) {
                            val heard = if (cancelled) "" else utterance.text()
                            utterance.close()
                            question = null
                            if (heard.isEmpty()) {
                                // A ringing timer goes on: this may have been a false wake.
                                if (!cancelled) engines.cues.nothingHeard()
                                engines.focus.release()
                                backToWake(engines)
                            } else if (phase.compareAndSet(Phase.QUESTION, Phase.BUSY)) {
                                turnJob = turns.launch { runTurn(heard, engines) }
                            }
                        }
                    }

                    // Thinking or speaking: drain the microphone so stale audio does not
                    // queue up, and never score it, so Lexi cannot wake itself.
                    Phase.BUSY -> Unit
                }
            }
        } finally {
            question?.close()
            echoCanceller?.release()
            runCatching { record.stop() }
            record.release()
        }
    }

    private fun backToWake(engines: Engines) {
        wakeResetRequested.set(true)
        phase.set(Phase.WAKE)
        _state.value = LexiState.Listening
    }

    // ── a turn ───────────────────────────────────────────────────────────────────────

    private suspend fun runTurn(heard: String, engines: Engines) {
        _state.value = LexiState.Thinking(heard)
        var reply = ""
        var failed = false
        var spokeAnything = false

        fun say(sentence: String) {
            val spoken = stripMarkdown(sentence)
            if (spoken.isEmpty()) return
            spokeAnything = true
            _state.value = LexiState.Speaking(heard)
            engines.speaker.speak(spoken)
        }

        fun remember(reply: String, failed: Boolean = false) {
            _turns.value = (listOf(LexiTurn(heard, reply, failed, System.currentTimeMillis())) + _turns.value)
                .take(MAX_TURNS)
        }

        try {
            // Whoever talks to Lexi has heard the timer, whatever they say.
            val wasRinging = ringer.ringing.value.isNotEmpty()
            if (wasRinging) {
                ringer.silence()
                if (isSilenceRequest(heard)) {
                    remember("Timer stopped.")
                    return
                }
            }

            // Before media: "stop the timer" must not stop the music.
            val timerIntent = matchTimerIntent(heard, timers.hasTimers)
            if (timerIntent != null) {
                reply = timers.handle(timerIntent, justSilenced = wasRinging)
                say(reply)
                engines.speaker.awaitSilence()
                remember(reply)
                return
            }

            // Media commands are answered here, before the brain is consulted at all. That is
            // what keeps music working when alison is off, and it saves a round trip to
            // another machine for "stop".
            val intent = matchMediaIntent(heard)
            if (intent != null) {
                val spoken = StringBuilder()
                val label = media.handle(intent) { line ->
                    say(line)
                    // Wait, so a confirmation finishes before music starts over the top of it.
                    engines.speaker.awaitSilence()
                    spoken.append(if (spoken.isEmpty()) "" else " ").append(line)
                }
                Log.d(TAG, "media intent handled: $label")
                remember(spoken.toString())
                return
            }

            // Weather at the player's own weather place comes from Lexicon, so it works while the brain is off. When
            // Lexicon can't answer, or the weather is off, the brain gets the question as before.
            if (isLocalWeatherQuestion(heard)) {
                val answer = weather.spokenWeather(heard)
                if (answer != null) {
                    val chunker = SentenceChunker()
                    chunker.feed(answer).forEach(::say)
                    chunker.flush()?.let(::say)
                    engines.speaker.awaitSilence()
                    remember(answer)
                    return
                }
            }

            try {
                val token = settingsStore.agentToken() ?: throw MissingToken()
                val settings = settingsStore.settings.value
                val chunker = SentenceChunker()
                val place = if (settings.sharesCity && needsPlace(heard)) places.cityAndState() else null
                val result = cancellableCall { register ->
                    brain.streamTurn(
                        request = BrainRequest(settings.bases, token, settings.projectId),
                        message = if (place == null) heard else withPlace(heard, place),
                        chatId = chatId,
                        onCall = register,
                    ) { token -> chunker.feed(token).forEach(::say) }
                }
                chunker.flush()?.let(::say)
                chatId = result.chatId ?: chatId
                reply = result.text
                if (!spokeAnything) {
                    reply = NO_ANSWER
                    say(reply)
                }
            } catch (e: IOException) {
                Log.w(TAG, "Turn failed: ${e.javaClass.simpleName}")
                failed = true
                reply = spokenFailure(e)
                say(reply)
            }
            engines.speaker.awaitSilence()
            remember(reply, failed)
        } catch (e: CancellationException) {
            engines.speaker.stop()
            throw e
        } catch (e: Throwable) {
            // An always-on assistant must outlive any single turn. Without this, an
            // unexpected failure — a malformed server reply, a bug in a command — would
            // cancel the listening session and leave the phone silently deaf.
            Log.w(TAG, "turn failed unexpectedly", e)
            failed = true
            reply = UNEXPECTED_FAILURE
            runCatching {
                say(reply)
                engines.speaker.awaitSilence()
            }
            remember(reply, failed = true)
        } finally {
            engines.focus.release()
            if (turnScope?.isActive == true) backToWake(engines) else phase.set(Phase.WAKE)
            turnJob = null
        }
    }

    /**
     * Runs a blocking brain call so that cancelling the coroutine really stops it.
     *
     * A socket read ignores coroutine cancellation, so without this a cancelled turn would
     * sit waiting for the brain to finish talking. Cancelling the HTTP call unblocks it.
     */
    private suspend fun <T> cancellableCall(block: (register: (Call) -> Unit) -> T): T = coroutineScope {
        val current = AtomicReference<Call?>()
        val work = async(Dispatchers.IO) { block { current.set(it) } }
        try {
            work.await()
        } catch (e: CancellationException) {
            current.get()?.cancel()
            throw e
        }
    }

    // ── helpers ──────────────────────────────────────────────────────────────────────

    private fun fail(reason: String) {
        _state.value = LexiState.Failed(reason)
        _wakeScore.value = 0f
    }

    private fun hasMicPermission() = ContextCompat.checkSelfPermission(
        context,
        Manifest.permission.RECORD_AUDIO,
    ) == PackageManager.PERMISSION_GRANTED

    @SuppressLint("MissingPermission") // Checked in runSession before the loop starts.
    private fun openMicrophone(): AudioRecord? {
        val minBuffer = AudioRecord.getMinBufferSize(
            LEXI_SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
        )
        if (minBuffer <= 0) return null
        val record = AudioRecord(
            MediaRecorder.AudioSource.VOICE_RECOGNITION,
            LEXI_SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
            // Room for several chunks, so a slow model run does not overrun the hardware buffer.
            maxOf(minBuffer, WAKE_CHUNK_SAMPLES * 2 * 4),
        )
        if (record.state != AudioRecord.STATE_INITIALIZED) {
            record.release()
            return null
        }
        return record
    }

    /**
     * Removes what the phone is playing (music, an audiobook) from what the microphone hears, so "Hey Jarvis" from
     * across the room isn't drowned out by the phone's own speaker. Null on a phone without an echo canceller, where
     * the microphone works as before.
     */
    private fun cancelPhoneAudio(record: AudioRecord): AcousticEchoCanceler? {
        val canceller = if (AcousticEchoCanceler.isAvailable()) {
            runCatching { AcousticEchoCanceler.create(record.audioSessionId)?.apply { enabled = true } }.getOrNull()
        } else {
            null
        }
        Log.i(TAG, if (canceller?.enabled == true) "Echo canceller on" else "No echo canceller on this phone")
        return canceller
    }

    private companion object {
        const val TAG = "Lexi"
        const val MAX_TURNS = 20
        /** The Pi's fallback bucket when no Lexicon user is known. */
        const val NO_ANSWER = "I didn't get an answer back."
        const val UNEXPECTED_FAILURE = "Sorry, something went wrong."
    }
}

internal class MissingToken : IOException("No agent token")

/**
 * What Lexi says when a turn cannot be answered. Spoken, so short and plain, and specific
 * enough that the user knows whether to wait (brain off) or fix something (token).
 */
internal fun spokenFailure(e: Throwable): String = when (e) {
    is BrainUnreachable -> "The brain's offline right now."
    is BrainAuthError -> "The brain didn't accept my token. Check Lexi's settings."
    is MissingToken -> "I don't have a token for the brain yet. Add one in Lexi's settings."
    is BrainError -> "Something went wrong on the brain's side."
    else -> "I couldn't reach the brain."
}
