package com.thearchivist.api.matchdetail.domain.models;

/** Tipos de evento que se devuelven en el detalle de una partida. */
public final class EventKind {
    public static final String POWER_CAST = "POWER_CAST";
    public static final String POWER_UNLOCKED = "POWER_UNLOCKED";
    public static final String UNIT_TRAINED = "UNIT_TRAINED";
    public static final String UNIT_PROMOTED = "UNIT_PROMOTED";
    public static final String UNIT_DEATH = "UNIT_DEATH";
    public static final String BUILDING_DEATH = "BUILDING_DEATH";
    public static final String UNIT_CONTROL = "UNIT_CONTROL";
    public static final String BUILDING_STARTED = "BUILDING_STARTED";
    public static final String BUILDING_DONE = "BUILDING_DONE";
    public static final String BUILDING_UPGRADED = "BUILDING_UPGRADED";
    public static final String BUILDING_RECYCLED = "BUILDING_RECYCLED";
    public static final String TECH_RESEARCHED = "TECH_RESEARCHED";
    public static final String TECH_LEVEL = "TECH_LEVEL";
    public static final String POINT_CAPTURED = "POINT_CAPTURED";
    public static final String PLAYER_LEFT = "PLAYER_LEFT";
    public static final String PLAYER_ELIMINATED = "PLAYER_ELIMINATED";
    public static final String MATCH_END = "MATCH_END";

    private EventKind() {
    }
}
