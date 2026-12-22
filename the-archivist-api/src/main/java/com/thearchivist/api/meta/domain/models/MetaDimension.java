package com.thearchivist.api.meta.domain.models;

/**
 * Eje por el que se agrupan las estadísticas del meta. La expresión SQL sale de esta lista cerrada (nunca de la
 * petición) y se aplica a la fila de {@code v_valid_participants} con alias {@code a}.
 */
public enum MetaDimension {
    ALL("'all'"),
    MAP("a.map_id"),
    GAME_MODE("a.game_mode::text"),
    TEAM_SIZE("a.team_size::text"),
    PLAYLIST("a.playlist_id::text");

    private final String expression;

    MetaDimension(String expression) {
        this.expression = expression;
    }

    public String expression() {
        return expression;
    }
}
