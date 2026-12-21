package com.example.urlshortener;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.http.HttpResponse;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;

/**
 * Redis frozen while clicks happen: the increments time out, the clicks are counted in PostgreSQL, and Redis runs the
 * late increments when it is resumed. Every click must still be counted exactly once (review v1.1 M1 and M2).
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class RedisPauseIT {

    private static final int CLICKS = 3;

    @LocalServerPort
    private int port;

    @Test
    void lateIncrementsAfterARedisStallAreNotCountedTwice() throws Exception {
        ApiCalls api = new ApiCalls(port);
        String code = ApiCalls.code(api.create(ApiCalls.KEY, "https://example.com/pause").body());
        // One normal click first, so Redis knows the increment script (as in production) and runs the late calls.
        assertThat(api.call("GET", "/" + code, null, null).statusCode()).isEqualTo(302);

        RedisContainerInitializer.pauseRedis();
        try {
            for (int i = 0; i < CLICKS; i++) {
                HttpResponse<String> redirect = api.call("GET", "/" + code, null, null);
                assertThat(redirect.statusCode()).isEqualTo(302);
            }
        } finally {
            RedisContainerInitializer.resumeRedis();
        }

        HttpResponse<String> details = api.call("GET", "/api/v1/urls/" + code, ApiCalls.KEY, null);
        assertThat(details.statusCode()).isEqualTo(200);
        assertThat(ApiCalls.clickCount(details.body())).isEqualTo(CLICKS + 1);

        HttpResponse<String> again = api.call("GET", "/api/v1/urls/" + code, ApiCalls.KEY, null);
        assertThat(ApiCalls.clickCount(again.body())).isEqualTo(CLICKS + 1);
    }
}
