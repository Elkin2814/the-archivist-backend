package com.thearchivist.api.metadata.infrastructure.haloApi;

import com.thearchivist.api.metadata.domain.models.NamedObject;
import com.thearchivist.api.metadata.domain.models.ObjectKind;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class HaloMetadataParserNamesTest {

    private static Map<String, Object> item(String block, String objectTypeId, String name) {
        Map<String, Object> blockMap = new java.util.HashMap<>();
        if (objectTypeId != null) blockMap.put("ObjectTypeId", objectTypeId);
        if (name != null) blockMap.put("DisplayInfo", Map.of("View", Map.of("HW2StringDisplayInfo", Map.of("Name", name))));
        return Map.of("View", Map.of(block, blockMap));
    }

    @Test
    void readsIdAndDisplayNameInLowerCaseKey() {
        Optional<NamedObject> power = HaloMetadataParser.toNamedObject(
                item("HW2LeaderPower", "UnscRollingEconomy1", "Rolling Economy"), ObjectKind.LEADER_POWER);
        assertTrue(power.isPresent());
        assertEquals("unscrollingeconomy1", power.get().key());
        assertEquals("Rolling Economy", power.get().name());
        assertEquals(ObjectKind.LEADER_POWER, power.get().kind());
        assertNull(power.get().imageUrl());
    }

    @Test
    void findsTheImageInTheUsualPath() {
        Map<String, Object> block = new java.util.HashMap<>();
        block.put("ObjectTypeId", "UnscOdstDrop");
        block.put("DisplayInfo", Map.of("View", Map.of("HW2StringDisplayInfo", Map.of("Name", "ODST Drop"))));
        block.put("Image", Map.of("View", Map.of("Media", Map.of("MediaUrl", "https://img/usual.png"))));
        NamedObject power = HaloMetadataParser.toNamedObject(Map.of("View", Map.of("HW2LeaderPower", block)), ObjectKind.LEADER_POWER).orElseThrow();
        assertEquals("https://img/usual.png", power.imageUrl());
    }

    @Test
    void findsTheImageWhenItHangsFromDisplayInfo() {
        Map<String, Object> display = Map.of("View", Map.of("HW2StringDisplayInfo", Map.of(
                "Name", "ODST Drop",
                "Banner", Map.of("View", Map.of("Media", Map.of("MediaUrl", "https://img/banner.png"))),
                "Icon", Map.of("View", Map.of("Media", Map.of("MediaUrl", "https://img/icon.png"))))));
        Map<String, Object> block = Map.of("ObjectTypeId", "UnscOdstDrop", "DisplayInfo", display);
        NamedObject power = HaloMetadataParser.toNamedObject(Map.of("View", Map.of("HW2LeaderPower", block)), ObjectKind.LEADER_POWER).orElseThrow();
        // Entre varias imágenes, la que cuelga de algo llamado Icon/Image gana a un banner.
        assertEquals("https://img/icon.png", power.imageUrl());
    }

    @Test
    void usesTheBlockThatMatchesTheKind() {
        assertTrue(HaloMetadataParser.toNamedObject(item("HW2Tech", "unsc_tech_x", "X"), ObjectKind.TECH).isPresent());
        assertTrue(HaloMetadataParser.toNamedObject(item("HW2Object", "unsc_inf_marine", "Marine"), ObjectKind.GAME_OBJECT).isPresent());
        assertTrue(HaloMetadataParser.toNamedObject(item("HW2Tech", "unsc_tech_x", "X"), ObjectKind.GAME_OBJECT).isEmpty());
    }

    @Test
    void skipsItemsWithoutIdOrName() {
        assertTrue(HaloMetadataParser.toNamedObject(item("HW2Object", null, "Marine"), ObjectKind.GAME_OBJECT).isEmpty());
        assertTrue(HaloMetadataParser.toNamedObject(item("HW2Object", "unsc_inf_marine", null), ObjectKind.GAME_OBJECT).isEmpty());
        assertTrue(HaloMetadataParser.toNamedObject(Map.of(), ObjectKind.TECH).isEmpty());
    }

    /** Así llega un líder en la Metadata real: el número viene en "Id" (los mapas, en cambio, usan "ID"). */
    @Test
    void readsALeaderAsTheRealApiPublishesIt() {
        Map<String, Object> block = Map.of("Id", 7, "Name", "Forge", "Faction", "UNSC",
                "DisplayInfo", Map.of("View", Map.of("HW2LeaderDisplayInfo", Map.of("Name", "Sergeant Forge"))),
                "Image", Map.of("View", Map.of("Media", Map.of("MediaUrl", "https://img/forge.png"))));
        var leader = HaloMetadataParser.toLeader(Map.of("View", Map.of("HW2Leader", block))).orElseThrow();
        assertEquals(7, leader.id());
        assertEquals("Sergeant Forge", leader.name());
        assertEquals("https://img/forge.png", leader.imageUrl());
    }
}
