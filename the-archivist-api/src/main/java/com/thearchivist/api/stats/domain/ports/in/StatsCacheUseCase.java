package com.thearchivist.api.stats.domain.ports.in;

/** Mantenimiento de la caché de estadísticas de líderes. */
public interface StatsCacheUseCase {

    /** Calcula de antemano las vistas por defecto de los 16 líderes, para que la primera visita no espere. */
    void warmUp();

    /** Recalcula lo que se consultó hace poco y está por vencer. Devuelve cuántas entradas refrescó. */
    int refreshHot();
}
