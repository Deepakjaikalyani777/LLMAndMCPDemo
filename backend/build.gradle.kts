plugins {
    id("org.jetbrains.kotlin.jvm")
    id("org.jetbrains.kotlin.plugin.serialization")
    application
}

kotlin { jvmToolchain(17) }

dependencies {
    implementation(project(":shared"))
    // --- the LLM: official Anthropic SDK (Java, works from Kotlin) ---
    implementation("com.anthropic:anthropic-java:2.34.0")
    // --- the MCP client: plain HTTP + JSON-RPC, written by hand in mcp/McpClient.kt ---
    implementation("com.squareup.okhttp3:okhttp:4.12.0")

    testImplementation(kotlin("test"))
    testImplementation(project(":mcp-server")) // tests run against the real MCP server
}

application {
    mainClass.set("com.example.foodflow.backend.MainKt")
}

// So the backend finds local.properties in the project root.
tasks.named<JavaExec>("run") { workingDir = rootDir }

tasks.test { useJUnitPlatform() }
