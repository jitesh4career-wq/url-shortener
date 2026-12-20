package com.example.urlshortener.security;

import com.example.urlshortener.domain.Role;
import com.example.urlshortener.persistence.AccountRepository;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Duration;
import java.util.Locale;
import org.springframework.context.event.EventListener;
import org.springframework.security.authentication.LockedException;
import org.springframework.security.authentication.event.AbstractAuthenticationFailureEvent;
import org.springframework.security.authentication.event.AuthenticationSuccessEvent;
import org.springframework.stereotype.Component;

/** Counts sign-ins: 5 failures in a row lock the account for 15 minutes; a success resets the count. */
@Component
public class LoginAttemptListener {

    static final int MAX_FAILURES = 5;
    static final Duration LOCK = Duration.ofMinutes(15);

    private final AccountRepository accounts;
    private final MeterRegistry registry;

    public LoginAttemptListener(AccountRepository accounts, MeterRegistry registry) {
        this.accounts = accounts;
        this.registry = registry;
    }

    @EventListener
    public void onSuccess(AuthenticationSuccessEvent event) {
        if (event.getAuthentication().getPrincipal() instanceof PortalUser user && user.role() != Role.GUEST) {
            accounts.recordSuccess(user.clientId());
            registry.counter("portal.logins", "result", "success").increment();
        }
    }

    @EventListener
    public void onFailure(AbstractAuthenticationFailureEvent event) {
        if (event.getException() instanceof LockedException) {
            registry.counter("portal.logins", "result", "locked").increment();
            return;
        }
        String email = event.getAuthentication().getName();
        if (email != null && !email.isBlank()) {
            accounts.recordFailure(email.strip().toLowerCase(Locale.ROOT), MAX_FAILURES, LOCK);
        }
        registry.counter("portal.logins", "result", "failure").increment();
    }
}
