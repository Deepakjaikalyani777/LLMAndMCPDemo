package com.example.foodflow.backend.agent

import com.example.foodflow.backend.llm.Llm
import com.example.foodflow.backend.llm.LlmException
import com.example.foodflow.backend.llm.LlmReply
import com.example.foodflow.backend.llm.ToolCall
import com.example.foodflow.backend.llm.ToolResult
import com.example.foodflow.backend.llm.Turn
import com.example.foodflow.backend.mcp.McpClient
import com.example.foodflow.backend.mcp.McpException
import com.example.foodflow.backend.mcp.McpTool
import com.example.foodflow.shared.Actor
import com.example.foodflow.shared.Actor.BACKEND
import com.example.foodflow.shared.Actor.LLM
import com.example.foodflow.shared.Actor.MCP
import com.example.foodflow.shared.Actor.PHONE
import com.example.foodflow.shared.FlowEvent
import com.example.foodflow.shared.StepKind
import com.example.foodflow.shared.ToolChoice
import com.example.foodflow.shared.ToolInfo
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.io.IOException

/**
 * THE AGENT LOOP - the heart of the backend.
 *
 *   question from phone
 *      │
 *      ▼
 *   get tool list from the MCP server
 *      │
 *      ▼
 *   ┌──────────── loop ───────────────┐
 *   │ ask LLM (conversation + tools)  │
 *   │   ├─ final answer → phone, stop │
 *   │   └─ "use tool X" → call it via │
 *   │       MCP, add result, ask again┘
 *
 * The LLM never touches the network or the data. The MCP server never sees the user's question.
 * This class is the only place that talks to both. Each hop is passed to [emit] as it happens.
 */
class FoodAgent(private val llm: Llm, private val mcp: McpClient) {

    fun answer(question: String, httpRequest: String, emit: (FlowEvent) -> Unit) {
        emit(
            FlowEvent(
                StepKind.QUESTION, PHONE, BACKEND, "question",
                title = "Your question goes to the backend",
                what = "The app sends your text, and nothing else, to the backend.",
                role = "The app is just a screen. It has no AI, no restaurant data and no API key.",
                payloadLabel = "HTTP request", payload = httpRequest,
            )
        )
        try {
            run(question, emit)
        } catch (e: LlmException) {
            emit(error(LLM, "The LLM call failed", e.message!!))
        } catch (e: McpException) {
            emit(error(MCP, "The MCP server returned an error", e.message!!))
        } catch (e: McpUnreachable) {
            emit(error(MCP, "The backend can't reach the MCP server", "Nothing is answering at ${mcp.serverUrl}. Start it with ./gradlew :mcp-server:run"))
        }
    }

    private fun run(question: String, emit: (FlowEvent) -> Unit) {
        val tools = discoverTools(emit)
        val conversation = mutableListOf<Turn>(Turn.User(question))

        repeat(MAX_ROUNDS) { round ->
            emit(if (round == 0) promptEvent(conversation, tools) else resultsEvent(conversation, tools))

            val (reply, ms) = timed { llm.next(SYSTEM_PROMPT, conversation, tools) }
            conversation += Turn.Assistant(reply)

            if (reply.toolCalls.isEmpty()) {
                finish(reply, ms, usedTools = round > 0, tools, emit)
                return
            }
            emit(decisionEvent(reply, ms, tools))
            conversation += Turn.ToolResults(reply.toolCalls.map { runTool(it, emit) })
        }
        emit(error(BACKEND, "Stopped after $MAX_ROUNDS rounds", "The LLM kept asking for tools, so the backend ended the loop. Try rephrasing."))
    }

    /** MCP discovery: the backend has no hard-coded knowledge of the tools. It asks. */
    private fun discoverTools(emit: (FlowEvent) -> Unit): List<McpTool> {
        viaMcp { mcp.ensureConnected() }
        val request = mcp.message("tools/list")
        emit(
            FlowEvent(
                StepKind.ASK_TOOLS, BACKEND, MCP, "what can you do?",
                title = "Backend asks: which tools do you have?",
                what = "Before involving the LLM, the backend asks the MCP server for its list of tools.",
                role = "MCP is a common language. The same “tools/list” message works on any MCP server, whether it serves food, maps or email.",
                payloadLabel = "MCP message (JSON-RPC)", payload = request.toString(),
            )
        )
        val (reply, ms) = timed { viaMcp { mcp.listTools(request) } }
        val tools = reply.value
        emit(
            FlowEvent(
                StepKind.TOOL_LIST, MCP, BACKEND, "${tools.size} tools",
                title = "MCP server replies with ${tools.size} tools",
                what = "Each tool comes with a name, a description and the inputs it accepts.",
                role = "The MCP server offers abilities. It has no idea what you asked, and it doesn't choose.",
                payloadLabel = "MCP reply", payload = reply.json.toString(), tookMs = ms,
                tools = tools.map { it.info() },
            )
        )
        return tools
    }

    private fun promptEvent(conversation: List<Turn>, tools: List<McpTool>) = FlowEvent(
        StepKind.PROMPT, BACKEND, LLM, "question + tools",
        title = "Backend sends your question to the LLM",
        what = "The request holds three things: instructions, your question, and the list of ${tools.size} tools.",
        role = if (llm.simulated) "No API key is set, so a simulated LLM answers. With a key, this exact request would go to Claude at api.anthropic.com."
        else "${llm.name} runs at ${llm.address}, not on your phone or laptop. Only the backend holds the API key.",
        payloadLabel = if (llm.simulated) "Request Claude would receive" else "Request to ${llm.address}",
        payload = llm.requestJson(SYSTEM_PROMPT, conversation, tools),
    )

    private fun decisionEvent(reply: LlmReply, ms: Long, tools: List<McpTool>) = FlowEvent(
        StepKind.DECISION, LLM, BACKEND, "use ${reply.toolCalls.first().name}",
        title = "LLM decides: use ${reply.toolCalls.joinToString(" and ") { it.name }}",
        what = "It understood the question, picked from the ${tools.size} tools, and filled in the inputs from your words.",
        role = "The LLM only decides. It can't call the tool itself, so it hands this instruction back to the backend.",
        payloadLabel = if (llm.simulated) "Simulated LLM reply" else "LLM reply", payload = reply.json, tookMs = ms,
        tools = tools.map { it.info() },
        choices = reply.toolCalls.map { ToolChoice(it.name, it.arguments) },
        reasoning = reply.reasoning,
    )

    private fun runTool(call: ToolCall, emit: (FlowEvent) -> Unit): ToolResult {
        val request = mcp.toolCall(call.name, call.arguments)
        emit(
            FlowEvent(
                StepKind.TOOL_CALL, BACKEND, MCP, call.name,
                title = "Backend calls ${call.name}",
                what = "The backend does what the LLM asked, using the LLM's inputs: ${call.arguments.readable()}.",
                role = "The backend does the work. It's also where you would add checks, such as “ask the user before paying”.",
                payloadLabel = "MCP message (JSON-RPC)", payload = request.toString(),
            )
        )
        val (reply, ms) = timed { viaMcp { mcp.callTool(request) } }
        val result = reply.value
        emit(
            FlowEvent(
                StepKind.TOOL_RESULT, MCP, BACKEND, if (result.isError) "error" else "raw data",
                title = if (result.isError) "The tool reports a problem" else "MCP server returns the data",
                what = if (result.isError) "The tool couldn't do it. The LLM will read the error and decide what to do next."
                else "It looked the answer up in its restaurant database and returned raw data.",
                role = "The MCP server fetches facts. There's no AI here, so the result is data and not a sentence.",
                payloadLabel = "MCP reply", payload = reply.json.toString(), tookMs = ms,
                data = result.text,
            )
        )
        return ToolResult(call.id, result.text, result.isError)
    }

    private fun resultsEvent(conversation: List<Turn>, tools: List<McpTool>) = FlowEvent(
        StepKind.RESULTS_TO_LLM, BACKEND, LLM, "question + data",
        title = "Backend sends the data to the LLM",
        what = "The backend calls the LLM again with your question, the LLM's earlier decision and the new data.",
        role = "The LLM has no memory between calls. The backend keeps the conversation and resends all of it each time.",
        payloadLabel = if (llm.simulated) "Request Claude would receive" else "Request to ${llm.address}",
        payload = llm.requestJson(SYSTEM_PROMPT, conversation, tools),
    )

    private fun finish(reply: LlmReply, ms: Long, usedTools: Boolean, tools: List<McpTool>, emit: (FlowEvent) -> Unit) {
        val text = when {
            reply.refused -> "Sorry, I can't help with that request."
            else -> reply.text.ifEmpty { "The LLM returned an empty answer. Please try again." }
        }
        emit(
            FlowEvent(
                StepKind.COMPOSED, LLM, BACKEND, "final answer",
                title = when {
                    reply.refused -> "LLM declines the request"
                    usedTools -> "LLM turns the data into an answer"
                    else -> "LLM answers without any tool"
                },
                what = if (usedTools) "It read the raw data and wrote a reply for a person to read. It asked for no more tools, so the loop ends."
                else "None of the ${tools.size} tools was needed, so it replied directly and the MCP server was never asked for data.",
                role = "The LLM handles language. The facts came from ${if (usedTools) "the MCP server" else "the LLM itself, with no lookup"}.",
                payloadLabel = if (llm.simulated) "Simulated LLM reply" else "LLM reply", payload = reply.json, tookMs = ms, reasoning = reply.reasoning,
            )
        )
        emit(
            FlowEvent(
                StepKind.ANSWER, BACKEND, PHONE, "answer",
                title = "The answer reaches your phone",
                what = "The backend passes the LLM's text to the app, which shows it.",
                role = "You see one reply. Behind it, the backend coordinated every step.",
                payloadLabel = "Text sent to the app", payload = text, answer = text,
            )
        )
    }

    private fun error(source: Actor, title: String, detail: String) = FlowEvent(
        StepKind.ERROR, source, if (source == BACKEND) PHONE else BACKEND, "error",
        title = title, what = detail, role = "The steps before this one worked, so the problem is in this part of the chain.",
    )

    private class McpUnreachable(cause: IOException) : Exception(cause)

    private fun <T> viaMcp(block: () -> T): T = try { block() } catch (e: IOException) { throw McpUnreachable(e) }

    private fun McpTool.info() = ToolInfo(name, description)

    private fun JsonObject.readable() =
        entries.joinToString(", ") { (k, v) -> "$k = ${(v as? JsonPrimitive)?.content ?: v}" }.ifEmpty { "none" }

    private fun <T> timed(block: () -> T): Pair<T, Long> {
        val start = System.nanoTime()
        val value = block()
        return value to (System.nanoTime() - start) / 1_000_000
    }

    companion object {
        private const val MAX_ROUNDS = 6

        private val SYSTEM_PROMPT = """
            You are FoodFlow, a friendly assistant that helps people find restaurants in Indian cities.
            Use the tools to look up restaurants, menus, reviews and offers, and never invent them. If a question needs no lookup, answer it directly.
            Each question stands alone: the user can't reply to you, so don't end with a question. If something essential is missing, say what to include next time.
            Replies are shown on a phone as plain text. Lead with your recommendation, keep it under 80 words, use "•" for lists, and don't use Markdown.
        """.trimIndent()
    }
}
