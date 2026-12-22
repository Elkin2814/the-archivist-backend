package com.thearchivist.api.account.domain.ports.out;

import com.thearchivist.api.account.domain.models.AccountSession;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Sesiones. Solo se guarda el SHA-256 del token, nunca el token. */
public interface SessionRepositoryPort {

    void insert(AccountSession session, byte[] tokenHash);

    Optional<AccountSession> findByTokenHash(byte[] tokenHash);

    /** Revoca {@code oldId} marcando a {@code newSession} como su reemplazo y crea la nueva, en una transacción. */
    void rotate(UUID oldId, AccountSession newSession, byte[] newTokenHash, Instant at);

    void touch(UUID id, Instant at);

    void revoke(UUID id, Instant at);

    void revokeFamily(UUID familyId, Instant at);

    /** Revoca todas las sesiones de la cuenta salvo {@code keep} (puede ser null). */
    void revokeAll(UUID accountId, UUID keep, Instant at);

    List<AccountSession> active(UUID accountId, Instant now);

    int purgeExpired(Instant before);
}
