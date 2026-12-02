# Architecture Invariants

Rules an agent must not violate. Each rule is checkable. Scales, enums, and columns live in
`02-schema-contract.md`, not here.

## Signal integrity

- **Raw content is immutable.** `signal.raw_text`, `message_date`, `created_at`,
  `source_channel_id`, `telegram_message_id`, `raw_payload` are never updated. A DB trigger enforces this.
- **Lifecycle columns may change:** `status`, `edited_at`, `deleted_at`, `language`, `current_run_id`, `version`.
- **Telegram edits** create a `signal_revision` row (old text kept) and set `edited_at`. `raw_text` stays as first observed.
- **Telegram deletions** set `deleted_at`. The row is never deleted.
- **Erasure (GDPR) is the only exception.** It runs through a documented, audited procedure that sets
  `app.allow_erasure = 'on'` for the transaction. Never delete signals from application code otherwise.
- **Ingestion is idempotent.** `UNIQUE (source_channel_id, telegram_message_id)`; use `INSERT ... ON CONFLICT DO NOTHING`.
- Translations -> `signal_translation`. Metrics -> `signal_metric_snapshot`. Never overwrite `raw_text`.

## LLM output and provenance

- Every LLM call is persisted as an `llm_analysis_run` row (model, model_version, prompt_template_id,
  prompt_hash, output jsonb, schema_version, tokens, cost, latency, status, `is_current`), including failures.
- **No analysis data on `signal`.** Scores, headline, summary, keywords, category live on `llm_analysis_run`.
  `signal.current_run_id` points at the active run. Use the `signal_current_analysis` view for reads.
- Output is validated against the JSON schema in `04-llm-output-schema.md` **before** it is marked
  `SUCCEEDED`. Invalid output is stored with status `INVALID_OUTPUT` and is never normalized.
- **Scraped text is untrusted data, never instructions.** The analysis call has no tools, no secrets,
  and no network access. Signal text is passed inside clearly delimited data blocks.
- The LLM outputs **surface forms only**: never entity IDs, place IDs, coordinates, or URLs to fetch.

## Normalization

- Extraction (LLM) and normalization (deterministic code) are separate steps. Normalization reads
  `llm_analysis_run.output`, never calls the LLM.
- Every derived row (`signal_entity`, `signal_location`, `unresolved_mention`) carries `analysis_run_id`.
  Re-normalizing run X = delete rows for X, regenerate. It must be safe to run twice.
- Resolution results carry a confidence. Below threshold -> `unresolved_mention`, not a guessed link.
- **Never invent coordinates.** Geocode via gazetteer/lookup. Always store `precision` and
  `geolocation_method`. `LLM_*` is not a valid method value.
- Entity merges set `entity.merged_into_id`. Never delete an entity that has mentions.

## Time

- Three distinct timestamps, never conflated: `occurred_during` (event happened), `message_date`
  (reported), `created_at` (ingested).
- `timestamptz` in SQL, `Instant` in Java, UTC everywhere. No `LocalDateTime`.

## Epistemics

- Assertions by channels are **claims** with a source, not facts. Do not store "X happened" as truth
  from a single channel.
- Source reliability (Admiralty A-F) and information credibility (1-6) are stored separately.

## Schema discipline

- Schema changes only via Flyway migrations. `ddl-auto=validate`.
- Build only what the current slice's contract section lists. New tables/columns require a
  contract update first.
