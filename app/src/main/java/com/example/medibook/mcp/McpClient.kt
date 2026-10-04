package com.example.medibook.mcp

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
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

/**
 * MCP CLIENT - the app's "universal adapter" to any MCP server.
 *
 * It speaks JSON-RPC 2.0 over Streamable HTTP. Three moments matter:
 *   1. connect()   -> initialize + notifications/initialized   (handshake, once)
 *   2. listTools() -> tools/list                                (discovery, once)
 *   3. callTool()  -> tools/call                                (execution, whenever the LLM asks)
 *
 * The client never decides WHICH tool to call. The LLM decides; the client just carries the call.
 */
class McpClient(
    private val serverUrl: String,
    private val log: (direction: String, json: String) -> Unit = { _, _ -> },
) {
    private val http = OkHttpClient.Builder().readTimeout(30, TimeUnit.SECONDS).build()
    private val ids = AtomicInteger(1)
    private var sessionId: String? = null
    private var protocolVersion = "2025-06-18"

    var serverName: String = "?"
        private set

    suspend fun connect() {
        val result = request("initialize", buildJsonObject {
            put("protocolVersion", protocolVersion)
            putJsonObject("capabilities") {} // this client offers no sampling/roots/elicitation
            putJsonObject("clientInfo") { put("name", "medibook-android"); put("version", "1.0.0") }
        })
        protocolVersion = result["protocolVersion"]?.jsonPrimitive?.content ?: protocolVersion
        serverName = result["serverInfo"]?.jsonObject?.get("name")?.jsonPrimitive?.content ?: "?"
        notify("notifications/initialized")
    }

    suspend fun listTools(): List<McpTool> =
        request("tools/list")["tools"]!!.jsonArray.map { t ->
            val o = t.jsonObject
            McpTool(
                name = o["name"]!!.jsonPrimitive.content,
                description = o["description"]?.jsonPrimitive?.content ?: "",
                inputSchema = o["inputSchema"]!!.jsonObject,
            )
        }

    suspend fun callTool(name: String, arguments: JsonObject): McpToolResult {
        val result = request("tools/call", buildJsonObject {
            put("name", name)
            put("arguments", arguments)
        })
        val text = result["content"]?.jsonArray.orEmpty()
            .mapNotNull { it.jsonObject.takeIf { c -> c["type"]?.jsonPrimitive?.content == "text" } }
            .joinToString("\n") { it["text"]!!.jsonPrimitive.content }
        return McpToolResult(text, result["isError"]?.jsonPrimitive?.booleanOrNull ?: false)
    }

    // ---- JSON-RPC plumbing ----------------------------------------------------------------------

    private suspend fun request(method: String, params: JsonObject = JsonObject(emptyMap())): JsonObject {
        val body = buildJsonObject {
            put("jsonrpc", "2.0")
            put("id", ids.getAndIncrement())
            put("method", method)
            put("params", params)
        }
        val response = Json.parseToJsonElement(post(body)).jsonObject
        response["error"]?.let { throw McpException(it.jsonObject["message"]?.jsonPrimitive?.content ?: it.toString()) }
        return response["result"]!!.jsonObject
    }

    private suspend fun notify(method: String) {
        post(buildJsonObject { put("jsonrpc", "2.0"); put("method", method) })
    }

    private suspend fun post(message: JsonObject): String = withContext(Dispatchers.IO) {
        log("App → MCP server", message.toString())
        val req = Request.Builder()
            .url(serverUrl)
            .post(message.toString().toRequestBody("application/json".toMediaType()))
            .header("Accept", "application/json, text/event-stream")
            .header("MCP-Protocol-Version", protocolVersion)
            .apply { sessionId?.let { header("Mcp-Session-Id", it) } }
            .build()
        http.newCall(req).execute().use { res ->
            res.header("Mcp-Session-Id")?.let { sessionId = it }
            val text = res.body?.string().orEmpty()
            if (!res.isSuccessful) throw McpException("HTTP ${res.code}: $text")
            if (text.isNotEmpty()) log("MCP server → App", text)
            text
        }
    }
}

class McpException(message: String) : Exception(message)
