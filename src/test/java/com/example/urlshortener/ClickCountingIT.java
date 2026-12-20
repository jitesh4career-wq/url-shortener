package com.example.urlshortener;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class ClickCountingIT {

    private static final int CLICKS = 200;

    @LocalServerPort
    private int port;

    @Test
    void parallelRedirectsAreAllCountedExactlyOnce() throws Exception {
        ApiCalls api = new ApiCalls(port);
        String code = ApiCalls.code(api.create(ApiCalls.KEY, "https://example.org/busy").body());
        ExecutorService pool = Executors.newFixedThreadPool(16);
        try {
            List<Future<Integer>> results = new ArrayList<>();
            for (int i = 0; i < CLICKS; i++) {
                results.add(pool.submit(() -> api.call("GET", "/" + code, null, null).statusCode()));
            }
            for (Future<Integer> result : results) {
                assertThat(result.get()).isEqualTo(302);
            }
        } finally {
            pool.shutdown();
        }
        String details = api.call("GET", "/api/v1/urls/" + code, ApiCalls.KEY, null).body();
        assertThat(ApiCalls.clickCount(details)).isEqualTo((long) CLICKS);
    }

    @Test
    void unknownAndHeadRequestsAreNotCounted() throws Exception {
        ApiCalls api = new ApiCalls(port);
        String code = ApiCalls.code(api.create(ApiCalls.KEY, "https://example.org/quiet").body());
        api.call("HEAD", "/" + code, null, null);
        api.call("GET", "/Nope123", null, null);
        String details = api.call("GET", "/api/v1/urls/" + code, ApiCalls.KEY, null).body();
        assertThat(ApiCalls.clickCount(details)).isZero();
    }
}
