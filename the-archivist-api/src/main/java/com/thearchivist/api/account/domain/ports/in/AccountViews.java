package com.thearchivist.api.account.domain.ports.in;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Lo que el backend devuelve de una cuenta (sin hash de contraseña ni tokens). */
public final class AccountViews {

    private AccountViews() {}

    public record Premium(boolean active, String plan, Instant until, boolean autoRenew) {
        public static final Premium NONE = new Premium(false, null, null, false);
    }

    public record AccountView(UUID id, String email, boolean emailVerified, String displayName, String gamertag,
                              String locale, Instant createdAt, Premium premium) {}

    /** Token de sesión recién emitido: va a la cookie httpOnly y nunca al cuerpo de la respuesta. */
    public record IssuedSession(String token, Instant expiresAt) {}

    public record LoginResult(AccountView account, IssuedSession session) {}

    /** Sesión resuelta a partir de la cookie; {@code rotated} trae un token nuevo cuando tocó rotarlo. */
    public record Resolved(AccountView account, UUID sessionId, IssuedSession rotated) {}

    public record SessionView(UUID id, Instant createdAt, Instant lastUsedAt, String device, boolean current) {}

    public record SearchView(String gamertag, Instant searchedAt) {}

    public record PlanView(String code, int priceCents, String currency, int days, int monthlyCents) {}

    public record PlansView(boolean paymentsEnabled, String provider, List<PlanView> plans) {}

    public record PaymentView(String reference, String plan, int amountCents, String currency, String status,
                              Instant createdAt, Instant paidAt) {}

    public record BillingView(Premium premium, List<PaymentView> payments) {}

    public record CheckoutView(String reference, String redirectUrl) {}
}
