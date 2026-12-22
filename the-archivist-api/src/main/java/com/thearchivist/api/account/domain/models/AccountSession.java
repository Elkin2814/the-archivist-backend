package com.thearchivist.api.account.domain.models;

import java.time.Instant;
import java.util.UUID;

/**
 * Sesión abierta (un navegador). Las sesiones que nacen de rotar otra comparten {@code familyId}: si alguien usa un
 * token ya rotado (señal de robo), se cierra toda la familia.
 */
public record AccountSession(UUID id, UUID accountId, UUID familyId, Instant createdAt, Instant lastUsedAt,
                             Instant expiresAt, Instant revokedAt, UUID replacedBy, String userAgent) {

    public boolean activeAt(Instant now) {
        return revokedAt == null && expiresAt.isAfter(now);
    }
}
