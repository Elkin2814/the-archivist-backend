package com.thearchivist.api.ai.domain.ml;

import java.util.Random;

/** K-means con inicio k-means++ y semilla fija: con los mismos datos da siempre los mismos grupos. */
public final class KMeans {

    private static final int MAX_ITERATIONS = 100;

    private KMeans() {}

    public static double[][] fit(float[][] points, int k, int restarts, long seed) {
        if (points.length < k) throw new IllegalArgumentException("Hay menos puntos que grupos");
        double[][] best = null;
        double bestInertia = Double.MAX_VALUE;
        for (int r = 0; r < restarts; r++) {
            double[][] centers = start(points, k, new Random(seed + r));
            double inertia = refine(points, centers);
            if (inertia < bestInertia) {
                bestInertia = inertia;
                best = centers;
            }
        }
        return best;
    }

    public static int nearest(double[][] centers, float[] p) {
        int best = 0;
        double bestDistance = Double.MAX_VALUE;
        for (int c = 0; c < centers.length; c++) {
            double d = distance(centers[c], p);
            if (d < bestDistance) {
                bestDistance = d;
                best = c;
            }
        }
        return best;
    }

    private static double[][] start(float[][] points, int k, Random random) {
        int dims = points[0].length;
        double[][] centers = new double[k][dims];
        copy(points[random.nextInt(points.length)], centers[0]);
        double[] nearest = new double[points.length];
        java.util.Arrays.fill(nearest, Double.MAX_VALUE);
        for (int c = 1; c < k; c++) {
            double total = 0;
            for (int i = 0; i < points.length; i++) {
                nearest[i] = Math.min(nearest[i], distance(centers[c - 1], points[i]));
                total += nearest[i];
            }
            double target = random.nextDouble() * total;
            int chosen = points.length - 1;
            for (int i = 0; i < points.length; i++) {
                target -= nearest[i];
                if (target <= 0) {
                    chosen = i;
                    break;
                }
            }
            copy(points[chosen], centers[c]);
        }
        return centers;
    }

    private static double refine(float[][] points, double[][] centers) {
        int k = centers.length;
        int dims = centers[0].length;
        double inertia = Double.MAX_VALUE;
        for (int it = 0; it < MAX_ITERATIONS; it++) {
            double[][] sum = new double[k][dims];
            int[] count = new int[k];
            double now = 0;
            for (float[] p : points) {
                int c = nearest(centers, p);
                now += distance(centers[c], p);
                count[c]++;
                for (int d = 0; d < dims; d++) sum[c][d] += p[d];
            }
            for (int c = 0; c < k; c++) {
                if (count[c] == 0) continue;
                for (int d = 0; d < dims; d++) centers[c][d] = sum[c][d] / count[c];
            }
            if (inertia - now < 1e-7 * Math.max(1, now)) return now;
            inertia = now;
        }
        return inertia;
    }

    private static void copy(float[] from, double[] to) {
        for (int d = 0; d < to.length; d++) to[d] = from[d];
    }

    private static double distance(double[] a, float[] b) {
        double s = 0;
        for (int i = 0; i < a.length; i++) {
            double d = a[i] - b[i];
            s += d * d;
        }
        return s;
    }
}
