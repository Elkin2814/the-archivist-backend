package com.thearchivist.api.meta.infrastructure.controllers;

import com.thearchivist.api.meta.domain.ports.in.MetaStatsUseCase;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

/**
 * Distribución de rangos (puestos de jugador de todas las partidas archivadas, sin gamertags) y récords. Los récords
 * de jugador salen de los jugadores rastreados, los mismos que ya muestra la clasificación propia.
 */
@RestController
@RequestMapping("/rankings")
public class RankingInsightsController {

    private final MetaStatsUseCase meta;

    public RankingInsightsController(MetaStatsUseCase meta) {
        this.meta = meta;
    }

    @GetMapping("/distribution")
    public MetaStatsUseCase.RankDistribution distribution(
            @RequestParam(required = false) UUID playlistId,
            @RequestParam(defaultValue = "30") @Min(1) @Max(365) int days) {
        return meta.rankDistribution(playlistId, days);
    }

    @GetMapping("/records")
    public MetaStatsUseCase.Records records(
            @RequestParam(required = false) UUID playlistId,
            @RequestParam(defaultValue = "90") @Min(1) @Max(730) int days,
            @RequestParam(defaultValue = "5") @Min(1) @Max(20) int limit) {
        return meta.records(playlistId, days, limit);
    }
}
