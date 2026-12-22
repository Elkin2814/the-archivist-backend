package com.thearchivist.api.crawler.application.services;

import com.thearchivist.api.crawler.domain.models.RankedPlaylist;
import com.thearchivist.api.crawler.domain.ports.out.CrawlQueuePort;
import com.thearchivist.api.crawler.domain.ports.out.LeaderboardRepositoryPort;
import com.thearchivist.api.crawler.domain.ports.out.TrackedRankingPort;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;

class RankingServiceTest {

    private static final UUID RANKED = UUID.randomUUID();
    private static final UUID SOCIAL = UUID.randomUUID();

    /** Llamadas que llegaron "a la base", por método. */
    private final List<String> calls = new ArrayList<>();

    private RankingService service(long ttlSeconds) {
        LeaderboardRepositoryPort leaderboards = (LeaderboardRepositoryPort) Proxy.newProxyInstance(
                getClass().getClassLoader(), new Class<?>[]{LeaderboardRepositoryPort.class}, (p, m, a) -> {
                    calls.add(m.getName());
                    return switch (m.getName()) {
                        case "findPlaylists" -> List.of(
                                new RankedPlaylist(RANKED, "Ranked", UUID.randomUUID(), 250),
                                new RankedPlaylist(SOCIAL, "Social", UUID.randomUUID(), 100));
                        case "findPlayers" -> List.of();
                        case "countPlayers" -> 250L;
                        default -> null;
                    };
                });
        TrackedRankingPort tracked = (TrackedRankingPort) Proxy.newProxyInstance(
                getClass().getClassLoader(), new Class<?>[]{TrackedRankingPort.class}, (p, m, a) -> {
                    calls.add(m.getName());
                    return "findTracked".equals(m.getName()) ? List.of() : 7L;
                });
        CrawlQueuePort queue = (CrawlQueuePort) Proxy.newProxyInstance(
                getClass().getClassLoader(), new Class<?>[]{CrawlQueuePort.class}, (p, m, a) -> null);
        return new RankingService(leaderboards, queue, tracked, ttlSeconds);
    }

    private long count(String method) {
        return calls.stream().filter(method::equals).count();
    }

    @Test
    void repeatedRequestsHitTheDatabaseOnce() {
        RankingService service = service(120);
        for (int i = 0; i < 5; i++) {
            service.playlists();
            service.players(RANKED, 50, 0);
            service.countPlayers(RANKED);
            service.tracked(RANKED, 10, 30, 50, 0);
            service.countTracked(RANKED, 10, 30);
        }
        assertEquals(1, count("findPlaylists"));
        assertEquals(1, count("findPlayers"));
        assertEquals(1, count("countPlayers"));
        assertEquals(1, count("findTracked"));
        assertEquals(1, count("countTracked"));
    }

    @Test
    void eachPageAndFilterIsCachedSeparately() {
        RankingService service = service(120);
        service.players(RANKED, 50, 0);
        service.players(RANKED, 50, 50);
        service.players(SOCIAL, 50, 0);
        service.tracked(RANKED, 10, 30, 50, 0);
        service.tracked(RANKED, 20, 30, 50, 0);
        assertEquals(3, count("findPlayers"));
        assertEquals(2, count("findTracked"));
    }

    @Test
    void aZeroTtlTurnsTheCacheOff() {
        RankingService service = service(0);
        service.players(RANKED, 50, 0);
        service.players(RANKED, 50, 0);
        assertEquals(2, count("findPlayers"));
    }

    @Test
    void warmUpLoadsTheFirstPageOfEveryQueueWithTheScreenDefaults() {
        RankingService service = service(120);
        service.warmUp();
        calls.clear();
        // La pantalla pide estos mismos valores: ya no llegan a la base.
        for (UUID id : List.of(RANKED, SOCIAL)) {
            service.players(id, 50, 0);
            service.countPlayers(id);
            service.tracked(id, 10, 30, 50, 0);
            service.countTracked(id, 10, 30);
        }
        service.playlists();
        assertEquals(List.of(), calls);
    }
}
