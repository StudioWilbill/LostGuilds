package com.lostguilds.webmap;

import com.lostguilds.model.Guild;
import com.lostguilds.model.GuildColor;
import com.lostguilds.model.GuildHome;
import com.lostguilds.model.GuildMember;
import com.lostguilds.model.GuildRelationType;
import com.lostguilds.model.GuildRole;
import com.lostguilds.service.GuildManager;
import com.lostguilds.ui.PlatformUI;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

public final class WebMapSnapshot {
    private WebMapSnapshot() {
    }

    public static String buildJson(
            GuildManager guildManager,
            PlatformUI platformUI,
            WebMapSettings settings,
            TerrainTileRenderer tileRenderer
    ) {
        int radius = guildManager.getSettings().baseProtectionRadius();
        boolean protectionEnabled = guildManager.getSettings().baseProtectionEnabled();

        List<World> worlds = Bukkit.getWorlds();
        List<Guild> guilds = new ArrayList<>(guildManager.getAllGuilds());
        guilds.sort(Comparator.comparing(Guild::getTag, String.CASE_INSENSITIVE_ORDER));

        StringBuilder sb = new StringBuilder(4096);
        sb.append('{');
        sb.append("\"generatedAt\":").append(System.currentTimeMillis()).append(',');
        sb.append("\"terrainRevision\":").append(tileRenderer != null ? tileRenderer.getTerrainRevision() : 0L).append(',');
        sb.append("\"protectionEnabled\":").append(protectionEnabled).append(',');
        sb.append("\"baseProtectionRadius\":").append(radius).append(',');
        sb.append("\"showPlayers\":").append(settings.showPlayers()).append(',');
        sb.append("\"showCoordinates\":").append(settings.showCoordinates()).append(',');
        sb.append("\"renderTerrain\":").append(settings.renderTerrain()).append(',');
        sb.append("\"config\":{");
        sb.append("\"title\":\"").append(escapeJson(settings.title())).append("\",");
        sb.append("\"defaultMode\":\"").append(escapeJson(settings.defaultMode())).append("\",");
        sb.append("\"defaultWorld\":\"").append(escapeJson(settings.defaultWorld())).append("\",");
        sb.append("\"defaultZoom\":").append(settings.defaultZoom()).append(',');
        sb.append("\"showPlayerHeads\":").append(settings.showPlayerHeads()).append(',');
        sb.append("\"showPlayerCoordsOnHover\":").append(settings.showPlayerCoordsOnHover()).append(',');
        sb.append("\"territoryFillOpacity\":").append(settings.territoryFillOpacity()).append(',');
        sb.append("\"territoryBorderWidth\":").append(settings.territoryBorderWidth()).append(',');
        sb.append("\"showWarsByDefault\":").append(settings.showWarsByDefault()).append(',');
        sb.append("\"showAlliesByDefault\":").append(settings.showAlliesByDefault()).append(',');
        sb.append("\"maxZoomLevel\":").append(settings.zoomPyramidLevels());
        sb.append("},");

        // Worlds
        sb.append("\"worlds\":[");
        for (int i = 0; i < worlds.size(); i++) {
            World world = worlds.get(i);
            if (i > 0) sb.append(',');
            sb.append('{');
            sb.append("\"name\":\"").append(escapeJson(world.getName())).append("\",");
            sb.append("\"environment\":\"").append(escapeJson(world.getEnvironment().name())).append("\",");
            Location spawn = world.getSpawnLocation();
            sb.append("\"spawnX\":").append(spawn.getBlockX()).append(',');
            sb.append("\"spawnZ\":").append(spawn.getBlockZ()).append(',');
            Map<Integer, List<String>> tilesByZoom = tileRenderer != null
                    ? tileRenderer.getAvailableTilesByZoom(world.getName())
                    : Map.of();
            sb.append("\"tilesByZoom\":{");
            boolean firstZoom = true;
            for (Map.Entry<Integer, List<String>> entry : tilesByZoom.entrySet()) {
                if (!firstZoom) sb.append(',');
                firstZoom = false;
                appendStringArray(sb, String.valueOf(entry.getKey()), entry.getValue());
            }
            sb.append('}');
            sb.append('}');
        }
        sb.append("],");

        // Guilds
        sb.append("\"guilds\":[");
        for (int i = 0; i < guilds.size(); i++) {
            Guild g = guilds.get(i);
            if (i > 0) sb.append(',');
            appendGuildJson(sb, g, guildManager, radius);
        }
        sb.append("],");

        // Online players
        sb.append("\"players\":[");
        if (settings.showPlayers()) {
            Collection<? extends Player> online = Bukkit.getOnlinePlayers();
            boolean firstPlayer = true;
            for (Player player : online) {
                if (!firstPlayer) sb.append(',');
                firstPlayer = false;
                Optional<Guild> playerGuild = guildManager.getGuildOf(player.getUniqueId());
                Location loc = player.getLocation();
                sb.append('{');
                sb.append("\"uuid\":\"").append(player.getUniqueId()).append("\",");
                sb.append("\"name\":\"").append(escapeJson(player.getName())).append("\",");
                sb.append("\"world\":\"").append(escapeJson(loc.getWorld() != null ? loc.getWorld().getName() : "world")).append("\",");
                sb.append("\"x\":").append(loc.getBlockX()).append(',');
                sb.append("\"y\":").append(loc.getBlockY()).append(',');
                sb.append("\"z\":").append(loc.getBlockZ()).append(',');
                sb.append("\"bedrock\":").append(platformUI != null && platformUI.isBedrockPlayer(player)).append(',');
                if (playerGuild.isPresent()) {
                    Guild pg = playerGuild.get();
                    sb.append("\"guildId\":\"").append(pg.getId()).append("\",");
                    sb.append("\"guildTag\":\"").append(escapeJson(pg.getTag())).append("\",");
                    sb.append("\"guildColor\":\"").append(colorToHex(pg.getColor())).append('"');
                } else {
                    sb.append("\"guildId\":null,\"guildTag\":null,\"guildColor\":null");
                }
                sb.append('}');
            }
        }
        sb.append(']');

        sb.append('}');
        return sb.toString();
    }

    private static void appendGuildJson(StringBuilder sb, Guild g, GuildManager guildManager, int radius) {
        sb.append('{');
        sb.append("\"id\":\"").append(g.getId()).append("\",");
        sb.append("\"name\":\"").append(escapeJson(g.getName())).append("\",");
        sb.append("\"tag\":\"").append(escapeJson(g.getTag())).append("\",");
        sb.append("\"color\":\"").append(colorToHex(g.getColor())).append("\",");
        sb.append("\"colorName\":\"").append(escapeJson(g.getColor().getDisplayName())).append("\",");
        sb.append("\"type\":\"").append(escapeJson(g.getType().getDisplayName())).append("\",");
        sb.append("\"typeTag\":\"").append(escapeJson(g.getType().getTag())).append("\",");
        sb.append("\"official\":").append(g.isOfficial()).append(',');
        sb.append("\"open\":").append(g.isOpen()).append(',');
        sb.append("\"memberCount\":").append(g.getMemberCount()).append(',');

        // Leaders
        List<String> leaders = new ArrayList<>();
        for (GuildMember member : g.getMembersSorted()) {
            if (member.getRole() == GuildRole.LEADER) {
                leaders.add(member.getLastKnownName());
            }
        }
        sb.append("\"leaders\":[");
        for (int i = 0; i < leaders.size(); i++) {
            if (i > 0) sb.append(',');
            sb.append('"').append(escapeJson(leaders.get(i))).append('"');
        }
        sb.append("],");

        // Home
        GuildHome home = g.getHome();
        if (home != null) {
            sb.append("\"home\":{");
            sb.append("\"world\":\"").append(escapeJson(home.world())).append("\",");
            sb.append("\"x\":").append(home.x()).append(',');
            sb.append("\"y\":").append(home.y()).append(',');
            sb.append("\"z\":").append(home.z()).append(',');
            sb.append("\"radius\":").append(radius);
            sb.append("},");
        } else {
            sb.append("\"home\":null,");
        }

        // Relations (allies, rivals, wars)
        List<String> allies = guildManager.getRelatedGuilds(g.getId(), GuildRelationType.ALLY).stream()
                .map(other -> other.getId().toString())
                .toList();
        List<String> rivals = guildManager.getRelatedGuilds(g.getId(), GuildRelationType.RIVAL).stream()
                .map(other -> other.getId().toString())
                .toList();
        List<String> wars = guildManager.getRelatedGuilds(g.getId(), GuildRelationType.WAR).stream()
                .map(other -> other.getId().toString())
                .toList();

        appendStringArray(sb, "allies", allies);
        sb.append(',');
        appendStringArray(sb, "rivals", rivals);
        sb.append(',');
        appendStringArray(sb, "wars", wars);

        sb.append('}');
    }

    private static void appendStringArray(StringBuilder sb, String key, List<String> items) {
        sb.append('"').append(key).append("\":[");
        for (int i = 0; i < items.size(); i++) {
            if (i > 0) sb.append(',');
            sb.append('"').append(escapeJson(items.get(i))).append('"');
        }
        sb.append(']');
    }

    public static String colorToHex(GuildColor color) {
        if (color == null) return "#FFAA00";
        return switch (color) {
            case GOLD -> "#FFAA00";
            case AQUA -> "#55FFFF";
            case RED -> "#FF5555";
            case GREEN -> "#55FF55";
            case LIGHT_PURPLE -> "#FF55FF";
            case YELLOW -> "#FFFF55";
            case BLUE -> "#5555FF";
            case DARK_PURPLE -> "#AA00AA";
            case DARK_AQUA -> "#00AAAA";
            case DARK_GREEN -> "#00AA00";
            case WHITE -> "#FFFFFF";
            case GRAY -> "#AAAAAA";
        };
    }

    public static String escapeJson(String input) {
        if (input == null) return "";
        StringBuilder out = new StringBuilder(input.length() + 8);
        for (int i = 0; i < input.length(); i++) {
            char c = input.charAt(i);
            switch (c) {
                case '"' -> out.append("\\\"");
                case '\\' -> out.append("\\\\");
                case '\b' -> out.append("\\b");
                case '\f' -> out.append("\\f");
                case '\n' -> out.append("\\n");
                case '\r' -> out.append("\\r");
                case '\t' -> out.append("\\t");
                default -> {
                    if (c < 0x20) {
                        out.append(String.format("\\u%04x", (int) c));
                    } else {
                        out.append(c);
                    }
                }
            }
        }
        return out.toString();
    }
}
