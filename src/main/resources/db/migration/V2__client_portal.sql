-- v1b client portal (TRIM-21 to TRIM-25) and guest sandbox. Forward-only; new columns are nullable or defaulted.
ALTER TABLE clients
    ADD COLUMN email                varchar(254) NULL,
    ADD COLUMN password_hash        varchar(100) NULL,
    ADD COLUMN role                 varchar(8)   NOT NULL DEFAULT 'CLIENT',
    ADD COLUMN must_change_password boolean      NOT NULL DEFAULT false,
    ADD COLUMN failed_logins        integer      NOT NULL DEFAULT 0,
    ADD COLUMN locked_until         timestamptz  NULL,
    ADD COLUMN disabled_at          timestamptz  NULL,
    ADD CONSTRAINT clients_role_check CHECK (role IN ('ADMIN', 'CLIENT', 'GUEST'));

CREATE UNIQUE INDEX clients_email_uq ON clients (email) WHERE email IS NOT NULL;
CREATE INDEX clients_active_guest_idx ON clients (created_at) WHERE role = 'GUEST' AND disabled_at IS NULL;

ALTER TABLE api_keys
    ADD COLUMN name         varchar(80) NULL,
    ADD COLUMN last4        char(4)     NULL,
    ADD COLUMN last_used_at timestamptz NULL,
    ADD COLUMN ends_at      timestamptz NULL;

CREATE UNIQUE INDEX api_keys_client_name_uq ON api_keys (client_id, name) WHERE revoked_at IS NULL AND name IS NOT NULL;
CREATE INDEX api_keys_client_idx ON api_keys (client_id);
CREATE INDEX links_client_active_idx ON links (client_id) WHERE deleted_at IS NULL;
