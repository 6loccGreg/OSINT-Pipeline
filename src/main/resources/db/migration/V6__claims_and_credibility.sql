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
