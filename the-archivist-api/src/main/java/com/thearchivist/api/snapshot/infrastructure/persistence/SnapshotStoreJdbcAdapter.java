package com.thearchivist.api.snapshot.infrastructure.persistence;

import com.thearchivist.api.snapshot.domain.ports.out.SnapshotStorePort;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.Optional;

/** Resultados guardados en la tabla {@code stat_snapshots}. */
@Component
public class SnapshotStoreJdbcAdapter implements SnapshotStorePort {

    private final JdbcClient jdbc;

    public SnapshotStoreJdbcAdapter(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public Optional<Stored> find(String key) {
        return jdbc.sql("SELECT payload, computed_at FROM the_archivist.stat_snapshots WHERE snapshot_key = :key")
                .param("key", key)
                .query((rs, i) -> new Stored(rs.getString("payload"), rs.getTimestamp("computed_at").toInstant()))
                .optional();
    }

    @Override
    public void save(String key, String payload, Instant computedAt, Instant lastUsedAt) {
        jdbc.sql("""
                        INSERT INTO the_archivist.stat_snapshots (snapshot_key, payload, computed_at, last_used_at)
                        VALUES (:key, :payload, :computed, :used)
                        ON CONFLICT (snapshot_key) DO UPDATE
                        SET payload = EXCLUDED.payload, computed_at = EXCLUDED.computed_at,
                            last_used_at = EXCLUDED.last_used_at
                        """)
                .param("key", key)
                .param("payload", payload)
                .param("computed", Timestamp.from(computedAt))
                .param("used", Timestamp.from(lastUsedAt))
                .update();
    }

    @Override
    public void touch(String key, Instant lastUsedAt) {
        jdbc.sql("UPDATE the_archivist.stat_snapshots SET last_used_at = :used WHERE snapshot_key = :key")
                .param("key", key)
                .param("used", Timestamp.from(lastUsedAt))
                .update();
    }

    @Override
    @Transactional
    public int purge(Instant unusedSince, int keepAtMost) {
        int old = jdbc.sql("DELETE FROM the_archivist.stat_snapshots WHERE last_used_at < :since")
                .param("since", Timestamp.from(unusedSince))
                .update();
        int extra = jdbc.sql("""
                        DELETE FROM the_archivist.stat_snapshots WHERE snapshot_key IN (
                            SELECT snapshot_key FROM the_archivist.stat_snapshots
                            ORDER BY last_used_at DESC OFFSET :keep)
                        """)
                .param("keep", keepAtMost)
                .update();
        return old + extra;
    }
}
