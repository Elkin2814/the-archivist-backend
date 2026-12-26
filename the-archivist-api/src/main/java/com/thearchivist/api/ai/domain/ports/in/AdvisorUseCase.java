package com.thearchivist.api.ai.domain.ports.in;

import com.thearchivist.api.ai.domain.models.Advice;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Consejos de la IA. Vacío significa "todavía no hay modelo" o "no hay datos para eso". */
public interface AdvisorUseCase {

    /** Lo que ya se eligió en pantalla; cualquier campo puede venir vacío. */
    record Context(Integer teamSize, Integer minute, Integer me, List<Integer> allies, List<Integer> enemies) {}

    Advice.ModelCard card();

    Optional<Advice.Plan> plan(int gameMode, int teamSize, Integer me, List<Integer> allies, List<Integer> enemies, String mapId,
                               int skill);

    Optional<Advice.Situation> situation(int teamSize, int minute, int economy, int army, int tech, boolean allyLeft, boolean enemyLeft);

    List<Advice.LeaderNote> ranking(int gameMode, int teamSize);

    /** El meta sin el sesgo de quién juega cada líder. Vacío si no hay modelo o datos para ese modo y tamaño. */
    Optional<Advice.Meta> meta(int gameMode, int teamSize);

    Optional<Advice.Answer> ask(String question, String language, Context context);

    Optional<Advice.Story> story(UUID matchId);
}
