package com.thearchivist.api.snapshot;

import com.thearchivist.api.snapshot.domain.ports.out.SnapshotStorePort;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

/** La tabla de resultados guardados, en memoria, para las pruebas. */
public class InMemorySnapshotStore implements SnapshotStorePort {

    public final Map<String, Stored> rows = new LinkedHashMap<>();

    @Override
    public Optional<Stored> find(String key) {
        return Optional.ofNullable(rows.get(key));
    }

    @Override
    public void save(String key, String payload, Instant computedAt, Instant lastUsedAt) {
        rows.put(key, new Stored(payload, computedAt));
    }

    @Override
    public void touch(String key, Instant lastUsedAt) {}

    @Override
    public int purge(Instant unusedSince, int keepAtMost) {
        return 0;
    }
}
