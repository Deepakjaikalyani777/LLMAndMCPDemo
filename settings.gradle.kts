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

rootProject.name = "MediBook"
include(":app")        // Android app  = MCP HOST + MCP CLIENT + talks to the LLM
include(":mcp-server") // Kotlin/JVM   = MCP SERVER (clinic tools + data)
