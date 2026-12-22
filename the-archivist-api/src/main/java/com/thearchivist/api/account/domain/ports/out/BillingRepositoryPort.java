package com.thearchivist.api.account.domain.ports.out;

import com.thearchivist.api.account.domain.models.Payment;
import com.thearchivist.api.account.domain.models.Subscription;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface BillingRepositoryPort {

    Optional<Subscription> subscription(UUID accountId);

    void insertPayment(Payment payment);

    Optional<Payment> paymentByReference(String reference);

    List<Payment> payments(UUID accountId, int limit);

    /**
     * Marca el pago como pagado (solo si seguía pendiente) y extiende la suscripción {@code days} días desde lo que
     * sea más tarde: ahora o el fin del periodo actual. Todo en una transacción. Devuelve false si ya estaba procesado.
     */
    boolean settle(String reference, String providerRef, Instant paidAt, int days, String provider);

    void markPayment(String reference, Payment.Status status);

    void setAutoRenew(UUID accountId, boolean autoRenew, Instant at);
}
