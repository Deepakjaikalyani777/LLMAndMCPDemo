pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "FoodFlow"
include(":app")        // Android app  = the screen. Sends the question, animates what happens.
include(":backend")    // Kotlin/JVM   = agent loop + MCP CLIENT + the only holder of the LLM API key
include(":mcp-server") // Kotlin/JVM   = MCP SERVER (restaurant tools + data)
include(":shared")     // The small JSON contract between :app and :backend
