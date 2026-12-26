package com.thearchivist.api.ai.domain.services;

import com.thearchivist.api.ai.domain.ml.KMeans;
import com.thearchivist.api.ai.domain.ml.LogisticRegression;
import com.thearchivist.api.ai.domain.ml.Metrics;
import com.thearchivist.api.ai.domain.ml.Shrinkage;
import com.thearchivist.api.ai.domain.ml.Shrinkage.Estimate;
import com.thearchivist.api.ai.domain.models.AiModel;
import com.thearchivist.api.ai.domain.models.AiModel.*;
import com.thearchivist.api.ai.domain.models.StateFeature;
import com.thearchivist.api.ai.domain.models.TrainingMatch;
import com.thearchivist.api.ai.domain.models.TrainingMatch.FirstUse;
import com.thearchivist.api.ai.domain.models.TrainingMatch.Metric;
import com.thearchivist.api.ai.domain.models.TrainingMatch.Player;

import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Function;

import static com.thearchivist.api.ai.domain.ml.LogisticRegression.dot;
import static com.thearchivist.api.ai.domain.ml.LogisticRegression.sigmoid;

/**
 * Aprende de las partidas archivadas. Es código puro (sin Spring ni base de datos).
 *
 * <ol>
 *   <li><b>Estado minuto a minuto</b>: regresión logística por minuto. En pruebas con las mismas partidas, árboles
 *       (LightGBM) y redes neuronales mejoraron el error menos del 2 %: no justifican otro servidor.</li>
 *   <li><b>Composición</b>: efecto de cada líder a igualdad de nivel, más parejas y mapas encogidos hacia cero.</li>
 *   <li><b>Estilos</b>: k-means sobre las decisiones de los primeros 6 minutos, relativas a cada líder.</li>
 *   <li><b>Palancas, poderes y abandonos</b>: resultado real menos el que ya se esperaba en ese momento.</li>
 * </ol>
 * Las palancas y los poderes son asociaciones medidas en igualdad de situación, no experimentos: por eso cada uno lleva
 * su margen de error y la web los presenta como "suele ayudar".
 */
public final class ModelTrainer {

    public static final int WAR = 3;
    public static final int BLITZ = 6;
    private static final List<Integer> GOAL_MINUTES = List.of(2, 4, 6, 8, 10, 12, 14);
    private static final int LEADERS = 16;
    private static final int STYLE_MINUTE = 6;
    private static final int STYLES = 4;
    /** Una decisión se mide por lo que pasa en los dos minutos siguientes. */
    private static final int WINDOW = 2;
    private static final int LEAVE_SECONDS = 120;
    private static final int MIN_SEGMENT = 1500;
    /** Con menos partidas que estas, las unidades de un líder no dicen nada fiable. */
    private static final int MIN_ITEM_GAMES = 300;
    private static final double TEST_SHARE = 0.15;
    /** De puntos en escala logística a puntos porcentuales en una partida pareja. */
    private static final double POINTS = 25;

    private ModelTrainer() {}

    public static String segment(int gameMode, int teamSize) {
        return (gameMode == BLITZ ? "BLITZ-" : "WAR-") + teamSize;
    }

    public static AiModel train(List<TrainingMatch> input) {
        List<TrainingMatch> matches = new ArrayList<>(input);
        matches.sort(Comparator.comparingLong(m -> m.day));
        Evaluation evaluation = evaluate(matches);

        Map<String, StateModel> state = states(matches);
        Map<String, List<TrainingMatch>> segments = bySegment(matches);
        Map<String, DraftModel> draft = new TreeMap<>();
        segments.forEach((key, list) -> {
            if (list.size() >= MIN_SEGMENT) draft.put(key, draft(list));
        });

        List<TrainingMatch> war = matches.stream().filter(m -> m.gameMode == WAR).toList();
        StateModel warState = state.get("WAR");
        Map<TrainingMatch, double[]> expected = new HashMap<>();   // identidad: TrainingMatch no redefine equals
        if (warState != null) for (TrainingMatch m : war) expected.put(m, curve(warState, m));
        StyleModel styles = styles(war, draft);
        LeverResult levers = levers(war, expected);
        LeaverResult leavers = leavers(war, expected);
        Map<String, LeaderPlan> plans = plans(war, draft, expected);

        Map<String, Integer> counts = new TreeMap<>();
        segments.forEach((k, v) -> counts.put(k, v.size()));
        int minutes = matches.stream().mapToInt(m -> m.players.stream().mapToInt(Player::minutes).sum()).sum();
        DataInfo data = new DataInfo(matches.size(), minutes, date(matches.get(0).day),
                date(matches.get(matches.size() - 1).day), counts);
        return new AiModel(AiModel.SCHEMA, Instant.now(), data, evaluation, state, draft, styles, levers.levers(),
                leavers.cells(), leavers.levers(), plans);
    }

    // ------------------------------------------------------------------------------------------------ examen

    private static Evaluation evaluate(List<TrainingMatch> sorted) {
        int cut = (int) (sorted.size() * (1 - TEST_SHARE));
        // El corte se mueve al cambio de día: ningún día queda repartido entre aprender y examinar.
        while (cut < sorted.size() && cut > 0 && sorted.get(cut).day == sorted.get(cut - 1).day) cut++;
        List<TrainingMatch> past = sorted.subList(0, cut);
        List<TrainingMatch> future = sorted.subList(cut, sorted.size());
        if (past.isEmpty() || future.isEmpty()) return null;

        Map<String, StateModel> state = states(past);
        Map<String, DraftModel> draft = new HashMap<>();
        bySegment(past).forEach((k, v) -> {
            if (v.size() >= MIN_SEGMENT) draft.put(k, draft(v));
        });
        return exam(state, draft, future);
    }

    /** Examina un modelo ya entrenado con unas partidas. Sirve también para comparar el modelo nuevo con el que está en uso. */
    public static Evaluation exam(Map<String, StateModel> state, Map<String, DraftModel> draft, List<TrainingMatch> future) {
        Metrics.Collector all = new Metrics.Collector();
        Map<Integer, Metrics.Collector> perMinute = new TreeMap<>();
        Metrics.Collector leadersOnly = new Metrics.Collector();
        Metrics.Collector skillOnly = new Metrics.Collector();
        Metrics.Collector both = new Metrics.Collector();
        for (TrainingMatch m : future) {
            StateModel sm = state.get(m.gameMode == BLITZ ? "BLITZ" : "WAR");
            if (sm != null) {
                double[] c = curve(sm, m);
                for (int k = 1; k <= c.length; k++) {
                    all.add(c[k - 1], m.firstTeamWon);
                    if (k % 5 == 0 || k == 1) perMinute.computeIfAbsent(k, x -> new Metrics.Collector()).add(c[k - 1], m.firstTeamWon);
                }
            }
            DraftModel d = draft.get(segment(m.gameMode, m.teamSize));
            if (d == null) continue;
            double leaders = leaderLogit(d, m);
            double skill = skillLogit(d, m);
            leadersOnly.add(sigmoid(leaders), m.firstTeamWon);
            skillOnly.add(sigmoid(skill), m.firstTeamWon);
            both.add(sigmoid(leaders + skill), m.firstTeamWon);
        }
        Map<Integer, Metrics.Report> byMinute = new TreeMap<>();
        perMinute.forEach((k, v) -> byMinute.put(k, v.report()));
        LocalDate from = future.stream().mapToLong(m -> m.day).min().stream().mapToObj(ModelTrainer::date).findFirst().orElse(null);
        return new Evaluation(from, future.size(), all.report(), byMinute, leadersOnly.report(), skillOnly.report(), both.report());
    }

    // ---------------------------------------------------------------------------------------- minuto a minuto

    private static Map<String, StateModel> states(List<TrainingMatch> matches) {
        Map<String, StateModel> out = new TreeMap<>();
        for (int mode : new int[]{WAR, BLITZ}) {
            List<TrainingMatch> list = matches.stream().filter(m -> m.gameMode == mode).toList();
            if (list.size() >= MIN_SEGMENT) out.put(mode == BLITZ ? "BLITZ" : "WAR", state(list));
        }
        return out;
    }

    private static StateModel state(List<TrainingMatch> matches) {
        int f = StateFeature.COUNT;
        List<double[]> coefficients = new ArrayList<>();
        List<double[]> spreads = new ArrayList<>();
        for (int minute = 1; minute <= TrainingMatch.MAX_MINUTE; minute++) {
            List<double[]> rows = new ArrayList<>();
            List<Boolean> won = new ArrayList<>();
            for (TrainingMatch m : matches) {
                if (m.usableMinutes() < minute) continue;
                double[] x = new double[f];
                StateFeatures.fill(x, StateFeatures.team(m, 0, minute), StateFeatures.team(m, 1, minute), m.teamSize);
                rows.add(x);
                won.add(m.firstTeamWon);
            }
            if (rows.size() < 500) {
                // Muy pocas partidas llegan hasta aquí (Blitz): se repite el último minuto que sí se pudo aprender.
                if (coefficients.isEmpty()) return new StateModel(List.of(), List.of(), matches.size());
                coefficients.add(coefficients.get(coefficients.size() - 1));
                spreads.add(spreads.get(spreads.size() - 1));
                continue;
            }
            double[] spread = new double[f];
            for (double[] x : rows) for (int i = 0; i < f; i++) spread[i] += x[i] * x[i];
            for (int i = 0; i < f; i++) spread[i] = Math.max(1e-6, Math.sqrt(spread[i] / rows.size()));
            double[] ridge = new double[f];
            Arrays.fill(ridge, 1);
            double[] beta = LogisticRegression.fit(new LogisticRegression.Rows() {
                @Override
                public int size() {
                    return rows.size();
                }

                @Override
                public double read(int row, double[] x) {
                    double[] raw = rows.get(row);
                    for (int i = 0; i < f; i++) x[i] = raw[i] / spread[i];
                    return won.get(row) ? 1 : 0;
                }
            }, f, ridge).coefficients();
            for (int i = 0; i < f; i++) {
                beta[i] = round(beta[i] / spread[i], 5);
                spread[i] = round(spread[i], 5);
            }
            coefficients.add(beta);
            spreads.add(spread);
        }
        return new StateModel(coefficients, spreads, matches.size());
    }

    /** Probabilidad del primer equipo en cada minuto utilizable. */
    public static double[] curve(StateModel model, TrainingMatch m) {
        int minutes = Math.min(m.usableMinutes(), model.coefficients().size());
        double[] out = new double[minutes];
        double[] x = new double[StateFeature.COUNT];
        for (int k = 1; k <= minutes; k++) {
            StateFeatures.fill(x, StateFeatures.team(m, 0, k), StateFeatures.team(m, 1, k), m.teamSize);
            out[k - 1] = sigmoid(dot(x, model.coefficients().get(k - 1)));
        }
        return out;
    }

    // -------------------------------------------------------------------------------------------- composición

    private static double mmrGap(TrainingMatch m) {
        double gap = 0;
        for (Player p : m.players) gap += p.team == 0 ? p.mmr : -p.mmr;
        return gap / m.teamSize;
    }

    /** Las diferencias grandes de nivel pesan menos por punto que las pequeñas: una recta que se dobla en 1. */
    private static double skillLogit(double[] skill, double gap) {
        return skill[0] * gap + skill[1] * Math.max(-1, Math.min(1, gap));
    }

    static double skillLogit(DraftModel d, TrainingMatch m) {
        return skillLogit(d.skill(), mmrGap(m));
    }

    static double leaderLogit(DraftModel d, TrainingMatch m) {
        double z = 0;
        for (Player p : m.players) {
            for (LeaderEffect e : d.leaders()) if (e.leaderId() == p.leaderId) z += (p.team == 0 ? 1 : -1) * e.effect() / POINTS;
        }
        return z;
    }

    private static DraftModel draft(List<TrainingMatch> matches) {
        int f = 2 + LEADERS;
        double[] ridge = new double[f];
        Arrays.fill(ridge, 2, f, 8);
        ridge[0] = ridge[1] = 1e-3;
        LogisticRegression.Fit fit = LogisticRegression.fit(new LogisticRegression.Rows() {
            @Override
            public int size() {
                return matches.size();
            }

            @Override
            public double read(int row, double[] x) {
                TrainingMatch m = matches.get(row);
                Arrays.fill(x, 0);
                x[0] = mmrGap(m);
                x[1] = Math.max(-1, Math.min(1, x[0]));
                for (Player p : m.players) if (known(p.leaderId)) x[1 + p.leaderId] += p.team == 0 ? 1 : -1;
                return m.firstTeamWon ? 1 : 0;
            }
        }, f, ridge);
        double[] beta = fit.coefficients();
        double mean = 0;
        for (int l = 0; l < LEADERS; l++) mean += beta[2 + l] / LEADERS;

        int[] games = new int[LEADERS + 1];
        int[] wins = new int[LEADERS + 1];
        for (TrainingMatch m : matches) {
            for (Player p : m.players) {
                if (!known(p.leaderId)) continue;
                games[p.leaderId]++;
                if (m.won(p.team)) wins[p.leaderId]++;
            }
        }
        List<LeaderEffect> leaders = new ArrayList<>();
        for (int l = 1; l <= LEADERS; l++) {
            if (games[l] == 0) continue;
            leaders.add(new LeaderEffect(l, round((beta[1 + l] - mean) * POINTS, 2),
                    round(1.96 * POINTS * contrastError(fit.covariance(), 1 + l), 2),
                    round(100.0 * wins[l] / games[l], 1), games[l]));
        }
        leaders.sort(Comparator.comparingDouble(LeaderEffect::effect).reversed());

        double[] skill = {round(beta[0], 4), round(beta[1], 4)};
        // Lo que el nivel y los líderes no explican, repartido por pareja, enfrentamiento y mapa.
        Residuals<Long> allies = new Residuals<>();
        Residuals<Long> rivals = new Residuals<>();
        Residuals<String> maps = new Residuals<>();
        DraftModel base = new DraftModel(matches.size(), skill, leaders, List.of(), List.of(), List.of());
        for (TrainingMatch m : matches) {
            double p = sigmoid(skillLogit(base, m) + leaderLogit(base, m));
            double r = (m.firstTeamWon ? 1 : 0) - p;
            double w = p * (1 - p);
            for (int i = 0; i < m.players.size(); i++) {
                Player a = m.players.get(i);
                if (!known(a.leaderId)) continue;
                double sign = a.team == 0 ? 1 : -1;
                if (m.mapId != null) maps.add(a.leaderId + "|" + m.mapId, m.day, sign * r, w);
                for (int j = i + 1; j < m.players.size(); j++) {
                    Player b = m.players.get(j);
                    if (!known(b.leaderId)) continue;
                    boolean ordered = a.leaderId <= b.leaderId;
                    long key = ordered ? a.leaderId * 100L + b.leaderId : b.leaderId * 100L + a.leaderId;
                    if (a.team == b.team) allies.add(key, m.day, sign * r, w);
                    else if (a.leaderId != b.leaderId) rivals.add(key, m.day, (ordered ? sign : -sign) * r, w);
                }
            }
        }
        List<MapEffect> mapEffects = maps.significant().stream()
                .map(e -> new MapEffect(Integer.parseInt(e.key().substring(0, e.key().indexOf('|'))),
                        e.key().substring(e.key().indexOf('|') + 1), e.points(), e.games()))
                .toList();
        return new DraftModel(matches.size(), skill, leaders, pairs(allies), pairs(rivals), mapEffects);
    }

    private static List<PairEffect> pairs(Residuals<Long> residuals) {
        return residuals.significant().stream()
                .map(e -> new PairEffect((int) (e.key() / 100), (int) (e.key() % 100), e.points(), e.games()))
                .toList();
    }

    /** Error típico de "este líder contra el promedio de los 16" (la covarianza sola incluye un nivel común sin sentido). */
    private static double contrastError(double[][] cov, int column) {
        double own = cov[column][column];
        double withAll = 0;
        double all = 0;
        for (int i = 2; i < cov.length; i++) {
            withAll += cov[column][i] / LEADERS;
            for (int j = 2; j < cov.length; j++) all += cov[i][j] / (LEADERS * LEADERS);
        }
        return Math.sqrt(Math.max(0, own - 2 * withAll + all));
    }

    private static boolean known(int leaderId) {
        return leaderId >= 1 && leaderId <= LEADERS;
    }

    /**
     * Acumula residuos por clave. La varianza se mide entre días (y no entre partidas): un mismo dúo jugando 30 partidas
     * seguidas una noche cuenta casi como una sola observación, así que no puede fabricar una "sinergia".
     */
    private static final class Residuals<K> {
        private static final int MIN_GAMES = 60;
        private static final double MIN_POINTS = 1.0;
        private static final double MIN_Z = 2.0;

        private static final class Cell {
            double sum;
            double weight;
            double squaredDays;
            double today;
            long day = Long.MIN_VALUE;
            int games;

            void add(long d, double r, double w) {
                if (d != day) {
                    squaredDays += today * today;
                    today = 0;
                    day = d;
                }
                today += r;
                sum += r;
                weight += w;
                games++;
            }

            Estimate estimate() {
                double squares = squaredDays + today * today;
                return new Estimate(sum / weight, Math.max(squares, weight) / (weight * weight));
            }
        }

        record Effect<K>(K key, double points, int games) {}

        private final Map<K, Cell> cells = new HashMap<>();

        void add(K key, long day, double r, double w) {
            cells.computeIfAbsent(key, k -> new Cell()).add(day, r, w);
        }

        List<Effect<K>> significant() {
            Map<K, Estimate> estimates = new HashMap<>();
            cells.forEach((k, c) -> {
                if (c.games >= MIN_GAMES) estimates.put(k, c.estimate());
            });
            double truth = Shrinkage.trueVariance(estimates.values());
            List<Effect<K>> out = new ArrayList<>();
            estimates.forEach((k, e) -> {
                double points = Shrinkage.shrink(e, truth) * POINTS;
                double z = Math.abs(e.effect()) / Math.sqrt(e.variance());
                if (Math.abs(points) >= MIN_POINTS && z >= MIN_Z) out.add(new Effect<>(k, round(points, 1), cells.get(k).games));
            });
            out.sort(Comparator.comparingDouble((Effect<K> e) -> -Math.abs(e.points())).thenComparing(e -> e.key().toString()));
            return out;
        }
    }

    // ------------------------------------------------------------------------------------------------ estilos

    private static final int STYLE_FEATURES = 4;   // unidades al 3, unidades al 6, minuto de tecnología 2, poderes al 6

    private record Opening(TrainingMatch match, Player player, float[] raw, float[] z, double residual) {}

    private static StyleModel styles(List<TrainingMatch> war, Map<String, DraftModel> draft) {
        List<Opening> openings = new ArrayList<>();
        for (TrainingMatch m : war) {
            DraftModel d = draft.get(segment(WAR, m.teamSize));
            if (d == null || m.usableMinutes() < STYLE_MINUTE) continue;
            double p = sigmoid(skillLogit(d, m) + leaderLogit(d, m));
            for (Player pl : m.players) {
                float[] raw = {pl.value(3, Metric.UNITS), pl.value(6, Metric.UNITS), techMinute(pl, 2, 9), pl.value(6, Metric.POWERS)};
                double r = pl.team == 0 ? (m.firstTeamWon ? 1 : 0) - p : p - (m.firstTeamWon ? 1 : 0);
                openings.add(new Opening(m, pl, raw, new float[STYLE_FEATURES], r));
            }
        }
        if (openings.size() < 5000) return new StyleModel(List.of(), List.of());

        // Se compara a cada jugador con lo normal de SU líder: Yapyap siempre entrena más, eso no es "presionar".
        Map<Integer, List<Opening>> byLeader = group(openings, o -> o.player.leaderId * 10 + o.match.teamSize);
        byLeader.values().forEach(ModelTrainer::standardize);
        float[][] points = new float[openings.size()][];
        for (int i = 0; i < points.length; i++) points[i] = openings.get(i).z;
        double[][] centers = KMeans.fit(points, STYLES, 6, 7);
        StyleKey[] names = nameStyles(centers);

        // Quien llega vivo al minuto 6 no es una muestra al azar: se descuenta el residuo medio de su tamaño de equipo.
        Map<Integer, double[]> baseline = new HashMap<>();
        for (Opening o : openings) {
            double[] b = baseline.computeIfAbsent(o.match.teamSize, k -> new double[2]);
            b[0] += o.residual;
            b[1]++;
        }
        Map<StyleKey, List<Opening>> byStyle = new EnumMap<>(StyleKey.class);
        Map<Player, StyleKey> chosen = new HashMap<>();
        for (Opening o : openings) {
            StyleKey key = names[KMeans.nearest(centers, o.z)];
            byStyle.computeIfAbsent(key, k -> new ArrayList<>()).add(o);
            if (o.match.teamSize == 1) chosen.put(o.player, key);
        }
        List<Style> out = new ArrayList<>();
        for (int c = 0; c < STYLES; c++) {
            StyleKey key = names[c];
            List<Opening> all = byStyle.getOrDefault(key, List.of());
            Map<Integer, Double> bySize = new TreeMap<>();
            Map<String, StyleStat> leaders = new TreeMap<>();
            for (var size : group(all, o -> o.match.teamSize).entrySet()) {
                double base = baseline.get(size.getKey())[0] / baseline.get(size.getKey())[1];
                double general = mean(size.getValue()) - base;
                bySize.put(size.getKey(), round(100 * general, 1));
                Map<Integer, List<Opening>> perLeader = group(size.getValue(), o -> o.player.leaderId);
                List<Estimate> spread = perLeader.values().stream().filter(l -> l.size() >= 50)
                        .map(l -> new Estimate(mean(l) - base - general, 0.25 / l.size())).toList();
                double truth = Shrinkage.trueVariance(spread);
                perLeader.forEach((leader, l) -> {
                    if (l.size() < 50) return;
                    Estimate e = new Estimate(mean(l) - base - general, 0.25 / l.size());
                    double effect = general + Shrinkage.shrink(e, truth);
                    leaders.put(leader + "-" + size.getKey(), new StyleStat(round(100 * effect, 1),
                            round(196 * Math.sqrt(0.25 / l.size()), 1), l.size(), avg(l, 0), avg(l, 1), avg(l, 2), avg(l, 3)));
                });
            }
            double[] center = Arrays.stream(centers[c]).map(v -> round(v, 3)).toArray();
            out.add(new Style(key, center, round((double) all.size() / openings.size(), 3), bySize, leaders));
        }
        out.sort(Comparator.comparing(Style::key));
        return new StyleModel(out, duels(war, draft, chosen));
    }

    private static List<StyleDuel> duels(List<TrainingMatch> war, Map<String, DraftModel> draft, Map<Player, StyleKey> chosen) {
        DraftModel d = draft.get("WAR-1");
        if (d == null) return List.of();
        double[][] sum = new double[STYLES][STYLES];
        int[][] n = new int[STYLES][STYLES];
        for (TrainingMatch m : war) {
            if (m.teamSize != 1) continue;
            Player a = m.players.get(0).team == 0 ? m.players.get(0) : m.players.get(1);
            Player b = a == m.players.get(0) ? m.players.get(1) : m.players.get(0);
            StyleKey sa = chosen.get(a);
            StyleKey sb = chosen.get(b);
            if (sa == null || sb == null || sa == sb) continue;
            double r = (m.firstTeamWon ? 1 : 0) - sigmoid(skillLogit(d, m) + leaderLogit(d, m));
            sum[sa.ordinal()][sb.ordinal()] += r;
            n[sa.ordinal()][sb.ordinal()]++;
            sum[sb.ordinal()][sa.ordinal()] -= r;
            n[sb.ordinal()][sa.ordinal()]++;
        }
        List<StyleDuel> out = new ArrayList<>();
        for (StyleKey a : StyleKey.values()) {
            for (StyleKey b : StyleKey.values()) {
                int k = n[a.ordinal()][b.ordinal()];
                if (a == b || k < 100) continue;
                out.add(new StyleDuel(a, b, round(100 * sum[a.ordinal()][b.ordinal()] / k, 1), round(98 / Math.sqrt(k), 1), k));
            }
        }
        return out;
    }

    /** Primer minuto con ese nivel tecnológico; {@code missing} si no llegó. */
    static int techMinute(Player p, int level, int missing) {
        for (int k = 1; k <= Math.min(p.minutes(), missing); k++) if (p.value(k, Metric.TECH) >= level) return k;
        return missing;
    }

    private static void standardize(List<Opening> group) {
        for (int f = 0; f < STYLE_FEATURES; f++) {
            double sum = 0;
            double squares = 0;
            for (Opening o : group) {
                double v = styleScale(o.raw[f], f);
                sum += v;
                squares += v * v;
            }
            double mean = sum / group.size();
            double sd = Math.sqrt(Math.max(1e-9, squares / group.size() - mean * mean));
            for (Opening o : group) {
                o.z[f] = sd < 1e-4 ? 0 : (float) Math.max(-3, Math.min(3, (styleScale(o.raw[f], f) - mean) / sd));
            }
        }
    }

    private static double styleScale(double v, int feature) {
        return feature == 2 ? v : Math.sqrt(v);
    }

    /** Pone nombre a cada grupo por lo que lo distingue; el orden en que salen del k-means no importa. */
    private static StyleKey[] nameStyles(double[][] c) {
        StyleKey[] names = new StyleKey[c.length];
        int pressure = 0;
        for (int i = 1; i < c.length; i++) if (c[i][0] + c[i][1] > c[pressure][0] + c[pressure][1]) pressure = i;
        names[pressure] = StyleKey.PRESSURE;
        int slow = -1;
        for (int i = 0; i < c.length; i++) if (names[i] == null && (slow < 0 || c[i][2] > c[slow][2])) slow = i;
        names[slow] = StyleKey.SLOW;
        int tech = -1;
        for (int i = 0; i < c.length; i++) if (names[i] == null && (tech < 0 || c[i][0] + c[i][1] < c[tech][0] + c[tech][1])) tech = i;
        names[tech] = StyleKey.TECH;
        for (int i = 0; i < c.length; i++) if (names[i] == null) names[i] = StyleKey.BALANCED;
        return names;
    }

    private static double mean(List<Opening> list) {
        return list.stream().mapToDouble(o -> o.residual).average().orElse(0);
    }

    private static double avg(List<Opening> list, int feature) {
        return round(list.stream().mapToDouble(o -> o.raw[feature]).average().orElse(0), 1);
    }

    // ----------------------------------------------------------------------------------------------- palancas

    private static final int[][] PHASES = {{2, 4}, {5, 7}, {8, 10}, {11, 13}};

    public static int situation(double p) {
        return Math.max(0, Math.min(4, (int) (p * 5)));
    }

    /** Lo que un equipo hizo en los dos minutos siguientes y cómo le fue frente a lo esperado. */
    private record Move(int match, int minute, double income, double spent, double invest, double powers, boolean teched,
                        boolean canTech, double residual) {}

    private record LeverResult(List<Lever> levers) {}

    private static Move move(TrainingMatch m, int matchIndex, int team, int minute, double p, int until) {
        double earned = 0;
        double bank0 = 0;
        double bank1 = 0;
        double units = 0;
        double powers = 0;
        double tech0 = 0;
        double tech1 = 0;
        int n = 0;
        for (Player pl : m.players) {
            if (pl.team != team) continue;
            earned += pl.value(until, Metric.EARNED) - pl.value(minute, Metric.EARNED);
            bank0 += pl.value(minute, Metric.BANKED);
            bank1 += pl.value(until, Metric.BANKED);
            units += pl.value(until, Metric.UNITS) - pl.value(minute, Metric.UNITS);
            powers += pl.value(until, Metric.POWERS) - pl.value(minute, Metric.POWERS);
            tech0 += pl.value(minute, Metric.TECH);
            tech1 += pl.value(until, Metric.TECH);
            n++;
        }
        double spent = earned - (bank1 - bank0);
        double share = spent / Math.max(300 * n, bank0 + earned);
        // Unidades por cada 1.000 recursos gastados, en negativo: más alto = más dinero a economía, bases y mejoras.
        double invest = -units / Math.max(0.2 * n, spent / 1000);
        return new Move(matchIndex, minute, earned / n, share, invest, powers / n, tech1 > tech0, tech0 < 3 * n,
                (m.won(team) ? 1 : 0) - p);
    }

    private static LeverResult levers(List<TrainingMatch> war, Map<TrainingMatch, double[]> expected) {
        List<Lever> out = new ArrayList<>();
        // Un tamaño de equipo a la vez: son cientos de miles de decisiones y así no conviven todas en memoria.
        for (int size = 1; size <= 3; size++) {
            Map<Integer, List<Move>> cells = new TreeMap<>();   // fase*10 + situación
            for (int i = 0; i < war.size(); i++) {
                TrainingMatch m = war.get(i);
                double[] curve = expected.get(m);
                if (m.teamSize != size || curve == null) continue;
                for (int ph = 0; ph < PHASES.length; ph++) {
                    for (int k = PHASES[ph][0]; k <= PHASES[ph][1] && k + WINDOW <= curve.length; k++) {
                        for (int team = 0; team < 2; team++) {
                            double p = team == 0 ? curve[k - 1] : 1 - curve[k - 1];
                            cells.computeIfAbsent(ph * 10 + situation(p), c -> new ArrayList<>())
                                    .add(move(m, i, team, k, p, k + WINDOW));
                        }
                    }
                }
            }
            for (Map.Entry<Integer, List<Move>> cell : cells.entrySet()) {
                if (cell.getValue().size() < 600) continue;
                int[] phase = PHASES[cell.getKey() / 10];
                addLevers(out, cell.getValue(), size, phase[0] + "-" + phase[1], cell.getKey() % 10);
            }
        }
        return new LeverResult(out);
    }

    private static void addLevers(List<Lever> out, List<Move> moves, int size, String phase, int situation) {
        lever(out, LeverKey.INCOME, size, phase, situation, moves, Move::income, false);
        // Gastar se compara entre quienes tuvieron un ingreso parecido: si no, solo mediría quién tiene más economía.
        lever(out, LeverKey.SPEND, size, phase, situation, moves, Move::spent, true);
        lever(out, LeverKey.INVEST, size, phase, situation, moves, Move::invest, true);
        lever(out, LeverKey.POWERS, size, phase, situation, moves, Move::powers, true);
        List<Move> can = moves.stream().filter(Move::canTech).toList();
        List<Move> up = can.stream().filter(Move::teched).toList();
        List<Move> no = can.stream().filter(m -> !m.teched).toList();
        add(out, LeverKey.TECH_UP, size, phase, situation, up, no);
    }

    /** Tercio que más lo hizo contra el tercio que menos, dentro del mismo minuto (y del mismo nivel de ingreso). */
    private static void lever(List<Lever> out, LeverKey key, int size, String phase, int situation, List<Move> moves,
                              Function<Move, Double> value, boolean sameIncome) {
        List<Move> high = new ArrayList<>();
        List<Move> low = new ArrayList<>();
        for (List<Move> minute : group(moves, Move::minute).values()) {
            List<List<Move>> blocks = new ArrayList<>();
            if (sameIncome) {
                List<Move> sorted = new ArrayList<>(minute);
                sorted.sort(Comparator.comparingDouble(Move::income));
                int parts = Math.max(1, Math.min(5, sorted.size() / 30));
                for (int b = 0; b < parts; b++) {
                    blocks.add(new ArrayList<>(sorted.subList(sorted.size() * b / parts, sorted.size() * (b + 1) / parts)));
                }
            } else {
                blocks.add(new ArrayList<>(minute));
            }
            for (List<Move> block : blocks) {
                block.sort(Comparator.comparingDouble(value::apply));
                int third = block.size() / 3;
                if (third == 0 || value.apply(block.get(0)).equals(value.apply(block.get(block.size() - 1)))) continue;
                low.addAll(block.subList(0, third));
                high.addAll(block.subList(block.size() - third, block.size()));
            }
        }
        add(out, key, size, phase, situation, high, low);
    }

    private static void add(List<Lever> out, LeverKey key, int size, String phase, int situation, List<Move> a, List<Move> b) {
        if (a.size() < 100 || b.size() < 100) return;
        double[] sa = summary(a);
        double[] sb = summary(b);
        out.add(new Lever(key, size, phase, situation, round(100 * (sa[0] - sb[0]), 1),
                round(196 * Math.sqrt(sa[1] + sb[1]), 1), a.size() + b.size()));
    }

    /** Media de los residuos y su varianza; varios minutos de la misma partida cuentan como una sola observación. */
    private static double[] summary(List<Move> moves) {
        double mean = moves.stream().mapToDouble(Move::residual).average().orElse(0);
        double squares = 0;
        for (Move m : moves) squares += (m.residual - mean) * (m.residual - mean);
        long distinct = moves.stream().mapToInt(Move::match).distinct().count();
        return new double[]{mean, squares / moves.size() / Math.max(1, distinct)};
    }

    // ---------------------------------------------------------------------------------------------- abandonos

    private record LeaverResult(List<LeaverCell> cells, List<Lever> levers) {}

    private static LeaverResult leavers(List<TrainingMatch> war, Map<TrainingMatch, double[]> expected) {
        Map<Integer, int[]> cells = new TreeMap<>();
        Map<Integer, List<Move>> after = new TreeMap<>();
        for (int i = 0; i < war.size(); i++) {
            TrainingMatch m = war.get(i);
            double[] curve = expected.get(m);
            if (m.teamSize < 2 || curve == null) continue;
            Player first = null;
            for (Player p : m.players) {
                if (m.seconds - p.seconds < LEAVE_SECONDS || p.seconds <= 0) continue;
                if (first == null || p.seconds < first.seconds) first = p;
            }
            if (first == null) continue;
            int minute = (int) Math.ceil(first.seconds / 60.0);
            int before = Math.max(1, Math.min(curve.length, minute - 1));
            if (curve.length == 0 || minute - 1 > curve.length) continue;
            double p = first.team == 0 ? curve[before - 1] : 1 - curve[before - 1];
            int[] c = cells.computeIfAbsent(m.teamSize * 10 + situation(p), k -> new int[2]);
            c[0]++;
            if (m.won(first.team)) c[1]++;

            // Qué hicieron los que se quedaron en los 3 minutos siguientes.
            if (minute + 3 <= curve.length) {
                double now = first.team == 0 ? curve[minute - 1] : 1 - curve[minute - 1];
                if (now >= 0.05) {
                    after.computeIfAbsent(m.teamSize, k -> new ArrayList<>()).add(move(m, i, first.team, minute, now, minute + 3));
                }
            }
        }
        List<LeaverCell> out = new ArrayList<>();
        cells.forEach((k, v) -> out.add(new LeaverCell(k / 10, k % 10, v[0], v[1])));
        List<Lever> levers = new ArrayList<>();
        after.forEach((size, moves) -> {
            if (moves.size() >= 400) addLevers(levers, moves, size, "ALL", -1);
        });
        return new LeaverResult(out, levers);
    }

    // ------------------------------------------------------------------------------------- metas, poderes, unidades

    private static Map<String, LeaderPlan> plans(List<TrainingMatch> war, Map<String, DraftModel> draft,
                                                 Map<TrainingMatch, double[]> expected) {
        Map<String, List<TrainingMatch>> groups = new TreeMap<>();
        for (TrainingMatch m : war) {
            m.players.stream().map(p -> p.leaderId).filter(ModelTrainer::known).distinct()
                    .forEach(l -> groups.computeIfAbsent(l + "-" + m.teamSize, k -> new ArrayList<>()).add(m));
        }
        Map<String, LeaderPlan> out = new TreeMap<>();
        groups.forEach((key, matches) -> {
            int leader = Integer.parseInt(key.substring(0, key.indexOf('-')));
            int size = Integer.parseInt(key.substring(key.indexOf('-') + 1));
            if (matches.size() < 200) return;
            out.put(key, plan(leader, size, matches, draft.get(segment(WAR, size)), expected));
        });
        return out;
    }

    private static LeaderPlan plan(int leader, int size, List<TrainingMatch> matches, DraftModel d,
                                   Map<TrainingMatch, double[]> expected) {
        // Metas: solo partidas parejas por nivel. En una paliza las cifras del ganador no enseñan nada.
        Map<Integer, List<int[]>> winners = new TreeMap<>();
        Map<Integer, List<int[]>> losers = new TreeMap<>();
        List<Integer> tech2 = new ArrayList<>();
        List<Integer> tech3 = new ArrayList<>();
        int games = 0;
        for (TrainingMatch m : matches) {
            double p = d == null ? 0.5 : sigmoid(skillLogit(d, m) + leaderLogit(d, m));
            boolean even = p > 0.25 && p < 0.75;
            for (Player pl : m.players) {
                if (pl.leaderId != leader) continue;
                games++;
                if (!even) continue;
                boolean won = m.won(pl.team);
                for (int minute : GOAL_MINUTES) {
                    if (minute > m.usableMinutes()) break;
                    (won ? winners : losers).computeIfAbsent(minute, k -> new ArrayList<>()).add(new int[]{
                            pl.value(minute, Metric.EARNED), pl.value(minute, Metric.POPULATION), pl.value(minute, Metric.UNITS)});
                }
                if (won) {
                    int t2 = techMinute(pl, 2, 99);
                    int t3 = techMinute(pl, 3, 99);
                    if (t2 < 99) tech2.add(t2);
                    if (t3 < 99) tech3.add(t3);
                }
            }
        }
        List<Goal> goals = new ArrayList<>();
        winners.forEach((minute, w) -> {
            List<int[]> l = losers.getOrDefault(minute, List.of());
            if (w.size() < 40 || l.size() < 40) return;
            goals.add(new Goal(minute, median(w, 0), median(w, 1), median(w, 2), median(l, 0), median(l, 1), median(l, 2)));
        });
        List<Power> powers = uses(leader, matches, expected, m -> m.powers).stream()
                .map(u -> new Power(u.key(), u.usage(), u.minute(), u.effect(), u.margin(), u.games())).toList();
        List<TrainingMatch> withItems = matches.stream().filter(m -> m.itemsKnown).toList();
        List<UnitUse> units = withItems.size() < MIN_ITEM_GAMES ? List.of() : uses(leader, withItems, expected, m -> m.items);
        return new LeaderPlan(leader, size, games, goals, medianOf(tech2), medianOf(tech3), powers, units);
    }

    /**
     * Efecto de lanzar un poder (o entrenar una unidad) por primera vez: resultado real menos la probabilidad que ya
     * tenía el equipo en ese minuto. Así un poder caro no parece bueno solo porque lo compra quien va ganando.
     */
    private static List<UnitUse> uses(int leader, List<TrainingMatch> matches, Map<TrainingMatch, double[]> expected,
                                      Function<TrainingMatch, List<FirstUse>> source) {
        Map<String, List<double[]>> byKey = new HashMap<>();
        double base = 0;
        int baseCount = 0;
        int games = 0;
        for (TrainingMatch m : matches) {
            double[] curve = expected.get(m);
            if (curve == null || curve.length == 0) continue;
            for (Player pl : m.players) {
                if (pl.leaderId != leader) continue;
                games++;
                double won = m.won(pl.team) ? 1 : 0;
                int middle = Math.max(1, curve.length / 2);
                base += won - (pl.team == 0 ? curve[middle - 1] : 1 - curve[middle - 1]);
                baseCount++;
                for (FirstUse use : source.apply(m)) {
                    if (use.playerIndex() != pl.index) continue;
                    int k = use.seconds() / 60;
                    if (k < 1 || k > curve.length) continue;
                    double p = pl.team == 0 ? curve[k - 1] : 1 - curve[k - 1];
                    byKey.computeIfAbsent(use.key(), x -> new ArrayList<>()).add(new double[]{won - p, use.seconds() / 60.0});
                }
            }
        }
        if (games == 0) return List.of();
        double mean = baseCount == 0 ? 0 : base / baseCount;
        Map<String, Estimate> estimates = new HashMap<>();
        byKey.forEach((k, v) -> {
            if (v.size() < 60) return;
            double avg = v.stream().mapToDouble(r -> r[0]).average().orElse(0);
            double var = v.stream().mapToDouble(r -> (r[0] - avg) * (r[0] - avg)).sum() / v.size() / v.size();
            estimates.put(k, new Estimate(avg - mean, var));
        });
        double truth = Shrinkage.trueVariance(estimates.values());
        List<UnitUse> out = new ArrayList<>();
        final int total = games;
        estimates.forEach((k, e) -> {
            List<double[]> v = byKey.get(k);
            double[] minutes = v.stream().mapToDouble(r -> r[1]).sorted().toArray();
            out.add(new UnitUse(k, round((double) v.size() / total, 3), round(minutes[minutes.length / 2], 1),
                    round(100 * Shrinkage.shrink(e, truth), 1), round(196 * Math.sqrt(e.variance()), 1), v.size()));
        });
        out.sort(Comparator.comparingDouble(UnitUse::usage).reversed().thenComparing(UnitUse::key));
        return out.size() > 20 ? new ArrayList<>(out.subList(0, 20)) : out;
    }

    // --------------------------------------------------------------------------------------------------- piezas

    private static Map<String, List<TrainingMatch>> bySegment(List<TrainingMatch> matches) {
        Map<String, List<TrainingMatch>> out = new TreeMap<>();
        for (TrainingMatch m : matches) {
            if (m.gameMode == WAR || m.gameMode == BLITZ) {
                out.computeIfAbsent(segment(m.gameMode, m.teamSize), k -> new ArrayList<>()).add(m);
            }
        }
        return out;
    }

    private static <K, V> Map<K, List<V>> group(List<V> items, Function<V, K> key) {
        Map<K, List<V>> out = new TreeMap<>();
        for (V v : items) out.computeIfAbsent(key.apply(v), k -> new ArrayList<>()).add(v);
        return out;
    }

    private static int median(List<int[]> rows, int column) {
        int[] v = rows.stream().mapToInt(r -> r[column]).sorted().toArray();
        return v[v.length / 2];
    }

    private static Double medianOf(List<Integer> values) {
        if (values.size() < 40) return null;
        int[] v = values.stream().mapToInt(Integer::intValue).sorted().toArray();
        return (double) v[v.length / 2];
    }

    private static LocalDate date(long epochDay) {
        return LocalDate.ofEpochDay(epochDay);
    }

    static double round(double v, int decimals) {
        double f = Math.pow(10, decimals);
        double r = Math.round(v * f) / f;
        return r == 0 ? 0 : r;   // evita "-0.0"
    }
}
