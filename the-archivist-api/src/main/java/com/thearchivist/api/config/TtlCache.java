package com.thearchivist.api.config;

import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

/**
 * Caché en memoria con vencimiento, sin dependencias externas.
 * <ul>
 *   <li><b>Vencimiento:</b> un valor vive {@code ttl} desde que se calculó; pasado ese tiempo, la siguiente consulta
 *       lo recalcula.</li>
 *   <li><b>Una sola carga por clave:</b> si varias peticiones piden lo mismo a la vez (por ejemplo, al abrir un líder
 *       desde dos pestañas), solo una llega a la base de datos y las demás esperan su resultado.</li>
 *   <li><b>Errores no se guardan:</b> si el cálculo falla, la siguiente petición lo vuelve a intentar.</li>
 *   <li><b>Refresco anticipado:</b> {@link #refreshHot} recalcula los valores que se consultaron hace poco y están por
 *       vencer, para que quien está mirando estadísticas nunca espere un cálculo largo.</li>
 *   <li><b>Tamaño acotado:</b> al pasar {@code maxEntries} se descartan los vencidos y, si no alcanza, todo.</li>
 * </ul>
 */
public final class TtlCache<K, V> {

    private static final class Entry<V> {
        final CompletableFuture<V> future = new CompletableFuture<>();
        final Supplier<V> loader;
        final long createdNanos;
        volatile long lastAccessNanos;

        Entry(Supplier<V> loader, long now) {
            this.loader = loader;
            this.createdNanos = now;
            this.lastAccessNanos = now;
        }
    }

    private final ConcurrentHashMap<K, Entry<V>> map = new ConcurrentHashMap<>();
    private final long ttlNanos;
    private final int maxEntries;
    private final LongSupplier clock;

    public TtlCache(Duration ttl, int maxEntries) {
        this(ttl, maxEntries, System::nanoTime);
    }

    /** El reloj se puede inyectar para probar el vencimiento sin esperar. */
    TtlCache(Duration ttl, int maxEntries, LongSupplier clock) {
        this.ttlNanos = ttl.toNanos();
        this.maxEntries = Math.max(1, maxEntries);
        this.clock = clock;
    }

    /** Devuelve el valor guardado, o lo calcula con {@code loader} si no hay uno vigente. */
    public V get(K key, Supplier<V> loader) {
        if (ttlNanos <= 0) return loader.get();
        while (true) {
            long now = clock.getAsLong();
            Entry<V> current = map.get(key);
            if (current != null && now - current.createdNanos < ttlNanos) {
                current.lastAccessNanos = now;
                return await(current);
            }
            Entry<V> fresh = new Entry<>(loader, now);
            boolean mine = current == null ? map.putIfAbsent(key, fresh) == null : map.replace(key, current, fresh);
            if (!mine) continue;   // otra petición se adelantó: se usa lo suyo en la siguiente vuelta
            return load(key, fresh);
        }
    }

    /**
     * Recalcula los valores consultados dentro de {@code hotWindow} cuyo tiempo de vida ya pasó la fracción
     * {@code refreshAfter} (0 a 1) del {@code ttl}. Si un recálculo falla se conserva el valor anterior.
     *
     * @return cuántos se refrescaron
     */
    public int refreshHot(Duration hotWindow, double refreshAfter) {
        if (ttlNanos <= 0) return 0;
        int refreshed = 0;
        for (var item : map.entrySet()) {
            Entry<V> old = item.getValue();
            long now = clock.getAsLong();
            boolean hot = now - old.lastAccessNanos <= hotWindow.toNanos();
            boolean aging = now - old.createdNanos >= (long) (ttlNanos * refreshAfter);
            if (!hot || !aging || !old.future.isDone() || old.future.isCompletedExceptionally()) continue;
            try {
                V value = old.loader.get();
                Entry<V> next = new Entry<>(old.loader, clock.getAsLong());
                next.lastAccessNanos = old.lastAccessNanos;
                next.future.complete(value);
                if (map.replace(item.getKey(), old, next)) refreshed++;
            } catch (RuntimeException ignored) {
                // Se queda el valor anterior hasta que venza; la próxima consulta lo recalcula.
            }
        }
        return refreshed;
    }

    public int size() {
        return map.size();
    }

    public void clear() {
        map.clear();
    }

    private V load(K key, Entry<V> entry) {
        try {
            V value = entry.loader.get();
            entry.future.complete(value);
            evictIfNeeded();
            return value;
        } catch (RuntimeException e) {
            map.remove(key, entry);
            entry.future.completeExceptionally(e);
            throw e;
        }
    }

    private V await(Entry<V> entry) {
        try {
            return entry.future.join();
        } catch (CompletionException e) {
            if (e.getCause() instanceof RuntimeException runtime) throw runtime;
            throw e;
        }
    }

    private void evictIfNeeded() {
        if (map.size() <= maxEntries) return;
        long now = clock.getAsLong();
        map.entrySet().removeIf(e -> now - e.getValue().createdNanos >= ttlNanos);
        if (map.size() > maxEntries) map.clear();
    }
}
