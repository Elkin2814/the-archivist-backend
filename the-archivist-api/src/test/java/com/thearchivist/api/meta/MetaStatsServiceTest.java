package com.thearchivist.api.meta;

import com.thearchivist.api.config.ComputeGate;
import com.thearchivist.api.meta.application.services.MetaStatsService;
import com.thearchivist.api.meta.domain.models.MetaDimension;
import com.thearchivist.api.meta.domain.models.MetaRows;
import com.thearchivist.api.meta.domain.ports.in.MetaStatsUseCase;
import com.thearchivist.api.meta.domain.ports.out.MetaStatsRepositoryPort;
import com.thearchivist.api.metadata.domain.models.ObjectKind;
import com.thearchivist.api.metadata.domain.ports.in.GetObjectNamesUseCase;
import com.thearchivist.api.snapshot.InMemorySnapshotStore;
import com.thearchivist.api.snapshot.application.SnapshotCache;
import com.thearchivist.api.stats.domain.models.StatsFilter;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MetaStatsServiceTest {

    private static final StatsFilter ALL = new StatsFilter(null, null, null, null, null, null, 120);
    private static final String FRACTURE = "MP_Fracture";
    private static final String CALDERA = "MP_Caldera";

    /** Base de prueba: dos mapas, tres líderes, parejas y rangos fijos. */
    private static final class FakeRepo implements MetaStatsRepositoryPort {
        int calls;

        public MetaRows.OverviewRow overview() { calls++; return new MetaRows.OverviewRow(10, 40, 3, Instant.now(), 5, 4); }
        public List<MetaRows.DayCount> matchesPerDay(int days) { return List.of(); }
        public List<MetaRows.GroupRow> groups(StatsFilter f, MetaDimension d) {
            calls++;
            return List.of(new MetaRows.GroupRow(CALDERA, 100, 900, 840), new MetaRows.GroupRow(FRACTURE, 300, 1000, 960));
        }
        public List<MetaRows.GroupLeaderRow> groupLeaders(StatsFilter f, MetaDimension d) {
            if (d == MetaDimension.ALL) return List.of(new MetaRows.GroupLeaderRow("all", 5, 1000, 520));
            return List.of(
                    new MetaRows.GroupLeaderRow(FRACTURE, 5, 400, 240),   // 60 %, muestra grande
                    new MetaRows.GroupLeaderRow(FRACTURE, 1, 20, 18),     // 90 % pero pocas partidas
                    new MetaRows.GroupLeaderRow(FRACTURE, 2, 300, 120));  // 40 %
        }
        public List<MetaRows.FactionRow> factions(StatsFilter f, MetaDimension d, List<Integer> unsc) {
            assertTrue(unsc.contains(1) && !unsc.contains(5), "UNSC sale del catálogo");
            return List.of(new MetaRows.FactionRow(d == MetaDimension.ALL ? "all" : FRACTURE, 200, 90));
        }
        public List<MetaRows.GroupRow> durationBuckets(StatsFilter f, int b) { return List.of(new MetaRows.GroupRow("480", 7, 0, 0)); }
        public List<MetaRows.PowerRow> powers(StatsFilter f, Integer leaderId) {
            return List.of(new MetaRows.PowerRow("CovRage_MP", 5, 500, 1500, 300));
        }
        public List<MetaRows.ComboRow> duos(StatsFilter f, boolean byMap, long min) {
            if (byMap) return List.of(new MetaRows.ComboRow(FRACTURE, new int[]{5, 10}, 200, 120),
                    new MetaRows.ComboRow(FRACTURE, new int[]{1, 2}, 200, 90));
            return List.of(new MetaRows.ComboRow("all", new int[]{1, 2}, 400, 200),
                    new MetaRows.ComboRow("all", new int[]{5, 10}, 300, 190));
        }
        public List<MetaRows.ComboRow> trios(StatsFilter f, long min, int limit) {
            return List.of(new MetaRows.ComboRow("all", new int[]{1, 2, 3}, 8, 7), new MetaRows.ComboRow("all", new int[]{4, 5, 6}, 120, 80));
        }
        public List<MetaRows.RankSlotRow> rankSlots(UUID p, Instant since) {
            return List.of(new MetaRows.RankSlotRow(3, 1, 30), new MetaRows.RankSlotRow(3, 2, 20), new MetaRows.RankSlotRow(7, null, 50));
        }
        public List<MetaRows.MatchRecordRow> matchRecords(String k, UUID p, Instant s, int m, int l) { return List.of(); }
        public List<MetaRows.PlayerRecordRow> playerRecords(String k, UUID p, Instant s, int m, int l) {
            return List.of(new MetaRows.PlayerRecordRow("Elkin", 12.0, 80, 5));
        }
    }

    private static final GetObjectNamesUseCase NAMES = new GetObjectNamesUseCase() {
        public Map<String, String> names(ObjectKind kind, Collection<String> keys) { return Map.of("covrage_mp", "Rage"); }
        public Map<String, String> images(ObjectKind kind, Collection<String> keys) { return Map.of(); }
    };

    private final FakeRepo repo = new FakeRepo();
    private final MetaStatsService service = new MetaStatsService(repo, NAMES, new SnapshotCache(
            new InMemorySnapshotStore(), new ComputeGate(3, 8), JsonMapper.builder().build(),
            Duration.ofHours(6), 500, Clock.systemUTC()));

    @Test
    void mapasDeMasAMenosConMejoresLideresConfiables() {
        MetaStatsUseCase.MapsReport report = service.maps(ALL, 30);
        assertEquals(400, report.matches());
        assertEquals(FRACTURE, report.maps().get(0).key());
        assertEquals(75.0, report.maps().get(0).share(), 0.01);
        List<MetaStatsUseCase.LeaderRate> best = report.maps().get(0).bestLeaders();
        assertEquals(5, best.get(0).leaderId());   // el 90 % en 20 partidas no entra
        assertTrue(best.stream().noneMatch(l -> l.leaderId() == 1));
        assertEquals(45.0, report.maps().get(0).unscVsBanished().winRate(), 0.01);
        assertEquals(45.0, report.unscVsBanished().winRate(), 0.01);
    }

    @Test
    void sinergiasOrdenanPorElExtremoBajoYElijenUnaParejaPorMapa() {
        MetaStatsUseCase.SynergyReport report = service.synergy(ALL, 30);
        assertEquals(List.of(5, 10), report.duos().get(0).leaders());
        assertEquals(List.of(4, 5, 6), report.trios().get(0).leaders());   // el de 8 partidas va al final
        assertEquals("INSUFFICIENT_DATA", report.trios().get(1).rate().verdict());
        assertEquals(1, report.byMap().size());
        assertEquals(List.of(5, 10), report.byMap().get(0).best().leaders());
    }

    @Test
    void poderesComparanConElWinRateDelLider() {
        MetaStatsUseCase.PowerLine p = service.powers(ALL, 5, 30).powers().get(0);
        assertEquals("Rage", p.name());
        assertEquals(50.0, p.usage(), 0.01);
        assertEquals(3.0, p.castsPerMatch(), 0.01);
        assertEquals(60.0 - 52.0, p.delta(), 0.01);
    }

    @Test
    void distribucionDeRangosSumaDivisiones() {
        MetaStatsUseCase.RankDistribution d = service.rankDistribution(null, 30);
        assertEquals(100, d.slots());
        assertEquals(3, d.designations().get(0).designation());
        assertEquals(50.0, d.designations().get(0).share(), 0.01);
        assertEquals(2, d.designations().get(0).tiers().size());
        assertTrue(d.designations().get(1).tiers().isEmpty());
    }

    @Test
    void losInformesSeGuardanEnCache() {
        service.overview();
        int before = repo.calls;
        service.overview();
        service.records(null, 90, 5);
        service.records(null, 90, 5);
        assertEquals(before, repo.calls);
        assertEquals(4, service.records(null, 90, 5).players().size());
    }
}
