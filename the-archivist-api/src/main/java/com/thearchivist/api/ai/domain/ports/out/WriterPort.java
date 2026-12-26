package com.thearchivist.api.ai.domain.ports.out;

import java.util.Optional;

/**
 * Opcional: un modelo de lenguaje que redacta la respuesta con palabras propias. Recibe los datos ya calculados y solo
 * puede contarlos; nunca decide el consejo ni aporta números. Sin configurar, la web usa sus propios textos.
 */
public interface WriterPort {

    boolean enabled();

    /** @param evidence los datos de la respuesta en JSON; vacío si está apagado, se agotó el cupo del día o falló */
    Optional<String> write(String question, String language, String evidence);
}
