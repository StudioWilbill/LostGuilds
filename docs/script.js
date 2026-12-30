(() => {
  /* ========================================================================
     1. Image Skeletons (.sk-surface)
     ======================================================================== */
  const initImageSkeletons = () => {
    document.querySelectorAll(".sk-surface").forEach((wrap) => {
      const img = wrap.querySelector("img");
      if (!img) return;

      const markLoaded = () => {
        wrap.classList.remove("is-loading");
        wrap.classList.add("is-loaded");
      };

      if (img.complete && img.naturalWidth > 0) {
        markLoaded();
      } else {
        img.addEventListener("load", markLoaded, { once: true });
        img.addEventListener("error", markLoaded, { once: true });
      }
    });
  };

  initImageSkeletons();

  /* ========================================================================
     2. Mobile Menu Toggle
     ======================================================================== */
  const menuBtn = document.querySelector("[data-menu-toggle]");
  const navList = document.querySelector("[data-nav-links]");

  const closeMenu = () => {
    if (!menuBtn || !navList) return;
    navList.classList.remove("is-open");
    menuBtn.setAttribute("aria-expanded", "false");
  };

  if (menuBtn && navList) {
    menuBtn.addEventListener("click", () => {
      const expanded = menuBtn.getAttribute("aria-expanded") === "true";
      navList.classList.toggle("is-open", !expanded);
      menuBtn.setAttribute("aria-expanded", String(!expanded));
    });

    navList.querySelectorAll("a").forEach((link) => {
      link.addEventListener("click", closeMenu);
    });

    document.addEventListener("keydown", (event) => {
      if (event.key === "Escape" && navList.classList.contains("is-open")) {
        closeMenu();
        menuBtn.focus();
      }
    });
  }

  /* ========================================================================
     3. Click-to-Copy Commands
     ======================================================================== */
  const liveRegion = document.getElementById("copy-status");
  const commandButtons = document.querySelectorAll("[data-copy-cmd]");

  const copyText = async (text) => {
    if (navigator.clipboard && window.isSecureContext) {
      await navigator.clipboard.writeText(text);
      return;
    }
    const area = document.createElement("textarea");
    area.value = text;
    area.setAttribute("readonly", "");
    area.style.position = "fixed";
    area.style.opacity = "0";
    document.body.appendChild(area);
    area.select();
    document.execCommand("copy");
    document.body.removeChild(area);
  };

  commandButtons.forEach((btn) => {
    btn.addEventListener("click", async () => {
      const cmd = btn.getAttribute("data-copy-cmd");
      const badge = btn.querySelector("[data-copy-badge]");
      if (!cmd || !badge) return;

      try {
        await copyText(cmd);
        btn.classList.add("is-copied");
        badge.textContent = "Copiado!";
        if (liveRegion) {
          liveRegion.textContent = "Comando " + cmd + " copiado para a área de transferência.";
        }
        window.setTimeout(() => {
          btn.classList.remove("is-copied");
          badge.textContent = "Copiar";
        }, 1800);
      } catch (_err) {
        badge.textContent = "Erro";
      }
    });
  });

  /* ========================================================================
     4. Live LaTeX (sgg.tex) Parser & KaTeX Math Renderer
     ======================================================================== */
  let docLoaded = false;

  const decodeLatexAccents = (input) => {
    return input
      .replace(/\\c\{c\}/g, "ç")
      .replace(/\\c\{C\}/g, "Ç")
      .replace(/\\~\{?a\}?/g, "ã")
      .replace(/\\~\{?o\}?/g, "õ")
      .replace(/\\~\{?A\}?/g, "Ã")
      .replace(/\\~\{?O\}?/g, "Õ")
      .replace(/\\'\{\\i\}|\\'\\i|\\'\{?i\}?/g, "í")
      .replace(/\\'\{?a\}?/g, "á")
      .replace(/\\'\{?e\}?/g, "é")
      .replace(/\\'\{?o\}?/g, "ó")
      .replace(/\\'\{?u\}?/g, "ú")
      .replace(/\\'\{?A\}?/g, "Á")
      .replace(/\\'\{?E\}?/g, "É")
      .replace(/\\'\{?I\}?/g, "Í")
      .replace(/\\'\{?O\}?/g, "Ó")
      .replace(/\\'\{?U\}?/g, "Ú")
      .replace(/\\\^\{?a\}?/g, "â")
      .replace(/\\\^\{?e\}?/g, "ê")
      .replace(/\\\^\{?o\}?/g, "ô")
      .replace(/\\\^\{?A\}?/g, "Â")
      .replace(/\\\^\{?E\}?/g, "Ê")
      .replace(/\\\^\{?O\}?/g, "Ô")
      .replace(/\\`\{?a\}?/g, "à")
      .replace(/\\`\{?A\}?/g, "À");
  };

  const escapeHtml = (str) =>
    str
      .replace(/&/g, "&amp;")
      .replace(/</g, "&lt;")
      .replace(/>/g, "&gt;")
      .replace(/"/g, "&quot;");

  const renderMath = (rawExpr) => {
    const exprWithAccents = decodeLatexAccents(rawExpr);
    if (window.katex && typeof window.katex.renderToString === "function") {
      try {
        return window.katex.renderToString(exprWithAccents, {
          throwOnError: false,
          displayMode: false
        });
      } catch (_e) {
        /* Fallback below */
      }
    }
    return "<code>" + escapeHtml(exprWithAccents) + "</code>";
  };

  const applyNestedCommand = (text, cmd, openTag, closeTag) => {
    const needle = "\\" + cmd + "{";
    let result = text;
    let guard = 0;
    while (result.includes(needle) && guard < 200) {
      guard += 1;
      const start = result.indexOf(needle);
      let depth = 1;
      let idx = start + needle.length;
      while (idx < result.length && depth > 0) {
        if (result[idx] === "{" && result[idx - 1] !== "\\") depth += 1;
        else if (result[idx] === "}" && result[idx - 1] !== "\\") depth -= 1;
        idx += 1;
      }
      if (depth !== 0) break;
      const inner = result.slice(start + needle.length, idx - 1);
      result =
        result.slice(0, start) +
        openTag +
        inner +
        closeTag +
        result.slice(idx);
    }
    return result;
  };

  const formatInlineLatex = (raw) => {
    const mathTokens = [];
    let working = raw.replace(/\$([^$]+)\$/g, (_m, expr) => {
      const id = "@@MATH_" + mathTokens.length + "@@";
      mathTokens.push(renderMath(expr));
      return id;
    });

    working = decodeLatexAccents(working);
    working = working
      .replace(/\\%/g, "%")
      .replace(/\\_/g, "_")
      .replace(/\\textbullet\\?/g, "•")
      .replace(/\s*---\s*/g, ": ");

    working = escapeHtml(working);

    working = applyNestedCommand(working, "textbf", "<strong>", "</strong>");
    working = applyNestedCommand(working, "textit", "<em>", "</em>");
    working = applyNestedCommand(working, "texttt", "<code>", "</code>");

    mathTokens.forEach((rendered, idx) => {
      working = working.replace("@@MATH_" + idx + "@@", rendered);
    });

    return working.trim();
  };

  const parseColumnSpec = (spec) => {
    const cols = [];
    let i = 0;
    let nextBold = false;
    while (i < spec.length) {
      const ch = spec[i];
      if (ch === ">") {
        const close = spec.indexOf("}", i);
        if (close !== -1) {
          const mod = spec.slice(i, close + 1);
          if (mod.includes("\\bfseries")) nextBold = true;
          i = close + 1;
          continue;
        }
      }
      if (ch === "l" || ch === "X" || ch === "c" || ch === "r") {
        cols.push({
          bold: nextBold,
          center: ch === "c"
        });
        nextBold = false;
      }
      i += 1;
    }
    return cols;
  };

  const renderTabularx = (block) => {
    const openMatch = block.match(
      /\\begin\{tabularx\}\{[^}]*\}\{((?:[^{}]|\{[^{}]*\})*)\}\s*/
    );
    let colSpecs = [];
    let inner = block;

    if (openMatch) {
      colSpecs = parseColumnSpec(openMatch[1]);
      inner = inner.slice(inner.indexOf(openMatch[0]) + openMatch[0].length);
    }
    inner = inner.replace(/\\end\{tabularx\}[\s\S]*$/, "");

    inner = inner
      .replace(/\\toprule/g, "")
      .replace(/\\midrule/g, "")
      .replace(/\\bottomrule/g, "")
      .replace(/\\addlinespace/g, "")
      .replace(/\\rowcolor\{[^}]*\}/g, "");

    const rawRows = inner
      .split(/\\\\/)
      .map((r) => r.trim())
      .filter((r) => r.length > 0);

    if (rawRows.length === 0) return "";

    const splitCells = (rowStr) => rowStr.split(/(?<!\\)&/).map((c) => c.trim());
    const headerCells = splitCells(rawRows[0]);
    const bodyRows = rawRows.slice(1).map(splitCells);

    let html = '<div class="tex-table-scroll"><table class="tex-table"><thead><tr>';
    headerCells.forEach((cell, idx) => {
      const cls = colSpecs[idx] && colSpecs[idx].center ? ' class="is-center-col"' : "";
      html += "<th" + cls + ">" + formatInlineLatex(cell) + "</th>";
    });
    html += "</tr></thead><tbody>";

    bodyRows.forEach((cells) => {
      if (cells.length === 1 && cells[0] === "") return;
      html += "<tr>";
      cells.forEach((cell, idx) => {
        const classes = [];
        if (colSpecs[idx] && colSpecs[idx].bold) classes.push("is-bold-col");
        if (colSpecs[idx] && colSpecs[idx].center) classes.push("is-center-col");
        const attr = classes.length ? ' class="' + classes.join(" ") + '"' : "";
        html += "<td" + attr + ">" + formatInlineLatex(cell) + "</td>";
      });
      html += "</tr>";
    });

    html += "</tbody></table></div>";
    return html;
  };

  const renderItemize = (block) => {
    const inner = block
      .replace(/^[\s\S]*?\\begin\{itemize\}/, "")
      .replace(/\\end\{itemize\}[\s\S]*$/, "");

    const items = inner
      .split(/\\item\b/)
      .map((s) => s.trim())
      .filter((s) => s.length > 0);

    if (!items.length) return "";
    return (
      '<ul class="tex-list">' +
      items.map((it) => "<li>" + formatInlineLatex(it) + "</li>").join("") +
      "</ul>"
    );
  };

  const parseLatexDocument = (texSource) => {
    let body = texSource;
    const beginDoc = body.indexOf("\\begin{document}");
    const endDoc = body.indexOf("\\end{document}");
    if (beginDoc !== -1) {
      body = body.slice(beginDoc + "\\begin{document}".length, endDoc !== -1 ? endDoc : undefined);
    }

    body = body
      .replace(/(?<!\\)%.*$/gm, "")
      .replace(/\\begin\{titlepage\}[\s\S]*?\\end\{titlepage\}/g, "")
      .replace(/\\tableofcontents/g, "")
      .replace(/\\newpage/g, "")
      .replace(/\\renewcommand\{\\arraystretch\}\{[^}]*\}/g, "")
      .replace(/\\begin\{center\}/g, "")
      .replace(/\\end\{center\}/g, "");

    body = decodeLatexAccents(body);

    const blocks = [];
    const tokenRegex =
      /(\\begin\{tabularx\}[\s\S]*?\\end\{tabularx\}|\\begin\{itemize\}[\s\S]*?\\end\{itemize\}|\\section\*?\{(?:[^{}]|\{[^{}]*\})+\}|\\subsection\*?\{(?:[^{}]|\{[^{}]*\})+\})/g;

    let lastIdx = 0;
    let match;
    while ((match = tokenRegex.exec(body)) !== null) {
      const preceding = body.slice(lastIdx, match.index).trim();
      if (preceding) {
        preceding
          .split(/\n\s*\n/)
          .map((p) => p.trim())
          .filter(Boolean)
          .forEach((p) => blocks.push({ type: "p", raw: p }));
      }
      const chunk = match[0];
      if (chunk.startsWith("\\begin{tabularx}")) {
        blocks.push({ type: "table", raw: chunk });
      } else if (chunk.startsWith("\\begin{itemize}")) {
        blocks.push({ type: "list", raw: chunk });
      } else if (chunk.startsWith("\\section")) {
        const title = chunk.replace(/^\\section\*?\{|\}$/g, "");
        blocks.push({ type: "h2", raw: title });
      } else if (chunk.startsWith("\\subsection")) {
        const title = chunk.replace(/^\\subsection\*?\{|\}$/g, "");
        blocks.push({ type: "h3", raw: title });
      }
      lastIdx = tokenRegex.lastIndex;
    }

    const tail = body.slice(lastIdx).trim();
    if (tail) {
      tail
        .split(/\n\s*\n/)
        .map((p) => p.trim())
        .filter(Boolean)
        .forEach((p) => blocks.push({ type: "p", raw: p }));
    }

    const toc = [];
    let html =
      '<div class="doc-audience-note"><strong>Manual para administradores e líderes:</strong> esta aba lê e formata diretamente o arquivo <code>docs/sgg.tex</code> do repositório. Quem só vai jogar no servidor descobre o funcionamento naturalmente pelas mensagens e menus do <code>/g</code>.</div>';

    let secCount = 0;
    blocks.forEach((b) => {
      if (b.type === "h2") {
        secCount += 1;
        const id = "sgg-sec-" + secCount;
        const label = formatInlineLatex(b.raw);
        toc.push({ id, label, sub: false });
        html += '<h2 class="tex-h2" id="' + id + '">' + label + "</h2>";
      } else if (b.type === "h3") {
        secCount += 1;
        const id = "sgg-sub-" + secCount;
        const label = formatInlineLatex(b.raw);
        toc.push({ id, label, sub: true });
        html += '<h3 class="tex-h3" id="' + id + '">' + label + "</h3>";
      } else if (b.type === "p") {
        html += '<p class="tex-p">' + formatInlineLatex(b.raw) + "</p>";
      } else if (b.type === "list") {
        html += renderItemize(b.raw);
      } else if (b.type === "table") {
        html += renderTabularx(b.raw);
      }
    });

    return { html, toc };
  };

  const loadSggDocumentation = async () => {
    if (docLoaded) return;
    const skeletonEl = document.getElementById("doc-skeleton");
    const tocSkeletonEl = document.getElementById("toc-skeleton");
    const contentEl = document.getElementById("doc-rendered");
    const tocEl = document.getElementById("doc-toc");

    if (!contentEl || !tocEl) return;

    if (skeletonEl) skeletonEl.hidden = false;
    if (tocSkeletonEl) tocSkeletonEl.hidden = false;
    contentEl.hidden = true;
    tocEl.hidden = true;

    const startTime = performance.now();

    try {
      let texText = "";
      try {
        const resp = await fetch("sgg.tex", { cache: "no-cache" });
        if (!resp.ok) throw new Error("HTTP " + resp.status);
        texText = await resp.text();
      } catch (_fetchErr) {
        const fallbackNode = document.getElementById("sgg-tex-fallback");
        if (fallbackNode && fallbackNode.textContent.trim().length > 0) {
          texText = fallbackNode.textContent;
        } else {
          throw _fetchErr;
        }
      }

      const elapsed = performance.now() - startTime;
      if (elapsed < 260) {
        await new Promise((r) => window.setTimeout(r, 260 - elapsed));
      }

      const parsed = parseLatexDocument(texText);
      contentEl.innerHTML = parsed.html;
      tocEl.innerHTML = parsed.toc
        .map(
          (item) =>
            '<li class="' +
            (item.sub ? "toc-sub" : "toc-sec") +
            '"><a href="#' +
            item.id +
            '">' +
            item.label +
            "</a></li>"
        )
        .join("");

      if (skeletonEl) skeletonEl.hidden = true;
      if (tocSkeletonEl) tocSkeletonEl.hidden = true;
      contentEl.hidden = false;
      tocEl.hidden = false;
      docLoaded = true;
    } catch (_err) {
      if (skeletonEl) skeletonEl.hidden = true;
      if (tocSkeletonEl) tocSkeletonEl.hidden = true;
      contentEl.hidden = false;
      contentEl.innerHTML =
        '<div class="doc-error-box"><strong>Não foi possível carregar o arquivo sgg.tex agora.</strong><p>Abra pelo servidor HTTP ou GitHub Pages, ou baixe o documento direto em <a class="doc-source-link" href="sgg.tex">docs/sgg.tex</a>.</p></div>';
    }
  };

  /* ========================================================================
     5. Prominent 3-Tab View Controller (Apresentação | Atualizações | Docs)
     ======================================================================== */
  const tabTriggers = Array.from(document.querySelectorAll("[data-tab-target]"));
  const tabPanels = {
    apresentacao: document.getElementById("painel-apresentacao"),
    atualizacoes: document.getElementById("painel-atualizacoes"),
    documentacao: document.getElementById("painel-documentacao")
  };

  const updatesSkeleton = document.getElementById("updates-skeleton");
  const updatesContent = document.getElementById("updates-content");
  let updatesHydrated = false;
  let updatesLoading = false;

  const formatReleaseInline = (text) => {
    const codeTokens = [];
    let working = String(text || "").replace(/`([^`]+)`/g, (_m, code) => {
      const idx = codeTokens.length;
      codeTokens.push("<code>" + escapeHtml(code) + "</code>");
      return "%%RCODE" + idx + "%%";
    });
    working = escapeHtml(working);
    working = working.replace(/\*\*([^*]+)\*\*/g, "<strong>$1</strong>");
    working = working.replace(/%%RCODE(\d+)%%/g, (_m, idx) => codeTokens[Number(idx)] || "");
    return working;
  };

  const renderReleaseBody = (markdown) => {
    const lines = String(markdown || "").replace(/\r\n?/g, "\n").split("\n");
    let html = "";
    let inList = false;

    const closeList = () => {
      if (inList) {
        html += "</ul>";
        inList = false;
      }
    };

    lines.forEach((rawLine) => {
      const trimmed = rawLine.trim();
      if (!trimmed) {
        closeList();
        return;
      }

      const headingMatch = trimmed.match(/^#{2,4}\s+(.+)$/);
      if (headingMatch) {
        closeList();
        html += '<p style="margin:12px 0 6px;font-weight:700;color:var(--ink);">' + formatReleaseInline(headingMatch[1]) + "</p>";
        return;
      }

      const bulletMatch = trimmed.match(/^[-*]\s+(.+)$/);
      if (bulletMatch) {
        if (!inList) {
          html += '<ul class="release-items">';
          inList = true;
        }
        html += "<li>" + formatReleaseInline(bulletMatch[1]) + "</li>";
        return;
      }

      closeList();
      html += '<p style="margin:6px 0;color:var(--ink-soft);">' + formatReleaseInline(trimmed) + "</p>";
    });

    closeList();
    return html;
  };

  const loadGithubReleases = async () => {
    if (updatesHydrated || updatesLoading || !updatesContent) return;
    updatesLoading = true;
    if (updatesSkeleton) updatesSkeleton.hidden = false;
    updatesContent.hidden = true;

    try {
      const resp = await fetch("https://api.github.com/repos/StudioWilbill/LostGuilds/releases", {
        headers: { Accept: "application/vnd.github+json" }
      });
      if (!resp.ok) throw new Error("HTTP " + resp.status);
      const releases = (await resp.json()).filter((r) => !r.draft);

      if (releases.length === 0) {
        updatesContent.innerHTML =
          '<article class="release-card"><p>Nenhuma release publicada ainda.</p></article>';
      } else {
        updatesContent.innerHTML = releases
          .map((rel) => {
            const rawTag = (rel.tag_name || "").trim();
            const versionLabel = /^v/i.test(rawTag) ? rawTag : "v" + rawTag;
            const rawName = (rel.name || "").trim();
            const title = rawName && rawName !== rawTag && rawName !== versionLabel
              ? rawName
              : "Lost Guilds " + versionLabel;
            const dateLabel = rel.published_at
              ? new Date(rel.published_at).toLocaleDateString("pt-BR")
              : "";

            return (
              '<article class="release-card">' +
              '<div class="release-head">' +
              '<h3 class="release-title">' + escapeHtml(title) + "</h3>" +
              '<div class="release-meta">' +
              '<span class="release-version">' + escapeHtml(versionLabel) + "</span>" +
              (dateLabel ? '<span class="release-date">' + escapeHtml(dateLabel) + "</span>" : "") +
              "</div></div>" +
              renderReleaseBody(rel.body) +
              "</article>"
            );
          })
          .join("");
      }

      updatesHydrated = true;
    } catch (_err) {
      updatesContent.innerHTML =
        '<div class="doc-error-box"><strong>Não foi possível carregar as releases do GitHub agora.</strong><p>Acesse diretamente em <a class="doc-source-link" href="https://github.com/StudioWilbill/LostGuilds/releases" target="_blank" rel="noopener noreferrer">GitHub Releases</a>.</p></div>';
    } finally {
      if (updatesSkeleton) updatesSkeleton.hidden = true;
      updatesContent.hidden = false;
      updatesLoading = false;
    }
  };

  const activateTab = (tabName, options = {}) => {
    const targetName = tabPanels[tabName] ? tabName : "apresentacao";
    const { updateHash = true, scrollTop = false } = options;

    tabTriggers.forEach((btn) => {
      if (btn.getAttribute("role") === "tab") {
        const isMatch = btn.getAttribute("data-tab-target") === targetName;
        btn.setAttribute("aria-selected", String(isMatch));
        btn.tabIndex = isMatch ? 0 : -1;
      }
    });

    Object.entries(tabPanels).forEach(([name, panel]) => {
      if (!panel) return;
      panel.hidden = name !== targetName;
    });

    if (targetName === "documentacao") {
      loadSggDocumentation();
    } else if (targetName === "atualizacoes") {
      loadGithubReleases();
    }

    if (updateHash) {
      const nextHash = targetName === "apresentacao" ? "#apresentacao" : "#" + targetName;
      if (window.location.hash !== nextHash) {
        history.replaceState(null, "", nextHash);
      }
    }

    if (scrollTop) {
      const rail = document.querySelector(".tabs-rail");
      if (rail) {
        const y = rail.getBoundingClientRect().top + window.scrollY - 68;
        window.scrollTo({ top: Math.max(0, y), behavior: "smooth" });
      }
    }
  };

  tabTriggers.forEach((trigger) => {
    trigger.addEventListener("click", (event) => {
      const target = trigger.getAttribute("data-tab-target");
      if (!target) return;
      event.preventDefault();
      closeMenu();
      const shouldScroll = !trigger.closest(".tabs-bar");
      activateTab(target, { updateHash: true, scrollTop: shouldScroll });
    });
  });

  /* Keyboard Arrow navigation inside [role="tablist"] */
  const mainTabs = tabTriggers.filter((el) => el.getAttribute("role") === "tab");
  mainTabs.forEach((tab, index) => {
    tab.addEventListener("keydown", (event) => {
      let nextIdx = null;
      if (event.key === "ArrowRight") nextIdx = (index + 1) % mainTabs.length;
      else if (event.key === "ArrowLeft") nextIdx = (index - 1 + mainTabs.length) % mainTabs.length;
      else if (event.key === "Home") nextIdx = 0;
      else if (event.key === "End") nextIdx = mainTabs.length - 1;

      if (nextIdx !== null) {
        event.preventDefault();
        const nextTab = mainTabs[nextIdx];
        nextTab.focus();
        activateTab(nextTab.getAttribute("data-tab-target"), { updateHash: true, scrollTop: false });
      }
    });
  });

  /* Section anchor links (#recursos, #comandos, #instalacao) switch to Apresentação first */
  document.querySelectorAll("[data-section-jump]").forEach((anchor) => {
    anchor.addEventListener("click", (event) => {
      const sectionId = anchor.getAttribute("data-section-jump");
      const targetEl = sectionId ? document.getElementById(sectionId) : null;
      if (!targetEl) return;
      event.preventDefault();
      closeMenu();
      activateTab("apresentacao", { updateHash: false, scrollTop: false });
      history.replaceState(null, "", "#" + sectionId);
      window.requestAnimationFrame(() => {
        targetEl.scrollIntoView({ behavior: "smooth" });
      });
    });
  });

  /* Initial route resolution from URL hash */
  const syncFromHash = () => {
    const rawHash = (window.location.hash || "").replace(/^#/, "");
    if (rawHash === "atualizacoes") {
      activateTab("atualizacoes", { updateHash: false, scrollTop: false });
    } else if (rawHash === "documentacao" || rawHash.startsWith("sgg-")) {
      activateTab("documentacao", { updateHash: false, scrollTop: false });
    } else {
      activateTab("apresentacao", { updateHash: false, scrollTop: false });
      if (rawHash && rawHash !== "apresentacao") {
        const el = document.getElementById(rawHash);
        if (el) {
          window.requestAnimationFrame(() => el.scrollIntoView());
        }
      }
    }
  };

  window.addEventListener("hashchange", syncFromHash);
  syncFromHash();
})();
