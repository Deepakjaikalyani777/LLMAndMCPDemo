package com.example.medibook.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.medibook.BuildConfig
import com.example.medibook.agent.BookingAgent
import com.example.medibook.agent.FlowEvent
import com.example.medibook.llm.ClaudeLlm
import com.example.medibook.mcp.McpClient
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class ChatMessage(val fromUser: Boolean, val text: String)

data class UiState(
    val messages: List<ChatMessage> = listOf(
        ChatMessage(false, "Hi! I'm MediBook 👋 Tell me what's bothering you or which doctor you need, and I'll find and book a slot.")
    ),
    val flow: List<FlowEvent> = emptyList(),
    val busy: Boolean = false,
    val ready: Boolean = false,
)

class ChatViewModel : ViewModel() {

    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state

    private val agent: BookingAgent? =
        if (BuildConfig.ANTHROPIC_API_KEY.isBlank()) null
        else BookingAgent(
            llm = ClaudeLlm(BuildConfig.ANTHROPIC_API_KEY),
            mcp = McpClient(BuildConfig.MCP_SERVER_URL),
            emit = { event -> _state.update { it.copy(flow = it.flow + event) } },
        )

    init {
        if (agent == null) {
            addBot("⚠️ No ANTHROPIC_API_KEY found. Add it to local.properties and rebuild.")
        } else {
            viewModelScope.launch {
                runCatching { agent.start() }
                    .onSuccess { _state.update { it.copy(ready = true) } }
                    .onFailure { e ->
                        _state.update { it.copy(flow = it.flow + FlowEvent(FlowEvent.Actor.ERROR, "MCP connect failed", e.message ?: "")) }
                        addBot("⚠️ Can't reach the MCP server at ${BuildConfig.MCP_SERVER_URL}. Start it with ./gradlew :mcp-server:run")
                    }
            }
        }
    }

    fun send(text: String) {
        val agent = agent ?: return
        if (text.isBlank() || _state.value.busy) return
        _state.update { it.copy(messages = it.messages + ChatMessage(true, text), busy = true) }
        viewModelScope.launch {
            val reply = runCatching { agent.send(text) }.getOrElse { e ->
                _state.update { it.copy(flow = it.flow + FlowEvent(FlowEvent.Actor.ERROR, "Failed", e.message ?: e.toString())) }
                "⚠️ Something went wrong: ${e.message}"
            }
            addBot(reply)
            _state.update { it.copy(busy = false) }
        }
    }

    private fun addBot(text: String) = _state.update { it.copy(messages = it.messages + ChatMessage(false, text)) }
}
