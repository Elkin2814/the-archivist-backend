package com.thearchivist.api.ai.domain.services;

import com.thearchivist.api.ai.domain.models.Advice.*;
import com.thearchivist.api.ai.domain.models.AiModel;
import com.thearchivist.api.ai.domain.models.AiModel.*;
import com.thearchivist.api.ai.domain.models.StateFeature;
import com.thearchivist.api.ai.domain.models.TrainingMatch;
import com.thearchivist.api.ai.domain.models.TrainingMatch.Metric;
import com.thearchivist.api.ai.domain.models.TrainingMatch.Player;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

import static com.thearchivist.api.ai.domain.ml.LogisticRegression.dot;
import static com.thearchivist.api.ai.domain.ml.LogisticRegression.sigmoid;
import static com.thearchivist.api.ai.domain.services.ModelTrainer.round;

/** Convierte lo aprendido en consejos. Código puro: recibe el modelo y la situación, devuelve la respuesta. */
public final class Advisor {

    private static final double POINTS = 25;
    /** Una ventaja "clara" y una "enorme", en desviaciones típicas de lo que se ve en ese minuto. */
    private static final double[] STEP = {0, 0.6, 1.4};
    private static final int EVEN = 2;
    private static final double VAGUE = 0.25;

    private final AiModel model;

    public Advisor(AiModel model) {
        this.model = model;
    }

    // ---------------------------------------------------------------------------------------- plan de partida

    /**
     * @param me     mi líder (debe estar en {@code allies}); nulo para ver solo la composición
     * @param skill  −2 a 2: qué tanto mejor (+) o peor (−) es mi equipo que el rival
     */
    public Plan plan(int gameMode, int teamSize, Integer me, List<Integer> allies, List<Integer> enemies, String mapId, int skill) {
        String segment = ModelTrainer.segment(gameMode, teamSize);
        DraftModel d = model.draft().get(segment);
        if (d == null) return null;
        Tally mine = tally(d, allies, enemies, mapId);
        Chance chance = chance(mine, d, skill);

        List<Swap> swaps = new ArrayList<>();
        if (me != null && allies.contains(me)) {
            for (LeaderEffect e : d.leaders()) {
                if (e.leaderId() == me) continue;
                List<Integer> other = new ArrayList<>(allies);
                other.set(other.indexOf(me), e.leaderId());
                double delta = chance(tally(d, other, enemies, mapId), d, skill).value() - chance.value();
                // Se recomienda solo si la mejora supera la incertidumbre de los dos líderes.
                double margin = Math.hypot(e.margin(), margin(d, me));
                if (delta >= 1 && delta > margin * 0.7) swaps.add(new Swap(e.leaderId(), round(delta, 1)));
            }
            swaps.sort(Comparator.comparingDouble(Swap::delta).reversed());
        }
        LeaderPlan lp = me == null || gameMode != ModelTrainer.WAR ? null : model.plans().get(me + "-" + teamSize);
        return new Plan(segment, chance, mine.leaders, mine.pairs, mine.maps, swaps.subList(0, Math.min(3, swaps.size())), me,
                lp == null ? List.of() : styles(me, teamSize), lp == null ? List.of() : lp.goals(),
                lp == null ? null : lp.tech2Minute(), lp == null ? null : lp.tech3Minute(), lp == null ? null : insight(lp),
                lp == null ? List.of() : lp.powers(), lp == null ? List.of() : lp.units().stream()
                        .map(u -> new UnitNote(u.key(), null, null, u.usage(), u.minute(), u.effect(), u.margin(), u.games())).toList(),
                gameMode == ModelTrainer.WAR ? phases(teamSize) : List.of(), lp == null ? d.matches() : lp.games());
    }

    private static final class Tally {
        double points;
        double variance;
        final List<LeaderNote> leaders = new ArrayList<>();
        final List<PairNote> pairs = new ArrayList<>();
        final List<MapNote> maps = new ArrayList<>();
    }

    private static Tally tally(DraftModel d, List<Integer> allies, List<Integer> enemies, String mapId) {
        Tally t = new Tally();
        side(t, d, allies, Side.ALLY, mapId);
        side(t, d, enemies, Side.ENEMY, mapId);
        for (PairEffect p : d.allies()) {
            if (contains(allies, p)) pair(t, PairKind.ALLIES, p.a(), p.b(), p.effect(), p.games());
            if (contains(enemies, p)) pair(t, PairKind.ENEMIES, p.a(), p.b(), -p.effect(), p.games());
        }
        for (PairEffect p : d.rivals()) {
            if (allies.contains(p.a()) && enemies.contains(p.b())) pair(t, PairKind.RIVALS, p.a(), p.b(), p.effect(), p.games());
            if (allies.contains(p.b()) && enemies.contains(p.a())) pair(t, PairKind.RIVALS, p.b(), p.a(), -p.effect(), p.games());
        }
        return t;
    }

    private static void side(Tally t, DraftModel d, List<Integer> leaders, Side side, String mapId) {
        double sign = side == Side.ALLY ? 1 : -1;
        for (int id : leaders) {
            for (LeaderEffect e : d.leaders()) {
                if (e.leaderId() != id) continue;
                t.points += sign * e.effect();
                t.variance += e.margin() * e.margin();
                t.leaders.add(new LeaderNote(id, side, e.effect(), e.margin(), e.rawWinRate(), e.games()));
            }
            if (mapId == null) continue;
            for (MapEffect e : d.maps()) {
                if (e.leaderId() != id || !e.mapId().equals(mapId)) continue;
                t.points += sign * e.effect();
                t.maps.add(new MapNote(id, side, round(sign * e.effect(), 1), e.games()));
            }
        }
    }

    private static void pair(Tally t, PairKind kind, int a, int b, double effect, int games) {
        t.points += effect;
        t.pairs.add(new PairNote(kind, a, b, round(effect, 1), games));
    }

    private static boolean contains(List<Integer> team, PairEffect p) {
        int first = team.indexOf(p.a());
        return first >= 0 && team.lastIndexOf(p.b()) >= 0 && (p.a() != p.b() || team.lastIndexOf(p.b()) != first);
    }

    private Chance chance(Tally t, DraftModel d, int skill) {
        StateModel state = model.state().get("WAR");
        double unit = state == null || state.spread().isEmpty() ? 1 : state.spread().get(0)[StateFeature.SKILL.ordinal()];
        double gap = Integer.signum(skill) * STEP[Math.min(2, Math.abs(skill))] * unit * 0.6;
        double z = t.points / POINTS + d.skill()[0] * gap + d.skill()[1] * Math.max(-1, Math.min(1, gap));
        double m = Math.sqrt(t.variance) / POINTS;
        return new Chance(percent(z), percent(z - m), percent(z + m), d.matches());
    }

    private static double margin(DraftModel d, int leader) {
        return d.leaders().stream().filter(e -> e.leaderId() == leader).mapToDouble(LeaderEffect::margin).findFirst().orElse(0);
    }

    private List<StyleNote> styles(int leader, int teamSize) {
        List<StyleNote> out = new ArrayList<>();
        for (Style s : model.styles().styles()) {
            StyleStat x = s.leaders().get(leader + "-" + teamSize);
            if (x != null) out.add(new StyleNote(s.key(), x.effect(), x.margin(), x.games(), x.unitsAt3(), x.unitsAt6(), x.techMinute(), x.powersAt6()));
        }
        out.sort(Comparator.comparingDouble(StyleNote::effect).reversed());
        return out;
    }

    /** Se mira al minuto 10 (o el último con datos): ahí ya se separan ganadores y perdedores, y aún se puede corregir. */
    private static Insight insight(LeaderPlan lp) {
        Goal g = lp.goals().stream().filter(x -> x.minute() <= 10).reduce((a, b) -> b).orElse(null);
        if (g == null) return null;
        double army = ratio(g.population(), g.losersPopulation());
        double units = ratio(g.units(), g.losersUnits());
        double economy = ratio(g.earned(), g.losersEarned());
        if (army - units >= 0.10 && army >= economy) return new Insight(InsightKey.KEEP_ARMY, g.minute(), g.population(), g.losersPopulation());
        if (units >= economy) return new Insight(InsightKey.PRODUCE_MORE, g.minute(), g.units(), g.losersUnits());
        return new Insight(InsightKey.MORE_ECONOMY, g.minute(), g.earned(), g.losersEarned());
    }

    private static double ratio(int a, int b) {
        return b == 0 ? 0 : (double) a / b - 1;
    }

    private List<PhaseAdvice> phases(int teamSize) {
        List<PhaseAdvice> out = new ArrayList<>();
        for (String phase : List.of("2-4", "5-7", "8-10", "11-13")) {
            List<LeverNote> notes = notes(l -> l.teamSize() == teamSize && l.phase().equals(phase) && l.situation() == EVEN);
            if (!notes.isEmpty()) out.add(new PhaseAdvice(phase, notes));
        }
        return out;
    }

    private List<LeverNote> notes(java.util.function.Predicate<Lever> filter) {
        return model.levers().stream().filter(filter).map(Advisor::note)
                .sorted(Comparator.comparingDouble(LeverNote::effect).reversed()).toList();
    }

    private static LeverNote note(Lever l) {
        return new LeverNote(l.key(), l.effect(), l.margin(), Math.abs(l.effect()) > l.margin(), l.games());
    }

    // ------------------------------------------------------------------------------------------ qué hago si...

    /**
     * @param economy −2 a 2 frente al rival (igual para {@code army} y {@code tech})
     */
    public Situation situation(int teamSize, int minute, int economy, int army, int tech, boolean allyLeft, boolean enemyLeft) {
        StateModel state = model.state().get("WAR");
        if (state == null || state.coefficients().isEmpty()) return null;
        int k = Math.max(1, Math.min(state.coefficients().size(), minute));
        double p = described(state, k, economy, army, tech, 0);
        int level = ModelTrainer.situation(p);
        Double before = null;
        Chance chance;
        if (allyLeft != enemyLeft && teamSize > 1) {
            // Tras un abandono no se confía en la fórmula: se cuenta qué pasó en las partidas donde ocurrió.
            LeaverCell cell = leaver(teamSize, allyLeft ? level : 4 - level);
            if (cell == null) return null;
            before = round(100 * p, 1);
            chance = counted(cell, enemyLeft);
        } else {
            // El margen es lo impreciso de describir una partida con palabras: un "un poco mejor" puede ser algo más o menos.
            chance = new Chance(percent(logit(p)), percent(logit(described(state, k, economy, army, tech, -VAGUE))),
                    percent(logit(described(state, k, economy, army, tech, VAGUE))), state.matches());
        }
        String phase = phase(k);
        List<LeverNote> all = allyLeft && !enemyLeft
                ? model.afterLeaver().stream().filter(l -> l.teamSize() == teamSize).map(Advisor::note)
                        .sorted(Comparator.comparingDouble(LeverNote::effect).reversed()).toList()
                : notes(l -> l.teamSize() == teamSize && l.phase().equals(phase) && l.situation() == level);
        if (all.isEmpty() && allyLeft) all = notes(l -> l.teamSize() == teamSize && l.phase().equals(phase) && l.situation() == Math.min(level, 1));
        return new Situation(teamSize, k, level, chance, before, allyLeft, enemyLeft,
                all.stream().filter(l -> l.clear() && l.effect() > 0).toList(),
                all.stream().filter(l -> !(l.clear() && l.effect() > 0)).toList());
    }

    /** Probabilidad de una partida descrita con palabras; {@code shift} mueve todo un poco a favor o en contra. */
    private static double described(StateModel state, int minute, int economy, int army, int tech, double shift) {
        double[] spread = state.spread().get(minute - 1);
        double[] x = new double[StateFeature.COUNT];
        double e = step(economy) + shift;
        double a = step(army) + shift;
        x[StateFeature.ECONOMY.ordinal()] = e * spread[StateFeature.ECONOMY.ordinal()];
        x[StateFeature.ARMY.ordinal()] = a * spread[StateFeature.ARMY.ordinal()];
        x[StateFeature.TECH.ordinal()] = step(tech) * spread[StateFeature.TECH.ordinal()];
        // La experiencia de mando sube con los combates: acompaña a medias al ejército y la economía.
        x[StateFeature.COMMAND.ordinal()] = 0.25 * (a + e) * spread[StateFeature.COMMAND.ordinal()];
        return sigmoid(dot(x, state.coefficients().get(minute - 1)));
    }

    private static final int MIN_LEAVER_GAMES = 20;

    /** Las partidas en esa misma situación; si hubo muy pocas, las de la situación más parecida. */
    private LeaverCell leaver(int teamSize, int level) {
        return model.leavers().stream().filter(c -> c.teamSize() == teamSize && c.games() >= MIN_LEAVER_GAMES)
                .min(Comparator.comparingInt((LeaverCell c) -> Math.abs(c.situation() - level)).thenComparingInt(LeaverCell::situation))
                .orElse(null);
    }

    /** Proporción observada con intervalo de Wilson al 95 %. */
    private static Chance counted(LeaverCell cell, boolean invert) {
        double n = cell.games();
        double q = invert ? 1 - cell.wins() / n : cell.wins() / n;
        double z = 1.96;
        double center = (q + z * z / (2 * n)) / (1 + z * z / n);
        double half = z * Math.sqrt(q * (1 - q) / n + z * z / (4 * n * n)) / (1 + z * z / n);
        return new Chance(round(100 * q, 1), round(100 * Math.max(0, center - half), 1), round(100 * Math.min(1, center + half), 1), cell.games());
    }

    private static double step(int v) {
        return Integer.signum(v) * STEP[Math.min(2, Math.abs(v))];
    }

    static String phase(int minute) {
        return minute <= 4 ? "2-4" : minute <= 7 ? "5-7" : minute <= 10 ? "8-10" : "11-13";
    }

    public OpponentBrief opponent(int leader, int teamSize) {
        DraftModel d = model.draft().get(ModelTrainer.segment(ModelTrainer.WAR, teamSize));
        LeaderPlan lp = model.plans().get(leader + "-" + teamSize);
        if (d == null || lp == null) return null;
        LeaderEffect e = d.leaders().stream().filter(x -> x.leaderId() == leader).findFirst().orElse(null);
        if (e == null) return null;
        List<Power> early = lp.powers().stream().filter(p -> p.usage() >= 0.15)
                .sorted(Comparator.comparingDouble(Power::minute)).limit(4).toList();
        List<PairNote> counters = new ArrayList<>();
        for (PairEffect p : d.rivals()) {
            if (p.a() == leader && p.effect() < 0) counters.add(new PairNote(PairKind.RIVALS, p.b(), leader, -p.effect(), p.games()));
            if (p.b() == leader && p.effect() > 0) counters.add(new PairNote(PairKind.RIVALS, p.a(), leader, p.effect(), p.games()));
        }
        return new OpponentBrief(leader, e.effect(), e.margin(), styles(leader, teamSize), early,
                lp.goals().stream().filter(g -> g.minute() <= 8).toList(), lp.tech2Minute(), counters);
    }

    /** Líderes a igualdad de nivel, del que más suma al que menos. */
    public List<LeaderNote> ranking(int gameMode, int teamSize) {
        DraftModel d = model.draft().get(ModelTrainer.segment(gameMode, teamSize));
        if (d == null) return List.of();
        return d.leaders().stream().map(e -> new LeaderNote(e.leaderId(), Side.ALLY, e.effect(), e.margin(), e.rawWinRate(), e.games())).toList();
    }

    /** El meta sin el sesgo de quién juega cada líder: líderes, parejas, enfrentamientos, mapas y aperturas. */
    public Meta meta(int gameMode, int teamSize) {
        DraftModel d = model.draft().get(ModelTrainer.segment(gameMode, teamSize));
        if (d == null) return null;
        boolean war = gameMode == ModelTrainer.WAR;
        List<PairNote> duos = d.allies().stream().map(p -> new PairNote(PairKind.ALLIES, p.a(), p.b(), round(p.effect(), 1), p.games()))
                .sorted(Comparator.comparingDouble(PairNote::effect).reversed()).toList();
        // Cada enfrentamiento se cuenta desde el lado que sale ganando.
        List<PairNote> rivals = d.rivals().stream()
                .map(p -> p.effect() >= 0 ? new PairNote(PairKind.RIVALS, p.a(), p.b(), round(p.effect(), 1), p.games())
                        : new PairNote(PairKind.RIVALS, p.b(), p.a(), round(-p.effect(), 1), p.games()))
                .sorted(Comparator.comparingDouble(PairNote::effect).reversed()).toList();
        List<MapLine> maps = d.maps().stream().map(e -> new MapLine(e.leaderId(), e.mapId(), round(e.effect(), 1), e.games()))
                .sorted(Comparator.comparingDouble((MapLine e) -> -Math.abs(e.effect()))).toList();
        List<StyleLine> styles = !war ? List.of() : model.styles().styles().stream()
                .map(s -> new StyleLine(s.key(), round(100 * s.share(), 1), s.bySize().get(teamSize)))
                .filter(s -> s.effect() != null)
                .sorted(Comparator.comparingDouble(StyleLine::effect).reversed()).toList();
        return new Meta(ranking(gameMode, teamSize), duos, rivals, maps, styles, war && teamSize == 1 ? model.styles().duels() : List.of(), d.matches());
    }

    /** Cuánto ayuda subir de tecnología en cada fase, yendo atrás, parejo o adelante. */
    public List<TechWindow> techWindows(int teamSize) {
        List<TechWindow> out = new ArrayList<>();
        for (Lever l : model.levers()) {
            if (l.key() == LeverKey.TECH_UP && l.teamSize() == teamSize && l.situation() >= 1 && l.situation() <= 3) {
                out.add(new TechWindow(l.phase(), l.situation(), note(l)));
            }
        }
        return out;
    }

    // --------------------------------------------------------------------------------------- análisis de partida

    private static final double TURN = 0.12;
    private static final int MAX_TURNS = 3;

    public Story story(UUID matchId, TrainingMatch m) {
        StateModel state = model.state().get(m.gameMode == ModelTrainer.BLITZ ? "BLITZ" : "WAR");
        if (state == null) return null;
        double[] raw = ModelTrainer.curve(state, m);
        if (raw.length < 2) return null;
        // Se cuenta desde el lado del ganador: "cómo se ganó".
        int winner = m.firstTeamWon ? 0 : 1;
        double[] curve = new double[raw.length];
        for (int i = 0; i < raw.length; i++) curve[i] = winner == 0 ? raw[i] : 1 - raw[i];
        DraftModel d = model.draft().get(ModelTrainer.segment(m.gameMode, m.teamSize));
        double z = d == null ? 0 : ModelTrainer.skillLogit(d, m) + ModelTrainer.leaderLogit(d, m);
        double start = sigmoid(winner == 0 ? z : -z);

        Integer decided = null;
        for (int k = curve.length; k >= 1 && curve[k - 1] >= 0.75; k--) decided = k;
        boolean upset = start < 0.4;
        for (double p : curve) upset |= p < 0.25;
        List<Double> points = new ArrayList<>();
        for (double p : curve) points.add(round(100 * p, 1));
        return new Story(matchId, m.teamIds[winner], true, round(100 * start, 1), points, turns(state, m, winner, curve), decided,
                upset, reports(m));
    }

    private static List<Turn> turns(StateModel state, TrainingMatch m, int winner, double[] curve) {
        List<Turn> found = new ArrayList<>();
        for (int k = 1; k < curve.length; k++) {
            for (int span = 1; span <= 2 && k + span <= curve.length; span++) {
                double change = curve[k + span - 1] - curve[k - 1];
                if (Math.abs(change) >= TURN) {
                    found.add(new Turn(k, k + span, round(100 * curve[k - 1], 1), round(100 * curve[k + span - 1], 1), List.of()));
                }
            }
        }
        found.sort(Comparator.comparingDouble((Turn t) -> -Math.abs(t.to() - t.from())));
        List<Turn> kept = new ArrayList<>();
        for (Turn t : found) {
            if (kept.size() == MAX_TURNS) break;
            boolean overlaps = kept.stream().anyMatch(o -> t.fromMinute() < o.toMinute() && o.fromMinute() < t.toMinute());
            if (!overlaps) kept.add(new Turn(t.fromMinute(), t.toMinute(), t.from(), t.to(), reasons(state, m, winner, t)));
        }
        kept.sort(Comparator.comparingInt(Turn::fromMinute));
        return kept;
    }

    /** Las variables cuyo aporte más empujó en la dirección del vuelco. */
    private static List<StateFeature> reasons(StateModel state, TrainingMatch m, int winner, Turn t) {
        double[] a = contributions(state, m, winner, t.fromMinute());
        double[] b = contributions(state, m, winner, t.toMinute());
        double direction = Math.signum(t.to() - t.from());
        List<StateFeature> order = new ArrayList<>(List.of(StateFeature.ECONOMY, StateFeature.ARMY, StateFeature.TECH,
                StateFeature.COMMAND, StateFeature.PLAYERS));
        order.sort(Comparator.comparingDouble(f -> -direction * (b[f.ordinal()] - a[f.ordinal()])));
        double top = direction * (b[order.get(0).ordinal()] - a[order.get(0).ordinal()]);
        return order.stream().filter(f -> {
            double push = direction * (b[f.ordinal()] - a[f.ordinal()]);
            return push > 0.1 && push >= top * 0.4;
        }).limit(2).toList();
    }

    private static double[] contributions(StateModel state, TrainingMatch m, int team, int minute) {
        double[] x = new double[StateFeature.COUNT];
        StateFeatures.fill(x, StateFeatures.team(m, team, minute), StateFeatures.team(m, 1 - team, minute), m.teamSize);
        double[] c = state.coefficients().get(minute - 1);
        for (int i = 0; i < x.length; i++) x[i] *= c[i];
        return x;
    }

    private List<PlayerReport> reports(TrainingMatch m) {
        if (m.gameMode != ModelTrainer.WAR) return List.of();
        List<PlayerReport> out = new ArrayList<>();
        for (Player p : m.players) {
            LeaderPlan lp = model.plans().get(p.leaderId + "-" + m.teamSize);
            if (lp == null) continue;
            List<Check> checks = new ArrayList<>();
            for (Goal g : lp.goals()) {
                if (g.minute() > p.minutes() || g.minute() * 60 > p.seconds) break;
                int earned = p.value(g.minute(), Metric.EARNED);
                int population = p.value(g.minute(), Metric.POPULATION);
                checks.add(new Check(g.minute(), earned, g.earned(), population, g.population(),
                        p.value(g.minute(), Metric.UNITS), g.units(), grade(earned, g.earned(), 0.07), grade(population, g.population(), 0.2)));
            }
            if (!checks.isEmpty()) out.add(new PlayerReport(p.index, p.leaderId, checks));
        }
        return out;
    }

    private static int grade(int value, int goal, double tolerance) {
        if (goal == 0) return 0;
        double r = (double) value / goal - 1;
        return r < -tolerance ? -1 : r > tolerance ? 1 : 0;
    }

    // --------------------------------------------------------------------------------------------------- piezas

    private static double percent(double z) {
        // Nunca se promete una victoria ni una derrota segura.
        return round(100 * Math.max(0.01, Math.min(0.99, sigmoid(z))), 1);
    }

    private static double logit(double p) {
        double q = Math.max(1e-6, Math.min(1 - 1e-6, p));
        return Math.log(q / (1 - q));
    }

    /** Quita nulos y repetidos imposibles antes de armar un equipo. */
    public static List<Integer> clean(Collection<Integer> leaders) {
        return leaders == null ? List.of() : leaders.stream().filter(Objects::nonNull).filter(l -> l >= 1 && l <= 16).toList();
    }
}
