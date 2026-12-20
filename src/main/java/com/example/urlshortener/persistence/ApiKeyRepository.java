package com.example.urlshortener.persistence;

import com.example.urlshortener.domain.KeyView;
import com.example.urlshortener.domain.Role;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * API keys, looked up by the SHA-256 hash of the key. A key is valid when it is not revoked, has not passed its
 * {@code ends_at}, and its client is not disabled. Every portal change has the client id in its WHERE clause.
 */
@Repository
public class ApiKeyRepository {

    private final JdbcClient jdbc;

    public ApiKeyRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public Optional<KeyOwner> findActiveKey(String keyHash) {
        return jdbc.sql("""
                SELECT k.id, k.client_id, c.role FROM api_keys k JOIN clients c ON c.id = k.client_id
                WHERE k.key_hash = :hash AND k.revoked_at IS NULL AND (k.ends_at IS NULL OR k.ends_at > now())
                  AND c.disabled_at IS NULL
                """)
                .param("hash", keyHash)
                .query((rs, n) -> new KeyOwner(rs.getObject("id", UUID.class), rs.getObject("client_id", UUID.class),
                        Role.valueOf(rs.getString("role"))))
                .optional();
    }

    public Optional<UUID> findClientId(String keyHash) {
        return findActiveKey(keyHash).map(KeyOwner::clientId);
    }

    /** Records use at most once a minute per key, so API calls do not each cause a write. */
    public void touchLastUsed(UUID keyId) {
        jdbc.sql("UPDATE api_keys SET last_used_at = now() WHERE id = :id "
                + "AND (last_used_at IS NULL OR last_used_at < now() - interval '1 minute')")
                .param("id", keyId)
                .update();
    }

    /** Inserts a key; throws DuplicateKeyException when the client already has an active key with that name. */
    public UUID insert(UUID clientId, String name, String keyHash, String last4, String environment, Instant endsAt) {
        return jdbc.sql("INSERT INTO api_keys (client_id, name, key_hash, last4, environment, ends_at) "
                + "VALUES (:client, :name, :hash, :last4, :env, :ends) RETURNING id")
                .param("client", clientId)
                .param("name", name)
                .param("hash", keyHash)
                .param("last4", last4)
                .param("env", environment)
                .param("ends", endsAt == null ? null : OffsetDateTime.ofInstant(endsAt, ZoneOffset.UTC))
                .query(UUID.class)
                .single();
    }

    public List<KeyView> list(UUID clientId, String prefix) {
        return jdbc.sql("SELECT id, name, last4, created_at, last_used_at, ends_at, revoked_at, "
                + "(revoked_at IS NULL AND ends_at IS NOT NULL AND ends_at <= now()) AS expired "
                + "FROM api_keys WHERE client_id = :client ORDER BY created_at DESC")
                .param("client", clientId)
                .query((rs, n) -> {
                    String status;
                    if (rs.getObject("revoked_at") != null) {
                        status = "revoked";
                    } else if (rs.getBoolean("expired")) {
                        status = "expired";
                    } else {
                        status = "active";
                    }
                    String name = rs.getString("name");
                    String last4 = rs.getString("last4");
                    return new KeyView(rs.getObject("id", UUID.class), name == null ? "(unnamed)" : name,
                            prefix + "…" + (last4 == null ? "????" : last4), AccountRepository.instant(rs, "created_at"),
                            AccountRepository.instant(rs, "last_used_at"), AccountRepository.instant(rs, "ends_at"), status);
                })
                .list();
    }

    /** The name of an active key of this client, if there is one. */
    public Optional<String> findActiveName(UUID clientId, UUID keyId) {
        return jdbc.sql("SELECT coalesce(name, '(unnamed)') FROM api_keys WHERE id = :id AND client_id = :client "
                + "AND revoked_at IS NULL AND (ends_at IS NULL OR ends_at > now())")
                .param("id", keyId)
                .param("client", clientId)
                .query(String.class)
                .optional();
    }

    /** Lets a renewed key run out: renames it so the new key can take its name, and sets ends_at. */
    public boolean endRenewed(UUID clientId, UUID keyId, String renamedTo, Instant endsAt) {
        return jdbc.sql("UPDATE api_keys SET name = :name, ends_at = :ends WHERE id = :id AND client_id = :client "
                + "AND revoked_at IS NULL")
                .param("name", renamedTo)
                .param("ends", OffsetDateTime.ofInstant(endsAt, ZoneOffset.UTC))
                .param("id", keyId)
                .param("client", clientId)
                .update() == 1;
    }

    /** Revokes a key of this client; false when the client has no such key. */
    public boolean revoke(UUID clientId, UUID keyId) {
        int rows = jdbc.sql("UPDATE api_keys SET revoked_at = coalesce(revoked_at, now()) WHERE id = :id AND client_id = :client")
                .param("id", keyId)
                .param("client", clientId)
                .update();
        return rows == 1;
    }

    public void revokeAll(UUID clientId) {
        jdbc.sql("UPDATE api_keys SET revoked_at = now() WHERE client_id = :client AND revoked_at IS NULL")
                .param("client", clientId)
                .update();
    }

    /** Idempotently creates the client named bootstrap and its key hash. */
    public void ensureBootstrap(String keyHash, String environment) {
        jdbc.sql("INSERT INTO clients (name) VALUES ('bootstrap') ON CONFLICT (name) DO NOTHING").update();
        jdbc.sql("INSERT INTO api_keys (client_id, key_hash, environment) "
                + "SELECT id, :hash, :env FROM clients WHERE name = 'bootstrap' ON CONFLICT (key_hash) DO NOTHING")
                .param("hash", keyHash)
                .param("env", environment)
                .update();
    }
}
