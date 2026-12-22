package com.thearchivist.api.account.infrastructure.persistence;

import com.thearchivist.api.account.domain.models.Payment;
import com.thearchivist.api.account.domain.models.Subscription;
import com.thearchivist.api.account.domain.ports.out.BillingRepositoryPort;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Component
public class BillingJdbcAdapter implements BillingRepositoryPort {

    private static final String PAYMENT_COLUMNS = """
            id, account_id, reference, plan, auto_renew, amount_cents, currency, provider, provider_ref, status,
            created_at, paid_at""";

    private final JdbcClient jdbc;

    public BillingJdbcAdapter(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<Subscription> subscription(UUID accountId) {
        return jdbc.sql("""
                        SELECT account_id, plan, auto_renew, current_period_end, provider, provider_ref
                        FROM the_archivist.subscriptions WHERE account_id = :id
                        """)
                .param("id", accountId)
                .query((rs, i) -> new Subscription(rs.getObject("account_id", UUID.class), rs.getString("plan"),
                        rs.getBoolean("auto_renew"), rs.getTimestamp("current_period_end").toInstant(),
                        rs.getString("provider"), rs.getString("provider_ref")))
                .optional();
    }

    @Override
    @Transactional
    public void insertPayment(Payment p) {
        jdbc.sql("""
                        INSERT INTO the_archivist.payments
                            (id, account_id, reference, plan, auto_renew, amount_cents, currency, provider, status, created_at)
                        VALUES (:id, :account, :reference, :plan, :autoRenew, :amount, :currency, :provider, :status, :created)
                        """)
                .param("id", p.id()).param("account", p.accountId()).param("reference", p.reference())
                .param("plan", p.plan()).param("autoRenew", p.autoRenew()).param("amount", p.amountCents())
                .param("currency", p.currency()).param("provider", p.provider()).param("status", p.status().name())
                .param("created", Timestamp.from(p.createdAt()))
                .update();
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<Payment> paymentByReference(String reference) {
        return jdbc.sql("SELECT " + PAYMENT_COLUMNS + " FROM the_archivist.payments WHERE reference = :reference")
                .param("reference", reference).query(BillingJdbcAdapter::payment).optional();
    }

    @Override
    @Transactional(readOnly = true)
    public List<Payment> payments(UUID accountId, int limit) {
        return jdbc.sql("SELECT " + PAYMENT_COLUMNS + " FROM the_archivist.payments WHERE account_id = :id ORDER BY created_at DESC LIMIT :limit")
                .param("id", accountId).param("limit", limit).query(BillingJdbcAdapter::payment).list();
    }

    @Override
    @Transactional
    public boolean settle(String reference, String providerRef, Instant paidAt, int days, String provider) {
        record Settled(UUID accountId, String plan, boolean autoRenew) {}
        Optional<Settled> settled = jdbc.sql("""
                        UPDATE the_archivist.payments
                        SET status = 'PAID', paid_at = :paid, provider_ref = COALESCE(:providerRef, provider_ref)
                        WHERE reference = :reference AND status = 'PENDING'
                        RETURNING account_id, plan, auto_renew
                        """)
                .param("reference", reference).param("paid", Timestamp.from(paidAt))
                .param("providerRef", providerRef, Types.VARCHAR)
                .query((rs, i) -> new Settled(rs.getObject("account_id", UUID.class), rs.getString("plan"),
                        rs.getBoolean("auto_renew")))
                .optional();
        if (settled.isEmpty() || settled.get().accountId() == null) return false;
        Settled s = settled.get();
        jdbc.sql("""
                        INSERT INTO the_archivist.subscriptions
                            (account_id, plan, auto_renew, current_period_end, provider, provider_ref)
                        VALUES (:account, :plan, :autoRenew, CAST(:paid AS timestamptz) + make_interval(days => :days), :provider, :providerRef)
                        ON CONFLICT (account_id) DO UPDATE SET
                            plan = EXCLUDED.plan,
                            auto_renew = EXCLUDED.auto_renew,
                            current_period_end = GREATEST(the_archivist.subscriptions.current_period_end, CAST(:paid AS timestamptz))
                                                 + make_interval(days => :days),
                            provider = EXCLUDED.provider,
                            provider_ref = EXCLUDED.provider_ref,
                            updated_at = now()
                        """)
                .param("account", s.accountId()).param("plan", s.plan()).param("autoRenew", s.autoRenew())
                .param("paid", Timestamp.from(paidAt)).param("days", days).param("provider", provider)
                .param("providerRef", providerRef, Types.VARCHAR)
                .update();
        return true;
    }

    @Override
    @Transactional
    public void markPayment(String reference, Payment.Status status) {
        jdbc.sql("UPDATE the_archivist.payments SET status = :status WHERE reference = :reference")
                .param("reference", reference).param("status", status.name()).update();
    }

    @Override
    @Transactional
    public void setAutoRenew(UUID accountId, boolean autoRenew, Instant at) {
        jdbc.sql("UPDATE the_archivist.subscriptions SET auto_renew = :autoRenew, updated_at = :at WHERE account_id = :id")
                .param("id", accountId).param("autoRenew", autoRenew).param("at", Timestamp.from(at)).update();
    }

    private static Payment payment(ResultSet rs, int i) throws SQLException {
        Timestamp paid = rs.getTimestamp("paid_at");
        return new Payment(rs.getObject("id", UUID.class), rs.getObject("account_id", UUID.class),
                rs.getString("reference"), rs.getString("plan"), rs.getBoolean("auto_renew"), rs.getInt("amount_cents"),
                rs.getString("currency"), rs.getString("provider"), rs.getString("provider_ref"),
                Payment.Status.valueOf(rs.getString("status")), rs.getTimestamp("created_at").toInstant(),
                paid == null ? null : paid.toInstant());
    }
}
