package com.thearchivist.api.integrity;

import com.thearchivist.api.integrity.domain.models.Detector;
import com.thearchivist.api.integrity.domain.models.MatchEventsAnalysis;
import com.thearchivist.api.integrity.domain.models.MinuteSnapshot;
import com.thearchivist.api.integrity.domain.services.MatchEventsAnalyzer;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MatchEventsAnalyzerTest {

    private static final UUID MATCH = UUID.fromString("00000000-0000-0000-0000-000000000001");

    private static MatchEventsAnalysis analyze(String json) {
        return MatchEventsAnalyzer.analyze(MATCH, JsonMapper.builder().build().readTree(json));
    }

    private static String beat(int t, String players) {
        return "{\"EventName\":\"ResourceHeartbeat\",\"TimeSinceStartMilliseconds\":" + t
                + ",\"PlayerResources\":{" + players + "}}";
    }

    private static String res(int p, int supply, int energy, int totalSupply, int xp) {
        return "\"" + p + "\":{\"Supply\":" + supply + ",\"Energy\":" + energy + ",\"TotalSupply\":" + totalSupply
                + ",\"TotalEnergy\":" + energy + ",\"Population\":10,\"PopulationCap\":60,\"TechLevel\":1,"
                + "\"CommandPoints\":1,\"CommandXP\":" + xp + "}";
    }

    @Test
    void normalMatchBuildsAMinuteTimelineWithoutFlags() {
        String json = "{\"IsCompleteSetOfEvents\":true,\"GameEvents\":["
                + beat(5_000, res(1, 600, 400, 600, 0) + "," + res(2, 600, 400, 600, 0)) + ","
                + "{\"EventName\":\"UnitTrained\",\"TimeSinceStartMilliseconds\":40000,\"PlayerIndex\":1},"
                + beat(60_000, res(1, 300, 200, 1100, 400) + "," + res(2, 350, 250, 1000, 350)) + ","
                + beat(119_000, res(1, 500, 300, 1700, 900) + "," + res(2, 450, 280, 1600, 800))
                + "]}";
        MatchEventsAnalysis a = analyze(json);
        assertTrue(a.complete());
        assertEquals(4, a.eventCount());
        assertTrue(a.flags().isEmpty());
        List<MinuteSnapshot> p1 = a.timelines().get(1);
        assertEquals(2, p1.size());
        assertEquals(1100, p1.get(0).totalSupply());
        assertEquals(1, p1.get(0).unitsTrained());
        assertEquals(1700, p1.get(1).totalSupply());
        assertEquals(900, p1.get(1).commandXp());
    }

    @Test
    void impossibleOpeningBankAndFastCommandXpAreFlagged() {
        String json = "{\"IsCompleteSetOfEvents\":true,\"GameEvents\":["
                + beat(10_000, res(1, 5_000, 400, 5_000, 0) + "," + res(2, 600, 400, 600, 0)) + ","
                + beat(90_000, res(1, 900, 400, 6_000, 2_400) + "," + res(2, 500, 300, 1400, 600))
                + "]}";
        MatchEventsAnalysis a = analyze(json);
        assertEquals(2, a.flags().size());
        assertTrue(a.flags().stream().allMatch(f -> f.playerIndex() == 1 && f.severity() == 3));
        assertTrue(a.flags().stream().anyMatch(f -> f.detector() == Detector.OPENING_BANK));
        assertTrue(a.flags().stream().anyMatch(f -> f.detector() == Detector.FAST_COMMAND_XP));
    }

    @Test
    void expensivePowerInTheFirstThirtySecondsIsFlagged() {
        String json = "{\"GameEvents\":[{\"EventName\":\"LeaderPowerUnlocked\",\"TimeSinceStartMilliseconds\":12000,"
                + "\"PlayerIndex\":2,\"PowerId\":\"OdstDrop\",\"CommandPointCost\":2}]}";
        MatchEventsAnalysis a = analyze(json);
        assertFalse(a.complete());
        assertEquals(1, a.flags().size());
        assertEquals(Detector.EARLY_EXPENSIVE_POWER, a.flags().get(0).detector());
    }

    @Test
    void castBurstsCollapseIntoOneCast() {
        String json = "{\"GameEvents\":["
                + "{\"EventName\":\"LeaderPowerCast\",\"TimeSinceStartMilliseconds\":100000,\"PlayerIndex\":1,\"PowerId\":\"MacBlast\"},"
                + "{\"EventName\":\"LeaderPowerCast\",\"TimeSinceStartMilliseconds\":100500,\"PlayerIndex\":1,\"PowerId\":\"MacBlast\"},"
                + "{\"EventName\":\"LeaderPowerCast\",\"TimeSinceStartMilliseconds\":101900,\"PlayerIndex\":1,\"PowerId\":\"MacBlast\"},"
                + "{\"EventName\":\"LeaderPowerCast\",\"TimeSinceStartMilliseconds\":160000,\"PlayerIndex\":1,\"PowerId\":\"MacBlast\"}]}";
        MatchEventsAnalysis a = analyze(json);
        assertEquals(2, a.powerCasts().size());
        MinuteSnapshot minute3 = a.timelines().get(1).get(2);
        assertEquals(2, minute3.powersCast());
        assertNull(minute3.supply());
    }

    @Test
    void heartbeatAsListAndUnknownFieldsDoNotBreakTheParser() {
        String json = "{\"Events\":[{\"EventName\":\"ResourceHeartbeat\",\"TimeSinceStartMilliseconds\":30000,"
                + "\"PlayerResources\":[{\"PlayerIndex\":3,\"Supply\":\"700\",\"Weird\":{}}]},"
                + "{\"EventName\":\"SomethingNew\",\"TimeSinceStartMilliseconds\":1}]}";
        MatchEventsAnalysis a = analyze(json);
        assertEquals(700, a.timelines().get(3).get(0).supply());
        assertEquals(1, a.eventCounts().get("SomethingNew"));
        assertTrue(a.hasHeartbeats());
    }

    @Test
    void keepsWhatWasBoughtAndIgnoresWhatWasFree() {
        String json = "{\"IsCompleteSetOfEvents\":true,\"GameEvents\":["
                + unit(1, "unsc_inf_generic_marine", 0, 150, true) + ","              // la da el mapa
                + unit(1, "unsc_inf_generic_marine", 40_000, 150, false) + ","
                + unit(1, "UNSC_inf_generic_marine", 95_000, 150, false) + ","
                + unit(1, "pow_gp_scatterbombDummy_01", 99_000, 0, false) + ","       // efecto de un poder
                + unit(0, "for_inf_sentinel", 50_000, 100, false) + ","               // el mapa
                + "{\"EventName\":\"BuildingConstructionQueued\",\"TimeSinceStartMilliseconds\":300500,\"PlayerIndex\":2,"
                + "\"BuildingId\":\"cov_bldg_builder_01\",\"SupplyCost\":500,\"EnergyCost\":200,\"ProvidedByScenario\":false}]}";
        var items = analyze(json).items();
        assertEquals(2, items.size());
        var marines = items.get(0);
        assertEquals("unsc_inf_generic_marine", marines.itemKey());
        assertEquals(2, marines.amount());
        assertEquals(40_000, marines.firstMs());
        assertEquals(95_000, marines.secondMs());
        assertEquals("cov_bldg_builder_01", items.get(1).itemKey());
        assertNull(items.get(1).secondMs());
    }

    private static String unit(int player, String squad, int t, int supply, boolean free) {
        return "{\"EventName\":\"UnitTrained\",\"TimeSinceStartMilliseconds\":" + t + ",\"PlayerIndex\":" + player + ",\"SquadId\":\"" + squad
                + "\",\"SupplyCost\":" + supply + ",\"EnergyCost\":0,\"IsClone\":false,\"ProvidedByScenario\":" + free + "}";
    }
}
