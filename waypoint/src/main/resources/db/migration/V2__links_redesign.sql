-- Phase 4: one URL may have many short codes; codes become a stored column
-- (custom aliases are possible); links can expire, be one-time, and be owned.

CREATE TABLE owner (
    id            BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    name          VARCHAR(100) NOT NULL,
    -- SHA-256 (hex) of the API key. The key itself is shown once and never stored.
    api_key_hash  VARCHAR(64)  NOT NULL UNIQUE,
    created_at    TIMESTAMPTZ  NOT NULL DEFAULT now()
);

ALTER TABLE short_url DROP CONSTRAINT short_url_url_key;
ALTER TABLE short_url RENAME COLUMN created TO created_at;

-- code is nullable here and made NOT NULL + UNIQUE by V3 after the backfill.
ALTER TABLE short_url ADD COLUMN code        VARCHAR(32);
ALTER TABLE short_url ADD COLUMN owner_id    BIGINT REFERENCES owner (id) ON DELETE SET NULL;
ALTER TABLE short_url ADD COLUMN expires_at  TIMESTAMPTZ;
ALTER TABLE short_url ADD COLUMN one_time    BOOLEAN NOT NULL DEFAULT FALSE;
ALTER TABLE short_url ADD COLUMN consumed_at TIMESTAMPTZ;

CREATE INDEX short_url_owner_idx ON short_url (owner_id);

-- IDs are now handed out by the application via nextval('seq'), one at a time.
ALTER SEQUENCE seq INCREMENT BY 1;
