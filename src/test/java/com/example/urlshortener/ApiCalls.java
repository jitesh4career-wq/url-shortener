package com.example.urlshortener;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Small HTTP helper for the integration tests (no redirects followed). */
final class ApiCalls {

    static final String KEY = "tm_test_AcceptanceTestKey000000000000000";

    private static final Pattern CODE = Pattern.compile("code.:.([A-Za-z0-9_-]+)");
    private static final Pattern CLICKS = Pattern.compile("clickCount.:([0-9]+)");

    private final HttpClient http = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER).build();
    private final int port;

    ApiCalls(int port) {
        this.port = port;
    }

    HttpResponse<String> call(String method, String path, String key, String body) throws IOException, InterruptedException {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path));
        if (key != null) {
            builder.header("Authorization", "Bearer " + key);
        }
        if (body != null) {
            builder.header("Content-Type", "application/json");
        }
        builder.method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body));
        return http.send(builder.build(), HttpResponse.BodyHandlers.ofString());
    }

    HttpResponse<String> create(String key, String url) throws IOException, InterruptedException {
        return call("POST", "/api/v1/urls", key, """
                {"url":"%s"}""".formatted(url));
    }

    static String code(String body) {
        Matcher matcher = CODE.matcher(body);
        if (!matcher.find()) {
            throw new AssertionError("no code in " + body);
        }
        return matcher.group(1);
    }

    static long clickCount(String body) {
        Matcher matcher = CLICKS.matcher(body);
        if (!matcher.find()) {
            throw new AssertionError("no clickCount in " + body);
        }
        return Long.parseLong(matcher.group(1));
    }
}
