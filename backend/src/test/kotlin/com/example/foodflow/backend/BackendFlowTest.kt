package com.example.foodflow.backend

import com.example.foodflow.backend.agent.FoodAgent
import com.example.foodflow.backend.llm.SimulatedLlm
import com.example.foodflow.backend.mcp.McpClient
import com.example.foodflow.mcpserver.startMcpServer
import com.example.foodflow.shared.Actor
import com.example.foodflow.shared.FlowEvent
import com.example.foodflow.shared.StepKind
import com.example.foodflow.shared.StepKind.*
import com.sun.net.httpserver.HttpServer
import kotlinx.serialization.json.*
import kotlin.test.*

/** Runs the real agent loop against the real MCP server over HTTP. Only the LLM is simulated. */
class BackendFlowTest {
    private var server: HttpServer = startMcpServer(0)
    private val port = server.address.port
    private val agent = FoodAgent(SimulatedLlm(thinkingTimeMs = 0), McpClient("http://localhost:$port/mcp"))

    @AfterTest fun stop() = server.stop(0)

    private fun ask(q: String) = buildList<FlowEvent> { agent.answer(q, "POST /api/chat") { add(it) } }

    private val toolRound = listOf(DECISION, TOOL_CALL, TOOL_RESULT, RESULTS_TO_LLM)
    private val start = listOf(QUESTION, ASK_TOOLS, TOOL_LIST, PROMPT)
    private val end = listOf(COMPOSED, ANSWER)

    @Test
    fun `pizza question takes one tool round`() {
        val events = ask("Tell me best Pizza Place in Bangalore")
        assertEquals<List<StepKind>>(start + toolRound + end, events.map { it.kind })
        val choice = events.first { it.kind == DECISION }.choices.single()
        assertEquals("search_restaurants", choice.name)
        assertEquals("pizza", choice.arguments["query"]!!.jsonPrimitive.content)
        assertEquals("Bangalore", choice.arguments["city"]!!.jsonPrimitive.content)
        assertContains(events.last().answer, "Napoli Embers")
    }

    @Test
    fun `menu question takes two tool rounds`() {
        val events = ask("Show me the menu at Napoli Embers in Bangalore")
        assertEquals<List<StepKind>>(start + toolRound + toolRound + end, events.map { it.kind })
        assertContains(events.last().answer, "Margherita Pizza")
    }

    @Test
    fun `small talk uses no tool`() = assertEquals<List<StepKind>>(start + end, ask("Hi there!").map { it.kind })

    @Test
    fun `the LLM and the MCP server never talk directly`() {
        ask("Show me the menu at Napoli Embers in Bangalore").forEach {
            assertTrue(it.from == Actor.BACKEND || it.to == Actor.BACKEND)
        }
    }

    @Test
    fun `displayed LLM request is valid and carries tool results`() {
        val body = Json.parseToJsonElement(ask("best pizza in Bangalore").first { it.kind == RESULTS_TO_LLM }.payload).jsonObject
        assertEquals(4, body["tools"]!!.jsonArray.size)
        val messages = body["messages"]!!.jsonArray.map { it.jsonObject }
        assertEquals(listOf("user", "assistant", "user"), messages.map { it["role"]!!.jsonPrimitive.content })
        assertEquals("tool_result", messages.last()["content"]!!.jsonArray[0].jsonObject["type"]!!.jsonPrimitive.content)
    }

    @Test
    fun `survives an MCP server restart and reports when it is down`() {
        ask("pizza in Delhi")
        server.stop(0)
        assertEquals(ERROR, ask("pizza in Delhi").last().kind)
        server = startMcpServer(port)
        assertEquals(ANSWER, ask("pizza in Delhi").last().kind)
    }
}
