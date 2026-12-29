package com.thearchivist.api.snapshot;

import com.thearchivist.api.config.ComputeGate;
import com.thearchivist.api.meta.domain.ports.in.MetaStatsUseCase;
import com.thearchivist.api.snapshot.application.SnapshotCache;
import com.thearchivist.api.snapshot.application.SnapshotCache.Query;
import com.thearchivist.api.snapshot.domain.ports.out.SnapshotStorePort;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SnapshotCacheTest {

    record Report(int version) {}

    /** Reloj que avanza solo cuando la prueba lo pide. */
    private static final class MovableClock extends Clock {
        private Instant now = Instant.parse("2026-01-01T00:00:00Z");
        void advance(Duration d) { now = now.plus(d); }
        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return this; }
        @Override public Instant instant() { return now; }
    }

    private final MovableClock clock = new MovableClock();
    private final InMemorySnapshotStore store = new InMemorySnapshotStore();
    private final ComputeGate gate = new ComputeGate(1, 1);
    private final JsonMapper json = JsonMapper.builder().build();
    private final AtomicInteger loads = new AtomicInteger();

    private SnapshotCache cache() {
        return new SnapshotCache(store, gate, json, Duration.ofHours(6), 100, clock);
    }

    private Query<Report> query(String kind) {
        return new Query<>(kind, List.of(1), Report.class, () -> new Report(loads.incrementAndGet()));
    }

    @Test
    void calculaUnaSolaVezYLoGuarda() {
        SnapshotCache cache = cache();
        assertEquals(1, cache.get(query("a")).version());
        assertEquals(1, cache.get(query("a")).version());
        assertEquals(1, loads.get());
        assertEquals(1, store.rows.size());
    }

    @Test
    void trasUnReinicioSirveLoGuardadoSinCalcularYLoRehaceDeFondo() {
        cache().get(query("a"));
        clock.advance(Duration.ofMinutes(1));
        SnapshotCache restarted = cache();
        clock.advance(Duration.ofSeconds(1));

        assertEquals(1, restarted.get(query("a")).version());
        assertEquals(1, loads.get());
        assertTrue(restarted.refreshOne());
        assertEquals(2, restarted.get(query("a")).version());
    }

    @Test
    void loVencidoSeEntregaAlInstanteYSoloSeRehaceSiAlguienLoPide() {
        SnapshotCache cache = cache();
        cache.get(query("a"));
        clock.advance(Duration.ofHours(7));
        assertFalse(cache.refreshOne(), "nadie lo ha vuelto a pedir");

        assertEquals(1, cache.get(query("a")).version(), "responde con lo viejo, sin esperar");
        assertTrue(cache.refreshOne());
        assertEquals(2, cache.get(query("a")).version());
        assertFalse(cache.refreshOne());
    }

    @Test
    void loApuntadoSeCalculaDeAUnoYEnOrden() {
        SnapshotCache cache = cache();
        cache.keepWarm(query("a"));
        cache.keepWarm(query("b"));
        assertEquals(0, loads.get());
        assertEquals(2, cache.missing());

        assertTrue(cache.refreshOne());
        assertEquals(1, cache.missing());
        assertEquals(1, cache.get(query("a")).version());
        assertTrue(cache.refreshOne());
        assertEquals(0, cache.missing());
    }

    @Test
    void noRecalculaMientrasHayOtroCalculoEnCurso() throws Exception {
        SnapshotCache cache = cache();
        cache.keepWarm(query("a"));
        CountDownLatch inside = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        Thread user = new Thread(() -> gate.guard(() -> {
            inside.countDown();
            try {
                release.await();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return 0;
        }).get());
        user.start();
        assertTrue(inside.await(2, TimeUnit.SECONDS));

        assertFalse(cache.refreshOne());
        assertEquals(0, loads.get());
        release.countDown();
        user.join(2000);
        assertTrue(cache.refreshOne());
    }

    @Test
    void variosQuePidenLoMismoALaVezGeneranUnSoloCalculo() throws Exception {
        SnapshotCache cache = cache();
        CountDownLatch release = new CountDownLatch(1);
        Query<Report> slow = new Query<>("slow", List.of(), Report.class, () -> {
            try {
                release.await();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return new Report(loads.incrementAndGet());
        });
        List<Thread> threads = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            Thread t = new Thread(() -> cache.get(slow));
            t.start();
            threads.add(t);
        }
        Thread.sleep(150);
        release.countDown();
        for (Thread t : threads) t.join(2000);
        assertEquals(1, loads.get());
    }

    @Test
    void losErroresNoSeGuardanYLoQueSiempreFallaSeDescarta() {
        SnapshotCache cache = cache();
        Query<Report> broken = new Query<>("broken", List.of(), Report.class, () -> {
            loads.incrementAndGet();
            throw new IllegalStateException("boom");
        });
        assertThrows(IllegalStateException.class, () -> cache.get(broken));
        assertTrue(store.rows.isEmpty());

        for (int i = 0; i < 3; i++) {
            assertTrue(cache.refreshOne());
            assertFalse(cache.refreshOne(), "espera antes de reintentar");
            clock.advance(Duration.ofMinutes(6));
        }
        assertFalse(cache.refreshOne());
        assertEquals(0, cache.missing());
    }

    @Test
    void siLaTablaFallaLaWebSigueRespondiendo() {
        SnapshotStorePort down = new SnapshotStorePort() {
            public java.util.Optional<Stored> find(String key) { throw new IllegalStateException("sin base"); }
            public void save(String k, String p, Instant c, Instant u) { throw new IllegalStateException("sin base"); }
            public void touch(String k, Instant u) {}
            public int purge(Instant since, int keep) { return 0; }
        };
        SnapshotCache cache = new SnapshotCache(down, gate, json, Duration.ofHours(6), 100, clock);
        assertEquals(1, cache.get(query("a")).version());
        assertEquals(1, cache.get(query("a")).version());
    }

    @Test
    void losInformesRealesSobrevivenElViajeAJson() {
        var match = new MetaStatsUseCase.MatchRecord(UUID.randomUUID(), clock.instant(), "MP_Fracture",
                UUID.randomUUID(), 2, 1200, 3.5, 5, List.of(1, 2), List.of(3, 4));
        var records = new MetaStatsUseCase.Records(null, 90,
                List.of(new MetaStatsUseCase.RecordGroup<>("LONGEST", List.of(match))),
                List.of(new MetaStatsUseCase.RecordGroup<>("MOST_GAMES",
                        List.of(new MetaStatsUseCase.PlayerRecord("Tester", 12, 80, null)))));
        var overview = new MetaStatsUseCase.Overview(10, 40, 3, clock.instant(), 5, 4,
                List.of(new MetaStatsUseCase.Activity(LocalDate.of(2026, 1, 1), 7)));

        for (Object report : List.of(records, overview)) {
            @SuppressWarnings("unchecked")
            Class<Object> type = (Class<Object>) report.getClass();
            new SnapshotCache(store, gate, json, Duration.ofHours(6), 100, clock)
                    .get(new Query<>("r", List.of(type.getSimpleName()), type, () -> report));
            Object read = new SnapshotCache(store, gate, json, Duration.ofHours(6), 100, clock)
                    .get(new Query<>("r", List.of(type.getSimpleName()), type, () -> {
                        throw new AssertionError("debía leerse de lo guardado");
                    }));
            assertEquals(report, read);
        }
    }
}
