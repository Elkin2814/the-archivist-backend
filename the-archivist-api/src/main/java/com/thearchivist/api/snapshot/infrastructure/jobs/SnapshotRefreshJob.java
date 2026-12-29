package com.thearchivist.api.snapshot.infrastructure.jobs;

import com.thearchivist.api.snapshot.application.SnapshotCache;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * Recalcula las estadísticas guardadas en un hilo propio, de a una y con una pausa entre ellas. No usa el grupo de
 * tareas programadas: la ingesta y el rastreo pueden tenerlo ocupado varios minutos.
 */
@Component
public class SnapshotRefreshJob {

    private static final Logger log = LoggerFactory.getLogger(SnapshotRefreshJob.class);

    private final SnapshotCache cache;
    private final long pauseMs;
    private ScheduledExecutorService worker;

    public SnapshotRefreshJob(SnapshotCache cache,
                              @Value("${archivist.stats.snapshot.pause-ms:2000}") long pauseMs) {
        this.cache = cache;
        this.pauseMs = pauseMs;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void start() {
        if (pauseMs <= 0 || worker != null) return;
        worker = Executors.newSingleThreadScheduledExecutor(task -> {
            Thread thread = new Thread(task, "snapshot-refresh");
            thread.setDaemon(true);
            return thread;
        });
        worker.scheduleWithFixedDelay(this::tick, pauseMs, pauseMs, TimeUnit.MILLISECONDS);
    }

    private void tick() {
        try {
            cache.refreshOne();
        } catch (RuntimeException e) {
            log.warn("No se pudo recalcular las estadísticas guardadas: {}", e.getMessage());
        }
    }

    @Scheduled(initialDelay = 600_000, fixedDelay = 86_400_000)
    public void purge() {
        try {
            int removed = cache.purge();
            if (removed > 0) log.info("Estadísticas guardadas: {} filas sin uso borradas", removed);
        } catch (RuntimeException e) {
            log.warn("No se pudo limpiar las estadísticas guardadas: {}", e.getMessage());
        }
    }

    @PreDestroy
    public void stop() {
        if (worker != null) worker.shutdownNow();
    }
}
