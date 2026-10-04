package com.example.medibook.server

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.util.UUID

/**
 * Entry point of the MCP SERVER.
 *
 * Transport = "Streamable HTTP" (MCP spec 2025-06-18), simplified:
 *   - The client POSTs one JSON-RPC message to /mcp.
 *   - A request (has "id")        -> we answer 200 + JSON-RPC response (application/json).
 *   - A notification (no "id")    -> we answer 202 Accepted, empty body.
 *   - On "initialize" we hand out an Mcp-Session-Id header the client must echo back.
 *
 * Run it with:  ./gradlew :mcp-server:run
 */
fun main() {
    val port = System.getenv("PORT")?.toIntOrNull() ?: 8080
    val mcp = McpServer(ClinicTools(ClinicRepository()))
    val sessions = mutableSetOf<String>()

    val http = HttpServer.create(InetSocketAddress("0.0.0.0", port), 0)
    http.createContext("/mcp") { ex ->
        try {
            handle(ex, mcp, sessions)
        } catch (t: Throwable) {
            t.printStackTrace()
            ex.reply(500, """{"error":"${t.message}"}""")
        } finally {
            ex.close()
        }
    }
    http.start()
    println("🩺 MediBook MCP server listening on http://localhost:$port/mcp")
    println("   (Android emulator reaches it at http://10.0.2.2:$port/mcp)")
}

private fun handle(ex: HttpExchange, mcp: McpServer, sessions: MutableSet<String>) {
    if (ex.requestMethod != "POST") {
        // GET would open a server->client SSE stream; this demo server never pushes, so we say no.
        ex.reply(405, "")
        return
    }
    val body = ex.requestBody.readBytes().decodeToString()
    val sessionHeader = ex.requestHeaders.getFirst("Mcp-Session-Id")
    log("⬅️  CLIENT → SERVER", body)

    val result = mcp.handle(body)

    if (result.isInitialize) {
        val id = UUID.randomUUID().toString()
        sessions += id
        ex.responseHeaders.add("Mcp-Session-Id", id)
    } else if (sessionHeader == null || sessionHeader !in sessions) {
        ex.reply(400, """{"jsonrpc":"2.0","id":null,"error":{"code":-32000,"message":"Missing or unknown Mcp-Session-Id. Call initialize first."}}""")
        return
    }

    if (result.response == null) {
        ex.reply(202, "") // it was a notification: nothing to say back
    } else {
        log("➡️  SERVER → CLIENT", result.response)
        ex.responseHeaders.add("Content-Type", "application/json")
        ex.reply(200, result.response)
    }
}

private fun HttpExchange.reply(code: Int, text: String) {
    val bytes = text.encodeToByteArray()
    sendResponseHeaders(code, if (bytes.isEmpty()) -1 else bytes.size.toLong())
    if (bytes.isNotEmpty()) responseBody.use { it.write(bytes) }
}

private fun log(direction: String, json: String) {
    println("\n$direction\n${json.take(1500)}")
}
