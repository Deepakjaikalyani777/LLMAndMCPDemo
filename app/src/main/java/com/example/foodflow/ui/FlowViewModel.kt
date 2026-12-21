package com.example.foodflow.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.foodflow.net.BackendClient
import com.example.foodflow.shared.Actor
import com.example.foodflow.shared.FlowEvent
import com.example.foodflow.shared.Hosting
import com.example.foodflow.shared.StepKind
import kotlinx.coroutines.Job
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class UiState(
    val hosting: Hosting? = null,
    val connecting: Boolean = true,
    val question: String? = null,
    /** Every step received so far. They arrive faster than anyone can read... */
    val events: List<FlowEvent> = emptyList(),
    /** ...so the screen replays them one at a time. This is the step being shown. */
    val cursor: Int = -1,
    val streaming: Boolean = false,
    val playing: Boolean = true,
    val fast: Boolean = false,
    /** Changes per question, so animations restart. */
    val runId: Int = 0,
) {
    val current: FlowEvent? get() = events.getOrNull(cursor)
    val hasNext: Boolean get() = cursor < events.lastIndex
    val finished: Boolean get() = question != null && !streaming && !hasNext
}

class FlowViewModel : ViewModel() {
    private val backend = BackendClient()
    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state
    private var run: Job? = null

    init { connect() }

    fun connect() {
        _state.update { it.copy(connecting = true) }
        viewModelScope.launch {
            val hosting = runCatching { backend.connect() }.getOrNull()
            _state.update { it.copy(hosting = hosting, connecting = false) }
        }
    }

    fun ask(text: String) {
        val question = text.trim()
        if (question.isEmpty()) return
        run?.cancel()
        _state.update {
            it.copy(question = question, events = emptyList(), cursor = -1, streaming = true, playing = true, runId = it.runId + 1)
        }
        run = viewModelScope.launch {
            try {
                backend.ask(question).collect(::append)
                val last = _state.value.events.lastOrNull()?.kind
                if (last != StepKind.ANSWER && last != StepKind.ERROR) append(connectionError("The backend stopped before finishing."))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                append(connectionError(e.message ?: e.toString()))
            }
            _state.update { it.copy(streaming = false) }
        }
    }

    fun next() = _state.update { if (it.hasNext) it.copy(cursor = it.cursor + 1) else it }
    fun back() = _state.update { it.copy(cursor = (it.cursor - 1).coerceAtLeast(0), playing = false) }
    fun jumpTo(index: Int) = _state.update { it.copy(cursor = index, playing = false) }
    fun skipToEnd() = _state.update { it.copy(cursor = it.events.lastIndex, playing = true) }
    fun replay() = _state.update { it.copy(cursor = 0, playing = true, runId = it.runId + 1) }
    fun setPlaying(playing: Boolean) = _state.update { it.copy(playing = playing) }
    fun toggleSpeed() = _state.update { it.copy(fast = !it.fast) }

    private fun append(event: FlowEvent) = _state.update {
        it.copy(events = it.events + event, cursor = it.cursor.coerceAtLeast(0))
    }

    private fun connectionError(detail: String) = FlowEvent(
        StepKind.ERROR, Actor.PHONE, Actor.BACKEND, "no connection",
        title = "The app lost the backend",
        what = "Check that the backend is running on your laptop, then ask again. ($detail)",
        role = "Without the backend the app can do nothing by itself. It has no AI and no data of its own.",
    )
}
