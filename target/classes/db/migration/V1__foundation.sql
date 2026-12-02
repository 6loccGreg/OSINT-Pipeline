CREATE EXTENSION IF NOT EXISTS postgis;

CREATE TABLE source_channel (
  id                      bigserial PRIMARY KEY,
  telegram_channel_id     bigint  NOT NULL UNIQUE,
  username                text,
  title                   text,
  language                text,
  country_code            char(2),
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
  message_date              timestamptz NOT NULL,
  raw_text                  text    NOT NULL DEFAULT '',
  language                  text,
  content_hash              char(64),
  forwarded_from_channel_id bigint,
  forwarded_message_id      bigint,
  reply_to_message_id       bigint,
  urls                      text[]  NOT NULL DEFAULT '{}',
  has_media                 boolean NOT NULL DEFAULT false,
  raw_payload               jsonb,
  status                    text    NOT NULL DEFAULT 'NEW'
    CHECK (status IN ('NEW','ANALYZED','ANALYSIS_FAILED','REVIEWED','DISMISSED')),
  edited_at                 timestamptz,
  deleted_at                timestamptz,
  created_at                timestamptz NOT NULL DEFAULT now(),
  version                   bigint  NOT NULL DEFAULT 0,
  CONSTRAINT uq_signal_channel_message UNIQUE (source_channel_id, telegram_message_id)
);
CREATE INDEX idx_signal_channel_date ON signal (source_channel_id, message_date DESC);
CREATE INDEX idx_signal_message_date ON signal (message_date DESC);
CREATE INDEX idx_signal_content_hash ON signal (content_hash);
CREATE INDEX idx_signal_new ON signal (id) WHERE status = 'NEW';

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

CREATE TABLE signal_revision (
  id          bigserial PRIMARY KEY,
  signal_id   bigint NOT NULL REFERENCES signal(id),
  revision_no int    NOT NULL,
  raw_text    text   NOT NULL,
  edit_date   timestamptz,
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

CREATE TABLE prompt_template (
  id                    bigserial PRIMARY KEY,
  name                  text NOT NULL,
  version               int  NOT NULL,
  body                  text NOT NULL,
  output_schema_version text NOT NULL,
  body_hash             char(64) NOT NULL,
  created_at            timestamptz NOT NULL DEFAULT now(),
  UNIQUE (name, version)
);

CREATE TABLE llm_analysis_run (
  id                 bigserial PRIMARY KEY,
  signal_id          bigint NOT NULL REFERENCES signal(id),
  prompt_template_id bigint NOT NULL REFERENCES prompt_template(id),
  prompt_hash        char(64) NOT NULL,
  model              text NOT NULL,
  model_version      text,
  schema_version     text NOT NULL,
  status             text NOT NULL CHECK (status IN ('SUCCEEDED','FAILED','INVALID_OUTPUT')),
  output             jsonb NOT NULL DEFAULT '{}',
  error              text,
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

CREATE TABLE entity (
  id             bigserial PRIMARY KEY,
  type           text NOT NULL CHECK (type IN ('PERSON','ORGANIZATION','MILITARY_UNIT','GOVERNMENT_BODY','ARMED_GROUP','WEAPON_SYSTEM','VESSEL','AIRCRAFT','FACILITY','LEGISLATION','TREATY','OTHER')),
  canonical_name text NOT NULL,
  description    text,
  wikidata_qid   text UNIQUE,
  country_code   char(2),
  attributes     jsonb NOT NULL DEFAULT '{}',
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
  place_type      text NOT NULL,
  country_code    char(2),
  geonames_id     bigint UNIQUE,
  wikidata_qid    text UNIQUE,
  geom            geography(Geometry, 4326),
  h3_r5           text,
  h3_r7           text,
  parent_place_id bigint REFERENCES place(id),
  created_at      timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX idx_place_geom ON place USING gist (geom);
CREATE INDEX idx_place_name ON place (lower(name));

CREATE TABLE signal_entity (
  id                    bigserial PRIMARY KEY,
  signal_id             bigint NOT NULL REFERENCES signal(id),
  analysis_run_id       bigint NOT NULL REFERENCES llm_analysis_run(id),
  entity_id             bigint NOT NULL REFERENCES entity(id),
  surface_form          text   NOT NULL,
  role                  text   NOT NULL CHECK (role IN ('ACTOR','TARGET','VICTIM','SOURCE','MENTIONED')),
  sentiment_score       smallint CHECK (sentiment_score BETWEEN -100 AND 100),
  resolution_confidence smallint NOT NULL CHECK (resolution_confidence BETWEEN 0 AND 100),
  resolution_method     text NOT NULL,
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
  geom               geography(Point, 4326),
  confidence         smallint NOT NULL CHECK (confidence BETWEEN 0 AND 100),
  UNIQUE (analysis_run_id, place_id, role, surface_form)
);
CREATE INDEX idx_sl_signal ON signal_location (signal_id);
CREATE INDEX idx_sl_place ON signal_location (place_id);
CREATE INDEX idx_sl_geom ON signal_location USING gist (geom);

CREATE TABLE unresolved_mention (
  id               bigserial PRIMARY KEY,
  signal_id        bigint NOT NULL REFERENCES signal(id),
  analysis_run_id  bigint NOT NULL REFERENCES llm_analysis_run(id),
  mention_kind     text NOT NULL CHECK (mention_kind IN ('ENTITY','LOCATION')),
  surface_form     text NOT NULL,
  role             text,
  type_hint        text,
  candidates       jsonb NOT NULL DEFAULT '[]',
  status           text NOT NULL DEFAULT 'PENDING' CHECK (status IN ('PENDING','RESOLVED','REJECTED')),
  resolved_entity_id bigint REFERENCES entity(id),
  resolved_place_id  bigint REFERENCES place(id),
  created_at       timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX idx_um_pending ON unresolved_mention (id) WHERE status = 'PENDING';
