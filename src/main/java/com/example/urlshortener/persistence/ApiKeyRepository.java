package com.example.urlshortener.persistence;

import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** API keys are looked up by the SHA-256 hash of the key; revoked keys are never found. */
@Repository
public class ApiKeyRepository {

    private final JdbcClient jdbc;

    public ApiKeyRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public Optional<UUID> findClientId(String keyHash) {
        return jdbc.sql("SELECT client_id FROM api_keys WHERE key_hash = :hash AND revoked_at IS NULL")
                .param("hash", keyHash)
                .query(UUID.class)
                .optional();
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
