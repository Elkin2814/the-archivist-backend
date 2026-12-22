package com.thearchivist.api.integrity;

import com.thearchivist.api.integrity.application.services.IntegrityService;
import com.thearchivist.api.integrity.domain.models.Detector;
import com.thearchivist.api.integrity.domain.models.IntegrityFlag;
import com.thearchivist.api.integrity.domain.models.PowerCast;
import com.thearchivist.api.integrity.domain.ports.in.IntegrityUseCase.MatchSignals;
import com.thearchivist.api.integrity.domain.ports.out.IntegrityRepositoryPort;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Señales de un jugador en una partida concreta: lo que se enseña al abrir una partida desde "Juego limpio". */
class IntegrityMatchSignalsTest {

    private static final UUID MATCH = UUID.fromString("00000000-0000-0000-0000-0000000000aa");

    /** Repositorio falso: responde solo lo que esta prueba necesita y falla ante cualquier otra pregunta. */
    private static IntegrityRepositoryPort repository(String status, List<IntegrityFlag> stored,
                                                      List<PowerCast> casts, Map<String, Double> recastP01) {
        return (IntegrityRepositoryPort) Proxy.newProxyInstance(
                IntegrityRepositoryPort.class.getClassLoader(), new Class<?>[]{IntegrityRepositoryPort.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "eventsStatus" -> Optional.ofNullable(status);
                    case "findFlags" -> stored;
                    case "findCasts" -> casts;
                    case "fastestRecastP01" -> recastP01;
                    case "findTimeline", "leaderBaseline" -> Map.of();
                    default -> throw new UnsupportedOperationException(method.getName());
                });
    }

    private static IntegrityService service(IntegrityRepositoryPort repository) {
        return new IntegrityService(null, repository, null, 25, 6, 3);
    }

    @Test
    void matchWithoutAnalyzedEventsIsNotEvaluated() {
        for (String status : new String[]{null, "ERROR", "UNAVAILABLE"}) {
            MatchSignals s = service(repository(status, List.of(), List.of(), Map.of())).matchSignals(MATCH, 1, 5);
            assertFalse(s.evaluated(), String.valueOf(status));
            assertTrue(s.flags().isEmpty());
        }
    }

    @Test
    void analyzedMatchWithNothingOddIsEvaluatedAndEmpty() {
        MatchSignals s = service(repository("OK", List.of(), List.of(), Map.of())).matchSignals(MATCH, 1, 5);
        assertTrue(s.evaluated());
        assertTrue(s.flags().isEmpty());
    }

    @Test
    void mergesStoredRulesWithRecastSignalsSortedByTime() {
        IntegrityFlag stored = IntegrityFlag.of(1, Detector.EARLY_EXPENSIVE_POWER, 20_000, 3, 2, "poder caro a los 20 s");
        // El mismo poder a los 60 s y a los 64 s; el 99 % de los jugadores tarda al menos 30 s entre uno y otro.
        List<PowerCast> casts = List.of(new PowerCast(1, "UnscCarpetBomb1", 60_000), new PowerCast(1, "UnscCarpetBomb1", 64_000));
        MatchSignals s = service(repository("PARTIAL", List.of(stored), casts, Map.of("UnscCarpetBomb1", 30_000.0)))
                .matchSignals(MATCH, 1, 5);

        assertTrue(s.evaluated());
        assertEquals(2, s.flags().size());
        assertEquals("EARLY_EXPENSIVE_POWER", s.flags().get(0).detector());
        assertEquals(20_000, s.flags().get(0).tMs());
        assertEquals("RAPID_RECAST", s.flags().get(1).detector());
        assertEquals(64_000, s.flags().get(1).tMs());
        assertEquals(2, s.flags().get(1).severity());
        assertEquals(4.0, s.flags().get(1).observed());
        assertEquals(30.0, s.flags().get(1).threshold());
        assertEquals(MATCH, s.flags().get(1).matchId());
    }

    @Test
    void aCastAtANormalIntervalIsNotASignal() {
        List<PowerCast> casts = List.of(new PowerCast(1, "UnscCarpetBomb1", 60_000), new PowerCast(1, "UnscCarpetBomb1", 100_000));
        MatchSignals s = service(repository("OK", List.of(), casts, Map.of("UnscCarpetBomb1", 30_000.0)))
                .matchSignals(MATCH, 1, 5);
        assertTrue(s.evaluated());
        assertTrue(s.flags().isEmpty());
    }
}
