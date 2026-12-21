package com.example.foodflow.ui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.Extension
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.rounded.Psychology
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import com.example.foodflow.shared.Actor

val Ink = Color(0xFF11131A)
val Panel = Color(0xFF1B1E28)
val PanelHigh = Color(0xFF262A37)
val TextMain = Color(0xFFF1F3F8)
val TextSoft = Color(0xFFB3B9C9)
val ErrorRed = Color(0xFFFF7A70)

/** One colour per player, used everywhere: boxes, packets, step titles and the timeline. */
val Actor.color: Color
    get() = when (this) {
        Actor.PHONE -> Color(0xFF63B3FF)
        Actor.BACKEND -> Color(0xFFFFB85C)
        Actor.LLM -> Color(0xFFC09CFF)
        Actor.MCP -> Color(0xFF55DBA0)
    }

val Actor.label: String
    get() = when (this) {
        Actor.PHONE -> "App"
        Actor.BACKEND -> "Backend"
        Actor.LLM -> "LLM"
        Actor.MCP -> "MCP server"
    }

/** The whole architecture in one line each. */
val Actor.job: String
    get() = when (this) {
        Actor.PHONE -> "Asks and shows"
        Actor.BACKEND -> "Runs every step"
        Actor.LLM -> "Thinks and writes"
        Actor.MCP -> "Fetches the facts"
    }

val Actor.icon: ImageVector
    get() = when (this) {
        Actor.PHONE -> Icons.Rounded.PhoneAndroid
        Actor.BACKEND -> Icons.Rounded.Dns
        Actor.LLM -> Icons.Rounded.Psychology
        Actor.MCP -> Icons.Rounded.Extension
    }

@Composable
fun FoodFlowTheme(content: @Composable () -> Unit) = MaterialTheme(
    colorScheme = darkColorScheme(
        primary = Actor.BACKEND.color, onPrimary = Ink,
        background = Ink, onBackground = TextMain,
        surface = Ink, onSurface = TextMain, onSurfaceVariant = TextSoft,
        surfaceContainerLow = Panel, surfaceContainer = Panel, surfaceContainerHigh = PanelHigh,
        outline = Color(0xFF4A5063), error = ErrorRed,
    ),
    content = content,
)
