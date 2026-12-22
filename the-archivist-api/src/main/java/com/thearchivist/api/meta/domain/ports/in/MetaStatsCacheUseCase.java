package com.thearchivist.api.meta.domain.ports.in;

/** Mantenimiento de la caché del meta (mismo esquema que la de líderes). */
public interface MetaStatsCacheUseCase {

    /** Calcula de antemano las vistas por defecto (inicio, mapas, modos, sinergias, rangos y récords). */
    void warmUp();

    /** Recalcula lo que se consultó hace poco y está por vencer. Devuelve cuántas entradas refrescó. */
    int refreshHot();
}
