package com.thearchivist.api.ai.domain.ports.in;

import com.thearchivist.api.ai.domain.models.AiModel;

import java.util.Optional;

/** El modelo en uso y su entrenamiento. */
public interface AiModelUseCase {

    Optional<AiModel> current();

    /** Carga el modelo guardado (o el de fábrica). Se llama al arrancar. */
    void load();

    /**
     * Reentrena si hay suficientes partidas nuevas desde la última vez ({@code force} se lo salta) y pone en uso el
     * modelo nuevo solo si no es peor que el actual con partidas recientes.
     */
    TrainingOutcome trainIfWorthIt(boolean force);

    enum TrainingOutcome { ACTIVATED, REJECTED, NOT_ENOUGH_NEW_DATA, NOT_ENOUGH_DATA, ALREADY_RUNNING }
}
