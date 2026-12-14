# Progress

Status key: [ ] todo, [~] in progress, [x] done, [!] blocked. Each slice is done only when its
acceptance criteria have passing tests and the definition of done in `.clinerules/03-stack-conventions.md` is met.

Slice order: 1 -> 1b -> 2a -> 2b -> 3 -> 4 -> 4b -> 5 -> 1c (Go Telegram collector).

## Slice 1: Foundation and ingestion [x]

Contract: `.clinerules/02-schema-contract.md` > Slice 1

- [x] Spring Boot project skeleton, Flyway, Testcontainers (PostGIS + pgvector) wired
- [x] V1 migration: `postgis` extension, `source_channel`, `signal` (+ guard trigger), `signal_revision`,
      `signal_translation`, `signal_metric_snapshot`, `ingestion_run` (note: V1 also pre-created Slice 2 and 3 tables, and omitted `vector` extension which V5 ensures)
- [x] JPA entities + repositories for the above; Hibernate `validate` passes

Acceptance criteria (all passing)

1. Migrations apply on an empty DB. [x]
2. Inserting the same `(source_channel_id, telegram_message_id)` twice yields one row (insert-or-ignore, no exception). [x]
3. `UPDATE signal SET raw_text = ...` fails; `UPDATE signal SET status = ...` succeeds; `DELETE` fails. [x]
4. With `app.allow_erasure = 'on'` in the transaction, `DELETE` succeeds. [x]
5. Saving a `Signal` populates `createdAt`. [x]
6. Editing a post path: new text stored as `signal_revision` #1, `edited_at` set, `raw_text` unchanged. [x]
7. A signal with `reliability_grade = 'Z'` or an invalid `status` is rejected by the DB. [x]

## Slice 1b: Fixture importer [x]

Contract: Slice 1 schema in `.clinerules/02-schema-contract.md`; no migrations or schema changes.

- [x] Fixture importer creates missing channels and inserts signals idempotently using
      `(source_channel_id, telegram_message_id)`.
- [x] Deterministic SHA-256 `content_hash`, `language`, and `raw_payload` are persisted; edited
      messages receive a `signal_revision`.
- [x] `src/test/resources/fixtures/signals.json` covers Russian, Ukrainian, Arabic, and English,
      forwarding, replies, edits, deletions, media-only content, duplicate content, and
      prompt-injection text.
- [x] Opt-in dev runner loads the fixture with
      `mvn spring-boot:run -Dspring-boot.run.profiles=dev`.

Acceptance criteria (all passing)

1. Importing the fixture creates four channels and nine signals. [x]
2. Re-importing creates zero new channels or signals. [x]
3. Duplicate-content posts share a normalized content hash distinct from all other fixture posts. [x]
4. The edited post has one revision and `edited_at`; the deleted post has `deleted_at`. [x]
5. The media-only post has empty `raw_text` and `has_media = true`. [x]

Verification: `FoundationAndIngestionTest` 7/7 and `SignalFixtureImporterIntegrationTest` 1/1 pass;
`mvn verify` succeeds with `ddl-auto=validate` and the existing Testcontainers Docker API 1.44 setting.

## Slice 1c: Go Telegram collector [x]

Stack decision: standalone Go ingestion service in `collector/` using `gotd/td` (MTProto) and `pgx/v5`, writing directly to PostgreSQL per `.clinerules/02-schema-contract.md` (no new tables). Uses `source_channel`, `signal`, `signal_revision`, `signal_metric_snapshot`, `ingestion_run`.
Retention decision: 90 days configurable default (`RETENTION_DAYS=90`), enforced via an audited erasure procedure using `SET LOCAL app.allow_erasure = 'on'`.

- [x] `collector/` Go module with `TelegramSource` interface, `gotd/td` MTProto implementation, and `pgx/v5` PostgreSQL store.
- [x] Idempotent ingestion (`ON CONFLICT DO NOTHING`), deterministic SHA-256 `content_hash`, revision capture on edits, soft delete on deletions, metric snapshots, and `ingestion_run` + cursor updates.
- [x] Flood-wait handling that respects Telegram backoff and records rate-limit events in `ingestion_run.error` without failing the run.
- [x] Configurable 90-day retention erasure helper using `SET LOCAL app.allow_erasure = 'on'`.

Acceptance criteria (all passing)

1. Each run writes an `ingestion_run` row and advances `source_channel.last_scraped_message_id`. [x]
2. Re-running over the same range creates zero duplicates. [x]
3. Edited posts create `signal_revision` rows (without mutating `signal.raw_text`); deleted posts set `deleted_at`. [x]
4. Views/forwards/replies/reactions are stored as `signal_metric_snapshot` rows, not on `signal`. [x]
5. Rate limits (flood waits) are respected and recorded in `ingestion_run.error` without failing the whole run. [x]
6. Audited retention erasure deletes signals older than the configured retention cutoff using `app.allow_erasure = 'on'`. [x]

Verification: `go -C collector test -v ./...` and `go -C collector build ./...` pass offline.

## Slice 2a: Analysis provenance and pipeline core [x]

Contract: `.clinerules/02-schema-contract.md` > Slice 2, `.clinerules/04-llm-output-schema.md`. No vendor SDK.

- [x] Slice 2 schema objects are already present in V1; no migration required
- [x] JSON-schema validator for output v1.0 (Draft 2020-12)
- [x] `LlmClient` interface + fake implementation for tests
- [x] Analysis service: claim signals, render prompt, call client, validate, store run, promote

Acceptance criteria (all passing)

1. Valid output -> run `SUCCEEDED`, columns populated from `output`, run promoted, signal `ANALYZED`. [x]
2. Schema-invalid output -> run `INVALID_OUTPUT` with raw text saved, not promoted, signal `ANALYSIS_FAILED`. [x]
3. Client exception -> run `FAILED` with `error`, token/latency fields set where known. [x]
4. Re-analysis creates a second run; exactly one run per signal has `is_current`. [x]
5. `SUCCEEDED` run with a missing score violates `chk_succeeded_complete`. [x]
6. Output containing an unknown key, a coordinate field, or `confidence = 101` is rejected by the validator. [x]
7. Promotion is atomic: a forced failure mid-promotion leaves the previous run current and `signal.status` unchanged. [x]
8. Two concurrent workers never analyse the same signal (claim with `SELECT ... FOR UPDATE SKIP LOCKED`). [x]
9. Signals with `deleted_at` set are not picked for analysis. [x]
10. Retry policy (config, no schema change): attempts = count of the signal's runs with status other than
    `SUCCEEDED`. `FAILED` is retried up to `max_attempts` (default 3); `INVALID_OUTPUT` is not retried
    automatically (1 attempt total). After the limit the signal stays `ANALYSIS_FAILED` and is not picked
    again until manually reset. [x]

## Slice 2b: Real LLM client and worker [~] (implementation complete; live call pending opt-in verification)

Contract: `.clinerules/04-llm-output-schema.md`; no new tables.

- [x] Gemini `LlmClient` uses Spring `RestClient`, JSON-only output, API-key header, and no tools/retrieval.
- [x] V4 additively seeds `prompt_template` v1 (`standard-analysis`) with the score rubric and untrusted-data wrapper.
- [x] Scheduled polling worker uses the 2a analysis service, is disabled by default, and enforces a
      minimum four-second delay (15 RPM).
- [x] Token, cost, and latency are recorded when available; rates are configurable, defaulting to
      USD 0.30 input and USD 2.50 output per 1M tokens.
- [x] Default `mvn verify` keeps fake provider active and skips the tagged live test.

Acceptance criteria

1. Tagged integration test covers Russian, Arabic, and English fixtures; it accepts validated output
   or stored `INVALID_OUTPUT`. Live API execution pending manual opt-in run. [ ]
2. Tagged integration test covers the prompt-injection fixture; the pipeline stores the run and
   checks/reports the instruction flag. Live API execution pending manual opt-in run. [ ]
3. Deterministic test verifies `prompt_hash` stability and sensitivity to template/post changes. [x]
4. Deterministic tests verify token, cost, and latency persistence on success, invalid output, and
   failures when metadata is available. [x]

Manual opt-in command (requires `GEMINI_API_KEY`; incurs API usage):
`GEMINI_API_KEY=... mvn -Dgroups=live-llm -Dtest=GeminiLiveLlmIntegrationTest test`

## Slice 3: Normalization (entities and places) [x]

Contract: `.clinerules/02-schema-contract.md` > Slice 3

- [x] V3 verification migration confirms the Slice 3 tables, indexes, and run-scoping columns. The
      tables were already present in V1, so V1 and V2 remain unchanged.
- [x] Test seeds: `entities-seed.json` and a single-country Ukraine GeoNames subset.
- [x] Entity resolver: exact alias before fuzzy alias; configurable thresholds (85 / 50).
- [x] Gazetteer place resolver and analysis-run-scoped normalizer.

Acceptance criteria (all passing)

1. "Залужний", "Zaluzhnyi", "Zaluzhny" resolve to one entity via aliases. [x]
2. Mention below 50 is logged only; 50-84 creates `unresolved_mention` with candidates; >= 85 creates `signal_entity`. [x]
3. An alias matching multiple entities creates an `unresolved_mention` with all candidates; no guess is made. [x]
4. Locations resolve to gazetteer `place` rows with precision and `geolocation_method = 'GAZETTEER'`; LLM coordinates are not persisted. [x]
5. `SITE` maps to `EXACT` only for a point-feature match, otherwise `SETTLEMENT`. [x]
6. Re-running the normalizer for a run regenerates identical normalized data. [x]
7. Re-normalizing run X deletes and regenerates only rows with `analysis_run_id = X`. [x]
8. Merge chains work: B merged into A, A merged into C; B's and A's `signal_entity` rows are queryable via C. [x]

Verification: `NormalizationIntegrationTest` 4/4 passes; existing integration tests and
`mvn verify` pass with `ddl-auto=validate` and the existing Testcontainers Docker API 1.44 setting.

## Slice 4: Events and embeddings [x]

Contract: `.clinerules/02-schema-contract.md` > Slice 4

- [x] V5 creates `signal_embedding` (`vector(768)`), `event`, `event_signal`, and `event_entity`
      with the contracted indexes; it ensures the `vector` extension exists.
- [x] Google AI Studio `gemini-embedding-2` production client and deterministic offline
      `FakeEmbeddingClient`; vectors are fixed at 768 dimensions and refreshed on source-hash changes.
- [x] Clustering applies cosine threshold 0.82, a 48-hour maximum member-message-date span,
      shared-entity and within-25-km place ranking boosts, and deterministic idempotent re-clustering.
- [x] Event membership and derived signal/entity counts reflect current normalized data.

Acceptance criteria (all passing)

1. V5 applies from an empty database; PostgreSQL reports `vector(768)` for embeddings and Hibernate
   `validate` passes. [x]
2. Production client records the `gemini-embedding-2` model and 768 dimensions; a changed
   normalized-text hash refreshes that signal/model embedding. [x]
3. `FakeEmbeddingClient` returns exactly 768 deterministic values for identical input, with no
   network access; default `mvn verify` runs offline. [x]
4. Deleted signals and signals with empty normalized text are not embedded or clustered. [x]
5. A candidate at cosine `>= 0.82` is linkable only when the resulting event member date span is
   `<= 48 hours`; candidates failing either condition are not linked. [x]
6. Among otherwise eligible candidate events, shared-entity and within-25-km place context affect
   ranking as specified, while `similarity_score` stores raw cosine and tie-breaking is deterministic. [x]
7. Event time bounds, primary place, signal count, and current-run entity mention counts reflect
   linked signals and normalized data. [x]
8. Re-clustering an unchanged fixture/input snapshot produces identical membership and derived
   counts without duplicate events or memberships. [x]
9. Integration tests apply V5 and pass with `ddl-auto=validate`; full `mvn verify` passes with the
   fake embedding client and no API key. [x]

Verification: `EventsAndEmbeddingsIntegrationTest` 5/5 and `GeminiEmbeddingClientTest` 3/3 pass;
full offline `mvn -o verify -Dsurefire.useFile=false` passes (40 tests run, 0 failures, 0 errors, 1 skipped `live-llm`).

## Slice 4b: End-to-end pipeline orchestrator [x]

Contract: uses existing Slice 1–4 tables; no schema changes.

- [x] `SignalPipelineOrchestrator` chains `AnalysisService` -> `NormalizationService` -> `EventClusteringService` (which embeds via `EmbeddingService`), keeping each stage in its own transaction so a downstream failure never rolls back a `SUCCEEDED` LLM run.
- [x] `AnalysisPollingWorker` delegates to `SignalPipelineOrchestrator` so scheduled polling runs the full pipeline end-to-end.
- [x] Downstream replay (`processDownstreamForRun`) re-runs normalization, embedding, and clustering from a stored `SUCCEEDED` run without re-calling the LLM.

Acceptance criteria (all passing)

1. Processing a new signal via `processNext` analyzes it (`SUCCEEDED` + `ANALYZED`), normalizes entities/places, creates a 768-dim embedding, and links it to an `event` with `event_entity` counts. [x]
2. Processing a second semantically related signal clusters it into the same `event` with updated `signal_count` and `event_entity.mention_count`. [x]
3. When LLM analysis fails (`FAILED` or `INVALID_OUTPUT`), downstream normalization, embedding, and clustering are skipped (zero derived rows created). [x]
4. Replaying downstream stages for a stored `SUCCEEDED` run regenerates normalization and preserves event membership idempotently without invoking `LlmClient`. [x]
5. `AnalysisPollingWorker` delegates to `SignalPipelineOrchestrator` while preserving the 4000 ms (15 RPM) pacing guard. [x]

Verification: `PipelineOrchestratorIntegrationTest` 2/2 and `AnalysisPollingWorkerTest` 2/2 pass;
full offline `mvn -o verify -Dsurefire.useFile=false` passes (42 tests run, 0 failures, 0 errors, 1 skipped `live-llm`).

## Slice 5: Read API and frontend [x]

Contract: `.clinerules/02-schema-contract.md` > Slice 5; frontend stack in `.clinerules/03-stack-conventions.md`.

- [x] Spring Boot Web Read API (`com.intelligence.api`) serving `/api/events`, `/api/events/{id}`,
      `/api/map/events.geojson`, `/api/signals`, `/api/signals/{id}`, `/api/entities`, and `/api/entities/{id}`.
- [x] CORS configuration for local Vite dev server (`http://localhost:5173`).
- [x] React + Vite + TypeScript + MapLibre GL JS analyst UI in `frontend/` with interactive map view,
      events & signals timeline, and entity detail view with merge-chain visibility.

Acceptance criteria (all passing)

1. `GET /api/events` supports filtering by `status`, `eventType`, time range (`from`/`to`), `entityId`
   (including merged entities), and PostGIS `bbox`, returning paginated summaries with gazetteer primary place. [x]
2. `GET /api/events/{id}` returns full event detail including member signals (with `similarityScore`) and
   aggregated entity mention counts, and `404` for unknown IDs. [x]
3. `GET /api/map/events.geojson` returns a valid RFC 7946 GeoJSON `FeatureCollection` using PostGIS
   `place.geom` coordinates only (omitting events without geometry). [x]
4. `GET /api/signals` and `GET /api/signals/{id}` read from `signal_current_analysis`, exclude soft-deleted
   signals, support filtering (`category`, `minThreat`, `q`, `from`/`to`), and include current-run entities/locations. [x]
5. `GET /api/entities` and `GET /api/entities/{id}` traverse `merged_into_id` chains recursively so querying
   either a canonical or merged entity returns aggregated aliases, signals, and events across the merge tree. [x]
6. `frontend/` builds cleanly (`npm run build`) with TypeScript type-checking and renders Map, Events, Signals,
   and Entities views wired to `/api/*`. [x]

Verification: `ReadApiIntegrationTest` 3/3 passes; full offline `mvn -o verify -Dsurefire.useFile=false` passes
(45 tests run, 0 failures, 0 errors, 1 skipped `live-llm`); `npm --prefix frontend run build` succeeds.

## Slice 5b: Analyst triage, channel management & interactive collector auth [x]

Contract: `.clinerules/02-schema-contract.md` > Slice 5b; no new tables.

- [x] Triage API: `GET /api/unresolved-mentions`, `POST /api/unresolved-mentions/{id}/resolve`, `POST /api/unresolved-mentions/{id}/reject`.
- [x] Entity merge API: `POST /api/entities/{id}/merge` with cycle/self-merge protection.
- [x] Channel management API: `GET /api/channels`, `POST /api/channels`, `PATCH /api/channels/{id}`.
- [x] Interactive `gotd/td` phone/OTP/2FA auth flow in `collector/cmd/collector/main.go`.
- [x] Frontend **Triage** and **Channels** tabs wired to the new APIs.

Acceptance criteria (all passing)

1. Resolving a `PENDING` entity mention links `signal_entity` (`ANALYST`, confidence 100), optionally adds an `entity_alias`, and updates `unresolved_mention.status = 'RESOLVED'`. [x]
2. Rejecting a `PENDING` mention sets `status = 'REJECTED'`. [x]
3. Merging entity B into A sets `merged_into_id` and rejects self-merge or cycles with `400`. [x]
4. Channels can be listed, created, and updated (`active`, `reliabilityGrade`, `affiliation`, `notes`). [x]
5. Go collector builds and passes tests with interactive `gotd/td` auth wired; frontend builds cleanly. [x]

Verification: `TriageAndChannelApiIntegrationTest` 3/3, `npm --prefix frontend run build`, and `go -C collector test -v ./... && go -C collector build ./...` all pass.

## Slice 6: Claims and credibility [x]

Contract: `.clinerules/02-schema-contract.md` > Slice 6.

- [x] `V6__claims_and_credibility.sql` creates `claim` and `claim_evidence` with contracted constraints and indexes; Hibernate `validate` passes.
- [x] `ClaimNormalizationService` deterministically extracts `llm_analysis_run.output.claims[]` scoped by `analysis_run_id`, deduplicates via `normalized_hash`, and derives `UNVERIFIED` / `CORROBORATED` / `CONTESTED` status.
- [x] Wired into `SignalPipelineOrchestrator` alongside `NormalizationService`.
- [x] `GET /api/claims`, `GET /api/claims/{id}`, and `PATCH /api/claims/{id}` (Admiralty credibility 1–6 and status override).
- [x] Frontend **Claims** tab with stance summary, evidence drawer showing channel Admiralty reliability grades (`A–F`), and credibility selector (`1–6`).

Acceptance criteria (all passing)

1. V6 applies cleanly on an empty database and Hibernate `ddl-auto=validate` passes. [x]
2. Normalizing claims from two distinct channels asserting the same claim creates one `claim` with `status = 'CORROBORATED'` and two `claim_evidence` rows. [x]
3. A third signal denying or questioning the same claim transitions `status = 'CONTESTED'`. [x]
4. Re-normalizing run X deletes and regenerates only `claim_evidence` rows for run X without duplicating claims. [x]
5. `GET /api/claims`, `GET /api/claims/{id}`, and `PATCH /api/claims/{id}` return accurate stance counts, separate source reliability grades (`A–F`) from claim credibility (`1–6`), and persist analyst overrides. [x]
6. `frontend/` builds cleanly with the new Claims tab. [x]

Verification: `ClaimsAndCredibilityIntegrationTest` 1/1, `npm --prefix frontend run build`, and `go -C collector test -v ./... && go -C collector build ./...` all pass.

## Slice 7: Spatial rollups and watchlists/alerts [x]

Contract: `.clinerules/02-schema-contract.md` > Slice 7.

- [x] `V7__watchlists_and_alerts.sql` creates `watchlist` and `alert` tables with contracted constraints and indexes; Hibernate `validate` passes.
- [x] `WatchlistEvaluatorService` evaluates active watchlists (keywords, categories, entity merge trees, threat threshold, PostGIS radius) idempotently and is wired into `SignalPipelineOrchestrator`.
- [x] `GET /api/map/density.geojson` aggregates geolocated events into PostGIS spatial grid cells.
- [x] `GET/POST/PATCH /api/watchlists` and `GET/PATCH /api/alerts` endpoints.
- [x] Frontend **Alerts & Watchlists** tab + MapLibre **Density Heatmap** toggle.

Acceptance criteria (all passing)

1. V7 applies cleanly from an empty database and Hibernate `ddl-auto=validate` passes. [x]
2. A signal matching a watchlist's keyword, category, threat threshold, and PostGIS radius creates an `OPEN` alert idempotently (re-evaluation creates zero duplicates). [x]
3. A signal failing any configured watchlist criterion creates no alert. [x]
4. `GET /api/alerts` and `PATCH /api/alerts/{id}` transition alerts to `ACKNOWLEDGED` / `DISMISSED`. [x]
5. `GET /api/map/density.geojson` returns aggregated spatial cell features with `eventCount` and `signalCount`. [x]
6. `frontend/` builds cleanly with the Alerts & Watchlists tab and MapLibre heatmap layer. [x]

Verification: `WatchlistsAndRollupsIntegrationTest` 1/1, `npm --prefix frontend run build`, and `go -C collector test -v ./... && go -C collector build ./...` all pass.

## Later

Claims and credibility, narratives, entity relations, channel amplification graph,
alerts/watchlists, analyst annotations (feedback for prompt eval), external references
(sanctions lists, Wikidata, ACLED/GDELT).

## Done log

(append one line per completed slice or notable decision, in chronological order)

- 2026-12-02: Slice 1 complete, all 7 acceptance criteria passing. Deviations: V1 pre-created Slice 2/3 tables and omitted `vector` extension (deferred to V5); Slice 1/2 entities use `String` for status/category instead of Java enums.
- 2026-12-02: Plan revised: added 1b (fixture importer), deferred 1c (collector), split Slice 2 into 2a/2b, added concurrency, retry, atomic-promotion and deleted-post criteria, tightened Slice 3.
- 2026-12-02: Slice 2a complete; all 10 acceptance criteria pass. V1 already contains all Slice 2 schema objects, so no migration was added or required.
- 2026-12-06: Slice 1b complete; deterministic, idempotent fixture importer and dev-profile runner added; 8 integration tests pass.
- 2026-12-07: Slice 3 complete; normalization schema verified by V3 without changing V1/V2, with entity/place resolution, run-scoped regeneration, Ukraine gazetteer test data, and 4 acceptance tests passing.
- 2026-12-09: Slice 2b implemented; Gemini `RestClient` provider, V4 `standard-analysis` prompt seed, paced 15-RPM worker, and deterministic unit/integration tests added (live API test tagged `live-llm`, pending opt-in run).
- 2026-12-09: Slice 4 contract approved and recorded in `.clinerules/02-schema-contract.md`; embedding model/dimension (`gemini-embedding-2`, 768) and clustering defaults decided, unblocking implementation.
- 2026-12-14: Audited codebase, reconciled memory bank drift, added `.gitignore`, `AGENTS.md`, and `.agents/skills/` for Antigravity agentic coding.
- 2026-12-14: Applied small tech-debt fixes (`PlaceResolver` country-name mapping, `AnalysisService` `ObjectMapper` injection, `SignalRepository` duplicate import, env-var DB config) and completed Slice 4 (`V5__events_and_embeddings.sql`, `GeminiEmbeddingClient`, `FakeEmbeddingClient`, `EmbeddingService`, `EventClusteringService`); all 40 offline tests pass (0 failures, 0 errors, 1 skipped `live-llm`).
- 2026-12-14: Completed Slice 4b (`SignalPipelineOrchestrator` chaining analysis -> normalization -> embedding -> clustering with per-stage transaction isolation, wired `AnalysisPollingWorker`, and `processDownstreamForRun` replay); all 42 offline tests pass. Locked roadmap order: Slice 5 (Read API & frontend) -> Slice 1c (standalone Go Telegram ingestion service).
- 2026-12-14: Completed Slice 5 (Spring Boot Read API `/api/{events,map/events.geojson,signals,entities}` with PostGIS bbox/GeoJSON and recursive `merged_into_id` CTE traversal + React/Vite/TypeScript/MapLibre GL JS analyst workstation in `frontend/`); all 45 offline backend tests and `frontend` production build pass.
- 2026-12-14: Completed Slice 1c (standalone Go Telegram ingestion service in `collector/` using `gotd/td` + `pgx/v5` with idempotent ingestion, revision/deletion/metric capture, flood-wait handling, and 90-day GDPR retention erasure); `go test ./...` and `go build ./...` pass.
- 2026-12-14: Added `docker-compose.yml` + Postgres 16/PostGIS/pgvector Dockerfile + `.env.example`, and completed Slice 5b (unresolved-mention triage, cycle-safe entity merge, channel management API + frontend Triage/Channels tabs, and interactive `gotd/td` phone/OTP/2FA auth in Go collector).
- 2026-12-14: Completed Slice 6 (`V6__claims_and_credibility.sql`, `ClaimNormalizationService` wired into `SignalPipelineOrchestrator`, `/api/claims` read/override API, frontend Claims tab, and `claim_evidence` cleanup in Go GDPR erasure); `ClaimsAndCredibilityIntegrationTest`, frontend build, and Go collector tests all pass.
- 2026-12-14: Completed Slice 7 (`V7__watchlists_and_alerts.sql`, `WatchlistEvaluatorService` wired into `SignalPipelineOrchestrator`, `/api/watchlists`, `/api/alerts`, `/api/map/density.geojson`, frontend Alerts & Watchlists tab + MapLibre Density Heatmap toggle, and `alert` cleanup in Go GDPR erasure); `WatchlistsAndRollupsIntegrationTest`, frontend build, and Go collector tests all pass.
- 2026-12-14: Completed Issue #8 backend tech-debt fixes (`EntityResolver` exact-index lookup via `idx_alias_lower` before fuzzy fallback; `AnalysisService` claim/HTTP-call/persist split releasing DB locks during LLM HTTP calls); full offline `mvn -o verify` passes (50 tests run, 0 failures, 0 errors, 1 skipped `live-llm`).
