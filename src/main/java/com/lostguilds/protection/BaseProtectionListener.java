package com.lostguilds.protection;

import com.lostguilds.LostGuildsPlugin;
import com.lostguilds.model.Guild;
import com.lostguilds.model.GuildRelationType;
import com.lostguilds.service.GuildManager;
import com.lostguilds.visual.VisualManager;
import org.bukkit.Material;
import org.bukkit.Tag;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.Container;
import org.bukkit.block.data.Directional;
import org.bukkit.entity.AbstractHorse;
import org.bukkit.entity.Allay;
import org.bukkit.entity.Animals;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Hanging;
import org.bukkit.entity.IronGolem;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.entity.Snowman;
import org.bukkit.entity.Tameable;
import org.bukkit.entity.Villager;
import org.bukkit.entity.WanderingTrader;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockBurnEvent;
import org.bukkit.event.block.BlockDispenseEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.block.BlockFromToEvent;
import org.bukkit.event.block.BlockIgniteEvent;
import org.bukkit.event.block.BlockPistonExtendEvent;
import org.bukkit.event.block.BlockPistonRetractEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityChangeBlockEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.hanging.HangingBreakByEntityEvent;
import org.bukkit.event.player.PlayerBucketEmptyEvent;
import org.bukkit.event.player.PlayerBucketFillEvent;
import org.bukkit.event.player.PlayerInteractAtEntityEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerQuitEvent;

import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public final class BaseProtectionListener implements Listener {
    private final LostGuildsPlugin plugin;
    private final GuildManager guildManager;
    private final VisualManager visualManager;
    private final Map<UUID, Long> notifyCooldowns = new ConcurrentHashMap<>();

    public BaseProtectionListener(LostGuildsPlugin plugin, GuildManager guildManager, VisualManager visualManager) {
        this.plugin = plugin;
        this.guildManager = guildManager;
        this.visualManager = visualManager;
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBlockBreak(BlockBreakEvent event) {
        if (!isBlockModificationAllowed(event.getPlayer(), event.getBlock())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBlockPlace(BlockPlaceEvent event) {
        if (!isBlockModificationAllowed(event.getPlayer(), event.getBlock())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBucketEmpty(PlayerBucketEmptyEvent event) {
        if (!isBlockModificationAllowed(event.getPlayer(), event.getBlock())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBucketFill(PlayerBucketFillEvent event) {
        if (!isBlockModificationAllowed(event.getPlayer(), event.getBlock())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBlockIgnite(BlockIgniteEvent event) {
        if (!isEnabled() || !plugin.getConfig().getBoolean("base-protection.prevent-fire", true)) {
            return;
        }
        Optional<ProtectionZone> zoneOpt = getProtectionZone(event.getBlock());
        if (zoneOpt.isEmpty()) {
            return;
        }
        Player player = event.getPlayer();
        if (player != null) {
            if (!canModify(player, zoneOpt.get())) {
                event.setCancelled(true);
                notifyBlocked(player, zoneOpt.get());
            }
            return;
        }
        // Cancel fire spread, lightning, lava or dispenser ignition inside protected area
        event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBlockBurn(BlockBurnEvent event) {
        if (!isEnabled() || !plugin.getConfig().getBoolean("base-protection.prevent-fire", true)) {
            return;
        }
        if (getProtectionZone(event.getBlock()).isPresent()) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onEntityExplode(EntityExplodeEvent event) {
        filterProtectedBlocks(event.blockList());
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBlockExplode(BlockExplodeEvent event) {
        filterProtectedBlocks(event.blockList());
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onPistonExtend(BlockPistonExtendEvent event) {
        if (!isEnabled()) {
            return;
        }
        if (isPistonCrossingProtectedBorder(event.getBlock(), event.getBlocks(), event.getDirection())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onPistonRetract(BlockPistonRetractEvent event) {
        if (!isEnabled()) {
            return;
        }
        if (isPistonCrossingProtectedBorder(event.getBlock(), event.getBlocks(), event.getDirection())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBlockFromTo(BlockFromToEvent event) {
        if (!isEnabled()) {
            return;
        }
        Optional<ProtectionZone> toZone = getProtectionZone(event.getToBlock());
        if (toZone.isEmpty()) {
            return;
        }
        Optional<ProtectionZone> fromZone = getProtectionZone(event.getBlock());
        if (fromZone.isEmpty() || !fromZone.get().isSameZone(toZone.get())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBlockDispense(BlockDispenseEvent event) {
        if (!isEnabled()) {
            return;
        }
        Block source = event.getBlock();
        if (!(source.getBlockData() instanceof Directional directional)) {
            return;
        }
        Block target = source.getRelative(directional.getFacing());
        Optional<ProtectionZone> targetZone = getProtectionZone(target);
        if (targetZone.isEmpty()) {
            return;
        }
        Optional<ProtectionZone> sourceZone = getProtectionZone(source);
        if (sourceZone.isEmpty() || !sourceZone.get().isSameZone(targetZone.get())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onEntityChangeBlock(EntityChangeBlockEvent event) {
        if (!isEnabled()) {
            return;
        }
        Optional<ProtectionZone> zoneOpt = getProtectionZone(event.getBlock());
        if (zoneOpt.isEmpty()) {
            return;
        }
        if (event.getEntity() instanceof Player player) {
            if (!canModify(player, zoneOpt.get())) {
                event.setCancelled(true);
                notifyBlocked(player, zoneOpt.get());
            }
            return;
        }
        event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onHangingBreakByEntity(HangingBreakByEntityEvent event) {
        if (!isEnabled()) {
            return;
        }
        Optional<ProtectionZone> zoneOpt = getProtectionZone(event.getEntity().getLocation().getBlock());
        if (zoneOpt.isEmpty()) {
            return;
        }
        Player actor = resolvePlayerActor(event.getRemover());
        if (actor != null) {
            if (!canModify(actor, zoneOpt.get())) {
                event.setCancelled(true);
                notifyBlocked(actor, zoneOpt.get());
            }
            return;
        }
        event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onPlayerInteractEntity(PlayerInteractEntityEvent event) {
        if (isEntityInteractionBlocked(event.getPlayer(), event.getRightClicked())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onPlayerInteractAtEntity(PlayerInteractAtEntityEvent event) {
        if (isEntityInteractionBlocked(event.getPlayer(), event.getRightClicked())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onEntityDamageByEntity(EntityDamageByEntityEvent event) {
        if (!isEnabled()) {
            return;
        }
        Entity target = event.getEntity();
        if (!isProtectedEntity(target)) {
            return;
        }
        Optional<ProtectionZone> zoneOpt = getProtectionZone(target.getLocation().getBlock());
        if (zoneOpt.isEmpty()) {
            return;
        }
        Player actor = resolvePlayerActor(event.getDamager());
        if (actor != null) {
            if (!canModify(actor, zoneOpt.get())) {
                event.setCancelled(true);
                notifyBlocked(actor, zoneOpt.get());
            }
            return;
        }
        if (target instanceof Hanging || target instanceof ArmorStand) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onPlayerInteract(PlayerInteractEvent event) {
        if (!isEnabled() || event.getClickedBlock() == null) {
            return;
        }
        Block block = event.getClickedBlock();
        if (event.getAction() == Action.PHYSICAL) {
            if (block.getType() == Material.FARMLAND || Tag.PRESSURE_PLATES.isTagged(block.getType())) {
                Optional<ProtectionZone> zoneOpt = getProtectionZone(block);
                if (zoneOpt.isPresent() && !canModify(event.getPlayer(), zoneOpt.get())) {
                    if (!plugin.getConfig().getBoolean("base-protection.block-ally-interaction", false)
                            && isAlly(event.getPlayer(), zoneOpt.get())
                            && block.getType() != Material.FARMLAND) {
                        return;
                    }
                    event.setCancelled(true);
                }
            }
            return;
        }
        if (!plugin.getConfig().getBoolean("base-protection.block-container-access", true)) {
            return;
        }
        if (event.getAction() != Action.RIGHT_CLICK_BLOCK) {
            return;
        }
        if (!isProtectedInteractiveBlock(block)) {
            return;
        }
        Optional<ProtectionZone> zoneOpt = getProtectionZone(block);
        if (zoneOpt.isEmpty()) {
            return;
        }
        ProtectionZone zone = zoneOpt.get();
        Player player = event.getPlayer();
        if (canModify(player, zone)) {
            return;
        }
        if (!plugin.getConfig().getBoolean("base-protection.block-ally-interaction", false) && isAlly(player, zone)) {
            return;
        }
        event.setCancelled(true);
        notifyBlocked(player, zone);
    }

    @EventHandler
    public void onPlayerQuit(PlayerQuitEvent event) {
        notifyCooldowns.remove(event.getPlayer().getUniqueId());
    }

    private void filterProtectedBlocks(List<Block> blocks) {
        if (!isEnabled() || !plugin.getConfig().getBoolean("base-protection.prevent-explosions", true)) {
            return;
        }
        Iterator<Block> it = blocks.iterator();
        while (it.hasNext()) {
            if (getProtectionZone(it.next()).isPresent()) {
                it.remove();
            }
        }
    }

    private boolean isBlockModificationAllowed(Player player, Block block) {
        if (!isEnabled()) {
            return true;
        }
        Optional<ProtectionZone> zoneOpt = getProtectionZone(block);
        if (zoneOpt.isEmpty()) {
            return true;
        }
        ProtectionZone zone = zoneOpt.get();
        if (canModify(player, zone)) {
            return true;
        }
        notifyBlocked(player, zone);
        return false;
    }

    private boolean isEnabled() {
        return isBaseProtectionEnabled() || isSpawnProtectionEnabled();
    }

    private boolean isBaseProtectionEnabled() {
        return plugin.getConfig().getBoolean("base-protection.enabled", true);
    }

    private boolean isSpawnProtectionEnabled() {
        return plugin.getConfig().getBoolean("spawn-protection.enabled", true);
    }

    private int getSpawnProtectionRadius() {
        return plugin.getConfig().getInt("spawn-protection.radius",
                plugin.getConfig().getInt("base-protection.radius", 100));
    }

    public static boolean isWithinRadius(int x, int z, int centerX, int centerZ, int radius) {
        return radius >= 0 && Math.abs(x - centerX) <= radius && Math.abs(z - centerZ) <= radius;
    }

    private boolean isInsideSpawnSafeArea(World world, int x, int z) {
        if (!isSpawnProtectionEnabled() || world == null || world.getEnvironment() != World.Environment.NORMAL) {
            return false;
        }
        int radius = getSpawnProtectionRadius();
        if (radius < 0) {
            return false;
        }
        org.bukkit.Location spawn = world.getSpawnLocation();
        return isWithinRadius(x, z, spawn.getBlockX(), spawn.getBlockZ(), radius);
    }

    private Optional<ProtectionZone> getProtectionZone(Block block) {
        if (block == null) {
            return Optional.empty();
        }
        World world = block.getWorld();
        if (isInsideSpawnSafeArea(world, block.getX(), block.getZ())) {
            return Optional.of(ProtectionZone.spawn(world.getName()));
        }
        if (!isBaseProtectionEnabled()) {
            return Optional.empty();
        }
        return guildManager.getGuildProtecting(world.getName(), block.getX(), block.getZ())
                .map(ProtectionZone::fromGuild);
    }

    private boolean canModify(Player player, ProtectionZone zone) {
        if (player.hasPermission("lostguilds.admin") || player.hasPermission("lostguilds.bypass")) {
            return true;
        }
        if (zone.isSpawn()) {
            return false;
        }
        return zone.guild().hasMember(player.getUniqueId());
    }

    private boolean isAlly(Player player, ProtectionZone zone) {
        if (zone.isSpawn()) {
            return false;
        }
        Optional<Guild> playerGuildOpt = guildManager.getGuildOf(player.getUniqueId());
        if (playerGuildOpt.isEmpty()) {
            return false;
        }
        return guildManager.getRelation(playerGuildOpt.get().getId(), zone.guild().getId()) == GuildRelationType.ALLY;
    }

    private void notifyBlocked(Player player, ProtectionZone zone) {
        int cooldownSeconds = Math.max(0, plugin.getConfig().getInt("base-protection.notify-cooldown-seconds", 3));
        long now = System.currentTimeMillis();
        Long last = notifyCooldowns.get(player.getUniqueId());
        if (last != null && now - last < cooldownSeconds * 1000L) {
            return;
        }
        notifyCooldowns.put(player.getUniqueId(), now);
        if (zone.isSpawn()) {
            player.sendActionBar(visualManager.colorize("&cÁrea protegida pelo &fSpawn do Mundo&c!"));
        } else {
            player.sendActionBar(visualManager.colorize("&cÁrea protegida pela guilda &f" + zone.guild().getName() + "&c!"));
        }
    }

    private boolean isProtectedInteractiveBlock(Block block) {
        if (block.getState() instanceof Container) {
            return true;
        }
        Material type = block.getType();
        if (Tag.DOORS.isTagged(type)
                || Tag.TRAPDOORS.isTagged(type)
                || Tag.FENCE_GATES.isTagged(type)
                || Tag.BUTTONS.isTagged(type)
                || Tag.BEDS.isTagged(type)
                || Tag.SHULKER_BOXES.isTagged(type)) {
            return true;
        }
        return switch (type) {
            case ENDER_CHEST, LEVER, REPEATER, COMPARATOR, DAYLIGHT_DETECTOR,
                    ANVIL, CHIPPED_ANVIL, DAMAGED_ANVIL, GRINDSTONE, SMITHING_TABLE,
                    LOOM, CARTOGRAPHY_TABLE, STONECUTTER, ENCHANTING_TABLE,
                    BEACON, NOTE_BLOCK, JUKEBOX, BELL, DECORATED_POT, CRAFTER,
                    CHISELED_BOOKSHELF, LECTERN, FLOWER_POT, RESPAWN_ANCHOR,
                    COMPOSTER, CAULDRON, WATER_CAULDRON, LAVA_CAULDRON,
                    POWDER_SNOW_CAULDRON, CAMPFIRE, SOUL_CAMPFIRE,
                    SWEET_BERRY_BUSH, CAVE_VINES, CAVE_VINES_PLANT -> true;
            default -> false;
        };
    }

    private boolean isPistonCrossingProtectedBorder(Block piston, List<Block> movedBlocks, BlockFace direction) {
        Optional<ProtectionZone> pistonZone = getProtectionZone(piston);
        for (Block moved : movedBlocks) {
            if (isBlockProtectedAgainstPiston(moved, pistonZone)) {
                return true;
            }
            if (isBlockProtectedAgainstPiston(moved.getRelative(direction), pistonZone)) {
                return true;
            }
        }
        return isBlockProtectedAgainstPiston(piston.getRelative(direction), pistonZone);
    }

    private boolean isBlockProtectedAgainstPiston(Block block, Optional<ProtectionZone> pistonZone) {
        Optional<ProtectionZone> blockZone = getProtectionZone(block);
        if (blockZone.isEmpty()) {
            return false;
        }
        return pistonZone.isEmpty() || !pistonZone.get().isSameZone(blockZone.get());
    }

    private boolean isEntityInteractionBlocked(Player player, Entity entity) {
        if (!isEnabled() || !plugin.getConfig().getBoolean("base-protection.block-container-access", true)) {
            return false;
        }
        if (!isProtectedEntity(entity)) {
            return false;
        }
        Optional<ProtectionZone> zoneOpt = getProtectionZone(entity.getLocation().getBlock());
        if (zoneOpt.isEmpty()) {
            return false;
        }
        ProtectionZone zone = zoneOpt.get();
        if (canModify(player, zone)) {
            return false;
        }
        if (!plugin.getConfig().getBoolean("base-protection.block-ally-interaction", false) && isAlly(player, zone)) {
            return false;
        }
        notifyBlocked(player, zone);
        return true;
    }

    private record ProtectionZone(String id, Guild guild, boolean isSpawn) {
        static ProtectionZone spawn(String worldName) {
            return new ProtectionZone("spawn:" + worldName.toLowerCase(Locale.ROOT), null, true);
        }

        static ProtectionZone fromGuild(Guild guild) {
            return new ProtectionZone("guild:" + guild.getId(), guild, false);
        }

        boolean isSameZone(ProtectionZone other) {
            return other != null && id.equals(other.id);
        }
    }

    private boolean isProtectedEntity(Entity entity) {
        return entity instanceof Hanging
                || entity instanceof ArmorStand
                || entity instanceof Villager
                || entity instanceof WanderingTrader
                || entity instanceof Animals
                || entity instanceof AbstractHorse
                || entity instanceof Tameable
                || entity instanceof Allay
                || entity instanceof IronGolem
                || entity instanceof Snowman;
    }

    private Player resolvePlayerActor(Entity entity) {
        if (entity instanceof Player player) {
            return player;
        }
        if (entity instanceof Projectile projectile && projectile.getShooter() instanceof Player shooter) {
            return shooter;
        }
        return null;
    }
}
