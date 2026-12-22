package com.thearchivist.api.matchdetail.domain.services;

import com.thearchivist.api.matchdetail.domain.models.EventKind;
import com.thearchivist.api.matchdetail.domain.models.MatchDetail;
import com.thearchivist.api.matchdetail.domain.services.MatchTimelineAnalyzer.Analysis;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MatchTimelineAnalyzerTest {

    private static final UUID MATCH = UUID.fromString("00000000-0000-0000-0000-000000000009");

    private static Analysis analyze(String events) {
        String json = "{\"IsCompleteSetOfEvents\":true,\"GameEvents\":[" + events + "]}";
        return MatchTimelineAnalyzer.analyze(MATCH, JsonMapper.builder().build().readTree(json));
    }

    private static String start() {
        return "{\"EventName\":\"MatchStart\",\"TimeSinceStartMilliseconds\":0,\"MapId\":\"skirmish\\\\design\\\\MP_Caldera\","
                + "\"PlaylistId\":\"pl-1\",\"TeamSize\":1}";
    }

    private static String joinedPlayer(int index, int team, int leader, String gamertag) {
        String human = gamertag == null ? "" : ",\"HumanPlayerId\":{\"Gamertag\":\"" + gamertag + "\"}";
        return "{\"EventName\":\"PlayerJoinedMatch\",\"TimeSinceStartMilliseconds\":0,\"PlayerIndex\":" + index
                + ",\"TeamId\":" + team + ",\"LeaderId\":" + leader + ",\"PlayerType\":" + (gamertag == null ? 2 : 1) + human + "}";
    }

    private static String beat(int t, int techLevel1) {
        return "{\"EventName\":\"ResourceHeartbeat\",\"TimeSinceStartMilliseconds\":" + t + ",\"PlayerResources\":{"
                + res(1, techLevel1, t / 100) + "," + res(2, 1, t / 100) + "}}";
    }

    private static String res(int index, int techLevel, int total) {
        return "\"" + index + "\":{\"Supply\":300,\"Energy\":200,\"TotalSupply\":" + (600 + total) + ",\"TotalEnergy\":"
                + (400 + total) + ",\"Population\":12,\"TechLevel\":" + techLevel + ",\"CommandXP\":50}";
    }

    private static String trained(int t, int player, String squad, int cost, boolean scenario) {
        return "{\"EventName\":\"UnitTrained\",\"TimeSinceStartMilliseconds\":" + t + ",\"PlayerIndex\":" + player
                + ",\"SquadId\":\"" + squad + "\",\"SupplyCost\":" + cost + ",\"EnergyCost\":0"
                + (scenario ? ",\"ProvidedByScenario\":true" : "") + "}";
    }

    private static String death(int t, int victimPlayer, String victimId, int... attackers) {
        StringBuilder parts = new StringBuilder();
        for (int i = 0; i < attackers.length; i += 2) {
            if (i > 0) parts.append(',');
            parts.append("\"").append(attackers[i]).append("\":{\"ObjectParticipants\":{\"77\":{\"CombatStats\":{\"gun\":{\"AttacksLanded\":")
                    .append(attackers[i + 1]).append("}}}}}");
        }
        return "{\"EventName\":\"Death\",\"TimeSinceStartMilliseconds\":" + t + ",\"VictimPlayerIndex\":" + victimPlayer
                + ",\"VictimObjectTypeId\":\"" + victimId + "\",\"VictimLocation\":{\"x\":10.4,\"z\":20.6},\"Participants\":{"
                + parts + "}}";
    }

    private static String end() {
        return "{\"EventName\":\"MatchEnd\",\"TimeSinceStartMilliseconds\":30000,\"ActivePlaytimeMilliseconds\":29000,"
                + "\"MatchEndReason\":1,\"VictoryCondition\":1,"
                + "\"TeamState\":{\"1\":{\"MatchOutcome\":1},\"2\":{\"MatchOutcome\":2}},"
                + "\"PlayerState\":{\"1\":{\"PersonalScore\":500},\"2\":{\"PersonalScore\":120}}}";
    }

    private static String match(String... extra) {
        return start() + "," + joinedPlayer(0, 0, 0, null) + "," + joinedPlayer(1, 1, 5, "Alpha") + "," + joinedPlayer(2, 2, 7, "Bravo") + ","
                + String.join(",", extra);
    }

    @Test
    void readsMapTeamsOutcomeAndCarriesEachPlayersGamertag() {
        Analysis a = analyze(match(beat(5000, 1), end()));
        MatchDetail d = a.detail();
        assertTrue(d.eventsAvailable());
        assertTrue(d.complete());
        assertEquals("skirmish\\design\\MP_Caldera", d.mapId());
        assertEquals(1, d.teamSize());
        assertEquals(29, d.durationSeconds());
        assertEquals(2, d.players().size());
        assertEquals(500, d.players().get(0).personalScore());
        assertEquals(List.of(1, 2), d.teams().stream().map(MatchDetail.Team::teamId).toList());
        assertEquals(1, d.teams().get(0).outcome());
        assertEquals(2, d.teams().get(1).outcome());
        assertEquals("Alpha", a.gamertags().get(1));
        assertFalse(d.players().stream().anyMatch(MatchDetail.Player::you));
        assertEquals("Alpha", d.players().get(0).gamertag());
        assertEquals("Bravo", d.players().get(1).gamertag());
    }

    @Test
    void ignoresScenarioSquadsAndVisualEffectsWhenCountingUnits() {
        Analysis a = analyze(match(
                trained(1000, 1, "unsc_inf_marine_1", 100, true),
                trained(2000, 1, "unsc_inf_marine_1", 100, false),
                trained(3000, 1, "fx_spawn_flash", 0, false),
                trained(4000, 0, "cov_inf_sentinel", 0, false),
                beat(5000, 1), end()));
        MatchDetail.Stats s = a.detail().players().get(0).stats();
        assertEquals(1, s.unitsTrained());
        assertEquals(100, s.supplySpent());
        List<MatchDetail.Event> trained = a.detail().events().stream().filter(e -> e.kind().equals(EventKind.UNIT_TRAINED)).toList();
        assertEquals(1, trained.size());
        assertEquals(1, trained.get(0).player());
        assertEquals(2.0, trained.get(0).t(), 0.001);
    }

    @Test
    void killCreditGoesToTheEnemyWhoLandedMostAttacksAndValueUsesTrainingCost() {
        Analysis a = analyze(match(
                trained(1000, 2, "unsc_inf_marine_1", 100, false),
                death(2000, 2, "unsc_inf_marine_1", 1, 2, 2, 1),
                beat(5000, 1), end()));
        MatchDetail.Stats alpha = a.detail().players().get(0).stats();
        MatchDetail.Stats bravo = a.detail().players().get(1).stats();
        assertEquals(1, alpha.kills());
        assertEquals(100, alpha.valueKilled());
        assertEquals(0, alpha.unitsLost());
        assertEquals(1, bravo.unitsLost());
        assertEquals(100, bravo.valueLost());
        assertEquals(0, bravo.kills());
        MatchDetail.Event e = a.detail().events().stream().filter(x -> x.kind().equals(EventKind.UNIT_DEATH)).findFirst().orElseThrow();
        assertEquals(2, e.player());
        assertEquals(List.of(1, 2), e.by());
        assertEquals(10, e.x());
        assertEquals(21, e.z());
    }

    @Test
    void teamKillsDoNotCountAsKillsAndNeutralsAreCountedApart() {
        Analysis a = analyze(match(
                "{\"EventName\":\"PlayerJoinedMatch\",\"TimeSinceStartMilliseconds\":0,\"PlayerIndex\":3,\"TeamId\":1,\"LeaderId\":2,"
                        + "\"PlayerType\":1,\"HumanPlayerId\":{\"Gamertag\":\"Charlie\"}}",
                trained(1000, 3, "unsc_inf_marine_1", 100, false),
                death(2000, 3, "unsc_inf_marine_1", 1, 4),
                death(2500, 0, "cov_inf_sentinel", 1, 2),
                beat(5000, 1), end()));
        MatchDetail.Stats alpha = a.detail().players().get(0).stats();
        assertEquals(0, alpha.kills());
        assertEquals(0, alpha.valueKilled());
        assertEquals(1, alpha.neutralKills());
        MatchDetail.Player charlie = a.detail().players().stream().filter(p -> p.index() == 3).findFirst().orElseThrow();
        assertEquals(1, charlie.stats().unitsLost());
    }

    @Test
    void buildingsAreCountedSeparatelyFromUnits() {
        Analysis a = analyze(match(
                "{\"EventName\":\"BuildingConstructionQueued\",\"TimeSinceStartMilliseconds\":1000,\"PlayerIndex\":2,"
                        + "\"InstanceId\":501,\"BuildingId\":\"unsc_bldg_barracks_1\",\"SupplyCost\":150}",
                "{\"EventName\":\"BuildingConstructionCompleted\",\"TimeSinceStartMilliseconds\":9000,\"PlayerIndex\":2,\"InstanceId\":501}",
                death(12_000, 2, "unsc_bldg_barracks_1", 1, 3),
                beat(15_000, 1), end()));
        MatchDetail.Stats alpha = a.detail().players().get(0).stats();
        MatchDetail.Stats bravo = a.detail().players().get(1).stats();
        assertEquals(1, bravo.buildingsBuilt());
        assertEquals(1, bravo.buildingsLost());
        assertEquals(0, bravo.unitsLost());
        assertEquals(1, alpha.buildingsDestroyed());
        assertEquals(0, alpha.kills());
        assertEquals(150, alpha.valueKilled());
        assertTrue(a.detail().events().stream().anyMatch(e -> e.kind().equals(EventKind.BUILDING_DEATH)));
        assertEquals(150, bravo.supplySpent());
    }

    @Test
    void powersAreRecordedWithTheirTargetAndEnergyCost() {
        Analysis a = analyze(match(
                "{\"EventName\":\"LeaderPowerCast\",\"TimeSinceStartMilliseconds\":7000,\"PlayerIndex\":1,\"PowerId\":\"UnscRollingEconomy1\","
                        + "\"EnergyCost\":0,\"TargetLocation\":{\"x\":300.2,\"z\":400.7}}",
                beat(10_000, 1), end()));
        MatchDetail.Stats s = a.detail().players().get(0).stats();
        assertEquals(1, s.powersCast());
        MatchDetail.Event e = a.detail().events().stream().filter(x -> x.kind().equals(EventKind.POWER_CAST)).findFirst().orElseThrow();
        assertEquals("UnscRollingEconomy1", e.id());
        assertEquals(7.0, e.t(), 0.001);
        assertEquals(300, e.x());
        assertEquals(401, e.z());
        List<Integer> casts = a.detail().timeline().players().get(1).get("powersCast");
        assertEquals(List.of(1), casts);
    }

    @Test
    void techLevelJumpsBecomeEventsAndTimestamps() {
        Analysis a = analyze(match(beat(5000, 1), beat(10_000, 2), beat(15_000, 2), beat(20_000, 3), end()));
        MatchDetail.Stats s = a.detail().players().get(0).stats();
        assertEquals(10, s.tech2AtSeconds());
        assertEquals(20, s.tech3AtSeconds());
        assertNull(a.detail().players().get(1).stats().tech2AtSeconds());
        List<MatchDetail.Event> levels = a.detail().events().stream().filter(e -> e.kind().equals(EventKind.TECH_LEVEL)).toList();
        assertEquals(2, levels.size());
        assertEquals(List.of(2, 3), levels.stream().map(MatchDetail.Event::n).toList());
    }

    @Test
    void timelineSeriesLineUpWithTheTimesAndCumulativeOnesNeverDrop() {
        Analysis a = analyze(match(
                beat(5000, 1),
                trained(6000, 1, "unsc_inf_marine_1", 100, false),
                beat(10_000, 1),
                trained(11_000, 1, "unsc_inf_marine_1", 100, false),
                beat(15_000, 1), end()));
        MatchDetail.Timeline tl = a.detail().timeline();
        assertEquals(List.of(5, 10, 15), tl.times());
        List<Integer> trained = tl.players().get(1).get("unitsTrained");
        assertEquals(List.of(0, 1, 2), trained);
        assertEquals(List.of(0, 100, 200), tl.players().get(1).get("supplySpent"));
        for (var byMetric : tl.players().values()) {
            for (List<Integer> series : byMetric.values()) assertEquals(tl.times().size(), series.size());
        }
        assertFalse(tl.players().containsKey(0));
    }

    @Test
    void eventsAreSortedByTimeAndLeaveAndEliminationAreRecorded() {
        Analysis a = analyze(match(
                "{\"EventName\":\"PlayerLeftMatch\",\"TimeSinceStartMilliseconds\":25000,\"PlayerIndex\":2}",
                "{\"EventName\":\"PlayerEliminated\",\"TimeSinceStartMilliseconds\":20000,\"PlayerIndex\":2}",
                trained(3000, 1, "unsc_inf_marine_1", 100, false),
                beat(5000, 1), end()));
        List<Double> times = a.detail().events().stream().map(MatchDetail.Event::t).toList();
        List<Double> sorted = times.stream().sorted().toList();
        assertEquals(sorted, times);
        MatchDetail.Player bravo = a.detail().players().get(1);
        assertEquals(25, bravo.leftAtSeconds());
        assertEquals(20, bravo.eliminatedAtSeconds());
        assertEquals(EventKind.MATCH_END, a.detail().events().get(a.detail().events().size() - 1).kind());
    }

    @Test
    void toleratesAMatchWithoutAnyUsableEvents() {
        Analysis empty = MatchTimelineAnalyzer.analyze(MATCH, JsonMapper.builder().build().readTree("{}"));
        assertTrue(empty.detail().players().isEmpty());
        assertTrue(empty.detail().events().isEmpty());
        assertTrue(empty.detail().timeline().times().isEmpty());
        assertEquals(0, empty.detail().durationSeconds());
    }
}
