package com.thearchivist.api.meta.domain.ports.in;

import com.thearchivist.api.stats.domain.models.StatsFilter;
import com.thearchivist.api.stats.domain.models.WinRate;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * Estadísticas del meta que no son de un líder concreto: inicio, mapas, modos, poderes, sinergias, distribución de
 * rangos y récords. Los porcentajes van de 0 a 100 con un decimal y llevan intervalo de Wilson al 95 %.
 */
public interface MetaStatsUseCase {

    /** Win rate con intervalo y veredicto frente al 50 % (INSUFFICIENT_DATA bajo el mínimo de partidas). */
    record Rate(long matches, long wins, double winRate, double winRateLow, double winRateHigh, String confidence,
                String verdict) {

        public static Rate of(long matches, long wins, long minMatches) {
            WinRate wr = new WinRate(matches, wins);
            return new Rate(matches, wins, wr.ratePct(), wr.lowPct(), wr.highPct(), wr.confidence().name(),
                    wr.verdict(minMatches).name());
        }
    }

    record LeaderRate(int leaderId, Rate rate) {}

    record Activity(LocalDate day, long matches) {}

    record Overview(long matches, long participants, long trackedPlayers, Instant newest, long last7Days,
                    long previous7Days, List<Activity> activity) {}

    /** Un valor de un eje (mapa, modo, tamaño de equipo o cola). */
    record GroupLine(String key, long matches, double share, double avgSeconds, double medianSeconds,
                     Rate unscVsBanished, List<LeaderRate> bestLeaders, List<LeaderRate> mostPicked) {}

    record MapsReport(long matches, long minMatches, Rate unscVsBanished, List<GroupLine> maps) {}

    record DurationBucket(int fromSeconds, int toSeconds, long matches) {}

    record ModesReport(long matches, long minMatches, List<GroupLine> gameModes, List<GroupLine> teamSizes,
                       List<GroupLine> playlists, List<DurationBucket> durations) {}

    /**
     * Un poder: {@code usage} = parte de las partidas del líder en que se lanzó al menos una vez; {@code delta} = puntos
     * del win rate cuando se lanza frente al win rate general del líder (las partidas largas lanzan más poderes, así
     * que es una asociación, no causa).
     */
    record PowerLine(String powerKey, String name, String imageUrl, int leaderId, long users, long casts,
                     double castsPerMatch, double usage, Rate whenUsed, double leaderWinRate, double delta) {}

    record PowersReport(long minMatches, List<PowerLine> powers) {}

    record ComboLine(List<Integer> leaders, Rate rate) {}

    record MapCombo(String mapId, ComboLine best, long candidates) {}

    record SynergyReport(long minMatches, List<ComboLine> duos, List<ComboLine> trios, List<MapCombo> byMap) {}

    record TierSlots(int tier, long slots) {}

    record DesignationSlots(int designation, long slots, double share, List<TierSlots> tiers) {}

    record RankDistribution(UUID playlistId, int days, long slots, List<DesignationSlots> designations) {}

    record MatchRecord(UUID matchId, Instant startDate, String mapId, UUID playlistId, Integer teamSize, long seconds,
                       double value, Integer leaderId, List<Integer> winners, List<Integer> losers) {}

    record PlayerRecord(String gamertag, double value, long matches, Integer mainLeaderId) {}

    record RecordGroup<T>(String kind, List<T> entries) {}

    record Records(UUID playlistId, int days, List<RecordGroup<MatchRecord>> matches,
                   List<RecordGroup<PlayerRecord>> players) {}

    Overview overview();

    MapsReport maps(StatsFilter filter, long minMatches);

    ModesReport modes(StatsFilter filter, long minMatches);

    PowersReport powers(StatsFilter filter, Integer leaderId, long minMatches);

    SynergyReport synergy(StatsFilter filter, long minMatches);

    RankDistribution rankDistribution(UUID playlistId, int days);

    Records records(UUID playlistId, int days, int limit);
}
