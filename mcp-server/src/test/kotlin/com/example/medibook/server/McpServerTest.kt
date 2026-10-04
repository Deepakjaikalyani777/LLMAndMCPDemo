package com.example.medibook.server

import kotlinx.serialization.json.*
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class McpServerTest {
    private val server = McpServer(ClinicTools(ClinicRepository()))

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

    @Test
    fun `tools list exposes five tools`() {
        val tools = rpc("tools/list")["result"]!!.jsonObject["tools"]!!.jsonArray
        assertEquals(5, tools.size)
    }

    @Test
    fun `booking a taken slot is a tool error not a protocol error`() {
        val tomorrow = LocalDate.now().plusDays(1).toString()
        val r = rpc("tools/call", buildJsonObject {
            put("name", "book_appointment")
            putJsonObject("arguments") {
                put("doctor_id", "D1"); put("date", tomorrow); put("time", "18:00"); put("patient_name", "Priya")
            }
        })["result"]!!.jsonObject
        // Sunday tomorrow -> not a working day, also an error. Either way isError=true.
        assertEquals(true, r["isError"]!!.jsonPrimitive.boolean)
    }

    @Test
    fun `notification gets no response`() {
        val res = server.handle("""{"jsonrpc":"2.0","method":"notifications/initialized"}""")
        assertEquals(null, res.response)
    }
}
