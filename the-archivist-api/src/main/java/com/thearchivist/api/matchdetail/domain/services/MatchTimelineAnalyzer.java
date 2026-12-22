package com.thearchivist.api.matchdetail.domain.services;

import com.thearchivist.api.matchdetail.domain.models.EventKind;
import com.thearchivist.api.matchdetail.domain.models.MatchDetail;
import tools.jackson.databind.JsonNode;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;

/**
 * Convierte los eventos de "Halo Wars 2 - Match Events" en el detalle de una partida: series de recursos y de ejército
 * por jugador, totales y una línea de eventos. Es puro (sin base de datos ni red) y tolera campos ausentes.
 * <p>
 * Formato verificado con partidas reales: {@code ResourceHeartbeat} cada ~5 s con {@code PlayerResources} por jugador
 * humano; los índices 0 y 7 son jugadores de la máquina (neutrales: centinelas, etc.). Los eventos
 * {@code ProvidedByScenario} (lo que cada jugador trae al empezar) no cuentan como acciones suyas. Los identificadores
 * que empiezan por fx_, pow_ o vfx_ son efectos visuales, no unidades.
 */
public final class MatchTimelineAnalyzer {

    /** Resultado del análisis; {@code gamertags} (índice → gamertag) sirve para saber quién es "tú". */
    public record Analysis(MatchDetail detail, Map<Integer, String> gamertags) {
    }

    private static final List<String> DIRECT = List.of(
            "supply", "energy", "totalSupply", "totalEnergy", "population", "techLevel", "commandXp");
    private static final List<String> CUMULATIVE = List.of(
            "unitsTrained", "unitsLost", "kills", "buildings", "powersCast",
            "supplySpent", "energySpent", "valueKilled", "valueLost");

    private MatchTimelineAnalyzer() {
    }

    private static final class P {
        final int index;
        int teamId;
        int leaderId;
        boolean human;
        String gamertag;
        Integer personalScore;
        Integer leftAt;
        Integer eliminatedAt;
        int unitsTrained, unitsLost, kills, neutralKills, buildingsBuilt, buildingsLost, buildingsDestroyed,
                techs, powers, supplySpent, energySpent, valueKilled, valueLost, peakPop, commandXp;
        int firstTotalSupply = -1, firstTotalEnergy = -1, lastTotalSupply, lastTotalEnergy;
        int lastTechLevel = 1;
        Integer tech2At, tech3At;

        P(int index) {
            this.index = index;
        }
    }

    private record Beat(int tMs, Map<Integer, int[]> values) {
    }

    private static final class Ctx {
        String mapId, playlistId;
        Integer teamSize, endReason, victoryCondition;
        int activeMs = -1, lastMs;
        final Map<Integer, P> players = new TreeMap<>();
        final Map<Integer, Integer> teamOutcome = new TreeMap<>();
        final Map<String, Integer> unitCost = new HashMap<>();
        final Map<String, Integer> buildingCost = new HashMap<>();
        final Map<Integer, String> pointOf = new HashMap<>();
        final Map<Integer, String> buildingOf = new HashMap<>();
        final Set<Integer> scenarioBuildings = new HashSet<>();
        final List<MatchDetail.Event> events = new ArrayList<>();
        final List<Beat> beats = new ArrayList<>();
        /** Cambios acumulables por jugador y métrica: {tMs, delta}, en orden de tiempo. */
        final Map<Integer, Map<String, List<int[]>>> deltas = new HashMap<>();
    }

    public static Analysis analyze(UUID matchId, JsonNode root) {
        JsonNode events = root.path("GameEvents");
        if (!events.isArray()) events = root.path("Events");
        boolean complete = root.path("IsCompleteSetOfEvents").asBoolean(false);

        Ctx c = new Ctx();
        if (events.isArray()) {
            for (JsonNode e : events) catalog(e, c);
            for (JsonNode e : events) process(e, c);
        }
        return build(matchId, complete, c);
    }

    // ------------------------------------------------------------------ pase 1: jugadores, costos, puntos

    private static void catalog(JsonNode e, Ctx c) {
        String name = e.path("EventName").asString("");
        int t = e.path("TimeSinceStartMilliseconds").asInt(0);
        c.lastMs = Math.max(c.lastMs, t);
        switch (name) {
            case "MatchStart" -> {
                c.mapId = str(e, "MapId");
                c.playlistId = str(e, "PlaylistId");
                c.teamSize = intOrNull(e, "TeamSize");
            }
            case "PlayerJoinedMatch" -> {
                int index = e.path("PlayerIndex").asInt(-1);
                if (index < 0) return;
                P p = c.players.computeIfAbsent(index, P::new);
                JsonNode human = e.path("HumanPlayerId");
                p.human = human.isObject() || e.path("PlayerType").asInt(0) == 1;
                p.gamertag = human.isObject() ? str(human, "Gamertag") : null;
                p.teamId = e.path("TeamId").asInt(0);
                p.leaderId = e.path("LeaderId").asInt(0);
            }
            case "UnitTrained" -> {
                String id = str(e, "SquadId");
                if (id != null && !isEffect(id) && !e.path("ProvidedByScenario").asBoolean(false)) {
                    c.unitCost.merge(lower(id), cost(e), Math::max);
                }
            }
            case "BuildingConstructionQueued" -> {
                String id = str(e, "BuildingId");
                if (id == null) return;
                if (e.path("ProvidedByScenario").asBoolean(false)) {
                    c.scenarioBuildings.add(e.path("InstanceId").asInt(-1));
                } else {
                    c.buildingCost.merge(lower(id), cost(e), Math::max);
                }
            }
            case "BuildingUpgraded" -> {
                String id = str(e, "NewBuildingId");
                if (id != null) c.buildingCost.merge(lower(id), cost(e), Math::max);
            }
            case "PointCreated" -> {
                String id = str(e, "PointId");
                if (id != null) c.pointOf.put(e.path("InstanceId").asInt(-1), id);
            }
            case "MatchEnd" -> {
                c.endReason = intOrNull(e, "MatchEndReason");
                c.victoryCondition = intOrNull(e, "VictoryCondition");
                c.activeMs = e.path("ActivePlaytimeMilliseconds").asInt(-1);
                JsonNode teams = e.path("TeamState");
                if (teams.isObject()) {
                    for (Map.Entry<String, JsonNode> en : teams.properties()) {
                        Integer team = parseInt(en.getKey());
                        Integer outcome = intOrNull(en.getValue(), "MatchOutcome");
                        if (team != null && outcome != null) c.teamOutcome.put(team, outcome);
                    }
                }
                JsonNode states = e.path("PlayerState");
                if (states.isObject()) {
                    for (Map.Entry<String, JsonNode> en : states.properties()) {
                        Integer index = parseInt(en.getKey());
                        if (index == null) continue;
                        c.players.computeIfAbsent(index, P::new).personalScore = intOrNull(en.getValue(), "PersonalScore");
                    }
                }
            }
            default -> {
            }
        }
    }

    // ------------------------------------------------------------------ pase 2: eventos y contadores

    private static void process(JsonNode e, Ctx c) {
        String name = e.path("EventName").asString("");
        int t = e.path("TimeSinceStartMilliseconds").asInt(0);
        boolean scenario = e.path("ProvidedByScenario").asBoolean(false);
        P who = c.players.get(e.path("PlayerIndex").asInt(-1));
        boolean human = who != null && who.human;

        switch (name) {
            case "ResourceHeartbeat" -> heartbeat(e, t, c);
            case "UnitTrained" -> {
                String id = str(e, "SquadId");
                if (!human || scenario || id == null || isEffect(id) || e.path("IsClone").asBoolean(false)) return;
                who.unitsTrained++;
                delta(c, who, "unitsTrained", t, 1);
                spend(c, who, e, t);
                add(c, t, EventKind.UNIT_TRAINED, who.index, id, null, null, null, null, null);
            }
            case "UnitPromoted" -> {
                String id = str(e, "SquadId");
                if (!human || id == null || isEffect(id)) return;
                add(c, t, EventKind.UNIT_PROMOTED, who.index, id, null, null, null, null, null);
            }
            case "BuildingConstructionQueued" -> {
                String id = str(e, "BuildingId");
                if (id == null) return;
                c.buildingOf.put(e.path("InstanceId").asInt(-1), id);
                if (!human || scenario) return;
                spend(c, who, e, t);
                add(c, t, EventKind.BUILDING_STARTED, who.index, id, null, null, null, null, null);
            }
            case "BuildingConstructionCompleted" -> {
                int instance = e.path("InstanceId").asInt(-1);
                String id = c.buildingOf.get(instance);
                if (!human || id == null || c.scenarioBuildings.contains(instance)) return;
                who.buildingsBuilt++;
                delta(c, who, "buildings", t, 1);
                add(c, t, EventKind.BUILDING_DONE, who.index, id, null, null, null, null, null);
            }
            case "BuildingUpgraded" -> {
                String id = str(e, "NewBuildingId");
                if (id == null) return;
                c.buildingOf.put(e.path("InstanceId").asInt(-1), id);
                if (!human) return;
                spend(c, who, e, t);
                if (cost(e) > 0) add(c, t, EventKind.BUILDING_UPGRADED, who.index, id, null, null, null, null, null);
            }
            case "BuildingRecycled" -> {
                String id = c.buildingOf.get(e.path("InstanceId").asInt(-1));
                if (!human || id == null) return;
                add(c, t, EventKind.BUILDING_RECYCLED, who.index, id, null, null,
                        intOrNull(e, "SupplyEarned"), null, null);
            }
            case "TechResearched" -> {
                String id = str(e, "TechId");
                if (!human || scenario || id == null) return;
                who.techs++;
                spend(c, who, e, t);
                add(c, t, EventKind.TECH_RESEARCHED, who.index, id, null, null, null, null, null);
            }
            case "LeaderPowerUnlocked" -> {
                String id = str(e, "PowerId");
                if (!human || scenario || id == null) return;
                add(c, t, EventKind.POWER_UNLOCKED, who.index, id, null, null,
                        intOrNull(e, "CommandPointCost"), null, null);
            }
            case "LeaderPowerCast" -> {
                String id = str(e, "PowerId");
                if (!human || id == null) return;
                who.powers++;
                delta(c, who, "powersCast", t, 1);
                spend(c, who, e, t);
                JsonNode at = e.path("TargetLocation");
                add(c, t, EventKind.POWER_CAST, who.index, id, null, null, null, coord(at, "x"), coord(at, "z"));
            }
            case "PointCaptured" -> {
                if (!human) return;
                String id = c.pointOf.get(e.path("InstanceId").asInt(-1));
                JsonNode at = e.path("CapturerLocation");
                add(c, t, EventKind.POINT_CAPTURED, who.index, id, null, null,
                        intOrNull(e, "NewOwningTeamId"), coord(at, "x"), coord(at, "z"));
            }
            case "UnitControlTransferred" -> {
                String id = str(e, "SquadId");
                if (id == null || isEffect(id)) return;
                add(c, t, EventKind.UNIT_CONTROL, intOrNull(e, "NewPlayerIndex"), id, intOrNull(e, "OldPlayerIndex"),
                        null, null, coord(e.path("Location"), "x"), coord(e.path("Location"), "z"));
            }
            case "Death" -> death(e, t, c);
            case "PlayerLeftMatch" -> {
                if (who == null) return;
                who.leftAt = t / 1000;
                add(c, t, EventKind.PLAYER_LEFT, who.index, null, null, null, null, null, null);
            }
            case "PlayerEliminated" -> {
                if (who == null) return;
                who.eliminatedAt = t / 1000;
                add(c, t, EventKind.PLAYER_ELIMINATED, who.index, null, null, null, null, null, null);
            }
            case "MatchEnd" -> add(c, t, EventKind.MATCH_END, null, null, null, null, null, null, null);
            default -> {
            }
        }
    }

    private static void death(JsonNode e, int t, Ctx c) {
        String victimId = str(e, "VictimObjectTypeId");
        if (victimId == null || isEffect(victimId)) return;
        int victim = e.path("VictimPlayerIndex").asInt(-1);
        boolean building = lower(victimId).contains("_bldg_");
        int value = (building ? c.buildingCost : c.unitCost).getOrDefault(lower(victimId), 0);

        List<int[]> participants = new ArrayList<>();
        JsonNode raw = e.path("Participants");
        if (raw.isObject()) {
            for (Map.Entry<String, JsonNode> en : raw.properties()) {
                Integer index = parseInt(en.getKey());
                if (index != null) participants.add(new int[]{index, attacksLanded(en.getValue())});
            }
        }
        participants.sort((a, b) -> Integer.compare(b[1], a[1]));
        List<Integer> by = participants.stream().map(p -> p[0]).toList();

        P owner = c.players.get(victim);
        boolean ownerHuman = owner != null && owner.human;
        if (ownerHuman) {
            if (building) {
                owner.buildingsLost++;
            } else {
                owner.unitsLost++;
                delta(c, owner, "unitsLost", t, 1);
            }
            owner.valueLost += value;
            delta(c, owner, "valueLost", t, value);
        }

        // El crédito es del humano que más golpes dio (si no es del mismo equipo que la víctima).
        P killer = null;
        for (int[] part : participants) {
            P candidate = c.players.get(part[0]);
            if (candidate != null && candidate.human) {
                killer = candidate;
                break;
            }
        }
        if (killer != null && (!ownerHuman || owner.teamId != killer.teamId)) {
            if (ownerHuman) {
                if (building) {
                    killer.buildingsDestroyed++;
                } else {
                    killer.kills++;
                    delta(c, killer, "kills", t, 1);
                }
                killer.valueKilled += value;
                delta(c, killer, "valueKilled", t, value);
            } else {
                killer.neutralKills++;
            }
        }
        add(c, t, building ? EventKind.BUILDING_DEATH : EventKind.UNIT_DEATH, victim < 0 ? null : victim, victimId,
                null, by.isEmpty() ? null : by, null, coord(e.path("VictimLocation"), "x"), coord(e.path("VictimLocation"), "z"));
    }

    private static void heartbeat(JsonNode e, int t, Ctx c) {
        JsonNode resources = e.path("PlayerResources");
        if (!resources.isObject()) return;
        Map<Integer, int[]> values = new HashMap<>();
        for (Map.Entry<String, JsonNode> en : resources.properties()) {
            Integer index = parseInt(en.getKey());
            if (index == null) continue;
            JsonNode r = en.getValue();
            int[] v = {
                    num(r, "Supply"), num(r, "Energy"), num(r, "TotalSupply"), num(r, "TotalEnergy"),
                    num(r, "Population"), Math.max(1, num(r, "TechLevel")), num(r, "CommandXP")};
            values.put(index, v);
            P p = c.players.computeIfAbsent(index, P::new);
            if (p.firstTotalSupply < 0) {
                p.firstTotalSupply = v[2];
                p.firstTotalEnergy = v[3];
            }
            p.lastTotalSupply = v[2];
            p.lastTotalEnergy = v[3];
            p.peakPop = Math.max(p.peakPop, v[4]);
            p.commandXp = v[6];
            if (v[5] > p.lastTechLevel) {
                if (v[5] >= 2 && p.tech2At == null) p.tech2At = t / 1000;
                if (v[5] >= 3 && p.tech3At == null) p.tech3At = t / 1000;
                if (p.human) add(c, t, EventKind.TECH_LEVEL, index, null, null, null, v[5], null, null);
                p.lastTechLevel = v[5];
            }
        }
        c.beats.add(new Beat(t, values));
    }

    // ------------------------------------------------------------------ armado del resultado

    private static Analysis build(UUID matchId, boolean complete, Ctx c) {
        List<P> humans = c.players.values().stream().filter(p -> p.human).toList();

        List<Integer> times = new ArrayList<>(c.beats.size());
        for (Beat b : c.beats) times.add((int) Math.round(b.tMs() / 1000.0));

        Map<Integer, Map<String, List<Integer>>> series = new LinkedHashMap<>();
        for (P p : humans) {
            Map<String, List<Integer>> byMetric = new LinkedHashMap<>();
            int[] last = new int[DIRECT.size()];
            List<List<Integer>> direct = new ArrayList<>();
            for (int i = 0; i < DIRECT.size(); i++) direct.add(new ArrayList<>(c.beats.size()));
            for (Beat b : c.beats) {
                int[] v = b.values().get(p.index);
                if (v != null) last = v;
                for (int i = 0; i < DIRECT.size(); i++) direct.get(i).add(last[i]);
            }
            for (int i = 0; i < DIRECT.size(); i++) byMetric.put(DIRECT.get(i), direct.get(i));

            Map<String, List<int[]>> mine = c.deltas.getOrDefault(p.index, Map.of());
            for (String metric : CUMULATIVE) {
                List<int[]> list = mine.getOrDefault(metric, List.of());
                List<Integer> acc = new ArrayList<>(c.beats.size());
                int pointer = 0;
                int sum = 0;
                for (Beat b : c.beats) {
                    while (pointer < list.size() && list.get(pointer)[0] <= b.tMs()) sum += list.get(pointer++)[1];
                    acc.add(sum);
                }
                byMetric.put(metric, acc);
            }
            series.put(p.index, byMetric);
        }

        List<MatchDetail.Player> players = new ArrayList<>();
        Map<Integer, String> gamertags = new HashMap<>();
        for (P p : humans) {
            if (p.gamertag != null) gamertags.put(p.index, p.gamertag);
            MatchDetail.Stats stats = new MatchDetail.Stats(p.unitsTrained, p.unitsLost, p.kills, p.neutralKills,
                    p.buildingsBuilt, p.buildingsLost, p.buildingsDestroyed, p.techs, p.powers,
                    Math.max(0, p.lastTotalSupply - Math.max(0, p.firstTotalSupply)),
                    Math.max(0, p.lastTotalEnergy - Math.max(0, p.firstTotalEnergy)),
                    p.supplySpent, p.energySpent, p.valueKilled, p.valueLost, p.peakPop, p.commandXp,
                    p.tech2At, p.tech3At);
            players.add(new MatchDetail.Player(p.index, p.teamId, p.leaderId, false, p.personalScore,
                    p.leftAt, p.eliminatedAt, stats, p.gamertag));
        }

        List<MatchDetail.Team> teams = humans.stream().map(p -> p.teamId).distinct().sorted()
                .map(id -> new MatchDetail.Team(id, c.teamOutcome.get(id), false)).toList();

        List<MatchDetail.Event> events = new ArrayList<>(c.events);
        events.sort((a, b) -> Double.compare(a.t(), b.t()));

        int duration = c.activeMs > 0 ? c.activeMs / 1000 : c.lastMs / 1000;
        MatchDetail detail = new MatchDetail(matchId.toString(), true, complete, c.mapId, c.playlistId, c.teamSize,
                duration, c.endReason, c.victoryCondition, players, teams,
                new MatchDetail.Timeline(times, series), events, Map.of(), Map.of(), null);
        return new Analysis(detail, gamertags);
    }

    // ------------------------------------------------------------------ utilidades

    private static void add(Ctx c, int tMs, String kind, Integer player, String id, Integer target,
                            List<Integer> by, Integer n, Integer x, Integer z) {
        c.events.add(new MatchDetail.Event(Math.round(tMs / 100.0) / 10.0, kind, player, id, target, by, n, x, z));
    }

    private static void delta(Ctx c, P p, String metric, int tMs, int value) {
        if (value == 0) return;
        c.deltas.computeIfAbsent(p.index, k -> new HashMap<>())
                .computeIfAbsent(metric, k -> new ArrayList<>()).add(new int[]{tMs, value});
    }

    /** Suma lo que costó la acción (suministros y energía) al gasto del jugador. */
    private static void spend(Ctx c, P p, JsonNode e, int tMs) {
        int supply = num(e, "SupplyCost");
        int energy = num(e, "EnergyCost");
        p.supplySpent += supply;
        p.energySpent += energy;
        delta(c, p, "supplySpent", tMs, supply);
        delta(c, p, "energySpent", tMs, energy);
    }

    private static int cost(JsonNode e) {
        return num(e, "SupplyCost") + num(e, "EnergyCost");
    }

    private static int attacksLanded(JsonNode participant) {
        int total = 0;
        JsonNode objects = participant.path("ObjectParticipants");
        if (!objects.isObject()) return 1;
        for (Map.Entry<String, JsonNode> object : objects.properties()) {
            JsonNode stats = object.getValue().path("CombatStats");
            if (!stats.isObject()) continue;
            for (Map.Entry<String, JsonNode> weapon : stats.properties()) {
                total += weapon.getValue().path("AttacksLanded").asInt(0);
            }
        }
        return Math.max(total, 1);
    }

    private static boolean isEffect(String id) {
        String l = lower(id);
        return l.startsWith("fx_") || l.startsWith("pow_") || l.startsWith("vfx_");
    }

    private static String lower(String s) {
        return s.toLowerCase(Locale.ROOT);
    }

    private static String str(JsonNode n, String field) {
        JsonNode v = n.path(field);
        return v.isString() && !v.asString().isBlank() ? v.asString() : null;
    }

    private static Integer intOrNull(JsonNode n, String field) {
        JsonNode v = n.path(field);
        return v.isNumber() ? v.asInt() : null;
    }

    private static int num(JsonNode n, String field) {
        JsonNode v = n.path(field);
        return v.isNumber() ? (int) Math.round(v.asDouble()) : 0;
    }

    private static Integer coord(JsonNode at, String axis) {
        JsonNode v = at.path(axis);
        return v.isNumber() ? (int) Math.round(v.asDouble()) : null;
    }

    private static Integer parseInt(String s) {
        try {
            return Integer.valueOf(s.trim());
        } catch (NumberFormatException ex) {
            return null;
        }
    }
}
