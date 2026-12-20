package com.example.urlshortener.domain;

import com.example.urlshortener.persistence.LinkCache;
import com.example.urlshortener.persistence.LinkRepository;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import org.springframework.stereotype.Service;

/** Resolves a code to its target: Redis first, PostgreSQL on a miss or when Redis fails. */
@Service
public class RedirectService {

    public static final String GONE = "~gone";

    private final LinkCache cache;
    private final LinkRepository links;
    private final ClickService clicks;
    private final MeterRegistry registry;

    public RedirectService(LinkCache cache, LinkRepository links, ClickService clicks, MeterRegistry registry) {
        this.cache = cache;
        this.links = links;
        this.clicks = clicks;
        this.registry = registry;
    }

    /** Returns the target URL, or throws 404, 410 or 503. Only a returned URL with count=true counts as a click. */
    public String resolve(String code, boolean count) {
        Timer.Sample sample = Timer.start(registry);
        try {
            String url = lookup(code);
            if (count) {
                clicks.record(code);
            }
            result("found");
            return url;
        } finally {
            sample.stop(registry.timer("urls.redirect"));
        }
    }

    private String lookup(String code) {
        if (!LinkRules.isCode(code)) {
            result("not_found");
            throw ApiException.notFound();
        }
        String cached = cached(code);
        if (cached == null) {
            return fromDatabase(code);
        }
        if (GONE.equals(cached)) {
            result("gone");
            throw ApiException.gone();
        }
        return cached;
    }

    private String cached(String code) {
        try {
            String value = cache.get(code);
            registry.counter("urls.cache.requests", "result", value == null ? "miss" : "hit").increment();
            return value;
        } catch (RuntimeException e) {
            registry.counter("urls.cache.requests", "result", "error").increment();
            return null;
        }
    }

    private String fromDatabase(String code) {
        LinkRow row = links.find(code).orElse(null);
        if (row == null) {
            result("not_found");
            throw ApiException.notFound();
        }
        if (row.deleted()) {
            fill(code, GONE);
            result("gone");
            throw ApiException.gone();
        }
        fill(code, row.url());
        return row.url();
    }

    private void fill(String code, String value) {
        try {
            cache.fillIfAbsent(code, value);
        } catch (RuntimeException e) {
            registry.counter("urls.cache.fill.errors").increment();
        }
    }

    private void result(String result) {
        registry.counter("urls.redirects", "result", result).increment();
    }
}
