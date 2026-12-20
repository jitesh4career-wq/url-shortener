package com.example.urlshortener.portal;

import com.example.urlshortener.domain.AccountService;
import com.example.urlshortener.domain.GuestService;
import com.example.urlshortener.persistence.AccountRepository;
import com.example.urlshortener.security.PortalUser;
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

/** Admin pages: list, create and disable client accounts. */
@Controller
public class ClientAdminController {

    private final AccountService service;
    private final AccountRepository accounts;
    private final GuestService guests;

    public ClientAdminController(AccountService service, AccountRepository accounts, GuestService guests) {
        this.service = service;
        this.accounts = accounts;
        this.guests = guests;
    }

    @GetMapping("/admin/clients")
    public String list(@AuthenticationPrincipal PortalUser user, @RequestParam(required = false) String created,
                       @RequestParam(required = false) String mail, Model model) {
        model.addAttribute("created", created != null);
        model.addAttribute("mailFailed", "failed".equals(mail));
        return page(user, model, null);
    }

    @PostMapping("/admin/clients")
    public String create(@AuthenticationPrincipal PortalUser user, @RequestParam(defaultValue = "") String name,
                         @RequestParam(defaultValue = "") String email, Model model) {
        AccountService.Result result = service.createClient(name, email);
        if (!result.ok()) {
            model.addAttribute("created", false);
            model.addAttribute("mailFailed", false);
            return page(user, model, result.problem());
        }
        return result.created() == AccountService.Created.MAIL_SENT
                ? "redirect:/admin/clients?created" : "redirect:/admin/clients?created&mail=failed";
    }

    @PostMapping("/admin/clients/{id}/disable")
    public String disable(@PathVariable UUID id) {
        if (!service.disable(id)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
        return "redirect:/admin/clients";
    }

    private String page(PortalUser user, Model model, String problem) {
        model.addAttribute("user", user);
        model.addAttribute("clients", accounts.listAccounts());
        model.addAttribute("activeGuests", guests.activeGuests());
        model.addAttribute("problem", problem);
        return "admin/clients";
    }
}
