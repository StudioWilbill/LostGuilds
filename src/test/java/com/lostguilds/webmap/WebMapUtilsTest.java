package com.lostguilds.webmap;

import com.lostguilds.model.GuildColor;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class WebMapUtilsTest {
    @Test
    void escapesJsonStringsSafely() {
        assertEquals("a\\\"b\\\\c\\nd", WebMapSnapshot.escapeJson("a\"b\\c\nd"));
    }

    @Test
    void mapsGuildColorsToExpectedHex() {
        assertEquals("#FFAA00", WebMapSnapshot.colorToHex(GuildColor.GOLD));
        assertEquals("#55FFFF", WebMapSnapshot.colorToHex(GuildColor.AQUA));
        assertEquals("#FF5555", WebMapSnapshot.colorToHex(GuildColor.RED));
    }
}
