package com.example.urlshortener.api;

import com.example.urlshortener.config.AppProperties;
import com.example.urlshortener.domain.KeyHasher;
import com.example.urlshortener.persistence.ApiKeyRepository;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Authenticates /api/** with a Bearer API key before anything else runs. Every key problem gives the same 401. Also sets
 * the security headers and refuses oversized declared bodies.
 */
@Component
public class ApiKeyFilter extends OncePerRequestFilter {

    public static final String CLIENT_ATTRIBUTE = "clientId";

    private static final long MAX_BODY = 8192L;
    private static final Pattern KEY = Pattern.compile("[A-Za-z0-9_]{1,128}");
    private static final String PROBLEM = """
            {"type":"urn:trimme:problem:%s","title":"%s","status":%d,"detail":"%s"}""";

    private final ApiKeyRepository keys;
    private final AppProperties props;

    public ApiKeyFilter(ApiKeyRepository keys, AppProperties props) {
        this.keys = keys;
        this.props = props;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        response.setHeader("X-Content-Type-Options", "nosniff");
        String path = request.getRequestURI();
        if (!path.startsWith("/api/")) {
            chain.doFilter(request, response);
            return;
        }
        response.setHeader("Cache-Control", "no-store");
        Optional<UUID> client;
        try {
            client = authenticate(request.getHeader("Authorization"));
        } catch (DataAccessException e) {
            writeProblem(response, 503, "unavailable", "Service unavailable", "The service is temporarily unavailable.");
            return;
        }
        if (client.isEmpty()) {
            response.setHeader("WWW-Authenticate", "Bearer");
            writeProblem(response, 401, "unauthorized", "Unauthorized", "A valid API key is required.");
            return;
        }
        if (request.getContentLengthLong() > MAX_BODY) {
            writeProblem(response, 413, "payload-too-large", "Payload too large", "The request body is too large.");
            return;
        }
        request.setAttribute(CLIENT_ATTRIBUTE, client.get());
        chain.doFilter(request, response);
    }

    private Optional<UUID> authenticate(String header) {
        if (header == null || header.length() < 8 || !header.regionMatches(true, 0, "Bearer ", 0, 7)) {
            return Optional.empty();
        }
        String key = header.substring(7).trim();
        if (!KEY.matcher(key).matches() || !key.startsWith(props.keyPrefix())) {
            return Optional.empty();
        }
        return keys.findClientId(KeyHasher.sha256Hex(key));
    }

    private static void writeProblem(HttpServletResponse response, int status, String type, String title, String detail)
            throws IOException {
        response.setStatus(status);
        response.setContentType("application/problem+json");
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.getWriter().write(PROBLEM.formatted(type, title, status, detail).toLowerCase(Locale.ROOT).equals("") ? ""
                : PROBLEM.formatted(type, title, status, detail));
    }
}
