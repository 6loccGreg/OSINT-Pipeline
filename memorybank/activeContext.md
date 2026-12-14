# Active Context

Short, rewritten every session. Delete anything that is no longer true.

**Last updated:** 2026-12-14
**Current slice:** Slice 5b (Analyst triage, channel management & interactive collector auth) is complete. Next up: **Slice 6 (Claims & Credibility)** followed by **Slice 7 (Spatial Rollups & Watchlists/Alerts)**.

## Next step

1. Contract & implement **Slice 6 (Claims & Credibility)**: `V6__claims_and_credibility.sql` (`claim`, `claim_evidence`), deterministic `ClaimNormalizationService` extracting `llm_analysis_run.output.claims[]` (scoped by `analysis_run_id`), `/api/claims` endpoints, and Frontend **Claims** tab showing stances & Admiralty reliability grades.
2. Contract & implement **Slice 7 (Spatial Rollups & Watchlists/Alerts)**: `V7__watchlists_and_alerts.sql` (`watchlist`, `alert`), PostGIS/H3 map density endpoint, `WatchlistEvaluatorService`, and Frontend **Alerts & Watchlists** tab + map heatmap toggle.

## Decisions already made (do not reopen without reason)

- Raw `signal` content is immutable (DB trigger); lifecycle columns may change.
- Analysis data (scores, headline, summary, keywords, category) lives on `llm_analysis_run`, not `signal`.
- Categories are an enum; the old `categoryScore` column is dropped.
- Scores: 0-100, except sentiment (-100..100). Scales defined once in `.clinerules/02-schema-contract.md`.
- Coordinates come from gazetteer lookup only, never from the LLM.
- Java 17 target in `pom.xml` (Spring Boot 3.2.5) + Flyway + Testcontainers + system `mvn` (no `./mvnw` wrapper in repo).
- Fixtures first: no Telegram connection until Slice 1c. The collector is deferred and blocks nothing.
- Slice 2 is split: 2a (DB, validator, fake client, pipeline core) needs no vendor; 2b (real Gemini client via Spring `RestClient`, V4 prompt seed, paced polling worker) is implemented with `gemini-3.5-flash-lite` default (configurable via `GEMINI_MODEL`), pending opt-in live API test.
- Slice 2 schema objects already exist in V1; Slice 2a added no migration. LLM output validation uses networknt JSON Schema Validator 2.0.0 with Draft 2020-12.
- Slice 3 schema tables already exist in V1; V3 verifies the required tables, indexes, and `analysis_run_id` scoping columns without changing V1 or V2.
- Slice 3 entity matching uses exact aliases before fuzzy aliases; scores >=85 auto-link, 50-84 queue candidates, and scores below 50 are log-only. Gazetteer geometry is the only geometry source for normalized locations.
- Slice 4 complete: V5 creates `vector` extension, `signal_embedding` (`vector(768)` + HNSW), `event`, `event_signal`, and `event_entity`. Production embeddings use Google AI Studio `gemini-embedding-2` (768 dims); offline default uses deterministic `FakeEmbeddingClient`.
- Slice 4 clustering uses cosine threshold 0.82, 48-hour max member-message-date span, +0.05 shared current-run entity boost, +0.05 within-25-km PostGIS place boost, lowest-`event.id` tie-breaking, raw unboosted cosine persistence, and idempotent re-clustering.
- Retry state is derived, not stored: attempts = count of non-`SUCCEEDED` runs for the signal. `FAILED` retries up to `analysis.max-attempts` (default 3); `INVALID_OUTPUT` is not retried automatically.
- Deleted posts (`deleted_at` set) are not analysed, embedded, or clustered.
- Slice 5 stays blocked until its contract section and frontend stack decision are written.

## Open questions

- None blocking current slices (all Slice 1–5 and Slice 1c decisions are locked; future slices like claims/credibility will be contracted when started).

## Known gotchas & tech debt

- **WSL JDK selection:** `/usr/lib/jvm/default-java` points to `openjdk-25-jre` (no `javac`), while `openjdk-21-jdk` is installed at `/usr/lib/jvm/java-21-openjdk-amd64`. Run Maven with `JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64 mvn ...` (or update `JAVA_HOME` in `~/.bashrc`).
- Telegram message IDs are unique per channel only; always pair with `source_channel_id`.
- `Signal.createdAt` has `insertable = false, updatable = false` (without `@Generated(event = EventType.INSERT)`), so `createdAt` is only populated after DB reload/refresh.
- `signal_current_analysis` is a view over `signal.*`; recreate it if `signal` columns change.
- `idx_signal_new` only covers `status = 'NEW'`; `claimNextForAnalysis` also selects `ANALYSIS_FAILED` rows.
- Tests that delete `signal` rows must set `SET LOCAL app.allow_erasure = 'on'` in the transaction.
- `target/` was previously committed to git (before `.gitignore` was added); untrack with `git rm -r --cached target`.
- `V2__seed_data.sql` seeds 2 channels, 3 places, 2 entities, and 15 sample signals unconditionally in main migrations (affects both dev and tests).
- `AnalysisService.analyzeNext()` holds a DB transaction and row lock across the synchronous HTTP LLM call (fine for single-worker prototype; split claim/call/persist before scaling concurrency).
- `EntityResolver.resolve()` loads all `entity_alias` rows into memory per mention and does not resolve `merged_into_id` during write (merges are resolved at query time).
- Slice 1/2 JPA entities (`Signal`, `LlmAnalysisRun`) use `String` for status/category while Slice 3/4 entities use Java enums (`NormalizationTypes`, `Event.Status`).

## Session protocol

1. Read `AGENTS.md`, `.clinerules/01-architecture.md`, `.clinerules/03-stack-conventions.md`, this file, and the current slice in `.clinerules/02-schema-contract.md` (plus `.clinerules/04-llm-output-schema.md` for Slice 2/3).
2. Work only on the current slice (or draft its contract first if not yet written).
3. Before finishing: run `JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64 mvn verify -Dsurefire.useFile=false`, update `memorybank/progress.md` and this file.
