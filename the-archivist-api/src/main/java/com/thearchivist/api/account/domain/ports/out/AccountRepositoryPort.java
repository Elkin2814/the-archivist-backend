package com.thearchivist.api.account.domain.ports.out;

import com.thearchivist.api.account.domain.models.Account;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Cuentas y búsquedas guardadas. El correo se busca ya normalizado (minúsculas, sin espacios). */
public interface AccountRepositoryPort {

    Optional<Account> findById(UUID id);

    Optional<Account> findByEmail(String normalizedEmail);

    /** Crea la cuenta; devuelve false si el correo ya existe (sin lanzar error). */
    boolean insert(UUID id, String email, String normalizedEmail, String passwordHash, String locale);

    void markVerified(UUID id, Instant at);

    void updateProfile(UUID id, String displayName, String gamertag);

    void updatePassword(UUID id, String passwordHash, Instant at);

    /** Suma un intento fallido y, si llega a {@code maxFailures}, bloquea hasta {@code lockUntil}. */
    void recordFailedLogin(UUID id, int maxFailures, Instant lockUntil);

    void recordSuccessfulLogin(UUID id, Instant at);

    void delete(UUID id);

    record SavedSearch(String gamertag, Instant searchedAt) {}

    List<SavedSearch> searches(UUID accountId, int limit);

    /** Guarda (o mueve al principio) una búsqueda y deja solo las {@code keep} más recientes. */
    void saveSearch(UUID accountId, String gamertag, int keep);

    void clearSearches(UUID accountId);
}
