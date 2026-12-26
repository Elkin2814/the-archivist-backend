package com.thearchivist.api.ai.domain.ml;

import java.util.Collection;

/**
 * Encoge efectos medidos con pocos datos hacia cero (Bayes empírico). Con cientos de parejas de líderes, algunas salen
 * "increíbles" solo por suerte: aquí se estima cuánto varían de verdad ({@link #trueVariance}) y cada efecto se
 * multiplica por la parte que es señal y no ruido.
 */
public final class Shrinkage {

    /** Un efecto medido y su varianza de muestreo. */
    public record Estimate(double effect, double variance) {}

    private Shrinkage() {}

    /** Varianza real entre los efectos, descontando el ruido de muestreo (método de momentos). Nunca negativa. */
    public static double trueVariance(Collection<Estimate> estimates) {
        double w = 0;
        double q = 0;
        int n = 0;
        for (Estimate e : estimates) {
            if (!(e.variance() > 0)) continue;
            double weight = 1 / e.variance();
            w += weight;
            q += weight * e.effect() * e.effect();
            n++;
        }
        if (n < 3) return 0;
        // La media esperada es cero (son diferencias contra lo que predice el modelo), así que no se estima.
        return Math.max(0, (q - n) / w);
    }

    public static double shrink(Estimate e, double trueVariance) {
        if (trueVariance <= 0 || !(e.variance() > 0)) return 0;
        return e.effect() * trueVariance / (trueVariance + e.variance());
    }
}
