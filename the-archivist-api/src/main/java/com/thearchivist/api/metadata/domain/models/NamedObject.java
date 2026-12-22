package com.thearchivist.api.metadata.domain.models;

/**
 * Un objeto de la Metadata con su identificador interno (ObjectTypeId, en minúsculas) y su nombre en pantalla.
 */
public record NamedObject(ObjectKind kind, String key, String name, String imageUrl) {
}
