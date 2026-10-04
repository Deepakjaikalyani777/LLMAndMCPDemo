package com.example.medibook.llm

import com.anthropic.client.AnthropicClient
import com.anthropic.client.okhttp.AnthropicOkHttpClient
import com.anthropic.core.JsonValue
import com.anthropic.models.messages.Message
import com.anthropic.models.messages.MessageCreateParams
import com.anthropic.models.messages.MessageParam
import com.anthropic.models.messages.OutputConfig
import com.anthropic.models.messages.Tool
import com.example.medibook.mcp.McpTool
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*

/**
 * The LLM (Claude) - the app's "brain".
 *
 * It receives: system prompt + the whole conversation so far + the list of tools (from MCP).
 * It returns ONE of two things:
 *   - stop_reason = "tool_use" -> "please run tool X with arguments Y" (it cannot run it itself!)
 *   - stop_reason = "end_turn" -> a final answer for the user
 */
class ClaudeLlm(apiKey: String) {

    private val client: AnthropicClient = AnthropicOkHttpClient.builder().apiKey(apiKey).build()

    suspend fun next(system: String, conversation: List<MessageParam>, tools: List<McpTool>): Message =
        withContext(Dispatchers.IO) {
            val params = MessageCreateParams.builder()
                .model(MODEL)
                .maxTokens(16000L)
                .system(system)
                .messages(conversation)
                .tools(tools.map { it.toClaudeTool() }.map { com.anthropic.models.messages.ToolUnion.ofTool(it) })
                // Opus 5.5 always thinks; effort controls how much. Medium suits a multi-step booking chat.
                .outputConfig(OutputConfig.builder().effort(OutputConfig.Effort.MEDIUM).build())
                // Server-side refusal fallback: if a safety classifier declines, the API retries on a fallback model.
                .putAdditionalHeader("anthropic-beta", "server-side-fallback-2026-07-01")
                .putAdditionalBodyProperty("fallbacks", JsonValue.from("default"))
                .build()
            client.messages().create(params)
        }

    companion object {
        const val MODEL = "claude-opus-5-5"
    }
}

/**
 * THE BRIDGE between the two worlds:
 * an MCP tool definition (name, description, inputSchema) becomes a Claude tool definition
 * (name, description, input_schema). Same three things, different JSON envelope.
 */
fun McpTool.toClaudeTool(): Tool {
    val props = (inputSchema["properties"] as? JsonObject).orEmpty()
    val required = (inputSchema["required"] as? JsonArray).orEmpty().map { it.jsonPrimitive.content }
    return Tool.builder()
        .name(name)
        .description(description)
        .inputSchema(
            Tool.InputSchema.builder()
                .properties(
                    Tool.InputSchema.Properties.builder().apply {
                        props.forEach { (key, schema) -> putAdditionalProperty(key, JsonValue.from(schema.toPlain())) }
                    }.build()
                )
                .required(required)
                .build()
        )
        .build()
}

/** kotlinx JsonElement -> plain Kotlin Map/List/String/Number, which the SDK's JsonValue.from() understands. */
fun JsonElement.toPlain(): Any? = when (this) {
    is JsonNull -> null
    is JsonObject -> mapValues { it.value.toPlain() }
    is JsonArray -> map { it.toPlain() }
    is JsonPrimitive -> when {
        isString -> content
        booleanOrNull != null -> boolean
        longOrNull != null -> long
        else -> double
    }
}
