package com.example.foodflow.mcpserver

import kotlinx.serialization.json.*

/**
 * The protocol brain of the MCP server: a tiny JSON-RPC 2.0 dispatcher.
 *
 * MCP methods implemented:
 *   initialize                 -> handshake: versions + capabilities + server info
 *   notifications/initialized  -> client says "I'm ready" (notification, no reply)
 *   ping                       -> liveness
 *   tools/list                 -> "what can you do?"  (name + description + JSON Schema per tool)
 *   tools/call                 -> "do this one"       (name + arguments -> content)
 *
 * Note what is NOT here: no LLM, no prompts, no API keys. The server only knows restaurants.
 */
class McpServer(private val tools: RestaurantTools) {

    data class Result(val response: String?, val isInitialize: Boolean)

    fun handle(raw: String): Result {
        val msg = try {
            Json.parseToJsonElement(raw).jsonObject
        } catch (e: Exception) {
            return Result(error(JsonNull, -32700, "Parse error"), false)
        }
        val id = msg["id"]
        val method = msg["method"]?.jsonPrimitive?.contentOrNull
            ?: return Result(error(id ?: JsonNull, -32600, "Invalid Request"), false)
        val params = msg["params"] as? JsonObject ?: JsonObject(emptyMap())

        // Notifications have no id and never get a response.
        if (id == null) return Result(null, false)

        val response = when (method) {
            "initialize" -> success(id, initializeResult(params))
            "ping" -> success(id, JsonObject(emptyMap()))
            "tools/list" -> success(id, buildJsonObject { put("tools", tools.definitions()) })
            "tools/call" -> callTool(id, params)
            else -> error(id, -32601, "Method not found: $method")
        }
        return Result(response, method == "initialize")
    }

    private fun initializeResult(params: JsonObject) = buildJsonObject {
        // Echo the client's version if we support it, else offer ours.
        val asked = params["protocolVersion"]?.jsonPrimitive?.contentOrNull
        put("protocolVersion", if (asked in SUPPORTED_VERSIONS) asked else SUPPORTED_VERSIONS.first())
        putJsonObject("capabilities") {
            putJsonObject("tools") { put("listChanged", false) }
        }
        putJsonObject("serverInfo") {
            put("name", "foodflow-restaurants")
            put("title", "FoodFlow Restaurant Server (Zomato-style demo)")
            put("version", "1.0.0")
        }
        put("instructions", "Tools for finding restaurants, menus, reviews and offers. All data is fictional sample data.")
    }

    private fun callTool(id: JsonElement, params: JsonObject): String {
        val name = params["name"]?.jsonPrimitive?.contentOrNull
            ?: return error(id, -32602, "Missing tool name")
        val args = params["arguments"] as? JsonObject ?: JsonObject(emptyMap())
        if (!tools.has(name)) return error(id, -32602, "Unknown tool: $name")

        // Business failures (unknown restaurant, missing argument...) are NOT protocol errors.
        // They come back as a normal result with isError=true so the LLM can read them and recover.
        val outcome = tools.call(name, args)
        return success(id, buildJsonObject {
            putJsonArray("content") {
                addJsonObject {
                    put("type", "text")
                    put("text", outcome.text)
                }
            }
            put("isError", outcome.isError)
        })
    }

    private fun success(id: JsonElement, result: JsonElement) = buildJsonObject {
        put("jsonrpc", "2.0"); put("id", id); put("result", result)
    }.toString()

    private fun error(id: JsonElement, code: Int, message: String) = buildJsonObject {
        put("jsonrpc", "2.0"); put("id", id)
        putJsonObject("error") { put("code", code); put("message", message) }
    }.toString()

    companion object {
        val SUPPORTED_VERSIONS = listOf("2025-06-18", "2025-03-26")
    }
}
