package com.thearchivist.api.ai.domain.ml;

import java.util.ArrayList;
import java.util.List;

/**
 * Qué tan buenas son las probabilidades de un modelo sobre partidas que no vio al entrenar.
 * <ul>
 *   <li><b>auc</b>: qué tan bien ordena (0,5 = azar, 1 = perfecto).</li>
 *   <li><b>logLoss</b> y <b>brier</b>: error de las probabilidades (menor es mejor; decir siempre 50 % da 0,693 y 0,25).</li>
 *   <li><b>calibrationError</b>: diferencia media entre lo que dice y lo que pasa (0,02 = se equivoca 2 puntos).</li>
 * </ul>
 */
public final class Metrics {

    public record Report(int samples, double auc, double logLoss, double brier, double calibrationError, List<Bin> bins) {}

    /** De las veces que el modelo dijo ~{@code predicted}, cuántas ganó de verdad. */
    public record Bin(double predicted, double actual, int samples) {}

    /** Acumula predicciones; crece solo. */
    public static final class Collector {
        private double[] p = new double[1024];
        private boolean[] y = new boolean[1024];
        private int n;

        public void add(double probability, boolean won) {
            if (n == p.length) {
                p = java.util.Arrays.copyOf(p, n * 2);
                y = java.util.Arrays.copyOf(y, n * 2);
            }
            p[n] = probability;
            y[n++] = won;
        }

        public int size() {
            return n;
        }

        public Report report() {
            return Metrics.report(java.util.Arrays.copyOf(p, n), java.util.Arrays.copyOf(y, n));
        }
    }

    private static final int BINS = 10;

    private Metrics() {}

    public static Report report(double[] p, boolean[] y) {
        int n = p.length;
        if (n == 0) return new Report(0, 0.5, Math.log(2), 0.25, 0, List.of());
        double logLoss = 0;
        double brier = 0;
        double[] sumP = new double[BINS];
        double[] sumY = new double[BINS];
        int[] count = new int[BINS];
        for (int i = 0; i < n; i++) {
            double q = Math.min(1 - 1e-9, Math.max(1e-9, p[i]));
            logLoss -= y[i] ? Math.log(q) : Math.log(1 - q);
            double d = q - (y[i] ? 1 : 0);
            brier += d * d;
            int b = Math.min(BINS - 1, (int) (q * BINS));
            sumP[b] += q;
            sumY[b] += y[i] ? 1 : 0;
            count[b]++;
        }
        double ece = 0;
        List<Bin> bins = new ArrayList<>();
        for (int b = 0; b < BINS; b++) {
            if (count[b] == 0) continue;
            double mp = sumP[b] / count[b];
            double my = sumY[b] / count[b];
            ece += Math.abs(mp - my) * count[b] / n;
            bins.add(new Bin(round(mp), round(my), count[b]));
        }
        return new Report(n, round(auc(p, y)), round(logLoss / n), round(brier / n), round(ece), bins);
    }

    /** Probabilidad de que una victoria tomada al azar tenga mayor puntaje que una derrota (con empates a la mitad). */
    static double auc(double[] p, boolean[] y) {
        Integer[] order = new Integer[p.length];
        for (int i = 0; i < order.length; i++) order[i] = i;
        java.util.Arrays.sort(order, (a, b) -> Double.compare(p[a], p[b]));
        double rankSum = 0;
        long positives = 0;
        for (int i = 0; i < order.length; ) {
            int j = i;
            while (j < order.length && p[order[j]] == p[order[i]]) j++;
            double rank = (i + 1 + j) / 2.0;
            for (int k = i; k < j; k++) {
                if (y[order[k]]) {
                    rankSum += rank;
                    positives++;
                }
            }
            i = j;
        }
        long negatives = p.length - positives;
        if (positives == 0 || negatives == 0) return 0.5;
        return (rankSum - positives * (positives + 1) / 2.0) / ((double) positives * negatives);
    }

    public static double round(double v) {
        return Math.round(v * 10_000) / 10_000.0;
    }
}
