package com.thearchivist.api.crawler.application.services;

import com.thearchivist.api.config.TtlCache;
import com.thearchivist.api.crawler.domain.enums.CrawlStatus;
import com.thearchivist.api.crawler.domain.models.RankedPlayer;
import com.thearchivist.api.crawler.domain.models.RankedPlaylist;
import com.thearchivist.api.crawler.domain.models.TrackedPlayer;
import com.thearchivist.api.crawler.domain.ports.in.GetRankingsUseCase;
import com.thearchivist.api.crawler.domain.ports.in.RankingCacheUseCase;
import com.thearchivist.api.crawler.domain.ports.out.CrawlQueuePort;
import com.thearchivist.api.crawler.domain.ports.out.LeaderboardRepositoryPort;
import com.thearchivist.api.crawler.domain.ports.out.TrackedRankingPort;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * Clasificación servida desde la base de datos (nunca desde la Halo API en vivo), con una caché corta en memoria:
 * las consultas recorren muchas partidas y la clasificación solo cambia cuando el rastreador guarda datos nuevos.
 * Vencimiento: {@code archivist.rankings.cache.ttl-seconds}, 3 minutos por defecto (0 la desactiva).
 */
@Service
public class RankingService implements GetRankingsUseCase, RankingCacheUseCase {

    private static final Logger log = LoggerFactory.getLogger(RankingService.class);

    /** Valores con los que la pantalla pide la primera página; se precalientan estos para que abrir Rankings sea inmediato. */
    static final int PAGE_SIZE = 50;
    static final int DEFAULT_MIN_MATCHES = 10;
    static final int DEFAULT_ACTIVE_DAYS = 30;

    private final LeaderboardRepositoryPort leaderboards;
    private final CrawlQueuePort queue;
    private final TrackedRankingPort trackedRanking;
    private final TtlCache<List<Object>, Object> cache;

    public RankingService(LeaderboardRepositoryPort leaderboards, CrawlQueuePort queue,
                          TrackedRankingPort trackedRanking,
                          @Value("${archivist.rankings.cache.ttl-seconds:180}") long ttlSeconds) {
        this.leaderboards = leaderboards;
        this.queue = queue;
        this.trackedRanking = trackedRanking;
        this.cache = new TtlCache<>(Duration.ofSeconds(Math.max(0, ttlSeconds)), 300);
    }

    @Override
    public List<RankedPlaylist> playlists() {
        return cached(leaderboards::findPlaylists, "playlists");
    }

    @Override
    public List<RankedPlayer> players(UUID playlistId, int limit, int offset) {
        return cached(() -> leaderboards.findPlayers(playlistId, limit, offset), "players", playlistId, limit, offset);
    }

    @Override
    public long countPlayers(UUID playlistId) {
        return cached(() -> leaderboards.countPlayers(playlistId), "countPlayers", playlistId);
    }

    @Override
    public List<TrackedPlayer> tracked(UUID playlistId, int minMatches, int activeDays, int limit, int offset) {
        return cached(() -> trackedRanking.findTracked(playlistId, minMatches, since(activeDays), limit, offset),
                "tracked", playlistId, minMatches, activeDays, limit, offset);
    }

    @Override
    public long countTracked(UUID playlistId, int minMatches, int activeDays) {
        return cached(() -> trackedRanking.countTracked(playlistId, minMatches, since(activeDays)),
                "countTracked", playlistId, minMatches, activeDays);
    }

    @Override
    public void warmUp() {
        for (RankedPlaylist playlist : playlists()) {
            UUID id = playlist.playlistId();
            try {
                players(id, PAGE_SIZE, 0);
                countPlayers(id);
                tracked(id, DEFAULT_MIN_MATCHES, DEFAULT_ACTIVE_DAYS, PAGE_SIZE, 0);
                countTracked(id, DEFAULT_MIN_MATCHES, DEFAULT_ACTIVE_DAYS);
            } catch (RuntimeException e) {
                log.warn("No se pudo precalentar la clasificación de {}: {}", playlist.name(), e.getMessage());
            }
        }
    }

    @Override
    public int refreshHot() {
        return cache.refreshHot(Duration.ofMinutes(10), 0.6);
    }

    @SuppressWarnings("unchecked")
    private <T> T cached(Supplier<T> loader, Object... key) {
        return (T) cache.get(Arrays.asList(key), (Supplier<Object>) loader);
    }

    private static Instant since(int activeDays) {
        return Instant.now().minus(activeDays, ChronoUnit.DAYS);
    }

    @Override
    public Map<String, Long> queueStatus() {
        Map<CrawlStatus, Long> counts = queue.countByStatus();
        Map<String, Long> result = new LinkedHashMap<>();
        for (CrawlStatus status : CrawlStatus.values()) {
            result.put(status.name(), counts.getOrDefault(status, 0L));
        }
        return result;
    }
}
