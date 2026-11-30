CREATE EXTENSION IF NOT EXISTS vector;

CREATE TABLE IF NOT EXISTS documents (
  id          serial PRIMARY KEY,
  path        text NOT NULL UNIQUE,
  content_sha text NOT NULL,
  indexed_at  timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE IF NOT EXISTS chunks (
  id              bigserial PRIMARY KEY,
  doc_id          int NOT NULL REFERENCES documents(id) ON DELETE CASCADE,
  profile         text NOT NULL,
  ordinal         int NOT NULL,
  heading         text NOT NULL,
  body            text NOT NULL,
  token_count     int NOT NULL,
  embedding       vector(384) NOT NULL,
  embedding_model text NOT NULL,
  UNIQUE (doc_id, profile, ordinal)
);

CREATE TABLE IF NOT EXISTS chunk_terms (
  chunk_id bigint NOT NULL REFERENCES chunks(id) ON DELETE CASCADE,
  profile  text NOT NULL,
  term     text NOT NULL,
  tf       int NOT NULL,
  PRIMARY KEY (chunk_id, term)
);
CREATE INDEX IF NOT EXISTS chunk_terms_profile_term ON chunk_terms (profile, term);

CREATE TABLE IF NOT EXISTS index_meta (
  profile    text PRIMARY KEY,
  model_name text NOT NULL,
  dim        int NOT NULL,
  chunk_size int NOT NULL,
  updated_at timestamptz NOT NULL DEFAULT now()
);
