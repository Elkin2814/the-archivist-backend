package com.thearchivist.api.integrity.domain.models;

import java.util.List;

/** Estado general: cuántas partidas tienen eventos y cuántas tienen señales por detector. */
public record IntegrityOverview(long eventsOk, long eventsPartial, long eventsUnavailable, long eventsError,
                                long eventsPending, long flaggedMatches, long excludedMatches,
                                List<DetectorCount> detectors) {

    public record DetectorCount(String detector, int severity, long matches, long players) {
    }
}
