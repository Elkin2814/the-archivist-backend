package com.thearchivist.api.integrity.infrastructure.persistence;

import com.thearchivist.api.integrity.domain.models.Detector;
import com.thearchivist.api.integrity.domain.models.IntegrityFlag;
import com.thearchivist.api.integrity.domain.models.IntegrityOverview;
import com.thearchivist.api.integrity.domain.models.MatchEventsAnalysis;
import com.thearchivist.api.integrity.domain.models.MinuteSnapshot;
import com.thearchivist.api.integrity.domain.models.PlayerItem;
import com.thearchivist.api.integrity.domain.models.PowerCast;
import com.thearchivist.api.integrity.domain.ports.out.IntegrityRepositoryPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;

/** Tablas de V8 (eventos resumidos y señales de "Juego limpio"). Nada de esto guarda gamertags. */
@Component
public class IntegrityJdbcAdapter implements IntegrityRepositoryPort {

    private static final String S = "the_archivist.";
    /** Columnas permitidas para la curva (se interpolan en el SQL, por eso se validan). */
    private static final Set<String> METRIC_COLUMNS = Set.of("supply", "energy", "total_supply", "total_energy",
            "population", "population_cap", "tech_level", "command_points", "command_xp", "units_trained",
            "powers_cast");

    private final JdbcClient jdbc;
    private final JdbcTemplate template;

    public IntegrityJdbcAdapter(JdbcClient jdbc, JdbcTemplate template) {
        this.jdbc = jdbc;
        this.template = template;
    }

    @Override
    public List<UUID> findMatchesPendingEvents(int limit, int maxAttempts) {
        return jdbc.sql("""
                        SELECT m.match_id
                        FROM the_archivist.matches m
                        WHERE m.result_status = 'VALID'
                          AND m.match_type = 3
                          AND NOT EXISTS (SELECT 1 FROM the_archivist.playlists pl
                                          WHERE pl.playlist_id = m.playlist_id AND pl.is_pve)
                          AND NOT EXISTS (SELECT 1 FROM the_archivist.match_event_fetch f
                                          WHERE f.match_id = m.match_id
                                            AND (f.status IN ('OK', 'UNAVAILABLE')
                                                 OR f.attempts >= :maxAttempts
                                                 OR f.fetched_at > now() - interval '6 hours'))
                        ORDER BY m.start_date DESC
                        LIMIT :limit
                        """)
                .param("limit", limit)
                .param("maxAttempts", maxAttempts)
                .query((rs, i) -> rs.getObject(1, UUID.class))
                .list();
    }

    @Override
    @Transactional
    public void saveAnalysis(MatchEventsAnalysis a, String status, int payloadBytes) {
        UUID id = a.matchId();
        upsertFetch(id, status, a.complete(), a.eventCount(), payloadBytes, null);
        template.update("DELETE FROM " + S + "match_player_timeline WHERE match_id = ?", id);
        template.update("DELETE FROM " + S + "match_power_casts WHERE match_id = ?", id);
        template.update("DELETE FROM " + S + "match_integrity_flags WHERE match_id = ?", id);

        List<Object[]> rows = new ArrayList<>();
        a.timelines().forEach((player, list) -> {
            for (MinuteSnapshot s : list) {
                rows.add(new Object[]{id, player, s.minute(), s.supply(), s.energy(), s.totalSupply(),
                        s.totalEnergy(), s.population(), s.populationCap(), s.techLevel(), s.commandPoints(),
                        s.commandXp(), s.unitsTrained(), s.powersCast()});
            }
        });
        if (!rows.isEmpty()) {
            template.batchUpdate("INSERT INTO " + S + "match_player_timeline (match_id, player_index, minute, supply, "
                    + "energy, total_supply, total_energy, population, population_cap, tech_level, command_points, "
                    + "command_xp, units_trained, powers_cast) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?)", rows);
        }
        List<Object[]> casts = a.powerCasts().stream()
                .map(c -> new Object[]{id, c.playerIndex(), truncate(c.powerKey(), 96), c.tMs()}).toList();
        if (!casts.isEmpty()) {
            template.batchUpdate("INSERT INTO " + S + "match_power_casts (match_id, player_index, power_key, t_ms) "
                    + "VALUES (?,?,?,?) ON CONFLICT DO NOTHING", casts);
        }
        List<Object[]> flags = a.flags().stream()
                .map(f -> new Object[]{id, f.playerIndex(), f.detector().name(), f.severity(), f.tMs(), f.observed(),
                        f.threshold(), truncate(f.detail(), 300)}).toList();
        if (!flags.isEmpty()) {
            template.batchUpdate("INSERT INTO " + S + "match_integrity_flags (match_id, player_index, detector, "
                    + "severity, t_ms, observed, threshold, detail) VALUES (?,?,?,?,?,?,?,?) ON CONFLICT DO NOTHING",
                    flags);
        }
        saveItems(id, a.items());
    }

    /** Una fila por jugador con grupos de (objeto, cantidad, primero, segundo); ver V13. */
    private void saveItems(UUID id, List<PlayerItem> items) {
        template.update("DELETE FROM " + S + "match_player_items WHERE match_id = ?", id);
        Map<String, Integer> ids = itemIds(items.stream().map(PlayerItem::itemKey).distinct().toList());
        Map<Integer, List<Short>> rows = new TreeMap<>();
        for (PlayerItem i : items) {
            List<Short> row = rows.computeIfAbsent(i.playerIndex(), k -> new ArrayList<>());
            row.add(ids.get(i.itemKey()).shortValue());
            row.add(small(i.amount()));
            row.add(small(i.firstMs() / 1000));
            row.add(i.secondMs() == null ? -1 : small(i.secondMs() / 1000));
        }
        List<Object[]> batch = new ArrayList<>();
        rows.forEach((player, row) -> batch.add(new Object[]{id, player, row.toArray(new Short[0])}));
        if (!batch.isEmpty()) {
            template.batchUpdate("INSERT INTO " + S + "match_player_items (match_id, player_index, items) VALUES (?,?,?)", batch);
        }
        template.update("UPDATE " + S + "match_event_fetch SET items_saved = TRUE WHERE match_id = ?", id);
    }

    private Map<String, Integer> itemIds(List<String> keys) {
        Map<String, Integer> found = readItemIds(keys);
        List<Object[]> missing = keys.stream().filter(k -> !found.containsKey(k)).map(k -> new Object[]{k}).toList();
        if (missing.isEmpty()) return found;
        template.batchUpdate("INSERT INTO " + S + "game_items (item_key) VALUES (?) ON CONFLICT (item_key) DO NOTHING", missing);
        return readItemIds(keys);
    }

    private Map<String, Integer> readItemIds(List<String> keys) {
        Map<String, Integer> out = new HashMap<>();
        if (keys.isEmpty()) return out;
        jdbc.sql("SELECT item_id, item_key FROM the_archivist.game_items WHERE item_key IN (:keys)")
                .param("keys", keys)
                .query(rs -> {
                    out.put(rs.getString("item_key"), rs.getInt("item_id"));
                });
        return out;
    }

    private static short small(int v) {
        return (short) Math.max(0, Math.min(Short.MAX_VALUE, v));
    }

    @Override
    public List<UUID> findMatchesMissingItems(int limit, int days) {
        return jdbc.sql("""
                        SELECT f.match_id
                        FROM the_archivist.match_event_fetch f JOIN the_archivist.matches m ON m.match_id = f.match_id
                        WHERE f.status = 'OK' AND NOT f.items_saved AND m.start_date > now() - make_interval(days => :days)
                        ORDER BY m.start_date DESC
                        LIMIT :limit
                        """)
                .param("days", days)
                .param("limit", limit)
                .query((rs, i) -> rs.getObject(1, UUID.class))
                .list();
    }

    @Override
    public void skipItems(UUID matchId) {
        template.update("UPDATE " + S + "match_event_fetch SET items_saved = TRUE WHERE match_id = ?", matchId);
    }

    @Override
    public void saveFetchFailure(UUID matchId, String status, String error) {
        upsertFetch(matchId, status, null, null, null, truncate(error, 300));
    }

    private void upsertFetch(UUID id, String status, Boolean complete, Integer events, Integer bytes, String error) {
        template.update("""
                INSERT INTO the_archivist.match_event_fetch
                    (match_id, status, is_complete, event_count, payload_bytes, attempts, last_error, fetched_at)
                VALUES (?, ?, ?, ?, ?, 1, ?, now())
                ON CONFLICT (match_id) DO UPDATE SET
                    status = EXCLUDED.status,
                    is_complete = COALESCE(EXCLUDED.is_complete, match_event_fetch.is_complete),
                    event_count = COALESCE(EXCLUDED.event_count, match_event_fetch.event_count),
                    payload_bytes = COALESCE(EXCLUDED.payload_bytes, match_event_fetch.payload_bytes),
                    attempts = match_event_fetch.attempts + 1,
                    last_error = EXCLUDED.last_error,
                    fetched_at = now()
                """, id, status, complete, events, bytes, error);
    }

    @Override
    public java.util.Optional<String> eventsStatus(UUID matchId) {
        return jdbc.sql("SELECT status FROM the_archivist.match_event_fetch WHERE match_id = :id")
                .param("id", matchId)
                .query((rs, i) -> rs.getString(1))
                .optional();
    }

    @Override
    public List<PlayerMatchRef> findRecentMatchesOf(String gamertag, int limit) {
        return jdbc.sql("""
                        SELECT pm.match_id, pm.player_index, pm.leader_id, m.map_id, m.start_date, pm.outcome,
                               f.status
                        FROM the_archivist.player_matches pm
                                 JOIN the_archivist.players p ON p.id = pm.player_id
                                 JOIN the_archivist.matches m ON m.match_id = pm.match_id
                                 LEFT JOIN the_archivist.match_event_fetch f ON f.match_id = pm.match_id
                        WHERE lower(p.gamer_tag) = lower(:gamertag)
                          AND m.match_type = 3
                          AND pm.player_index IS NOT NULL
                        ORDER BY m.start_date DESC
                        LIMIT :limit
                        """)
                .param("gamertag", gamertag)
                .param("limit", limit)
                .query((rs, i) -> new PlayerMatchRef(rs.getObject("match_id", UUID.class), rs.getInt("player_index"),
                        (Integer) rs.getObject("leader_id"), rs.getString("map_id"), instant(rs, "start_date"),
                        (Integer) rs.getObject("outcome"), rs.getString("status")))
                .list();
    }

    @Override
    public List<IntegrityFlag> findFlags(UUID matchId, int playerIndex) {
        return jdbc.sql("""
                        SELECT player_index, detector, severity, t_ms, observed, threshold, detail
                        FROM the_archivist.match_integrity_flags
                        WHERE match_id = :matchId AND (:player < 0 OR player_index = :player)
                        ORDER BY t_ms
                        """)
                .param("matchId", matchId)
                .param("player", playerIndex)
                .query((rs, i) -> new IntegrityFlag(rs.getInt("player_index"), detector(rs.getString("detector")),
                        rs.getInt("severity"), rs.getInt("t_ms"), (Double) rs.getObject("observed"),
                        (Double) rs.getObject("threshold"), rs.getString("detail")))
                .list().stream().filter(f -> f.detector() != null).toList();
    }

    @Override
    public Map<Integer, MinuteSnapshot> findTimeline(UUID matchId, int playerIndex) {
        Map<Integer, MinuteSnapshot> out = new TreeMap<>();
        jdbc.sql("""
                        SELECT * FROM the_archivist.match_player_timeline
                        WHERE match_id = :matchId AND player_index = :player ORDER BY minute
                        """)
                .param("matchId", matchId)
                .param("player", playerIndex)
                .query((rs, i) -> new MinuteSnapshot(rs.getInt("minute"), integer(rs, "supply"), integer(rs, "energy"),
                        integer(rs, "total_supply"), integer(rs, "total_energy"), integer(rs, "population"),
                        integer(rs, "population_cap"), integer(rs, "tech_level"), integer(rs, "command_points"),
                        integer(rs, "command_xp"), rs.getInt("units_trained"), rs.getInt("powers_cast")))
                .list().forEach(s -> out.put(s.minute(), s));
        return out;
    }

    @Override
    public List<PowerCast> findCasts(UUID matchId, int playerIndex) {
        return jdbc.sql("""
                        SELECT player_index, power_key, t_ms FROM the_archivist.match_power_casts
                        WHERE match_id = :matchId AND player_index = :player ORDER BY t_ms
                        """)
                .param("matchId", matchId)
                .param("player", playerIndex)
                .query((rs, i) -> new PowerCast(rs.getInt(1), rs.getString(2), rs.getInt(3)))
                .list();
    }

    @Override
    public Map<Integer, double[]> leaderBaseline(int leaderId, String metric, int maxMinute) {
        if (!METRIC_COLUMNS.contains(metric)) throw new IllegalArgumentException("Métrica desconocida: " + metric);
        Map<Integer, double[]> out = new TreeMap<>();
        jdbc.sql("""
                        SELECT t.minute,
                               percentile_cont(0.1) WITHIN GROUP (ORDER BY t.%1$s) AS p10,
                               percentile_cont(0.5) WITHIN GROUP (ORDER BY t.%1$s) AS p50,
                               percentile_cont(0.9) WITHIN GROUP (ORDER BY t.%1$s) AS p90,
                               count(t.%1$s) AS n
                        FROM the_archivist.match_player_timeline t
                                 JOIN the_archivist.match_participants p
                                      ON p.match_id = t.match_id AND p.player_index = t.player_index
                                 JOIN the_archivist.match_event_fetch f ON f.match_id = t.match_id AND f.status = 'OK'
                        WHERE p.leader_id = :leader
                          AND t.minute <= :maxMinute
                          AND t.%1$s IS NOT NULL
                          AND NOT EXISTS (SELECT 1 FROM the_archivist.match_integrity_flags x
                                          WHERE x.match_id = t.match_id AND x.severity >= 3)
                        GROUP BY t.minute
                        ORDER BY t.minute
                        """.formatted(metric))
                .param("leader", leaderId)
                .param("maxMinute", maxMinute)
                .query((rs, i) -> {
                    out.put(rs.getInt("minute"), new double[]{rs.getDouble("p10"), rs.getDouble("p50"),
                            rs.getDouble("p90"), rs.getLong("n")});
                    return null;
                })
                .list();
        return out;
    }

    @Override
    public Map<String, Double> fastestRecastP01(int minSamples) {
        Map<String, Double> out = new HashMap<>();
        jdbc.sql("""
                        WITH gaps AS (
                            SELECT power_key,
                                   t_ms - lag(t_ms) OVER (PARTITION BY match_id, player_index, power_key
                                                          ORDER BY t_ms) AS gap
                            FROM the_archivist.match_power_casts)
                        SELECT power_key, percentile_cont(0.01) WITHIN GROUP (ORDER BY gap) AS p01
                        FROM gaps
                        WHERE gap IS NOT NULL
                        GROUP BY power_key
                        HAVING count(*) >= :minSamples
                        """)
                .param("minSamples", minSamples)
                .query((rs, i) -> out.put(rs.getString(1), rs.getDouble(2)))
                .list();
        return out;
    }

    @Override
    public IntegrityOverview overview() {
        Map<String, Long> byStatus = new HashMap<>();
        jdbc.sql("SELECT status, count(*) FROM the_archivist.match_event_fetch GROUP BY status")
                .query((rs, i) -> byStatus.put(rs.getString(1), rs.getLong(2))).list();
        long pending = jdbc.sql("""
                        SELECT count(*) FROM the_archivist.matches m
                        WHERE m.result_status = 'VALID' AND m.match_type = 3
                          AND NOT EXISTS (SELECT 1 FROM the_archivist.match_event_fetch f WHERE f.match_id = m.match_id)
                        """).query(Long.class).single();
        long flagged = jdbc.sql("SELECT count(DISTINCT match_id) FROM the_archivist.match_integrity_flags")
                .query(Long.class).single();
        long excluded = jdbc.sql("""
                        SELECT count(DISTINCT match_id) FROM the_archivist.match_integrity_flags WHERE severity >= 3
                        """).query(Long.class).single();
        List<IntegrityOverview.DetectorCount> detectors = jdbc.sql("""
                        SELECT detector, max(severity) AS severity, count(DISTINCT match_id) AS matches,
                               count(*) AS players
                        FROM the_archivist.match_integrity_flags
                        GROUP BY detector ORDER BY matches DESC
                        """)
                .query((rs, i) -> new IntegrityOverview.DetectorCount(rs.getString(1), rs.getInt(2), rs.getLong(3),
                        rs.getLong(4)))
                .list();
        return new IntegrityOverview(byStatus.getOrDefault("OK", 0L), byStatus.getOrDefault("PARTIAL", 0L),
                byStatus.getOrDefault("UNAVAILABLE", 0L), byStatus.getOrDefault("ERROR", 0L), pending, flagged,
                excluded, detectors);
    }

    private static Detector detector(String name) {
        try {
            return Detector.valueOf(name);
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static Integer integer(ResultSet rs, String column) throws SQLException {
        int v = rs.getInt(column);
        return rs.wasNull() ? null : v;
    }

    private static java.time.Instant instant(ResultSet rs, String column) throws SQLException {
        Timestamp ts = rs.getTimestamp(column);
        return ts == null ? null : ts.toInstant();
    }

    private static String truncate(String s, int max) {
        return s == null || s.length() <= max ? s : s.substring(0, max);
    }
}
