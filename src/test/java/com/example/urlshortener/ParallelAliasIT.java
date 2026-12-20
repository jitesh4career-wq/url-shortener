package com.example.urlshortener;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;

/** Many requests for the same alias at the same moment: exactly one wins, the rest get 409. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class ParallelAliasIT {

    private static final int REQUESTS = 8;

    @LocalServerPort
    private int port;

    @Test
    void exactlyOneCreateWinsTheAlias() throws Exception {
        ApiCalls api = new ApiCalls(port);
        String alias = "par-" + UUID.randomUUID().toString().substring(0, 8);
        String body = """
                {"url":"https://example.com/p","alias":"%s"}""".formatted(alias);
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(REQUESTS);
        try {
            List<Future<Integer>> results = new ArrayList<>();
            for (int i = 0; i < REQUESTS; i++) {
                Callable<Integer> call = () -> {
                    start.await();
                    return api.call("POST", "/api/v1/urls", ApiCalls.KEY, body).statusCode();
                };
                results.add(pool.submit(call));
            }
            start.countDown();
            List<Integer> statuses = new ArrayList<>();
            for (Future<Integer> result : results) {
                statuses.add(result.get());
            }
            assertThat(statuses).filteredOn(s -> s == 201).hasSize(1);
            assertThat(statuses).filteredOn(s -> s == 409).hasSize(REQUESTS - 1);
        } finally {
            pool.shutdownNow();
        }
    }
}
