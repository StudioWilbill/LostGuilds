package com.lostguilds.visual;

import com.lostguilds.LostGuildsPlugin;
import com.lostguilds.model.Guild;
import com.lostguilds.model.GuildFunction;
import com.lostguilds.model.GuildMember;
import com.lostguilds.model.GuildRole;
import com.lostguilds.model.GuildType;
import com.lostguilds.service.GuildManager;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.scoreboard.Scoreboard;
import org.bukkit.scoreboard.Team;

import java.util.HashSet;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

public final class VisualManager {
    private static final String TEAM_PREFIX = "lg_";
    private static final LegacyComponentSerializer AMPERSAND = LegacyComponentSerializer.legacyAmpersand();

    private final LostGuildsPlugin plugin;
    private final GuildManager guildManager;

    public VisualManager(LostGuildsPlugin plugin, GuildManager guildManager) {
        this.plugin = plugin;
        this.guildManager = guildManager;
    }

    public Component colorize(String legacyText) {
        return AMPERSAND.deserialize(legacyText);
    }

    public String getMessagePrefix() {
        return plugin.getConfig().getString("messages.prefix", "&8[&6LostGuilds&8] &r");
    }

    public void send(CommandSender sender, String legacyMessage) {
        sender.sendMessage(colorize(getMessagePrefix() + legacyMessage));
    }

    public void sendRaw(CommandSender sender, String legacyMessage) {
        sender.sendMessage(colorize(legacyMessage));
    }

    public boolean isChatDisplayEnabled() {
        return plugin.getConfig().getBoolean("display.chat.enabled", true);
    }

    public boolean isNametagDisplayEnabled() {
        return plugin.getConfig().getBoolean("display.nametag.enabled", true);
    }

    public boolean isTablistDisplayEnabled() {
        return plugin.getConfig().getBoolean("display.tablist.enabled", true);
    }

    public String formatPrefixString(String configPath, Guild guild) {
        String defaultFormat = "display.chat.prefix-format".equals(configPath)
                ? "&8[{color}{tag}&8] &7({type_tag}) "
                : "&8[{color}{tag}&8] ";
        String template = plugin.getConfig().getString(configPath, defaultFormat);
        GuildType type = guild.getType();
        return template
                .replace("{color}", guild.getColor().getLegacyCode())
                .replace("{tag}", guild.getTag())
                .replace("{name}", guild.getName())
                .replace("{type}", type.getDisplayName())
                .replace("{type_tag}", type.getTag())
                .replace("{type_color}", type.getColorCode());
    }

    public Component formatChatPrefix(Guild guild) {
        return colorize(formatPrefixString("display.chat.prefix-format", guild));
    }

    public Component formatNametagPrefix(Guild guild) {
        return colorize(formatPrefixString("display.nametag.prefix-format", guild));
    }

    public Component formatTablistPrefix(Guild guild) {
        return colorize(formatPrefixString("display.tablist.prefix-format", guild));
    }

    public void sendGuildChat(Guild guild, Player sender, String plainMessage) {
        Optional<GuildMember> memberOpt = guild.getMember(sender.getUniqueId());
        GuildRole role = memberOpt.map(GuildMember::getRole).orElse(GuildRole.MEMBER);
        GuildFunction function = memberOpt.map(GuildMember::getFunctionRole).orElse(GuildFunction.NONE);

        String format = plugin.getConfig().getString(
                "display.guild-chat.format",
                "&8[{role_color}{role}&8] {function_part}&f{player}&7: &f{message}"
        );

        String functionPart = function.isAssigned()
                ? "&8(" + function.getColorCode() + function.getDisplayName() + "&8) "
                : "";

        String rendered = format
                .replace("{role_color}", role.getColorCode())
                .replace("{role_prefix}", role.getChatPrefix())
                .replace("{role}", role.getDisplayName())
                .replace("{function_part}", functionPart)
                .replace("{function}", function.isAssigned() ? function.getDisplayName() : "")
                .replace("{function_color}", function.getColorCode())
                .replace("{tag}", guild.getTag())
                .replace("{color}", guild.getColor().getLegacyCode())
                .replace("{player}", sender.getName())
                .replace("{message}", plainMessage);

        Component component = colorize(rendered);
        for (GuildMember member : guild.getMembers()) {
            Player online = Bukkit.getPlayer(member.getUuid());
            if (online != null && online.isOnline()) {
                online.sendMessage(component);
            }
        }
    }

    public void notifyGuild(Guild guild, String legacyMessage, UUID excludeUuid) {
        Component component = colorize(getMessagePrefix() + legacyMessage);
        for (GuildMember member : guild.getMembers()) {
            if (excludeUuid != null && excludeUuid.equals(member.getUuid())) {
                continue;
            }
            Player online = Bukkit.getPlayer(member.getUuid());
            if (online != null && online.isOnline()) {
                online.sendMessage(component);
            }
        }
    }

    public void refreshAllOnline() {
        if (!Bukkit.isPrimaryThread()) {
            Bukkit.getScheduler().runTask(plugin, this::refreshAllOnline);
            return;
        }

        Scoreboard mainBoard = Bukkit.getScoreboardManager().getMainScoreboard();
        Set<String> activeTeamNames = new HashSet<>();

        if (isNametagDisplayEnabled()) {
            for (Guild guild : guildManager.getAllGuilds()) {
                String teamName = toTeamName(guild.getId());
                activeTeamNames.add(teamName);

                Team team = mainBoard.getTeam(teamName);
                if (team == null) {
                    team = mainBoard.registerNewTeam(teamName);
                }

                // Visual only: NEVER block friendly fire / PvP
                team.setAllowFriendlyFire(true);
                team.setCanSeeFriendlyInvisibles(false);
                team.prefix(formatNametagPrefix(guild));
                team.color(guild.getColor().getAdventureColor());
            }
        }

        // Remove stale LostGuilds teams
        for (Team existing : new HashSet<>(mainBoard.getTeams())) {
            if (existing.getName().startsWith(TEAM_PREFIX) && !activeTeamNames.contains(existing.getName())) {
                existing.unregister();
            }
        }

        for (Player player : Bukkit.getOnlinePlayers()) {
            applyPlayerVisuals(player, mainBoard);
        }
    }

    public void applyPlayerVisuals(Player player) {
        if (!Bukkit.isPrimaryThread()) {
            Bukkit.getScheduler().runTask(plugin, () -> applyPlayerVisuals(player));
            return;
        }
        applyPlayerVisuals(player, Bukkit.getScoreboardManager().getMainScoreboard());
    }

    private void applyPlayerVisuals(Player player, Scoreboard board) {
        Optional<Guild> guildOpt = guildManager.getGuildOf(player.getUniqueId());
        String entry = player.getName();

        // Remove from any previous LostGuilds team first
        Team currentTeam = board.getEntryTeam(entry);
        if (currentTeam != null && currentTeam.getName().startsWith(TEAM_PREFIX)) {
            if (guildOpt.isEmpty() || !isNametagDisplayEnabled()
                    || !currentTeam.getName().equals(toTeamName(guildOpt.get().getId()))) {
                currentTeam.removeEntry(entry);
            }
        }

        if (guildOpt.isPresent()) {
            Guild guild = guildOpt.get();

            if (isNametagDisplayEnabled()) {
                String teamName = toTeamName(guild.getId());
                Team team = board.getTeam(teamName);
                if (team == null) {
                    team = board.registerNewTeam(teamName);
                    team.setAllowFriendlyFire(true);
                    team.setCanSeeFriendlyInvisibles(false);
                    team.prefix(formatNametagPrefix(guild));
                    team.color(guild.getColor().getAdventureColor());
                }
                if (!team.hasEntry(entry)) {
                    team.addEntry(entry);
                }
            }

            if (isTablistDisplayEnabled()) {
                player.playerListName(formatTablistPrefix(guild).append(Component.text(player.getName())));
            }
        } else {
            if (isTablistDisplayEnabled()) {
                player.playerListName(Component.text(player.getName()));
            }
        }
    }

    public void cleanupTeams() {
        if (Bukkit.getScoreboardManager() == null) {
            return;
        }
        Scoreboard mainBoard = Bukkit.getScoreboardManager().getMainScoreboard();
        for (Team team : new HashSet<>(mainBoard.getTeams())) {
            if (team.getName().startsWith(TEAM_PREFIX)) {
                team.unregister();
            }
        }
    }

    private String toTeamName(UUID guildId) {
        String compact = guildId.toString().replace("-", "");
        return TEAM_PREFIX + compact.substring(0, 12);
    }
}
