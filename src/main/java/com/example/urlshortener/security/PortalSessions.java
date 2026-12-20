package com.example.urlshortener.security;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.context.SecurityContextRepository;
import org.springframework.stereotype.Component;

/** Puts a portal user into the session: a new guest, or a user whose password was just changed. */
@Component
public class PortalSessions {

    private final SecurityContextRepository repository;

    public PortalSessions(SecurityContextRepository repository) {
        this.repository = repository;
    }

    /** Signs in a user without a form; a new session id prevents session fixation. */
    public void signIn(PortalUser user, HttpServletRequest request, HttpServletResponse response) {
        if (request.getSession(false) != null) {
            request.changeSessionId();
        }
        store(user, request, response);
    }

    /** Replaces the principal of the current session. */
    public void replace(PortalUser user, HttpServletRequest request, HttpServletResponse response) {
        store(user, request, response);
    }

    private void store(PortalUser user, HttpServletRequest request, HttpServletResponse response) {
        SecurityContext context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(user, null, user.getAuthorities()));
        SecurityContextHolder.setContext(context);
        repository.saveContext(context, request, response);
    }
}
