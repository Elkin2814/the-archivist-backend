package com.thearchivist.api.account.domain.models;

import java.time.Instant;
import java.util.UUID;

/** Cuenta de usuario. {@code passwordHash} nunca sale del backend. */
public record Account(UUID id, String email, String passwordHash, Instant emailVerifiedAt, String displayName,
                      String gamertag, String locale, int failedLogins, Instant lockedUntil, Instant createdAt) {

    public boolean verified() {
        return emailVerifiedAt != null;
    }

    public boolean lockedAt(Instant now) {
        return lockedUntil != null && lockedUntil.isAfter(now);
    }
}
