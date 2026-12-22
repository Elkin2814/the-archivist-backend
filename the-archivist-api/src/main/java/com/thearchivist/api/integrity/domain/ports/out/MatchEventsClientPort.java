package com.thearchivist.api.integrity.domain.ports.out;

import tools.jackson.databind.JsonNode;

import java.util.Optional;
import java.util.UUID;

/** GET /stats/hw2/matches/{matchId}/events. Vacío si la API ya no tiene los eventos (404). */
public interface MatchEventsClientPort {

    record FetchedEvents(JsonNode root, int bytes) {
    }

    Optional<FetchedEvents> fetchEvents(UUID matchId);
}
