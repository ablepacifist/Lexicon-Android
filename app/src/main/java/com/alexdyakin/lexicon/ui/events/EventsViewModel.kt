package com.alexdyakin.lexicon.ui.events

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.alexdyakin.lexicon.data.AddPollOptionRequest
import com.alexdyakin.lexicon.data.ApiResult
import com.alexdyakin.lexicon.data.CreateEventRequest
import com.alexdyakin.lexicon.data.CreatePollRequest
import com.alexdyakin.lexicon.data.EventDetail
import com.alexdyakin.lexicon.data.LexiconEvent
import com.alexdyakin.lexicon.data.PollDetail
import com.alexdyakin.lexicon.data.VoteRequest
import com.alexdyakin.lexicon.data.api.EventApi
import com.alexdyakin.lexicon.data.safeApiCall
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.UUID
import javax.inject.Inject

data class EventsState(
    val loading: Boolean = true,
    val events: List<LexiconEvent> = emptyList(),
    val error: String? = null,
    val openingEventId: Long? = null,
    val detail: EventDetail? = null,
    val openingPollId: Long? = null,
    val poll: PollDetail? = null,
    val busy: Boolean = false,
    val message: String? = null,
)

@HiltViewModel
class EventsViewModel @Inject constructor(
    private val api: EventApi,
    @ApplicationContext context: Context,
) : ViewModel() {
    private val prefs = context.getSharedPreferences("event_guest", Context.MODE_PRIVATE)
    val voterKey: String = prefs.getString("key", null)
        ?: "g:${UUID.randomUUID()}".also { prefs.edit().putString("key", it).apply() }
    var voterName: String
        get() = prefs.getString("name", "") ?: ""
        set(v) { prefs.edit().putString("name", v).apply() }

    private val _state = MutableStateFlow(EventsState())
    val state: StateFlow<EventsState> = _state.asStateFlow()

    init { refresh() }

    fun refresh() {
        viewModelScope.launch {
            _state.update { it.copy(loading = true, error = null) }
            when (val r = safeApiCall { api.events() }) {
                is ApiResult.Success -> _state.update { it.copy(loading = false, events = r.data) }
                is ApiResult.Failure -> _state.update { it.copy(loading = false, error = r.message) }
                ApiResult.Unauthorized -> _state.update {
                    it.copy(loading = false, error = "Your session has expired. Sign in again to see events.")
                }
            }
        }
    }

    fun open(id: Long) {
        _state.update { it.copy(openingEventId = id, detail = null, poll = null, openingPollId = null) }
        viewModelScope.launch { loadDetail(id) }
    }

    private suspend fun loadDetail(id: Long) {
        val r = safeApiCall { api.detail(id) }
        _state.update { s ->
            if (s.openingEventId != id) return@update s
            when (r) {
                is ApiResult.Success -> s.copy(detail = r.data)
                else -> s.copy(openingEventId = null, detail = null, message = "Couldn't open that event.")
            }
        }
    }

    fun openPoll(eventId: Long, pollId: Long) {
        _state.update { it.copy(openingPollId = pollId) }
        viewModelScope.launch { loadPoll(eventId, pollId) }
    }

    private suspend fun loadPoll(eventId: Long, pollId: Long) {
        val r = safeApiCall { api.poll(eventId, pollId, voterKey) }
        _state.update { s ->
            if (s.openingPollId != pollId || s.detail?.event?.id != eventId) return@update s
            when (r) {
                is ApiResult.Success -> s.copy(poll = r.data)
                else -> s.copy(openingPollId = null, poll = null, message = "Couldn't open that poll.")
            }
        }
    }

    fun vote(eventId: Long, pollId: Long, ids: List<Long>, name: String) {
        voterName = name
        send(
            success = "Votes saved.",
            failure = "Couldn't save your votes. Please try again.",
            call = { api.vote(eventId, pollId, VoteRequest(voterKey, name, ids)) },
            after = { loadPoll(eventId, pollId) },
        )
    }

    fun addOption(eventId: Long, pollId: Long, text: String, name: String) {
        voterName = name
        send(
            success = "Option added.",
            failure = "Couldn't add that option.",
            call = { api.addOption(eventId, pollId, AddPollOptionRequest(text, voterKey, name)) },
            after = { loadPoll(eventId, pollId) },
        )
    }

    fun create(title: String, description: String, date: String) {
        viewModelScope.launch {
            _state.update { it.copy(busy = true) }
            val r = safeApiCall { api.create(CreateEventRequest(title.trim(), description.trim(), date.trim())) }
            _state.update { it.copy(busy = false, message = if (r is ApiResult.Success) null else "Couldn't create the event.") }
            if (r is ApiResult.Success) {
                refresh()
                open(r.data.id)
            }
        }
    }

    fun createPoll(eventId: Long, question: String, options: List<String>, allowAddOptions: Boolean) {
        send(
            success = "Poll added.",
            failure = "Couldn't add the poll.",
            call = { api.createPoll(eventId, CreatePollRequest(question.trim(), allowAddOptions, options)) },
            after = { if (_state.value.openingEventId == eventId) loadDetail(eventId) },
        )
    }

    private fun send(success: String, failure: String, call: suspend () -> Any?, after: suspend () -> Unit) {
        viewModelScope.launch {
            _state.update { it.copy(busy = true) }
            val r = safeApiCall { call() }
            _state.update { it.copy(busy = false, message = if (r is ApiResult.Success) success else failure) }
            if (r is ApiResult.Success) after()
        }
    }

    fun closePoll() = _state.update { it.copy(poll = null, openingPollId = null) }

    fun close() = _state.update { it.copy(detail = null, openingEventId = null, poll = null, openingPollId = null) }

    fun consumeMessage() = _state.update { it.copy(message = null) }
}
