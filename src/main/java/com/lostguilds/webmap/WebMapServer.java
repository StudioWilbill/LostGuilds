package com.lostguilds.webmap;

import com.lostguilds.LostGuildsPlugin;
import com.lostguilds.model.Guild;
import com.lostguilds.model.GuildHome;
import com.lostguilds.service.GuildManager;
import com.lostguilds.ui.PlatformUI;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.World;
import org.bukkit.scheduler.BukkitTask;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Iterator;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.logging.Level;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class WebMapServer {
    private static final Pattern TILE_ZOOM_PATH_PATTERN = Pattern.compile("^/tiles/([^/]+)/(\\d+)/(-?\\d+)_(-?\\d+)\\.png$");
    private static final Pattern TILE_LEGACY_PATH_PATTERN = Pattern.compile("^/tiles/([^/]+)/(-?\\d+)_(-?\\d+)\\.png$");

    private final LostGuildsPlugin plugin;
    private final GuildManager guildManager;
    private final PlatformUI platformUI;
    private final TerrainTileRenderer tileRenderer;
    private final Map<String, byte[]> staticResourceCache = new ConcurrentHashMap<>();
    private final Set<String> dirtyWorldChunks = ConcurrentHashMap.newKeySet();

    private volatile WebMapSettings settings;
    private volatile String cachedStateJson = "{\"worlds\":[],\"guilds\":[],\"players\":[]}";
    private HttpServer server;
    private BukkitTask refreshTask;
    private BukkitTask renderBatchTask;

    public WebMapServer(
            LostGuildsPlugin plugin,
            GuildManager guildManager,
            PlatformUI platformUI,
            WebMapSettings settings
    ) {
        this.plugin = plugin;
        this.guildManager = guildManager;
        this.platformUI = platformUI;
        this.settings = settings;
        this.tileRenderer = new TerrainTileRenderer(plugin.getDataFolder(), plugin.getLogger());
    }

    public void start() {
        stopServerOnly();
        if (!settings.enabled()) {
            return;
        }

        try {
            InetSocketAddress addr = new InetSocketAddress(settings.bindAddress(), settings.port());
            server = HttpServer.create(addr, 0);
            server.setExecutor(Executors.newFixedThreadPool(4, r -> {
                Thread t = new Thread(r, "LostGuilds-WebMap-HTTP");
                t.setDaemon(true);
                return t;
            }));
            server.createContext("/", this::handleRequest);
            server.start();
            plugin.getLogger().info("Web Map do LostGuilds ativo em http://"
                    + settings.bindAddress() + ":" + settings.port() + "/");
        } catch (IOException ex) {
            plugin.getLogger().log(Level.SEVERE,
                    "Não foi possível iniciar o Web Map na porta " + settings.port() + ".", ex);
            server = null;
            return;
        }

        tileRenderer.setMaxZoomLevel(settings.zoomPyramidLevels());
        refreshSnapshotNow();
        if (settings.renderTerrain()) {
            queueLoadedChunksAroundBases();
            int perTick = Math.max(1, settings.chunksPerTick());
            renderBatchTask = Bukkit.getScheduler().runTaskTimer(
                    plugin,
                    () -> {
                        captureDirtyChunks(perTick * 2);
                        tileRenderer.processQueuedBatch(perTick);
                    },
                    2L,
                    2L
            );
        }

        long periodTicks = Math.max(1, settings.updateIntervalSeconds()) * 20L;
        refreshTask = Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            refreshSnapshotNow();
            if (settings.renderTerrain()) {
                tileRenderer.flushDirtyTilesAsync();
            }
        }, periodTicks, periodTicks);
    }

    public void reload(WebMapSettings newSettings) {
        boolean restartNeeded = server == null
                || this.settings.enabled() != newSettings.enabled()
                || this.settings.port() != newSettings.port()
                || !this.settings.bindAddress().equals(newSettings.bindAddress())
                || this.settings.updateIntervalSeconds() != newSettings.updateIntervalSeconds();
        this.settings = newSettings;
        if (restartNeeded) {
            start();
        } else {
            refreshSnapshotNow();
        }
    }

    public void shutdown() {
        stopServerOnly();
        tileRenderer.shutdown();
    }

    public void refreshSnapshotNow() {
        if (server == null) {
            return;
        }
        cachedStateJson = WebMapSnapshot.buildJson(guildManager, platformUI, settings, tileRenderer);
    }

    public void markChunkDirty(String worldName, int chunkX, int chunkZ) {
        if (worldName == null || worldName.isBlank()) {
            return;
        }
        dirtyWorldChunks.add(worldName + "|" + chunkX + "|" + chunkZ);
    }

    private void captureDirtyChunks(int maxCount) {
        if (dirtyWorldChunks.isEmpty()) {
            return;
        }
        int processed = 0;
        Iterator<String> it = dirtyWorldChunks.iterator();
        while (it.hasNext() && processed < maxCount) {
            String key = it.next();
            it.remove();
            String[] parts = key.split("\\|", 3);
            if (parts.length != 3) continue;
            World world = Bukkit.getWorld(parts[0]);
            if (world == null) continue;
            int cx = Integer.parseInt(parts[1]);
            int cz = Integer.parseInt(parts[2]);
            if (!world.isChunkLoaded(cx, cz)) continue;
            Chunk chunk = world.getChunkAt(cx, cz);
            boolean isNether = world.getEnvironment() == World.Environment.NETHER;
            tileRenderer.queueChunkRender(
                    chunk.getChunkSnapshot(true, false, false),
                    world.getMinHeight(),
                    world.getMaxHeight(),
                    isNether
            );
            processed++;
        }
    }

    public TerrainTileRenderer getTileRenderer() {
        return tileRenderer;
    }

    public WebMapSettings getSettings() {
        return settings;
    }

    public boolean isRunning() {
        return server != null && settings.enabled();
    }

    public String buildMapUrl(String worldName, int x, int z, int zoom) {
        String base = settings.publicUrl() != null ? settings.publicUrl().trim() : "";
        if (base.isEmpty()) {
            String serverIp = Bukkit.getIp();
            if (serverIp == null || serverIp.isBlank() || "0.0.0.0".equals(serverIp)) {
                serverIp = "localhost";
            }
            base = "http://" + serverIp + ":" + settings.port();
        }
        if (base.endsWith("/")) {
            base = base.substring(0, base.length() - 1);
        }
        String worldParam = (worldName == null || worldName.isBlank()) ? settings.defaultWorld() : worldName;
        String modeParam = "2.5d".equalsIgnoreCase(settings.defaultMode()) ? "2.5d" : "flat";
        return base + "/?worldname=" + worldParam + "&mapname=" + modeParam + "&zoom=" + zoom + "&x=" + x + "&z=" + z;
    }

    private void queueLoadedChunksAroundBases() {
        for (World world : Bukkit.getWorlds()) {
            boolean isNether = world.getEnvironment() == World.Environment.NETHER;
            Chunk[] loaded = world.getLoadedChunks();
            int limit = Math.min(loaded.length, 400);
            for (int i = 0; i < limit; i++) {
                Chunk chunk = loaded[i];
                tileRenderer.queueChunkRender(
                        chunk.getChunkSnapshot(true, false, false),
                        world.getMinHeight(),
                        world.getMaxHeight(),
                        isNether
                );
            }
        }
        for (Guild guild : guildManager.getAllGuilds()) {
            GuildHome home = guild.getHome();
            if (home == null) continue;
            World world = Bukkit.getWorld(home.world());
            if (world == null) continue;
            int centerCx = Math.floorDiv(home.x(), 16);
            int centerCz = Math.floorDiv(home.z(), 16);
            boolean isNether = world.getEnvironment() == World.Environment.NETHER;
            for (int dx = -6; dx <= 6; dx++) {
                for (int dz = -6; dz <= 6; dz++) {
                    int cx = centerCx + dx;
                    int cz = centerCz + dz;
                    if (world.isChunkLoaded(cx, cz)) {
                        Chunk chunk = world.getChunkAt(cx, cz);
                        tileRenderer.queueChunkRender(
                                chunk.getChunkSnapshot(true, false, false),
                                world.getMinHeight(),
                                world.getMaxHeight(),
                                isNether
                        );
                    }
                }
            }
        }
    }

    private void stopServerOnly() {
        if (renderBatchTask != null) {
            renderBatchTask.cancel();
            renderBatchTask = null;
        }
        if (refreshTask != null) {
            refreshTask.cancel();
            refreshTask = null;
        }
        if (server != null) {
            server.stop(0);
            server = null;
        }
    }

    private void handleRequest(HttpExchange exchange) throws IOException {
        if (!"GET".equalsIgnoreCase(exchange.getRequestMethod())) {
            sendBytes(exchange, 405, "text/plain; charset=utf-8", "Method Not Allowed".getBytes(StandardCharsets.UTF_8));
            return;
        }

        String path = exchange.getRequestURI().getPath();
        if (path == null || path.equals("/") || path.equals("/index.html")) {
            serveResource(exchange, "webmap/index.html", "text/html; charset=utf-8");
            return;
        }
        if (path.equals("/styles.css")) {
            serveResource(exchange, "webmap/styles.css", "text/css; charset=utf-8");
            return;
        }
        if (path.equals("/app.js")) {
            serveResource(exchange, "webmap/app.js", "application/javascript; charset=utf-8");
            return;
        }
        if (path.equals("/api/state")) {
            byte[] json = cachedStateJson.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Cache-Control", "no-cache, no-store, must-revalidate");
            sendBytes(exchange, 200, "application/json; charset=utf-8", json);
            return;
        }

        Matcher zoomMatcher = TILE_ZOOM_PATH_PATTERN.matcher(path);
        if (zoomMatcher.matches()) {
            String worldName = zoomMatcher.group(1);
            int zoom = Integer.parseInt(zoomMatcher.group(2));
            int rx = Integer.parseInt(zoomMatcher.group(3));
            int rz = Integer.parseInt(zoomMatcher.group(4));
            byte[] png = tileRenderer.getTilePng(worldName, zoom, rx, rz);
            if (png != null) {
                exchange.getResponseHeaders().set("Cache-Control", "no-cache, must-revalidate");
                sendBytes(exchange, 200, "image/png", png);
            } else {
                sendBytes(exchange, 404, "text/plain; charset=utf-8", new byte[0]);
            }
            return;
        }

        Matcher legacyMatcher = TILE_LEGACY_PATH_PATTERN.matcher(path);
        if (legacyMatcher.matches()) {
            String worldName = legacyMatcher.group(1);
            int rx = Integer.parseInt(legacyMatcher.group(2));
            int rz = Integer.parseInt(legacyMatcher.group(3));
            byte[] png = tileRenderer.getTilePng(worldName, 0, rx, rz);
            if (png != null) {
                exchange.getResponseHeaders().set("Cache-Control", "no-cache, must-revalidate");
                sendBytes(exchange, 200, "image/png", png);
            } else {
                sendBytes(exchange, 404, "text/plain; charset=utf-8", new byte[0]);
            }
            return;
        }

        sendBytes(exchange, 404, "text/plain; charset=utf-8", "Not Found".getBytes(StandardCharsets.UTF_8));
    }

    private void serveResource(HttpExchange exchange, String resourcePath, String contentType) throws IOException {
        byte[] bytes = staticResourceCache.computeIfAbsent(resourcePath, p -> {
            try (InputStream is = plugin.getResource(p)) {
                return is != null ? is.readAllBytes() : null;
            } catch (IOException ex) {
                return null;
            }
        });
        if (bytes == null) {
            sendBytes(exchange, 404, "text/plain; charset=utf-8", "Resource not found".getBytes(StandardCharsets.UTF_8));
            return;
        }
        exchange.getResponseHeaders().set("Cache-Control", "public, max-age=60");
        sendBytes(exchange, 200, contentType, bytes);
    }

    private static void sendBytes(HttpExchange exchange, int status, String contentType, byte[] body) throws IOException {
        exchange.getResponseHeaders().set("Content-Type", contentType);
        exchange.getResponseHeaders().set("Access-Control-Allow-Origin", "*");
        exchange.sendResponseHeaders(status, body.length == 0 ? -1 : body.length);
        if (body.length > 0) {
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(body);
            }
        }
        exchange.close();
    }
}
