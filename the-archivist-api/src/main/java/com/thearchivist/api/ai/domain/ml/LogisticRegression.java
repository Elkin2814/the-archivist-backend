package com.thearchivist.api.ai.domain.ml;

/**
 * Regresión logística sin término independiente, con penalización L2 (ridge), ajustada por Newton-Raphson.
 * <p>
 * Todas las variables del proyecto son diferencias "equipo A menos equipo B"; sin término independiente el modelo es
 * simétrico: la probabilidad de A más la de B siempre suma 1, sin importar qué equipo se ponga primero.
 */
public final class LogisticRegression {

    /** @param coefficients un peso por variable; @param covariance matriz de covarianza de los pesos */
    public record Fit(double[] coefficients, double[][] covariance) {}

    /** Las filas del ajuste, leídas una por una para no exigir una matriz completa en memoria. */
    public interface Rows {
        int size();

        /** Escribe en {@code x} las variables de la fila y devuelve la respuesta (1 = ganó A, 0 = ganó B). */
        double read(int row, double[] x);
    }

    private static final int MAX_ITERATIONS = 40;

    private LogisticRegression() {}

    public static double sigmoid(double z) {
        return z >= 0 ? 1 / (1 + Math.exp(-z)) : Math.exp(z) / (1 + Math.exp(z));
    }

    public static double dot(double[] a, double[] b) {
        double s = 0;
        for (int i = 0; i < a.length; i++) s += a[i] * b[i];
        return s;
    }

    /** @param ridge penalización de cada peso (0 = libre) */
    public static Fit fit(Rows rows, int features, double[] ridge) {
        double[] beta = new double[features];
        double[] x = new double[features];
        double[][] hessian = new double[features][features];
        for (int it = 0; it < MAX_ITERATIONS; it++) {
            double[] gradient = new double[features];
            for (double[] h : hessian) java.util.Arrays.fill(h, 0);
            for (int r = 0; r < rows.size(); r++) {
                double y = rows.read(r, x);
                double p = sigmoid(dot(x, beta));
                double w = Math.max(p * (1 - p), 1e-9);
                for (int i = 0; i < features; i++) {
                    if (x[i] == 0) continue;
                    gradient[i] += x[i] * (y - p);
                    double wx = w * x[i];
                    double[] row = hessian[i];
                    for (int j = i; j < features; j++) row[j] += wx * x[j];
                }
            }
            for (int i = 0; i < features; i++) {
                gradient[i] -= ridge[i] * beta[i];
                hessian[i][i] += ridge[i] + 1e-9;
                for (int j = 0; j < i; j++) hessian[i][j] = hessian[j][i];
            }
            double[] step = solve(hessian, gradient);
            double largest = 0;
            for (int i = 0; i < features; i++) {
                double s = Math.max(-5, Math.min(5, step[i]));
                beta[i] += s;
                largest = Math.max(largest, Math.abs(s));
            }
            if (largest < 1e-7) break;
        }
        return new Fit(beta, invert(hessian));
    }

    static double[] solve(double[][] a, double[] b) {
        int n = b.length;
        double[][] l = cholesky(a);
        double[] y = new double[n];
        for (int i = 0; i < n; i++) {
            double s = b[i];
            for (int k = 0; k < i; k++) s -= l[i][k] * y[k];
            y[i] = s / l[i][i];
        }
        double[] x = new double[n];
        for (int i = n - 1; i >= 0; i--) {
            double s = y[i];
            for (int k = i + 1; k < n; k++) s -= l[k][i] * x[k];
            x[i] = s / l[i][i];
        }
        return x;
    }

    static double[][] invert(double[][] a) {
        int n = a.length;
        double[][] out = new double[n][];
        for (int i = 0; i < n; i++) {
            double[] e = new double[n];
            e[i] = 1;
            out[i] = solve(a, e);
        }
        return out;
    }

    private static double[][] cholesky(double[][] a) {
        int n = a.length;
        double[][] l = new double[n][n];
        for (int i = 0; i < n; i++) {
            for (int j = 0; j <= i; j++) {
                double s = a[i][j];
                for (int k = 0; k < j; k++) s -= l[i][k] * l[j][k];
                l[i][j] = i == j ? Math.sqrt(Math.max(s, 1e-12)) : s / l[j][j];
            }
        }
        return l;
    }
}
