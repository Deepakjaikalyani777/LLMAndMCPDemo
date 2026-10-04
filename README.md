# MediBook AI: LLM + MCP on Android

A small learning project. **MediBook AI** is an Android chat app that books doctor appointments at
partner clinics. You type *"I have a skin rash, find a dermatologist in Andheri tomorrow evening"*, and it
finds a doctor, checks the real free slots, and books one.

| Piece | Role | Where |
|---|---|---|
| 🧠 **Claude** (`claude-opus-5-5`) | The LLM. Understands the request and **decides** which tool to call. It never executes anything. | `app/.../llm/ClaudeLlm.kt` |
| 🔌 **MCP server** | Owns the clinic data and exposes 5 **tools** over the Model Context Protocol (JSON-RPC 2.0, Streamable HTTP). Contains no AI. | `mcp-server/` |
| 📱 **Android app** | MCP **host + client**. Discovers tools, runs the agent loop, and carries tool calls between Claude and the server. | `app/` |

## 📚 Learn the flow

- **[docs/MediBook_LLM_MCP_HeadFirst.html](docs/MediBook_LLM_MCP_HeadFirst.html)**: open it in a browser. It includes an animated,
  step-by-step replay of every message (with real JSON), a quiz, and more.
- **[docs/MediBook_LLM_MCP_HeadFirst.pdf](docs/MediBook_LLM_MCP_HeadFirst.pdf)**: the same guide as a printable PDF.

The app also has an **"Under the hood"** tab that lists every User → App → Claude → MCP hop live.

## ▶ Run it

```bash
# 1. MCP server (terminal 1)
./gradlew :mcp-server:run          # → http://localhost:8080/mcp, logs every JSON-RPC message

# 2. Config: copy local.properties.example → local.properties and set
#    ANTHROPIC_API_KEY=sk-ant-...
#    MCP_SERVER_URL=http://10.0.2.2:8080/mcp   (10.0.2.2 = your laptop, seen from the emulator)

# 3. App: run from Android Studio on an emulator, or
./gradlew :app:installDebug

# Tests
./gradlew :mcp-server:test :app:testDebugUnitTest
```

MCP tools: `search_doctors`, `get_available_slots`, `book_appointment`, `list_my_appointments`, `cancel_appointment`.

> ⚠️ This is a learning demo. The API key is compiled into the APK and the MCP server uses plain HTTP.
> In production, move the agent loop and the key to a backend, and use HTTPS + auth for MCP.
