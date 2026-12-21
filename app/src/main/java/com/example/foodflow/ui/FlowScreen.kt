package com.example.foodflow.ui

import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.foodflow.shared.Actor
import com.example.foodflow.shared.FlowEvent
import com.example.foodflow.shared.Hosting
import com.example.foodflow.shared.StepKind
import com.example.foodflow.shared.ToolChoice
import com.example.foodflow.shared.ToolInfo
import kotlinx.coroutines.delay
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive

/** Each one teaches something different. */
private val suggestions = listOf(
    "Tell me best Pizza Place in Bangalore" to "One tool call",
    "Show me the menu at Napoli Embers in Bangalore" to "The LLM needs two tools in a row",
    "Hi, what can you do?" to "The LLM needs no tool at all",
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FlowScreen(vm: FlowViewModel = viewModel()) {
    val state by vm.state.collectAsStateWithLifecycle()
    var explained by remember { mutableStateOf<Actor?>(null) }
    AutoPlay(state, vm::next)

    Scaffold(containerColor = Ink) { padding ->
        Column(Modifier.padding(padding).consumeWindowInsets(padding).imePadding().fillMaxSize()) {
            Text(
                "FoodFlow", color = TextMain, fontSize = 20.sp, fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(start = 16.dp, top = 6.dp, bottom = 10.dp),
            )
            Stage(
                state.hosting, state.current,
                playKey = state.runId to state.cursor,
                waiting = state.streaming && !state.hasNext,
                fast = state.fast,
                onTap = { explained = it },
                modifier = Modifier.padding(horizontal = 16.dp),
            )
            if (state.question != null) Controls(state, vm) else Spacer(Modifier.height(14.dp))

            val scroll = rememberScrollState()
            LaunchedEffect(state.cursor, state.runId) { scroll.animateScrollTo(0) }
            Column(
                Modifier.weight(1f).verticalScroll(scroll).padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (state.question == null) Welcome(state, vm) else Run(state, vm)
                Spacer(Modifier.height(4.dp))
            }
            AskBar(enabled = state.hosting != null, onAsk = vm::ask)
        }
    }

    explained?.let { actor ->
        ModalBottomSheet(onDismissRequest = { explained = null }, containerColor = Panel) { ActorDetails(actor, state.hosting) }
    }
}

/** Moves to the next step once the current one has been on screen long enough to read. */
@Composable
private fun AutoPlay(state: UiState, next: () -> Unit) {
    val shownAt = remember(state.cursor, state.runId) { System.currentTimeMillis() }
    LaunchedEffect(state.cursor, state.runId, state.playing, state.hasNext, state.fast) {
        val event = state.current
        if (event == null || !state.playing || !state.hasNext) return@LaunchedEffect
        val reading = 2200L + 28L * (event.title.length + event.what.length + event.role.length) +
            (if (event.kind == StepKind.DECISION) 2500L else 0L)
        val needed = if (state.fast) reading / 2 else reading
        delay((needed - (System.currentTimeMillis() - shownAt)).coerceAtLeast(0))
        next()
    }
}

// ---- before a question ------------------------------------------------------------------------

@Composable
private fun Welcome(state: UiState, vm: FlowViewModel) {
    val hosting = state.hosting
    if (hosting == null) {
        Card(ErrorRed) {
            if (state.connecting) Text("Looking for the backend…", color = TextMain)
            else {
                Text("Can't find the backend", color = TextMain, fontWeight = FontWeight.Bold, fontSize = 17.sp)
                Text(
                    "Start both servers on your laptop:\n./gradlew --parallel :mcp-server:run :backend:run\n\n" +
                        "Using a real phone over USB? Also run:\nadb reverse tcp:8090 tcp:8090",
                    color = TextSoft, fontSize = 14.sp,
                )
                Button(onClick = vm::connect) { Text("Try again") }
            }
        }
        return
    }
    Text("Ask about food and watch what happens behind the scenes.", color = TextMain, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
    if (hosting.llmSimulated) SimulatedNote()
    suggestions.forEach { (question, lesson) ->
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Panel).clickable { vm.ask(question) }.padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(question, color = TextMain, fontSize = 15.sp)
                Text(lesson, color = TextSoft, fontSize = 13.sp)
            }
            Icon(Icons.AutoMirrored.Rounded.ArrowForward, null, tint = TextSoft)
        }
    }
    Text("Tap any box above to see what it does. Restaurants are made-up sample data, not from Zomato.", color = TextSoft, fontSize = 13.sp)
}

@Composable
private fun SimulatedNote() = Text(
    "The LLM is simulated right now because the backend has no API key. Add one and this becomes Claude, hosted in Anthropic's cloud.",
    color = Actor.LLM.color, fontSize = 13.sp,
)

// ---- during and after a question --------------------------------------------------------------

@Composable
private fun Controls(state: UiState, vm: FlowViewModel) {
    Column(Modifier.padding(horizontal = 16.dp)) {
        Spacer(Modifier.height(14.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
            state.events.forEachIndexed { i, e ->
                val color = if (e.kind == StepKind.ERROR) ErrorRed else e.from.color
                Box(Modifier.weight(1f).height(5.dp).background(if (i <= state.cursor) color else PanelHigh, CircleShape))
            }
            if (state.streaming) Box(Modifier.weight(1f).height(5.dp).background(PanelHigh, CircleShape))
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(if (state.cursor < 0) "Sending…" else "Step ${state.cursor + 1}", color = TextSoft, fontSize = 13.sp, modifier = Modifier.weight(1f))
            IconButton(vm::back, enabled = state.cursor > 0) { Icon(Icons.Rounded.SkipPrevious, "Previous step") }
            when {
                state.finished -> IconButton(vm::replay) { Icon(Icons.Rounded.Replay, "Replay") }
                state.playing -> IconButton({ vm.setPlaying(false) }) { Icon(Icons.Rounded.Pause, "Pause") }
                else -> IconButton({ vm.setPlaying(true) }) { Icon(Icons.Rounded.PlayArrow, "Play") }
            }
            IconButton(vm::next, enabled = state.hasNext) { Icon(Icons.Rounded.SkipNext, "Next step") }
            TextButton(vm::toggleSpeed) { Text(if (state.fast) "2×" else "1×", color = TextMain) }
            TextButton(vm::skipToEnd, enabled = state.hasNext) { Text("Skip") }
        }
    }
}

@Composable
private fun Run(state: UiState, vm: FlowViewModel) {
    Text("“${state.question}”", color = Actor.PHONE.color, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
    val event = state.current
    if (event == null) {
        return
    }
    if (event.kind == StepKind.ANSWER) AnswerCard(event.answer)

    AnimatedContent(
        targetState = Triple(state.runId, state.cursor, event),
        transitionSpec = {
            val dir = if (targetState.second >= initialState.second) 1 else -1
            (slideInHorizontally(tween(320)) { it / 4 * dir } + fadeIn(tween(320))) togetherWith
                (slideOutHorizontally(tween(200)) { -it / 4 * dir } + fadeOut(tween(160)))
        },
        label = "step",
    ) { (_, _, e) -> StepCard(e, onReadDetails = { vm.setPlaying(false) }) }

    if (state.finished && event.kind == StepKind.ANSWER) Recap(state)

    if (state.cursor > 0) {
        Text("Steps so far", color = TextSoft, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        Column {
            state.events.take(state.cursor + 1).forEachIndexed { i, e -> TimelineRow(i, e, i == state.cursor) { vm.jumpTo(i) } }
        }
    }
}

@Composable
private fun AnswerCard(answer: String) {
    var shown by rememberSaveable(answer) { mutableIntStateOf(0) }
    LaunchedEffect(answer) { while (shown < answer.length) { delay(16); shown = (shown + 3).coerceAtMost(answer.length) } }
    Card(Actor.PHONE.color) {
        Text("Answer", color = Actor.PHONE.color, fontSize = 13.sp, fontWeight = FontWeight.Bold)
        SelectionContainer { Text(answer.take(shown), color = TextMain, fontSize = 16.sp, lineHeight = 23.sp) }
    }
}

@Composable
private fun StepCard(e: FlowEvent, onReadDetails: () -> Unit) {
    val accent = if (e.kind == StepKind.ERROR) ErrorRed else e.from.color
    Card(accent) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(e.from.label, color = e.from.color, fontSize = 13.sp, fontWeight = FontWeight.Bold)
            Icon(Icons.AutoMirrored.Rounded.ArrowForward, "to", tint = TextSoft, modifier = Modifier.padding(horizontal = 6.dp).size(15.dp))
            Text(e.to.label, color = e.to.color, fontSize = 13.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.weight(1f))
            e.tookMs?.let { Text("took ${it.readableTime()}", color = TextSoft, fontSize = 12.sp) }
        }
        Text(e.title, color = TextMain, fontSize = 18.sp, lineHeight = 23.sp, fontWeight = FontWeight.Bold)
        Text(e.what, color = TextMain, fontSize = 15.sp, lineHeight = 21.sp)
        if (e.kind == StepKind.DECISION) Decision(e.tools, e.choices)
        if (e.reasoning.isNotBlank()) Labeled("The LLM's reasoning", "“${e.reasoning.trim().take(400)}”")
        if (e.data.isNotBlank()) DataPreview(e.data)
        if (e.kind == StepKind.TOOL_LIST) e.tools.forEach { Labeled(it.name, it.description.substringBefore(". ").removeSuffix(".")) }
        Labeled("Who does what", e.role)
        if (e.payload.isNotBlank()) RawMessage(e, onReadDetails)
    }
}

@Composable
private fun Labeled(label: String, text: String) = Column {
    Text(label, color = TextSoft, fontSize = 12.sp, fontWeight = FontWeight.Bold)
    Text(text, color = TextSoft, fontSize = 14.sp, lineHeight = 19.sp)
}

/** The LLM weighing up the tools: all of them appear, then the pick lights up with the inputs it filled in. */
@Composable
private fun Decision(tools: List<ToolInfo>, choices: List<ToolChoice>) {
    var revealed by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { delay(1100); revealed = true }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        tools.forEach { tool ->
            val picks = choices.filter { it.name == tool.name }
            val on = revealed && picks.isNotEmpty()
            val color = Actor.LLM.color
            val alpha by animateFloatAsState(if (revealed && picks.isEmpty()) .45f else 1f, label = "alpha")
            val scale by animateFloatAsState(if (on) 1f else .96f, spring(dampingRatio = .4f), label = "scale")
            Column(
                Modifier.fillMaxWidth()
                    .graphicsLayer { this.alpha = alpha; scaleX = scale; scaleY = scale }
                    .clip(RoundedCornerShape(10.dp))
                    .background(if (on) color.copy(alpha = .2f) else PanelHigh)
                    .border(1.dp, if (on) color else Color.Transparent, RoundedCornerShape(10.dp))
                    .animateContentSize()
                    .padding(horizontal = 12.dp, vertical = 8.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(tool.name, color = TextMain, fontSize = 13.sp, fontFamily = FontFamily.Monospace, modifier = Modifier.weight(1f))
                    if (on) Icon(Icons.Rounded.CheckCircle, "Chosen", tint = color, modifier = Modifier.size(18.dp))
                }
                if (on) picks.forEach { pick ->
                    pick.arguments.forEach { (key, value) ->
                        Row {
                            Text("$key: ", color = TextSoft, fontSize = 13.sp, fontFamily = FontFamily.Monospace)
                            Text((value as? JsonPrimitive)?.content ?: value.toString(), color = color, fontSize = 13.sp, fontFamily = FontFamily.Monospace)
                        }
                    }
                }
            }
        }
    }
}

private val pretty = Json { prettyPrint = true }

private fun String.prettyJson() =
    runCatching { pretty.encodeToString<JsonElement>(Json.parseToJsonElement(this)) }.getOrDefault(this)

/** A glimpse of the raw data, to contrast with the sentence the LLM later makes of it. */
@Composable
private fun DataPreview(data: String) = Text(
    remember(data) { data.prettyJson() },
    color = Actor.MCP.color, fontSize = 12.sp, lineHeight = 17.sp, fontFamily = FontFamily.Monospace,
    maxLines = 9, overflow = TextOverflow.Ellipsis,
    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(Ink).padding(12.dp),
)

@Composable
private fun RawMessage(e: FlowEvent, onOpen: () -> Unit) {
    var open by remember { mutableStateOf(false) }
    val text = remember(e) { e.payload.prettyJson().take(12_000) }
    Column(Modifier.animateContentSize()) {
        TextButton(onClick = { open = !open; if (open) onOpen() }, contentPadding = PaddingValues(0.dp)) {
            Text(if (open) "Hide the raw message" else "See the raw message")
        }
        if (open) {
            Text(e.payloadLabel, color = TextSoft, fontSize = 12.sp, modifier = Modifier.padding(bottom = 4.dp))
            SelectionContainer {
                Text(
                    text, color = TextMain, fontSize = 12.sp, lineHeight = 17.sp, fontFamily = FontFamily.Monospace,
                    modifier = Modifier.fillMaxWidth().heightIn(max = 300.dp).clip(RoundedCornerShape(10.dp)).background(Ink)
                        .verticalScroll(rememberScrollState()).horizontalScroll(rememberScrollState()).padding(12.dp),
                )
            }
        }
    }
}

/** After the answer: what each part contributed in this run. */
@Composable
private fun Recap(state: UiState) {
    val events = state.events
    val llmCalls = events.count { it.from == Actor.LLM }
    val llmTime = events.filter { it.from == Actor.LLM }.sumOf { it.tookMs ?: 0 }
    val picked = events.flatMap { it.choices }.map { it.name }
    Card(Actor.BACKEND.color) {
        Text("Who did what", color = TextMain, fontSize = 18.sp, fontWeight = FontWeight.Bold)
        RecapRow(Actor.PHONE, "Sent your question and showed the answer.")
        RecapRow(
            Actor.BACKEND,
            "Called the LLM ${times(llmCalls)} and the MCP server ${times(events.count { it.to == Actor.MCP })}, passing messages between them.",
        )
        RecapRow(
            Actor.LLM,
            (if (picked.isEmpty()) "Decided no tool was needed" else "Chose ${picked.joinToString(", then ")}") +
                " and wrote the answer. Total time: ${llmTime.readableTime()}.",
        )
        RecapRow(
            Actor.MCP,
            if (picked.isEmpty()) "Listed its tools. None was used." else "Listed its tools, then looked up the restaurant data.",
        )
    }
}

@Composable
private fun RecapRow(actor: Actor, text: String) = Row {
    Icon(actor.icon, null, tint = actor.color, modifier = Modifier.padding(top = 2.dp).size(20.dp))
    Spacer(Modifier.width(10.dp))
    Column {
        Text(actor.label, color = actor.color, fontSize = 13.sp, fontWeight = FontWeight.Bold)
        Text(text, color = TextMain, fontSize = 14.sp, lineHeight = 19.sp)
    }
}

@Composable
private fun TimelineRow(index: Int, e: FlowEvent, current: Boolean, onClick: () -> Unit) {
    val color = if (e.kind == StepKind.ERROR) ErrorRed else e.from.color
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(if (current) Panel else Color.Transparent)
            .clickable(onClick = onClick).padding(horizontal = 8.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(10.dp).background(color, CircleShape))
        Spacer(Modifier.width(12.dp))
        Text("${index + 1}. ${e.title}", color = TextMain, fontSize = 14.sp)
    }
}

@Composable
private fun ActorDetails(actor: Actor, hosting: Hosting?) {
    val (place, address) = hosting.placeOf(actor)
    val (does, doesNot) = when (actor) {
        Actor.PHONE -> "Takes your question, sends it to the backend, and shows what comes back." to
            "It has no AI, no restaurant data and no API key, and it never contacts the LLM or the MCP server."
        Actor.BACKEND -> "Receives your question, gives the LLM the list of tools, runs the tool the LLM picks, returns the data to the LLM, and sends you the answer. It keeps the API key safe." to
            "It doesn't understand your question and doesn't write the answer. It follows the LLM's instructions."
        Actor.LLM -> "Understands plain language, decides which tool fits and with what inputs, and turns raw data into a readable answer." to
            "It can't open websites, call the tools or see live restaurant data by itself, and it remembers nothing between calls."
        Actor.MCP -> "Publishes a list of tools and runs them when asked. MCP (Model Context Protocol) is the standard language it speaks, so any AI backend can plug into it." to
            "It has no AI. It never sees your question, only a tool name and its inputs."
    }
    Column(Modifier.padding(horizontal = 24.dp).padding(bottom = 32.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(actor.icon, null, tint = actor.color, modifier = Modifier.size(32.dp))
            Spacer(Modifier.width(12.dp))
            Text(actor.label, color = TextMain, fontSize = 22.sp, fontWeight = FontWeight.Bold)
        }
        Detail("Where it runs", listOfNotNull(place, address).joinToString("\n"), actor.color)
        if (actor == Actor.LLM && hosting != null) {
            Detail("Model", hosting.llmModel, actor.color)
            if (hosting.llmSimulated) SimulatedNote()
        }
        Detail("What it does", does, actor.color)
        Detail("What it can't do", doesNot, actor.color)
        if (actor == Actor.MCP) Detail(
            "In this demo", "A small Zomato-style server with made-up restaurants. Zomato's own MCP server would sit in this same box.", actor.color,
        )
    }
}

@Composable
private fun Detail(label: String, text: String, color: Color) = Column {
    Text(label, color = color, fontSize = 13.sp, fontWeight = FontWeight.Bold)
    Text(text, color = TextMain, fontSize = 15.sp, lineHeight = 21.sp)
}

// ---- shared bits ------------------------------------------------------------------------------

@Composable
private fun AskBar(enabled: Boolean, onAsk: (String) -> Unit) {
    var input by rememberSaveable { mutableStateOf("") }
    val focus = LocalFocusManager.current
    val send = { if (input.isNotBlank()) { onAsk(input); input = ""; focus.clearFocus() } }
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(
            value = input,
            onValueChange = { input = it.take(500) },
            modifier = Modifier.weight(1f),
            placeholder = { Text("Ask about restaurants") },
            enabled = enabled,
            singleLine = true,
            shape = RoundedCornerShape(26.dp),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
            keyboardActions = KeyboardActions(onSend = { send() }),
        )
        Spacer(Modifier.width(8.dp))
        FilledIconButton(onClick = send, enabled = enabled && input.isNotBlank(), modifier = Modifier.size(52.dp)) {
            Icon(Icons.AutoMirrored.Rounded.Send, "Send")
        }
    }
}

@Composable
private fun Card(accent: Color, content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(accent.copy(alpha = .07f).compositeOver(Panel)).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        content = content,
    )
}

private fun times(n: Int) = when (n) { 1 -> "once"; 2 -> "twice"; else -> "$n times" }

private fun Long.readableTime() = if (this < 1000) "$this ms" else "%.1f s".format(this / 1000.0)
