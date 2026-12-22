package com.thearchivist.api.metadata.domain.ports.in;

import com.thearchivist.api.metadata.domain.models.ObjectKind;

import java.util.Collection;
import java.util.Map;

public interface GetObjectNamesUseCase {

    /**
     * Nombres en pantalla de los identificadores pedidos. Las claves de entrada se comparan sin distinguir
     * mayúsculas; el mapa devuelto usa la clave en minúsculas y solo trae los que la Metadata conoce.
     */
    Map<String, String> names(ObjectKind kind, Collection<String> keys);

    /**
     * Imagen (URL del CDN oficial) de los identificadores pedidos. Mismas reglas de claves que {@link #names};
     * solo trae los que la Metadata conoce y tienen imagen.
     */
    Map<String, String> images(ObjectKind kind, Collection<String> keys);
}
