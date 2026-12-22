package com.thearchivist.api.account.infrastructure.security;

import com.thearchivist.api.account.application.services.SecureTokens;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;

/**
 * Cookies de la sesión:
 * <ul>
 *   <li>{@code archivist_session}: token de sesión, HttpOnly (JavaScript no puede leerlo: un XSS no lo roba),
 *       Secure (solo HTTPS) y SameSite=Lax.</li>
 *   <li>{@code archivist_csrf}: token anti-CSRF legible por el front, que lo devuelve en {@code X-CSRF-Token} en cada
 *       escritura (patrón "double submit"). Una página de otro sitio no puede leerlo ni, por tanto, copiarlo.</li>
 * </ul>
 * En desarrollo (http://localhost) Secure se apaga con {@code archivist.auth.cookie-secure=false}.
 */
@Component
public class AuthCookies {

    public static final String SESSION = "archivist_session";
    public static final String CSRF = "archivist_csrf";
    public static final String CSRF_HEADER = "X-CSRF-Token";

    private final boolean secure;
    private final String sameSite;
    private final String domain;

    public AuthCookies(@Value("${archivist.auth.cookie-secure:true}") boolean secure,
                       @Value("${archivist.auth.cookie-same-site:Lax}") String sameSite,
                       @Value("${archivist.auth.cookie-domain:}") String domain) {
        this.secure = secure;
        this.sameSite = sameSite;
        this.domain = domain;
    }

    public String read(HttpServletRequest request, String name) {
        Cookie[] cookies = request.getCookies();
        if (cookies == null) return null;
        for (Cookie c : cookies) if (name.equals(c.getName())) return c.getValue();
        return null;
    }

    public void setSession(HttpServletResponse response, String token, Instant expiresAt) {
        long seconds = Math.max(0, Duration.between(Instant.now(), expiresAt).getSeconds());
        add(response, build(SESSION, token, true, seconds));
    }

    public void clearSession(HttpServletResponse response) {
        add(response, build(SESSION, "", true, 0));
    }

    /** Deja el token anti-CSRF si no existe; devuelve el vigente. */
    public String ensureCsrf(HttpServletRequest request, HttpServletResponse response) {
        String current = read(request, CSRF);
        if (current != null && current.length() >= 20 && current.length() <= 100) return current;
        String token = SecureTokens.generate(24);
        add(response, build(CSRF, token, false, Duration.ofDays(30).getSeconds()));
        return token;
    }

    private ResponseCookie build(String name, String value, boolean httpOnly, long maxAgeSeconds) {
        ResponseCookie.ResponseCookieBuilder b = ResponseCookie.from(name, value)
                .httpOnly(httpOnly).secure(secure).sameSite(sameSite).path("/").maxAge(maxAgeSeconds);
        if (domain != null && !domain.isBlank()) b = b.domain(domain);
        return b.build();
    }

    private static void add(HttpServletResponse response, ResponseCookie cookie) {
        response.addHeader(HttpHeaders.SET_COOKIE, cookie.toString());
    }
}
