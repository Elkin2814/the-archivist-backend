package com.thearchivist.api.integrity.domain.models;

/** Una señal detectada para un jugador (índice dentro de la partida) en un momento de la partida. */
public record IntegrityFlag(int playerIndex, Detector detector, int severity, int tMs,
                            Double observed, Double threshold, String detail) {

    public static IntegrityFlag of(int playerIndex, Detector detector, int tMs, double observed, double threshold,
                                   String detail) {
        return new IntegrityFlag(playerIndex, detector, detector.severity(), tMs, observed, threshold, detail);
    }
}
