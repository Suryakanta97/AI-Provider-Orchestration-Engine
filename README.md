# AI Provider Orchestration Engine (`ai-provider-manager`)

A reusable **Java 17 / Spring Boot + Maven** utility JAR and REST/SSE gateway that provides a unified interface across **OpenAI**, **Google Gemini**, and **Anthropic Claude**, featuring automatic failover, manual switching, round-robin rotation, H2 in-memory quota/health tracking, and live YAML hot-reload.

---

## Features

- **Unified Java SDK & REST Gateway:** Call one common API (`AIClient` or `/api/ai/*`) without provider-specific request/response logic.
- **Multi-Provider Support:** Out-of-the-box adapters for **OpenAI** (Responses API), **Google Gemini** (`generateContent` & `streamGenerateContent`), and **Anthropic Claude** (Messages API).
- **Routing Modes:**
    - `AUTO_FAILOVER`: Uses priority order and switches accounts on quota exhaustion (`429` billing/quota), rate limits, or server failures.
    - `MANUAL`: Pins all requests to a selected account ID.
    - `ROUND_ROBIN`: Distributes requests across healthy configured accounts.
- **Token-by-Token SSE Streaming:** Normalizes provider streaming chunks into `AIChunk` events while preventing mid-stream provider switching once output has started.
- **H2 In-Memory Quota & Health Store:** Tracks token consumption (`inputTokens`, `outputTokens`, `requests`), cooldown timers, and account states (`ACTIVE`, `RATE_LIMITED`, `QUOTA_EXHAUSTED`, `AUTH_FAILED`, `DISABLED`).
- **YAML Configuration & Hot-Reload:** Inject keys via environment variables (`${OPENAI_API_KEY_1}`) and reload provider changes at runtime without restarting.

---

## Project Structure

```text
ai-provider-manager/
├── Dockerfile
├── docker-compose.yml
├── .dockerignore
├── pom.xml
├── config/
│   └── ai-providers.yml
└── src/
    ├── main/
    │   ├── java/com/ai/orchestrator/
    │   │   ├── AIClient.java
    │   │   ├── AIRequest.java
    │   │   ├── AIResponse.java
    │   │   ├── AIChunk.java
    │   │   ├── config/          # YAML loader, factory, hot-reload watcher
    │   │   ├── core/            # Health manager, token usage tracker
    │   │   ├── exception/       # ProviderException, PoolExhaustedException
    │   │   ├── gateway/         # Spring Boot app & REST/SSE controller
    │   │   ├── provider/        # OpenAI, Gemini, Claude adapters
    │   │   └── storage/         # QuotaStore & H2QuotaStore
    │   └── resources/
    │       └── application.yml
    └── test/

