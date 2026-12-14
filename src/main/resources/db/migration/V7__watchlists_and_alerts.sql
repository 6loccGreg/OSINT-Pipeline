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
