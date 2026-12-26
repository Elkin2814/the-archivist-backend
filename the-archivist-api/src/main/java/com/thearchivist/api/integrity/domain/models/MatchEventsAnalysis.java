package com.thearchivist.api.integrity.domain.models;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Resumen de los eventos de una partida: la línea de tiempo por minuto de cada jugador, sus lanzamientos de poder y
 * las señales detectadas. {@code eventCounts} cuenta los eventos por nombre (sirve para revisar el formato real).
 */
public record MatchEventsAnalysis(UUID matchId, boolean complete, int eventCount,
                                  Map<Integer, List<MinuteSnapshot>> timelines,
                                  List<PowerCast> powerCasts,
                                  List<IntegrityFlag> flags,
                                  Map<String, Integer> eventCounts,
                                  List<PlayerItem> items) {

    public boolean hasHeartbeats() {
        return timelines.values().stream().anyMatch(list -> list.stream().anyMatch(s -> s.supply() != null));
    }
}
