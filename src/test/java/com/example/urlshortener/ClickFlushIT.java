package com.example.urlshortener;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.urlshortener.persistence.LinkRepository;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.TestConstructor;

/** A click batch is applied exactly once, however often it is retried (by this or another instance). */
@SpringBootTest
@TestConstructor(autowireMode = TestConstructor.AutowireMode.ALL)
class ClickFlushIT {

    private final LinkRepository links;
    private final JdbcClient jdbc;

    ClickFlushIT(LinkRepository links, JdbcClient jdbc) {
        this.links = links;
        this.jdbc = jdbc;
    }

    @Test
    void applyingTheSameBatchTwiceCountsOnce() {
        UUID client = jdbc.sql("SELECT id FROM clients WHERE name = 'bootstrap'").query(UUID.class).single();
        String code = "fl" + UUID.randomUUID().toString().substring(0, 6);
        assertThat(links.insert(code, client, "https://example.com/f", Instant.now().truncatedTo(ChronoUnit.MILLIS))).isTrue();

        UUID batch = UUID.randomUUID();
        links.applyBatch(batch, Map.of(code, 4L));
        links.applyBatch(batch, Map.of(code, 4L));
        links.applyBatch(UUID.randomUUID(), Map.of(code, 1L));

        assertThat(links.find(code).orElseThrow().clickCount()).isEqualTo(5);
    }
}
