package com.thearchivist.api.stats.application.services;

import com.thearchivist.api.leader.domain.models.LeaderCatalog;
import com.thearchivist.api.snapshot.application.SnapshotCache;
import com.thearchivist.api.snapshot.application.SnapshotCache.Query;
import com.thearchivist.api.stats.domain.models.StatsFilter;
import com.thearchivist.api.stats.domain.ports.in.GetStatsUseCase;
import com.thearchivist.api.stats.domain.ports.in.StatsCacheUseCase;
import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.function.Supplier;

/**
 * Las estadísticas de líderes cambian muy poco entre una consulta y la siguiente (son decenas de miles de partidas),
 * pero calcularlas cuesta varias consultas sobre toda la base. Esta capa responde con el resultado guardado en
 * {@link SnapshotCache}; el recálculo ocurre por detrás.
 * La clave es la consulta completa (filtros, líder y mínimo de partidas) y NO incluye el idioma: los nombres se
 * traducen después, en el controlador, así que cambiar de idioma no recalcula nada.
 */
@Service
@Primary
public class CachedStatsService implements GetStatsUseCase, StatsCacheUseCase {

    private static final long DEFAULT_MIN_MATCHES = 30;
    /** Las mismas bandas de rango y la misma ventana reciente que pide la pantalla de estadísticas de líderes. */
    private static final int[][] RANK_BANDS = {{1, 3}, {4, 5}, {6, 7}};
    private static final int RECENT_DAYS = 30;

    private final StatsService delegate;
    private final SnapshotCache cache;

    public CachedStatsService(StatsService delegate, SnapshotCache cache) {
        this.delegate = delegate;
        this.cache = cache;
    }

    @Override
    public LeadersReport leaders(StatsFilter filter, long minMatches) {
        return cache.get(leadersQuery(filter, minMatches));
    }

    @Override
    public PairReport matchups(StatsFilter filter, int leaderId, long minMatches) {
        return cache.get(matchupsQuery(filter, leaderId, minMatches));
    }

    @Override
    public PairReport synergies(StatsFilter filter, int leaderId, long minMatches) {
        return cache.get(synergiesQuery(filter, leaderId, minMatches));
    }

    @Override
    public LeaderBreakdown breakdown(StatsFilter filter, int leaderId, long minMatches) {
        return cache.get(breakdownQuery(filter, leaderId, minMatches));
    }

    @Override
    public void warmUp() {
        StatsFilter all = filter(null, null, null);
        cache.keepWarm(leadersQuery(all, DEFAULT_MIN_MATCHES));
        Instant recent = LocalDate.now(ZoneOffset.UTC).minusDays(RECENT_DAYS).atStartOfDay().toInstant(ZoneOffset.UTC);
        cache.keepWarm(leadersQuery(filter(null, null, recent), DEFAULT_MIN_MATCHES));
        for (int[] band : RANK_BANDS) {
            cache.keepWarm(leadersQuery(filter(band[0], band[1], null), DEFAULT_MIN_MATCHES));
        }
        for (LeaderCatalog leader : LeaderCatalog.values()) {
            Integer id = leader.getApiId();
            if (id == null) continue;
            cache.keepWarm(breakdownQuery(all, id, DEFAULT_MIN_MATCHES));
            cache.keepWarm(matchupsQuery(all, id, DEFAULT_MIN_MATCHES));
            cache.keepWarm(synergiesQuery(all, id, DEFAULT_MIN_MATCHES));
        }
    }

    private static StatsFilter filter(Integer minDesignation, Integer maxDesignation, Instant from) {
        return new StatsFilter(null, minDesignation, maxDesignation, null, null, from, StatsFilter.DEFAULT_MIN_SECONDS);
    }

    private Query<LeadersReport> leadersQuery(StatsFilter filter, long minMatches) {
        return query("leaders", LeadersReport.class, () -> delegate.leaders(filter, minMatches), filter, minMatches);
    }

    private Query<PairReport> matchupsQuery(StatsFilter filter, int leaderId, long minMatches) {
        return query("matchups", PairReport.class, () -> delegate.matchups(filter, leaderId, minMatches),
                filter, leaderId, minMatches);
    }

    private Query<PairReport> synergiesQuery(StatsFilter filter, int leaderId, long minMatches) {
        return query("synergies", PairReport.class, () -> delegate.synergies(filter, leaderId, minMatches),
                filter, leaderId, minMatches);
    }

    private Query<LeaderBreakdown> breakdownQuery(StatsFilter filter, int leaderId, long minMatches) {
        return query("breakdown", LeaderBreakdown.class, () -> delegate.breakdown(filter, leaderId, minMatches),
                filter, leaderId, minMatches);
    }

    private static <T> Query<T> query(String kind, Class<T> type, Supplier<T> loader, Object... args) {
        return new Query<>(kind, Arrays.asList(args), type, loader);
    }
}
