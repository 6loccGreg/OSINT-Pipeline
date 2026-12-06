# Project Brief

## Purpose

Ingest public Telegram channel posts (scraped), analyse them with an LLM, and turn them into
structured, queryable intelligence: entities, places, events, claims. Analysts explore the result
on a map, a timeline, and an entity view.

## Domains

Foreign relations, global terrorism, global military affairs, security policy, sanctions, cyber,
disinformation/influence operations.

## Users

- Analysts (primary): browse, filter, verify, and annotate signals/events.
- Operator (the developer): runs ingestion, re-runs analysis, tunes prompts.

## Pipeline

1. **Ingestion**: reads configured `source_channel`s and inserts `signal` rows (idempotent). During
   development this is a fixture importer (Slice 1b); the real Telegram collector (Slice 1c) comes later.
2. **Analysis**: LLM produces strict JSON, stored in `llm_analysis_run` (see `04-llm-output-schema.md`).
3. **Normalization** (deterministic code): resolves mentions into `entity` / `place`,
   writes `signal_entity` / `signal_location`.
4. **Later**: event clustering, claims/credibility, rollups, frontend, alerts.

The database schema is the contract between all components. The collector may be a separate process
or language; it only needs to honour `02-schema-contract.md`.

## Non-goals (prototype)

- No auth, RBAC, multi-tenancy, or production ops (CI/CD, HA, monitoring).
- No LLM-generated coordinates, ever.
- No private/closed-channel access and no collection of non-public data.
- No automated "truth" verdicts: the system stores claims with sources, analysts judge.
- No frontend before Slice 5.
- No graph database, no message broker, no microservices.
- No building a slice whose contract section is not yet written in `02-schema-contract.md`.

## Prototype success criteria

- Re-scraping a channel creates zero duplicates.
- Any signal's derived data can be deleted and regenerated from stored runs without re-calling the LLM.
- A signal can be traced: scraped row -> prompt version + model -> output JSON -> entities/places.
- Swapping the LLM model/prompt only requires a new `llm_analysis_run`; no migration.
- Hostile post text (prompt injection) cannot change pipeline behavior.

## Compliance notes (CH/EU context)

Content is personal data from public channels. Keep retention configurable, support audited
erasure (see invariants in `01-architecture.md`), and store only what analysis needs. The retention
period must be decided before any real data is collected.

## Memory bank map

- `projectbrief.md` (this file): stable scope and goals.
- `activeContext.md`: current slice, next step, open questions. Rewritten every session.
- `progress.md`: slice plan, acceptance criteria, done log.
- Rules and contracts: `01-architecture.md`, `02-schema-contract.md`, `03-stack-conventions.md`, `04-llm-output-schema.md`.
