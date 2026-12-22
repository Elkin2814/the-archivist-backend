package com.thearchivist.api.meta.domain.models;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/** Filas crudas que entrega la base (conteos); el servicio las convierte en porcentajes con intervalo. */
public final class MetaRows {

    private MetaRows() {}

    /** Partidas distintas de un valor del eje, con duración media y mediana (segundos). */
    public record GroupRow(String key, long matches, double avgSeconds, double medianSeconds) {}

    /** Puestos de jugador y victorias de un líder dentro de un valor del eje. */
    public record GroupLeaderRow(String key, int leaderId, long matches, long wins) {}

    /** Partidas UNSC contra Desterrados (equipos de una sola facción) y cuántas ganó UNSC. */
    public record FactionRow(String key, long matches, long unscWins) {}

    /** Partidas por día (para la actividad reciente). */
    public record DayCount(LocalDate day, long matches) {}

    /** Totales de la base para el inicio. */
    public record OverviewRow(long matches, long participants, long trackedPlayers, Instant newest,
                              long last7Days, long previous7Days) {}

    /** Un poder de líder: jugadores que lo lanzaron al menos una vez, lanzamientos totales y victorias. */
    public record PowerRow(String powerKey, int leaderId, long users, long casts, long wins) {}

    /** Una pareja o trío de líderes del mismo equipo (ids ordenados de menor a mayor). */
    public record ComboRow(String key, int[] leaders, long matches, long wins) {}

    /** Puestos de jugador por rango CSR al empezar la partida. */
    public record RankSlotRow(int designation, Integer tier, long slots) {}

    /** Récord de una partida (sin gamertags). */
    public record MatchRecordRow(UUID matchId, Instant startDate, String mapId, UUID playlistId, Integer teamSize,
                                 long seconds, double value, Integer leaderId, int[] winners,
                                 int[] losers) {}

    /** Récord de un jugador rastreado (los mismos que ya aparecen en la clasificación propia). */
    public record PlayerRecordRow(String gamertag, double value, long matches, Integer mainLeaderId) {}
}
