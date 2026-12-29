package com.thearchivist.api.meta.domain.ports.in;

/** Mantenimiento de la caché del meta (mismo esquema que la de líderes). */
public interface MetaStatsCacheUseCase {

    /**
     * Deja listas las vistas por defecto del meta sin hacer esperar a nadie: usa lo guardado y apunta lo que falte para
     * calcularlo de fondo. Llamarlo de nuevo las marca como en uso, así se siguen actualizando.
     */
    void warmUp();
}
