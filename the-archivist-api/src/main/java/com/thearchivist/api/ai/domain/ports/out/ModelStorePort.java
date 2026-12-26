package com.thearchivist.api.ai.domain.ports.out;

import com.thearchivist.api.ai.domain.models.AiModel;

import java.util.Optional;

/** Dónde se guardan los modelos entrenados. */
public interface ModelStorePort {

    /** El modelo en uso, si hay uno guardado con la versión de esquema actual. */
    Optional<AiModel> active();

    /** El modelo con el que se distribuye la aplicación: sirve desde el primer arranque, aun con la base vacía. */
    Optional<AiModel> bundled();

    /** Guarda el modelo y lo pone en uso; los anteriores quedan archivados. */
    void activate(AiModel model);

    /** Deja constancia de un modelo que no pasó el examen (sin su contenido). */
    void reject(AiModel model, String reason);
}
