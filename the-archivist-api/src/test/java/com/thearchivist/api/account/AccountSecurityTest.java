package com.thearchivist.api.account;

import com.thearchivist.api.account.domain.models.AccountException;
import com.thearchivist.api.account.infrastructure.security.Pbkdf2PasswordHasher;
import com.thearchivist.api.account.infrastructure.security.RateLimiter;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AccountSecurityTest {

    @Test
    void pbkdf2VerificaYDetectaCostoViejo() {
        Pbkdf2PasswordHasher weak = new Pbkdf2PasswordHasher(1000);
        String hash = weak.hash("una clave larga ñandú");
        assertTrue(hash.startsWith("pbkdf2_sha256$1000$"));
        assertTrue(weak.matches("una clave larga ñandú", hash));
        assertFalse(weak.matches("una clave larga nandu", hash));
        assertFalse(weak.matches("x", "basura"));
        assertFalse(weak.needsRehash(hash));
        assertTrue(new Pbkdf2PasswordHasher(2000).needsRehash(hash));
        assertFalse(hash.equals(weak.hash("una clave larga ñandú")), "cada hash lleva su propia sal");
    }

    @Test
    void elLimiteCortaYSeReiniciaConLaVentana() {
        AccountFakes.MutableClock clock = new AccountFakes.MutableClock(Instant.parse("2026-11-22T12:00:00Z"));
        RateLimiter limiter = new RateLimiter(clock);
        for (int i = 0; i < 3; i++) limiter.check("login:1.2.3.4", 3, Duration.ofMinutes(15));
        assertEquals(AccountException.Code.RATE_LIMITED,
                assertThrows(AccountException.class, () -> limiter.check("login:1.2.3.4", 3, Duration.ofMinutes(15))).code());
        limiter.check("login:5.6.7.8", 3, Duration.ofMinutes(15));   // otra clave no se ve afectada
        clock.advance(Duration.ofMinutes(16));
        limiter.check("login:1.2.3.4", 3, Duration.ofMinutes(15));
    }
}
