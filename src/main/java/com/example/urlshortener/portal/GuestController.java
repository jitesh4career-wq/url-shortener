package com.example.urlshortener.portal;

import com.example.urlshortener.config.PortalProperties;
import com.example.urlshortener.domain.GuestService;
import com.example.urlshortener.persistence.GuestLimiter;
import com.example.urlshortener.security.PortalSessions;
import com.example.urlshortener.security.PortalUser;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.HexFormat;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.server.ResponseStatusException;

/**
 * Guest access to the sandbox: one click gives a 2-hour key and a guest session. Sign-ups are limited per client IP,
 * which is only ever kept as a keyed hash in Redis for an hour.
 */
@Controller
public class GuestController {

    private static final SecureRandom RANDOM = new SecureRandom();

    private final GuestService guests;
    private final GuestLimiter limiter;
    private final PortalSessions sessions;
    private final PortalProperties portal;
    private final byte[] ipHashKey;

    public GuestController(GuestService guests, GuestLimiter limiter, PortalSessions sessions, PortalProperties portal) {
        this.guests = guests;
        this.limiter = limiter;
        this.sessions = sessions;
        this.portal = portal;
        String configured = portal.guest().ipHashKey();
        if (configured.isEmpty()) {
            this.ipHashKey = new byte[32];
            RANDOM.nextBytes(this.ipHashKey);
        } else {
            this.ipHashKey = configured.getBytes(StandardCharsets.UTF_8);
        }
    }

    @PostMapping("/admin/guest")
    public String start(HttpServletRequest request, HttpServletResponse response, Model model) {
        if (!guests.enabled()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
        if (!limiter.allowSignup(hashIp(request.getRemoteAddr()), portal.guest().signupsPerHour())) {
            response.setStatus(HttpStatus.TOO_MANY_REQUESTS.value());
            model.addAttribute("tooMany", true);
            return "admin/guest";
        }
        GuestService.Guest guest = guests.create();
        PortalUser user = PortalUser.guest(guest.clientId(), guest.name(), guest.endsAt());
        sessions.signIn(user, request, response);
        response.setHeader("Cache-Control", "no-store");
        model.addAttribute("tooMany", false);
        model.addAttribute("user", user);
        model.addAttribute("plainKey", guest.key().plainKey());
        model.addAttribute("fileName", "trimme-guest.env");
        model.addAttribute("endsAt", guest.endsAt());
        model.addAttribute("ratePerSecond", portal.guest().ratePerSecond());
        model.addAttribute("maxLinks", portal.guest().maxLinks());
        return "admin/guest";
    }

    @GetMapping("/admin/guest")
    public String show(@AuthenticationPrincipal PortalUser user, Model model) {
        model.addAttribute("tooMany", false);
        model.addAttribute("user", user);
        model.addAttribute("plainKey", null);
        model.addAttribute("endsAt", user.guestEndsAt());
        model.addAttribute("ratePerSecond", portal.guest().ratePerSecond());
        model.addAttribute("maxLinks", portal.guest().maxLinks());
        return "admin/guest";
    }

    String hashIp(String ip) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(ipHashKey, "HmacSHA256"));
            return HexFormat.of().formatHex(mac.doFinal(String.valueOf(ip).getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("HmacSHA256 not available", e);
        }
    }
}
