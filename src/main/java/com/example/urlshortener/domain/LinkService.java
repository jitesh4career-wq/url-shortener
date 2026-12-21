package com.example.urlshortener.domain;

import com.example.urlshortener.config.AppProperties;
import com.example.urlshortener.config.PortalProperties;
import com.example.urlshortener.domain.ApiException.FieldError;
import com.example.urlshortener.persistence.LinkCache;
import com.example.urlshortener.persistence.LinkRepository;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/** Create, details and delete of links. PostgreSQL is the truth; the cache is best effort except for delete. */
@Service
public class LinkService {

    private static final Logger LOG = LoggerFactory.getLogger(LinkService.class);
    private static final int MAX_ATTEMPTS = 5;

    private final LinkRepository links;
    private final LinkCache cache;
    private final CodeGenerator generator;
    private final ClickService clicks;
    private final MeterRegistry registry;
    private final String baseHost;
    private final int guestMaxLinks;

    public LinkService(LinkRepository links, LinkCache cache, CodeGenerator generator, ClickService clicks,
                       MeterRegistry registry, AppProperties props, PortalProperties portal) {
        this.links = links;
        this.cache = cache;
        this.generator = generator;
        this.clicks = clicks;
        this.registry = registry;
        this.baseHost = props.baseHost();
        this.guestMaxLinks = portal.guest().maxLinks();
    }

    /** Creates a link for a normal client. */
    public LinkRow create(UUID clientId, Object url, Object alias) {
        return create(clientId, url, alias, false);
    }

    /**
     * Creates a link. The raw values come straight from the JSON body, so their types are checked here. A guest may
     * hold at most the configured number of active links.
     */
    public LinkRow create(UUID clientId, Object url, Object alias, boolean guest) {
        List<FieldError> errors = new ArrayList<>();
        String target = null;
        if (url instanceof String text) {
            String message = LinkRules.checkUrl(text, baseHost);
            if (message == null) {
                target = text;
            } else {
                errors.add(new FieldError("url", message));
            }
        } else {
            errors.add(new FieldError("url", "must be a non-blank string"));
        }
        String chosen = null;
        if (alias instanceof String text) {
            String message = LinkRules.checkAlias(text);
            if (message == null) {
                chosen = text;
            } else {
                errors.add(new FieldError("alias", message));
            }
        } else if (alias != null) {
            errors.add(new FieldError("alias", "must be a string"));
        }
        if (!errors.isEmpty()) {
            throw ApiException.validation(errors);
        }
        if (guest && links.countActive(clientId) >= guestMaxLinks) {
            throw ApiException.rateLimited("Guest keys allow at most " + guestMaxLinks + " links.");
        }
        Instant now = Instant.now().truncatedTo(ChronoUnit.MILLIS);
        String code;
        if (chosen != null) {
            if (!links.insert(chosen, clientId, target, now)) {
                throw ApiException.aliasTaken();
            }
            code = chosen;
        } else {
            code = insertGenerated(clientId, target, now);
        }
        registry.counter("urls.shortened").increment();
        try {
            cache.putActive(code, target);
        } catch (RuntimeException e) {
            LOG.warn("Cache fill after create failed");
        }
        return new LinkRow(code, clientId, target, now, null, 0L, true);
    }

    private String insertGenerated(UUID clientId, String target, Instant now) {
        for (int attempt = 0; attempt < MAX_ATTEMPTS; attempt++) {
            String code = generator.next();
            if (links.insert(code, clientId, target, now)) {
                return code;
            }
            registry.counter("urls.code.collisions").increment();
        }
        throw ApiException.unavailable("No free code could be generated, please retry.");
    }

    /** Details of an own active link, with every click served so far included. */
    public LinkRow details(UUID clientId, String code) {
        LinkRow row = own(clientId, code);
        if (row.deleted()) {
            throw ApiException.gone();
        }
        clicks.flush();
        return own(clientId, code);
    }

    public void delete(UUID clientId, String code) {
        if (links.softDelete(code, clientId)) {
            purge(code);
            links.markPurged(code);
            return;
        }
        LinkRow row = own(clientId, code);
        if (!row.cachePurged()) {
            purge(code);
            links.markPurged(code);
        }
        throw ApiException.gone();
    }

    /** Retries cache purges that failed earlier, so a deleted link cannot come back after a Redis outage. */
    public void reconcilePurges() {
        try {
            for (String code : links.pendingPurge(100)) {
                cache.putGone(code);
                links.markPurged(code);
            }
        } catch (RuntimeException e) {
            LOG.debug("Purge reconciliation postponed");
        }
    }

    private LinkRow own(UUID clientId, String code) {
        return links.find(code).filter(row -> row.clientId().equals(clientId)).orElseThrow(ApiException::notFound);
    }

    private void purge(String code) {
        try {
            cache.putGone(code);
        } catch (RuntimeException first) {
            try {
                cache.putGone(code);
            } catch (RuntimeException second) {
                throw ApiException.unavailable("The link is deleted but cached copies could not be removed yet; retry.");
            }
        }
    }
}
