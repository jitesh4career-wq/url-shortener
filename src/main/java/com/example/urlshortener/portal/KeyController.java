package com.example.urlshortener.portal;

import com.example.urlshortener.config.AppProperties;
import com.example.urlshortener.domain.KeyService;
import com.example.urlshortener.security.PortalUser;
import jakarta.servlet.http.HttpServletResponse;
import java.util.Optional;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.server.ResponseStatusException;

/**
 * The client's API keys. A new key is rendered once in the response to the POST (never redirected, stored in the
 * session or put in a URL), with {@code Cache-Control: no-store}.
 */
@Controller
public class KeyController {

    private final KeyService keys;
    private final AppProperties app;

    public KeyController(KeyService keys, AppProperties app) {
        this.keys = keys;
        this.app = app;
    }

    @GetMapping("/admin/keys")
    public String list(@AuthenticationPrincipal PortalUser user, @RequestParam(required = false) String passwordChanged,
                       Model model) {
        model.addAttribute("passwordChanged", passwordChanged != null);
        return page(user, model, null);
    }

    @PostMapping("/admin/keys")
    public String generate(@AuthenticationPrincipal PortalUser user, @RequestParam(defaultValue = "") String name, Model model,
                           HttpServletResponse response) {
        KeyService.Outcome outcome = keys.generate(user.clientId(), name);
        if (!outcome.ok()) {
            model.addAttribute("passwordChanged", false);
            return page(user, model, outcome.problem());
        }
        return shown(user, outcome, false, model, response);
    }

    @PostMapping("/admin/keys/{id}/renew")
    public String renew(@AuthenticationPrincipal PortalUser user, @PathVariable UUID id, Model model,
                        HttpServletResponse response) {
        Optional<KeyService.Outcome> outcome = keys.renew(user.clientId(), id);
        if (outcome.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
        return shown(user, outcome.get(), true, model, response);
    }

    @PostMapping("/admin/keys/{id}/revoke")
    public String revoke(@AuthenticationPrincipal PortalUser user, @PathVariable UUID id) {
        if (!keys.revoke(user.clientId(), id)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
        return "redirect:/admin/keys";
    }

    private String page(PortalUser user, Model model, String problem) {
        model.addAttribute("user", user);
        model.addAttribute("keys", keys.list(user.clientId()));
        model.addAttribute("problem", problem);
        model.addAttribute("sandbox", "sandbox".equals(app.environment()));
        return "admin/keys";
    }

    private String shown(PortalUser user, KeyService.Outcome outcome, boolean renewed, Model model,
                         HttpServletResponse response) {
        response.setHeader("Cache-Control", "no-store");
        model.addAttribute("user", user);
        model.addAttribute("keyName", outcome.name());
        model.addAttribute("plainKey", outcome.key().plainKey());
        model.addAttribute("fileName", KeyFiles.fileName(outcome.name()));
        model.addAttribute("renewed", renewed);
        model.addAttribute("sandbox", "sandbox".equals(app.environment()));
        return "admin/key-shown";
    }
}
