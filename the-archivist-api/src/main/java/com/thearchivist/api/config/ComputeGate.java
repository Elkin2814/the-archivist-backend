package com.thearchivist.api.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

/**
 * Turno para los cálculos pesados (los que recorren la base entera). Solo unos pocos corren a la vez; el resto espera un
 * momento y, si no le toca, recibe un "ocupado" en vez de quedarse con una conexión. Sin esto, pedir muchas combinaciones
 * de filtros distintas agotaba las conexiones y dejaba sin respuesta a toda la web, incluso a lo que ya estaba en caché.
 */
@Component
public class ComputeGate {

    /** No alcanzó el turno: se responde 503 con Retry-After. */
    public static class BusyException extends RuntimeException {
        public BusyException() {
            super("Hay demasiados cálculos en curso");
        }
    }

    private final Semaphore turns;
    private final int size;
    private final Duration patience;

    @org.springframework.beans.factory.annotation.Autowired
    public ComputeGate(@Value("${archivist.stats.max-concurrent:3}") int permits,
                       @Value("${archivist.stats.max-wait-seconds:8}") int patienceSeconds) {
        this(permits, Duration.ofSeconds(patienceSeconds));
    }

    ComputeGate(int permits, Duration patience) {
        this.size = Math.max(1, permits);
        this.turns = new Semaphore(size, true);
        this.patience = patience;
    }

    /** No hay ningún cálculo en curso: buen momento para trabajo de fondo. */
    public boolean idle() {
        return turns.availablePermits() == size;
    }

    public <T> Supplier<T> guard(Supplier<T> work) {
        return () -> {
            try {
                if (!turns.tryAcquire(patience.toMillis(), TimeUnit.MILLISECONDS)) throw new BusyException();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new BusyException();
            }
            try {
                return work.get();
            } finally {
                turns.release();
            }
        };
    }
}
