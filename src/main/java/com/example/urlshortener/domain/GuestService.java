package com.example.urlshortener.domain;

import com.example.urlshortener.config.AppProperties;
import com.example.urlshortener.config.PortalProperties;
import com.example.urlshortener.persistence.AccountRepository;
import com.example.urlshortener.persistence.ApiKeyRepository;
import com.example.urlshortener.persistence.LinkRepository;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Guest access to the sandbox: a guest client with one key that ends after the guest TTL. */
@Service
public class GuestService {

    private static final Logger LOG = LoggerFactory.getLogger(GuestService.class);

    private final AccountRepository accounts;
    private final ApiKeyRepository keys;
    private final LinkRepository links;
    private final ApiKeyFactory factory;
    private final AppProperties app;
    private final PortalProperties portal;
    private final Clock clock;
    private final MeterRegistry registry;
    private final TransactionTemplate tx;

    public GuestService(AccountRepository accounts, ApiKeyRepository keys, LinkRepository links, ApiKeyFactory factory,
                        AppProperties app, PortalProperties portal, Clock clock, MeterRegistry registry,
                        PlatformTransactionManager transactionManager) {
        this.accounts = accounts;
        this.keys = keys;
        this.links = links;
        this.factory = factory;
        this.app = app;
        this.portal = portal;
        this.clock = clock;
        this.registry = registry;
        this.tx = new TransactionTemplate(transactionManager);
    }

    public boolean enabled() {
        return portal.guestsEnabled(app);
    }

    /** Creates a guest client and its key, which ends after the guest TTL. */
    public Guest create() {
        if (!enabled()) {
            throw new IllegalStateException("Guests are not enabled");
        }
        Guest guest = tx.execute(status -> {
            Optional<UUID> id = Optional.empty();
            String name = "";
            for (int i = 0; id.isEmpty() && i < 5; i++) {
                name = "guest-" + factory.randomToken(10);
                id = accounts.insertGuest(name);
            }
            UUID clientId = id.orElseThrow(() -> new IllegalStateException("No free guest name"));
            NewKey key = factory.create(app.keyPrefix());
            Instant endsAt = clock.instant().plus(portal.guest().ttl());
            keys.insert(clientId, "guest", key.hash(), key.last4(), app.environment(), endsAt);
            return new Guest(clientId, name, key, endsAt);
        });
        registry.counter("portal.guests.created").increment();
        return guest;
    }

    public long activeGuests() {
        return accounts.countActiveGuests();
    }

    /** Ends guests whose key has run out: their links are soft-deleted, keys revoked, the client disabled. */
    public int expireEnded() {
        int ended = 0;
        for (UUID guest : accounts.endedGuests(100)) {
            tx.executeWithoutResult(status -> {
                links.softDeleteAll(guest);
                keys.revokeAll(guest);
                accounts.disableGuest(guest);
            });
            ended++;
        }
        if (ended > 0) {
            LOG.info("Ended {} guest(s)", ended);
        }
        return ended;
    }

    /**
     * A new guest.
     *
     * @param clientId guest client id
     * @param name     guest name
     * @param key      the guest key, shown once
     * @param endsAt   when the key and the session end
     */
    public record Guest(UUID clientId, String name, NewKey key, Instant endsAt) {
    }
}
