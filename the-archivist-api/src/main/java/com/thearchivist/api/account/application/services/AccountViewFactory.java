package com.thearchivist.api.account.application.services;

import com.thearchivist.api.account.domain.models.Account;
import com.thearchivist.api.account.domain.ports.in.AccountViews.AccountView;
import com.thearchivist.api.account.domain.ports.in.AccountViews.Premium;
import com.thearchivist.api.account.domain.ports.out.BillingRepositoryPort;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.util.UUID;

/** Arma la vista pública de una cuenta, con su estado sin anuncios. */
@Component
public class AccountViewFactory {

    private final BillingRepositoryPort billing;
    private final Clock clock;

    public AccountViewFactory(BillingRepositoryPort billing, Clock clock) {
        this.billing = billing;
        this.clock = clock;
    }

    public AccountView of(Account a) {
        return new AccountView(a.id(), a.email(), a.verified(), a.displayName(), a.gamertag(), a.locale(), a.createdAt(),
                premium(a.id()));
    }

    public Premium premium(UUID accountId) {
        return billing.subscription(accountId)
                .map(s -> new Premium(s.activeAt(clock.instant()), s.plan(), s.currentPeriodEnd(),
                        s.autoRenew() && s.activeAt(clock.instant())))
                .orElse(Premium.NONE);
    }
}
