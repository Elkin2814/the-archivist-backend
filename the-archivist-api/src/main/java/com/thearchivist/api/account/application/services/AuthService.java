package com.thearchivist.api.account.application.services;

import com.thearchivist.api.account.domain.models.Account;
import com.thearchivist.api.account.domain.models.AccountException;
import com.thearchivist.api.account.domain.models.AccountException.Code;
import com.thearchivist.api.account.domain.models.AccountSession;
import com.thearchivist.api.account.domain.models.TokenPurpose;
import com.thearchivist.api.account.domain.ports.in.AccountViews.IssuedSession;
import com.thearchivist.api.account.domain.ports.in.AccountViews.LoginResult;
import com.thearchivist.api.account.domain.ports.in.AccountViews.Resolved;
import com.thearchivist.api.account.domain.ports.in.AuthUseCase;
import com.thearchivist.api.account.domain.ports.out.AccountRepositoryPort;
import com.thearchivist.api.account.domain.ports.out.MailPort;
import com.thearchivist.api.account.domain.ports.out.OneTimeTokenRepositoryPort;
import com.thearchivist.api.account.domain.ports.out.PasswordHasherPort;
import com.thearchivist.api.account.domain.ports.out.SessionRepositoryPort;
import com.thearchivist.api.account.domain.services.PasswordPolicy;
import org.springframework.stereotype.Service;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Registro, verificación, inicio de sesión, sesiones rotativas y recuperación de contraseña.
 *
 * <p>Decisiones de seguridad:
 * <ul>
 *   <li>Nada revela si un correo tiene cuenta: registro y recuperación responden igual, el aviso llega por correo y
 *       el inicio de sesión gasta el mismo tiempo de hash aunque el correo no exista.</li>
 *   <li>Solo se inicia sesión con el correo verificado (así la recuperación siempre llega a su dueño).</li>
 *   <li>Tras {@code maxFailures} intentos fallidos la cuenta se bloquea {@code lockDuration}.</li>
 *   <li>El token de sesión se rota cada {@code rotateAfter}; si alguien presenta uno ya rotado fuera del margen de
 *       gracia, se cierran todas las sesiones de esa familia (señal de robo).</li>
 * </ul>
 */
@Service
public class AuthService implements AuthUseCase {

    private static final Pattern EMAIL = Pattern.compile("^[^@\\s]{1,64}@[^@\\s]{1,253}\\.[^@\\s.]{2,}$");
    private static final Duration TOUCH_EVERY = Duration.ofMinutes(5);

    private final AccountRepositoryPort accounts;
    private final SessionRepositoryPort sessions;
    private final OneTimeTokenRepositoryPort tokens;
    private final PasswordHasherPort hasher;
    private final MailPort mail;
    private final AccountViewFactory views;
    private final AccountSettings settings;
    private final Clock clock;
    /** Hash de relleno para gastar el mismo tiempo cuando el correo no existe. */
    private final String dummyHash;

    public AuthService(AccountRepositoryPort accounts, SessionRepositoryPort sessions, OneTimeTokenRepositoryPort tokens,
                       PasswordHasherPort hasher, MailPort mail, AccountViewFactory views, AccountSettings settings,
                       Clock clock) {
        this.accounts = accounts;
        this.sessions = sessions;
        this.tokens = tokens;
        this.hasher = hasher;
        this.mail = mail;
        this.views = views;
        this.settings = settings;
        this.clock = clock;
        this.dummyHash = hasher.hash(SecureTokens.generate(16));
    }

    @Override
    public void register(String email, String password, String locale) {
        String normalized = normalizeEmail(email);
        PasswordPolicy.check(password, normalized);
        String lang = "en".equalsIgnoreCase(locale) ? "en" : "es";
        Optional<Account> existing = accounts.findByEmail(normalized);
        if (existing.isEmpty()) {
            String hash = hasher.hash(password);
            UUID id = UUID.randomUUID();
            if (accounts.insert(id, email.trim(), normalized, hash, lang)) {
                accounts.findById(id).ifPresent(this::sendVerification);
                return;
            }
            existing = accounts.findByEmail(normalized);   // otra petición la creó al mismo tiempo
        } else {
            hasher.hash(password);   // mismo costo que crearla: el tiempo de respuesta no delata la cuenta
        }
        existing.ifPresent(account -> {
            if (!account.verified()) {
                sendVerification(account);
            } else {
                AccountMails.Mail m = AccountMails.alreadyRegistered(account.locale(), link("/account/login", null),
                        link("/account/forgot", null));
                mail.send(account.email(), m.subject(), m.body());
            }
        });
    }

    @Override
    public LoginResult login(String email, String password, String userAgent) {
        Instant now = clock.instant();
        String normalized;
        try {
            normalized = normalizeEmail(email);
        } catch (AccountException e) {
            throw invalidCredentials();
        }
        Optional<Account> found = accounts.findByEmail(normalized);
        if (found.isEmpty() || password == null) {
            hasher.matches(password == null ? "" : password, dummyHash);
            throw invalidCredentials();
        }
        Account account = found.get();
        if (account.lockedAt(now)) {
            throw new AccountException(Code.LOCKED, "Demasiados intentos fallidos. Espera unos minutos e inténtalo de nuevo.");
        }
        if (!hasher.matches(password, account.passwordHash())) {
            accounts.recordFailedLogin(account.id(), settings.maxFailures(), now.plus(settings.lockDuration()));
            throw invalidCredentials();
        }
        if (!account.verified()) {
            sendVerification(account);
            throw new AccountException(Code.EMAIL_NOT_VERIFIED,
                    "Confirma tu correo para entrar: te enviamos un enlace nuevo.");
        }
        accounts.recordSuccessfulLogin(account.id(), now);
        if (hasher.needsRehash(account.passwordHash())) {
            accounts.updatePassword(account.id(), hasher.hash(password), now);
        }
        IssuedSession session = issue(account.id(), userAgent, UUID.randomUUID(), now);
        return new LoginResult(views.of(account), session);
    }

    @Override
    public Optional<Resolved> resolve(String token, String userAgent) {
        if (token == null || token.isBlank() || token.length() > 100) return Optional.empty();
        Instant now = clock.instant();
        Optional<AccountSession> found = sessions.findByTokenHash(SecureTokens.sha256(token));
        if (found.isEmpty()) return Optional.empty();
        AccountSession session = found.get();

        if (session.revokedAt() != null) {
            boolean rotated = session.replacedBy() != null;
            if (rotated && session.revokedAt().isAfter(now.minus(settings.reuseGrace()))) {
                // Dos peticiones casi simultáneas con el token viejo: la segunda aún vale, sin volver a rotar.
                return accounts.findById(session.accountId()).map(a -> new Resolved(views.of(a), session.replacedBy(), null));
            }
            if (rotated) sessions.revokeFamily(session.familyId(), now);   // token rotado reutilizado: posible robo
            return Optional.empty();
        }
        if (!session.expiresAt().isAfter(now)) return Optional.empty();
        Optional<Account> account = accounts.findById(session.accountId());
        if (account.isEmpty()) return Optional.empty();

        if (session.createdAt().isBefore(now.minus(settings.rotateAfter()))) {
            String fresh = SecureTokens.generate();
            AccountSession next = newSession(session.accountId(), session.familyId(), userAgent, now);
            sessions.rotate(session.id(), next, SecureTokens.sha256(fresh), now);
            return Optional.of(new Resolved(views.of(account.get()), next.id(), new IssuedSession(fresh, next.expiresAt())));
        }
        if (session.lastUsedAt().isBefore(now.minus(TOUCH_EVERY))) sessions.touch(session.id(), now);
        return Optional.of(new Resolved(views.of(account.get()), session.id(), null));
    }

    @Override
    public void logout(String token) {
        if (token == null || token.isBlank() || token.length() > 100) return;
        sessions.findByTokenHash(SecureTokens.sha256(token)).ifPresent(s -> sessions.revoke(s.id(), clock.instant()));
    }

    @Override
    public LoginResult verifyEmail(String token, String userAgent) {
        Instant now = clock.instant();
        UUID accountId = consume(token, TokenPurpose.VERIFY_EMAIL, now);
        Account account = accounts.findById(accountId).orElseThrow(this::invalidToken);
        if (!account.verified()) accounts.markVerified(accountId, now);
        accounts.recordSuccessfulLogin(accountId, now);
        Account fresh = accounts.findById(accountId).orElse(account);
        return new LoginResult(views.of(fresh), issue(accountId, userAgent, UUID.randomUUID(), now));
    }

    @Override
    public void resendVerification(UUID accountId) {
        accounts.findById(accountId).filter(a -> !a.verified()).ifPresent(this::sendVerification);
    }

    @Override
    public void forgotPassword(String email) {
        String normalized;
        try {
            normalized = normalizeEmail(email);
        } catch (AccountException e) {
            return;   // misma respuesta que con un correo válido
        }
        accounts.findByEmail(normalized).ifPresent(account -> {
            Instant now = clock.instant();
            if (tokens.countSince(account.id(), TokenPurpose.RESET_PASSWORD, now.minus(1, ChronoUnit.HOURS))
                    >= settings.maxMailsPerHour()) return;
            String token = SecureTokens.generate();
            tokens.replace(account.id(), TokenPurpose.RESET_PASSWORD, SecureTokens.sha256(token), now.plus(settings.resetTtl()));
            AccountMails.Mail m = AccountMails.reset(account.locale(), link("/account/reset", token), settings.resetTtl().toMinutes());
            mail.send(account.email(), m.subject(), m.body());
        });
    }

    @Override
    public void resetPassword(String token, String newPassword) {
        Instant now = clock.instant();
        // La contraseña se valida antes de gastar el enlace, para que un error de escritura no obligue a pedir otro.
        PasswordPolicy.check(newPassword, null);
        UUID accountId = consume(token, TokenPurpose.RESET_PASSWORD, now);
        Account account = accounts.findById(accountId).orElseThrow(this::invalidToken);
        PasswordPolicy.check(newPassword, account.email());
        accounts.updatePassword(accountId, hasher.hash(newPassword), now);
        if (!account.verified()) accounts.markVerified(accountId, now);   // recibió el correo: el buzón es suyo
        sessions.revokeAll(accountId, null, now);
        AccountMails.Mail m = AccountMails.passwordChanged(account.locale());
        mail.send(account.email(), m.subject(), m.body());
    }

    // --- piezas ---

    private IssuedSession issue(UUID accountId, String userAgent, UUID familyId, Instant now) {
        String token = SecureTokens.generate();
        AccountSession session = newSession(accountId, familyId, userAgent, now);
        sessions.insert(session, SecureTokens.sha256(token));
        return new IssuedSession(token, session.expiresAt());
    }

    private AccountSession newSession(UUID accountId, UUID familyId, String userAgent, Instant now) {
        String ua = userAgent == null ? null : userAgent.substring(0, Math.min(200, userAgent.length()));
        return new AccountSession(UUID.randomUUID(), accountId, familyId, now, now, now.plus(settings.sessionTtl()),
                null, null, ua);
    }

    private void sendVerification(Account account) {
        Instant now = clock.instant();
        if (tokens.countSince(account.id(), TokenPurpose.VERIFY_EMAIL, now.minus(1, ChronoUnit.HOURS))
                >= settings.maxMailsPerHour()) return;
        String token = SecureTokens.generate();
        tokens.replace(account.id(), TokenPurpose.VERIFY_EMAIL, SecureTokens.sha256(token), now.plus(settings.verifyTtl()));
        AccountMails.Mail m = AccountMails.verify(account.locale(), link("/account/verify", token), settings.verifyTtl().toHours());
        mail.send(account.email(), m.subject(), m.body());
    }

    private UUID consume(String token, TokenPurpose purpose, Instant now) {
        if (token == null || token.isBlank() || token.length() > 100) throw invalidToken();
        return tokens.consume(SecureTokens.sha256(token), purpose, now).orElseThrow(this::invalidToken);
    }

    private String link(String path, String token) {
        String base = settings.baseUrl().replaceAll("/+$", "");
        return token == null ? base + path : base + path + "?token=" + URLEncoder.encode(token, StandardCharsets.UTF_8);
    }

    static String normalizeEmail(String email) {
        String clean = email == null ? "" : email.trim().toLowerCase(Locale.ROOT);
        if (clean.length() > 254 || !EMAIL.matcher(clean).matches()) {
            throw new AccountException(Code.INVALID_INPUT, "Escribe un correo válido.");
        }
        return clean;
    }

    private AccountException invalidCredentials() {
        return new AccountException(Code.INVALID_CREDENTIALS, "Correo o contraseña incorrectos.");
    }

    private AccountException invalidToken() {
        return new AccountException(Code.INVALID_TOKEN, "El enlace no es válido, ya se usó o venció. Pide uno nuevo.");
    }
}
