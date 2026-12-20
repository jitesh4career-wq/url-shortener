package com.example.urlshortener.persistence;

import com.example.urlshortener.domain.ClientView;
import com.example.urlshortener.domain.Role;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** Client accounts (the account columns of the clients table). */
@Repository
public class AccountRepository {

    private static final String COLUMNS = "id, email, role, password_hash, must_change_password, locked_until, disabled_at";

    private final JdbcClient jdbc;

    public AccountRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** An ADMIN or CLIENT account that can sign in with a password. */
    public Optional<AccountRow> findSignInAccount(String email) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM clients WHERE email = :email AND role IN ('ADMIN', 'CLIENT') "
                + "AND password_hash IS NOT NULL")
                .param("email", email)
                .query(AccountRepository::map)
                .optional();
    }

    public boolean emailExists(String email) {
        return jdbc.sql("SELECT count(*) FROM clients WHERE email = :email").param("email", email).query(Long.class).single() > 0;
    }

    /** Inserts an account; returns empty when the name is taken. */
    public Optional<UUID> insertAccount(String name, String email, String passwordHash, Role role, boolean mustChange) {
        return jdbc.sql("INSERT INTO clients (name, email, password_hash, role, must_change_password) "
                + "VALUES (:name, :email, :hash, :role, :must) ON CONFLICT (name) DO NOTHING RETURNING id")
                .param("name", name)
                .param("email", email)
                .param("hash", passwordHash)
                .param("role", role.name())
                .param("must", mustChange)
                .query(UUID.class)
                .optional();
    }

    /**
     * Counts a failed sign-in of an account that is not locked right now; the failure that reaches {@code maxFailures}
     * locks the account for {@code lockFor}. A lock that has ended starts the count again.
     */
    public void recordFailure(String email, int maxFailures, Duration lockFor) {
        jdbc.sql("""
                UPDATE clients SET
                  failed_logins = CASE WHEN locked_until IS NOT NULL THEN 1 ELSE failed_logins + 1 END,
                  locked_until = CASE
                    WHEN (CASE WHEN locked_until IS NOT NULL THEN 1 ELSE failed_logins + 1 END) >= :max
                      THEN now() + make_interval(secs => :secs)
                    ELSE NULL END
                WHERE email = :email AND role IN ('ADMIN', 'CLIENT') AND (locked_until IS NULL OR locked_until <= now())
                """)
                .param("max", maxFailures)
                .param("secs", (double) lockFor.toSeconds())
                .param("email", email)
                .update();
    }

    public void recordSuccess(UUID id) {
        jdbc.sql("UPDATE clients SET failed_logins = 0, locked_until = NULL WHERE id = :id").param("id", id).update();
    }

    public void updatePassword(UUID id, String passwordHash) {
        jdbc.sql("UPDATE clients SET password_hash = :hash, must_change_password = false WHERE id = :id")
                .param("hash", passwordHash)
                .param("id", id)
                .update();
    }

    /** Disables a CLIENT account (never an admin); false when there is no such active client. */
    public boolean disableClient(UUID id) {
        return jdbc.sql("UPDATE clients SET disabled_at = now() WHERE id = :id AND role = 'CLIENT' AND disabled_at IS NULL")
                .param("id", id)
                .update() == 1;
    }

    public List<ClientView> listAccounts() {
        return jdbc.sql("SELECT id, name, email, role, created_at, disabled_at FROM clients "
                + "WHERE role IN ('ADMIN', 'CLIENT') AND email IS NOT NULL ORDER BY created_at")
                .query((rs, n) -> new ClientView(rs.getObject("id", UUID.class), rs.getString("name"), rs.getString("email"),
                        Role.valueOf(rs.getString("role")), instant(rs, "created_at"), rs.getObject("disabled_at") != null))
                .list();
    }

    // ---------------------------------------------------------------- guests

    /** Inserts a guest client; empty when the random name happens to be taken. */
    public Optional<UUID> insertGuest(String name) {
        return jdbc.sql("INSERT INTO clients (name, role) VALUES (:name, 'GUEST') ON CONFLICT (name) DO NOTHING RETURNING id")
                .param("name", name)
                .query(UUID.class)
                .optional();
    }

    public long countActiveGuests() {
        return jdbc.sql("SELECT count(*) FROM clients WHERE role = 'GUEST' AND disabled_at IS NULL").query(Long.class).single();
    }

    /** Active guests whose keys have all ended or been revoked. */
    public List<UUID> endedGuests(int limit) {
        return jdbc.sql("""
                SELECT c.id FROM clients c
                WHERE c.role = 'GUEST' AND c.disabled_at IS NULL
                  AND NOT EXISTS (SELECT 1 FROM api_keys k WHERE k.client_id = c.id AND k.revoked_at IS NULL
                                  AND (k.ends_at IS NULL OR k.ends_at > now()))
                LIMIT :limit
                """)
                .param("limit", limit)
                .query(UUID.class)
                .list();
    }

    public void disableGuest(UUID id) {
        jdbc.sql("UPDATE clients SET disabled_at = now() WHERE id = :id AND role = 'GUEST'").param("id", id).update();
    }

    private static AccountRow map(ResultSet rs, int rowNum) throws SQLException {
        return new AccountRow(rs.getObject("id", UUID.class), rs.getString("email"), Role.valueOf(rs.getString("role")),
                rs.getString("password_hash"), rs.getBoolean("must_change_password"), instant(rs, "locked_until"),
                instant(rs, "disabled_at"));
    }

    static Instant instant(ResultSet rs, String column) throws SQLException {
        OffsetDateTime value = rs.getObject(column, OffsetDateTime.class);
        return value == null ? null : value.toInstant();
    }
}
