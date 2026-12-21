package com.example.foodflow.backend.mcp

import kotlinx.serialization.json.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/** A tool as advertised by the MCP server in tools/list. */
data class McpTool(val name: String, val description: String, val inputSchema: JsonObject)

/** The outcome of tools/call. */
data class McpToolResult(val text: String, val isError: Boolean)

/** A parsed [value] plus the raw JSON-RPC response it came from, so the UI can show the real message. */
data class Reply<T>(val value: T, val json: JsonObject)

/**
 * MCP CLIENT - the backend's "universal adapter" to any MCP server.
 *
 * It speaks JSON-RPC 2.0 over Streamable HTTP. Three moments matter:
 *   1. connect()   -> initialize + notifications/initialized   (handshake, once)
 *   2. listTools() -> tools/list                                (discovery)
 *   3. callTool()  -> tools/call                                (execution, whenever the LLM asks)
 *
 * The client never decides WHICH tool to call. The LLM decides; the client just carries the call.
 */
class McpClient(val serverUrl: String) {
    private val http = OkHttpClient.Builder().readTimeout(30, TimeUnit.SECONDS).build()
    private val ids = AtomicInteger(1)
    @Volatile private var sessionId: String? = null
    @Volatile private var protocolVersion = "2025-06-18"

    /** Connects if needed. If the server was restarted and forgot our session, reconnects once. */
    @Synchronized
    fun ensureConnected() {
        if (sessionId != null && runCatching { send(message("ping")) }.isSuccess) return
        sessionId = null
        val result = send(message("initialize", buildJsonObject {
            put("protocolVersion", protocolVersion)
            putJsonObject("capabilities") {} // this client offers no sampling/roots/elicitation
            putJsonObject("clientInfo") { put("name", "foodflow-backend"); put("version", "1.0.0") }
        })).result()
        protocolVersion = result["protocolVersion"]?.jsonPrimitive?.content ?: protocolVersion
        post(buildJsonObject { put("jsonrpc", "2.0"); put("method", "notifications/initialized") })
    }

    /** Builds a JSON-RPC request. Separate from [send] so the caller can show it before it goes out. */
    fun message(method: String, params: JsonObject = JsonObject(emptyMap())) = buildJsonObject {
        put("jsonrpc", "2.0")
        put("id", ids.getAndIncrement())
        put("method", method)
        put("params", params)
    }

    fun toolCall(name: String, arguments: JsonObject) =
        message("tools/call", buildJsonObject { put("name", name); put("arguments", arguments) })

    fun listTools(request: JsonObject): Reply<List<McpTool>> {
        val response = send(request)
        return Reply(response.result()["tools"]!!.jsonArray.map { t ->
            val o = t.jsonObject
            McpTool(
                name = o["name"]!!.jsonPrimitive.content,
                description = o["description"]?.jsonPrimitive?.content ?: "",
                inputSchema = o["inputSchema"]!!.jsonObject,
            )
        }, response)
    }

    fun callTool(request: JsonObject): Reply<McpToolResult> {
        val response = send(request)
        val result = response.result()
        val text = result["content"]?.jsonArray.orEmpty()
            .map { it.jsonObject }
            .filter { it["type"]?.jsonPrimitive?.content == "text" }
            .joinToString("\n") { it["text"]!!.jsonPrimitive.content }
        return Reply(McpToolResult(text, result["isError"]?.jsonPrimitive?.booleanOrNull ?: false), response)
    }

    // ---- JSON-RPC plumbing ----------------------------------------------------------------------

    private fun send(request: JsonObject): JsonObject {
        val response = Json.parseToJsonElement(post(request)).jsonObject
        response["error"]?.let { throw McpException(it.jsonObject["message"]?.jsonPrimitive?.content ?: it.toString()) }
        return response
    }

    private fun JsonObject.result() = this["result"]!!.jsonObject

    private fun post(message: JsonObject): String {
        val req = Request.Builder()
            .url(serverUrl)
            .post(message.toString().toRequestBody("application/json".toMediaType()))
            .header("Accept", "application/json, text/event-stream")
            .header("MCP-Protocol-Version", protocolVersion)
            .apply { sessionId?.let { header("Mcp-Session-Id", it) } }
            .build()
        return http.newCall(req).execute().use { res ->
            val text = res.body?.string().orEmpty()
            if (!res.isSuccessful) throw McpException("HTTP ${res.code}: $text")
            res.header("Mcp-Session-Id")?.let { sessionId = it }
            text
        }
    }
}

class McpException(message: String) : Exception(message)
