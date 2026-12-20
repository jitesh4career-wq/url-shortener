package com.example.urlshortener.acceptance;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.StringJoiner;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Black-box browser for the client portal. HUMAN-OWNED CONTRACT (policy CC-004): agents may not change anything in
 * this package. It keeps the session cookies itself (also cookies marked {@code Secure}, because the tests run on
 * plain HTTP), reads the CSRF token from the page that holds a form, and follows redirects like a browser.
 *
 * <p>The portal pages must offer these hooks (the rest of the HTML is free):
 * <ul>
 *   <li>Sign-in: {@code POST /admin/login} with {@code username}, {@code password} and {@code _csrf}; a failure
 *       redirects to {@code /admin/login?error}.</li>
 *   <li>Change password: {@code POST /admin/password} with {@code newPassword}, {@code confirmPassword}.</li>
 *   <li>Clients: {@code POST /admin/clients} with {@code name}, {@code email}. Each client row on
 *       {@code /admin/clients} has {@code data-email="..."} and a form whose action contains {@code /disable}.</li>
 *   <li>Keys: {@code POST /admin/keys} with {@code name}. Each key row on {@code /admin/keys} has
 *       {@code data-key-name="..."} and {@code data-status="active|revoked"} on the same element, and forms whose actions contain
 *       {@code /renew} and {@code /revoke}. The page after generate or renew shows the full key and elements with
 *       {@code id="copy-key"} and {@code id="download-key"}.</li>
 *   <li>Every form carries the hidden {@code _csrf} field.</li>
 * </ul>
 */
final class PortalClient {

    private static final Pattern CSRF = Pattern.compile(
            "name=\"_csrf\"[^>]*value=\"([^\"]+)\"|value=\"([^\"]+)\"[^>]*name=\"_csrf\"");

    private final HttpClient http = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER).build();
    private final String base;
    private final Map<String, String> cookies = new LinkedHashMap<>();

    PortalClient(int port) {
        this.base = "http://localhost:" + port;
    }

    /** One page visit: the first response's status and cookies, and where the redirects ended. */
    record Page(int status, int firstStatus, String path, String body, List<String> setCookies) {

        boolean isAt(String prefix) {
            return path.startsWith(prefix);
        }
    }

    Page get(String path) throws IOException, InterruptedException {
        return follow(HttpRequest.newBuilder(uri(path)).GET(), path);
    }

    /** Opens {@code formPage}, takes its CSRF token, then posts {@code fields} to {@code action}. */
    Page submit(String formPage, String action, Map<String, String> fields) throws IOException, InterruptedException {
        Page form = get(formPage);
        Map<String, String> all = new LinkedHashMap<>(fields);
        all.put("_csrf", csrf(form.body()));
        return post(action, all);
    }

    /** Posts without any CSRF token. */
    Page post(String action, Map<String, String> fields) throws IOException, InterruptedException {
        StringJoiner body = new StringJoiner("&");
        fields.forEach((k, v) -> body.add(enc(k) + "=" + enc(v)));
        return follow(HttpRequest.newBuilder(uri(action)).header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString(body.toString())), action);
    }

    private Page follow(HttpRequest.Builder first, String path) throws IOException, InterruptedException {
        HttpResponse<String> response = send(first);
        int firstStatus = response.statusCode();
        List<String> firstCookies = response.headers().allValues("Set-Cookie");
        String at = path;
        for (int hop = 0; hop < 6 && response.statusCode() / 100 == 3; hop++) {
            String location = response.headers().firstValue("Location").orElseThrow();
            URI next = URI.create(base + at).resolve(location);
            at = next.getRawPath() + (next.getRawQuery() == null ? "" : "?" + next.getRawQuery());
            response = send(HttpRequest.newBuilder(uri(at)).GET());
        }
        return new Page(response.statusCode(), firstStatus, at, response.body(), firstCookies);
    }

    private HttpResponse<String> send(HttpRequest.Builder builder) throws IOException, InterruptedException {
        if (!cookies.isEmpty()) {
            StringJoiner header = new StringJoiner("; ");
            cookies.forEach((k, v) -> header.add(k + "=" + v));
            builder.header("Cookie", header.toString());
        }
        HttpResponse<String> response = http.send(builder.build(), HttpResponse.BodyHandlers.ofString());
        for (String setCookie : response.headers().allValues("Set-Cookie")) {
            String pair = setCookie.split(";", 2)[0];
            int eq = pair.indexOf('=');
            String name = pair.substring(0, eq).trim();
            String value = pair.substring(eq + 1).trim();
            if (value.isEmpty() || setCookie.toLowerCase(Locale.ROOT).contains("max-age=0")) {
                cookies.remove(name);
            } else {
                cookies.put(name, value);
            }
        }
        return response;
    }

    private URI uri(String path) {
        return URI.create(base + path);
    }

    static String csrf(String html) {
        Matcher m = CSRF.matcher(html);
        if (!m.find()) {
            throw new AssertionError("No _csrf field on the page: " + snippet(html));
        }
        return m.group(1) != null ? m.group(1) : m.group(2);
    }

    /** The form actions inside the row that starts with {@code marker} (up to the next row). */
    static List<String> actionsInRow(String html, String marker) {
        int start = html.indexOf(marker);
        if (start < 0) {
            throw new AssertionError("No row with " + marker + " on the page: " + snippet(html));
        }
        int end = html.indexOf("</tr>", start);
        String row = html.substring(start, end < 0 ? html.length() : end);
        List<String> actions = new ArrayList<>();
        Matcher m = Pattern.compile("action=\"([^\"]+)\"").matcher(row);
        while (m.find()) {
            actions.add(m.group(1).replace("&amp;", "&"));
        }
        return actions;
    }

    /** The row's tag text that starts with {@code marker}, to read attributes such as data-status. */
    static String rowTag(String html, String marker) {
        int start = html.indexOf(marker);
        if (start < 0) {
            throw new AssertionError("No row with " + marker + " on the page: " + snippet(html));
        }
        int tagStart = html.lastIndexOf('<', start);
        return html.substring(tagStart, html.indexOf('>', start) + 1);
    }

    static String snippet(String html) {
        String flat = html.replaceAll("\\s+", " ");
        return flat.length() > 400 ? flat.substring(0, 400) + "..." : flat;
    }

    private static String enc(String s) {
        return URLEncoder.encode(s, StandardCharsets.UTF_8);
    }
}
