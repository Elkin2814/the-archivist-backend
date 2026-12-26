package com.thearchivist.api.ai.domain.models;

import com.thearchivist.api.ai.domain.models.AiModel.Goal;
import com.thearchivist.api.ai.domain.models.AiModel.LeverKey;
import com.thearchivist.api.ai.domain.models.AiModel.Power;
import com.thearchivist.api.ai.domain.models.AiModel.StyleKey;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** Lo que responde la IA. Son códigos y números: la web pone las palabras en el idioma de cada quien. */
public final class Advice {

    private Advice() {}

    /** Probabilidad de ganar en % con su margen; {@code games} es cuántas partidas la respaldan. */
    public record Chance(double value, double low, double high, int games) {}

    public enum Side { ALLY, ENEMY }

    // ---------------------------------------------------------------------------------------- plan de partida

    public record Plan(String segment, Chance chance, List<LeaderNote> leaders, List<PairNote> pairs, List<MapNote> maps,
                       List<Swap> swaps, Integer me, List<StyleNote> styles, List<Goal> goals, Double tech2Minute,
                       Double tech3Minute, Insight insight, List<Power> powers, List<UnitNote> units,
                       List<PhaseAdvice> phases, int games) {

        public Plan withUnits(List<UnitNote> named) {
            return new Plan(segment, chance, leaders, pairs, maps, swaps, me, styles, goals, tech2Minute, tech3Minute, insight, powers,
                    named, phases, games);
        }
    }

    public record LeaderNote(int leaderId, Side side, double effect, double margin, double rawWinRate, int games) {}

    public enum PairKind { ALLIES, ENEMIES, RIVALS }

    /** Efecto ya puesto a favor (+) o en contra (−) de mi equipo. */
    public record PairNote(PairKind kind, int a, int b, double effect, int games) {}

    public record MapNote(int leaderId, Side side, double effect, int games) {}

    /** Una unidad o un edificio que ese líder suele comprar, con su nombre oficial (inglés) y su imagen si se conocen. */
    public record UnitNote(String key, String name, String imageUrl, double usage, double minute, double effect, double margin, int games) {}

    /** Cambiar mi líder por este movería la probabilidad {@code delta} puntos. */
    public record Swap(int leaderId, double delta) {}

    public record StyleNote(StyleKey key, double effect, double margin, int games, double unitsAt3, double unitsAt6,
                            double techMinute, double powersAt6) {}

    /**
     * Lo que más separa a ganadores de perdedores con ese líder: conservar el ejército (producen lo mismo, pierden menos),
     * producir más o tener más economía.
     */
    public record Insight(InsightKey key, int minute, int winners, int losers) {}

    public enum InsightKey { KEEP_ARMY, PRODUCE_MORE, MORE_ECONOMY }

    public record PhaseAdvice(String phase, List<LeverNote> levers) {}

    /** @param clear true si el efecto supera su margen de error */
    public record LeverNote(LeverKey key, double effect, double margin, boolean clear, int games) {}

    // ------------------------------------------------------------------------------------- meta a igualdad de nivel

    /** @param duels solo en 1v1: qué apertura le gana a cuál */
    public record Meta(List<LeaderNote> leaders, List<PairNote> duos, List<PairNote> rivals, List<MapLine> maps,
                       List<StyleLine> styles, List<AiModel.StyleDuel> duels, int games) {}

    public record MapLine(int leaderId, String mapId, double effect, int games) {}

    /** @param share % de jugadores que abren así */
    public record StyleLine(StyleKey key, double share, Double effect) {}

    // ---------------------------------------------------------------------------------------- qué hago si...

    public record Situation(int teamSize, int minute, int level, Chance chance, Double chanceBefore, boolean allyLeft,
                            boolean enemyLeft, List<LeverNote> levers, List<LeverNote> unclear) {}

    public enum Intent { ALLY_LEFT, ENEMY_LEFT, BEHIND, AHEAD, COUNTER, OPENING, TECH, ECONOMY, ARMY, POWERS, PICK, SITUATION, UNKNOWN }

    /** Lo que se entendió de la pregunta: la web lo muestra para que la persona pueda corregirlo. */
    public record Understood(Intent intent, Integer teamSize, Integer minute, Integer me, List<Integer> allies,
                             List<Integer> enemies, boolean allyLeft, boolean enemyLeft, int economy, int army, int tech) {}

    /** Respuesta a una pregunta. Solo vienen las partes que aplican; las demás son nulas. */
    public record Answer(Understood understood, Situation situation, OpponentBrief opponent, Plan plan,
                         List<LeaderNote> ranking, List<TechWindow> techWindows, String text) {}

    /** Qué esperar de un líder rival y quién rinde mejor contra él. */
    public record OpponentBrief(int leaderId, double effect, double margin, List<StyleNote> styles, List<Power> earlyPowers,
                                List<Goal> goals, Double tech2Minute, List<PairNote> counters) {}

    public record TechWindow(String phase, int level, LeverNote lever) {}

    // ------------------------------------------------------------------------------------- análisis de partida

    /**
     * @param start       probabilidad del equipo {@code teamId} antes de empezar, según nivel y líderes
     * @param curve       probabilidad de ese equipo al final de cada minuto
     * @param decided     minuto desde el que el ganador ya no bajó de 75 %; nulo si se decidió al final
     */
    public record Story(UUID matchId, int teamId, boolean won, double start, List<Double> curve, List<Turn> turns,
                        Integer decided, boolean upset, List<PlayerReport> players) {}

    /** Un vuelco: entre dos minutos la probabilidad cambió mucho, y qué variables lo explican. */
    public record Turn(int fromMinute, int toMinute, double from, double to, List<StateFeature> reasons) {}

    public record PlayerReport(int playerIndex, int leaderId, List<Check> checks) {}

    /** Comparación con la mediana de quienes ganan partidas parejas con ese líder. {@code grade}: −1 por debajo, 0 en línea, 1 por encima. */
    public record Check(int minute, int earned, int earnedGoal, int population, int populationGoal, int units, int unitsGoal,
                        int economyGrade, int armyGrade) {}

    // ------------------------------------------------------------------------------------------- ficha técnica

    /** @param units ya aprendió de unidades; @param writer hay un modelo de lenguaje que redacta las respuestas */
    public record ModelCard(boolean ready, Instant trainedAt, int matches, int playerMinutes, LocalDate from, LocalDate to,
                            java.util.Map<String, Integer> bySegment, AiModel.Evaluation evaluation, boolean units, boolean writer) {}
}
