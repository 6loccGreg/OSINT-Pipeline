CREATE EXTENSION IF NOT EXISTS vector;

CREATE TABLE signal_embedding (
  signal_id    bigint NOT NULL REFERENCES signal(id),
  model_name   text NOT NULL,
  dimensions   int NOT NULL CHECK (dimensions = 768),
  embedding    vector(768) NOT NULL,
  content_hash char(64) NOT NULL,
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
