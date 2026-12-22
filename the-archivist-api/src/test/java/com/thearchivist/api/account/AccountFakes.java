package com.thearchivist.api.account;

import com.thearchivist.api.account.domain.models.Account;
import com.thearchivist.api.account.domain.models.AccountSession;
import com.thearchivist.api.account.domain.models.Payment;
import com.thearchivist.api.account.domain.models.Subscription;
import com.thearchivist.api.account.domain.models.TokenPurpose;
import com.thearchivist.api.account.domain.ports.out.AccountRepositoryPort;
import com.thearchivist.api.account.domain.ports.out.BillingRepositoryPort;
import com.thearchivist.api.account.domain.ports.out.MailPort;
import com.thearchivist.api.account.domain.ports.out.OneTimeTokenRepositoryPort;
import com.thearchivist.api.account.domain.ports.out.SessionRepositoryPort;

import java.nio.ByteBuffer;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/** Dobles en memoria de los puertos de cuentas, para probar los servicios sin base de datos. */
public final class AccountFakes {

    private AccountFakes() {}

    /** Reloj que se puede adelantar. */
    public static final class MutableClock extends Clock {
        private Instant now;

        public MutableClock(Instant start) {
            this.now = start;
        }

        public void advance(Duration d) {
            now = now.plus(d);
        }

        @Override
        public ZoneId getZone() {
            return ZoneId.of("UTC");
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }

    public record Sent(String to, String subject, String body) {}

    public static final class Mailbox implements MailPort {
        public final List<Sent> sent = new ArrayList<>();

        @Override
        public void send(String to, String subject, String body) {
            sent.add(new Sent(to, subject, body));
        }

        /** Token del último enlace enviado con esa ruta ("/account/verify", "/account/reset"). */
        public String lastToken(String path) {
            for (int i = sent.size() - 1; i >= 0; i--) {
                String body = sent.get(i).body();
                int at = body.indexOf(path + "?token=");
                if (at >= 0) {
                    String rest = body.substring(at + path.length() + 7);
                    int end = rest.indexOf('\n');
                    return end < 0 ? rest.trim() : rest.substring(0, end).trim();
                }
            }
            return null;
        }
    }

    /** Cuentas, sesiones y enlaces en memoria. */
    public static final class Store implements AccountRepositoryPort, SessionRepositoryPort, OneTimeTokenRepositoryPort {
        public final Map<UUID, Account> accounts = new HashMap<>();
        final Map<ByteBuffer, AccountSession> sessions = new HashMap<>();
        final Map<ByteBuffer, Object[]> tokens = new HashMap<>();   // {accountId, purpose, expires, used, created}
        final Map<UUID, List<SavedSearch>> searches = new HashMap<>();
        private final Clock clock;

        public Store(Clock clock) {
            this.clock = clock;
        }

        @Override
        public Optional<Account> findById(UUID id) {
            return Optional.ofNullable(accounts.get(id));
        }

        @Override
        public Optional<Account> findByEmail(String normalizedEmail) {
            return accounts.values().stream().filter(a -> a.email().toLowerCase(Locale.ROOT).equals(normalizedEmail)).findFirst();
        }

        @Override
        public boolean insert(UUID id, String email, String normalizedEmail, String passwordHash, String locale) {
            if (findByEmail(normalizedEmail).isPresent()) return false;
            accounts.put(id, new Account(id, email, passwordHash, null, null, null, locale, 0, null, clock.instant()));
            return true;
        }

        private void put(Account a) {
            accounts.put(a.id(), a);
        }

        @Override
        public void markVerified(UUID id, Instant at) {
            Account a = accounts.get(id);
            put(new Account(a.id(), a.email(), a.passwordHash(), a.emailVerifiedAt() == null ? at : a.emailVerifiedAt(),
                    a.displayName(), a.gamertag(), a.locale(), a.failedLogins(), a.lockedUntil(), a.createdAt()));
        }

        @Override
        public void updateProfile(UUID id, String displayName, String gamertag) {
            Account a = accounts.get(id);
            put(new Account(a.id(), a.email(), a.passwordHash(), a.emailVerifiedAt(), displayName, gamertag, a.locale(),
                    a.failedLogins(), a.lockedUntil(), a.createdAt()));
        }

        @Override
        public void updatePassword(UUID id, String passwordHash, Instant at) {
            Account a = accounts.get(id);
            put(new Account(a.id(), a.email(), passwordHash, a.emailVerifiedAt(), a.displayName(), a.gamertag(), a.locale(),
                    0, null, a.createdAt()));
        }

        @Override
        public void recordFailedLogin(UUID id, int maxFailures, Instant lockUntil) {
            Account a = accounts.get(id);
            int n = a.failedLogins() + 1;
            put(new Account(a.id(), a.email(), a.passwordHash(), a.emailVerifiedAt(), a.displayName(), a.gamertag(),
                    a.locale(), n, n >= maxFailures ? lockUntil : a.lockedUntil(), a.createdAt()));
        }

        @Override
        public void recordSuccessfulLogin(UUID id, Instant at) {
            Account a = accounts.get(id);
            put(new Account(a.id(), a.email(), a.passwordHash(), a.emailVerifiedAt(), a.displayName(), a.gamertag(),
                    a.locale(), 0, null, a.createdAt()));
        }

        @Override
        public void delete(UUID id) {
            accounts.remove(id);
            sessions.values().removeIf(s -> s.accountId().equals(id));
        }

        @Override
        public List<SavedSearch> searches(UUID accountId, int limit) {
            return searches.getOrDefault(accountId, List.of()).stream().limit(limit).toList();
        }

        @Override
        public void saveSearch(UUID accountId, String gamertag, int keep) {
            List<SavedSearch> list = new ArrayList<>(searches.getOrDefault(accountId, List.of()));
            list.removeIf(s -> s.gamertag().equalsIgnoreCase(gamertag));
            list.add(0, new SavedSearch(gamertag, clock.instant()));
            searches.put(accountId, list.subList(0, Math.min(keep, list.size())));
        }

        @Override
        public void clearSearches(UUID accountId) {
            searches.remove(accountId);
        }

        @Override
        public void insert(AccountSession session, byte[] tokenHash) {
            sessions.put(ByteBuffer.wrap(tokenHash), session);
        }

        @Override
        public Optional<AccountSession> findByTokenHash(byte[] tokenHash) {
            return Optional.ofNullable(sessions.get(ByteBuffer.wrap(tokenHash)));
        }

        @Override
        public void rotate(UUID oldId, AccountSession next, byte[] newTokenHash, Instant at) {
            insert(next, newTokenHash);
            replace(oldId, s -> new AccountSession(s.id(), s.accountId(), s.familyId(), s.createdAt(), s.lastUsedAt(),
                    s.expiresAt(), at, next.id(), s.userAgent()));
        }

        @Override
        public void touch(UUID id, Instant at) {
            replace(id, s -> new AccountSession(s.id(), s.accountId(), s.familyId(), s.createdAt(), at, s.expiresAt(),
                    s.revokedAt(), s.replacedBy(), s.userAgent()));
        }

        @Override
        public void revoke(UUID id, Instant at) {
            replace(id, s -> s.revokedAt() != null ? s : new AccountSession(s.id(), s.accountId(), s.familyId(),
                    s.createdAt(), s.lastUsedAt(), s.expiresAt(), at, s.replacedBy(), s.userAgent()));
        }

        @Override
        public void revokeFamily(UUID familyId, Instant at) {
            sessions.replaceAll((k, s) -> s.familyId().equals(familyId)
                    ? new AccountSession(s.id(), s.accountId(), s.familyId(), s.createdAt(), s.lastUsedAt(), s.expiresAt(),
                    s.revokedAt() == null ? at : s.revokedAt(), null, s.userAgent())
                    : s);
        }

        @Override
        public void revokeAll(UUID accountId, UUID keep, Instant at) {
            sessions.replaceAll((k, s) -> s.accountId().equals(accountId) && s.revokedAt() == null && !s.id().equals(keep)
                    ? new AccountSession(s.id(), s.accountId(), s.familyId(), s.createdAt(), s.lastUsedAt(), s.expiresAt(),
                    at, s.replacedBy(), s.userAgent())
                    : s);
        }

        @Override
        public List<AccountSession> active(UUID accountId, Instant now) {
            return sessions.values().stream().filter(s -> s.accountId().equals(accountId) && s.activeAt(now)).toList();
        }

        @Override
        public int purgeExpired(Instant before) {
            return 0;
        }

        private void replace(UUID id, java.util.function.UnaryOperator<AccountSession> change) {
            sessions.replaceAll((k, s) -> s.id().equals(id) ? change.apply(s) : s);
        }

        @Override
        public void replace(UUID accountId, TokenPurpose purpose, byte[] tokenHash, Instant expiresAt) {
            tokens.values().forEach(t -> {
                if (t[0].equals(accountId) && t[1] == purpose && t[3] == null) t[3] = clock.instant();
            });
            tokens.put(ByteBuffer.wrap(tokenHash), new Object[]{accountId, purpose, expiresAt, null, clock.instant()});
        }

        @Override
        public Optional<UUID> consume(byte[] tokenHash, TokenPurpose purpose, Instant now) {
            Object[] t = tokens.get(ByteBuffer.wrap(tokenHash));
            if (t == null || t[1] != purpose || t[3] != null || !((Instant) t[2]).isAfter(now)) return Optional.empty();
            t[3] = now;
            return Optional.of((UUID) t[0]);
        }

        @Override
        public int countSince(UUID accountId, TokenPurpose purpose, Instant since) {
            return (int) tokens.values().stream()
                    .filter(t -> t[0].equals(accountId) && t[1] == purpose && !((Instant) t[4]).isBefore(since))
                    .count();
        }
    }

    /** Pagos y suscripciones en memoria, con la misma regla de "pagar solo una vez" que el SQL. */
    public static final class Billing implements BillingRepositoryPort {
        public final Map<String, Payment> payments = new HashMap<>();
        public final Map<UUID, Subscription> subscriptions = new HashMap<>();

        @Override
        public Optional<Subscription> subscription(UUID accountId) {
            return Optional.ofNullable(subscriptions.get(accountId));
        }

        @Override
        public void insertPayment(Payment payment) {
            payments.put(payment.reference(), payment);
        }

        @Override
        public Optional<Payment> paymentByReference(String reference) {
            return Optional.ofNullable(payments.get(reference));
        }

        @Override
        public List<Payment> payments(UUID accountId, int limit) {
            return payments.values().stream().filter(p -> accountId.equals(p.accountId())).limit(limit).toList();
        }

        @Override
        public boolean settle(String reference, String providerRef, Instant paidAt, int days, String provider) {
            Payment p = payments.get(reference);
            if (p == null || p.status() != Payment.Status.PENDING) return false;
            payments.put(reference, new Payment(p.id(), p.accountId(), p.reference(), p.plan(), p.autoRenew(),
                    p.amountCents(), p.currency(), p.provider(), providerRef, Payment.Status.PAID, p.createdAt(), paidAt));
            Subscription old = subscriptions.get(p.accountId());
            Instant from = old == null || old.currentPeriodEnd().isBefore(paidAt) ? paidAt : old.currentPeriodEnd();
            subscriptions.put(p.accountId(), new Subscription(p.accountId(), p.plan(), p.autoRenew(),
                    from.plus(Duration.ofDays(days)), provider, providerRef));
            return true;
        }

        @Override
        public void markPayment(String reference, Payment.Status status) {
            Payment p = payments.get(reference);
            payments.put(reference, new Payment(p.id(), p.accountId(), p.reference(), p.plan(), p.autoRenew(),
                    p.amountCents(), p.currency(), p.provider(), p.providerRef(), status, p.createdAt(), p.paidAt()));
        }

        @Override
        public void setAutoRenew(UUID accountId, boolean autoRenew, Instant at) {
            Subscription s = subscriptions.get(accountId);
            if (s != null) subscriptions.put(accountId, new Subscription(accountId, s.plan(), autoRenew,
                    s.currentPeriodEnd(), s.provider(), s.providerRef()));
        }
    }
}
