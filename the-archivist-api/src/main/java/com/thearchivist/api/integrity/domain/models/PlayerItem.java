package com.thearchivist.api.integrity.domain.models;

/**
 * Algo que un jugador produjo en una partida: un tipo de unidad o de edificio, cuántas veces y cuándo fue la primera (y la
 * segunda, que para las bases dice cuándo se expandió otra vez; nulo si solo hubo una).
 */
public record PlayerItem(int playerIndex, String itemKey, int amount, int firstMs, Integer secondMs) {
}
