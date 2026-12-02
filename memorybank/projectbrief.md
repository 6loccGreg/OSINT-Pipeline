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

1. **Scraper/worker** reads configured `source_channel`s and inserts `signal` rows (idempotent).
2. **Analysis**: LLM produces strict JSON, stored in `llm_analysis_run` (see `04-llm-output-schema.md`).
3. **Normalization** (deterministic code): resolves mentions into `entity` / `place`,
   writes `signal_entity` / `signal_location`.
4. **Later**: event clustering, claims/credibility, rollups, frontend, alerts.

The database schema is the contract between all components. The scraper may be a separate process
or language; it only needs to honour `02-schema-contract.md`.

## Non-goals (prototype)

- No auth, RBAC, multi-tenancy, or production ops (CI/CD, HA, monitoring).
- No LLM-generated coordinates, ever.
- No private/closed-channel access and no collection of non-public data.
- No automated "truth" verdicts: the system stores claims with sources, analysts judge.
- No frontend before Slice 5.
- No graph database, no message broker, no microservices.

## Prototype success criteria

- Re-scraping a channel creates zero duplicates.
- Any signal's derived data can be deleted and regenerated from stored runs without re-calling the LLM.
- A signal can be traced: scraped row -> prompt version + model -> output JSON -> entities/places.
- Swapping the LLM model/prompt only requires a new `llm_analysis_run`; no migration.

## Compliance notes (CH/EU context)

Content is personal data from public channels. Keep retention configurable, support audited
erasure (see invariants in `01-architecture.md`), and store only what analysis needs.
