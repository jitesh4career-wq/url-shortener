package com.example.urlshortener.domain;

import com.example.urlshortener.persistence.ClickBuffer;
import com.example.urlshortener.persistence.LinkRepository;
import jakarta.annotation.PreDestroy;
import java.util.Map;
import java.util.Queue;
import java.util.UUID;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicInteger;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * Counts clicks: Redis hash first, PostgreSQL directly when Redis fails. A background flush moves the Redis counts
 * to PostgreSQL in batches; a batch is applied once because of the click_flush primary key.
 *
 * <p>A failed Redis increment is uncertain: after a timeout Redis may still run it. Such a click is counted in
 * PostgreSQL and its token kept; the next flush asks Redis whether the token was counted and, if so, takes the extra
 * click back from PostgreSQL. So a click is counted exactly once, as long as Redis comes back within the token TTL and
 * this instance keeps running (otherwise it can be counted twice, never lost).
 */
@Service
public class ClickService {

    private static final Logger LOG = LoggerFactory.getLogger(ClickService.class);
    static final int MAX_UNCERTAIN = 100_000;

    private final ClickBuffer buffer;
    private final LinkRepository links;
    private final Queue<Uncertain> uncertain = new ConcurrentLinkedQueue<>();
    private final AtomicInteger uncertainCount = new AtomicInteger();

    public ClickService(ClickBuffer buffer, LinkRepository links) {
        this.buffer = buffer;
        this.links = links;
    }

    /** Records one click, or fails with 503 so that a redirect is never served uncounted. */
    public void record(String code) {
        String token = UUID.randomUUID().toString();
        try {
            buffer.increment(code, token);
            return;
        } catch (RuntimeException e) {
            LOG.warn("Click buffer unavailable, counting directly in PostgreSQL");
        }
        try {
            links.addClicks(code, 1L);
        } catch (RuntimeException e) {
            throw ApiException.unavailable("The click could not be recorded.");
        }
        remember(new Uncertain(code, token));
    }

    /** Takes back fallback clicks that Redis counted after all (late command or resend after reconnect). */
    void reconcile() {
        int pending = uncertainCount.get();
        for (int i = 0; i < pending; i++) {
            Uncertain click = uncertain.poll();
            if (click == null) {
                return;
            }
            uncertainCount.decrementAndGet();
            try {
                if (buffer.wasCounted(click.token())) {
                    links.addClicks(click.code(), -1L);
                }
            } catch (RuntimeException e) {
                remember(click);
                return;
            }
        }
    }

    int uncertainClicks() {
        return uncertainCount.get();
    }

    private void remember(Uncertain click) {
        if (uncertainCount.incrementAndGet() > MAX_UNCERTAIN) {
            uncertainCount.decrementAndGet();
            LOG.warn("Too many unreconciled clicks; this one may be counted twice");
            return;
        }
        uncertain.add(click);
    }

    /** A click counted in PostgreSQL whose Redis increment may still have happened. */
    private record Uncertain(String code, String token) {
    }

    /** Applies all pending and leftover batches. Failures leave the counts in Redis for the next run. */
    public void flush() {
        try {
            reconcile();
            buffer.rotate();
            for (String id : buffer.batchIds()) {
                Map<String, Long> counts = buffer.read(id);
                if (!counts.isEmpty()) {
                    links.applyBatch(UUID.fromString(id), counts);
                }
                buffer.finish(id);
            }
        } catch (RuntimeException e) {
            LOG.warn("Click flush failed, counts stay in Redis: {}", e.getClass().getSimpleName());
        }
    }

    @PreDestroy
    void flushOnShutdown() {
        flush();
    }
}
