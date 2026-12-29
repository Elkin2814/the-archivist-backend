package com.thearchivist.api.snapshot.application;

import com.thearchivist.api.config.ComputeGate;
import com.thearchivist.api.snapshot.domain.ports.out.SnapshotStorePort;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

import java.lang.reflect.ParameterizedType;
import java.lang.reflect.RecordComponent;
import java.lang.reflect.Type;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Supplier;

/**
 * Resultados de los cálculos pesados (los que recorren la base entera), guardados en memoria y en la base de datos.
 * <ul>
 *   <li><b>Se responde con lo guardado</b>, aunque tenga unas horas: nadie espera un recálculo.</li>
 *   <li><b>Solo se calcula en el momento</b> lo que nunca se había pedido, y una sola vez aunque lo pidan varios.</li>
 *   <li><b>El recálculo va por detrás</b> ({@link #refreshOne}): de a uno y solo si no hay otro cálculo en curso.</li>
 *   <li><b>Sobrevive a reinicios:</b> tras un despliegue se sirve lo guardado mientras se vuelve a calcular.</li>
 * </ul>
 */
@Component
public class SnapshotCache {

    private static final Logger log = LoggerFactory.getLogger(SnapshotCache.class);

    /** Si un recálculo de fondo falla, cuánto se espera antes de reintentarlo, y cuántas veces. */
    private static final Duration RETRY_AFTER = Duration.ofMinutes(5);
    private static final int MAX_FAILURES = 3;
    /** Lo que no se pide en este tiempo se borra de la base, y nunca se guardan más filas que estas. */
    private static final Duration KEEP_UNUSED = Duration.ofDays(30);
    private static final int MAX_STORED = 3_000;

    /**
     * Una consulta que se puede guardar.
     *
     * @param kind   qué informe es
     * @param args   sus parámetros; junto con {@code kind} identifican el resultado
     * @param type   qué devuelve (un record: así se guarda y se lee como JSON)
     * @param loader cómo calcularlo desde la base
     */
    public record Query<T>(String kind, List<Object> args, Class<T> type, Supplier<T> loader) {}

    private static final class Entry {
        final Query<?> query;
        final long order;
        /** Nulo mientras está apuntada pero todavía sin calcular. */
        volatile Object value;
        volatile Instant computedAt = Instant.EPOCH;
        volatile Instant lastUsed;
        volatile Instant retryAfter = Instant.EPOCH;
        volatile int failures;

        Entry(Query<?> query, long order, Instant now) {
            this.query = query;
            this.order = order;
            this.lastUsed = now;
        }
    }

    private final ConcurrentHashMap<String, Entry> entries = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, CompletableFuture<Object>> computing = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<Class<?>, String> shapes = new ConcurrentHashMap<>();
    private final AtomicLong sequence = new AtomicLong();

    private final SnapshotStorePort store;
    private final ComputeGate gate;
    private final JsonMapper json;
    private final Duration maxAge;
    private final int maxEntries;
    private final Clock clock;
    private final Instant startedAt;

    @Autowired
    public SnapshotCache(SnapshotStorePort store, ComputeGate gate, JsonMapper json,
                         @Value("${archivist.stats.snapshot.refresh-hours:6}") long refreshHours,
                         @Value("${archivist.stats.cache.max-entries:2000}") int maxEntries) {
        this(store, gate, json, Duration.ofHours(Math.max(1, refreshHours)), maxEntries, Clock.systemUTC());
    }

    /** El reloj se puede inyectar para probar el vencimiento sin esperar. */
    public SnapshotCache(SnapshotStorePort store, ComputeGate gate, JsonMapper json, Duration maxAge, int maxEntries,
                         Clock clock) {
        this.store = store;
        this.gate = gate;
        this.json = json;
        this.maxAge = maxAge;
        this.maxEntries = Math.max(1, maxEntries);
        this.clock = clock;
        this.startedAt = clock.instant();
    }

    /** Lo guardado si existe (aunque esté viejo); si nunca se calculó, se calcula ahora. */
    public <T> T get(Query<T> query) {
        String key = key(query);
        Entry entry = lookup(key, query);
        entry.lastUsed = clock.instant();
        Object value = entry.value;
        if (value == null) value = compute(key, entry);
        return query.type().cast(value);
    }

    /** Mantiene una vista lista sin hacer esperar a nadie: si falta, la calculará {@link #refreshOne}. */
    public void keepWarm(Query<?> query) {
        lookup(key(query), query).lastUsed = clock.instant();
    }

    /**
     * Calcula como mucho UNA entrada: primero las que faltan y luego las vencidas que alguien volvió a pedir. No hace
     * nada si hay un cálculo en curso, para no quitarle el turno a quien está navegando.
     *
     * @return true si intentó calcular algo
     */
    public boolean refreshOne() {
        if (!gate.idle()) return false;
        Instant now = clock.instant();
        var next = entries.entrySet().stream()
                .filter(e -> needsWork(e.getValue(), now))
                .map(e -> new Candidate(e.getKey(), e.getValue(), e.getValue().value == null,
                        e.getValue().value == null ? Instant.EPOCH : e.getValue().computedAt, e.getValue().order))
                .min(Comparator.comparing((Candidate c) -> !c.missing()).thenComparing(Candidate::computedAt)
                        .thenComparingLong(Candidate::order));
        if (next.isEmpty()) return false;

        String key = next.get().key();
        Entry entry = next.get().entry();
        try {
            if (entry.value == null) compute(key, entry);
            else run(key, entry);
        } catch (RuntimeException e) {
            entry.retryAfter = now.plus(RETRY_AFTER);
            if (++entry.failures >= MAX_FAILURES) entries.remove(key, entry);
            log.warn("No se pudo recalcular {}: {}", entry.query.kind(), e.getMessage());
        }
        return true;
    }

    /** Limpia de la base lo que ya nadie pide. */
    public int purge() {
        return store.purge(clock.instant().minus(KEEP_UNUSED), MAX_STORED);
    }

    private record Candidate(String key, Entry entry, boolean missing, Instant computedAt, long order) {}

    private boolean needsWork(Entry entry, Instant now) {
        if (now.isBefore(entry.retryAfter)) return false;
        if (entry.value == null) return true;
        // Lo calculado antes de este arranque se rehace: el código que lo calcula pudo cambiar.
        boolean stale = entry.computedAt.isBefore(now.minus(maxAge)) || entry.computedAt.isBefore(startedAt);
        return stale && entry.lastUsed.isAfter(entry.computedAt);
    }

    /** La entrada en memoria; la primera vez se intenta leer lo guardado en la base. */
    private Entry lookup(String key, Query<?> query) {
        Entry known = entries.get(key);
        if (known != null) return known;
        Instant now = clock.instant();
        Entry fresh = new Entry(query, sequence.incrementAndGet(), now);
        boolean stored = read(key, fresh);
        Entry other = entries.putIfAbsent(key, fresh);
        if (other != null) return other;
        if (stored) {
            try {
                store.touch(key, now);
            } catch (RuntimeException e) {
                log.debug("No se pudo anotar el uso de {}: {}", query.kind(), e.getMessage());
            }
        }
        evictIfNeeded();
        return fresh;
    }

    private boolean read(String key, Entry entry) {
        try {
            var stored = store.find(key);
            if (stored.isEmpty()) return false;
            entry.value = json.readValue(stored.get().payload(), entry.query.type());
            entry.computedAt = stored.get().computedAt();
            return true;
        } catch (RuntimeException e) {
            // Sin lo guardado la web sigue funcionando: se calcula de nuevo.
            log.warn("No se pudo leer lo guardado de {}: {}", entry.query.kind(), e.getMessage());
            return false;
        }
    }

    /** Primer cálculo de una clave: si varios la piden a la vez, solo uno va a la base. */
    private Object compute(String key, Entry entry) {
        CompletableFuture<Object> mine = new CompletableFuture<>();
        CompletableFuture<Object> running = computing.putIfAbsent(key, mine);
        if (running != null) return await(running);
        try {
            Object value = entry.value;   // otro pudo terminar justo antes
            if (value == null) value = run(key, entry);
            mine.complete(value);
            return value;
        } catch (RuntimeException e) {
            mine.completeExceptionally(e);
            throw e;
        } finally {
            computing.remove(key, mine);
        }
    }

    private Object run(String key, Entry entry) {
        Object value = gate.guard(entry.query.loader()).get();
        entry.value = value;
        entry.computedAt = clock.instant();
        entry.failures = 0;
        try {
            store.save(key, json.writeValueAsString(value), entry.computedAt, entry.lastUsed);
        } catch (RuntimeException e) {
            log.warn("No se pudo guardar {}: {}", entry.query.kind(), e.getMessage());
        }
        return value;
    }

    private static Object await(CompletableFuture<Object> future) {
        try {
            return future.join();
        } catch (CompletionException e) {
            if (e.getCause() instanceof RuntimeException runtime) throw runtime;
            throw e;
        }
    }

    /** La memoria está acotada; lo que se descarta sigue en la base. */
    private void evictIfNeeded() {
        if (entries.size() <= maxEntries) return;
        record Used(String key, Instant at) {}
        List<Used> oldest = entries.entrySet().stream()
                .map(e -> new Used(e.getKey(), e.getValue().lastUsed))
                .sorted(Comparator.comparing(Used::at))
                .limit(entries.size() - maxEntries * 9L / 10)
                .toList();
        oldest.forEach(u -> entries.remove(u.key()));
    }

    /** La clave lleva la forma del resultado: si un informe gana o pierde campos, lo guardado antes se ignora. */
    private String key(Query<?> query) {
        return query.kind() + '|' + shapes.computeIfAbsent(query.type(), SnapshotCache::shape) + '|' + query.args();
    }

    static String shape(Class<?> type) {
        StringBuilder out = new StringBuilder();
        describe(type, out, new HashSet<>());
        return Integer.toHexString(out.toString().hashCode());
    }

    private static void describe(Type type, StringBuilder out, Set<Class<?>> seen) {
        if (type instanceof ParameterizedType generic) {
            describe(generic.getRawType(), out, seen);
            for (Type argument : generic.getActualTypeArguments()) describe(argument, out, seen);
        } else if (type instanceof Class<?> c) {
            out.append(c.getSimpleName()).append(';');
            if (c.isRecord() && seen.add(c)) {
                for (RecordComponent component : c.getRecordComponents()) {
                    out.append(component.getName()).append(':');
                    describe(component.getGenericType(), out, seen);
                }
            }
        } else {
            out.append(type.getTypeName()).append(';');
        }
    }

    /** Para las pruebas y el diagnóstico: cuántas vistas faltan por calcular. */
    public long missing() {
        return entries.values().stream().filter(e -> e.value == null).count();
    }
}
