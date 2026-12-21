package com.example.foodflow.backend

import com.anthropic.core.jsonMapper
import com.anthropic.models.messages.MessageCreateParams
import com.example.foodflow.backend.llm.ClaudeLlm
import com.example.foodflow.backend.llm.toClaudeTool
import com.example.foodflow.backend.mcp.McpTool
import kotlinx.serialization.json.*
import kotlin.test.Test
import kotlin.test.assertEquals

/** Proves the MCP → Claude bridge: an MCP tool definition turns into a valid Claude `tools[]` entry. */
class ToolBridgeTest {

    private val mcpTool = McpTool(
        name = "get_menu",
        description = "Get the menu",
        inputSchema = Json.parseToJsonElement(
            """{"type":"object","properties":{"restaurant_id":{"type":"string","description":"Restaurant id"},
               "language":{"type":"string"}},"required":["restaurant_id","language"]}"""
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

        assertEquals("get_menu", tool["name"]!!.jsonPrimitive.content)
        val schema = tool["input_schema"]!!.jsonObject
        assertEquals("object", schema["type"]!!.jsonPrimitive.content)
        assertEquals("Restaurant id", schema["properties"]!!.jsonObject["restaurant_id"]!!.jsonObject["description"]!!.jsonPrimitive.content)
        assertEquals(listOf("restaurant_id", "language"), schema["required"]!!.jsonArray.map { it.jsonPrimitive.content })
    }
}
