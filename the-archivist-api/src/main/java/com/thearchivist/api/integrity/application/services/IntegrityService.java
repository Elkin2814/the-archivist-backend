package com.thearchivist.api.integrity.application.services;

import com.thearchivist.api.config.TtlCache;
import com.thearchivist.api.integrity.domain.models.Detector;
import com.thearchivist.api.integrity.domain.models.IntegrityFlag;
import com.thearchivist.api.integrity.domain.models.IntegrityOverview;
import com.thearchivist.api.integrity.domain.models.MatchEventsAnalysis;
import com.thearchivist.api.integrity.domain.models.MinuteSnapshot;
import com.thearchivist.api.integrity.domain.models.PlayerIntegrityReport;
import com.thearchivist.api.integrity.domain.models.PlayerIntegrityReport.FlagView;
import com.thearchivist.api.integrity.domain.models.PlayerIntegrityReport.MatchView;
import com.thearchivist.api.integrity.domain.models.PlayerIntegrityReport.MetricCurve;
import com.thearchivist.api.integrity.domain.models.PlayerIntegrityReport.Point;
import com.thearchivist.api.integrity.domain.models.PowerCast;
import com.thearchivist.api.integrity.domain.ports.in.IntegrityUseCase;
import com.thearchivist.api.integrity.domain.ports.in.ItemsBackfillUseCase;
import com.thearchivist.api.integrity.domain.ports.out.IntegrityRepositoryPort;
import com.thearchivist.api.integrity.domain.ports.out.IntegrityRepositoryPort.PlayerMatchRef;
import com.thearchivist.api.integrity.domain.ports.out.MatchEventsClientPort;
import com.thearchivist.api.integrity.domain.services.MatchEventsAnalyzer;
import com.thearchivist.api.metadata.domain.services.PowerKeys;
import com.thearchivist.api.player.domain.exceptions.HaloApiTransientException;
import com.thearchivist.api.player.domain.exceptions.HaloApiUnavailableException;
import com.thearchivist.api.player.domain.ports.in.GetPlayerHistoryUseCase;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;

/**
 * "Juego limpio": pide los eventos de las partidas, guarda su resumen por minuto y arma el informe de un gamertag.
 * <ul>
 *   <li>Reglas de lo imposible (severidad 3): se evalúan al guardar la partida y la sacan de las estadísticas.</li>
 *   <li>Comparación con la curva normal (severidad 2): recursos/experiencia muy por encima de su líder en ese minuto,
 *       y poderes relanzados más rápido de lo que logra el 99 % de los jugadores. Se evalúan al consultar el informe
 *       porque dependen de la población, que crece cada día.</li>
 * </ul>
 * Nada de esto es una prueba: es una señal para que la gente decida si quiere jugar esa partida.
 */
@Service
public class IntegrityService implements IntegrityUseCase, ItemsBackfillUseCase {

    private static final Logger log = LoggerFactory.getLogger(IntegrityService.class);

    /** Métricas de la curva (nombre de columna en match_player_timeline). */
    static final List<String> METRICS = List.of("total_supply", "total_energy", "supply", "energy", "population",
            "command_xp", "units_trained");
    /** Métricas en las que una cifra exagerada es sospechosa (las demás solo se dibujan). */
    static final Set<String> OUTLIER_METRICS = Set.of("total_supply", "total_energy", "command_xp");
    static final int CURVE_MINUTES = 10;
    static final int OUTLIER_FIRST_MINUTES = 6;
    /** Distancia a la mediana, en "desviaciones" estimadas con p90 - p50, para llamar rara una cifra. */
    static final double OUTLIER_SIGMAS = 6.0;
    static final long MIN_BASELINE_SAMPLES = 50;
    static final int MIN_RECAST_SAMPLES = 200;

    private final MatchEventsClientPort client;
    private final IntegrityRepositoryPort repository;
    private final GetPlayerHistoryUseCase history;
    private final int recentMatches;
    private final int onDemandFetch;
    private final int maxAttempts;
    private final TtlCache<String, Object> cache = new TtlCache<>(Duration.ofMinutes(10), 500);

    public IntegrityService(MatchEventsClientPort client, IntegrityRepositoryPort repository,
                            GetPlayerHistoryUseCase history,
                            @Value("${archivist.integrity.recent-matches:25}") int recentMatches,
                            @Value("${archivist.integrity.on-demand-fetch:6}") int onDemandFetch,
                            @Value("${archivist.events.max-attempts:3}") int maxAttempts) {
        this.client = client;
        this.repository = repository;
        this.history = history;
        this.recentMatches = recentMatches;
        this.onDemandFetch = onDemandFetch;
        this.maxAttempts = maxAttempts;
    }

    // ---------------------------------------------------------------------------------------------------- ingesta

    @Override
    public IngestReport ingestPending(int maxMatches) {
        int ok = 0, partial = 0, unavailable = 0, failed = 0, flagged = 0;
        int attempted = 0;
        int consecutiveErrors = 0;
        boolean stopped = false;
        for (UUID matchId : repository.findMatchesPendingEvents(maxMatches, maxAttempts)) {
            attempted++;
            try {
                String status = fetchAndSave(matchId);
                consecutiveErrors = 0;
                switch (status) {
                    case "OK" -> ok++;
                    case "PARTIAL" -> partial++;
                    default -> unavailable++;
                }
                if (status.startsWith("OK") || status.equals("PARTIAL")) {
                    if (!repository.findFlags(matchId, -1).isEmpty()) flagged++;
                }
            } catch (HaloApiTransientException e) {
                failed++;
                repository.saveFetchFailure(matchId, "ERROR", e.getMessage());
                log.warn("Eventos de {}: {}", matchId, e.getMessage());
                if (++consecutiveErrors >= 3) {
                    stopped = true;
                    log.warn("Eventos: 3 errores seguidos, se detiene la corrida hasta el próximo ciclo");
                    break;
                }
            } catch (HaloApiUnavailableException e) {
                stopped = true;
                log.warn("Eventos: la Halo API no responde, se detiene la corrida: {}", e.getMessage());
                break;
            } catch (RuntimeException e) {
                failed++;
                repository.saveFetchFailure(matchId, "ERROR", e.getClass().getSimpleName() + ": " + e.getMessage());
                log.warn("Eventos de {}: no se pudieron procesar: {}", matchId, e.getMessage());
            }
        }
        return new IngestReport(attempted, ok, partial, unavailable, failed, flagged, stopped);
    }

    /** Partidas más antiguas que esto no se vuelven a pedir: casi no aportan y gastan la cuota de la llave. */
    private static final int BACKFILL_DAYS = 365;

    @Override
    public int backfillItems(int maxMatches) {
        int saved = 0;
        for (UUID matchId : repository.findMatchesMissingItems(maxMatches, BACKFILL_DAYS)) {
            try {
                Optional<MatchEventsClientPort.FetchedEvents> fetched = client.fetchEvents(matchId);
                MatchEventsAnalysis analysis = fetched.map(f -> MatchEventsAnalyzer.analyze(matchId, f.root())).orElse(null);
                // Solo se reemplaza lo guardado por algo igual de completo; si la API ya perdió eventos, se deja como está.
                if (analysis != null && analysis.complete() && analysis.hasHeartbeats()) {
                    repository.saveAnalysis(analysis, "OK", fetched.get().bytes());
                    saved++;
                } else {
                    repository.skipItems(matchId);
                }
            } catch (HaloApiUnavailableException e) {
                log.warn("Unidades de partidas antiguas: la Halo API no responde, se sigue en el próximo ciclo: {}", e.getMessage());
                break;
            } catch (RuntimeException e) {
                repository.skipItems(matchId);
                log.warn("Unidades de {}: no se pudieron procesar: {}", matchId, e.getMessage());
            }
        }
        return saved;
    }

    /** Pide y guarda los eventos de una partida. Devuelve OK, PARTIAL o UNAVAILABLE. */
    String fetchAndSave(UUID matchId) {
        Optional<MatchEventsClientPort.FetchedEvents> fetched = client.fetchEvents(matchId);
        if (fetched.isEmpty()) {
            repository.saveFetchFailure(matchId, "UNAVAILABLE", "404");
            return "UNAVAILABLE";
        }
        MatchEventsAnalysis analysis = MatchEventsAnalyzer.analyze(matchId, fetched.get().root());
        if (analysis.eventCount() == 0) {
            repository.saveFetchFailure(matchId, "UNAVAILABLE", "sin eventos");
            return "UNAVAILABLE";
        }
        if (!analysis.hasHeartbeats()) {
            log.warn("Eventos de {}: {} eventos pero ningún latido de recursos legible. Tipos: {}",
                    matchId, analysis.eventCount(), analysis.eventCounts());
        }
        String status = analysis.complete() ? "OK" : "PARTIAL";
        repository.saveAnalysis(analysis, status, fetched.get().bytes());
        return status;
    }

    // ---------------------------------------------------------------------------------------------------- informe

    @Override
    public PlayerIntegrityReport playerReport(String gamertag, Integer leaderId) {
        // Sincroniza el historial (caché de 2 min): de ahí salen sus partidas y su índice en cada una.
        history.execute(gamertag, 0, recentMatches);
        List<PlayerMatchRef> refs = repository.findRecentMatchesOf(gamertag, recentMatches);

        // Pide en el momento los eventos de unas pocas partidas que aún no los tienen.
        int budget = onDemandFetch;
        List<PlayerMatchRef> refreshed = new ArrayList<>();
        boolean apiDown = false;
        for (PlayerMatchRef ref : refs) {
            String status = ref.eventsStatus();
            if ((status == null || "ERROR".equals(status)) && budget > 0 && !apiDown) {
                budget--;
                try {
                    status = fetchAndSave(ref.matchId());
                } catch (HaloApiUnavailableException e) {
                    apiDown = true;
                } catch (RuntimeException e) {
                    repository.saveFetchFailure(ref.matchId(), "ERROR", e.getMessage());
                    status = "ERROR";
                }
            }
            refreshed.add(new PlayerMatchRef(ref.matchId(), ref.playerIndex(), ref.leaderId(), ref.mapId(),
                    ref.startDate(), ref.outcome(), status));
        }

        Map<String, Double> recastP01 = cached("recast", () -> repository.fastestRecastP01(MIN_RECAST_SAMPLES));
        List<FlagView> flags = new ArrayList<>();
        List<MatchView> matches = new ArrayList<>();
        Map<Integer, Integer> leaderCount = new HashMap<>();
        Map<UUID, Map<Integer, MinuteSnapshot>> timelines = new LinkedHashMap<>();
        int analyzed = 0, pending = 0, unavailable = 0;

        for (PlayerMatchRef ref : refreshed) {
            String status = ref.eventsStatus();
            boolean hasEvents = "OK".equals(status) || "PARTIAL".equals(status);
            if (!hasEvents) {
                if ("UNAVAILABLE".equals(status)) unavailable++;
                else pending++;
                matches.add(new MatchView(ref.matchId(), ref.startDate(), ref.leaderId(), ref.mapId(), ref.outcome(),
                        status == null ? "PENDING" : status, 0));
                continue;
            }
            analyzed++;
            if (ref.leaderId() != null) leaderCount.merge(ref.leaderId(), 1, Integer::sum);

            List<IntegrityFlag> found = new ArrayList<>(repository.findFlags(ref.matchId(), ref.playerIndex()));
            found.addAll(recastFlags(ref, recastP01));
            Map<Integer, MinuteSnapshot> timeline = repository.findTimeline(ref.matchId(), ref.playerIndex());
            timelines.put(ref.matchId(), timeline);
            if (ref.leaderId() != null) found.addAll(outlierFlags(ref, timeline));

            int maxSeverity = found.stream().mapToInt(IntegrityFlag::severity).max().orElse(0);
            matches.add(new MatchView(ref.matchId(), ref.startDate(), ref.leaderId(), ref.mapId(), ref.outcome(),
                    status, maxSeverity));
            for (IntegrityFlag f : found) {
                flags.add(new FlagView(ref.matchId(), ref.startDate(), ref.leaderId(), ref.mapId(),
                        f.detector().name(), f.severity(), f.tMs(), f.observed(), f.threshold(), f.detail()));
            }
        }

        int flaggedMatches = (int) matches.stream().filter(m -> m.maxSeverity() > 0).count();
        long severeMatches = matches.stream().filter(m -> m.maxSeverity() >= 3).count();
        int score = score(flags, analyzed);
        String verdict = analyzed == 0 ? "NO_DATA"
                : severeMatches >= 2 || score >= 70 ? "SUSPICIOUS"
                : flaggedMatches > 0 ? "REVIEW" : "CLEAN";

        Integer curveLeader = leaderId != null ? leaderId : leaderCount.entrySet().stream()
                .max(Map.Entry.comparingByValue()).map(Map.Entry::getKey).orElse(null);
        List<MetricCurve> curves = curveLeader == null ? List.of() : curves(curveLeader, refreshed, timelines);

        flags.sort(Comparator.comparingInt(FlagView::severity).reversed()
                .thenComparing(FlagView::startDate, Comparator.nullsLast(Comparator.reverseOrder())));
        return new PlayerIntegrityReport(gamertag, verdict, score, analyzed, pending, unavailable, flaggedMatches,
                flags, matches, curveLeader, curves);
    }

    @Override
    public MatchSignals matchSignals(UUID matchId, int playerIndex, Integer leaderId) {
        String status = repository.eventsStatus(matchId).orElse(null);
        if (!"OK".equals(status) && !"PARTIAL".equals(status)) return MatchSignals.notEvaluated();
        PlayerMatchRef ref = new PlayerMatchRef(matchId, playerIndex, leaderId, null, null, null, status);
        List<IntegrityFlag> found = new ArrayList<>(repository.findFlags(matchId, playerIndex));
        found.addAll(recastFlags(ref, cached("recast", () -> repository.fastestRecastP01(MIN_RECAST_SAMPLES))));
        if (leaderId != null) found.addAll(outlierFlags(ref, repository.findTimeline(matchId, playerIndex)));
        found.sort(Comparator.comparingInt(IntegrityFlag::tMs));
        List<FlagView> views = found.stream()
                .map(f -> new FlagView(matchId, null, leaderId, null, f.detector().name(), f.severity(), f.tMs(),
                        f.observed(), f.threshold(), f.detail()))
                .toList();
        return new MatchSignals(true, views);
    }

    /**
     * 0 a 100. Cada partida con una señal grave suma mucho; las señales de "revisar" suman poco, y se normaliza por
     * la cantidad de partidas analizadas para que alguien con muchas partidas limpias no salga mal por una rareza.
     */
    static int score(List<FlagView> flags, int analyzed) {
        if (analyzed == 0) return 0;
        Set<UUID> severe = new HashSet<>();
        Set<UUID> review = new HashSet<>();
        for (FlagView f : flags) {
            if (f.severity() >= 3) severe.add(f.matchId());
            else review.add(f.matchId());
        }
        review.removeAll(severe);
        double raw = 45.0 * severe.size() + 12.0 * review.size();
        double perMatch = (severe.size() + 0.3 * review.size()) / analyzed;
        return (int) Math.min(100, Math.round(Math.min(raw, 100) * 0.6 + perMatch * 100 * 0.4));
    }

    private List<IntegrityFlag> recastFlags(PlayerMatchRef ref, Map<String, Double> p01) {
        if (p01.isEmpty()) return List.of();
        List<IntegrityFlag> out = new ArrayList<>();
        Map<String, Integer> lastCast = new HashMap<>();
        Set<String> already = new HashSet<>();
        for (PowerCast c : repository.findCasts(ref.matchId(), ref.playerIndex())) {
            // Un efecto interno lo dispara el juego, no el jugador: que se repita rápido no dice nada de él.
            if (PowerKeys.internal(PowerKeys.family(c.powerKey()))) continue;
            Integer previous = lastCast.put(c.powerKey(), c.tMs());
            Double fastest = p01.get(c.powerKey());
            if (previous == null || fastest == null || already.contains(c.powerKey())) continue;
            int gap = c.tMs() - previous;
            if (gap < fastest * 0.5) {
                already.add(c.powerKey());
                out.add(IntegrityFlag.of(ref.playerIndex(), Detector.RAPID_RECAST, c.tMs(), gap / 1000.0,
                        fastest / 1000.0, c.powerKey() + " relanzado en " + Math.round(gap / 100.0) / 10.0
                                + " s; el 99 % tarda al menos " + Math.round(fastest / 100.0) / 10.0 + " s"));
            }
        }
        return out;
    }

    private List<IntegrityFlag> outlierFlags(PlayerMatchRef ref, Map<Integer, MinuteSnapshot> timeline) {
        List<IntegrityFlag> out = new ArrayList<>();
        for (String metric : OUTLIER_METRICS) {
            Map<Integer, double[]> base = baseline(ref.leaderId(), metric);
            for (int minute = 1; minute <= OUTLIER_FIRST_MINUTES; minute++) {
                MinuteSnapshot s = timeline.get(minute);
                double[] b = base.get(minute);
                Double value = s == null ? null : metricValue(s, metric);
                if (value == null || b == null || b[3] < MIN_BASELINE_SAMPLES) continue;
                double spread = Math.max(b[2] - b[1], Math.max(1.0, b[1] * 0.05)) / 1.2816;
                double sigmas = (value - b[1]) / spread;
                if (sigmas > OUTLIER_SIGMAS) {
                    out.add(IntegrityFlag.of(ref.playerIndex(), Detector.RESOURCE_OUTLIER, minute * 60_000, value,
                            b[1] + OUTLIER_SIGMAS * spread, label(metric) + " al minuto " + minute + ": "
                                    + Math.round(value) + " (lo normal para su líder es " + Math.round(b[1])
                                    + ", el 90 % queda por debajo de " + Math.round(b[2]) + ")"));
                    break;
                }
            }
        }
        return out;
    }

    private List<MetricCurve> curves(int leaderId, List<PlayerMatchRef> refs,
                                     Map<UUID, Map<Integer, MinuteSnapshot>> timelines) {
        List<MetricCurve> out = new ArrayList<>();
        for (String metric : METRICS) {
            Map<Integer, double[]> base = baseline(leaderId, metric);
            List<Point> points = new ArrayList<>();
            for (int minute = 1; minute <= CURVE_MINUTES; minute++) {
                List<Double> values = new ArrayList<>();
                for (PlayerMatchRef ref : refs) {
                    if (!Integer.valueOf(leaderId).equals(ref.leaderId())) continue;
                    MinuteSnapshot s = timelines.getOrDefault(ref.matchId(), Map.of()).get(minute);
                    Double v = s == null ? null : metricValue(s, metric);
                    if (v != null) values.add(v);
                }
                double[] b = base.get(minute);
                points.add(new Point(minute, median(values),
                        b == null ? null : b[0], b == null ? null : b[1], b == null ? null : b[2],
                        b == null ? 0 : (long) b[3]));
            }
            out.add(new MetricCurve(metric, points));
        }
        return out;
    }

    private Map<Integer, double[]> baseline(int leaderId, String metric) {
        return cached("base|" + leaderId + "|" + metric,
                () -> repository.leaderBaseline(leaderId, metric, CURVE_MINUTES));
    }

    @Override
    public IntegrityOverview overview() {
        return cached("overview", repository::overview);
    }

    @SuppressWarnings("unchecked")
    private <T> T cached(String key, java.util.function.Supplier<T> loader) {
        return (T) cache.get(key, (java.util.function.Supplier<Object>) loader);
    }

    static Double metricValue(MinuteSnapshot s, String metric) {
        Function<MinuteSnapshot, Integer> f = switch (metric) {
            case "total_supply" -> MinuteSnapshot::totalSupply;
            case "total_energy" -> MinuteSnapshot::totalEnergy;
            case "supply" -> MinuteSnapshot::supply;
            case "energy" -> MinuteSnapshot::energy;
            case "population" -> MinuteSnapshot::population;
            case "command_xp" -> MinuteSnapshot::commandXp;
            case "units_trained" -> MinuteSnapshot::unitsTrained;
            default -> x -> null;
        };
        Integer v = f.apply(s);
        return v == null ? null : v.doubleValue();
    }

    private static String label(String metric) {
        return switch (metric) {
            case "total_supply" -> "Suministros ganados";
            case "total_energy" -> "Energía ganada";
            case "command_xp" -> "Experiencia de mando";
            default -> metric;
        };
    }

    static Double median(List<Double> values) {
        if (values.isEmpty()) return null;
        List<Double> sorted = values.stream().sorted().toList();
        int n = sorted.size();
        return n % 2 == 1 ? sorted.get(n / 2) : (sorted.get(n / 2 - 1) + sorted.get(n / 2)) / 2;
    }
}
