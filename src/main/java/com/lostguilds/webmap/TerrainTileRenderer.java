package com.lostguilds.webmap;

import org.bukkit.ChunkSnapshot;
import org.bukkit.Material;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.logging.Level;
import java.util.logging.Logger;

public final class TerrainTileRenderer {
    public static final int TILE_SIZE = 256;
    public static final int CHUNKS_PER_TILE = 16;

    private record PendingChunk(ChunkSnapshot snapshot, int minHeight, int maxHeight, boolean isNether) {
    }

    private final File tilesDir;
    private final Logger logger;
    private final ExecutorService executor;
    private final Map<String, BufferedImage> tileCache = new ConcurrentHashMap<>();
    private final Set<String> dirtyTiles = ConcurrentHashMap.newKeySet();
    private final ConcurrentLinkedQueue<PendingChunk> chunkQueue = new ConcurrentLinkedQueue<>();
    private final Set<String> queuedChunkKeys = ConcurrentHashMap.newKeySet();
    private final AtomicLong terrainRevision = new AtomicLong(1L);

    private volatile int maxZoomLevel = 3;

    public TerrainTileRenderer(File dataFolder, Logger logger) {
        this.tilesDir = new File(dataFolder, "webmap/tiles");
        this.logger = logger;
        this.executor = Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, "LostGuilds-Map-Renderer");
            t.setDaemon(true);
            return t;
        });
    }

    public void setMaxZoomLevel(int maxZoomLevel) {
        this.maxZoomLevel = Math.max(0, Math.min(4, maxZoomLevel));
    }

    public long getTerrainRevision() {
        return terrainRevision.get();
    }

    public void queueChunkRender(ChunkSnapshot snapshot, int minHeight, int maxHeight, boolean isNether) {
        if (snapshot == null || executor.isShutdown()) {
            return;
        }
        String chunkKey = snapshot.getWorldName() + "|" + snapshot.getX() + "|" + snapshot.getZ();
        if (!queuedChunkKeys.add(chunkKey)) {
            return;
        }
        chunkQueue.offer(new PendingChunk(snapshot, minHeight, maxHeight, isNether));
    }


    public void processQueuedBatch(int maxChunks) {
        if (chunkQueue.isEmpty() || executor.isShutdown()) {
            return;
        }
        int count = Math.max(1, maxChunks);
        executor.execute(() -> {
            for (int i = 0; i < count; i++) {
                PendingChunk next = chunkQueue.poll();
                if (next == null) break;
                ChunkSnapshot snap = next.snapshot();
                queuedChunkKeys.remove(snap.getWorldName() + "|" + snap.getX() + "|" + snap.getZ());
                renderChunk(snap, next.minHeight(), next.maxHeight(), next.isNether());
            }
        });
    }

    public void flushDirtyTilesAsync() {
        if (dirtyTiles.isEmpty() || executor.isShutdown()) {
            return;
        }
        executor.execute(this::flushDirtyTilesSync);
    }


    public Map<Integer, List<String>> getAvailableTilesByZoom(String worldName) {
        Map<Integer, Set<String>> grouped = new HashMap<>();
        for (int z = 0; z <= maxZoomLevel; z++) {
            grouped.put(z, new HashSet<>());
        }
        if (worldName == null || worldName.isBlank()) {
            return toListMap(grouped);
        }

        String prefix = worldName + "|";
        for (String key : tileCache.keySet()) {
            if (!key.startsWith(prefix)) continue;
            String[] parts = key.split("\\|", 4);
            if (parts.length == 4) {
                int z = Integer.parseInt(parts[1]);
                if (z <= maxZoomLevel) {
                    grouped.computeIfAbsent(z, ignored -> new HashSet<>()).add(parts[2] + "_" + parts[3]);
                }
            }
        }

        File worldDir = new File(tilesDir, worldName);
        if (worldDir.isDirectory()) {
            // Zoom 0 legacy or z0 folder
            scanTileFolder(worldDir, grouped.get(0));
            for (int z = 0; z <= maxZoomLevel; z++) {
                File zDir = new File(worldDir, "z" + z);
                if (zDir.isDirectory()) {
                    scanTileFolder(zDir, grouped.computeIfAbsent(z, ignored -> new HashSet<>()));
                }
            }
        }
        return toListMap(grouped);
    }

    public byte[] getTilePng(String worldName, int zoom, int rx, int rz) {
        if (worldName == null || worldName.contains("..") || worldName.contains("/") || worldName.contains("\\")) {
            return null;
        }
        if (zoom < 0 || zoom > maxZoomLevel) {
            return null;
        }
        String key = tileKey(worldName, zoom, rx, rz);
        BufferedImage cached = tileCache.get(key);
        if (cached != null) {
            return encodePng(cached);
        }
        File file = tileFile(worldName, zoom, rx, rz);
        if (!file.isFile() && zoom == 0) {
            // Backwards compatibility with flat world/rx_rz.png
            File legacy = new File(new File(tilesDir, worldName), rx + "_" + rz + ".png");
            if (legacy.isFile()) {
                file = legacy;
            }
        }
        if (!file.isFile()) {
            return null;
        }
        try {
            BufferedImage loaded = ImageIO.read(file);
            if (loaded != null) {
                tileCache.put(key, loaded);
                return encodePng(loaded);
            }
        } catch (IOException ex) {
            logger.log(Level.WARNING, "Falha ao ler tile de mapa: " + file.getName(), ex);
        }
        return null;
    }

    public void shutdown() {
        if (!executor.isShutdown()) {
            executor.execute(() -> {
                while (!chunkQueue.isEmpty()) {
                    PendingChunk next = chunkQueue.poll();
                    if (next == null) break;
                    renderChunk(next.snapshot(), next.minHeight(), next.maxHeight(), next.isNether());
                }
                flushDirtyTilesSync();
            });
            executor.shutdown();
            try {
                executor.awaitTermination(5, TimeUnit.SECONDS);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
            }
        }
    }

    private void renderChunk(ChunkSnapshot snapshot, int minHeight, int maxHeight, boolean isNether) {
        String worldName = snapshot.getWorldName();
        int chunkX = snapshot.getX();
        int chunkZ = snapshot.getZ();
        int rx = Math.floorDiv(chunkX, CHUNKS_PER_TILE);
        int rz = Math.floorDiv(chunkZ, CHUNKS_PER_TILE);
        int localChunkX = Math.floorMod(chunkX, CHUNKS_PER_TILE);
        int localChunkZ = Math.floorMod(chunkZ, CHUNKS_PER_TILE);

        String key = tileKey(worldName, 0, rx, rz);
        BufferedImage tile = tileCache.computeIfAbsent(key, k -> loadOrCreateTile(worldName, 0, rx, rz));

        int basePxX = localChunkX * 16;
        int basePxZ = localChunkZ * 16;

        int[][] heights = new int[16][16];
        Material[][] materials = new Material[16][16];

        for (int x = 0; x < 16; x++) {
            for (int z = 0; z < 16; z++) {
                int y;
                if (isNether) {
                    y = findNetherSurfaceY(snapshot, x, z, minHeight, Math.min(122, maxHeight - 1));
                } else {
                    y = Math.max(minHeight, Math.min(maxHeight - 1, snapshot.getHighestBlockYAt(x, z)));
                }
                Material mat = snapshot.getBlockType(x, y, z);
                while ((mat.isAir() || mat == Material.LIGHT || mat == Material.BARRIER) && y > minHeight) {
                    y--;
                    mat = snapshot.getBlockType(x, y, z);
                }
                heights[x][z] = y;
                materials[x][z] = mat;
            }
        }

        synchronized (tile) {
            for (int x = 0; x < 16; x++) {
                for (int z = 0; z < 16; z++) {
                    Material mat = materials[x][z];
                    int rgb = materialColor(mat);
                    if (rgb == 0) {
                        continue;
                    }

                    int y = heights[x][z];
                    int prevY = (x > 0 && z > 0) ? heights[x - 1][z - 1]
                            : (x > 0 ? heights[x - 1][z] : (z > 0 ? heights[x][z - 1] : y));
                    int diff = y - prevY;
                    double shade = 1.0 + Math.max(-0.22, Math.min(0.22, diff * 0.045));

                    if (mat == Material.WATER) {
                        int depth = 0;
                        for (int dy = 1; dy <= 10 && (y - dy) >= minHeight; dy++) {
                            if (snapshot.getBlockType(x, y - dy, z) == Material.WATER) {
                                depth++;
                            } else {
                                break;
                            }
                        }
                        shade *= Math.max(0.62, 1.05 - depth * 0.045);
                    }

                    int shaded = applyShade(rgb, shade);
                    tile.setRGB(basePxX + x, basePxZ + z, shaded);
                }
            }
        }

        dirtyTiles.add(key);
        terrainRevision.incrementAndGet();
    }

    /**
     * Downsamples dirty base tiles up the zoom pyramid (z0 -> z1 -> z2 -> z3).
     */
    private void updateZoomPyramid(String worldName, int rx, int rz, BufferedImage sourceTile) {
        BufferedImage child = sourceTile;
        int childX = rx;
        int childZ = rz;

        for (int z = 1; z <= maxZoomLevel; z++) {
            int parentX = Math.floorDiv(childX, 2);
            int parentZ = Math.floorDiv(childZ, 2);
            int quadX = Math.floorMod(childX, 2) * 128;
            int quadZ = Math.floorMod(childZ, 2) * 128;

            final int zoomLevel = z;
            final int pxTile = parentX;
            final int pzTile = parentZ;
            String parentKey = tileKey(worldName, zoomLevel, pxTile, pzTile);
            BufferedImage parent = tileCache.computeIfAbsent(parentKey, k -> loadOrCreateTile(worldName, zoomLevel, pxTile, pzTile));

            synchronized (parent) {
                synchronized (child) {
                    for (int px = 0; px < 128; px++) {
                        for (int pz = 0; pz < 128; pz++) {
                            int sx = px * 2;
                            int sz = pz * 2;
                            int avg = average2x2(
                                    child.getRGB(sx, sz),
                                    child.getRGB(sx + 1, sz),
                                    child.getRGB(sx, sz + 1),
                                    child.getRGB(sx + 1, sz + 1)
                            );
                            parent.setRGB(quadX + px, quadZ + pz, avg);
                        }
                    }
                }
            }

            dirtyTiles.add(parentKey);
            child = parent;
            childX = parentX;
            childZ = parentZ;
        }
    }

    private static int average2x2(int c1, int c2, int c3, int c4) {
        int[] colors = {c1, c2, c3, c4};
        int count = 0;
        int r = 0, g = 0, b = 0;
        for (int argb : colors) {
            int a = (argb >>> 24) & 0xFF;
            if (a > 0) {
                r += (argb >>> 16) & 0xFF;
                g += (argb >>> 8) & 0xFF;
                b += argb & 0xFF;
                count++;
            }
        }
        if (count == 0) {
            return 0;
        }
        return (0xFF << 24) | ((r / count) << 16) | ((g / count) << 8) | (b / count);
    }

    private void flushDirtyTilesSync() {
        List<String> baseKeys = new ArrayList<>();
        for (String key : dirtyTiles) {
            String[] parts = key.split("\\|", 4);
            if (parts.length == 4 && "0".equals(parts[1])) {
                baseKeys.add(key);
            }
        }
        for (String baseKey : baseKeys) {
            BufferedImage baseTile = tileCache.get(baseKey);
            if (baseTile == null) continue;
            String[] parts = baseKey.split("\\|", 4);
            updateZoomPyramid(parts[0], Integer.parseInt(parts[2]), Integer.parseInt(parts[3]), baseTile);
        }

        for (String key : dirtyTiles) {
            dirtyTiles.remove(key);
            BufferedImage tile = tileCache.get(key);
            if (tile == null) continue;
            String[] parts = key.split("\\|", 4);
            if (parts.length != 4) continue;
            File file = tileFile(parts[0], Integer.parseInt(parts[1]), Integer.parseInt(parts[2]), Integer.parseInt(parts[3]));
            File parent = file.getParentFile();
            if (parent != null && !parent.exists()) {
                parent.mkdirs();
            }
            try {
                synchronized (tile) {
                    ImageIO.write(tile, "PNG", file);
                }
            } catch (IOException ex) {
                logger.log(Level.WARNING, "Falha ao salvar tile " + file.getName(), ex);
            }
        }
    }

    private int findNetherSurfaceY(ChunkSnapshot snapshot, int x, int z, int minY, int startY) {
        boolean foundAir = false;
        for (int y = startY; y >= minY; y--) {
            Material mat = snapshot.getBlockType(x, y, z);
            if (mat.isAir()) {
                foundAir = true;
            } else if (foundAir) {
                return y;
            }
        }
        return startY;
    }

    private BufferedImage loadOrCreateTile(String worldName, int zoom, int rx, int rz) {
        File file = tileFile(worldName, zoom, rx, rz);
        if (!file.isFile() && zoom == 0) {
            File legacy = new File(new File(tilesDir, worldName), rx + "_" + rz + ".png");
            if (legacy.isFile()) {
                file = legacy;
            }
        }
        if (file.isFile()) {
            try {
                BufferedImage img = ImageIO.read(file);
                if (img != null && img.getWidth() == TILE_SIZE && img.getHeight() == TILE_SIZE) {
                    return img;
                }
            } catch (IOException ignored) {
            }
        }
        return new BufferedImage(TILE_SIZE, TILE_SIZE, BufferedImage.TYPE_INT_ARGB);
    }

    private byte[] encodePng(BufferedImage img) {
        try (ByteArrayOutputStream baos = new ByteArrayOutputStream(8192)) {
            synchronized (img) {
                ImageIO.write(img, "PNG", baos);
            }
            return baos.toByteArray();
        } catch (IOException ex) {
            return null;
        }
    }

    private File tileFile(String worldName, int zoom, int rx, int rz) {
        return new File(new File(new File(tilesDir, worldName), "z" + zoom), rx + "_" + rz + ".png");
    }

    private static String tileKey(String worldName, int zoom, int rx, int rz) {
        return worldName + "|" + zoom + "|" + rx + "|" + rz;
    }

    private static void scanTileFolder(File dir, Set<String> target) {
        File[] files = dir.listFiles((d, name) -> name.endsWith(".png"));
        if (files == null) return;
        for (File f : files) {
            String name = f.getName();
            target.add(name.substring(0, name.length() - 4));
        }
    }

    private static Map<Integer, List<String>> toListMap(Map<Integer, Set<String>> source) {
        Map<Integer, List<String>> out = new HashMap<>();
        for (Map.Entry<Integer, Set<String>> entry : source.entrySet()) {
            out.put(entry.getKey(), new ArrayList<>(entry.getValue()));
        }
        return out;
    }

    private static int applyShade(int argb, double factor) {
        int a = (argb >>> 24) & 0xFF;
        int r = Math.max(0, Math.min(255, (int) Math.round(((argb >>> 16) & 0xFF) * factor)));
        int g = Math.max(0, Math.min(255, (int) Math.round(((argb >>> 8) & 0xFF) * factor)));
        int b = Math.max(0, Math.min(255, (int) Math.round((argb & 0xFF) * factor)));
        return (a << 24) | (r << 16) | (g << 8) | b;
    }

    private static int materialColor(Material mat) {
        if (mat == null || mat.isAir()) return 0;
        return switch (mat) {
            case GRASS_BLOCK, SHORT_GRASS, TALL_GRASS, FERN, LARGE_FERN -> 0xFF6DA646;
            case OAK_LEAVES, BIRCH_LEAVES, JUNGLE_LEAVES, ACACIA_LEAVES, DARK_OAK_LEAVES, MANGROVE_LEAVES -> 0xFF47822E;
            case SPRUCE_LEAVES -> 0xFF39643A;
            case CHERRY_LEAVES -> 0xFFE89EB8;
            case AZALEA_LEAVES, FLOWERING_AZALEA_LEAVES -> 0xFF5D9640;
            case WATER -> 0xFF3266C8;
            case LAVA -> 0xFFE65B1A;
            case SAND, SANDSTONE, CHISELED_SANDSTONE, SMOOTH_SANDSTONE -> 0xFFDCD29C;
            case RED_SAND, RED_SANDSTONE -> 0xFFC26C32;
            case SNOW, SNOW_BLOCK, POWDER_SNOW -> 0xFFF2F6FA;
            case ICE, PACKED_ICE, BLUE_ICE -> 0xFF9AC6F4;
            case STONE, COBBLESTONE, ANDESITE, GRAVEL, BEDROCK -> 0xFF7D7E82;
            case DEEPSLATE, COBBLED_DEEPSLATE, TUFF -> 0xFF4E4F56;
            case GRANITE, DIORITE -> 0xFF9B857B;
            case DIRT, COARSE_DIRT, ROOTED_DIRT, FARMLAND, MUD -> 0xFF7C593D;
            case PODZOL -> 0xFF664B2F;
            case MYCELIUM -> 0xFF74616E;
            case CLAY -> 0xFF9BA3B1;
            case TERRACOTTA -> 0xFF9B5C43;
            case NETHERRACK, NETHER_BRICKS, CRIMSON_NYLIUM -> 0xFF6F2929;
            case WARPED_NYLIUM -> 0xFF28736A;
            case SOUL_SAND, SOUL_SOIL -> 0xFF4E3C32;
            case BASALT, BLACKSTONE, OBSIDIAN -> 0xFF322E38;
            case END_STONE, END_STONE_BRICKS -> 0xFFDCE0A6;
            case OAK_PLANKS, OAK_LOG, STRIPPED_OAK_LOG, SPRUCE_PLANKS, SPRUCE_LOG, DARK_OAK_PLANKS, CHEST -> 0xFF987447;
            case STONE_BRICKS, MOSSY_STONE_BRICKS, CRACKED_STONE_BRICKS -> 0xFF74767B;
            case BRICKS -> 0xFF994A3E;
            case MOSS_BLOCK, MOSS_CARPET -> 0xFF5D8732;
            case SUGAR_CANE, BAMBOO -> 0xFF78B844;
            case GLASS, GLASS_PANE, TINTED_GLASS -> 0xFFAAD4E8;
            case QUARTZ_BLOCK, SMOOTH_QUARTZ, QUARTZ_BRICKS, QUARTZ_PILLAR, CALCITE -> 0xFFECE6DC;
            case IRON_BLOCK -> 0xFFD8D8D8;
            case GOLD_BLOCK -> 0xFFF5CC27;
            case DIAMOND_BLOCK -> 0xFF55DFDB;
            case EMERALD_BLOCK -> 0xFF2CC864;
            case NETHERITE_BLOCK -> 0xFF423D40;
            case AMETHYST_BLOCK -> 0xFF8B5EC4;
            case PRISMARINE, PRISMARINE_BRICKS -> 0xFF579E8D;
            case DARK_PRISMARINE -> 0xFF335B4C;
            case PURPUR_BLOCK, PURPUR_PILLAR -> 0xFFA878A8;
            case WHITE_CONCRETE, WHITE_WOOL -> 0xFFECEFF2;
            case LIGHT_GRAY_CONCRETE, LIGHT_GRAY_WOOL -> 0xFF9C9D97;
            case GRAY_CONCRETE, GRAY_WOOL -> 0xFF474F52;
            case BLACK_CONCRETE, BLACK_WOOL -> 0xFF1D1D21;
            case RED_CONCRETE, RED_WOOL -> 0xFFB02E26;
            case ORANGE_CONCRETE, ORANGE_WOOL -> 0xFFE06101;
            case YELLOW_CONCRETE, YELLOW_WOOL -> 0xFFF0AF15;
            case LIME_CONCRETE, LIME_WOOL -> 0xFF5EA818;
            case GREEN_CONCRETE, GREEN_WOOL -> 0xFF495B24;
            case CYAN_CONCRETE, CYAN_WOOL -> 0xFF157788;
            case LIGHT_BLUE_CONCRETE, LIGHT_BLUE_WOOL -> 0xFF2389C6;
            case BLUE_CONCRETE, BLUE_WOOL -> 0xFF2C2E8F;
            case PURPLE_CONCRETE, PURPLE_WOOL -> 0xFF64209C;
            case MAGENTA_CONCRETE, MAGENTA_WOOL -> 0xFFA9309F;
            case PINK_CONCRETE, PINK_WOOL -> 0xFFD5658E;
            case BROWN_CONCRETE, BROWN_WOOL -> 0xFF603B1F;
            case TORCH, WALL_TORCH, LANTERN, SOUL_LANTERN, GLOWSTONE, SEA_LANTERN -> 0xFFF9D876;
            default -> {
                String name = mat.name();
                if (name.contains("LEAVES")) yield 0xFF4C8532;
                if (name.contains("TERRACOTTA")) yield 0xFFA2644B;
                if (name.contains("CHERRY") && (name.contains("PLANKS") || name.contains("SLAB") || name.contains("STAIRS"))) yield 0xFFDFA3AE;
                if (name.contains("BAMBOO") && (name.contains("PLANKS") || name.contains("MOSAIC") || name.contains("SLAB") || name.contains("STAIRS"))) yield 0xFFC8B458;
                if (name.contains("CRIMSON") && (name.contains("PLANKS") || name.contains("SLAB") || name.contains("STAIRS"))) yield 0xFF74324E;
                if (name.contains("WARPED") && (name.contains("PLANKS") || name.contains("SLAB") || name.contains("STAIRS"))) yield 0xFF2E7970;
                if (name.contains("PLANKS") || name.contains("LOG") || name.contains("WOOD") || name.contains("SLAB") || name.contains("STAIRS") || name.contains("FENCE")) yield 0xFF946E42;
                if (name.contains("DEEPSLATE")) yield 0xFF4C4D54;
                if (name.contains("STONE") || name.contains("BRICK") || name.contains("COBBLE")) yield 0xFF7A7C80;
                if (name.contains("OXIDIZED_COPPER")) yield 0xFF4FA286;
                if (name.contains("WEATHERED_COPPER")) yield 0xFF6B9E78;
                if (name.contains("COPPER")) yield 0xFFAD684E;
                if (name.contains("GLASS")) yield 0xFFAAD4E8;
                if (name.contains("WOOL") || name.contains("CONCRETE")) yield 0xFFCFCFCF;
                if (name.contains("FLOWER") || name.contains("TULIP") || name.contains("ROSE") || name.contains("POPPY")) yield 0xFF6DA646;
                yield 0xFF698556;
            }
        };
    }
}
