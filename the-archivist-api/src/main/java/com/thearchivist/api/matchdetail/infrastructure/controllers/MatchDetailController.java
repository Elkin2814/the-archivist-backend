package com.thearchivist.api.matchdetail.infrastructure.controllers;

import com.thearchivist.api.matchdetail.domain.models.MatchDetail;
import com.thearchivist.api.matchdetail.domain.ports.in.GetMatchDetailUseCase;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

/**
 * Detalle de una partida terminada (recursos, ejército, estadísticas y línea de eventos). Cada jugador trae su
 * gamertag (en vivo desde la Halo API, sin guardarlo); el parámetro {@code gamertag} solo marca cuál de los
 * participantes es quien pregunta y de quién se calculan las señales de Juego limpio.
 */
@RestController
@RequestMapping("/matches")
public class MatchDetailController {

    private final GetMatchDetailUseCase matchDetail;

    public MatchDetailController(GetMatchDetailUseCase matchDetail) {
        this.matchDetail = matchDetail;
    }

    @GetMapping("/{matchId}/detail")
    public MatchDetail detail(@PathVariable UUID matchId, @RequestParam(required = false) String gamertag) {
        return matchDetail.detail(matchId, gamertag);
    }
}
