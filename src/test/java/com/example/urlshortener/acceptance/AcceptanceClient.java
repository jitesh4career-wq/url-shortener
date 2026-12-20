package com.example.urlshortener.acceptance;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Black-box HTTP client for the acceptance suites. HUMAN-OWNED CONTRACT (policy CC-004): agents may
 * not change anything in this package. Uses only HTTP and plain-text JSON checks, so it does not depend
 * on how the product is implemented.
 *
 * <p>Calls to {@code /api/**} carry {@code Authorization: Bearer <key>}. The default key is
 * {@link #BOOTSTRAP_KEY}; the product's test configuration must set
 * {@code app.security.bootstrap-client-key} to this value.
 */
final class AcceptanceClient {

    /** Sandbox key of the bootstrap client used by the acceptance tests. */
    static final String BOOTSTRAP_KEY = "tm_test_AcceptanceTestKey000000000000000";

    private final HttpClient http = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER).build();
    private final String base;
    private final String apiKey;

    AcceptanceClient(int port) {
        this("http://localhost:" + port, BOOTSTRAP_KEY);
    }

    private AcceptanceClient(String base, String apiKey) {
        this.base = base;
        this.apiKey = apiKey;
    }

    /** The same client without an API key. */
    AcceptanceClient anonymous() {
        return new AcceptanceClient(base, null);
    }

    /** The same client with another API key. */
    AcceptanceClient withKey(String key) {
        return new AcceptanceClient(base, key);
    }

    HttpResponse<String> post(String path, String json) throws IOException, InterruptedException {
        return send(request(path).header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(json)));
    }

    HttpResponse<String> get(String path) throws IOException, InterruptedException {
        return send(request(path).GET());
    }

    HttpResponse<String> patch(String path, String json) throws IOException, InterruptedException {
        return send(request(path).header("Content-Type", "application/json")
                .method("PATCH", HttpRequest.BodyPublishers.ofString(json)));
    }

    HttpResponse<String> delete(String path) throws IOException, InterruptedException {
        return send(request(path).DELETE());
    }

    private HttpRequest.Builder request(String path) {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(base + path));
        if (apiKey != null && path.startsWith("/api/")) {
            builder.header("Authorization", "Bearer " + apiKey);
        }
        return builder;
    }

    private HttpResponse<String> send(HttpRequest.Builder builder) throws IOException, InterruptedException {
        return http.send(builder.build(), HttpResponse.BodyHandlers.ofString());
    }

    /** Reads a string or number field from a flat JSON body. */
    static String field(String json, String name) {
        Matcher m = Pattern.compile("\"" + Pattern.quote(name) + "\"\\s*:\\s*(\"([^\"]*)\"|(-?\\d+))").matcher(json);
        if (!m.find()) {
            throw new AssertionError("Field '" + name + "' not found in " + json);
        }
        return m.group(2) != null ? m.group(2) : m.group(3);
    }

    static String shortenJson(String url) {
        return "{\"url\":\"" + url + "\"}";
    }
}
