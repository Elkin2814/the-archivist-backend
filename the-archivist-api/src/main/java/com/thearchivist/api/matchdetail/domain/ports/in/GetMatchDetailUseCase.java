package com.thearchivist.api.matchdetail.domain.ports.in;

import com.thearchivist.api.matchdetail.domain.models.MatchDetail;

import java.util.UUID;

public interface GetMatchDetailUseCase {

    /**
     * Detalle de una partida terminada: series de recursos y de ejército por jugador, estadísticas y línea de eventos.
     *
     * @param gamertag el jugador que mira la partida (opcional): solo sirve para marcar cuál de los participantes es él
     */
    MatchDetail detail(UUID matchId, String gamertag);
}
