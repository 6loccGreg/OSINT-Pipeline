# Active Context

Short, rewritten every session. Delete anything that is no longer true.

**Last updated:** 2026-12-03
**Current slice:** Slice 1b (Fixture importer) complete; Slice 2 is next.

## Next step

Implement Slice 2 (LLM provenance and analysis pipeline) from `02-schema-contract.md` and
`04-llm-output-schema.md`.

## Decisions already made (do not reopen without reason)

- Raw `signal` content is immutable (DB trigger); lifecycle columns may change.
- Analysis data (scores, headline, summary, keywords, category) lives on `llm_analysis_run`, not `signal`.
- Categories are an enum; the old `categoryScore` column is dropped.
- Scores: 0-100, except sentiment (-100..100). Scales defined once in `02-schema-contract.md`.
- Coordinates come from gazetteer lookup only, never from the LLM.
- Java 21 + Spring Boot 3 + Flyway + Testcontainers.

## Open questions

- Scraper implementation: in-process Java, or a separate worker (e.g. Python/Telethon) writing to the same DB?
- LLM provider/model for analysis (needed in Slice 2, not before).
- Gazetteer source and coverage for Slice 3 (GeoNames subset by country is the default).
- Retention period for raw payloads and signals (GDPR; needed before real data is collected).
- Embedding model and dimension (needed in Slice 4).

## Known gotchas

- Telegram message IDs are unique per channel only; always pair with `source_channel_id`.
- `created_at` needs `@Generated(event = EventType.INSERT)` or it stays null after `save()`.
- `signal_current_analysis` is a view over `signal.*`; recreate it if `signal` columns change.

## Session protocol

1. Read `01-architecture.md`, `03-stack-conventions.md`, this file, and the current slice in
   `02-schema-contract.md`.
2. Work only on the current slice.
3. Before finishing: run `./mvnw verify`, update `progress.md` and this file.
