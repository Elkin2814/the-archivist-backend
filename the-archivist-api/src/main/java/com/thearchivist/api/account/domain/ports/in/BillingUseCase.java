package com.thearchivist.api.account.domain.ports.in;

import com.thearchivist.api.account.domain.ports.in.AccountViews.BillingView;
import com.thearchivist.api.account.domain.ports.in.AccountViews.CheckoutView;
import com.thearchivist.api.account.domain.ports.in.AccountViews.PlansView;

import java.util.Map;
import java.util.UUID;

/** Planes sin anuncios y pagos. El cobro real lo hace la pasarela configurada. */
public interface BillingUseCase {

    PlansView plans();

    BillingView billing(UUID accountId);

    CheckoutView checkout(UUID accountId, String plan, boolean autoRenew);

    void cancelRenewal(UUID accountId);

    /** Notificación de la pasarela; true si se aplicó un cambio. */
    boolean webhook(String provider, Map<String, String> headers, String body);

    /** Solo con la pasarela de prueba: confirma un pago propio pendiente. */
    void completeSandbox(UUID accountId, String reference);
}
