package com.thearchivist.api.integrity.infrastructure.jobs;

import com.thearchivist.api.integrity.domain.ports.in.IntegrityUseCase;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Pide los eventos de las partidas ya archivadas, de la más reciente a la más antigua (la API los va perdiendo con
 * el tiempo). Comparte el ritmo de la llave con el resto de tareas a través de HaloApiGate.
 */
@Component
@ConditionalOnProperty(name = "archivist.events.enabled", havingValue = "true", matchIfMissing = true)
public class MatchEventsIngestionJob {

    private static final Logger log = LoggerFactory.getLogger(MatchEventsIngestionJob.class);

    private final IntegrityUseCase integrity;
    private final int maxMatchesPerRun;

    public MatchEventsIngestionJob(IntegrityUseCase integrity,
                                   @Value("${archivist.events.max-matches-per-run:20}") int maxMatchesPerRun) {
        this.integrity = integrity;
        this.maxMatchesPerRun = maxMatchesPerRun;
    }

    @Scheduled(initialDelayString = "${archivist.events.initial-delay-ms:90000}",
            fixedDelayString = "${archivist.events.fixed-delay-ms:60000}")
    public void run() {
        try {
            IntegrityUseCase.IngestReport r = integrity.ingestPending(maxMatchesPerRun);
            if (r.attempted() > 0) {
                log.info("Eventos: {} intentadas, {} completas, {} parciales, {} sin eventos, {} con error, "
                                + "{} con señales{}", r.attempted(), r.ok(), r.partial(), r.unavailable(), r.failed(),
                        r.flagged(), r.stoppedByApi() ? " (detenida por la Halo API)" : "");
            }
        } catch (RuntimeException e) {
            log.error("La ingesta de eventos falló: {}", e.getMessage(), e);
        }
    }
}
