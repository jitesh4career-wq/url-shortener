package com.example.urlshortener.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

/** Sends a user who still has the temporary password to /admin/password, whatever page they ask for. */
public class MustChangePasswordFilter extends OncePerRequestFilter {

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth != null && auth.getPrincipal() instanceof PortalUser user && user.mustChangePassword()
                && !allowed(request.getRequestURI())) {
            response.sendRedirect("/admin/password");
            return;
        }
        chain.doFilter(request, response);
    }

    static boolean allowed(String path) {
        return path.equals("/admin/password") || path.equals("/admin/logout");
    }
}
