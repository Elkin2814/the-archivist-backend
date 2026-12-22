package com.thearchivist.api.meta.domain.ports.out;

import com.thearchivist.api.meta.domain.models.MetaDimension;
import com.thearchivist.api.meta.domain.models.MetaRows;
import com.thearchivist.api.stats.domain.models.StatsFilter;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Consultas del meta sobre la capa permanente (partidas válidas, sin gamertags) y récords de jugadores rastreados. */
public interface MetaStatsRepositoryPort {

    MetaRows.OverviewRow overview();

    List<MetaRows.DayCount> matchesPerDay(int days);

    List<MetaRows.GroupRow> groups(StatsFilter filter, MetaDimension dimension);

    List<MetaRows.GroupLeaderRow> groupLeaders(StatsFilter filter, MetaDimension dimension);

    /** Partidas entre un equipo solo UNSC y uno solo de Desterrados, por valor del eje. */
    List<MetaRows.FactionRow> factions(StatsFilter filter, MetaDimension dimension, List<Integer> unscLeaderIds);

    /** Cantidad de partidas por tramo de duración ({@code bucketSeconds}), en todo el filtro. */
    List<MetaRows.GroupRow> durationBuckets(StatsFilter filter, int bucketSeconds);

    List<MetaRows.PowerRow> powers(StatsFilter filter, Integer leaderId);

    /** Parejas del mismo equipo; con {@code byMap} la clave es el mapa (si no, "all"). */
    List<MetaRows.ComboRow> duos(StatsFilter filter, boolean byMap, long minMatches);

    /** Equipos completos de 3v3. */
    List<MetaRows.ComboRow> trios(StatsFilter filter, long minMatches, int limit);

    List<MetaRows.RankSlotRow> rankSlots(UUID playlistId, Instant since);

    /** Récords de partida: {@code kind} = LONGEST, FASTEST_WIN, MOST_POWERS, UPSET. */
    List<MetaRows.MatchRecordRow> matchRecords(String kind, UUID playlistId, Instant since, int minSeconds, int limit);

    /** Récords de jugador: {@code kind} = WIN_STREAK, MOST_GAMES, BEST_WIN_RATE, MOST_LEADERS. */
    List<MetaRows.PlayerRecordRow> playerRecords(String kind, UUID playlistId, Instant since, int minMatches, int limit);
}
