package com.thearchivist.api.account.infrastructure.billing;

import com.thearchivist.api.account.domain.ports.out.PaymentGatewayPort;

import java.util.Map;
import java.util.Optional;

/** Sin pasarela configurada: los planes se muestran pero no se puede pagar. */
public class DisabledPaymentGateway implements PaymentGatewayPort {

    @Override
    public String name() {
        return "none";
    }

    @Override
    public boolean enabled() {
        return false;
    }

    @Override
    public CheckoutSession createCheckout(CheckoutRequest request) {
        throw new IllegalStateException("Pagos desactivados");
    }

    @Override
    public Optional<PaymentEvent> parseWebhook(Map<String, String> headers, String body) {
        return Optional.empty();
    }
}
