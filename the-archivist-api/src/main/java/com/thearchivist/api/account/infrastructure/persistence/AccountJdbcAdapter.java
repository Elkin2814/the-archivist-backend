package com.thearchivist.api.account.infrastructure.persistence;

import com.thearchivist.api.account.domain.models.Account;
import com.thearchivist.api.account.domain.models.AccountSession;
import com.thearchivist.api.account.domain.models.TokenPurpose;
import com.thearchivist.api.account.domain.ports.out.AccountRepositoryPort;
import com.thearchivist.api.account.domain.ports.out.OneTimeTokenRepositoryPort;
import com.thearchivist.api.account.domain.ports.out.SessionRepositoryPort;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;

/** Cuentas, sesiones, enlaces de un solo uso y búsquedas guardadas, con SQL directo. */
@Component
public class AccountJdbcAdapter implements AccountRepositoryPort, SessionRepositoryPort, OneTimeTokenRepositoryPort {

    private static final String ACCOUNT_COLUMNS = """
            id, email, password_hash, email_verified_at, display_name, gamertag, locale, failed_logins, locked_until,
            created_at""";

    private final JdbcClient jdbc;

    public AccountJdbcAdapter(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    // ------------------------------------------------------------------ cuentas

    @Override
    @Transactional(readOnly = true)
    public Optional<Account> findById(UUID id) {
        return jdbc.sql("SELECT " + ACCOUNT_COLUMNS + " FROM the_archivist.accounts WHERE id = :id")
                .param("id", id).query(AccountJdbcAdapter::account).optional();
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<Account> findByEmail(String normalizedEmail) {
        return jdbc.sql("SELECT " + ACCOUNT_COLUMNS + " FROM the_archivist.accounts WHERE email_normalized = :email")
                .param("email", normalizedEmail).query(AccountJdbcAdapter::account).optional();
    }

    @Override
    @Transactional
    public boolean insert(UUID id, String email, String normalizedEmail, String passwordHash, String locale) {
        return jdbc.sql("""
                        INSERT INTO the_archivist.accounts (id, email, email_normalized, password_hash, locale)
                        VALUES (:id, :email, :normalized, :hash, :locale)
                        ON CONFLICT (email_normalized) DO NOTHING
                        """)
                .param("id", id).param("email", email).param("normalized", normalizedEmail)
                .param("hash", passwordHash).param("locale", locale)
                .update() == 1;
    }

    @Override
    @Transactional
    public void markVerified(UUID id, Instant at) {
        jdbc.sql("UPDATE the_archivist.accounts SET email_verified_at = COALESCE(email_verified_at, :at), updated_at = :at WHERE id = :id")
                .param("id", id).param("at", ts(at)).update();
    }

    @Override
    @Transactional
    public void updateProfile(UUID id, String displayName, String gamertag) {
        jdbc.sql("UPDATE the_archivist.accounts SET display_name = :name, gamertag = :tag, updated_at = now() WHERE id = :id")
                .param("id", id).param("name", displayName, Types.VARCHAR).param("tag", gamertag, Types.VARCHAR).update();
    }

    @Override
    @Transactional
    public void updatePassword(UUID id, String passwordHash, Instant at) {
        jdbc.sql("""
                        UPDATE the_archivist.accounts
                        SET password_hash = :hash, password_changed_at = :at, failed_logins = 0, locked_until = NULL,
                            updated_at = :at
                        WHERE id = :id
                        """)
                .param("id", id).param("hash", passwordHash).param("at", ts(at)).update();
    }

    @Override
    @Transactional
    public void recordFailedLogin(UUID id, int maxFailures, Instant lockUntil) {
        jdbc.sql("""
                        UPDATE the_archivist.accounts
                        SET failed_logins = failed_logins + 1,
                            locked_until = CASE WHEN failed_logins + 1 >= :max THEN :lock ELSE locked_until END,
                            updated_at = now()
                        WHERE id = :id
                        """)
                .param("id", id).param("max", maxFailures).param("lock", ts(lockUntil)).update();
    }

    @Override
    @Transactional
    public void recordSuccessfulLogin(UUID id, Instant at) {
        jdbc.sql("UPDATE the_archivist.accounts SET failed_logins = 0, locked_until = NULL, last_login_at = :at WHERE id = :id")
                .param("id", id).param("at", ts(at)).update();
    }

    @Override
    @Transactional
    public void delete(UUID id) {
        jdbc.sql("DELETE FROM the_archivist.accounts WHERE id = :id").param("id", id).update();
    }

    @Override
    @Transactional(readOnly = true)
    public List<SavedSearch> searches(UUID accountId, int limit) {
        return jdbc.sql("""
                        SELECT gamertag, searched_at FROM the_archivist.account_searches
                        WHERE account_id = :id ORDER BY searched_at DESC LIMIT :limit
                        """)
                .param("id", accountId).param("limit", limit)
                .query((rs, i) -> new SavedSearch(rs.getString("gamertag"), rs.getTimestamp("searched_at").toInstant()))
                .list();
    }

    @Override
    @Transactional
    public void saveSearch(UUID accountId, String gamertag, int keep) {
        jdbc.sql("""
                        INSERT INTO the_archivist.account_searches (account_id, gamertag_key, gamertag, searched_at)
                        VALUES (:id, :key, :tag, now())
                        ON CONFLICT (account_id, gamertag_key) DO UPDATE SET gamertag = EXCLUDED.gamertag, searched_at = now()
                        """)
                .param("id", accountId).param("key", gamertag.toLowerCase(Locale.ROOT)).param("tag", gamertag).update();
        jdbc.sql("""
                        DELETE FROM the_archivist.account_searches
                        WHERE account_id = :id AND gamertag_key NOT IN (
                            SELECT gamertag_key FROM the_archivist.account_searches
                            WHERE account_id = :id ORDER BY searched_at DESC LIMIT :keep)
                        """)
                .param("id", accountId).param("keep", keep).update();
    }

    @Override
    @Transactional
    public void clearSearches(UUID accountId) {
        jdbc.sql("DELETE FROM the_archivist.account_searches WHERE account_id = :id").param("id", accountId).update();
    }

    // ------------------------------------------------------------------ sesiones

    @Override
    @Transactional
    public void insert(AccountSession s, byte[] tokenHash) {
        jdbc.sql("""
                        INSERT INTO the_archivist.account_sessions
                            (id, account_id, family_id, token_hash, created_at, last_used_at, expires_at, user_agent)
                        VALUES (:id, :account, :family, :hash, :created, :used, :expires, :ua)
                        """)
                .param("id", s.id()).param("account", s.accountId()).param("family", s.familyId())
                .param("hash", tokenHash).param("created", ts(s.createdAt())).param("used", ts(s.lastUsedAt()))
                .param("expires", ts(s.expiresAt())).param("ua", s.userAgent(), Types.VARCHAR)
                .update();
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<AccountSession> findByTokenHash(byte[] tokenHash) {
        return jdbc.sql("""
                        SELECT id, account_id, family_id, created_at, last_used_at, expires_at, revoked_at, replaced_by, user_agent
                        FROM the_archivist.account_sessions WHERE token_hash = :hash
                        """)
                .param("hash", tokenHash).query(AccountJdbcAdapter::session).optional();
    }

    @Override
    @Transactional
    public void rotate(UUID oldId, AccountSession next, byte[] newTokenHash, Instant at) {
        insert(next, newTokenHash);
        jdbc.sql("UPDATE the_archivist.account_sessions SET revoked_at = :at, replaced_by = :next WHERE id = :id AND revoked_at IS NULL")
                .param("id", oldId).param("next", next.id()).param("at", ts(at)).update();
    }

    @Override
    @Transactional
    public void touch(UUID id, Instant at) {
        jdbc.sql("UPDATE the_archivist.account_sessions SET last_used_at = :at WHERE id = :id")
                .param("id", id).param("at", ts(at)).update();
    }

    @Override
    @Transactional
    public void revoke(UUID id, Instant at) {
        jdbc.sql("UPDATE the_archivist.account_sessions SET revoked_at = :at WHERE id = :id AND revoked_at IS NULL")
                .param("id", id).param("at", ts(at)).update();
    }

    @Override
    @Transactional
    public void revokeFamily(UUID familyId, Instant at) {
        jdbc.sql("UPDATE the_archivist.account_sessions SET revoked_at = COALESCE(revoked_at, :at), replaced_by = NULL WHERE family_id = :family")
                .param("family", familyId).param("at", ts(at)).update();
    }

    @Override
    @Transactional
    public void revokeAll(UUID accountId, UUID keep, Instant at) {
        jdbc.sql("""
                        UPDATE the_archivist.account_sessions SET revoked_at = :at
                        WHERE account_id = :account AND revoked_at IS NULL AND (CAST(:keep AS uuid) IS NULL OR id <> :keep)
                        """)
                .param("account", accountId).param("keep", keep, Types.OTHER).param("at", ts(at)).update();
    }

    @Override
    @Transactional(readOnly = true)
    public List<AccountSession> active(UUID accountId, Instant now) {
        return jdbc.sql("""
                        SELECT id, account_id, family_id, created_at, last_used_at, expires_at, revoked_at, replaced_by, user_agent
                        FROM the_archivist.account_sessions
                        WHERE account_id = :account AND revoked_at IS NULL AND expires_at > :now
                        """)
                .param("account", accountId).param("now", ts(now)).query(AccountJdbcAdapter::session).list();
    }

    @Override
    @Transactional
    public int purgeExpired(Instant before) {
        int sessions = jdbc.sql("DELETE FROM the_archivist.account_sessions WHERE expires_at < :before OR revoked_at < :before")
                .param("before", ts(before)).update();
        int links = jdbc.sql("DELETE FROM the_archivist.account_tokens WHERE expires_at < :before")
                .param("before", ts(before)).update();
        return sessions + links;
    }

    // ------------------------------------------------------------------ enlaces de un solo uso

    @Override
    @Transactional
    public void replace(UUID accountId, TokenPurpose purpose, byte[] tokenHash, Instant expiresAt) {
        jdbc.sql("UPDATE the_archivist.account_tokens SET used_at = now() WHERE account_id = :account AND purpose = :purpose AND used_at IS NULL")
                .param("account", accountId).param("purpose", purpose.name()).update();
        jdbc.sql("""
                        INSERT INTO the_archivist.account_tokens (token_hash, account_id, purpose, expires_at)
                        VALUES (:hash, :account, :purpose, :expires)
                        """)
                .param("hash", tokenHash).param("account", accountId).param("purpose", purpose.name())
                .param("expires", ts(expiresAt)).update();
    }

    @Override
    @Transactional
    public Optional<UUID> consume(byte[] tokenHash, TokenPurpose purpose, Instant now) {
        return jdbc.sql("""
                        UPDATE the_archivist.account_tokens SET used_at = :now
                        WHERE token_hash = :hash AND purpose = :purpose AND used_at IS NULL AND expires_at > :now
                        RETURNING account_id
                        """)
                .param("hash", tokenHash).param("purpose", purpose.name()).param("now", ts(now))
                .query((rs, i) -> rs.getObject("account_id", UUID.class)).optional();
    }

    @Override
    @Transactional(readOnly = true)
    public int countSince(UUID accountId, TokenPurpose purpose, Instant since) {
        return jdbc.sql("SELECT count(*) FROM the_archivist.account_tokens WHERE account_id = :account AND purpose = :purpose AND created_at >= :since")
                .param("account", accountId).param("purpose", purpose.name()).param("since", ts(since))
                .query(Integer.class).single();
    }

    // ------------------------------------------------------------------ mapeo

    private static Account account(ResultSet rs, int i) throws SQLException {
        return new Account(rs.getObject("id", UUID.class), rs.getString("email"), rs.getString("password_hash"),
                instant(rs.getTimestamp("email_verified_at")), rs.getString("display_name"), rs.getString("gamertag"),
                rs.getString("locale"), rs.getInt("failed_logins"), instant(rs.getTimestamp("locked_until")),
                instant(rs.getTimestamp("created_at")));
    }

    private static AccountSession session(ResultSet rs, int i) throws SQLException {
        return new AccountSession(rs.getObject("id", UUID.class), rs.getObject("account_id", UUID.class),
                rs.getObject("family_id", UUID.class), instant(rs.getTimestamp("created_at")),
                instant(rs.getTimestamp("last_used_at")), instant(rs.getTimestamp("expires_at")),
                instant(rs.getTimestamp("revoked_at")), rs.getObject("replaced_by", UUID.class), rs.getString("user_agent"));
    }

    private static Timestamp ts(Instant at) {
        return at == null ? null : Timestamp.from(at);
    }

    private static Instant instant(Timestamp ts) {
        return ts == null ? null : ts.toInstant();
    }
}
