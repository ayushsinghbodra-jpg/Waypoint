-- Website accounts (email + password), login sessions, and per-day click counts for the charts.

ALTER TABLE owner ADD COLUMN email         VARCHAR(254);
ALTER TABLE owner ADD COLUMN password_hash VARCHAR(100);
-- Accounts created on the website have no API key until the user generates one.
ALTER TABLE owner ALTER COLUMN api_key_hash DROP NOT NULL;
CREATE UNIQUE INDEX owner_email_key ON owner (lower(email)) WHERE email IS NOT NULL;

-- Only the SHA-256 of the session token is stored, so a database leak does not hand out live sessions.
CREATE TABLE owner_session (
    token_hash VARCHAR(64) PRIMARY KEY,
    owner_id   BIGINT      NOT NULL REFERENCES owner (id) ON DELETE CASCADE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    expires_at TIMESTAMPTZ NOT NULL
);
CREATE INDEX owner_session_owner_idx  ON owner_session (owner_id);
CREATE INDEX owner_session_expiry_idx ON owner_session (expires_at);

-- One row per link per UTC day. Deleting a link deletes its history.
CREATE TABLE link_daily_clicks (
    link_id BIGINT NOT NULL REFERENCES short_url (id) ON DELETE CASCADE,
    day     DATE   NOT NULL,
    clicks  BIGINT NOT NULL,
    PRIMARY KEY (link_id, day)
);
CREATE INDEX short_url_owner_created_idx ON short_url (owner_id, created_at DESC);
