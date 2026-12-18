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
 */
final class AcceptanceClient {

    private final HttpClient http = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER).build();
    private final String base;

    AcceptanceClient(int port) {
        this.base = "http://localhost:" + port;
    }

    HttpResponse<String> post(String path, String json) throws IOException, InterruptedException {
        return http.send(HttpRequest.newBuilder(URI.create(base + path))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(json)).build(), HttpResponse.BodyHandlers.ofString());
    }

    HttpResponse<String> get(String path) throws IOException, InterruptedException {
        return http.send(HttpRequest.newBuilder(URI.create(base + path)).GET().build(),
                HttpResponse.BodyHandlers.ofString());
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
