package com.example.urlshortener.portal;

import com.example.urlshortener.domain.GuestService;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;

/** The sign-in page; the "Try as guest" button appears only when guests are enabled (sandbox). */
@Controller
public class LoginController {

    private final GuestService guests;

    public LoginController(GuestService guests) {
        this.guests = guests;
    }

    @GetMapping("/admin/login")
    public String login(@RequestParam(required = false) String error, @RequestParam(required = false) String logout,
                        @RequestParam(required = false) String expired, Model model) {
        model.addAttribute("error", error != null);
        model.addAttribute("loggedOut", logout != null);
        model.addAttribute("expired", expired != null);
        model.addAttribute("guestsEnabled", guests.enabled());
        return "admin/login";
    }
}
