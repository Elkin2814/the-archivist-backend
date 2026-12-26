package com.thearchivist.api.integrity.domain.ports.out;

import com.thearchivist.api.integrity.domain.models.IntegrityFlag;
import com.thearchivist.api.integrity.domain.models.IntegrityOverview;
import com.thearchivist.api.integrity.domain.models.MatchEventsAnalysis;
import com.thearchivist.api.integrity.domain.models.MinuteSnapshot;
import com.thearchivist.api.integrity.domain.models.PowerCast;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public interface IntegrityRepositoryPort {

    /** Partidas válidas sin eventos aún (o para reintentar), las más recientes primero. */
    List<UUID> findMatchesPendingEvents(int limit, int maxAttempts);

    void saveAnalysis(MatchEventsAnalysis analysis, String status, int payloadBytes);

    void saveFetchFailure(UUID matchId, String status, String error);

    /** Partidas de los últimos {@code days} días con eventos resumidos pero sin unidades ni edificios, las más recientes primero. */
    List<UUID> findMatchesMissingItems(int limit, int days);

    /** Marca que la partida ya no puede completarse (la API perdió sus eventos). No toca lo que ya estaba guardado. */
    void skipItems(UUID matchId);

    /** Partida reciente de un gamertag (capa temporal): de aquí sale su índice de jugador. */
    record PlayerMatchRef(UUID matchId, int playerIndex, Integer leaderId, String mapId, Instant startDate,
                          Integer outcome, String eventsStatus) {
    }

    List<PlayerMatchRef> findRecentMatchesOf(String gamertag, int limit);

    List<IntegrityFlag> findFlags(UUID matchId, int playerIndex);

    /** Estado de la descarga de eventos de una partida (OK, PARTIAL, UNAVAILABLE, ERROR); vacío si nunca se pidió. */
    java.util.Optional<String> eventsStatus(UUID matchId);

    Map<Integer, MinuteSnapshot> findTimeline(UUID matchId, int playerIndex);

    List<PowerCast> findCasts(UUID matchId, int playerIndex);

    /** Percentiles por minuto de una métrica para un líder: minuto → [p10, p50, p90, n]. */
    Map<Integer, double[]> leaderBaseline(int leaderId, String metric, int maxMinute);

    /** Por poder: el intervalo entre lanzamientos que logra el 1 % más rápido (solo poderes con muestra suficiente). */
    Map<String, Double> fastestRecastP01(int minSamples);

    IntegrityOverview overview();
}
