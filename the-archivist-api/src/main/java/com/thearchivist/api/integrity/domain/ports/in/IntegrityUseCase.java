package com.thearchivist.api.integrity.domain.ports.in;

import com.thearchivist.api.integrity.domain.models.IntegrityOverview;
import com.thearchivist.api.integrity.domain.models.PlayerIntegrityReport;

import java.util.List;
import java.util.UUID;

public interface IntegrityUseCase {

    record IngestReport(int attempted, int ok, int partial, int unavailable, int failed, int flagged,
                        boolean stoppedByApi) {
    }

    IngestReport ingestPending(int maxMatches);

    PlayerIntegrityReport playerReport(String gamertag, Integer leaderId);

    /**
     * Señales de un jugador en una partida concreta (las mismas que cuenta su informe). {@code evaluated} es false
     * si los eventos de la partida aún no se analizaron: en ese caso no se puede decir ni que haya ni que no haya.
     */
    MatchSignals matchSignals(UUID matchId, int playerIndex, Integer leaderId);

    record MatchSignals(boolean evaluated, List<PlayerIntegrityReport.FlagView> flags) {
        public static MatchSignals notEvaluated() {
            return new MatchSignals(false, List.of());
        }
    }

    IntegrityOverview overview();
}
