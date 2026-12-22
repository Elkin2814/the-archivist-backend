package com.thearchivist.api.account.infrastructure.billing;

import com.thearchivist.api.account.domain.ports.out.PaymentGatewayPort;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.Optional;

/**
 * Pasarela de PRUEBA: no cobra nada. Lleva a una página del front que confirma el pago con
 * {@code POST /billing/sandbox/complete}. Sirve para probar todo el flujo antes de conectar la pasarela real; nunca
 * debe quedar activa en producción ({@code archivist.billing.provider=sandbox}).
 */
public class SandboxPaymentGateway implements PaymentGatewayPort {

    private final String baseUrl;

    public SandboxPaymentGateway(String baseUrl) {
        this.baseUrl = baseUrl.replaceAll("/+$", "");
    }

    @Override
    public String name() {
        return "sandbox";
    }

    @Override
    public boolean enabled() {
        return true;
    }

    @Override
    public CheckoutSession createCheckout(CheckoutRequest request) {
        return new CheckoutSession(baseUrl + "/account/checkout/sandbox?ref="
                + URLEncoder.encode(request.reference(), StandardCharsets.UTF_8), null);
    }

    @Override
    public Optional<PaymentEvent> parseWebhook(Map<String, String> headers, String body) {
        return Optional.empty();
    }
}
