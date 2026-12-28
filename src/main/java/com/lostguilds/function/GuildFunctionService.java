package com.lostguilds.function;

import com.lostguilds.LostGuildsPlugin;
import com.lostguilds.model.Guild;
import com.lostguilds.model.GuildFunction;
import com.lostguilds.model.GuildRelationType;
import com.lostguilds.service.GuildManager;
import com.lostguilds.visual.VisualManager;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitTask;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public final class GuildFunctionService {
    private static final int EFFECT_DURATION_TICKS = 80;
    private static final int NIGHT_VISION_DURATION_TICKS = 320;
    private static final long TASK_INTERVAL_TICKS = 20L;

    private final LostGuildsPlugin plugin;
    private final GuildManager guildManager;
    private final VisualManager visualManager;

    private final Map<UUID, Set<PotionEffectType>> appliedEffects = new ConcurrentHashMap<>();
    private final Map<UUID, Long> alchemistPvpUntil = new ConcurrentHashMap<>();
    private final Map<UUID, Long> guildLastEnemySeenAt = new ConcurrentHashMap<>();
    private final Map<UUID, Long> sentinelAlertCooldowns = new ConcurrentHashMap<>();

    private BukkitTask passiveTask;

    public GuildFunctionService(LostGuildsPlugin plugin, GuildManager guildManager, VisualManager visualManager) {
        this.plugin = plugin;
        this.guildManager = guildManager;
        this.visualManager = visualManager;
    }

    public void start() {
        stopTaskOnly();
        if (!isEnabled()) {
            clearAllAppliedEffects();
            return;
        }
        this.passiveTask = Bukkit.getScheduler().runTaskTimer(plugin, this::tickPassiveEffects, TASK_INTERVAL_TICKS, TASK_INTERVAL_TICKS);
    }

    public void reload() {
        if (!isEnabled()) {
            shutdown();
        } else if (passiveTask == null || passiveTask.isCancelled()) {
            start();
        }
    }

    public void shutdown() {
        stopTaskOnly();
        clearAllAppliedEffects();
        alchemistPvpUntil.clear();
        guildLastEnemySeenAt.clear();
        sentinelAlertCooldowns.clear();
    }

    private void stopTaskOnly() {
        if (passiveTask != null) {
            passiveTask.cancel();
            passiveTask = null;
        }
    }

    public boolean isEnabled() {
        return plugin.getConfig().getBoolean("guild-functions.enabled", true);
    }

    public Optional<Guild> getOwnBaseAt(Player player, Location location) {
        if (!isEnabled() || player == null || location == null || location.getWorld() == null) {
            return Optional.empty();
        }
        return guildManager.getOwnBaseAt(
                player.getUniqueId(),
                location.getWorld().getName(),
                location.getBlockX(),
                location.getBlockZ()
        );
    }

    public GuildFunction getPlayerFunction(Player player) {
        if (player == null) {
            return GuildFunction.NONE;
        }
        return guildManager.getMemberFunction(player.getUniqueId());
    }

    public void markAlchemistPvp(UUID playerUuid) {
        if (!isEnabled()) {
            return;
        }
        if (guildManager.getMemberFunction(playerUuid) != GuildFunction.ALCHEMIST) {
            return;
        }
        int disableSeconds = Math.max(0, plugin.getConfig().getInt("guild-functions.alchemist-pvp-disable-seconds", 15));
        if (disableSeconds <= 0) {
            return;
        }
        alchemistPvpUntil.put(playerUuid, System.currentTimeMillis() + (disableSeconds * 1000L));
        Player online = Bukkit.getPlayer(playerUuid);
        if (online != null && online.isOnline()) {
            removePassiveEffectIfApplied(online, PotionEffectType.REGENERATION, EFFECT_DURATION_TICKS);
        }
    }

    public void handlePlayerQuit(UUID playerUuid) {
        appliedEffects.remove(playerUuid);
        alchemistPvpUntil.remove(playerUuid);
        sentinelAlertCooldowns.remove(playerUuid);
    }

    private void tickPassiveEffects() {
        if (!isEnabled()) {
            clearAllAppliedEffects();
            return;
        }

        long now = System.currentTimeMillis();
        Map<UUID, EnemyStatus> guildEnemyCache = new HashMap<>();

        for (Player player : Bukkit.getOnlinePlayers()) {
            if (player.isDead() || player.getGameMode() == GameMode.SPECTATOR) {
                clearAppliedEffectsFor(player);
                sentinelAlertCooldowns.remove(player.getUniqueId());
                continue;
            }

            GuildFunction function = guildManager.getMemberFunction(player.getUniqueId());
            if (function == GuildFunction.NONE) {
                clearAppliedEffectsFor(player);
                sentinelAlertCooldowns.remove(player.getUniqueId());
                continue;
            }

            Optional<Guild> ownBaseOpt = getOwnBaseAt(player, player.getLocation());
            if (ownBaseOpt.isEmpty()) {
                clearAppliedEffectsFor(player);
                sentinelAlertCooldowns.remove(player.getUniqueId());
                continue;
            }

            Guild guild = ownBaseOpt.get();
            Set<PotionEffectType> desired = new HashSet<>();

            if (function != GuildFunction.SENTINEL) {
                sentinelAlertCooldowns.remove(player.getUniqueId());
            }

            switch (function) {
                case BUILDER -> {
                    desired.add(PotionEffectType.HASTE);
                    applyPassiveEffect(player, PotionEffectType.HASTE, 0, EFFECT_DURATION_TICKS);
                }
                case SENTINEL -> {
                    EnemyStatus status = guildEnemyCache.computeIfAbsent(guild.getId(), ignored -> checkEnemyInBase(guild, now));
                    if (status.buffActive()) {
                        desired.add(PotionEffectType.RESISTANCE);
                        desired.add(PotionEffectType.SPEED);
                        applyPassiveEffect(player, PotionEffectType.RESISTANCE, 0, EFFECT_DURATION_TICKS);
                        applyPassiveEffect(player, PotionEffectType.SPEED, 0, EFFECT_DURATION_TICKS);
                    }
                    if (status.enemyNow()) {
                        sendSentinelAlert(player, now);
                    } else {
                        sentinelAlertCooldowns.remove(player.getUniqueId());
                    }
                }
                case MINER -> {
                    int maxY = plugin.getConfig().getInt("guild-functions.miner-max-y", 45);
                    if (player.getLocation().getBlockY() < maxY) {
                        desired.add(PotionEffectType.NIGHT_VISION);
                        applyPassiveEffect(player, PotionEffectType.NIGHT_VISION, 0, NIGHT_VISION_DURATION_TICKS);
                    }
                }
                case ALCHEMIST -> {
                    Long pvpUntil = alchemistPvpUntil.get(player.getUniqueId());
                    if (pvpUntil == null || now >= pvpUntil) {
                        alchemistPvpUntil.remove(player.getUniqueId());
                        desired.add(PotionEffectType.REGENERATION);
                        applyPassiveEffect(player, PotionEffectType.REGENERATION, 0, EFFECT_DURATION_TICKS);
                    }
                }
                case BLACKSMITH -> {
                    desired.add(PotionEffectType.FIRE_RESISTANCE);
                    applyPassiveEffect(player, PotionEffectType.FIRE_RESISTANCE, 0, EFFECT_DURATION_TICKS);
                }
                case FARMER, HUNTER, NONE -> {
                    // No passive potion effects
                }
            }

            cleanupStaleEffects(player, desired);
        }
    }

    private EnemyStatus checkEnemyInBase(Guild guild, long now) {
        if (!guild.hasHome()) {
            return EnemyStatus.NONE;
        }
        int radius = guildManager.getSettings().baseProtectionRadius();
        boolean blockAllyInteraction = plugin.getConfig().getBoolean("base-protection.block-ally-interaction", false);
        String worldName = guild.getHome().world();
        int hx = guild.getHome().x();
        int hz = guild.getHome().z();

        boolean enemyFound = false;
        for (Player other : Bukkit.getOnlinePlayers()) {
            if (other.isDead() || other.getGameMode() == GameMode.SPECTATOR) {
                continue;
            }
            if (other.hasPermission("lostguilds.bypass")) {
                continue;
            }
            if (guild.hasMember(other.getUniqueId())) {
                continue;
            }
            Location loc = other.getLocation();
            if (!loc.getWorld().getName().equalsIgnoreCase(worldName)) {
                continue;
            }
            if (Math.abs(loc.getBlockX() - hx) > radius || Math.abs(loc.getBlockZ() - hz) > radius) {
                continue;
            }
            if (!blockAllyInteraction && isAlly(other, guild)) {
                continue;
            }
            enemyFound = true;
            break;
        }

        if (enemyFound) {
            guildLastEnemySeenAt.put(guild.getId(), now);
            return new EnemyStatus(true, true);
        }

        int bufferSeconds = Math.max(0, plugin.getConfig().getInt("guild-functions.sentinel-exit-buffer-seconds", 5));
        Long lastSeen = guildLastEnemySeenAt.get(guild.getId());
        if (lastSeen != null && (now - lastSeen) <= bufferSeconds * 1000L) {
            return new EnemyStatus(false, true);
        }
        guildLastEnemySeenAt.remove(guild.getId());
        return EnemyStatus.NONE;
    }

    private record EnemyStatus(boolean enemyNow, boolean buffActive) {
        private static final EnemyStatus NONE = new EnemyStatus(false, false);
    }

    private boolean isAlly(Player player, Guild targetGuild) {
        Optional<Guild> playerGuildOpt = guildManager.getGuildOf(player.getUniqueId());
        if (playerGuildOpt.isEmpty()) {
            return false;
        }
        return guildManager.getRelation(playerGuildOpt.get().getId(), targetGuild.getId()) == GuildRelationType.ALLY;
    }

    private void sendSentinelAlert(Player sentinel, long now) {
        int intervalSeconds = Math.max(1, plugin.getConfig().getInt(
                "guild-functions.sentinel-alert-interval-seconds",
                plugin.getConfig().getInt("guild-functions.sentinel-alert-cooldown-seconds", 3)
        ));
        Long lastAlert = sentinelAlertCooldowns.get(sentinel.getUniqueId());
        if (lastAlert != null && (now - lastAlert) < (intervalSeconds * 1000L - 150L)) {
            return;
        }
        sentinelAlertCooldowns.put(sentinel.getUniqueId(), now);
        sentinel.sendActionBar(visualManager.colorize("&cInvasor detectado na base da guilda!"));
    }

    private void applyPassiveEffect(Player player, PotionEffectType type, int amplifier, int durationTicks) {
        PotionEffect existing = player.getPotionEffect(type);
        if (existing != null) {
            if (existing.getAmplifier() > amplifier) {
                return;
            }
            if (existing.getAmplifier() == amplifier && existing.getDuration() > durationTicks) {
                return;
            }
        }
        player.addPotionEffect(new PotionEffect(type, durationTicks, amplifier, true, false, true));
        appliedEffects.computeIfAbsent(player.getUniqueId(), ignored -> ConcurrentHashMap.newKeySet()).add(type);
    }

    private void cleanupStaleEffects(Player player, Set<PotionEffectType> desired) {
        Set<PotionEffectType> tracked = appliedEffects.get(player.getUniqueId());
        if (tracked == null || tracked.isEmpty()) {
            return;
        }
        for (PotionEffectType type : Set.copyOf(tracked)) {
            if (!desired.contains(type)) {
                int maxDuration = type.equals(PotionEffectType.NIGHT_VISION)
                        ? NIGHT_VISION_DURATION_TICKS
                        : EFFECT_DURATION_TICKS;
                removePassiveEffectIfApplied(player, type, maxDuration);
                tracked.remove(type);
            }
        }
    }

    private void clearAppliedEffectsFor(Player player) {
        Set<PotionEffectType> tracked = appliedEffects.remove(player.getUniqueId());
        if (tracked == null || tracked.isEmpty()) {
            return;
        }
        for (PotionEffectType type : tracked) {
            int maxDuration = type.equals(PotionEffectType.NIGHT_VISION)
                    ? NIGHT_VISION_DURATION_TICKS
                    : EFFECT_DURATION_TICKS;
            removePassiveEffectIfApplied(player, type, maxDuration);
        }
    }

    private void removePassiveEffectIfApplied(Player player, PotionEffectType type, int maxDurationTicks) {
        PotionEffect existing = player.getPotionEffect(type);
        if (existing != null && existing.getAmplifier() == 0 && existing.getDuration() <= maxDurationTicks + 5) {
            player.removePotionEffect(type);
        }
    }

    private void clearAllAppliedEffects() {
        for (UUID uuid : Set.copyOf(appliedEffects.keySet())) {
            Player player = Bukkit.getPlayer(uuid);
            if (player != null && player.isOnline()) {
                clearAppliedEffectsFor(player);
            } else {
                appliedEffects.remove(uuid);
            }
        }
    }
}
