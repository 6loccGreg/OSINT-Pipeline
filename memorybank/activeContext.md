# Active Context

Short, rewritten every session. Delete anything that is no longer true.

**Last updated:** 2026-12-07
**Current slice:** Slice 3 (Normalization: entities and places) complete.

## Next step

Slice 4 remains blocked until its contract section and embedding model/dimension are decided. Do not
start Slice 4 before both are recorded in the architecture/schema documentation.

## Decisions already made (do not reopen without reason)

- Raw `signal` content is immutable (DB trigger); lifecycle columns may change.
- Analysis data (scores, headline, summary, keywords, category) lives on `llm_analysis_run`, not `signal`.
- Categories are an enum; the old `categoryScore` column is dropped.
- Scores: 0-100, except sentiment (-100..100). Scales defined once in `02-schema-contract.md`.
- Coordinates come from gazetteer lookup only, never from the LLM.
- Java 21 + Spring Boot 3 + Flyway + Testcontainers.
- Fixtures first: no Telegram connection until Slice 1c. The collector is deferred and blocks nothing.
- Slice 2 is split: 2a (DB, validator, fake client, pipeline core) needs no vendor; 2b (real client, worker) does.
- Slice 2 schema objects already exist in V1; Slice 2a added no migration. LLM output validation uses
  networknt JSON Schema Validator 2.0.0 with Draft 2020-12.
- Slice 3 schema tables already exist in V1; V3 verifies the required tables, indexes, and
  `analysis_run_id` scoping columns without changing V1 or V2.
- Slice 3 entity matching uses exact aliases before fuzzy aliases; scores >=85 auto-link, 50-84 queue
  candidates, and scores below 50 are log-only. Gazetteer geometry is the only geometry source for
  normalized locations.
- Retry state is derived, not stored: attempts = count of non-`SUCCEEDED` runs for the signal. No new column.
- Deleted posts (`deleted_at` set) are not analysed.
- Slices 4 and 5 stay blocked until their contract sections are written.

## Open questions

- Scraper implementation (Slice 1c): in-process Java, or a separate worker (e.g. Python/Telethon) writing to the same DB? Not blocking.
- LLM provider/model for analysis. Blocks Slice 2b only.
- Retention period for raw payloads and signals (GDPR). Needed before any real data is collected.
- Embedding model and dimension. Needed before Slice 4.
- Frontend stack. Needed before Slice 5.

## Known gotchas

- Telegram message IDs are unique per channel only; always pair with `source_channel_id`.
- `created_at` needs `@Generated(event = EventType.INSERT)` or it stays null after `save()`.
- `signal_current_analysis` is a view over `signal.*`; recreate it if `signal` columns change.
- `idx_signal_new` only covers `status = 'NEW'`; if the 2a work queue also selects `ANALYSIS_FAILED`
  rows, check the query plan and extend the index in a migration if needed.
- Tests that touch `signal` raw columns must go through the erasure setting (`app.allow_erasure`) for cleanup.

## Session protocol

1. Read `01-architecture.md`, `03-stack-conventions.md`, this file, and the current slice in
   `02-schema-contract.md` (plus `04-llm-output-schema.md` for Slice 2 and 3).
2. Work only on the current slice.
3. Before finishing: run `./mvnw verify`, update `progress.md` (check boxes, done log) and this file.
