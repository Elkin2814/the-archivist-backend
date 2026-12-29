package com.thearchivist.api.meta.infrastructure.jobs;

import com.thearchivist.api.meta.domain.ports.in.MetaStatsCacheUseCase;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.concurrent.CompletableFuture;

/** Mantiene listas las vistas por defecto del meta; el cálculo lo hace {@code SnapshotRefreshJob}. */
@Component
public class MetaStatsCacheJob {

    private static final Logger log = LoggerFactory.getLogger(MetaStatsCacheJob.class);

    private final MetaStatsCacheUseCase cache;
    private final boolean warmOnStartup;

    public MetaStatsCacheJob(MetaStatsCacheUseCase cache,
                             @Value("${archivist.stats.cache.warm-on-startup:true}") boolean warmOnStartup) {
        this.cache = cache;
        this.warmOnStartup = warmOnStartup;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void warmUp() {
        if (!warmOnStartup) return;
        CompletableFuture.runAsync(() -> {
            try {
                cache.warmUp();
            } catch (RuntimeException e) {
                log.warn("No se pudo precalentar la caché del meta: {}", e.getMessage());
            }
        });
    }

    @Scheduled(initialDelayString = "${archivist.stats.cache.refresh-ms:60000}",
            fixedDelayString = "${archivist.stats.cache.refresh-ms:60000}")
    public void refresh() {
        try {
            if (warmOnStartup) cache.warmUp();
        } catch (RuntimeException e) {
            log.warn("No se pudo refrescar la caché del meta: {}", e.getMessage());
        }
    }
}
