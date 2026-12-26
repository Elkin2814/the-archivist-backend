package com.thearchivist.api.meta.infrastructure.controllers;

import com.thearchivist.api.meta.domain.ports.in.MetaStatsUseCase;
import com.thearchivist.api.stats.domain.models.StatsFilter;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.UUID;

/**
 * Meta general sobre la base permanente (sin gamertags): inicio, mapas, modos, poderes y sinergias. Mismos filtros
 * opcionales que {@code /stats/leaders}. Los líderes se devuelven por id; el front pone nombre e imagen.
 */
@RestController
@RequestMapping("/stats")
public class MetaStatsController {

    private final MetaStatsUseCase meta;

    public MetaStatsController(MetaStatsUseCase meta) {
        this.meta = meta;
    }

    /** Totales de la base y partidas por día de los últimos 30 días. */
    @GetMapping("/overview")
    public MetaStatsUseCase.Overview overview() {
        return meta.overview();
    }

    /** Cada mapa: partidas, duración, UNSC contra Desterrados y mejores líderes. */
    @GetMapping("/maps")
    public MetaStatsUseCase.MapsReport maps(
            @RequestParam(required = false) UUID playlistId,
            @RequestParam(required = false) @Min(0) @Max(7) Integer minDesignation,
            @RequestParam(required = false) @Min(0) @Max(7) Integer maxDesignation,
            @RequestParam(required = false) @Min(1) @Max(3) Integer teamSize,
            @RequestParam(required = false) @Min(0) Integer gameMode,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(defaultValue = "" + StatsFilter.DEFAULT_MIN_SECONDS) @Min(0) int minSeconds,
            @RequestParam(defaultValue = "30") @Min(1) @Max(1000) long minMatches) {
        return meta.maps(filter(playlistId, minDesignation, maxDesignation, teamSize, gameMode, from, minSeconds),
                minMatches);
    }

    /** Modos de juego, tamaños de equipo y colas, más la distribución de duración de las partidas. */
    @GetMapping("/modes")
    public MetaStatsUseCase.ModesReport modes(
            @RequestParam(required = false) UUID playlistId,
            @RequestParam(required = false) @Min(0) @Max(7) Integer minDesignation,
            @RequestParam(required = false) @Min(0) @Max(7) Integer maxDesignation,
            @RequestParam(required = false) @Min(1) @Max(3) Integer teamSize,
            @RequestParam(required = false) @Min(0) Integer gameMode,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(defaultValue = "" + StatsFilter.DEFAULT_MIN_SECONDS) @Min(0) int minSeconds,
            @RequestParam(defaultValue = "30") @Min(1) @Max(1000) long minMatches) {
        return meta.modes(filter(playlistId, minDesignation, maxDesignation, teamSize, gameMode, from, minSeconds),
                minMatches);
    }

    /** Uso de cada poder de líder y win rate de las partidas en que se lanzó. {@code leaderId} limita a un líder. */
    @GetMapping("/powers")
    public MetaStatsUseCase.PowersReport powers(
            @RequestParam(required = false) Integer leaderId,
            @RequestParam(required = false) UUID playlistId,
            @RequestParam(required = false) @Min(0) @Max(7) Integer minDesignation,
            @RequestParam(required = false) @Min(0) @Max(7) Integer maxDesignation,
            @RequestParam(required = false) @Min(1) @Max(3) Integer teamSize,
            @RequestParam(required = false) @Min(0) Integer gameMode,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(defaultValue = "" + StatsFilter.DEFAULT_MIN_SECONDS) @Min(0) int minSeconds,
            @RequestParam(defaultValue = "30") @Min(1) @Max(1000) long minMatches) {
        return meta.powers(filter(playlistId, minDesignation, maxDesignation, teamSize, gameMode, from, minSeconds),
                leaderId, minMatches);
    }

    /** Parejas y tríos de líderes del mismo equipo, y la mejor pareja de cada mapa. */
    @GetMapping("/synergy")
    public MetaStatsUseCase.SynergyReport synergy(
            @RequestParam(required = false) UUID playlistId,
            @RequestParam(required = false) @Min(0) @Max(7) Integer minDesignation,
            @RequestParam(required = false) @Min(0) @Max(7) Integer maxDesignation,
            @RequestParam(required = false) @Min(2) @Max(3) Integer teamSize,
            @RequestParam(required = false) @Min(0) Integer gameMode,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(defaultValue = "" + StatsFilter.DEFAULT_MIN_SECONDS) @Min(0) int minSeconds,
            @RequestParam(defaultValue = "30") @Min(1) @Max(1000) long minMatches) {
        return meta.synergy(filter(playlistId, minDesignation, maxDesignation, teamSize, gameMode, from, minSeconds),
                minMatches);
    }

    static StatsFilter filter(UUID playlistId, Integer minDesignation, Integer maxDesignation, Integer teamSize,
                              Integer gameMode, LocalDate from, int minSeconds) {
        if (minDesignation != null && maxDesignation != null && minDesignation > maxDesignation) {
            throw new IllegalArgumentException("minDesignation no puede ser mayor que maxDesignation");
        }
        return new StatsFilter(playlistId, minDesignation, maxDesignation, teamSize, gameMode,
                from == null ? null : from.atStartOfDay().toInstant(ZoneOffset.UTC), minSeconds);
    }
}
