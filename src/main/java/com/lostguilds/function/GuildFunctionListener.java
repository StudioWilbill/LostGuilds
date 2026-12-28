package com.lostguilds.function;

import com.lostguilds.LostGuildsPlugin;
import com.lostguilds.model.Guild;
import com.lostguilds.model.GuildFunction;
import com.lostguilds.model.GuildMember;
import com.lostguilds.service.GuildManager;
import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Tag;
import org.bukkit.block.Block;
import org.bukkit.block.BlockState;
import org.bukkit.block.BrewingStand;
import org.bukkit.block.data.Ageable;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.inventory.BrewingStandFuelEvent;
import org.bukkit.event.inventory.InventoryOpenEvent;
import org.bukkit.event.inventory.PrepareAnvilEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

public final class GuildFunctionListener implements Listener {
    private static final Map<Material, Material> FARMER_CROPS = new EnumMap<>(Material.class);
    private static final Map<Material, Material> MINER_ORES = new EnumMap<>(Material.class);
    private static final Set<EntityType> HUNTER_ANIMALS = EnumSet.of(
            EntityType.COW,
            EntityType.MOOSHROOM,
            EntityType.PIG,
            EntityType.SHEEP,
            EntityType.CHICKEN,
            EntityType.RABBIT
    );
    private static final Set<Material> HUNTER_BASIC_DROPS = EnumSet.of(
            Material.BEEF,
            Material.COOKED_BEEF,
            Material.PORKCHOP,
            Material.COOKED_PORKCHOP,
            Material.MUTTON,
            Material.COOKED_MUTTON,
            Material.CHICKEN,
            Material.COOKED_CHICKEN,
            Material.RABBIT,
            Material.COOKED_RABBIT,
            Material.LEATHER,
            Material.RABBIT_HIDE,
            Material.FEATHER
    );

    static {
        FARMER_CROPS.put(Material.WHEAT, Material.WHEAT);
        FARMER_CROPS.put(Material.CARROTS, Material.CARROT);
        FARMER_CROPS.put(Material.POTATOES, Material.POTATO);
        FARMER_CROPS.put(Material.BEETROOTS, Material.BEETROOT);
        FARMER_CROPS.put(Material.NETHER_WART, Material.NETHER_WART);

        MINER_ORES.put(Material.COAL_ORE, Material.COAL);
        MINER_ORES.put(Material.DEEPSLATE_COAL_ORE, Material.COAL);
        MINER_ORES.put(Material.IRON_ORE, Material.RAW_IRON);
        MINER_ORES.put(Material.DEEPSLATE_IRON_ORE, Material.RAW_IRON);
        MINER_ORES.put(Material.COPPER_ORE, Material.RAW_COPPER);
        MINER_ORES.put(Material.DEEPSLATE_COPPER_ORE, Material.RAW_COPPER);
        MINER_ORES.put(Material.GOLD_ORE, Material.RAW_GOLD);
        MINER_ORES.put(Material.DEEPSLATE_GOLD_ORE, Material.RAW_GOLD);
        MINER_ORES.put(Material.NETHER_GOLD_ORE, Material.GOLD_NUGGET);
        MINER_ORES.put(Material.REDSTONE_ORE, Material.REDSTONE);
        MINER_ORES.put(Material.DEEPSLATE_REDSTONE_ORE, Material.REDSTONE);
        MINER_ORES.put(Material.LAPIS_ORE, Material.LAPIS_LAZULI);
        MINER_ORES.put(Material.DEEPSLATE_LAPIS_ORE, Material.LAPIS_LAZULI);
        MINER_ORES.put(Material.EMERALD_ORE, Material.EMERALD);
        MINER_ORES.put(Material.DEEPSLATE_EMERALD_ORE, Material.EMERALD);
        MINER_ORES.put(Material.NETHER_QUARTZ_ORE, Material.QUARTZ);
    }

    private final LostGuildsPlugin plugin;
    private final GuildManager guildManager;
    private final GuildFunctionService functionService;
    private final NamespacedKey placedOresKey;
    private final NamespacedKey lastBrewerKey;

    public GuildFunctionListener(LostGuildsPlugin plugin, GuildManager guildManager, GuildFunctionService functionService) {
        this.plugin = plugin;
        this.guildManager = guildManager;
        this.functionService = functionService;
        this.placedOresKey = new NamespacedKey(plugin, "placed_ores");
        this.lastBrewerKey = new NamespacedKey(plugin, "last_brewer");
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onFallDamage(EntityDamageEvent event) {
        if (!functionService.isEnabled() || event.getCause() != EntityDamageEvent.DamageCause.FALL) {
            return;
        }
        if (!(event.getEntity() instanceof Player player)) {
            return;
        }
        if (functionService.getPlayerFunction(player) != GuildFunction.BUILDER) {
            return;
        }
        if (functionService.getOwnBaseAt(player, player.getLocation()).isEmpty()) {
            return;
        }
        double reduction = clampRate(plugin.getConfig().getDouble("guild-functions.builder-fall-reduction", 0.50));
        if (reduction > 0.0) {
            event.setDamage(event.getDamage() * (1.0 - reduction));
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onEntityDamageByEntity(EntityDamageByEntityEvent event) {
        if (!functionService.isEnabled()) {
            return;
        }
        Player attacker = resolvePlayerAttacker(event.getDamager());
        Entity target = event.getEntity();

        if (attacker != null && target instanceof Player victim && !attacker.getUniqueId().equals(victim.getUniqueId())) {
            functionService.markAlchemistPvp(attacker.getUniqueId());
            functionService.markAlchemistPvp(victim.getUniqueId());
            return;
        }

        if (attacker != null && target instanceof LivingEntity && !(target instanceof Player)) {
            if (functionService.getPlayerFunction(attacker) == GuildFunction.HUNTER
                    && functionService.getOwnBaseAt(attacker, attacker.getLocation()).isPresent()) {
                double bonus = Math.max(0.0, plugin.getConfig().getDouble("guild-functions.hunter-pve-bonus", 0.20));
                if (bonus > 0.0) {
                    event.setDamage(event.getDamage() * (1.0 + bonus));
                }
            }
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBlockPlace(BlockPlaceEvent event) {
        Block block = event.getBlock();
        if (MINER_ORES.containsKey(block.getType())) {
            markPlacedOre(block);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onBlockBreak(BlockBreakEvent event) {
        Block block = event.getBlock();
        Material type = block.getType();
        boolean wasPlacedOre = MINER_ORES.containsKey(type) && unmarkPlacedOre(block);

        if (!functionService.isEnabled()) {
            return;
        }

        Player player = event.getPlayer();
        GuildFunction function = functionService.getPlayerFunction(player);
        if (function != GuildFunction.FARMER && function != GuildFunction.MINER) {
            return;
        }

        if (functionService.getOwnBaseAt(player, block.getLocation()).isEmpty()) {
            return;
        }

        if (function == GuildFunction.FARMER) {
            Material extraCrop = FARMER_CROPS.get(type);
            if (extraCrop != null && block.getBlockData() instanceof Ageable ageable
                    && ageable.getAge() >= ageable.getMaximumAge()) {
                double chance = clampRate(plugin.getConfig().getDouble("guild-functions.farmer-extra-drop-chance", 0.20));
                if (chance > 0.0 && ThreadLocalRandom.current().nextDouble() < chance) {
                    block.getWorld().dropItemNaturally(block.getLocation().add(0.5, 0.5, 0.5), new ItemStack(extraCrop, 1));
                }
            }
            return;
        }

        if (wasPlacedOre) {
            return;
        }
        Material extraOre = MINER_ORES.get(type);
        if (extraOre == null) {
            return;
        }
        ItemStack tool = player.getInventory().getItemInMainHand();
        if (tool.containsEnchantment(Enchantment.SILK_TOUCH)) {
            return;
        }
        double chance = clampRate(plugin.getConfig().getDouble("guild-functions.miner-extra-drop-chance", 0.15));
        if (chance > 0.0 && ThreadLocalRandom.current().nextDouble() < chance) {
            block.getWorld().dropItemNaturally(block.getLocation().add(0.5, 0.5, 0.5), new ItemStack(extraOre, 1));
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onEntityDeath(EntityDeathEvent event) {
        if (!functionService.isEnabled()) {
            return;
        }
        LivingEntity entity = event.getEntity();
        if (!HUNTER_ANIMALS.contains(entity.getType())) {
            return;
        }
        Player killer = entity.getKiller();
        if (killer == null || functionService.getPlayerFunction(killer) != GuildFunction.HUNTER) {
            return;
        }
        if (functionService.getOwnBaseAt(killer, entity.getLocation()).isEmpty()) {
            return;
        }
        double chance = clampRate(plugin.getConfig().getDouble("guild-functions.hunter-extra-drop-chance", 0.20));
        if (chance <= 0.0 || ThreadLocalRandom.current().nextDouble() >= chance) {
            return;
        }
        for (ItemStack drop : new ArrayList<>(event.getDrops())) {
            if (drop != null && isBasicAnimalDrop(drop.getType())) {
                event.getDrops().add(new ItemStack(drop.getType(), 1));
            }
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPlayerInteractBrewingStand(PlayerInteractEvent event) {
        if (event.getAction() != Action.RIGHT_CLICK_BLOCK || event.getClickedBlock() == null) {
            return;
        }
        Block block = event.getClickedBlock();
        if (block.getType() != Material.BREWING_STAND) {
            return;
        }
        saveLastBrewer(block, event.getPlayer().getUniqueId());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onInventoryOpen(InventoryOpenEvent event) {
        if (!(event.getPlayer() instanceof Player player)) {
            return;
        }
        if (event.getInventory().getHolder() instanceof BrewingStand stand) {
            saveLastBrewer(stand.getBlock(), player.getUniqueId());
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBrewingStandFuel(BrewingStandFuelEvent event) {
        if (!functionService.isEnabled()) {
            return;
        }
        Block block = event.getBlock();
        Optional<Guild> ownerOpt = guildManager.getGuildProtecting(
                block.getWorld().getName(),
                block.getX(),
                block.getZ()
        );
        if (ownerOpt.isEmpty()) {
            return;
        }
        Guild guild = ownerOpt.get();
        if (!isAlchemistFuelEligible(block, guild)) {
            return;
        }
        double chance = clampRate(plugin.getConfig().getDouble("guild-functions.alchemist-blaze-save-chance", 0.25));
        if (chance > 0.0 && ThreadLocalRandom.current().nextDouble() < chance) {
            event.setConsuming(false);
        }
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onPrepareAnvil(PrepareAnvilEvent event) {
        if (!functionService.isEnabled()) {
            return;
        }
        if (!(event.getView().getPlayer() instanceof Player player)) {
            return;
        }
        if (functionService.getPlayerFunction(player) != GuildFunction.BLACKSMITH) {
            return;
        }
        Location anvilLoc = event.getInventory().getLocation();
        Location checkLoc = anvilLoc != null ? anvilLoc : player.getLocation();
        if (functionService.getOwnBaseAt(player, checkLoc).isEmpty()) {
            return;
        }
        int cost = event.getView().getRepairCost();
        if (cost <= 1) {
            return;
        }
        double discount = clampRate(plugin.getConfig().getDouble("guild-functions.blacksmith-anvil-discount", 0.20));
        if (discount <= 0.0) {
            return;
        }
        int discounted = Math.max(1, (int) Math.ceil(cost * (1.0 - discount)));
        if (discounted < cost) {
            event.getView().setRepairCost(discounted);
        }
    }

    @EventHandler
    public void onPlayerQuit(PlayerQuitEvent event) {
        functionService.handlePlayerQuit(event.getPlayer().getUniqueId());
    }

    private boolean isAlchemistFuelEligible(Block block, Guild guild) {
        UUID lastBrewer = readLastBrewer(block);
        if (lastBrewer != null) {
            Optional<GuildMember> member = guild.getMember(lastBrewer);
            return member.isPresent() && member.get().getFunctionRole() == GuildFunction.ALCHEMIST;
        }
        for (GuildMember member : guild.getMembers()) {
            if (member.getFunctionRole() != GuildFunction.ALCHEMIST) {
                continue;
            }
            Player online = Bukkit.getPlayer(member.getUuid());
            if (online != null && online.isOnline() && functionService.getOwnBaseAt(online, online.getLocation()).isPresent()) {
                return true;
            }
        }
        return false;
    }

    private void saveLastBrewer(Block block, UUID playerUuid) {
        BlockState state = block.getState();
        if (state instanceof BrewingStand stand) {
            stand.getPersistentDataContainer().set(lastBrewerKey, PersistentDataType.STRING, playerUuid.toString());
            stand.update();
        }
    }

    private UUID readLastBrewer(Block block) {
        BlockState state = block.getState();
        if (!(state instanceof BrewingStand stand)) {
            return null;
        }
        String raw = stand.getPersistentDataContainer().get(lastBrewerKey, PersistentDataType.STRING);
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return UUID.fromString(raw);
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }

    private void markPlacedOre(Block block) {
        Chunk chunk = block.getChunk();
        PersistentDataContainer pdc = chunk.getPersistentDataContainer();
        long packed = packBlockPos(block.getX(), block.getY(), block.getZ());
        long[] existing = pdc.get(placedOresKey, PersistentDataType.LONG_ARRAY);
        if (existing == null) {
            pdc.set(placedOresKey, PersistentDataType.LONG_ARRAY, new long[]{packed});
            return;
        }
        for (long val : existing) {
            if (val == packed) {
                return;
            }
        }
        long[] updated = new long[existing.length + 1];
        System.arraycopy(existing, 0, updated, 0, existing.length);
        updated[existing.length] = packed;
        pdc.set(placedOresKey, PersistentDataType.LONG_ARRAY, updated);
    }

    private boolean unmarkPlacedOre(Block block) {
        Chunk chunk = block.getChunk();
        PersistentDataContainer pdc = chunk.getPersistentDataContainer();
        long[] existing = pdc.get(placedOresKey, PersistentDataType.LONG_ARRAY);
        if (existing == null || existing.length == 0) {
            return false;
        }
        long packed = packBlockPos(block.getX(), block.getY(), block.getZ());
        int foundIndex = -1;
        for (int i = 0; i < existing.length; i++) {
            if (existing[i] == packed) {
                foundIndex = i;
                break;
            }
        }
        if (foundIndex == -1) {
            return false;
        }
        if (existing.length == 1) {
            pdc.remove(placedOresKey);
        } else {
            long[] updated = new long[existing.length - 1];
            int idx = 0;
            for (int i = 0; i < existing.length; i++) {
                if (i != foundIndex) {
                    updated[idx++] = existing[i];
                }
            }
            pdc.set(placedOresKey, PersistentDataType.LONG_ARRAY, updated);
        }
        return true;
    }

    private static long packBlockPos(int x, int y, int z) {
        long lx = x & 0xFL;
        long lz = z & 0xFL;
        long ly = (y + 2048L) & 0xFFFFL;
        return lx | (lz << 4) | (ly << 8);
    }

    private static Player resolvePlayerAttacker(Entity damager) {
        if (damager instanceof Player player) {
            return player;
        }
        if (damager instanceof Projectile projectile && projectile.getShooter() instanceof Player shooter) {
            return shooter;
        }
        return null;
    }

    private static boolean isBasicAnimalDrop(Material material) {
        return HUNTER_BASIC_DROPS.contains(material) || Tag.WOOL.isTagged(material);
    }

    private static double clampRate(double value) {
        return Math.max(0.0, Math.min(1.0, value));
    }
}
