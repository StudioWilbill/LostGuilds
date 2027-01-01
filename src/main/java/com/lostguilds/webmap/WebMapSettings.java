package com.lostguilds.webmap;

public record WebMapSettings(
        boolean enabled,
        String bindAddress,
        int port,
        String publicUrl,
        int updateIntervalSeconds,
        boolean renderTerrain,
        boolean showPlayers,
        boolean showCoordinates,
        String title,
        String defaultMode,
        String defaultWorld,
        int defaultZoom,
        boolean showPlayerHeads,
        boolean showPlayerCoordsOnHover,
        double territoryFillOpacity,
        int territoryBorderWidth,
        boolean showWarsByDefault,
        boolean showAlliesByDefault,
        int chunksPerTick,
        int zoomPyramidLevels
) {
    public static WebMapSettings defaults() {
        return new WebMapSettings(
                true,
                "0.0.0.0",
                8123,
                "",
                5,
                true,
                true,
                true,
                "Lost Guilds",
                "2d",
                "world",
                6,
                true,
                true,
                0.22,
                2,
                true,
                false,
                4,
                3
        );
    }
}
