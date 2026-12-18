package com.example.urlshortener.acceptance;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.http.HttpResponse;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;

/**
 * Brownfield change request (scenarios/brownfield/requirement.md): custom aliases and expiry.
 * HUMAN-OWNED (CC-004). Run: ./mvnw -pl url-shortener verify -Pacceptance -Dacceptance.groups=greenfield,brownfield
 */
@Tag("brownfield")
@SpringBootTest(classes = com.example.urlshortener.UrlShortenerApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class BrownfieldAcceptanceTest {

    @LocalServerPort
    int port;

    private AcceptanceClient api;

    @BeforeEach
    void setUp() {
        api = new AcceptanceClient(port);
    }

    @Test
    void customAliasIsUsedAsTheCode() throws Exception {
        HttpResponse<String> r = api.post("/api/v1/urls", "{\"url\":\"https://example.com/x\",\"alias\":\"my-link_1\"}");
        assertThat(r.statusCode()).isEqualTo(201);
        assertThat(AcceptanceClient.field(r.body(), "code")).isEqualTo("my-link_1");
        assertThat(api.get("/my-link_1").statusCode()).isEqualTo(302);
    }

    @Test
    void takenAliasReturns409() throws Exception {
        api.post("/api/v1/urls", "{\"url\":\"https://example.com/1\",\"alias\":\"taken-alias\"}");
        HttpResponse<String> r = api.post("/api/v1/urls", "{\"url\":\"https://example.com/2\",\"alias\":\"taken-alias\"}");
        assertThat(r.statusCode()).isEqualTo(409);
        assertThat(r.headers().firstValue("Content-Type")).hasValueSatisfying(
                ct -> assertThat(ct).startsWith("application/problem+json"));
    }

    @Test
    void invalidAliasReturns400() throws Exception {
        for (String alias : new String[] {"ab", "has space", "x".repeat(33), "bad/slash"}) {
            HttpResponse<String> r = api.post("/api/v1/urls",
                    "{\"url\":\"https://example.com/\",\"alias\":\"" + alias + "\"}");
            assertThat(r.statusCode()).as("alias=%s", alias).isEqualTo(400);
        }
    }

    @Test
    void expiredLinkReturns410() throws Exception {
        HttpResponse<String> created = api.post("/api/v1/urls",
                "{\"url\":\"https://example.com/soon\",\"expiresInSeconds\":1}");
        assertThat(created.statusCode()).isEqualTo(201);
        assertThat(created.body()).contains("\"expiresAt\"");
        String code = AcceptanceClient.field(created.body(), "code");
        assertThat(api.get("/" + code).statusCode()).isEqualTo(302);

        Thread.sleep(1500);

        assertThat(api.get("/" + code).statusCode()).isEqualTo(410);
    }

    @Test
    void nonPositiveExpiryReturns400() throws Exception {
        HttpResponse<String> r = api.post("/api/v1/urls", "{\"url\":\"https://example.com/\",\"expiresInSeconds\":0}");
        assertThat(r.statusCode()).isEqualTo(400);
    }
}
