# Telegram Intelligence Pipeline (OSINT-Pipeline)

Contract-driven OSINT ingestion, LLM analysis, deterministic entity/place normalization, and semantic event clustering for public Telegram channels.

## Pipeline Architecture

```
Public Telegram / Fixtures
        │
        ▼
[1] Ingestion (Slice 1 / 1b)
    Idempotent `signal` storage (immutable raw content via DB trigger `trg_signal_guard`),
    edit revisions (`signal_revision`), soft deletes (`deleted_at`).
        │
        ▼
[2] LLM Analysis (Slice 2a / 2b)
    Untrusted `<post>...</post>` prompt wrapping, strict Draft 2020-12 JSON Schema validation,
    full provenance (`llm_analysis_run`), atomic run promotion, 15-RPM paced worker.
        │
        ▼
[3] Deterministic Normalization (Slice 3)
    Exact-then-fuzzy entity resolution (`signal_entity` / `unresolved_mention`),
    gazetteer-only geocoding (`place` / `signal_location`), scoped by `analysis_run_id`.
        │
        ▼
[4] Embeddings & Event Clustering (Slice 4)
    768-dim `pgvector` embeddings (`gemini-embedding-2` / offline `FakeEmbeddingClient`),
    cosine >= 0.82 + 48h span hard gates, entity & 25 km PostGIS proximity boosts,
    idempotent re-clustering into `event`, `event_signal`, and `event_entity`.
```

## Tech Stack

- **Runtime / Build:** Java 17 target (build with JDK 21), Spring Boot 3.2.5, Maven (`mvn`)
- **Database:** PostgreSQL 16 with `postgis` and `pgvector`, Flyway migrations (`V1`–`V5`), Hibernate 6 (`ddl-auto=validate`)
- **Tests:** JUnit 5 + Testcontainers (custom Postgres 16 + PostGIS + pgvector image) — 100% offline by default

## Common Commands

```bash
# Start local PostgreSQL 16 (PostGIS + pgvector)
docker compose up -d db

# Run full offline backend build & integration test suite
JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64 mvn verify -Dsurefire.useFile=false

# Build & run React + MapLibre frontend (dev server proxies /api -> localhost:8080)
npm --prefix frontend install
npm --prefix frontend run dev
npm --prefix frontend run build

# Test & build standalone Go Telegram collector (gotd/td + pgx/v5)
go -C collector test -v ./...
go -C collector build ./cmd/collector

# Import dev fixture signals into local PostgreSQL
JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64 mvn spring-boot:run -Dspring-boot.run.profiles=dev

# Run opt-in live Gemini LLM integration test (incurs API usage)
GEMINI_API_KEY=... JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64 \
  mvn -Dgroups=live-llm -Dtest=GeminiLiveLlmIntegrationTest test -Dsurefire.useFile=false
```

## Key Environment Variables

| Variable | Default | Purpose |
| --- | --- | --- |
| `DB_URL` / `DB_USERNAME` / `DB_PASSWORD` | local Postgres | PostgreSQL connection |
| `APP_LLM_PROVIDER` | `fake` | `fake` (offline) or `gemini` |
| `GEMINI_API_KEY` | *(empty)* | Google AI Studio API key (for `gemini` LLM & embedding providers) |
| `GEMINI_MODEL` | `gemini-3.5-flash-lite` | Analysis model name |
| `APP_LLM_WORKER_ENABLED` | `false` | Enables 15-RPM scheduled `AnalysisPollingWorker` |
| `APP_EMBEDDING_PROVIDER` | `fake` | `fake` (offline) or `gemini` |
| `GEMINI_EMBEDDING_MODEL` | `gemini-embedding-2` | 768-dim embedding model name |

## Documentation & Agentic Workflow

- [AGENTS.md](./AGENTS.md) — entrypoint, invariants, and commands for coding agents
- [memorybank/activeContext.md](./memorybank/activeContext.md) — current status, next steps, and gotchas
- [memorybank/progress.md](./memorybank/progress.md) — slice roadmap, acceptance criteria, and done log
- [.clinerules/02-schema-contract.md](./.clinerules/02-schema-contract.md) — authoritative SQL schema & behavior contract
- `.agents/skills/` — reusable Antigravity skills (`design-slice-contract`, `implement-slice`, `verify-pipeline`, `update-memorybank`)
