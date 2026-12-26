package com.thearchivist.api.metadata;

import com.thearchivist.api.metadata.domain.services.PowerKeys;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PowerKeysTest {

    @ParameterizedTest
    @CsvSource({"UnscLotusMines1_MP,unsclotusmines", "UnscLotusMines2_MP,unsclotusmines", "CovCleansingBeamPath1_MP,covcleansingbeampath",
            "CovAmbushGrunts_01,covambushgrunts", "RMOdstDrop,rmodstdrop", "johnsonempblast1procbuff,johnsonempblast1procbuff", "123,123"})
    void joinsTheLevelsOfAPower(String key, String family) {
        assertEquals(family, PowerKeys.family(key));
    }

    @Test
    void findsTheNameOfAnyLevelAndDropsTheNumeral() {
        assertTrue(PowerKeys.lookup("unsclotusmines").contains("unsclotusmines1_mp"));
        assertEquals("LOTUS MINE", PowerKeys.withoutLevel("LOTUS MINE I"));
        assertEquals("LOTUS MINE", PowerKeys.withoutLevel("LOTUS MINE III"));
        assertEquals("R&D", PowerKeys.withoutLevel("R&D II"));
        assertEquals("MASTODON", PowerKeys.withoutLevel("MASTODON"));
    }

    @Test
    void gameEffectsAreNotPowers() {
        assertTrue(PowerKeys.internal(PowerKeys.family("CovAmbushGrunts_01")));
        assertTrue(PowerKeys.internal(PowerKeys.family("UnscLureBeaconProc")));
        assertFalse(PowerKeys.internal(PowerKeys.family("UnscOdstDrop1")));
    }
}
