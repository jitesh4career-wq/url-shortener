# Operator note: clients and API keys without a portal (v1a)

Until the client portal (v1b) exists, the platform team creates clients and keys by hand.

1. Generate a key: `tm_live_` (production) or `tm_test_` (sandbox) followed by 32 random letters and digits
   (at least 192 bits of randomness).
2. Compute its SHA-256 hash as 64 hex characters, for example `printf '%s' "$KEY" | sha256sum`.
3. Insert the rows; only the hash is stored:

```sql
INSERT INTO clients (name) VALUES ('acme');
INSERT INTO api_keys (client_id, key_hash, environment)
SELECT id, '<sha256-hex>', 'prod' FROM clients WHERE name = 'acme';
```

4. Hand the plain key to the client once. Revoke a key with `UPDATE api_keys SET revoked_at = now() WHERE key_hash = ...`;
   it stops working immediately.

The optional setting `app.security.bootstrap-client-key` (environment variable `APP_SECURITY_BOOTSTRAP_CLIENT_KEY`) creates a
client named `bootstrap` with that key at start-up. It is empty by default and is meant for tests and the sandbox.
