package com.example.urlshortener;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.urlshortener.domain.GuestService;
import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.TestConstructor;

/** Guest keys: rate limited, link cap, and ended after the TTL (links gone, key refused). */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = "app.guest.max-links=2")
@TestConstructor(autowireMode = TestConstructor.AutowireMode.ALL)
class GuestApiIT {

    @LocalServerPort
    private int port;

    private final GuestService guests;
    private final JdbcClient jdbc;

    GuestApiIT(GuestService guests, JdbcClient jdbc) {
        this.guests = guests;
        this.jdbc = jdbc;
    }

    @Test
    void guestKeysAreRateLimitedButNormalKeysAreNot() throws Exception {
        ApiCalls api = new ApiCalls(port);
        String key = guests.create().key().plainKey();
        List<Integer> statuses = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            statuses.add(api.call("GET", "/api/v1/urls/doesNotExist", key, null).statusCode());
        }
        assertThat(statuses).contains(429).allMatch(s -> s == 404 || s == 429);
        HttpResponse<String> limited = firstLimited(api, key);
        assertThat(limited.headers().firstValue("Retry-After")).hasValue("1");
        assertThat(limited.body()).contains("rate-limited");

        for (int i = 0; i < 4; i++) {
            assertThat(api.call("GET", "/api/v1/urls/doesNotExist", ApiCalls.KEY, null).statusCode()).isEqualTo(404);
        }
    }

    @Test
    void guestsHaveALinkCapAndEndAfterTheirKeyEnds() throws Exception {
        ApiCalls api = new ApiCalls(port);
        GuestService.Guest guest = guests.create();
        String key = guest.key().plainKey();
        String code = ApiCalls.code(createSlowly(api, key, "https://example.com/1").body());
        createSlowly(api, key, "https://example.com/2");
        HttpResponse<String> third = createSlowly(api, key, "https://example.com/3");
        assertThat(third.statusCode()).isEqualTo(429);
        assertThat(third.body()).contains("at most 2 links");

        jdbc.sql("UPDATE api_keys SET ends_at = now() - interval '1 second' WHERE client_id = :client")
                .param("client", guest.clientId()).update();
        assertThat(guests.expireEnded()).isGreaterThanOrEqualTo(1);
        Thread.sleep(1100);
        assertThat(api.call("GET", "/api/v1/urls/" + code, key, null).statusCode()).isEqualTo(401);
        assertThat(jdbc.sql("SELECT deleted_at IS NOT NULL FROM links WHERE code = :code").param("code", code)
                .query(Boolean.class).single()).isTrue();
    }

    private static HttpResponse<String> firstLimited(ApiCalls api, String key) throws Exception {
        for (int i = 0; i < 10; i++) {
            HttpResponse<String> response = api.call("GET", "/api/v1/urls/doesNotExist", key, null);
            if (response.statusCode() == 429) {
                return response;
            }
        }
        throw new AssertionError("never limited");
    }

    private static HttpResponse<String> createSlowly(ApiCalls api, String key, String url) throws Exception {
        Thread.sleep(1100);
        return api.create(key, url);
    }
}
