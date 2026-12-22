package com.thearchivist.api.account.infrastructure.controllers;

import com.thearchivist.api.account.domain.ports.in.AccountViews.BillingView;
import com.thearchivist.api.account.domain.ports.in.AccountViews.CheckoutView;
import com.thearchivist.api.account.domain.ports.in.AccountViews.PlansView;
import com.thearchivist.api.account.domain.ports.in.BillingUseCase;
import com.thearchivist.api.account.infrastructure.security.AuthWeb;
import com.thearchivist.api.account.infrastructure.security.RateLimiter;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Duration;
import java.util.Collections;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/** Planes sin anuncios, estado del plan, inicio del pago y notificaciones de la pasarela. */
@RestController
@RequestMapping("/billing")
public class BillingController {

    public record CheckoutRequest(String plan, boolean autoRenew) {}

    public record ReferenceRequest(String reference) {}

    private final BillingUseCase billing;
    private final RateLimiter limiter;

    public BillingController(BillingUseCase billing, RateLimiter limiter) {
        this.billing = billing;
        this.limiter = limiter;
    }

    @GetMapping("/plans")
    public PlansView plans() {
        return billing.plans();
    }

    @GetMapping("/subscription")
    public BillingView subscription(HttpServletRequest request) {
        return billing.billing(AuthWeb.current(request).account().id());
    }

    @PostMapping("/checkout")
    public CheckoutView checkout(@RequestBody CheckoutRequest body, HttpServletRequest request) {
        var current = AuthWeb.current(request);
        limiter.check("checkout:" + current.account().id(), 10, Duration.ofHours(1));
        return billing.checkout(current.account().id(), body.plan(), body.autoRenew());
    }

    @PostMapping("/cancel")
    public ResponseEntity<Void> cancel(HttpServletRequest request) {
        billing.cancelRenewal(AuthWeb.current(request).account().id());
        return ResponseEntity.noContent().build();
    }

    /** Notificación de la pasarela. Sin sesión ni CSRF: la autentica la firma que valida el adaptador. */
    @PostMapping("/webhook/{provider}")
    public ResponseEntity<Void> webhook(@PathVariable String provider, @RequestBody(required = false) String body,
                                        HttpServletRequest request) {
        limiter.check("webhook:ip:" + AuthWeb.ip(request), 300, Duration.ofMinutes(5));
        Map<String, String> headers = new HashMap<>();
        for (String name : Collections.list(request.getHeaderNames())) {
            headers.put(name.toLowerCase(Locale.ROOT), request.getHeader(name));
        }
        billing.webhook(provider, headers, body == null ? "" : body);
        // Siempre 200: la pasarela reintenta ante errores y una referencia ajena no debe provocar reintentos infinitos.
        return ResponseEntity.ok().build();
    }

    @PostMapping("/sandbox/complete")
    public BillingView completeSandbox(@RequestBody ReferenceRequest body, HttpServletRequest request) {
        var current = AuthWeb.current(request);
        billing.completeSandbox(current.account().id(), body.reference());
        return billing.billing(current.account().id());
    }
}
