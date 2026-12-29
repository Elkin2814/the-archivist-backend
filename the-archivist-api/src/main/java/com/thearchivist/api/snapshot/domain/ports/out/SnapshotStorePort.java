package com.thearchivist.api.snapshot.domain.ports.out;

import java.time.Instant;
import java.util.Optional;

/** Dónde se guardan los resultados ya calculados. */
public interface SnapshotStorePort {

    record Stored(String payload, Instant computedAt) {}

    Optional<Stored> find(String key);

    /** Crea o reemplaza. */
    void save(String key, String payload, Instant computedAt, Instant lastUsedAt);

    /** Anota que alguien volvió a pedirlo. */
    void touch(String key, Instant lastUsedAt);

    /** Borra lo que no se pide desde {@code unusedSince} y, si aún sobran, deja solo los {@code keepAtMost} más usados. */
    int purge(Instant unusedSince, int keepAtMost);
}
