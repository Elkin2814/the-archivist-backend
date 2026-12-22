package com.thearchivist.api.account.infrastructure.security;

import com.thearchivist.api.account.application.services.SecureTokens;
import com.thearchivist.api.account.domain.ports.in.AccountViews.Resolved;
import com.thearchivist.api.account.domain.ports.in.AuthUseCase;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * Filtro de las rutas de cuentas ({@code /auth}, {@code /account}, {@code /billing}); las estadísticas públicas no
 * pasan por aquí.
 * <ol>
 *   <li>En escrituras (POST, PATCH, PUT, DELETE) exige que el {@code Origin}, si viene, sea uno permitido, y que el
 *       encabezado {@code X-CSRF-Token} coincida con la cookie anti-CSRF. El webhook de pagos queda fuera (lo valida la
 *       firma de la pasarela).</li>
 *   <li>Resuelve la cookie de sesión y deja la cuenta en el request; si tocaba rotar el token, entrega la cookie nueva;
 *       si la cookie no vale, la borra.</li>
 *   <li>Marca las respuestas como no cacheables.</li>
 * </ol>
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 20)
public class AuthFilter extends OncePerRequestFilter {

    public static final String ATTRIBUTE = "archivist.auth";

    private static final Set<String> SAFE = Set.of("GET", "HEAD", "OPTIONS");

    private final AuthUseCase auth;
    private final AuthCookies cookies;
    private final List<String> allowedOrigins;

    public AuthFilter(AuthUseCase auth, AuthCookies cookies,
                      @Value("${archivist.cors.allowed-origins}") String[] allowedOrigins) {
        this.auth = auth;
        this.cookies = cookies;
        this.allowedOrigins = Arrays.stream(allowedOrigins).map(String::trim).toList();
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String path = request.getRequestURI().substring(request.getContextPath().length());
        return !(path.startsWith("/auth") || path.startsWith("/account") || path.startsWith("/billing"));
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        response.setHeader("Cache-Control", "no-store");
        response.setHeader("X-Content-Type-Options", "nosniff");
        String path = request.getRequestURI().substring(request.getContextPath().length());

        if (!SAFE.contains(request.getMethod()) && !path.startsWith("/billing/webhook/")) {
            String origin = request.getHeader("Origin");
            if (origin != null && !allowedOrigins.contains(origin)) {
                reject(response, "Origen no permitido.");
                return;
            }
            String expected = cookies.read(request, AuthCookies.CSRF);
            String sent = request.getHeader(AuthCookies.CSRF_HEADER);
            if (!SecureTokens.equal(expected, sent)) {
                reject(response, "Falta el token de seguridad. Recarga la página e inténtalo de nuevo.");
                return;
            }
        }

        String token = cookies.read(request, AuthCookies.SESSION);
        if (token != null) {
            Optional<Resolved> resolved = auth.resolve(token, request.getHeader("User-Agent"));
            if (resolved.isPresent()) {
                request.setAttribute(ATTRIBUTE, resolved.get());
                if (resolved.get().rotated() != null) {
                    cookies.setSession(response, resolved.get().rotated().token(), resolved.get().rotated().expiresAt());
                }
            } else {
                cookies.clearSession(response);
            }
        }
        chain.doFilter(request, response);
    }

    private static void reject(HttpServletResponse response, String detail) throws IOException {
        response.setStatus(403);
        response.setContentType("application/problem+json");
        response.setCharacterEncoding("UTF-8");
        response.getWriter().write("{\"title\":\"Forbidden\",\"status\":403,\"code\":\"FORBIDDEN\",\"detail\":\""
                + detail.replace("\"", "'") + "\"}");
    }
}
