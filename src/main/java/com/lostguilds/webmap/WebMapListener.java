package com.lostguilds.webmap;

import org.bukkit.Chunk;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockBurnEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.player.PlayerBucketEmptyEvent;
import org.bukkit.event.player.PlayerBucketFillEvent;
import org.bukkit.event.world.ChunkLoadEvent;
import org.bukkit.event.world.StructureGrowEvent;

import java.util.List;

public final class WebMapListener implements Listener {
    private final WebMapServer webMapServer;

    public WebMapListener(WebMapServer webMapServer) {
        this.webMapServer = webMapServer;
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onChunkLoad(ChunkLoadEvent event) {
        if (!canRenderTerrain()) {
            return;
        }
        Chunk chunk = event.getChunk();
        World world = chunk.getWorld();
        boolean isNether = world.getEnvironment() == World.Environment.NETHER;
        webMapServer.getTileRenderer().queueChunkRender(
                chunk.getChunkSnapshot(true, false, false),
                world.getMinHeight(),
                world.getMaxHeight(),
                isNether
        );
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBlockPlace(BlockPlaceEvent event) {
        markBlockDirty(event.getBlock());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBlockBreak(BlockBreakEvent event) {
        markBlockDirty(event.getBlock());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBucketEmpty(PlayerBucketEmptyEvent event) {
        markBlockDirty(event.getBlock());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBucketFill(PlayerBucketFillEvent event) {
        markBlockDirty(event.getBlock());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBlockBurn(BlockBurnEvent event) {
        markBlockDirty(event.getBlock());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBlockExplode(BlockExplodeEvent event) {
        markBlockListDirty(event.blockList());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onEntityExplode(EntityExplodeEvent event) {
        markBlockListDirty(event.blockList());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onStructureGrow(StructureGrowEvent event) {
        if (!canRenderTerrain()) return;
        event.getBlocks().forEach(state ->
                webMapServer.markChunkDirty(
                        state.getWorld().getName(),
                        state.getX() >> 4,
                        state.getZ() >> 4
                )
        );
    }

    private void markBlockDirty(Block block) {
        if (!canRenderTerrain() || block == null) return;
        webMapServer.markChunkDirty(
                block.getWorld().getName(),
                block.getX() >> 4,
                block.getZ() >> 4
        );
    }

    private void markBlockListDirty(List<Block> blocks) {
        if (!canRenderTerrain() || blocks == null || blocks.isEmpty()) return;
        for (Block block : blocks) {
            webMapServer.markChunkDirty(
                    block.getWorld().getName(),
                    block.getX() >> 4,
                    block.getZ() >> 4
            );
        }
    }

    private boolean canRenderTerrain() {
        return webMapServer.isRunning() && webMapServer.getSettings().renderTerrain();
    }
}
