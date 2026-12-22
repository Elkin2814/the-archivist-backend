package com.thearchivist.api.integrity.domain.models;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Lo que se muestra al buscar un gamertag en "Juego limpio". Es un análisis estadístico, no una acusación:
 * {@code verdict} es CLEAN, REVIEW (algo raro, revisar), SUSPICIOUS (señales imposibles en 2 o más partidas o
 * repetidas) o NO_DATA (aún no hay eventos de sus partidas).
 */
public record PlayerIntegrityReport(String gamertag, String verdict, int score,
                                    int analyzedMatches, int pendingMatches, int unavailableMatches,
                                    int flaggedMatches, List<FlagView> flags, List<MatchView> matches,
                                    Integer curveLeaderId, List<MetricCurve> curves) {

    public record FlagView(UUID matchId, Instant startDate, Integer leaderId, String mapId, String detector,
                           int severity, int tMs, Double observed, Double threshold, String detail) {
    }

    public record MatchView(UUID matchId, Instant startDate, Integer leaderId, String mapId, Integer outcome,
                            String eventsStatus, int maxSeverity) {
    }

    /** Curva de una métrica: por minuto, la mediana del jugador y la banda de su líder (p10, p50, p90). */
    public record MetricCurve(String metric, List<Point> points) {
    }

    public record Point(int minute, Double player, Double p10, Double p50, Double p90, long samples) {
    }
}
