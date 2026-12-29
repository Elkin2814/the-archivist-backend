package com.thearchivist.api.meta.application.services;

import com.thearchivist.api.leader.domain.enums.Faction;
import com.thearchivist.api.leader.domain.models.LeaderCatalog;
import com.thearchivist.api.meta.domain.models.MetaDimension;
import com.thearchivist.api.meta.domain.models.MetaRows;
import com.thearchivist.api.meta.domain.ports.in.MetaStatsCacheUseCase;
import com.thearchivist.api.meta.domain.ports.in.MetaStatsUseCase;
import com.thearchivist.api.meta.domain.ports.out.MetaStatsRepositoryPort;
import com.thearchivist.api.metadata.domain.models.ObjectKind;
import com.thearchivist.api.metadata.domain.ports.in.GetObjectNamesUseCase;
import com.thearchivist.api.metadata.domain.services.PowerKeys;
import com.thearchivist.api.snapshot.application.SnapshotCache;
import com.thearchivist.api.snapshot.application.SnapshotCache.Query;
import com.thearchivist.api.stats.domain.models.StatsFilter;
import com.thearchivist.api.stats.domain.models.WinRate;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.stream.Collectors;

/**
 * Arma los informes del meta a partir de conteos. Son consultas sobre toda la base: cada informe se sirve desde
 * {@link SnapshotCache} y se recalcula por detrás.
 */
@Service
public class MetaStatsService implements MetaStatsUseCase, MetaStatsCacheUseCase {

    private static final List<String> MATCH_RECORDS = List.of("LONGEST", "FASTEST_WIN", "MOST_POWERS", "UPSET");
    private static final List<String> PLAYER_RECORDS = List.of("WIN_STREAK", "MOST_GAMES", "BEST_WIN_RATE", "MOST_LEADERS");
    /** Una victoria más corta casi siempre es un rival que no cargó o se rindió de entrada, no un récord. */
    private static final int FASTEST_WIN_MIN_SECONDS = 180;
    private static final int TOP = 3;
    private static final long DEFAULT_MIN_MATCHES = 30;

    private final MetaStatsRepositoryPort repository;
    private final GetObjectNamesUseCase objectNames;
    private final SnapshotCache cache;

    public MetaStatsService(MetaStatsRepositoryPort repository, GetObjectNamesUseCase objectNames, SnapshotCache cache) {
        this.repository = repository;
        this.objectNames = objectNames;
        this.cache = cache;
    }

    @Override
    public Overview overview() {
        return cache.get(overviewQuery());
    }

    private Query<Overview> overviewQuery() {
        return query("overview", Overview.class, () -> {
            MetaRows.OverviewRow o = repository.overview();
            List<Activity> activity = repository.matchesPerDay(30).stream()
                    .map(d -> new Activity(d.day(), d.matches())).toList();
            return new Overview(o.matches(), o.participants(), o.trackedPlayers(), o.newest(), o.last7Days(),
                    o.previous7Days(), activity);
        });
    }

    @Override
    public MapsReport maps(StatsFilter filter, long minMatches) {
        return cache.get(mapsQuery(filter, minMatches));
    }

    private Query<MapsReport> mapsQuery(StatsFilter filter, long minMatches) {
        return query("maps", MapsReport.class, () -> {
            List<GroupLine> maps = lines(filter, MetaDimension.MAP, minMatches);
            long total = maps.stream().mapToLong(GroupLine::matches).sum();
            return new MapsReport(total, minMatches, overallFaction(filter, minMatches), maps);
        }, filter, minMatches);
    }

    @Override
    public ModesReport modes(StatsFilter filter, long minMatches) {
        return cache.get(modesQuery(filter, minMatches));
    }

    private Query<ModesReport> modesQuery(StatsFilter filter, long minMatches) {
        return query("modes", ModesReport.class, () -> {
            List<GroupLine> modes = lines(filter, MetaDimension.GAME_MODE, minMatches);
            List<GroupLine> sizes = lines(filter, MetaDimension.TEAM_SIZE, minMatches);
            sizes = sizes.stream().sorted(Comparator.comparing(GroupLine::key)).toList();
            List<GroupLine> playlists = lines(filter, MetaDimension.PLAYLIST, minMatches);
            int bucket = 120;
            List<DurationBucket> durations = repository.durationBuckets(filter, bucket).stream()
                    .map(r -> {
                        int from = Integer.parseInt(r.key());
                        return new DurationBucket(from, from + bucket, r.matches());
                    })
                    .toList();
            long total = modes.stream().mapToLong(GroupLine::matches).sum();
            return new ModesReport(total, minMatches, modes, sizes, playlists, durations);
        }, filter, minMatches);
    }

    @Override
    public PowersReport powers(StatsFilter filter, Integer leaderId, long minMatches) {
        return cache.get(powersQuery(filter, leaderId, minMatches));
    }

    private Query<PowersReport> powersQuery(StatsFilter filter, Integer leaderId, long minMatches) {
        return query("powers", PowersReport.class, () -> {
            Map<Integer, MetaRows.GroupLeaderRow> leaders = new HashMap<>();
            for (MetaRows.GroupLeaderRow r : repository.groupLeaders(filter, MetaDimension.ALL)) leaders.put(r.leaderId(), r);
            // Fuera los efectos internos del juego (pulsos, bonificaciones): el jugador no los lanza.
            List<MetaRows.PowerRow> rows = repository.powers(filter, leaderId).stream()
                    .filter(r -> !PowerKeys.internal(r.powerKey())).toList();
            List<String> keys = rows.stream().map(MetaRows.PowerRow::powerKey).distinct()
                    .flatMap(k -> PowerKeys.lookup(k).stream()).toList();
            Map<String, String> names = objectNames.names(ObjectKind.LEADER_POWER, keys);
            Map<String, String> images = objectNames.images(ObjectKind.LEADER_POWER, keys);

            List<PowerLine> lines = new ArrayList<>();
            for (MetaRows.PowerRow r : rows) {
                MetaRows.GroupLeaderRow base = leaders.get(r.leaderId());
                long leaderMatches = base == null ? 0 : base.matches();
                // Poderes ajenos lanzados por casualidad (menos del 0,5 % de sus partidas): ruido, no parte del líder.
                if (leaderMatches >= 1000 && r.users() * 200 < leaderMatches) continue;
                double leaderRate = base == null ? 0 : new WinRate(base.matches(), base.wins()).ratePct();
                Rate when = Rate.of(r.users(), r.wins(), minMatches);
                lines.add(new PowerLine(r.powerKey(), PowerKeys.withoutLevel(first(names, r.powerKey())), first(images, r.powerKey()),
                        r.leaderId(), r.users(),
                        r.casts(), round1((double) r.casts() / Math.max(1, r.users())),
                        WinRate.pct(leaderMatches == 0 ? 0 : (double) r.users() / leaderMatches),
                        when, leaderRate, round1(when.winRate() - leaderRate)));
            }
            lines.sort(Comparator.comparingInt(PowerLine::leaderId)
                    .thenComparing(Comparator.comparingLong(PowerLine::users).reversed()));
            return new PowersReport(minMatches, lines);
        }, filter, leaderId, minMatches);
    }

    /** La Metadata nombra cada nivel de un poder: sirve el de cualquiera de ellos. */
    private static String first(Map<String, String> byKey, String family) {
        return PowerKeys.lookup(family).stream().map(byKey::get).filter(Objects::nonNull).findFirst().orElse(null);
    }

    @Override
    public SynergyReport synergy(StatsFilter filter, long minMatches) {
        return cache.get(synergyQuery(filter, minMatches));
    }

    private Query<SynergyReport> synergyQuery(StatsFilter filter, long minMatches) {
        return query("synergy", SynergyReport.class, () -> {
            List<ComboLine> duos = repository.duos(filter, false, minMatches).stream()
                    .map(r -> combo(r, minMatches))
                    .sorted(BY_LOW)
                    .toList();
            // Los tríos exactos se repiten mucho menos: se listan desde 5 partidas y el veredicto usa el mínimo normal.
            List<ComboLine> trios = repository.trios(filter, Math.min(5, minMatches), 400).stream()
                    .map(r -> combo(r, minMatches))
                    .sorted(Comparator.comparing((ComboLine c) -> !enough(c.rate()))
                            .thenComparing(c -> enough(c.rate()) ? -c.rate().winRateLow() : -c.rate().matches()))
                    .limit(40)
                    .toList();
            Map<String, List<MetaRows.ComboRow>> byMapRows = repository.duos(filter, true, minMatches).stream()
                    .collect(Collectors.groupingBy(MetaRows.ComboRow::key));
            List<MapCombo> byMap = new ArrayList<>();
            byMapRows.forEach((map, rows) -> rows.stream()
                    .map(r -> combo(r, minMatches))
                    .filter(c -> enough(c.rate()))
                    .min(BY_LOW)
                    .ifPresent(best -> byMap.add(new MapCombo(map, best, rows.size()))));
            byMap.sort(Comparator.comparing(MapCombo::mapId));
            return new SynergyReport(minMatches, duos, trios, byMap);
        }, filter, minMatches);
    }

    @Override
    public RankDistribution rankDistribution(UUID playlistId, int days) {
        return cache.get(ranksQuery(playlistId, days));
    }

    private Query<RankDistribution> ranksQuery(UUID playlistId, int days) {
        return query("ranks", RankDistribution.class, () -> {
            Instant since = Instant.now().minus(days, ChronoUnit.DAYS);
            Map<Integer, List<MetaRows.RankSlotRow>> byDesignation = repository.rankSlots(playlistId, since).stream()
                    .collect(Collectors.groupingBy(MetaRows.RankSlotRow::designation));
            long total = byDesignation.values().stream().flatMap(List::stream).mapToLong(MetaRows.RankSlotRow::slots).sum();
            List<DesignationSlots> lines = new ArrayList<>();
            byDesignation.forEach((designation, rows) -> {
                long slots = rows.stream().mapToLong(MetaRows.RankSlotRow::slots).sum();
                List<TierSlots> tiers = rows.stream()
                        .filter(r -> r.tier() != null)
                        .collect(Collectors.groupingBy(MetaRows.RankSlotRow::tier,
                                Collectors.summingLong(MetaRows.RankSlotRow::slots)))
                        .entrySet().stream()
                        .map(e -> new TierSlots(e.getKey(), e.getValue()))
                        .sorted(Comparator.comparingInt(TierSlots::tier))
                        .toList();
                lines.add(new DesignationSlots(designation, slots, WinRate.pct(total == 0 ? 0 : (double) slots / total), tiers));
            });
            lines.sort(Comparator.comparingInt(DesignationSlots::designation));
            return new RankDistribution(playlistId, days, total, lines);
        }, playlistId, days);
    }

    @Override
    public Records records(UUID playlistId, int days, int limit) {
        return cache.get(recordsQuery(playlistId, days, limit));
    }

    private Query<Records> recordsQuery(UUID playlistId, int days, int limit) {
        return query("records", Records.class, () -> {
            Instant since = Instant.now().minus(days, ChronoUnit.DAYS);
            List<RecordGroup<MatchRecord>> matches = MATCH_RECORDS.stream()
                    .map(kind -> new RecordGroup<>(kind, repository
                            .matchRecords(kind, playlistId, since, FASTEST_WIN_MIN_SECONDS, limit).stream()
                            .map(r -> new MatchRecord(r.matchId(), r.startDate(), r.mapId(), r.playlistId(), r.teamSize(),
                                    r.seconds(), round1(r.value()), r.leaderId(), list(r.winners()), list(r.losers())))
                            .toList()))
                    .toList();
            List<RecordGroup<PlayerRecord>> players = PLAYER_RECORDS.stream()
                    .map(kind -> new RecordGroup<>(kind, repository
                            .playerRecords(kind, playlistId, since, "BEST_WIN_RATE".equals(kind) ? 50 : 20, limit).stream()
                            .map(r -> new PlayerRecord(r.gamertag(), round1(r.value()), r.matches(), r.mainLeaderId()))
                            .toList()))
                    .toList();
            return new Records(playlistId, days, matches, players);
        }, playlistId, days, limit);
    }

    @Override
    public void warmUp() {
        StatsFilter all = new StatsFilter(null, null, null, null, null, null, StatsFilter.DEFAULT_MIN_SECONDS);
        cache.keepWarm(overviewQuery());
        cache.keepWarm(mapsQuery(all, DEFAULT_MIN_MATCHES));
        cache.keepWarm(modesQuery(all, DEFAULT_MIN_MATCHES));
        cache.keepWarm(synergyQuery(all, DEFAULT_MIN_MATCHES));
        cache.keepWarm(ranksQuery(null, 30));
        cache.keepWarm(recordsQuery(null, 90, 5));
        for (LeaderCatalog leader : LeaderCatalog.values()) {
            if (leader.getApiId() != null) cache.keepWarm(powersQuery(all, leader.getApiId(), DEFAULT_MIN_MATCHES));
        }
    }

    // --- piezas comunes ---

    private static final Comparator<ComboLine> BY_LOW = Comparator
            .comparing((ComboLine c) -> !enough(c.rate()))
            .thenComparing(Comparator.comparingDouble((ComboLine c) -> c.rate().winRateLow()).reversed())
            .thenComparing(Comparator.comparingLong((ComboLine c) -> c.rate().matches()).reversed());

    private List<GroupLine> lines(StatsFilter filter, MetaDimension dimension, long minMatches) {
        List<MetaRows.GroupRow> groups = repository.groups(filter, dimension);
        long total = groups.stream().mapToLong(MetaRows.GroupRow::matches).sum();
        Map<String, List<MetaRows.GroupLeaderRow>> leaders = repository.groupLeaders(filter, dimension).stream()
                .collect(Collectors.groupingBy(MetaRows.GroupLeaderRow::key));
        Map<String, MetaRows.FactionRow> factions = repository.factions(filter, dimension, unscIds()).stream()
                .collect(Collectors.toMap(MetaRows.FactionRow::key, f -> f, (a, b) -> a));
        return groups.stream()
                .map(g -> {
                    List<MetaRows.GroupLeaderRow> ls = leaders.getOrDefault(g.key(), List.of());
                    List<LeaderRate> rates = ls.stream()
                            .map(l -> new LeaderRate(l.leaderId(), Rate.of(l.matches(), l.wins(), minMatches)))
                            .toList();
                    List<LeaderRate> best = rates.stream().filter(r -> enough(r.rate()))
                            .sorted(Comparator.comparingDouble((LeaderRate r) -> r.rate().winRateLow()).reversed())
                            .limit(TOP).toList();
                    List<LeaderRate> picked = rates.stream()
                            .sorted(Comparator.comparingLong((LeaderRate r) -> r.rate().matches()).reversed())
                            .limit(TOP).toList();
                    MetaRows.FactionRow f = factions.get(g.key());
                    Rate faction = f == null ? null : Rate.of(f.matches(), f.unscWins(), minMatches);
                    return new GroupLine(g.key(), g.matches(), WinRate.pct(total == 0 ? 0 : (double) g.matches() / total),
                            Math.round(g.avgSeconds()), Math.round(g.medianSeconds()), faction, best, picked);
                })
                .sorted(Comparator.comparingLong(GroupLine::matches).reversed())
                .toList();
    }

    private Rate overallFaction(StatsFilter filter, long minMatches) {
        return repository.factions(filter, MetaDimension.ALL, unscIds()).stream()
                .findFirst()
                .map(f -> Rate.of(f.matches(), f.unscWins(), minMatches))
                .orElse(null);
    }

    private static List<Integer> unscIds() {
        return Arrays.stream(LeaderCatalog.values())
                .filter(l -> l.getFaction() == Faction.UNSC && l.getApiId() != null)
                .map(LeaderCatalog::getApiId)
                .toList();
    }

    private static ComboLine combo(MetaRows.ComboRow row, long minMatches) {
        return new ComboLine(list(row.leaders()), Rate.of(row.matches(), row.wins(), minMatches));
    }

    private static boolean enough(Rate rate) {
        return !WinRate.Verdict.INSUFFICIENT_DATA.name().equals(rate.verdict());
    }

    private static List<Integer> list(int[] values) {
        return Arrays.stream(values).boxed().toList();
    }

    private static double round1(double v) {
        return Math.round(v * 10.0) / 10.0;
    }

    private static <T> Query<T> query(String kind, Class<T> type, Supplier<T> loader, Object... args) {
        return new Query<>(kind, Arrays.asList(args), type, loader);
    }
}
