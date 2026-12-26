package com.thearchivist.api.ai.domain.models;

import com.thearchivist.api.ai.domain.ml.Metrics;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/**
 * Todo lo que la IA aprendió, en un solo documento que se guarda como JSON. No contiene partidas ni jugadores: solo
 * pesos, promedios y efectos medidos.
 * <p>
 * Las claves de segmento son {@code WAR-1}, {@code WAR-2}, {@code WAR-3}, {@code BLITZ-1} y {@code BLITZ-2} (modo y tamaño
 * de equipo). Los efectos vienen en puntos porcentuales de probabilidad de ganar, partiendo de una partida pareja.
 */
public record AiModel(int schema, Instant trainedAt, DataInfo data, Evaluation evaluation,
                      Map<String, StateModel> state, Map<String, DraftModel> draft, StyleModel styles,
                      List<Lever> levers, List<LeaverCell> leavers, List<Lever> afterLeaver,
                      Map<String, LeaderPlan> plans) {

    /** Sube cuando cambia la forma de este documento: un modelo guardado con otra versión no se carga. */
    public static final int SCHEMA = 1;

    public record DataInfo(int matches, int playerMinutes, LocalDate from, LocalDate to, Map<String, Integer> bySegment) {}

    /**
     * Examen con partidas más recientes que las usadas para aprender.
     *
     * @param testFrom   desde qué día son las partidas del examen
     * @param byMinute   aciertos del modelo minuto a minuto (en qué minuto, y qué tan bien)
     * @param leadersOnly predecir solo con los líderes elegidos (para saber cuánto pesa la composición)
     * @param skillOnly  predecir solo con el nivel (MMR) de los jugadores
     * @param draft      nivel más líderes
     */
    public record Evaluation(LocalDate testFrom, int testMatches, Metrics.Report state, Map<Integer, Metrics.Report> byMinute,
                             Metrics.Report leadersOnly, Metrics.Report skillOnly, Metrics.Report draft) {}

    /**
     * Probabilidad de ganar según el estado de la partida en un minuto.
     *
     * @param coefficients por minuto (posición 0 = minuto 1), un peso por variable de {@link StateFeature}
     * @param spread       por minuto, desviación típica de cada variable: qué es una ventaja "normal" en ese momento
     */
    public record StateModel(List<double[]> coefficients, List<double[]> spread, int matches) {}

    /** Efecto de cada líder a igualdad de nivel, más las parejas y mapas con un efecto que se distingue del ruido. */
    public record DraftModel(int matches, double[] skill, List<LeaderEffect> leaders, List<PairEffect> allies,
                             List<PairEffect> rivals, List<MapEffect> maps) {}

    /** @param margin margen de error (95 %) en puntos; @param rawWinRate win rate sin corregir por nivel */
    public record LeaderEffect(int leaderId, double effect, double margin, double rawWinRate, int games) {}

    /** Efecto extra de que {@code a} y {@code b} vayan juntos, o de que {@code a} enfrente a {@code b}. */
    public record PairEffect(int a, int b, double effect, int games) {}

    public record MapEffect(int leaderId, String mapId, double effect, int games) {}

    /** Estilos de apertura (primeros 6 minutos), medidos contra lo normal de cada líder. */
    public record StyleModel(List<Style> styles, List<StyleDuel> duels) {}

    /**
     * @param bySize  efecto general del estilo en 1v1, 2v2 y 3v3
     * @param leaders por líder y tamaño ("7-3"): efecto, partidas y cifras típicas
     */
    public record Style(StyleKey key, double[] center, double share, Map<Integer, Double> bySize, Map<String, StyleStat> leaders) {}

    public enum StyleKey { PRESSURE, BALANCED, TECH, SLOW }

    public record StyleStat(double effect, double margin, int games, double unitsAt3, double unitsAt6, double techMinute,
                            double powersAt6) {}

    /** 1v1: ventaja de abrir con {@code mine} cuando el rival abre con {@code theirs}. */
    public record StyleDuel(StyleKey mine, StyleKey theirs, double effect, double margin, int games) {}

    /**
     * Una decisión y cuánto cambia la probabilidad de ganar frente a no tomarla, comparando equipos que estaban en la
     * misma situación.
     *
     * @param phase     minuto inicial y final de la fase, p. ej. "5-7"
     * @param situation 0 muy atrás, 1 atrás, 2 parejo, 3 adelante, 4 muy adelante
     */
    public record Lever(LeverKey key, int teamSize, String phase, int situation, double effect, double margin, int games) {}

    public enum LeverKey { INCOME, SPEND, TECH_UP, INVEST, POWERS }

    /** Qué pasó cuando un aliado abandonó, según cómo iba el equipo un minuto antes. */
    public record LeaverCell(int teamSize, int situation, int games, int wins) {}

    /** Referencias de un líder en un tamaño de equipo: metas por minuto y poderes. */
    public record LeaderPlan(int leaderId, int teamSize, int games, List<Goal> goals, Double tech2Minute, Double tech3Minute,
                             List<Power> powers, List<UnitUse> units) {}

    /** Mediana de quienes ganaron (y de quienes perdieron) partidas parejas en ese minuto. */
    public record Goal(int minute, int earned, int population, int units, int losersEarned, int losersPopulation,
                       int losersUnits) {}

    /** @param minute minuto típico del primer uso; @param effect cambio en la probabilidad al usarlo por primera vez */
    public record Power(String key, double usage, double minute, double effect, double margin, int games) {}

    public record UnitUse(String key, double usage, double minute, double effect, double margin, int games) {}
}
