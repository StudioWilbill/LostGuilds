package com.lostguilds.protection;

import com.lostguilds.LostGuildsPlugin;
import com.lostguilds.model.Guild;
import com.lostguilds.model.GuildRelationType;
import com.lostguilds.service.GuildManager;
import com.lostguilds.visual.VisualManager;
import org.bukkit.Material;
import org.bukkit.Tag;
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
        Optional<Guild> ownerOpt = getProtectingGuild(event.getBlock());
        if (ownerOpt.isEmpty()) {
            return;
        }
        Player player = event.getPlayer();
        if (player != null) {
            if (!canModify(player, ownerOpt.get())) {
                event.setCancelled(true);
                notifyBlocked(player, ownerOpt.get());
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
        if (getProtectingGuild(event.getBlock()).isPresent()) {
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
        Optional<Guild> toOwner = getProtectingGuild(event.getToBlock());
        if (toOwner.isEmpty()) {
            return;
        }
        Optional<Guild> fromOwner = getProtectingGuild(event.getBlock());
        if (fromOwner.isEmpty() || !fromOwner.get().getId().equals(toOwner.get().getId())) {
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
        Optional<Guild> targetOwner = getProtectingGuild(target);
        if (targetOwner.isEmpty()) {
            return;
        }
        Optional<Guild> sourceOwner = getProtectingGuild(source);
        if (sourceOwner.isEmpty() || !sourceOwner.get().getId().equals(targetOwner.get().getId())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onEntityChangeBlock(EntityChangeBlockEvent event) {
        if (!isEnabled()) {
            return;
        }
        Optional<Guild> ownerOpt = getProtectingGuild(event.getBlock());
        if (ownerOpt.isEmpty()) {
            return;
        }
        if (event.getEntity() instanceof Player player) {
            if (!canModify(player, ownerOpt.get())) {
                event.setCancelled(true);
                notifyBlocked(player, ownerOpt.get());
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
        Optional<Guild> ownerOpt = getProtectingGuild(event.getEntity().getLocation().getBlock());
        if (ownerOpt.isEmpty()) {
            return;
        }
        Player actor = resolvePlayerActor(event.getRemover());
        if (actor != null) {
            if (!canModify(actor, ownerOpt.get())) {
                event.setCancelled(true);
                notifyBlocked(actor, ownerOpt.get());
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
        Optional<Guild> ownerOpt = getProtectingGuild(target.getLocation().getBlock());
        if (ownerOpt.isEmpty()) {
            return;
        }
        Player actor = resolvePlayerActor(event.getDamager());
        if (actor != null) {
            if (!canModify(actor, ownerOpt.get())) {
                event.setCancelled(true);
                notifyBlocked(actor, ownerOpt.get());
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
                Optional<Guild> ownerOpt = getProtectingGuild(block);
                if (ownerOpt.isPresent() && !canModify(event.getPlayer(), ownerOpt.get())) {
                    if (!plugin.getConfig().getBoolean("base-protection.block-ally-interaction", false)
                            && isAlly(event.getPlayer(), ownerOpt.get())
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
        Optional<Guild> ownerOpt = getProtectingGuild(block);
        if (ownerOpt.isEmpty()) {
            return;
        }
        Guild owner = ownerOpt.get();
        Player player = event.getPlayer();
        if (canModify(player, owner)) {
            return;
        }
        if (!plugin.getConfig().getBoolean("base-protection.block-ally-interaction", false) && isAlly(player, owner)) {
            return;
        }
        event.setCancelled(true);
        notifyBlocked(player, owner);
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
            if (getProtectingGuild(it.next()).isPresent()) {
                it.remove();
            }
        }
    }

    private boolean isBlockModificationAllowed(Player player, Block block) {
        if (!isEnabled()) {
            return true;
        }
        Optional<Guild> ownerOpt = getProtectingGuild(block);
        if (ownerOpt.isEmpty()) {
            return true;
        }
        Guild owner = ownerOpt.get();
        if (canModify(player, owner)) {
            return true;
        }
        notifyBlocked(player, owner);
        return false;
    }

    private boolean isEnabled() {
        return plugin.getConfig().getBoolean("base-protection.enabled", true);
    }

    private Optional<Guild> getProtectingGuild(Block block) {
        if (block == null) {
            return Optional.empty();
        }
        return guildManager.getGuildProtecting(block.getWorld().getName(), block.getX(), block.getZ());
    }

    private boolean canModify(Player player, Guild owner) {
        if (player.hasPermission("lostguilds.admin") || player.hasPermission("lostguilds.bypass")) {
            return true;
        }
        return owner.hasMember(player.getUniqueId());
    }

    private boolean isAlly(Player player, Guild owner) {
        Optional<Guild> playerGuildOpt = guildManager.getGuildOf(player.getUniqueId());
        if (playerGuildOpt.isEmpty()) {
            return false;
        }
        return guildManager.getRelation(playerGuildOpt.get().getId(), owner.getId()) == GuildRelationType.ALLY;
    }

    private void notifyBlocked(Player player, Guild owner) {
        int cooldownSeconds = Math.max(0, plugin.getConfig().getInt("base-protection.notify-cooldown-seconds", 3));
        long now = System.currentTimeMillis();
        Long last = notifyCooldowns.get(player.getUniqueId());
        if (last != null && now - last < cooldownSeconds * 1000L) {
            return;
        }
        notifyCooldowns.put(player.getUniqueId(), now);
        player.sendActionBar(visualManager.colorize("&cÁrea protegida pela guilda &f" + owner.getName() + "&c!"));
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
        Optional<Guild> pistonOwner = getProtectingGuild(piston);
        for (Block moved : movedBlocks) {
            if (isBlockProtectedAgainstPiston(moved, pistonOwner)) {
                return true;
            }
            if (isBlockProtectedAgainstPiston(moved.getRelative(direction), pistonOwner)) {
                return true;
            }
        }
        return isBlockProtectedAgainstPiston(piston.getRelative(direction), pistonOwner);
    }

    private boolean isBlockProtectedAgainstPiston(Block block, Optional<Guild> pistonOwner) {
        Optional<Guild> blockOwner = getProtectingGuild(block);
        if (blockOwner.isEmpty()) {
            return false;
        }
        return pistonOwner.isEmpty() || !pistonOwner.get().getId().equals(blockOwner.get().getId());
    }

    private boolean isEntityInteractionBlocked(Player player, Entity entity) {
        if (!isEnabled() || !plugin.getConfig().getBoolean("base-protection.block-container-access", true)) {
            return false;
        }
        if (!isProtectedEntity(entity)) {
            return false;
        }
        Optional<Guild> ownerOpt = getProtectingGuild(entity.getLocation().getBlock());
        if (ownerOpt.isEmpty()) {
            return false;
        }
        Guild owner = ownerOpt.get();
        if (canModify(player, owner)) {
            return false;
        }
        if (!plugin.getConfig().getBoolean("base-protection.block-ally-interaction", false) && isAlly(player, owner)) {
            return false;
        }
        notifyBlocked(player, owner);
        return true;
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
