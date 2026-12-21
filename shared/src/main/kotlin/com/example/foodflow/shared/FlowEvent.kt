package com.example.foodflow.shared

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject

/** The four players. Every message in the system travels from one of these to another. */
@Serializable
enum class Actor { PHONE, BACKEND, LLM, MCP }

@Serializable
enum class StepKind {
    QUESTION, ASK_TOOLS, TOOL_LIST, PROMPT, DECISION, TOOL_CALL, TOOL_RESULT, RESULTS_TO_LLM, COMPOSED, ANSWER, ERROR
}

@Serializable
data class ToolInfo(val name: String, val description: String)

@Serializable
data class ToolChoice(val name: String, val arguments: JsonObject)

/**
 * One real hop between two players. The backend emits it at the moment the hop happens,
 * and [payload] is the actual message that travelled, not a mock-up.
 */
@Serializable
data class FlowEvent(
    val kind: StepKind,
    val from: Actor,
    val to: Actor,
    /** Two or three words shown on the moving packet. */
    val packet: String,
    val title: String,
    /** What is happening, in plain English. */
    val what: String,
    /** The lesson: whose job this is, and why. */
    val role: String,
    val payloadLabel: String = "",
    val payload: String = "",
    /** How long [from] took to produce this message, when measured. */
    val tookMs: Long? = null,
    /** DECISION only: every tool the LLM could pick from, and what it picked. */
    val tools: List<ToolInfo> = emptyList(),
    val choices: List<ToolChoice> = emptyList(),
    /** The LLM's own summary of its reasoning, when it gives one. */
    val reasoning: String = "",
    /** TOOL_RESULT only: what the tool returned, without the MCP envelope. */
    val data: String = "",
    /** ANSWER only. */
    val answer: String = "",
)

@Serializable
data class ChatRequest(val message: String)

/** Where each player runs. Shown permanently on the diagram. */
@Serializable
data class Hosting(
    val llmName: String,
    val llmModel: String,
    val llmHostedAt: String,
    val llmAddress: String,
    val llmSimulated: Boolean,
    val backendHostedAt: String,
    val backendAddress: String,
    val mcpHostedAt: String,
    val mcpAddress: String,
)

val FlowJson = Json { ignoreUnknownKeys = true; encodeDefaults = true }
