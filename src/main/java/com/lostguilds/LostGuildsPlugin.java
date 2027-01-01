package com.lostguilds;

import com.lostguilds.chest.DeathChestListener;
import com.lostguilds.chest.GuildChestManager;
import com.lostguilds.command.GuildChatCommand;
import com.lostguilds.command.GuildCommand;
import com.lostguilds.function.GuildFunctionListener;
import com.lostguilds.function.GuildFunctionService;
import com.lostguilds.protection.BaseProtectionListener;
import com.lostguilds.protection.EndDimensionListener;
import com.lostguilds.protection.WarDeathListener;
import com.lostguilds.service.GuildManager;
import com.lostguilds.service.GuildSettings;
import com.lostguilds.storage.GuildStorage;
import com.lostguilds.ui.PlatformUI;
import com.lostguilds.visual.BossBarAnnouncementManager;
import com.lostguilds.visual.ChatListener;
import com.lostguilds.visual.LostGuildsExpansion;
import com.lostguilds.visual.VisualManager;
import com.lostguilds.webmap.WebMapListener;
import com.lostguilds.webmap.WebMapServer;
import com.lostguilds.webmap.WebMapSettings;
import org.bukkit.Bukkit;
import org.bukkit.command.PluginCommand;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.sql.SQLException;
import java.util.logging.Level;

public final class LostGuildsPlugin extends JavaPlugin {
    private GuildStorage storage;
    private GuildManager guildManager;
    private VisualManager visualManager;
    private GuildChestManager chestManager;
    private PlatformUI platformUI;
    private BossBarAnnouncementManager bossBarManager;
    private GuildFunctionService functionService;
    private WebMapServer webMapServer;

    @Override
    public void onEnable() {
        saveDefaultConfig();

        storage = new GuildStorage(new File(getDataFolder(), "guilds.db"));
        try {
            storage.init();
        } catch (SQLException ex) {
            getLogger().log(Level.SEVERE, "Falha ao inicializar banco SQLite do LostGuilds.", ex);
            getServer().getPluginManager().disablePlugin(this);
            return;
        }

        guildManager = new GuildManager(storage, readSettings());
        try {
            guildManager.load();
        } catch (SQLException ex) {
            getLogger().log(Level.SEVERE, "Falha ao carregar guildas do banco de dados.", ex);
            getServer().getPluginManager().disablePlugin(this);
            return;
        }

        visualManager = new VisualManager(this, guildManager);
        chestManager = new GuildChestManager(this, storage, guildManager, visualManager);
        guildManager.setOnVisualUpdate(visualManager::refreshAllOnline);
        guildManager.setOnMemberRemoved(chestManager::closeChestForPlayer);
        guildManager.setOnGuildDisbanded(chestManager::closeAndRemoveGuildChest);
        guildManager.setHasRemainingChestItems(chestManager::hasItems);
        guildManager.setOnTypeChanged((guild, previousType, newType) -> {
            if (!previousType.isOfficial() && newType.isOfficial()) {
                visualManager.notifyGuild(guild,
                        "&aSua guilda atingiu &f3 membros &ae agora é uma guilda &lOficial&a! Tipo: "
                                + newType.getFormattedName() + "&a.",
                        null);
            } else {
                visualManager.notifyGuild(guild,
                        "&eA estrutura da guilda mudou de " + previousType.getFormattedName()
                                + " &epara " + newType.getFormattedName() + "&e!",
                        null);
            }
            if (newType == com.lostguilds.model.GuildType.ANARQUIA) {
                visualManager.notifyGuild(guild,
                        "&ePor estar em &lAnarquia&e, a guilda foi aberta automaticamente para novos membros!",
                        null);
            }
        });
        guildManager.setOnVoteOpened(vote -> guildManager.getGuildById(vote.getGuildId()).ifPresent(guild -> {
            String msg = "&e[Votação #" + vote.getId() + "] &f" + vote.getInitiatorName()
                    + " &epropôs: &f" + vote.getDescription()
                    + " &7(" + vote.getYesCount() + "/" + vote.getTotalEligible() + "). "
                    + "Use &f/g votar " + vote.getId() + " <sim|nao> &7ou &f/g votacoes&7.";
            for (var uuid : vote.getEligibleVoters()) {
                if (uuid.equals(vote.getInitiatorUuid())) {
                    continue;
                }
                org.bukkit.entity.Player p = Bukkit.getPlayer(uuid);
                if (p != null && p.isOnline()) {
                    visualManager.send(p, msg);
                }
            }
        }));
        guildManager.setOnVoteConcluded((guild, vote, approved, reason) -> {
            String msg = approved
                    ? "&a[Votação #" + vote.getId() + " APROVADA] &f" + vote.getDescription() + " &7(" + reason + ")"
                    : "&c[Votação #" + vote.getId() + " REJEITADA] &f" + vote.getDescription() + " &7(" + reason + ")";
            visualManager.notifyGuild(guild, msg, null);
        });
        guildManager.setOnWarDeclared((a, b) -> {
            if (getConfig().getBoolean("sgg.war.announce-global", true)) {
                Bukkit.broadcast(visualManager.colorize(visualManager.getMessagePrefix()
                        + "&4&lGUERRA! &cAs guildas &f[" + a.getTag() + "] " + a.getName()
                        + " &ce &f[" + b.getTag() + "] " + b.getName() + " &centraram em guerra!"));
            } else {
                visualManager.notifyGuild(a, "&4&lGUERRA! &cSua guilda entrou em guerra contra &f[" + b.getTag() + "] " + b.getName() + "&c!", null);
                visualManager.notifyGuild(b, "&4&lGUERRA! &cSua guilda entrou em guerra contra &f[" + a.getTag() + "] " + a.getName() + "&c!", null);
            }
        });
        guildManager.setOnPeaceRequested((requester, target) -> visualManager.notifyGuild(target,
                "&eA guilda &f[" + requester.getTag() + "] " + requester.getName()
                        + " &esolicitou acordo de paz! Use &f/g paz " + requester.getTag() + " &epara aceitar.",
                null));
        guildManager.setOnPeaceSigned((a, b) -> {
            if (getConfig().getBoolean("sgg.war.announce-global", true)) {
                Bukkit.broadcast(visualManager.colorize(visualManager.getMessagePrefix()
                        + "&a&lPAZ! &fAs guildas &e[" + a.getTag() + "] " + a.getName()
                        + " &fe &e[" + b.getTag() + "] " + b.getName() + " &fassinaram acordo de paz e voltaram a ser Neutras!"));
            } else {
                visualManager.notifyGuild(a, "&a&lPAZ! &fAcordo de paz firmado com &e[" + b.getTag() + "] " + b.getName() + "&f!", null);
                visualManager.notifyGuild(b, "&a&lPAZ! &fAcordo de paz firmado com &e[" + a.getTag() + "] " + a.getName() + "&f!", null);
            }
        });
        guildManager.setOnInviteSent((targetUuid, invite) -> {
            org.bukkit.entity.Player target = Bukkit.getPlayer(targetUuid);
            if (target != null && target.isOnline()) {
                platformUI.notifyInviteReceived(target, invite);
            }
        });
        guildManager.setOnMemberKicked((guild, target) -> {
            org.bukkit.entity.Player kicked = Bukkit.getPlayer(target.getUuid());
            if (kicked != null && kicked.isOnline()) {
                visualManager.send(kicked, "&cVocê foi expulso da guilda &f" + guild.getName() + "&c.");
            }
        });
        guildManager.setOnLeadershipTransferred((guild, newLeader) -> visualManager.notifyGuild(guild,
                "&6" + newLeader.getLastKnownName() + " &eagora é o novo Líder da guilda!",
                newLeader.getUuid()));
        guildManager.setOnGuildDisbandedNotify(guild -> visualManager.notifyGuild(guild,
                "&cA guilda &f" + guild.getName() + " &cfoi desfeita.",
                null));
        guildManager.setOnAllyRequested((requester, target) -> platformUI.notifyAllyRequest(requester, target));
        guildManager.setOnAllyFormed((own, requester) -> visualManager.notifyGuild(requester,
                "&aAgora vocês são aliados da guilda &f" + own.getName() + "&a!",
                null));
        guildManager.setOnRivalMarked((own, target) -> visualManager.notifyGuild(target,
                "&cA guilda &f" + own.getName() + " &cmarcou vocês como rivais.",
                null));
        guildManager.setOnBannerChanged((guild, bannerData) -> visualManager.notifyGuild(guild,
                "&eNova bandeira definida para a guilda: &f" + com.lostguilds.visual.BannerSerializer.describe(bannerData) + "&e!",
                null));
        guildManager.setOnHomeSet((guild, home) -> visualManager.notifyGuild(guild,
                "&eA base da guilda foi marcada em &f" + home.formatCoordinates() + "&e.",
                null));

        platformUI = new PlatformUI(this, guildManager, visualManager, chestManager);

        bossBarManager = new BossBarAnnouncementManager(this, visualManager);
        functionService = new GuildFunctionService(this, guildManager, visualManager);
        webMapServer = new WebMapServer(this, guildManager, platformUI, readWebMapSettings());

        getServer().getPluginManager().registerEvents(new ChatListener(guildManager, visualManager), this);
        getServer().getPluginManager().registerEvents(platformUI.getJavaGui(), this);
        getServer().getPluginManager().registerEvents(chestManager, this);
        getServer().getPluginManager().registerEvents(new BaseProtectionListener(this, guildManager, visualManager), this);
        getServer().getPluginManager().registerEvents(new EndDimensionListener(this, visualManager), this);
        getServer().getPluginManager().registerEvents(new DeathChestListener(this, guildManager, visualManager), this);
        getServer().getPluginManager().registerEvents(bossBarManager, this);
        getServer().getPluginManager().registerEvents(new GuildFunctionListener(this, guildManager, functionService), this);
        getServer().getPluginManager().registerEvents(new WarDeathListener(guildManager), this);
        getServer().getPluginManager().registerEvents(new WebMapListener(webMapServer), this);

        GuildCommand guildCommand = new GuildCommand(this, guildManager, visualManager, platformUI);
        PluginCommand cmd = getCommand("guild");
        if (cmd != null) {
            cmd.setExecutor(guildCommand);
            cmd.setTabCompleter(guildCommand);
        }

        PluginCommand gcCmd = getCommand("guildchat");
        if (gcCmd != null) {
            gcCmd.setExecutor(new GuildChatCommand(guildManager, visualManager));
        }

        PluginCommand avisoCmd = getCommand("aviso");
        if (avisoCmd != null) {
            avisoCmd.setExecutor(bossBarManager);
            avisoCmd.setTabCompleter(bossBarManager);
        }

        PluginCommand pararAvisoCmd = getCommand("pararaviso");
        if (pararAvisoCmd != null) {
            pararAvisoCmd.setExecutor(bossBarManager);
            pararAvisoCmd.setTabCompleter(bossBarManager);
        }

        if (Bukkit.getPluginManager().isPluginEnabled("PlaceholderAPI")) {
            new LostGuildsExpansion(this, guildManager, visualManager).register();
            getLogger().info("PlaceholderAPI detectado! Placeholders %lostguilds_*% registrados.");
        }

        if (platformUI.isFloodgateAvailable()) {
            getLogger().info("Floodgate detectado! Formulários nativos para Bedrock/Celular ativados.");
        } else {
            getLogger().info("Floodgate não encontrado. Modo Java GUI + comandos ativo.");
        }

        visualManager.refreshAllOnline();
        functionService.start();
        webMapServer.start();
        getServer().getScheduler().runTaskTimer(this, guildManager::expireVotes, 600L, 600L);
        getLogger().info("LostGuilds ativado com sucesso (" + guildManager.getAllGuilds().size() + " guildas carregadas).");
    }

    @Override
    public void onDisable() {
        if (webMapServer != null) {
            webMapServer.shutdown();
        }
        if (functionService != null) {
            functionService.shutdown();
        }
        if (bossBarManager != null) {
            bossBarManager.shutdown();
        }
        if (chestManager != null) {
            chestManager.saveAllAndClose();
        }
        if (visualManager != null) {
            visualManager.cleanupTeams();
        }
        if (storage != null) {
            storage.close();
        }
    }

    public void reloadPluginConfig() {
        reloadConfig();
        if (guildManager != null) {
            guildManager.updateSettings(readSettings());
            guildManager.refreshHomeCache();
        }
        if (visualManager != null) {
            visualManager.refreshAllOnline();
        }
        if (bossBarManager != null) {
            bossBarManager.reload();
        }
        if (functionService != null) {
            functionService.reload();
        }
        if (webMapServer != null) {
            webMapServer.reload(readWebMapSettings());
        }
    }

    public WebMapServer getWebMapServer() {
        return webMapServer;
    }

    private WebMapSettings readWebMapSettings() {
        return new WebMapSettings(
                getConfig().getBoolean("web-map.enabled", true),
                getConfig().getString("web-map.bind-address", "0.0.0.0"),
                getConfig().getInt("web-map.port", 8123),
                getConfig().getString("web-map.public-url", ""),
                getConfig().getInt("web-map.update-interval-seconds", 5),
                getConfig().getBoolean("web-map.render-terrain", true),
                getConfig().getBoolean("web-map.show-players", true),
                getConfig().getBoolean("web-map.show-coordinates", true),
                getConfig().getString("web-map.title", "Lost Guilds"),
                getConfig().getString("web-map.default-mode", "2d"),
                getConfig().getString("web-map.default-world", "world"),
                getConfig().getInt("web-map.default-zoom", 6),
                getConfig().getBoolean("web-map.show-player-heads", true),
                getConfig().getBoolean("web-map.show-player-coords-on-hover", true),
                getConfig().getDouble("web-map.territory-fill-opacity", 0.22),
                getConfig().getInt("web-map.territory-border-width", 2),
                getConfig().getBoolean("web-map.show-wars-by-default", true),
                getConfig().getBoolean("web-map.show-allies-by-default", false),
                getConfig().getInt("web-map.chunks-per-tick", 4),
                getConfig().getInt("web-map.zoom-pyramid-levels", 3)
        );
    }

    private GuildSettings readSettings() {
        return new GuildSettings(
                getConfig().getInt("guild.min-name-length", 3),
                getConfig().getInt("guild.max-name-length", 24),
                getConfig().getInt("guild.min-tag-length", 2),
                getConfig().getInt("guild.max-tag-length", 5),
                getConfig().getInt("guild.max-members", 30),
                getConfig().getInt("guild.invite-expire-seconds", 120),
                getConfig().getBoolean("base-protection.enabled", true),
                getConfig().getInt("base-protection.radius", 100),
                getConfig().getBoolean("base-protection.prevent-overlapping-homes", true),
                getConfig().getInt("guild-functions.cooldown-after-approval-seconds", 0),
                getConfig().getBoolean("sgg.voting.enabled", true),
                getConfig().getInt("sgg.voting.expiration-minutes", 30),
                getConfig().getBoolean("sgg.voting.require-vote-for-leader-actions", true),
                getConfig().getBoolean("sgg.voting.require-vote-for-officer-actions", true),
                getConfig().getBoolean("sgg.war.enabled", true),
                getConfig().getBoolean("sgg.war.announce-global", true),
                getConfig().getBoolean("sgg.war.allow-war-on-allies", false)
        );
    }
}
