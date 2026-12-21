# FoodFlow: see how an app, a backend, an LLM and MCP work together

Type *"Tell me best Pizza Place in Bangalore"* and the Android app animates every message that travels
behind the scenes, with a plain-English explanation and the raw JSON for each one.

```
                 📱 App                     asks and shows
                   │
                   ▼
               ⚙️ Backend                   runs every step, holds the API key
               │         │
               ▼         ▼
            🧠 LLM    🔌 MCP server
   thinks and writes    fetches the facts
```

There is no line between the LLM and the MCP server: they never talk to each other.

| Part | What it does | Where it runs | Code |
|---|---|---|---|
| 📱 **App** | Sends the question, shows the answer. No AI, no data, no key. | Phone or emulator | `app/` |
| ⚙️ **Backend** | Runs the agent loop and carries every message. | Your laptop, `localhost:8090` | `backend/` |
| 🧠 **LLM** | Picks the tool and its inputs, then words the answer. Can't run anything. | Claude (`claude-opus-5-5`) in Anthropic's cloud, `api.anthropic.com` | `backend/.../llm/` |
| 🔌 **MCP server** | Lists its tools and runs them. No AI. | Your laptop, `localhost:8080` | `mcp-server/` |

## What happens to your question

1. **App → Backend**: your text.
2. **Backend → MCP server**: "which tools do you have?" (`tools/list`)
3. **MCP server → Backend**: four tools: `search_restaurants`, `get_menu`, `get_reviews`, `get_offers`.
4. **Backend → LLM**: your question plus the tool list.
5. **LLM → Backend**: "use `search_restaurants` with query = pizza, city = Bangalore".
6. **Backend → MCP server**: runs that tool (`tools/call`).
7. **MCP server → Backend**: raw restaurant data.
8. **Backend → LLM**: your question plus the data.
9. **LLM → Backend**: a readable answer. (If it needs another tool, steps 5 to 8 repeat.)
10. **Backend → App**: the answer.

The loop is in [FoodAgent.kt](backend/src/main/kotlin/com/example/foodflow/backend/agent/FoodAgent.kt).

## Run it

```bash
# 1. Both servers
./gradlew --parallel :mcp-server:run :backend:run

# 2. The app, on an emulator (or press Run in Android Studio)
./gradlew :app:installDebug

# On a real phone over USB, also run:
adb reverse tcp:8090 tcp:8090

# Tests
./gradlew :mcp-server:test :backend:test
```

### Using the real LLM

Without an API key the backend uses a **simulated LLM**: a few keyword rules, clearly labelled in the app.
Everything else (backend, MCP messages, data) is real. To use Claude, add this to `local.properties` and restart the backend:

```
ANTHROPIC_API_KEY=sk-ant-...
```

Only the backend reads the key. It is never compiled into the app.

## Is this the real Zomato?

No. The MCP server here is a small Zomato-style stand-in, and its restaurants, ratings and prices are made up.
Zomato runs its own MCP server, which needs a Zomato sign-in (OAuth). It would take the place of `mcp-server/`,
but the backend would first need that sign-in added.

Each question is independent: the app doesn't carry on a conversation.

## Learn more

- **[docs/FoodFlow_LLM_MCP_HeadFirst.html](docs/FoodFlow_LLM_MCP_HeadFirst.html)**: open it in a browser. It replays the
  pizza question step by step with the JSON of every message, and has a code map, Q&A and a quiz.
- **[docs/FoodFlow_LLM_MCP_HeadFirst.pdf](docs/FoodFlow_LLM_MCP_HeadFirst.pdf)**: the same guide as a printable PDF.
