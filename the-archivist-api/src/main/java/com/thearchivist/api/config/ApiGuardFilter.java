package com.thearchivist.api.config;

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
import java.time.Clock;
import java.util.List;
import java.util.Set;

/**
 * Primera puerta de todas las peticiones:
 * <ol>
 *   <li>Cabeceras de seguridad (esta API solo entrega JSON: ningún navegador debe ejecutarla ni enmarcarla).</li>
 *   <li>Tamaño máximo del cuerpo: nada de lo que recibe esta API pasa de unos pocos KB.</li>
 *   <li>Límite por visitante: uno general y otro más bajo para lo costoso (consultas que pueden llegar a la Halo API o
 *       recorrer la base). Las rutas de cuentas tienen además sus propios límites contra fuerza bruta.</li>
 * </ol>
 * Detrás de un proxy hay que configurar {@code server.forward-headers-strategy=native}; si no, todos los visitantes
 * parecerían uno solo (la IP del proxy). Ver DESPLIEGUE.md.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 10)
public class ApiGuardFilter extends OncePerRequestFilter {

    private static final List<String> COSTLY = List.of("/players/", "/matches/", "/integrity/players/", "/ai/ask", "/ai/matches/");
    private static final Set<String> WITH_BODY = Set.of("POST", "PUT", "PATCH", "DELETE");

    private final RequestGuard guard;
    private final int perMinute;
    private final int costlyPerMinute;
    private final int maxBody;

    public ApiGuardFilter(Clock clock,
                          @Value("${archivist.limits.per-minute:300}") int perMinute,
                          @Value("${archivist.limits.costly-per-minute:60}") int costlyPerMinute,
                          @Value("${archivist.limits.max-body-bytes:65536}") int maxBody) {
        this.guard = new RequestGuard(clock);
        this.perMinute = perMinute;
        this.costlyPerMinute = costlyPerMinute;
        this.maxBody = maxBody;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        response.setHeader("X-Content-Type-Options", "nosniff");
        response.setHeader("X-Frame-Options", "DENY");
        response.setHeader("Referrer-Policy", "no-referrer");
        response.setHeader("Content-Security-Policy", "default-src 'none'; frame-ancestors 'none'");

        if (WITH_BODY.contains(request.getMethod())) {
            boolean unknownLength = request.getContentLengthLong() < 0 && request.getHeader("Transfer-Encoding") != null;
            if (unknownLength) {
                problem(response, 411, "Length Required", "Falta el tamaño del contenido.");
                return;
            }
            if (request.getContentLengthLong() > maxBody) {
                problem(response, 413, "Content Too Large", "El contenido es demasiado grande.");
                return;
            }
        }

        String path = request.getRequestURI().substring(request.getContextPath().length());
        if (!path.startsWith("/actuator") && !"OPTIONS".equals(request.getMethod())) {
            String visitor = RequestGuard.visitor(request.getRemoteAddr());
            int wait = perMinute <= 0 ? 0 : guard.retryAfter("all|" + visitor, perMinute);
            if (wait == 0 && costlyPerMinute > 0 && COSTLY.stream().anyMatch(path::startsWith)) {
                wait = guard.retryAfter("costly|" + visitor, costlyPerMinute);
            }
            if (wait > 0) {
                response.setHeader("Retry-After", String.valueOf(wait));
                problem(response, 429, "Too Many Requests", "Demasiadas consultas seguidas. Espera un momento e inténtalo de nuevo.");
                return;
            }
        }
        chain.doFilter(request, response);
    }

    private static void problem(HttpServletResponse response, int status, String title, String detail) throws IOException {
        response.setStatus(status);
        response.setContentType("application/problem+json");
        response.setCharacterEncoding("UTF-8");
        response.getWriter().write("{\"title\":\"" + title + "\",\"status\":" + status + ",\"detail\":\"" + detail + "\"}");
    }
}
