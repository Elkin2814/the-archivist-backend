package com.thearchivist.api.integrity.infrastructure.controllers;

import com.thearchivist.api.integrity.domain.models.IntegrityOverview;
import com.thearchivist.api.integrity.domain.models.PlayerIntegrityReport;
import com.thearchivist.api.integrity.domain.ports.in.IntegrityUseCase;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * "Juego limpio". Solo se analiza el gamertag que alguien busca: no hay listas públicas de jugadores marcados.
 */
@RestController
@RequestMapping("/integrity")
public class IntegrityController {

    private final IntegrityUseCase integrity;

    public IntegrityController(IntegrityUseCase integrity) {
        this.integrity = integrity;
    }

    @GetMapping("/overview")
    public IntegrityOverview overview() {
        return integrity.overview();
    }

    @GetMapping("/players/{gamertag}")
    public PlayerIntegrityReport player(@PathVariable String gamertag,
                                        @RequestParam(required = false) Integer leaderId) {
        return integrity.playerReport(gamertag.trim(), leaderId);
    }
}
