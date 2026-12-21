package com.example.foodflow.backend.llm

import com.example.foodflow.backend.mcp.McpTool
import kotlinx.serialization.json.JsonObject

data class ToolCall(val id: String, val name: String, val arguments: JsonObject)
data class ToolResult(val callId: String, val text: String, val isError: Boolean)

/** The conversation the backend keeps. The LLM remembers nothing, so all of it is sent every time. */
sealed interface Turn {
    data class User(val text: String) : Turn
    data class Assistant(val reply: LlmReply) : Turn
    data class ToolResults(val results: List<ToolResult>) : Turn
}

data class LlmReply(
    val text: String,
    val toolCalls: List<ToolCall>,
    val reasoning: String,
    /** The response body, for display. */
    val json: String,
    val refused: Boolean = false,
    /** Provider's own object, replayed untouched on the next request. */
    val raw: Any? = null,
)

/**
 * The "brain". It receives text (instructions + conversation + tool descriptions) and returns text:
 * either "please run tool X with arguments Y" or a final answer. It cannot run anything itself.
 */
interface Llm {
    val name: String
    val model: String
    val hostedAt: String
    val address: String
    val simulated: Boolean

    /** The exact request body, for display. */
    fun requestJson(system: String, conversation: List<Turn>, tools: List<McpTool>): String

    fun next(system: String, conversation: List<Turn>, tools: List<McpTool>): LlmReply
}

/** A failure the user can act on. */
class LlmException(message: String, cause: Throwable? = null) : Exception(message, cause)
