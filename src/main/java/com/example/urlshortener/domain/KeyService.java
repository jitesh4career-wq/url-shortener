package com.example.urlshortener.domain;

import com.example.urlshortener.config.AppProperties;
import com.example.urlshortener.config.PortalProperties;
import com.example.urlshortener.persistence.ApiKeyRepository;
import java.time.Clock;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** API keys of one client: generate (shown once), renew with an overlap, revoke at once. */
@Service
public class KeyService {

    private final ApiKeyRepository keys;
    private final ApiKeyFactory factory;
    private final AppProperties app;
    private final PortalProperties portal;
    private final Clock clock;
    private final TransactionTemplate tx;

    public KeyService(ApiKeyRepository keys, ApiKeyFactory factory, AppProperties app, PortalProperties portal, Clock clock,
                      PlatformTransactionManager transactionManager) {
        this.keys = keys;
        this.factory = factory;
        this.app = app;
        this.portal = portal;
        this.clock = clock;
        this.tx = new TransactionTemplate(transactionManager);
    }

    public List<KeyView> list(UUID clientId) {
        return keys.list(clientId, app.keyPrefix());
    }

    /** Generates a named key; empty with a reason when the name is not acceptable. */
    public Outcome generate(UUID clientId, String name) {
        String clean = name == null ? "" : name.strip();
        if (clean.isEmpty() || clean.length() > 64) {
            return Outcome.refused("Enter a key name of 1 to 64 characters.");
        }
        NewKey key = factory.create(app.keyPrefix());
        try {
            keys.insert(clientId, clean, key.hash(), key.last4(), app.environment(), null);
        } catch (DuplicateKeyException e) {
            return Outcome.refused("You already have an active key with this name.");
        }
        return Outcome.created(clean, key);
    }

    /** Renews a key of this client: a new key with the same name; the old key works for the overlap period. */
    public Optional<Outcome> renew(UUID clientId, UUID keyId) {
        return tx.execute(status -> {
            Optional<String> name = keys.findActiveName(clientId, keyId);
            if (name.isEmpty()) {
                return Optional.<Outcome>empty();
            }
            NewKey fresh = factory.create(app.keyPrefix());
            String renamed = name.get() + " (renewed " + factory.randomToken(4) + ")";
            keys.endRenewed(clientId, keyId, renamed, clock.instant().plus(portal.keys().renewOverlap()));
            keys.insert(clientId, name.get(), fresh.hash(), fresh.last4(), app.environment(), null);
            return Optional.of(Outcome.created(name.get(), fresh));
        });
    }

    /** Revokes a key of this client at once; false when the client has no such key. */
    public boolean revoke(UUID clientId, UUID keyId) {
        return keys.revoke(clientId, keyId);
    }

    /**
     * Result of generate or renew.
     *
     * @param problem why it was refused, or null
     * @param name    key name
     * @param key     the new key (shown once), or null
     */
    public record Outcome(String problem, String name, NewKey key) {

        static Outcome refused(String problem) {
            return new Outcome(problem, null, null);
        }

        static Outcome created(String name, NewKey key) {
            return new Outcome(null, name, key);
        }

        public boolean ok() {
            return problem == null;
        }
    }
}
