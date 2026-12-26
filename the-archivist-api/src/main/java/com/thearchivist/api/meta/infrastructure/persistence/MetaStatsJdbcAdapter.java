package com.thearchivist.api.meta.infrastructure.persistence;

import com.thearchivist.api.meta.domain.models.MetaDimension;
import com.thearchivist.api.meta.domain.models.MetaRows;
import com.thearchivist.api.meta.domain.ports.out.MetaStatsRepositoryPort;
import com.thearchivist.api.stats.domain.models.StatsFilter;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

import static com.thearchivist.api.stats.infrastructure.persistence.StatsJdbcAdapter.bind;
import static com.thearchivist.api.stats.infrastructure.persistence.StatsJdbcAdapter.conditions;

/**
 * SQL del meta. Todo sale de {@code v_valid_participants} (matchmaking válido, humanos, con ganador), salvo los récords
 * de jugador, que usan {@code player_matches} igual que la clasificación propia. Las expresiones de agrupación vienen
 * de {@link MetaDimension} y los ids de líder del catálogo: nada de la petición se concatena al SQL.
 */
@Component
public class MetaStatsJdbcAdapter implements MetaStatsRepositoryPort {

    private static final String V = "the_archivist.v_valid_participants";

    private final JdbcClient jdbc;

    public MetaStatsJdbcAdapter(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    @Transactional(readOnly = true)
    public MetaRows.OverviewRow overview() {
        return jdbc.sql("""
                        SELECT (SELECT count(DISTINCT match_id) FROM %1$s) AS matches,
                               (SELECT count(*) FROM %1$s) AS participants,
                               (SELECT count(DISTINCT player_id) FROM the_archivist.player_matches) AS tracked,
                               (SELECT max(start_date) FROM %1$s) AS newest,
                               (SELECT count(DISTINCT match_id) FROM %1$s WHERE start_date >= now() - interval '7 days') AS last7,
                               (SELECT count(DISTINCT match_id) FROM %1$s
                                 WHERE start_date >= now() - interval '14 days'
                                   AND start_date < now() - interval '7 days') AS prev7
                        """.formatted(V))
                .query((rs, i) -> new MetaRows.OverviewRow(rs.getLong("matches"), rs.getLong("participants"),
                        rs.getLong("tracked"), instant(rs.getTimestamp("newest")), rs.getLong("last7"),
                        rs.getLong("prev7")))
                .single();
    }

    @Override
    @Transactional(readOnly = true)
    public List<MetaRows.DayCount> matchesPerDay(int days) {
        return jdbc.sql("""
                        SELECT (start_date AT TIME ZONE 'UTC')::date AS day, count(DISTINCT match_id) AS matches
                        FROM %s
                        WHERE start_date >= now() - make_interval(days => :days)
                        GROUP BY 1 ORDER BY 1
                        """.formatted(V))
                .param("days", days)
                .query((rs, i) -> new MetaRows.DayCount(rs.getObject("day", java.time.LocalDate.class), rs.getLong("matches")))
                .list();
    }

    @Override
    @Transactional(readOnly = true)
    public List<MetaRows.GroupRow> groups(StatsFilter f, MetaDimension dimension) {
        String k = dimension.expression();
        return bind(jdbc.sql("""
                WITH m AS (SELECT DISTINCT a.match_id, %s AS k, a.match_seconds FROM %s a WHERE %s)
                SELECT k, count(*) AS matches, avg(match_seconds) AS avg_s,
                       percentile_cont(0.5) WITHIN GROUP (ORDER BY match_seconds) AS med_s
                FROM m WHERE k IS NOT NULL GROUP BY k
                """.formatted(k, V, conditions(f))), f)
                .query((rs, i) -> new MetaRows.GroupRow(rs.getString("k"), rs.getLong("matches"),
                        rs.getDouble("avg_s"), rs.getDouble("med_s")))
                .list();
    }

    @Override
    @Transactional(readOnly = true)
    public List<MetaRows.GroupLeaderRow> groupLeaders(StatsFilter f, MetaDimension dimension) {
        String k = dimension.expression();
        return bind(jdbc.sql("""
                SELECT %1$s AS k, a.leader_id, count(*) AS matches, count(*) FILTER (WHERE a.won) AS wins
                FROM %2$s a WHERE %1$s IS NOT NULL AND %3$s
                GROUP BY 1, 2
                """.formatted(k, V, conditions(f))), f)
                .query((rs, i) -> new MetaRows.GroupLeaderRow(rs.getString("k"), rs.getInt("leader_id"),
                        rs.getLong("matches"), rs.getLong("wins")))
                .list();
    }

    @Override
    @Transactional(readOnly = true)
    public List<MetaRows.FactionRow> factions(StatsFilter f, MetaDimension dimension, List<Integer> unscLeaderIds) {
        if (unscLeaderIds.isEmpty()) return List.of();
        String unsc = unscLeaderIds.stream().map(String::valueOf).collect(Collectors.joining(","));
        return bind(jdbc.sql("""
                WITH t AS (
                    SELECT a.match_id, a.team_id, max(%1$s) AS k,
                           bool_and(a.leader_id IN (%2$s)) AS all_unsc,
                           bool_and(a.leader_id NOT IN (%2$s)) AS all_banished,
                           bool_or(a.won) AS won
                    FROM %3$s a WHERE %4$s
                    GROUP BY a.match_id, a.team_id
                )
                , p AS (
                    SELECT match_id, max(k) AS k, count(*) AS teams, bool_or(all_unsc) AS has_unsc,
                           bool_or(all_banished) AS has_banished, bool_or(all_unsc AND won) AS unsc_won
                    FROM t GROUP BY match_id
                )
                SELECT k, count(*) AS matches, count(*) FILTER (WHERE unsc_won) AS unsc_wins
                FROM p WHERE teams = 2 AND has_unsc AND has_banished AND k IS NOT NULL
                GROUP BY k
                """.formatted(dimension.expression(), unsc, V, conditions(f))), f)
                .query((rs, i) -> new MetaRows.FactionRow(rs.getString("k"), rs.getLong("matches"), rs.getLong("unsc_wins")))
                .list();
    }

    @Override
    @Transactional(readOnly = true)
    public List<MetaRows.GroupRow> durationBuckets(StatsFilter f, int bucketSeconds) {
        return bind(jdbc.sql("""
                WITH m AS (SELECT DISTINCT a.match_id, a.match_seconds FROM %s a WHERE %s)
                SELECT (LEAST(match_seconds, 3599) / :bucket) * :bucket AS k, count(*) AS matches
                FROM m GROUP BY 1 ORDER BY 1
                """.formatted(V, conditions(f))), f)
                .param("bucket", bucketSeconds)
                .query((rs, i) -> new MetaRows.GroupRow(rs.getString("k"), rs.getLong("matches"), 0, 0))
                .list();
    }

    @Override
    @Transactional(readOnly = true)
    public List<MetaRows.PowerRow> powers(StatsFilter f, Integer leaderId) {
        // Los niveles de un poder ("...1_MP", "...2_MP") se juntan en su familia (ver PowerKeys) y cada jugador cuenta una vez
        // por partida. Las claves distintas se sacan saltando por el índice: son unas 200 entre millones de filas.
        JdbcClient.StatementSpec spec = bind(jdbc.sql("""
                WITH RECURSIVE keys AS (
                    (SELECT power_key FROM the_archivist.match_participant_powers ORDER BY power_key LIMIT 1)
                    UNION ALL
                    SELECT (SELECT p.power_key FROM the_archivist.match_participant_powers p
                            WHERE p.power_key > k.power_key ORDER BY p.power_key LIMIT 1)
                    FROM keys k WHERE k.power_key IS NOT NULL
                ), fam AS (
                    SELECT power_key, regexp_replace(regexp_replace(lower(power_key), '_mp$', ''), '_?[0-9]+$', '') AS family
                    FROM keys WHERE power_key IS NOT NULL
                ), used AS (
                    SELECT f.family, a.leader_id, a.match_id, a.player_index, sum(pw.times_cast) AS casts, bool_or(a.won) AS won
                    FROM %s a
                    JOIN the_archivist.match_participant_powers pw
                      ON pw.match_id = a.match_id AND pw.player_index = a.player_index
                    JOIN fam f ON f.power_key = pw.power_key
                    WHERE pw.times_cast > 0 AND %s%s
                    GROUP BY f.family, a.leader_id, a.match_id, a.player_index
                )
                SELECT family, leader_id, count(*) AS users, sum(casts) AS casts, count(*) FILTER (WHERE won) AS wins
                FROM used GROUP BY family, leader_id
                """.formatted(V, conditions(f), leaderId == null ? "" : " AND a.leader_id = :leaderId")), f);
        if (leaderId != null) spec = spec.param("leaderId", leaderId);
        return spec.query((rs, i) -> new MetaRows.PowerRow(rs.getString("family"), rs.getInt("leader_id"),
                        rs.getLong("users"), rs.getLong("casts"), rs.getLong("wins")))
                .list();
    }

    @Override
    @Transactional(readOnly = true)
    public List<MetaRows.ComboRow> duos(StatsFilter f, boolean byMap, long minMatches) {
        return bind(jdbc.sql("""
                SELECT %s AS k, LEAST(a.leader_id, b.leader_id) AS l1, GREATEST(a.leader_id, b.leader_id) AS l2,
                       count(*) AS matches, count(*) FILTER (WHERE a.won) AS wins
                FROM %s a
                JOIN %s b ON b.match_id = a.match_id AND b.team_id = a.team_id AND b.player_index > a.player_index
                WHERE %s
                GROUP BY 1, 2, 3
                HAVING count(*) >= :minMatches
                """.formatted(byMap ? "a.map_id" : "'all'", V, V, conditions(f))), f)
                .param("minMatches", minMatches)
                .query((rs, i) -> new MetaRows.ComboRow(rs.getString("k"),
                        new int[]{rs.getInt("l1"), rs.getInt("l2")}, rs.getLong("matches"), rs.getLong("wins")))
                .list();
    }

    @Override
    @Transactional(readOnly = true)
    public List<MetaRows.ComboRow> trios(StatsFilter f, long minMatches, int limit) {
        return bind(jdbc.sql("""
                WITH t AS (
                    SELECT a.match_id, a.team_id, array_agg(a.leader_id ORDER BY a.leader_id) AS ls,
                           bool_or(a.won) AS won, count(*) AS n
                    FROM %s a WHERE a.team_size = 3 AND %s
                    GROUP BY a.match_id, a.team_id
                )
                SELECT ls[1] AS l1, ls[2] AS l2, ls[3] AS l3, count(*) AS matches, count(*) FILTER (WHERE won) AS wins
                FROM t WHERE n = 3
                GROUP BY 1, 2, 3
                HAVING count(*) >= :minMatches
                ORDER BY count(*) DESC
                LIMIT :limit
                """.formatted(V, conditions(f))), f)
                .param("minMatches", minMatches)
                .param("limit", limit)
                .query((rs, i) -> new MetaRows.ComboRow("all",
                        new int[]{rs.getInt("l1"), rs.getInt("l2"), rs.getInt("l3")}, rs.getLong("matches"),
                        rs.getLong("wins")))
                .list();
    }

    @Override
    @Transactional(readOnly = true)
    public List<MetaRows.RankSlotRow> rankSlots(UUID playlistId, Instant since) {
        JdbcClient.StatementSpec spec = jdbc.sql("""
                SELECT a.csr_designation_before AS d,
                       CASE WHEN a.csr_designation_before BETWEEN 1 AND 5 THEN a.csr_tier_before END AS t,
                       count(*) AS slots
                FROM %s a
                WHERE a.csr_designation_before IS NOT NULL AND a.start_date >= :since%s
                GROUP BY 1, 2
                """.formatted(V, playlistId == null ? "" : " AND a.playlist_id = :playlist"))
                .param("since", Timestamp.from(since));
        if (playlistId != null) spec = spec.param("playlist", playlistId);
        return spec.query((rs, i) -> new MetaRows.RankSlotRow(rs.getInt("d"), intOrNull(rs, "t"), rs.getLong("slots")))
                .list();
    }

    @Override
    @Transactional(readOnly = true)
    public List<MetaRows.MatchRecordRow> matchRecords(String kind, UUID playlistId, Instant since, int minSeconds,
                                                      int limit) {
        String where = "a.start_date >= :since" + (playlistId == null ? "" : " AND a.playlist_id = :playlist");
        String sql = switch (kind) {
            case "LONGEST" -> """
                    SELECT a.match_id, max(a.match_seconds)::float8 AS value, NULL::int AS leader_id
                    FROM %s a WHERE %s GROUP BY a.match_id ORDER BY value DESC LIMIT :limit""";
            case "FASTEST_WIN" -> """
                    SELECT a.match_id, max(a.match_seconds)::float8 AS value, NULL::int AS leader_id
                    FROM %s a WHERE %s AND a.match_seconds >= :minSeconds
                    GROUP BY a.match_id ORDER BY value ASC LIMIT :limit""";
            case "MOST_POWERS" -> """
                    SELECT a.match_id, sum(pw.times_cast)::float8 AS value, a.leader_id
                    FROM %s a JOIN the_archivist.match_participant_powers pw
                      ON pw.match_id = a.match_id AND pw.player_index = a.player_index
                    WHERE %s GROUP BY a.match_id, a.player_index, a.leader_id ORDER BY value DESC LIMIT :limit""";
            case "UPSET" -> """
                    WITH t AS (SELECT a.match_id, a.team_id, bool_or(a.won) AS won, avg(a.mmr_before) AS mmr,
                                      count(a.mmr_before) AS n, count(*) AS c
                               FROM %s a WHERE %s GROUP BY a.match_id, a.team_id)
                    , p AS (SELECT match_id, count(*) AS teams, bool_and(n = c) AS complete,
                                      max(mmr) FILTER (WHERE NOT won) - max(mmr) FILTER (WHERE won) AS gap
                               FROM t GROUP BY match_id)
                    SELECT match_id, gap::float8 AS value, NULL::int AS leader_id
                    FROM p WHERE teams = 2 AND complete AND gap IS NOT NULL
                    ORDER BY value DESC LIMIT :limit""";
            default -> throw new IllegalArgumentException("Récord desconocido: " + kind);
        };
        JdbcClient.StatementSpec spec = jdbc.sql(sql.formatted(V, where))
                .param("since", Timestamp.from(since)).param("limit", limit);
        if (playlistId != null) spec = spec.param("playlist", playlistId);
        if (sql.contains(":minSeconds")) spec = spec.param("minSeconds", minSeconds);
        record Hit(UUID matchId, double value, Integer leaderId) {}
        List<Hit> hits = spec.query((rs, i) -> new Hit(rs.getObject("match_id", UUID.class), rs.getDouble("value"),
                intOrNull(rs, "leader_id"))).list();
        if (hits.isEmpty()) return List.of();

        // Datos de cada partida y líderes de cada equipo (sin gamertags).
        record Info(Instant start, String map, UUID playlist, Integer size, long seconds,
                    List<Integer> winners, List<Integer> losers) {}
        Map<UUID, Info> info = new HashMap<>();
        jdbc.sql("""
                        SELECT a.match_id, a.start_date, a.map_id, a.playlist_id, a.team_size, a.match_seconds,
                               a.won, a.leader_id
                        FROM %s a WHERE a.match_id IN (:ids) ORDER BY a.player_index
                        """.formatted(V))
                .param("ids", hits.stream().map(Hit::matchId).distinct().toList())
                .query((ResultSet rs) -> {
                    UUID id = rs.getObject("match_id", UUID.class);
                    Info row = info.computeIfAbsent(id, x -> {
                        try {
                            return new Info(instant(rs.getTimestamp("start_date")), rs.getString("map_id"),
                                    rs.getObject("playlist_id", UUID.class), intOrNull(rs, "team_size"),
                                    rs.getLong("match_seconds"), new ArrayList<>(), new ArrayList<>());
                        } catch (SQLException e) {
                            throw new IllegalStateException(e);
                        }
                    });
                    (rs.getBoolean("won") ? row.winners() : row.losers()).add(rs.getInt("leader_id"));
                });
        List<MetaRows.MatchRecordRow> out = new ArrayList<>();
        for (Hit h : hits) {
            Info i = info.get(h.matchId());
            if (i == null) continue;
            out.add(new MetaRows.MatchRecordRow(h.matchId(), i.start(), i.map(), i.playlist(), i.size(), i.seconds(),
                    h.value(), h.leaderId(), ints(i.winners()), ints(i.losers())));
        }
        return out;
    }

    @Override
    @Transactional(readOnly = true)
    public List<MetaRows.PlayerRecordRow> playerRecords(String kind, UUID playlistId, Instant since, int minMatches,
                                                        int limit) {
        String base = """
                WITH b AS (
                    SELECT pm.player_id, pm.leader_id, pm.outcome, m.start_date
                    FROM the_archivist.player_matches pm
                    JOIN the_archivist.matches m ON m.match_id = pm.match_id
                    WHERE m.match_type = 3 AND (m.result_status IS NULL OR m.result_status = 'VALID')
                      AND pm.outcome IN (1, 2) AND m.start_date >= :since%s
                      AND NOT EXISTS (SELECT 1 FROM the_archivist.playlists pl
                                      WHERE pl.playlist_id = m.playlist_id AND pl.is_pve)
                ), totals AS (
                    SELECT player_id, count(*) AS matches, count(*) FILTER (WHERE outcome = 1) AS wins,
                           count(DISTINCT leader_id) AS leaders
                    FROM b GROUP BY player_id
                ), main AS (
                    SELECT DISTINCT ON (player_id) player_id, leader_id
                    FROM b GROUP BY player_id, leader_id ORDER BY player_id, count(*) DESC, leader_id
                )
                """.formatted(playlistId == null ? "" : " AND m.playlist_id = :playlist");
        String metric = switch (kind) {
            case "WIN_STREAK" -> """
                    , s AS (SELECT player_id, outcome,
                                   row_number() OVER (PARTITION BY player_id ORDER BY start_date)
                                 - row_number() OVER (PARTITION BY player_id, outcome ORDER BY start_date) AS grp
                            FROM b),
                      v AS (SELECT player_id, max(n) AS value
                            FROM (SELECT player_id, count(*) AS n FROM s WHERE outcome = 1 GROUP BY player_id, grp) x
                            GROUP BY player_id)""";
            case "MOST_GAMES" -> ", v AS (SELECT player_id, matches AS value FROM totals)";
            case "MOST_LEADERS" -> ", v AS (SELECT player_id, leaders AS value FROM totals WHERE matches >= :minMatches)";
            // Extremo bajo del intervalo de Wilson al 95 %, en porcentaje: premia a quien sostiene el % con muchas partidas.
            case "BEST_WIN_RATE" -> """
                    , v AS (SELECT player_id,
                                   100.0 * ((wins::float8 / matches) + 1.9208 / matches
                                     - 1.96 * sqrt((wins::float8 / matches) * (1 - wins::float8 / matches) / matches
                                                   + 0.9604 / (matches::float8 * matches)))
                                   / (1 + 3.8416 / matches) AS value
                            FROM totals WHERE matches >= :minMatches)""";
            default -> throw new IllegalArgumentException("Récord desconocido: " + kind);
        };
        JdbcClient.StatementSpec spec = jdbc.sql(base + metric + """

                        SELECT pl.gamer_tag, v.value::float8 AS value, t.matches, mn.leader_id
                        FROM v JOIN totals t ON t.player_id = v.player_id
                        JOIN the_archivist.players pl ON pl.id = v.player_id
                        LEFT JOIN main mn ON mn.player_id = v.player_id
                        ORDER BY v.value DESC, t.matches DESC, pl.gamer_tag
                        LIMIT :limit
                        """)
                .param("since", Timestamp.from(since)).param("limit", limit);
        if (playlistId != null) spec = spec.param("playlist", playlistId);
        if (metric.contains(":minMatches")) spec = spec.param("minMatches", minMatches);
        return spec.query((rs, i) -> new MetaRows.PlayerRecordRow(rs.getString("gamer_tag"), rs.getDouble("value"),
                        rs.getLong("matches"), intOrNull(rs, "leader_id")))
                .list();
    }

    private static int[] ints(List<Integer> list) {
        return list.stream().mapToInt(Integer::intValue).toArray();
    }

    private static Integer intOrNull(ResultSet rs, String column) throws SQLException {
        int v = rs.getInt(column);
        return rs.wasNull() ? null : v;
    }

    private static Instant instant(Timestamp ts) {
        return ts == null ? null : ts.toInstant();
    }
}
