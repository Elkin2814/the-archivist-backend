package com.thearchivist.api.account;

import com.thearchivist.api.account.application.services.AccountSettings;
import com.thearchivist.api.account.application.services.AccountViewFactory;
import com.thearchivist.api.account.application.services.BillingService;
import com.thearchivist.api.account.domain.models.AccountException;
import com.thearchivist.api.account.domain.models.Plan;
import com.thearchivist.api.account.domain.ports.in.AccountViews.CheckoutView;
import com.thearchivist.api.account.domain.ports.out.PaymentGatewayPort;
import com.thearchivist.api.account.infrastructure.billing.DisabledPaymentGateway;
import com.thearchivist.api.account.infrastructure.billing.SandboxPaymentGateway;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BillingServiceTest {

    private final AccountFakes.MutableClock clock = new AccountFakes.MutableClock(Instant.parse("2026-11-22T12:00:00Z"));
    private final AccountFakes.Store store = new AccountFakes.Store(clock);
    private final AccountFakes.Billing billing = new AccountFakes.Billing();
    private final AccountSettings settings = AccountSettings.defaults("https://archivist.gg",
            List.of(new Plan("MONTHLY", 170, "USD", 30), new Plan("ANNUAL", 1200, "USD", 365)));

    private BillingService service(PaymentGatewayPort gateway) {
        return new BillingService(store, billing, gateway, new AccountViewFactory(billing, clock), settings, clock);
    }

    private UUID account(boolean verified) {
        UUID id = UUID.randomUUID();
        store.insert(id, id + "@gmail.com", id + "@gmail.com", "hash", "es");
        if (verified) store.markVerified(id, clock.instant());
        return id;
    }

    @Test
    void sinPasarelaNoSeCobra() {
        BillingService s = service(new DisabledPaymentGateway());
        assertFalse(s.plans().paymentsEnabled());
        assertEquals(99, s.plans().plans().get(1).monthlyCents());
        assertEquals(AccountException.Code.PAYMENTS_DISABLED,
                assertThrows(AccountException.class, () -> s.checkout(account(true), "MONTHLY", true)).code());
    }

    @Test
    void hayQueVerificarElCorreoAntesDePagar() {
        BillingService s = service(new SandboxPaymentGateway("https://archivist.gg"));
        assertEquals(AccountException.Code.FORBIDDEN,
                assertThrows(AccountException.class, () -> s.checkout(account(false), "MONTHLY", false)).code());
    }

    @Test
    void elPagoDePruebaExtiendeUnaSolaVezYSeAcumula() {
        BillingService s = service(new SandboxPaymentGateway("https://archivist.gg/"));
        UUID id = account(true);
        CheckoutView checkout = s.checkout(id, "monthly", true);
        assertTrue(checkout.redirectUrl().startsWith("https://archivist.gg/account/checkout/sandbox?ref="));
        assertFalse(s.billing(id).premium().active());

        s.completeSandbox(id, checkout.reference());
        s.completeSandbox(id, checkout.reference());   // repetido: no extiende dos veces
        assertTrue(s.billing(id).premium().active());
        assertEquals(clock.instant().plus(Duration.ofDays(30)), s.billing(id).premium().until());

        CheckoutView second = s.checkout(id, "ANNUAL", false);
        s.completeSandbox(id, second.reference());
        assertEquals(clock.instant().plus(Duration.ofDays(30 + 365)), s.billing(id).premium().until());

        clock.advance(Duration.ofDays(400));
        assertFalse(s.billing(id).premium().active());
    }

    @Test
    void nadiePuedeConfirmarElPagoDeOtro() {
        BillingService s = service(new SandboxPaymentGateway("https://archivist.gg"));
        UUID owner = account(true);
        UUID intruder = account(true);
        CheckoutView checkout = s.checkout(owner, "MONTHLY", false);
        assertEquals(AccountException.Code.NOT_FOUND,
                assertThrows(AccountException.class, () -> s.completeSandbox(intruder, checkout.reference())).code());
        assertFalse(s.billing(owner).premium().active());
    }

    @Test
    void elPagoDePruebaNoExisteConPasarelaReal() {
        BillingService s = service(new DisabledPaymentGateway());
        assertEquals(AccountException.Code.FORBIDDEN,
                assertThrows(AccountException.class, () -> s.completeSandbox(account(true), "x")).code());
    }
}
