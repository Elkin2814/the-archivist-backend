package com.thearchivist.api.integrity.domain.models;

/**
 * Señales de posible trampa. Las de severidad 3 describen algo imposible con las reglas del juego (por eso sacan la
 * partida de las estadísticas); las de severidad 2 son estadísticamente extrañas y solo piden revisar.
 * Los umbrales iniciales siguen los detectores publicados por la comunidad (Team Respawn) y la economía de inicio
 * del juego (600 suministros / 400 energía).
 */
public enum Detector {
    /** Más de 1.500 suministros o 1.000 de energía guardados en los primeros 15 s. */
    OPENING_BANK(3),
    /** Experiencia de mando de 4.º punto de líder (2.000) antes de 2:00, o de 5.º (3.000) antes de 4:00. */
    FAST_COMMAND_XP(3),
    /** Un poder de 2 o más puntos desbloqueado en los primeros 30 s. */
    EARLY_EXPENSIVE_POWER(3),
    /** El mismo poder relanzado en menos de la mitad del intervalo más corto que logra el 99 % de los jugadores. */
    RAPID_RECAST(2),
    /** Recursos ganados o experiencia muy por encima de la curva de su líder en ese minuto. */
    RESOURCE_OUTLIER(2);

    private final int severity;

    Detector(int severity) {
        this.severity = severity;
    }

    public int severity() {
        return severity;
    }
}
