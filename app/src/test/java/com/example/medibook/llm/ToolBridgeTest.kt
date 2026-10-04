package com.example.medibook.llm

import com.anthropic.core.jsonMapper
import com.anthropic.models.messages.MessageCreateParams
import com.example.medibook.mcp.McpTool
import kotlinx.serialization.json.*
import org.junit.Assert.assertEquals
import org.junit.Test

/** Proves the MCP → Claude bridge: an MCP tool definition turns into a valid Claude `tools[]` entry. */
class ToolBridgeTest {

    private val mcpTool = McpTool(
        name = "get_available_slots",
        description = "List free slots",
        inputSchema = Json.parseToJsonElement(
            """{"type":"object","properties":{"doctor_id":{"type":"string","description":"Doctor id"},
               "date":{"type":"string"}},"required":["doctor_id","date"]}"""
        ).jsonObject,
    )

    @Test
    fun `mcp tool becomes claude tool with same schema`() {
        val params = MessageCreateParams.builder()
            .model(ClaudeLlm.MODEL)
            .maxTokens(100L)
            .addUserMessage("hi")
            .addTool(mcpTool.toClaudeTool())
            .build()
        val body = Json.parseToJsonElement(jsonMapper().writeValueAsString(params._body())).jsonObject
        val tool = body["tools"]!!.jsonArray[0].jsonObject

        assertEquals("get_available_slots", tool["name"]!!.jsonPrimitive.content)
        val schema = tool["input_schema"]!!.jsonObject
        assertEquals("object", schema["type"]!!.jsonPrimitive.content)
        assertEquals("Doctor id", schema["properties"]!!.jsonObject["doctor_id"]!!.jsonObject["description"]!!.jsonPrimitive.content)
        assertEquals(listOf("doctor_id", "date"), schema["required"]!!.jsonArray.map { it.jsonPrimitive.content })
    }
}
