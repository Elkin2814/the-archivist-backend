package com.thearchivist.api.account.infrastructure.security;

import com.thearchivist.api.account.domain.models.AccountException;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Límite de intentos en memoria por clave (IP + acción, correo + acción) con ventana fija. Frena fuerza bruta y abuso
 * del envío de correos. Con varias instancias del backend cada una lleva su cuenta: para eso habría que moverlo a
 * Redis o a la base, pero una instancia es lo esperado en el MVP.
 */
@Component
public class RateLimiter {

    private record Window(long startMillis, int count) {}

    private static final int MAX_KEYS = 50_000;

    private final ConcurrentHashMap<String, Window> windows = new ConcurrentHashMap<>();
    private final Clock clock;

    public RateLimiter(Clock clock) {
        this.clock = clock;
    }

    /** Cuenta un intento; lanza RATE_LIMITED si la clave pasó {@code limit} en la ventana {@code per}. */
    public void check(String key, int limit, Duration per) {
        long now = clock.millis();
        if (windows.size() > MAX_KEYS) windows.entrySet().removeIf(e -> now - e.getValue().startMillis() > 3_600_000L * 24);
        Window w = windows.compute(key, (k, old) ->
                old == null || now - old.startMillis() >= per.toMillis() ? new Window(now, 1) : new Window(old.startMillis(), old.count() + 1));
        if (w.count() > limit) {
            throw new AccountException(AccountException.Code.RATE_LIMITED,
                    "Demasiados intentos. Espera unos minutos antes de volver a intentarlo.");
        }
    }
}
