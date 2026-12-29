package com.thearchivist.api.stats.domain.ports.in;

/** Mantenimiento de la caché de estadísticas de líderes. */
public interface StatsCacheUseCase {

    /**
     * Deja listas las vistas por defecto de los líderes sin hacer esperar a nadie: usa lo guardado y apunta lo que falte para
     * calcularlo de fondo. Llamarlo de nuevo las marca como en uso, así se siguen actualizando.
     */
    void warmUp();
}
