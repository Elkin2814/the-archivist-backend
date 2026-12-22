package com.thearchivist.api.matchdetail.domain.models;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.List;
import java.util.Map;

/**
 * Todo lo que se ve en el detalle de una partida, calculado a partir de Match Events (nada se guarda en la base).
 * <p>
 * Identidad: el gamertag de cada jugador humano sale tal como lo entrega la Halo API en los eventos de la partida
 * ({@code Player.gamertag}) para poder mostrar quién jugó y enlazar a su perfil. Solo vive en esta respuesta (el
 * análisis está en memoria un rato): nunca se guarda en la base y la capa permanente sigue sin gamertags. Además se
 * marca cuál es el jugador que pide el detalle ({@code you}).
 *
 * @param eventsAvailable false si la Halo API ya no tiene los eventos de esta partida (o es personalizada)
 * @param complete        la API entregó el conjunto completo de eventos
 * @param names           nombre legible de cada identificador interno que aparece en {@code events}
 * @param images          imagen (CDN oficial) de los identificadores que la Metadata conoce y tienen una
 * @param signals         señales de "Juego limpio" del jugador que pide el detalle; nulo si no se sabe cuál es
 */
public record MatchDetail(
        String matchId,
        boolean eventsAvailable,
        boolean complete,
        String mapId,
        String playlistId,
        Integer teamSize,
        int durationSeconds,
        Integer endReason,
        Integer victoryCondition,
        List<Player> players,
        List<Team> teams,
        Timeline timeline,
        List<Event> events,
        Map<String, String> names,
        Map<String, String> images,
        Signals signals) {

    public static MatchDetail unavailable(String matchId) {
        return new MatchDetail(matchId, false, false, null, null, null, 0, null, null,
                List.of(), List.of(), new Timeline(List.of(), Map.of()), List.of(), Map.of(), Map.of(), null);
    }

    public MatchDetail withPlayersAndTeams(List<Player> newPlayers, List<Team> newTeams) {
        return new MatchDetail(matchId, eventsAvailable, complete, mapId, playlistId, teamSize, durationSeconds,
                endReason, victoryCondition, newPlayers, newTeams, timeline, events, names, images, signals);
    }

    public MatchDetail withNames(Map<String, String> newNames) {
        return new MatchDetail(matchId, eventsAvailable, complete, mapId, playlistId, teamSize, durationSeconds,
                endReason, victoryCondition, players, teams, timeline, events, newNames, images, signals);
    }

    public MatchDetail withImages(Map<String, String> newImages) {
        return new MatchDetail(matchId, eventsAvailable, complete, mapId, playlistId, teamSize, durationSeconds,
                endReason, victoryCondition, players, teams, timeline, events, names, newImages, signals);
    }

    public MatchDetail withSignals(Signals newSignals) {
        return new MatchDetail(matchId, eventsAvailable, complete, mapId, playlistId, teamSize, durationSeconds,
                endReason, victoryCondition, players, teams, timeline, events, names, images, newSignals);
    }

    /**
     * Señales de posible trampa de un solo jugador: el que pidió el detalle. Nunca se calculan ni se muestran las de
     * los demás. {@code evaluated} es false cuando los eventos de la partida aún no se analizaron en "Juego limpio".
     */
    public record Signals(int playerIndex, boolean evaluated, List<Signal> items) {
    }

    /** {@code tMs}: milisegundos desde el inicio; {@code severity}: 3 = imposible con las reglas, 2 = muy raro. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Signal(String detector, int severity, int tMs, Double observed, Double threshold, String detail) {
    }

    /**
     * Jugador humano de la partida. {@code gamertag} es nulo si la API no lo entregó; {@code leftAtSeconds} /
     * {@code eliminatedAtSeconds} son nulos si no aplica.
     */
    public record Player(int index, int teamId, int leaderId, boolean you, Integer personalScore,
                         Integer leftAtSeconds, Integer eliminatedAtSeconds, Stats stats, String gamertag) {
        public Player withYou(boolean isYou) {
            return new Player(index, teamId, leaderId, isYou, personalScore, leftAtSeconds, eliminatedAtSeconds, stats,
                    gamertag);
        }
    }

    /** MatchOutcome de la partida para ese equipo: 1 victoria, 2 derrota (nulo si no se conoce). */
    public record Team(int teamId, Integer outcome, boolean yours) {
        public Team withYours(boolean isYours) {
            return new Team(teamId, outcome, isYours);
        }
    }

    /**
     * Totales de un jugador. Las unidades cuentan escuadrones entrenados (un escuadrón de grunts es una unidad).
     * {@code kills} son unidades enemigas destruidas; {@code buildingsDestroyed}, edificios enemigos;
     * {@code neutralKills}, lo que mató de los neutrales del mapa.
     * {@code valueKilled} / {@code valueLost} suman suministros + energía de lo destruido / perdido.
     */
    public record Stats(int unitsTrained, int unitsLost, int kills, int neutralKills, int buildingsBuilt,
                        int buildingsLost, int buildingsDestroyed, int techsResearched, int powersCast, int supplyGathered,
                        int energyGathered, int supplySpent, int energySpent, int valueKilled, int valueLost,
                        int peakPopulation, int commandXp, Integer tech2AtSeconds, Integer tech3AtSeconds) {
    }

    /**
     * Series por jugador (clave = índice) y por métrica, alineadas con {@code times} (segundos). Todas son enteros;
     * las de "acumulado" nunca bajan.
     */
    public record Timeline(List<Integer> times, Map<Integer, Map<String, List<Integer>>> players) {
    }

    /**
     * Un evento de la partida. {@code kind} es una de las constantes de {@link EventKind}.
     *
     * @param t      segundos desde el inicio (un decimal)
     * @param player jugador al que pertenece (en muertes, el dueño de lo que murió)
     * @param id     poder, unidad, edificio, mejora o punto (identificador interno; ver {@code names})
     * @param target otro jugador implicado (en un traspaso de control, el dueño anterior)
     * @param by     jugadores que participaron en la muerte, el que más golpes dio primero (incluye neutrales)
     * @param n      dato numérico según el tipo (puntos de mando de un poder, equipo que capturó un punto...)
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Event(double t, String kind, Integer player, String id, Integer target, List<Integer> by,
                        Integer n, Integer x, Integer z) {
    }
}
