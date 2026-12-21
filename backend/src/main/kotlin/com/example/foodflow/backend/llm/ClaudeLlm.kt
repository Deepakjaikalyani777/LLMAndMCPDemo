package com.example.foodflow.backend.llm

import com.anthropic.client.AnthropicClient
import com.anthropic.client.okhttp.AnthropicOkHttpClient
import com.anthropic.core.JsonValue
import com.anthropic.core.jsonMapper
import com.anthropic.errors.AnthropicIoException
import com.anthropic.errors.AnthropicServiceException
import com.anthropic.errors.RateLimitException
import com.anthropic.errors.UnauthorizedException
import com.anthropic.models.messages.ContentBlockParam
import com.anthropic.models.messages.Message
import com.anthropic.models.messages.MessageCreateParams
import com.anthropic.models.messages.MessageParam
import com.anthropic.models.messages.OutputConfig
import com.anthropic.models.messages.StopReason
import com.anthropic.models.messages.TextBlockParam
import com.anthropic.models.messages.ThinkingConfigAdaptive
import com.anthropic.models.messages.Tool
import com.anthropic.models.messages.ToolResultBlockParam
import com.anthropic.models.messages.ToolUseBlockParam
import com.example.foodflow.backend.mcp.McpTool
import kotlinx.serialization.json.*

/** The real LLM: Claude, running on Anthropic's servers and reached over HTTPS. */
class ClaudeLlm(apiKey: String) : Llm {
    override val name = "Claude"
    override val model = MODEL
    override val hostedAt = "Anthropic cloud"
    override val address = "api.anthropic.com"
    override val simulated = false

    private val client: AnthropicClient = AnthropicOkHttpClient.builder().apiKey(apiKey).build()

    override fun requestJson(system: String, conversation: List<Turn>, tools: List<McpTool>) =
        claudeRequestJson(system, conversation, tools)

    override fun next(system: String, conversation: List<Turn>, tools: List<McpTool>): LlmReply {
        val message = try {
            client.messages().create(claudeParams(system, conversation, tools))
        } catch (e: UnauthorizedException) {
            throw LlmException("Anthropic rejected the API key. Check ANTHROPIC_API_KEY on the backend.", e)
        } catch (e: RateLimitException) {
            throw LlmException("Anthropic's rate limit was reached. Wait a moment and try again.", e)
        } catch (e: AnthropicServiceException) {
            throw LlmException("The Claude API returned an error (HTTP ${e.statusCode()}): ${e.message}", e)
        } catch (e: AnthropicIoException) {
            throw LlmException("The backend could not reach api.anthropic.com. Check the laptop's internet connection.", e)
        }
        val content = message.content()
        return LlmReply(
            text = content.mapNotNull { it.text().orElse(null)?.text() }.joinToString("\n").trim(),
            toolCalls = content.mapNotNull { it.toolUse().orElse(null) }.map {
                ToolCall(it.id(), it.name(), Json.parseToJsonElement(jsonMapper().writeValueAsString(it._input())).jsonObject)
            },
            reasoning = content.mapNotNull { it.thinking().orElse(null)?.thinking() }.joinToString("\n").trim(),
            json = jsonMapper().writeValueAsString(message).withoutSignatures(),
            refused = message.stopReason().orElse(null) == StopReason.REFUSAL,
            raw = message,
        )
    }

    companion object {
        const val MODEL = "claude-opus-5-5"
    }
}

fun claudeRequestJson(system: String, conversation: List<Turn>, tools: List<McpTool>): String =
    jsonMapper().writeValueAsString(claudeParams(system, conversation, tools)._body()).withoutSignatures()

private fun claudeParams(system: String, conversation: List<Turn>, tools: List<McpTool>): MessageCreateParams =
    MessageCreateParams.builder()
        .model(ClaudeLlm.MODEL)
        .maxTokens(16000L)
        .system(system)
        .messages(conversation.map { it.toClaudeMessage() })
        .apply { tools.forEach { addTool(it.toClaudeTool()) } }
        // Ask for a readable summary of the reasoning, so the app can show WHY a tool was picked.
        .thinking(ThinkingConfigAdaptive.builder().display(ThinkingConfigAdaptive.Display.SUMMARIZED).build())
        .outputConfig(OutputConfig.builder().effort(OutputConfig.Effort.MEDIUM).build())
        // If a safety classifier declines, the API retries on a fallback model.
        .putAdditionalHeader("anthropic-beta", "server-side-fallback-2026-07-01")
        .putAdditionalBodyProperty("fallbacks", JsonValue.from("default"))
        .build()

private fun Turn.toClaudeMessage(): MessageParam = when (this) {
    is Turn.User -> MessageParam.builder().role(MessageParam.Role.USER).content(text).build()
    // Claude's reply goes back exactly as it came (including thinking blocks).
    is Turn.Assistant -> (reply.raw as? Message)?.toParam() ?: reply.toClaudeMessage()
    // All tool results go back in ONE user message.
    is Turn.ToolResults -> MessageParam.builder().role(MessageParam.Role.USER).contentOfBlockParams(
        results.map {
            ContentBlockParam.ofToolResult(
                ToolResultBlockParam.builder().toolUseId(it.callId).content(it.text).isError(it.isError).build()
            )
        }
    ).build()
}

/** Only used by the simulated LLM, which has no original Message object to replay. */
private fun LlmReply.toClaudeMessage(): MessageParam {
    val blocks = buildList {
        if (text.isNotEmpty()) add(ContentBlockParam.ofText(TextBlockParam.builder().text(text).build()))
        toolCalls.forEach { call ->
            val input = ToolUseBlockParam.Input.builder()
                .apply { call.arguments.forEach { (k, v) -> putAdditionalProperty(k, JsonValue.from(v.toPlain())) } }
                .build()
            add(ContentBlockParam.ofToolUse(ToolUseBlockParam.builder().id(call.id).name(call.name).input(input).build()))
        }
    }
    return MessageParam.builder().role(MessageParam.Role.ASSISTANT).contentOfBlockParams(blocks).build()
}

/** Thinking blocks carry a long opaque signature. Shorten it for display only. */
private fun String.withoutSignatures() = replace(Regex("\"signature\":\"[^\"]{12,}\""), "\"signature\":\"(shortened)\"")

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
