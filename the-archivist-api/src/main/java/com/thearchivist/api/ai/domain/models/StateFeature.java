package com.thearchivist.api.ai.domain.models;

/** Variables del estado de una partida: siempre "mi equipo contra el otro". */
public enum StateFeature {
    /** Diferencia de MMR promedio. */
    SKILL,
    /** Recursos ganados en total (suministros y energía). */
    ECONOMY,
    /** Población: el tamaño del ejército vivo. */
    ARMY,
    /** Nivel tecnológico. */
    TECH,
    /** Experiencia de mando (combates, mapa, tiempo): de ahí salen los puntos de poder. */
    COMMAND,
    /** Escuadrones entrenados en total. */
    UNITS,
    /** Poderes de líder lanzados. */
    POWERS,
    /** Recursos sin gastar. */
    BANK,
    /** Jugadores que siguen en la partida. */
    PLAYERS;

    public static final int COUNT = values().length;
}
