CREATE TABLE clients (
    id         uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    name       text NOT NULL UNIQUE,
    created_at timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE api_keys (
    id          uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    client_id   uuid NOT NULL REFERENCES clients (id),
    key_hash    varchar(64) NOT NULL UNIQUE CHECK (length(key_hash) = 64),
    environment varchar(8) NOT NULL CHECK (environment IN ('sandbox', 'prod')),
    created_at  timestamptz NOT NULL DEFAULT now(),
    revoked_at  timestamptz NULL
);

CREATE TABLE links (
    code         varchar(32) COLLATE "C" PRIMARY KEY,
    client_id    uuid NOT NULL REFERENCES clients (id),
    url          varchar(2048) NOT NULL,
    created_at   timestamptz NOT NULL,
    deleted_at   timestamptz NULL,
    click_count  bigint NOT NULL DEFAULT 0,
    cache_purged boolean NOT NULL DEFAULT true,
    CONSTRAINT links_code_format CHECK (code ~ '^[A-Za-z0-9_-]{3,32}$')
) WITH (fillfactor = 85);

CREATE INDEX links_pending_purge_idx ON links (deleted_at)
    WHERE deleted_at IS NOT NULL AND cache_purged = false;

CREATE TABLE click_flush (
    batch_id   uuid PRIMARY KEY,
    applied_at timestamptz NOT NULL
);
