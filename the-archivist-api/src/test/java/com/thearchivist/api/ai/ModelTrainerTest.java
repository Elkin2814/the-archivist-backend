package com.thearchivist.api.ai;

import com.thearchivist.api.ai.domain.models.Advice;
import com.thearchivist.api.ai.domain.models.AiModel;
import com.thearchivist.api.ai.domain.models.StateFeature;
import com.thearchivist.api.ai.domain.models.TrainingMatch;
import com.thearchivist.api.ai.domain.models.TrainingMatch.FirstUse;
import com.thearchivist.api.ai.domain.models.TrainingMatch.Player;
import com.thearchivist.api.ai.domain.services.Advisor;
import com.thearchivist.api.ai.domain.services.ModelTrainer;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Partidas inventadas con verdades conocidas: el líder 1 es realmente mejor y el 2 peor, el nivel manda y el líder 3 lo
 * juegan los mejores jugadores sin que el líder aporte nada. Si el entrenador funciona, tiene que descubrirlo.
 */
class ModelTrainerTest {

    private static final double TRUE_EFFECT = 0.5;   // en escala logística: unos 12 puntos
    private static AiModel model;
    private static List<TrainingMatch> matches;

    @BeforeAll
    static void train() {
        matches = simulate(9_000, 3);
        matches.addAll(simulate(5_000, 1));
        model = ModelTrainer.train(matches);
    }

    private static List<TrainingMatch> simulate(int n, int size) {
        Random r = new Random(size);
        List<TrainingMatch> out = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            List<Player> players = new ArrayList<>();
            double z = 0;
            int seconds = 700 + r.nextInt(500);
            int leaverIndex = size == 3 && r.nextInt(10) == 0 ? 1 + r.nextInt(3) : -1;
            for (int p = 0; p < size * 2; p++) {
                int team = p < size ? 0 : 1;
                int leader = 1 + r.nextInt(16);
                double mmr = r.nextGaussian() + (leader == 3 ? 1.5 : 0);
                double sign = team == 0 ? 1 : -1;
                z += sign * (mmr / size * 1.2 + (leader == 1 ? TRUE_EFFECT : leader == 2 ? -TRUE_EFFECT : 0));
                boolean leaver = p + 1 == leaverIndex;
                if (leaver) z -= sign * 3;
                players.add(new Player(p + 1, team, leader, mmr, leaver ? 300 : seconds));
            }
            boolean won = r.nextDouble() < 1 / (1 + Math.exp(-z));
            for (Player p : players) {
                double push = (won == (p.team == 0) ? 1 : -1);
                double earned = 0;
                int units = 0;
                double pace = 0.6 + r.nextDouble() * 0.8;      // unos entrenan más que otros
                int techAt = 4 + r.nextInt(6);
                for (int k = 1; k <= Math.min(15, seconds / 60); k++) {
                    earned += 1_000 + 150 * k + push * 30 * k + r.nextGaussian() * 120;
                    units += (int) Math.round(3 * pace + r.nextDouble());
                    p.addMinute(k, (long) earned, 300 + r.nextInt(400), (int) Math.max(0, 5 + 3 * k + push * k + r.nextGaussian() * 3),
                            units, 250 * k, k < techAt ? 1 : 2, k / 4);
                }
            }
            TrainingMatch m = new TrainingMatch(19_000 + i / 40, "mapa" + r.nextInt(4), ModelTrainer.WAR, size, seconds, won, players);
            m.itemsKnown = true;
            for (Player p : players) {
                m.powers.add(new FirstUse(p.index, "poder" + p.leaderId % 2, 200 + r.nextInt(300)));
                m.items.add(new FirstUse(p.index, "unidad" + r.nextInt(3), 100 + r.nextInt(300)));
            }
            out.add(m);
        }
        return out;
    }

    private static double effect(String segment, int leader) {
        return model.draft().get(segment).leaders().stream().filter(l -> l.leaderId() == leader).findFirst().orElseThrow().effect();
    }

    @Test
    void separatesTheLeaderFromThePlayersWhoUseIt() {
        assertTrue(effect("WAR-3", 1) > 8 && effect("WAR-3", 1) < 16, "líder bueno: " + effect("WAR-3", 1));
        assertTrue(effect("WAR-3", 2) < -8 && effect("WAR-3", 2) > -16, "líder malo: " + effect("WAR-3", 2));
        // El 3 gana mucho porque lo juegan los mejores, no por el líder.
        AiModel.LeaderEffect three = model.draft().get("WAR-3").leaders().stream().filter(l -> l.leaderId() == 3).findFirst().orElseThrow();
        assertTrue(three.rawWinRate() > 55, "win rate crudo " + three.rawWinRate());
        assertTrue(Math.abs(three.effect()) < 3.5, "efecto real " + three.effect());
    }

    @Test
    void doesNotInventSynergiesWhereThereAreNone() {
        assertTrue(model.draft().get("WAR-3").allies().size() <= 6, "parejas: " + model.draft().get("WAR-3").allies());
        assertTrue(model.draft().get("WAR-3").rivals().size() <= 6);
    }

    @Test
    void theExamUsesLaterMatchesAndTheProbabilitiesAreHonest() {
        AiModel.Evaluation e = model.evaluation();
        assertTrue(e.testMatches() > 1_000);
        assertTrue(e.state().auc() > 0.8, "auc " + e.state().auc());
        assertTrue(e.state().calibrationError() < 0.04, "calibración " + e.state().calibrationError());
        assertTrue(e.draft().logLoss() < 0.69);
        assertTrue(e.state().logLoss() < e.draft().logLoss(), "ver la partida debe predecir mejor que solo los líderes");
    }

    @Test
    void teamsAreInterchangeable() {
        Advisor a = new Advisor(model);
        double one = a.plan(3, 3, 1, List.of(1, 5, 6), List.of(2, 7, 8), null, 0).chance().value();
        double other = a.plan(3, 3, null, List.of(2, 7, 8), List.of(1, 5, 6), null, 0).chance().value();
        assertEquals(100, one + other, 0.21);
        assertTrue(one > 60);
        assertEquals(50, a.plan(3, 3, null, List.of(4, 5, 6), List.of(4, 5, 6), null, 0).chance().value(), 0.01);
    }

    @Test
    void suggestsTheBetterLeaderAndNeverOneAlreadyOnTheTeam() {
        Advice.Plan plan = new Advisor(model).plan(3, 3, 2, List.of(2, 5, 6), List.of(7, 8, 9), null, 0);
        assertEquals(1, plan.swaps().get(0).leaderId());
        assertTrue(plan.swaps().stream().noneMatch(s -> List.of(2, 5, 6).contains(s.leaderId())));
        assertFalse(plan.styles().isEmpty());
        assertFalse(plan.goals().isEmpty());
        assertFalse(plan.powers().isEmpty());
        assertFalse(plan.units().isEmpty(), "con unidades guardadas debe aprender de ellas");
    }

    @Test
    void beingAheadRaisesTheChanceAndLosingAnAllyLowersIt() {
        Advisor a = new Advisor(model);
        double behind = a.situation(3, 8, -1, -1, 0, false, false).chance().value();
        double even = a.situation(3, 8, 0, 0, 0, false, false).chance().value();
        double ahead = a.situation(3, 8, 1, 1, 0, false, false).chance().value();
        assertEquals(50, even, 0.01);
        assertTrue(behind < 45 && ahead > 55);
        Advice.Situation left = a.situation(3, 5, 0, 0, 0, true, false);
        assertTrue(left.chance().value() < 30, "tras el abandono " + left.chance());
        assertEquals(50, left.chanceBefore(), 0.01);
        Advice.Situation enemy = a.situation(3, 5, 0, 0, 0, false, true);
        assertEquals(100, left.chance().value() + enemy.chance().value(), 0.21);
    }

    @Test
    void tellsHowAMatchWasWon() {
        TrainingMatch m = matches.get(0);
        Advice.Story s = new Advisor(model).story(new UUID(0, 1), m);
        assertNotNull(s);
        assertEquals(m.usableMinutes(), s.curve().size());
        assertEquals(m.teamIds[m.firstTeamWon ? 0 : 1], s.teamId());
        assertEquals(m.players.size(), s.players().size());
        s.turns().forEach(t -> assertFalse(t.reasons().contains(StateFeature.SKILL), "el nivel no cambia durante la partida"));
    }

    @Test
    void survivesAShortMatchAndAnUnknownSegment() {
        TrainingMatch m = new TrainingMatch(1, null, 3, 1, 130, true,
                List.of(new Player(1, 0, 1, 0, 130), new Player(2, 1, 2, 0, 130)));
        assertNull(new Advisor(model).story(new UUID(0, 2), m));
        assertNull(new Advisor(model).plan(6, 2, null, List.of(1), List.of(2), null, 0), "no hubo Blitz para aprender");
    }

    @Test
    void savedAndReadBackItIsTheSameModel() {
        JsonMapper json = JsonMapper.builder().build();
        AiModel copy = json.readValue(json.writeValueAsBytes(model), AiModel.class);
        assertEquals(json.writeValueAsString(model), json.writeValueAsString(copy));
        assertEquals(new Advisor(model).situation(3, 8, 1, 0, 0, false, false), new Advisor(copy).situation(3, 8, 1, 0, 0, false, false));
    }

    @Test
    void trainingTwiceGivesTheSameAnswer() {
        List<TrainingMatch> some = matches.subList(0, 4_000);
        AiModel a = ModelTrainer.train(some);
        AiModel b = ModelTrainer.train(some);
        JsonMapper json = JsonMapper.builder().build();
        assertEquals(json.writeValueAsString(a.styles()), json.writeValueAsString(b.styles()));
        assertEquals(json.writeValueAsString(a.draft()), json.writeValueAsString(b.draft()));
        assertEquals(a.levers(), b.levers());
    }
}
