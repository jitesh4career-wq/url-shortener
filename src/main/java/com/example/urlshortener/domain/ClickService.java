package com.example.urlshortener.domain;

import com.example.urlshortener.persistence.ClickBuffer;
import com.example.urlshortener.persistence.LinkRepository;
import jakarta.annotation.PreDestroy;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * Counts clicks: Redis hash first, PostgreSQL directly when Redis fails. A background flush moves the Redis counts
 * to PostgreSQL in batches; a batch is applied once because of the click_flush primary key.
 */
@Service
public class ClickService {

    private static final Logger LOG = LoggerFactory.getLogger(ClickService.class);

    private final ClickBuffer buffer;
    private final LinkRepository links;

    public ClickService(ClickBuffer buffer, LinkRepository links) {
        this.buffer = buffer;
        this.links = links;
    }

    /** Records one click, or fails with 503 so that a redirect is never served uncounted. */
    public void record(String code) {
        try {
            buffer.increment(code);
            return;
        } catch (RuntimeException e) {
            LOG.warn("Click buffer unavailable, counting directly in PostgreSQL");
        }
        try {
            links.addClicks(code, 1L);
        } catch (RuntimeException e) {
            throw ApiException.unavailable("The click could not be recorded.");
        }
    }

    /** Applies all pending and leftover batches. Failures leave the counts in Redis for the next run. */
    public void flush() {
        try {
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
