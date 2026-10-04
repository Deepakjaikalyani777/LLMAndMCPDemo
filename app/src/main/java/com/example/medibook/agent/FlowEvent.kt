package com.example.medibook.agent

/**
 * One step of the "under the hood" timeline shown in the app's Flow tab.
 * Reading these in order is the best way to understand who does what.
 */
data class FlowEvent(val actor: Actor, val title: String, val detail: String = "") {
    enum class Actor(val emoji: String, val label: String) {
        USER("🙋", "User"),
        APP("📱", "App (MCP host)"),
        LLM("🧠", "Claude (LLM)"),
        MCP("🔌", "MCP server"),
        ERROR("⚠️", "Error"),
    }
}
