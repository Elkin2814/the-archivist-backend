package com.thearchivist.api.account.domain.ports.out;

import com.thearchivist.api.account.domain.models.Payment;
import com.thearchivist.api.account.domain.models.Plan;

import java.util.Map;
import java.util.Optional;

/**
 * Pasarela de pago. Cada proveedor (Mercado Pago, Wompi, Paddle...) es un adaptador: crea el enlace de pago y valida
 * sus notificaciones (webhooks) con su firma. El backend nunca ve datos de tarjeta.
 */
public interface PaymentGatewayPort {

    /** Nombre corto del proveedor ("sandbox", "mercadopago"...); "none" si los pagos están apagados. */
    String name();

    boolean enabled();

    record CheckoutRequest(String reference, Plan plan, boolean autoRenew, String email, String successUrl,
                           String cancelUrl) {}

    record CheckoutSession(String redirectUrl, String providerRef) {}

    CheckoutSession createCheckout(CheckoutRequest request);

    /** Resultado de una notificación ya verificada. */
    record PaymentEvent(String reference, String providerRef, Payment.Status status) {}

    /** Valida la firma y lee la notificación; vacío si no es válida o no interesa. */
    Optional<PaymentEvent> parseWebhook(Map<String, String> headers, String body);
}
