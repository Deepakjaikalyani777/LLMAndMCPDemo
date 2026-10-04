package com.example.medibook.agent

import com.anthropic.core.jsonMapper
import com.anthropic.models.messages.ContentBlockParam
import com.anthropic.models.messages.MessageParam
import com.anthropic.models.messages.StopReason
import com.anthropic.models.messages.ToolResultBlockParam
import com.anthropic.models.messages.ToolUseBlock
import com.example.medibook.agent.FlowEvent.Actor
import com.example.medibook.llm.ClaudeLlm
import com.example.medibook.mcp.McpClient
import com.example.medibook.mcp.McpTool
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import java.time.LocalDate

/**
 * THE AGENT LOOP - the heart of the app. This is the "MCP host" logic.
 *
 *   user text
 *      │
 *      ▼
 *   ┌──────────── loop ────────────┐
 *   │ ask Claude (history + tools) │
 *   │   ├─ end_turn  → reply, stop │
 *   │   └─ tool_use  → run each    │
 *   │        tool via MCP, append  │
 *   │        results, ask again ───┘
 *
 * Claude never touches the network or the clinic data. The MCP server never sees the chat.
 * This class is the only place that talks to both.
 */
class BookingAgent(
    private val llm: ClaudeLlm,
    private val mcp: McpClient,
    private val emit: (FlowEvent) -> Unit,
) {
    private val conversation = mutableListOf<MessageParam>()
    private var tools: List<McpTool> = emptyList()

    /** Phase 1 - happens once at app start, before any LLM call. */
    suspend fun start() {
        emit(FlowEvent(Actor.APP, "Connecting to MCP server", "initialize → notifications/initialized"))
        mcp.connect()
        emit(FlowEvent(Actor.MCP, "Handshake done", "Server: ${mcp.serverName}"))
        tools = mcp.listTools()
        emit(FlowEvent(Actor.MCP, "Discovered ${tools.size} tools (tools/list)", tools.joinToString("\n") { "• ${it.name}" }))
    }

    /** Phase 2 - every user message runs this loop until Claude gives a final answer. */
    suspend fun send(userText: String): String {
        emit(FlowEvent(Actor.USER, "Says", userText))
        conversation += MessageParam.builder().role(MessageParam.Role.USER).content(userText).build()

        repeat(MAX_ROUNDS) { round ->
            emit(FlowEvent(Actor.APP, "Calling Claude (round ${round + 1})",
                "${conversation.size} messages + ${tools.size} tool definitions"))

            val response = llm.next(systemPrompt(), conversation, tools)
            // Append Claude's reply exactly as returned (incl. thinking blocks) - the history must stay append-only.
            conversation += response.toParam()

            val toolUses = response.content().mapNotNull { it.toolUse().orElse(null) }
            val text = response.content().mapNotNull { it.text().orElse(null)?.text() }.joinToString("\n").trim()

            when (response.stopReason().orElse(null)) {
                StopReason.TOOL_USE -> {
                    emit(FlowEvent(Actor.LLM, "Decided to use ${toolUses.size} tool(s)",
                        toolUses.joinToString("\n") { "${it.name()}(${it.inputJson()})" }))
                    // All tool results go back in ONE user message.
                    val results = toolUses.map { runTool(it) }
                    conversation += MessageParam.builder()
                        .role(MessageParam.Role.USER)
                        .contentOfBlockParams(results)
                        .build()
                }
                StopReason.REFUSAL -> {
                    emit(FlowEvent(Actor.LLM, "Declined the request"))
                    return "Sorry, I can't help with that request."
                }
                else -> {
                    emit(FlowEvent(Actor.LLM, "Final answer (stop_reason=${response.stopReason().orElse(null)})", text))
                    return text.ifEmpty { "(no answer)" }
                }
            }
        }
        emit(FlowEvent(Actor.ERROR, "Stopped after $MAX_ROUNDS rounds"))
        return "Sorry, that took too many steps. Could you rephrase?"
    }

    /** Claude asked for a tool → the MCP client executes it on the MCP server → wrap as tool_result. */
    private suspend fun runTool(call: ToolUseBlock): ContentBlockParam {
        val args = Json.parseToJsonElement(call.inputJson()).jsonObject
        emit(FlowEvent(Actor.APP, "tools/call → ${call.name()}", args.toString()))
        val (text, isError) = try {
            mcp.callTool(call.name(), args).let { it.text to it.isError }
        } catch (e: Exception) {
            "MCP call failed: ${e.message}" to true
        }
        emit(FlowEvent(if (isError) Actor.ERROR else Actor.MCP, "Result of ${call.name()}", text))
        return ContentBlockParam.ofToolResult(
            ToolResultBlockParam.builder()
                .toolUseId(call.id())
                .content(text)
                .isError(isError)
                .build()
        )
    }

    private fun ToolUseBlock.inputJson(): String = jsonMapper().writeValueAsString(_input())

    private fun systemPrompt(): String {
        val today = LocalDate.now()
        return """
            You are MediBook, a friendly assistant that books doctor appointments at partner clinics in Mumbai.
            Today is $today (${today.dayOfWeek}). Resolve words like "tomorrow" or "Friday" to YYYY-MM-DD yourself.

            Use the tools to look up real doctors, free slots and bookings - never invent them.
            Before calling book_appointment or cancel_appointment, make sure you know the patient's name and that
            the user has clearly agreed to the specific doctor, date and time. If the user already gave all of that
            and asked you to book, go ahead.
            You are not a doctor: you may suggest which specialty fits a symptom, but do not diagnose.
            Replies are shown on a phone: keep them short, use simple bullet lists, no tables.
        """.trimIndent()
    }

    companion object {
        private const val MAX_ROUNDS = 8
    }
}
