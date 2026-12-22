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

/** Precalienta la caché del meta al arrancar (en segundo plano) y refresca cada minuto lo que se está mirando y las consultas de portada. */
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
            cache.refreshHot();
            // Las consultas de la portada de cada pantalla se vuelven a "tocar" cada minuto: así se consideran en uso y
            // se refrescan antes de vencer (sin esto, tras 10 minutos sin visitas la primera abría con un cálculo largo).
            if (warmOnStartup) cache.warmUp();
        } catch (RuntimeException e) {
            log.warn("No se pudo refrescar la caché del meta: {}", e.getMessage());
        }
    }
}
