package com.thearchivist.api.crawler.domain.models;

/**
 * Fila de la clasificación de jugadores: puesto oficial y CSR, más cuántas partidas del jugador tenemos
 * guardadas ({@code matchesTracked}), que indica qué tan bien cubierto está en nuestra base. {@code matches},
 * {@code wins} y {@code mainLeaderId} (líder más usado) son de sus partidas guardadas en esa misma cola.
 */
public record RankedPlayer(int rank, String gamertag, Integer csrDesignation, String designationName,
                           Integer csrTier, Integer csr, Integer percentToNextTier, long matchesTracked,
                           long matches, long wins, Integer mainLeaderId) {}
