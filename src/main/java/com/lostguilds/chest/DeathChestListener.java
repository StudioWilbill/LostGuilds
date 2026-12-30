package com.lostguilds.chest;

import com.lostguilds.LostGuildsPlugin;
import com.lostguilds.model.Guild;
import com.lostguilds.model.GuildHome;
import com.lostguilds.service.GuildManager;
import com.lostguilds.visual.VisualManager;
import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.type.Chest;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.inventory.InventoryMoveItemEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.DoubleChestInventory;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;

public final class DeathChestListener implements Listener {
    private static final Set<Material> REPLACEABLE_SPACE = EnumSet.of(
            Material.AIR,
            Material.CAVE_AIR,
            Material.VOID_AIR,
            Material.SHORT_GRASS,
            Material.TALL_GRASS,
            Material.FERN,
            Material.LARGE_FERN,
            Material.DEAD_BUSH
    );

    private static final BlockFace[] HORIZONTAL_FACES = {
            BlockFace.NORTH, BlockFace.SOUTH, BlockFace.EAST, BlockFace.WEST
    };

    private final LostGuildsPlugin plugin;
    private final GuildManager guildManager;
    private final VisualManager visualManager;
    private final NamespacedKey deathChestKey;
    private final NamespacedKey deathChestOwnerKey;
    private final Map<UUID, Location> lastDeathChestLocation = new ConcurrentHashMap<>();

    public DeathChestListener(LostGuildsPlugin plugin, GuildManager guildManager, VisualManager visualManager) {
        this.plugin = plugin;
        this.guildManager = guildManager;
        this.visualManager = visualManager;
        this.deathChestKey = new NamespacedKey(plugin, "death_chest");
        this.deathChestOwnerKey = new NamespacedKey(plugin, "death_chest_owner");
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onPlayerInteract(PlayerInteractEvent event) {
        if (event.getAction() != Action.RIGHT_CLICK_BLOCK || event.getClickedBlock() == null) {
            return;
        }
        Block block = event.getClickedBlock();
        if (block.getType() != Material.CHEST || !(block.getState() instanceof org.bukkit.block.Chest chestState)) {
            return;
        }
        if (!chestState.getPersistentDataContainer().has(deathChestOwnerKey, PersistentDataType.STRING)) {
            return;
        }
        if (!isAuthorized(event.getPlayer(), chestState)) {
            event.setCancelled(true);
            visualManager.send(event.getPlayer(), "&cEste baú de espólio pertence a outro jogador.");
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onBlockBreak(BlockBreakEvent event) {
        Block block = event.getBlock();
        if (block.getType() != Material.CHEST) {
            return;
        }
        if (!(block.getState() instanceof org.bukkit.block.Chest chestState)) {
            return;
        }
        if (!isDeathChest(chestState)) {
            return;
        }
        if (!isAuthorized(event.getPlayer(), chestState)) {
            event.setCancelled(true);
            visualManager.send(event.getPlayer(), "&cApenas o dono pode remover este baú de espólio.");
            return;
        }

        event.setDropItems(false);
        Inventory halfInventory = chestState.getBlockInventory();
        for (ItemStack item : halfInventory.getContents()) {
            if (item != null && !item.getType().isAir() && item.getAmount() > 0) {
                block.getWorld().dropItemNaturally(block.getLocation().add(0.5, 0.5, 0.5), item);
            }
        }
        halfInventory.clear();
        String ownerUuid = chestState.getPersistentDataContainer().get(deathChestOwnerKey, PersistentDataType.STRING);
        if (ownerUuid != null) {
            try {
                lastDeathChestLocation.remove(UUID.fromString(ownerUuid));
            } catch (IllegalArgumentException ignored) {
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onEntityExplode(EntityExplodeEvent event) {
        filterDeathChestsFromExplosion(event.blockList());
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBlockExplode(BlockExplodeEvent event) {
        filterDeathChestsFromExplosion(event.blockList());
    }

    private void filterDeathChestsFromExplosion(List<Block> blocks) {
        blocks.removeIf(block -> block.getType() == Material.CHEST
                && block.getState() instanceof org.bukkit.block.Chest chestState
                && isDeathChest(chestState));
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onInventoryMoveItem(InventoryMoveItemEvent event) {
        if (isDeathChestHolder(event.getSource().getHolder())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onPlayerDeath(PlayerDeathEvent event) {
        if (!plugin.getConfig().getBoolean("death-chest.enabled", true) || event.getKeepInventory()) {
            return;
        }

        Player player = event.getEntity();
        Optional<Guild> guildOpt = guildManager.getGuildOf(player.getUniqueId());
        if (guildOpt.isEmpty()) {
            return;
        }
        Guild guild = guildOpt.get();
        if (!guild.hasHome()) {
            return;
        }

        List<ItemStack> itemsToStore = new ArrayList<>();
        for (ItemStack drop : event.getDrops()) {
            if (drop != null && !drop.getType().isAir() && drop.getAmount() > 0) {
                itemsToStore.add(drop.clone());
            }
        }
        if (itemsToStore.isEmpty()) {
            return;
        }

        GuildHome home = guild.getHome();
        World world = Bukkit.getWorld(home.world());
        if (world == null) {
            handlePlacementFailure(player, event);
            return;
        }

        int searchRadius = Math.max(1, plugin.getConfig().getInt("death-chest.search-radius", 15));
        int heightRange = Math.max(0, plugin.getConfig().getInt("death-chest.search-height-range", 6));

        List<CompletableFuture<Chunk>> pendingChunks = collectUnloadedChunks(player.getUniqueId(), world, home, searchRadius);
        if (pendingChunks.isEmpty()) {
            List<ItemStack> overflow = storeInDeathChest(player, guild, world, home, searchRadius, heightRange, itemsToStore);
            if (overflow == null) {
                handlePlacementFailure(player, event);
                return;
            }
            event.getDrops().clear();
            if (!overflow.isEmpty()) {
                event.getDrops().addAll(overflow);
            }
            return;
        }

        // Chunks unloaded: clear drops now and load chunks asynchronously off the main thread
        event.getDrops().clear();
        Location deathLocation = player.getLocation().clone();
        CompletableFuture.allOf(pendingChunks.toArray(CompletableFuture[]::new)).whenComplete((ignored, err) ->
                Bukkit.getScheduler().runTask(plugin, () -> {
                    if (err != null) {
                        dropItemsAtFallback(player, deathLocation, itemsToStore);
                        return;
                    }
                    List<ItemStack> overflow = storeInDeathChest(player, guild, world, home, searchRadius, heightRange, itemsToStore);
                    if (overflow == null) {
                        dropItemsAtFallback(player, deathLocation, itemsToStore);
                        return;
                    }
                    if (!overflow.isEmpty()) {
                        for (ItemStack item : overflow) {
                            deathLocation.getWorld().dropItemNaturally(deathLocation, item);
                        }
                    }
                })
        );
    }

    /**
     * Returns null if no chest could be reused or placed; otherwise returns overflow items (usually empty).
     */
    private List<ItemStack> storeInDeathChest(
            Player player,
            Guild guild,
            World world,
            GuildHome home,
            int searchRadius,
            int heightRange,
            List<ItemStack> itemsToStore
    ) {
        Optional<org.bukkit.block.Chest> existingChestOpt = findExistingDeathChest(player.getUniqueId(), world, home, searchRadius, heightRange);
        if (existingChestOpt.isPresent()) {
            org.bukkit.block.Chest existingChest = existingChestOpt.get();
            Inventory chestInventory = existingChest.getInventory();
            Map<Integer, ItemStack> overflow = chestInventory.addItem(itemsToStore.toArray(ItemStack[]::new));

            Block anchor = existingChest.getBlock();
            lastDeathChestLocation.put(player.getUniqueId(), anchor.getLocation());
            if (player.isOnline()) {
                visualManager.send(player, "&aSeus itens foram guardados no seu baú de recuperação existente em &fX: "
                        + anchor.getX() + ", Y: " + anchor.getY() + ", Z: " + anchor.getZ()
                        + " (" + world.getName() + ")&a.");
            }

            if (plugin.getConfig().getBoolean("death-chest.notify-guild", true)) {
                visualManager.notifyGuild(
                        guild,
                        "&eOs novos itens de &f" + player.getName() + " &eforam guardados no baú de recuperação da base (&f"
                                + anchor.getX() + ", " + anchor.getY() + ", " + anchor.getZ() + "&e).",
                        player.getUniqueId()
                );
            }
            return new ArrayList<>(overflow.values());
        }

        Optional<ChestPlacement> placementOpt = findDoubleChestSpot(world, home, searchRadius, heightRange);
        if (placementOpt.isEmpty()) {
            placementOpt = findHighestFallbackSpot(world, home);
        }

        if (placementOpt.isEmpty()) {
            return null;
        }

        ChestPlacement placement = placementOpt.get();
        placeDoubleChest(placement, player, guild);
        lastDeathChestLocation.put(player.getUniqueId(), placement.first().getLocation());

        org.bukkit.block.Chest chestState = (org.bukkit.block.Chest) placement.first().getState();
        Inventory chestInventory = chestState.getInventory();
        plugin.getLogger().info("Baú de recuperação criado em " + placement.first().getX() + ", "
                + placement.first().getY() + ", " + placement.first().getZ()
                + " (slots: " + chestInventory.getSize()
                + ", DoubleChestInventory: " + (chestInventory instanceof DoubleChestInventory) + ").");
        Map<Integer, ItemStack> overflow = chestInventory.addItem(itemsToStore.toArray(ItemStack[]::new));

        Block anchor = placement.first();
        if (player.isOnline()) {
            visualManager.send(player, "&aSeu baú de recuperação foi criado na base em &fX: "
                    + anchor.getX() + ", Y: " + anchor.getY() + ", Z: " + anchor.getZ()
                    + " (" + world.getName() + ")&a.");
        }

        if (plugin.getConfig().getBoolean("death-chest.notify-guild", true)) {
            visualManager.notifyGuild(
                    guild,
                    "&eO baú de recuperação de &f" + player.getName() + " &efoi criado na base (&f"
                            + anchor.getX() + ", " + anchor.getY() + ", " + anchor.getZ() + "&e).",
                    player.getUniqueId()
            );
        }
        return new ArrayList<>(overflow.values());
    }

    private void dropItemsAtFallback(Player player, Location deathLocation, List<ItemStack> itemsToStore) {
        if (plugin.getConfig().getBoolean("death-chest.fallback-to-normal-drop", true)) {
            if (deathLocation.getWorld() != null) {
                for (ItemStack item : itemsToStore) {
                    deathLocation.getWorld().dropItemNaturally(deathLocation, item);
                }
            }
            if (player.isOnline()) {
                visualManager.send(player, "&eNão foi encontrado espaço livre na base para o baú de recuperação. Seus itens foram dropados no local da morte.");
            }
        } else if (player.isOnline()) {
            visualManager.send(player, "&cNão foi encontrado espaço livre na base para o baú de recuperação.");
        }
    }

    private List<CompletableFuture<Chunk>> collectUnloadedChunks(UUID playerUuid, World world, GuildHome home, int searchRadius) {
        Set<Long> seen = new java.util.HashSet<>();
        List<CompletableFuture<Chunk>> pending = new ArrayList<>();

        int minChunkX = (home.x() - searchRadius - 1) >> 4;
        int maxChunkX = (home.x() + searchRadius + 1) >> 4;
        int minChunkZ = (home.z() - searchRadius - 1) >> 4;
        int maxChunkZ = (home.z() + searchRadius + 1) >> 4;

        for (int cx = minChunkX; cx <= maxChunkX; cx++) {
            for (int cz = minChunkZ; cz <= maxChunkZ; cz++) {
                enqueueChunkIfUnloaded(world, cx, cz, seen, pending);
            }
        }

        Location cached = lastDeathChestLocation.get(playerUuid);
        if (cached != null && cached.getWorld() != null && cached.getWorld().equals(world)) {
            enqueueChunkIfUnloaded(world, cached.getBlockX() >> 4, cached.getBlockZ() >> 4, seen, pending);
        }
        return pending;
    }

    private void enqueueChunkIfUnloaded(World world, int cx, int cz, Set<Long> seen, List<CompletableFuture<Chunk>> pending) {
        long key = (((long) cx) << 32) ^ (cz & 0xffffffffL);
        if (!seen.add(key)) {
            return;
        }
        if (!world.isChunkLoaded(cx, cz)) {
            pending.add(world.getChunkAtAsync(cx, cz));
        }
    }

    private void handlePlacementFailure(Player player, PlayerDeathEvent event) {
        if (plugin.getConfig().getBoolean("death-chest.fallback-to-normal-drop", true)) {
            visualManager.send(player, "&eNão foi encontrado espaço livre na base para o baú de recuperação. Seus itens foram dropados no local da morte.");
        } else {
            event.getDrops().clear();
            visualManager.send(player, "&cNão foi encontrado espaço livre na base para o baú de recuperação.");
        }
    }

    private Optional<org.bukkit.block.Chest> findExistingDeathChest(UUID ownerUuid, World world, GuildHome home, int searchRadius, int heightRange) {
        String expectedOwner = ownerUuid.toString();
        Location cached = lastDeathChestLocation.get(ownerUuid);
        if (cached != null && cached.getWorld() != null && cached.getWorld().equals(world)) {
            Block cachedBlock = cached.getBlock();
            if (isOwnedDeathChest(cachedBlock, expectedOwner)) {
                return Optional.of((org.bukkit.block.Chest) cachedBlock.getState());
            }
            lastDeathChestLocation.remove(ownerUuid);
        }

        int minY = Math.max(world.getMinHeight(), home.y() - heightRange);
        int maxY = Math.min(world.getMaxHeight() - 1, home.y() + heightRange);
        for (int dx = -searchRadius; dx <= searchRadius; dx++) {
            for (int dz = -searchRadius; dz <= searchRadius; dz++) {
                int x = home.x() + dx;
                int z = home.z() + dz;
                for (int y = minY; y <= maxY; y++) {
                    Block block = world.getBlockAt(x, y, z);
                    if (isOwnedDeathChest(block, expectedOwner)) {
                        lastDeathChestLocation.put(ownerUuid, block.getLocation());
                        return Optional.of((org.bukkit.block.Chest) block.getState());
                    }
                }
            }
        }
        return Optional.empty();
    }

    private boolean isOwnedDeathChest(Block block, String expectedOwnerUuid) {
        if (block.getType() != Material.CHEST || !(block.getState() instanceof org.bukkit.block.Chest chestState)) {
            return false;
        }
        String owner = chestState.getPersistentDataContainer().get(deathChestOwnerKey, PersistentDataType.STRING);
        return expectedOwnerUuid.equals(owner);
    }

    private Optional<ChestPlacement> findDoubleChestSpot(World world, GuildHome home, int radius, int heightRange) {
        // Search outward from radius 1..radius, then radius 0 as last resort in-place
        for (int r = 1; r <= radius; r++) {
            Optional<ChestPlacement> found = searchRing(world, home, r, heightRange);
            if (found.isPresent()) {
                return found;
            }
        }
        return searchRing(world, home, 0, heightRange);
    }

    private Optional<ChestPlacement> searchRing(World world, GuildHome home, int r, int heightRange) {
        for (int dx = -r; dx <= r; dx++) {
            for (int dz = -r; dz <= r; dz++) {
                if (Math.max(Math.abs(dx), Math.abs(dz)) != r) {
                    continue;
                }
                int x = home.x() + dx;
                int z = home.z() + dz;
                Optional<ChestPlacement> found = searchVerticalColumn(world, x, home.y(), z, heightRange);
                if (found.isPresent()) {
                    return found;
                }
            }
        }
        return Optional.empty();
    }

    private Optional<ChestPlacement> searchVerticalColumn(World world, int x, int baseY, int z, int heightRange) {
        for (int step = 0; step <= heightRange; step++) {
            Optional<ChestPlacement> atUp = tryAtPosition(world, x, baseY + step, z);
            if (atUp.isPresent()) {
                return atUp;
            }
            if (step > 0) {
                Optional<ChestPlacement> atDown = tryAtPosition(world, x, baseY - step, z);
                if (atDown.isPresent()) {
                    return atDown;
                }
            }
        }
        return Optional.empty();
    }

    private Optional<ChestPlacement> findHighestFallbackSpot(World world, GuildHome home) {
        int x = home.x();
        int z = home.z();
        int y = world.getHighestBlockYAt(x, z) + 1;
        return tryAtPosition(world, x, y, z);
    }

    private Optional<ChestPlacement> tryAtPosition(World world, int x, int y, int z) {
        if (y <= world.getMinHeight() || y >= world.getMaxHeight() - 1) {
            return Optional.empty();
        }

        Block first = world.getBlockAt(x, y, z);

        // Pair along X axis: loc1 = (x, y, z) [-X = RIGHT] and loc2 = (x + 1, y, z) [+X = LEFT], facing SOUTH
        Block east = world.getBlockAt(x + 1, y, z);
        if (canPlaceDoubleChest(first, east)) {
            return Optional.of(new ChestPlacement(first, east, BlockFace.SOUTH));
        }

        // Pair along Z axis: loc1 = (x, y, z) [-Z = RIGHT] and loc2 = (x, y, z + 1) [+Z = LEFT], facing WEST
        Block south = world.getBlockAt(x, y, z + 1);
        if (canPlaceDoubleChest(first, south)) {
            return Optional.of(new ChestPlacement(first, south, BlockFace.WEST));
        }

        return Optional.empty();
    }

    private boolean canPlaceDoubleChest(Block b1, Block b2) {
        return isValidSingleSpot(b1) && isValidSingleSpot(b2);
    }

    private boolean isValidSingleSpot(Block block) {
        if (!REPLACEABLE_SPACE.contains(block.getType())) {
            return false;
        }
        Block below = block.getRelative(BlockFace.DOWN);
        Material belowType = below.getType();
        if (!belowType.isSolid() || below.isLiquid() || isChestMaterial(belowType)) {
            return false;
        }
        Block above = block.getRelative(BlockFace.UP);
        if (above.getType().isOccluding()) {
            return false;
        }
        for (BlockFace face : HORIZONTAL_FACES) {
            if (isChestMaterial(block.getRelative(face).getType())) {
                return false;
            }
        }
        return true;
    }

    private boolean isChestMaterial(Material material) {
        return material == Material.CHEST || material == Material.TRAPPED_CHEST;
    }

    private void placeDoubleChest(ChestPlacement placement, Player player, Guild guild) {
        Chest data1 = (Chest) Bukkit.createBlockData(Material.CHEST);
        data1.setFacing(placement.facing());
        data1.setType(Chest.Type.RIGHT);

        Chest data2 = (Chest) Bukkit.createBlockData(Material.CHEST);
        data2.setFacing(placement.facing());
        data2.setType(Chest.Type.LEFT);

        placement.first().setBlockData(data1, false);
        placement.second().setBlockData(data2, false);

        net.kyori.adventure.text.Component customName = buildChestTitle(player, guild);
        applyDeathChestState(placement.first(), player, customName);
        applyDeathChestState(placement.second(), player, customName);
    }

    private net.kyori.adventure.text.Component buildChestTitle(Player player, Guild guild) {
        String rawName = plugin.getConfig().getString("death-chest.custom-name", "&6Espólio de {player}");
        if (rawName == null || rawName.isBlank()) {
            return null;
        }
        String guildColor = guild.getColor().getLegacyCode();
        String coloredPlayer = guildColor + player.getName();
        String formatted = rawName
                .replace("&f{player}", coloredPlayer)
                .replace("{color}", guildColor)
                .replace("{player}", coloredPlayer);
        return visualManager.colorize(formatted);
    }

    private void applyDeathChestState(Block block, Player owner, net.kyori.adventure.text.Component customName) {
        if (block.getState() instanceof org.bukkit.block.Chest chestState) {
            chestState.getPersistentDataContainer().set(deathChestKey, PersistentDataType.BYTE, (byte) 1);
            chestState.getPersistentDataContainer().set(
                    deathChestOwnerKey,
                    PersistentDataType.STRING,
                    owner.getUniqueId().toString()
            );
            if (customName != null) {
                chestState.customName(customName);
            }
            chestState.update(true, false);
        }
    }

    private boolean isDeathChestHolder(InventoryHolder holder) {
        if (holder instanceof org.bukkit.block.Chest chestState) {
            return isDeathChest(chestState);
        }
        if (holder instanceof org.bukkit.block.DoubleChest doubleChest) {
            return (doubleChest.getLeftSide() instanceof org.bukkit.block.Chest left && isDeathChest(left))
                    || (doubleChest.getRightSide() instanceof org.bukkit.block.Chest right && isDeathChest(right));
        }
        return false;
    }

    private boolean isDeathChest(org.bukkit.block.Chest chestState) {
        var pdc = chestState.getPersistentDataContainer();
        return pdc.has(deathChestKey, PersistentDataType.BYTE)
                || pdc.has(deathChestOwnerKey, PersistentDataType.STRING);
    }

    private boolean isAuthorized(Player player, org.bukkit.block.Chest chestState) {
        String ownerUuid = chestState.getPersistentDataContainer().get(deathChestOwnerKey, PersistentDataType.STRING);
        if (ownerUuid == null || ownerUuid.isBlank()) {
            return true;
        }
        if (player.getUniqueId().toString().equals(ownerUuid)) {
            return true;
        }
        return plugin.getConfig().getBoolean("death-chest.allow-admin-bypass", false)
                && player.hasPermission("lostguilds.admin");
    }

    private record ChestPlacement(Block first, Block second, BlockFace facing) {
    }
}
