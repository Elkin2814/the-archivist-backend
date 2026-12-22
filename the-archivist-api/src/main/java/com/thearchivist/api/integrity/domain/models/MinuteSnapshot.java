package com.thearchivist.api.integrity.domain.models;

/** Estado de un jugador al cumplirse un minuto de partida (último latido de recursos antes de ese instante). */
public record MinuteSnapshot(int minute, Integer supply, Integer energy, Integer totalSupply, Integer totalEnergy,
                             Integer population, Integer populationCap, Integer techLevel, Integer commandPoints,
                             Integer commandXp, int unitsTrained, int powersCast) {
}
