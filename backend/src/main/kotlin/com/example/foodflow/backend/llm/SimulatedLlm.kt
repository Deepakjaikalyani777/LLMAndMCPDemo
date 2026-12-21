package com.example.foodflow.backend.llm

import com.example.foodflow.backend.mcp.McpTool
import kotlinx.serialization.json.*
import java.util.UUID

/**
 * A stand-in for when there is no API key, so the whole flow can be watched offline and for free.
 *
 * This is NOT artificial intelligence: it is a handful of keyword rules that imitate the two kinds of reply
 * a real LLM gives. Everything around it (backend loop, MCP calls, data) is the real thing.
 * The app labels it as simulated.
 */
class SimulatedLlm(private val thinkingTimeMs: Long = 1200) : Llm {
    override val name = "Simulated LLM"
    override val model = "keyword rules, no AI"
    override val hostedAt = "Inside the backend"
    override val address = "no API key set"
    override val simulated = true

    /** Same body the real Claude would have been sent. */
    override fun requestJson(system: String, conversation: List<Turn>, tools: List<McpTool>) =
        claudeRequestJson(system, conversation, tools)

    override fun next(system: String, conversation: List<Turn>, tools: List<McpTool>): LlmReply {
        Thread.sleep(thinkingTimeMs)
        val question = (conversation.first() as Turn.User).text
        val calls = conversation.filterIsInstance<Turn.Assistant>().flatMap { it.reply.toolCalls }
        val lastResult = (conversation.last() as? Turn.ToolResults)?.results?.single()
            ?: return firstMove(question)

        if (lastResult.isError) return say("Sorry, I couldn't look that up. ${lastResult.text}")
        val data = Json.parseToJsonElement(lastResult.text).jsonObject
        val detailTool = detailTool(question)
        return when (calls.last().name) {
            "search_restaurants" -> {
                val found = data["restaurants"]!!.jsonArray.map { it.jsonObject }
                if (detailTool != null && found.isNotEmpty())
                    call(detailTool, "I found the restaurant's id. Now I can ask for the details the user wants.") {
                        put("restaurant_id", found.first().text("id"))
                    }
                else say(describeSearch(found))
            }
            "get_menu" -> say(data["menu"]!!.jsonArray.map { it.jsonObject }.joinToString("\n", "Here's the menu at ${data.text("restaurant")}:\n\n") {
                "• ${it.text("item")}: ₹${it.text("price_inr")}" + if (it["bestseller"]!!.jsonPrimitive.boolean) " (bestseller)" else ""
            })
            "get_reviews" -> say(data["reviews"]!!.jsonArray.map { it.jsonObject }.joinToString("\n", "${data.text("restaurant")} is rated ${data.text("rating")}★. People say:\n\n") {
                "• ${it.text("stars")}★ “${it.text("text")}”"
            })
            else -> {
                val offers = data["offers"]!!.jsonArray.map { it.jsonObject }
                say(if (offers.isEmpty()) "I couldn't find any offers there right now."
                else offers.joinToString("\n", "Current offers:\n\n") { "• ${it.text("restaurant")}, ${it.text("area")}: ${it.text("offer")}" })
            }
        }
    }

    private fun firstMove(question: String): LlmReply {
        val q = question.lowercase()
        val city = CITIES.firstOrNull { it in q }?.capitalized()
        val area = AREAS.firstOrNull { it in q }?.capitalized()
        val food = FOODS.firstOrNull { it in q }

        detailTool(question)?.let { tool ->
            val name = Regex("""\b(?:at|of|for|from)\s+(.+?)(?:\s+in\s+.+)?[?.!]*$""", RegexOption.IGNORE_CASE)
                .find(question)?.groupValues?.get(1)
                ?: return say("Which restaurant do you mean? Please include its name in your question.")
            return call("search_restaurants", "$tool needs a restaurant_id, and I only have a name. I'll search for it first.") {
                put("query", name)
                city?.let { put("city", it) }
            }
        }
        if ("offer" in q || "discount" in q || "deal" in q) {
            city ?: return say("Which city should I check for offers? Please include it in your question.")
            return call("get_offers", "The user wants discounts, which is what get_offers lists.") { put("city", city) }
        }
        if (food != null) {
            val sort = when {
                listOf("cheap", "budget", "affordable").any { it in q } -> "price"
                listOf("fast", "quick").any { it in q } -> "delivery_time"
                else -> "rating"
            }
            return call("search_restaurants", "The user wants $food${city?.let { " in $it" }.orEmpty()}. I don't know live restaurant data, so I need search_restaurants, sorted by $sort.") {
                put("query", food)
                city?.let { put("city", it) }
                area?.let { put("area", it) }
                put("sort_by", sort)
            }
        }
        return say(
            "I can help you find restaurants, menus, reviews and offers. Try “best pizza place in Bangalore”.\n\n" +
                "(I'm the simulated LLM, so I only understand food questions.)",
            "This isn't a question about restaurants that the tools can answer, so I'll reply directly.",
        )
    }

    private fun describeSearch(found: List<JsonObject>): String {
        val top = found.firstOrNull() ?: return "I couldn't find a match in the restaurant data. Try another dish or city."
        val rest = found.drop(1).take(2)
        return "I'd go with ${top.text("name")} in ${top.text("area")}. It's rated ${top.text("rating")}★ by ${top.text("votes")} people, " +
            "costs about ₹${top.text("price_for_two_inr")} for two, and is known for its ${top.text("bestseller")}." +
            if (rest.isEmpty()) "" else rest.joinToString("\n", "\n\nAlso worth a look:\n") {
                "• ${it.text("name")}, ${it.text("area")}: ${it.text("rating")}★, ₹${it.text("price_for_two_inr")} for two"
            }
    }

    private fun detailTool(question: String) = when {
        "menu" in question.lowercase() -> "get_menu"
        "review" in question.lowercase() -> "get_reviews"
        else -> null
    }

    private fun say(text: String, reasoning: String = "") = LlmReply(text, emptyList(), reasoning, json("end_turn") {
        addJsonObject { put("type", "text"); put("text", text) }
    })

    private fun call(tool: String, reasoning: String, args: JsonObjectBuilder.() -> Unit): LlmReply {
        val call = ToolCall("toolu_sim_${UUID.randomUUID().toString().take(8)}", tool, buildJsonObject(args))
        return LlmReply("", listOf(call), reasoning, json("tool_use") {
            addJsonObject { put("type", "tool_use"); put("id", call.id); put("name", tool); put("input", call.arguments) }
        })
    }

    private fun json(stopReason: String, content: JsonArrayBuilder.() -> Unit) = buildJsonObject {
        put("model", "simulated")
        put("role", "assistant")
        putJsonArray("content", content)
        put("stop_reason", stopReason)
    }.toString()

    private fun JsonObject.text(key: String) = this[key]?.jsonPrimitive?.contentOrNull ?: "?"
    private fun String.capitalized() = split(" ").joinToString(" ") { it.replaceFirstChar(Char::uppercase) }

    private companion object {
        val CITIES = listOf("bangalore", "bengaluru", "mumbai", "delhi")
        val AREAS = listOf("indiranagar", "koramangala", "hsr layout", "whitefield", "jayanagar", "bandra", "dadar", "hauz khas", "chandni chowk")
        val FOODS = listOf("pizza", "biryani", "burger", "dosa", "kebab", "vada pav", "south indian", "italian", "mughlai", "street food")
    }
}
