package com.thearchivist.api.crawler.domain.ports.in;

/** Caché de las pantallas de Rankings: precalentarla al arrancar y mantenerla fresca mientras alguien las mira. */
public interface RankingCacheUseCase {

    /** Calcula la primera página de cada cola con los filtros por defecto de la pantalla. */
    void warmUp();

    /** Recalcula lo consultado hace poco que está por vencer. Devuelve cuántas entradas refrescó. */
    int refreshHot();
}
