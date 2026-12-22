package com.thearchivist.api.metadata.domain.ports.in;

public interface SyncMetadataUseCase {
    /** Descarga la Metadata de la Halo API y la guarda (upsert). Devuelve cuántos registros procesó. */
    int sync();

    /** Sincroniza solo si no hay datos o los guardados tienen más de {@code maxAgeDays} días. */
    void syncIfStale(int maxAgeDays);

    /**
     * Descarga los nombres de poderes, mejoras y objetos del juego que aún no se hayan pedido o tengan más de
     * {@code maxAgeDays} días. Un recurso que llegó vacío se reintenta pasado un día.
     */
    void syncNamesIfStale(int maxAgeDays);
}
