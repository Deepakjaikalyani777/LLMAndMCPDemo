plugins {
    id("org.jetbrains.kotlin.jvm")
    id("org.jetbrains.kotlin.plugin.serialization")
    application
}

kotlin { jvmToolchain(17) }

dependencies {
    // The ONLY dependency: JSON. The HTTP server is the JDK's built-in com.sun.net.httpserver,
    // so every byte of the MCP protocol is visible in this module - no framework magic.
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.8.1")
    testImplementation(kotlin("test"))
}

application {
    mainClass.set("com.example.foodflow.mcpserver.MainKt")
}

tasks.test { useJUnitPlatform() }
