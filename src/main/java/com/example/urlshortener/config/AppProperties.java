package com.example.urlshortener.config;

import com.example.urlshortener.domain.LinkRules;
import java.net.URI;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Application settings. The application refuses to start on an inconsistent combination.
 *
 * @param environment sandbox or prod
 * @param baseUrl public base URL used to build short links, never taken from request headers
 */
@ConfigurationProperties(prefix = "app")
public record AppProperties(@DefaultValue("prod") String environment,
                            @DefaultValue("http://localhost:8080") String baseUrl) {

    public AppProperties {
        if (!"sandbox".equals(environment) && !"prod".equals(environment)) {
            throw new IllegalArgumentException("app.environment must be sandbox or prod");
        }
        if ("prod".equals(environment) && !baseUrl.startsWith("https://")) {
            throw new IllegalArgumentException("app.base-url must be an https URL in prod");
        }
        if (URI.create(baseUrl).getHost() == null) {
            throw new IllegalArgumentException("app.base-url must have a host");
        }
    }

    /** Required prefix of API keys in this environment. */
    public String keyPrefix() {
        return "sandbox".equals(environment) ? "tm_test_" : "tm_live_";
    }

    /** Base URL without a trailing slash. */
    public String publicBaseUrl() {
        return baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
    }

    /** Normalised host of the base URL (lower case, no trailing dot). */
    public String baseHost() {
        return LinkRules.normalizeHost(URI.create(baseUrl).getHost());
    }

    /** Fails when a configured bootstrap key does not fit the environment. The key is never part of the message. */
    public void checkBootstrapKey(String key) {
        if (key != null && !key.isEmpty() && !key.startsWith(keyPrefix())) {
            throw new IllegalArgumentException("app.security.bootstrap-client-key does not match the environment prefix");
        }
    }
}
