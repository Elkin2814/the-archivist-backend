package com.thearchivist.api.config;

import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TtlCacheTest {

    private static final long MINUTE = Duration.ofMinutes(1).toNanos();

    @Test
    void secondCallWithinTheTtlDoesNotRecompute() {
        AtomicLong clock = new AtomicLong();
        TtlCache<String, Integer> cache = new TtlCache<>(Duration.ofMinutes(5), 100, clock::get);
        AtomicInteger loads = new AtomicInteger();

        assertEquals(1, cache.get("a", loads::incrementAndGet));
        clock.addAndGet(4 * MINUTE);
        assertEquals(1, cache.get("a", loads::incrementAndGet));
        assertEquals(1, loads.get());
    }

    @Test
    void valueIsRecomputedAfterTheTtl() {
        AtomicLong clock = new AtomicLong();
        TtlCache<String, Integer> cache = new TtlCache<>(Duration.ofMinutes(5), 100, clock::get);
        AtomicInteger loads = new AtomicInteger();

        cache.get("a", loads::incrementAndGet);
        clock.addAndGet(5 * MINUTE);
        assertEquals(2, cache.get("a", loads::incrementAndGet));
    }

    @Test
    void differentKeysAreIndependent() {
        TtlCache<String, String> cache = new TtlCache<>(Duration.ofMinutes(5), 100);
        assertEquals("x", cache.get("a", () -> "x"));
        assertEquals("y", cache.get("b", () -> "y"));
        assertEquals("x", cache.get("a", () -> "otro"));
    }

    @Test
    void failuresAreNotCached() {
        TtlCache<String, Integer> cache = new TtlCache<>(Duration.ofMinutes(5), 100);
        assertThrows(IllegalStateException.class, () -> cache.get("a", () -> { throw new IllegalStateException("boom"); }));
        assertEquals(0, cache.size());
        assertEquals(7, cache.get("a", () -> 7));
    }

    @Test
    void zeroTtlDisablesTheCache() {
        TtlCache<String, Integer> cache = new TtlCache<>(Duration.ZERO, 100);
        AtomicInteger loads = new AtomicInteger();
        cache.get("a", loads::incrementAndGet);
        cache.get("a", loads::incrementAndGet);
        assertEquals(2, loads.get());
        assertEquals(0, cache.size());
    }

    @Test
    void concurrentRequestsForTheSameKeyComputeOnlyOnce() throws Exception {
        TtlCache<String, Integer> cache = new TtlCache<>(Duration.ofMinutes(5), 100);
        AtomicInteger loads = new AtomicInteger();
        List<Thread> threads = new ArrayList<>();
        List<Integer> results = java.util.Collections.synchronizedList(new ArrayList<>());
        for (int i = 0; i < 8; i++) {
            Thread t = new Thread(() -> results.add(cache.get("a", () -> {
                try { Thread.sleep(150); } catch (InterruptedException ignored) { }
                return loads.incrementAndGet();
            })));
            threads.add(t);
            t.start();
        }
        for (Thread t : threads) t.join();
        assertEquals(1, loads.get());
        assertEquals(8, results.size());
        assertTrue(results.stream().allMatch(r -> r == 1));
    }

    @Test
    void refreshHotRecomputesRecentlyUsedEntriesThatAreAging() {
        AtomicLong clock = new AtomicLong();
        TtlCache<String, Integer> cache = new TtlCache<>(Duration.ofMinutes(5), 100, clock::get);
        AtomicInteger hot = new AtomicInteger();
        AtomicInteger cold = new AtomicInteger();

        cache.get("hot", hot::incrementAndGet);
        cache.get("cold", cold::incrementAndGet);
        clock.addAndGet(2 * MINUTE);
        cache.get("hot", hot::incrementAndGet);            // "hot" se vuelve a consultar; "cold" no
        clock.addAndGet(2 * MINUTE);                       // ya pasó el 60 % de 5 minutos para ambas

        int refreshed = cache.refreshHot(Duration.ofMinutes(3), 0.6);
        assertEquals(1, refreshed);
        assertEquals(2, hot.get());
        assertEquals(1, cold.get());
        // Lo refrescado ya no vence en 1 minuto más: sigue vigente sin volver a calcular.
        clock.addAndGet(2 * MINUTE);
        assertEquals(2, cache.get("hot", hot::incrementAndGet));
        assertEquals(2, hot.get());
    }

    @Test
    void failedRefreshKeepsThePreviousValue() {
        AtomicLong clock = new AtomicLong();
        TtlCache<String, Integer> cache = new TtlCache<>(Duration.ofMinutes(5), 100, clock::get);
        AtomicInteger calls = new AtomicInteger();
        cache.get("a", () -> {
            if (calls.incrementAndGet() > 1) throw new IllegalStateException("la base no responde");
            return 42;
        });
        clock.addAndGet(4 * MINUTE);
        assertEquals(0, cache.refreshHot(Duration.ofMinutes(10), 0.6));
        assertEquals(42, cache.get("a", () -> -1));
    }

    @Test
    void sizeStaysBounded() {
        TtlCache<Integer, Integer> cache = new TtlCache<>(Duration.ofMinutes(5), 10);
        for (int i = 0; i < 50; i++) cache.get(i, () -> 1);
        assertTrue(cache.size() <= 10, "tamaño: " + cache.size());
    }
}
