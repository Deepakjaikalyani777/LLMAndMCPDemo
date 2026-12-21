package com.example.foodflow.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.width
import com.example.foodflow.shared.Actor
import com.example.foodflow.shared.FlowEvent
import com.example.foodflow.shared.Hosting
import com.example.foodflow.shared.StepKind
import kotlin.math.roundToInt

private val StageHeight = 330.dp

/**
 * The map. The backend sits in the middle because every message passes through it;
 * there is deliberately no line between the LLM and the MCP server.
 */
@Composable
fun Stage(
    hosting: Hosting?,
    event: FlowEvent?,
    /** Changes whenever the packet should travel again. */
    playKey: Any,
    waiting: Boolean,
    fast: Boolean,
    onTap: (Actor) -> Unit,
    modifier: Modifier = Modifier,
) {
    val travel = remember { Animatable(0f) }
    LaunchedEffect(playKey) {
        travel.snapTo(0f)
        if (event != null) travel.animateTo(1f, tween(if (fast) 600 else 1300, delayMillis = 150, easing = FastOutSlowInEasing))
    }
    val arrived by remember { derivedStateOf { travel.value > 0.97f } }
    val loop = rememberInfiniteTransition(label = "loop")
    val dash by loop.animateFloat(0f, 1f, infiniteRepeatable(tween(900, easing = LinearEasing)), label = "dash")
    val pulse by loop.animateFloat(0f, 1f, infiniteRepeatable(tween(1400, easing = LinearOutSlowInEasing)), label = "pulse")

    BoxWithConstraints(modifier.fillMaxWidth().height(StageHeight)) {
        val w = maxWidth
        val half = (w - 14.dp) / 2
        val rects = mapOf(
            Actor.PHONE to rect(w / 2 - 105.dp, 0.dp, 210.dp, 58.dp),
            Actor.BACKEND to rect(w / 2 - 125.dp, 108.dp, 250.dp, 62.dp),
            Actor.LLM to rect(0.dp, 226.dp, half, 104.dp),
            Actor.MCP to rect(w - half, 226.dp, half, 104.dp),
        )
        val density = LocalDensity.current
        val paths = remember(w, density) {
            with(density) {
                val b = rects.getValue(Actor.BACKEND)
                fun path(other: Actor): Path {
                    val r = rects.getValue(other)
                    val up = other == Actor.PHONE
                    val startX = if (up) b.left + b.width / 2 else if (other == Actor.LLM) b.left + 50.dp else b.right - 50.dp
                    val start = Offset(startX.toPx(), (if (up) b.top else b.bottom).toPx())
                    val end = Offset((r.left + r.width / 2).toPx(), (if (up) r.bottom else r.top).toPx())
                    val midY = (start.y + end.y) / 2
                    return Path().apply { moveTo(start.x, start.y); cubicTo(start.x, midY, end.x, midY, end.x, end.y) }
                }
                listOf(Actor.PHONE, Actor.LLM, Actor.MCP).associateWith { path(it) }
            }
        }
        val measures = remember(paths) { paths.mapValues { PathMeasure().apply { setPath(it.value, false) } } }
        val isError = event?.kind == StepKind.ERROR
        val packetColor = if (isError) ErrorRed else event?.from?.color ?: Color.Transparent
        val activeEdge = event?.let { if (it.from == Actor.BACKEND) it.to else it.from }

        fun packetAt(progress: Float): Offset {
            val m = measures.getValue(activeEdge!!)
            val t = if (event!!.from == Actor.BACKEND) progress else 1f - progress
            return m.getPosition(m.length * t.coerceIn(0f, 1f))
        }

        Canvas(Modifier.fillMaxSize()) {
            paths.forEach { (actor, path) ->
                val active = actor == activeEdge
                drawPath(path, Color(0xFF3A4052), style = Stroke(3.dp.toPx(), cap = StrokeCap.Round))
                if (active) {
                    val flow = if (event!!.from == Actor.BACKEND) -dash else dash
                    drawPath(
                        path, packetColor.copy(alpha = .75f),
                        style = Stroke(
                            3.dp.toPx(), cap = StrokeCap.Round,
                            pathEffect = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 10.dp.toPx()), flow * 16.dp.toPx()),
                        ),
                    )
                }
            }
            // A ring spreads from the receiver while it is working.
            if (event != null && arrived) {
                val r = rects.getValue(event.to)
                val grow = 12.dp.toPx() * pulse
                drawRoundRect(
                    packetColor.copy(alpha = (1 - pulse) * .6f),
                    topLeft = Offset(r.left.toPx() - grow, r.top.toPx() - grow),
                    size = androidx.compose.ui.geometry.Size(r.width.toPx() + 2 * grow, r.height.toPx() + 2 * grow),
                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(18.dp.toPx() + grow),
                    style = Stroke(2.dp.toPx()),
                )
            }
        }

        rects.forEach { (actor, r) ->
            val active = event != null && (if (arrived) actor == event.to else actor == event.from)
            Node(
                actor, hosting, active = active,
                busy = active && arrived && waiting,
                dimmed = event != null && actor != event.from && actor != event.to,
                onTap = { onTap(actor) },
                modifier = Modifier.offset(r.left, r.top).size(r.width, r.height),
            )
        }

        if (event != null && !arrived) {
            Canvas(Modifier.fillMaxSize()) {
                for (i in 6 downTo 0) { // comet tail
                    val p = travel.value - i * .045f
                    if (p < 0f) continue
                    drawCircle(packetColor.copy(alpha = .75f - i * .1f), (8 - i).dp.toPx(), packetAt(p))
                }
                drawCircle(packetColor.copy(alpha = .2f), 17.dp.toPx(), packetAt(travel.value))
            }
            Text(
                event.packet, color = Ink, fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1,
                modifier = Modifier
                    .layout { measurable, constraints ->
                        val p = measurable.measure(constraints.copy(minWidth = 0, minHeight = 0))
                        layout(constraints.maxWidth, constraints.maxHeight) {
                            val at = packetAt(travel.value)
                            p.place(
                                (at.x + 14.dp.toPx()).roundToInt().coerceIn(0, (constraints.maxWidth - p.width).coerceAtLeast(0)),
                                (at.y - p.height / 2).roundToInt().coerceAtLeast(0),
                            )
                        }
                    }
                    .background(packetColor, CircleShape)
                    .padding(horizontal = 10.dp, vertical = 4.dp),
            )
        }
    }
}

private fun rect(x: Dp, y: Dp, w: Dp, h: Dp) = DpRect(x, y, x + w, y + h)

@Composable
private fun Node(
    actor: Actor, hosting: Hosting?, active: Boolean, busy: Boolean, dimmed: Boolean, onTap: () -> Unit, modifier: Modifier,
) {
    val border by animateColorAsState(if (active) actor.color else actor.color.copy(alpha = .35f), label = "border")
    val fill by animateColorAsState(if (active) actor.color.copy(alpha = .22f).compositeOver(Panel) else Panel, label = "fill")
    val scale by animateFloatAsState(if (active) 1.03f else 1f, spring(dampingRatio = .45f), label = "scale")
    val alpha by animateFloatAsState(if (dimmed) .6f else 1f, label = "alpha")
    val shape = RoundedCornerShape(18.dp)
    val place = hosting.placeOf(actor)

    val box = modifier
        .graphicsLayer { scaleX = scale; scaleY = scale; this.alpha = alpha }
        .clip(shape).background(fill).border(if (active) 2.dp else 1.dp, border, shape)
        .clickable(onClickLabel = "Explain ${actor.label}", onClick = onTap)
        .padding(horizontal = 12.dp, vertical = 7.dp)

    if (actor == Actor.PHONE || actor == Actor.BACKEND) {
        Row(box, verticalAlignment = Alignment.CenterVertically) {
            Icon(actor.icon, null, tint = actor.color, modifier = Modifier.size(28.dp))
            Spacer(Modifier.width(10.dp))
            Column {
                NodeTitle(actor.label, if (busy) "working…" else actor.job, actor)
                Place(place.first + (place.second?.let { " · $it" } ?: ""))
            }
        }
    } else {
        Column(box, verticalArrangement = Arrangement.Center) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(actor.icon, null, tint = actor.color, modifier = Modifier.size(22.dp))
                Spacer(Modifier.width(6.dp))
                Text(
                    if (actor == Actor.LLM && hosting != null && !hosting.llmSimulated) "LLM: ${hosting.llmName}" else actor.label,
                    color = TextMain, fontWeight = FontWeight.Bold, fontSize = 15.sp, maxLines = 1,
                )
            }
            Text(
                if (busy) (if (actor == Actor.LLM) "thinking…" else "working…") else actor.job,
                color = actor.color, fontSize = 12.sp, lineHeight = 16.sp, maxLines = 1,
            )
            Spacer(Modifier.height(3.dp))
            Place(if (actor == Actor.LLM && hosting?.llmSimulated == true) place.first else "Hosted: ${place.first}")
            place.second?.let { Place(it) }
        }
    }
}

@Composable
private fun NodeTitle(title: String, job: String, actor: Actor) = Row(verticalAlignment = Alignment.CenterVertically) {
    Text(title, color = TextMain, fontWeight = FontWeight.Bold, fontSize = 15.sp)
    Spacer(Modifier.width(8.dp))
    Text(job, color = actor.color, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
}

@Composable
private fun Place(text: String) =
    Text(text, color = TextSoft, fontSize = 12.sp, lineHeight = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)

/** Where this part runs, and its address. */
fun Hosting?.placeOf(actor: Actor): Pair<String, String?> = when {
    actor == Actor.PHONE -> "On your phone" to null
    this == null -> "Not connected" to null
    actor == Actor.BACKEND -> backendHostedAt to backendAddress
    actor == Actor.LLM -> (if (llmSimulated) "Simulated in backend" else llmHostedAt) to llmAddress
    else -> mcpHostedAt to mcpAddress
}
