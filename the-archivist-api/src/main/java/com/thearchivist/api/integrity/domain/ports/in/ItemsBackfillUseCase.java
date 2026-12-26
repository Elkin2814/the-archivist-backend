package com.thearchivist.api.integrity.domain.ports.in;

/** Completa unidades y edificios de partidas que se archivaron antes de que se guardaran. */
public interface ItemsBackfillUseCase {

    /** Vuelve a pedir hasta {@code maxMatches} partidas. Devuelve cuántas completó; se detiene si la Halo API no responde. */
    int backfillItems(int maxMatches);
}
