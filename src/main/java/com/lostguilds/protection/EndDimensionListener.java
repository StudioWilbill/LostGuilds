package com.lostguilds.protection;

import com.lostguilds.LostGuildsPlugin;
import com.lostguilds.visual.VisualManager;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.entity.EntityPortalEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerPortalEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.inventory.ItemStack;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public final class EndDimensionListener implements Listener {
    private static final long NOTIFY_COOLDOWN_MS = 3000L;

    private final LostGuildsPlugin plugin;
    private final VisualManager visualManager;
    private final Map<UUID, Long> notifyCooldowns = new ConcurrentHashMap<>();

    public EndDimensionListener(LostGuildsPlugin plugin, VisualManager visualManager) {
        this.plugin = plugin;
        this.visualManager = visualManager;
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onPlayerInteract(PlayerInteractEvent event) {
        if (isEndEnabled() || event.getAction() != Action.RIGHT_CLICK_BLOCK) {
            return;
        }
        Block block = event.getClickedBlock();
        if (block == null || block.getType() != Material.END_PORTAL_FRAME) {
            return;
        }
        ItemStack item = event.getItem();
        if (item == null || item.getType() != Material.ENDER_EYE) {
            return;
        }
        event.setCancelled(true);
        notifyDisabled(event.getPlayer());
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onPlayerPortal(PlayerPortalEvent event) {
        if (isEndEnabled()) {
            return;
        }
        if (event.getCause() == PlayerTeleportEvent.TeleportCause.END_PORTAL
                || event.getCause() == PlayerTeleportEvent.TeleportCause.END_GATEWAY
                || isEndWorld(event.getTo() != null ? event.getTo().getWorld() : null)) {
            event.setCancelled(true);
            notifyDisabled(event.getPlayer());
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onEntityPortal(EntityPortalEvent event) {
        if (isEndEnabled()) {
            return;
        }
        if (event.getTo() != null && isEndWorld(event.getTo().getWorld())) {
            event.setCancelled(true);
        }
    }

    @EventHandler
    public void onPlayerQuit(PlayerQuitEvent event) {
        notifyCooldowns.remove(event.getPlayer().getUniqueId());
    }

    private boolean isEndEnabled() {
        return plugin.getConfig().getBoolean("dimensions.end", false);
    }

    private boolean isEndWorld(World world) {
        return world != null && world.getEnvironment() == World.Environment.THE_END;
    }

    private void notifyDisabled(Player player) {
        long now = System.currentTimeMillis();
        Long last = notifyCooldowns.get(player.getUniqueId());
        if (last != null && now - last < NOTIFY_COOLDOWN_MS) {
            return;
        }
        notifyCooldowns.put(player.getUniqueId(), now);
        player.sendActionBar(visualManager.colorize("&cO The End está desativado no momento!"));
    }
}
