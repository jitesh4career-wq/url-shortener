package com.example.urlshortener.persistence;

import com.example.urlshortener.domain.LinkRow;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Links and click batches in PostgreSQL. Hot paths are single statements. */
@Repository
public class LinkRepository {

    private final JdbcClient jdbc;
    private final TransactionTemplate tx;

    public LinkRepository(JdbcClient jdbc, PlatformTransactionManager transactionManager) {
        this.jdbc = jdbc;
        this.tx = new TransactionTemplate(transactionManager);
    }

    /** Inserts a link; false when the code exists already (active or deleted). */
    public boolean insert(String code, UUID clientId, String url, Instant createdAt) {
        int rows = jdbc.sql("INSERT INTO links (code, client_id, url, created_at) VALUES (:code, :client, :url, :created) "
                + "ON CONFLICT (code) DO NOTHING")
                .param("code", code)
                .param("client", clientId)
                .param("url", url)
                .param("created", OffsetDateTime.ofInstant(createdAt, ZoneOffset.UTC))
                .update();
        return rows == 1;
    }

    public Optional<LinkRow> find(String code) {
        return jdbc.sql("SELECT code, client_id, url, created_at, deleted_at, click_count, cache_purged "
                + "FROM links WHERE code = :code")
                .param("code", code)
                .query(LinkRepository::map)
                .optional();
    }

    /** Soft delete of an active link of this client; the row stays as tombstone. */
    public boolean softDelete(String code, UUID clientId) {
        return jdbc.sql("UPDATE links SET deleted_at = now(), cache_purged = false "
                + "WHERE code = :code AND client_id = :client AND deleted_at IS NULL")
                .param("code", code)
                .param("client", clientId)
                .update() == 1;
    }

    /** Number of links of this client that are not deleted. */
    public long countActive(UUID clientId) {
        return jdbc.sql("SELECT count(*) FROM links WHERE client_id = :client AND deleted_at IS NULL")
                .param("client", clientId)
                .query(Long.class)
                .single();
    }

    /** Soft-deletes every active link of a client; the purge reconciler then writes the cache gone markers. */
    public int softDeleteAll(UUID clientId) {
        return jdbc.sql("UPDATE links SET deleted_at = now(), cache_purged = false WHERE client_id = :client AND deleted_at IS NULL")
                .param("client", clientId)
                .update();
    }

    public void markPurged(String code) {
        jdbc.sql("UPDATE links SET cache_purged = true WHERE code = :code").param("code", code).update();
    }

    public List<String> pendingPurge(int limit) {
        return jdbc.sql("SELECT code FROM links WHERE deleted_at IS NOT NULL AND cache_purged = false LIMIT :limit")
                .param("limit", limit)
                .query(String.class)
                .list();
    }

    public void addClicks(String code, long count) {
        jdbc.sql("UPDATE links SET click_count = GREATEST(click_count + :n, 0) WHERE code = :code")
                .param("n", count)
                .param("code", code)
                .update();
    }

    /** Adds a batch of counts exactly once: the click_flush primary key rejects a second application. */
    public void applyBatch(UUID batchId, Map<String, Long> counts) {
        tx.executeWithoutResult(status -> {
            int rows = jdbc.sql("INSERT INTO click_flush (batch_id, applied_at) VALUES (:id, now()) ON CONFLICT DO NOTHING")
                    .param("id", batchId)
                    .update();
            if (rows == 1) {
                new TreeMap<>(counts).forEach(this::addClicks);
            }
        });
    }

    private static LinkRow map(ResultSet rs, int rowNum) throws SQLException {
        OffsetDateTime deleted = rs.getObject("deleted_at", OffsetDateTime.class);
        return new LinkRow(rs.getString("code"), rs.getObject("client_id", UUID.class), rs.getString("url"),
                rs.getObject("created_at", OffsetDateTime.class).toInstant(), deleted == null ? null : deleted.toInstant(),
                rs.getLong("click_count"), rs.getBoolean("cache_purged"));
    }
}
