package com.example.urlshortener.portal;

import com.example.urlshortener.domain.AccountService;
import com.example.urlshortener.security.PortalSessions;
import com.example.urlshortener.security.PortalUser;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.util.List;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;

/** Change password; required before anything else while the temporary password is in use. */
@Controller
public class PasswordController {

    private final AccountService accounts;
    private final PortalSessions sessions;

    public PasswordController(AccountService accounts, PortalSessions sessions) {
        this.accounts = accounts;
        this.sessions = sessions;
    }

    @GetMapping("/admin/password")
    public String form(@AuthenticationPrincipal PortalUser user, Model model) {
        model.addAttribute("user", user);
        model.addAttribute("problems", List.of());
        return "admin/password";
    }

    @PostMapping("/admin/password")
    public String change(@AuthenticationPrincipal PortalUser user, @RequestParam(defaultValue = "") String newPassword,
                         @RequestParam(defaultValue = "") String confirmPassword, Model model, HttpServletRequest request,
                         HttpServletResponse response) {
        List<String> problems = accounts.changePassword(user.clientId(), newPassword, confirmPassword);
        if (!problems.isEmpty()) {
            model.addAttribute("user", user);
            model.addAttribute("problems", problems);
            return "admin/password";
        }
        sessions.replace(user.withPasswordChanged(), request, response);
        return "redirect:/admin/keys?passwordChanged";
    }
}
