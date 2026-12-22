package com.thearchivist.api.matchdetail.domain.services;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ObjectNameFormatterTest {

    @Test
    void dropsFactionAndStructuralPrefixes() {
        assertEquals("Marine", ObjectNameFormatter.humanize("unsc_inf_generic_marine"));
        assertEquals("Recruit Training", ObjectNameFormatter.humanize("unsc_tech_recruitTraining_1"));
    }

    @Test
    void splitsCamelCaseAndTurnsTrailingNumbersIntoRomanNumerals() {
        assertEquals("Rolling Economy II", ObjectNameFormatter.humanize("UnscRollingEconomy2"));
        assertEquals("Grunt Ambush Mine", ObjectNameFormatter.humanize("Grunt_AmbushMine1"));
        assertEquals("Corrupted Brutedrop", ObjectNameFormatter.humanize("CorruptedBrutedrop"));
    }

    @Test
    void blankInputAndIdsWithNothingLeftComeBackUsable() {
        assertEquals("", ObjectNameFormatter.humanize(null));
        assertEquals("", ObjectNameFormatter.humanize("  "));
        assertEquals("unsc", ObjectNameFormatter.humanize("unsc"));
    }
}
