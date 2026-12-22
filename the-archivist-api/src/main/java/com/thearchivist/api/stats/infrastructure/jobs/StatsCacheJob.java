package com.thearchivist.api.stats.infrastructure.jobs;

import com.thearchivist.api.stats.domain.ports.in.StatsCacheUseCase;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.concurrent.CompletableFuture;

/**
 * Mantiene al día la caché de estadísticas de líderes: al arrancar precalcula las vistas por defecto (en segundo
 * plano, sin retrasar el arranque) y cada minuto refresca las consultas que alguien miró hace poco, para que nadie
 * espere un cálculo largo mientras explora los líderes.
 */
@Component
public class StatsCacheJob {

    private static final Logger log = LoggerFactory.getLogger(StatsCacheJob.class);

    private final StatsCacheUseCase cache;
    private final boolean warmOnStartup;

    public StatsCacheJob(StatsCacheUseCase cache,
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
                log.warn("No se pudo precalentar la caché de estadísticas: {}", e.getMessage());
            }
        });
    }

    @Scheduled(initialDelayString = "${archivist.stats.cache.refresh-ms:60000}",
            fixedDelayString = "${archivist.stats.cache.refresh-ms:60000}")
    public void refresh() {
        try {
            int refreshed = cache.refreshHot();
            if (refreshed > 0) log.debug("Caché de estadísticas: {} consultas refrescadas", refreshed);
        } catch (RuntimeException e) {
            log.warn("No se pudo refrescar la caché de estadísticas: {}", e.getMessage());
        }
    }
}
