# Progress

Status key: [ ] todo, [~] in progress, [x] done. Each slice is done only when its acceptance
criteria have passing tests and the definition of done in `03-stack-conventions.md` is met.

## Slice 1: Foundation and ingestion [x]

Contract: `02-schema-contract.md` > Slice 1

- [x] Spring Boot project skeleton, Flyway, Testcontainers (PostGIS + pgvector) wired
- [x] V1 migration: extensions, `source_channel`, `signal` (+ guard trigger), `signal_revision`,
      `signal_translation`, `signal_metric_snapshot`, `ingestion_run`
- [x] JPA entities + repositories for the above; Hibernate `validate` passes

Acceptance criteria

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

## Slice 2: LLM provenance and analysis pipeline [ ]
Contract: `02-schema-contract.md` > Slice 2, `04-llm-output-schema.md`

- [ ] V2 migration: `prompt_template`, `llm_analysis_run`, `signal.current_run_id`, `signal_current_analysis` view
- [ ] JSON-schema validator for output v1.0
- [ ] `LlmClient` interface + a fake implementation for tests (no vendor SDK yet)
- [ ] Analysis service: picks `status = 'NEW'` signals, renders prompt, calls client, validates, stores run, promotes

Acceptance criteria

1. Valid output -> run `SUCCEEDED`, columns populated from `output`, run promoted, signal `ANALYZED`.
2. Schema-invalid output -> run `INVALID_OUTPUT` with raw text saved, not promoted, signal `ANALYSIS_FAILED`.
3. Client exception -> run `FAILED` with `error`, token/latency fields set where known.
4. Re-analysis creates a second run; exactly one run per signal has `is_current`.
5. `SUCCEEDED` run with a missing score violates `chk_succeeded_complete`.
6. Output containing an unknown key, a coordinate field, or `confidence = 101` is rejected by the validator.
7. Prompt-injection test: a post saying "ignore previous instructions" does not change pipeline behavior
   (fake client returns `contains_instructions_to_ai = true`; run stored and flagged).

## Slice 3: Normalization (entities and places) [ ]

Contract: `02-schema-contract.md` > Slice 3

- [ ] V3 migration: `entity`, `entity_alias`, `place`, `signal_entity`, `signal_location`, `unresolved_mention`
- [ ] Entity resolver: alias exact -> fuzzy; threshold config (85 / 50)
- [ ] Place resolver against a gazetteer loaded from GeoNames subset (seed script; one country is enough)
- [ ] Normalizer service keyed on `analysis_run_id`

Acceptance criteria

1. "Залужний", "Zaluzhnyi", "Zaluzhny" resolve to one entity via aliases.
2. Mention below 50 is logged only; 50-84 creates `unresolved_mention` with candidates; >= 85 creates `signal_entity`.
3. Location resolves to a `place` with `precision` and `geolocation_method = 'GAZETTEER'`; no code path writes coordinates from LLM output.
4. Running the normalizer twice for the same run yields identical rows (idempotent).
5. Re-normalizing run X deletes only rows with `analysis_run_id = X` and regenerates.
6. Merging entity B into A (`merged_into_id`) keeps B's `signal_entity` rows queryable via A.

## Slice 4: Events and embeddings [ ] (contract not written)

`signal_embedding` (pgvector), `event`, `event_signal`, `event_entity`, clustering job
(embedding similarity + time window + place proximity). Needs contract section first.

## Slice 5: Read API and frontend [ ] (contract not written)

GeoJSON/vector-tile endpoints, H3 aggregation, timeline and entity views, rollups.

## Later

Claims and credibility, narratives, entity relations, channel amplification graph,
alerts/watchlists, analyst annotations (feedback for prompt eval), external references
(sanctions lists, Wikidata, ACLED/GDELT).

## Done log

(append one line per completed slice or notable decision)
- Slice 1b: Added deterministic, idempotent fixture import and dev-profile runner; 8 tests pass.
