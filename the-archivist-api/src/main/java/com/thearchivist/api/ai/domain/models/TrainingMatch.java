package com.thearchivist.api.ai.domain.models;

import java.util.ArrayList;
import java.util.List;

/**
 * Una partida lista para entrenar, sin nada que identifique a los jugadores. Para que quepan cientos de miles en poca
 * memoria, la línea de tiempo se guarda en un solo arreglo de 16 bits por jugador (los recursos, divididos entre 4).
 */
public final class TrainingMatch {

    /** Medidas por minuto que se guardan de cada jugador. */
    public enum Metric { EARNED, BANKED, POPULATION, UNITS, COMMAND_XP, TECH, POWERS }

    public static final int MAX_MINUTE = 15;
    private static final int METRICS = Metric.values().length;
    private static final int RESOURCE_SCALE = 4;

    public static final class Player {
        public final int index;
        public final int team;          // 0 = primer equipo, 1 = segundo
        public final int leaderId;
        public final double mmr;
        public final int seconds;       // hasta cuándo jugó
        private char[] series = new char[0];
        private int minutes;

        public Player(int index, int team, int leaderId, double mmr, int seconds) {
            this.index = index;
            this.team = team;
            this.leaderId = leaderId;
            this.mmr = mmr;
            this.seconds = seconds;
        }

        /** Agrega el siguiente minuto (deben llegar en orden desde el 1); si falta uno, la serie termina ahí. */
        public void addMinute(int minute, long earned, long banked, int population, int units, int xp, int tech, int powers) {
            if (minute != minutes + 1 || minute > MAX_MINUTE) return;
            if (series.length < minute * METRICS) series = java.util.Arrays.copyOf(series, Math.min(MAX_MINUTE, minute + 4) * METRICS);
            int o = minutes * METRICS;
            series[o + Metric.EARNED.ordinal()] = clip(earned / RESOURCE_SCALE);
            series[o + Metric.BANKED.ordinal()] = clip(banked / RESOURCE_SCALE);
            series[o + Metric.POPULATION.ordinal()] = clip(population);
            series[o + Metric.UNITS.ordinal()] = clip(units);
            series[o + Metric.COMMAND_XP.ordinal()] = clip(xp);
            series[o + Metric.TECH.ordinal()] = clip(tech);
            series[o + Metric.POWERS.ordinal()] = clip(powers);
            minutes++;
        }

        /** Recorta el espacio sobrante cuando ya no llegan más minutos. */
        public void trim() {
            if (series.length > minutes * METRICS) series = java.util.Arrays.copyOf(series, minutes * METRICS);
        }

        public int minutes() {
            return minutes;
        }

        public int value(int minute, Metric metric) {
            int raw = series[(minute - 1) * METRICS + metric.ordinal()];
            return metric == Metric.EARNED || metric == Metric.BANKED ? raw * RESOURCE_SCALE : raw;
        }

        private static char clip(long v) {
            return (char) Math.max(0, Math.min(Character.MAX_VALUE, v));
        }
    }

    /** Primera vez que un jugador lanzó un poder (o entrenó una unidad). */
    public record FirstUse(int playerIndex, String key, int seconds) {}

    public final long day;
    public final String mapId;
    public final int gameMode;
    public final int teamSize;
    public final int seconds;
    public final boolean firstTeamWon;
    public final List<Player> players;
    /** Número real de cada equipo en la partida (solo importa al mostrar una partida concreta). */
    public final int[] teamIds = {1, 2};
    public final List<FirstUse> powers = new ArrayList<>(0);
    /** Unidades y edificios comprados. Vacío también significa "no se guardaron": ver {@link #itemsKnown}. */
    public final List<FirstUse> items = new ArrayList<>(0);
    /** False en partidas archivadas antes de guardar unidades: no cuentan al medir cuánto se usa cada una. */
    public boolean itemsKnown;

    public TrainingMatch(long day, String mapId, int gameMode, int teamSize, int seconds, boolean firstTeamWon,
                         List<Player> players) {
        this.day = day;
        this.mapId = mapId;
        this.gameMode = gameMode;
        this.teamSize = teamSize;
        this.seconds = seconds;
        this.firstTeamWon = firstTeamWon;
        this.players = players;
    }

    /** Último minuto completo que se puede usar: la partida seguía en juego y todos los jugadores tienen dato. */
    public int usableMinutes() {
        int m = Math.min(MAX_MINUTE, seconds / 60);
        for (Player p : players) m = Math.min(m, p.minutes());
        return m;
    }

    public Player player(int index) {
        for (Player p : players) if (p.index == index) return p;
        return null;
    }

    public boolean won(int team) {
        return firstTeamWon == (team == 0);
    }
}
