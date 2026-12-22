package com.thearchivist.api.account.application.services;

import com.thearchivist.api.account.domain.models.Account;
import com.thearchivist.api.account.domain.models.AccountException;
import com.thearchivist.api.account.domain.models.AccountException.Code;
import com.thearchivist.api.account.domain.models.Payment;
import com.thearchivist.api.account.domain.models.Plan;
import com.thearchivist.api.account.domain.ports.in.AccountViews.BillingView;
import com.thearchivist.api.account.domain.ports.in.AccountViews.CheckoutView;
import com.thearchivist.api.account.domain.ports.in.AccountViews.PaymentView;
import com.thearchivist.api.account.domain.ports.in.AccountViews.PlanView;
import com.thearchivist.api.account.domain.ports.in.AccountViews.PlansView;
import com.thearchivist.api.account.domain.ports.in.BillingUseCase;
import com.thearchivist.api.account.domain.ports.out.AccountRepositoryPort;
import com.thearchivist.api.account.domain.ports.out.BillingRepositoryPort;
import com.thearchivist.api.account.domain.ports.out.PaymentGatewayPort;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Planes sin anuncios. El flujo es: el usuario elige plan → se crea un pago PENDIENTE con una referencia aleatoria →
 * la pasarela cobra → su notificación firmada (webhook) marca el pago y extiende el periodo sin anuncios. Una misma
 * notificación repetida no extiende dos veces.
 */
@Service
public class BillingService implements BillingUseCase {

    private static final Logger log = LoggerFactory.getLogger(BillingService.class);

    private final AccountRepositoryPort accounts;
    private final BillingRepositoryPort billing;
    private final PaymentGatewayPort gateway;
    private final AccountViewFactory views;
    private final AccountSettings settings;
    private final Clock clock;

    public BillingService(AccountRepositoryPort accounts, BillingRepositoryPort billing, PaymentGatewayPort gateway,
                          AccountViewFactory views, AccountSettings settings, Clock clock) {
        this.accounts = accounts;
        this.billing = billing;
        this.gateway = gateway;
        this.views = views;
        this.settings = settings;
        this.clock = clock;
    }

    @Override
    public PlansView plans() {
        return new PlansView(gateway.enabled(), gateway.name(), settings.plans().stream()
                .map(p -> new PlanView(p.code(), p.priceCents(), p.currency(), p.days(),
                        (int) Math.round(p.priceCents() * 30.0 / p.days())))
                .toList());
    }

    @Override
    public BillingView billing(UUID accountId) {
        return new BillingView(views.premium(accountId), billing.payments(accountId, 10).stream()
                .map(p -> new PaymentView(p.reference(), p.plan(), p.amountCents(), p.currency(), p.status().name(),
                        p.createdAt(), p.paidAt()))
                .toList());
    }

    @Override
    public CheckoutView checkout(UUID accountId, String planCode, boolean autoRenew) {
        Account account = accounts.findById(accountId)
                .orElseThrow(() -> new AccountException(Code.UNAUTHENTICATED, "Inicia sesión de nuevo."));
        if (!account.verified()) {
            throw new AccountException(Code.FORBIDDEN, "Confirma tu correo antes de pagar.");
        }
        Plan plan = plan(planCode).orElseThrow(() -> new AccountException(Code.INVALID_INPUT, "Plan desconocido."));
        if (!gateway.enabled()) {
            throw new AccountException(Code.PAYMENTS_DISABLED, "Los pagos aún no están disponibles. ¡Vuelve pronto!");
        }
        String reference = SecureTokens.generate(18);
        Instant now = clock.instant();
        billing.insertPayment(new Payment(UUID.randomUUID(), accountId, reference, plan.code(), autoRenew,
                plan.priceCents(), plan.currency(), gateway.name(), null, Payment.Status.PENDING, now, null));
        String base = settings.baseUrl().replaceAll("/+$", "");
        PaymentGatewayPort.CheckoutSession session = gateway.createCheckout(new PaymentGatewayPort.CheckoutRequest(
                reference, plan, autoRenew, account.email(), base + "/account/premium?paid=1", base + "/account/premium"));
        return new CheckoutView(reference, session.redirectUrl());
    }

    @Override
    public void cancelRenewal(UUID accountId) {
        billing.setAutoRenew(accountId, false, clock.instant());
    }

    @Override
    public boolean webhook(String provider, Map<String, String> headers, String body) {
        if (provider == null || !provider.equalsIgnoreCase(gateway.name()) || !gateway.enabled()) return false;
        Optional<PaymentGatewayPort.PaymentEvent> event = gateway.parseWebhook(headers, body);
        return event.map(this::apply).orElse(false);
    }

    @Override
    public void completeSandbox(UUID accountId, String reference) {
        if (!"sandbox".equals(gateway.name())) {
            throw new AccountException(Code.FORBIDDEN, "Solo disponible con la pasarela de prueba.");
        }
        Payment payment = billing.paymentByReference(reference == null ? "" : reference)
                .filter(p -> accountId.equals(p.accountId()))
                .orElseThrow(() -> new AccountException(Code.NOT_FOUND, "Pago no encontrado."));
        apply(new PaymentGatewayPort.PaymentEvent(payment.reference(), "sandbox-" + payment.reference(), Payment.Status.PAID));
    }

    private boolean apply(PaymentGatewayPort.PaymentEvent event) {
        Optional<Payment> payment = billing.paymentByReference(event.reference());
        if (payment.isEmpty()) {
            log.warn("Notificación de pago con referencia desconocida");
            return false;
        }
        Payment p = payment.get();
        if (event.status() == Payment.Status.PAID) {
            int days = plan(p.plan()).map(Plan::days).orElse(30);
            return billing.settle(p.reference(), event.providerRef(), clock.instant(), days, gateway.name());
        }
        if (p.status() == Payment.Status.PENDING || event.status() == Payment.Status.REFUNDED) {
            billing.markPayment(p.reference(), event.status());
            return true;
        }
        return false;
    }

    private Optional<Plan> plan(String code) {
        return settings.plans().stream().filter(p -> p.code().equalsIgnoreCase(code == null ? "" : code)).findFirst();
    }
}
