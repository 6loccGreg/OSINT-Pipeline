# Progress

Status key: [ ] todo, [~] in progress, [x] done, [!] blocked. Each slice is done only when its
acceptance criteria have passing tests and the definition of done in `03-stack-conventions.md` is met.

Slice order: 1 -> 1b -> 2a -> 2b -> 3 -> 4 -> 5. Slice 1c (Telegram collector) is deferred and
does not block anything else.

## Slice 1: Foundation and ingestion [x]

Contract: `02-schema-contract.md` > Slice 1

- [x] Spring Boot project skeleton, Flyway, Testcontainers (PostGIS + pgvector) wired
- [x] V1 migration: extensions, `source_channel`, `signal` (+ guard trigger), `signal_revision`,
      `signal_translation`, `signal_metric_snapshot`, `ingestion_run`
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

Contract: Slice 1 schema in `02-schema-contract.md`; no migrations or schema changes.

- [x] Fixture importer creates missing channels and inserts signals idempotently using
      `(source_channel_id, telegram_message_id)`.
- [x] Deterministic SHA-256 `content_hash`, `language`, and `raw_payload` are persisted; edited
      messages receive a `signal_revision`.
- [x] `src/test/resources/fixtures/signals.json` covers Russian, Ukrainian, Arabic, and English,
      forwarding, replies, edits, deletions, media-only content, duplicate content, and
      prompt-injection text.
- [x] Opt-in dev runner loads the fixture with
      `mvn spring-boot:run -Dspring-boot.run.profiles=dev`.

Acceptance criteria

1. Importing the fixture creates four channels and nine signals. [x]
2. Re-importing creates zero new channels or signals. [x]
3. Duplicate-content posts share a normalized content hash distinct from all other fixture posts. [x]
4. The edited post has one revision and `edited_at`; the deleted post has `deleted_at`. [x]
5. The media-only post has empty `raw_text` and `has_media = true`. [x]

Verification: `FoundationAndIngestionTest` 7/7 and
`SignalFixtureImporterIntegrationTest` 1/1 pass; `mvn verify` succeeds with
`ddl-auto=validate` and the existing Testcontainers Docker API 1.44 setting.

## Slice 1c: Telegram collector [!] (deferred, blocked on scraper decision)

Decision needed: in-process Java vs separate worker (e.g. Python/Telethon) writing to the same DB.
Contract: no new tables. Uses `source_channel`, `signal`, `signal_revision`,
`signal_metric_snapshot`, `ingestion_run`.

Acceptance criteria (draft)

1. Each run writes an `ingestion_run` row and advances `source_channel.last_scraped_message_id`.
2. Re-running over the same range creates zero duplicates.
3. Edited posts create `signal_revision` rows; deleted posts set `deleted_at`.
4. Views/forwards/reactions are stored as `signal_metric_snapshot` rows, not on `signal`.
5. Rate limits (flood waits) are respected and recorded in `ingestion_run.error` without failing the whole run.

## Slice 2a: Analysis provenance and pipeline core [x]

Contract: `02-schema-contract.md` > Slice 2, `04-llm-output-schema.md`. No vendor SDK.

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
    `SUCCEEDED`. `FAILED` is retried up to `max_attempts` (default 3); `INVALID_OUTPUT` is retried at most once.
    After the limit the signal stays `ANALYSIS_FAILED` and is not picked again until manually reset. [x]

## Slice 2b: Real LLM client and worker [~] (implementation complete; live call pending opt-in verification)

Contract: `04-llm-output-schema.md`; no new tables.

- [x] Gemini `LlmClient` uses Spring `RestClient`, JSON-only output, API-key header, and no tools/retrieval.
- [x] V4 additively seeds `prompt_template` v1 with the score rubric and untrusted-data wrapper.
- [x] Scheduled polling worker uses the 2a analysis service, is disabled by default, and enforces a
      minimum four-second delay (15 RPM).
- [x] Token, cost, and latency are recorded when available; rates are configurable, defaulting to
      USD 0.30 input and USD 2.50 output per 1M tokens.
- [x] Default `mvn verify` keeps fake provider active and skips the tagged live test.

Acceptance criteria

1. Tagged integration test covers Russian, Arabic, and English fixtures; it accepts validated output
   or stored `INVALID_OUTPUT`. Live API execution was not performed during default verification.
2. Tagged integration test covers the prompt-injection fixture; the pipeline stores the run and
   checks/reports the instruction flag. Live API execution was not performed.
3. Deterministic test verifies `prompt_hash` stability and sensitivity to template/post changes. [x]
4. Deterministic tests verify token, cost, and latency persistence on success, invalid output, and
   failures when metadata is available. [x]

Manual opt-in command (requires `GEMINI_API_KEY`; incurs API usage):
`GEMINI_API_KEY=... mvn -Dgroups=live-llm -Dtest=GeminiLiveLlmIntegrationTest test`

## Slice 3: Normalization (entities and places) [ ]

Contract: `02-schema-contract.md` > Slice 3

- [ ] V3 migration: `entity`, `entity_alias`, `place`, `signal_entity`, `signal_location`, `unresolved_mention`
- [ ] Seed data: `entities-seed.json` (test resource) and a GeoNames subset for one country
- [ ] Entity resolver: alias exact -> fuzzy; threshold config (85 / 50)
- [ ] Place resolver against the gazetteer
- [ ] Normalizer service keyed on `analysis_run_id`

Acceptance criteria

1. "Залужний", "Zaluzhnyi", "Zaluzhny" (from `entities-seed.json`) resolve to one entity via aliases.
2. Mention below 50 is logged only; 50-84 creates `unresolved_mention` with candidates; >= 85 creates `signal_entity`.
3. An alias that matches two different entities creates an `unresolved_mention` with both candidates; no guess is made.
4. Location resolves to a `place` with `precision` and `geolocation_method = 'GAZETTEER'`; no code path writes coordinates from LLM output.
5. `SITE` precision hint maps to `EXACT` only on a point-feature gazetteer match, otherwise `SETTLEMENT`.
6. Running the normalizer twice for the same run yields identical rows (idempotent).
7. Re-normalizing run X deletes only rows with `analysis_run_id = X` and regenerates.
8. Merge chains work: B merged into A, A merged into C; B's and A's `signal_entity` rows are queryable via C.

## Slice 4: Events and embeddings [!] (blocked until contract is written)

`signal_embedding` (pgvector), `event`, `event_signal`, `event_entity`, clustering job
(embedding similarity + time window + place proximity). Needs: embedding model/dimension decision and a
contract section in `02-schema-contract.md`. Do not start without both.

## Slice 5: Read API and frontend [!] (blocked until contract is written)

GeoJSON/vector-tile endpoints, H3 aggregation, timeline and entity views, rollups. Needs a contract
section and a frontend stack decision in `03-stack-conventions.md`.

## Later

Claims and credibility, narratives, entity relations, channel amplification graph,
alerts/watchlists, analyst annotations (feedback for prompt eval), external references
(sanctions lists, Wikidata, ACLED/GDELT).

## Done log

(append one line per completed slice or notable decision)
- Slice 1b: Added deterministic, idempotent fixture import and dev-profile runner; 8 tests pass.

- 2026-12-02: Slice 1 complete, all 7 acceptance criteria passing. Deviations from contract: none recorded
  (if any exist, list them here and update `02-schema-contract.md`).
- 2026-12-02: Plan revised: added 1b (fixture importer), deferred 1c (collector), split Slice 2 into 2a/2b,
  added concurrency, retry, atomic-promotion and deleted-post criteria, tightened Slice 3.
- 2026-12-02: Slice 2a complete; all 10 acceptance criteria pass. V1 already contains all Slice 2 schema
  objects, so no migration was added or required.
- Slice 2b implementation: Gemini client, prompt seed, scheduled worker, and deterministic/live test
  coverage added; full default `mvn verify` passes (27 tests run, 1 live test skipped).
