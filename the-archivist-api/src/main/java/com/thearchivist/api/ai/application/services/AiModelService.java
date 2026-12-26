package com.thearchivist.api.ai.application.services;

import com.thearchivist.api.ai.domain.models.AiModel;
import com.thearchivist.api.ai.domain.models.TrainingMatch;
import com.thearchivist.api.ai.domain.ports.in.AiModelUseCase;
import com.thearchivist.api.ai.domain.ports.out.ModelStorePort;
import com.thearchivist.api.ai.domain.ports.out.TrainingDataPort;
import com.thearchivist.api.ai.domain.services.ModelTrainer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Mantiene el modelo en memoria y lo vuelve a entrenar cuando la base crece. Un modelo nuevo no entra por ser nuevo:
 * primero hace el mismo examen que el actual con las partidas más recientes.
 */
@Service
public class AiModelService implements AiModelUseCase {

    private static final Logger log = LoggerFactory.getLogger(AiModelService.class);

    /** Peor que esto (error medio de probabilidad) no se acepta ni como primer modelo; el azar da 0,693. */
    private static final double MAX_LOG_LOSS = 0.60;
    private static final double TOLERANCE = 0.005;

    private final TrainingDataPort data;
    private final ModelStorePort store;
    private final int minMatches;
    private final int maxMatches;
    private final double growth;
    private final AtomicBoolean running = new AtomicBoolean();
    private volatile AiModel model;

    public AiModelService(TrainingDataPort data, ModelStorePort store,
                          @Value("${archivist.ai.min-matches:5000}") int minMatches,
                          @Value("${archivist.ai.max-matches:120000}") int maxMatches,
                          @Value("${archivist.ai.retrain-growth:0.03}") double growth) {
        this.data = data;
        this.store = store;
        this.minMatches = minMatches;
        this.maxMatches = maxMatches;
        this.growth = growth;
    }

    @Override
    public Optional<AiModel> current() {
        return Optional.ofNullable(model);
    }

    @Override
    public void load() {
        Optional<AiModel> saved = store.active();
        model = saved.or(store::bundled).orElse(null);
        if (model == null) log.info("IA: todavía no hay un modelo entrenado");
        else log.info("IA: modelo {} del {} con {} partidas en uso", saved.isPresent() ? "propio" : "de fábrica",
                model.trainedAt(), model.data().matches());
    }

    @Override
    public TrainingOutcome trainIfWorthIt(boolean force) {
        if (!running.compareAndSet(false, true)) return TrainingOutcome.ALREADY_RUNNING;
        try {
            int available = Math.min(data.available(), maxMatches);
            if (available < minMatches) {
                log.info("IA: hay {} partidas con eventos; se necesitan {} para entrenar", available, minMatches);
                return TrainingOutcome.NOT_ENOUGH_DATA;
            }
            AiModel old = model;
            if (!force && old != null && available < old.data().matches() * (1 + growth) && !limitedByMax(old)) {
                return TrainingOutcome.NOT_ENOUGH_NEW_DATA;
            }
            return train(old);
        } finally {
            running.set(false);
        }
    }

    /** Con la base más grande que el tope, el número de partidas ya no crece: se reentrena por antigüedad. */
    private boolean limitedByMax(AiModel old) {
        return old.data().matches() >= maxMatches * 0.9
                && old.trainedAt().isBefore(Instant.now().minus(Duration.ofDays(30)));
    }

    private TrainingOutcome train(AiModel old) {
        Instant start = Instant.now();
        List<TrainingMatch> matches = data.load(maxMatches);
        if (matches.size() < minMatches) return TrainingOutcome.NOT_ENOUGH_DATA;
        AiModel fresh = ModelTrainer.train(matches);
        String problem = compare(fresh, old, matches);
        long seconds = Duration.between(start, Instant.now()).toSeconds();
        if (problem != null) {
            store.reject(fresh, problem);
            log.warn("IA: el modelo nuevo no entra en uso: {} ({} s)", problem, seconds);
            return TrainingOutcome.REJECTED;
        }
        store.activate(fresh);
        model = fresh;
        log.info("IA: modelo nuevo en uso, entrenado con {} partidas en {} s (AUC {}, error de calibración {})",
                fresh.data().matches(), seconds, fresh.evaluation().state().auc(), fresh.evaluation().state().calibrationError());
        return TrainingOutcome.ACTIVATED;
    }

    /** Devuelve por qué no debe usarse el modelo nuevo, o null si está bien. */
    private static String compare(AiModel fresh, AiModel old, List<TrainingMatch> matches) {
        if (fresh.evaluation() == null || fresh.state().get("WAR") == null) return "no hubo datos suficientes para examinarlo";
        double loss = fresh.evaluation().state().logLoss();
        if (loss > MAX_LOG_LOSS) return "error de probabilidad demasiado alto (" + loss + ")";
        if (old == null) return null;
        // Mismo examen para los dos: las partidas desde la fecha en que empezó el del modelo nuevo.
        long from = fresh.evaluation().testFrom().toEpochDay();
        List<TrainingMatch> recent = matches.stream().filter(m -> m.day >= from)
                .sorted(Comparator.comparingLong(m -> m.day)).toList();
        double oldLoss = ModelTrainer.exam(old.state(), old.draft(), recent).state().logLoss();
        return loss > oldLoss + TOLERANCE
                ? "peor que el actual con partidas recientes (" + loss + " contra " + oldLoss + ")" : null;
    }
}
