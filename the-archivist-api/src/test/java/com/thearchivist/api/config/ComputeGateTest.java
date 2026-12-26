package com.thearchivist.api.config;

import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ComputeGateTest {

    @Test
    void whoeverDoesNotGetATurnIsToldInsteadOfWaitingForever() throws Exception {
        ComputeGate gate = new ComputeGate(1, Duration.ofMillis(50));
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch finish = new CountDownLatch(1);
        CompletableFuture<Integer> slow = CompletableFuture.supplyAsync(gate.guard(() -> {
            started.countDown();
            try {
                finish.await();
            } catch (InterruptedException e) {
                throw new IllegalStateException(e);
            }
            return 1;
        }));
        started.await();
        assertThrows(ComputeGate.BusyException.class, () -> gate.guard(() -> 2).get());
        finish.countDown();
        assertEquals(1, slow.get());
        assertEquals(3, gate.guard(() -> 3).get());
    }

    @Test
    void aFailureGivesTheTurnBack() {
        ComputeGate gate = new ComputeGate(1, Duration.ofMillis(50));
        assertThrows(IllegalStateException.class, () -> gate.guard(() -> { throw new IllegalStateException(); }).get());
        assertEquals(3, gate.guard(() -> 3).get());
    }
}
