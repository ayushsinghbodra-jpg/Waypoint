-- Baseline schema, captured from what Hibernate (ddl-auto: update) generated.
-- The sequence increments by 50 on purpose: it must match the entity's
-- @SequenceGenerator allocationSize (default 50) or ID allocation breaks.
CREATE SEQUENCE seq START WITH 100000 INCREMENT BY 50;

CREATE TABLE short_url (
    id      BIGINT       NOT NULL,
    count   BIGINT       NOT NULL,
    created TIMESTAMP(6) NOT NULL,
    url     VARCHAR(1000) NOT NULL,
    CONSTRAINT short_url_pkey PRIMARY KEY (id),
    CONSTRAINT short_url_url_key UNIQUE (url)
);
