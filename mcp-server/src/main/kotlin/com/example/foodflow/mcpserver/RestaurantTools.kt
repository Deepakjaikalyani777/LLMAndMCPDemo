package com.example.foodflow.mcpserver

import com.example.foodflow.mcpserver.RestaurantRepository.Restaurant
import com.example.foodflow.mcpserver.RestaurantRepository.SortBy
import kotlinx.serialization.json.*

/**
 * The TOOLS this MCP server exposes.
 *
 * Each tool = name + human description + JSON Schema for its input.
 * The description is written FOR THE LLM: it is the only thing the model reads to decide
 * whether and how to call the tool. Good descriptions = good tool use.
 */
class RestaurantTools(private val repo: RestaurantRepository) {

    data class Outcome(val text: String, val isError: Boolean = false)

    private class ToolDef(
        val name: String,
        val title: String,
        val description: String,
        val schema: JsonObject,
        val run: (JsonObject) -> Outcome,
    )

    private val tools = listOf(
        ToolDef(
            name = "search_restaurants",
            title = "Search restaurants",
            description = "Find restaurants by dish, cuisine or restaurant name, optionally within a city and area. " +
                "Returns id, rating, price for two and delivery time, sorted best match first.",
            schema = schema(
                "query" to prop("string", "One dish, cuisine or restaurant name, e.g. pizza"),
                "city" to prop("string", "City name, e.g. Bangalore"),
                "area" to prop("string", "Neighbourhood, e.g. Indiranagar"),
                "sort_by" to buildJsonObject {
                    put("type", "string")
                    put("description", "Use rating for 'best', price for 'cheap', delivery_time for 'fast'. Default: rating")
                    putJsonArray("enum") { SortBy.entries.forEach { add(it.name.lowercase()) } }
                },
                "max_price_for_two" to prop("integer", "Upper limit in INR for two people"),
                required = listOf("query"),
            ),
            run = ::search,
        ),
        ToolDef(
            name = "get_menu",
            title = "Get menu",
            description = "Get the menu with prices for one restaurant. Needs the restaurant_id from search_restaurants.",
            schema = schema("restaurant_id" to prop("string", "Restaurant id, e.g. R101"), required = listOf("restaurant_id")),
            run = ::menu,
        ),
        ToolDef(
            name = "get_reviews",
            title = "Get reviews",
            description = "Get customer reviews for one restaurant. Needs the restaurant_id from search_restaurants.",
            schema = schema("restaurant_id" to prop("string", "Restaurant id, e.g. R101"), required = listOf("restaurant_id")),
            run = ::reviews,
        ),
        ToolDef(
            name = "get_offers",
            title = "Get offers",
            description = "List current discounts and offers at restaurants in a city.",
            schema = schema("city" to prop("string", "City name, e.g. Bangalore"), required = listOf("city")),
            run = ::offers,
        ),
    ).associateBy { it.name }

    fun has(name: String) = name in tools

    /** Result of tools/list: what the backend will forward to the LLM. */
    fun definitions(): JsonArray = buildJsonArray {
        tools.values.forEach { t ->
            addJsonObject {
                put("name", t.name)
                put("title", t.title)
                put("description", t.description)
                put("inputSchema", t.schema)
            }
        }
    }

    fun call(name: String, args: JsonObject): Outcome = try {
        tools.getValue(name).run(args)
    } catch (e: IllegalArgumentException) {
        Outcome("Error: ${e.message}", isError = true)
    }

    // ---- tool implementations -------------------------------------------------------------

    private fun search(a: JsonObject): Outcome {
        val sort = a.str("sort_by")?.let { s ->
            requireNotNull(SortBy.entries.firstOrNull { it.name.equals(s, true) }) { "Unknown sort_by '$s'." }
        } ?: SortBy.RATING
        val found = repo.search(
            a.req("query"), a.str("city"), a.str("area"), sort,
            (a["max_price_for_two"] as? JsonPrimitive)?.intOrNull,
        )
        return json {
            put("count", found.size)
            putJsonArray("restaurants") { found.take(5).forEach { add(it.summary()) } }
        }
    }

    private fun menu(a: JsonObject): Outcome {
        val r = restaurant(a)
        return json {
            put("restaurant", r.name)
            putJsonArray("menu") {
                r.menu.forEach {
                    addJsonObject { put("item", it.name); put("price_inr", it.priceInr); put("veg", it.veg); put("bestseller", it.bestseller) }
                }
            }
        }
    }

    private fun reviews(a: JsonObject): Outcome {
        val r = restaurant(a)
        return json {
            put("restaurant", r.name)
            put("rating", r.rating)
            putJsonArray("reviews") { r.reviews.forEach { addJsonObject { put("stars", it.stars); put("text", it.text) } } }
        }
    }

    private fun offers(a: JsonObject): Outcome = json {
        putJsonArray("offers") {
            repo.withOffers(a.req("city")).forEach {
                addJsonObject { put("restaurant", it.name); put("area", it.area); put("offer", it.offer) }
            }
        }
    }

    // ---- helpers ------------------------------------------------------------------------------

    private fun Restaurant.summary() = buildJsonObject {
        put("id", id)
        put("name", name)
        put("area", area)
        put("city", city)
        put("rating", rating)
        put("votes", votes)
        put("price_for_two_inr", priceForTwoInr)
        put("delivery_minutes", deliveryMinutes)
        put("bestseller", menu.firstOrNull { it.bestseller }?.name)
    }

    private fun restaurant(a: JsonObject) =
        requireNotNull(repo.find(a.req("restaurant_id"))) { "Unknown restaurant_id '${a.req("restaurant_id")}'." }

    private fun json(build: JsonObjectBuilder.() -> Unit) = Outcome(buildJsonObject(build).toString())

    private fun JsonObject.str(key: String) = (this[key] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
    private fun JsonObject.req(key: String) = requireNotNull(str(key)) { "Missing required argument '$key'." }

    private fun prop(type: String, description: String) = buildJsonObject {
        put("type", type); put("description", description)
    }

    private fun schema(vararg props: Pair<String, JsonObject>, required: List<String> = emptyList()) = buildJsonObject {
        put("type", "object")
        putJsonObject("properties") { props.forEach { (k, v) -> put(k, v) } }
        putJsonArray("required") { required.forEach { add(it) } }
    }
}
