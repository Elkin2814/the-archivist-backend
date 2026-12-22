package com.thearchivist.api.account.infrastructure.security;

import com.thearchivist.api.account.domain.models.AccountException;
import com.thearchivist.api.account.domain.ports.in.AccountViews.Resolved;
import jakarta.servlet.http.HttpServletRequest;

/** Atajos para los controladores: la cuenta de la petición (la deja AuthFilter) y la IP del cliente. */
public final class AuthWeb {

    private AuthWeb() {}

    public static Resolved current(HttpServletRequest request) {
        Object value = request.getAttribute(AuthFilter.ATTRIBUTE);
        if (value instanceof Resolved resolved) return resolved;
        throw new AccountException(AccountException.Code.UNAUTHENTICATED, "Inicia sesión para continuar.");
    }

    /**
     * IP del cliente. Detrás de un proxy (Nginx, Render, Railway...) configura {@code server.forward-headers-strategy}
     * para que Spring la tome de X-Forwarded-For de forma segura; aquí no se lee ese encabezado a mano.
     */
    public static String ip(HttpServletRequest request) {
        return request.getRemoteAddr();
    }
}
