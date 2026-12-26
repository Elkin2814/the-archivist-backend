package com.thearchivist.api.stats.application.services;

import com.thearchivist.api.config.ComputeGate;
import com.thearchivist.api.config.TtlCache;
import com.thearchivist.api.leader.domain.models.LeaderCatalog;
import com.thearchivist.api.stats.domain.models.StatsFilter;
import com.thearchivist.api.stats.domain.ports.in.GetStatsUseCase;
import com.thearchivist.api.stats.domain.ports.in.StatsCacheUseCase;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Service;

import java.time.Duration;

/**
 * Las estadísticas de líderes cambian muy poco entre una consulta y la siguiente (son decenas de miles de partidas),
 * pero calcularlas cuesta varias consultas sobre toda la base. Esta capa guarda cada resultado
 * {@code archivist.stats.cache.ttl-seconds} (5 minutos por defecto) y lo entrega sin tocar la base de datos.
 * La clave es la consulta completa (filtros, líder y mínimo de partidas) y NO incluye el idioma: los nombres se
 * traducen después, en el controlador, así que cambiar de idioma no recalcula nada.
 * Con {@code ttl-seconds=0} la caché queda desactivada.
 */
@Service
@Primary
public class CachedStatsService implements GetStatsUseCase, StatsCacheUseCase {

    private static final Logger log = LoggerFactory.getLogger(CachedStatsService.class);

    /** Qué consulta es: el tipo, los filtros, el líder (0 si no aplica) y el mínimo de partidas. */
    private record Key(String kind, StatsFilter filter, int leaderId, long minMatches) {}

    /** Se refrescan por adelantado las consultas vistas en los últimos 10 minutos. */
    private static final Duration HOT_WINDOW = Duration.ofMinutes(10);
    /** ...cuando ya pasó el 60 % de su tiempo de vida. */
    private static final double REFRESH_AFTER = 0.6;

    private static final long DEFAULT_MIN_MATCHES = 30;

    private final StatsService delegate;
    private final TtlCache<Key, Object> cache;
    private final ComputeGate gate;

    public CachedStatsService(StatsService delegate, ComputeGate gate,
                              @Value("${archivist.stats.cache.ttl-seconds:300}") long ttlSeconds,
                              @Value("${archivist.stats.cache.max-entries:2000}") int maxEntries) {
        this.delegate = delegate;
        this.gate = gate;
        this.cache = new TtlCache<>(Duration.ofSeconds(Math.max(0, ttlSeconds)), maxEntries);
    }

    @Override
    public LeadersReport leaders(StatsFilter filter, long minMatches) {
        return cached(new Key("leaders", filter, 0, minMatches), () -> delegate.leaders(filter, minMatches));
    }

    @Override
    public PairReport matchups(StatsFilter filter, int leaderId, long minMatches) {
        return cached(new Key("matchups", filter, leaderId, minMatches), () -> delegate.matchups(filter, leaderId, minMatches));
    }

    @Override
    public PairReport synergies(StatsFilter filter, int leaderId, long minMatches) {
        return cached(new Key("synergies", filter, leaderId, minMatches), () -> delegate.synergies(filter, leaderId, minMatches));
    }

    @Override
    public LeaderBreakdown breakdown(StatsFilter filter, int leaderId, long minMatches) {
        return cached(new Key("breakdown", filter, leaderId, minMatches), () -> delegate.breakdown(filter, leaderId, minMatches));
    }

    @Override
    public void warmUp() {
        StatsFilter all = new StatsFilter(null, null, null, null, null, null, StatsFilter.DEFAULT_MIN_SECONDS);
        int calls = 0;
        try {
            leaders(all, DEFAULT_MIN_MATCHES);
            calls++;
        } catch (RuntimeException e) {
            log.warn("Caché de estadísticas: no se pudo precalcular la tabla de líderes: {}", e.getMessage());
        }
        for (LeaderCatalog leader : LeaderCatalog.values()) {
            Integer id = leader.getApiId();
            if (id == null) continue;
            try {
                breakdown(all, id, DEFAULT_MIN_MATCHES);
                matchups(all, id, DEFAULT_MIN_MATCHES);
                synergies(all, id, DEFAULT_MIN_MATCHES);
                calls += 3;
            } catch (RuntimeException e) {
                log.warn("Caché de estadísticas: no se pudo precalcular {}: {}", leader.name(), e.getMessage());
            }
        }
        log.info("Caché de estadísticas precalentada: {} consultas", calls);
    }

    @Override
    public int refreshHot() {
        return cache.refreshHot(HOT_WINDOW, REFRESH_AFTER);
    }

    @SuppressWarnings("unchecked")
    private <T> T cached(Key key, java.util.function.Supplier<T> loader) {
        return (T) cache.get(key, gate.guard((java.util.function.Supplier<Object>) loader));
    }
}
