package com.thearchivist.api.crawler.infrastructure.jobs;

import com.thearchivist.api.crawler.domain.ports.in.RankingCacheUseCase;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.concurrent.CompletableFuture;

/** Precalienta la clasificación al arrancar (en segundo plano) y la mantiene fresca: la primera página de cada cola siempre está lista. */
@Component
public class RankingCacheJob {

    private static final Logger log = LoggerFactory.getLogger(RankingCacheJob.class);

    private final RankingCacheUseCase cache;
    private final boolean warmOnStartup;

    public RankingCacheJob(RankingCacheUseCase cache,
                           @Value("${archivist.rankings.cache.warm-on-startup:true}") boolean warmOnStartup) {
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
                log.warn("No se pudo precalentar la clasificación: {}", e.getMessage());
            }
        });
    }

    @Scheduled(initialDelayString = "${archivist.rankings.cache.refresh-ms:60000}",
            fixedDelayString = "${archivist.rankings.cache.refresh-ms:60000}")
    public void refresh() {
        try {
            cache.refreshHot();
            // La primera página de cada cola se "toca" cada minuto para que siempre se refresque antes de vencer.
            if (warmOnStartup) cache.warmUp();
        } catch (RuntimeException e) {
            log.warn("No se pudo refrescar la clasificación: {}", e.getMessage());
        }
    }
}
