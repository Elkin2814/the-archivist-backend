package com.thearchivist.api.account.application.services;

import com.thearchivist.api.account.domain.models.Account;
import com.thearchivist.api.account.domain.models.AccountException;
import com.thearchivist.api.account.domain.models.AccountException.Code;
import com.thearchivist.api.account.domain.ports.in.AccountUseCase;
import com.thearchivist.api.account.domain.ports.in.AccountViews.AccountView;
import com.thearchivist.api.account.domain.ports.in.AccountViews.SearchView;
import com.thearchivist.api.account.domain.ports.in.AccountViews.SessionView;
import com.thearchivist.api.account.domain.ports.out.AccountRepositoryPort;
import com.thearchivist.api.account.domain.ports.out.MailPort;
import com.thearchivist.api.account.domain.ports.out.PasswordHasherPort;
import com.thearchivist.api.account.domain.ports.out.SessionRepositoryPort;
import com.thearchivist.api.account.domain.services.PasswordPolicy;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;

/** Perfil, contraseña, sesiones y búsquedas de una cuenta con sesión iniciada. */
@Service
public class AccountService implements AccountUseCase {

    /** Mismas reglas que el resto de la API: letras, números y espacios, 1 a 16 caracteres. */
    private static final Pattern GAMERTAG = Pattern.compile("^[\\p{L}\\p{N} ]{1,16}$");
    private static final int KEEP_SEARCHES = 15;

    private final AccountRepositoryPort accounts;
    private final SessionRepositoryPort sessions;
    private final PasswordHasherPort hasher;
    private final MailPort mail;
    private final AccountViewFactory views;
    private final Clock clock;

    public AccountService(AccountRepositoryPort accounts, SessionRepositoryPort sessions, PasswordHasherPort hasher,
                          MailPort mail, AccountViewFactory views, Clock clock) {
        this.accounts = accounts;
        this.sessions = sessions;
        this.hasher = hasher;
        this.mail = mail;
        this.views = views;
        this.clock = clock;
    }

    @Override
    public AccountView profile(UUID accountId) {
        return views.of(require(accountId));
    }

    @Override
    public AccountView update(UUID accountId, String displayName, String gamertag) {
        require(accountId);
        String name = displayName == null ? null : displayName.replaceAll("\\p{Cntrl}", "").trim();
        if (name != null && name.isEmpty()) name = null;
        if (name != null && name.length() > 40) {
            throw new AccountException(Code.INVALID_INPUT, "El nombre puede tener hasta 40 caracteres.");
        }
        String tag = gamertag == null ? null : gamertag.trim().replaceAll("\\s+", " ");
        if (tag != null && tag.isEmpty()) tag = null;
        if (tag != null && !GAMERTAG.matcher(tag).matches()) {
            throw new AccountException(Code.INVALID_INPUT, "El gamertag solo puede tener letras, números y espacios (máximo 16).");
        }
        accounts.updateProfile(accountId, name, tag);
        return views.of(require(accountId));
    }

    @Override
    public void changePassword(UUID accountId, UUID currentSessionId, String currentPassword, String newPassword) {
        Account account = require(accountId);
        if (currentPassword == null || !hasher.matches(currentPassword, account.passwordHash())) {
            throw new AccountException(Code.INVALID_CREDENTIALS, "La contraseña actual no es correcta.");
        }
        PasswordPolicy.check(newPassword, account.email());
        Instant now = clock.instant();
        accounts.updatePassword(accountId, hasher.hash(newPassword), now);
        sessions.revokeAll(accountId, currentSessionId, now);
        AccountMails.Mail m = AccountMails.passwordChanged(account.locale());
        mail.send(account.email(), m.subject(), m.body());
    }

    @Override
    public void delete(UUID accountId, String password) {
        Account account = require(accountId);
        if (password == null || !hasher.matches(password, account.passwordHash())) {
            throw new AccountException(Code.INVALID_CREDENTIALS, "La contraseña no es correcta.");
        }
        accounts.delete(accountId);
    }

    @Override
    public List<SessionView> sessions(UUID accountId, UUID currentSessionId) {
        return sessions.active(accountId, clock.instant()).stream()
                .sorted(Comparator.comparing(com.thearchivist.api.account.domain.models.AccountSession::lastUsedAt).reversed())
                .map(s -> new SessionView(s.id(), s.createdAt(), s.lastUsedAt(), device(s.userAgent()),
                        s.id().equals(currentSessionId)))
                .toList();
    }

    @Override
    public void revokeOtherSessions(UUID accountId, UUID currentSessionId) {
        sessions.revokeAll(accountId, currentSessionId, clock.instant());
    }

    @Override
    public List<SearchView> searches(UUID accountId) {
        return accounts.searches(accountId, KEEP_SEARCHES).stream()
                .map(s -> new SearchView(s.gamertag(), s.searchedAt()))
                .toList();
    }

    @Override
    public void saveSearch(UUID accountId, String gamertag) {
        String tag = gamertag == null ? "" : gamertag.trim().replaceAll("\\s+", " ");
        if (!GAMERTAG.matcher(tag).matches()) {
            throw new AccountException(Code.INVALID_INPUT, "Gamertag inválido.");
        }
        accounts.saveSearch(accountId, tag, KEEP_SEARCHES);
    }

    @Override
    public void clearSearches(UUID accountId) {
        accounts.clearSearches(accountId);
    }

    private Account require(UUID accountId) {
        return accounts.findById(accountId)
                .orElseThrow(() -> new AccountException(Code.UNAUTHENTICATED, "Inicia sesión de nuevo."));
    }

    /** "Chrome · Windows" a partir del User-Agent, solo para reconocer la sesión (no se guarda nada más). */
    static String device(String userAgent) {
        if (userAgent == null || userAgent.isBlank()) return null;
        String ua = userAgent;
        String browser = ua.contains("Edg/") ? "Edge" : ua.contains("OPR/") ? "Opera" : ua.contains("Firefox/") ? "Firefox"
                : ua.contains("Chrome/") ? "Chrome" : ua.contains("Safari/") ? "Safari" : null;
        String os = ua.contains("Windows") ? "Windows" : ua.contains("Android") ? "Android"
                : ua.contains("iPhone") || ua.contains("iPad") ? "iOS" : ua.contains("Mac OS") ? "macOS"
                : ua.contains("Linux") ? "Linux" : null;
        if (browser == null && os == null) return null;
        if (browser == null) return os;
        return os == null ? browser : browser + " · " + os;
    }
}
