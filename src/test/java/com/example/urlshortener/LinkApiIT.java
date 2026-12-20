package com.example.urlshortener;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.urlshortener.domain.KeyHasher;
import java.net.http.HttpResponse;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.TestConstructor;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@TestConstructor(autowireMode = TestConstructor.AutowireMode.ALL)
class LinkApiIT {

    @LocalServerPort
    private int port;

    private final JdbcClient jdbc;

    LinkApiIT(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Test
    void createRedirectDetailsAndDelete() throws Exception {
        ApiCalls api = new ApiCalls(port);
        HttpResponse<String> created = api.create(ApiCalls.KEY, "https://example.com/a?b=1");
        assertThat(created.statusCode()).isEqualTo(201);
        String code = ApiCalls.code(created.body());
        assertThat(code).matches("[A-Za-z0-9]{7}");
        assertThat(created.headers().firstValue("Location")).hasValueSatisfying(value -> assertThat(value).endsWith(code));

        HttpResponse<String> redirect = api.call("GET", "/" + code, null, null);
        assertThat(redirect.statusCode()).isEqualTo(302);
        assertThat(redirect.headers().firstValue("Location")).hasValue("https://example.com/a?b=1");
        assertThat(redirect.headers().firstValue("Cache-Control")).hasValue("no-store");
        assertThat(redirect.headers().firstValue("Set-Cookie")).isEmpty();
        assertThat(api.call("HEAD", "/" + code, null, null).statusCode()).isEqualTo(302);

        HttpResponse<String> details = api.call("GET", "/api/v1/urls/" + code, ApiCalls.KEY, null);
        assertThat(details.statusCode()).isEqualTo(200);
        assertThat(ApiCalls.clickCount(details.body())).isEqualTo(1L);

        assertThat(api.call("DELETE", "/api/v1/urls/" + code, ApiCalls.KEY, null).statusCode()).isEqualTo(204);
        assertThat(api.call("GET", "/" + code, null, null).statusCode()).isEqualTo(410);
        assertThat(api.call("GET", "/api/v1/urls/" + code, ApiCalls.KEY, null).statusCode()).isEqualTo(410);
        assertThat(api.call("DELETE", "/api/v1/urls/" + code, ApiCalls.KEY, null).statusCode()).isEqualTo(410);
    }

    @Test
    void aliasIsUniqueAndNeverReused() throws Exception {
        ApiCalls api = new ApiCalls(port);
        String alias = "al" + UUID.randomUUID().toString().substring(0, 8);
        String body = """
                {"url":"https://example.com/x","alias":"%s"}""".formatted(alias);
        assertThat(api.call("POST", "/api/v1/urls", ApiCalls.KEY, body).statusCode()).isEqualTo(201);
        assertThat(api.call("POST", "/api/v1/urls", ApiCalls.KEY, body).statusCode()).isEqualTo(409);
        api.call("DELETE", "/api/v1/urls/" + alias, ApiCalls.KEY, null);
        assertThat(api.call("POST", "/api/v1/urls", ApiCalls.KEY, body).statusCode()).isEqualTo(409);
    }

    @Test
    void otherClientsLinkLooksLikeAnUnknownCode() throws Exception {
        ApiCalls api = new ApiCalls(port);
        String otherKey = newKey();
        String code = ApiCalls.code(api.create(ApiCalls.KEY, "https://example.com/own").body());
        assertThat(api.call("GET", "/api/v1/urls/" + code, otherKey, null).statusCode()).isEqualTo(404);
        assertThat(api.call("DELETE", "/api/v1/urls/" + code, otherKey, null).statusCode()).isEqualTo(404);
        assertThat(api.call("GET", "/" + code, null, null).statusCode()).isEqualTo(302);
    }

    @Test
    void revokedKeyIsRefusedAtOnce() throws Exception {
        ApiCalls api = new ApiCalls(port);
        String key = newKey();
        assertThat(api.create(key, "https://example.com/k").statusCode()).isEqualTo(201);
        jdbc.sql("UPDATE api_keys SET revoked_at = now() WHERE key_hash = :hash")
                .param("hash", KeyHasher.sha256Hex(key)).update();
        assertThat(api.create(key, "https://example.com/k").statusCode()).isEqualTo(401);
    }

    @Test
    void errorsAreProblemDetailsWithoutInternals() throws Exception {
        ApiCalls api = new ApiCalls(port);
        HttpResponse<String> noKey = api.call("POST", "/api/v1/urls", null, "{}");
        assertThat(noKey.statusCode()).isEqualTo(401);
        assertThat(noKey.headers().firstValue("WWW-Authenticate")).hasValue("Bearer");
        assertThat(noKey.headers().firstValue("Content-Type")).hasValueSatisfying(
                value -> assertThat(value).startsWith("application/problem+json"));

        HttpResponse<String> unknown = api.call("GET", "/Zz9Zz9Z", null, null);
        assertThat(unknown.statusCode()).isEqualTo(404);
        assertThat(unknown.body()).doesNotContain("Exception").doesNotContain("at com.");

        assertThat(api.call("PATCH", "/api/v1/urls/abc", ApiCalls.KEY, "{}").statusCode()).isEqualTo(405);
        assertThat(api.call("POST", "/api/v1/urls", ApiCalls.KEY, """
                {"url":123}""").statusCode()).isEqualTo(400);
        assertThat(api.call("POST", "/api/v1/urls", ApiCalls.KEY, "not json").statusCode()).isEqualTo(400);
        assertThat(api.call("POST", "/api/v1/urls", ApiCalls.KEY, """
                {"url":"ftp://example.com/f"}""").statusCode()).isEqualTo(400);
    }

    private String newKey() {
        String key = "tm_test_" + UUID.randomUUID().toString().replace("-", "");
        String name = "client-" + UUID.randomUUID();
        jdbc.sql("INSERT INTO clients (name) VALUES (:name)").param("name", name).update();
        jdbc.sql("INSERT INTO api_keys (client_id, key_hash, environment) "
                + "SELECT id, :hash, 'sandbox' FROM clients WHERE name = :name")
                .param("hash", KeyHasher.sha256Hex(key)).param("name", name).update();
        return key;
    }
}
