package com.example.foodflow.backend

import com.example.foodflow.backend.agent.FoodAgent
import com.example.foodflow.backend.llm.ClaudeLlm
import com.example.foodflow.backend.llm.Llm
import com.example.foodflow.backend.llm.SimulatedLlm
import com.example.foodflow.backend.mcp.McpClient
import com.example.foodflow.shared.ChatRequest
import com.example.foodflow.shared.FlowJson
import com.example.foodflow.shared.Hosting
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import kotlinx.serialization.encodeToString
import java.io.File
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.URI
import java.util.Properties
import java.util.concurrent.Executors

/**
 * Entry point of the BACKEND.
 *
 *   GET  /api/info  -> where each part is hosted
 *   POST /api/chat  -> {"message": "..."}; answers with a live stream, one JSON FlowEvent per line
 *
 * Run it with:  ./gradlew :backend:run
 */
fun main() {
    val port = System.getenv("BACKEND_PORT")?.toIntOrNull() ?: 8090
    val mcpUrl = System.getenv("MCP_SERVER_URL") ?: "http://localhost:8080/mcp"
    val llm = apiKey()?.let { ClaudeLlm(it) } ?: SimulatedLlm()

    startBackend(port, llm, McpClient(mcpUrl))
    println("⚙️  Backend listening on http://localhost:$port")
    println("🧠 LLM: ${llm.name} (${llm.model}), hosted: ${llm.hostedAt}, ${llm.address}")
    println("🔌 MCP server: $mcpUrl")
    if (llm.simulated) println("   To use the real Claude, put ANTHROPIC_API_KEY=... in local.properties and restart.")
}

/** The key lives here, on the backend, and never in the Android app. */
private fun apiKey(): String? {
    val fromFile = File("local.properties").takeIf { it.exists() }
        ?.let { f -> Properties().apply { f.inputStream().use(::load) }.getProperty("ANTHROPIC_API_KEY") }
    return (System.getenv("ANTHROPIC_API_KEY") ?: fromFile)?.trim()?.takeIf { it.isNotEmpty() && !it.endsWith("...") }
}

/** Bound to loopback: the emulator (10.0.2.2) and `adb reverse` both reach it, the rest of your Wi-Fi can't. */
fun startBackend(port: Int, llm: Llm, mcp: McpClient): HttpServer {
    val agent = FoodAgent(llm, mcp)
    val server = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), port), 0)
    server.executor = Executors.newCachedThreadPool { r -> Thread(r).apply { isDaemon = true } }
    val mcpUri = URI(mcp.serverUrl)
    val hosting = Hosting(
        llmName = llm.name, llmModel = llm.model, llmHostedAt = llm.hostedAt, llmAddress = llm.address, llmSimulated = llm.simulated,
        backendHostedAt = "Your laptop", backendAddress = "localhost:${server.address.port}",
        mcpHostedAt = if (mcpUri.host in setOf("localhost", "127.0.0.1")) "Your laptop" else "Remote server",
        mcpAddress = mcpUri.authority,
    )

    server.route("/api/info", "GET") { ex ->
        ex.send(200, "application/json", FlowJson.encodeToString(hosting))
    }
    server.route("/api/chat", "POST") { ex ->
        val body = ex.requestBody.readNBytes(MAX_BODY_BYTES).decodeToString()
        val question = runCatching { FlowJson.decodeFromString<ChatRequest>(body).message.trim() }.getOrDefault("")
        if (question.isEmpty() || question.length > MAX_QUESTION) {
            ex.send(400, "text/plain", "Send {\"message\": \"...\"} with 1 to $MAX_QUESTION characters.")
            return@route
        }
        println("\n📱 $question")
        ex.responseHeaders.add("Content-Type", "application/x-ndjson")
        ex.sendResponseHeaders(200, 0) // 0 = unknown length, stream it
        ex.responseBody.use { out ->
            agent.answer(question, "POST /api/chat\n\n$body") { event ->
                println("   ${event.from} → ${event.to}: ${event.title}")
                out.write((FlowJson.encodeToString(event) + "\n").encodeToByteArray())
                out.flush()
            }
        }
    }
    server.start()
    return server
}

private const val MAX_QUESTION = 500
private const val MAX_BODY_BYTES = 8_192

private fun HttpServer.route(path: String, method: String, handler: (HttpExchange) -> Unit) {
    createContext(path) { ex ->
        try {
            if (ex.requestMethod == method) handler(ex) else ex.send(405, "text/plain", "Use $method")
        } catch (e: IOException) {
            println("   (the app disconnected)")
        } catch (e: Exception) {
            e.printStackTrace()
            runCatching { ex.send(500, "text/plain", "Internal error") }
        } finally {
            ex.close()
        }
    }
}

private fun HttpExchange.send(code: Int, type: String, text: String) {
    val bytes = text.encodeToByteArray()
    responseHeaders.add("Content-Type", type)
    sendResponseHeaders(code, bytes.size.toLong())
    responseBody.use { it.write(bytes) }
}
