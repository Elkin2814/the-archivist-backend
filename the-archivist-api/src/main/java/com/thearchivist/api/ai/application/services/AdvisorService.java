package com.thearchivist.api.ai.application.services;

import com.thearchivist.api.ai.domain.models.Advice;
import com.thearchivist.api.ai.domain.models.Advice.*;
import com.thearchivist.api.ai.domain.models.AiModel;
import com.thearchivist.api.ai.domain.ports.in.AdvisorUseCase;
import com.thearchivist.api.ai.domain.ports.in.AiModelUseCase;
import com.thearchivist.api.ai.domain.ports.out.TrainingDataPort;
import com.thearchivist.api.ai.domain.ports.out.WriterPort;
import com.thearchivist.api.ai.domain.services.Advisor;
import com.thearchivist.api.ai.domain.services.ModelTrainer;
import com.thearchivist.api.ai.domain.services.QuestionParser;
import com.thearchivist.api.config.TtlCache;
import com.thearchivist.api.leader.domain.enums.Language;
import com.thearchivist.api.leader.domain.models.LeaderCatalog;
import com.thearchivist.api.metadata.domain.models.ObjectKind;
import com.thearchivist.api.metadata.domain.ports.in.GetObjectNamesUseCase;
import org.springframework.stereotype.Service;
import tools.jackson.databind.json.JsonMapper;

import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/** Une la pregunta, el contexto de la pantalla y el modelo en uso. No guarda las preguntas de nadie. */
@Service
public class AdvisorService implements AdvisorUseCase {

    private static final int DEFAULT_SIZE = 3;
    private static final int DEFAULT_MINUTE = 8;

    private final AiModelUseCase models;
    private final TrainingDataPort data;
    private final WriterPort writer;
    private final JsonMapper json;
    private final GetObjectNamesUseCase names;
    /** Explicar una partida cuesta leerla de la base: las que se están mirando quedan un rato en memoria. */
    private final TtlCache<UUID, Optional<Story>> stories = new TtlCache<>(Duration.ofMinutes(15), 500);

    public AdvisorService(AiModelUseCase models, TrainingDataPort data, WriterPort writer, JsonMapper json,
                          GetObjectNamesUseCase names) {
        this.models = models;
        this.data = data;
        this.writer = writer;
        this.json = json;
        this.names = names;
    }

    private Optional<Advisor> advisor() {
        return models.current().map(Advisor::new);
    }

    @Override
    public ModelCard card() {
        AiModel m = models.current().orElse(null);
        if (m == null) return new ModelCard(false, null, 0, 0, null, null, Map.of(), null, false, writer.enabled());
        boolean units = m.plans().values().stream().anyMatch(p -> !p.units().isEmpty());
        return new ModelCard(true, m.trainedAt(), m.data().matches(), m.data().playerMinutes(), m.data().from(), m.data().to(),
                m.data().bySegment(), m.evaluation(), units, writer.enabled());
    }

    @Override
    public Optional<Plan> plan(int gameMode, int teamSize, Integer me, List<Integer> allies, List<Integer> enemies, String mapId, int skill) {
        // En un equipo puede haber dos jugadores con el mismo líder: `allies` son los demás, sin contarme a mí.
        List<Integer> mine = new ArrayList<>(Advisor.clean(allies));
        if (me != null) mine.add(0, me);
        List<Integer> theirs = Advisor.clean(enemies);
        if (mine.size() > teamSize || theirs.size() > teamSize) {
            throw new IllegalArgumentException("Hay más líderes que jugadores en un equipo de " + teamSize);
        }
        return advisor().map(a -> named(a.plan(gameMode, teamSize, me, mine, theirs, mapId, skill)));
    }

    /** El modelo guarda identificadores; el nombre y la imagen de cada unidad salen de la Metadata. */
    private Plan named(Plan plan) {
        if (plan == null || plan.units().isEmpty()) return plan;
        List<String> keys = plan.units().stream().map(UnitNote::key).toList();
        Map<String, String> byKey = names.names(ObjectKind.GAME_OBJECT, keys);
        Map<String, String> images = names.images(ObjectKind.GAME_OBJECT, keys);
        return plan.withUnits(plan.units().stream().map(u -> {
            String key = u.key().toLowerCase(Locale.ROOT);
            return new UnitNote(u.key(), byKey.get(key), images.get(key), u.usage(), u.minute(), u.effect(), u.margin(), u.games());
        }).toList());
    }

    @Override
    public Optional<Situation> situation(int teamSize, int minute, int economy, int army, int tech, boolean allyLeft, boolean enemyLeft) {
        if (teamSize == 1 && (allyLeft || enemyLeft)) throw new IllegalArgumentException("En 1v1 no hay aliados que se vayan");
        return advisor().map(a -> a.situation(teamSize, minute, economy, army, tech, allyLeft, enemyLeft));
    }

    @Override
    public List<LeaderNote> ranking(int gameMode, int teamSize) {
        return advisor().map(a -> a.ranking(gameMode, teamSize)).orElse(List.of());
    }

    @Override
    public Optional<Meta> meta(int gameMode, int teamSize) {
        return advisor().map(a -> a.meta(gameMode, teamSize));
    }

    @Override
    public Optional<Story> story(UUID matchId) {
        if (models.current().isEmpty()) return Optional.empty();
        return stories.get(matchId, () -> data.find(matchId)
                .flatMap(m -> advisor().map(a -> a.story(matchId, m))));
    }

    @Override
    public Optional<Answer> ask(String question, String language, Context context) {
        Advisor advisor = advisor().orElse(null);
        if (advisor == null) return Optional.empty();
        Understood u = complete(QuestionParser.parse(question), context);
        Answer answer = answer(u, advisor);
        if (u.intent() == Intent.UNKNOWN || !writer.enabled()) return Optional.of(answer);
        String text = writer.write(question, language, evidence(answer, "en".equals(language))).orElse(null);
        return Optional.of(new Answer(u, answer.situation(), answer.opponent(), answer.plan(), answer.ranking(), answer.techWindows(), text));
    }

    /** Lo dicho en la pregunta manda; lo que falta sale de la pantalla y, si tampoco está, de un valor común. */
    private static Understood complete(Understood u, Context c) {
        boolean leaver = u.allyLeft() || u.enemyLeft();
        Integer size = u.teamSize() != null ? u.teamSize() : c.teamSize();
        int named = Math.max(u.enemies().size(), u.allies().size() + 1);
        if (size == null || size < named) size = Math.max(size == null ? DEFAULT_SIZE : size, Math.min(3, named));
        if (leaver && size == 1) size = u.allies().size() >= 2 ? 3 : 2;
        Integer minute = u.minute() != null ? u.minute() : c.minute() != null ? c.minute() : DEFAULT_MINUTE;
        Integer me = u.me() != null ? u.me() : c.me();
        List<Integer> allies = !u.allies().isEmpty() ? u.allies() : Advisor.clean(c.allies());
        List<Integer> enemies = !u.enemies().isEmpty() ? u.enemies() : Advisor.clean(c.enemies());
        return new Understood(u.intent(), size, minute, me, limit(allies, size), limit(enemies, size), u.allyLeft(), u.enemyLeft(),
                u.economy(), u.army(), u.tech());
    }

    private Answer answer(Understood u, Advisor a) {
        int size = u.teamSize();
        Situation situation = null;
        OpponentBrief opponent = null;
        Plan plan = null;
        List<LeaderNote> ranking = null;
        List<TechWindow> windows = null;
        switch (u.intent()) {
            case ALLY_LEFT, ENEMY_LEFT, BEHIND, AHEAD, SITUATION, ECONOMY, ARMY -> {
                situation = a.situation(size, u.minute(), u.economy(), u.army(), u.tech(), u.allyLeft(), u.enemyLeft());
                if (u.intent() == Intent.BEHIND && !u.enemies().isEmpty()) opponent = a.opponent(u.enemies().get(0), size);
                if (u.me() != null) plan = solo(a, u, size);
            }
            case COUNTER -> {
                if (!u.enemies().isEmpty()) opponent = a.opponent(u.enemies().get(0), size);
                ranking = a.ranking(ModelTrainer.WAR, size);
            }
            case TECH -> {
                windows = a.techWindows(size);
                if (u.me() != null) plan = solo(a, u, size);
            }
            case OPENING, POWERS -> {
                if (u.me() != null) plan = solo(a, u, size);
                else ranking = a.ranking(ModelTrainer.WAR, size);
            }
            case PICK -> ranking = a.ranking(ModelTrainer.WAR, size);
            default -> { }
        }
        return new Answer(u, situation, opponent, plan, ranking, windows, null);
    }

    private Plan solo(Advisor a, Understood u, int size) {
        return named(a.plan(ModelTrainer.WAR, size, u.me(), List.of(u.me()), List.of(), null, 0));
    }

    /** Los datos para el redactor, con los nombres de los líderes en vez de sus números. */
    private String evidence(Answer a, boolean english) {
        Map<String, Object> out = new LinkedHashMap<>();
        Map<Integer, String> names = new LinkedHashMap<>();
        Language language = english ? Language.EN : Language.ES;
        for (LeaderCatalog l : LeaderCatalog.values()) if (l.getApiId() != null) names.put(l.getApiId(), l.alias(language));
        out.put("leaderNames", names);
        out.put("understood", a.understood());
        out.put("situation", a.situation());
        out.put("opponent", a.opponent());
        if (a.plan() != null) {
            out.put("styles", a.plan().styles());
            out.put("goalsByMinute", a.plan().goals());
            out.put("insight", a.plan().insight());
            out.put("powers", a.plan().powers());
        }
        if (a.ranking() != null) out.put("leadersAtEqualSkill", a.ranking().stream().limit(5).toList());
        out.put("techWindows", a.techWindows());
        return json.writeValueAsString(out);
    }

    private static List<Integer> limit(List<Integer> list, int max) {
        return list.size() <= max ? list : list.subList(0, max);
    }
}
