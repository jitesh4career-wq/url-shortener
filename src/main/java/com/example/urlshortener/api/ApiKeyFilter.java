package com.example.urlshortener.api;

import com.example.urlshortener.config.AppProperties;
import com.example.urlshortener.config.PortalProperties;
import com.example.urlshortener.domain.KeyHasher;
import com.example.urlshortener.persistence.ApiKeyRepository;
import com.example.urlshortener.persistence.GuestLimiter;
import com.example.urlshortener.persistence.KeyOwner;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Optional;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Authenticates /api/** with a Bearer API key before anything else runs. Every key problem gives the same 401. Guest
 * keys are rate limited (429, or 503 when the limiter cannot be asked); normal keys never are. Also sets the security
 * headers and refuses oversized declared bodies.
 */
@Component
public class ApiKeyFilter extends OncePerRequestFilter {

    public static final String CLIENT_ATTRIBUTE = "clientId";
    public static final String GUEST_ATTRIBUTE = "guestClient";

    private static final Logger LOG = LoggerFactory.getLogger(ApiKeyFilter.class);

    private static final long MAX_BODY = 8192L;
    private static final Pattern KEY = Pattern.compile("[A-Za-z0-9_]{1,128}");
    private static final String PROBLEM = """
            {"type":"urn:trimme:problem:%s","title":"%s","status":%d,"detail":"%s"}""";

    private final ApiKeyRepository keys;
    private final AppProperties props;
    private final GuestLimiter limiter;
    private final int guestRate;

    public ApiKeyFilter(ApiKeyRepository keys, AppProperties props, GuestLimiter limiter, PortalProperties portal) {
        this.keys = keys;
        this.props = props;
        this.limiter = limiter;
        this.guestRate = portal.guest().ratePerSecond();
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
        Optional<KeyOwner> owner;
        try {
            owner = authenticate(request.getHeader("Authorization"));
        } catch (DataAccessException e) {
            writeProblem(response, 503, "unavailable", "Service unavailable", "The service is temporarily unavailable.");
            return;
        }
        if (owner.isEmpty()) {
            response.setHeader("WWW-Authenticate", "Bearer");
            writeProblem(response, 401, "unauthorized", "Unauthorized", "A valid API key is required.");
            return;
        }
        if (owner.get().guest()) {
            GuestLimiter.Decision decision = limiter.allowCall(owner.get().keyId(), guestRate);
            if (decision == GuestLimiter.Decision.LIMITED) {
                response.setHeader("Retry-After", "1");
                writeProblem(response, 429, "rate-limited", "Too many requests",
                        "Guest keys allow " + guestRate + " request(s) per second.");
                return;
            }
            if (decision == GuestLimiter.Decision.UNAVAILABLE) {
                writeProblem(response, 503, "unavailable", "Service unavailable", "The service is temporarily unavailable.");
                return;
            }
        }
        if (request.getContentLengthLong() > MAX_BODY) {
            writeProblem(response, 413, "payload-too-large", "Payload too large", "The request body is too large.");
            return;
        }
        touch(owner.get());
        request.setAttribute(CLIENT_ATTRIBUTE, owner.get().clientId());
        request.setAttribute(GUEST_ATTRIBUTE, owner.get().guest());
        chain.doFilter(request, response);
    }

    private void touch(KeyOwner owner) {
        try {
            keys.touchLastUsed(owner.keyId());
        } catch (DataAccessException e) {
            LOG.debug("last_used_at not updated");
        }
    }

    private Optional<KeyOwner> authenticate(String header) {
        if (header == null || header.length() < 8 || !header.regionMatches(true, 0, "Bearer ", 0, 7)) {
            return Optional.empty();
        }
        String key = header.substring(7).trim();
        if (!KEY.matcher(key).matches() || !key.startsWith(props.keyPrefix())) {
            return Optional.empty();
        }
        return keys.findActiveKey(KeyHasher.sha256Hex(key));
    }

    private static void writeProblem(HttpServletResponse response, int status, String type, String title, String detail)
            throws IOException {
        response.setStatus(status);
        response.setContentType("application/problem+json");
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.getWriter().write(PROBLEM.formatted(type, title, status, detail));
    }
}
