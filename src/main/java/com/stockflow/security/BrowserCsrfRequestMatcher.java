package com.stockflow.security;

import java.util.Set;

import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.security.web.util.matcher.RequestMatcher;

/**
 * Decides when CSRF protection applies. Pure API clients (no browser signals) are stateless and send
 * credentials explicitly, so they are not subject to CSRF. A request is treated as potentially
 * browser-originated, and therefore CSRF-checked, when it:
 * <ul>
 *   <li>is an unsafe method (POST, PUT, PATCH, DELETE), and</li>
 *   <li>carries an {@code Origin} header, a {@code Sec-Fetch-Site} header, or a session cookie.</li>
 * </ul>
 * Browsers attach cached Basic credentials to cross-site requests automatically, so the browser
 * signals above are what distinguish those requests from scripted clients.
 */
final class BrowserCsrfRequestMatcher implements RequestMatcher {

    private static final Set<String> SAFE_METHODS = Set.of("GET", "HEAD", "TRACE", "OPTIONS");
    private static final String SESSION_COOKIE = "JSESSIONID";

    @Override
    public boolean matches(HttpServletRequest request) {
        if (SAFE_METHODS.contains(request.getMethod())) {
            return false;
        }
        return request.getHeader("Origin") != null
                || request.getHeader("Sec-Fetch-Site") != null
                || hasSessionCookie(request);
    }

    private static boolean hasSessionCookie(HttpServletRequest request) {
        Cookie[] cookies = request.getCookies();
        if (cookies == null) {
            return false;
        }
        for (Cookie cookie : cookies) {
            if (SESSION_COOKIE.equals(cookie.getName())) {
                return true;
            }
        }
        return false;
    }
}
