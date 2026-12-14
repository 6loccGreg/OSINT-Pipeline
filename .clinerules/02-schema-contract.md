# Schema Contract

Source of truth for tables, columns, enums, scales, and constraints. If code and this file
disagree, this file wins; update it first, then migrate.

## Global conventions

- snake_case, `text` (never `varchar(255)`), `timestamptz`, `bigserial` PKs unless stated.
- Enums are `text` + `CHECK (... IN (...))`, mirrored by Java enums with `@Enumerated(EnumType.STRING)`.
- JSON in `jsonb`, arrays in `text[]`, always `NOT NULL DEFAULT` empty value unless nullable is stated.
- Every FK has an index on the referencing column.

## Scales and enums (single home)

| Name                      | Values                                                                                                                                   |
| ------------------------- | ---------------------------------------------------------------------------------------------------------------------------------------- |
| `urgency_score`           | 0-100. 0 = timeless/background, 50 = developing within days, 100 = ongoing/imminent action                                               |
| `threat_level_score`      | 0-100. 0 = no threat, 100 = mass-casualty / strategic escalation                                                                         |
| `confidence_score`        | 0-100. Model's confidence in its own extraction (not truth of the content)                                                               |
| `sentiment_score`         | -100..100. -100 hostile/negative, 0 neutral, 100 positive (tone of the post)                                                             |
| `category`                | MILITARY, TERRORISM, DIPLOMACY, SECURITY_POLICY, CYBER, SANCTIONS_ECONOMIC, POLITICAL, DISINFORMATION, HUMANITARIAN, OTHER               |
| `signal.status`           | NEW, ANALYZED, ANALYSIS_FAILED, REVIEWED, DISMISSED                                                                                      |
| `affiliation`             | UNKNOWN, OFFICIAL, STATE_MEDIA, NEWS_AGENCY, MILITARY_BLOGGER, OSINT_ANALYST, PARTISAN, ARMED_GROUP                                      |
| `reliability_grade`       | A-F (Admiralty; F = cannot be judged, the default)                                                                                       |
| `entity.type`             | PERSON, ORGANIZATION, MILITARY_UNIT, GOVERNMENT_BODY, ARMED_GROUP, WEAPON_SYSTEM, VESSEL, AIRCRAFT, FACILITY, LEGISLATION, TREATY, OTHER |
| `signal_entity.role`      | ACTOR, TARGET, VICTIM, SOURCE, MENTIONED                                                                                                 |
| `signal_location.role`    | EVENT_LOCATION, MENTIONED, ORIGIN, DESTINATION                                                                                           |
| `precision`               | EXACT, SETTLEMENT, REGION, COUNTRY                                                                                                       |
| `geolocation_method`      | GAZETTEER, ANALYST_VERIFIED, IMAGE_GEOLOC                                                                                                |
| `place.place_type`        | COUNTRY, ADMIN1, ADMIN2, CITY, SETTLEMENT, BASE, PORT, AIRPORT, BORDER_CROSSING, WATER_BODY, STRAIT, OTHER                               |
| `llm_analysis_run.status` | SUCCEEDED, FAILED, INVALID_OUTPUT                                                                                                        |

---

# SLICE 1: Foundation and ingestion

```sql
CREATE EXTENSION IF NOT EXISTS postgis;
CREATE EXTENSION IF NOT EXISTS vector;

CREATE TABLE source_channel (
  id                      bigserial PRIMARY KEY,
  telegram_channel_id     bigint  NOT NULL UNIQUE,
  username                text,
  title                   text,
  language                text,            -- ISO 639-1
  country_code            char(2),         -- ISO 3166-1 alpha-2
  affiliation             text    NOT NULL DEFAULT 'UNKNOWN'
    CHECK (affiliation IN ('UNKNOWN','OFFICIAL','STATE_MEDIA','NEWS_AGENCY','MILITARY_BLOGGER','OSINT_ANALYST','PARTISAN','ARMED_GROUP')),
  reliability_grade       char(1) NOT NULL DEFAULT 'F' CHECK (reliability_grade IN ('A','B','C','D','E','F')),
  active                  boolean NOT NULL DEFAULT true,
  last_scraped_message_id bigint,
  notes                   text,
  created_at              timestamptz NOT NULL DEFAULT now(),
  updated_at              timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE signal (
  id                        bigserial PRIMARY KEY,
  source_channel_id         bigint  NOT NULL REFERENCES source_channel(id),
  telegram_message_id       bigint  NOT NULL,
  message_date              timestamptz NOT NULL,          -- when POSTED
  raw_text                  text    NOT NULL DEFAULT '',   -- '' allowed for media-only posts
  language                  text,                          -- ISO 639-1, detected at ingestion
  content_hash              char(64),                      -- sha256 hex of whitespace/case-normalized raw_text
  forwarded_from_channel_id bigint,                        -- Telegram id, may not exist in source_channel
  forwarded_message_id      bigint,
  reply_to_message_id       bigint,
  urls                      text[]  NOT NULL DEFAULT '{}',
  has_media                 boolean NOT NULL DEFAULT false,
  raw_payload               jsonb,                         -- original Telegram object
  status                    text    NOT NULL DEFAULT 'NEW'
    CHECK (status IN ('NEW','ANALYZED','ANALYSIS_FAILED','REVIEWED','DISMISSED')),
  edited_at                 timestamptz,
  deleted_at                timestamptz,
  created_at                timestamptz NOT NULL DEFAULT now(),   -- when INGESTED
  version                   bigint  NOT NULL DEFAULT 0,           -- optimistic lock
  CONSTRAINT uq_signal_channel_message UNIQUE (source_channel_id, telegram_message_id)
);
CREATE INDEX idx_signal_channel_date ON signal (source_channel_id, message_date DESC);
CREATE INDEX idx_signal_message_date ON signal (message_date DESC);
CREATE INDEX idx_signal_content_hash ON signal (content_hash);
CREATE INDEX idx_signal_new ON signal (id) WHERE status = 'NEW';   -- work queue
-- Later slice: signal.current_run_id (see Slice 2)

CREATE FUNCTION signal_guard() RETURNS trigger AS $$
BEGIN
  IF current_setting('app.allow_erasure', true) = 'on' THEN
    IF TG_OP = 'DELETE' THEN RETURN OLD; END IF;
    RETURN NEW;
  END IF;
  IF TG_OP = 'DELETE' THEN
    RAISE EXCEPTION 'signal rows are immutable: DELETE blocked';
  END IF;
  IF NEW.source_channel_id IS DISTINCT FROM OLD.source_channel_id
     OR NEW.telegram_message_id IS DISTINCT FROM OLD.telegram_message_id
     OR NEW.message_date        IS DISTINCT FROM OLD.message_date
     OR NEW.raw_text            IS DISTINCT FROM OLD.raw_text
     OR NEW.raw_payload         IS DISTINCT FROM OLD.raw_payload
     OR NEW.created_at          IS DISTINCT FROM OLD.created_at THEN
    RAISE EXCEPTION 'signal raw columns are immutable';
  END IF;
  RETURN NEW;
END $$ LANGUAGE plpgsql;
CREATE TRIGGER trg_signal_guard BEFORE UPDATE OR DELETE ON signal
  FOR EACH ROW EXECUTE FUNCTION signal_guard();

CREATE TABLE signal_revision (          -- previous text of edited posts
  id          bigserial PRIMARY KEY,
  signal_id   bigint NOT NULL REFERENCES signal(id),
  revision_no int    NOT NULL,          -- 1 = first superseded text
  raw_text    text   NOT NULL,
  edit_date   timestamptz,              -- Telegram edit timestamp if known
  observed_at timestamptz NOT NULL DEFAULT now(),
  UNIQUE (signal_id, revision_no)
);

CREATE TABLE signal_translation (
  id              bigserial PRIMARY KEY,
  signal_id       bigint NOT NULL REFERENCES signal(id),
  target_language text   NOT NULL,
  text            text   NOT NULL,
  model           text   NOT NULL,
  created_at      timestamptz NOT NULL DEFAULT now(),
  UNIQUE (signal_id, target_language, model)
);

CREATE TABLE signal_metric_snapshot (
  id          bigserial PRIMARY KEY,
  signal_id   bigint NOT NULL REFERENCES signal(id),
  captured_at timestamptz NOT NULL DEFAULT now(),
  views       bigint,
  forwards    bigint,
  replies     bigint,
  reactions   jsonb NOT NULL DEFAULT '{}',
  UNIQUE (signal_id, captured_at)
);

CREATE TABLE ingestion_run (
  id                bigserial PRIMARY KEY,
  source_channel_id bigint NOT NULL REFERENCES source_channel(id),
  started_at        timestamptz NOT NULL DEFAULT now(),
  finished_at       timestamptz,
  status            text NOT NULL DEFAULT 'RUNNING' CHECK (status IN ('RUNNING','SUCCEEDED','FAILED')),
  first_message_id  bigint,
  last_message_id   bigint,
  messages_seen     int NOT NULL DEFAULT 0,
  messages_inserted int NOT NULL DEFAULT 0,
  error             text
);
CREATE INDEX idx_ingestion_run_channel ON ingestion_run (source_channel_id, started_at DESC);
```

Java: `@Column(updatable = false)` on all immutable `signal` columns; `created_at` uses
`@Generated(event = EventType.INSERT)` with `insertable = false, updatable = false`.

---

# SLICE 2: LLM provenance

```sql
CREATE TABLE prompt_template (
  id                    bigserial PRIMARY KEY,
  name                  text NOT NULL,
  version               int  NOT NULL,
  body                  text NOT NULL,
  output_schema_version text NOT NULL,          -- matches 04-llm-output-schema.md
  body_hash             char(64) NOT NULL,      -- sha256 of body
  created_at            timestamptz NOT NULL DEFAULT now(),
  UNIQUE (name, version)
);

CREATE TABLE llm_analysis_run (
  id                 bigserial PRIMARY KEY,
  signal_id          bigint NOT NULL REFERENCES signal(id),
  prompt_template_id bigint NOT NULL REFERENCES prompt_template(id),
  prompt_hash        char(64) NOT NULL,         -- sha256 of the fully rendered prompt
  model              text NOT NULL,
  model_version      text,
  schema_version     text NOT NULL,
  status             text NOT NULL CHECK (status IN ('SUCCEEDED','FAILED','INVALID_OUTPUT')),
  output             jsonb NOT NULL DEFAULT '{}',   -- full validated JSON (raw text if INVALID_OUTPUT: {"raw": "..."})
  error              text,
  -- Denormalized from output for querying; NULL unless status = SUCCEEDED
  headline           text,
  summary            text,
  keywords           text[] NOT NULL DEFAULT '{}',
  category           text CHECK (category IN ('MILITARY','TERRORISM','DIPLOMACY','SECURITY_POLICY','CYBER','SANCTIONS_ECONOMIC','POLITICAL','DISINFORMATION','HUMANITARIAN','OTHER')),
  urgency_score      smallint CHECK (urgency_score      BETWEEN 0 AND 100),
  threat_level_score smallint CHECK (threat_level_score BETWEEN 0 AND 100),
  confidence_score   smallint CHECK (confidence_score   BETWEEN 0 AND 100),
  sentiment_score    smallint CHECK (sentiment_score    BETWEEN -100 AND 100),
  input_tokens       int,
  output_tokens      int,
  cost_usd           numeric(10,6),
  latency_ms         int,
  is_current         boolean NOT NULL DEFAULT false,
  created_at         timestamptz NOT NULL DEFAULT now(),
  CONSTRAINT chk_succeeded_complete CHECK (status <> 'SUCCEEDED' OR (
    headline IS NOT NULL AND category IS NOT NULL AND urgency_score IS NOT NULL
    AND threat_level_score IS NOT NULL AND confidence_score IS NOT NULL AND sentiment_score IS NOT NULL))
);
CREATE UNIQUE INDEX uq_run_current ON llm_analysis_run (signal_id) WHERE is_current;
CREATE INDEX idx_run_signal ON llm_analysis_run (signal_id, created_at DESC);
CREATE INDEX idx_run_threat ON llm_analysis_run (threat_level_score) WHERE is_current;
CREATE INDEX idx_run_keywords ON llm_analysis_run USING gin (keywords);
CREATE INDEX idx_run_output ON llm_analysis_run USING gin (output jsonb_path_ops);

ALTER TABLE signal ADD COLUMN current_run_id bigint REFERENCES llm_analysis_run(id);
CREATE INDEX idx_signal_current_run ON signal (current_run_id);

CREATE VIEW signal_current_analysis AS
SELECT s.*, r.headline, r.summary, r.keywords, r.category,
       r.urgency_score, r.threat_level_score, r.confidence_score, r.sentiment_score,
       r.model, r.schema_version, r.created_at AS analyzed_at
FROM signal s JOIN llm_analysis_run r ON r.id = s.current_run_id;
```

Behavior: promoting a run = in one transaction set the old run `is_current=false`, the new run
`is_current=true`, `signal.current_run_id=<new>`, and `signal.status='ANALYZED'`. Only `SUCCEEDED`
runs may be promoted.

---

# SLICE 3: Normalization (entities and places)

```sql
CREATE TABLE entity (
  id             bigserial PRIMARY KEY,
  type           text NOT NULL CHECK (type IN ('PERSON','ORGANIZATION','MILITARY_UNIT','GOVERNMENT_BODY','ARMED_GROUP','WEAPON_SYSTEM','VESSEL','AIRCRAFT','FACILITY','LEGISLATION','TREATY','OTHER')),
  canonical_name text NOT NULL,
  description    text,
  wikidata_qid   text UNIQUE,
  country_code   char(2),
  attributes     jsonb NOT NULL DEFAULT '{}',       -- type-specific (rank, hull number, ICAO hex ...)
  merged_into_id bigint REFERENCES entity(id),
  first_seen_at  timestamptz,
  last_seen_at   timestamptz,
  created_at     timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX idx_entity_type_name ON entity (type, lower(canonical_name));

CREATE TABLE entity_alias (
  entity_id bigint NOT NULL REFERENCES entity(id),
  alias     text   NOT NULL,
  language  text,
  PRIMARY KEY (entity_id, alias)
);
CREATE INDEX idx_alias_lower ON entity_alias (lower(alias));

CREATE TABLE place (
  id              bigserial PRIMARY KEY,
  name            text NOT NULL,
  name_local      text,
  place_type      text NOT NULL,                    -- see place.place_type enum
  country_code    char(2),
  geonames_id     bigint UNIQUE,
  wikidata_qid    text UNIQUE,
  geom            geography(Geometry, 4326),        -- point or polygon
  h3_r5           text,
  h3_r7           text,
  parent_place_id bigint REFERENCES place(id),
  created_at      timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX idx_place_geom ON place USING gist (geom);
CREATE INDEX idx_place_name ON place (lower(name));

CREATE TABLE signal_entity (                        -- a resolved mention
  id                    bigserial PRIMARY KEY,
  signal_id             bigint NOT NULL REFERENCES signal(id),
  analysis_run_id       bigint NOT NULL REFERENCES llm_analysis_run(id),
  entity_id             bigint NOT NULL REFERENCES entity(id),
  surface_form          text   NOT NULL,
  role                  text   NOT NULL CHECK (role IN ('ACTOR','TARGET','VICTIM','SOURCE','MENTIONED')),
  sentiment_score       smallint CHECK (sentiment_score BETWEEN -100 AND 100),
  resolution_confidence smallint NOT NULL CHECK (resolution_confidence BETWEEN 0 AND 100),
  resolution_method     text NOT NULL,              -- ALIAS_EXACT, ALIAS_FUZZY, EMBEDDING, WIKIDATA, ANALYST
  UNIQUE (analysis_run_id, entity_id, role, surface_form)
);
CREATE INDEX idx_se_signal ON signal_entity (signal_id);
CREATE INDEX idx_se_entity ON signal_entity (entity_id);

CREATE TABLE signal_location (
  id                 bigserial PRIMARY KEY,
  signal_id          bigint NOT NULL REFERENCES signal(id),
  analysis_run_id    bigint NOT NULL REFERENCES llm_analysis_run(id),
  place_id           bigint NOT NULL REFERENCES place(id),
  surface_form       text   NOT NULL,
  role               text   NOT NULL CHECK (role IN ('EVENT_LOCATION','MENTIONED','ORIGIN','DESTINATION')),
  precision          text   NOT NULL CHECK (precision IN ('EXACT','SETTLEMENT','REGION','COUNTRY')),
  geolocation_method text   NOT NULL CHECK (geolocation_method IN ('GAZETTEER','ANALYST_VERIFIED','IMAGE_GEOLOC')),
  geom               geography(Point, 4326),        -- override only for ANALYST_VERIFIED / IMAGE_GEOLOC
  confidence         smallint NOT NULL CHECK (confidence BETWEEN 0 AND 100),
  UNIQUE (analysis_run_id, place_id, role, surface_form)
);
CREATE INDEX idx_sl_signal ON signal_location (signal_id);
CREATE INDEX idx_sl_place ON signal_location (place_id);
CREATE INDEX idx_sl_geom ON signal_location USING gist (geom);

CREATE TABLE unresolved_mention (                   -- below-threshold or no-candidate mentions
  id               bigserial PRIMARY KEY,
  signal_id        bigint NOT NULL REFERENCES signal(id),
  analysis_run_id  bigint NOT NULL REFERENCES llm_analysis_run(id),
  mention_kind     text NOT NULL CHECK (mention_kind IN ('ENTITY','LOCATION')),
  surface_form     text NOT NULL,
  role             text,
  type_hint        text,
  candidates       jsonb NOT NULL DEFAULT '[]',     -- [{id, name, score}]
  status           text NOT NULL DEFAULT 'PENDING' CHECK (status IN ('PENDING','RESOLVED','REJECTED')),
  resolved_entity_id bigint REFERENCES entity(id),
  resolved_place_id  bigint REFERENCES place(id),
  created_at       timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX idx_um_pending ON unresolved_mention (id) WHERE status = 'PENDING';
```

Resolution thresholds (initial, tunable in config, not in schema): auto-link >= 85, queue 50-84
as `unresolved_mention` with candidates, discard < 50 (log only).

---

# SLICE 4: Events and embeddings

```sql
CREATE EXTENSION IF NOT EXISTS vector;

CREATE TABLE signal_embedding (
  signal_id    bigint NOT NULL REFERENCES signal(id),
  model_name   text NOT NULL,                       -- gemini-embedding-2; fake client only in offline tests
  dimensions   int NOT NULL CHECK (dimensions = 768),
  embedding    vector(768) NOT NULL,
  content_hash char(64) NOT NULL,                   -- hash of the exact normalized text sent to the embedding client
  created_at   timestamptz NOT NULL DEFAULT now(),
  PRIMARY KEY (signal_id, model_name)
);
CREATE INDEX idx_signal_embedding_cosine
  ON signal_embedding USING hnsw (embedding vector_cosine_ops);

CREATE TABLE event (
  id               bigserial PRIMARY KEY,
  title            text NOT NULL,
  summary          text,
  event_type       text NOT NULL,
  primary_place_id bigint REFERENCES place(id),
  start_at         timestamptz NOT NULL,
  end_at           timestamptz,
  signal_count     int NOT NULL DEFAULT 0 CHECK (signal_count >= 0),
  status           text NOT NULL DEFAULT 'ACTIVE'
    CHECK (status IN ('ACTIVE','RESOLVED','MERGED')),
  created_at       timestamptz NOT NULL DEFAULT now(),
  updated_at       timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX idx_event_primary_place ON event (primary_place_id);
CREATE INDEX idx_event_start_at ON event (start_at DESC);
CREATE INDEX idx_event_status ON event (status);

CREATE TABLE event_signal (
  event_id         bigint NOT NULL REFERENCES event(id),
  signal_id        bigint NOT NULL REFERENCES signal(id),
  similarity_score numeric(6,5) NOT NULL CHECK (similarity_score BETWEEN -1 AND 1),
  added_at         timestamptz NOT NULL DEFAULT now(),
  PRIMARY KEY (event_id, signal_id)
);
CREATE INDEX idx_event_signal_signal ON event_signal (signal_id);

CREATE TABLE event_entity (
  event_id      bigint NOT NULL REFERENCES event(id),
  entity_id     bigint NOT NULL REFERENCES entity(id),
  mention_count int NOT NULL CHECK (mention_count > 0),
  PRIMARY KEY (event_id, entity_id)
);
CREATE INDEX idx_event_entity_entity ON event_entity (entity_id);
```

Embedding and clustering behavior:

- Production embeddings use Google AI Studio `gemini-embedding-2`; the persisted vector size
  is always 768. `FakeEmbeddingClient` is a deterministic offline substitute for tests and
  never calls the network. The embedding row is keyed by `(signal_id, model_name)` and is
  refreshed when the normalized source-text hash changes. Empty normalized text and deleted
  signals are not embedded or clustered.
- Similarity is cosine similarity (`1 - (embedding_a <=> embedding_b)`). A signal is eligible
  for an event only when its best similarity to a member signal is at least `0.82` and adding
  it keeps the event's full member-message-date span within 48 hours. `event.start_at` /
  `event.end_at` track the earliest/latest member `signal.message_date`.
- When multiple candidate events meet both hard conditions, rank them by best cosine
  similarity, adding `0.05` for at least one shared current-run normalized entity and `0.05`
  when the signal's resolved place is within 25 km of the event's `primary_place_id`; choose
  the highest boosted score, breaking ties by lowest event id. Persist the unboosted best
  cosine in `event_signal.similarity_score`. Place distance uses PostGIS geography distance;
  entity overlap uses current-run `signal_entity` data.
- Process eligible signals in deterministic `(message_date, id)` order. Re-running clustering
  on an unchanged input snapshot must preserve the same event memberships, avoid duplicate
  events/memberships, and recompute `signal_count` and `event_entity.mention_count` to the
  same values. `event_entity.mention_count` counts current-run normalized mention rows for
  that entity among the event's signals.
- V5 must ensure the `vector` extension exists before creating `vector(768)`. This is
  included because the inspected V1 migration creates PostGIS but does not create `vector`,
  although `03-stack-conventions.md` says V1 creates both.

---

# SLICE 5: Read API and frontend

No new tables or Flyway migrations required; reads existing Slice 1–4 tables and the
`signal_current_analysis` view.

## HTTP Read API contract (read-only, JSON / GeoJSON)

All endpoints are read-only (`GET`), return UTC ISO-8601 timestamps, never expose `raw_payload`,
and exclude soft-deleted signals (`deleted_at IS NULL`) unless stated otherwise. Pagination uses
`limit` (default `50`, max `200`) and `offset` (default `0`).

1. **`GET /api/events`**
   - Filters (all optional): `status` (`ACTIVE|RESOLVED|MERGED`), `eventType`, `from` / `to`
     (ISO-8601 `Instant`, intersecting `[start_at, COALESCE(end_at, start_at)]`), `entityId`
     (matches events containing that entity or any entity merged into it), `bbox`
     (`minLon,minLat,maxLon,maxLat` against `primary_place_id` PostGIS geometry).
   - Ordered by `start_at DESC, id DESC`.
   - Returns `{ items: EventSummary[], total: long, limit: int, offset: int }`, where each item
     includes `id`, `title`, `summary`, `eventType`, `status`, `startAt`, `endAt`, `signalCount`,
     and optional `primaryPlace` (`{ id, name, countryCode, placeType, lon, lat }`).

2. **`GET /api/events/{id}`**
   - Returns `404` if not found.
   - Returns `EventDetail`: all `EventSummary` fields plus `signals[]` (ordered by
     `message_date ASC, id ASC`, with `similarityScore`, `headline`, `category`, scores, channel
     info) and `entities[]` (ordered by `mention_count DESC, canonical_name ASC`).

3. **`GET /api/map/events.geojson`**
   - Accepts the same filters as `GET /api/events` (minus pagination, capped at 500 features).
   - Only includes events whose `primary_place_id` has a non-null `place.geom`.
   - Returns RFC 7946 GeoJSON `FeatureCollection` using `ST_AsGeoJSON(ST_Centroid(p.geom::geometry))`
     so every feature has a valid Point geometry derived strictly from gazetteer `place.geom`
     (never LLM-invented coordinates), with `properties` containing event summary metadata.

4. **`GET /api/signals`**
   - Backed by `signal_current_analysis` joined with `source_channel` (`deleted_at IS NULL`).
   - Filters (optional): `category`, `channelId`, `minThreat` (0–100), `from` / `to`
     (`message_date`), `q` (case-insensitive substring match on `headline`, `summary`, `raw_text`).
   - Ordered by `message_date DESC, id DESC`.
   - Returns `{ items: SignalSummary[], total: long, limit: int, offset: int }`.

5. **`GET /api/signals/{id}`**
   - Returns `404` if not found or soft-deleted.
   - Returns `SignalDetail`: signal + current analysis fields, channel metadata, current-run
     resolved `entities[]`, current-run resolved `locations[]` (with gazetteer lon/lat), and
     linked `eventIds[]`.

6. **`GET /api/entities`**
   - Lists canonical (non-merged, `merged_into_id IS NULL`) entities with optional `type` and `q`
     (matches `canonical_name` or any `entity_alias.alias` across the merge tree) filters.
   - Ordered by `mentionCount DESC, canonical_name ASC`.
   - Returns `{ items: EntitySummary[], total: long, limit: int, offset: int }`.

7. **`GET /api/entities/{id}`**
   - Returns `404` if not found.
   - Follows `merged_into_id` transitively (recursive CTE) to resolve the canonical entity and
     aggregates all `aliases[]`, `mergedEntityIds[]`, current-run `signals[]` (newest first, up
     to 50), and `events[]` (newest first, up to 50) across the entire merge chain.

---

# SLICE 5b: Analyst Triage, Channel Management & Interactive Collector Auth

No new tables or Flyway migrations required; operates on existing `unresolved_mention`, `entity`,
`entity_alias`, `signal_entity`, `signal_location`, and `source_channel` tables.

## HTTP Write/Read Contract

1. **`GET /api/unresolved-mentions`** — lists mentions filtered by `status` (default `PENDING`)
   and optional `mentionKind` (`ENTITY|LOCATION`), ordered by `created_at DESC, id DESC`.
2. **`POST /api/unresolved-mentions/{id}/resolve`** — resolves a `PENDING` mention:
   - For `ENTITY`: links to `entityId` (must exist and not be merged; if merged, resolves to its
     canonical root), optionally inserts `surface_form` into `entity_alias` (`addAlias: true` by
     default), inserts `signal_entity` with `resolution_confidence = 100` and
     `resolution_method = 'ANALYST'` (`ON CONFLICT DO NOTHING`), and marks `unresolved_mention`
     `status = 'RESOLVED'`, `resolved_entity_id = <canonicalId>`.
   - For `LOCATION`: links to `placeId` (must exist), inserts `signal_location` with
     `geolocation_method = 'ANALYST_VERIFIED'`, `confidence = 100` (`ON CONFLICT DO NOTHING`),
     and marks `unresolved_mention` `status = 'RESOLVED'`, `resolved_place_id = <placeId>`.
3. **`POST /api/unresolved-mentions/{id}/reject`** — marks a `PENDING` mention `REJECTED`.
4. **`POST /api/entities/{id}/merge`** — body `{ targetEntityId }`: merges entity `id` into
   `targetEntityId` (setting `merged_into_id = targetCanonicalId`), rejecting self-merges and
   cycles with `400 Bad Request`. Never deletes entities.
5. **`GET /api/channels`**, **`POST /api/channels`**, **`PATCH /api/channels/{id}`** — lists
   channels, creates a new `source_channel` (`telegramChannelId`, `username`, `title`, `language`,
   `countryCode`, `affiliation`, `reliabilityGrade`, `notes`), and updates mutable metadata
   (`active`, `reliabilityGrade`, `affiliation`, `title`, `notes`).
6. **Go Collector Interactive Auth (`collector/cmd/collector/main.go`)** — uses `gotd/td`
   `client.Auth().IfNecessary(...)` with terminal code/2FA prompts when `TELEGRAM_PHONE` is set
   and no authenticated session exists yet.

---

# SLICE 6: Claims and credibility

```sql
CREATE TABLE claim (
  id                 bigserial PRIMARY KEY,
  canonical_text     text NOT NULL,
  normalized_hash    char(64) NOT NULL UNIQUE,
  credibility_grade  char(1) NOT NULL DEFAULT '6' CHECK (credibility_grade IN ('1','2','3','4','5','6')),
  status             text NOT NULL DEFAULT 'UNVERIFIED'
    CHECK (status IN ('UNVERIFIED','CORROBORATED','CONTESTED','REFUTED')),
  first_seen_at      timestamptz NOT NULL DEFAULT now(),
  last_seen_at       timestamptz NOT NULL DEFAULT now(),
  created_at         timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX idx_claim_status ON claim (status);
CREATE INDEX idx_claim_last_seen ON claim (last_seen_at DESC);

CREATE TABLE claim_evidence (
  id               bigserial PRIMARY KEY,
  claim_id         bigint NOT NULL REFERENCES claim(id),
  signal_id        bigint NOT NULL REFERENCES signal(id),
  analysis_run_id  bigint NOT NULL REFERENCES llm_analysis_run(id),
  source_stance    text NOT NULL CHECK (source_stance IN ('ASSERTS','REPORTS_OTHERS','DENIES','QUESTIONS')),
  attributed_to    text,
  extracted_text   text NOT NULL,
  created_at       timestamptz NOT NULL DEFAULT now(),
  UNIQUE (analysis_run_id, claim_id, source_stance)
);
CREATE INDEX idx_ce_claim ON claim_evidence (claim_id);
CREATE INDEX idx_ce_signal ON claim_evidence (signal_id);
CREATE INDEX idx_ce_run ON claim_evidence (analysis_run_id);
```

Claim normalization and API behavior:

- `ClaimNormalizationService` deterministically reads `llm_analysis_run.output.claims[]` (never
  calls the LLM), scoped by `analysis_run_id` (re-running deletes and regenerates only rows for
  that `analysis_run_id`).
- Claims are deduplicated by `normalized_hash` (SHA-256 of whitespace/case/punctuation-normalized
  claim text).
- Claim status is derived from current-run, non-deleted `claim_evidence`: `CONTESTED` if both
  supporting (`ASSERTS`/`REPORTS_OTHERS`) and contesting (`DENIES`/`QUESTIONS`) stances exist,
  `CORROBORATED` if >= 2 distinct channels support it with no contestation, else `UNVERIFIED`.
  Source reliability (`source_channel.reliability_grade`, A–F) remains separate from information
  credibility (`claim.credibility_grade`, 1–6).
- HTTP API: `GET /api/claims` (filters: `status`, `credibilityGrade`, `q`, `limit`, `offset`),
  `GET /api/claims/{id}` (full evidence with channel reliability grades), and `PATCH /api/claims/{id}`
  (analyst override of `credibilityGrade` and `status`).

---

# SLICE 7: Spatial rollups and watchlists/alerts

```sql
CREATE TABLE watchlist (
  id               bigserial PRIMARY KEY,
  name             text NOT NULL UNIQUE,
  description      text,
  active           boolean NOT NULL DEFAULT true,
  keywords         text[] NOT NULL DEFAULT '{}',
  categories       text[] NOT NULL DEFAULT '{}',
  entity_ids       bigint[] NOT NULL DEFAULT '{}',
  min_threat_level smallint CHECK (min_threat_level BETWEEN 0 AND 100),
  center_geom      geography(Point, 4326),
  radius_km        double precision CHECK (radius_km IS NULL OR radius_km > 0),
  created_at       timestamptz NOT NULL DEFAULT now(),
  updated_at       timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX idx_watchlist_active ON watchlist (id) WHERE active;

CREATE TABLE alert (
  id              bigserial PRIMARY KEY,
  watchlist_id    bigint NOT NULL REFERENCES watchlist(id),
  signal_id       bigint NOT NULL REFERENCES signal(id),
  matched_rules   text[] NOT NULL DEFAULT '{}',
  status          text NOT NULL DEFAULT 'OPEN' CHECK (status IN ('OPEN','ACKNOWLEDGED','DISMISSED')),
  created_at      timestamptz NOT NULL DEFAULT now(),
  acknowledged_at timestamptz,
  UNIQUE (watchlist_id, signal_id)
);
CREATE INDEX idx_alert_status ON alert (status, created_at DESC);
CREATE INDEX idx_alert_signal ON alert (signal_id);
```

Rollup and alerting behavior:

- `WatchlistEvaluatorService` evaluates active watchlists against a signal's current analysis run,
  current-run entities (traversing `merged_into_id`), and PostGIS `ST_DWithin` against `center_geom`
  (`radius_km * 1000` meters). Every configured criterion on a watchlist must match (AND semantics),
  and alerts are inserted idempotently via `ON CONFLICT (watchlist_id, signal_id) DO NOTHING`.
- Wired into `SignalPipelineOrchestrator` after clustering.
- `GET /api/map/density.geojson?cellDegrees=0.5` aggregates geolocated events into PostGIS spatial
  grid cells (`ST_SnapToGrid`) returning an RFC 7946 `FeatureCollection` with `eventCount` and
  `signalCount` properties.
- `GET/POST/PATCH /api/watchlists` and `GET/PATCH /api/alerts` manage watchlists and alert status.

---

# NOT YET IN CONTRACT (do not build)

`conflict`, `narrative`, `entity_relation`, `channel_relation`, `case*`, `app_user`,
`audit_log`, `external_reference`. Add to this file (with DDL) before implementing.
