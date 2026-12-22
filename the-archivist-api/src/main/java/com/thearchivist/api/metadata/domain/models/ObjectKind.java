package com.thearchivist.api.metadata.domain.models;

/** Qué tipo de identificador interno del juego se traduce a un nombre legible. */
public enum ObjectKind {
    /** Poderes de líder (PowerId en los eventos). */
    LEADER_POWER,
    /** Mejoras (TechId). */
    TECH,
    /** Unidades, edificios y demás objetos (SquadId, BuildingId, VictimObjectTypeId...). */
    GAME_OBJECT
}
