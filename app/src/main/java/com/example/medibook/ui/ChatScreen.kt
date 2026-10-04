package com.example.medibook.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.medibook.agent.FlowEvent

private val suggestions = listOf(
    "I have a skin rash. Find a dermatologist in Andheri tomorrow evening",
    "Book Dr. Neha Kulkarni tomorrow 10:30 for Priya Sharma, fever",
    "What appointments does Priya Sharma have?",
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatScreen(vm: ChatViewModel = viewModel()) {
    val state by vm.state.collectAsStateWithLifecycle()
    var tab by remember { mutableIntStateOf(0) }

    Scaffold(
        topBar = {
            Column {
                TopAppBar(title = { Text("🩺 MediBook AI") })
                TabRow(selectedTabIndex = tab) {
                    Tab(tab == 0, { tab = 0 }, text = { Text("Chat") })
                    Tab(tab == 1, { tab = 1 }, text = { Text("Under the hood (${state.flow.size})") })
                }
            }
        },
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize().imePadding()) {
            if (tab == 0) Chat(state, vm::send, Modifier.weight(1f)) else Flow(state.flow, Modifier.weight(1f))
        }
    }
}

@Composable
private fun Chat(state: UiState, onSend: (String) -> Unit, modifier: Modifier) {
    var input by remember { mutableStateOf("") }
    val list = rememberLazyListState()
    LaunchedEffect(state.messages.size) { list.animateScrollToItem(maxOf(0, state.messages.size - 1)) }

    Column(modifier) {
        LazyColumn(Modifier.weight(1f).padding(horizontal = 12.dp), state = list) {
            items(state.messages) { Bubble(it) }
            if (state.busy) item { Text("MediBook is thinking…", Modifier.padding(8.dp), color = Color.Gray) }
        }
        if (state.messages.size <= 1) {
            Column(Modifier.padding(horizontal = 12.dp)) {
                suggestions.forEach { s ->
                    AssistChip(onClick = { onSend(s) }, label = { Text(s, fontSize = 12.sp) }, enabled = state.ready)
                }
            }
        }
        Row(Modifier.padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = input,
                onValueChange = { input = it },
                modifier = Modifier.weight(1f),
                placeholder = { Text("e.g. Need a dentist in Powai on Friday") },
                enabled = state.ready && !state.busy,
            )
            IconButton(onClick = { onSend(input); input = "" }, enabled = state.ready && !state.busy) {
                Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Send")
            }
        }
    }
}

@Composable
private fun Bubble(m: ChatMessage) {
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), horizontalArrangement = if (m.fromUser) Arrangement.End else Arrangement.Start) {
        Text(
            m.text,
            Modifier
                .widthIn(max = 300.dp)
                .background(if (m.fromUser) Color(0xFF1E6FD9) else Color(0xFFEFF2F6), RoundedCornerShape(14.dp))
                .padding(10.dp),
            color = if (m.fromUser) Color.White else Color(0xFF1B1F24),
        )
    }
}

/** The learning view: every hop between User, App, Claude and the MCP server, in order. */
@Composable
private fun Flow(events: List<FlowEvent>, modifier: Modifier) {
    val list = rememberLazyListState()
    LaunchedEffect(events.size) { if (events.isNotEmpty()) list.animateScrollToItem(events.size - 1) }
    LazyColumn(modifier.padding(12.dp), state = list) {
        items(events) { e ->
            Card(Modifier.fillMaxWidth().padding(vertical = 4.dp), colors = CardDefaults.cardColors(containerColor = e.actor.color())) {
                Column(Modifier.padding(10.dp)) {
                    Text("${e.actor.emoji} ${e.actor.label} — ${e.title}", fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                    if (e.detail.isNotBlank()) Text(e.detail, fontFamily = FontFamily.Monospace, fontSize = 12.sp)
                }
            }
        }
    }
}

private fun FlowEvent.Actor.color() = when (this) {
    FlowEvent.Actor.USER -> Color(0xFFE3F0FF)
    FlowEvent.Actor.APP -> Color(0xFFF1F1F1)
    FlowEvent.Actor.LLM -> Color(0xFFF3E8FF)
    FlowEvent.Actor.MCP -> Color(0xFFE6F7EC)
    FlowEvent.Actor.ERROR -> Color(0xFFFFE9E6)
}
