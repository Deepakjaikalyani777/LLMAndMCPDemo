package com.example.foodflow.mcpserver

import kotlinx.serialization.json.*
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class McpServerTest {
    private val server = McpServer(RestaurantTools(RestaurantRepository()))

    private fun rpc(method: String, params: JsonObject = JsonObject(emptyMap())) =
        Json.parseToJsonElement(
            server.handle(buildJsonObject {
                put("jsonrpc", "2.0"); put("id", 1); put("method", method); put("params", params)
            }.toString()).response!!
        ).jsonObject

    @Test
    fun `initialize returns tools capability`() {
        val r = rpc("initialize", buildJsonObject { put("protocolVersion", "2025-06-18") })["result"]!!.jsonObject
        assertEquals("2025-06-18", r["protocolVersion"]!!.jsonPrimitive.content)
        assertTrue("tools" in r["capabilities"]!!.jsonObject)
    }

    private fun call(tool: String, args: JsonObjectBuilder.() -> Unit) =
        rpc("tools/call", buildJsonObject { put("name", tool); putJsonObject("arguments", args) })["result"]!!.jsonObject

    private fun JsonObject.data() =
        Json.parseToJsonElement(this["content"]!!.jsonArray[0].jsonObject["text"]!!.jsonPrimitive.content).jsonObject

    @Test
    fun `tools list exposes four tools`() {
        val tools = rpc("tools/list")["result"]!!.jsonObject["tools"]!!.jsonArray
        assertEquals(4, tools.size)
    }

    @Test
    fun `search sorts by rating and accepts city aliases`() {
        val r = call("search_restaurants") { put("query", "pizza"); put("city", "Bengaluru") }.data()
        val names = r["restaurants"]!!.jsonArray.map { it.jsonObject["name"]!!.jsonPrimitive.content }
        assertEquals(listOf("Napoli Embers", "The Dough Society", "Crust & Coal", "Slice Junction"), names)
    }

    @Test
    fun `search can sort by price inside one area`() {
        val r = call("search_restaurants") { put("query", "biryani"); put("area", "Indiranagar"); put("sort_by", "price") }.data()
        assertEquals("Biryani Ginti", r["restaurants"]!!.jsonArray[0].jsonObject["name"]!!.jsonPrimitive.content)
    }

    @Test
    fun `unknown restaurant is a tool error not a protocol error`() {
        assertEquals(true, call("get_menu") { put("restaurant_id", "R999") }["isError"]!!.jsonPrimitive.boolean)
    }

    @Test
    fun `notification gets no response`() {
        val res = server.handle("""{"jsonrpc":"2.0","method":"notifications/initialized"}""")
        assertEquals(null, res.response)
    }
}
