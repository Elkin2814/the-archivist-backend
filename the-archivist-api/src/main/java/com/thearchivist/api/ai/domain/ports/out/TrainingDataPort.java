package com.thearchivist.api.ai.domain.ports.out;

import com.thearchivist.api.ai.domain.models.TrainingMatch;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** De dónde aprende la IA: la capa permanente y anónima de partidas. */
public interface TrainingDataPort {

    /** Partidas válidas con línea de tiempo, las más recientes primero, hasta {@code limit}. */
    List<TrainingMatch> load(int limit);

    /** Cuántas partidas podrían usarse hoy (para saber si vale la pena reentrenar). */
    int available();

    /** Una sola partida, para explicarla después de jugada. */
    Optional<TrainingMatch> find(UUID matchId);
}
