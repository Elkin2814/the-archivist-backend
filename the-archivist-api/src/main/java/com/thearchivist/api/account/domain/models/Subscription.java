package com.thearchivist.api.account.domain.models;

import java.time.Instant;
import java.util.UUID;

/** Hasta cuándo la cuenta no ve anuncios. {@code autoRenew} lo cumple la pasarela de pago, no este backend. */
public record Subscription(UUID accountId, String plan, boolean autoRenew, Instant currentPeriodEnd, String provider,
                           String providerRef) {

    public boolean activeAt(Instant now) {
        return currentPeriodEnd.isAfter(now);
    }
}
