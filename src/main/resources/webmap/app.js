(() => {
  const canvas = document.getElementById("map-canvas");
  const ctx = canvas.getContext("2d");

  const worldSelect = document.getElementById("world-select");
  const searchInput = document.getElementById("search-input");
  const guildListEl = document.getElementById("guild-list");
  const guildCountEl = document.getElementById("guild-count");
  const playerCountEl = document.getElementById("player-count-label");
  const brandTitleEl = document.getElementById("brand-title");
  const serverSummaryEl = document.getElementById("server-summary");
  const liveDotEl = document.getElementById("live-dot");
  const coordsHudEl = document.getElementById("coords-hud");
  const coordsReadout = document.getElementById("coords-readout");
  const zoomReadout = document.getElementById("zoom-readout");
  const tooltipEl = document.getElementById("map-tooltip");

  const btnMode2d = document.getElementById("btn-mode-2d");
  const btnMode25d = document.getElementById("btn-mode-25d");

  const sidebar = document.getElementById("map-sidebar");
  const sidebarToggle = document.getElementById("sidebar-toggle");

  const inspectorEl = document.getElementById("guild-inspector");
  const inspTag = document.getElementById("insp-tag");
  const inspName = document.getElementById("insp-name");
  const inspBadges = document.getElementById("insp-badges");
  const inspDetails = document.getElementById("insp-details");

  const layers = {
    territories: document.getElementById("layer-territories"),
    terrain: document.getElementById("layer-terrain"),
    players: document.getElementById("layer-players"),
    relations: document.getElementById("layer-relations"),
    allies: document.getElementById("layer-allies"),
    grid: document.getElementById("layer-grid")
  };

  const ZOOM_LEVELS = [0.06, 0.1, 0.16, 0.25, 0.4, 0.65, 1, 1.5, 2.2, 3.2, 4.8, 7];
  const ISO_X = 0.78;
  const ISO_Y = 0.42;

  const state = {
    worlds: [],
    guilds: [],
    guildsById: new Map(),
    players: [],
    world: "world",
    mode: "2d",
    camX: 0,
    camZ: 0,
    zoomIdx: 6,
    selectedGuildId: null,
    searchQuery: "",
    hoverWorldX: 0,
    hoverWorldZ: 0,
    tiles: new Map(),
    terrainRevision: 0,
    heads: new Map(),
    configLoaded: false,
    config: {
      title: "Lost Guilds",
      defaultMode: "2d",
      defaultWorld: "world",
      defaultZoom: 6,
      showPlayers: true,
      showCoordinates: true,
      showPlayerHeads: true,
      showPlayerCoordsOnHover: true,
      territoryFillOpacity: 0.22,
      territoryBorderWidth: 2,
      maxZoomLevel: 3
    },
    dragging: false,
    dragStartX: 0,
    dragStartY: 0,
    camStartX: 0,
    camStartZ: 0,
    dragMoved: false
  };

  const getScale = () => ZOOM_LEVELS[state.zoomIdx] || 1;
  const is25d = () => state.mode === "2.5d";

  const parseUrlParams = () => {
    const params = new URLSearchParams(window.location.search);
    const w = params.get("worldname") || params.get("world");
    const m = params.get("mapname") || params.get("mode");
    const x = Number(params.get("x"));
    const z = Number(params.get("z"));
    const zoom = Number(params.get("zoom"));
    if (w) state.world = w;
    if (m === "2.5d" || m === "diorama") state.mode = "2.5d";
    else if (m === "flat" || m === "2d") state.mode = "2d";
    if (Number.isFinite(x)) state.camX = x;
    if (Number.isFinite(z)) state.camZ = z;
    if (Number.isFinite(zoom) && zoom >= 0 && zoom < ZOOM_LEVELS.length) {
      state.zoomIdx = Math.round(zoom);
    }
    return { hasWorld: !!w, hasMode: !!m, hasZoom: Number.isFinite(zoom) };
  };

  const urlFlags = parseUrlParams();

  let urlTimer = null;
  const syncUrlDebounced = () => {
    window.clearTimeout(urlTimer);
    urlTimer = window.setTimeout(() => {
      const mapname = is25d() ? "2.5d" : "flat";
      const url =
        "?worldname=" +
        encodeURIComponent(state.world) +
        "&mapname=" +
        mapname +
        "&zoom=" +
        state.zoomIdx +
        "&x=" +
        Math.round(state.camX) +
        "&z=" +
        Math.round(state.camZ);
      history.replaceState(null, "", url);
    }, 200);
  };

  const updateModeButtons = () => {
    btnMode2d.classList.toggle("is-active", !is25d());
    btnMode25d.classList.toggle("is-active", is25d());
  };

  const resizeCanvas = () => {
    const dpr = window.devicePixelRatio || 1;
    canvas.width = Math.floor(window.innerWidth * dpr);
    canvas.height = Math.floor(window.innerHeight * dpr);
    ctx.setTransform(dpr, 0, 0, dpr, 0, 0);
    render();
  };

  const worldToScreen = (wx, wz, elevationPx = 0) => {
    const scale = getScale();
    const dx = wx - state.camX;
    const dz = wz - state.camZ;
    if (is25d()) {
      return {
        x: window.innerWidth / 2 + (dx - dz) * ISO_X * scale,
        y: window.innerHeight / 2 + (dx + dz) * ISO_Y * scale - elevationPx
      };
    }
    return {
      x: window.innerWidth / 2 + dx * scale,
      y: window.innerHeight / 2 + dz * scale - elevationPx
    };
  };

  const screenToWorld = (sx, sy) => {
    const scale = getScale();
    const rx = (sx - window.innerWidth / 2) / scale;
    const ry = (sy - window.innerHeight / 2) / scale;
    if (is25d()) {
      const a = rx / ISO_X; // dx - dz
      const b = ry / ISO_Y; // dx + dz
      return {
        x: state.camX + (a + b) / 2,
        z: state.camZ + (b - a) / 2
      };
    }
    return {
      x: state.camX + rx,
      z: state.camZ + ry
    };
  };

  const getTileImage = (worldName, zLevel, rx, rz) => {
    const key = worldName + "|" + zLevel + "|" + rx + "|" + rz;
    const rev = state.terrainRevision || 0;
    const existing = state.tiles.get(key);
    if (existing) {
      if (existing.status === "ready" && existing.rev < rev && !existing.refreshing) {
        existing.refreshing = true;
        const fresh = new Image();
        fresh.onload = () => {
          existing.img = fresh;
          existing.rev = rev;
          existing.refreshing = false;
          render();
        };
        fresh.onerror = () => {
          existing.rev = rev;
          existing.refreshing = false;
        };
        fresh.src =
          "/tiles/" + encodeURIComponent(worldName) + "/" + zLevel + "/" + rx + "_" + rz + ".png?rev=" + rev;
      } else if (existing.status === "error" && Date.now() - existing.ts > 20000) {
        state.tiles.delete(key);
      }
      return existing;
    }
    const entry = { status: "loading", img: new Image(), ts: Date.now(), rev, refreshing: false };
    entry.img.onload = () => {
      entry.status = "ready";
      render();
    };
    entry.img.onerror = () => {
      entry.status = "error";
    };
    entry.img.src =
      "/tiles/" + encodeURIComponent(worldName) + "/" + zLevel + "/" + rx + "_" + rz + ".png?rev=" + rev;
    state.tiles.set(key, entry);
    return entry;
  };

  const getPlayerHead = (uuid) => {
    if (!uuid || !state.config.showPlayerHeads) return null;
    const existing = state.heads.get(uuid);
    if (existing) return existing;
    const entry = { status: "loading", img: new Image(), src: "https://mc-heads.net/avatar/" + uuid + "/32" };
    entry.img.crossOrigin = "anonymous";
    entry.img.onload = () => {
      entry.status = "ready";
      render();
    };
    entry.img.onerror = () => {
      entry.status = "error";
    };
    entry.img.src = entry.src;
    state.heads.set(uuid, entry);
    return entry;
  };

  const hexToRgba = (hex, alpha) => {
    const clean = (hex || "#FFAA00").replace("#", "");
    const num = parseInt(clean, 16);
    const r = (num >> 16) & 255;
    const g = (num >> 8) & 255;
    const b = num & 255;
    return "rgba(" + r + "," + g + "," + b + "," + alpha + ")";
  };

  const escapeHtml = (str) =>
    String(str || "")
      .replace(/&/g, "&amp;")
      .replace(/</g, "&lt;")
      .replace(/>/g, "&gt;")
      .replace(/"/g, "&quot;");

  const choosePyramidZoom = (scale) => {
    const maxZ = Math.max(0, state.config.maxZoomLevel || 0);
    if (scale >= 0.55 || maxZ === 0) return 0;
    if (scale >= 0.27 || maxZ < 2) return Math.min(1, maxZ);
    if (scale >= 0.13 || maxZ < 3) return Math.min(2, maxZ);
    return Math.min(3, maxZ);
  };

  const getVisibleWorldBounds = () => {
    const corners = [
      screenToWorld(0, 0),
      screenToWorld(window.innerWidth, 0),
      screenToWorld(0, window.innerHeight),
      screenToWorld(window.innerWidth, window.innerHeight)
    ];
    let minX = Infinity, maxX = -Infinity, minZ = Infinity, maxZ = -Infinity;
    for (const c of corners) {
      if (c.x < minX) minX = c.x;
      if (c.x > maxX) maxX = c.x;
      if (c.z < minZ) minZ = c.z;
      if (c.z > maxZ) maxZ = c.z;
    }
    return { minX, maxX, minZ, maxZ };
  };

  const drawTerrain = () => {
    if (!layers.terrain.checked) return;
    const scale = getScale();
    const bounds = getVisibleWorldBounds();
    const currentWorldObj = state.worlds.find((w) => w.name === state.world);
    const tilesByZoom = currentWorldObj && currentWorldObj.tilesByZoom ? currentWorldObj.tilesByZoom : null;

    let zLevel = choosePyramidZoom(scale);
    if (tilesByZoom && (!tilesByZoom[String(zLevel)] || tilesByZoom[String(zLevel)].length === 0)) {
      zLevel = 0;
    }

    const blocksPerTile = 256 * Math.pow(2, zLevel);
    const minRx = Math.floor(bounds.minX / blocksPerTile);
    const maxRx = Math.floor(bounds.maxX / blocksPerTile);
    const minRz = Math.floor(bounds.minZ / blocksPerTile);
    const maxRz = Math.floor(bounds.maxZ / blocksPerTile);

    const tileCoords = tilesByZoom && Array.isArray(tilesByZoom[String(zLevel)])
      ? tilesByZoom[String(zLevel)]
      : null;

    const drawSingleTile = (rx, rz) => {
      const tile = getTileImage(state.world, zLevel, rx, rz);
      if (tile.status !== "ready") return;
      const wx = rx * blocksPerTile;
      const wz = rz * blocksPerTile;

      if (is25d()) {
        const origin = worldToScreen(wx, wz);
        ctx.save();
        ctx.translate(origin.x, origin.y);
        // Affine transform mapping 256x256 tile space into isometric diamond
        const unit = (blocksPerTile / 256) * scale;
        ctx.transform(ISO_X * unit, ISO_Y * unit, -ISO_X * unit, ISO_Y * unit, 0, 0);
        ctx.drawImage(tile.img, 0, 0, 256, 256);
        ctx.restore();
      } else {
        const pos = worldToScreen(wx, wz);
        ctx.drawImage(tile.img, pos.x, pos.y, blocksPerTile * scale, blocksPerTile * scale);
      }
    };

    ctx.imageSmoothingEnabled = scale < 1;
    if (tileCoords) {
      for (const coord of tileCoords) {
        const parts = coord.split("_");
        if (parts.length !== 2) continue;
        const rx = Number(parts[0]);
        const rz = Number(parts[1]);
        if (rx < minRx || rx > maxRx || rz < minRz || rz > maxRz) continue;
        drawSingleTile(rx, rz);
      }
    } else if ((maxRx - minRx + 1) * (maxRz - minRz + 1) <= 120) {
      for (let rx = minRx; rx <= maxRx; rx++) {
        for (let rz = minRz; rz <= maxRz; rz++) {
          drawSingleTile(rx, rz);
        }
      }
    }
    ctx.imageSmoothingEnabled = true;
  };

  const drawGrid = () => {
    const scale = getScale();
    if (layers.grid.checked) {
      const step = scale >= 0.35 ? 16 : 256;
      const b = getVisibleWorldBounds();
      const startX = Math.floor(b.minX / step) * step;
      const startZ = Math.floor(b.minZ / step) * step;

      ctx.strokeStyle = step === 16 ? "rgba(255,255,255,0.08)" : "rgba(245,200,76,0.16)";
      ctx.lineWidth = 1;
      ctx.beginPath();
      for (let x = startX; x <= b.maxX; x += step) {
        const p1 = worldToScreen(x, b.minZ);
        const p2 = worldToScreen(x, b.maxZ);
        ctx.moveTo(p1.x, p1.y);
        ctx.lineTo(p2.x, p2.y);
      }
      for (let z = startZ; z <= b.maxZ; z += step) {
        const p1 = worldToScreen(b.minX, z);
        const p2 = worldToScreen(b.maxX, z);
        ctx.moveTo(p1.x, p1.y);
        ctx.lineTo(p2.x, p2.y);
      }
      ctx.stroke();
    }

    const origin = worldToScreen(0, 0);
    ctx.strokeStyle = "rgba(245, 200, 76, 0.28)";
    ctx.lineWidth = 1.5;
    ctx.beginPath();
    ctx.moveTo(origin.x - 12, origin.y);
    ctx.lineTo(origin.x + 12, origin.y);
    ctx.moveTo(origin.x, origin.y - 12);
    ctx.lineTo(origin.x, origin.y + 12);
    ctx.stroke();
  };

  const drawRelations = (worldGuilds) => {
    const drawnPairs = new Set();
    const byId = new Map(worldGuilds.map((g) => [g.id, g]));
    const elev = is25d() ? 22 : 0;

    worldGuilds.forEach((g) => {
      if (!g.home) return;
      const p1 = worldToScreen(g.home.x, g.home.z, elev);

      if (layers.relations.checked) {
        (g.wars || []).forEach((otherId) => {
          const other = byId.get(otherId);
          if (!other || !other.home) return;
          const pairKey = [g.id, otherId].sort().join("|") + "|WAR";
          if (drawnPairs.has(pairKey)) return;
          drawnPairs.add(pairKey);

          const p2 = worldToScreen(other.home.x, other.home.z, elev);
          ctx.save();
          ctx.strokeStyle = "#ff4444";
          ctx.lineWidth = 2.5;
          ctx.setLineDash([8, 6]);
          ctx.beginPath();
          ctx.moveTo(p1.x, p1.y);
          ctx.lineTo(p2.x, p2.y);
          ctx.stroke();

          const mx = (p1.x + p2.x) / 2;
          const my = (p1.y + p2.y) / 2;
          ctx.fillStyle = "#b82925";
          ctx.strokeStyle = "#090807";
          ctx.lineWidth = 2;
          ctx.setLineDash([]);
          ctx.fillRect(mx - 28, my - 10, 56, 20);
          ctx.strokeRect(mx - 28, my - 10, 56, 20);
          ctx.fillStyle = "#ffffff";
          ctx.font = "bold 10px sans-serif";
          ctx.textAlign = "center";
          ctx.textBaseline = "middle";
          ctx.fillText("GUERRA", mx, my);
          ctx.restore();
        });
      }

      if (layers.allies.checked) {
        (g.allies || []).forEach((otherId) => {
          const other = byId.get(otherId);
          if (!other || !other.home) return;
          const pairKey = [g.id, otherId].sort().join("|") + "|ALLY";
          if (drawnPairs.has(pairKey)) return;
          drawnPairs.add(pairKey);

          const p2 = worldToScreen(other.home.x, other.home.z, elev);
          ctx.save();
          ctx.strokeStyle = "#55ff88";
          ctx.lineWidth = 1.8;
          ctx.setLineDash([4, 5]);
          ctx.beginPath();
          ctx.moveTo(p1.x, p1.y);
          ctx.lineTo(p2.x, p2.y);
          ctx.stroke();
          ctx.restore();
        });
      }
    });
  };

  const tracePoly = (pts) => {
    ctx.beginPath();
    ctx.moveTo(pts[0].x, pts[0].y);
    for (let i = 1; i < pts.length; i++) ctx.lineTo(pts[i].x, pts[i].y);
    ctx.closePath();
  };

  const drawGuilds = (worldGuilds) => {
    if (!layers.territories.checked) return;
    const scale = getScale();
    const opacity = Math.max(0.05, Math.min(0.8, Number(state.config.territoryFillOpacity) || 0.22));
    const baseBorder = Math.max(1, Math.min(6, Number(state.config.territoryBorderWidth) || 2));

    worldGuilds.forEach((g) => {
      if (!g.home) return;
      const r = g.home.radius || 100;
      const isSelected = g.id === state.selectedGuildId;
      const inWar = (g.wars || []).length > 0;
      const minX = g.home.x - r;
      const maxX = g.home.x + r + 1;
      const minZ = g.home.z - r;
      const maxZ = g.home.z + r + 1;

      if (is25d()) {
        // 3D Extruded Territory Fortress Prism (Diorama mode)
        const wallH = Math.max(12, Math.min(34, 18 * Math.sqrt(scale)));
        const b0 = worldToScreen(minX, minZ, 0);
        const b1 = worldToScreen(maxX, minZ, 0);
        const b2 = worldToScreen(maxX, maxZ, 0);
        const b3 = worldToScreen(minX, maxZ, 0);

        const t0 = worldToScreen(minX, minZ, wallH);
        const t1 = worldToScreen(maxX, minZ, wallH);
        const t2 = worldToScreen(maxX, maxZ, wallH);
        const t3 = worldToScreen(minX, maxZ, wallH);

        // Ground shadow footprint
        tracePoly([b0, b1, b2, b3]);
        ctx.fillStyle = hexToRgba(g.color, 0.14);
        ctx.fill();

        // Two front-facing walls (south-east & south-west in isometric view)
        tracePoly([b3, b2, t2, t3]);
        ctx.fillStyle = hexToRgba(g.color, opacity * 0.85);
        ctx.fill();
        ctx.strokeStyle = isSelected ? "#ffffff" : g.color;
        ctx.lineWidth = 1.2;
        ctx.stroke();

        tracePoly([b1, b2, t2, t1]);
        ctx.fillStyle = hexToRgba(g.color, opacity * 0.6);
        ctx.fill();
        ctx.stroke();

        // Top elevated cap
        tracePoly([t0, t1, t2, t3]);
        ctx.fillStyle = hexToRgba(g.color, isSelected ? Math.min(0.55, opacity + 0.15) : opacity);
        ctx.fill();
        ctx.strokeStyle = isSelected ? "#ffffff" : g.color;
        ctx.lineWidth = isSelected ? baseBorder + 1 : baseBorder;
        ctx.stroke();

        if (inWar) {
          ctx.save();
          ctx.strokeStyle = "#ff4444";
          ctx.lineWidth = 2;
          ctx.setLineDash([6, 4]);
          tracePoly([t0, t1, t2, t3]);
          ctx.stroke();
          ctx.restore();
        }
      } else {
        const topLeft = worldToScreen(minX, minZ);
        const size = (r * 2 + 1) * scale;

        ctx.fillStyle = hexToRgba(g.color, isSelected ? Math.min(0.5, opacity + 0.14) : opacity);
        ctx.fillRect(topLeft.x, topLeft.y, size, size);

        ctx.strokeStyle = isSelected ? "#ffffff" : g.color;
        ctx.lineWidth = isSelected ? baseBorder + 1 : baseBorder;
        ctx.strokeRect(topLeft.x, topLeft.y, size, size);

        if (inWar) {
          ctx.save();
          ctx.strokeStyle = "#ff4444";
          ctx.lineWidth = 2;
          ctx.setLineDash([6, 4]);
          ctx.strokeRect(topLeft.x - 3, topLeft.y - 3, size + 6, size + 6);
          ctx.restore();
        }
      }

      const pinElev = is25d() ? Math.max(12, Math.min(34, 18 * Math.sqrt(scale))) + 6 : 0;
      const center = worldToScreen(g.home.x, g.home.z, pinElev);
      ctx.fillStyle = g.color;
      ctx.strokeStyle = "#090807";
      ctx.lineWidth = 2;
      ctx.beginPath();
      ctx.arc(center.x, center.y, isSelected ? 7 : 5, 0, Math.PI * 2);
      ctx.fill();
      ctx.stroke();

      const label = "[" + g.tag + "] " + g.name;
      ctx.font = "bold 12px sans-serif";
      const metrics = ctx.measureText(label);
      const boxW = metrics.width + 14;
      const boxH = 22;
      const bx = center.x - boxW / 2;
      const by = center.y - 26;

      ctx.fillStyle = "#141311";
      ctx.fillRect(bx, by, boxW, boxH);
      ctx.strokeStyle = isSelected ? "#f5c84c" : g.color;
      ctx.lineWidth = 2;
      ctx.strokeRect(bx, by, boxW, boxH);

      ctx.fillStyle = "#ffffff";
      ctx.textAlign = "center";
      ctx.textBaseline = "middle";
      ctx.fillText(label, center.x, by + boxH / 2);
    });
  };

  const drawPlayers = () => {
    if (!layers.players.checked || !state.config.showPlayers) return;
    state.players.forEach((p) => {
      if (p.world !== state.world) return;
      const ground = worldToScreen(p.x, p.z, 0);
      const pos = is25d() ? worldToScreen(p.x, p.z, 20) : ground;

      if (is25d()) {
        ctx.fillStyle = "rgba(0,0,0,0.45)";
        ctx.beginPath();
        ctx.ellipse(ground.x, ground.y, 7, 4, 0, 0, Math.PI * 2);
        ctx.fill();

        ctx.strokeStyle = "#f5c84c";
        ctx.lineWidth = 1.5;
        ctx.beginPath();
        ctx.moveTo(ground.x, ground.y);
        ctx.lineTo(pos.x, pos.y);
        ctx.stroke();
      }

      const head = getPlayerHead(p.uuid);
      if (head && head.status === "ready") {
        const s = 20;
        ctx.fillStyle = p.guildColor || "#f5c84c";
        ctx.fillRect(pos.x - s / 2 - 2, pos.y - s / 2 - 2, s + 4, s + 4);
        ctx.drawImage(head.img, pos.x - s / 2, pos.y - s / 2, s, s);
        ctx.strokeStyle = "#090807";
        ctx.lineWidth = 2;
        ctx.strokeRect(pos.x - s / 2 - 2, pos.y - s / 2 - 2, s + 4, s + 4);
      } else {
        ctx.fillStyle = p.guildColor || "#f5f5f5";
        ctx.strokeStyle = "#090807";
        ctx.lineWidth = 2;
        ctx.beginPath();
        ctx.arc(pos.x, pos.y, 6, 0, Math.PI * 2);
        ctx.fill();
        ctx.stroke();
      }

      const tagPart = p.guildTag ? "[" + p.guildTag + "] " : "";
      const text = tagPart + p.name;
      ctx.font = "700 11px sans-serif";
      const w = ctx.measureText(text).width + 10;
      ctx.fillStyle = "#141311";
      ctx.fillRect(pos.x - w / 2, pos.y + 13, w, 17);
      ctx.strokeStyle = "#090807";
      ctx.lineWidth = 1.5;
      ctx.strokeRect(pos.x - w / 2, pos.y + 13, w, 17);
      ctx.fillStyle = "#f6f2ea";
      ctx.textAlign = "center";
      ctx.textBaseline = "middle";
      ctx.fillText(text, pos.x, pos.y + 21.5);
    });
  };

  const render = () => {
    ctx.fillStyle = "#12110f";
    ctx.fillRect(0, 0, window.innerWidth, window.innerHeight);

    drawTerrain();
    drawGrid();

    const worldGuilds = state.guilds.filter((g) => g.home && g.home.world === state.world);
    drawRelations(worldGuilds);
    drawGuilds(worldGuilds);
    drawPlayers();

    zoomReadout.textContent = "Zoom: " + Math.round(getScale() * 100) + "%";
  };

  const focusGuild = (guild) => {
    if (!guild) return;
    state.selectedGuildId = guild.id;
    if (guild.home) {
      if (state.world !== guild.home.world) {
        state.world = guild.home.world;
        worldSelect.value = state.world;
      }
      state.camX = guild.home.x;
      state.camZ = guild.home.z;
      if (state.zoomIdx < 6) state.zoomIdx = 6;
      syncUrlDebounced();
    }
    updateInspector();
    renderGuildList();
    render();
  };

  const updateInspector = () => {
    const guild = state.guildsById.get(state.selectedGuildId);
    if (!guild) {
      inspectorEl.hidden = true;
      return;
    }
    inspectorEl.hidden = false;
    inspTag.textContent = "[" + guild.tag + "]";
    inspTag.style.color = guild.color;
    inspName.textContent = guild.name;

    const badges = ['<span class="badge-chip">' + escapeHtml(guild.type) + " [" + escapeHtml(guild.typeTag) + "]</span>"];
    if (guild.open) badges.push('<span class="badge-chip badge-chip--open">Aberta</span>');
    if ((guild.wars || []).length > 0) {
      badges.push('<span class="badge-chip badge-chip--war">Em Guerra (' + guild.wars.length + ")</span>");
    }
    inspBadges.innerHTML = badges.join("");

    const resolveNames = (ids) =>
      (ids || [])
        .map((id) => state.guildsById.get(id))
        .filter(Boolean)
        .map((g) => "[" + g.tag + "]")
        .join(", ") || "Nenhuma";

    const homeStr = guild.home
      ? "X: " + guild.home.x + ", Y: " + guild.home.y + ", Z: " + guild.home.z + " (" + guild.home.world + ")"
      : "Sem base marcada";
    const leadersStr = (guild.leaders || []).join(", ") || "Sem líderes";

    inspDetails.innerHTML =
      "<dt>Membros</dt><dd>" + guild.memberCount + (guild.official ? " (Oficial)" : " (Em formação)") + "</dd>" +
      "<dt>Líderes</dt><dd>" + escapeHtml(leadersStr) + "</dd>" +
      "<dt>Base</dt><dd>" + escapeHtml(homeStr) + "</dd>" +
      "<dt>Aliadas</dt><dd>" + escapeHtml(resolveNames(guild.allies)) + "</dd>" +
      "<dt>Rivais</dt><dd>" + escapeHtml(resolveNames(guild.rivals)) + "</dd>" +
      "<dt>Guerras</dt><dd>" + escapeHtml(resolveNames(guild.wars)) + "</dd>";

    document.getElementById("insp-focus").disabled = !guild.home;
  };

  const renderGuildList = () => {
    const q = state.searchQuery.trim().toLowerCase();
    const filtered = state.guilds.filter((g) => {
      if (!q) return true;
      return (
        g.name.toLowerCase().includes(q) ||
        g.tag.toLowerCase().includes(q) ||
        g.type.toLowerCase().includes(q)
      );
    });

    guildCountEl.textContent = String(filtered.length);
    guildListEl.innerHTML = "";

    filtered.forEach((g) => {
      const li = document.createElement("li");
      const btn = document.createElement("button");
      btn.type = "button";
      btn.className = "guild-item" + (g.id === state.selectedGuildId ? " is-selected" : "");
      const hasHome = g.home ? g.home.world : "sem base";
      btn.innerHTML =
        '<span class="guild-item-left">' +
        '<span class="guild-swatch" style="background:' + escapeHtml(g.color) + '"></span>' +
        '<span class="guild-item-name">[' + escapeHtml(g.tag) + "] " + escapeHtml(g.name) + "</span>" +
        "</span>" +
        '<span class="guild-item-meta">' + escapeHtml(g.typeTag) + " • " + escapeHtml(hasHome) + "</span>";
      btn.addEventListener("click", () => focusGuild(g));
      li.appendChild(btn);
      guildListEl.appendChild(li);
    });
  };

  const applyServerConfigOnce = (cfg, data) => {
    if (!cfg || state.configLoaded) return;
    state.configLoaded = true;
    state.config = {
      ...state.config,
      ...cfg,
      showPlayers: data.showPlayers !== false,
      showCoordinates: data.showCoordinates !== false
    };

    if (cfg.title) {
      document.title = cfg.title + " | Mapa Web";
      brandTitleEl.textContent = cfg.title.toUpperCase();
    }
    if (!urlFlags.hasMode && (cfg.defaultMode === "2.5d" || cfg.defaultMode === "2d")) {
      state.mode = cfg.defaultMode;
      updateModeButtons();
    }
    if (!urlFlags.hasWorld && cfg.defaultWorld) {
      state.world = cfg.defaultWorld;
    }
    if (!urlFlags.hasZoom && Number.isFinite(cfg.defaultZoom)) {
      state.zoomIdx = Math.max(0, Math.min(ZOOM_LEVELS.length - 1, cfg.defaultZoom));
    }
    layers.relations.checked = cfg.showWarsByDefault !== false;
    layers.allies.checked = !!cfg.showAlliesByDefault;
    coordsHudEl.hidden = !state.config.showCoordinates;
  };

  const fetchState = async () => {
    try {
      const resp = await fetch("/api/state", { cache: "no-store" });
      if (!resp.ok) throw new Error("HTTP " + resp.status);
      const data = await resp.json();

      applyServerConfigOnce(data.config, data);

      liveDotEl.classList.remove("is-offline");
      if (Number.isFinite(data.terrainRevision)) {
        state.terrainRevision = data.terrainRevision;
      }
      state.worlds = data.worlds || [];
      state.guilds = data.guilds || [];
      state.guildsById = new Map(state.guilds.map((g) => [g.id, g]));
      state.players = data.players || [];

      if (worldSelect.options.length === 0 && state.worlds.length > 0) {
        state.worlds.forEach((w) => {
          const opt = document.createElement("option");
          opt.value = w.name;
          opt.textContent = w.name;
          worldSelect.appendChild(opt);
        });
        if (!state.worlds.some((w) => w.name === state.world)) {
          state.world = state.worlds[0].name;
        }
        worldSelect.value = state.world;
      }

      playerCountEl.textContent = state.players.length + " online";
      serverSummaryEl.textContent = state.guilds.length + " guildas • " + state.players.length + " online";

      updateInspector();
      renderGuildList();
      render();
    } catch (_err) {
      liveDotEl.classList.add("is-offline");
      serverSummaryEl.textContent = "Reconectando...";
    }
  };

  const hitTestPlayer = (sx, sy) => {
    if (!layers.players.checked || !state.config.showPlayers) return null;
    for (const p of state.players) {
      if (p.world !== state.world) continue;
      const pos = is25d() ? worldToScreen(p.x, p.z, 20) : worldToScreen(p.x, p.z, 0);
      if (Math.hypot(sx - pos.x, sy - pos.y) <= 16) {
        return p;
      }
    }
    return null;
  };

  const hitTestGuild = (wx, wz) => {
    const worldGuilds = state.guilds.filter((g) => g.home && g.home.world === state.world);
    for (const g of worldGuilds) {
      const r = g.home.radius || 100;
      if (Math.abs(wx - g.home.x) <= r && Math.abs(wz - g.home.z) <= r) {
        return g;
      }
    }
    return null;
  };

  const showPlayerTooltip = (p, cx, cy) => {
    const head = getPlayerHead(p.uuid);
    const tagStr = p.guildTag ? "[" + escapeHtml(p.guildTag) + "] " : "";
    const plat = p.bedrock ? "Bedrock" : "Java";
    const coords = state.config.showPlayerCoordsOnHover
      ? " • X:" + p.x + " Y:" + p.y + " Z:" + p.z
      : "";

    let headHtml = "";
    if (state.config.showPlayerHeads) {
      if (head && head.status === "ready") {
        headHtml = '<img class="tt-head-img" src="' + head.src + '" alt="">';
      } else {
        const bg = escapeHtml(p.guildColor || "#f5c84c");
        const initial = escapeHtml((p.name || "?").charAt(0).toUpperCase());
        headHtml = '<div class="tt-head-fallback" style="background:' + bg + '">' + initial + "</div>";
      }
    }

    tooltipEl.innerHTML =
      '<div class="tt-player">' +
      headHtml +
      '<div><div class="tt-name">' + tagStr + escapeHtml(p.name) + '</div>' +
      '<div class="tt-meta">' + plat + coords + "</div></div></div>";
    tooltipEl.style.left = cx + 14 + "px";
    tooltipEl.style.top = cy + 14 + "px";
    tooltipEl.hidden = false;
  };

  canvas.addEventListener("mousedown", (e) => {
    state.dragging = true;
    state.dragMoved = false;
    state.dragStartX = e.clientX;
    state.dragStartY = e.clientY;
    state.camStartX = state.camX;
    state.camStartZ = state.camZ;
    canvas.classList.add("is-dragging");
  });

  window.addEventListener("mousemove", (e) => {
    const worldPos = screenToWorld(e.clientX, e.clientY);
    state.hoverWorldX = Math.round(worldPos.x);
    state.hoverWorldZ = Math.round(worldPos.z);
    coordsReadout.textContent = "X: " + state.hoverWorldX + ", Z: " + state.hoverWorldZ;

    if (state.dragging) {
      const dx = e.clientX - state.dragStartX;
      const dy = e.clientY - state.dragStartY;
      if (Math.abs(dx) > 4 || Math.abs(dy) > 4) state.dragMoved = true;
      const scale = getScale();
      if (is25d()) {
        const vx = -dx / (ISO_X * scale);
        const vy = -dy / (ISO_Y * scale);
        state.camX = state.camStartX + (vx + vy) / 2;
        state.camZ = state.camStartZ + (vy - vx) / 2;
      } else {
        state.camX = state.camStartX - dx / scale;
        state.camZ = state.camStartZ - dy / scale;
      }
      tooltipEl.hidden = true;
      render();
      syncUrlDebounced();
      return;
    }

    if (e.target !== canvas) {
      tooltipEl.hidden = true;
      return;
    }

    const hoveredPlayer = hitTestPlayer(e.clientX, e.clientY);
    if (hoveredPlayer) {
      showPlayerTooltip(hoveredPlayer, e.clientX, e.clientY);
      return;
    }

    const hoveredGuild = hitTestGuild(worldPos.x, worldPos.z);
    if (hoveredGuild) {
      tooltipEl.hidden = false;
      tooltipEl.style.left = e.clientX + 14 + "px";
      tooltipEl.style.top = e.clientY + 14 + "px";
      tooltipEl.textContent = "[" + hoveredGuild.tag + "] " + hoveredGuild.name + " • " + hoveredGuild.type;
    } else {
      tooltipEl.hidden = true;
    }
  });

  window.addEventListener("mouseup", (e) => {
    if (!state.dragging) return;
    state.dragging = false;
    canvas.classList.remove("is-dragging");
    if (!state.dragMoved && e.target === canvas) {
      const pos = screenToWorld(e.clientX, e.clientY);
      const hit = hitTestGuild(pos.x, pos.z);
      state.selectedGuildId = hit ? hit.id : null;
      updateInspector();
      renderGuildList();
      render();
    }
  });

  canvas.addEventListener(
    "wheel",
    (e) => {
      e.preventDefault();
      const prevScale = getScale();
      const nextIdx = e.deltaY < 0 ? Math.min(ZOOM_LEVELS.length - 1, state.zoomIdx + 1) : Math.max(0, state.zoomIdx - 1);
      if (nextIdx === state.zoomIdx) return;

      const worldBefore = screenToWorld(e.clientX, e.clientY);
      state.zoomIdx = nextIdx;
      const worldAfter = screenToWorld(e.clientX, e.clientY);
      state.camX += worldBefore.x - worldAfter.x;
      state.camZ += worldBefore.z - worldAfter.z;
      if (prevScale !== getScale()) {
        render();
        syncUrlDebounced();
      }
    },
    { passive: false }
  );

  canvas.addEventListener("touchstart", (e) => {
    if (e.touches.length !== 1) return;
    const t = e.touches[0];
    state.dragging = true;
    state.dragMoved = false;
    state.dragStartX = t.clientX;
    state.dragStartY = t.clientY;
    state.camStartX = state.camX;
    state.camStartZ = state.camZ;
  }, { passive: true });

  canvas.addEventListener("touchmove", (e) => {
    if (!state.dragging || e.touches.length !== 1) return;
    const t = e.touches[0];
    const dx = t.clientX - state.dragStartX;
    const dy = t.clientY - state.dragStartY;
    if (Math.abs(dx) > 4 || Math.abs(dy) > 4) state.dragMoved = true;
    const scale = getScale();
    if (is25d()) {
      const vx = -dx / (ISO_X * scale);
      const vy = -dy / (ISO_Y * scale);
      state.camX = state.camStartX + (vx + vy) / 2;
      state.camZ = state.camStartZ + (vy - vx) / 2;
    } else {
      state.camX = state.camStartX - dx / scale;
      state.camZ = state.camStartZ - dy / scale;
    }
    render();
    syncUrlDebounced();
  }, { passive: true });

  canvas.addEventListener("touchend", () => {
    state.dragging = false;
  });

  btnMode2d.addEventListener("click", () => {
    state.mode = "2d";
    updateModeButtons();
    syncUrlDebounced();
    render();
  });

  btnMode25d.addEventListener("click", () => {
    state.mode = "2.5d";
    updateModeButtons();
    syncUrlDebounced();
    render();
  });

  document.getElementById("btn-zoom-in").addEventListener("click", () => {
    if (state.zoomIdx < ZOOM_LEVELS.length - 1) {
      state.zoomIdx += 1;
      render();
      syncUrlDebounced();
    }
  });

  document.getElementById("btn-zoom-out").addEventListener("click", () => {
    if (state.zoomIdx > 0) {
      state.zoomIdx -= 1;
      render();
      syncUrlDebounced();
    }
  });

  document.getElementById("btn-center-spawn").addEventListener("click", () => {
    state.camX = 0;
    state.camZ = 0;
    render();
    syncUrlDebounced();
  });

  const copyCurrentUrl = async (btn) => {
    const original = btn.textContent;
    try {
      await navigator.clipboard.writeText(window.location.href);
      btn.textContent = "Copiado!";
      window.setTimeout(() => {
        btn.textContent = original;
      }, 1500);
    } catch (_err) {
      btn.textContent = "Erro";
    }
  };

  document.getElementById("btn-copy-link").addEventListener("click", (e) => copyCurrentUrl(e.currentTarget));
  document.getElementById("insp-copy").addEventListener("click", (e) => copyCurrentUrl(e.currentTarget));
  document.getElementById("insp-focus").addEventListener("click", () => {
    const g = state.guildsById.get(state.selectedGuildId);
    if (g) focusGuild(g);
  });
  document.getElementById("insp-close").addEventListener("click", () => {
    state.selectedGuildId = null;
    updateInspector();
    renderGuildList();
    render();
  });

  worldSelect.addEventListener("change", () => {
    state.world = worldSelect.value;
    syncUrlDebounced();
    render();
  });

  searchInput.addEventListener("input", () => {
    state.searchQuery = searchInput.value;
    renderGuildList();
  });

  Object.values(layers).forEach((checkbox) => {
    checkbox.addEventListener("change", render);
  });

  sidebarToggle.addEventListener("click", () => {
    const collapsed = sidebar.classList.toggle("is-collapsed");
    sidebarToggle.setAttribute("aria-expanded", String(!collapsed));
  });

  window.addEventListener("resize", resizeCanvas);

  updateModeButtons();
  if (window.innerWidth <= 720) {
    sidebar.classList.add("is-collapsed");
    sidebarToggle.setAttribute("aria-expanded", "false");
  }
  resizeCanvas();
  fetchState();
  window.setInterval(fetchState, 5000);
})();
