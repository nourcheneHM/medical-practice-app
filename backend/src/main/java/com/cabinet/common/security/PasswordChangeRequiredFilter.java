package com.cabinet.common.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Set;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Server-side enforcement of a forced password change (bootstrap administrator): while the flag is set, every
 * authenticated request gets 403 {@code PASSWORD_CHANGE_REQUIRED}, except reading one's own account and changing
 * the password. Runs right after Bearer authentication, before any authorization rule or controller.
 */
public class PasswordChangeRequiredFilter extends OncePerRequestFilter {

    static final Set<String> ALLOWED = Set.of(
            "GET /api/v1/users/me",
            "PUT /api/v1/users/me/password");

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication != null
                && authentication.getPrincipal() instanceof AuthenticatedUser user
                && user.mustChangePassword()
                && !ALLOWED.contains(request.getMethod() + " " + path(request))) {
            ProblemDetailsSecurityHandlers.write(response, 403, "Forbidden", "PASSWORD_CHANGE_REQUIRED",
                    "You must change your password before using the application.");
            return;
        }
        chain.doFilter(request, response);
    }

    private static String path(HttpServletRequest request) {
        String uri = request.getRequestURI();
        String context = request.getContextPath();
        return context != null && !context.isEmpty() && uri.startsWith(context) ? uri.substring(context.length()) : uri;
    }
}
