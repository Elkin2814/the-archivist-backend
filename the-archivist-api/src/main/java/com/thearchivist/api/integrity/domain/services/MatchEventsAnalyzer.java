package com.thearchivist.api.integrity.domain.services;

import com.thearchivist.api.integrity.domain.models.Detector;
import com.thearchivist.api.integrity.domain.models.IntegrityFlag;
import com.thearchivist.api.integrity.domain.models.MatchEventsAnalysis;
import com.thearchivist.api.integrity.domain.models.MinuteSnapshot;
import com.thearchivist.api.integrity.domain.models.PlayerItem;
import com.thearchivist.api.integrity.domain.models.PowerCast;
import tools.jackson.databind.JsonNode;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;

/**
 * Convierte la respuesta de "Halo Wars 2 - Match Events" en una línea de tiempo por minuto y aplica las reglas de
 * lo imposible. Es código puro (sin Spring ni base de datos) para poder probarlo con JSON de ejemplo.
 * <p>
 * El formato exacto de cada evento no está documentado en público, así que la lectura es tolerante: acepta la
 * lista en {@code GameEvents} o {@code Events}, y para cada campo prueba los nombres conocidos. Si un campo no está,
 * queda vacío en lugar de romper la ingesta.
 */
public final class MatchEventsAnalyzer {

    /** Minutos de la línea de tiempo que se guardan (la apertura es lo que importa para las curvas y las reglas). */
    public static final int MAX_MINUTE = 15;
    /** Varios eventos del mismo poder en menos de esto son un solo lanzamiento (el juego emite ráfagas). */
    static final int CAST_BURST_MS = 2_000;

    static final int OPENING_WINDOW_MS = 15_000;
    static final int OPENING_MAX_SUPPLY = 1_500;
    static final int OPENING_MAX_ENERGY = 1_000;
    static final int XP_FOURTH_POINT = 2_000;
    static final int XP_FOURTH_POINT_BEFORE_MS = 120_000;
    static final int XP_FIFTH_POINT = 3_000;
    static final int XP_FIFTH_POINT_BEFORE_MS = 240_000;
    static final int EXPENSIVE_POWER_POINTS = 2;
    static final int EXPENSIVE_POWER_BEFORE_MS = 30_000;

    private MatchEventsAnalyzer() {
    }

    private record Heartbeat(int tMs, Integer supply, Integer energy, Integer totalSupply, Integer totalEnergy,
                             Integer population, Integer populationCap, Integer techLevel, Integer commandPoints,
                             Integer commandXp) {
    }

    public static MatchEventsAnalysis analyze(UUID matchId, JsonNode root) {
        JsonNode events = root.path("GameEvents");
        if (!events.isArray()) events = root.path("Events");
        boolean complete = root.path("IsCompleteSetOfEvents").asBoolean(false);

        Map<Integer, List<Heartbeat>> heartbeats = new HashMap<>();
        Map<Integer, List<Integer>> unitsTrained = new HashMap<>();
        List<PowerCast> rawCasts = new ArrayList<>();
        List<IntegrityFlag> flags = new ArrayList<>();
        Map<String, Integer> counts = new TreeMap<>();
        Map<String, List<Integer>> items = new TreeMap<>();   // "jugador|objeto" -> momentos
        int eventCount = 0;

        if (events.isArray()) {
            for (JsonNode e : events) {
                eventCount++;
                String name = e.path("EventName").asString("");
                counts.merge(name.isEmpty() ? "?" : name, 1, Integer::sum);
                int t = e.path("TimeSinceStartMilliseconds").asInt(0);
                switch (name) {
                    case "ResourceHeartbeat" -> readHeartbeat(e, t, heartbeats);
                    case "UnitTrained" -> {
                        Integer p = intOrNull(e, "PlayerIndex");
                        if (p != null) unitsTrained.computeIfAbsent(p, k -> new ArrayList<>()).add(t);
                        if (bought(e)) addItem(items, p, text(e, "SquadId"), t);
                    }
                    case "BuildingConstructionQueued" -> {
                        if (bought(e)) addItem(items, intOrNull(e, "PlayerIndex"), text(e, "BuildingId"), t);
                    }
                    case "LeaderPowerCast" -> {
                        Integer p = intOrNull(e, "PlayerIndex");
                        String power = text(e, "PowerId", "LeaderPowerId", "ObjectTypeId");
                        if (p != null && power != null) rawCasts.add(new PowerCast(p, power, t));
                    }
                    case "LeaderPowerUnlocked" -> {
                        Integer p = intOrNull(e, "PlayerIndex");
                        Integer cost = intOrNull(e, "CommandPointCost", "Cost");
                        if (p != null && cost != null && cost >= EXPENSIVE_POWER_POINTS
                                && t < EXPENSIVE_POWER_BEFORE_MS) {
                            flags.add(IntegrityFlag.of(p, Detector.EARLY_EXPENSIVE_POWER, t, cost,
                                    EXPENSIVE_POWER_POINTS, "Poder de " + cost + " puntos desbloqueado a los "
                                            + seconds(t) + " s: " + text(e, "PowerId", "LeaderPowerId")));
                        }
                    }
                    default -> {
                    }
                }
            }
        }

        heartbeats.values().forEach(list -> list.sort(Comparator.comparingInt(Heartbeat::tMs)));
        List<PowerCast> casts = collapseBursts(rawCasts);
        flags.addAll(ruleFlags(heartbeats));

        Map<Integer, List<MinuteSnapshot>> timelines = new TreeMap<>();
        java.util.Set<Integer> players = new java.util.TreeSet<>(heartbeats.keySet());
        players.addAll(unitsTrained.keySet());
        casts.forEach(c -> players.add(c.playerIndex()));
        for (int p : players) {
            timelines.put(p, timeline(heartbeats.getOrDefault(p, List.of()),
                    unitsTrained.getOrDefault(p, List.of()),
                    casts.stream().filter(c -> c.playerIndex() == p).map(PowerCast::tMs).toList()));
        }
        return new MatchEventsAnalysis(matchId, complete, eventCount, timelines, casts, dedupe(flags), counts,
                items(items));
    }

    /** Pagado por el jugador: ni lo que da el mapa, ni clones, ni lo que aparece gratis por un poder. */
    private static boolean bought(JsonNode e) {
        Integer supply = intOrNull(e, "SupplyCost");
        Integer energy = intOrNull(e, "EnergyCost");
        return !e.path("ProvidedByScenario").asBoolean(false) && !e.path("IsClone").asBoolean(false)
                && (supply != null && supply > 0 || energy != null && energy > 0);
    }

    private static void addItem(Map<String, List<Integer>> items, Integer player, String key, int t) {
        // El jugador 0 es el mapa (torres neutrales, puntos de control).
        if (player == null || player <= 0 || key == null || key.isBlank() || key.length() > 96) return;
        items.computeIfAbsent(player + "|" + key.trim().toLowerCase(java.util.Locale.ROOT), k -> new ArrayList<>()).add(t);
    }

    private static List<PlayerItem> items(Map<String, List<Integer>> items) {
        List<PlayerItem> out = new ArrayList<>();
        items.forEach((key, times) -> {
            int bar = key.indexOf('|');
            times.sort(Comparator.naturalOrder());
            out.add(new PlayerItem(Integer.parseInt(key.substring(0, bar)), key.substring(bar + 1), times.size(),
                    times.get(0), times.size() > 1 ? times.get(1) : null));
        });
        return out;
    }

    /** Un latido trae los recursos de todos los jugadores, como objeto {índice: {...}} o como lista con PlayerIndex. */
    private static void readHeartbeat(JsonNode e, int t, Map<Integer, List<Heartbeat>> out) {
        JsonNode resources = e.path("PlayerResources");
        if (resources.isObject()) {
            for (Map.Entry<String, JsonNode> entry : resources.properties()) {
                Integer p = parseInt(entry.getKey());
                if (p != null) out.computeIfAbsent(p, k -> new ArrayList<>()).add(heartbeat(entry.getValue(), t));
            }
        } else if (resources.isArray()) {
            for (JsonNode r : resources) {
                Integer p = intOrNull(r, "PlayerIndex");
                if (p != null) out.computeIfAbsent(p, k -> new ArrayList<>()).add(heartbeat(r, t));
            }
        } else {
            Integer p = intOrNull(e, "PlayerIndex");
            if (p != null) out.computeIfAbsent(p, k -> new ArrayList<>()).add(heartbeat(e, t));
        }
    }

    private static Heartbeat heartbeat(JsonNode r, int t) {
        return new Heartbeat(t,
                intOrNull(r, "Supply"),
                intOrNull(r, "Energy", "Power"),
                intOrNull(r, "TotalSupply", "SupplyEarned"),
                intOrNull(r, "TotalEnergy", "TotalPower", "EnergyEarned"),
                intOrNull(r, "Population"),
                intOrNull(r, "PopulationCap"),
                intOrNull(r, "TechLevel"),
                intOrNull(r, "CommandPoints"),
                intOrNull(r, "CommandXP", "CommandXp", "TotalCommandXP", "TotalCommandXp"));
    }

    private static List<IntegrityFlag> ruleFlags(Map<Integer, List<Heartbeat>> heartbeats) {
        List<IntegrityFlag> flags = new ArrayList<>();
        heartbeats.forEach((p, list) -> {
            for (Heartbeat h : list) {
                if (h.tMs() <= OPENING_WINDOW_MS) {
                    if (h.supply() != null && h.supply() > OPENING_MAX_SUPPLY) {
                        flags.add(IntegrityFlag.of(p, Detector.OPENING_BANK, h.tMs(), h.supply(), OPENING_MAX_SUPPLY,
                                h.supply() + " suministros a los " + seconds(h.tMs()) + " s (se empieza con 600)"));
                    }
                    if (h.energy() != null && h.energy() > OPENING_MAX_ENERGY) {
                        flags.add(IntegrityFlag.of(p, Detector.OPENING_BANK, h.tMs(), h.energy(), OPENING_MAX_ENERGY,
                                h.energy() + " de energía a los " + seconds(h.tMs()) + " s (se empieza con 400)"));
                    }
                }
                Integer xp = h.commandXp();
                if (xp != null && xp >= XP_FOURTH_POINT && h.tMs() < XP_FOURTH_POINT_BEFORE_MS) {
                    flags.add(IntegrityFlag.of(p, Detector.FAST_COMMAND_XP, h.tMs(), xp, XP_FOURTH_POINT,
                            xp + " de experiencia de mando a los " + seconds(h.tMs()) + " s (4.º punto antes de 2:00)"));
                } else if (xp != null && xp >= XP_FIFTH_POINT && h.tMs() < XP_FIFTH_POINT_BEFORE_MS) {
                    flags.add(IntegrityFlag.of(p, Detector.FAST_COMMAND_XP, h.tMs(), xp, XP_FIFTH_POINT,
                            xp + " de experiencia de mando a los " + seconds(h.tMs()) + " s (5.º punto antes de 4:00)"));
                }
            }
        });
        return flags;
    }

    /** Una señal por jugador y detector: la primera en el tiempo (la que más pesa). */
    private static List<IntegrityFlag> dedupe(List<IntegrityFlag> flags) {
        Map<String, IntegrityFlag> first = new java.util.LinkedHashMap<>();
        flags.stream().sorted(Comparator.comparingInt(IntegrityFlag::tMs))
                .forEach(f -> first.putIfAbsent(f.playerIndex() + "|" + f.detector(), f));
        return new ArrayList<>(first.values());
    }

    static List<PowerCast> collapseBursts(List<PowerCast> raw) {
        List<PowerCast> sorted = new ArrayList<>(raw);
        sorted.sort(Comparator.comparingInt(PowerCast::playerIndex).thenComparing(PowerCast::powerKey)
                .thenComparingInt(PowerCast::tMs));
        List<PowerCast> out = new ArrayList<>();
        PowerCast last = null;
        for (PowerCast c : sorted) {
            boolean sameBurst = last != null && last.playerIndex() == c.playerIndex()
                    && last.powerKey().equals(c.powerKey()) && c.tMs() - last.tMs() < CAST_BURST_MS;
            if (!sameBurst) {
                out.add(c);
                last = c;
            }
        }
        return out;
    }

    private static List<MinuteSnapshot> timeline(List<Heartbeat> beats, List<Integer> units, List<Integer> casts) {
        List<MinuteSnapshot> out = new ArrayList<>();
        int lastBeatMs = beats.isEmpty() ? 0 : beats.get(beats.size() - 1).tMs();
        int lastUnitMs = units.stream().mapToInt(Integer::intValue).max().orElse(0);
        int lastCastMs = casts.stream().mapToInt(Integer::intValue).max().orElse(0);
        int lastMs = Math.max(lastBeatMs, Math.max(lastUnitMs, lastCastMs));
        for (int minute = 1; minute <= MAX_MINUTE && (minute - 1) * 60_000 <= lastMs; minute++) {
            int limit = minute * 60_000;
            Heartbeat h = null;
            for (Heartbeat b : beats) {
                if (b.tMs() <= limit) h = b;
                else break;
            }
            int u = (int) units.stream().filter(t -> t <= limit).count();
            int c = (int) casts.stream().filter(t -> t <= limit).count();
            out.add(h == null
                    ? new MinuteSnapshot(minute, null, null, null, null, null, null, null, null, null, u, c)
                    : new MinuteSnapshot(minute, h.supply(), h.energy(), h.totalSupply(), h.totalEnergy(),
                    h.population(), h.populationCap(), h.techLevel(), h.commandPoints(), h.commandXp(), u, c));
        }
        return out;
    }

    private static Integer intOrNull(JsonNode n, String... names) {
        for (String name : names) {
            JsonNode v = n.path(name);
            if (v.isNumber()) return (int) Math.round(v.asDouble());
            if (v.isString()) {
                Integer parsed = parseInt(v.asString());
                if (parsed != null) return parsed;
            }
        }
        return null;
    }

    private static String text(JsonNode n, String... names) {
        for (String name : names) {
            JsonNode v = n.path(name);
            if (v.isString() || v.isNumber()) return v.asString();
        }
        return null;
    }

    private static Integer parseInt(String s) {
        try {
            return Integer.valueOf(s.trim());
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static String seconds(int ms) {
        return String.valueOf(ms / 1000);
    }
}
