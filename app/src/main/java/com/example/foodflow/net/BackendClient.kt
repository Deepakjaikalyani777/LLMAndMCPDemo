package com.example.foodflow.net

import com.example.foodflow.BuildConfig
import com.example.foodflow.shared.ChatRequest
import com.example.foodflow.shared.FlowEvent
import com.example.foodflow.shared.FlowJson
import com.example.foodflow.shared.Hosting
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * The app's ONLY connection to the outside world: its own backend.
 * It doesn't know which LLM is used or that MCP exists.
 */
class BackendClient {
    private val http = OkHttpClient.Builder()
        .connectTimeout(3, TimeUnit.SECONDS)
        .readTimeout(5, TimeUnit.MINUTES) // the LLM may think for a while between two events
        .build()

    /** The emulator sees the laptop as 10.0.2.2. A USB phone with `adb reverse` sees it as localhost. */
    private val candidates =
        if (BuildConfig.BACKEND_URL.isNotBlank()) listOf(BuildConfig.BACKEND_URL.trimEnd('/'))
        else listOf("http://10.0.2.2:8090", "http://localhost:8090")

    @Volatile private var baseUrl = candidates.first()

    /** Finds the backend and asks it where everything is hosted. */
    suspend fun connect(): Hosting = withContext(Dispatchers.IO) {
        var last: Exception? = null
        for (url in candidates) {
            try {
                http.newCall(Request.Builder().url("$url/api/info").build()).execute().use { res ->
                    if (!res.isSuccessful) throw IOException("HTTP ${res.code}")
                    val hosting = FlowJson.decodeFromString<Hosting>(res.body!!.string())
                    baseUrl = url
                    return@withContext hosting
                }
            } catch (e: Exception) {
                last = e
            }
        }
        throw last!!
    }

    /** Sends the question and streams back every step, live, one JSON object per line. */
    fun ask(question: String): Flow<FlowEvent> = callbackFlow {
        val body = FlowJson.encodeToString(ChatRequest(question)).toRequestBody("application/json".toMediaType())
        val call = http.newCall(Request.Builder().url("$baseUrl/api/chat").post(body).build())
        launch(Dispatchers.IO) {
            try {
                call.execute().use { res ->
                    if (!res.isSuccessful) throw IOException(res.body?.string() ?: "HTTP ${res.code}")
                    val lines = res.body!!.source()
                    while (true) send(FlowJson.decodeFromString<FlowEvent>(lines.readUtf8Line() ?: break))
                }
                close()
            } catch (e: IOException) {
                close(e)
            }
        }
        awaitClose { call.cancel() }
    }
}
