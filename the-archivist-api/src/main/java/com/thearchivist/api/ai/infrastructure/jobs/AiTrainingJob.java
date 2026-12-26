package com.thearchivist.api.ai.infrastructure.jobs;

import com.thearchivist.api.ai.domain.ports.in.AiModelUseCase;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Carga el modelo al arrancar y revisa una vez por semana si ya hay partidas nuevas suficientes para volver a entrenar.
 * Con {@code archivist.ai.training=false} solo se usa el modelo guardado (útil en un servidor muy pequeño).
 */
@Component
public class AiTrainingJob {

    private static final Logger log = LoggerFactory.getLogger(AiTrainingJob.class);

    private final AiModelUseCase ai;
    private final boolean training;
    private final boolean trainOnStartup;

    public AiTrainingJob(AiModelUseCase ai, @Value("${archivist.ai.training:true}") boolean training,
                         @Value("${archivist.ai.train-on-startup:false}") boolean trainOnStartup) {
        this.ai = ai;
        this.training = training;
        this.trainOnStartup = trainOnStartup;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void onStart() {
        ai.load();
        if (training && trainOnStartup) {
            Thread thread = new Thread(() -> run(true), "ai-training");
            thread.setDaemon(true);
            thread.setPriority(Thread.MIN_PRIORITY);
            thread.start();
        }
    }

    @Scheduled(cron = "${archivist.ai.cron:0 40 4 * * MON}")
    public void weekly() {
        if (training) run(false);
    }

    private void run(boolean force) {
        try {
            log.info("IA: resultado del entrenamiento: {}", ai.trainIfWorthIt(force));
        } catch (RuntimeException | OutOfMemoryError e) {
            // Si falla, la web sigue con el modelo anterior.
            log.error("IA: falló el entrenamiento; se conserva el modelo actual", e);
        }
    }
}
