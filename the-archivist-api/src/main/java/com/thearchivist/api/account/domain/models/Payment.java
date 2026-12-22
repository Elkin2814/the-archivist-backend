package com.thearchivist.api.account.domain.models;

import java.time.Instant;
import java.util.UUID;

/** Un intento de pago. {@code reference} es nuestro identificador ante la pasarela (no adivinable). */
public record Payment(UUID id, UUID accountId, String reference, String plan, boolean autoRenew, int amountCents,
                      String currency, String provider, String providerRef, Status status, Instant createdAt,
                      Instant paidAt) {

    public enum Status { PENDING, PAID, FAILED, REFUNDED }
}
