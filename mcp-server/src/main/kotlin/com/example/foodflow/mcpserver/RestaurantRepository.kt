package com.example.foodflow.mcpserver

/**
 * The "real world" behind the MCP server. At Zomato this would be their restaurant database.
 * Here it is made-up sample data: the restaurants, ratings, prices and reviews are fictional.
 */
class RestaurantRepository {

    data class MenuItem(val name: String, val priceInr: Int, val veg: Boolean, val bestseller: Boolean = false)
    data class Review(val stars: Int, val text: String)

    data class Restaurant(
        val id: String,
        val name: String,
        val area: String,
        val city: String,
        val cuisines: List<String>,
        val rating: Double,
        val votes: Int,
        val priceForTwoInr: Int,
        val deliveryMinutes: Int,
        val menu: List<MenuItem>,
        val reviews: List<Review>,
        val offer: String? = null,
    )

    enum class SortBy { RATING, PRICE, DELIVERY_TIME }

    private fun veg(name: String, price: Int, best: Boolean = false) = MenuItem(name, price, true, best)
    private fun nonVeg(name: String, price: Int, best: Boolean = false) = MenuItem(name, price, false, best)

    val restaurants = listOf(
        Restaurant("R101", "Napoli Embers", "Indiranagar", "Bangalore", listOf("Pizza", "Italian"), 4.8, 5120, 1400, 38,
            listOf(veg("Margherita Pizza", 480, true), veg("Truffle Mushroom Pizza", 690), nonVeg("Pepperoni Pizza", 720, true), veg("Tiramisu", 340)),
            listOf(Review(5, "Airy, blistered crust. The margherita is the one to order."), Review(4, "Great pizza, long wait on weekends.")),
            "20% off on orders above ₹999"),
        Restaurant("R102", "The Dough Society", "Koramangala", "Bangalore", listOf("Pizza", "Cafe"), 4.6, 3890, 1100, 32,
            listOf(veg("Four Cheese Pizza", 560, true), nonVeg("BBQ Chicken Pizza", 590), veg("Garlic Knots", 220)),
            listOf(Review(5, "Sourdough base is superb."), Review(4, "Cosy place, friendly staff.")),
            "Free garlic knots with any large pizza"),
        Restaurant("R103", "Slice Junction", "HSR Layout", "Bangalore", listOf("Pizza", "Fast Food"), 4.2, 6410, 600, 24,
            listOf(veg("Paneer Tikka Pizza", 299, true), veg("Corn & Cheese Pizza", 249), nonVeg("Chicken Keema Pizza", 349)),
            listOf(Review(4, "Cheap, quick and filling."), Review(4, "Best value pizza in HSR."))),
        Restaurant("R104", "Crust & Coal", "Whitefield", "Bangalore", listOf("Pizza", "Italian"), 4.4, 2075, 1250, 41,
            listOf(veg("Burrata Pizza", 650, true), nonVeg("Smoked Chicken Pizza", 620)),
            listOf(Review(4, "Coal-fired flavour is the real thing."))),
        Restaurant("R105", "Nawab's Handi", "Indiranagar", "Bangalore", listOf("Biryani", "Mughlai"), 4.5, 7230, 700, 35,
            listOf(nonVeg("Chicken Dum Biryani", 320, true), nonVeg("Mutton Biryani", 420), veg("Paneer Biryani", 280)),
            listOf(Review(5, "Fragrant rice, generous portions.")), "Flat ₹100 off on biryani handis"),
        Restaurant("R106", "Biryani Ginti", "Indiranagar", "Bangalore", listOf("Biryani", "Andhra"), 4.1, 4105, 450, 28,
            listOf(nonVeg("Andhra Chicken Biryani", 230, true), veg("Veg Biryani", 180)),
            listOf(Review(4, "Spicy and easy on the wallet."))),
        Restaurant("R107", "Filter & Ghee", "Jayanagar", "Bangalore", listOf("South Indian", "Dosa"), 4.7, 9860, 300, 22,
            listOf(veg("Benne Masala Dosa", 110, true), veg("Idli Vada", 80), veg("Filter Coffee", 40, true)),
            listOf(Review(5, "Crisp dosa, perfect coffee."))),
        Restaurant("R108", "Patty Parade", "Koramangala", "Bangalore", listOf("Burger", "Fast Food"), 4.3, 3320, 650, 27,
            listOf(nonVeg("Smash Burger", 290, true), veg("Crispy Paneer Burger", 240)),
            listOf(Review(4, "Juicy smash patties."))),
        Restaurant("R201", "Bandra Brick Oven", "Bandra", "Mumbai", listOf("Pizza", "Italian"), 4.7, 4480, 1500, 36,
            listOf(veg("Burrata Margherita", 680, true), nonVeg("Prosciutto Pizza", 820)),
            listOf(Review(5, "Feels like a trattoria."))),
        Restaurant("R202", "Dadar Vada House", "Dadar", "Mumbai", listOf("Street Food", "Maharashtrian"), 4.6, 8800, 200, 18,
            listOf(veg("Vada Pav", 35, true), veg("Misal Pav", 90)),
            listOf(Review(5, "Spicy, hot and fresh all day."))),
        Restaurant("R301", "Hauz Pizza Lab", "Hauz Khas", "Delhi", listOf("Pizza", "Cafe"), 4.5, 2950, 1200, 34,
            listOf(veg("Pesto Pizza", 540, true), nonVeg("Butter Chicken Pizza", 580)),
            listOf(Review(4, "Butter chicken pizza works, surprisingly."))),
        Restaurant("R302", "Chandni Kebab Co.", "Chandni Chowk", "Delhi", listOf("Kebab", "Mughlai"), 4.6, 6720, 650, 30,
            listOf(nonVeg("Galouti Kebab", 360, true), veg("Dahi Kebab", 260)),
            listOf(Review(5, "Melt-in-the-mouth galouti."))),
    )

    fun find(id: String) = restaurants.firstOrNull { it.id.equals(id, ignoreCase = true) }

    /** Matches [query] against restaurant names, cuisines and menu items. */
    fun search(query: String, city: String?, area: String?, sortBy: SortBy, maxPriceForTwo: Int?): List<Restaurant> {
        val q = query.trim().removeSuffix("s")
        return restaurants
            .filter { r ->
                r.name.contains(q, true) || r.cuisines.any { it.contains(q, true) } || r.menu.any { it.name.contains(q, true) }
            }
            .filter { city.isNullOrBlank() || it.city.equals(canonicalCity(city), true) }
            .filter { area.isNullOrBlank() || it.area.contains(area, true) }
            .filter { maxPriceForTwo == null || it.priceForTwoInr <= maxPriceForTwo }
            .sortedWith(
                when (sortBy) {
                    SortBy.RATING -> compareByDescending { it.rating }
                    SortBy.PRICE -> compareBy { it.priceForTwoInr }
                    SortBy.DELIVERY_TIME -> compareBy { it.deliveryMinutes }
                }
            )
    }

    fun withOffers(city: String) = restaurants.filter { it.offer != null && it.city.equals(canonicalCity(city), true) }

    private fun canonicalCity(city: String) = when (city.trim().lowercase()) {
        "bengaluru", "blr" -> "Bangalore"
        "bombay" -> "Mumbai"
        "new delhi" -> "Delhi"
        else -> city.trim()
    }
}
