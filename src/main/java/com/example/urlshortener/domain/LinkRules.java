package com.example.urlshortener.domain;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/** Content rules for target URLs and aliases. Each check returns an error message, or null when valid. */
public final class LinkRules {

    public static final int MAX_URL_LENGTH = 2048;

    private static final Pattern CODE = Pattern.compile("[A-Za-z0-9_-]{3,32}");
    private static final Set<String> RESERVED = Set.of("api", "admin", "actuator", "swagger-ui", "v3", "login", "logout",
            "health", "error", "static", "assets");

    private LinkRules() {
    }

    public static boolean isCode(String value) {
        return value != null && CODE.matcher(value).matches();
    }

    public static String normalizeHost(String host) {
        String lower = host.toLowerCase(Locale.ROOT);
        return lower.endsWith(".") ? lower.substring(0, lower.length() - 1) : lower;
    }

    public static String checkUrl(String raw, String baseHost) {
        if (raw == null || raw.isBlank()) {
            return "must not be blank";
        }
        if (raw.length() > MAX_URL_LENGTH) {
            return "must be at most 2048 characters";
        }
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            if (c <= 0x20 || c >= 0x7f) {
                return "must not contain whitespace, control or non-ASCII characters; percent-encode them";
            }
        }
        URI uri;
        try {
            uri = new URI(raw);
        } catch (URISyntaxException e) {
            return "must be a valid absolute URL";
        }
        String scheme = uri.getScheme();
        if (scheme == null || !("http".equalsIgnoreCase(scheme) || "https".equalsIgnoreCase(scheme))) {
            return "must be an absolute http or https URL";
        }
        String host = uri.getHost();
        if (host == null || host.isEmpty()) {
            return "must have a host";
        }
        if (uri.getRawUserInfo() != null) {
            return "must not contain user info";
        }
        if (normalizeHost(host).equals(baseHost)) {
            return "must not point at TrimMe itself";
        }
        return null;
    }

    public static String checkAlias(String alias) {
        if (alias == null || !CODE.matcher(alias).matches()) {
            return "must be 3 to 32 characters of letters, digits, underscore or hyphen";
        }
        if (RESERVED.contains(alias.toLowerCase(Locale.ROOT))) {
            return "is a reserved word";
        }
        return null;
    }
}
