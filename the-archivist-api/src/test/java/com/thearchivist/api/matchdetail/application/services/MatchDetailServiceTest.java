package com.thearchivist.api.matchdetail.application.services;

import com.thearchivist.api.integrity.domain.models.PlayerIntegrityReport.FlagView;
import com.thearchivist.api.integrity.domain.models.PlayerIntegrityReport;
import com.thearchivist.api.integrity.domain.ports.in.IntegrityUseCase;
import com.thearchivist.api.integrity.domain.ports.out.MatchEventsClientPort;
import com.thearchivist.api.matchdetail.domain.models.MatchDetail;
import com.thearchivist.api.metadata.domain.models.ObjectKind;
import com.thearchivist.api.metadata.domain.ports.in.GetObjectNamesUseCase;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MatchDetailServiceTest {

    private static final UUID MATCH = UUID.fromString("00000000-0000-0000-0000-00000000000a");

    private static final String EVENTS = "{\"IsCompleteSetOfEvents\":true,\"GameEvents\":["
            + "{\"EventName\":\"PlayerJoinedMatch\",\"TimeSinceStartMilliseconds\":0,\"PlayerIndex\":1,\"TeamId\":1,\"LeaderId\":5,"
            + "\"PlayerType\":1,\"HumanPlayerId\":{\"Gamertag\":\"Alpha Player\"}},"
            + "{\"EventName\":\"PlayerJoinedMatch\",\"TimeSinceStartMilliseconds\":0,\"PlayerIndex\":2,\"TeamId\":2,\"LeaderId\":7,"
            + "\"PlayerType\":1,\"HumanPlayerId\":{\"Gamertag\":\"Bravo Player\"}},"
            + "{\"EventName\":\"LeaderPowerCast\",\"TimeSinceStartMilliseconds\":7000,\"PlayerIndex\":1,\"PowerId\":\"UnscRollingEconomy2\"},"
            + "{\"EventName\":\"TechResearched\",\"TimeSinceStartMilliseconds\":8000,\"PlayerIndex\":2,\"TechId\":\"unsc_tech_recruitTraining_1\"},"
            + "{\"EventName\":\"UnitTrained\",\"TimeSinceStartMilliseconds\":9000,\"PlayerIndex\":2,\"SquadId\":\"unsc_inf_generic_marine\"},"
            + "{\"EventName\":\"MatchEnd\",\"TimeSinceStartMilliseconds\":20000,"
            + "\"TeamState\":{\"1\":{\"MatchOutcome\":1},\"2\":{\"MatchOutcome\":2}}}"
            + "]}";

    private static final class FakeEvents implements MatchEventsClientPort {
        final AtomicInteger calls = new AtomicInteger();
        final boolean present;

        FakeEvents(boolean present) {
            this.present = present;
        }

        @Override
        public Optional<FetchedEvents> fetchEvents(UUID matchId) {
            calls.incrementAndGet();
            if (!present) return Optional.empty();
            return Optional.of(new FetchedEvents(JsonMapper.builder().build().readTree(EVENTS), EVENTS.length()));
        }
    }

    private static GetObjectNamesUseCase names(Map<String, String> powers) {
        return names(powers, Map.of());
    }

    /** Metadata falsa: nombres e imágenes solo de poderes (las claves van en minúsculas). */
    private static GetObjectNamesUseCase names(Map<String, String> powers, Map<String, String> powerImages) {
        return new GetObjectNamesUseCase() {
            @Override
            public Map<String, String> names(ObjectKind kind, Collection<String> keys) {
                return pick(kind, keys, powers);
            }

            @Override
            public Map<String, String> images(ObjectKind kind, Collection<String> keys) {
                return pick(kind, keys, powerImages);
            }

            private Map<String, String> pick(ObjectKind kind, Collection<String> keys, Map<String, String> source) {
                Map<String, String> out = new HashMap<>();
                if (kind == ObjectKind.LEADER_POWER) {
                    for (String key : keys) {
                        String value = source.get(key.toLowerCase(Locale.ROOT));
                        if (value != null) out.put(key.toLowerCase(Locale.ROOT), value);
                    }
                }
                return out;
            }
        };
    }

    /** "Juego limpio" falso: anota por quién se preguntó y devuelve lo que se le indique. */
    private static final class FakeIntegrity implements IntegrityUseCase {
        final List<int[]> asked = new ArrayList<>();
        MatchSignals answer = MatchSignals.notEvaluated();
        boolean fail;

        @Override
        public IngestReport ingestPending(int maxMatches) {
            throw new UnsupportedOperationException();
        }

        @Override
        public PlayerIntegrityReport playerReport(String gamertag, Integer leaderId) {
            throw new UnsupportedOperationException();
        }

        @Override
        public com.thearchivist.api.integrity.domain.models.IntegrityOverview overview() {
            throw new UnsupportedOperationException();
        }

        @Override
        public MatchSignals matchSignals(UUID matchId, int playerIndex, Integer leaderId) {
            asked.add(new int[]{playerIndex, leaderId == null ? -1 : leaderId});
            if (fail) throw new IllegalStateException("base de datos caída");
            return answer;
        }
    }

    private static MatchDetailService service(FakeEvents events, GetObjectNamesUseCase names) {
        return new MatchDetailService(events, names, new FakeIntegrity());
    }

    @Test
    void marksYourPlayerAndTeamIgnoringCaseAndSpaces() {
        MatchDetailService service = service(new FakeEvents(true), names(Map.of()));
        MatchDetail d = service.detail(MATCH, "  alpha PLAYER ");
        assertEquals(1, d.players().stream().filter(MatchDetail.Player::you).count());
        assertTrue(d.players().get(0).you());
        assertTrue(d.teams().get(0).yours());
        assertFalse(d.teams().get(1).yours());
    }

    @Test
    void anUnknownOrMissingGamertagMarksNobody() {
        MatchDetailService service = service(new FakeEvents(true), names(Map.of()));
        for (String gamertag : new String[]{null, "", "Nobody"}) {
            MatchDetail d = service.detail(MATCH, gamertag);
            assertFalse(d.players().stream().anyMatch(MatchDetail.Player::you));
            assertFalse(d.teams().stream().anyMatch(MatchDetail.Team::yours));
        }
    }

    @Test
    void returnsEachPlayersGamertagInTheLiveDetail() {
        MatchDetailService service = service(new FakeEvents(true), names(Map.of()));
        MatchDetail d = service.detail(MATCH, null);
        assertEquals("Alpha Player", d.players().get(0).gamertag());
        assertEquals("Bravo Player", d.players().get(1).gamertag());
    }

    @Test
    void usesMetadataNamesAndFallsBackToAReadableOne() {
        MatchDetailService service = service(new FakeEvents(true),
                names(Map.of("unscrollingeconomy2", "Rolling Economy (Level 2)")));
        Map<String, String> names = service.detail(MATCH, null).names();
        assertEquals("Rolling Economy (Level 2)", names.get("UnscRollingEconomy2"));
        assertEquals("Recruit Training", names.get("unsc_tech_recruitTraining_1"));
        assertEquals("Marine", names.get("unsc_inf_generic_marine"));
    }

    @Test
    void reportsMatchesWithoutEventsAsUnavailable() {
        MatchDetailService service = service(new FakeEvents(false), names(Map.of()));
        MatchDetail d = service.detail(MATCH, "Alpha Player");
        assertFalse(d.eventsAvailable());
        assertTrue(d.players().isEmpty());
        assertTrue(d.events().isEmpty());
        assertEquals(MATCH.toString(), d.matchId());
    }

    @Test
    void asksTheHaloApiOnlyOncePerMatch() {
        FakeEvents events = new FakeEvents(true);
        MatchDetailService service = service(events, names(Map.of()));
        service.detail(MATCH, "Alpha Player");
        service.detail(MATCH, "Bravo Player");
        service.detail(MATCH, null);
        assertEquals(1, events.calls.get());
    }

    @Test
    void returnsImagesOnlyForIdsThatHaveOne() {
        MatchDetailService service = service(new FakeEvents(true), names(
                Map.of("unscrollingeconomy2", "Rolling Economy (Level 2)"),
                Map.of("unscrollingeconomy2", "https://content.halocdn.com/powers/rolling.png")));
        MatchDetail d = service.detail(MATCH, null);
        assertEquals(Map.of("UnscRollingEconomy2", "https://content.halocdn.com/powers/rolling.png"), d.images());
    }

    @Test
    void asksForSignalsOnlyOfTheViewerAndNeverOfOthers() {
        FakeIntegrity integrity = new FakeIntegrity();
        integrity.answer = new IntegrityUseCase.MatchSignals(true, List.of(
                new FlagView(MATCH, null, 5, null, "RAPID_RECAST", 2, 7000, 3.2, 9.0, "relanzado en 3.2 s")));
        MatchDetailService service = new MatchDetailService(new FakeEvents(true), names(Map.of()), integrity);

        MatchDetail d = service.detail(MATCH, "alpha player");
        assertEquals(1, integrity.asked.size());
        assertEquals(1, integrity.asked.get(0)[0]); // índice de Alpha
        assertEquals(5, integrity.asked.get(0)[1]); // su líder
        assertTrue(d.signals().evaluated());
        assertEquals(1, d.signals().playerIndex());
        assertEquals(1, d.signals().items().size());
        assertEquals("RAPID_RECAST", d.signals().items().get(0).detector());
        assertEquals(7000, d.signals().items().get(0).tMs());
    }

    @Test
    void doesNotComputeSignalsWhenTheViewerIsNotInTheMatch() {
        FakeIntegrity integrity = new FakeIntegrity();
        MatchDetailService service = new MatchDetailService(new FakeEvents(true), names(Map.of()), integrity);
        for (String gamertag : new String[]{null, "", "Nobody"}) {
            assertEquals(null, service.detail(MATCH, gamertag).signals());
        }
        assertTrue(integrity.asked.isEmpty());
    }

    @Test
    void signalsFailingDoesNotBreakTheDetail() {
        FakeIntegrity integrity = new FakeIntegrity();
        integrity.fail = true;
        MatchDetailService service = new MatchDetailService(new FakeEvents(true), names(Map.of()), integrity);
        MatchDetail d = service.detail(MATCH, "Alpha Player");
        assertTrue(d.eventsAvailable());
        assertFalse(d.signals().evaluated());
        assertTrue(d.signals().items().isEmpty());
        assertEquals(2, d.players().size());
    }
}
