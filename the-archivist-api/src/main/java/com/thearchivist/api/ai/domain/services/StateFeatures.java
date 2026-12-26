package com.thearchivist.api.ai.domain.services;

import com.thearchivist.api.ai.domain.models.StateFeature;
import com.thearchivist.api.ai.domain.models.TrainingMatch;
import com.thearchivist.api.ai.domain.models.TrainingMatch.Metric;

/**
 * Convierte el estado de los dos equipos en las variables del modelo. Lo usan el entrenamiento y las respuestas en
 * vivo, para que ambos calculen exactamente lo mismo.
 */
public final class StateFeatures {

    /** Totales de un equipo en un minuto. */
    public static final class TeamState {
        public double earned;
        public double banked;
        public double population;
        public double units;
        public double xp;
        public double tech;
        public double powers;
        public double players;
        public double mmr;

        void add(TrainingMatch.Player p, int minute) {
            earned += p.value(minute, Metric.EARNED);
            banked += p.value(minute, Metric.BANKED);
            population += p.value(minute, Metric.POPULATION);
            units += p.value(minute, Metric.UNITS);
            xp += p.value(minute, Metric.COMMAND_XP);
            tech += p.value(minute, Metric.TECH);
            powers += p.value(minute, Metric.POWERS);
            players += p.seconds >= minute * 60 ? 1 : 0;
            mmr += p.mmr;
        }
    }

    private StateFeatures() {}

    public static TeamState team(TrainingMatch m, int team, int minute) {
        TeamState s = new TeamState();
        for (TrainingMatch.Player p : m.players) if (p.team == team) s.add(p, minute);
        return s;
    }

    /** Escribe en {@code x} las variables del equipo {@code a} contra {@code b}. */
    public static void fill(double[] x, TeamState a, TeamState b, int teamSize) {
        double n = teamSize;
        x[StateFeature.SKILL.ordinal()] = (a.mmr - b.mmr) / n;
        x[StateFeature.ECONOMY.ordinal()] = ratio(a.earned, b.earned, 500 * n);
        x[StateFeature.ARMY.ordinal()] = ratio(a.population, b.population, 5 * n);
        x[StateFeature.TECH.ordinal()] = (a.tech - b.tech) / n;
        x[StateFeature.COMMAND.ordinal()] = ratio(a.xp, b.xp, 200 * n);
        x[StateFeature.UNITS.ordinal()] = ratio(a.units, b.units, 3 * n);
        x[StateFeature.POWERS.ordinal()] = ratio(a.powers, b.powers, n);
        x[StateFeature.BANK.ordinal()] = ratio(a.banked, b.banked, 300 * n);
        x[StateFeature.PLAYERS.ordinal()] = (a.players - b.players) / n;
    }

    /** Logaritmo de la proporción, con un piso para que los primeros minutos (casi cero) no exageren. */
    private static double ratio(double a, double b, double floor) {
        return Math.log((a + floor) / (b + floor));
    }
}
