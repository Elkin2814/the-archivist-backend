package com.thearchivist.api.ai.infrastructure.persistence;

import com.thearchivist.api.ai.domain.models.TrainingMatch;
import com.thearchivist.api.ai.domain.models.TrainingMatch.FirstUse;
import com.thearchivist.api.ai.domain.models.TrainingMatch.Player;
import com.thearchivist.api.ai.domain.ports.out.TrainingDataPort;
import com.thearchivist.api.metadata.domain.services.PowerKeys;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Lee las partidas para entrenar. Son millones de filas: se recorren con un cursor (sin traerlas todas a memoria) y se
 * compactan al vuelo. Mismas partidas que las estadísticas ({@code v_valid_participants}) con una línea de tiempo.
 */
@Component
public class TrainingDataJdbcAdapter implements TrainingDataPort {

    private static final int FETCH = 5_000;
    private static final int MIN_SECONDS = 120;
    private static final int MAX_SECONDS = 7_200;

    /** Partidas de guerra (3) y Blitz (6), válidas y con eventos ya procesados. */
    private static final String ELIGIBLE = """
            SELECT DISTINCT v.match_id, v.start_date
            FROM the_archivist.v_valid_participants v
            JOIN the_archivist.match_event_fetch e ON e.match_id = v.match_id AND e.status = 'OK'
            WHERE v.game_mode IN (3, 6) AND v.match_seconds BETWEEN %d AND %d
            """.formatted(MIN_SECONDS, MAX_SECONDS);

    private final JdbcTemplate jdbc;
    private final TransactionTemplate readOnly;
    private final TransactionTemplate batch;

    public TrainingDataJdbcAdapter(JdbcTemplate template, PlatformTransactionManager transactions) {
        // Copia propia: el tamaño de lectura por bloques no debe afectar a las demás consultas.
        this.jdbc = new JdbcTemplate(template.getDataSource());
        this.jdbc.setFetchSize(FETCH);
        this.readOnly = new TransactionTemplate(transactions);
        this.readOnly.setReadOnly(true);
        this.batch = new TransactionTemplate(transactions);
    }

    @Override
    public int available() {
        Integer n = jdbc.queryForObject("SELECT count(*) FROM the_archivist.match_event_fetch WHERE status = 'OK'", Integer.class);
        return n == null ? 0 : n;
    }

    @Override
    public List<TrainingMatch> load(int limit) {
        List<TrainingMatch> out = batch.execute(status -> {
            jdbc.execute("SET LOCAL work_mem = '64MB'");
            // Tabla temporal: vive solo en esta transacción y no toca los datos permanentes.
            jdbc.execute("CREATE TEMP TABLE ai_batch ON COMMIT DROP AS SELECT match_id FROM (" + ELIGIBLE
                    + ") q ORDER BY start_date DESC LIMIT " + Math.max(1, limit));
            jdbc.execute("CREATE INDEX ON ai_batch (match_id)");
            jdbc.execute("ANALYZE ai_batch");
            return read("JOIN ai_batch b ON b.match_id = p.match_id", "JOIN ai_batch b ON b.match_id = t.match_id",
                    "JOIN ai_batch b ON b.match_id = c.match_id");
        });
        return out == null ? List.of() : out;
    }

    @Override
    public Optional<TrainingMatch> find(UUID matchId) {
        List<TrainingMatch> out = readOnly.execute(status ->
                read("WHERE p.match_id = ?", "WHERE t.match_id = ?", "WHERE c.match_id = ?", matchId));
        return out == null ? Optional.empty() : out.stream().findFirst();
    }

    private List<TrainingMatch> read(String players, String timeline, String casts, Object... args) {
        Map<UUID, TrainingMatch> matches = new HashMap<>();
        Builder builder = new Builder(matches);
        jdbc.query("""
                SELECT p.match_id, p.player_index, p.team_id, p.leader_id, COALESCE(p.mmr_before, 0) AS mmr,
                       COALESCE(p.duration_seconds, 0) AS player_seconds, COALESCE(p.team_outcome, p.outcome) AS result,
                       p.team_size, m.start_date, m.map_id, m.game_mode, m.duration_seconds
                FROM the_archivist.match_participants p
                JOIN the_archivist.matches m ON m.match_id = p.match_id
                %s
                ORDER BY p.match_id, p.player_index
                """.formatted(players), rs -> {
            builder.player(rs.getObject("match_id", UUID.class), rs.getInt("player_index"), rs.getInt("team_id"),
                    rs.getInt("leader_id"), rs.getDouble("mmr"), rs.getInt("player_seconds"), rs.getInt("result"),
                    rs.getInt("team_size"), rs.getObject("start_date", java.time.OffsetDateTime.class).toLocalDate(),
                    rs.getString("map_id"), rs.getInt("game_mode"), rs.getInt("duration_seconds"));
        }, args);
        builder.finish();

        jdbc.query("""
                SELECT t.match_id, t.player_index, t.minute, t.total_supply, t.total_energy, t.supply, t.energy,
                       t.population, t.units_trained, t.command_xp, t.tech_level, t.powers_cast
                FROM the_archivist.match_player_timeline t
                %s
                WHERE_TOTAL t.total_supply IS NOT NULL
                ORDER BY t.match_id, t.player_index, t.minute
                """.formatted(timeline).replace("WHERE_TOTAL", args.length > 0 ? "AND" : "WHERE"), rs -> {
            TrainingMatch m = matches.get(rs.getObject(1, UUID.class));
            Player p = m == null ? null : m.player(rs.getInt(2));
            if (p == null) return;
            p.addMinute(rs.getInt(3), Math.max(0, rs.getLong(4)) + Math.max(0, rs.getLong(5)),
                    Math.max(0, rs.getLong(6)) + Math.max(0, rs.getLong(7)), rs.getInt(8), rs.getInt(9), rs.getInt(10),
                    rs.getInt(11), rs.getInt(12));
        }, args);
        matches.values().forEach(m -> m.players.forEach(Player::trim));

        Map<String, String> families = new HashMap<>();   // un solo texto por poder, no uno por fila
        jdbc.query("""
                SELECT c.match_id, c.player_index, c.power_key, min(c.t_ms) / 1000 AS s
                FROM the_archivist.match_power_casts c
                %s
                GROUP BY c.match_id, c.player_index, c.power_key
                """.formatted(casts), rs -> {
            TrainingMatch m = matches.get(rs.getObject(1, UUID.class));
            if (m == null) return;
            String family = families.computeIfAbsent(rs.getString(3), PowerKeys::family);
            if (!PowerKeys.internal(family)) firstUse(m.powers, rs.getInt(2), family, rs.getInt(4));
        }, args);

        Map<Integer, String> items = new HashMap<>();
        jdbc.query("SELECT item_id, item_key FROM the_archivist.game_items", rs -> {
            items.put(rs.getInt(1), rs.getString(2));
        });
        if (!items.isEmpty()) {
            jdbc.query("""
                    SELECT c.match_id, c.player_index, c.items
                    FROM the_archivist.match_player_items c
                    %s
                    """.formatted(casts), rs -> {
                TrainingMatch m = matches.get(rs.getObject(1, UUID.class));
                if (m == null) return;
                m.itemsKnown = true;
                Object[] list = (Object[]) rs.getArray(3).getArray();
                for (int i = 0; i + 3 < list.length; i += 4) {
                    String key = items.get(((Number) list[i]).intValue());
                    if (key != null) m.items.add(new FirstUse(rs.getInt(2), key, ((Number) list[i + 2]).intValue()));
                }
            }, args);
        }
        return new ArrayList<>(matches.values());
    }

    /** Dos niveles del mismo poder son un solo primer uso: el más temprano. */
    private static void firstUse(List<FirstUse> uses, int player, String key, int seconds) {
        for (int i = 0; i < uses.size(); i++) {
            FirstUse u = uses.get(i);
            if (u.playerIndex() == player && u.key().equals(key)) {
                if (seconds < u.seconds()) uses.set(i, new FirstUse(player, key, seconds));
                return;
            }
        }
        uses.add(new FirstUse(player, key, seconds));
    }

    /** Junta las filas de cada partida y descarta las que no tienen dos equipos completos. */
    private static final class Builder {
        private final Map<UUID, TrainingMatch> out;
        private final Map<String, String> mapIds = new HashMap<>();
        private UUID id;
        private final List<Object[]> rows = new ArrayList<>();
        private LocalDate day;
        private String map;
        private int mode;
        private int seconds;
        private int size;

        Builder(Map<UUID, TrainingMatch> out) {
            this.out = out;
        }

        void player(UUID match, int index, int team, int leader, double mmr, int playerSeconds, int result, int teamSize,
                    LocalDate date, String mapId, int gameMode, int matchSeconds) {
            if (!match.equals(id)) {
                finish();
                id = match;
                day = date;
                map = mapId == null ? null : mapIds.computeIfAbsent(mapId, k -> k);
                mode = gameMode;
                seconds = matchSeconds;
                size = teamSize;
            }
            rows.add(new Object[]{index, team, leader, mmr, playerSeconds, result});
        }

        void finish() {
            if (id != null) build();
            rows.clear();
            id = null;
        }

        private void build() {
            if (size < 1 || size > 3 || rows.size() != size * 2) return;
            int firstTeam = (int) rows.get(0)[1];
            List<Player> players = new ArrayList<>(rows.size());
            int inFirst = 0;
            Boolean firstWon = null;
            for (Object[] r : rows) {
                int team = (int) r[1] == firstTeam ? 0 : 1;
                int result = (int) r[5];
                if (result != 1 && result != 2) return;
                boolean teamWon = (result == 1) == (team == 0);
                if (firstWon != null && firstWon != teamWon) return;   // los compañeros no coinciden: no se usa
                firstWon = teamWon;
                if (team == 0) inFirst++;
                players.add(new Player((int) r[0], team, (int) r[2], (double) r[3], (int) r[4]));
            }
            if (inFirst != size) return;
            TrainingMatch match = new TrainingMatch(day.toEpochDay(), map, mode, size, seconds, firstWon, players);
            match.teamIds[0] = firstTeam;
            for (Object[] r : rows) if ((int) r[1] != firstTeam) match.teamIds[1] = (int) r[1];
            out.put(id, match);
        }
    }
}
