# AGENTS.md — Telegram Intelligence Pipeline

This file is the authoritative entrypoint for coding agents working in this repository.

## Project Overview

Ingests public Telegram channel posts, analyzes them with an LLM into strict validated JSON, normalizes entity and place mentions deterministically against a gazetteer, and clusters signals into events.

- **Stack:** Java 17 target (`pom.xml`), Spring Boot 3.2.5, PostgreSQL 16 (PostGIS + pgvector), Flyway, Hibernate 6 (`ddl-auto=validate`), JUnit 5 + Testcontainers.
- **Build tool:** System `mvn` (there is no `./mvnw` wrapper in this repo).
- **Packages:** `com.intelligence.{api,domain,repository,ingestion,analysis,normalization,embedding,events,pipeline}` + React/Vite/TypeScript/MapLibre frontend in `frontend/` + Go MTProto collector in `collector/`.

## Source-of-Truth Files

Read these before planning or editing code:

- `memorybank/activeContext.md` — current slice, next step, decisions, open questions, gotchas.
- `memorybank/progress.md` — slice roadmap, acceptance criteria, done log.
- `memorybank/projectbrief.md` — scope, non-goals, compliance notes.
- `.clinerules/01-architecture.md` — non-negotiable architectural invariants.
- `.clinerules/02-schema-contract.md` — SQL DDL contract for every slice (wins over code if they disagree).
- `.clinerules/03-stack-conventions.md` — coding conventions and definition of done.
- `.clinerules/04-llm-output-schema.md` — JSON Schema v1.0 contract between LLM and normalizer.
- `.clinerules/05-project-rules-guardrails.md` — execution and test guardrails.

## Non-Negotiable Invariants

1. **Contract first:** Build only tables/columns contracted for the current slice in `.clinerules/02-schema-contract.md`. Update the contract before migrating.
2. **Schema discipline:** All schema changes go through new Flyway migrations (`src/main/resources/db/migration/V{n}__{desc}.sql`). Never modify applied migrations; never relax `spring.jpa.hibernate.ddl-auto=validate`.
3. **Signal immutability:** Raw `signal` columns (`raw_text`, `message_date`, `created_at`, `source_channel_id`, `telegram_message_id`, `raw_payload`) are immutable (enforced by `trg_signal_guard`). Edits create `signal_revision` rows; deletions set `deleted_at`. Never `DELETE` from `signal` without `SET LOCAL app.allow_erasure = 'on'`.
4. **LLM provenance & safety:** Scraped text is untrusted data wrapped in `<post>...</post>`. Analysis calls have no tools, retrieval, or secrets. Validate against `llm-output-schema-v1.0.json` before marking `SUCCEEDED`. Never persist LLM-invented coordinates.
5. **Deterministic normalization & offline tests:** Normalization reads `llm_analysis_run.output` only and is scoped by `analysis_run_id` (safe to delete-and-regenerate). Default `mvn verify` must run completely offline using fake clients (`app.llm.provider=fake`, `FakeEmbeddingClient`).
6. **Time & types:** Use `timestamptz` in SQL and `Instant` (UTC) in Java — never `LocalDateTime`. Keep JPA associations LAZY and avoid Lombok `@Data`.
7. **Testcontainers setup:** Keep `<api.version>1.44</api.version>` in `pom.xml` and the existing `ImageFromDockerfile` PostgreSQL+PostGIS+pgvector setup intact.

## Essential Commands

```bash
# Full offline verification (set JAVA_HOME if default-java points to a JRE without javac)
JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64 mvn verify -Dsurefire.useFile=false

# Run a single test class
JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64 mvn test -Dtest=EventsAndEmbeddingsIntegrationTest -Dsurefire.useFile=false

# Opt-in dev fixture import (requires local Postgres)
JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64 mvn spring-boot:run -Dspring-boot.run.profiles=dev

# Opt-in live Gemini integration test (requires GEMINI_API_KEY; incurs API usage)
GEMINI_API_KEY=... JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64 mvn -Dgroups=live-llm -Dtest=GeminiLiveLlmIntegrationTest test -Dsurefire.useFile=false
```

## Workspace Skills

Use the project skills in `.agents/skills/` for recurring workflows:
- `design-slice-contract` — drafting and locking the contract + acceptance criteria for an uncontracted slice (e.g., Slice 5 Read API) before coding.
- `implement-slice` — end-to-end procedure for implementing a contracted vertical slice.
- `verify-pipeline` — running and debugging Maven/Testcontainers tests and Hibernate schema validation.
- `update-memorybank` — auditing code and git state to keep `memorybank/` accurate.

## Session Protocol

1. Read `memorybank/activeContext.md`, `memorybank/progress.md`, and the active slice in `.clinerules/02-schema-contract.md`.
2. Work strictly within the active slice unless asked otherwise.
3. Never run `mvn test` in a blind retry loop — read `target/surefire-reports/*.txt` and fix root causes between runs.
4. Before finishing, run `mvn verify -Dsurefire.useFile=false` and update `memorybank/progress.md` and `memorybank/activeContext.md` only after all tests pass.
