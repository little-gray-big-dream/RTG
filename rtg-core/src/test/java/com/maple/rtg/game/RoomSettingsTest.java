package com.maple.rtg.game;

import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class RoomSettingsTest {
    @Test void aSelectedGameOnlyUsesItsOwnPlatformsAndRoomTypes() {
        var settings = RoomSettings.fromGames(Map.of(
                "1g", Map.of("2f", Map.of("3r", 23), "df", Map.of("4r", 4)),
                "2g", Map.of(),
                "dg", Map.of("df", Map.of("dr", 99))));
        assertEquals(23, settings.get(1, 2, 3));
        assertEquals(4, settings.get(1, 2, 4));
        assertNull(settings.get(1, 8, 8));
        assertNull(settings.get(2, 8, 8));
        assertEquals(99, settings.get(8, 8, 8));
    }

    @Test void absentGameAndDefaultMergeRawPlatformKeysBeforeExpandingGroups() {
        var source = new LinkedHashMap<String, Map<String, Map<String, Integer>>>();
        source.put("1g", Map.of("1f", Map.of("dr", 10), "2f", Map.of("1r", 21)));
        source.put("2g", Map.of("1f", Map.of("2r", 12), "df", Map.of("2r", 2)));
        var settings = RoomSettings.fromGames(source);
        assertEquals(10, settings.get(1, 1, 1));
        assertEquals(21, settings.get(9, 2, 1));
        assertEquals(12, settings.get(9, 1, 2));
        assertEquals(2, settings.get(9, 3, 2));
        assertNull(settings.get(9, 1, 1));
    }

    @Test void twoLevelFormatPrefersPlatformDefaultOverRoomOnDefaultPlatform() {
        var settings = RoomSettings.fromPlatforms(Map.of(
                "4f", Map.of("dr", 40), "df", Map.of("3r", 3, "dr", 0)));
        assertEquals(40, settings.get(8, 4, 3));
        assertEquals(3, settings.get(8, 1, 3));
        assertEquals(0, settings.get(8, 1, 1));
    }
}
