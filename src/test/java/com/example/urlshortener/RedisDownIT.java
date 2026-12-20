package com.example.urlshortener;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.http.HttpResponse;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;

/** Redis unreachable: the API and redirects keep working from PostgreSQL and every click is still counted. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
    "test.redis.unreachable=true", "spring.data.redis.host=127.0.0.1", "spring.data.redis.port=1"})
class RedisDownIT {

    @LocalServerPort
    private int port;

    @Test
    void createRedirectAndDetailsWorkAndClicksAreCounted() throws Exception {
        ApiCalls api = new ApiCalls(port);
        HttpResponse<String> created = api.create(ApiCalls.KEY, "https://example.com/redis-down");
        assertThat(created.statusCode()).isEqualTo(201);
        String code = ApiCalls.code(created.body());

        for (int i = 0; i < 3; i++) {
            HttpResponse<String> redirect = api.call("GET", "/" + code, null, null);
            assertThat(redirect.statusCode()).isEqualTo(302);
            assertThat(redirect.headers().firstValue("Location")).hasValue("https://example.com/redis-down");
        }

        HttpResponse<String> details = api.call("GET", "/api/v1/urls/" + code, ApiCalls.KEY, null);
        assertThat(details.statusCode()).isEqualTo(200);
        assertThat(ApiCalls.clickCount(details.body())).isEqualTo(3);
    }
}
