package com.example.urlshortener.acceptance;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.http.HttpResponse;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;

/**
 * Greenfield contract (scenarios/greenfield/requirement.md). HUMAN-OWNED (CC-004).
 * Run: ./mvnw -pl url-shortener verify -Pacceptance
 */
@Tag("greenfield")
@SpringBootTest(classes = com.example.urlshortener.UrlShortenerApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class GreenfieldAcceptanceTest {

    @LocalServerPort
    int port;

    private AcceptanceClient api;

    @BeforeEach
    void setUp() {
        api = new AcceptanceClient(port);
    }

    @Test
    void shortenReturns201WithCodeShortUrlAndLocation() throws Exception {
        HttpResponse<String> r = api.post("/api/v1/urls", AcceptanceClient.shortenJson("https://example.com/a?b=1"));

        assertThat(r.statusCode()).isEqualTo(201);
        String code = AcceptanceClient.field(r.body(), "code");
        assertThat(code).matches("[A-Za-z0-9]{7}");
        assertThat(AcceptanceClient.field(r.body(), "shortUrl")).endsWith("/" + code);
        assertThat(AcceptanceClient.field(r.body(), "url")).isEqualTo("https://example.com/a?b=1");
        assertThat(r.headers().firstValue("Location")).hasValueSatisfying(l -> assertThat(l).endsWith(code));
    }

    @Test
    void shortCodeRedirectsWith302() throws Exception {
        String code = AcceptanceClient.field(
                api.post("/api/v1/urls", AcceptanceClient.shortenJson("https://example.org/target")).body(), "code");

        HttpResponse<String> r = api.get("/" + code);

        assertThat(r.statusCode()).isEqualTo(302);
        assertThat(r.headers().firstValue("Location")).hasValue("https://example.org/target");
    }

    @Test
    void differentUrlsGetDifferentCodes() throws Exception {
        String a = AcceptanceClient.field(api.post("/api/v1/urls", AcceptanceClient.shortenJson("https://a.example")).body(), "code");
        String b = AcceptanceClient.field(api.post("/api/v1/urls", AcceptanceClient.shortenJson("https://b.example")).body(), "code");
        assertThat(a).isNotEqualTo(b);
    }

    @Test
    void invalidUrlsAreRejectedWithProblemDetail() throws Exception {
        for (String bad : new String[] {"not a url", "ftp://example.com/file", "javascript:alert(1)", ""}) {
            HttpResponse<String> r = api.post("/api/v1/urls", AcceptanceClient.shortenJson(bad));
            assertThat(r.statusCode()).as("url=%s", bad).isEqualTo(400);
            assertThat(r.headers().firstValue("Content-Type")).hasValueSatisfying(
                    ct -> assertThat(ct).startsWith("application/problem+json"));
        }
        HttpResponse<String> tooLong = api.post("/api/v1/urls",
                AcceptanceClient.shortenJson("https://example.com/" + "x".repeat(2100)));
        assertThat(tooLong.statusCode()).isEqualTo(400);
    }

    @Test
    void unknownCodeReturns404ProblemDetail() throws Exception {
        HttpResponse<String> r = api.get("/Zz9Zz9Z");
        assertThat(r.statusCode()).isEqualTo(404);
        assertThat(r.headers().firstValue("Content-Type")).hasValueSatisfying(
                ct -> assertThat(ct).startsWith("application/problem+json"));
        assertThat(r.body()).doesNotContain("Exception").doesNotContain("at com.");
    }

    @Test
    void metadataCountsRedirects() throws Exception {
        String code = AcceptanceClient.field(
                api.post("/api/v1/urls", AcceptanceClient.shortenJson("https://example.net/count")).body(), "code");
        api.get("/" + code);
        api.get("/" + code);

        HttpResponse<String> r = api.get("/api/v1/urls/" + code);

        assertThat(r.statusCode()).isEqualTo(200);
        assertThat(AcceptanceClient.field(r.body(), "url")).isEqualTo("https://example.net/count");
        assertThat(AcceptanceClient.field(r.body(), "clickCount")).isEqualTo("2");
        assertThat(r.body()).contains("\"createdAt\"");
    }

    @Test
    void metadataForUnknownCodeIs404() throws Exception {
        assertThat(api.get("/api/v1/urls/Zz9Zz9Z").statusCode()).isEqualTo(404);
    }
}
