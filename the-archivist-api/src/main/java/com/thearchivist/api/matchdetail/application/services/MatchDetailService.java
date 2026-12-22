package com.thearchivist.api.matchdetail.application.services;

import com.thearchivist.api.config.TtlCache;
import com.thearchivist.api.integrity.domain.ports.in.IntegrityUseCase;
import com.thearchivist.api.integrity.domain.ports.out.MatchEventsClientPort;
import com.thearchivist.api.matchdetail.domain.models.EventKind;
import com.thearchivist.api.matchdetail.domain.models.MatchDetail;
import com.thearchivist.api.matchdetail.domain.ports.in.GetMatchDetailUseCase;
import com.thearchivist.api.matchdetail.domain.services.MatchTimelineAnalyzer;
import com.thearchivist.api.matchdetail.domain.services.MatchTimelineAnalyzer.Analysis;
import com.thearchivist.api.matchdetail.domain.services.ObjectNameFormatter;
import com.thearchivist.api.metadata.domain.models.ObjectKind;
import com.thearchivist.api.metadata.domain.ports.in.GetObjectNamesUseCase;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Detalle de una partida. Los eventos se piden a la Halo API (la partida ya terminó, no cambian) y el análisis se
 * guarda en memoria un rato: abrir el mismo detalle de nuevo, o desde otra pestaña, no vuelve a pedir nada.
 * No se escribe nada en la base de datos.
 */
@Service
public class MatchDetailService implements GetMatchDetailUseCase {

    private final MatchEventsClientPort eventsClient;
    private final GetObjectNamesUseCase objectNames;
    private final IntegrityUseCase integrity;
    private final TtlCache<UUID, Optional<Analysis>> cache = new TtlCache<>(Duration.ofMinutes(30), 40);

    public MatchDetailService(MatchEventsClientPort eventsClient, GetObjectNamesUseCase objectNames,
                              IntegrityUseCase integrity) {
        this.eventsClient = eventsClient;
        this.objectNames = objectNames;
        this.integrity = integrity;
    }

    @Override
    public MatchDetail detail(UUID matchId, String gamertag) {
        Optional<Analysis> analysis = cache.get(matchId, () -> eventsClient.fetchEvents(matchId)
                .map(fetched -> MatchTimelineAnalyzer.analyze(matchId, fetched.root())));
        if (analysis.isEmpty()) return MatchDetail.unavailable(matchId.toString());
        return withSignals(withNames(personalize(analysis.get(), gamertag)), matchId);
    }

    /**
     * Señales de "Juego limpio" solo de quien pide el detalle (si aparece en la partida). Si el cálculo falla, el
     * detalle sigue sirviendo sin ellas: son un añadido, no la razón de la consulta.
     */
    private MatchDetail withSignals(MatchDetail detail, UUID matchId) {
        MatchDetail.Player you = detail.players().stream().filter(MatchDetail.Player::you).findFirst().orElse(null);
        if (you == null) return detail;
        try {
            IntegrityUseCase.MatchSignals found = integrity.matchSignals(matchId, you.index(), you.leaderId());
            List<MatchDetail.Signal> items = found.flags().stream()
                    .map(f -> new MatchDetail.Signal(f.detector(), f.severity(), f.tMs(), f.observed(), f.threshold(),
                            f.detail()))
                    .toList();
            return detail.withSignals(new MatchDetail.Signals(you.index(), found.evaluated(), items));
        } catch (RuntimeException e) {
            return detail.withSignals(new MatchDetail.Signals(you.index(), false, List.of()));
        }
    }

    /** Marca cuál de los participantes es quien mira la partida (por gamertag) y cuál es su equipo. */
    static MatchDetail personalize(Analysis analysis, String gamertag) {
        MatchDetail detail = analysis.detail();
        Integer yourIndex = null;
        if (gamertag != null && !gamertag.isBlank()) {
            String wanted = gamertag.trim().toLowerCase(Locale.ROOT);
            for (Map.Entry<Integer, String> en : analysis.gamertags().entrySet()) {
                if (en.getValue().trim().toLowerCase(Locale.ROOT).equals(wanted)) {
                    yourIndex = en.getKey();
                    break;
                }
            }
        }
        if (yourIndex == null) return detail;
        final int you = yourIndex;
        List<MatchDetail.Player> players = detail.players().stream().map(p -> p.withYou(p.index() == you)).toList();
        int yourTeam = players.stream().filter(MatchDetail.Player::you).mapToInt(MatchDetail.Player::teamId).findFirst().orElse(-1);
        List<MatchDetail.Team> teams = detail.teams().stream().map(t -> t.withYours(t.teamId() == yourTeam)).toList();
        return detail.withPlayersAndTeams(players, teams);
    }

    /** Nombre legible de cada identificador: el de la Metadata si existe, y si no uno derivado del id. */
    private MatchDetail withNames(MatchDetail detail) {
        Set<String> powers = new HashSet<>();
        Set<String> techs = new HashSet<>();
        Set<String> objects = new HashSet<>();
        for (MatchDetail.Event e : detail.events()) {
            if (e.id() == null) continue;
            switch (e.kind()) {
                case EventKind.POWER_CAST, EventKind.POWER_UNLOCKED -> powers.add(e.id());
                case EventKind.TECH_RESEARCHED -> techs.add(e.id());
                default -> objects.add(e.id());
            }
        }
        Map<String, String> known = new HashMap<>();
        known.putAll(prefixed(ObjectKind.LEADER_POWER, objectNames.names(ObjectKind.LEADER_POWER, powers)));
        known.putAll(prefixed(ObjectKind.TECH, objectNames.names(ObjectKind.TECH, techs)));
        known.putAll(prefixed(ObjectKind.GAME_OBJECT, objectNames.names(ObjectKind.GAME_OBJECT, objects)));

        Map<String, String> names = new HashMap<>();
        addNames(names, known, ObjectKind.LEADER_POWER, powers);
        addNames(names, known, ObjectKind.TECH, techs);
        addNames(names, known, ObjectKind.GAME_OBJECT, objects);

        Map<String, String> pictures = new HashMap<>();
        addImages(pictures, ObjectKind.LEADER_POWER, powers);
        addImages(pictures, ObjectKind.TECH, techs);
        addImages(pictures, ObjectKind.GAME_OBJECT, objects);
        return detail.withNames(names).withImages(pictures);
    }

    /** Imagen de cada identificador que tenga una; la clave de salida es el id tal como viene en los eventos. */
    private void addImages(Map<String, String> out, ObjectKind kind, Set<String> ids) {
        if (ids.isEmpty()) return;
        Map<String, String> byKey = objectNames.images(kind, ids);
        for (String id : ids) {
            String url = byKey.get(id.toLowerCase(Locale.ROOT));
            if (url != null && !url.isBlank()) out.put(id, url);
        }
    }

    private static Map<String, String> prefixed(ObjectKind kind, Map<String, String> byKey) {
        Map<String, String> out = new HashMap<>();
        byKey.forEach((key, name) -> out.put(kind + "|" + key, name));
        return out;
    }

    private static void addNames(Map<String, String> out, Map<String, String> known, ObjectKind kind, Set<String> ids) {
        for (String id : ids) {
            String name = known.get(kind + "|" + id.toLowerCase(Locale.ROOT));
            out.put(id, name != null && !name.isBlank() ? name : ObjectNameFormatter.humanize(id));
        }
    }
}
